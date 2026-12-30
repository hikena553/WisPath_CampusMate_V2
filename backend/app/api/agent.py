import json
import logging
import time
from datetime import date, timedelta

from fastapi import APIRouter, Depends, HTTPException, UploadFile, File, Request, Query
from fastapi.responses import StreamingResponse
from sqlalchemy import func
from sqlalchemy.orm import Session
from pydantic import BaseModel

from app.core.config import settings
from app.core.database import get_db
from app.core.deps import get_current_user
from app.models.user import User, UserRole
from app.models.conversation import Conversation, ConversationMessage
from app.models.academic import Course, Exam
from app.models.announcement import AnnouncementRead, TeacherAnnouncement, TeacherSchedule
from app.models.leave import LeaveRequest, LeaveStatus
from app.models.plan import PlanTask, StudyPlan, TaskStatus
from app.schemas.agent import ChatRequest
from app.services.agent_service import chat, generate_reply
from app.services.agent_orchestrator import orchestrate_chat
from app.services.llm_service import speech_to_text, build_system_prompt
from app.services.proactive_engine import evaluate_student
from app.services.proactive_insight import generate_insight, get_cached_insight
from app.services.daily_report import build_daily_report
from app.services.teacher_daily_report import build_teacher_daily_report
from app.utils.rate_limiter import check_rate_limit

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/api/agent", tags=["agent"])

# 各高成本接口限流阈值（用户级，另叠加 IP 兜底）
RATE_CHAT_PER_MIN = 30
RATE_ANALYZE_PER_MIN = 20
RATE_RECOMMENDATIONS_PER_MIN = 10
RATE_STT_PER_MIN = 10


def _client_ip(request: Request) -> str:
    return request.client.host if request.client else "unknown"


