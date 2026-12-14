"""学习统计统一口径：打卡与专注分开统计，周报/洞察/连击共用。

关键规则：
- 打卡分钟与专注分钟分开返回，不直接相加；
- ``learning_minutes`` 按天取 ``max(checkin, focus)``，避免默认 30 分钟打卡
  与番茄钟时长重复计时；
- 外部平台补录写 ``StudySession(source='external')``，自动进入专注与平台维度；
- 连击只要求当天有任意学习动作（打卡 / 出勤 / 专注 >= 5 分钟）。
"""
from __future__ import annotations

from datetime import date, timedelta

from sqlalchemy import func
from sqlalchemy.orm import Session

from app.models.external_platform import ExternalPlatform
from app.models.plan import DailyPresence, PlanCheckin, PlanTask, StudyPlan, TaskStatus
from app.models.study_session import StudySession

FOCUS_MIN_MINUTES = 5


def _day_range(start: date, end: date) -> list[date]:
    days: list[date] = []
    cursor = start
    while cursor <= end:
        days.append(cursor)
        cursor += timedelta(days=1)
    return days


def focus_by_day(db: Session, student_id: int, start: date, end: date) -> dict[date, dict]:
    rows = (
        db.query(StudySession)
        .filter(
            StudySession.student_id == student_id,
            StudySession.mode == "focus",
            StudySession.study_date.between(start, end),
        )
        .all()
    )
    result: dict[date, dict] = {}
    for row in rows:
        bucket = result.setdefault(
            row.study_date,
            {"minutes": 0, "sessions": 0, "completed_sessions": 0, "external_minutes": 0, "by_platform": {}},
        )
        bucket["minutes"] += row.actual_minutes or 0
        bucket["sessions"] += 1
        if row.completed:
            bucket["completed_sessions"] += 1
        if row.source == "external":
            bucket["external_minutes"] += row.actual_minutes or 0
        if row.platform_id:
            bucket["by_platform"][row.platform_id] = (
                bucket["by_platform"].get(row.platform_id, 0) + (row.actual_minutes or 0)
            )
    return result


def checkin_by_day(db: Session, student_id: int, start: date, end: date) -> dict[date, dict]:
    rows = (
        db.query(PlanCheckin)
        .filter(
            PlanCheckin.student_id == student_id,
            PlanCheckin.check_date.between(start, end),
        )
        .all()
    )
    result: dict[date, dict] = {}
    for row in rows:
        bucket = result.setdefault(row.check_date, {"minutes": 0, "rows": 0, "task_ids": set()})
        bucket["minutes"] += row.minutes or 0
        bucket["rows"] += 1
        if row.task_id:
            bucket["task_ids"].add(row.task_id)
    return result


def presence_days(db: Session, student_id: int, start: date, end: date) -> set[date]:
    return {
        row[0]
        for row in db.query(DailyPresence.check_date)
        .filter(
            DailyPresence.student_id == student_id,
            DailyPresence.check_date.between(start, end),
        )
        .all()
    }


def focus_days(db: Session, student_id: int, start: date, end: date) -> set[date]:
    return {
        row[0]
        for row in db.query(StudySession.study_date)
        .filter(
            StudySession.student_id == student_id,
            StudySession.mode == "focus",
            StudySession.actual_minutes >= FOCUS_MIN_MINUTES,
            StudySession.study_date.between(start, end),
        )
        .distinct()
        .all()
    }


def learning_days(db: Session, student_id: int, start: date, end: date) -> set[date]:
    return (
        set(checkin_by_day(db, student_id, start, end).keys())
        | presence_days(db, student_id, start, end)
        | focus_days(db, student_id, start, end)
    )


def _platform_names(db: Session, ids: set[int]) -> dict[int, str]:
    if not ids:
        return {}
    return {
        row.id: row.name
        for row in db.query(ExternalPlatform).filter(ExternalPlatform.id.in_(ids)).all()
    }


def _task_stats(db: Session, student_id: int) -> dict:
    rows = (
        db.query(PlanTask, StudyPlan)
        .join(StudyPlan, StudyPlan.id == PlanTask.plan_id)
        .filter(StudyPlan.student_id == student_id)
        .all()
    )
    total = len(rows)
    done = sum(1 for task, _ in rows if task.status == TaskStatus.DONE)
    overdue = sum(
        1
        for task, _ in rows
        if task.status != TaskStatus.DONE and task.due_date and task.due_date < date.today()
    )
    plans: dict[int, dict] = {}
    for task, plan in rows:
        bucket = plans.setdefault(
            plan.id, {"plan_id": plan.id, "title": plan.title, "total": 0, "done": 0}
        )
        bucket["total"] += 1
        if task.status == TaskStatus.DONE:
            bucket["done"] += 1
    plan_rows = []
    for bucket in plans.values():
        bucket["done_rate"] = round(bucket["done"] / bucket["total"] * 100) if bucket["total"] else 0
        plan_rows.append(bucket)
    plan_rows.sort(key=lambda row: (-row["total"], row["plan_id"]))
    return {
        "total": total,
        "done": done,
        "overdue": overdue,
        "done_rate": round(done / total * 100) if total else 0,
        "plans": plan_rows[:8],
    }


