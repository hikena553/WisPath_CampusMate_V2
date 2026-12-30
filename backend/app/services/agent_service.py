import re
import json
import logging
import time

from sqlalchemy import or_
from sqlalchemy.orm import Session
from openai import APIError

from datetime import datetime, timezone

from app.core.database import SessionLocal
from app.models.user import User, UserRole
from app.models.knowledge import KnowledgeItem
from app.models.conversation import Conversation, ConversationMessage
from app.models.agent_audit import AgentToolCall, MessageCitation
from app.services.llm_service import build_system_prompt, build_answer_mode_note
from app.services.prompts import build_skill_extraction_prompt
from app.services.tools import TOOL_DEFINITIONS, TEACHER_TOOL_DEFINITIONS, execute_tool
from app.services.crisis_service import (
    detect_crisis_keywords,
    detect_extreme_keywords,
    triage_crisis_signal,
)
from app.services.llm_service import _get_client, _get_llm_config
from app.utils.llm_guard import SafetyTagFilter, strip_control_tags

logger = logging.getLogger(__name__)


STUDENT_STRATEGIES = {
    "at_risk": {
        "style": "gentle_care",
        "tone": "温和鼓励",
        "max_questions": 1,
        "greeting_extra": "最近过得怎么样？有什么想聊聊的吗？",
        "rules": ["避免追问学业压力", "多关心情绪状态", "回复控制在100字以内"],
    },
    "high_performer": {
        "style": "challenge_growth",
        "tone": "积极引导",
        "max_questions": 3,
        "greeting_extra": "最近有没有参加什么有意思的比赛或项目？",
        "rules": ["推荐更高阶的挑战", "主动介绍竞赛/论文机会"],
    },
    "disengaged": {
        "style": "re_engage",
        "tone": "轻松友好",
        "max_questions": 1,
        "greeting_extra": "好久不见！最近有什么新鲜事吗？",
        "rules": ["从轻松话题切入", "避免追问近况", "多分享校园趣事"],
    },
    "normal": {
        "style": "standard",
        "tone": "标准",
        "max_questions": 2,
        "greeting_extra": "",
        "rules": [],
    },
}


class _SimpleFunction:
    def __init__(self, name="", arguments=""):
        self.name = name
        self.arguments = arguments


class _SimpleToolCall:
    def __init__(self, id="", function=None):
        self.id = id
        self.function = function or _SimpleFunction()


def select_conversation_strategy(profile) -> tuple[str, dict]:
    if profile is None:
        return "normal", STUDENT_STRATEGIES["normal"]
    if profile.psychological_risk > 60 or profile.overall_risk > 50:
        return "at_risk", STUDENT_STRATEGIES["at_risk"]
    if profile.academic_score > 75 and profile.engagement_score > 60:
        return "high_performer", STUDENT_STRATEGIES["high_performer"]
    if profile.engagement_score < 30:
        return "disengaged", STUDENT_STRATEGIES["disengaged"]
    return "normal", STUDENT_STRATEGIES["normal"]


