"""心理关怀台账：学生心理状态总览、个人状态线、打卡日历、处理进度与 AI 关怀指令。

数据来源：
- StudentProfileSnapshot：综合风险 / 心理风险轨迹
- AIDialogSummary + CrisisIntervention：心理预警与干预记录
- PlanCheckin：学习打卡日历
- EmotionRecord：情绪记录
- CareEvent：人工关怀台账
"""
from __future__ import annotations

from calendar import monthrange
from collections import defaultdict
from datetime import date, datetime, time, timedelta, timezone

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field
from sqlalchemy import and_, func
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import require_role
from app.models.care_center import CareEvent, CareEventType, FollowUpStatus
from app.models.crisis import AIDialogSummary, CrisisIntervention
from app.models.emotion import EmotionRecord
from app.models.notification import NotificationType
from app.models.plan import PlanCheckin, StudyPlan
from app.models.proactive import ProactiveAction
from app.models.profile import StudentProfileSnapshot
from app.models.user import User, UserRole
from app.services.notification_service import send_notification
from app.utils.enum_helpers import safe_enum_val

router = APIRouter(prefix="/api/care-center/psychology", tags=["心理关怀台账"])

LEVEL_LABEL = {
    "severe": "高危",
    "moderate": "中危",
    "mild": "轻度",
    "normal": "正常",
    "unassessed": "未评估",
}
LEVEL_ORDER = {"severe": 0, "moderate": 1, "mild": 2, "normal": 3, "unassessed": 4}
LEVEL_SCORE = {"severe": 80, "moderate": 60, "mild": 40, "normal": 0, "unassessed": 0}
ALERT_LEVEL_ORDER = {"normal": 0, "mild": 1, "moderate": 2, "severe": 3}

EMOTION_LABELS = {
    "neutral": "平静",
    "happy": "开心",
    "sad": "难过",
    "angry": "生气",
    "fearful": "害怕",
    "disgusted": "厌恶",
    "surprised": "惊讶",
    "negative": "低落",
    "positive": "积极",
}

PROCESS_LABEL = {
    "pending_intervention": "待干预",
    "following": "跟进中",
    "follow_up_due": "待随访",
    "closed": "已闭环",
    "watch": "重点关注",
    "normal": "常规关注",
}

STAGE_ORDER = {
    "pending_intervention": 0,
    "follow_up_due": 1,
    "following": 2,
    "watch": 3,
    "closed": 4,
    "normal": 5,
}


def _level_from_risk(score: float | None) -> str:
    value = float(score or 0)
    if value >= 60:
        return "severe"
    if value >= 40:
        return "moderate"
    if value >= 20:
        return "mild"
    return "normal"


def _max_level(a: str, b: str) -> str:
    return a if ALERT_LEVEL_ORDER.get(a, 0) >= ALERT_LEVEL_ORDER.get(b, 0) else b


def _alert_level(alert: AIDialogSummary | None) -> str:
    return safe_enum_val(alert.level) if alert else "normal"


def _iso(value) -> str | None:
    return value.isoformat() if value else None


def _weekday_zh(d: date) -> str:
    return "一二三四五六日"[d.weekday()]


def _month_range(month: str | None) -> tuple[str, date, date]:
    today = date.today()
    if month:
        try:
            year, mon = [int(x) for x in month.split("-")]
            if not 1 <= mon <= 12:
                raise ValueError
        except (ValueError, TypeError):
            raise HTTPException(400, "月份格式应为 YYYY-MM")
    else:
        year, mon = today.year, today.month
    start = date(year, mon, 1)
    end = date(year, mon, monthrange(year, mon)[1])
    return f"{year:04d}-{mon:02d}", start, end


