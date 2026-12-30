"""「接管 UI」工具 handlers：智能体通过工具调用提议界面动作（navigate / open_dialog / prefill_form）。

工具只负责把动作放进返回值（`ui_action` 字段），由 agent_service / agent_orchestrator
在 SSE 中下发 `event: ui_action`，前端弹出确认条，用户点「允许」后才真正跳转 / 打开弹窗。
"""

from __future__ import annotations

from sqlalchemy.orm import Session

from app.models.user import User
from app.services.ui_actions import DIALOG_TARGETS, NAV_TARGETS, normalize_ui_action


def _ui_navigate(db: Session, args: dict, user: User) -> dict:
    action = normalize_ui_action({"type": "navigate", "target": args.get("target"), "payload": args.get("payload")},
                                 reason=args.get("reason") or "")
    if not action:
        allowed = "、".join(f"{k}({v})" for k, v in NAV_TARGETS.items())
        return {"success": False, "message": f"不支持跳转到该页面，可选：{allowed}。"}
    return {
        "success": True,
        "ui_action": action,
        "message": f"已提议{action['label']}，等待学生在确认条中点击允许。",
    }


def _ui_open_dialog(db: Session, args: dict, user: User) -> dict:
    action = normalize_ui_action({"type": "open_dialog", "target": args.get("target"),
                                  "payload": args.get("payload"), "label": args.get("label")},
                                 reason=args.get("reason") or "")
    if not action:
        allowed = "、".join(f"{k}({v})" for k, v in DIALOG_TARGETS.items() if k != "ai-chat")
        return {"success": False, "message": f"不支持打开该弹窗，可选：{allowed}。"}
    return {
        "success": True,
        "ui_action": action,
        "message": f"已提议{action['label']}，等待学生在确认条中点击允许。",
    }


def _ui_prefill_form(db: Session, args: dict, user: User) -> dict:
    target = args.get("target")
    action = normalize_ui_action({"type": "prefill_form", "target": target,
                                  "payload": args.get("payload"), "label": args.get("label")},
                                 reason=args.get("reason") or "")
    if not action:
        return {
            "success": False,
            "message": "不支持向该表单预填，可选：job-application（投递助手）或 ai-chat（AI 对话框）。",
        }
    return {
        "success": True,
        "ui_action": action,
        "message": f"已提议{action['label']}并预填表单，等待学生确认（提交前仍由学生核对）。",
    }
