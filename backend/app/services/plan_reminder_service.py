"""学习计划提醒：到期计划 / 逾期任务 → 站内通知。

供两个入口复用：
- GET /api/plan/reminders（页面打开时手动检查）；
- 后台周期任务（每小时跑一次，按“同一用户+同一对象+当天”去重）。
"""
from __future__ import annotations

import logging
from datetime import datetime, time, timedelta

from sqlalchemy.orm import Session

from app.core.database import SessionLocal
from app.models.notification import Notification, NotificationType
from app.models.plan import PlanStatus, PlanTask, StudyPlan, TaskStatus
from app.models.user import User, UserRole
from app.services.notification_service import send_notification
from app.services.plan_streak import local_today

logger = logging.getLogger(__name__)


def _notified_today(db: Session, user_id: int, title: str, related_id: int | None) -> bool:
    since = datetime.combine(local_today(), time.min)
    query = db.query(Notification.id).filter(
        Notification.user_id == user_id,
        Notification.title == title,
        Notification.created_at >= since,
    )
    if related_id is not None:
        query = query.filter(Notification.related_id == related_id)
    return query.first() is not None


def _notify(
    db: Session, user_id: int, title: str, content: str, link: str, related_id: int
) -> bool:
    if _notified_today(db, user_id, title, related_id):
        return False
    send_notification(
        db,
        user_id=user_id,
        title=title,
        content=content,
        notification_type=NotificationType.SYSTEM,
        link=link,
        related_id=related_id,
    )
    return True


def run_for_student(db: Session, student_id: int) -> list[str]:
    """检查一个学生的计划到期/任务逾期，返回本次新触发的文案。"""
    today = local_today()
    triggered: list[str] = []
    plans = db.query(StudyPlan).filter(
        StudyPlan.student_id == student_id,
        StudyPlan.status != PlanStatus.COMPLETED,
    ).all()
    for p in plans:
        if p.end_date and p.end_date == today + timedelta(days=1):
            if _notify(
                db, student_id, "计划即将到期",
                f"学习计划《{p.title}》将于 {p.end_date} 到期，记得提交阶段成果。",
                "/student/plan", p.id,
            ):
                triggered.append(f"计划《{p.title}》将于明天到期，请检查任务完成情况")

        if p.end_date and p.end_date < today and p.status == PlanStatus.ACTIVE:
            tasks = db.query(PlanTask).filter(PlanTask.plan_id == p.id).all()
            if tasks and all(t.status == TaskStatus.DONE for t in tasks):
                p.status = PlanStatus.COMPLETED
                db.commit()
            elif _notify(
                db, student_id, "计划已到期",
                f"学习计划《{p.title}》已到期，还有任务未完成，点击查看或用 AI 顺延建议重新排期。",
                "/student/plan", p.id,
            ):
                triggered.append(f"计划《{p.title}》已到期但仍有任务未完成")

        overdue_tasks = db.query(PlanTask).filter(
            PlanTask.plan_id == p.id,
            PlanTask.status != TaskStatus.DONE,
            PlanTask.due_date.isnot(None),
            PlanTask.due_date < today,
        ).all()
        for t in overdue_tasks:
            if _notify(
                db, student_id, "任务逾期提醒",
                f"任务「{t.title}」（{p.title}）已逾期，建议使用 AI 顺延重新排期。",
                "/student/plan", t.id,
            ):
                triggered.append(f"任务「{t.title}」已逾期 {abs((t.due_date - today).days)} 天")
    return triggered


def run_all() -> int:
    """后台全量检查：返回本次新产生的提醒条数。"""
    db = SessionLocal()
    try:
        students = db.query(User.id).filter(User.role == UserRole.STUDENT).all()
        count = 0
        for (sid,) in students:
            try:
                count += len(run_for_student(db, sid))
            except Exception:
                db.rollback()
                logger.warning("[计划提醒] 学生 %s 检查失败", sid, exc_info=True)
        logger.info("[计划提醒] 本轮新增 %d 条", count)
        return count
    finally:
        db.close()