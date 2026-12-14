"""AI 关怀助手（本地规则引擎）：求助分诊、表扬/家访建议、关怀事项建议。

不依赖外部 LLM：基于画像风险、心理预警、打卡、情绪与既往关怀记录生成可执行建议，
并明确标注依据，保证演示与离线环境可用。
"""
from __future__ import annotations

from datetime import date, datetime, timedelta

from sqlalchemy import func
from sqlalchemy.orm import Session

from app.models.care_center import CareEvent, CareEventType, FollowUpStatus, HomeVisitRecord, PraiseRecord
from app.models.crisis import AIDialogSummary, CrisisLevel
from app.models.emotion import EmotionRecord
from app.models.help_request import HelpRequest, HelpRequestStatus
from app.models.notification import NotificationType
from app.models.plan import PlanCheckin
from app.models.profile import StudentProfileSnapshot
from app.models.user import User, UserRole
from app.services.notification_service import send_notification
from app.utils.enum_helpers import safe_enum_val

RISK_LABEL = {"severe": "高危", "moderate": "中危", "mild": "轻度", "normal": "正常"}
RISK_ORDER = {"severe": 0, "moderate": 1, "mild": 2, "normal": 3}
EMOTION_LABEL = {
    "happy": "开心", "sad": "难过", "angry": "生气", "fearful": "害怕",
    "disgusted": "厌恶", "surprised": "惊讶", "neutral": "平静",
    "positive": "积极", "negative": "低落",
}
POSITIVE_EMOTIONS = {"happy", "positive", "surprised"}

SEVERE_KEYWORDS = (
    "自杀", "自残", "轻生", "想死", "不想活", "活着没意思", "结束生命",
    "撑不下去", "绝望", "割腕", "跳楼", "伤害自己", "吃了药",
)
MODERATE_KEYWORDS = (
    "焦虑", "抑郁", "失眠", "崩溃", "压力很大", "害怕", "孤独",
    "霸凌", "被欺负", "不想上学", "厌学",
)


def _risk_level(score: float | None) -> str:
    value = float(score or 0)
    if value >= 60:
        return "severe"
    if value >= 40:
        return "moderate"
    if value >= 20:
        return "mild"
    return "normal"


def _student(db: Session, student_id: int) -> User:
    student = (
        db.query(User)
        .filter(User.id == student_id, User.role == UserRole.STUDENT)
        .first()
    )
    if not student:
        raise ValueError("学生不存在")
    return student


def student_context(db: Session, student_id: int) -> dict:
    """汇总生成建议所需的上下文。"""
    student = _student(db, student_id)
    today = date.today()

    snapshot = (
        db.query(StudentProfileSnapshot)
        .filter(StudentProfileSnapshot.student_id == student_id)
        .order_by(StudentProfileSnapshot.snapshot_date.desc(), StudentProfileSnapshot.id.desc())
        .first()
    )
    alert = (
        db.query(AIDialogSummary)
        .filter(AIDialogSummary.student_id == student_id)
        .order_by(AIDialogSummary.resolved.asc(), AIDialogSummary.created_at.desc())
        .first()
    )
    checkin7 = (
        db.query(func.count(PlanCheckin.id))
        .filter(
            PlanCheckin.student_id == student_id,
            PlanCheckin.check_date >= today - timedelta(days=7),
        )
        .scalar()
        or 0
    )
    checkin30 = (
        db.query(func.count(PlanCheckin.id))
        .filter(
            PlanCheckin.student_id == student_id,
            PlanCheckin.check_date >= today - timedelta(days=30),
        )
        .scalar()
        or 0
    )
    emotion = (
        db.query(EmotionRecord)
        .filter(EmotionRecord.user_id == student_id)
        .order_by(EmotionRecord.created_at.desc())
        .first()
    )
    care_count = (
        db.query(func.count(CareEvent.id))
        .filter(CareEvent.student_id == student_id)
        .scalar()
        or 0
    )
    visits = (
        db.query(func.count(HomeVisitRecord.id))
        .filter(
            HomeVisitRecord.student_id == student_id,
            HomeVisitRecord.is_deleted.is_(False),
        )
        .scalar()
        or 0
    )
    praises = (
        db.query(func.count(PraiseRecord.id))
        .filter(
            PraiseRecord.student_id == student_id,
            PraiseRecord.is_deleted.is_(False),
        )
        .scalar()
        or 0
    )

    profile_level = _risk_level(snapshot.overall_risk) if snapshot else "normal"
    alert_level = safe_enum_val(alert.level) if alert and not alert.resolved else "normal"
    risk_level = profile_level
    if alert_level in ("severe", "moderate") and RISK_ORDER[alert_level] < RISK_ORDER[risk_level]:
        risk_level = alert_level

    return {
        "student_id": student.id,
        "student_name": student.name,
        "class_name": student.class_name or "",
        "risk_level": risk_level,
        "risk_label": RISK_LABEL.get(risk_level, risk_level),
        "risk_score": round(float(snapshot.overall_risk or 0), 1) if snapshot else 0,
        "psychological_risk": round(float(snapshot.psychological_risk or 0), 1) if snapshot else 0,
        "snapshot_date": str(snapshot.snapshot_date) if snapshot else None,
        "alert_id": alert.id if alert else None,
        "alert_summary": alert.summary if alert else None,
        "alert_resolved": bool(alert.resolved) if alert else None,
        "alert_level": safe_enum_val(alert.level) if alert else None,
        "checkin_7d": int(checkin7),
        "checkin_30d": int(checkin30),
        "last_emotion": emotion.emotion if emotion else None,
        "last_emotion_label": EMOTION_LABEL.get(emotion.emotion, emotion.emotion) if emotion else None,
        "care_count": int(care_count),
        "visit_count": int(visits),
        "praise_count": int(praises),
    }


