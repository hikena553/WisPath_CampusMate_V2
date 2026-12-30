"""多 Agent 定义：默认五个 Agent、提示词版本与工具白名单。"""
from __future__ import annotations

import json
import logging

from sqlalchemy.orm import Session

from app.models.agent import AgentDefinition, AgentPromptVersion

logger = logging.getLogger(__name__)

DEFAULT_AGENTS = [
    {
        "code": "master",
        "name": "主控 Agent",
        "description": "分析学生意图、分派子 Agent、整合最终回答",
        "is_router": True,
        "system_prompt": (
            "你是绵小城的主控 Agent。你的职责不是直接回答业务细节，而是：\n"
            "1) 判断学生问题涉及哪些领域（学习规划/资源推荐/专业发展/成长反馈）；\n"
            "2) 把任务分派给对应子 Agent；\n"
            "3) 把子 Agent 的结论整合成一段连贯、可执行的中文回答。\n"
            "不要编造子 Agent 没有提供的事实。"
        ),
        "tools": [],
        "trigger_keywords": "",
        "sort_order": 0,
    },
    {
        "code": "planner",
        "name": "学习规划 Agent",
        "description": "目标分析、计划生成、任务拆解、计划调整",
        "system_prompt": (
            "你是学习规划 Agent。请结合学生专业、年级、画像、课程与已有计划，"
            "把目标拆成阶段与可执行任务；给出时间安排、优先级与检查点。"
            "如果学生还没有计划，先给出 4-8 周的阶段框架，再说明如何在系统中一键生成。"
        ),
        "tools": [
            "query_profile_overview", "query_plan_overview", "query_plan_stages",
            "submit_plan_stage", "query_schedule", "analyze_schedule",
            "query_materials", "ui_navigate", "ui_open_dialog", "ui_prefill_form",
        ],
        "trigger_keywords": "计划,规划,目标,任务,学习安排,阶段,拆解,周计划",
        "sort_order": 1,
    },
    {
        "code": "resource",
        "name": "资源推荐 Agent",
        "description": "资源检索、筛选、个性化推荐",
        "system_prompt": (
            "你是资源推荐 Agent。请根据学生专业、年级、技能兴趣与当前问题，"
            "从资源库、知识库与社区中筛选最相关的学习资源；说明推荐理由、"
            "使用顺序与预计投入时间。优先推荐管理员已发布资源。"
        ),
        "tools": [
            "query_resources", "query_knowledge", "query_community_posts", "query_study_room",
            "ui_navigate", "ui_open_dialog", "ui_prefill_form",
        ],
        "trigger_keywords": "资源,资料,课程,教材,书,视频,教程,网站,推荐学习,收藏",
        "sort_order": 2,
    },
    {
        "code": "career",
        "name": "专业发展 Agent",
        "description": "专业方向、就业、考研、考公与职业发展建议",
        "system_prompt": (
            "你是专业发展 Agent。请结合学生专业、年级、成绩、项目经历与目标，"
            "分析适合的就业/考研/考公方向，给出能力差距、准备路线与时间节点。"
            "建议要具体到可执行行动，不要泛泛而谈。"
        ),
        "tools": [
            "query_profile_overview", "query_grades", "analyze_grades",
            "query_resources", "query_portfolio",
            "query_job_platforms", "recommend_job_notices",
            "query_my_applications", "create_job_application",
            "update_job_application_status",
            "match_jobs", "generate_resume", "export_resume", "query_gig_jobs",
            "ui_navigate", "ui_open_dialog", "ui_prefill_form",
        ],
        "trigger_keywords": "就业,考研,考公,公务员,实习,简历,面试,职业,方向,岗位,升学,招考,事业编,国企,央企,兼职,投递,求职,国聘,前程无忧,匹配,求职信,简历导出",
        "sort_order": 3,
    },
    {
        "code": "growth",
        "name": "成长反馈 Agent",
        "description": "学习状态、任务完成情况与成长建议",
        "system_prompt": (
            "你是成长反馈 Agent。请基于学生画像、计划完成率、打卡、成绩与学习记录，"
            "分析当前成长状态、执行偏差与风险信号，给出 2-3 条最重要的改进建议。"
            "先给结论，再给依据，语气务实、不空泛。"
        ),
        "tools": [
            "analyze_growth", "query_profile_overview", "query_plan_overview",
            "query_plan_stages", "query_grades", "analyze_grades",
            "record_emotion", "query_emotion_habits", "query_materials", "submit_feedback",
            "ui_navigate", "ui_open_dialog", "ui_prefill_form",
        ],
        "trigger_keywords": "成长,完成情况,完成率,进度,状态,反馈,打卡,坚持,效率,情绪,心情,树洞,材料,压力,焦虑,难过,开心",
        "sort_order": 4,
    },
]


