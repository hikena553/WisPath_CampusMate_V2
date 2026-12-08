"""学生端主动触达动作：查看、已读、忽略、已处理。

proactive_engine 每 30 分钟写入通知和动作；这里让学生能明确回应，
而不是“通知发出去后没有状态”。
"""
from datetime import datetime, timezone

from fastapi import APIRouter, Depends, HTTPException, Query
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user
from app.models.notification import Notification
from app.models.proactive import ProactiveAction, ProactiveActionStatus
from app.models.user import User

router = APIRouter(prefix="/api/proactive", tags=["主动触达"])


def _serialize(row: ProactiveAction) -> dict:
    return {
        "id": row.id,
        "rule_code": row.rule_code,
        "title": row.title,
        "content": row.content or "",
        "status": row.status.value if hasattr(row.status, "value") else str(row.status),
        "notification_id": row.notification_id,
        "created_at": row.created_at.isoformat() if row.created_at else "",
        "acted_at": row.acted_at.isoformat() if row.acted_at else None,
    }


def _get_own(action_id: int, user: User, db: Session) -> ProactiveAction:
    row = db.get(ProactiveAction, action_id)
    if not row or row.student_id != user.id:
        raise HTTPException(status_code=404, detail="提醒不存在")
    return row


def _mark_notification_read(db: Session, row: ProactiveAction) -> None:
    if not row.notification_id:
        return
    notif = db.get(Notification, row.notification_id)
    if notif and notif.is_read:
        return
    if notif:
        notif.is_read = True


@router.get("/actions")
def list_actions(
    status: str | None = Query(None),
    limit: int = Query(50, ge=1, le=200),
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    query = db.query(ProactiveAction).filter(ProactiveAction.student_id == user.id)
    if status:
        query = query.filter(ProactiveAction.status == status)
    rows = query.order_by(ProactiveAction.created_at.desc()).limit(limit).all()
    return [_serialize(r) for r in rows]


@router.get("/actions/count")
def action_count(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    query = db.query(ProactiveAction).filter(
        ProactiveAction.student_id == user.id,
        ProactiveAction.status == ProactiveActionStatus.PENDING,
    )
    return {"pending": query.count()}


@router.post("/actions/{action_id}/read")
def mark_read(action_id: int, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    row = _get_own(action_id, user, db)
    if row.status == ProactiveActionStatus.PENDING:
        row.status = ProactiveActionStatus.READ
    _mark_notification_read(db, row)
    db.commit()
    return {"message": "已读"}


@router.post("/actions/{action_id}/dismiss")
def dismiss(action_id: int, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    row = _get_own(action_id, user, db)
    row.status = ProactiveActionStatus.DISMISSED
    row.acted_at = datetime.now(timezone.utc)
    _mark_notification_read(db, row)
    db.commit()
    return {"message": "已忽略"}


@router.post("/actions/{action_id}/acted")
def mark_acted(action_id: int, user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    row = _get_own(action_id, user, db)
    row.status = ProactiveActionStatus.ACTED
    row.acted_at = datetime.now(timezone.utc)
    _mark_notification_read(db, row)
    db.commit()
    return {"message": "已标记处理"}