@router.post("/chat")
async def chat_api(
    req: ChatRequest,
    request: Request,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    check_rate_limit(f"agent:chat:user:{user.id}", RATE_CHAT_PER_MIN, 60, "请求过于频繁，请稍候再试")
    check_rate_limit(f"agent:chat:ip:{_client_ip(request)}", RATE_CHAT_PER_MIN * 3, 60, "当前网络请求过于频繁，请稍候再试")
    if len(req.message) > settings.LLM_MAX_INPUT_CHARS:
        raise HTTPException(400, f"消息过长，最多允许 {settings.LLM_MAX_INPUT_CHARS} 字")
    from app.services.setting_service import get_int_setting

    history_limit = get_int_setting(db, "max_chat_history", 50, 2, 100)
    conv_id = req.conversation_id
    if req.skip_conversation:
        conv_id = None
    elif conv_id:
        conv = db.query(Conversation).filter(Conversation.id == conv_id, Conversation.user_id == user.id).first()
        if not conv:
            raise HTTPException(404, "对话不存在")
        db.add(ConversationMessage(conversation_id=conv_id, role="user", content=req.message))
        db.commit()
    else:
        conv = Conversation(user_id=user.id, title="新对话")
        db.add(conv)
        db.commit()
        db.refresh(conv)
        conv_id = conv.id

    async def generate():
        sent_any = False
        use_multi = (
            req.multi_agent
            and user.role.value == "student"
            and not req.file_url
        )
        stream = (
            orchestrate_chat(
                req.message, req.history, user, db,
                conv_id=conv_id, deep_think=req.deep_think,
                answer_mode=req.answer_mode, scene=req.scene, agent_code=req.agent,
                history_limit=history_limit,
            )
            if use_multi else
            chat(req.message, req.history, user, conv_id=conv_id, file_url=req.file_url,
                 deep_think=req.deep_think, answer_mode=req.answer_mode, history_limit=history_limit)
        )
        try:
            async for event in stream:
                if isinstance(event, dict):
                    if event["type"] == "reasoning":
                        yield f"event: reasoning\ndata: {json.dumps(event['content'], ensure_ascii=False)}\n\n"
                    elif event["type"] == "content":
                        sent_any = True
                        yield f"event: content\ndata: {json.dumps(event['content'], ensure_ascii=False)}\n\n"
                    elif event["type"] == "agent":
                        yield f"event: agent\ndata: {json.dumps(event['content'], ensure_ascii=False)}\n\n"
                    elif event["type"] == "ui_action":
                        # 阶段五：智能体接管 UI 提议（前端弹确认条，用户允许后才执行）
                        yield f"event: ui_action\ndata: {json.dumps(event['content'], ensure_ascii=False)}\n\n"
                    elif event["type"] == "meta":
                        # 会话元信息（conversation_id / title / saved）：前端用于即时同步标题与保存状态
                        yield f"event: meta\ndata: {json.dumps(event, ensure_ascii=False)}\n\n"
                else:
                    # 兼容旧的 __SUGGESTIONS__ 格式
                    if isinstance(event, str) and event.startswith("__SUGGESTIONS__:"):
                        suggestions_data = event[len("__SUGGESTIONS__:"):]
                        yield f"event: suggestions\ndata: {suggestions_data}\n\n"
                    else:
                        # 纯文本兜底（如 agent_service 的异常文案）：必须补 SSE 帧，
                        # 裸写前端解析不到，会表现为「空回复 + 输入中动画一直转」
                        sent_any = True
                        yield "event: content\ndata: " + json.dumps(str(event), ensure_ascii=False) + "\n\n"
        except Exception:
            logger.exception("多 Agent 编排失败")
            # 尚未输出内容时整体回退单 Agent；已输出则不再重复
            if use_multi and not sent_any:
                async for event in chat(
                    req.message, req.history, user, conv_id=conv_id,
                    file_url=req.file_url, deep_think=req.deep_think,
                    answer_mode=req.answer_mode,
                ):
                    if isinstance(event, dict):
                        if event["type"] == "content":
                            yield f"event: content\ndata: {json.dumps(event['content'], ensure_ascii=False)}\n\n"
                        elif event["type"] == "meta":
                            yield f"event: meta\ndata: {json.dumps(event, ensure_ascii=False)}\n\n"
                        elif event["type"] == "reasoning":
                            yield f"event: reasoning\ndata: {json.dumps(event['content'], ensure_ascii=False)}\n\n"
                        elif event["type"] == "ui_action":
                            yield f"event: ui_action\ndata: {json.dumps(event['content'], ensure_ascii=False)}\n\n"
                    elif isinstance(event, str):
                        if event.startswith("__SUGGESTIONS__:"):
                            yield f"event: suggestions\ndata: {event[len('__SUGGESTIONS__:'):]}\n\n"
                        else:
                            yield "event: content\ndata: " + json.dumps(str(event), ensure_ascii=False) + "\n\n"

    return StreamingResponse(
        generate(),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "Connection": "keep-alive"},
    )


class AnalyzeRequest(BaseModel):
    prompt: str


@router.post("/analyze")
async def analyze_api(
    req: AnalyzeRequest,
    request: Request,
    user: User = Depends(get_current_user),
):
    check_rate_limit(f"agent:analyze:user:{user.id}", RATE_ANALYZE_PER_MIN, 60, "请求过于频繁，请稍候再试")
    check_rate_limit(f"agent:analyze:ip:{_client_ip(request)}", RATE_ANALYZE_PER_MIN * 3, 60, "当前网络请求过于频繁，请稍候再试")
    return StreamingResponse(
        generate_reply(req.prompt, user),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "Connection": "keep-alive"},
    )


@router.post("/speech-to-text")
async def speech_to_text_api(
    request: Request,
    file: UploadFile = File(...),
    user: User = Depends(get_current_user),
):
    check_rate_limit(f"agent:stt:user:{user.id}", RATE_STT_PER_MIN, 60, "语音识别请求过于频繁，请稍候再试")
    check_rate_limit(f"agent:stt:ip:{_client_ip(request)}", RATE_STT_PER_MIN * 3, 60, "当前网络请求过于频繁，请稍候再试")
    if not file.filename:
        raise HTTPException(400, "文件名为空")
    ext = file.filename.rsplit(".", 1)[-1].lower() if "." in file.filename else ""
    # 有序元组，保证错误文案顺序稳定（与 Java 端保持一致）
    allowed = ("mp3", "m4a", "wav", "webm", "ogg")
    if ext not in allowed:
        raise HTTPException(400, f"不支持的音频格式: {ext}，支持: {', '.join(allowed)}")
    content = await file.read()
    if len(content) > 10 * 1024 * 1024:
        raise HTTPException(400, "音频文件不能超过 10MB")
    try:
        text = speech_to_text(content, file.filename)
        return {"text": text}
    except RuntimeError as e:
        raise HTTPException(502, str(e))