def praise_suggestion(db: Session, student_id: int) -> dict:
    ctx = student_context(db, student_id)
    basis: list[str] = []

    if ctx["checkin_7d"] >= 5:
        basis.append(f"近 7 天完成 {ctx['checkin_7d']} 次学习打卡")
    if ctx["last_emotion"] in POSITIVE_EMOTIONS:
        basis.append(f"最近情绪状态为「{ctx['last_emotion_label']}」")
    if ctx["risk_level"] in ("severe", "moderate"):
        basis.append(f"当前{ctx['risk_label']}，需要正向支持")
    if ctx["alert_summary"]:
        basis.append("存在未闭环心理预警，适合温和鼓励")
    if not basis:
        basis.append("近期学习与生活状态平稳")

    if ctx["checkin_7d"] >= 5:
        reason = f"近 7 天坚持完成 {ctx['checkin_7d']} 次学习打卡，保持稳定学习节奏"
        badge = "自律之星"
    elif ctx["last_emotion"] in POSITIVE_EMOTIONS:
        reason = "近期情绪状态积极，能主动调整自己并保持学习投入"
        badge = "积极心态星"
    elif ctx["risk_level"] in ("severe", "moderate"):
        reason = "面对近期压力仍坚持学习与生活，展现出很强的韧性"
        badge = "韧性成长星"
    else:
        reason = "近期表现平稳，持续参与学习与校园活动"
        badge = "稳步成长星"

    message = (
        f"看到你{reason}，想对你说：你的努力和坚持值得被看见，继续保持！"
        "如果最近有压力，也欢迎来 AI 成长导师这里聊聊。"
    )
    return {
        **ctx,
        "basis": basis,
        "reason": reason,
        "badge_name": badge,
        "praise_type": "badge",
        "message": message,
    }


def visit_suggestion(db: Session, student_id: int) -> dict:
    ctx = student_context(db, student_id)
    basis: list[str] = []
    parts: list[str] = [f"围绕当前{ctx['risk_label']}风险进行沟通"]

    if ctx["alert_summary"]:
        basis.append("存在心理预警")
        parts.append(f"重点了解预警事件「{ctx['alert_summary'][:40]}」后的情绪、睡眠与学习状态")
    if ctx["last_emotion"] in ("sad", "negative", "fearful", "angry"):
        basis.append(f"最近情绪为「{ctx['last_emotion_label']}」")
        parts.append("关注近期情绪波动，了解压力来源与支持系统")
    if ctx["checkin_30d"] == 0:
        basis.append("近 30 天无学习打卡")
        parts.append("了解近期学习投入下降的原因，协商可执行的小目标")
    if ctx["risk_level"] in ("severe", "moderate"):
        basis.append(f"综合风险 {ctx['risk_score']} 分")
        parts.append("与家长确认家庭支持情况，共同制定一周跟进计划")
    else:
        parts.append("了解学生近期生活与学习安排，给予正向支持")
    if not basis:
        basis.append("常规关怀回访")

    method = "school" if ctx["risk_level"] == "severe" else "phone" if ctx["risk_level"] == "moderate" else "video"
    follow_up = (
        "3 天后回访学生情绪与安全情况"
        if ctx["risk_level"] == "severe"
        else "1 周后回访学生情绪与学习状态"
        if ctx["risk_level"] == "moderate"
        else "2 周后回访学生近况"
    )
    return {
        **ctx,
        "basis": basis,
        "method": method,
        "content": "；".join(parts) + "。",
        "follow_up": follow_up,
    }


def help_triage(category: str, content: str) -> tuple[str, str]:
    text = content or ""
    severe_hits = [k for k in SEVERE_KEYWORDS if k in text]
    if severe_hits:
        return "severe", f"命中高危关键词：{'、'.join(severe_hits[:3])}"
    if category == "mental":
        return "moderate", "心理情绪类求助，需要人工关注"
    moderate_hits = [k for k in MODERATE_KEYWORDS if k in text]
    if moderate_hits:
        return "moderate", f"命中关注关键词：{'、'.join(moderate_hits[:3])}"
    return "mild", "一般学业/生活/关系类求助，可由 AI 先回复"