def _tag_stats(db: Session, student_id: int, start: date, end: date) -> list[dict]:
    rows = (
        db.query(StudySession.tag, func.sum(StudySession.actual_minutes))
        .filter(
            StudySession.student_id == student_id,
            StudySession.mode == "focus",
            StudySession.tag.isnot(None),
            StudySession.tag != "",
            StudySession.study_date.between(start, end),
        )
        .group_by(StudySession.tag)
        .all()
    )
    return [
        {"tag": tag, "minutes": int(minutes or 0)}
        for tag, minutes in sorted(rows, key=lambda row: -(row[1] or 0))
    ]


def _platform_stats(db: Session, student_id: int, start: date, end: date) -> list[dict]:
    rows = (
        db.query(StudySession.platform_id, func.sum(StudySession.actual_minutes))
        .filter(
            StudySession.student_id == student_id,
            StudySession.mode == "focus",
            StudySession.platform_id.isnot(None),
            StudySession.study_date.between(start, end),
        )
        .group_by(StudySession.platform_id)
        .all()
    )
    names = _platform_names(db, {row[0] for row in rows})
    return [
        {"platform_id": platform_id, "name": names.get(platform_id, f"平台 #{platform_id}"), "minutes": int(minutes or 0)}
        for platform_id, minutes in sorted(rows, key=lambda row: -(row[1] or 0))
    ]


def summarize_week(db: Session, student_id: int, start: date, end: date) -> dict:
    checkins = checkin_by_day(db, student_id, start, end)
    focus = focus_by_day(db, student_id, start, end)
    presence = presence_days(db, student_id, start, end)
    days = _day_range(start, end)

    by_day = []
    checkin_minutes = focus_minutes = learning_minutes = 0
    focus_sessions = focus_completed = external_minutes = 0
    for day in days:
        c = checkins.get(day, {})
        f = focus.get(day, {})
        c_minutes = c.get("minutes", 0)
        f_minutes = f.get("minutes", 0)
        day_learning = max(c_minutes, f_minutes)
        checkin_minutes += c_minutes
        focus_minutes += f_minutes
        learning_minutes += day_learning
        focus_sessions += f.get("sessions", 0)
        focus_completed += f.get("completed_sessions", 0)
        external_minutes += f.get("external_minutes", 0)
        by_day.append({
            "date": day.isoformat(),
            "minutes": c_minutes,
            "count": c.get("rows", 0),
            "focus_minutes": f_minutes,
            "focus_sessions": f.get("sessions", 0),
            "learning_minutes": day_learning,
        })

    active_days = sum(1 for day in by_day if day["learning_minutes"] > 0)
    checkin_active_days = sum(1 for day in by_day if day["minutes"] > 0)

    # 上周对比：用同一套口径，只看总分钟
    prev_start = start - timedelta(days=7)
    prev_end = start - timedelta(days=1)
    prev_checkins = checkin_by_day(db, student_id, prev_start, prev_end)
    prev_focus = focus_by_day(db, student_id, prev_start, prev_end)
    prev_learning = 0
    for day in _day_range(prev_start, prev_end):
        prev_learning += max(
            prev_checkins.get(day, {}).get("minutes", 0),
            prev_focus.get(day, {}).get("minutes", 0),
        )

    return {
        "start": start.isoformat(),
        "end": end.isoformat(),
        "checkin_count": sum(item.get("rows", 0) for item in checkins.values()),
        "checkin_days": checkin_active_days,
        "minutes": checkin_minutes,
        "checkin_minutes": checkin_minutes,
        "focus_minutes": focus_minutes,
        "focus_sessions": focus_sessions,
        "focus_completed_sessions": focus_completed,
        "external_minutes": external_minutes,
        "learning_minutes": learning_minutes,
        "active_days": active_days,
        "by_day": by_day,
        "task": _task_stats(db, student_id),
        "tags": _tag_stats(db, student_id, start, end),
        "platforms": _platform_stats(db, student_id, start, end),
        "comparison": {
            "learning_minutes_delta": learning_minutes - prev_learning,
            "prev_learning_minutes": prev_learning,
        },
        "presence_days": len(presence),
    }
