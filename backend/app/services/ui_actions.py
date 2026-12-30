"""智能体「接管 UI」指令：结构校验 + 无 LLM 时的本地意图兜底。

SSE 事件协议（Python /api/agent/chat → 前端 ChatPanel）：
    event: ui_action
    data: {"type": "navigate" | "open_dialog" | "prefill_form",
           "target": "...", "label": "...", "reason": "...", "payload": {...}}

约定：
- 智能体只负责「提议」，前端收到后必须弹出确认条，由用户点击「允许」才执行；
- 写操作（提交表单 / 调用写工具）仍走各自的二次确认，不因 ui_action 跳过；
- 所有动作都要经过 :func:`normalize_ui_action` 白名单校验，防止模型编造路由或注入脚本。
"""

from __future__ import annotations

import re
import uuid
from typing import Any

# 允许智能体导航到的学生端路由（精确前缀白名单；query 由 payload 提供）
NAV_TARGETS: dict[str, str] = {
    "/student/today": "今天",
    "/student/ai": "AI 导师",
    "/student/emotion": "情绪树洞",
    "/student/growth": "成长档案",
    "/student/plan": "学习计划",
    "/student/materials": "材料档案",
    "/student/feedback": "意见反馈",
    "/student/profile": "个人中心",
}

# open_dialog / prefill_form 的 target → 展示名（与前端 utils/uiAction.ts 保持一致）
DIALOG_TARGETS: dict[str, str] = {
    "resume-export": "简历导出向导",
    "job-application": "投递助手",
    "emotion-shredder": "情绪回收站",
    "ai-chat": "AI 对话",
}

UI_ACTION_TYPES = ("navigate", "open_dialog", "prefill_form")

# 已知就业平台名（用于从一句话里识别平台）
KNOWN_PLATFORMS = (
    "国家大学生就业服务平台", "BOSS直聘", "前程无忧", "国聘网", "国聘",
    "牛客网", "牛客", "猪八戒", "码市", "程序员客栈",
)

# 只有带明确动作动词的短指令才走本地接管兜底，避免把正常提问（“我的投递有哪些”）提前截胡
_TAKEOVER_VERBS = (
    "打开", "进入", "跳到", "跳转", "切到", "切换到", "点开", "带我去",
    "帮我去", "帮我打开", "帮我进入", "帮我填", "帮我写", "帮我新建", "帮我记一条投递",
    "帮我记录", "帮我记一条", "记录一条", "新建一条",
)


def _clean_payload(raw: Any) -> dict:
    """payload 只保留标量（str/int/float/bool），字符串截断，最多 12 个字段。"""
    if not isinstance(raw, dict):
        return {}
    out: dict[str, Any] = {}
    for key, value in raw.items():
        if not isinstance(key, str) or not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]{0,30}", key):
            continue
        if isinstance(value, str):
            out[key] = value.strip()[:200]
        elif isinstance(value, (int, float, bool)):
            out[key] = value
        elif value is not None:
            out[key] = str(value)[:200]
        if len(out) >= 12:
            break
    return out


def normalize_ui_action(action: Any, reason: str = "") -> dict | None:
    """校验并规整一条 ui_action；非法输入返回 None（调用方按失败处理）。"""
    if not isinstance(action, dict):
        return None
    action_type = str(action.get("type") or "").strip()
    if action_type not in UI_ACTION_TYPES:
        return None
    target = str(action.get("target") or "").strip()
    if not target:
        return None
    payload = _clean_payload(action.get("payload"))

    if action_type == "navigate":
        # 允许 "/student/growth" + payload {tab: "applications"}，也允许把 query 写在 target 里
        path, _, inline_query = target.partition("?")
        path = path.rstrip("/") or "/student/today"
        if path not in NAV_TARGETS:
            return None
        target = path
        if inline_query:
            for pair in inline_query.split("&"):
                if "=" in pair:
                    k, v = pair.split("=", 1)
                    if k and k not in payload:
                        payload[k] = v[:200]
        label = str(action.get("label") or "").strip()[:40] or f"打开「{NAV_TARGETS[path]}」"
    else:
        if target not in DIALOG_TARGETS:
            return None
        label = str(action.get("label") or "").strip()[:40] or f"打开「{DIALOG_TARGETS[target]}」"
        if target == "ai-chat" and action_type == "open_dialog":
            # AI 对话没有独立弹窗，统一按导航到 AI 页处理
            action_type = "navigate"
            target = "/student/ai"
            label = label or "打开「AI 导师」"

    return {
        "id": str(action.get("id") or f"ui-{uuid.uuid4().hex[:10]}"),
        "type": action_type,
        "target": target,
        "label": label,
        "reason": str(reason or action.get("reason") or "").strip()[:200],
        "payload": payload,
    }


