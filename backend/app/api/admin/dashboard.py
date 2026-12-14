from datetime import datetime, timedelta, timezone

from fastapi import APIRouter, Depends
from sqlalchemy.orm import Session
from sqlalchemy import func

from app.core.database import get_db
from app.core.deps import require_role
from app.models.user import User, UserRole
from app.models.crisis import AIDialogSummary
from app.models.academic import College
from app.models.knowledge import KnowledgeItem
from app.models.document import Document
from app.models.conversation import Conversation, ConversationMessage

router = APIRouter(tags=["admin"])

# 平均响应延迟统计窗口与采样上限（避免大表全量扫描）
RESPONSE_WINDOW_DAYS = 7
RESPONSE_SAMPLE_LIMIT = 4000
# 单次「提问 → 回复」间隔超过该秒数视为中断（用户中途离开等），不计入均值
RESPONSE_MAX_INTERVAL_SECONDS = 300


def _avg_response_time(db: Session, days: int = RESPONSE_WINDOW_DAYS) -> float:
    """智能体平均响应延迟（秒）。

    取近 N 天内的会话消息，按会话分组、时间排序，统计「用户提问(user) →
    紧邻的 AI 回复(assistant)」时间差的均值。跨会话、AI 主动问候（无前置
    提问）不计入；间隔异常（<=0 或 > RESPONSE_MAX_INTERVAL_SECONDS）剔除。
    为控制开销只采样最近 RESPONSE_SAMPLE_LIMIT 条消息。
    """
    since = (datetime.now(timezone.utc) - timedelta(days=days)).replace(tzinfo=None)
    rows = (
        db.query(
            ConversationMessage.conversation_id,
            ConversationMessage.role,
            ConversationMessage.timestamp,
            ConversationMessage.id,
        )
        .filter(ConversationMessage.timestamp >= since)
        .order_by(
            ConversationMessage.timestamp.desc(),
            ConversationMessage.id.desc(),
        )
        .limit(RESPONSE_SAMPLE_LIMIT)
        .all()
    )

    # 采样结果是「最近 N 条」，需按会话内时间正序重排后才能正确配对相邻消息
    rows.sort(key=lambda r: (r[0], r[2] or datetime.min, r[3]))

    deltas: list[float] = []
    prev_conv: int | None = None
    prev_role: str | None = None
    prev_ts: datetime | None = None
    for conv_id, role, ts, _msg_id in rows:
        if (
            conv_id == prev_conv
            and prev_role == "user"
            and role == "assistant"
            and ts is not None
            and prev_ts is not None
        ):
            delta = (ts - prev_ts).total_seconds()
            if 0 < delta <= RESPONSE_MAX_INTERVAL_SECONDS:
                deltas.append(delta)
        prev_conv, prev_role, prev_ts = conv_id, role, ts

    if not deltas:
        return 0.0
    return round(sum(deltas) / len(deltas), 2)


# ========== 仪表盘统计 ==========

