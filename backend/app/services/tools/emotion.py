"""学生端情绪树洞工具 handlers：写入情绪记录、查询情绪节律 / 生活习性画像。

与 `GET /api/emotions/rhythm`（Java HabitProfileService）口径保持一致：
情绪均值映射 [-2, 2]（positive=2 / neutral=0 / negative=-2 等），
日期按 Asia/Shanghai 本地日聚合，写入时间为 naive UTC。
"""

from __future__ import annotations

from datetime import date, datetime, timedelta, timezone

from sqlalchemy.orm import Session

from app.models.emotion import EmotionRecord
from app.models.plan import PlanCheckin
from app.models.study_session import StudySession
from app.models.user import User

# 情绪标签 → 中文 / 图标 / 分值（与前端 EmotionTrashPanel 的 emoji/color 及 Java 侧一致）
EMOTION_META: dict[str, dict] = {
    "happy": {"label": "开心", "emoji": "😄", "score": 2.0},
    "surprised": {"label": "惊讶", "emoji": "😲", "score": 1.0},
    "neutral": {"label": "平静", "emoji": "😐", "score": 0.0},
    "sad": {"label": "难过", "emoji": "😢", "score": -1.5},
    "fearful": {"label": "害怕", "emoji": "😨", "score": -1.5},
    "angry": {"label": "生气", "emoji": "😡", "score": -1.5},
    "disgusted": {"label": "厌恶", "emoji": "😖", "score": -1.5},
    "negative": {"label": "低落", "emoji": "🫥", "score": -1.0},
}
POSITIVE_EMOTIONS = ("happy", "surprised", "neutral")
NEGATIVE_EMOTIONS = ("sad", "angry", "fearful", "disgusted", "negative")

TRIGGER_LABELS: dict[str, str] = {
    "study": "学习压力",
    "relation": "人际关系",
    "sleep": "睡眠",
    "family": "家庭",
    "other": "其他",
}

LOCAL_TZ = timezone(timedelta(hours=8))


def _utc_naive_now() -> datetime:
    return datetime.now(timezone.utc).replace(tzinfo=None)


def _local_today() -> date:
    return datetime.now(LOCAL_TZ).date()


def _record_dict(rec: EmotionRecord) -> dict:
    meta = EMOTION_META.get(rec.emotion or "", {"label": rec.emotion or "未知", "emoji": "🙂"})
    trigger = rec.trigger_tag if rec.trigger_tag in TRIGGER_LABELS else None
    return {
        "id": rec.id,
        "emotion": rec.emotion,
        "emotion_label": meta["label"],
        "emoji": meta["emoji"],
        "confidence": round(float(rec.confidence or 0), 2),
        "note": rec.note or "",
        "trigger_tag": trigger,
        "trigger_label": TRIGGER_LABELS.get(trigger or "", ""),
        "source": rec.source or "manual",
        "created_at": rec.created_at.strftime("%Y-%m-%d %H:%M") if rec.created_at else "",
        "resolved": rec.resolved_at is not None,
    }


def _record_emotion(db: Session, args: dict, user: User) -> dict:
    """把学生表达的情绪写入情绪台账（source=ai_dialog，与 AI 对话自动入账同源）。"""
    emotion = str(args.get("emotion") or "").strip().lower()
    if emotion not in EMOTION_META:
        options = "、".join(f"{k}({v['label']})" for k, v in EMOTION_META.items())
        return {
            "success": False,
            "message": f"未识别情绪「{emotion or '空'}」，可选：{options}。请先让学生确认此刻的情绪再记录。",
        }

    try:
        confidence = float(args.get("confidence", 1.0))
    except (TypeError, ValueError):
        confidence = 1.0
    confidence = max(0.0, min(1.0, confidence))

    note = str(args.get("note") or "").strip()[:200] or None
    trigger = str(args.get("trigger_tag") or "").strip().lower()
    trigger_tag = trigger if trigger in TRIGGER_LABELS else None

    rec = EmotionRecord(
        user_id=user.id,
        emotion=emotion,
        confidence=confidence,
        source="ai_dialog",
        note=note,
        trigger_tag=trigger_tag,
        created_at=_utc_naive_now(),
    )
    db.add(rec)
    db.commit()
    db.refresh(rec)

    meta = EMOTION_META[emotion]
    extra = []
    if trigger_tag:
        extra.append(f"触发事件：{TRIGGER_LABELS[trigger_tag]}")
    if note:
        extra.append(f"备注：{note}")
    return {
        "success": True,
        "record": _record_dict(rec),
        "message": (
            f"已把你的{meta['emoji']}「{meta['label']}」记进情绪树洞"
            + ("（" + "，".join(extra) + "）" if extra else "")
            + "。想多聊聊的话我随时在；也可以到「情绪树洞」看看最近的情绪节律。"
        ),
    }


