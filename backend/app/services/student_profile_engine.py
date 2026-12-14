import json
import logging
from datetime import datetime, timezone, date, timedelta
from collections import defaultdict

from sqlalchemy.orm import Session

from app.core.database import SessionLocal
from app.models.user import User, UserRole
from app.models.academic import Grade
from app.models.growth import GrowthRecord
from app.models.crisis import AIDialogSummary
from app.models.leave import LeaveRequest
from app.models.conversation import Conversation
from app.models.profile import StudentProfileSnapshot, ConversationSummary
from app.services.scoring import calc_radar_score, get_risk_indicators, get_trajectory, get_record_type_counts
from app.services.llm_service import _get_client, _get_llm_config
from app.services.prompts import build_student_insights_prompt
from app.utils.enum_helpers import safe_enum_val

logger = logging.getLogger(__name__)


def _naive_utc(dt: datetime | None) -> datetime | None:
    """统一成 naive UTC：库内 DateTime 不存时区（读出来是 naive），
    直接与 aware now 相减会抛 TypeError，导致画像刷新整批静默失败。"""
    if dt is None:
        return None
    return dt.astimezone(timezone.utc).replace(tzinfo=None) if dt.tzinfo else dt


def _detect_behavioral_patterns(db, student_id: int, now=None) -> dict:
    if now is None:
        now = datetime.now(timezone.utc)
    now_naive = _naive_utc(now)
    today = date.today()

    leave_count = db.query(LeaveRequest).filter(
        LeaveRequest.student_id == student_id,
        LeaveRequest.created_at >= now_naive - timedelta(days=90),
    ).count()
    leave_frequency = "high" if leave_count >= 5 else "medium" if leave_count >= 2 else "low"

    crises = db.query(AIDialogSummary).filter(
        AIDialogSummary.student_id == student_id
    ).order_by(AIDialogSummary.created_at.desc()).limit(5).all()
    if len(crises) >= 2:
        risk_values = {"normal": 0, "mild": 1, "moderate": 2, "severe": 3}
        levels = [risk_values.get(c.level.value, 0) for c in crises[:3]]
        crisis_trend = "worsening" if levels == sorted(levels, reverse=True) else "improving" if levels == sorted(levels) else "stable"
    else:
        crisis_trend = "stable"

    grades = db.query(Grade).filter(Grade.student_id == student_id).all()
    semesters = defaultdict(list)
    for g in grades:
        semesters[g.semester].append(g.gpa)
    sem_avgs = [(s, sum(gpas)/len(gpas)) for s, gpas in semesters.items()]
    sem_avgs.sort(key=lambda x: x[0])
    if len(sem_avgs) >= 2:
        diff = sem_avgs[-1][1] - sem_avgs[-2][1]
        grade_trajectory = "declining" if diff < -0.2 else "improving" if diff > 0.2 else "stable"
    else:
        grade_trajectory = "stable"

    convs_90d = db.query(Conversation).filter(
        Conversation.user_id == student_id,
        Conversation.created_at >= now_naive - timedelta(days=90),
    ).count()
    engagement_level = "high" if convs_90d > 20 else "medium" if convs_90d > 5 else "low"

    last_conv = db.query(Conversation).filter(
        Conversation.user_id == student_id
    ).order_by(Conversation.updated_at.desc()).first()
    last_at = _naive_utc(last_conv.updated_at) if last_conv else None
    inactive_days = max(0, (now_naive - last_at).days) if last_at else 999

    from app.models.plan import PlanCheckin, PlanTask, StudyPlan
    from app.models.study_resource import ResourceView

    plan_ids = [
        pid for (pid,) in db.query(StudyPlan.id).filter(StudyPlan.student_id == student_id).all()
    ]
    task_total = task_done = task_overdue = 0
    if plan_ids:
        tasks = db.query(PlanTask).filter(PlanTask.plan_id.in_(plan_ids)).all()
        task_total = len(tasks)
        task_done = sum(1 for t in tasks if safe_enum_val(t.status) == "done")
        task_overdue = sum(
            1 for t in tasks
            if t.due_date and t.due_date < date.today() and safe_enum_val(t.status) != "done"
        )
    since_30 = date.today() - timedelta(days=30)
    checkin_days_30 = db.query(PlanCheckin.check_date).filter(
        PlanCheckin.student_id == student_id,
        PlanCheckin.check_date >= since_30,
    ).distinct().count()
    resource_views_30 = db.query(ResourceView).filter(
        ResourceView.user_id == student_id,
        ResourceView.created_at >= datetime.combine(since_30, datetime.min.time()),
    ).count()

    return {
        "leave_frequency": leave_frequency,
        "crisis_trend": crisis_trend,
        "grade_trajectory": grade_trajectory,
        "engagement_level": engagement_level,
        "inactive_days": inactive_days,
        "plan_done_rate": round(task_done / task_total, 2) if task_total else 0,
        "plan_overdue": task_overdue,
        "checkin_days_30": checkin_days_30,
        "resource_views_30": resource_views_30,
    }