# 各角色默认推荐问题（固定 4 条，全部必须是智能体工具真实支持的问法；
# 推荐语句只来自「数据信号 + 本清单」，不做 LLM 自由生成，避免推荐出系统不支持的问题）
DEFAULT_RECOMMENDATIONS: dict[UserRole, list[str]] = {
    UserRole.STUDENT: [
        "帮我查一下下周的课程安排",
        "我今天的计划任务有哪些",
        "查一下我的作品集",
        "社区最近有什么热门帖子",
    ],
    UserRole.ADMIN: [
        "帮我查看今天的待办任务",
        "帮我看看最近的教务处公告",
        "帮我记一条成长档案",
        "帮我查看这个月的日程安排",
    ],
}

# 推荐条数：与前端推荐区排版一致（固定 4 条，给矮屏留出欢迎语空间）
RECOMMEND_COUNT = 4


def _collect_recommend_signals(user: User, db: Session) -> tuple[list[str], list[str]]:
    """从真实数据里取「用户接下来可能关心什么」。

    返回 (画像/待办上下文, 由信号直接得出的候选问题)。
    每一项取数都单独兜底：任何一张表出问题都不该让推荐接口 500。
    """
    context: list[str] = []
    questions: list[str] = []
    today = date.today()

    if user.college:
        context.append(f"学院：{user.college}")
    if user.class_name:
        context.append(f"班级：{user.class_name}")
    if isinstance(user.skills_json, dict):
        interests = user.skills_json.get("interests") or user.skills_json.get("skills") or []
        if isinstance(interests, list) and interests:
            context.append("技能/兴趣：" + "、".join(str(x) for x in interests[:5]))

    if user.role == UserRole.STUDENT:
        # 一周内到期的未完成任务
        try:
            rows = (
                db.query(PlanTask.title, PlanTask.due_date)
                .join(StudyPlan, StudyPlan.id == PlanTask.plan_id)
                .filter(
                    StudyPlan.student_id == user.id,
                    PlanTask.status != TaskStatus.DONE,
                    PlanTask.due_date.isnot(None),
                    PlanTask.due_date <= today + timedelta(days=7),
                )
                .order_by(PlanTask.due_date.asc())
                .limit(3)
                .all()
            )
            if rows:
                context.append("一周内到期的任务：" + "、".join(r[0] for r in rows))
                if any(r[1] and r[1] <= today for r in rows):
                    questions.append("我今天有哪些任务要完成")
                else:
                    questions.append("帮我看看快到期的任务怎么安排")
        except Exception as e:
            logger.warning("推荐信号-计划任务 取数失败: %s", e)

        # 未读校园公告
        try:
            total = db.query(func.count(TeacherAnnouncement.id)).scalar() or 0
            read = (
                db.query(func.count(AnnouncementRead.id))
                .filter(AnnouncementRead.student_id == user.id)
                .scalar()
                or 0
            )
            unread = max(0, total - read)
            if unread:
                context.append(f"未读校园公告：{unread} 条")
                questions.append("最近有什么校园公告")
        except Exception as e:
            logger.warning("推荐信号-公告 取数失败: %s", e)

        # 待审批的请假
        try:
            pending = (
                db.query(func.count(LeaveRequest.id))
                .filter(LeaveRequest.student_id == user.id, LeaveRequest.status == LeaveStatus.PENDING)
                .scalar()
                or 0
            )
            if pending:
                context.append(f"待审批请假：{pending} 条")
                questions.append("我的请假申请批到哪一步了")
        except Exception as e:
            logger.warning("推荐信号-请假 取数失败: %s", e)

        # 今日课程
        try:
            if user.class_group_id:
                courses = (
                    db.query(Course.name, Course.location)
                    .filter(Course.class_group_id == user.class_group_id, Course.day_of_week == today.isoweekday())
                    .order_by(Course.start_period.asc())
                    .limit(4)
                    .all()
                )
                if courses:
                    context.append("今日课程：" + "、".join(c[0] for c in courses))
                    questions.append("我今天有哪些课")
        except Exception as e:
            logger.warning("推荐信号-课表 取数失败: %s", e)

        # 两周内的考试
        try:
            exams = (
                db.query(Exam.course_name, Exam.exam_date)
                .filter(
                    Exam.student_id == user.id,
                    Exam.exam_date >= today,
                    Exam.exam_date <= today + timedelta(days=14),
                )
                .order_by(Exam.exam_date.asc())
                .limit(3)
                .all()
            )
            if exams:
                context.append("近期考试：" + "、".join(f"{e[0]}({e[1]})" for e in exams))
                questions.append("我最近有什么考试要准备")
        except Exception as e:
            logger.warning("推荐信号-考试 取数失败: %s", e)
    else:
        # 教师/管理员：今日日程、待审批请假、近期发布的公告
        try:
            schedules = (
                db.query(TeacherSchedule.content)
                .filter(
                    TeacherSchedule.teacher_id == user.id,
                    TeacherSchedule.date == today,
                    TeacherSchedule.completed.is_(False),
                )
                .limit(3)
                .all()
            )
            if schedules:
                context.append("今日待办日程：" + "、".join(s[0] for s in schedules))
                questions.append("帮我查看今天的待办任务")
        except Exception as e:
            logger.warning("推荐信号-教师日程 取数失败: %s", e)

        try:
            pending = (
                db.query(func.count(LeaveRequest.id))
                .filter(LeaveRequest.tutor_id == user.id, LeaveRequest.status == LeaveStatus.PENDING)
                .scalar()
                or 0
            )
            if pending:
                context.append(f"名下待审批请假：{pending} 条")
                questions.append("有哪些学生请假待我审批")
        except Exception as e:
            logger.warning("推荐信号-教师请假 取数失败: %s", e)

        try:
            mine = (
                db.query(func.count(TeacherAnnouncement.id))
                .filter(TeacherAnnouncement.teacher_id == user.id)
                .scalar()
                or 0
            )
            if mine:
                context.append(f"我发布过的公告：{mine} 条")
        except Exception as e:
            logger.warning("推荐信号-教师公告 取数失败: %s", e)

    return context, questions


