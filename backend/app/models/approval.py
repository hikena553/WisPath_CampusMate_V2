"""通用审批引擎：流程定义 + 多级节点 + 实例 + 审批步骤。

业务表（请假/工单/材料/调课）仍保留自己的状态作为「最终结果」；
实例表记录流程走到哪一级，默认单级流程与旧行为完全一致。
"""
from datetime import datetime, timezone

from sqlalchemy import DateTime, ForeignKey, Integer, String, Text, UniqueConstraint
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class ApprovalFlow(Base):
    __tablename__ = "approval_flows"

    id: Mapped[int] = mapped_column(primary_key=True)
    business_type: Mapped[str] = mapped_column(String(20), index=True)  # leave/ticket/material/schedule
    name: Mapped[str] = mapped_column(String(100), default="默认流程")
    enabled: Mapped[bool] = mapped_column(default=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))


class ApprovalFlowNode(Base):
    __tablename__ = "approval_flow_nodes"
    __table_args__ = (UniqueConstraint("flow_id", "seq", name="uq_approval_node_seq"),)

    id: Mapped[int] = mapped_column(primary_key=True)
    flow_id: Mapped[int] = mapped_column(ForeignKey("approval_flows.id"), index=True)
    seq: Mapped[int] = mapped_column(Integer, default=1)
    name: Mapped[str] = mapped_column(String(100), default="审批")
    # tutor=申请人导师；admin=管理员；teacher=任一教师；role=指定角色；user=指定用户
    approver_type: Mapped[str] = mapped_column(String(20), default="tutor")
    approver_id: Mapped[int | None] = mapped_column(Integer, default=None)
    approver_role: Mapped[str | None] = mapped_column(String(20), default=None)
    mode: Mapped[str] = mapped_column(String(10), default="any")  # any=或签；all=会签
    # 可视化画布坐标（px）：仅用于管理端画布回显，不影响审批引擎
    pos_x: Mapped[int | None] = mapped_column(Integer, default=None)
    pos_y: Mapped[int | None] = mapped_column(Integer, default=None)


class ApprovalInstance(Base):
    __tablename__ = "approval_instances"
    __table_args__ = (UniqueConstraint("business_type", "business_id", name="uq_approval_business"),)

    id: Mapped[int] = mapped_column(primary_key=True)
    business_type: Mapped[str] = mapped_column(String(20), index=True)
    business_id: Mapped[int] = mapped_column(Integer, index=True)
    applicant_id: Mapped[int] = mapped_column(Integer, index=True)
    flow_id: Mapped[int] = mapped_column(ForeignKey("approval_flows.id"))
    current_seq: Mapped[int] = mapped_column(Integer, default=1)
    status: Mapped[str] = mapped_column(String(20), default="pending", index=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc),
        onupdate=lambda: datetime.now(timezone.utc),
    )


class ApprovalStep(Base):
    __tablename__ = "approval_steps"
    __table_args__ = (
        UniqueConstraint("instance_id", "node_id", "approver_id", name="uq_approval_step"),
    )

    id: Mapped[int] = mapped_column(primary_key=True)
    instance_id: Mapped[int] = mapped_column(ForeignKey("approval_instances.id"), index=True)
    node_id: Mapped[int] = mapped_column(ForeignKey("approval_flow_nodes.id"))
    approver_id: Mapped[int] = mapped_column(Integer, index=True)
    action: Mapped[str] = mapped_column(String(20), default="approved")
    comment: Mapped[str | None] = mapped_column(Text, default=None)
    acted_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))