def _latest_snapshots(db: Session) -> dict[int, StudentProfileSnapshot]:
    sub = (
        db.query(
            StudentProfileSnapshot.student_id.label("sid"),
            func.max(StudentProfileSnapshot.snapshot_date).label("d"),
        )
        .group_by(StudentProfileSnapshot.student_id)
        .subquery()
    )
    rows = (
        db.query(StudentProfileSnapshot)
        .join(
            sub,
            and_(
                StudentProfileSnapshot.student_id == sub.c.sid,
                StudentProfileSnapshot.snapshot_date == sub.c.d,
            ),
        )
        .order_by(StudentProfileSnapshot.id.desc())
        .all()
    )
    result: dict[int, StudentProfileSnapshot] = {}
    for row in rows:
        result.setdefault(row.student_id, row)
    return result


def _latest_emotions(db: Session) -> dict[int, EmotionRecord]:
    sub = (
        db.query(
            EmotionRecord.user_id.label("uid"),
            func.max(EmotionRecord.created_at).label("t"),
        )
        .group_by(EmotionRecord.user_id)
        .subquery()
    )
    rows = (
        db.query(EmotionRecord)
        .join(
            sub,
            and_(EmotionRecord.user_id == sub.c.uid, EmotionRecord.created_at == sub.c.t),
        )
        .order_by(EmotionRecord.id.desc())
        .all()
    )
    result: dict[int, EmotionRecord] = {}
    for row in rows:
        result.setdefault(row.user_id, row)
    return result


def _checkin_stats(db: Session, today: date) -> tuple[dict[int, int], dict[int, int], dict[int, date]]:
    since30 = today - timedelta(days=30)
    since7 = today - timedelta(days=7)
    rows30 = (
        db.query(PlanCheckin.student_id, func.count(PlanCheckin.id))
        .filter(PlanCheckin.check_date >= since30)
        .group_by(PlanCheckin.student_id)
        .all()
    )
    rows7 = (
        db.query(PlanCheckin.student_id, func.count(PlanCheckin.id))
        .filter(PlanCheckin.check_date >= since7)
        .group_by(PlanCheckin.student_id)
        .all()
    )
    last_rows = (
        db.query(PlanCheckin.student_id, func.max(PlanCheckin.check_date))
        .group_by(PlanCheckin.student_id)
        .all()
    )
    return (
        {int(r[0]): int(r[1]) for r in rows30},
        {int(r[0]): int(r[1]) for r in rows7},
        {int(r[0]): r[1] for r in last_rows if r[1]},
    )


def _process_stage(
    alert: AIDialogSummary | None,
    has_intervention: bool,
    risk_level: str,
    today: date,
) -> str:
    if alert and not alert.resolved:
        if not has_intervention and alert.intervention_type is None:
            return "pending_intervention"
        if alert.follow_up_date and alert.follow_up_date <= today:
            return "follow_up_due"
        return "following"
    if alert and alert.resolved:
        return "closed"
    if risk_level in ("severe", "moderate"):
        return "watch"
    return "normal"