# ==================== 推荐缓存 ====================
# 推荐只走「数据信号 + 预设清单」的本地计算（毫秒级）；
# 同一用户 5 分钟内直接命中缓存。
_RECO_CACHE_TTL_SECONDS = 300
_reco_cache: dict = {}


def _reco_cache_get(user_id: int, role: UserRole):
    entry = _reco_cache.get((user_id, role))
    if not entry:
        return None
    if time.time() - entry[0] > _RECO_CACHE_TTL_SECONDS:
        _reco_cache.pop((user_id, role), None)
        return None
    return list(entry[1])


def _reco_cache_set(user_id: int, role: UserRole, items: list) -> None:
    if items:
        _reco_cache[(user_id, role)] = (time.time(), list(items))
        # 缓存别无限长：只保留最近 2000 个用户，避免长期运行内存缓慢上涨
        if len(_reco_cache) > 2000:
            for key in list(_reco_cache.keys())[:500]:
                _reco_cache.pop(key, None)


def _merge_recommendations(*groups) -> list:
    merged: list = []
    for group in groups:
        for q in group or []:
            q = (q or '').strip()
            if q and q not in merged:
                merged.append(q)
            if len(merged) >= RECOMMEND_COUNT:
                return merged
    return merged


@router.get("/recommendations")
async def get_recommendations(
    request: Request,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """根据用户角色与真实待办数据生成推荐问题（固定返回 RECOMMEND_COUNT 条）。

    推荐语句只允许来自两个来源，保证每一条都是智能体真实支持的问法：
      1. `_collect_recommend_signals` 由真实数据信号得出的候选（有到期任务/待审批请假等才出现）；
      2. `DEFAULT_RECOMMENDATIONS` 各角色预设清单。
    不做 LLM 自由生成——生成的问题可能指向已下线或不存在的功能。"""
    check_rate_limit(f"agent:rec:user:{user.id}", RATE_RECOMMENDATIONS_PER_MIN, 60, "请求过于频繁，请稍候再试")

    cached = _reco_cache_get(user.id, user.role)
    if cached:
        return {"recommendations": cached}

    default_recommendations = DEFAULT_RECOMMENDATIONS.get(
        user.role, DEFAULT_RECOMMENDATIONS[UserRole.STUDENT]
    )[:RECOMMEND_COUNT]
    _context, signal_questions = _collect_recommend_signals(user, db)

    merged = _merge_recommendations(signal_questions, default_recommendations)
    _reco_cache_set(user.id, user.role, merged)
    return {"recommendations": merged}


@router.get("/proactive")
async def get_proactive_actions(
    student_id: int | None = Query(None, description="按学生过滤，闭环用"),
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """AI 主动发现驾驶舱接口（v3.0 实施文档 §4/§6）

    学生：返回自己的主动触达动作（今日课程/临考提醒/成绩关注/待办逾期/请假结果/成长里程碑等）
    教师/管理员：返回所带/全体学生的预警与学业关注动作（危机升级、成绩下滑）

    动作来自真实业务信号（课表/考试/成绩/待办/成长档案/请假/对话活跃度），
    不再依赖只有管理员手动刷新才生成的画像快照；本接口只回规则文案以保证首屏速度，
    LLM 个性化洞察由 /proactive/insight 异步补充（命中 30 分钟缓存时这里直接附带）。
    """
    from datetime import datetime, timezone

    actions = []
    if user.role == UserRole.STUDENT:
        # 先按受众过滤再截断：避免教师级动作挤占学生可见名额
        actions = evaluate_student(db, user, target_role="student")
    elif user.role == UserRole.ADMIN:
        students = db.query(User).filter(User.role == UserRole.STUDENT)
        if student_id is not None:
            students = students.filter(User.id == student_id)
        for student in students.all():
            actions.extend(evaluate_student(db, student, target_role="teacher"))
        actions.sort(key=lambda a: a.priority, reverse=True)

    insight = get_cached_insight(user, actions) if (user.role == UserRole.STUDENT and actions) else None

    return {
        "actions": actions[:10],
        "count": len(actions),
        "insight": insight,
        "evaluated_at": datetime.now(timezone.utc).isoformat(),
        "trace_id": f"prc-{user.id}-{int(datetime.now(timezone.utc).timestamp() * 1000)}",
    }


@router.get("/proactive/insight")
async def get_proactive_insight(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    """学生端 AI 洞察（LLM）：卡片先用规则文案渲染，本接口在后台补一句个性化提醒。

    服务端按「学生 + 动作指纹」缓存 30 分钟；未配置 LLM / 超时 / 异常一律返回 null，
    前端保持规则文案即可（不阻塞、不报错）。
    """
    if user.role != UserRole.STUDENT:
        return {"insight": None, "cached": False}

    actions = evaluate_student(db, user, target_role="student")
    if not actions:
        return {"insight": None, "cached": False}

    cached = get_cached_insight(user, actions)
    if cached:
        return {"insight": cached, "cached": True}

    insight = await generate_insight(user, actions)
    return {"insight": insight, "cached": False}


@router.get("/daily-report")
async def get_daily_report(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    """AI 今日报告：心情（今日优先，缺省沿用昨晚）+ 今日/遗留任务 + 已实现积累 + 实时天气。

    报告含运势、四段带标注的正文，以及可一键加入学习计划的建议。
    天气/LLM 不可用时自动降级，接口始终返回可渲染的内容。
    """
    if user.role != UserRole.STUDENT:
        raise HTTPException(status_code=403, detail="今日报告仅学生可用")
    return await build_daily_report(db, user)


@router.get("/teacher-daily-report")
async def get_teacher_daily_report(user: User = Depends(get_current_user), db: Session = Depends(get_db)):
    """教师 AI 日报：昨日复盘 + 今日梳理 + 学生成长关注 + 明日规划 + 今日运势。

    事实全部由服务端按教师名下数据计算，LLM 仅负责措辞与重点标注；
    LLM 不可用时自动降级为规则文案，接口始终返回可渲染的内容。
    刷新会带 ``?refresh=1`` 绕过前端缓存，服务端 10 分钟内的事实相同即复用。
    """
    if user.role != UserRole.ADMIN:
        raise HTTPException(status_code=403, detail="教师日报仅教师可用")
    return await build_teacher_daily_report(db, user)
