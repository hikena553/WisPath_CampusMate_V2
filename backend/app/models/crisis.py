from datetime import datetime, date, timezone
from sqlalchemy import String, Text, Boolean, DateTime, Date, Enum as SAEnum, ForeignKey
from sqlalchemy.orm import Mapped, mapped_column
import enum

from app.core.database import Base


class CrisisLevel(str, enum.Enum):
    NORMAL = "normal"
    MILD = "mild"
    MODERATE = "moderate"
    SEVERE = "severe"


class InterventionType(str, enum.Enum):
    TALK = "谈话"
    PARENT_MEETING = "约谈家长"
    PSYCHOLOGY_REFERRAL = "转介心理咨询"
    OTHER = "其他"


class AIDialogSummary(Base):
    __tablename__ = "ai_dialog_summaries"

    # 分流状态：alert=进教师预警工作台；ledger=仅情绪台账（不推送不过工作台）
    TRIAGE_ALERT = "alert"
    TRIAGE_LEDGER = "ledger"

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    summary: Mapped[str] = mapped_column(Text)
    level: Mapped[CrisisLevel] = mapped_column(SAEnum(CrisisLevel), default=CrisisLevel.NORMAL)
    keywords_matched: Mapped[str | None] = mapped_column(String(200))
    raw_snippet: Mapped[str | None] = mapped_column(Text)
    resolved: Mapped[bool] = mapped_column(Boolean, default=False)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    intervention_type: Mapped[InterventionType | None] = mapped_column(SAEnum(InterventionType), nullable=True)
    intervention_note: Mapped[str | None] = mapped_column(Text, nullable=True)
    resolved_by: Mapped[int | None] = mapped_column(nullable=True)
    resolved_at: Mapped[datetime | None] = mapped_column(DateTime, nullable=True)
    follow_up_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    # 双轨降噪：本条信号的分流结果与判定依据（存量数据默认 alert，行为不变）
    triage_status: Mapped[str] = mapped_column(String(20), default=TRIAGE_ALERT, server_default="alert")
    triage_source: Mapped[str | None] = mapped_column(String(20), nullable=True)  # hard_gate / llm / frequency / voice
    judge_reason: Mapped[str | None] = mapped_column(Text, nullable=True)


class CrisisIntervention(Base):
    """危机干预历史：每次登记一条，不再覆盖 ai_dialog_summaries 的单值字段。

    保留旧字段是为了兼容存量数据；新流程以本表为审计与回看来源。
    """

    __tablename__ = "crisis_interventions"

    id: Mapped[int] = mapped_column(primary_key=True)
    alert_id: Mapped[int] = mapped_column(
        ForeignKey("ai_dialog_summaries.id"), index=True
    )
    teacher_id: Mapped[int] = mapped_column(index=True)
    intervention_type: Mapped[InterventionType] = mapped_column(SAEnum(InterventionType))
    note: Mapped[str | None] = mapped_column(Text, nullable=True)
    follow_up_date: Mapped[date | None] = mapped_column(Date, nullable=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc)
    )
