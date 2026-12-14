"""外部学习平台：目录校验、学生自建平台、平台卡列表与管理端维护。

学习记录仍写 /api/study-room/sessions；计划任务通过 platform_id + metric 引用平台。
"""
from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user, require_role
from app.models.external_platform import ExternalPlatform
from app.models.user import User, UserRole
from app.services.platform_catalog import (
    CATEGORY_LABELS,
    METRIC_LABELS,
    match_spec,
    normalize_url,
    parse_metrics,
    platform_specs,
    spec_metrics,
)

router = APIRouter(tags=["external-platform"])


class PlatformIn(BaseModel):
    name: str = Field(min_length=1, max_length=100)
    domain: str | None = Field(default=None, max_length=200)
    logo_url: str | None = Field(default=None, max_length=500)
    category: str = Field(default="other", max_length=30)
    deep_link: str = Field(min_length=1, max_length=500)
    description: str | None = None
    requires_login: bool = False
    enabled: bool = True
    sort_order: int = 0
    connector_key: str | None = Field(default=None, max_length=50)
    data_mode: str | None = Field(default=None, max_length=20)
    #: 逗号串：minutes,count,score,progress,times；不传则保持原值
    metrics: str | None = Field(default=None, max_length=120)


class UrlCheckIn(BaseModel):
    url: str = Field(min_length=1, max_length=1000)


class StudentPlatformIn(BaseModel):
    url: str = Field(min_length=1, max_length=1000)
    name: str | None = Field(default=None, max_length=100)
    allow_manual: bool = False


def _serialize(row: ExternalPlatform) -> dict:
    return {
        "id": row.id,
        "name": row.name,
        "domain": row.domain,
        "logo_url": row.logo_url,
        "category": row.category,
        "deep_link": row.deep_link,
        "description": row.description,
        "requires_login": row.requires_login,
        "enabled": row.enabled,
        "sort_order": row.sort_order,
        "owner_id": row.owner_id,
        "connector_key": row.connector_key,
        "data_mode": row.data_mode or "manual",
        "metrics": parse_metrics(row.metrics),
        "is_custom": row.is_custom,
        "source": "student" if row.owner_id else "system",
    }


def _spec_out(spec: dict) -> dict:
    return {
        "key": spec["key"],
        "name": spec["name"],
        "category": spec["category"],
        "category_label": CATEGORY_LABELS.get(spec["category"], "综合"),
        "domains": list(spec["domains"]),
        "deep_link": spec["deep_link"],
        "metrics": spec_metrics(spec),
        "metric_labels": [METRIC_LABELS[m] for m in spec_metrics(spec)],
        "data_mode": spec.get("data_mode", "manual"),
        "description": spec.get("description"),
    }


def _visible_platforms(db: Session, user: User):
    return db.query(ExternalPlatform).filter(
        (ExternalPlatform.owner_id.is_(None)) | (ExternalPlatform.owner_id == user.id)
    )


def _match_existing(db: Session, user: User, host: str) -> ExternalPlatform | None:
    """先按域名匹配系统平台/自己的平台，避免重复建同一平台。"""
    from app.services.platform_catalog import host_matches

    rows = _visible_platforms(db, user).order_by(
        ExternalPlatform.owner_id.is_(None).desc(),
        ExternalPlatform.sort_order.asc(),
        ExternalPlatform.id.asc(),
    ).all()
    for row in rows:
        if row.enabled and host_matches(host, row.domain):
            return row
    return None


def _match_student_row(db: Session, user: User, host: str, name: str | None) -> ExternalPlatform | None:
    rows = db.query(ExternalPlatform).filter(ExternalPlatform.owner_id == user.id).all()
    from app.services.platform_catalog import host_matches

    for row in rows:
        if host_matches(host, row.domain):
            return row
        if name and row.name == name:
            return row
    return None


