"""学年 / 学期 / 教学周的单一口径。

学校没有维护「学期开始日」字段，这里按校历惯例估算，供学生课表、今天页、
AI 主动提醒和教师工作台共用同一套答案：

- 第一学期：9 月 1 日开学，次年 1 月 31 日结束；
- 第二学期：2 月 20 日开学，7 月 31 日结束；
- 1 月 1 日 - 2 月 19 日仍属上一学年第一学期（寒假）；
- 教学周最多 19 周，超出视为假期。

学期值统一为 ``2025-2026-2`` 三段式。
"""
from __future__ import annotations

from datetime import date

MAX_WEEKS = 19
TERM1_START = (9, 1)
TERM2_START = (2, 20)


def current_semester_value(today: date | None = None) -> str:
    """按自然日推当前学期值，如 ``2025-2026-2``。"""
    d = today or date.today()
    if (d.month, d.day) >= TERM1_START:
        start_year, term = d.year, 1
    elif (d.month, d.day) >= TERM2_START:
        start_year, term = d.year - 1, 2
    else:
        start_year, term = d.year - 1, 1
    return f"{start_year}-{start_year + 1}-{term}"


def parse_semester(value: str | None) -> tuple[int, int] | None:
    """解析 ``2025-2026-2`` → ``(2025, 2)``；格式不对返回 None。"""
    if not value:
        return None
    parts = str(value).split("-")
    if len(parts) != 3:
        return None
    try:
        start_year, term = int(parts[0]), int(parts[2])
    except ValueError:
        return None
    if term not in (1, 2):
        return None
    return start_year, term


def semester_start(value: str | None) -> date | None:
    parsed = parse_semester(value)
    if not parsed:
        return None
    start_year, term = parsed
    return date(start_year, 9, 1) if term == 1 else date(start_year + 1, 2, 20)


def semester_date_range(value: str | None) -> tuple[date, date] | None:
    parsed = parse_semester(value)
    if not parsed:
        return None
    start_year, term = parsed
    if term == 1:
        return date(start_year, 9, 1), date(start_year + 1, 1, 31)
    return date(start_year + 1, 2, 20), date(start_year + 1, 7, 31)


def semester_end(value: str | None) -> date | None:
    rng = semester_date_range(value)
    return rng[1] if rng else None


def teaching_week(value: str | None = None, today: date | None = None) -> int | None:
    """返回指定学期的教学周（从 1 起）；学期值不合法返回 None。

    寒暑假会算到第 20 周以后，调用方用 ``MAX_WEEKS`` 判断是否假期。
    """
    d = today or date.today()
    start = semester_start(value or current_semester_value(d))
    if start is None:
        return None
    return max(1, (d - start).days // 7 + 1)


def semester_label(value: str | None) -> str:
    parsed = parse_semester(value)
    if not parsed:
        return value or ""
    start_year, term = parsed
    term_label = "一" if term == 1 else "二"
    return f"{start_year}-{start_year + 1} 第{term_label}学期"