def help_reply_text(level: str, category: str, content: str) -> str:
    if level == "severe":
        return (
            "已收到你的求助。请先确保自己处在安全环境，尽量联系身边信任的人陪伴你；"
            "管理员会立即介入。如果你有伤害自己的念头，请马上拨打 120 / 110 或当地心理援助热线。"
        )
    if level == "moderate":
        return (
            "已收到你的求助，AI 已标记为需要人工关注，管理员会尽快联系你。"
            "在等待期间，可以先把最困扰你的一件事写下来，或先做一次深呼吸让自己缓一缓。"
        )
    if category == "academic":
        tip = "可以先梳理具体卡点，把任务拆成更小的步骤，先完成最容易开始的一步。"
    elif category == "life":
        tip = "可以先整理具体困难与需要的支持，管理员会协助对接学校帮扶渠道。"
    elif category == "relation":
        tip = "先照顾好自己的感受，必要时和信任的同学、老师聊聊，不必一个人扛着。"
    else:
        tip = "可以把具体情况再补充一些，方便管理员更准确地帮助你。"
    return f"你好，我是 AI 关怀助手。已收到你的求助。{tip}如果情况持续或加重，可以继续在这里留言。"


def handle_help_request(db: Session, request: HelpRequest, admin: User) -> dict:
    """AI 分诊求助：轻度直接回复办结；中/重度转人工并留痕。"""
    if request.status == HelpRequestStatus.RESOLVED:
        raise ValueError("该求助已处理")
    if request.ai_level and request.status == HelpRequestStatus.PROCESSING:
        return {
            "ai_level": request.ai_level,
            "ai_reason": request.ai_reason,
            "required_human": request.ai_level in ("moderate", "severe"),
            "reply": request.reply,
        }

    level, reason = help_triage(request.category or "other", request.content or "")
    reply_text = help_reply_text(level, request.category or "other", request.content or "")
    now = datetime.now()

    request.ai_level = level
    request.ai_reason = reason
    request.ai_handled = level == "mild"
    request.teacher_id = admin.id
    request.replied_at = now
    request.reply = reply_text
    request.status = (
        HelpRequestStatus.RESOLVED if level == "mild" else HelpRequestStatus.PROCESSING
    )

    # 高危求助同时落到危机预警 + 关怀台账，保证后续可追踪
    if level == "severe":
        db.add(AIDialogSummary(
            student_id=request.student_id,
            summary=f"学生求助升级：{(request.content or '')[:120]}",
            level=CrisisLevel.SEVERE,
            keywords_matched=",".join(k for k in SEVERE_KEYWORDS if k in (request.content or "")) or None,
            triage_status="alert",
            judge_reason="help_request_ai",
        ))
        db.add(CareEvent(
            teacher_id=admin.id,
            student_id=request.student_id,
            event_type=CareEventType.OTHER,
            care_method="危机转介",
            event_date=date.today(),
            title=f"AI 求助分诊：高危转人工 · {reason}",
            note=(request.content or "")[:300],
            status=FollowUpStatus.PENDING,
        ))

    db.commit()
    db.refresh(request)

    title = (
        "AI 关怀助手回复了你的求助"
        if level == "mild"
        else "你的求助已转人工处理"
    )
    try:
        send_notification(
            db,
            user_id=request.student_id,
            title=title,
            content=reply_text[:160],
            notification_type=NotificationType.SYSTEM,
            link="/student/emotion",
            related_id=request.id,
        )
    except Exception:  # noqa: BLE001 通知为旁路
        db.rollback()

    return {
        "ai_level": level,
        "ai_reason": reason,
        "required_human": level in ("moderate", "severe"),
        "reply": reply_text,
    }


def suggest_care_events(db: Session, admin: User, limit: int = 5) -> list[dict]:
    """为高危/中危且近 7 天没有待办关怀事项的学生生成 AI 关怀建议。"""
    from app.api.care_psychology import _overview_rows

    rows = _overview_rows(db)
    candidates = [
        r for r in rows
        if r["risk_level"] in ("severe", "moderate")
    ]
    since = datetime.now() - timedelta(days=7)
    created: list[dict] = []
    for row in candidates:
        if len(created) >= limit:
            break
        exists = (
            db.query(CareEvent.id)
            .filter(
                CareEvent.student_id == row["student_id"],
                CareEvent.status == FollowUpStatus.PENDING,
                CareEvent.created_at >= since,
            )
            .first()
        )
        if exists:
            continue
        notes = [
            f"风险等级：{row['risk_label']}（{row['risk_score']} 分）",
            f"近 7 天打卡 {row['checkin_7d']} 次",
        ]
        if row.get("alert_summary"):
            notes.append(f"最新预警：{row['alert_summary'][:80]}")
        if row.get("last_emotion_label"):
            notes.append(f"最近情绪：{row['last_emotion_label']}")
        event = CareEvent(
            teacher_id=admin.id,
            student_id=row["student_id"],
            event_type=CareEventType.DIFFICULTY,
            care_method="心理疏导",
            event_date=date.today(),
            title=f"AI 关怀建议：{row['risk_label']}学生跟进",
            note="；".join(notes),
            auto_generated=True,
            status=FollowUpStatus.PENDING,
        )
        db.add(event)
        db.flush()
        created.append({
            "id": event.id,
            "student_id": row["student_id"],
            "student_name": row["name"],
            "title": event.title,
            "note": event.note,
        })
    db.commit()
    return created