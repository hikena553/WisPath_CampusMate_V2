from datetime import datetime, date, timezone
from sqlalchemy import String, Text, Integer, Boolean, Enum as SAEnum, DateTime, Date, UniqueConstraint, text
from sqlalchemy.orm import Mapped, mapped_column
import enum

from app.core.database import Base


class UrgencyLevel(str, enum.Enum):
    NORMAL = "normal"
    IMPORTANT = "important"
    URGENT = "urgent"


class TeacherAnnouncement(Base):
    __tablename__ = "teacher_announcements"

    id: Mapped[int] = mapped_column(primary_key=True)
    teacher_id: Mapped[int] = mapped_column(Integer, index=True)
    title: Mapped[str] = mapped_column(String(200))
    content: Mapped[str] = mapped_column(Text)
    urgency: Mapped[UrgencyLevel] = mapped_column(SAEnum(UrgencyLevel), default=UrgencyLevel.NORMAL)
    attachment_url: Mapped[str | None] = mapped_column(String(500))
    class_group_id: Mapped[int | None] = mapped_column(
        Integer, index=True, default=None,
        comment="发布目标班级；NULL 表示发给名下全体学生（历史数据即为此语义）",
    )
    status: Mapped[str] = mapped_column(
        String(20), default="published", server_default="published", index=True,
        comment="published=已发布 / withdrawn=已撤回",
    )
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc), onupdate=lambda: datetime.now(timezone.utc))


class AnnouncementRead(Base):
    __tablename__ = "announcement_reads"
    __table_args__ = (UniqueConstraint("student_id", "announcement_id", name="uq_student_announcement"),)

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(Integer, index=True)
    announcement_id: Mapped[int] = mapped_column(Integer, index=True)
    read_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))


class TeacherSchedule(Base):
    __tablename__ = "teacher_schedules"

    id: Mapped[int] = mapped_column(primary_key=True)
    teacher_id: Mapped[int] = mapped_column(Integer, index=True)
    date: Mapped[date] = mapped_column(Date, index=True)
    content: Mapped[str] = mapped_column(String(500))
    urgency: Mapped[UrgencyLevel] = mapped_column(SAEnum(UrgencyLevel), default=UrgencyLevel.NORMAL, server_default=text("'NORMAL'"))
    completed: Mapped[bool] = mapped_column(Boolean, default=False, server_default=text("0"))
    completed_at: Mapped[datetime | None] = mapped_column(DateTime)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
