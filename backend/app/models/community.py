from datetime import datetime, timezone
import sqlalchemy as sa
from sqlalchemy import Boolean, String, Text, Integer, DateTime, ForeignKey, UniqueConstraint
from sqlalchemy.orm import Mapped, mapped_column

from app.core.database import Base


class CommunityCircle(Base):
    """贴吧式学习圈子：圈主 + 成员 + 圈内帖子。"""

    __tablename__ = "community_circles"

    id: Mapped[int] = mapped_column(primary_key=True)
    name: Mapped[str] = mapped_column(String(60), unique=True)
    description: Mapped[str | None] = mapped_column(Text, default=None)
    category: Mapped[str] = mapped_column(String(20), default="学习")
    owner_id: Mapped[int] = mapped_column(index=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))


class CommunityCircleMember(Base):
    __tablename__ = "community_circle_members"
    __table_args__ = (UniqueConstraint("circle_id", "user_id", name="uq_circle_member"),)

    id: Mapped[int] = mapped_column(primary_key=True)
    circle_id: Mapped[int] = mapped_column(ForeignKey("community_circles.id"), index=True)
    user_id: Mapped[int] = mapped_column(index=True)
    role: Mapped[str] = mapped_column(String(20), default="member")  # owner/member
    joined_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))


class CommunityPost(Base):
    """交流社区帖子"""

    __tablename__ = "community_posts"

    id: Mapped[int] = mapped_column(primary_key=True)
    student_id: Mapped[int] = mapped_column(index=True)
    circle_id: Mapped[int | None] = mapped_column(ForeignKey("community_circles.id"), index=True, default=None)
    category: Mapped[str] = mapped_column(String(20), default="分享", index=True)  # 技术/提问/分享/求助
    title: Mapped[str] = mapped_column(String(200))
    content: Mapped[str] = mapped_column(Text)
    cover_text: Mapped[str | None] = mapped_column(
        String(120), default=None, comment="文字封面自定义文案；为空时取正文首段"
    )
    images: Mapped[str | None] = mapped_column(Text, default=None, comment="配图 URL JSON 数组，最多 9 张")
    summary: Mapped[str | None] = mapped_column(
        String(640), default=None, comment="预生成摘要（抓原文生成或本地抽取，列表/详情直接读库）"
    )
    summary_ai: Mapped[bool] = mapped_column(
        Boolean, default=False, server_default=sa.text("0"), comment="摘要是否由 AI 生成"
    )
    shared_from_type: Mapped[str | None] = mapped_column(String(20), default=None, comment="分享来源：checkin/growth/plan")
    shared_from_id: Mapped[int | None] = mapped_column(Integer, default=None, index=True, comment="分享来源对象 id")
    view_count: Mapped[int] = mapped_column(Integer, default=0)
    like_count: Mapped[int] = mapped_column(Integer, default=0)
    comment_count: Mapped[int] = mapped_column(Integer, default=0)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc), onupdate=datetime.now)


class CommunityComment(Base):
    """帖子评论"""

    __tablename__ = "community_comments"

    id: Mapped[int] = mapped_column(primary_key=True)
    post_id: Mapped[int] = mapped_column(ForeignKey("community_posts.id"), index=True)
    student_id: Mapped[int] = mapped_column(index=True)
    content: Mapped[str] = mapped_column(Text)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))


class CommunityLike(Base):
    """帖子点赞"""

    __tablename__ = "community_likes"
    __table_args__ = (UniqueConstraint("post_id", "student_id", name="uq_post_student"),)

    id: Mapped[int] = mapped_column(primary_key=True)
    post_id: Mapped[int] = mapped_column(ForeignKey("community_posts.id"), index=True)
    student_id: Mapped[int] = mapped_column(index=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=lambda: datetime.now(timezone.utc))