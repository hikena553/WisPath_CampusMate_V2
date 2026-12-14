"""学生端培养方案与学分审计。"""
from fastapi import APIRouter, Depends
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user
from app.models.user import User
from app.services import credit_audit

router = APIRouter(prefix="/api/academic", tags=["curriculum"])


@router.get("/curriculum")
def my_curriculum(
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """本人培养方案 + 课程条目 + 完成状态。"""
    return credit_audit.build_audit(db, current_user)


@router.get("/credit-audit")
def my_credit_audit(
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """本人学分审计汇总（与 /curriculum 同源，便于前端只取统计）。"""
    return credit_audit.build_audit(db, current_user)
