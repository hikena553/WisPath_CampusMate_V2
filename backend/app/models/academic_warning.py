"""学业预警台账：成绩驱动的预警只在这里沉淀，不混用心理危机表。"""
from datetime import datetime

from sqlalchemy import DateTime, Integer, String, Text, UniqueConstraint
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class AcademicWarning(Base):
    __tablename__ = "academic_warnings"
    __table_args__ = (
        UniqueConstraint(
            "student_id",
            "rule_code",
            "semester",
            "course_name",
            name="uq_academic_warning",
        ),
    )

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    #: fail_course / fail_count / gpa_low / gpa_drop
    rule_code: Mapped[str] = mapped_column(String(50), index=True)
    #: mild / moderate / severe
    severity: Mapped[str] = mapped_column(String(20), default="moderate", index=True)
    #: pending / following / closed / dismissed
    status: Mapped[str] = mapped_column(String(20), default="pending", index=True)
    semester: Mapped[str] = mapped_column(String(20), default="", index=True)
    #: 单科规则用课程名；学期级规则为空串（避免 MySQL NULL 唯一键失效）
    course_name: Mapped[str] = mapped_column(String(100), default="")
    #: 当时分数/GPA/上一学期 GPA/挂科门数等快照，JSON 字符串
    metric_json: Mapped[str | None] = mapped_column(Text, default=None)
    title: Mapped[str] = mapped_column(String(200), default="")
    detail: Mapped[str | None] = mapped_column(Text, default=None)

    first_detected_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.now)
    last_evaluated_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.now)
    notified_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    student_ack_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    closed_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    closed_by: Mapped[int | None] = mapped_column(Integer, default=None)
    care_event_id: Mapped[int | None] = mapped_column(Integer, default=None)
    teacher_task_id: Mapped[int | None] = mapped_column(Integer, default=None)
    resolution_note: Mapped[str | None] = mapped_column(Text, default=None)

    created_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.now)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=datetime.now, onupdate=datetime.now
    )