def build_context_with_citations(
    message: str, user: User, db: Session | None = None
) -> tuple[str, list[dict]]:
    """检索校园知识，同时返回可落库的引用来源（问答 id / 文档 id + 分数）。"""
    close_db = False
    if db is None:
        db = SessionLocal()
        close_db = True
    try:
        from app.models.document import Document
        from app.services.knowledge_service import search_knowledge

        results, _meta = search_knowledge(db, message, limit=5, user=user)
        if not results:
            return "", []

        doc_ids = {r["document_id"] for r in results if r.get("type") == "document" and r.get("document_id")}
        doc_names = {
            d.id: d.filename
            for d in db.query(Document).filter(Document.id.in_(doc_ids)).all()
        } if doc_ids else {}

        context = "相关校园知识：\n"
        citations: list[dict] = []
        seen: set[tuple[str, int | None]] = set()
        for r in results:
            if r["type"] == "qa":
                context += f"[{r['category']}] Q: {r['question']}\nA: {r['answer']}\n\n"
                key = ("qa", r.get("id"))
                if key not in seen:
                    seen.add(key)
                    citations.append({
                        "source_type": "qa",
                        "source_id": r.get("id"),
                        "title": r.get("question") or "校园知识问答",
                        "score": r.get("score"),
                        "url": None,
                    })
            elif r["type"] == "document":
                context += f"[文档参考] {r['content']}\n\n"
                key = ("document", r.get("document_id"))
                if key not in seen:
                    seen.add(key)
                    doc_id = r.get("document_id")
                    citations.append({
                        "source_type": "document",
                        "source_id": doc_id,
                        "title": doc_names.get(doc_id) or f"知识库文档 #{doc_id}",
                        "score": r.get("score"),
                        "url": None,
                    })
            elif r["type"] in ("feed", "study"):
                label = "资讯参考" if r["type"] == "feed" else "学习资源"
                context += f"[{label}] {r.get('title')}：{r.get('content')}\n\n"
                key = (r["type"], r.get("id"))
                if key not in seen:
                    seen.add(key)
                    citations.append({
                        "source_type": r["type"],
                        "source_id": r.get("id"),
                        "title": r.get("title") or ("资讯" if r["type"] == "feed" else "学习资源"),
                        "score": r.get("score"),
                        "url": r.get("url"),
                    })
        return context, citations
    finally:
        if close_db:
            db.close()


def build_context(message: str, user: User, db: Session | None = None) -> str:
    """兼容旧调用：只取上下文文本，不关心引用。"""
    context, _ = build_context_with_citations(message, user, db)
    return context


def _record_tool_call(
    user_id: int,
    conv_id: int | None,
    tool_name: str,
    args: dict,
    result,
    success: bool,
    duration_ms: int,
) -> None:
    """工具调用审计：独立 session，失败不阻断对话。"""
    db = SessionLocal()
    try:
        db.add(AgentToolCall(
            conversation_id=conv_id,
            user_id=user_id,
            tool_name=tool_name,
            args_summary=json.dumps(args, ensure_ascii=False)[:800],
            result_summary=json.dumps(result, ensure_ascii=False)[:800],
            success=success,
            duration_ms=duration_ms,
        ))
        db.commit()
    except Exception:
        db.rollback()
        logger.warning("工具调用审计写入失败 tool=%s", tool_name, exc_info=True)
    finally:
        db.close()


async def call_llm_with_tools(messages: list[dict], tools: list[dict]) -> tuple[str, list | None]:
    config = _get_llm_config()
    kwargs = {
        "model": config['model'],
        "messages": messages,
        "temperature": config['temperature'],
    }
    if tools:
        kwargs["tools"] = tools
        kwargs["tool_choice"] = "auto"
    resp = await _get_client().chat.completions.create(**kwargs)
    msg = resp.choices[0].message
    if msg.tool_calls:
        return "", msg.tool_calls
    # 非流式兜底：整段清洗上游泄漏的审核标注
    return strip_control_tags(msg.content or ""), None