def _overview_rows(db: Session) -> list[dict]:
    today = date.today()
    students = db.query(User).filter(User.role == UserRole.STUDENT).all()
    snapshots = _latest_snapshots(db)
    emotions = _latest_emotions(db)
    checkin30, checkin7, last_checkin = _checkin_stats(db, today)

    alerts = db.query(AIDialogSummary).order_by(AIDialogSummary.created_at.desc()).all()
    latest_alert: dict[int, AIDialogSummary] = {}
    unresolved: dict[int, list[AIDialogSummary]] = defaultdict(list)
    for alert in alerts:
        latest_alert.setdefault(alert.student_id, alert)
        if not alert.resolved:
            unresolved[alert.student_id].append(alert)

    intervened_alert_ids = {
        int(row[0]) for row in db.query(CrisisIntervention.alert_id).distinct().all()
    }

    care_open = dict(
        db.query(CareEvent.student_id, func.count(CareEvent.id))
        .filter(CareEvent.status == FollowUpStatus.PENDING, CareEvent.student_id.isnot(None))
        .group_by(CareEvent.student_id)
        .all()
    )

    rows: list[dict] = []
    for student in students:
        snapshot = snapshots.get(student.id)
        alert = latest_alert.get(student.id)
        unresolved_list = unresolved.get(student.id, [])
        unresolved_level = "normal"
        for item in unresolved_list:
            unresolved_level = _max_level(unresolved_level, _alert_level(item))

        profile_level = _level_from_risk(snapshot.overall_risk) if snapshot else "unassessed"
        risk_level = _max_level(profile_level, unresolved_level)
        risk_score = max(
            float(snapshot.overall_risk or 0) if snapshot else 0,
            float(LEVEL_SCORE.get(unresolved_level, 0)),
        )

        process_alert = unresolved_list[0] if unresolved_list else alert
        has_intervention = bool(
            process_alert
            and (
                process_alert.intervention_type is not None
                or process_alert.id in intervened_alert_ids
            )
        )
        stage = _process_stage(process_alert, has_intervention, risk_level, today)
        emotion = emotions.get(student.id)

        rows.append(
            {
                "student_id": student.id,
                "name": student.name,
                "username": student.username,
                "class_name": student.class_name or "",
                "grade": student.grade or "",
                "college": student.college or "",
                "risk_level": risk_level,
                "risk_label": LEVEL_LABEL.get(risk_level, risk_level),
                "risk_score": round(risk_score, 1),
                "psychological_risk": round(float(snapshot.psychological_risk or 0), 1) if snapshot else 0,
                "overall_risk": round(float(snapshot.overall_risk or 0), 1) if snapshot else 0,
                "snapshot_date": str(snapshot.snapshot_date) if snapshot else None,
                "alert_id": alert.id if alert else None,
                "alert_level": _alert_level(alert) if alert else None,
                "alert_summary": alert.summary if alert else None,
                "alert_created_at": _iso(alert.created_at) if alert else None,
                "alert_resolved": bool(alert.resolved) if alert else None,
                "intervention_type": (
                    alert.intervention_type.value
                    if alert and alert.intervention_type
                    else None
                ),
                "intervention_note": alert.intervention_note if alert else None,
                "follow_up_date": str(alert.follow_up_date) if alert and alert.follow_up_date else None,
                "process_stage": stage,
                "process_label": PROCESS_LABEL.get(stage, stage),
                "checkin_7d": checkin7.get(student.id, 0),
                "checkin_30d": checkin30.get(student.id, 0),
                "last_checkin": str(last_checkin.get(student.id)) if last_checkin.get(student.id) else None,
                "last_emotion": emotion.emotion if emotion else None,
                "last_emotion_label": EMOTION_LABELS.get(emotion.emotion, emotion.emotion) if emotion else None,
                "last_emotion_at": _iso(emotion.created_at) if emotion else None,
                "care_open_count": int(care_open.get(student.id, 0)),
            }
        )

    rows.sort(
        key=lambda r: (
            LEVEL_ORDER.get(r["risk_level"], 9),
            -float(r["risk_score"] or 0),
            STAGE_ORDER.get(r["process_stage"], 9),
            r["name"],
        )
    )
    return rows


