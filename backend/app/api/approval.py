"""统一审批门面（OA 门面）：聚合多类申请的待审、统一审核、数据统计。
教师审核自己学生（tutor_id）的申请，管理员审核全部。
"""
from typing import Optional

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import require_role
from app.models.user import User, UserRole
from app.models.leave import LeaveRequest, LeaveStatus
from app.models.service import ServiceTicket, TicketStatus
from app.models.material import MaterialArchive, MaterialStatus
from app.models.notification import NotificationType
from app.models.approval import ApprovalFlow, ApprovalFlowNode
from app.services import approval_service

router = APIRouter(prefix="/api/approval", tags=["统一审批"])

APPROVAL_KINDS = {"leave", "ticket", "material"}
STATUS_ACTIVE = ("pending", "approved", "rejected")


class ReviewRequest(BaseModel):
    action: str  # approve / reject
    reject_reason: str | None = None


class FlowNodeIn(BaseModel):
    seq: int
    name: str = "审批"
    approver_type: str = "tutor"  # tutor/admin/teacher/role/user
    approver_id: int | None = None
    approver_role: str | None = None
    mode: str = "any"  # any / all


class FlowIn(BaseModel):
    name: str = "默认流程"
    enabled: bool = True
    nodes: list[FlowNodeIn]


FLOW_KINDS = {"leave", "ticket", "material", "schedule"}


# 数据级可见性收敛（本人所带学生）统一由 service 实现，api 层只做装配。
# 保留 (user, db) 的既有调用签名，避免改动 api 内多处调用点。
def _scoped_student_ids(user: User, db: Session) -> list[int] | None:
    return approval_service.scoped_student_ids(db, user)


def _leave_items(user: User, db: Session, status: str | None, student_id: int | None = None):
    q = db.query(LeaveRequest)
    if user.role != UserRole.ADMIN:
        ids = _scoped_student_ids(user, db)
        q = q.filter(LeaveRequest.student_id.in_(ids)) if ids else q.filter(False)
    if status:
        q = q.filter(LeaveRequest.status == status)
    if student_id is not None:
        q = q.filter(LeaveRequest.student_id == student_id)
    items = []
    for r in q.order_by(LeaveRequest.created_at.desc()).all():
        st = r.student_id
        name = db.query(User).filter(User.id == st).first()
        items.append({
            "kind": "leave",
            "id": r.id,
            "title": f"请假申请（{r.leave_type.value if hasattr(r.leave_type, 'value') else r.leave_type}）" if getattr(r, "leave_type", None) else "请假申请",
            "applicant_id": r.student_id,
            "applicant_name": name.name if name else "",
            "status": r.status.value if hasattr(r.status, "value") else str(r.status),
            "created_at": r.created_at.isoformat() if r.created_at else "",
            "detail": r.reason or "",
        })
    return items


def _ticket_items(user: User, db: Session, status: str | None, student_id: int | None = None):
    q = db.query(ServiceTicket)
    if user.role != UserRole.ADMIN:
        ids = _scoped_student_ids(user, db)
        q = q.filter(ServiceTicket.applicant_id.in_(ids)) if ids else q.filter(False)
    if status:
        q = q.filter(ServiceTicket.status == status)
    if student_id is not None:
        q = q.filter(ServiceTicket.applicant_id == student_id)
    items = []
    for t in q.order_by(ServiceTicket.created_at.desc()).all():
        name = db.query(User).filter(User.id == t.applicant_id).first()
        items.append({
            "kind": "ticket",
            "id": t.id,
            "title": t.title,
            "applicant_id": t.applicant_id,
            "applicant_name": name.name if name else t.applicant_name,
            "status": t.status.value if hasattr(t.status, "value") else str(t.status),
            "created_at": t.created_at.isoformat() if t.created_at else "",
            "detail": t.content or "",
        })
    return items


