"""外部资讯中心：AI 论文 / 开源项目榜 / 智能体榜 / 权威要闻 / AI 行业 / 国产模型
数据源落库(feed_sources)，运行时动态管理（增删/启停）；抓取按库中启用的源动态执行。
"""
import time
from urllib.parse import urlparse

from fastapi import APIRouter, Depends, Query, HTTPException
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user, require_role
from app.models.user import User, UserRole
from app.models.feed import ExternalFeedItem, FeedSource

router = APIRouter(prefix="/api/feeds", tags=["外部资讯"])

ALLOWED_TYPES = ("papers", "agents", "opensource", "news", "ai_news", "rankings", "cn_ai", "career", "gig")
ALLOWED_KINDS = ("rss", "html", "arxiv", "github", "gitee", "lmarena")

_last_refresh: dict[str, float] = {}
REFRESH_COOLDOWN = 60  # 秒，冷却期内拒绝手动刷新，避免触发源站限流


class FeedSourceCreate(BaseModel):
    name: str = Field(..., min_length=1, max_length=100)
    kind: str = Field(..., pattern="^(rss|html|arxiv|github|gitee|lmarena)$")
    source_type: str = Field(..., pattern="^(papers|agents|opensource|news|ai_news|rankings|cn_ai|career|gig)$")
    url: str = Field(..., min_length=5, max_length=700)
    # 阶段三：归属学校（空 / 0 = 通用源）
    school_id: int | None = None
    query: str | None = Field(None, max_length=500)
    base_url: str | None = Field(None, max_length=300)
    filter_kw: list[str] | None = None
    date_only: bool = False
    per_page: int = Field(10, ge=1, le=50)


class FeedSourceUpdate(BaseModel):
    name: str | None = Field(None, min_length=1, max_length=100)
    enabled: bool | None = None
    url: str | None = Field(None, min_length=5, max_length=700)
    query: str | None = Field(None, max_length=500)
    base_url: str | None = Field(None, max_length=300)
    filter_kw: list[str] | None = None
    date_only: bool | None = None
    per_page: int | None = Field(None, ge=1, le=50)
    # 阶段三：归属学校，显式传 null 表示回退为通用源
    school_id: int | None = None


def _src_to_dict(s: FeedSource) -> dict:
    return {
        "id": s.id,
        "name": s.name,
        "kind": s.kind,
        "source_type": s.source_type,
        "url": s.url,
        "query": s.query,
        "base_url": s.base_url,
        "filter_kw": s.filter_kw or [],
        "date_only": s.date_only,
        "per_page": s.per_page,
        "is_builtin": s.is_builtin,
        "enabled": s.enabled,
        "sort_order": s.sort_order,
        # 阶段三：稳定去重标识与学校归属（与 Java sourceOut 对齐）
        "feed_key": s.feed_key,
        "school_id": s.school_id,
        "school_name": s.school_name,
    }


def _item_to_dict(it: ExternalFeedItem) -> dict:
    return {
        "id": it.id,
        "source_type": it.source_type,
        "feed_key": it.feed_key,
        "title": it.title,
        "summary": it.summary,
        "link": it.link,
        "author": it.author,
        "source_name": it.source_name,
        "is_highlight": it.is_highlight,
        "meta": it.meta or {},
        "published_at": it.published_at.isoformat() if it.published_at else None,
    }


