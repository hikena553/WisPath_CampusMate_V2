"""主控 Agent + 四个子 Agent 的真实编排。

流程：
1. 主控按规则（可扩展 LLM 意图分类）选择 1-2 个子 Agent；
2. 每个子 Agent 拥有独立提示词、工具白名单、模型参数，各自完成工具调用与推理；
3. 主控把子 Agent 结论整合为最终回答，流式返回；
4. 每次子 Agent 执行写 AgentRun，供管理端 AI 调用记录查看。

LLM 不可用时由上层回退到单 Agent `agent_service.chat`，保证可用。
"""
from __future__ import annotations

import json
import logging
import time

from sqlalchemy.orm import Session

from app.models.agent import AgentDefinition, AgentRun
from app.models.mentor import MentorScene
from app.models.user import User, UserRole
from app.services import agent_registry
from app.services.agent_service import (
    _save_assistant_response, build_context_with_citations, call_llm_stream,
)
from app.services.llm_service import build_answer_mode_note, build_system_prompt
from app.services.tools import TOOL_DEFINITIONS, execute_tool

logger = logging.getLogger(__name__)

# 规则路由关键词：命中越多越优先，最多选 2 个子 Agent
ROUTE_RULES = {
    "planner": ["计划", "规划", "目标", "任务", "怎么学", "学习安排", "阶段", "拆解", "周计划"],
    "resource": ["资源", "资料", "课程", "教材", "书", "视频", "教程", "网站", "推荐学习", "收藏"],
    "career": ["就业", "考研", "考公", "公务员", "实习", "简历", "面试", "职业", "方向", "岗位", "升学", "招考", "事业编", "国企", "央企", "兼职", "投递", "求职", "国聘", "前程无忧"],
    "growth": ["成长", "完成情况", "完成率", "进度", "状态", "反馈", "打卡", "坚持", "效率", "最近怎么样"],
}

SCENE_MAP = {
    "plan": "planner",
    "major": "career",
    "career": "career",
    "competition": "planner",
}


def _load_scene(db: Session, scene: str | None) -> MentorScene | None:
    if not scene:
        return None
    return db.query(MentorScene).filter(
        MentorScene.key == scene,
        MentorScene.enabled.is_(True),
    ).first()


def route_agents(
    db: Session,
    message: str,
    scene: str | None = None,
    agent_code: str | None = None,
) -> list[AgentDefinition]:
    """主控路由：显式 agent > 场景 > 关键词；结果去重并限制为 2 个。"""
    agents = {a.code: a for a in agent_registry.list_agents(db, enabled_only=True)}
    if agent_code and agent_code in agents and not agents[agent_code].is_router:
        return [agents[agent_code]]

    codes: list[str] = []
    scene_row = _load_scene(db, scene)
    if scene and SCENE_MAP.get(scene):
        codes.append(SCENE_MAP[scene])
    text = message or ""
    if scene_row:
        text += f" {scene_row.title or ''} {scene_row.prompt or ''}"
    scored = []
    for agent in agents.values():
        if agent.is_router:
            continue
        words = agent_registry.trigger_keywords(agent) or ROUTE_RULES.get(agent.code, [])
        score = sum(1 for w in words if w and w in text)
        if score:
            scored.append((score, -int(agent.sort_order or 0), agent.code))
    scored.sort(reverse=True)
    codes.extend(code for _, _, code in scored)
    if not codes:
        codes = ["growth"]
    result: list[AgentDefinition] = []
    for code in codes:
        if code in agents and agents[code] not in result:
            result.append(agents[code])
        if len(result) >= 2:
            break
    return result


def _filter_tools(agent: AgentDefinition) -> list[dict] | None:
    names = agent_registry.tool_names(agent)
    if not names:
        return TOOL_DEFINITIONS
    allowed = set(names)
    tools = [t for t in TOOL_DEFINITIONS if t.get("function", {}).get("name") in allowed]
    return tools or None


def _profile_context(db: Session, user: User) -> str:
    from app.services.student_profile_engine import get_latest_profile

    profile = get_latest_profile(db, user.id)
    if not profile:
        return ""
    patterns = profile.behavioral_patterns or {}
    bits = [
        f"学业 {profile.academic_score:.0f}",
        f"成长 {profile.growth_score:.0f}",
        f"参与度 {profile.engagement_score:.0f}",
        f"心理风险 {profile.psychological_risk:.0f}",
    ]
    if patterns.get("grade_trajectory"):
        bits.append(f"成绩趋势 {patterns['grade_trajectory']}")
    if patterns.get("inactive_days"):
        bits.append(f"未活跃 {patterns['inactive_days']} 天")
    return "；".join(bits)