async def call_llm_stream(
    messages: list[dict],
    tools: list[dict] | None = None,
    deep_think: bool = False,
    model: str | None = None,
    temperature: float | None = None,
    max_tokens: int | None = None,
):
    """流式输出LLM响应，返回 ('chunk', 文本) 或 ('reasoning', 思考内容) 或 ('tool_calls', 列表) 或 ('done', 完整文本)。

    model/temperature/max_tokens 可被子 Agent 覆盖；不传则沿用全局配置。
    """
    config = _get_llm_config()
    kwargs = {
        "model": model or config.get('agent_model') or config['model'],
        "messages": messages,
        "stream": True,
    }

    # 深度思考模式使用更大的 max_tokens（思考+正文共享）
    if deep_think:
        kwargs["max_tokens"] = (max_tokens or config.get('max_tokens', 4096)) * 2
        kwargs["extra_body"] = {"thinking": {"type": "enabled"}}
        logger.info("Deep think enabled, model: %s, extra_body: %s", kwargs["model"], kwargs["extra_body"])
    else:
        kwargs["max_tokens"] = max_tokens or config.get('max_tokens', 4096)
        kwargs["temperature"] = temperature if temperature is not None else config['temperature']
        # 未开启深度思考时显式关闭思考，避免推理模型默认返回 reasoning_content
        kwargs["extra_body"] = {"thinking": {"type": "disabled"}}

    if tools:
        kwargs["tools"] = tools
        kwargs["tool_choice"] = "auto"
    try:
        response = await _get_client().chat.completions.create(**kwargs)
    except APIError as e:
        logger.error("LLM API error: %s", e)
        yield ("error", str(e))
        return

    content = ""
    tool_calls_buffer: dict[int, _SimpleToolCall] = {}
    # 上游可能把安全审核标注（<ds_safety>…</ds_safety>Safe）当正文流出，见 llm_guard
    guard = SafetyTagFilter()

    async for chunk in response:
        if not chunk.choices:
            continue
        delta = chunk.choices[0].delta
        if not delta:
            continue

        # 使用 getattr 检测 reasoning_content；仅在用户开启深度思考时才透出思考过程
        reasoning = getattr(delta, 'reasoning_content', None)
        if deep_think and reasoning:
            logger.debug("yield reasoning: %s...", reasoning[:50])
            yield ("reasoning", reasoning)

        if delta.content:
            piece = guard.feed(delta.content)
            if piece:
                content += piece
                yield ("chunk", piece)

        if delta.tool_calls:
            for tc in delta.tool_calls:
                idx = tc.index
                if idx not in tool_calls_buffer:
                    tool_calls_buffer[idx] = _SimpleToolCall(id="", function=_SimpleFunction())
                if tc.id:
                    tool_calls_buffer[idx].id += tc.id
                if tc.function:
                    if tc.function.name:
                        tool_calls_buffer[idx].function.name += tc.function.name
                    if tc.function.arguments:
                        tool_calls_buffer[idx].function.arguments += tc.function.arguments

    tail = guard.flush()
    if tail:
        content += tail
        yield ("chunk", tail)

    if tool_calls_buffer:
        result_calls = []
        for idx in sorted(tool_calls_buffer.keys()):
            result_calls.append(tool_calls_buffer[idx])
        yield ("tool_calls", result_calls)
    else:
        yield ("done", content)


async def generate_reply(prompt: str, user: User):
    """简单流式回复，不涉及会话、工具或保存。"""
    config = _get_llm_config()
    msgs = [
        {"role": "system", "content": build_system_prompt(user)},
        {"role": "user", "content": prompt},
    ]
    try:
        response = await _get_client().chat.completions.create(
            model=config['model'], messages=msgs,
            temperature=0.5, max_tokens=2048, stream=True,
        )
        guard = SafetyTagFilter()
        async for chunk in response:
            if chunk.choices and chunk.choices[0].delta.content:
                piece = guard.feed(chunk.choices[0].delta.content)
                if piece:
                    yield piece
        tail = guard.flush()
        if tail:
            yield tail
    except Exception:
        logger.exception("生成回复失败")
        yield "抱歉，分析暂时不可用，请稍后再试。"


async def _build_file_context(file_url: str, message: str) -> str:
    """把上传文件转成模型可理解的上下文。

    - 图片：先用视觉模型识别。证书类文档 → 走成长档案证明材料流程；
      普通物品 → 注入结构化物品信息，供失物招领检索与登记使用。
    - 识别失败或非图片文件：降级为文字说明，绝不编造识别内容。
    """
    from app.utils.image_utils import is_image_file
    from app.services.llm_service import recognize_image

    if not is_image_file(file_url):
        return f"[用户上传了证明材料: {file_url}]\n{message}"

    try:
        info = await recognize_image(file_url, message)
    except Exception:
        logger.exception("图片识别异常")
        info = {"success": False, "reason": "识别服务异常"}

    if not info.get("success"):
        return (
            f"[图片识别失败: {info.get('reason') or '未知原因'}]\n"
            f"[用户上传了图片: {file_url}]\n{message}"
        )

    if info.get("is_document"):
        doc_parts = []
        for label, key in (("类型", "document_type"), ("标题", "document_title"), ("内容摘要", "description")):
            val = str(info.get(key) or "").strip()
            if val:
                doc_parts.append(f"{label}: {val}")
        extra = ("\n" + "\n".join(doc_parts)) if doc_parts else ""
        return f"[用户上传了证明材料: {file_url}]\n[材料识别结果]{extra}\n{message}"

    parts = []
    for label, key in (("类别", "category"), ("名称", "name"), ("颜色", "color"),
                       ("品牌", "brand"), ("特征", "features"), ("描述", "description")):
        val = str(info.get(key) or "").strip()
        if val:
            parts.append(f"{label}: {val}")
    if not parts:
        return (
            f"[图片识别失败: 未识别出有效物品信息]\n"
            f"[用户上传了图片: {file_url}]\n{message}"
        )

    keyword = str(info.get("name") or info.get("category") or "").strip()
    return (
        f"[物品识别结果]\n" + "\n".join(parts) +
        f"\n[建议检索关键词: {keyword or '见上'}]"
        f"\n[物品图片地址: {file_url}]\n{message}"
    )