def _compute_dimension_scores(db, student_id: int, user=None) -> dict:
    if not user:
        user = db.query(User).filter(User.id == student_id).first()
    if not user:
        return {"academic": 0, "psychological_risk": 0, "engagement": 0, "growth": 0, "overall_risk": 0}

    records = db.query(GrowthRecord).filter(GrowthRecord.student_id == student_id).all()
    skills_data = user.skills_json or {"skills": [], "interests": []}
    raw_skills = skills_data.get("skills", [])
    skills = [s["name"] if isinstance(s, dict) else s for s in raw_skills]
    interests = skills_data.get("interests", [])

    type_counts = get_record_type_counts(records)
    n_records = len(records)
    n_skills = len(skills)
    n_interests = len(interests)

    academic = min(100, type_counts.get("honor", 0) * 15 + type_counts.get("paper", 0) * 30 + n_records * 3)
    growth = min(100, n_records * 10 + n_skills * 8 + type_counts.get("practice", 0) * 10)
    engagement = min(100, n_interests * 15 + type_counts.get("practice", 0) * 15)

    grades = db.query(Grade).filter(Grade.student_id == student_id).all()
    if grades:
        gpas = [g.gpa for g in grades if g.gpa]
        if gpas:
            academic = min(100, academic + (sum(gpas) / len(gpas)) * 15)

    # 计划完成率 / 打卡 / 资源使用：让画像反映“最近在做什么”，而不只看历史荣誉
    from datetime import date, timedelta
    from app.models.plan import PlanCheckin, PlanTask, StudyPlan
    from app.models.study_resource import ResourceView

    plan_ids = [
        pid for (pid,) in db.query(StudyPlan.id).filter(StudyPlan.student_id == student_id).all()
    ]
    task_total = task_done = 0
    if plan_ids:
        tasks = db.query(PlanTask).filter(PlanTask.plan_id.in_(plan_ids)).all()
        task_total = len(tasks)
        task_done = sum(1 for t in tasks if safe_enum_val(t.status) == "done")
    done_rate = (task_done / task_total) if task_total else 0.0
    since_30 = date.today() - timedelta(days=30)
    checkin_days_30 = {
        d for (d,) in db.query(PlanCheckin.check_date).filter(
            PlanCheckin.student_id == student_id,
            PlanCheckin.check_date >= since_30,
        ).all()
    }
    resource_views_30 = db.query(ResourceView).filter(
        ResourceView.user_id == student_id,
        ResourceView.created_at >= datetime.combine(since_30, datetime.min.time()),
    ).count()

    engagement = min(100, engagement + done_rate * 40 + len(checkin_days_30) * 2 + min(resource_views_30, 20))
    growth = min(100, growth + done_rate * 20 + min(len(checkin_days_30), 30) * 1.5)

    recent_crises = db.query(AIDialogSummary).filter(
        AIDialogSummary.student_id == student_id
    ).order_by(AIDialogSummary.created_at.desc()).limit(3).all()
    risk_values = {"normal": 0, "mild": 25, "moderate": 60, "severe": 90}
    psych_risk = 0
    for c in recent_crises:
        psych_risk = max(psych_risk, risk_values.get(safe_enum_val(c.level) or "normal", 0))
    if recent_crises and not recent_crises[0].resolved:
        psych_risk = min(100, psych_risk + 15)

    overall_risk = min(100, (100 - academic) * 0.3 + psych_risk * 0.4 + (100 - engagement) * 0.2 + (100 - growth) * 0.1)

    return {
        "academic": round(academic, 1),
        "psychological_risk": round(psych_risk, 1),
        "engagement": round(engagement, 1),
        "growth": round(growth, 1),
        "overall_risk": round(overall_risk, 1),
    }


async def _batch_generate_insights(db, students_batch: list[tuple[int, dict, dict]], max_retries=1):
    if not students_batch:
        return {}
    try:
        lines = []
        for sid, scores, patterns in students_batch:
            lines.append(
                f"学生ID={sid}：学业={scores['academic']}，心理风险={scores['psychological_risk']}，"
                f"参与度={scores['engagement']}，请假频率={patterns['leave_frequency']}，"
                f"危机趋势={patterns['crisis_trend']}，成绩轨迹={patterns['grade_trajectory']}"
            )
        prompt = build_student_insights_prompt(chr(10).join(lines))
        config = _get_llm_config()
        resp = await _get_client().chat.completions.create(
            model=config['model'],
            messages=[{"role": "user", "content": prompt}],
            temperature=0.3,
            response_format={"type": "json_object"},
        )
        content = resp.choices[0].message.content or "[]"
        cleaned = content.strip().strip("```json").strip("```").strip()
        results = json.loads(cleaned)
        if isinstance(results, dict) and "insights" in results:
            results = [results]
        return {r["student_id"]: r.get("insights", []) for r in results}
    except Exception:
        logger.exception("批量洞察生成失败")
        return {}