async def _run_sub_agent(
    db: Session,
    agent: AgentDefinition,
    message: str,
    history: list[dict],
    user: User,
    conv_id: int | None,
    deep_think: bool,
    answer_mode: str,
    scene_title: str | None = None,
    scene_prompt: str | None = None,
    history_limit: int = 8,
    ui_actions: list[dict] | None = None,
) -> str:
    from app.services.conversation_memory import get_relevant_memories

    system_parts = [build_system_prompt(user)]
    if agent.system_prompt:
        system_parts.append(f"\n\n## 你的子 Agent 职责（{agent.name}）\n{agent.system_prompt}")
    if scene_title or scene_prompt:
        scene_bits = [b for b in (scene_title, scene_prompt) if b]
        system_parts.append("\n\n## 当前场景\n" + "\n".join(scene_bits))
    profile_text = _profile_context(db, user)
    if profile_text:
        system_parts.append(f"\n\n## 学生画像摘要\n{profile_text}")
    try:
        memory = get_relevant_memories(db, user.id, message)
        if memory:
            system_parts.append(f"\n\n## 历史记忆\n{memory}")
    except Exception:
        logger.debug("读取子 Agent 记忆失败", exc_info=True)
    context, _citations = build_context_with_citations(message, user, db)
    if context:
        system_parts.append(f"\n\n## 可参考的校园知识\n{context}")
    note = build_answer_mode_note(answer_mode)
    if note:
        system_parts.append("\n" + note)

    messages: list[dict] = [{"role": "system", "content": "\n".join(system_parts)}]
    for h in history[-max(2, min(int(history_limit), 100)):]:
        if h.get("role") in ("user", "assistant"):
            messages.append({"role": h["role"], "content": str(h.get("content", ""))[:4000]})
    messages.append({"role": "user", "content": message})

    tools = _filter_tools(agent)
    reply = ""
    started = time.perf_counter()
    success = True
    try:
        for round_idx in range(3):
            round_tools = tools if round_idx < 2 else None
            tool_calls = None
            chunk_text = ""
            stream = call_llm_stream(
                messages,
                round_tools,
                deep_think=deep_think,
                model=agent.model,
                temperature=float(agent.temperature or 0.5),
                max_tokens=int(agent.max_tokens or 2600),
            )
            async for event_type, data in stream:
                if event_type == "chunk":
                    chunk_text += data
                elif event_type == "done":
                    chunk_text = data
                elif event_type == "tool_calls":
                    tool_calls = data
                elif event_type == "error":
                    raise RuntimeError(data)
            if not tool_calls:
                reply = chunk_text.strip()
                break
            messages.append({
                "role": "assistant",
                "content": None,
                "tool_calls": [
                    {"id": tc.id, "type": "function",
                     "function": {"name": tc.function.name, "arguments": tc.function.arguments}}
                    for tc in tool_calls
                ],
            })
            for tc in tool_calls:
                try:
                    args = json.loads(tc.function.arguments or "{}")
                except json.JSONDecodeError:
                    args = {}
                try:
                    result = await execute_tool(tc.function.name, args, user, conv_id=conv_id)
                except Exception as exc:
                    success = False
                    result = {"error": f"工具 {tc.function.name} 暂时不可用：{exc}"}
                if isinstance(result, dict) and isinstance(result.get("ui_action"), dict) and ui_actions is not None:
                    if all(a.get("id") != result["ui_action"].get("id") for a in ui_actions):
                        ui_actions.append(result["ui_action"])
                messages.append({
                    "role": "tool",
                    "tool_call_id": tc.id,
                    "content": json.dumps(result, ensure_ascii=False, default=str)[:6000],
                })
            reply = ""
        if not reply:
            reply = chunk_text.strip() or "我暂时没有拿到足够信息，请补充一下你的问题。"
    except Exception:
        success = False
        logger.exception("子 Agent 执行失败 code=%s", agent.code)
        raise
    finally:
        db.add(AgentRun(
            conversation_id=conv_id,
            user_id=user.id,
            agent_code=agent.code,
            input_text=message[:1000],
            output_text=(reply or "")[:4000],
            success=success,
            duration_ms=int((time.perf_counter() - started) * 1000),
        ))
        db.commit()
    return reply