def _material_items(user: User, db: Session, status: str | None, student_id: int | None = None):
    q = db.query(MaterialArchive)
    if user.role != UserRole.ADMIN:
        ids = _scoped_student_ids(user, db)
        q = q.filter(MaterialArchive.student_id.in_(ids)) if ids else q.filter(False)
    if status:
        q = q.filter(MaterialArchive.status == status)
    if student_id is not None:
        q = q.filter(MaterialArchive.student_id == student_id)
    items = []
    for m in q.order_by(MaterialArchive.created_at.desc()).all():
        name = db.query(User).filter(User.id == m.student_id).first()
        items.append({
            "kind": "material",
            "id": m.id,
            "title": f"材料档案：{m.title}",
            "applicant_id": m.student_id,
            "applicant_name": name.name if name else "",
            "status": m.status.value if hasattr(m.status, "value") else str(m.status),
            "created_at": m.created_at.isoformat() if m.created_at else "",
            "detail": m.remark or "",
        })
    return items


@router.get("/flows")
def list_flows(
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """管理端：查看四类业务的审批流程与节点。"""
    flows = db.query(ApprovalFlow).order_by(ApprovalFlow.business_type).all()
    out = []
    for f in flows:
        nodes = (
            db.query(ApprovalFlowNode)
            .filter(ApprovalFlowNode.flow_id == f.id)
            .order_by(ApprovalFlowNode.seq)
            .all()
        )
        out.append({
            "id": f.id,
            "business_type": f.business_type,
            "name": f.name,
            "enabled": bool(f.enabled),
            "nodes": [
                {
                    "id": n.id, "seq": n.seq, "name": n.name,
                    "approver_type": n.approver_type,
                    "approver_id": n.approver_id,
                    "approver_role": n.approver_role,
                    "mode": n.mode,
                }
                for n in nodes
            ],
        })
    return out


@router.put("/flows/{business_type}")
def upsert_flow(
    business_type: str,
    payload: FlowIn,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """管理端：配置某类业务的审批节点（默认单级；可配多级/或签/会签）。"""
    if business_type not in FLOW_KINDS:
        raise HTTPException(400, "不支持的审批业务类型")
    if not payload.nodes:
        raise HTTPException(400, "至少需要一个审批节点")
    seqs = [n.seq for n in payload.nodes]
    if len(seqs) != len(set(seqs)) or min(seqs) < 1:
        raise HTTPException(400, "节点顺序必须从 1 开始且不重复")
    flow = (
        db.query(ApprovalFlow)
        .filter(ApprovalFlow.business_type == business_type)
        .order_by(ApprovalFlow.id)
        .first()
    )
    if flow is None:
        flow = ApprovalFlow(business_type=business_type, name=payload.name, enabled=payload.enabled)
        db.add(flow)
        db.commit()
        db.refresh(flow)
    else:
        flow.name = payload.name
        flow.enabled = payload.enabled
    db.query(ApprovalFlowNode).filter(ApprovalFlowNode.flow_id == flow.id).delete(
        synchronize_session=False
    )
    for n in sorted(payload.nodes, key=lambda x: x.seq):
        db.add(ApprovalFlowNode(
            flow_id=flow.id,
            seq=n.seq,
            name=n.name,
            approver_type=n.approver_type,
            approver_id=n.approver_id,
            approver_role=n.approver_role,
            mode=n.mode if n.mode in ("any", "all") else "any",
        ))
    db.commit()
    return {"message": "流程已保存", "business_type": business_type}


@router.get("/pending")
def pending_list(
    status: str | None = Query(None),
    kind: str | None = Query(None),
    student_id: int | None = Query(None, description="按学生过滤，闭环用"),
    user: User = Depends(require_role(UserRole.TEACHER, UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """教师/管理员：聚合待处理（或按状态/类型筛选）的申请列表。"""
    if kind and kind not in APPROVAL_KINDS:
        raise HTTPException(400, f"不支持的申请类型: {kind}")
    if status and status not in STATUS_ACTIVE:
        status = None
    result = []
    if kind in (None, "leave"):
        result += _leave_items(user, db, status, student_id)
    if kind in (None, "ticket"):
        result += _ticket_items(user, db, status, student_id)
    if kind in (None, "material"):
        result += _material_items(user, db, status, student_id)
    result.sort(key=lambda x: x["created_at"], reverse=True)
    return result


@router.post("/{kind}/{item_id}/review")
def review_item(
    kind: str,
    item_id: int,
    req: ReviewRequest,
    user: User = Depends(require_role(UserRole.TEACHER, UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """统一审核：approve / reject。审核后站内通知申请人。"""
    if kind not in APPROVAL_KINDS:
        raise HTTPException(400, "不支持的申请类型")
    if req.action not in ("approve", "reject"):
        raise HTTPException(400, "action 必须为 approve 或 reject")

    title = "审批结果"
    applicant_id: int | None = None
    reject_reason = req.reject_reason or ""

    from app.services import approval_engine

    def _act(applicant: int) -> dict:
        try:
            return approval_engine.act(
                db,
                business_type=kind,
                business_id=item_id,
                applicant_id=applicant,
                user=user,
                action=req.action,
                comment=reject_reason,
            )
        except PermissionError as exc:
            raise HTTPException(403, str(exc))
        except ValueError as exc:
            raise HTTPException(400, str(exc))

    link = {
        "leave": "/student/schedule?tab=service",
        "ticket": "/student/schedule?tab=service",
        "material": "/student/materials",
    }[kind]

    if kind == "leave":
        rec = db.query(LeaveRequest).filter(LeaveRequest.id == item_id).first()
        if not rec:
            raise HTTPException(404, "请假申请不存在")
        result = _act(rec.student_id)
        if not result["final"]:
            return {"message": result["message"]}
        rec.status = LeaveStatus.APPROVED if result["status"] == "approved" else LeaveStatus.REJECTED
        rec.tutor_id = user.id
        if req.action == "reject":
            rec.reject_reason = reject_reason
        applicant_id = rec.student_id
        title = "请假审批结果"
        content = f"你的请假申请已{'通过' if result['status'] == 'approved' else '未通过'}" + (f"，原因：{reject_reason}" if req.action == "reject" else "")
        ntype = NotificationType.LEAVE

    elif kind == "ticket":
        rec = db.query(ServiceTicket).filter(ServiceTicket.id == item_id).first()
        if not rec:
            raise HTTPException(404, "工单不存在")
        result = _act(rec.applicant_id)
        if not result["final"]:
            return {"message": result["message"]}
        rec.status = TicketStatus.APPROVED if result["status"] == "approved" else TicketStatus.REJECTED
        rec.approver_id = user.id
        applicant_id = rec.applicant_id
        title = "工单审批结果"
        content = f"你的工单「{rec.title}」审批结果：{'已通过' if result['status'] == 'approved' else '未通过'}"
        ntype = NotificationType.APPROVAL

    else:  # material
        rec = db.query(MaterialArchive).filter(MaterialArchive.id == item_id).first()
        if not rec:
            raise HTTPException(404, "材料档案不存在")
        result = _act(rec.student_id)
        if not result["final"]:
            return {"message": result["message"]}
        rec.status = MaterialStatus.APPROVED if result["status"] == "approved" else MaterialStatus.REJECTED
        rec.reject_reason = reject_reason if req.action == "reject" else None
        rec.reviewer_id = user.id
        applicant_id = rec.student_id
        title = "材料档案归档结果"
        content = f"你的材料「{rec.title}」已{'通过审核归档' if result['status'] == 'approved' else '未通过审核'}" + (f"，原因：{reject_reason}" if req.action == "reject" else "")
        ntype = NotificationType.APPROVAL

    db.commit()
    from app.services.notification_service import send_notification
    send_notification(
        db, applicant_id, title=title, content=content,
        notification_type=ntype, link=link,
        related_id=item_id, sender_id=user.id, sms_template=f"{title}短信",
    )
    return {"message": f"已{req.action}"}


@router.get("/stats")
def approval_stats(
    days: int = Query(30, ge=1, le=3650),
    student_id: int | None = Query(None, description="按学生过滤，闭环用"),
    user: User = Depends(require_role(UserRole.TEACHER, UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """数据统计（薄路由）：口径与聚合全部在 services/approval_service.py。

    返回：总量/待处理/通过/驳回（全量口径，兼容旧字段）+ 近 N 天口径
    （submitted 提交 / approved_window 通过 / rejected_window 驳回）+ accepted（已受理），
    供审批页流程条（提交 → 受理 → 审批 → 归档）动态展示。
    """
    return approval_service.stats(db, user, days=days, student_id=student_id)