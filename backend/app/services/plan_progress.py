"""学习计划任务的外部数据进度。

- minutes 从 StudySession.task_id 汇总（番茄钟、平台补录都算），避免与周报双计；
- count / score / times 从 PlanTaskRecord 汇总（score 取最高分）；
- 达到 target_value 时自动完成任务并补当天打卡。
"""
from __future__ import annotations

from sqlalchemy import func
from sqlalchemy.orm import Session

from app.models.external_platform import ExternalPlatform
from app.models.plan import PlanCheckin, PlanTask, PlanTaskRecord, TaskKind, TaskStatus
from app.models.study_session import StudySession
from app.models.user import User
from app.services.plan_streak import local_today


def _minutes_map(db: Session, task_ids: list[int]) -> dict[int, tuple[int, int]]:
    if not task_ids:
        return {}
    rows = (
        db.query(
            StudySession.task_id,
            func.sum(StudySession.actual_minutes),
            func.count(StudySession.id),
        )
        .filter(
            StudySession.task_id.in_(task_ids),
            StudySession.mode == "focus",
        )
        .group_by(StudySession.task_id)
        .all()
    )
    return {int(task_id): (int(minutes or 0), int(count or 0)) for task_id, minutes, count in rows}


def _records_map(db: Session, task_ids: list[int]) -> dict[int, list[PlanTaskRecord]]:
    if not task_ids:
        return {}
    rows = db.query(PlanTaskRecord).filter(PlanTaskRecord.task_id.in_(task_ids)).all()
    out: dict[int, list[PlanTaskRecord]] = {}
    for row in rows:
        out.setdefault(row.task_id, []).append(row)
    return out


def attach_task_progress(db: Session, tasks: list[PlanTask]) -> list[PlanTask]:
    """批量计算并挂到 ORM 对象：current_value / progress_pct / record_count / platform_name。"""
    task_ids = [t.id for t in tasks if t.id]
    minutes = _minutes_map(db, task_ids)
    records = _records_map(db, task_ids)
    platform_ids = sorted({t.platform_id for t in tasks if t.platform_id})
    names = {
        p.id: p.name
        for p in db.query(ExternalPlatform).filter(ExternalPlatform.id.in_(platform_ids)).all()
    } if platform_ids else {}

    for task in tasks:
        value = 0
        count = 0
        if task.metric == "minutes":
            value, count = minutes.get(task.id, (0, 0))
        else:
            rows = [r for r in records.get(task.id, []) if r.metric == task.metric]
            count = len(rows)
            if task.metric == "score":
                value = max((r.value for r in rows), default=0)
            else:
                value = sum(r.value for r in rows)
        task.current_value = int(value)
        task.record_count = int(count)
        task.progress_pct = (
            min(100, round(value * 100 / task.target_value))
            if task.target_value and task.target_value > 0
            else (100 if task.status == TaskStatus.DONE else 0)
        )
        task.platform_name = names.get(task.platform_id) if task.platform_id else None
    return tasks


def task_progress(db: Session, task: PlanTask) -> tuple[int, int]:
    attach_task_progress(db, [task])
    return int(task.current_value), int(task.progress_pct)


def complete_task_if_reached(db: Session, task: PlanTask, user: User) -> bool:
    """达到目标值后自动完成；已完成的返回 False，避免重复发事件/打卡。"""
    if task.status == TaskStatus.DONE or not task.target_value or task.target_value <= 0:
        return False
    current, _ = task_progress(db, task)
    if current < task.target_value:
        return False

    task.status = TaskStatus.DONE
    exists = db.query(PlanCheckin).filter(
        PlanCheckin.task_id == task.id,
        PlanCheckin.check_date == local_today(),
    ).first()
    if not exists:
        is_quiz = task.kind in (TaskKind.QUIZ.value, TaskKind.GAME.value)
        minutes = 0 if is_quiz else min(600, max(5, task.estimated_minutes or 30))
        db.add(PlanCheckin(
            student_id=user.id,
            plan_id=task.plan_id,
            task_id=task.id,
            check_date=local_today(),
            minutes=minutes,
            note="自测达标自动打卡" if is_quiz else "任务达标自动打卡",
            source="task_done",
        ))
    db.flush()
    from app.services import badge_service, learning_event_service

    learning_event_service.emit(
        db=db,
        actor_id=user.id,
        verb="plan.task_done",
        object_type="plan_task",
        object_id=task.id,
        context={
            "plan_id": task.plan_id,
            "auto": True,
            "metric": task.metric,
            "value": current,
            "target": task.target_value,
        },
    )
    badge_service.evaluate_and_award(db, user)
    return True
