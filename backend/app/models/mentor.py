"""AI 成长导师场景配置：场景、提示词、知识分类、启停与版本。"""
from datetime import datetime, timezone

from sqlalchemy import Boolean, DateTime, ForeignKey, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class MentorScene(Base):
    __tablename__ = "mentor_scenes"

    id: Mapped[int] = mapped_column(primary_key=True)
    key: Mapped[str] = mapped_column(String(30), unique=True)
    title: Mapped[str] = mapped_column(String(50))
    description: Mapped[str | None] = mapped_column(String(120), default=None)
    glyph: Mapped[str] = mapped_column(String(4), default="导")
    color: Mapped[str] = mapped_column(String(20), default="#4d6bfe")
    tint: Mapped[str] = mapped_column(String(20), default="#eef2ff")
    prompt: Mapped[str] = mapped_column(Text)
    # 逗号分隔的知识分类，用于 RAG 提示（预留）
    knowledge_categories: Mapped[str | None] = mapped_column(String(300), default=None)
    enabled: Mapped[bool] = mapped_column(Boolean, default=True, index=True)
    sort_order: Mapped[int] = mapped_column(Integer, default=0)
    version: Mapped[int] = mapped_column(Integer, default=1)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=lambda: datetime.now(timezone.utc),
        onupdate=lambda: datetime.now(timezone.utc),
    )


class MentorPromptVersion(Base):
    __tablename__ = "mentor_prompt_versions"

    id: Mapped[int] = mapped_column(primary_key=True)
    scene_id: Mapped[int] = mapped_column(ForeignKey("mentor_scenes.id"), index=True)
    version: Mapped[int] = mapped_column(Integer, default=1)
    prompt: Mapped[str] = mapped_column(Text)
    created_by: Mapped[int | None] = mapped_column(Integer, default=None)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))