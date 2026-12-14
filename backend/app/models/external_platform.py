"""外部学习平台：平台卡 + 深链 + 手动补录学习记录。"""
from datetime import datetime

from sqlalchemy import Boolean, DateTime, Integer, String, Text
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class ExternalPlatform(Base):
    __tablename__ = "external_platforms"

    id: Mapped[int] = mapped_column(primary_key=True)
    name: Mapped[str] = mapped_column(String(100), unique=True)
    domain: Mapped[str | None] = mapped_column(String(200), default=None)
    logo_url: Mapped[str | None] = mapped_column(String(500), default=None)
    #: mooc / coding / english / exam / task / other
    category: Mapped[str] = mapped_column(String(30), default="other", index=True)
    deep_link: Mapped[str] = mapped_column(String(500))
    description: Mapped[str | None] = mapped_column(Text, default=None)
    requires_login: Mapped[bool] = mapped_column(Boolean, default=False)
    enabled: Mapped[bool] = mapped_column(Boolean, default=True, index=True)
    sort_order: Mapped[int] = mapped_column(Integer, default=0)
    # ---- 学生自建与接入格式 ----
    #: null=系统平台；非空=该学生添加的个人平台
    owner_id: Mapped[int | None] = mapped_column(Integer, default=None, index=True)
    #: platform_catalog 中的稳定 key
    connector_key: Mapped[str | None] = mapped_column(String(50), default=None)
    #: manual=深链+手动回填；api=预留自动同步
    data_mode: Mapped[str] = mapped_column(String(20), default="manual")
    #: 可回填的指标，逗号串：minutes,count,score,progress,times
    metrics: Mapped[str] = mapped_column(String(120), default="minutes")
    #: 是否为目录未收录、学生自定义的平台
    is_custom: Mapped[bool] = mapped_column(Boolean, default=False)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=datetime.now)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=datetime.now, onupdate=datetime.now
    )
