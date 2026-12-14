"""培养方案：按「专业 + 入学年级 + 版本」维护，班级只作为开课/成绩投递单位。"""
from datetime import datetime

from sqlalchemy import (
    Boolean,
    DateTime,
    Float,
    ForeignKey,
    Index,
    Integer,
    String,
    UniqueConstraint,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.core.database import Base


class CurriculumPlan(Base):
    __tablename__ = "curriculum_plans"
    __table_args__ = (
        UniqueConstraint("major_id", "enroll_year", "version", name="uq_curriculum_plan"),
        Index("ix_curriculum_plans_major_year", "major_id", "enroll_year"),
    )

    id: Mapped[int] = mapped_column(primary_key=True)
    major_id: Mapped[int] = mapped_column(ForeignKey("majors.id"), index=True)
    enroll_year: Mapped[int] = mapped_column(Integer, index=True)
    name: Mapped[str] = mapped_column(String(100))
    version: Mapped[str] = mapped_column(String(20), default="v1")

    total_credits: Mapped[float] = mapped_column(Float, default=0)
    required_credits: Mapped[float | None] = mapped_column(Float, default=None)
    elective_credits: Mapped[float | None] = mapped_column(Float, default=None)
    practice_credits: Mapped[float | None] = mapped_column(Float, default=None)

    #: draft / published / archived
    status: Mapped[str] = mapped_column(String(20), default="draft", index=True)
    published_at: Mapped[datetime | None] = mapped_column(DateTime, default=None)
    created_by: Mapped[int | None] = mapped_column(Integer, default=None)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.now)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=datetime.now, onupdate=datetime.now
    )

    items = relationship(
        "CurriculumPlanItem",
        back_populates="plan",
        cascade="all, delete-orphan",
        order_by="CurriculumPlanItem.sort_order",
    )


class CurriculumPlanItem(Base):
    __tablename__ = "curriculum_plan_items"
    __table_args__ = (
        UniqueConstraint("plan_id", "course_name", name="uq_curriculum_plan_item"),
        Index("ix_curriculum_items_plan_term", "plan_id", "suggested_term"),
        Index("ix_curriculum_items_plan_type", "plan_id", "course_type"),
    )

    id: Mapped[int] = mapped_column(primary_key=True)
    plan_id: Mapped[int] = mapped_column(
        ForeignKey("curriculum_plans.id", ondelete="CASCADE"), index=True
    )
    course_code: Mapped[str | None] = mapped_column(String(30), default=None)
    course_name: Mapped[str] = mapped_column(String(100))
    #: required / elective / practice / general
    course_type: Mapped[str] = mapped_column(String(20), default="required", index=True)
    requirement_group: Mapped[str | None] = mapped_column(String(50), default=None)
    credit: Mapped[float] = mapped_column(Float, default=0)
    suggested_term: Mapped[int | None] = mapped_column(Integer, default=None)
    is_practice: Mapped[bool] = mapped_column(Boolean, default=False)
    note: Mapped[str | None] = mapped_column(String(200), default=None)
    sort_order: Mapped[int] = mapped_column(Integer, default=0)

    plan = relationship("CurriculumPlan", back_populates="items")
