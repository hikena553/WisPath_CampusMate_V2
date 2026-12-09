"""学习资源：专业课程 / 学习资料 / 时政信息。

与知识库（RAG 语料）不同，这里是有明确分类、可收藏、可由管理员维护的资源条目。
"""
from datetime import datetime, timezone

from sqlalchemy import DateTime, ForeignKey, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class StudyResource(Base):
    __tablename__ = "study_resources"

    id: Mapped[int] = mapped_column(primary_key=True)
    title: Mapped[str] = mapped_column(String(200))
    # 专业课程 / 学习资料 / 时政信息
    category: Mapped[str] = mapped_column(String(30), index=True, default="学习资料")
    # course / document / video / link
    resource_type: Mapped[str] = mapped_column(String(20), default="link")
    course_id: Mapped[int | None] = mapped_column(ForeignKey("courses.id"), index=True, default=None)
    description: Mapped[str | None] = mapped_column(Text, default=None)
    file_url: Mapped[str | None] = mapped_column(String(700), default=None)
    link_url: Mapped[str | None] = mapped_column(String(700), default=None)
    cover_url: Mapped[str | None] = mapped_column(String(700), default=None)
    status: Mapped[str] = mapped_column(String(20), default="published", index=True)
    uploaded_by: Mapped[int | None] = mapped_column(Integer, default=None)
    created_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc)
    )