async def orchestrate_chat(
    message: str,
    history: list[dict],
    user: User,
    db: Session,
    conv_id: int | None = None,
    deep_think: bool = False,
    answer_mode: str = "normal",
    scene: str | None = None,
    agent_code: str | None = None,
    history_limit: int = 8,
):
    """多 Agent 对话入口：先分派子 Agent，再由主控整合并流式输出。"""
    if user.role != UserRole.STUDENT:
        from app.services.agent_service import chat as single_chat
        async for event in single_chat(
            message, history, user, conv_id=conv_id, deep_think=deep_think, answer_mode=answer_mode
        ):
            yield event
        return

    # 阶段五：明确的「打开 / 帮我填…」接管指令优先走本地规则，不依赖 LLM 可用性
    from app.services.ui_actions import match_local_ui_intent

    local_action, local_reply = match_local_ui_intent(message)
    if local_action:
        yield {"type": "content", "content": local_reply}
        yield {"type": "ui_action", "content": local_action}
        saved_title = _save_assistant_response(conv_id, local_reply, message, user, "", [])
        yield {
            "type": "meta",
            "conversation_id": conv_id,
            "title": saved_title,
            "saved": saved_title is not None,
            "citations": [],
            "agents": ["master"],
        }
        return

    scene_row = _load_scene(db, scene)
    agents = route_agents(db, message, scene=scene, agent_code=agent_code)
    if not agents:
        agents = [agent_registry.get_agent(db, "growth")]

    results: list[tuple[str, str]] = []
    ui_actions: list[dict] = []
    for agent in agents:
        yield {"type": "agent", "content": {"code": agent.code, "name": agent.name}}
        try:
            text = await _run_sub_agent(
                db, agent, message, history, user, conv_id, deep_think, answer_mode,
                scene_title=scene_row.title if scene_row else None,
                scene_prompt=scene_row.prompt if scene_row else None,
                history_limit=history_limit,
                ui_actions=ui_actions,
            )
        except Exception:
            continue
        if text:
            results.append((agent.name, text))

    for action in ui_actions:
        yield {"type": "ui_action", "content": action}

    if not results:
        raise RuntimeError("所有子 Agent 均未返回结果")

    master = agent_registry.get_agent(db, "master")
    master_prompt = build_system_prompt(user)
    if master and master.system_prompt:
        master_prompt += f"\n\n## 主控职责\n{master.system_prompt}"
    sub_text = "\n\n".join(f"### {name}\n{text}" for name, text in results)
    synth_messages = [
        {"role": "system", "content": master_prompt},
        {
            "role": "user",
            "content": (
                f"学生问题：{message}\n\n以下是子 Agent 的结论，请整合成一段连贯、"
                f"可执行的中文回答；不要提及内部 Agent 名称，直接给学生结论：\n\n{sub_text}"
            ),
        },
    ]
    started = time.perf_counter()
    final_text = ""
    try:
        stream = call_llm_stream(
            synth_messages,
            None,
            deep_think=deep_think,
            model=master.model if master else None,
            temperature=float(master.temperature) if master else None,
            max_tokens=int(master.max_tokens) if master else None,
        )
        async for event_type, data in stream:
            if event_type == "chunk":
                final_text += data
                yield {"type": "content", "content": data}
            elif event_type == "done":
                final_text = data
            elif event_type == "error":
                raise RuntimeError(data)
    except Exception:
        logger.exception("主控整合失败，回退子 Agent 结果直出")
        final_text = sub_text
        yield {"type": "content", "content": sub_text}

    # 与单 Agent 一致：保存回复、提取建议、返回 meta
    from app.services.agent_service import _extract_suggestions
    from app.services.crisis_service import (
        detect_crisis_keywords, detect_extreme_keywords, triage_crisis_signal,
    )
    from app.core.database import SessionLocal

    suggestions = _extract_suggestions(final_text)
    if suggestions:
        yield f"\n__SUGGESTIONS__:{json.dumps(suggestions, ensure_ascii=False)}"

    crisis_db = SessionLocal()
    try:
        keywords = detect_crisis_keywords(message, crisis_db)
        extreme = detect_extreme_keywords(message, crisis_db)
        if extreme:
            keywords = list(dict.fromkeys([*keywords, *extreme]))
        if keywords:
            await triage_crisis_signal(crisis_db, user.id, message, final_text, keywords)
    except Exception:
        logger.exception("多 Agent 对话危机检测失败")
    finally:
        crisis_db.close()

    saved_title = _save_assistant_response(conv_id, final_text, message, user, "", [])
    if master:
        db.add(AgentRun(
            conversation_id=conv_id,
            user_id=user.id,
            agent_code="master",
            input_text=message[:1000],
            output_text=final_text[:4000],
            success=True,
            duration_ms=int((time.perf_counter() - started) * 1000),
        ))
        db.commit()
    yield {
        "type": "meta",
        "conversation_id": conv_id,
        "title": saved_title,
        "saved": saved_title is not None,
        "citations": [],
        "agents": [a.code for a in agents],
    }