def _upsert_snapshot(db: Session, student_id: int, scores: dict, patterns: dict, insights: list) -> StudentProfileSnapshot:
    """同一天只保留一条画像快照：存在则更新，避免定时任务/重启重复插入。"""
    today = date.today()
    snapshot = (
        db.query(StudentProfileSnapshot)
        .filter(
            StudentProfileSnapshot.student_id == student_id,
            StudentProfileSnapshot.snapshot_date == today,
        )
        .order_by(StudentProfileSnapshot.id.desc())
        .first()
    )
    if snapshot is None:
        snapshot = StudentProfileSnapshot(student_id=student_id, snapshot_date=today)
        db.add(snapshot)
    snapshot.academic_score = scores["academic"]
    snapshot.psychological_risk = scores["psychological_risk"]
    snapshot.engagement_score = scores["engagement"]
    snapshot.growth_score = scores["growth"]
    snapshot.overall_risk = scores["overall_risk"]
    snapshot.behavioral_patterns = patterns
    snapshot.key_insights = insights or []
    return snapshot


def ensure_initial_profile(db: Session, student_id: int) -> StudentProfileSnapshot | None:
    """同步建立/刷新当天画像（不调用 LLM，注册与后台任务都可安全调用）。

    - 同一天已有快照则直接复用，避免重复插入；
    - 规则洞察保证 LLM 不可用时画像仍有可读内容。
    """
    user = db.query(User).filter(User.id == student_id).first()
    if not user:
        return None
    today = date.today()
    existing = (
        db.query(StudentProfileSnapshot)
        .filter(
            StudentProfileSnapshot.student_id == student_id,
            StudentProfileSnapshot.snapshot_date == today,
        )
        .order_by(StudentProfileSnapshot.id.desc())
        .first()
    )
    if existing:
        return existing

    scores = _compute_dimension_scores(db, student_id, user)
    patterns = _detect_behavioral_patterns(db, student_id)
    insights: list[str] = []
    if scores.get("overall_risk", 0) >= 60:
        insights.append("当前综合风险偏高，建议优先关注心理状态与学业压力。")
    elif scores.get("overall_risk", 0) >= 30:
        insights.append("存在一定风险信号，建议保持规律作息并主动记录学习进展。")
    if patterns.get("inactive_days", 0) >= 14:
        insights.append("最近两周活跃度偏低，可以从一个小目标开始恢复学习节奏。")
    if patterns.get("leave_frequency") == "high":
        insights.append("近 90 天请假较频繁，建议与管理员沟通是否存在持续性困难。")
    if not insights:
        insights.append("画像已建立，后续会随学习计划、打卡与资源使用持续更新。")

    snapshot = StudentProfileSnapshot(
        student_id=student_id,
        snapshot_date=today,
        academic_score=scores["academic"],
        psychological_risk=scores["psychological_risk"],
        engagement_score=scores["engagement"],
        growth_score=scores["growth"],
        overall_risk=scores["overall_risk"],
        behavioral_patterns=patterns,
        key_insights=insights,
    )
    db.add(snapshot)
    db.commit()
    db.refresh(snapshot)
    return snapshot


async def refresh_single_profile(db: Session, student_id: int) -> StudentProfileSnapshot | None:
    user = db.query(User).filter(User.id == student_id).first()
    if not user:
        return None
    scores = _compute_dimension_scores(db, student_id, user)
    patterns = _detect_behavioral_patterns(db, student_id)
    insights = await _batch_generate_insights(db, [(student_id, scores, patterns)])
    snapshot = _upsert_snapshot(db, student_id, scores, patterns, insights.get(student_id, []))
    db.commit()
    return snapshot


async def refresh_all_profiles():
    db = SessionLocal()
    try:
        students = db.query(User).filter(User.role == UserRole.STUDENT).all()
        batch_size = 5
        for i in range(0, len(students), batch_size):
            batch = students[i:i + batch_size]
            batch_data = []
            for s in batch:
                scores = _compute_dimension_scores(db, s.id, s)
                patterns = _detect_behavioral_patterns(db, s.id)
                batch_data.append((s.id, scores, patterns))
            insights_map = await _batch_generate_insights(db, batch_data)
            for s in batch:
                scores = _compute_dimension_scores(db, s.id, s)
                patterns = _detect_behavioral_patterns(db, s.id)
                _upsert_snapshot(db, s.id, scores, patterns, insights_map.get(s.id, []))
            db.commit()
            logger.info("已刷新学生画像 %d-%d / %d", i + 1, min(i + batch_size, len(students)), len(students))
    finally:
        db.close()


def get_latest_profile(db: Session, student_id: int) -> StudentProfileSnapshot | None:
    return db.query(StudentProfileSnapshot).filter(
        StudentProfileSnapshot.student_id == student_id
    ).order_by(StudentProfileSnapshot.snapshot_date.desc()).first()


def get_profile_history(db: Session, student_id: int, limit: int = 30):
    return db.query(StudentProfileSnapshot).filter(
        StudentProfileSnapshot.student_id == student_id
    ).order_by(StudentProfileSnapshot.snapshot_date.desc()).limit(limit).all()
