"""AI 关怀助手接口：表扬建议、家访建议、关怀事项建议。"""
from fastapi import APIRouter, Depends, HTTPException
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import require_role
from app.models.user import User, UserRole
from app.services import care_ai

router = APIRouter(prefix="/api/care-center/ai", tags=["AI关怀"])

_admin = require_role(UserRole.ADMIN)


@router.get("/praise-suggestion/{student_id}")
def praise_suggestion(
    student_id: int,
    user: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    """AI 表扬建议：结合风险、打卡、情绪与预警生成表扬事由和称号。"""
    try:
        return care_ai.praise_suggestion(db, student_id)
    except ValueError as exc:
        raise HTTPException(status_code=404, detail=str(exc))


@router.get("/visit-suggestion/{student_id}")
def visit_suggestion(
    student_id: int,
    user: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    """AI 家访建议：结合风险、预警、情绪与打卡生成家访方式和沟通要点。"""
    try:
        return care_ai.visit_suggestion(db, student_id)
    except ValueError as exc:
        raise HTTPException(status_code=404, detail=str(exc))


@router.post("/care-events")
def suggest_care_events(
    limit: int = 5,
    user: User = Depends(_admin),
    db: Session = Depends(get_db),
):
    """为高危/中危且近期无待办关怀事项的学生生成 AI 关怀建议（写入关怀事项）。"""
    limit = max(1, min(limit, 20))
    items = care_ai.suggest_care_events(db, user, limit=limit)
    return {"created": len(items), "items": items}