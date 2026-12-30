"""阶段五：主动提醒「一键代办」闭环（感知 → 提醒 → 一键代办 → 回执）。

学生端今天页的 AI 提醒来自规则评估（Java /api/agent/proactive 与 Python proactive_engine 同口径），
本模块补上最后一段：学生点击「一键代办」时，按 rule_code 执行一件真实的小事
（创建今日补救任务 / 打开对应页面或弹窗），并写入 proactive_actions 回执，
让「提醒 → 响应 → 关闭」可追踪。

路由前缀 `/api/agent-actions` 不在 Java 分流白名单内，由 Python 承接。
"""
from __future__ import annotations

import logging
import re
from datetime import date, datetime, timezone

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user
from app.models.plan import PlanStatus, PlanTask, StudyPlan, TaskPriority, TaskStatus
from app.models.proactive import ProactiveAction as ProactiveActionRow, ProactiveActionStatus
from app.models.user import User, UserRole
from app.services.ui_actions import normalize_ui_action

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/api/agent-actions", tags=["智能体代办"])

# rule_code → 默认按钮文案（前端也可直接用后端返回的 cta_label）
_CTA_LABELS = {
    "todo_overdue": "帮我排进今天",
    "plan_stall": "排一个启动任务",
    "exam_soon": "安排复习任务",
    "emotion_negative": "写下来放下",
    "application_stalled": "查看投递",
    "growth_record_gap": "去记一条",
    "grade_risk": "让 AI 分析",
    "leave_pending": "查看请假",
    "class_soon": "看课表",
    "milestone_reached": "看成长档案",
    "streak_break": "重新打卡",
}


class ProactiveActRequest(BaseModel):
    rule_code: str
    title: str
    content: str = ""
    trigger: str | None = None
    decision: str = "act"  # act | dismiss


def _find_active_plan(db: Session, user: User) -> StudyPlan | None:
    return (
        db.query(StudyPlan)
        .filter(StudyPlan.student_id == user.id, StudyPlan.status == PlanStatus.ACTIVE)
        .order_by(StudyPlan.id.desc())
        .first()
    )


def _create_today_task(db: Session, user: User, title: str, description: str) -> tuple[PlanTask | None, str]:
    """在最近一个进行中的计划里建一条今日任务；没有计划时返回引导文案。"""
    plan = _find_active_plan(db, user)
    if not plan:
        return None, "你还没有进行中的学习计划，已为你打开学习计划页，先创建一个计划吧"
    task = PlanTask(
        plan_id=plan.id,
        title=title[:200],
        description=(description or "")[:1000] or None,
        due_date=date.today(),
        priority=TaskPriority.HIGH,
        status=TaskStatus.TODO,
    )
    db.add(task)
    db.flush()
    return task, f"已把「{task.title}」排进今天的学习计划，完成后来打个卡吧"


def _ui(action_type: str, target: str, label: str, reason: str = "", payload: dict | None = None) -> dict | None:
    return normalize_ui_action(
        {"type": action_type, "target": target, "label": label, "payload": payload or {}},
        reason=reason,
    )