async def chat(message: str, history: list[dict], user: User, conv_id: int | None = None, file_url: str | None = None, deep_think: bool = False, answer_mode: str = "normal", history_limit: int = 10):
    # 阶段五：明确的「打开 / 帮我填…」接管指令走本地规则，不依赖 LLM 可用性
    if user.role == UserRole.STUDENT and not file_url:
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
            }
            return

    system_prompt = build_system_prompt(user)

    from app.services.student_profile_engine import get_latest_profile
    from app.services.conversation_memory import get_relevant_memories
    strategy_db = SessionLocal()
    try:
        profile = get_latest_profile(strategy_db, user.id)
        strategy_name, strategy = select_conversation_strategy(profile)
        strategy_notes = ""
        if strategy["rules"]:
            strategy_notes = "\n".join(f"- {r}" for r in strategy["rules"])
            strategy_notes = f"\n\n## 本次对话策略\n{strategy_notes}"
        memory_context = get_relevant_memories(strategy_db, user.id, message)
    finally:
        strategy_db.close()

    context, citations = build_context_with_citations(message, user)
    system_content = system_prompt
    if context:
        system_content += "\n\n参考以下校园知识回答：\n" + context
    if strategy_notes:
        system_content += strategy_notes
    if memory_context:
        system_content += f"\n\n关于该生的历史记忆：{memory_context}"
    # 本质回答模式：置于最后，优先级高于基础提示词中的字数与风格约束
    answer_mode_note = build_answer_mode_note(answer_mode)
    if answer_mode_note:
        system_content += "\n" + answer_mode_note

    messages = [{"role": "system", "content": system_content}]
    for h in history[-max(2, min(int(history_limit), 100)):]:
        messages.append(h)
    user_content = message
    if file_url:
        from app.utils.image_utils import is_image_file
        if is_image_file(file_url):
            yield {"type": "reasoning", "content": "正在识别图片内容…\n"}
        try:
            user_content = await _build_file_context(file_url, message)
        except Exception:
            logger.exception("构建文件上下文失败")
            user_content = f"[用户上传了文件: {file_url}]\n{message}"
    messages.append({"role": "user", "content": user_content})

    try:
        tools = TOOL_DEFINITIONS if user.role == UserRole.STUDENT else TEACHER_TOOL_DEFINITIONS
        full_reply = ""
        full_thinking = ""
        emitted_ui_actions: set[str] = set()
        # 允许多轮工具调用，支持"先检索失物招领、没有再登记"这类多步流程
        MAX_TOOL_ROUNDS = 3

        for round_idx in range(MAX_TOOL_ROUNDS + 1):
            # 最后一轮不再提供工具，强制模型收敛为自然语言回复
            round_tools = tools if round_idx < MAX_TOOL_ROUNDS else []
            tool_calls_detected = None

            stream = call_llm_stream(messages, round_tools, deep_think=deep_think)
            async for event_type, data in stream:
                if event_type == "reasoning":
                    full_thinking += data
                    yield {"type": "reasoning", "content": data}
                elif event_type == "chunk":
                    full_reply += data
                    yield {"type": "content", "content": data}
                elif event_type == "tool_calls":
                    tool_calls_detected = data
                    break
                elif event_type == "done":
                    full_reply = data
                elif event_type == "error":
                    yield {"type": "content", "content": "抱歉，我暂时无法回答，请稍后再试。"}
                    return

            if not tool_calls_detected:
                break

            # 按 OpenAI 协议：一条 assistant 消息承载本轮全部 tool_calls，再逐个追加 tool 结果
            messages.append({
                "role": "assistant",
                "content": None,
                "tool_calls": [
                    {
                        "id": tc.id,
                        "type": "function",
                        "function": {"name": tc.function.name, "arguments": tc.function.arguments},
                    }
                    for tc in tool_calls_detected
                ],
            })
            for tc in tool_calls_detected:
                fn_name = tc.function.name
                try:
                    fn_args = json.loads(tc.function.arguments)
                except json.JSONDecodeError:
                    fn_args = {}
                # execute_tool 已内置 S5 脱敏（学号移除/摘要截断/列表限条），结果仅进入 LLM 上下文，不落库
                # 单个工具抛异常（模型/表结构漂移等）不应打断整轮对话：作为工具错误回给模型，让它自然收敛
                started = time.perf_counter()
                success = True
                try:
                    result = await execute_tool(fn_name, fn_args, user, conv_id=conv_id)
                except Exception:
                    logger.exception("工具执行失败: %s", fn_name)
                    success = False
                    result = {"error": f"工具 {fn_name} 暂时不可用，请基于已有信息回答，不要编造数据"}
                finally:
                    _record_tool_call(
                        user.id,
                        conv_id,
                        fn_name,
                        fn_args,
                        result,
                        success,
                        int((time.perf_counter() - started) * 1000),
                    )
                # 阶段五：工具返回的 ui_action 以 SSE 事件下发，前端弹确认条由学生决定是否执行
                if isinstance(result, dict) and isinstance(result.get("ui_action"), dict):
                    action = result["ui_action"]
                    action_id = str(action.get("id") or "")
                    if action_id not in emitted_ui_actions:
                        emitted_ui_actions.add(action_id)
                        yield {"type": "ui_action", "content": action}
                messages.append({
                    "role": "tool",
                    "tool_call_id": tc.id,
                    "content": json.dumps(result, ensure_ascii=False)
                })

            # 工具执行细节不面向用户，清空累积文本，等待下一轮生成最终回复
            full_reply = ""

        suggestions = _extract_suggestions(full_reply)
        if suggestions:
            yield f"\n__SUGGESTIONS__:{json.dumps(suggestions, ensure_ascii=False)}"

        crisis_db = SessionLocal()
        try:
            keywords = detect_crisis_keywords(message, crisis_db)
            # 极端行为词（割腕/跳楼/遗书等）不在普通词库里，必须单独检测并并入，
            # 否则“只有硬词、没有普通敏感词”的消息会绕过 triage。
            extreme = detect_extreme_keywords(message, crisis_db)
            if extreme:
                keywords = list(dict.fromkeys([*keywords, *extreme]))
            if keywords:
                # 双轨降噪：硬词直通 / 短时情绪研判分流（预警工作台或情绪台账）
                await triage_crisis_signal(crisis_db, user.id, message, full_reply, keywords)
        except Exception:
            logger.exception("保存危机预警失败")
        finally:
            crisis_db.close()

        await _try_extract_skills(message, user)

        # #16 持久化 AI 回复
        saved_title = _save_assistant_response(conv_id, full_reply, message, user, full_thinking, citations)
        # 回传会话元信息：前端据此同步标题、引用来源，并确认本次回复已落库
        yield {
            "type": "meta",
            "conversation_id": conv_id,
            "title": saved_title,
            "saved": saved_title is not None,
            "citations": citations,
        }

    except Exception:
        logger.exception("AI对话处理异常")
        error_msg = "抱歉，我暂时无法回答，请稍后再试。你也可以联系辅导员获取帮助。"
        yield error_msg
        # 明确告知前端「本轮没有落库」：否则前端会把这条错误文案当正常回复补写进历史
        yield {"type": "meta", "conversation_id": conv_id, "title": None, "saved": False}
        return


