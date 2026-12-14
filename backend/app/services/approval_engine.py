"""通用审批引擎：默认单级，可按业务配置多级/或签/会签。

业务表仍保存最终状态（approved/rejected），本引擎只负责：
1. 提交时创建实例（未配置流程时自动建默认单级流程）；
2. 每次审批记录 step，判断当前节点是否完成；
3. 完成后进入下一级，最后一级才把实例置为 approved。
"""
from __future__ import annotations

import logging
from datetime import datetime, timezone

from sqlalchemy.orm import Session

from app.models.approval import (
    ApprovalFlow,
    ApprovalFlowNode,
    ApprovalInstance,
    ApprovalStep,
)
from app.models.user import User, UserRole

logger = logging.getLogger(__name__)

DEFAULT_NODES = {
    "leave": [("管理员审批", "admin", "any")],
    "ticket": [("管理员审批", "admin", "any")],
    "material": [("导师归档审核", "admin", "any")],
}

TERMINAL = {"approved", "rejected", "cancelled"}


def _ensure_flow(db: Session, business_type: str) -> ApprovalFlow:
    flow = (
        db.query(ApprovalFlow)
        .filter(ApprovalFlow.business_type == business_type, ApprovalFlow.enabled.is_(True))
        .order_by(ApprovalFlow.id.desc())
        .first()
    )
    if flow is None:
        flow = ApprovalFlow(business_type=business_type, name="默认流程", enabled=True)
        db.add(flow)
        db.commit()
        db.refresh(flow)
    has_nodes = db.query(ApprovalFlowNode.id).filter(ApprovalFlowNode.flow_id == flow.id).first()
    if not has_nodes:
        for seq, (name, approver_type, mode) in enumerate(
            DEFAULT_NODES.get(business_type, [("审批", "admin", "any")]), start=1
        ):
            db.add(ApprovalFlowNode(
                flow_id=flow.id,
                seq=seq,
                name=name,
                approver_type=approver_type,
                mode=mode,
            ))
        db.commit()
    return flow


def get_instance(db: Session, business_type: str, business_id: int) -> ApprovalInstance | None:
    return (
        db.query(ApprovalInstance)
        .filter(
            ApprovalInstance.business_type == business_type,
            ApprovalInstance.business_id == business_id,
        )
        .first()
    )


def start(
    db: Session, business_type: str, business_id: int, applicant_id: int
) -> ApprovalInstance:
    instance = get_instance(db, business_type, business_id)
    if instance:
        return instance
    flow = _ensure_flow(db, business_type)
    instance = ApprovalInstance(
        business_type=business_type,
        business_id=business_id,
        applicant_id=applicant_id,
        flow_id=flow.id,
        current_seq=1,
        status="pending",
    )
    db.add(instance)
    try:
        db.commit()
    except Exception:
        db.rollback()
        instance = get_instance(db, business_type, business_id)
        if instance is None:
            raise
        return instance
    db.refresh(instance)
    return instance


def _current_node(db: Session, instance: ApprovalInstance) -> ApprovalFlowNode | None:
    return (
        db.query(ApprovalFlowNode)
        .filter(
            ApprovalFlowNode.flow_id == instance.flow_id,
            ApprovalFlowNode.seq == instance.current_seq,
        )
        .first()
    )


def _applicant(db: Session, instance: ApprovalInstance) -> User | None:
    return db.query(User).filter(User.id == instance.applicant_id).first()


def _eligible_ids(db: Session, node: ApprovalFlowNode, applicant: User | None) -> list[int]:
    if node.approver_type == "tutor":
        return [applicant.tutor_id] if applicant and applicant.tutor_id else []
    if node.approver_type == "admin":
        return [uid for (uid,) in db.query(User.id).filter(User.role == UserRole.ADMIN).all()]
    if node.approver_type == "teacher":
        # 教师端已下线：历史 teacher 节点统一由管理员承接
        return [uid for (uid,) in db.query(User.id).filter(User.role == UserRole.ADMIN).all()]
    if node.approver_type == "role" and node.approver_role:
        return [uid for (uid,) in db.query(User.id).filter(User.role == node.approver_role).all()]
    if node.approver_type == "user" and node.approver_id:
        return [node.approver_id]
    return []