def _execute(db: Session, user: User, rule_code: str, title: str, content: str) -> tuple[str, dict | None]:
    """按规则执行代办，返回 (回执文案, 可选 ui_action)。"""
    code = rule_code or ""
    today = date.today().isoformat()

    if code in ("todo_overdue", "plan_stall"):
        task_title = "补上逾期任务" if code == "todo_overdue" else "今天先完成一件小事（15 分钟）"
        if code == "todo_overdue":
            match = re.search(r"《(.+?)》", content or "")
            if match:
                task_title = f"补上：{match.group(1)}"[:120]
        task, message = _create_today_task(db, user, task_title, content or title)
        action = _ui("navigate", "/student/plan", "打开「学习计划」", "去学习计划查看今天排好的补救任务")
        return message, action

    if code == "exam_soon":
        match = re.search(r"《(.+?)》", content or "")
        course = match.group(1) if match else "近期考试"
        task, message = _create_today_task(db, user, f"复习《{course}》30 分钟", f"来自临考提醒：{title}")
        action = _ui("navigate", "/student/plan", "打开「学习计划」", "查看刚排好的复习任务")
        return message, action

    if code == "emotion_negative":
        action = _ui(
            "open_dialog", "emotion-shredder", "打开「情绪回收站」",
            "把此刻的感受写下来，粉碎这一下，再把情绪变成一件小事",
        )
        return "已为你打开情绪回收站，写下来会轻松一点", action

    if code == "application_stalled":
        action = _ui(
            "navigate", "/student/growth", "打开「我的投递」",
            "查看停在待投递的岗位，投递后把状态更新一下",
            {"tab": "applications"},
        )
        return "已为你打开投递记录，把待投递的岗位推进一下", action

    if code == "growth_record_gap":
        action = _ui("navigate", "/student/growth", "打开「成长档案」", "记录一条最近的荣誉 / 竞赛 / 实践")
        return "已为你打开成长档案，记下最近的一条收获吧", action

    if code in ("grade_risk", "grade_drop"):
        action = _ui(
            "prefill_form", "ai-chat", "打开「AI 导师」并预填问题",
            "让 AI 结合最近成绩做一次学情分析",
            {"q": "帮我分析一下最近的成绩，给我一些提升建议"},
        )
        return "已为你打开 AI 导师并预填问题，直接发送即可", action

    if code == "leave_pending":
        action = _ui("navigate", "/student/my-requests", "打开「我的申请」", "查看请假审批进度")
        return "已为你打开我的申请，查看请假进度", action

    if code == "class_soon":
        action = _ui("navigate", "/student/schedule", "打开「课表」", "查看今天的课程安排")
        return "已为你打开课表，别迟到啦", action

    if code == "streak_break":
        action = _ui("navigate", "/student/plan", "打开「学习计划」", "挑一个小任务重新打卡，把连击接回来")
        return "已为你打开学习计划，挑一个小任务重新打卡吧", action

    if code == "milestone_reached":
        action = _ui("navigate", "/student/growth", "打开「成长档案」", "看看最近积累的成长记录")
        return "已为你打开成长档案，看看最近的积累", action

    # 兜底：回到今天页
    action = _ui("navigate", "/student/today", "回到「今天」", "在提醒列表里继续处理")
    return f"已记录你的处理（{title or code}），去今天页看看", action


@router.post("/proactive/act")
def act_proactive(
    req: ProactiveActRequest,
    user: User = Depends(get_current_user),
    db: Session = Depends(get_db),
):
    """主动提醒「一键代办 / 忽略」：执行代办并写入回执（proactive_actions）。"""
    if user.role != UserRole.STUDENT:
        raise HTTPException(status_code=403, detail="仅学生可使用主动提醒代办")

    rule_code = (req.rule_code or "").strip()[:50]
    title = (req.title or "").strip()[:200]
    content = (req.content or "").strip()[:2000]
    if not rule_code or not title:
        raise HTTPException(status_code=422, detail="缺少 rule_code 或 title")

    decision = "dismiss" if (req.decision or "").lower() == "dismiss" else "act"

    ui_action: dict | None = None
    if decision == "dismiss":
        message = "已忽略这条提醒，之后需要时可以再来今天页查看"
        status = ProactiveActionStatus.DISMISSED
    else:
        try:
            message, ui_action = _execute(db, user, rule_code, title, content)
        except Exception:
            db.rollback()
            logger.exception("主动提醒代办失败 rule=%s user=%s", rule_code, user.id)
            raise HTTPException(status_code=500, detail="代办执行失败，请稍后再试")
        status = ProactiveActionStatus.ACTED

    # 回执：同一规则同一标题的待处理记录直接复用，避免刷出重复行
    row = (
        db.query(ProactiveActionRow)
        .filter(
            ProactiveActionRow.student_id == user.id,
            ProactiveActionRow.rule_code == rule_code,
            ProactiveActionRow.title == title,
            ProactiveActionRow.status.in_([ProactiveActionStatus.PENDING, ProactiveActionStatus.READ]),
        )
        .order_by(ProactiveActionRow.id.desc())
        .first()
    )
    now = datetime.now(timezone.utc)
    if row is None:
        row = ProactiveActionRow(student_id=user.id, rule_code=rule_code, title=title, content=content or message)
        db.add(row)
    row.status = status
    row.acted_at = now
    if content and not row.content:
        row.content = content
    db.commit()
    db.refresh(row)

    return {
        "success": True,
        "message": message,
        "receipt_id": row.id,
        "status": status.value,
        "ui_action": ui_action,
    }