def _extract_suggestions(text: str) -> list[dict]:
    suggestions = []
    pattern = r'\[(.+?)\]\((.+?)\)'
    for match in re.finditer(pattern, text):
        suggestions.append({"text": match.group(1), "link": match.group(2)})
    return suggestions


async def _try_extract_skills(user_message: str, user: User):
    if user.role != UserRole.STUDENT:
        return
    skill_keywords = ["学", "考", "参加", "研究", "练习", "做", "开发", "写"]
    if not any(kw in user_message for kw in skill_keywords):
        return
    try:
        prompt = build_skill_extraction_prompt(user_message)

        config = _get_llm_config()
        resp = await _get_client().chat.completions.create(
            model=config['model'],
            messages=[{"role": "user", "content": prompt}],
            temperature=0.3,
            response_format={"type": "json_object"},
        )
        content = resp.choices[0].message.content
        extracted = json.loads(content)

        db = SessionLocal()
        try:
            current_user = db.query(User).filter(User.id == user.id).first()
            if not current_user:
                return
            current = current_user.skills_json or {"skills": [], "interests": []}
            changed = False
            for s in extracted.get("skills", []):
                if not any(existing["name"] == s["name"] for existing in current["skills"]):
                    current["skills"].append(s)
                    changed = True
            for i in extracted.get("interests", []):
                if i not in current["interests"]:
                    current["interests"].append(i)
                    changed = True
            if changed:
                current_user.skills_json = current
                db.commit()
        finally:
            db.close()
    except Exception:
        logger.debug("技能提取失败", exc_info=True)