def _habit_snapshot(db: Session, user: User) -> dict:
    """近 7 天生活习性：打卡天数 / 连击 / 专注时长（与节律报告口径一致）。"""
    today = _local_today()
    week_ago = today - timedelta(days=6)

    checkin_days: set[date] = set()
    try:
        rows = (
            db.query(PlanCheckin.check_date)
            .filter(PlanCheckin.student_id == user.id, PlanCheckin.check_date >= week_ago)
            .all()
        )
        checkin_days = {r[0] for r in rows if r[0]}
    except Exception:
        checkin_days = set()

    # 连续打卡（向前回溯，今天未打卡给 1 天宽限）
    streak = 0
    try:
        all_days = {
            r[0]
            for r in db.query(PlanCheckin.check_date)
            .filter(PlanCheckin.student_id == user.id)
            .all()
            if r[0]
        }
        cursor = today if today in all_days else today - timedelta(days=1)
        if today not in all_days and cursor not in all_days:
            cursor = None
        while cursor is not None and cursor in all_days:
            streak += 1
            cursor -= timedelta(days=1)
    except Exception:
        streak = 0

    focus_minutes = 0
    try:
        rows = (
            db.query(StudySession.actual_minutes)
            .filter(
                StudySession.student_id == user.id,
                StudySession.study_date >= week_ago,
                StudySession.mode == "focus",
            )
            .all()
        )
        focus_minutes = int(sum((r[0] or 0) for r in rows))
    except Exception:
        focus_minutes = 0

    return {
        "checkin_days_7d": len(checkin_days),
        "checkin_streak": streak,
        "focus_minutes_7d": focus_minutes,
    }


def _query_emotion_habits(db: Session, args: dict, user: User) -> dict:
    """近 N 天情绪节律 + 生活习性画像（情绪分布 / 逐日曲线 / 触发事件 / 习性）。"""
    try:
        days = int(args.get("days") or 14)
    except (TypeError, ValueError):
        days = 14
    days = max(7, min(days, 30))

    since = _utc_naive_now() - timedelta(days=days)
    records = (
        db.query(EmotionRecord)
        .filter(EmotionRecord.user_id == user.id, EmotionRecord.created_at >= since)
        .order_by(EmotionRecord.created_at.asc())
        .all()
    )

    counts: dict[str, int] = {}
    trigger_counts: dict[str, int] = {}
    by_day: dict[date, list[EmotionRecord]] = {}
    for rec in records:
        counts[rec.emotion] = counts.get(rec.emotion, 0) + 1
        if rec.trigger_tag in TRIGGER_LABELS:
            trigger_counts[rec.trigger_tag] = trigger_counts.get(rec.trigger_tag, 0) + 1
        if rec.created_at:
            local_day = (rec.created_at.replace(tzinfo=timezone.utc) + timedelta(hours=8)).date()
            by_day.setdefault(local_day, []).append(rec)

    breakdown = [
        {
            "emotion": e,
            "label": EMOTION_META.get(e, {}).get("label", e),
            "count": c,
            "percent": round(c * 100.0 / len(records), 1),
        }
        for e, c in sorted(counts.items(), key=lambda kv: kv[1], reverse=True)
    ]

    total = len(records)
    pos = sum(c for e, c in counts.items() if e in POSITIVE_EMOTIONS)
    neg = sum(c for e, c in counts.items() if e in NEGATIVE_EMOTIONS)
    dominant = breakdown[0]["label"] if breakdown else ""

    today = _local_today()
    curve: list[dict] = []
    for offset in range(days - 1, -1, -1):
        d = today - timedelta(days=offset)
        day_records = by_day.get(d, [])
        if day_records:
            avg = round(
                sum(EMOTION_META.get(r.emotion, {}).get("score", 0.0) for r in day_records) / len(day_records),
                2,
            )
            top = max(
                {r.emotion: sum(1 for x in day_records if x.emotion == r.emotion) for r in day_records}.items(),
                key=lambda kv: kv[1],
            )[0]
            dominant_label = EMOTION_META.get(top, {}).get("label", top)
        else:
            avg = None
            dominant_label = ""
        curve.append({
            "date": d.strftime("%m-%d"),
            "count": len(day_records),
            "score": avg,
            "dominant": dominant_label,
        })

    # 最近连续低落天数（从今天或昨天往前数）
    low_streak = 0
    cursor = today
    while True:
        day_records = by_day.get(cursor, [])
        if not day_records:
            if cursor == today:
                cursor -= timedelta(days=1)
                continue
            break
        avg = sum(EMOTION_META.get(r.emotion, {}).get("score", 0.0) for r in day_records) / len(day_records)
        if avg <= -0.5:
            low_streak += 1
            cursor -= timedelta(days=1)
        else:
            break

    triggers = [
        {"tag": t, "label": TRIGGER_LABELS[t], "count": c}
        for t, c in sorted(trigger_counts.items(), key=lambda kv: kv[1], reverse=True)
    ]

    recent = [_record_dict(r) for r in records[-5:]][::-1]
    habits = _habit_snapshot(db, user)

    if total == 0:
        summary = f"近 {days} 天还没有情绪记录。可以在情绪树洞里写下一句此刻的心情，我会帮你慢慢看出规律。"
    else:
        bits = [f"近 {days} 天共记录 {total} 条情绪，主导情绪是「{dominant}」"]
        if neg:
            bits.append(f"负向占比 {round(neg * 100.0 / total)}%")
        if triggers:
            bits.append("最常见触发是「" + triggers[0]["label"] + "」")
        summary = "；".join(bits) + "。"

    return {
        "success": True,
        "days": days,
        "total": total,
        "dominant": dominant,
        "positive_count": pos,
        "negative_count": neg,
        "positive_percent": round(pos * 100.0 / total, 1) if total else 0.0,
        "low_mood_streak_days": low_streak,
        "breakdown": breakdown,
        "triggers": triggers,
        "curve": curve,
        "habits": habits,
        "recent": recent,
        "summary": summary,
        "message": summary,
    }