def _extract_job_payload(message: str) -> dict:
    """从“帮我填投递：Java 后端开发 @ BOSS直聘”这类指令里抽取岗位与平台。"""
    payload: dict[str, Any] = {}
    text = message.replace("：", ":").strip()
    match = re.search(r"(?:投递|岗位|职位)\s*[:：]?\s*([^，。,;；@#]+)", text)
    if match:
        title = match.group(1).strip().strip("“”\"' ")
        title = re.sub(r"^(?:一下|一条|一个|到|在)\s*", "", title).strip()
        # 去掉“在 BOSS直聘（投递|记录）”之类的尾巴
        title = re.split(r"\s+(?:到|在|@)\s*", title)[0].strip()
        if title and title not in ("助手", "记录", "任务"):
            payload["job_title"] = title[:120]
    for name in KNOWN_PLATFORMS:
        if name in text:
            payload["platform_name"] = name
            break
    return payload


def match_local_ui_intent(message: str) -> tuple[dict | None, str]:
    """无 LLM / 明确 Shortcut 指令时的规则兜底：命中返回 (ui_action, 回复文案)。

    只有在消息里带明确「打开 / 进入 / 帮我填…」动作动词时才命中，
    普通问句（“我的投递有哪些”）不会被截胡。
    """
    msg = (message or "").strip()
    if not msg or len(msg) > 60 or not any(v in msg for v in _TAKEOVER_VERBS):
        return None, ""

    # 1) 投递助手（带岗位则直接预填）
    wants_apply = (
        any(k in msg for k in ("投递助手", "记录投递", "新建投递", "帮我填投递", "帮我写投递", "投递任务"))
        or ("投递" in msg and any(v in msg for v in ("帮我填", "帮我写", "帮我记", "帮我新建", "新建", "记录", "填一条", "填个")))
    )
    if wants_apply:
        payload = _extract_job_payload(msg)
        if payload.get("job_title"):
            action = normalize_ui_action({
                "type": "prefill_form", "target": "job-application", "payload": payload,
            })
            return action, f"好的，我可以帮你打开「投递助手」并把岗位「{payload['job_title']}」预填进去，确认后前往。"
        action = normalize_ui_action({"type": "open_dialog", "target": "job-application"})
        return action, "好的，我可以帮你打开「投递助手」，确认后前往。"

    # 2) 简历导出 / 生成
    if any(k in msg for k in ("导出简历", "生成简历", "简历导出", "简历工坊", "导出我的简历", "简历向导")):
        action = normalize_ui_action({"type": "open_dialog", "target": "resume-export"})
        return action, "好的，我可以帮你打开「简历导出向导」，确认后前往。"

    # 3) 记录心情 / 情绪回收站
    if any(k in msg for k in ("记录心情", "记心情", "写心情", "心情打卡", "记录情绪", "情绪回收站", "情绪粉碎")):
        action = normalize_ui_action({"type": "open_dialog", "target": "emotion-shredder"})
        return action, "好的，我可以帮你打开「情绪回收站」，把此刻的心情写下来再轻轻放下。"

    # 4) 各页面导航
    nav_rules: list[tuple[tuple[str, ...], str, dict, str]] = [
        (("情绪树洞", "情绪节律", "情绪画像"), "/student/emotion", {}, "情绪树洞"),
        (("我的投递", "投递记录", "求职投递", "投递进展"), "/student/growth", {"tab": "applications"}, "我的投递"),
        (("招考公告", "事业编", "国企公告", "央企公告"), "/student/growth", {"tab": "career"}, "招考公告"),
        (("兼职接单", "兼职信息", "兼职外包", "兼职"), "/student/growth", {"tab": "gig"}, "兼职接单"),
        (("就业平台", "求职平台"), "/student/growth", {"tab": "platforms"}, "就业平台"),
        (("我的简历", "简历板块"), "/student/growth", {"tab": "resume"}, "我的简历"),
        (("材料档案", "我的材料"), "/student/materials", {}, "材料档案"),
        (("意见反馈", "我要反馈", "反馈页面"), "/student/feedback", {}, "意见反馈"),
        (("学习计划", "我的计划"), "/student/schedule", {"tab": "plan"}, "学习计划"),
    ]
    for keywords, path, payload, label in nav_rules:
        if any(k in msg for k in keywords):
            if path == "/student/schedule":
                # 计划页走既有 tab 路由；normalize 白名单里用 /student/plan → 映射到 schedule?tab=plan
                action = normalize_ui_action({
                    "type": "navigate", "target": "/student/plan", "label": f"打开「{label}」",
                })
            else:
                action = normalize_ui_action({
                    "type": "navigate", "target": path, "payload": payload, "label": f"打开「{label}」",
                })
            if action:
                return action, f"好的，我可以帮你打开「{label}」，确认后前往。"

    return None, ""
