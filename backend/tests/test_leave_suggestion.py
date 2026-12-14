"""请假审批建议规则：通过 / 复核 / 驳回与风险项。"""
from datetime import date, datetime, timedelta

from app.models.leave import LeaveRequest, LeaveStatus, LeaveType
from app.models.user import UserRole
from app.services.leave_suggestion import build_leave_suggestion


def _leave(student_id: int, *, days: int, reason: str, leave_type: LeaveType,
           status: LeaveStatus = LeaveStatus.PENDING, start_offset: int = 1) -> LeaveRequest:
    start = date.today() + timedelta(days=start_offset)
    return LeaveRequest(
        student_id=student_id,
        start_date=start,
        end_date=start + timedelta(days=days - 1),
        reason=reason,
        leave_type=leave_type,
        status=status,
        created_at=datetime.now(),
    )


def test_sick_short_leave_suggests_approve(db, make_user):
    stu = make_user(role=UserRole.STUDENT)
    row = _leave(
        stu.id,
        days=2,
        reason="因发烧前往医院就诊，医生建议休息两天并已开具诊断证明。",
        leave_type=LeaveType.SICK,
    )
    db.add(row)
    db.commit()
    db.refresh(row)
    try:
        result = build_leave_suggestion(db, row, stu)
        assert result["suggestion"] == "approve"
        assert result["score"] >= 78
        assert result["days"] == 2
        assert any("病假" in r for r in result["reasons"])
    finally:
        db.delete(row)
        db.commit()


def test_long_frequent_leave_suggests_review_or_reject(db, make_user):
    stu = make_user(role=UserRole.STUDENT)
    history = [
        _leave(stu.id, days=1, reason="参加比赛", leave_type=LeaveType.COMPETITION,
               status=LeaveStatus.APPROVED, start_offset=-20),
        _leave(stu.id, days=1, reason="家中有事", leave_type=LeaveType.PERSONAL,
               status=LeaveStatus.APPROVED, start_offset=-15),
        _leave(stu.id, days=1, reason="身体不适", leave_type=LeaveType.SICK,
               status=LeaveStatus.APPROVED, start_offset=-10),
    ]
    current = _leave(
        stu.id,
        days=12,
        reason="有事",
        leave_type=LeaveType.PERSONAL,
        start_offset=5,
    )
    db.add_all(history + [current])
    db.commit()
    db.refresh(current)
    try:
        result = build_leave_suggestion(db, current, stu)
        assert result["suggestion"] in ("review", "reject")
        assert result["score"] < 78
        assert result["recent_count"] >= 3
        assert any("频繁" in r or "次请假" in r for r in result["risks"])
        assert any("超过一周" in r for r in result["risks"])
    finally:
        for row in history + [current]:
            db.delete(row)
        db.commit()