def _can_act(db: Session, node: ApprovalFlowNode, applicant: User | None, user: User) -> bool:
    if user.role == UserRole.ADMIN:
        return True
    if node.approver_type == "tutor":
        return bool(applicant and applicant.tutor_id == user.id)
    if node.approver_type == "teacher":
        # 管理员已在函数开头放行，其他角色不再具备教师审批权限
        return False
    if node.approver_type == "admin":
        return False
    if node.approver_type == "role":
        return node.approver_role is not None and user.role.value == node.approver_role
    if node.approver_type == "user":
        return node.approver_id == user.id
    return False


def _advance(db: Session, instance: ApprovalInstance) -> ApprovalFlowNode | None:
    next_node = (
        db.query(ApprovalFlowNode)
        .filter(
            ApprovalFlowNode.flow_id == instance.flow_id,
            ApprovalFlowNode.seq > instance.current_seq,
        )
        .order_by(ApprovalFlowNode.seq)
        .first()
    )
    if next_node is None:
        instance.status = "approved"
        return None
    instance.current_seq = next_node.seq
    return next_node


def act(
    db: Session,
    *,
    business_type: str,
    business_id: int,
    applicant_id: int,
    user: User,
    action: str,
    comment: str | None = None,
) -> dict:
    """审批一次。返回 {status, final, node_name, message}。

    - default 流程单级：第一次 approve/reject 即 final；
    - 多级流程：当前节点完成后自动进入下一级；
    - mode=all 时必须所有应审人都 approve 才进入下一级。
    """
    if action not in ("approve", "reject"):
        raise ValueError("action 必须为 approve 或 reject")
    instance = start(db, business_type, business_id, applicant_id)
    if instance.status in TERMINAL:
        raise ValueError(f"审批已结束（{instance.status}），不能重复操作")

    node = _current_node(db, instance)
    if node is None:
        instance.status = "approved"
        db.commit()
        return {"status": "approved", "final": True, "node_name": "", "message": "流程已结束"}

    applicant = _applicant(db, instance)
    if not _can_act(db, node, applicant, user):
        raise PermissionError(f"无权审批当前节点：{node.name}")

    step = (
        db.query(ApprovalStep)
        .filter(
            ApprovalStep.instance_id == instance.id,
            ApprovalStep.node_id == node.id,
            ApprovalStep.approver_id == user.id,
        )
        .first()
    )
    if step and step.action == "approved":
        return {
            "status": instance.status,
            "final": instance.status in TERMINAL,
            "node_name": node.name,
            "message": "你已审批过当前节点",
        }

    if action == "reject":
        if step:
            step.action = "rejected"
            step.comment = comment
            step.acted_at = datetime.now(timezone.utc)
        else:
            db.add(ApprovalStep(
                instance_id=instance.id, node_id=node.id, approver_id=user.id,
                action="rejected", comment=comment,
            ))
        instance.status = "rejected"
        db.commit()
        return {"status": "rejected", "final": True, "node_name": node.name, "message": f"{node.name}已驳回"}

    if step:
        step.action = "approved"
        step.comment = comment
        step.acted_at = datetime.now(timezone.utc)
    else:
        db.add(ApprovalStep(
            instance_id=instance.id, node_id=node.id, approver_id=user.id,
            action="approved", comment=comment,
        ))
    db.flush()

    if node.mode == "all":
        required = set(_eligible_ids(db, node, applicant))
        approved = {
            approver_id
            for (approver_id,) in db.query(ApprovalStep.approver_id).filter(
                ApprovalStep.instance_id == instance.id,
                ApprovalStep.node_id == node.id,
                ApprovalStep.action == "approved",
            ).all()
        }
        if required and not required.issubset(approved):
            db.commit()
            return {
                "status": "pending",
                "final": False,
                "node_name": node.name,
                "message": f"{node.name}会签中（{len(approved)}/{len(required)}）",
            }

    next_node = _advance(db, instance)
    db.commit()
    if instance.status == "approved":
        return {"status": "approved", "final": True, "node_name": node.name, "message": "审批已通过"}
    return {
        "status": "pending",
        "final": False,
        "node_name": next_node.name if next_node else node.name,
        "message": f"已流转至下一级：{next_node.name if next_node else node.name}",
    }


def close_business(db: Session, business_type: str, business_id: int) -> None:
    """业务被撤销/删除时关闭实例。"""
    instance = get_instance(db, business_type, business_id)
    if instance and instance.status == "pending":
        instance.status = "cancelled"
        db.commit()