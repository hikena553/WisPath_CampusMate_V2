"""管理端培养方案：方案维护、Excel 导入课程条目、发布与批量学分审计。"""
from __future__ import annotations

from datetime import datetime
from typing import Any

from fastapi import APIRouter, Depends, File, HTTPException, Query, UploadFile
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.api.admin.grades import _cell, _find_col, _norm, _read_rows, _to_float
from app.core.database import get_db
from app.core.deps import require_role
from app.models.academic import Major
from app.models.curriculum import CurriculumPlan, CurriculumPlanItem
from app.models.user import User, UserRole
from app.services import credit_audit

router = APIRouter(tags=["admin"])

VALID_TYPES = {"required", "elective", "practice", "general"}


class CurriculumPlanIn(BaseModel):
    major_id: int
    enroll_year: int = Field(ge=2000, le=2100)
    name: str = Field(min_length=1, max_length=100)
    version: str = Field(default="v1", max_length=20)
    total_credits: float = Field(default=0, ge=0, le=500)
    required_credits: float | None = Field(default=None, ge=0, le=500)
    elective_credits: float | None = Field(default=None, ge=0, le=500)
    practice_credits: float | None = Field(default=None, ge=0, le=500)


class CurriculumItemIn(BaseModel):
    course_code: str | None = Field(default=None, max_length=30)
    course_name: str = Field(min_length=1, max_length=100)
    course_type: str = "required"
    requirement_group: str | None = Field(default=None, max_length=50)
    credit: float = Field(default=0, ge=0, le=50)
    suggested_term: int | None = Field(default=None, ge=1, le=20)
    is_practice: bool = False
    note: str | None = Field(default=None, max_length=200)
    sort_order: int = 0


def _serialize_item(item: CurriculumPlanItem) -> dict:
    return {
        "id": item.id,
        "plan_id": item.plan_id,
        "course_code": item.course_code,
        "course_name": item.course_name,
        "course_type": item.course_type,
        "course_type_label": credit_audit.COURSE_TYPE_LABELS.get(item.course_type, item.course_type),
        "requirement_group": item.requirement_group,
        "credit": item.credit,
        "suggested_term": item.suggested_term,
        "is_practice": item.is_practice,
        "note": item.note,
        "sort_order": item.sort_order,
    }


def _serialize_plan(plan: CurriculumPlan) -> dict:
    major = plan.major_id
    return {
        "id": plan.id,
        "major_id": major,
        "enroll_year": plan.enroll_year,
        "name": plan.name,
        "version": plan.version,
        "total_credits": plan.total_credits,
        "required_credits": plan.required_credits,
        "elective_credits": plan.elective_credits,
        "practice_credits": plan.practice_credits,
        "status": plan.status,
        "published_at": plan.published_at.isoformat() if plan.published_at else None,
        "created_at": plan.created_at.isoformat() if plan.created_at else "",
        "updated_at": plan.updated_at.isoformat() if plan.updated_at else "",
        "item_count": len(plan.items),
    }


def _validate_item_type(value: str) -> str:
    value = (value or "required").strip()
    if value not in VALID_TYPES:
        raise HTTPException(status_code=400, detail="课程类型仅支持 required/elective/practice/general")
    return value