@router.get("/overview")
def psychology_overview(
    level: str | None = Query(None, description="severe/moderate/mild/normal"),
    keyword: str = Query("", max_length=50),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """心理关怀台账总览：风险分层、处理进度、打卡与最近情绪，高危优先排序。"""
    rows = _overview_rows(db)
    summary = {
        "total": len(rows),
        "severe": sum(1 for r in rows if r["risk_level"] == "severe"),
        "moderate": sum(1 for r in rows if r["risk_level"] == "moderate"),
        "mild": sum(1 for r in rows if r["risk_level"] == "mild"),
        "normal": sum(1 for r in rows if r["risk_level"] == "normal"),
        "unassessed": sum(1 for r in rows if r["risk_level"] == "unassessed"),
        "pending_intervention": sum(1 for r in rows if r["process_stage"] == "pending_intervention"),
        "following": sum(1 for r in rows if r["process_stage"] == "following"),
        "follow_up_due": sum(1 for r in rows if r["process_stage"] == "follow_up_due"),
        "closed": sum(1 for r in rows if r["process_stage"] == "closed"),
        "watch": sum(1 for r in rows if r["process_stage"] == "watch"),
    }
    if level and level in LEVEL_ORDER:
        rows = [r for r in rows if r["risk_level"] == level]
    kw = keyword.strip().lower()
    if kw:
        rows = [
            r
            for r in rows
            if kw in (r["name"] or "").lower()
            or kw in (r["username"] or "").lower()
            or kw in (r["class_name"] or "").lower()
        ]
    return {"summary": summary, "students": rows, "total": len(rows)}


def _process_steps(
    snapshots: list[StudentProfileSnapshot],
    alerts: list[AIDialogSummary],
    interventions: dict[int, list[CrisisIntervention]],
    risk_level: str,
) -> dict:
    latest_alert = alerts[0] if alerts else None
    unresolved = [a for a in alerts if not a.resolved]
    alert = unresolved[0] if unresolved else latest_alert
    latest_snapshot = snapshots[-1] if snapshots else None
    alert_interventions = interventions.get(alert.id, []) if alert else []
    latest_intervention = alert_interventions[0] if alert_interventions else None
    has_intervention = bool(
        latest_intervention or (alert and alert.intervention_type is not None)
    )

    detect_done = bool(alert or latest_snapshot)
    assess_done = bool(latest_snapshot)
    intervene_done = has_intervention
    follow_done = bool(alert and alert.resolved and alert.follow_up_date)
    close_done = bool(alert and alert.resolved)

    steps = [
        {
            "key": "detect",
            "label": "发现",
            "done": detect_done,
            "at": _iso(alert.created_at) if alert else (str(latest_snapshot.snapshot_date) if latest_snapshot else None),
            "note": alert.summary if alert else "暂无心理预警，按画像常规关注",
        },
        {
            "key": "assess",
            "label": "评估",
            "done": assess_done,
            "at": str(latest_snapshot.snapshot_date) if latest_snapshot else None,
            "note": f"综合风险 {round(latest_snapshot.overall_risk, 1)}" if latest_snapshot else "尚未生成画像",
        },
        {
            "key": "intervene",
            "label": "干预",
            "done": intervene_done,
            "at": _iso(latest_intervention.created_at) if latest_intervention else _iso(alert.created_at) if alert else None,
            "note": (
                f"{latest_intervention.intervention_type.value}：{latest_intervention.note or '已登记'}"
                if latest_intervention
                else alert.intervention_note if alert and alert.intervention_note
                else "尚未登记干预"
            ),
        },
        {
            "key": "follow",
            "label": "随访",
            "done": follow_done,
            "at": str(alert.follow_up_date) if alert and alert.follow_up_date else None,
            "note": (
                "随访日期已到" if alert and alert.follow_up_date and alert.follow_up_date <= date.today() and not alert.resolved
                else "已随访" if follow_done
                else "待安排随访"
            ),
        },
        {
            "key": "close",
            "label": "闭环",
            "done": close_done,
            "at": _iso(alert.resolved_at) if alert and alert.resolved_at else None,
            "note": "已办结" if close_done else "未闭环",
        },
    ]
    current = next((s for s in steps if not s["done"]), None)
    stage = _process_stage(alert, has_intervention, risk_level, date.today())
    return {
        "stage": stage,
        "label": PROCESS_LABEL.get(stage, stage),
        "current_key": current["key"] if current else "close",
        "steps": steps,
        "alert_id": alert.id if alert else None,
        "alert_level": _alert_level(alert) if alert else None,
        "alert_summary": alert.summary if alert else None,
    }


@router.get("/students/{student_id}")
def psychology_student_detail(
    student_id: int,
    month: str | None = Query(None, description="打卡/情绪月份，YYYY-MM"),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """单个学生心理详情：状态线、打卡日历、台账记录、处理进度与 AI 关怀历史。"""
    student = (
        db.query(User)
        .filter(User.id == student_id, User.role == UserRole.STUDENT)
        .first()
    )
    if not student:
        raise HTTPException(404, "学生不存在")

    month_key, month_start, month_end = _month_range(month)

    snapshots = (
        db.query(StudentProfileSnapshot)
        .filter(StudentProfileSnapshot.student_id == student_id)
        .order_by(StudentProfileSnapshot.snapshot_date.asc(), StudentProfileSnapshot.id.asc())
        .limit(90)
        .all()
    )
    latest_snapshot = snapshots[-1] if snapshots else None

    alerts = (
        db.query(AIDialogSummary)
        .filter(AIDialogSummary.student_id == student_id)
        .order_by(AIDialogSummary.created_at.desc())
        .limit(20)
        .all()
    )
    alert_ids = [a.id for a in alerts]
    intervention_map: dict[int, list[CrisisIntervention]] = defaultdict(list)
    if alert_ids:
        for row in (
            db.query(CrisisIntervention)
            .filter(CrisisIntervention.alert_id.in_(alert_ids))
            .order_by(CrisisIntervention.created_at.desc())
            .all()
        ):
            intervention_map[row.alert_id].append(row)

    unresolved = [a for a in alerts if not a.resolved]
    unresolved_level = "normal"
    for item in unresolved:
        unresolved_level = _max_level(unresolved_level, _alert_level(item))
    profile_level = _level_from_risk(latest_snapshot.overall_risk) if latest_snapshot else "unassessed"
    risk_level = _max_level(profile_level, unresolved_level)
    risk_score = max(
        float(latest_snapshot.overall_risk or 0) if latest_snapshot else 0,
        float(LEVEL_SCORE.get(unresolved_level, 0)),
    )

    checkins = (
        db.query(PlanCheckin)
        .filter(
            PlanCheckin.student_id == student_id,
            PlanCheckin.check_date >= month_start,
            PlanCheckin.check_date <= month_end,
        )
        .order_by(PlanCheckin.check_date.asc())
        .all()
    )
    plan_ids = {c.plan_id for c in checkins}
    plan_titles = (
        dict(db.query(StudyPlan.id, StudyPlan.title).filter(StudyPlan.id.in_(plan_ids)).all())
        if plan_ids
        else {}
    )

    month_start_dt = datetime.combine(month_start, time.min)
    month_end_dt = datetime.combine(month_end + timedelta(days=1), time.min)
    emotions = (
        db.query(EmotionRecord)
        .filter(
            EmotionRecord.user_id == student_id,
            EmotionRecord.created_at >= month_start_dt,
            EmotionRecord.created_at < month_end_dt,
        )
        .order_by(EmotionRecord.created_at.asc())
        .all()
    )

    care_events = (
        db.query(CareEvent)
        .filter(CareEvent.student_id == student_id)
        .order_by(CareEvent.event_date.desc(), CareEvent.id.desc())
        .limit(30)
        .all()
    )

    process = _process_steps(snapshots, alerts, intervention_map, risk_level)

    return {
        "student": {
            "id": student.id,
            "name": student.name,
            "username": student.username,
            "class_name": student.class_name or "",
            "grade": student.grade or "",
            "college": student.college or "",
        },
        "month": month_key,
        "risk": {
            "level": risk_level,
            "label": LEVEL_LABEL.get(risk_level, risk_level),
            "score": round(risk_score, 1),
            "profile_level": profile_level,
            "overall_risk": round(float(latest_snapshot.overall_risk or 0), 1) if latest_snapshot else 0,
            "psychological_risk": round(float(latest_snapshot.psychological_risk or 0), 1) if latest_snapshot else 0,
            "snapshot_date": str(latest_snapshot.snapshot_date) if latest_snapshot else None,
        },
        "process": process,
        "snapshots": [
            {
                "date": str(s.snapshot_date),
                "overall_risk": round(float(s.overall_risk or 0), 1),
                "psychological_risk": round(float(s.psychological_risk or 0), 1),
                "academic_score": round(float(s.academic_score or 0), 1),
                "engagement_score": round(float(s.engagement_score or 0), 1),
                "growth_score": round(float(s.growth_score or 0), 1),
                "insights": s.key_insights or [],
            }
            for s in snapshots
        ],
        "alerts": [
            {
                "id": a.id,
                "level": _alert_level(a),
                "level_label": LEVEL_LABEL.get(_alert_level(a), _alert_level(a)),
                "summary": a.summary,
                "keywords": a.keywords_matched,
                "created_at": _iso(a.created_at),
                "resolved": bool(a.resolved),
                "resolved_at": _iso(a.resolved_at),
                "intervention_type": a.intervention_type.value if a.intervention_type else None,
                "intervention_note": a.intervention_note,
                "follow_up_date": str(a.follow_up_date) if a.follow_up_date else None,
                "interventions": [
                    {
                        "id": i.id,
                        "intervention_type": i.intervention_type.value if i.intervention_type else "",
                        "note": i.note or "",
                        "follow_up_date": str(i.follow_up_date) if i.follow_up_date else None,
                        "created_at": _iso(i.created_at),
                    }
                    for i in intervention_map.get(a.id, [])
                ],
            }
            for a in alerts
        ],
        "checkins": [
            {
                "date": str(c.check_date),
                "weekday": _weekday_zh(c.check_date),
                "minutes": int(c.minutes or 0),
                "note": c.note or "",
                "plan_title": plan_titles.get(c.plan_id, ""),
            }
            for c in checkins
        ],
        "emotions": [
            {
                "created_at": _iso(e.created_at),
                "date": e.created_at.date().isoformat() if e.created_at else None,
                "emotion": e.emotion,
                "label": EMOTION_LABELS.get(e.emotion, e.emotion),
                "source": e.source or "",
                "note": e.note or "",
            }
            for e in emotions
        ],
        "care_events": [
            {
                "id": e.id,
                "event_date": str(e.event_date),
                "event_type": safe_enum_val(e.event_type),
                "title": e.title,
                "note": e.note or "",
                "status": safe_enum_val(e.status),
                "created_at": _iso(e.created_at),
            }
            for e in care_events
        ],
        "ai_care_history": [
            {
                "id": e.id,
                "event_date": str(e.event_date),
                "title": e.title,
                "note": e.note or "",
                "created_at": _iso(e.created_at),
            }
            for e in care_events
            if (e.title or "").startswith("AI 关怀指令")
        ],
    }


class AiCareIn(BaseModel):
    instruction: str = Field(min_length=2, max_length=500)
    tone: str = "warm"


@router.post("/students/{student_id}/ai-care")
def send_ai_care(
    student_id: int,
    body: AiCareIn,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """管理员向该学生的 AI 成长导师下达关怀指令：写台账 + 站内通知 + 主动触达动作。"""
    student = (
        db.query(User)
        .filter(User.id == student_id, User.role == UserRole.STUDENT)
        .first()
    )
    if not student:
        raise HTTPException(404, "学生不存在")

    tone_prefix = {
        "warm": "想关心一下你",
        "encourage": "想给你一点鼓励",
        "remind": "想轻轻提醒你一下",
    }.get(body.tone, "想关心一下你")
    content = (
        f"AI 成长导师{tone_prefix}：{body.instruction.strip()}\n\n"
        "如果愿意，可以打开 AI 成长导师继续聊聊，我会一直在这里。"
    )

    event = CareEvent(
        teacher_id=user.id,
        student_id=student.id,
        event_type=CareEventType.OTHER,
        care_method="AI 关怀",
        event_date=date.today(),
        title=f"AI 关怀指令 · {student.name}",
        note=body.instruction.strip(),
        status=FollowUpStatus.DONE,
        done_at=datetime.now(timezone.utc),
    )
    db.add(event)
    db.flush()

    notification = send_notification(
        db,
        student.id,
        title="AI 成长导师想对你说",
        content=content,
        notification_type=NotificationType.SYSTEM,
        link="/student",
        related_id=event.id,
        sender_id=user.id,
    )

    action = ProactiveAction(
        student_id=student.id,
        rule_code="admin_ai_care",
        title="AI 成长导师想对你说",
        content=content,
        notification_id=notification.id,
    )
    db.add(action)
    db.commit()
    db.refresh(action)

    return {
        "ok": True,
        "event_id": event.id,
        "notification_id": notification.id,
        "proactive_id": action.id,
        "content": content,
    }