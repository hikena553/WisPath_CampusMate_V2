"""主动触达动作：把「发现 → 触达 → 响应 → 关闭」落成可追踪状态。

周期任务 proactive_engine 只负责评估和写通知；本表记录学生侧动作状态，
避免“通知发出去之后没人知道有没有看/有没有处理”。
"""
from datetime import datetime, timezone

from sqlalchemy import DateTime, ForeignKey, String, Text
from sqlalchemy.orm import Mapped, mapped_column
import enum

from app.core.database import Base


class ProactiveActionStatus(str, enum.Enum):
    PENDING = "pending"
    READ = "read"
    ACTED = "acted"
    DISMISSED = "dismissed"


class ProactiveAction(Base):
    __tablename__ = "proactive_actions"

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(ForeignKey("users.id"), index=True)
    rule_code: Mapped[str] = mapped_column(String(50), index=True)
    title: Mapped[str] = mapped_column(String(200))
    content: Mapped[str] = mapped_column(Text, default="")
    status: Mapped[ProactiveActionStatus] = mapped_column(
        default=ProactiveActionStatus.PENDING, index=True
    )
    notification_id: Mapped[int | None] = mapped_column(
        ForeignKey("notifications.id"), nullable=True, default=None
    )
    created_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc)
    )
    acted_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True, default=None)