async def _safe_summarize(db, conv_id: int):
    """安全地在后台执行对话摘要，确保 session 正确关闭"""
    try:
        from app.services.conversation_memory import summarize_conversation
        await summarize_conversation(db, conv_id)
    except Exception:
        logger.exception("后台对话摘要失败")
    finally:
        db.close()


def _save_assistant_response(
    conv_id: int | None,
    reply: str,
    user_message: str,
    user: User,
    thinking: str = "",
    citations: list[dict] | None = None,
) -> str | None:
    """保存 AI 回复；返回保存后的会话标题（失败或未关联会话时返回 None）。

    返回值用于在 SSE 末尾回传 meta 事件，前端据此即时刷新会话标题，
    无需整表重拉；同时它也是「本次回复已落库」的凭据。
    """
    if not conv_id:
        return None
    db = SessionLocal()
    try:
        conv = db.query(Conversation).filter(Conversation.id == conv_id).first()
        if not conv:
            return None
        msg = ConversationMessage(
            conversation_id=conv_id,
            role="assistant",
            content=reply,
            thinking_content=thinking if thinking else None,
        )
        db.add(msg)
        db.flush()
        # 引用来源随助手消息一起落库；前端可回看“这条回答依据哪些知识”
        for c in citations or []:
            db.add(MessageCitation(
                message_id=msg.id,
                source_type=c.get("source_type") or "document",
                source_id=c.get("source_id"),
                title=(c.get("title") or "")[:300],
                score=c.get("score"),
                url=c.get("url"),
            ))
        if conv.title == "新对话" and user_message:
            clean = user_message.replace("\n", " ").replace("\r", "").strip()
            title = clean[:20] + ("…" if len(clean) > 20 else "")
            conv.title = title
        conv.updated_at = datetime.now(timezone.utc)
        db.commit()
        title = conv.title

        msg_count = db.query(ConversationMessage).filter(
            ConversationMessage.conversation_id == conv_id
        ).count()
        if msg_count > 0 and msg_count % 20 == 0:
            from app.services.conversation_memory import summarize_conversation
            import asyncio
            try:
                asyncio.get_running_loop()
                # 用新 session 避免 use-after-close
                summary_db = SessionLocal()
                asyncio.ensure_future(_safe_summarize(summary_db, conv_id))
            except RuntimeError:
                pass
        return title
    except Exception:
        logger.exception("保存助手回复失败")
        return None
    finally:
        db.close()
