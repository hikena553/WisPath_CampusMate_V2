"""学习计划模块（学习计划管理 / 任务管理 / 打卡闭环 / 数字赋能增强）

- 计划 CRUD：主题、周期(起止日期)、目标、阶段，可挂在长期目标下
- 任务 CRUD：标题、说明、截止时间、优先级；状态流转 待办→进行中→已完成
- 打卡闭环：任务打卡记录时长、连续打卡 streak、今日任务视图
- 数字赋能：完成率/进度计算、AI 顺延/重排建议、逾期/到期站内提醒、长期目标建联
"""
from datetime import date, timedelta, datetime, timezone

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field
from sqlalchemy import func, text
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user
from app.models.user import User
from app.models.plan import (GrowthGoal, StudyPlan, PlanTask, PlanTaskRecord, PlanCheckin, PlanStage,
                             GoalStatus, PlanStatus, TaskStatus, StageStatus, TaskPriority,
                             TaskKind, TaskMetric)
from app.models.study_session import StudySession
from app.models.external_platform import ExternalPlatform
from app.schemas.plan import (
    GrowthGoalCreate, GrowthGoalUpdate, GrowthGoalOut,
    StudyPlanCreate, StudyPlanUpdate, StudyPlanOut,
    PlanTaskCreate, PlanTaskUpdate, PlanTaskOut, QuickTaskCreate,
    PlanStageCreate, PlanStageUpdate, PlanStageOut,
    StageSubmitRequest, StageSubmitOut, StageGenerateOut,
    CheckinCreate, CheckinOut, StreakOut, TodayTaskOut,
    TaskRecordIn, TaskRecordOut,
    AISuggestOut, AISuggestItem,
)
from app.api.notification import create_notification
from app.models.notification import NotificationType
from app.services.llm_service import _get_llm_config, _get_client
from app.services.prompts import build_plan_reschedule_prompt
from app.services.plan_streak import compute_streak, local_today
from app.services import study_stats
from app.services.platform_catalog import METRIC_LABELS, parse_metrics
from app.services import plan_progress
from app.services.plan_stage_service import (
    ai_generate_stages, ai_evaluate_stage, persist_generated_stages,
)

router = APIRouter(prefix="/api/plan", tags=["学习计划"])

_ALLOWED_KINDS = {k.value for k in TaskKind}
_ALLOWED_METRICS = {m.value for m in TaskMetric}


def _validate_task_binding(
    db: Session, user: User, platform_id: int | None, metric: str
) -> None:
    """校验任务绑定的平台/指标：平台必须可见，指标必须在平台支持列表里。"""
    if metric not in _ALLOWED_METRICS:
        raise HTTPException(400, "统计指标不合法")
    if platform_id is None:
        return
    platform = db.get(ExternalPlatform, platform_id)
    if (
        not platform
        or not platform.enabled
        or (platform.owner_id is not None and platform.owner_id != user.id)
    ):
        raise HTTPException(404, "学习平台不存在或已停用")
    if metric not in parse_metrics(platform.metrics):
        raise HTTPException(400, f"该平台不支持按「{METRIC_LABELS.get(metric, metric)}」记录")


def _normalize_task_binding(kind: str | None, metric: str | None) -> tuple[str, str]:
    kind = (kind or TaskKind.STUDY.value).strip()
    metric = (metric or TaskMetric.MINUTES.value).strip()
    if kind not in _ALLOWED_KINDS:
        raise HTTPException(400, "任务类型不合法")
    if metric not in _ALLOWED_METRICS:
        raise HTTPException(400, "统计指标不合法")
    return kind, metric


class PlanGenerateIn(BaseModel):
    """一键生成成长计划：长期目标 + 学习计划 + 阶段 + 任务。"""
    goal_title: str | None = Field(default=None, max_length=200)
    goal_type: str = "就业"
    plan_title: str = Field(min_length=1, max_length=200)
    objective: str | None = Field(default=None, max_length=1000)
    weeks: int = Field(default=8, ge=2, le=52)
    hours_per_week: int = Field(default=6, ge=1, le=80)
    start_date: date | None = None


class RebalanceIn(BaseModel):
    """计划动态调整：preview 只返回差异，apply 才写库。"""
    apply: bool = False
    keep_finished: bool = True


class RebalanceChange(BaseModel):
    task_id: int
    title: str
    old_due: date | None = None
    new_due: date | None = None
    old_priority: str | None = None
    new_priority: str | None = None
    reason: str


class RebalanceOut(BaseModel):
    plan_id: int
    applied: bool
    summary: str
    changes: list[RebalanceChange]


class CheckinShareIn(BaseModel):
    title: str | None = Field(default=None, max_length=100)
    content: str | None = Field(default=None, max_length=1000)


def _parse_date(d: str | None) -> date | None:
    if not d:
        return None
    return datetime.strptime(d, "%Y-%m-%d").date()


def _plan_state(plan: StudyPlan, today: date) -> tuple[str, int]:
    """返回 (显示状态, 逾期未完成任务数)"""
    tasks = PlanTask.query  # placeholder, 不用
    return plan.status.value, 0


def _serialize_plan(db: Session, p: StudyPlan, today: date | None = None) -> StudyPlanOut:
    today = today or local_today()
    tasks = db.query(PlanTask).filter(PlanTask.plan_id == p.id).all()
    total = len(tasks)
    done = sum(1 for t in tasks if t.status == TaskStatus.DONE)
    overdue = sum(
        1 for t in tasks
        if t.status != TaskStatus.DONE and t.due_date and t.due_date < today
    )
    rate = round(done / total * 100) if total else 0
    goal_title = None
    if p.goal_id:
        goal = db.query(GrowthGoal).filter(GrowthGoal.id == p.goal_id).first()
        goal_title = goal.title if goal else None
    checkin_days = db.query(PlanCheckin).filter(
        PlanCheckin.plan_id == p.id,
        PlanCheckin.student_id == p.student_id,
    ).count()
    return StudyPlanOut(
        id=p.id, student_id=p.student_id, goal_id=p.goal_id, title=p.title,
        objective=p.objective, stage=p.stage, start_date=p.start_date,
        end_date=p.end_date, status=p.status.value, created_at=p.created_at,
        task_total=total, task_done=done, done_rate=rate, overdue=overdue,
        goal_title=goal_title, checkin_days=checkin_days,
    )


# ==================== 长期目标 ====================

