from datetime import datetime, timezone
from sqlalchemy import String, Integer, Boolean, DateTime
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class School(Base):
    """学校目录（阶段三）：多学校注册、资讯源归属维度。"""

    __tablename__ = "schools"

    id: Mapped[int] = mapped_column(primary_key=True)
    name: Mapped[str] = mapped_column(String(100), unique=True, comment="学校名称")
    code: Mapped[str] = mapped_column(String(40), unique=True, comment="学校代码")
    province: Mapped[str | None] = mapped_column(String(40), default=None)
    city: Mapped[str | None] = mapped_column(String(40), default=None)
    status: Mapped[str] = mapped_column(String(20), default="active", comment="active/disabled")
    is_builtin: Mapped[bool] = mapped_column(Boolean, default=False, comment="内置学校")
    sort_order: Mapped[int] = mapped_column(Integer, default=0)
    website_url: Mapped[str | None] = mapped_column(String(500), default=None, comment="学校官网首页 URL（通用资讯解析入口）")
    news_url: Mapped[str | None] = mapped_column(String(500), default=None, comment="学校资讯/公告列表页 URL，空则直抓首页")
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc), onupdate=datetime.now)