@router.get("/api/platforms/catalog")
def catalog(_: User = Depends(get_current_user)):
    """支持的平台接入目录（学生“添加平台”面板与帮助说明共用）。"""
    return {
        "metrics": [{"key": k, "label": v} for k, v in METRIC_LABELS.items()],
        "categories": [{"key": k, "label": v} for k, v in CATEGORY_LABELS.items()],
        "platforms": [_spec_out(spec) for spec in platform_specs()],
    }


@router.post("/api/platforms/validate")
def validate_platform_url(
    payload: UrlCheckIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """校验学生粘贴的网址是否支持，不落库。"""
    normalized, host, error = normalize_url(payload.url)
    if error or not normalized or not host:
        return {
            "supported": False,
            "normalized_url": None,
            "match_type": None,
            "reason": error or "网址格式不正确",
            "can_add_manual": False,
        }
    existing = _match_existing(db, current_user, host)
    if existing:
        return {
            "supported": True,
            "normalized_url": normalized,
            "match_type": "existing",
            "reason": "平台已收录，可直接使用",
            "can_add_manual": False,
            "matched_platform": _serialize(existing),
            "metrics": parse_metrics(existing.metrics),
        }
    spec = match_spec(host)
    if spec:
        return {
            "supported": True,
            "normalized_url": normalized,
            "match_type": "catalog",
            "reason": "目录已支持该平台，可添加后使用",
            "can_add_manual": False,
            "spec": _spec_out(spec),
            "metrics": spec_metrics(spec),
        }
    return {
        "supported": False,
        "normalized_url": normalized,
        "match_type": None,
        "reason": "目录暂未收录该平台，可添加为自定义平台并手动记录",
        "can_add_manual": True,
        "metrics": ["minutes", "count", "score", "times"],
    }


@router.post("/api/platforms")
def add_my_platform(
    payload: StudentPlatformIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """学生添加平台：已收录直接复用；目录命中建个人平台；未收录可建自定义平台。"""
    normalized, host, error = normalize_url(payload.url)
    if error or not normalized or not host:
        raise HTTPException(status_code=400, detail=error or "网址格式不正确")

    existing = _match_existing(db, current_user, host)
    if existing:
        return _serialize(existing)

    spec = match_spec(host)
    if spec:
        # 名称全局唯一：系统里已有同名平台时直接复用；同名个人平台不能给别的学生用
        same_name = db.query(ExternalPlatform).filter(ExternalPlatform.name == spec["name"]).first()
        if same_name:
            if same_name.owner_id == current_user.id:
                if not same_name.enabled:
                    same_name.enabled = True
                    db.commit()
                    db.refresh(same_name)
                return _serialize(same_name)
            if not same_name.enabled:
                raise HTTPException(status_code=400, detail="该平台已停用，请联系管理员")
            if same_name.owner_id is None:
                return _serialize(same_name)
            raise HTTPException(status_code=409, detail="该平台名称已被其他学生占用，请联系管理员")
        row = _match_student_row(db, current_user, host, spec["name"])
        if row:
            row.enabled = True
            row.deep_link = row.deep_link or normalized
            db.commit()
            db.refresh(row)
            return _serialize(row)
        row = ExternalPlatform(
            name=spec["name"],
            domain=host,
            category=spec["category"],
            deep_link=spec["deep_link"],
            description=spec.get("description"),
            requires_login=True,
            enabled=True,
            sort_order=900,
            owner_id=current_user.id,
            connector_key=spec["key"],
            data_mode=spec.get("data_mode", "manual"),
            metrics=",".join(spec_metrics(spec)),
            is_custom=False,
        )
        db.add(row)
        db.commit()
        db.refresh(row)
        return _serialize(row)

    if not payload.allow_manual:
        raise HTTPException(
            status_code=400,
            detail="目录暂未收录该平台；如需手动记录，请勾选“作为自定义平台”",
        )
    name = (payload.name or "").strip() or host
    if len(name) > 100:
        name = name[:100]
    same = db.query(ExternalPlatform).filter(ExternalPlatform.name == name).first()
    if same:
        raise HTTPException(status_code=400, detail="平台名称已存在，请换一个名称")
    row = _match_student_row(db, current_user, host, None)
    if row:
        row.enabled = True
        db.commit()
        db.refresh(row)
        return _serialize(row)
    row = ExternalPlatform(
        name=name,
        domain=host,
        category="other",
        deep_link=normalized,
        description="学生自建平台，手动回填学习记录",
        requires_login=False,
        enabled=True,
        sort_order=910,
        owner_id=current_user.id,
        connector_key=None,
        data_mode="manual",
        metrics="minutes,count,score,times",
        is_custom=True,
    )
    db.add(row)
    db.commit()
    db.refresh(row)
    return _serialize(row)


@router.get("/api/platforms")
def list_platforms(
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    rows = (
        _visible_platforms(db, current_user)
        .filter(ExternalPlatform.enabled.is_(True))
        .order_by(ExternalPlatform.sort_order.asc(), ExternalPlatform.id.asc())
        .all()
    )
    return [_serialize(row) for row in rows]


@router.delete("/api/platforms/{platform_id}")
def delete_my_platform(
    platform_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    row = db.get(ExternalPlatform, platform_id)
    if not row or row.owner_id != current_user.id:
        raise HTTPException(status_code=404, detail="平台不存在或不可删除")
    # 软停用：历史学习记录里仍然保留 platform_id，周报还能显示平台名
    row.enabled = False
    db.commit()
    return {"ok": True}


@router.get("/api/admin/platforms")
def admin_list_platforms(
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    rows = (
        db.query(ExternalPlatform)
        .order_by(ExternalPlatform.sort_order.asc(), ExternalPlatform.id.asc())
        .all()
    )
    return [_serialize(row) for row in rows]


@router.post("/api/admin/platforms")
def admin_create_platform(
    payload: PlatformIn,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    exists = db.query(ExternalPlatform).filter(ExternalPlatform.name == payload.name.strip()).first()
    if exists:
        raise HTTPException(status_code=400, detail="平台名称已存在")
    data = payload.model_dump()
    data["name"] = data["name"].strip()
    data["data_mode"] = data["data_mode"] or "manual"
    data["metrics"] = ",".join(parse_metrics(payload.metrics or "minutes"))
    row = ExternalPlatform(**data, owner_id=None, is_custom=False)
    db.add(row)
    db.commit()
    db.refresh(row)
    return _serialize(row)


@router.put("/api/admin/platforms/{platform_id}")
def admin_update_platform(
    platform_id: int,
    payload: PlatformIn,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    row = db.get(ExternalPlatform, platform_id)
    if not row:
        raise HTTPException(status_code=404, detail="平台不存在")
    data = payload.model_dump()
    name = data["name"].strip()
    dup = db.query(ExternalPlatform).filter(
        ExternalPlatform.name == name, ExternalPlatform.id != platform_id
    ).first()
    if dup:
        raise HTTPException(status_code=400, detail="平台名称已存在")
    data["name"] = name
    # 管理端表单暂未暴露接入格式字段：不传就保留原值，避免编辑平台时把能力清空
    for optional in ("connector_key", "data_mode", "metrics"):
        if data.get(optional) is None:
            data.pop(optional, None)
    if "metrics" in data:
        data["metrics"] = ",".join(parse_metrics(data["metrics"]))
    for key, value in data.items():
        setattr(row, key, value)
    db.commit()
    db.refresh(row)
    return _serialize(row)


@router.delete("/api/admin/platforms/{platform_id}")
def admin_delete_platform(
    platform_id: int,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    row = db.get(ExternalPlatform, platform_id)
    if not row:
        raise HTTPException(status_code=404, detail="平台不存在")
    db.delete(row)
    db.commit()
    return {"ok": True}
