"""学习资源：专业课程 / 学习资料 / 时政信息（学生浏览 + 管理端维护）。"""
from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user, require_role
from app.models.academic import Course
from app.models.study_resource import StudyResource
from app.models.user import User, UserRole

router = APIRouter(prefix="/api", tags=["学习资源"])

CATEGORIES = ("专业课程", "学习资料", "行业资讯", "时政信息", "校园信息")
TYPES = ("course", "document", "video", "link")


class StudyResourceIn(BaseModel):
    title: str = Field(min_length=1, max_length=200)
    category: str = "学习资料"
    resource_type: str = "link"
    course_id: int | None = None
    description: str | None = None
    file_url: str | None = None
    link_url: str | None = None
    cover_url: str | None = None
    status: str = "published"


def _serialize(r: StudyResource) -> dict:
    return {
        "id": r.id,
        "title": r.title,
        "category": r.category,
        "resource_type": r.resource_type,
        "course_id": r.course_id,
        "description": r.description,
        "file_url": r.file_url,
        "link_url": r.link_url,
        "cover_url": r.cover_url,
        "status": r.status,
        "view_count": getattr(r, "view_count", 0) or 0,
        "download_count": getattr(r, "download_count", 0) or 0,
        "created_at": r.created_at.isoformat() if r.created_at else None,
        "updated_at": r.updated_at.isoformat() if getattr(r, "updated_at", None) else None,
    }


def _validate(payload: StudyResourceIn) -> None:
    if payload.category not in CATEGORIES:
        raise HTTPException(400, f"分类必须是：{'/'.join(CATEGORIES)}")
    if payload.resource_type not in TYPES:
        raise HTTPException(400, f"资源类型必须是：{'/'.join(TYPES)}")
    if not (payload.file_url or "").strip() and not (payload.link_url or "").strip():
        raise HTTPException(400, "文件地址或外链至少填一个")


@router.get("/resources/study")
def list_study_resources(
    category: str | None = Query(None),
    q: str | None = Query(None, max_length=50),
    limit: int = Query(50, ge=1, le=200),
    db: Session = Depends(get_db),
    user: User = Depends(get_current_user),
):
    query = db.query(StudyResource).filter(StudyResource.status == "published")
    if category and category in CATEGORIES:
        query = query.filter(StudyResource.category == category)
    if q:
        like = f"%{q.strip()}%"
        query = query.filter(
            StudyResource.title.like(like) | StudyResource.description.like(like)
        )
    rows = query.order_by(StudyResource.created_at.desc()).limit(limit).all()
    return [_serialize(r) for r in rows]


@router.get("/admin/study-resources")
def admin_list_study_resources(
    category: str | None = Query(None),
    db: Session = Depends(get_db),
    user: User = Depends(require_role(UserRole.ADMIN)),
):
    query = db.query(StudyResource)
    if category and category in CATEGORIES:
        query = query.filter(StudyResource.category == category)
    return [_serialize(r) for r in query.order_by(StudyResource.created_at.desc()).all()]


@router.post("/admin/study-resources")
def admin_create_study_resource(
    payload: StudyResourceIn,
    db: Session = Depends(get_db),
    user: User = Depends(require_role(UserRole.ADMIN)),
):
    _validate(payload)
    if payload.course_id and not db.get(Course, payload.course_id):
        raise HTTPException(404, "关联课程不存在")
    row = StudyResource(**payload.model_dump(), uploaded_by=user.id)
    db.add(row)
    db.commit()
    db.refresh(row)
    return _serialize(row)


@router.put("/admin/study-resources/{resource_id}")
def admin_update_study_resource(
    resource_id: int,
    payload: StudyResourceIn,
    db: Session = Depends(get_db),
    user: User = Depends(require_role(UserRole.ADMIN)),
):
    row = db.get(StudyResource, resource_id)
    if not row:
        raise HTTPException(404, "资源不存在")
    _validate(payload)
    if payload.course_id and not db.get(Course, payload.course_id):
        raise HTTPException(404, "关联课程不存在")
    for k, v in payload.model_dump().items():
        setattr(row, k, v)
    db.commit()
    db.refresh(row)
    return _serialize(row)


@router.delete("/admin/study-resources/{resource_id}")
def admin_delete_study_resource(
    resource_id: int,
    db: Session = Depends(get_db),
    user: User = Depends(require_role(UserRole.ADMIN)),
):
    row = db.get(StudyResource, resource_id)
    if not row:
        raise HTTPException(404, "资源不存在")
    db.delete(row)
    db.commit()
    return {"message": "已删除"}