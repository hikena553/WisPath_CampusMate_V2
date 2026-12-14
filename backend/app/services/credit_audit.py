"""培养方案与学分审计：只读成绩，按规范化课程名匹配方案条目。

口径：
- 只有及格（score >= 60）才计学分；
- 同一课程多次修读只计一次，取最高分；
- 方案内条目决定方案完成度；计划外课程单列，不计入方案完成度；
- 额外返回学分加权 GPA，不改变现有成绩页的简单平均口径。
"""
from __future__ import annotations

import re
from typing import Any

from sqlalchemy.orm import Session

from app.models.academic import ClassGroup, Grade
from app.models.curriculum import CurriculumPlan, CurriculumPlanItem
from app.models.user import User, UserRole

COURSE_TYPE_LABELS = {
    "required": "必修",
    "elective": "选修",
    "practice": "实践",
    "general": "通识",
    "other": "其他",
}
STATUS_LABELS = {
    "completed": "已完成",
    "failed": "未通过",
    "not_started": "未修读",
}


def normalize_course_name(name: str | None) -> str:
    text = (name or "").strip().lower()
    text = text.replace("（", "(").replace("）", ")").replace("　", "")
    text = re.sub(r"\s+", "", text)
    return text


def resolve_student_plan(db: Session, student: User) -> CurriculumPlan | None:
    major_id = student.major_id
    enroll_year: int | None = None
    if student.class_group_id:
        cg = db.get(ClassGroup, student.class_group_id)
        if cg:
            major_id = major_id or cg.major_id
            enroll_year = cg.grade
    if student.grade:
        match = re.search(r"(\d{4})", str(student.grade))
        if match:
            enroll_year = int(match.group(1))
    if not major_id:
        return None

    query = db.query(CurriculumPlan).filter(
        CurriculumPlan.major_id == major_id,
        CurriculumPlan.status == "published",
    )
    if enroll_year:
        plan = (
            query.filter(CurriculumPlan.enroll_year == enroll_year)
            .order_by(CurriculumPlan.published_at.desc(), CurriculumPlan.id.desc())
            .first()
        )
        if plan:
            return plan
    return query.order_by(CurriculumPlan.published_at.desc(), CurriculumPlan.id.desc()).first()


def _best_grades(grades: list[Grade]) -> dict[str, Grade]:
    best: dict[str, Grade] = {}
    for grade in grades:
        key = normalize_course_name(grade.course_name)
        if not key:
            continue
        current = best.get(key)
        if current is None or (grade.score or 0) > (current.score or 0):
            best[key] = grade
    return best


def _weighted_gpa(grades: list[Grade]) -> float | None:
    pairs = [(g.gpa, g.credit) for g in grades if g.gpa is not None and (g.credit or 0) > 0]
    if not pairs:
        return None
    total_credit = sum(credit for _, credit in pairs)
    if total_credit <= 0:
        return None
    return round(sum(gpa * credit for gpa, credit in pairs) / total_credit, 2)


def _group_progress(items: list[CurriculumPlanItem], completed_keys: set[str], field: str) -> list[dict]:
    groups: dict[str, dict[str, Any]] = {}
    for item in items:
        label = getattr(item, field) or ("其他" if field == "requirement_group" else "other")
        bucket = groups.setdefault(
            label,
            {"key": label, "label": label, "required_credits": 0.0, "earned_credits": 0.0, "item_count": 0, "completed_count": 0},
        )
        bucket["required_credits"] += item.credit or 0
        bucket["item_count"] += 1
        if normalize_course_name(item.course_name) in completed_keys:
            bucket["earned_credits"] += item.credit or 0
            bucket["completed_count"] += 1
    for bucket in groups.values():
        bucket["required_credits"] = round(bucket["required_credits"], 2)
        bucket["earned_credits"] = round(bucket["earned_credits"], 2)
        bucket["completion_rate"] = (
            round(bucket["earned_credits"] / bucket["required_credits"] * 100, 1)
            if bucket["required_credits"]
            else 0
        )
    if field == "course_type":
        for bucket in groups.values():
            bucket["label"] = COURSE_TYPE_LABELS.get(bucket["key"], bucket["key"])
    return sorted(groups.values(), key=lambda row: (-row["required_credits"], row["label"]))