@router.get("/dashboard")
def dashboard_stats(
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    teacher_count = 0  # 教师端已下线，保留字段兼容旧前端
    admin_count = db.query(User).filter(User.role == UserRole.ADMIN).count()
    student_count = db.query(User).filter(User.role == UserRole.STUDENT).count()
    college_count = db.query(College).count()
    knowledge_count = db.query(KnowledgeItem).count()
    document_count = db.query(Document).count()

    student_gender_rows = db.query(User.gender, func.count(User.id)).filter(
        User.role == UserRole.STUDENT, User.gender.isnot(None)
    ).group_by(User.gender).all()
    student_gender_stats = {g or "未知": c for g, c in student_gender_rows}

    teacher_gender_stats: dict = {}
    teacher_college_stats: list = []

    conversation_count = db.query(Conversation).count()
    message_count = db.query(ConversationMessage).count()

    college_rows = db.query(User.college, func.count(User.id)).filter(
        User.role == UserRole.STUDENT, User.college.isnot(None)
    ).group_by(User.college).all()
    college_stats = [{"college": c, "count": n} for c, n in college_rows]

    teacher_college_stats: list = []

    crisis_sub = db.query(
        AIDialogSummary.student_id,
        AIDialogSummary.level,
        func.row_number().over(
            partition_by=AIDialogSummary.student_id,
            order_by=AIDialogSummary.created_at.desc()
        ).label("rn")
    ).filter(AIDialogSummary.resolved.is_(False)).subquery()

    crisis_counts = db.query(crisis_sub.c.level, func.count(crisis_sub.c.student_id)).filter(
        crisis_sub.c.rn == 1
    ).group_by(crisis_sub.c.level).all()
    crisis_stats = [{"level": level.value, "count": n} for level, n in crisis_counts]

    no_crisis = student_count - sum(n for _, n in crisis_counts)
    if no_crisis > 0:
        crisis_stats.append({"level": "none", "count": no_crisis})

    return {
        "teacher_count": teacher_count,
        "admin_count": admin_count,
        "student_count": student_count,
        "college_count": college_count,
        "knowledge_count": knowledge_count,
        "document_count": document_count,
        "student_gender_stats": student_gender_stats,
        "teacher_gender_stats": teacher_gender_stats,
        "conversation_count": conversation_count,
        "message_count": message_count,
        "college_stats": college_stats,
        "teacher_college_stats": teacher_college_stats,
        "crisis_stats": crisis_stats,
        "avg_response_time": _avg_response_time(db),
    }


@router.get("/dashboard/trends")
def dashboard_trends(
    days: int = 30,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """运营趋势：活跃用户 / AI 消息 / 工具调用 / 资源访问 / 打卡 + 资源榜。"""
    from app.models.agent_audit import AgentToolCall
    from app.models.study_resource import ResourceView, StudyResource
    from app.models.plan import PlanCheckin

    days = max(7, min(int(days or 30), 90))
    start_date = (datetime.now(timezone.utc) - timedelta(days=days - 1)).date()
    start_dt = datetime.combine(start_date, datetime.min.time())
    dates = [(start_date + timedelta(days=i)).isoformat() for i in range(days)]
    idx = {d: i for i, d in enumerate(dates)}

    def _series(rows) -> list[int]:
        out = [0] * days
        for day, cnt in rows:
            key = str(day)[:10]
            if key in idx:
                out[idx[key]] = int(cnt or 0)
        return out

    dau_rows = (
        db.query(func.date(User.last_active_at), func.count(func.distinct(User.id)))
        .filter(User.last_active_at.isnot(None), User.last_active_at >= start_dt)
        .group_by(func.date(User.last_active_at))
        .all()
    )
    msg_rows = (
        db.query(func.date(ConversationMessage.timestamp), func.count(ConversationMessage.id))
        .filter(ConversationMessage.timestamp >= start_dt)
        .group_by(func.date(ConversationMessage.timestamp))
        .all()
    )
    tool_rows = (
        db.query(func.date(AgentToolCall.created_at), func.count(AgentToolCall.id))
        .filter(AgentToolCall.created_at >= start_dt)
        .group_by(func.date(AgentToolCall.created_at))
        .all()
    )
    view_rows = (
        db.query(func.date(ResourceView.created_at), func.count(ResourceView.id))
        .filter(ResourceView.created_at >= start_dt)
        .group_by(func.date(ResourceView.created_at))
        .all()
    )
    checkin_rows = (
        db.query(PlanCheckin.check_date, func.count(PlanCheckin.id))
        .filter(PlanCheckin.check_date >= start_date)
        .group_by(PlanCheckin.check_date)
        .all()
    )
    top_resources = [
        {
            "id": r.id,
            "title": r.title,
            "category": r.category,
            "view_count": r.view_count or 0,
            "download_count": r.download_count or 0,
        }
        for r in (
            db.query(StudyResource)
            .filter(StudyResource.status == "published")
            .order_by(StudyResource.view_count.desc(), StudyResource.id.desc())
            .limit(10)
            .all()
        )
    ]
    return {
        "days": dates,
        "dau": _series(dau_rows),
        "messages": _series(msg_rows),
        "tool_calls": _series(tool_rows),
        "resource_views": _series(view_rows),
        "checkins": _series(checkin_rows),
        "top_resources": top_resources,
    }
