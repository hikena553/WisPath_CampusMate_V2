"""重修意向：学生登记，管理员审核；最终以教务系统选课结果为准。"""
from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user, require_role
from app.models.notification import NotificationType
from app.models.retake import RetakeIntent
from app.models.user import User, UserRole
from app.services.notification_service import send_notification

router = APIRouter(tags=["retake"])


class RetakeIntentIn(BaseModel):
    course_name: str = Field(min_length=1, max_length=100)
    semester: str = Field(min_length=1, max_length=20)
    reason: str | None = Field(default=None, max_length=500)


class RetakeReviewIn(BaseModel):
    action: str = Field(pattern="^(accept|reject)$")
    review_note: str | None = Field(default=None, max_length=500)


def _serialize(row: RetakeIntent, student: User | None = None) -> dict:
    return {
        "id": row.id,
        "student_id": row.student_id,
        "student_name": student.name if student else "",
        "student_no": student.username if student else "",
        "class_name": student.class_name if student else "",
        "course_name": row.course_name,
        "semester": row.semester,
        "reason": row.reason,
        "status": row.status,
        "status_label": {"pending": "待审核", "accepted": "已受理", "rejected": "未受理"}.get(
            row.status, row.status
        ),
        "review_note": row.review_note,
        "created_at": row.created_at.isoformat() if row.created_at else "",
        "updated_at": row.updated_at.isoformat() if row.updated_at else "",
    }


@router.get("/api/academic/retake-intents")
def my_retake_intents(
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    rows = (
        db.query(RetakeIntent)
        .filter(RetakeIntent.student_id == current_user.id)
        .order_by(RetakeIntent.created_at.desc())
        .all()
    )
    return [_serialize(row, current_user) for row in rows]


@router.post("/api/academic/retake-intents")
def create_retake_intent(
    payload: RetakeIntentIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    exists = (
        db.query(RetakeIntent)
        .filter(
            RetakeIntent.student_id == current_user.id,
            RetakeIntent.course_name == payload.course_name.strip(),
            RetakeIntent.semester == payload.semester.strip(),
        )
        .first()
    )
    if exists:
        raise HTTPException(status_code=400, detail="这门课本学期已登记过重修意向")
    row = RetakeIntent(
        student_id=current_user.id,
        course_name=payload.course_name.strip(),
        semester=payload.semester.strip(),
        reason=(payload.reason or "").strip() or None,
    )
    db.add(row)
    db.commit()
    db.refresh(row)
    return _serialize(row, current_user)


@router.delete("/api/academic/retake-intents/{intent_id}")
def cancel_retake_intent(
    intent_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    row = db.get(RetakeIntent, intent_id)
    if not row or row.student_id != current_user.id:
        raise HTTPException(status_code=404, detail="重修意向不存在")
    if row.status != "pending":
        raise HTTPException(status_code=400, detail="只能撤销待审核的重修意向")
    db.delete(row)
    db.commit()
    return {"ok": True}


@router.get("/api/admin/retake-intents")
def admin_list_retake_intents(
    status: str | None = Query(None, pattern="^(pending|accepted|rejected)$"),
    semester: str | None = None,
    keyword: str | None = None,
    page: int = Query(1, ge=1),
    page_size: int = Query(20, ge=1, le=200),
    db: Session = Depends(get_db),
    _: User = Depends(require_role(UserRole.ADMIN)),
):
    query = db.query(RetakeIntent, User).join(User, User.id == RetakeIntent.student_id)
    if status:
        query = query.filter(RetakeIntent.status == status)
    if semester:
        query = query.filter(RetakeIntent.semester == semester)
    if keyword:
        like = f"%{keyword.strip()}%"
        query = query.filter(
            (User.name.like(like))
            | (User.username.like(like))
            | (RetakeIntent.course_name.like(like))
        )
    total = query.count()
    rows = (
        query.order_by(RetakeIntent.created_at.desc())
        .offset((page - 1) * page_size)
        .limit(page_size)
        .all()
    )
    return {
        "items": [_serialize(row, student) for row, student in rows],
        "total": total,
        "page": page,
        "page_size": page_size,
    }


@router.put("/api/admin/retake-intents/{intent_id}")
def review_retake_intent(
    intent_id: int,
    payload: RetakeReviewIn,
    db: Session = Depends(get_db),
    admin: User = Depends(require_role(UserRole.ADMIN)),
):
    row = db.get(RetakeIntent, intent_id)
    if not row:
        raise HTTPException(status_code=404, detail="重修意向不存在")
    row.status = "accepted" if payload.action == "accept" else "rejected"
    row.reviewed_by = admin.id
    row.review_note = (payload.review_note or "").strip() or None
    db.commit()
    db.refresh(row)

    student = db.get(User, row.student_id)
    if student:
        label = "已受理" if row.status == "accepted" else "未受理"
        content = f"{row.semester}《{row.course_name}》重修意向{label}。"
        if row.review_note:
            content += f"说明：{row.review_note}"
        content += "最终选课结果请以教务系统为准。"
        send_notification(
            db,
            student.id,
            title="重修意向审核结果",
            content=content,
            notification_type=NotificationType.SYSTEM,
            link="/student/schedule?tab=grades",
            related_id=row.id,
        )
    return _serialize(row, student)