def build_audit(db: Session, student: User) -> dict:
    plan = resolve_student_plan(db, student)
    if not plan:
        return {
            "plan": None,
            "items": [],
            "missing_items": [],
            "extra_courses": [],
            "summary": {
                "earned_credits": 0,
                "required_credits": 0,
                "missing_credits": 0,
                "completion_rate": 0,
                "weighted_gpa": None,
                "completed_count": 0,
                "total_count": 0,
            },
            "by_type": [],
            "by_group": [],
        }

    items = list(plan.items)
    grades = db.query(Grade).filter(Grade.student_id == student.id).all()
    best = _best_grades(grades)
    completed_keys = {
        key for key, grade in best.items() if (grade.score or 0) >= 60
    }
    plan_keys = {normalize_course_name(item.course_name) for item in items}

    rows: list[dict] = []
    earned_credits = 0.0
    for item in items:
        key = normalize_course_name(item.course_name)
        grade = best.get(key)
        passed = key in completed_keys
        if passed:
            earned_credits += item.credit or 0
        status = "completed" if passed else ("failed" if grade else "not_started")
        rows.append(
            {
                "id": item.id,
                "course_code": item.course_code,
                "course_name": item.course_name,
                "course_type": item.course_type,
                "course_type_label": COURSE_TYPE_LABELS.get(item.course_type, item.course_type),
                "requirement_group": item.requirement_group,
                "credit": item.credit,
                "suggested_term": item.suggested_term,
                "is_practice": item.is_practice,
                "note": item.note,
                "status": status,
                "status_label": STATUS_LABELS[status],
                "score": grade.score if grade else None,
                "gpa": grade.gpa if grade else None,
                "grade_semester": grade.semester if grade else None,
            }
        )

    extra = [
        {
            "course_name": grade.course_name,
            "score": grade.score,
            "credit": grade.credit,
            "gpa": grade.gpa,
            "semester": grade.semester,
        }
        for key, grade in best.items()
        if key not in plan_keys
    ]
    extra_credits = sum(
        grade.credit or 0 for key, grade in best.items() if key not in plan_keys and (grade.score or 0) >= 60
    )

    required_credits = plan.total_credits or sum(item.credit or 0 for item in items)
    earned_credits = round(earned_credits, 2)
    missing_credits = max(0.0, round(required_credits - earned_credits, 2))
    return {
        "plan": {
            "id": plan.id,
            "major_id": plan.major_id,
            "enroll_year": plan.enroll_year,
            "name": plan.name,
            "version": plan.version,
            "total_credits": plan.total_credits,
            "required_credits": plan.required_credits,
            "elective_credits": plan.elective_credits,
            "practice_credits": plan.practice_credits,
            "status": plan.status,
            "published_at": plan.published_at.isoformat() if plan.published_at else None,
        },
        "items": rows,
        "missing_items": [row for row in rows if row["status"] != "completed"],
        "extra_courses": extra,
        "summary": {
            "earned_credits": earned_credits,
            "required_credits": round(float(required_credits), 2),
            "missing_credits": missing_credits,
            "completion_rate": (
                round(earned_credits / required_credits * 100, 1) if required_credits else 0
            ),
            "extra_credits": round(extra_credits, 2),
            "weighted_gpa": _weighted_gpa(list(best.values())),
            "completed_count": sum(1 for row in rows if row["status"] == "completed"),
            "total_count": len(rows),
        },
        "by_type": _group_progress(items, completed_keys, "course_type"),
        "by_group": _group_progress(items, completed_keys, "requirement_group"),
    }


def audit_students(db: Session, plan: CurriculumPlan) -> list[dict]:
    students = (
        db.query(User)
        .join(ClassGroup, ClassGroup.id == User.class_group_id)
        .filter(
            User.role == UserRole.STUDENT,
            ClassGroup.major_id == plan.major_id,
            ClassGroup.grade == plan.enroll_year,
        )
        .order_by(User.username)
        .all()
    )
    # 兼容 users.major_id 已填但 class_group 缺失的学生
    extra_students = (
        db.query(User)
        .filter(
            User.role == UserRole.STUDENT,
            User.major_id == plan.major_id,
            User.grade.like(f"%{plan.enroll_year}%"),
            User.class_group_id.is_(None),
        )
        .all()
    )
    seen = {student.id for student in students}
    students.extend(student for student in extra_students if student.id not in seen)

    rows = []
    for student in students:
        audit = build_audit(db, student)
        if not audit["plan"] or audit["plan"]["id"] != plan.id:
            continue
        rows.append(
            {
                "student_id": student.id,
                "name": student.name,
                "username": student.username,
                "class_name": student.class_name,
                **audit["summary"],
                "missing_count": len(audit["missing_items"]),
            }
        )
    return rows