@router.get("")
def list_feeds(
    source_type: str = Query("all", description="papers/agents/opensource/news/ai_news/rankings/cn_ai 或 all"),
    account_id: int | None = Query(None, description="按资讯账号（管理端画布二级节点）过滤，缺省不过滤"),
    limit: int = Query(20, ge=1, le=50),
    q: str = Query("", max_length=60),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """按分类 / 资讯账号返回最新外部资讯（新→旧）。"""
    query = db.query(ExternalFeedItem)
    if current_user.role != UserRole.ADMIN:
        query = query.filter(ExternalFeedItem.review_status == "approved")
    if account_id is not None:
        # 账号口径：仅保留「账号已接入资讯站 + 连接线启用 + 资讯源启用」的内容，
        # 与后端自动发帖 / 抓取使用的同一套连接关系保持一致
        from app.services import media_account_service

        pair = media_account_service.visible_account(db, account_id)
        if not pair:
            return []
        account = pair[0]
        feed_keys = media_account_service.account_feed_keys(db, account)
        if feed_keys == set():
            return []
        if feed_keys:
            query = query.filter(ExternalFeedItem.feed_key.in_(feed_keys))
        if account.content_scope:
            query = query.filter(ExternalFeedItem.source_type.in_(account.content_scope))
    if source_type in ALLOWED_TYPES:
        query = query.filter(ExternalFeedItem.source_type == source_type)
    elif source_type != "all":
        raise HTTPException(400, "不支持的资讯类型")
    kw = q.strip()
    if kw:
        like = f"%{kw}%"
        query = query.filter(ExternalFeedItem.title.like(like) | ExternalFeedItem.summary.like(like))
    rows = query.order_by(
        ExternalFeedItem.is_highlight.desc(),
        ExternalFeedItem.published_at.desc(),
        ExternalFeedItem.id.desc(),
    ).limit(limit).all()
    return [_item_to_dict(r) for r in rows]


@router.get("/accounts")
def list_feed_accounts(
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """移动端资讯分类：由管理端画布上的二级资讯账号自动生成（启用 + 已接入资讯站）。"""
    from app.services import media_account_service

    return media_account_service.list_visible_accounts(db)


@router.post("/refresh")
def refresh_feeds(
    source_type: str = Query("all", description="仅刷新某类，或 all"),
    db: Session = Depends(get_db),
    current_user: User = Depends(require_role(UserRole.ADMIN)),
):
    """手动触发抓取（60 秒冷却）。返回统计。"""
    key = source_type if source_type in ALLOWED_TYPES else "all"
    now = time.time()
    if now - _last_refresh.get(key, 0) < REFRESH_COOLDOWN:
        remain = int(REFRESH_COOLDOWN - (now - _last_refresh.get(key, 0)))
        raise HTTPException(429, f"刷新太频繁，请 {remain} 秒后再试")
    _last_refresh[key] = now

    from app.services.feed_ingest import ingest_all
    stats = ingest_all(only=key if key != "all" else None)
    return stats


# ==================== 数据源动态管理 ====================

@router.get("/sources")
def list_sources(
    source_type: str = Query("all"),
    db: Session = Depends(get_db),
    current_user: User = Depends(require_role(UserRole.ADMIN)),
):
    """列出所有资讯源（含启停状态），供前端管理。"""
    q = db.query(FeedSource).order_by(FeedSource.sort_order, FeedSource.id)
    if source_type in ALLOWED_TYPES:
        q = q.filter(FeedSource.source_type == source_type)
    return [_src_to_dict(s) for s in q.all()]


@router.post("/sources")
def create_source(
    body: FeedSourceCreate,
    db: Session = Depends(get_db),
    current_user: User = Depends(require_role(UserRole.ADMIN)),
):
    """新增自定义资讯源（rss/html 通用；API 类源由内置预设覆盖）。"""
    host = urlparse(body.url).hostname
    if not host:
        raise HTTPException(400, "URL 无效，缺少域名")
    from app.services.feed_ingest import validate_source_url
    try:
        validate_source_url(body.url)
    except ValueError as exc:
        raise HTTPException(400, str(exc))
    dup = (db.query(FeedSource)
           .filter(FeedSource.kind == body.kind, FeedSource.url == body.url)
           .first())
    if dup:
        raise HTTPException(409, "相同 URL 已存在")
    src = FeedSource(
        name=body.name, kind=body.kind, source_type=body.source_type,
        url=body.url, query=body.query, base_url=body.base_url,
        filter_kw=body.filter_kw or [], date_only=body.date_only,
        per_page=body.per_page, is_builtin=False, enabled=True,
        school_id=body.school_id or None,
    )
    db.add(src)
    db.commit()
    db.refresh(src)
    # 阶段三：新建即回写稳定 feed_key（域名_源ID），与 Java createSource 同口径
    key_base = (host or "source").replace(".", "_").replace(":", "_")
    key_suffix = f"_{src.id}"
    if len(key_base) + len(key_suffix) > 50:
        key_base = key_base[: 50 - len(key_suffix)]
    src.feed_key = key_base + key_suffix
    db.commit()
    db.refresh(src)
    return _src_to_dict(src)


@router.patch("/sources/{source_id}")
def update_source(
    source_id: int,
    body: FeedSourceUpdate,
    db: Session = Depends(get_db),
    current_user: User = Depends(require_role(UserRole.ADMIN)),
):
    """启停 / 编辑资讯源。"""
    src = db.query(FeedSource).filter(FeedSource.id == source_id).first()
    if not src:
        raise HTTPException(404, "资讯源不存在")
    if body.name is not None:
        src.name = body.name
    if body.enabled is not None:
        src.enabled = body.enabled
    if body.url is not None:
        from app.services.feed_ingest import validate_source_url
        try:
            validate_source_url(body.url)
        except ValueError as exc:
            raise HTTPException(400, str(exc))
        src.url = body.url
    if body.query is not None:
        src.query = body.query
    if body.base_url is not None:
        src.base_url = body.base_url
    if body.filter_kw is not None:
        src.filter_kw = body.filter_kw
    if body.date_only is not None:
        src.date_only = body.date_only
    if body.per_page is not None:
        src.per_page = body.per_page
    if "school_id" in body.model_fields_set:
        # 显式传 null 回退为通用源
        src.school_id = body.school_id or None
    db.commit()
    db.refresh(src)
    return _src_to_dict(src)


@router.delete("/sources/{source_id}")
def delete_source(
    source_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(require_role(UserRole.ADMIN)),
):
    """删除资讯源（内置预设源仅可启停，不可删除）。"""
    src = db.query(FeedSource).filter(FeedSource.id == source_id).first()
    if not src:
        raise HTTPException(404, "资讯源不存在")
    if src.is_builtin:
        raise HTTPException(403, "内置预设源不可删除，可停用")
    db.delete(src)
    db.commit()
    return {"ok": True}