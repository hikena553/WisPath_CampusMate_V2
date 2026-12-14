"""学习计划打卡连击：唯一口径。

这里集中解决三个问题，页面与智能体工具都必须从这里取数，避免口径分裂：
1. 日期口径：统一按 Asia/Shanghai 本地日计算，服务器在 UTC 时晚上打卡不会被算到第二天；
2. 连击宽限：今天还没打卡时从昨天起算，避免早上刚打开就显示断签；
3. 一日多次打卡只算一天（以日期集合去重）。
"""
from datetime import date, datetime, timedelta, timezone

from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app.models.plan import DailyPresence, PlanCheckin
from app.models.study_session import StudySession
from app.models.user import User, UserRole

try:
    from zoneinfo import ZoneInfo

    _LOCAL_TZ = ZoneInfo("Asia/Shanghai")
except Exception:  # pragma: no cover - 无 tzdata 的环境退化为固定 UTC+8
    _LOCAL_TZ = timezone(timedelta(hours=8), "Asia/Shanghai")


def local_today() -> date:
    """当前本地日期（Asia/Shanghai），打卡写入与查询统一用它。"""
    return datetime.now(_LOCAL_TZ).date()


def checkin_days(db: Session, student_id: int) -> set[date]:
    """该学生所有打卡日期（已去重，一天多条记录只留一天）。"""
    rows = db.query(PlanCheckin.check_date).filter(PlanCheckin.student_id == student_id).all()
    return {r[0] for r in rows if r[0]}


def presence_days(db: Session, student_id: int) -> set[date]:
    """该学生所有「上线出勤」日期。"""
    rows = db.query(DailyPresence.check_date).filter(DailyPresence.student_id == student_id).all()
    return {r[0] for r in rows if r[0]}


def focus_days(db: Session, student_id: int) -> set[date]:
    """有有效专注的日期：至少 5 分钟，避免误触 1 分钟点亮连击。"""
    rows = (
        db.query(StudySession.study_date)
        .filter(
            StudySession.student_id == student_id,
            StudySession.mode == "focus",
            StudySession.actual_minutes >= 5,
        )
        .distinct()
        .all()
    )
    return {r[0] for r in rows if r[0]}


def activity_days(db: Session, student_id: int) -> set[date]:
    """连续学习口径：任务打卡 ∪ 每日出勤 ∪ 有效专注。"""
    return checkin_days(db, student_id) | presence_days(db, student_id) | focus_days(db, student_id)


def ensure_daily_presence(db: Session, user: User, day: date | None = None) -> bool:
    """每天第一次上线记一条出勤打卡（幂等，返回是否新写入）。

    独立于 PlanCheckin：0 分钟、不关联计划，删计划不会清掉出勤历史。
    并发场景由 (student_id, check_date) 唯一约束兜底，冲突即视为已打卡。
    """
    role = getattr(user, "role", None)
    if role != UserRole.STUDENT and getattr(role, "value", None) != "student":
        return False
    day = day or local_today()
    exists = (
        db.query(DailyPresence.id)
        .filter(DailyPresence.student_id == user.id, DailyPresence.check_date == day)
        .first()
    )
    if exists:
        return False
    db.add(DailyPresence(student_id=user.id, check_date=day, source="login"))
    try:
        db.commit()
    except IntegrityError:
        # 并发请求同时插入：唯一约束挡住后按已打卡处理
        db.rollback()
        return False
    return True


def compute_streak(db: Session, student_id: int, today: date | None = None) -> dict:
    """计算当前连击 / 历史最长连击 / 今日是否打卡 / 全部打卡日期。"""
    today = today or local_today()
    days = activity_days(db, student_id)

    # 当前连续：今天未打卡则从昨天起算（1 天宽限），昨天也没打才算断签
    current = 0
    cursor = today if today in days else today - timedelta(days=1)
    while cursor in days:
        current += 1
        cursor -= timedelta(days=1)

    # 历史最长：日期排序后，相邻差 1 天即延续
    longest = 0
    run = 0
    prev: date | None = None
    for d in sorted(days):
        run = run + 1 if prev is not None and (d - prev).days == 1 else 1
        longest = max(longest, run)
        prev = d

    return {
        "current": current,
        "longest": longest,
        "today_checked": today in days,
        "days": sorted(days),
    }
