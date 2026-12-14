"""学业预警接口：学生查看/确认，管理端台账/处置/扫描。"""
from datetime import datetime

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user, require_role
from app.models.academic_warning import AcademicWarning
from app.models.user import User, UserRole
from app.services import academic_warning_service as service

router = APIRouter(tags=["academic-warning"])

ACTIVE_STATUSES = {"pending", "following"}
VALID_STATUSES = {"pending", "following", "closed", "dismissed"}


class WarningScanIn(BaseModel):
    student_ids: list[int] | None = None
    class_id: int | None = None
    semester: str | None = Field(default=None, max_length=20)


class WarningPatchIn(BaseModel):
    status: str | None = None
    severity: str | None = None
    resolution_note: str | None = None


class WarningRulesIn(BaseModel):
    enabled: bool | None = None
    fail_score: float | None = Field(default=None, ge=0, le=100)
    fail_count: int | None = Field(default=None, ge=1, le=20)
    gpa_low: float | None = Field(default=None, ge=0, le=5)
    gpa_drop: float | None = Field(default=None, ge=0, le=5)
    severe_fail_score: float | None = Field(default=None, ge=0, le=100)
    severe_gpa_low: float | None = Field(default=None, ge=0, le=5)
    severe_gpa_drop: float | None = Field(default=None, ge=0, le=5)


# ─── 学生端 ──────────────────────────────────────────────────


@router.get("/api/student/academic-warnings")
def student_warnings(
    status: str = Query("active", pattern="^(active|all|pending|following|closed|dismissed)$"),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    rows, _ = service.list_warnings(db, student_id=current_user.id, page_size=200)
    if status == "active":
        rows = [row for row in rows if row["status"] in ACTIVE_STATUSES]
    elif status != "all":
        rows = [row for row in rows if row["status"] == status]
    return rows


@router.post("/api/student/academic-warnings/{warning_id}/ack")
def ack_warning(
    warning_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    warning = db.get(AcademicWarning, warning_id)
    if not warning or warning.student_id != current_user.id:
        raise HTTPException(status_code=404, detail="预警不存在")
    warning.student_ack_at = datetime.now()
    db.commit()
    return {"ok": True, "student_ack_at": warning.student_ack_at.isoformat()}


# ─── 管理端 ──────────────────────────────────────────────────


@router.get("/api/admin/academic-warnings")
def admin_list_warnings(
    student_id: int | None = None,
    status: str | None = Query(None, pattern="^(pending|following|closed|dismissed)$"),
    severity: str | None = Query(None, pattern="^(mild|moderate|severe)$"),
    semester: str | None = None,
    class_id: int | None = None,
    keyword: str | None = None,
    page: int = Query(1, ge=1),
    page_size: int = Query(20, ge=1, le=200),
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    rows, total = service.list_warnings(
        db,
        student_id=student_id,
        status=status,
        severity=severity,
        semester=semester,
        class_id=class_id,
        keyword=keyword,
        page=page,
        page_size=page_size,
    )
    return {"items": rows, "total": total, "page": page, "page_size": page_size}


@router.get("/api/admin/academic-warnings/summary")
def admin_warning_summary(
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    return service.summary(db)


@router.get("/api/admin/academic-warnings/rules")
def admin_warning_rules(
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    return service.load_rules(db)


@router.put("/api/admin/academic-warnings/rules")
def admin_save_warning_rules(
    payload: WarningRulesIn,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    return service.save_rules(db, payload.model_dump(exclude_unset=True))


@router.post("/api/admin/academic-warnings/scan")
def admin_scan_warnings(
    payload: WarningScanIn,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    return service.scan(
        db,
        student_ids=payload.student_ids,
        class_id=payload.class_id,
        semester=payload.semester,
    )


@router.patch("/api/admin/academic-warnings/{warning_id}")
def admin_patch_warning(
    warning_id: int,
    payload: WarningPatchIn,
    db: Session = Depends(get_db),
    admin: User = Depends(require_role(UserRole.ADMIN)),
):
    warning = db.get(AcademicWarning, warning_id)
    if not warning:
        raise HTTPException(status_code=404, detail="预警不存在")
    if payload.status is not None:
        if payload.status not in VALID_STATUSES:
            raise HTTPException(status_code=400, detail="状态不合法")
        warning.status = payload.status
        if payload.status == "closed":
            warning.closed_at = datetime.now()
            warning.closed_by = admin.id
        elif payload.status in ("pending", "following"):
            warning.closed_at = None
            warning.closed_by = None
    if payload.severity is not None:
        if payload.severity not in ("mild", "moderate", "severe"):
            raise HTTPException(status_code=400, detail="等级不合法")
        warning.severity = payload.severity
    if payload.resolution_note is not None:
        warning.resolution_note = payload.resolution_note
    db.commit()
    return service.serialize_warning(warning, db.get(User, warning.student_id))


@router.post("/api/admin/academic-warnings/{warning_id}/notify")
def admin_notify_warning(
    warning_id: int,
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    warning = db.get(AcademicWarning, warning_id)
    if not warning:
        raise HTTPException(status_code=404, detail="预警不存在")
    warning.notified_at = None
    db.commit()
    service.notify_warning(db, warning)
    return {"ok": True}


@router.post("/api/admin/academic-warnings/{warning_id}/task")
def admin_create_warning_task(
    warning_id: int,
    db: Session = Depends(get_db),
    admin: User = Depends(require_role(UserRole.ADMIN)),
):
    warning = db.get(AcademicWarning, warning_id)
    if not warning:
        raise HTTPException(status_code=404, detail="预警不存在")
    task_id = service.create_follow_up_task(db, warning, admin.id)
    return {"ok": True, "task_id": task_id}
