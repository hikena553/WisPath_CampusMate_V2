"""管理端 · 统一内容列表。

学生端「学习资源」页签同时展示手工维护的 StudyResource 与外部抓取的
ExternalFeedItem。管理端此前分成两个页面维护，本模块提供一个只读聚合
接口，把两类内容归一化成同一结构，供「内容管理 → 内容列表」按类型筛选
和分页查看；两类内容的增删改仍走各自的专用接口，不改变底层表结构。
"""
from __future__ import annotations

import html as html_lib
import re

from fastapi import APIRouter, Depends, HTTPException, Query
from sqlalchemy import func, literal, or_, select, union_all
from sqlalchemy.orm import Session

from app.api.admin.common import PaginatedResponse
from app.core.database import get_db
from app.core.deps import require_role
from app.models.feed import ExternalFeedItem
from app.models.study_resource import StudyResource
from app.models.user import User, UserRole
from app.services.content_summary import build_summary
from app.services.media_account_service import FEED_TYPE_LABELS

router = APIRouter(tags=["admin"])

CONTENT_TYPES = ("all", "study", "feed")
STUDY_STATUS_LABELS = {"published": "已发布", "draft": "草稿"}
FEED_STATUS_LABELS = {"approved": "已通过", "pending": "待审核", "rejected": "已驳回"}
STUDY_TYPE_LABELS = {"course": "课程", "document": "文档", "video": "视频", "link": "外链"}


def _iso(value) -> str | None:
    return value.isoformat() if value else None


def _clean_summary(text: str | None, limit: int = 300) -> str | None:
    """去掉摘要里的 HTML 标签/实体并压到约 300 字，避免详情页出现 <img> 或超长文本。"""
    if not text:
        return None
    text = re.sub(r"<[^>]+>", " ", text)
    text = html_lib.unescape(text)
    text = re.sub(r"\s+", " ", text).strip()
    if not text:
        return None
    if len(text) <= limit:
        return text
    head = text[:limit]
    cut = max(head.rfind("。"), head.rfind("！"), head.rfind("？"), head.rfind(". "))
    if cut >= limit - 60:
        head = head[: cut + 1]
    return head.rstrip("，,、；;：: ") + "…"