@router.get("/curriculum/plans")
def list_plans(
    major_id: int | None = None,
    enroll_year: int | None = None,
    status: str | None = None,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    query = db.query(CurriculumPlan)
    if major_id:
        query = query.filter(CurriculumPlan.major_id == major_id)
    if enroll_year:
        query = query.filter(CurriculumPlan.enroll_year == enroll_year)
    if status:
        query = query.filter(CurriculumPlan.status == status)
    rows = query.order_by(
        CurriculumPlan.enroll_year.desc(), CurriculumPlan.major_id, CurriculumPlan.version.desc()
    ).all()
    return [_serialize_plan(plan) for plan in rows]


@router.get("/curriculum/plans/{plan_id}")
def get_plan(
    plan_id: int,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    plan = db.get(CurriculumPlan, plan_id)
    if not plan:
        raise HTTPException(status_code=404, detail="培养方案不存在")
    return {**_serialize_plan(plan), "items": [_serialize_item(item) for item in plan.items]}


@router.post("/curriculum/plans")
def create_plan(
    payload: CurriculumPlanIn,
    db: Session = Depends(get_db),
    admin: User = Depends(require_role(UserRole.ADMIN)),
):
    if not db.get(Major, payload.major_id):
        raise HTTPException(status_code=400, detail="专业不存在")
    exists = (
        db.query(CurriculumPlan)
        .filter(
            CurriculumPlan.major_id == payload.major_id,
            CurriculumPlan.enroll_year == payload.enroll_year,
            CurriculumPlan.version == payload.version,
        )
        .first()
    )
    if exists:
        raise HTTPException(status_code=400, detail="同专业同年级同版本方案已存在")
    plan = CurriculumPlan(**payload.model_dump(), created_by=admin.id, status="draft")
    db.add(plan)
    db.commit()
    db.refresh(plan)
    return _serialize_plan(plan)


@router.put("/curriculum/plans/{plan_id}")
def update_plan(
    plan_id: int,
    payload: CurriculumPlanIn,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    plan = db.get(CurriculumPlan, plan_id)
    if not plan:
        raise HTTPException(status_code=404, detail="培养方案不存在")
    data = payload.model_dump(exclude_unset=True)
    if "major_id" in data and not db.get(Major, data["major_id"]):
        raise HTTPException(status_code=400, detail="专业不存在")
    for key, value in data.items():
        setattr(plan, key, value)
    db.commit()
    db.refresh(plan)
    return _serialize_plan(plan)


@router.delete("/curriculum/plans/{plan_id}")
def delete_plan(
    plan_id: int,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    plan = db.get(CurriculumPlan, plan_id)
    if not plan:
        raise HTTPException(status_code=404, detail="培养方案不存在")
    if plan.status == "published":
        raise HTTPException(status_code=400, detail="已发布方案请先归档，不能直接删除")
    db.delete(plan)
    db.commit()
    return {"ok": True}


@router.post("/curriculum/plans/{plan_id}/publish")
def publish_plan(
    plan_id: int,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    plan = db.get(CurriculumPlan, plan_id)
    if not plan:
        raise HTTPException(status_code=404, detail="培养方案不存在")
    if not plan.items:
        raise HTTPException(status_code=400, detail="方案没有课程条目，不能发布")
    plan.status = "published"
    plan.published_at = datetime.now()
    db.commit()
    db.refresh(plan)
    return _serialize_plan(plan)


@router.post("/curriculum/plans/{plan_id}/items")
def create_item(
    plan_id: int,
    payload: CurriculumItemIn,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    plan = db.get(CurriculumPlan, plan_id)
    if not plan:
        raise HTTPException(status_code=404, detail="培养方案不存在")
    exists = (
        db.query(CurriculumPlanItem)
        .filter(
            CurriculumPlanItem.plan_id == plan_id,
            CurriculumPlanItem.course_name == payload.course_name,
        )
        .first()
    )
    if exists:
        raise HTTPException(status_code=400, detail="该课程条目已存在")
    item = CurriculumPlanItem(plan_id=plan_id, **payload.model_dump())
    item.course_type = _validate_item_type(item.course_type)
    db.add(item)
    db.commit()
    db.refresh(item)
    return _serialize_item(item)


@router.put("/curriculum/items/{item_id}")
def update_item(
    item_id: int,
    payload: CurriculumItemIn,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    item = db.get(CurriculumPlanItem, item_id)
    if not item:
        raise HTTPException(status_code=404, detail="课程条目不存在")
    data = payload.model_dump(exclude_unset=True)
    if "course_type" in data:
        data["course_type"] = _validate_item_type(data["course_type"])
    for key, value in data.items():
        setattr(item, key, value)
    db.commit()
    db.refresh(item)
    return _serialize_item(item)


@router.delete("/curriculum/items/{item_id}")
def delete_item(
    item_id: int,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    item = db.get(CurriculumPlanItem, item_id)
    if not item:
        raise HTTPException(status_code=404, detail="课程条目不存在")
    db.delete(item)
    db.commit()
    return {"ok": True}


@router.post("/curriculum/plans/{plan_id}/items/import")
async def import_items(
    plan_id: int,
    file: UploadFile = File(...),
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    """Excel/CSV 导入课程条目：课程名称/课程类型/学分/建议学期/课程代码/要求组。"""
    plan = db.get(CurriculumPlan, plan_id)
    if not plan:
        raise HTTPException(status_code=404, detail="培养方案不存在")

    contents = await file.read()
    headers, rows = _read_rows(contents, file.filename or "")
    idx_name = _find_col(headers, "课程名称", "课程", "course_name", "name")
    idx_type = _find_col(headers, "课程类型", "类型", "course_type", "type")
    idx_credit = _find_col(headers, "学分", "credit")
    idx_term = _find_col(headers, "建议学期", "学期", "suggested_term", "term")
    idx_code = _find_col(headers, "课程代码", "代码", "course_code", "code")
    idx_group = _find_col(headers, "要求组", "模块", "requirement_group", "group")
    idx_practice = _find_col(headers, "实践", "是否实践", "is_practice", "practice")
    if idx_name < 0:
        raise HTTPException(status_code=400, detail="Excel 缺少必要列：课程名称")

    type_map = {"必修": "required", "选修": "elective", "实践": "practice", "通识": "general"}
    result: dict[str, Any] = {"total": 0, "created": 0, "updated": 0, "skipped": 0, "errors": []}
    for row_idx, row in enumerate(rows, start=2):
        name = _norm(_cell(row, idx_name))
        if not name:
            result["errors"].append({"row": row_idx, "msg": "课程名称为空"})
            continue
        type_raw = _norm(_cell(row, idx_type)) if idx_type >= 0 else "required"
        course_type = type_map.get(type_raw, type_raw or "required")
        if course_type not in VALID_TYPES:
            result["errors"].append({"row": row_idx, "msg": f"课程类型「{type_raw}」不合法"})
            continue
        credit = _to_float(_cell(row, idx_credit)) if idx_credit >= 0 else 0
        if credit is None or credit < 0:
            result["errors"].append({"row": row_idx, "msg": "学分不是有效数字"})
            continue
        term_raw = _cell(row, idx_term) if idx_term >= 0 else None
        term = int(float(str(term_raw))) if term_raw not in (None, "") else None
        code = _norm(_cell(row, idx_code)) if idx_code >= 0 else ""
        group = _norm(_cell(row, idx_group)) if idx_group >= 0 else ""
        practice_raw = _norm(_cell(row, idx_practice)) if idx_practice >= 0 else ""
        is_practice = practice_raw.lower() in ("1", "true", "是", "y", "yes") or course_type == "practice"

        result["total"] += 1
        existing = (
            db.query(CurriculumPlanItem)
            .filter(
                CurriculumPlanItem.plan_id == plan_id,
                CurriculumPlanItem.course_name == name,
            )
            .first()
        )
        if existing:
            existing.course_code = code or existing.course_code
            existing.course_type = course_type
            existing.requirement_group = group or existing.requirement_group
            existing.credit = credit
            existing.suggested_term = term
            existing.is_practice = is_practice
            result["updated"] += 1
        else:
            db.add(
                CurriculumPlanItem(
                    plan_id=plan_id,
                    course_code=code or None,
                    course_name=name,
                    course_type=course_type,
                    requirement_group=group or None,
                    credit=credit,
                    suggested_term=term,
                    is_practice=is_practice,
                )
            )
            result["created"] += 1
    if not plan.total_credits:
        db.flush()
        plan.total_credits = round(
            sum(
                item.credit or 0
                for item in db.query(CurriculumPlanItem)
                .filter(CurriculumPlanItem.plan_id == plan_id)
                .all()
            ),
            2,
        )
    db.commit()
    return result


@router.get("/curriculum/audit")
def audit(
    student_id: int | None = None,
    plan_id: int | None = None,
    major_id: int | None = None,
    enroll_year: int | None = None,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    """学生详情（student_id）或按方案批量（plan_id / major_id+enroll_year）审计。"""
    if student_id is not None:
        student = db.get(User, student_id)
        if not student:
            raise HTTPException(status_code=404, detail="学生不存在")
        return credit_audit.build_audit(db, student)

    plan: CurriculumPlan | None = None
    if plan_id:
        plan = db.get(CurriculumPlan, plan_id)
    elif major_id:
        query = db.query(CurriculumPlan).filter(
            CurriculumPlan.major_id == major_id,
            CurriculumPlan.status == "published",
        )
        if enroll_year:
            query = query.filter(CurriculumPlan.enroll_year == enroll_year)
        plan = query.order_by(CurriculumPlan.published_at.desc(), CurriculumPlan.id.desc()).first()
    if not plan:
        return {"plan": None, "students": []}
    return {
        "plan": _serialize_plan(plan),
        "students": credit_audit.audit_students(db, plan),
    }