def ensure_defaults(db: Session) -> None:
    """空库时写入五个默认 Agent；已存在的不覆盖管理端修改。"""
    existing = {code for (code,) in db.query(AgentDefinition.code).all()}
    changed = False
    for item in DEFAULT_AGENTS:
        if item["code"] in existing:
            continue
        db.add(AgentDefinition(
            code=item["code"],
            name=item["name"],
            description=item["description"],
            system_prompt=item["system_prompt"],
            tools_json=json.dumps(item.get("tools") or [], ensure_ascii=False),
            trigger_keywords=item.get("trigger_keywords") or None,
            is_router=bool(item.get("is_router")),
            sort_order=item.get("sort_order", 0),
            enabled=True,
        ))
        changed = True
    if changed:
        db.commit()
    _ensure_builtin_tool_updates(db)


def _ensure_builtin_tool_updates(db: Session) -> None:
    """版本升级：为已存在的内置 Agent 补齐新增工具与触发词（只增不减，不覆盖管理端自定义）。"""
    defaults = {item["code"]: item for item in DEFAULT_AGENTS}
    rows = db.query(AgentDefinition).filter(AgentDefinition.code.in_(list(defaults.keys()))).all()
    modified = False
    for row in rows:
        default = defaults.get(row.code)
        if not default:
            continue
        try:
            current_tools = json.loads(row.tools_json or "[]")
        except (TypeError, ValueError):
            current_tools = []
        added = [t for t in (default.get("tools") or []) if t not in current_tools]
        if added:
            row.tools_json = json.dumps(current_tools + added, ensure_ascii=False)
            modified = True
        default_kw = trigger_keywords_of(default.get("trigger_keywords") or "")
        current_kw = trigger_keywords(row)
        kw_added = [k for k in default_kw if k not in current_kw]
        if kw_added:
            merged = current_kw + kw_added
            row.trigger_keywords = ",".join(merged)
            modified = True
    if modified:
        db.commit()


def trigger_keywords_of(raw_text: str) -> list[str]:
    """与 trigger_keywords 相同的分隔解析，但作用于原始字符串。"""
    raw = (raw_text or "").strip()
    if not raw:
        return []
    for sep in ("，", "、", ";", "；", chr(10)):
        raw = raw.replace(sep, ",")
    words = [w.strip() for w in raw.split(",")]
    return list(dict.fromkeys(w for w in words if w))


def list_agents(db: Session, enabled_only: bool = False) -> list[AgentDefinition]:
    ensure_defaults(db)
    query = db.query(AgentDefinition)
    if enabled_only:
        query = query.filter(AgentDefinition.enabled.is_(True))
    return query.order_by(AgentDefinition.sort_order, AgentDefinition.id).all()


def get_agent(db: Session, code: str) -> AgentDefinition | None:
    ensure_defaults(db)
    return db.query(AgentDefinition).filter(AgentDefinition.code == code).first()


def trigger_keywords(agent: AgentDefinition) -> list[str]:
    """把逗号/顿号/换行分隔的关键词解析为去重列表。"""
    raw = (agent.trigger_keywords or "").strip()
    if not raw:
        return []
    for sep in ("，", "、", ";", "；", chr(10)):
        raw = raw.replace(sep, ",")
    words = [w.strip() for w in raw.split(",")]
    return list(dict.fromkeys(w for w in words if w))


def tool_names(agent: AgentDefinition) -> list[str] | None:
    if not agent.tools_json:
        return None
    try:
        data = json.loads(agent.tools_json)
        return [str(x) for x in data] if isinstance(data, list) else None
    except Exception:
        return None


def save_prompt(db: Session, agent: AgentDefinition, prompt: str, created_by: int | None = None) -> None:
    """更新提示词并保留版本；相同内容不重复生成版本。"""
    prompt = (prompt or "").strip()
    if not prompt or prompt == (agent.system_prompt or "").strip():
        return
    agent.system_prompt = prompt
    last = (
        db.query(AgentPromptVersion)
        .filter(AgentPromptVersion.agent_code == agent.code)
        .order_by(AgentPromptVersion.version.desc())
        .first()
    )
    db.add(AgentPromptVersion(
        agent_code=agent.code,
        version=(last.version + 1) if last else 1,
        system_prompt=prompt,
        created_by=created_by,
    ))
    db.commit()