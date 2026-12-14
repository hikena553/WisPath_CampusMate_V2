"""请假审批建议：不依赖外部 LLM 的本地规则引擎。

输出仅作审批参考，最终由管理员确认。评分维度：
- 请假类型（病假/竞赛/事假/其他）
- 请假时长
- 事由描述完整度
- 近 30 天请假频次
- 与已有请假的时间重叠
- 近 90 天被驳回次数
"""
from __future__ import annotations

from datetime import datetime, timedelta

from sqlalchemy import func
from sqlalchemy.orm import Session

from app.models.leave import LeaveRequest, LeaveStatus
from app.models.user import User
from app.utils.enum_helpers import safe_enum_val

TYPE_LABELS = {
    "competition": "竞赛",
    "sick": "病假",
    "personal": "事假",
    "other": "其他",
}


def build_leave_suggestion(
    db: Session,
    leave: LeaveRequest,
    student: User | None = None,
) -> dict:
    start = leave.start_date
    end = leave.end_date
    days = max((end - start).days + 1, 1)
    leave_type = safe_enum_val(leave.leave_type) or "other"
    type_label = TYPE_LABELS.get(leave_type, "其他")
    reason = (leave.reason or "").strip()
    reason_len = len(reason)

    now = datetime.now()
    recent_count = int(
        db.query(func.count(LeaveRequest.id))
        .filter(
            LeaveRequest.student_id == leave.student_id,
            LeaveRequest.id != leave.id,
            LeaveRequest.created_at >= now - timedelta(days=30),
            LeaveRequest.status != LeaveStatus.REJECTED,
        )
        .scalar()
        or 0
    )
    prior_rejected = int(
        db.query(func.count(LeaveRequest.id))
        .filter(
            LeaveRequest.student_id == leave.student_id,
            LeaveRequest.id != leave.id,
            LeaveRequest.created_at >= now - timedelta(days=90),
            LeaveRequest.status == LeaveStatus.REJECTED,
        )
        .scalar()
        or 0
    )
    overlap_count = int(
        db.query(func.count(LeaveRequest.id))
        .filter(
            LeaveRequest.student_id == leave.student_id,
            LeaveRequest.id != leave.id,
            LeaveRequest.status.in_([LeaveStatus.PENDING, LeaveStatus.APPROVED]),
            LeaveRequest.start_date <= end,
            LeaveRequest.end_date >= start,
        )
        .scalar()
        or 0
    )

    score = 68
    positives: list[str] = []
    risks: list[str] = []

    def add(delta: int, text: str, risk: bool = False) -> None:
        nonlocal score
        score += delta
        (risks if risk else positives).append(text)

    if leave_type == "sick":
        add(8, "病假属于常规请假事由")
    elif leave_type == "competition":
        add(6, "竞赛类请假事由明确")
    elif leave_type == "other":
        add(-4, "请假类型为其他，需要核实具体事由", risk=True)

    if days <= 3:
        add(8, f"请假时长较短（{days} 天）")
    elif days > 7:
        add(-20, f"请假 {days} 天，超过一周", risk=True)

    if reason_len >= 20:
        add(8, "请假事由描述完整")
    elif reason_len >= 10:
        add(4, "请假事由描述较完整")
    elif reason_len >= 6:
        add(2, "请假事由已填写")
    else:
        add(-10, "请假事由过于简单", risk=True)

    if recent_count >= 3:
        add(-15, f"近 30 天已有 {recent_count + 1} 次请假", risk=True)
    elif recent_count == 2:
        add(-6, "近 30 天已有 2 次请假", risk=True)
    elif recent_count == 0:
        add(4, "近 30 天无频繁请假")

    if overlap_count:
        add(-12, "与已有请假时间重叠", risk=True)
    if prior_rejected >= 2:
        add(-8, f"近 90 天有 {prior_rejected} 次请假被驳回", risk=True)
    elif prior_rejected == 1:
        add(-3, "近 90 天有 1 次请假被驳回", risk=True)

    # 事由关键词辅助判断
    if leave_type == "sick" and any(k in reason for k in ("医院", "就诊", "发烧", "住院", "门诊")):
        add(4, "事由包含就医相关信息")
    if leave_type == "competition" and any(k in reason for k in ("比赛", "竞赛", "决赛", "省赛", "国赛")):
        add(4, "事由包含明确赛事信息")

    # 类型与事由不匹配时提示人工复核（例如病假却写“外出实习面试”）
    if leave_type == "sick" and any(k in reason for k in ("面试", "实习", "婚礼", "旅游", "聚会")):
        add(-8, "请假类型为病假，但事由更像个人事务", risk=True)
    if leave_type == "competition" and any(k in reason for k in ("面试", "实习", "婚礼", "旅游", "聚会")):
        add(-6, "请假类型为竞赛，但事由未体现赛事信息", risk=True)

    score = max(0, min(100, score))
    type_mismatch = any("类型" in r or "未体现" in r for r in risks)
    if score >= 80 and not type_mismatch:
        suggestion = "approve"
        summary = f"建议通过：{type_label} {days} 天，{positives[0] if positives else '材料完整'}。"
        suggested_reject_reason = None
    elif score >= 50:
        suggestion = "review"
        summary = f"建议人工复核：{risks[0] if risks else '现有信息不足以自动判断'}。"
        suggested_reject_reason = None
    else:
        suggestion = "reject"
        summary = f"建议驳回：{'；'.join(risks[:2]) or '风险项较多'}。"
        suggested_reject_reason = (
            "；".join(risks[:2]) + "，请补充相关证明材料后重新提交。"
            if risks
            else "请假事由与时长风险较高，请补充相关证明材料后重新提交。"
        )

    return {
        "suggestion": suggestion,
        "score": score,
        "confidence": score,
        "days": days,
        "leave_type": leave_type,
        "leave_type_label": type_label,
        "reason_length": reason_len,
        "recent_count": recent_count,
        "prior_rejected": prior_rejected,
        "overlap_count": overlap_count,
        "reasons": positives,
        "risks": risks,
        "summary": summary,
        "suggested_reject_reason": suggested_reject_reason,
        "student_name": student.name if student else "",
        "student_class": getattr(student, "class_name", None) if student else None,
    }