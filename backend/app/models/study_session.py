from datetime import date, datetime, timezone
from sqlalchemy import String, Date, Integer, Boolean, DateTime, Index
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class StudySession(Base):
    """自习室专注记录（番茄钟）：一次专注结束后落一条，用于今日/历史时长统计。

    study_date 由服务端按 Asia/Shanghai 本地日写入，跨时区查询口径与打卡一致。
    """

    __tablename__ = "study_sessions"
    __table_args__ = (
        Index("ix_study_sessions_student_date_mode", "student_id", "study_date", "mode"),
        Index("ix_study_sessions_student_task_date", "student_id", "task_id", "study_date"),
    )

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    mode: Mapped[str] = mapped_column(String(20), default="focus", comment="focus/short_break/long_break")
    task_title: Mapped[str | None] = mapped_column(String(200), comment="本次专注的学习内容")
    planned_minutes: Mapped[int] = mapped_column(Integer, default=25, comment="计划时长")
    actual_minutes: Mapped[int] = mapped_column(Integer, default=0, comment="实际专注分钟数")
    completed: Mapped[bool] = mapped_column(Boolean, default=True, comment="是否走完整个番茄钟")
    study_date: Mapped[date] = mapped_column(Date, index=True, comment="本地日")
    started_at: Mapped[datetime | None] = mapped_column(DateTime, default=None, comment="UTC")
    ended_at: Mapped[datetime | None] = mapped_column(DateTime, default=None, comment="UTC")
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc).replace(tzinfo=None))
    # ---- 第二批：番茄钟任务关联 / 外部平台 / 幂等 ----
    plan_id: Mapped[int | None] = mapped_column(Integer, default=None, index=True)
    task_id: Mapped[int | None] = mapped_column(Integer, default=None, index=True)
    tag: Mapped[str | None] = mapped_column(String(50), default=None)
    #: timer=自习室计时 / manual=手动补录 / external=外部平台导入
    source: Mapped[str] = mapped_column(String(20), default="timer")
    platform_id: Mapped[int | None] = mapped_column(Integer, default=None, index=True)
    strict: Mapped[bool] = mapped_column(Boolean, default=False)
    interrupted: Mapped[bool] = mapped_column(Boolean, default=False)
    client_session_id: Mapped[str | None] = mapped_column(String(64), unique=True, default=None)
    checkin_id: Mapped[int | None] = mapped_column(Integer, default=None)