@router.get("/contents", response_model=PaginatedResponse)
def list_contents(
    content_type: str = Query("all", description="all/study/feed"),
    q: str = Query("", max_length=60),
    category: str | None = Query(None, max_length=30),
    page: int = Query(1, ge=1),
    page_size: int = Query(20, ge=1, le=100),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """统一内容列表：学习资源（study）+ 外部资讯（feed），按发布时间倒序分页。"""
    if content_type not in CONTENT_TYPES:
        content_type = "all"

    study = select(
        literal("study").label("content_type"),
        StudyResource.id.label("id"),
        StudyResource.title.label("title"),
        StudyResource.category.label("category"),
        StudyResource.description.label("summary"),
        StudyResource.description.label("description"),
        literal("学习资源库").label("source"),
        func.coalesce(StudyResource.file_url, StudyResource.link_url).label("link"),
        StudyResource.file_url.label("file_url"),
        StudyResource.link_url.label("link_url"),
        StudyResource.cover_url.label("cover_url"),
        StudyResource.status.label("status"),
        literal(False).label("is_highlight"),
        StudyResource.course_id.label("course_id"),
        StudyResource.resource_type.label("sub_type"),
        StudyResource.created_at.label("created_at"),
        StudyResource.created_at.label("published_at"),
        StudyResource.created_at.label("sort_at"),
    )
    feed = select(
        literal("feed").label("content_type"),
        ExternalFeedItem.id.label("id"),
        ExternalFeedItem.title.label("title"),
        ExternalFeedItem.source_type.label("category"),
        ExternalFeedItem.summary.label("summary"),
        literal(None).label("description"),
        func.coalesce(ExternalFeedItem.source_name, ExternalFeedItem.feed_key).label("source"),
        ExternalFeedItem.link.label("link"),
        literal(None).label("file_url"),
        literal(None).label("link_url"),
        literal(None).label("cover_url"),
        ExternalFeedItem.review_status.label("status"),
        ExternalFeedItem.is_highlight.label("is_highlight"),
        literal(None).label("course_id"),
        literal(None).label("sub_type"),
        ExternalFeedItem.created_at.label("created_at"),
        ExternalFeedItem.published_at.label("published_at"),
        func.coalesce(ExternalFeedItem.published_at, ExternalFeedItem.created_at).label("sort_at"),
    )

    kw = q.strip()
    if kw:
        like = f"%{kw}%"
        study = study.where(
            or_(StudyResource.title.like(like), StudyResource.description.like(like))
        )
        feed = feed.where(
            or_(ExternalFeedItem.title.like(like), ExternalFeedItem.summary.like(like))
        )

    if category:
        # 学习资源分类（专业课程/学习资料/…）与资讯 source_type（papers/news/…）取值不重叠，
        # 同时过滤即可；前端通常只在选定类型后传 category。
        study = study.where(StudyResource.category == category)
        feed = feed.where(ExternalFeedItem.source_type == category)

    selects = {"study": [study], "feed": [feed], "all": [study, feed]}[content_type]
    combined = union_all(*selects).subquery()

    total = db.execute(select(func.count()).select_from(combined)).scalar_one()
    total_pages = (total + page_size - 1) // page_size if total else 0
    rows = db.execute(
        select(combined)
        .order_by(combined.c.sort_at.desc(), combined.c.id.desc())
        .offset((page - 1) * page_size)
        .limit(page_size)
    ).mappings().all()

    items = []
    for row in rows:
        is_feed = row["content_type"] == "feed"
        items.append(
            {
                "content_type": row["content_type"],
                "id": row["id"],
                "title": row["title"],
                "category": row["category"],
                "category_label": (
                    FEED_TYPE_LABELS.get(row["category"], row["category"])
                    if is_feed
                    else row["category"]
                ),
                "summary": _clean_summary(row["summary"]),
                "description": row["description"],
                "source": row["source"],
                "link": row["link"],
                "file_url": row["file_url"],
                "link_url": row["link_url"],
                "cover_url": row["cover_url"],
                "status": row["status"],
                "status_label": (
                    FEED_STATUS_LABELS.get(row["status"], row["status"])
                    if is_feed
                    else STUDY_STATUS_LABELS.get(row["status"], row["status"])
                ),
                "is_highlight": bool(row["is_highlight"]),
                "course_id": row["course_id"],
                "sub_type": row["sub_type"],
                "sub_type_label": STUDY_TYPE_LABELS.get(row["sub_type"] or "", None),
                "created_at": _iso(row["created_at"]),
                "published_at": _iso(row["published_at"]),
            }
        )

    return PaginatedResponse(
        items=items,
        total=total,
        page=page,
        page_size=page_size,
        total_pages=total_pages,
    )


@router.post("/contents/{content_type}/{item_id}/summary")
def generate_content_summary(
    content_type: str,
    item_id: int,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """按需从原文提取约 300 字摘要，并回写 external_feed_items.summary 缓存。

    仅外部资讯需要补摘要；学习资源的简介由管理员手工维护。
    已存有足够长摘要时直接返回缓存，不再发起外网请求。
    """
    if content_type != "feed":
        raise HTTPException(status_code=400, detail="仅外部资讯支持自动提取摘要")
    item = db.query(ExternalFeedItem).filter(ExternalFeedItem.id == item_id).first()
    if not item:
        raise HTTPException(status_code=404, detail="资讯条目不存在")

    existing = _clean_summary(item.summary) or ""
    # 少于 220 字视为“摘要不足”，尝试从原文补到约 300 字
    if len(existing) >= 220:
        return {"summary": existing, "cached": True}

    summary = _clean_summary(build_summary(item.link)) or ""
    if not summary:
        if existing:
            return {"summary": existing, "cached": True}
        raise HTTPException(status_code=422, detail="未能从原文提取摘要，请打开原文查看")

    if len(summary) > len(existing):
        item.summary = summary
        db.commit()
        return {"summary": summary, "cached": False}
    return {"summary": existing or summary, "cached": True}