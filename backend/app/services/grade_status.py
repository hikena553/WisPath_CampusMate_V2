"""学生-课程维度的成绩状态判定。

管理端「班级详情」和学生端「修读进度」必须用同一套口径：
课程有成绩 = 已出分；学期已结束仍无成绩 = 未录入；否则 = 未结束。
成绩按课程名与课程表匹配（历史数据只存了课程名，没有 course_id）。
"""
from __future__ import annotations

from app.models.academic import Course, Grade


def course_row(course: Course | None, grade: Grade | None, ended: bool) -> dict:
    if grade is not None:
        status, status_label = "graded", "已出分"
    elif ended:
        status, status_label = "missing", "未录入"
    else:
        status, status_label = "ongoing", "未结束"
    name = course.name if course else (grade.course_name if grade else "")
    return {
        "course_name": name,
        "credit": grade.credit if grade else (course.credit if course else None),
        "score": grade.score if grade else None,
        "gpa": grade.gpa if grade else None,
        "status": status,
        "status_label": status_label,
        "grade_id": grade.id if grade else None,
    }


def student_course_rows(courses: list[Course], grades: list[Grade], ended: bool) -> list[dict]:
    """课程表 + 成绩合并成一行门课；成绩里多出来的课程保留为“历史成绩”行。"""
    grade_map: dict[str, Grade] = {}
    for grade in grades:
        grade_map[grade.course_name] = grade
    course_names = {course.name for course in courses}
    rows = [course_row(course, grade_map.get(course.name), ended) for course in courses]
    for grade in grades:
        if grade.course_name not in course_names:
            rows.append(course_row(None, grade, ended))
    return rows


def student_summary(rows: list[dict]) -> dict:
    graded = [row for row in rows if row["status"] == "graded"]
    return {
        "graded_count": len(graded),
        "ongoing_count": sum(1 for row in rows if row["status"] == "ongoing"),
        "missing_count": sum(1 for row in rows if row["status"] == "missing"),
        "average_score": (
            round(sum(float(row["score"]) for row in graded) / len(graded), 2)
            if graded
            else None
        ),
    }