@router.get("/goals", response_model=list[GrowthGoalOut])
def list_goals(db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    goals = db.query(GrowthGoal).filter(
        GrowthGoal.student_id == current_user.id,
        GrowthGoal.status != GoalStatus.PAUSED,
    ).order_by(GrowthGoal.created_at.desc()).all()
    result = []
    for g in goals:
        plan_count = db.query(StudyPlan).filter(
            StudyPlan.goal_id == g.id,
            StudyPlan.student_id == current_user.id,
        ).count()
        out = GrowthGoalOut.model_validate(g)
        out.plan_count = plan_count
        result.append(out)
    return result


@router.post("/goals", response_model=GrowthGoalOut)
def create_goal(req: GrowthGoalCreate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    goal = GrowthGoal(
        student_id=current_user.id,
        goal_type=req.goal_type,
        title=req.title.strip(),
        target_date=_parse_date(req.target_date),
        note=req.note,
    )
    db.add(goal)
    db.commit()
    db.refresh(goal)
    return GrowthGoalOut.model_validate(goal)


@router.put("/goals/{goal_id}", response_model=GrowthGoalOut)
def update_goal(goal_id: int, req: GrowthGoalUpdate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    goal = db.query(GrowthGoal).filter(
        GrowthGoal.id == goal_id, GrowthGoal.student_id == current_user.id
    ).first()
    if not goal:
        raise HTTPException(404, "目标不存在")
    data = req.model_dump(exclude_unset=True)
    if "target_date" in data:
        data["target_date"] = _parse_date(data["target_date"])
    for k, v in data.items():
        if v is not None:
            setattr(goal, k, v)
    db.commit()
    db.refresh(goal)
    return GrowthGoalOut.model_validate(goal)


@router.delete("/goals/{goal_id}")
def delete_goal(goal_id: int, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    goal = db.query(GrowthGoal).filter(
        GrowthGoal.id == goal_id, GrowthGoal.student_id == current_user.id
    ).first()
    if not goal:
        raise HTTPException(404, "目标不存在")
    # 解绑关联计划
    db.query(StudyPlan).filter(StudyPlan.goal_id == goal_id).update({StudyPlan.goal_id: None})
    db.delete(goal)
    db.commit()
    return {"message": "deleted"}


# ==================== 学习计划 ====================

@router.get("/plans", response_model=list[StudyPlanOut])
def list_plans(
    status: str | None = Query(None, description="active/completed/expired"),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    today = local_today()
    query = db.query(StudyPlan).filter(StudyPlan.student_id == current_user.id)
    plans = query.order_by(StudyPlan.created_at.desc()).all()

    def _visible(p: StudyPlan) -> bool:
        st = p.status.value
        if st == "completed":
            return status == "completed"
        # 逾期的定义：结束日期已过且未完成
        expired = p.end_date is not None and p.end_date < today
        if status == "expired":
            return expired
        if status == "active":
            return not expired
        return True

    filtered = [p for p in plans if _visible(p)]
    return [_serialize_plan(db, p, today) for p in filtered]


@router.post("/plans", response_model=StudyPlanOut)
def create_plan(req: StudyPlanCreate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    plan = StudyPlan(
        student_id=current_user.id,
        goal_id=req.goal_id,
        title=req.title.strip(),
        objective=req.objective,
        stage=req.stage,
        start_date=_parse_date(req.start_date) or local_today(),
        end_date=_parse_date(req.end_date),
    )
    db.add(plan)
    db.commit()
    db.refresh(plan)
    return _serialize_plan(db, plan)


@router.post("/generate")
async def generate_plan(
    req: PlanGenerateIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """一键生成成长计划：长期目标 → 学习计划 → AI 阶段/任务。

    LLM 不可用时 `ai_generate_stages` 自动回退规则拆解，接口仍返回可执行计划。
    """
    if current_user.role.value != "student":
        raise HTTPException(403, "仅学生可生成个人学习计划")

    start = req.start_date or local_today()
    end = start + timedelta(weeks=req.weeks)
    goal_id = None
    if (req.goal_title or "").strip():
        goal = GrowthGoal(
            student_id=current_user.id,
            goal_type=req.goal_type or "其他",
            horizon="long",
            title=req.goal_title.strip()[:200],
            target_date=end,
        )
        db.add(goal)
        db.flush()
        goal_id = goal.id

    plan = StudyPlan(
        student_id=current_user.id,
        goal_id=goal_id,
        title=req.plan_title.strip()[:200],
        objective=(req.objective or f"每周投入约 {req.hours_per_week} 小时，持续 {req.weeks} 周").strip(),
        stage=f"{req.weeks} 周成长计划",
        start_date=start,
        end_date=end,
    )
    db.add(plan)
    db.commit()
    db.refresh(plan)

    summary, stage_data = await ai_generate_stages(db, plan, current_user.id)
    created = persist_generated_stages(db, plan, stage_data, current_user.id)

    from app.services import learning_event_service
    learning_event_service.emit(
        db,
        actor_id=current_user.id,
        verb="plan.generated",
        object_type="plan",
        object_id=plan.id,
        result={"stages": len(created), "weeks": req.weeks},
    )
    return {
        "plan": _serialize_plan(db, plan).model_dump(),
        "goal_id": goal_id,
        "summary": summary,
        "stages": [_serialize_stage(db, s) for s in created],
    }


@router.put("/plans/{plan_id}", response_model=StudyPlanOut)
def update_plan(plan_id: int, req: StudyPlanUpdate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    plan = db.query(StudyPlan).filter(
        StudyPlan.id == plan_id, StudyPlan.student_id == current_user.id
    ).first()
    if not plan:
        raise HTTPException(404, "计划不存在")
    data = req.model_dump(exclude_unset=True)
    for k in ("start_date", "end_date"):
        if k in data:
            data[k] = _parse_date(data[k])
    for k, v in data.items():
        if v is not None:
            setattr(plan, k, v)
    # 依赖任务全部完成时自动置为已完成
    if plan.status != PlanStatus.COMPLETED:
        tasks = db.query(PlanTask).filter(PlanTask.plan_id == plan.id).all()
        if tasks and all(t.status == TaskStatus.DONE for t in tasks):
            plan.status = PlanStatus.COMPLETED
    db.commit()
    db.refresh(plan)
    return _serialize_plan(db, plan)


@router.delete("/plans/{plan_id}")
def delete_plan(plan_id: int, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    plan = db.query(StudyPlan).filter(
        StudyPlan.id == plan_id, StudyPlan.student_id == current_user.id
    ).first()
    if not plan:
        raise HTTPException(404, "计划不存在")
    # 先删打卡与任务记录（含外键依赖），再删任务/阶段，最后删计划
    db.query(PlanCheckin).filter(PlanCheckin.plan_id == plan_id).delete(synchronize_session=False)
    task_ids = [row.id for row in db.query(PlanTask.id).filter(PlanTask.plan_id == plan_id).all()]
    if task_ids:
        db.query(PlanTaskRecord).filter(PlanTaskRecord.task_id.in_(task_ids)).delete(synchronize_session=False)
    db.query(PlanTask).filter(PlanTask.plan_id == plan_id).delete(synchronize_session=False)
    db.query(PlanStage).filter(PlanStage.plan_id == plan_id).delete(synchronize_session=False)
    db.delete(plan)
    db.commit()
    return {"message": "deleted"}


# ==================== 计划任务 ====================

@router.get("/tasks", response_model=list[PlanTaskOut])
def list_tasks(
    plan_id: int | None = Query(None),
    status: str | None = Query(None, description="todo/doing/done"),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    query = db.query(PlanTask).join(StudyPlan, StudyPlan.id == PlanTask.plan_id).filter(
        StudyPlan.student_id == current_user.id
    )
    if plan_id:
        query = query.filter(PlanTask.plan_id == plan_id)
    if status:
        query = query.filter(PlanTask.status == status)
    tasks = query.order_by(PlanTask.order_index.asc(), PlanTask.created_at.asc()).all()
    plan_titles = {p.id: p.title for p in db.query(StudyPlan).filter(StudyPlan.student_id == current_user.id).all()}
    checked_task_ids = {
        c.task_id for c in db.query(PlanCheckin).filter(
            PlanCheckin.student_id == current_user.id,
            PlanCheckin.check_date == local_today(),
        ).all() if c.task_id
    }
    focus_map = {
        task_id: {"minutes": int(minutes or 0), "sessions": int(sessions or 0)}
        for task_id, minutes, sessions in (
            db.query(
                StudySession.task_id,
                func.sum(StudySession.actual_minutes),
                func.count(StudySession.id),
            )
            .filter(
                StudySession.student_id == current_user.id,
                StudySession.mode == "focus",
                StudySession.study_date == local_today(),
                StudySession.task_id.isnot(None),
            )
            .group_by(StudySession.task_id)
            .all()
        )
    }
    result = []
    plan_progress.attach_task_progress(db, tasks)
    for t in tasks:
        out = PlanTaskOut.model_validate(t)
        out.plan_title = plan_titles.get(t.plan_id, "")
        out.checked_today = t.id in checked_task_ids
        focus = focus_map.get(t.id, {})
        out.focus_minutes_today = focus.get("minutes", 0)
        out.focus_sessions_today = focus.get("sessions", 0)
        result.append(out)
    return result


@router.post("/tasks", response_model=PlanTaskOut)
def create_task(req: PlanTaskCreate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    plan = db.query(StudyPlan).filter(StudyPlan.id == req.plan_id, StudyPlan.student_id == current_user.id).first()
    if not plan:
        raise HTTPException(404, "计划不存在")
    if req.stage_id:
        stage = db.query(PlanStage).filter(PlanStage.id == req.stage_id, PlanStage.plan_id == req.plan_id).first()
        if not stage:
            raise HTTPException(404, "阶段不存在")
    kind, metric = _normalize_task_binding(req.kind, req.metric)
    _validate_task_binding(db, current_user, req.platform_id, metric)
    target = req.target_value if req.target_value and req.target_value > 0 else None
    task = PlanTask(
        plan_id=req.plan_id,
        stage_id=req.stage_id,
        title=req.title.strip(),
        description=req.description,
        due_date=_parse_date(req.due_date),
        priority=req.priority,
        order_index=req.order_index,
        estimated_minutes=max(0, req.estimated_minutes),
        estimated_pomodoros=max(0, req.estimated_pomodoros),
        tags=req.tags,
        kind=kind,
        platform_id=req.platform_id,
        metric=metric,
        target_value=target,
    )
    db.add(task)
    db.commit()
    db.refresh(task)
    plan_progress.attach_task_progress(db, [task])
    out = PlanTaskOut.model_validate(task)
    out.plan_title = plan.title
    return out


@router.post("/quick-task", response_model=PlanTaskOut)
def create_quick_task(req: QuickTaskCreate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    """一句话加「今日任务」。

    AI 今日报告、对话里说的「今天做点什么」，都不该新建一个空计划
    （旧实现 createPlan 出来的计划没有任务，列表里只剩一个空壳），
    而应该直接成为今天可打卡的一条任务：挂到进行中的计划 + 当前关卡上。
    """
    plan = db.query(StudyPlan).filter(
        StudyPlan.student_id == current_user.id,
        StudyPlan.status == PlanStatus.ACTIVE,
    ).order_by(StudyPlan.created_at.desc()).first()
    if not plan:
        raise HTTPException(400, "还没有进行中的学习计划，先立一个目标吧")
    stage = db.query(PlanStage).filter(
        PlanStage.plan_id == plan.id,
        PlanStage.status == StageStatus.ACTIVE,
    ).order_by(PlanStage.order_index).first()
    task = PlanTask(
        plan_id=plan.id,
        stage_id=stage.id if stage else None,
        title=req.title.strip()[:200],
        description=req.note,
        due_date=_parse_date(req.due_date) or local_today(),
        priority=TaskPriority.MEDIUM,
        order_index=99,
    )
    db.add(task)
    db.commit()
    db.refresh(task)
    out = PlanTaskOut.model_validate(task)
    out.plan_title = plan.title
    return out


@router.put("/tasks/{task_id}", response_model=PlanTaskOut)
def update_task(task_id: int, req: PlanTaskUpdate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    task = db.query(PlanTask).join(StudyPlan, StudyPlan.id == PlanTask.plan_id).filter(
        PlanTask.id == task_id, StudyPlan.student_id == current_user.id
    ).first()
    if not task:
        raise HTTPException(404, "任务不存在")
    data = req.model_dump(exclude_unset=True)
    if "due_date" in data:
        data["due_date"] = _parse_date(data["due_date"])
    if "stage_id" in data and data["stage_id"] is not None:
        stage = db.query(PlanStage).filter(PlanStage.id == data["stage_id"], PlanStage.plan_id == task.plan_id).first()
        if not stage:
            raise HTTPException(404, "阶段不存在")
    kind, metric = _normalize_task_binding(
        data.get("kind", task.kind), data.get("metric", task.metric)
    )
    platform_id = data["platform_id"] if "platform_id" in data else task.platform_id
    _validate_task_binding(db, current_user, platform_id, metric)
    old_status = task.status
    for k, v in data.items():
        if k in ("kind", "metric", "platform_id", "target_value"):
            continue
        if v is not None:
            setattr(task, k, v)
    task.kind = kind
    task.metric = metric
    task.platform_id = platform_id
    if "target_value" in data:
        task.target_value = data["target_value"] if data["target_value"] and data["target_value"] > 0 else None
    # 状态流转：完成时自动打卡（默认 30 分钟占位，用户后可补记）
    if task.status == TaskStatus.DONE and old_status != TaskStatus.DONE:
        exists = db.query(PlanCheckin).filter(
            PlanCheckin.task_id == task.id,
            PlanCheckin.check_date == local_today(),
        ).first()
        if not exists:
            db.add(PlanCheckin(
                student_id=current_user.id,
                plan_id=task.plan_id,
                task_id=task.id,
                check_date=local_today(),
                minutes=30,
                note="完成任务自动打卡",
                source="task_done",
            ))
        db.flush()
        from app.services import badge_service, learning_event_service
        learning_event_service.emit(
            db=db, actor_id=current_user.id, verb="plan.task_done",
            object_type="plan_task", object_id=task.id,
            context={"plan_id": task.plan_id},
        )
        badge_service.evaluate_and_award(db, current_user)
    db.commit()
    db.refresh(task)
    plan_progress.attach_task_progress(db, [task])
    out = PlanTaskOut.model_validate(task)
    plan = db.query(StudyPlan).filter(StudyPlan.id == task.plan_id).first()
    out.plan_title = plan.title if plan else ""
    return out


@router.post("/tasks/{task_id}/records", response_model=TaskRecordOut)
def create_task_record(
    task_id: int,
    req: TaskRecordIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """回填任务进度：分钟写 StudySession，题数/得分/次数写 PlanTaskRecord。

    分钟不写 PlanTaskRecord，避免和周报的平台/任务时长双计。
    """
    task = db.query(PlanTask).join(StudyPlan, StudyPlan.id == PlanTask.plan_id).filter(
        PlanTask.id == task_id, StudyPlan.student_id == current_user.id
    ).first()
    if not task:
        raise HTTPException(404, "任务不存在")
    metric = (req.metric or task.metric or "minutes").strip()
    if metric != task.metric:
        raise HTTPException(400, f"该任务按「{METRIC_LABELS.get(task.metric, task.metric)}」计量，不能按其他指标记录")
    platform_id = req.platform_id if req.platform_id is not None else task.platform_id
    _validate_task_binding(db, current_user, platform_id, metric)
    value = int(req.value or 0)
    if value < 0:
        raise HTTPException(400, "记录值不能为负数")
    study_date = _parse_date(req.study_date) or local_today()
    note = (req.note or "").strip()[:300] or None

    if metric == TaskMetric.MINUTES.value:
        if not 1 <= value <= 1440:
            raise HTTPException(400, "分钟数需在 1-1440 之间")
        session = StudySession(
            student_id=current_user.id,
            mode="focus",
            task_title=task.title[:200],
            planned_minutes=value,
            actual_minutes=value,
            completed=True,
            study_date=study_date,
            started_at=datetime.now(timezone.utc).replace(tzinfo=None),
            ended_at=datetime.now(timezone.utc).replace(tzinfo=None),
            plan_id=task.plan_id,
            task_id=task.id,
            tag=(task.tags or "").split(",")[0].strip()[:50] or None,
            source="external",
            platform_id=platform_id,
        )
        db.add(session)
        db.flush()
        from app.services import learning_event_service
        learning_event_service.emit(
            db=db,
            actor_id=current_user.id,
            verb="study.external_import",
            object_type="study_session",
            object_id=session.id,
            context={
                "minutes": value,
                "source": "external",
                "task_id": task.id,
                "platform_id": platform_id,
                "note": note,
            },
        )
        done = plan_progress.complete_task_if_reached(db, task, current_user)
        current, pct = plan_progress.task_progress(db, task)
        db.commit()
        return TaskRecordOut(
            id=session.id,
            task_id=task.id,
            metric=metric,
            value=value,
            passed=done or bool(task.target_value and current >= task.target_value),
            note=note,
            study_date=study_date,
            current_value=current,
            target_value=task.target_value,
            progress_pct=pct,
            task_done=task.status == TaskStatus.DONE,
        )

    if metric == TaskMetric.SCORE.value:
        value = min(100, value)
    passed = bool(req.passed) or (
        metric == TaskMetric.SCORE.value and bool(task.target_value) and value >= (task.target_value or 0)
    )
    record = PlanTaskRecord(
        student_id=current_user.id,
        task_id=task.id,
        platform_id=platform_id,
        kind=task.kind or TaskKind.STUDY.value,
        metric=metric,
        value=value,
        passed=passed,
        note=note,
        study_date=study_date,
    )
    db.add(record)
    db.flush()
    from app.services import learning_event_service
    learning_event_service.emit(
        db=db,
        actor_id=current_user.id,
        verb=(
            "plan.quiz_attempt"
            if task.kind in (TaskKind.QUIZ.value, TaskKind.GAME.value)
            else "plan.task_record"
        ),
        object_type="plan_task",
        object_id=task.id,
        context={
            "plan_id": task.plan_id,
            "metric": metric,
            "value": value,
            "passed": passed,
            "platform_id": platform_id,
        },
    )
    done = plan_progress.complete_task_if_reached(db, task, current_user)
    current, pct = plan_progress.task_progress(db, task)
    db.commit()
    return TaskRecordOut(
        id=record.id,
        task_id=task.id,
        metric=metric,
        value=value,
        passed=passed,
        note=note,
        study_date=study_date,
        current_value=current,
        target_value=task.target_value,
        progress_pct=pct,
        task_done=task.status == TaskStatus.DONE,
    )


@router.delete("/tasks/{task_id}")
def delete_task(task_id: int, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    task = db.query(PlanTask).join(StudyPlan, StudyPlan.id == PlanTask.plan_id).filter(
        PlanTask.id == task_id, StudyPlan.student_id == current_user.id
    ).first()
    if not task:
        raise HTTPException(404, "任务不存在")
    db.query(PlanCheckin).filter(PlanCheckin.task_id == task.id).delete(synchronize_session=False)
    db.query(PlanTaskRecord).filter(PlanTaskRecord.task_id == task.id).delete(synchronize_session=False)
    db.delete(task)
    db.commit()
    return {"message": "deleted"}


# ==================== 打卡闭环 ====================

@router.post("/checkin", response_model=CheckinOut)
def create_checkin(req: CheckinCreate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    plan = db.query(StudyPlan).filter(StudyPlan.id == req.plan_id, StudyPlan.student_id == current_user.id).first()
    if not plan:
        raise HTTPException(404, "计划不存在")
    today = local_today()
    minutes = max(1, min(req.minutes, 600))
    # 同一任务同一天只保留一条记录：重复打卡按更新处理，避免累计时长被重复累加
    cin = None
    if req.task_id:
        cin = db.query(PlanCheckin).filter(
            PlanCheckin.student_id == current_user.id,
            PlanCheckin.task_id == req.task_id,
            PlanCheckin.check_date == today,
        ).first()
    if cin:
        cin.minutes = minutes
        if req.note:
            cin.note = req.note
    else:
        cin = PlanCheckin(
            student_id=current_user.id,
            plan_id=req.plan_id,
            task_id=req.task_id,
            check_date=today,
            minutes=minutes,
            note=req.note,
        )
        db.add(cin)
    # 关联任务则同步流转为已完成
    if req.task_id:
        task = db.query(PlanTask).filter(PlanTask.id == req.task_id, PlanTask.plan_id == req.plan_id).first()
        if task and task.status != TaskStatus.DONE:
            task.status = TaskStatus.DONE
    db.flush()
    from app.services import badge_service, learning_event_service
    learning_event_service.emit(
        db=db, actor_id=current_user.id, verb="plan.checkin",
        object_type="plan_checkin", object_id=cin.id,
        context={"plan_id": req.plan_id, "task_id": req.task_id, "minutes": minutes},
    )
    badge_service.evaluate_and_award(db, current_user)
    db.commit()
    db.refresh(cin)
    out = CheckinOut.model_validate(cin)
    out.plan_title = plan.title
    return out


@router.get("/checkins", response_model=list[CheckinOut])
def list_checkins(db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    items = db.query(PlanCheckin).filter(PlanCheckin.student_id == current_user.id).order_by(
        PlanCheckin.check_date.desc()
    ).limit(90).all()
    plans = {p.id: p.title for p in db.query(StudyPlan).filter(StudyPlan.student_id == current_user.id).all()}
    result = []
    for c in items:
        out = CheckinOut.model_validate(c)
        out.plan_title = plans.get(c.plan_id, "")
        result.append(out)
    return result


@router.delete("/checkins/{checkin_id}")
def delete_checkin(checkin_id: int, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    """撤销打卡：误点后可修正；若该任务当天只剩这一条记录，任务状态一并回退为进行中。"""
    cin = db.query(PlanCheckin).filter(
        PlanCheckin.id == checkin_id,
        PlanCheckin.student_id == current_user.id,
    ).first()
    if not cin:
        raise HTTPException(404, "打卡记录不存在")
    task_id, check_date = cin.task_id, cin.check_date
    db.delete(cin)
    db.flush()
    if task_id:
        left = db.query(PlanCheckin).filter(
            PlanCheckin.task_id == task_id, PlanCheckin.check_date == check_date,
        ).count()
        if left == 0:
            task = db.query(PlanTask).filter(PlanTask.id == task_id).first()
            if task and task.status == TaskStatus.DONE:
                task.status = TaskStatus.DOING
    db.commit()
    return {"message": "deleted"}


@router.post("/checkins/{checkin_id}/share")
def share_checkin(
    checkin_id: int,
    req: CheckinShareIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """把一次打卡分享到交流社区（帖子带 shared_from_type=checkin）。"""
    cin = db.query(PlanCheckin).filter(
        PlanCheckin.id == checkin_id,
        PlanCheckin.student_id == current_user.id,
    ).first()
    if not cin:
        raise HTTPException(404, "打卡记录不存在")
    plan = db.query(StudyPlan).filter(StudyPlan.id == cin.plan_id).first()
    task = db.query(PlanTask).filter(PlanTask.id == cin.task_id).first() if cin.task_id else None
    title = (req.title or "").strip() or f"学习打卡 · {plan.title if plan else '今日学习'}"
    content = (req.content or "").strip() or (
        f"今天完成了「{task.title if task else (plan.title if plan else '学习任务')}」，"
        f"投入 {cin.minutes or 0} 分钟。"
    )
    from app.models.community import CommunityPost
    post = CommunityPost(
        student_id=current_user.id,
        category="打卡",
        title=title[:200],
        content=content[:1000],
        shared_from_type="checkin",
        shared_from_id=cin.id,
    )
    db.add(post)
    db.commit()
    db.refresh(post)
    from app.services import learning_event_service
    learning_event_service.emit(
        db,
        actor_id=current_user.id,
        verb="community.share",
        object_type="community_post",
        object_id=post.id,
        result={"from": "checkin", "checkin_id": cin.id},
    )
    return {"post_id": post.id, "title": post.title}


@router.get("/streak", response_model=StreakOut)
def get_streak(db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    """连击统计：与智能体工具共用 services/plan_streak 的口径，避免两边数字不一致。"""
    s = compute_streak(db, current_user.id)
    return StreakOut(
        current=s["current"],
        longest=s["longest"],
        today_checked=s["today_checked"],
        days=[d.isoformat() for d in s["days"]],
    )


# ==================== 今日任务视图 ====================

@router.get("/today", response_model=list[TodayTaskOut])
def get_today(db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    today = local_today()
    plans = {p.id: p for p in db.query(StudyPlan).filter(StudyPlan.student_id == current_user.id).all()}
    checked_map = {
        c.task_id: c.id for c in db.query(PlanCheckin).filter(
            PlanCheckin.student_id == current_user.id,
            PlanCheckin.check_date == today,
        ).all() if c.task_id
    }
    tasks = db.query(PlanTask).join(StudyPlan, StudyPlan.id == PlanTask.plan_id).filter(
        StudyPlan.student_id == current_user.id,
        PlanTask.status != TaskStatus.DONE,
    ).all()
    # 今天到期或逾期未完成 + 高优先级未完成 + 当前关卡（active）里的任务
    # 关卡任务通常不设 due_date（AI 拆解出来的），若不计入今日视图，
    # 学生就只能看到关卡里躺着任务、今日清单却是空的，主线推不动。
    due_today = [t for t in tasks if t.due_date and t.due_date <= today]
    no_due_high = [t for t in tasks if not t.due_date and t.priority.value == "high"]
    active_stages = {
        s.id for s in db.query(PlanStage).join(StudyPlan, StudyPlan.id == PlanStage.plan_id).filter(
            StudyPlan.student_id == current_user.id,
            PlanStage.status == StageStatus.ACTIVE,
        ).all()
    }
    stage_tasks = [t for t in tasks if t.stage_id and t.stage_id in active_stages]
    merged: dict[int, PlanTask] = {}
    for t in due_today + no_due_high + stage_tasks:
        merged[t.id] = t
    # 今日已打卡的任务即使已完成也要留在列表里，否则勾选框会消失、无法撤销打卡
    if checked_map:
        for t in db.query(PlanTask).join(StudyPlan, StudyPlan.id == PlanTask.plan_id).filter(
            StudyPlan.student_id == current_user.id,
            PlanTask.id.in_(list(checked_map.keys())),
        ).all():
            merged[t.id] = t
    focus_rows = (
        db.query(
            StudySession.task_id,
            func.sum(StudySession.actual_minutes),
            func.count(StudySession.id),
        )
        .filter(
            StudySession.student_id == current_user.id,
            StudySession.mode == "focus",
            StudySession.study_date == today,
            StudySession.task_id.isnot(None),
            StudySession.task_id.in_(list(merged.keys())) if merged else False,
        )
        .group_by(StudySession.task_id)
        .all()
    ) if merged else []
    focus_map = {
        task_id: {"minutes": int(minutes or 0), "sessions": int(sessions or 0)}
        for task_id, minutes, sessions in focus_rows
    }
    result = []
    plan_progress.attach_task_progress(db, list(merged.values()))
    for t in merged.values():
        p = plans.get(t.plan_id)
        focus = focus_map.get(t.id, {})
        result.append(TodayTaskOut(
            task_id=t.id,
            title=t.title,
            due_date=t.due_date,
            priority=t.priority.value,
            status=t.status.value,
            plan_id=t.plan_id,
            plan_title=p.title if p else "",
            checked_today=t.id in checked_map,
            checkin_id=checked_map.get(t.id),
            estimated_minutes=t.estimated_minutes or 0,
            estimated_pomodoros=t.estimated_pomodoros or 0,
            tags=t.tags,
            focus_minutes_today=focus.get("minutes", 0),
            focus_sessions_today=focus.get("sessions", 0),
            kind=t.kind or "study",
            platform_id=t.platform_id,
            platform_name=getattr(t, "platform_name", None),
            metric=t.metric or "minutes",
            target_value=t.target_value,
            current_value=getattr(t, "current_value", 0),
            progress_pct=getattr(t, "progress_pct", 0),
            record_count=getattr(t, "record_count", 0),
        ))
    result.sort(key=lambda x: (x.due_date is None, x.due_date or date.max))
    return result


# ==================== 阶段任务流（闯关式进度 + AI 拆解/评估） ====================

def _serialize_stage(db: Session, s: PlanStage) -> PlanStageOut:
    tasks = db.query(PlanTask).filter(PlanTask.stage_id == s.id).all()
    total = len(tasks)
    done = sum(1 for t in tasks if t.status == TaskStatus.DONE)
    out = PlanStageOut.model_validate(s)
    out.task_total = total
    out.task_done = done
    out.done_rate = round(done / total * 100) if total else 0
    return out


def _get_plan_or_404(db: Session, student_id: int, plan_id: int) -> StudyPlan:
    plan = db.query(StudyPlan).filter(StudyPlan.id == plan_id, StudyPlan.student_id == student_id).first()
    if not plan:
        raise HTTPException(404, "计划不存在")
    return plan


def _unlock_next_stage(db: Session, plan_id: int, current_order: int) -> None:
    """完成当前阶段后，解锁顺序上的下一个阶段（若有）。"""
    nxt = db.query(PlanStage).filter(
        PlanStage.plan_id == plan_id,
        PlanStage.order_index > current_order,
        PlanStage.status.in_([StageStatus.LOCKED, StageStatus.ACTIVE]),
    ).order_by(PlanStage.order_index.asc()).first()
    if nxt and nxt.status == StageStatus.LOCKED:
        nxt.status = StageStatus.ACTIVE


def _auto_complete_plan(db: Session, plan: StudyPlan) -> None:
    stages = db.query(PlanStage).filter(PlanStage.plan_id == plan.id).all()
    if stages and all(s.status == StageStatus.DONE for s in stages):
        plan.status = PlanStatus.COMPLETED


@router.get("/plans/{plan_id}/stages", response_model=list[PlanStageOut])
def list_stages(plan_id: int, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    """阶段任务流列表（按顺序）。"""
    _get_plan_or_404(db, current_user.id, plan_id)
    stages = db.query(PlanStage).filter(PlanStage.plan_id == plan_id).order_by(PlanStage.order_index.asc()).all()
    return [_serialize_stage(db, s) for s in stages]


@router.post("/plans/{plan_id}/stages/ai-generate", response_model=StageGenerateOut)
async def ai_generate_plan_stages(
    plan_id: int,
    force: bool = Query(False, description="重新拆解：替换现有全部 AI 关卡"),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """AI 推理出完成计划的小阶段目标（闯关阶段 + 每阶段任务）。

    force=True 时会清空全部 AI 关卡再重新拆解，用于修正旧版空泛拆解；
    历史打卡记录保留（解除与旧任务的关联），已通关关卡的评分会一并清空；
    计划里含人工添加的关卡时拒绝，避免误删手动内容。
    """
    plan = _get_plan_or_404(db, current_user.id, plan_id)
    existing_stages = db.query(PlanStage).filter(PlanStage.plan_id == plan_id).all()
    if existing_stages:
        if not force:
            raise HTTPException(409, "该计划已有阶段，可继续手动添加或直接闯关")
        if any(not s.ai_generated for s in existing_stages):
            raise HTTPException(409, "计划里有手动添加的关卡，不能自动重拆")
        stage_ids = [s.id for s in existing_stages]
        stage_tasks = db.query(PlanTask).filter(PlanTask.stage_id.in_(stage_ids)).all()
        task_ids = [t.id for t in stage_tasks]
        # 保留打卡历史：只解除与旧任务的关联，打卡天数/时长仍计入统计
        if task_ids:
            db.query(PlanCheckin).filter(PlanCheckin.task_id.in_(task_ids)).update(
                {PlanCheckin.task_id: None}, synchronize_session=False
            )
            db.query(PlanTaskRecord).filter(PlanTaskRecord.task_id.in_(task_ids)).delete(synchronize_session=False)
        db.query(PlanTask).filter(PlanTask.stage_id.in_(stage_ids)).delete(synchronize_session=False)
        db.query(PlanStage).filter(PlanStage.id.in_(stage_ids)).delete(synchronize_session=False)
        db.commit()
    summary, stage_data = await ai_generate_stages(db, plan, current_user.id)
    created = persist_generated_stages(db, plan, stage_data, current_user.id)
    return StageGenerateOut(summary=summary, stages=[_serialize_stage(db, s) for s in created])


@router.post("/plans/{plan_id}/stages", response_model=PlanStageOut)
def create_stage(req: PlanStageCreate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    """手动添加阶段。"""
    plan = _get_plan_or_404(db, current_user.id, req.plan_id)
    max_order = db.query(PlanStage).filter(PlanStage.plan_id == plan.id).order_by(PlanStage.order_index.desc()).first()
    order = (max_order.order_index + 1) if max_order else 0
    # 无任何 active/done 阶段时，新阶段自动激活
    has_progress = db.query(PlanStage).filter(
        PlanStage.plan_id == plan.id,
        PlanStage.status.in_([StageStatus.ACTIVE, StageStatus.SUBMITTED, StageStatus.DONE]),
    ).count() > 0
    st = PlanStage(
        plan_id=plan.id,
        title=req.title.strip(),
        goal=req.goal,
        order_index=order,
        status=StageStatus.LOCKED if has_progress else StageStatus.ACTIVE,
        ai_generated=False,
    )
    db.add(st)
    db.commit()
    db.refresh(st)
    return _serialize_stage(db, st)


@router.put("/stages/{stage_id}", response_model=PlanStageOut)
def update_stage(stage_id: int, req: PlanStageUpdate, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    """编辑阶段 / 状态流转（含解锁下一阶段）。"""
    stage = db.query(PlanStage).join(StudyPlan, StudyPlan.id == PlanStage.plan_id).filter(
        PlanStage.id == stage_id, StudyPlan.student_id == current_user.id
    ).first()
    if not stage:
        raise HTTPException(404, "阶段不存在")
    data = req.model_dump(exclude_unset=True)
    old_status = stage.status
    for k, v in data.items():
        if v is not None:
            setattr(stage, k, v)
    if stage.status == StageStatus.DONE and old_status != StageStatus.DONE:
        _unlock_next_stage(db, stage.plan_id, stage.order_index)
        plan = db.query(StudyPlan).filter(StudyPlan.id == stage.plan_id).first()
        if plan:
            _auto_complete_plan(db, plan)
    db.commit()
    db.refresh(stage)
    return _serialize_stage(db, stage)


@router.delete("/stages/{stage_id}")
def delete_stage(stage_id: int, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    """删除阶段（其下任务一并删除）。"""
    stage = db.query(PlanStage).join(StudyPlan, StudyPlan.id == PlanStage.plan_id).filter(
        PlanStage.id == stage_id, StudyPlan.student_id == current_user.id
    ).first()
    if not stage:
        raise HTTPException(404, "阶段不存在")
    task_ids = [row.id for row in db.query(PlanTask.id).filter(PlanTask.stage_id == stage.id).all()]
    if task_ids:
        db.query(PlanCheckin).filter(PlanCheckin.task_id.in_(task_ids)).update(
            {PlanCheckin.task_id: None}, synchronize_session=False
        )
        db.query(PlanTaskRecord).filter(PlanTaskRecord.task_id.in_(task_ids)).delete(synchronize_session=False)
    db.query(PlanTask).filter(PlanTask.stage_id == stage.id).delete(synchronize_session=False)
    db.delete(stage)
    db.commit()
    return {"message": "deleted"}


@router.post("/stages/{stage_id}/submit", response_model=StageSubmitOut)
async def submit_stage(stage_id: int, req: StageSubmitRequest, db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    """提交阶段成果 -> AI 评估打分、综合分析、指出不足、给出后续任务建议。"""
    if not req.result or not req.result.strip():
        raise HTTPException(400, "请填写阶段成果说明")
    stage = db.query(PlanStage).join(StudyPlan, StudyPlan.id == PlanStage.plan_id).filter(
        PlanStage.id == stage_id, StudyPlan.student_id == current_user.id
    ).first()
    if not stage:
        raise HTTPException(404, "阶段不存在")
    if stage.status == StageStatus.DONE:
        raise HTTPException(400, "该阶段已完成，无需重复提交")
    stage.submitted_result = req.result.strip()[:3000]
    stage.submitted_at = datetime.now(timezone.utc)
    if stage.status == StageStatus.LOCKED:
        stage.status = StageStatus.ACTIVE
    score, evaluation, weaknesses, suggestions = await ai_evaluate_stage(db, stage)
    stage.score = score
    stage.evaluation = evaluation
    stage.weaknesses = weaknesses
    stage.suggestions = suggestions
    stage.status = StageStatus.SUBMITTED
    db.flush()
    from app.services import badge_service, learning_event_service
    learning_event_service.emit(
        db=db, actor_id=current_user.id, verb="plan.stage_submitted",
        object_type="plan_stage", object_id=stage.id,
        result={"score": stage.score},
        context={"plan_id": stage.plan_id},
    )
    badge_service.evaluate_and_award(db, current_user)
    db.commit()
    db.refresh(stage)
    return StageSubmitOut(
        id=stage.id, status=stage.status.value,
        score=stage.score, evaluation=stage.evaluation,
        weaknesses=stage.weaknesses, suggestions=stage.suggestions,
    )


# ==================== 数字赋能：AI 顺延/重排建议 ====================

async def _gen_suggest_by_llm(db: Session, plans: list, tasks: list, today: date) -> AISuggestOut:
    """LLM 生成顺延/重排建议；失败时回退规则"""
    try:
        cfg = _get_llm_config()
        if not cfg["api_key"]:
            raise RuntimeError("no api key")
        client = _get_client()
        plan_lines = "\n".join(
            f"- 计划[{p.id}] {p.title}（{p.start_date} ~ {p.end_date or '至今'}，预算剩余 {max(0, (p.end_date - today).days) if p.end_date else '—'} 天）"
            for p in plans
        )
        task_lines = "\n".join(
            f"- 任务[{t.id}] 「{t.title}」截止 {t.due_date or '未定'} 状态={t.status.value} 优先级={t.priority.value}"
            for t in tasks
        )
        prompt = build_plan_reschedule_prompt(
            today_iso=today.isoformat(), plan_lines=plan_lines, task_lines=task_lines
        )
        resp = await client.chat.completions.create(
            model=cfg["model"],
            messages=[{"role": "user", "content": prompt}],
            temperature=0.5,
            max_tokens=1000,
        )
        text = (resp.choices[0].message.content or "").strip()
        import json, re
        m = re.search(r"\{[\s\S]*\}", text)
        if not m:
            raise RuntimeError("no json")
        data = json.loads(m.group(0))
        items = [AISuggestItem(task_id=i.get("task_id"), title="", suggest=i.get("suggest", "")) for i in data.get("items", [])]
        texts = {str(t.id): t for t in tasks}
        for it in items:
            t = texts.get(str(it.task_id))
            if t:
                it.title = t.title
                it.due_date = t.due_date
                it.status = t.status.value
        return AISuggestOut(summary=data.get("summary", ""), items=[i for i in items if i.task_id])
    except Exception:
        return _gen_suggest_by_rule(plans, tasks, today)


def _gen_suggest_by_rule(plans: list, tasks: list, today: date) -> AISuggestOut:
    summary = "根据当前进度，建议优先处理临近截止的高优先级任务；逾期任务顺延至最近空闲日，避免堆积。"
    items = []
    for t in sorted(tasks, key=lambda x: (x.due_date or date.max)):
        if t.status == TaskStatus.DONE:
            continue
        if t.due_date and t.due_date < today:
            items.append(AISuggestItem(
                task_id=t.id, title=t.title, due_date=t.due_date, status=t.status.value,
                suggest=f"已逾期 {abs((t.due_date - today).days)} 天，建议顺延至 {today + timedelta(days=2)} 并拆分小步完成",
            ))
        elif t.due_date and t.due_date <= today + timedelta(days=3):
            items.append(AISuggestItem(
                task_id=t.id, title=t.title, due_date=t.due_date, status=t.status.value,
                suggest="3 天内到期，建议今天起每天推进 25 分钟，按番茄钟拆解",
            ))
        elif t.priority.value == "high":
            items.append(AISuggestItem(
                task_id=t.id, title=t.title, due_date=t.due_date, status=t.status.value,
                suggest="高优先级任务，建议排在每日清单首位，先完成再处理其他",
            ))
    return AISuggestOut(summary=summary, items=items)


@router.post("/ai-suggest", response_model=AISuggestOut)
async def ai_suggest(
    plan_id: int | None = Query(None),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    query = db.query(StudyPlan).filter(StudyPlan.student_id == current_user.id)
    if plan_id:
        query = query.filter(StudyPlan.id == plan_id)
    plans = query.all()
    task_query = db.query(PlanTask).join(StudyPlan, StudyPlan.id == PlanTask.plan_id).filter(
        StudyPlan.student_id == current_user.id
    )
    if plan_id:
        task_query = task_query.filter(PlanTask.plan_id == plan_id)
    tasks = task_query.all()
    if not tasks:
        return AISuggestOut(summary="当前没有待处理任务，先去创建学习计划吧", items=[])
    return await _gen_suggest_by_llm(db, plans, tasks, local_today())


# ==================== 站内提醒（逾期/到期） ====================

@router.get("/reminders")
def plan_reminders(db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    """检查逾期任务/到期计划，生成站内通知，返回本次触发列表。"""
    from app.services.plan_reminder_service import run_for_student

    triggered = run_for_student(db, current_user.id)
    return {"triggered": triggered, "count": len(triggered)}


# ==================== 计划洞察（供成长页） ====================

@router.get("/insights")
def plan_insights(db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    plans = db.query(StudyPlan).filter(StudyPlan.student_id == current_user.id).all()
    total_plans = len(plans)
    completed_plans = sum(1 for p in plans if p.status == PlanStatus.COMPLETED)
    active_plans = sum(1 for p in plans if p.status == PlanStatus.ACTIVE)
    today = local_today()
    expired_plans = sum(
        1 for p in plans
        if p.status == PlanStatus.ACTIVE and p.end_date and p.end_date < today
    )
    task_total = task_done = 0
    for p in plans:
        tasks = db.query(PlanTask).filter(PlanTask.plan_id == p.id).all()
        task_total += len(tasks)
        task_done += sum(1 for t in tasks if t.status == TaskStatus.DONE)

    checkin_total = db.query(PlanCheckin).filter(PlanCheckin.student_id == current_user.id).count()
    minutes_total = int(
        db.query(func.coalesce(func.sum(PlanCheckin.minutes), 0))
        .filter(PlanCheckin.student_id == current_user.id)
        .scalar()
        or 0
    )
    focus_minutes_total = int(
        db.query(func.coalesce(func.sum(StudySession.actual_minutes), 0))
        .filter(
            StudySession.student_id == current_user.id,
            StudySession.mode == "focus",
        )
        .scalar()
        or 0
    )
    focus_sessions_total = db.query(StudySession).filter(
        StudySession.student_id == current_user.id,
        StudySession.mode == "focus",
    ).count()
    focus_days = (
        db.query(StudySession.study_date)
        .filter(
            StudySession.student_id == current_user.id,
            StudySession.mode == "focus",
            StudySession.actual_minutes >= study_stats.FOCUS_MIN_MINUTES,
        )
        .distinct()
        .count()
    )
    last_focus_at = (
        db.query(func.max(StudySession.created_at))
        .filter(
            StudySession.student_id == current_user.id,
            StudySession.mode == "focus",
        )
        .scalar()
    )
    risk = []
    if expired_plans > 0:
        risk.append(f"有 {expired_plans} 个计划已逾期，建议尽快收尾或调用 AI 顺延")
    if active_plans and task_total > 0 and task_done / task_total < 0.3:
        risk.append("整体任务完成率低于 30%，注意节奏，避免计划堆积")
    if not active_plans and not completed_plans:
        risk.append("还没有进行中的学习计划，建议从一个小目标开始")
    return {
        "total_plans": total_plans,
        "completed_plans": completed_plans,
        "active_plans": active_plans,
        "expired_plans": expired_plans,
        "task_total": task_total,
        "task_done": task_done,
        "done_rate": round(task_done / task_total * 100) if task_total else 0,
        "checkin_total": checkin_total,
        "minutes_total": minutes_total,
        "focus_minutes_total": focus_minutes_total,
        "focus_sessions_total": focus_sessions_total,
        "focus_days": focus_days,
        "last_focus_at": last_focus_at.isoformat() if last_focus_at else None,
        "risk": risk,
    }


@router.get("/weekly-report")
def weekly_report(db: Session = Depends(get_db), current_user: User = Depends(get_current_user)):
    """近 7 天学习周报：打卡 + 专注 + 任务 + 标签 + 平台 + 连击。"""
    today = local_today()
    start = today - timedelta(days=6)
    data = study_stats.summarize_week(db, current_user.id, start, today)

    from app.services import learning_event_service
    events = learning_event_service.query(
        db, actor_id=current_user.id, days=7, limit=200
    )
    data["streak"] = compute_streak(db, current_user.id)
    data["plan_events"] = [e for e in events if str(e.get("verb", "")).startswith("plan.")]
    return data

@router.post("/plans/{plan_id}/rebalance", response_model=RebalanceOut)
def rebalance_plan(
    plan_id: int,
    req: RebalanceIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """AI 动态调整计划：把逾期任务顺延到最近可用日期并提升优先级。

    - preview（apply=false）只返回差异，学生确认后再 apply；
    - apply 后写 `LearningEvent(plan.rebalanced)`，供画像与周报回看。
    """
    plan = db.query(StudyPlan).filter(
        StudyPlan.id == plan_id, StudyPlan.student_id == current_user.id
    ).first()
    if not plan:
        raise HTTPException(404, "计划不存在")

    today = local_today()
    tasks = (
        db.query(PlanTask)
        .filter(PlanTask.plan_id == plan.id)
        .order_by(PlanTask.due_date.asc(), PlanTask.id.asc())
        .all()
    )
    candidates = [
        t for t in tasks
        if t.status != TaskStatus.DONE and (t.due_date is None or t.due_date < today)
    ]
    changes: list[RebalanceChange] = []
    for idx, task in enumerate(candidates):
        new_due = today + timedelta(days=min(idx + 1, 7))
        old_due = task.due_date
        old_priority = task.priority.value if task.priority else None
        reason = "逾期任务顺延" if old_due else "补充截止日期"
        changes.append(RebalanceChange(
            task_id=task.id,
            title=task.title,
            old_due=old_due,
            new_due=new_due,
            old_priority=old_priority,
            new_priority=TaskPriority.HIGH.value,
            reason=reason,
        ))
        if req.apply:
            task.due_date = new_due
            task.priority = TaskPriority.HIGH

    if req.apply and changes:
        db.commit()
        from app.services import learning_event_service
        learning_event_service.emit(
            db,
            actor_id=current_user.id,
            verb="plan.rebalanced",
            object_type="plan",
            object_id=plan.id,
            result={"changed": len(changes)},
        )

    summary = (
        f"已调整 {len(changes)} 个任务：逾期任务顺延到未来 7 天内，并提升为高优先级。"
        if changes else "当前计划节奏正常，没有需要顺延的逾期任务。"
    )
    if changes and not req.apply:
        summary = f"建议调整 {len(changes)} 个任务，确认后才会写入计划。"
    return RebalanceOut(plan_id=plan.id, applied=req.apply, summary=summary, changes=changes)


# ==================== 工作流画布（与 Java PlanWorkflowController 同构） ====================
def _wf_tables_exist(db: Session) -> bool:
    try:
        db.execute(text("SELECT 1 FROM plan_workflow_nodes LIMIT 0"))
        return True
    except Exception:
        db.rollback()
        return False


@router.get("/workflow")
def get_workflow(
    plan_id: int = Query(...),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """画布数据：最终工作节点（计划）+ 子任务节点 + 依赖边 + 统计 + 推荐平台。"""
    plan = db.query(StudyPlan).filter(
        StudyPlan.id == plan_id, StudyPlan.student_id == current_user.id
    ).first()
    if not plan:
        raise HTTPException(404, "计划不存在")
    tasks = (
        db.query(PlanTask).filter(PlanTask.plan_id == plan_id)
        .order_by(PlanTask.order_index.asc(), PlanTask.created_at.asc()).all()
    )
    enriched = plan_progress.attach_task_progress(db, tasks)
    platforms = (
        db.query(ExternalPlatform).filter(
            ExternalPlatform.enabled.is_(True),
            (ExternalPlatform.owner_id.is_(None)) | (ExternalPlatform.owner_id == current_user.id),
        ).order_by(ExternalPlatform.sort_order.asc()).all()
    )
    platform_by_id = {p.id: p for p in platforms}
    saved_nodes = {}
    saved_edges = []
    if _wf_tables_exist(db):
        for row in db.execute(text(
            "SELECT task_id, pos_x, pos_y, parent_id FROM plan_workflow_nodes "
            "WHERE student_id=:uid AND plan_id=:pid"
        ), {"uid": current_user.id, "pid": plan_id}).mappings():
            saved_nodes[row["task_id"]] = row
        saved_edges = [
            {"from_task_id": r["from_task_id"], "to_task_id": r["to_task_id"]}
            for r in db.execute(text(
                "SELECT from_task_id, to_task_id FROM plan_workflow_edges "
                "WHERE student_id=:uid AND plan_id=:pid"
            ), {"uid": current_user.id, "pid": plan_id}).mappings()
        ]

    def _recommend(t):
        hay = " ".join([t.title or "", t.tags or "", t.description or ""]).lower()
        out = []
        if t.platform_id and t.platform_id in platform_by_id:
            p = platform_by_id[t.platform_id]
            out.append({"id": p.id, "name": p.name, "category": p.category,
                        "deep_link": p.deep_link, "reason": "已绑定"})
        scored = []
        for p in platforms:
            score = 0
            cat = (p.category or "").lower()
            name = (p.name or "").lower()
            if any(k in hay for k in ("算法", "刷题", "leetcode", "代码")) and (cat == "coding"): score += 3
            if any(k in hay for k in ("英语", "单词", "口语", "四六级")) and cat in ("english", "exam"): score += 3
            if any(k in hay for k in ("考研", "考试", "模考")) and cat == "exam": score += 3
            if any(k in hay for k in ("课程", "慕课", "视频", "网课")) and cat == "mooc": score += 3
            if any(k in hay for k in ("阅读", "读书")) and "阅读" in name: score += 3
            if any(k in hay for k in ("专注", "番茄", "待办")) and cat == "task": score += 3
            for tok in (p.name or "").split():
                if len(tok) >= 2 and tok.lower() in hay: score += 2
            if score: scored.append((score, p))
        scored.sort(key=lambda x: -x[0])
        for _, p in scored[:3]:
            if all(p.id != o["id"] for o in out):
                out.append({"id": p.id, "name": p.name, "category": p.category,
                            "deep_link": p.deep_link, "reason": "推荐"})
        if len(out) < 2:
            for p in platforms:
                if len(out) >= 2: break
                if all(p.id != o["id"] for o in out):
                    out.append({"id": p.id, "name": p.name, "category": p.category,
                                "deep_link": p.deep_link, "reason": "常用"})
        return out

    n = len(tasks)
    cols = min(3, max(1, (n + 2) // 3))
    nodes = []
    done = doing = todo = 0
    for i, t in enumerate(tasks):
        status = (t.status or "todo").lower()
        if status == "done": done += 1
        elif status == "doing": doing += 1
        else: todo += 1
        saved = saved_nodes.get(t.id)
        pos_x = int(saved["pos_x"]) if saved else 260 + (i // cols) * 230
        pos_y = int(saved["pos_y"]) if saved else 80 + (i % cols) * 120
        nodes.append({
            "task_id": t.id, "plan_id": plan_id, "stage_id": t.stage_id,
            "title": t.title, "description": t.description, "status": status,
            "priority": (t.priority or "medium").lower(), "order_index": t.order_index or 0,
            "estimated_minutes": t.estimated_minutes or 0, "tags": t.tags,
            "kind": t.kind or "study", "platform_id": t.platform_id,
            "platform_name": getattr(t, "platform_name", None) or (platform_by_id[t.platform_id].name if t.platform_id in platform_by_id else None),
            "metric": t.metric or "minutes", "target_value": t.target_value,
            "current_value": getattr(t, "current_value", 0), "progress_pct": getattr(t, "progress_pct", 0),
            "checked_today": False, "pos_x": pos_x, "pos_y": pos_y,
            "parent_id": saved["parent_id"] if saved else None,
            "recommended_platforms": _recommend(t),
        })
    edges = saved_edges or [
        {"from_task_id": tasks[i].id, "to_task_id": tasks[i + 1].id}
        for i in range(n - 1)
    ]
    root = {
        "plan_id": plan_id, "title": plan.title, "objective": plan.objective,
        "done_rate": round(done * 100 / n) if n else 0, "task_total": n, "task_done": done,
        "pos_x": 40, "pos_y": 180,
    }
    stats = {"node_count": n + 1, "edge_count": len(edges) + (1 if n else 0),
             "done": done, "doing": doing, "todo": todo, "pending": n - done}
    return {"plan": root, "root": root, "nodes": nodes, "edges": edges, "stats": stats}


class _WorkflowNodesIn(BaseModel):
    plan_id: int
    nodes: list[dict] = []


@router.post("/workflow/nodes")
def save_workflow_nodes(
    req: _WorkflowNodesIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    plan = db.query(StudyPlan).filter(
        StudyPlan.id == req.plan_id, StudyPlan.student_id == current_user.id
    ).first()
    if not plan:
        raise HTTPException(404, "计划不存在")
    valid = {t.id for t in db.query(PlanTask).filter(PlanTask.plan_id == req.plan_id).all()}
    saved = 0
    for item in req.nodes:
        tid = item.get("task_id")
        if tid not in valid:
            continue
        row = db.execute(text(
            "SELECT id FROM plan_workflow_nodes WHERE student_id=:uid AND plan_id=:pid AND task_id=:tid"
        ), {"uid": current_user.id, "pid": req.plan_id, "tid": tid}).first()
        if row:
            db.execute(text(
                "UPDATE plan_workflow_nodes SET pos_x=:x, pos_y=:y, parent_id=:par WHERE id=:id"
            ), {"x": int(item.get("pos_x", 0)), "y": int(item.get("pos_y", 0)),
                "par": item.get("parent_id"), "id": row[0]})
        else:
            db.execute(text(
                "INSERT INTO plan_workflow_nodes (student_id, plan_id, task_id, pos_x, pos_y, parent_id) "
                "VALUES (:uid, :pid, :tid, :x, :y, :par)"
            ), {"uid": current_user.id, "pid": req.plan_id, "tid": tid,
                "x": int(item.get("pos_x", 0)), "y": int(item.get("pos_y", 0)),
                "par": item.get("parent_id")})
        saved += 1
    db.commit()
    return {"saved": saved, "plan_id": req.plan_id}


class _WorkflowEdgesIn(BaseModel):
    plan_id: int
    edges: list[dict] = []


@router.post("/workflow/edges")
def save_workflow_edges(
    req: _WorkflowEdgesIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    plan = db.query(StudyPlan).filter(
        StudyPlan.id == req.plan_id, StudyPlan.student_id == current_user.id
    ).first()
    if not plan:
        raise HTTPException(404, "计划不存在")
    valid = {t.id for t in db.query(PlanTask).filter(PlanTask.plan_id == req.plan_id).all()}
    db.execute(text(
        "DELETE FROM plan_workflow_edges WHERE student_id=:uid AND plan_id=:pid"
    ), {"uid": current_user.id, "pid": req.plan_id})
    seen = set()
    saved = 0
    for e in req.edges:
        a, b = e.get("from_task_id"), e.get("to_task_id")
        if a not in valid or b not in valid or a == b or (a, b) in seen:
            continue
        seen.add((a, b))
        db.execute(text(
            "INSERT INTO plan_workflow_edges (student_id, plan_id, from_task_id, to_task_id) "
            "VALUES (:uid, :pid, :a, :b)"
        ), {"uid": current_user.id, "pid": req.plan_id, "a": a, "b": b})
        saved += 1
    db.commit()
    return {"saved": saved, "plan_id": req.plan_id}


class _WorkflowProgressIn(BaseModel):
    plan_id: int
    progress_pct: int = 0


@router.post("/workflow/progress")
def adjust_workflow_progress(
    req: _WorkflowProgressIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    plan = db.query(StudyPlan).filter(
        StudyPlan.id == req.plan_id, StudyPlan.student_id == current_user.id
    ).first()
    if not plan:
        raise HTTPException(404, "计划不存在")
    tasks = (
        db.query(PlanTask).filter(PlanTask.plan_id == req.plan_id)
        .order_by(PlanTask.order_index.asc(), PlanTask.created_at.asc()).all()
    )
    target = max(0, min(100, req.progress_pct))
    target_done = round(len(tasks) * target / 100)
    for i, t in enumerate(tasks):
        want = TaskStatus.DONE if i < target_done else TaskStatus.TODO
        if t.status != want:
            t.status = want
    db.commit()
    final_done = sum(1 for t in tasks if t.status == TaskStatus.DONE)
    rate = round(final_done * 100 / len(tasks)) if tasks else 0
    return {"plan_id": req.plan_id, "task_total": len(tasks), "task_done": final_done, "done_rate": rate}
