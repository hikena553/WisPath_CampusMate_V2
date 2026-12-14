"""成绩与考试管理：Excel/CSV 导入 + 手动维护。

成绩闭环的关键缺口：此前 Grade/Exam 只有 seed 数据和只读接口，
管理员无法把教务成绩/考试安排导入系统。这里提供最小可用的导入与 CRUD，
供管理端「成绩与考试」页使用；学生/教师仍走 /api/academic 只读接口。
"""
from __future__ import annotations

import csv
import io
from collections import defaultdict
from datetime import date, datetime, time
from typing import Any

from fastapi import APIRouter, Depends, File, HTTPException, Query, UploadFile
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import require_role
from app.models.academic import ClassGroup, College, Course, Exam, Grade, Major, Semester
from app.models.notification import NotificationType
from app.models.user import User, UserRole
from app.services import academic_warning_service
from app.services.academic_calendar import (
    semester_end as _semester_end,
    semester_label as _semester_label,
)
from app.services.grade_status import (
    course_row as _course_row,
    student_course_rows as _student_course_rows,
    student_summary as _student_summary,
)
from app.services.notification_service import send_notification

router = APIRouter(tags=["admin"])


class ExamIn(BaseModel):
    student_id: int
    course_name: str = Field(min_length=1, max_length=100)
    exam_date: date
    start_time: time
    end_time: time
    location: str = Field(default="待定", max_length=100)


class ImportResult(BaseModel):
    total: int = 0
    created: int = 0
    updated: int = 0
    skipped: int = 0
    errors: list[dict[str, Any]] = []
    unmatched_students: list[str] = []
    #: 成绩导入后自动触发的学业预警统计
    warnings_created: int = 0
    warnings_updated: int = 0
    warnings_dismissed: int = 0


def _norm(value: Any) -> str:
    return str(value).strip() if value is not None else ""


def _find_col(headers: list[str], *keys: str) -> int:
    normalized = [h.lower().replace(" ", "").replace("_", "") for h in headers]
    for key in keys:
        target = key.lower().replace(" ", "").replace("_", "")
        if target in normalized:
            return normalized.index(target)
    return -1


def _read_rows(contents: bytes, filename: str) -> tuple[list[str], list[list[Any]]]:
    """读取 xlsx/xls/csv：返回表头与数据行。"""
    name = (filename or "").lower()
    if name.endswith(".csv"):
        text = contents.decode("utf-8-sig", errors="replace")
        reader = list(csv.reader(io.StringIO(text)))
        if not reader:
            return [], []
        return [str(c).strip() for c in reader[0]], reader[1:]
    try:
        import openpyxl
    except ImportError as exc:  # pragma: no cover
        raise HTTPException(400, detail="服务端未安装 openpyxl，无法解析 Excel") from exc
    try:
        wb = openpyxl.load_workbook(io.BytesIO(contents), read_only=True, data_only=True)
        ws = wb.active
        rows = list(ws.iter_rows(values_only=True))
    except Exception as exc:
        raise HTTPException(400, detail=f"解析文件失败：{exc}") from exc
    if not rows:
        return [], []
    headers = [_norm(h) for h in rows[0]]
    return headers, [list(r) for r in rows[1:]]


def _cell(row: list[Any], idx: int) -> Any:
    return row[idx] if 0 <= idx < len(row) else None


def _to_float(value: Any) -> float | None:
    if value is None or value == "":
        return None
    try:
        return float(str(value).strip())
    except (TypeError, ValueError):
        return None


def _to_date(value: Any) -> date | None:
    if isinstance(value, datetime):
        return value.date()
    if isinstance(value, date):
        return value
    text = _norm(value)
    if not text:
        return None
    for fmt in ("%Y-%m-%d", "%Y/%m/%d", "%Y.%m.%d"):
        try:
            return datetime.strptime(text, fmt).date()
        except ValueError:
            continue
    return None


def _to_time(value: Any) -> time | None:
    if isinstance(value, datetime):
        return value.time().replace(microsecond=0)
    if isinstance(value, time):
        return value.replace(microsecond=0)
    text = _norm(value)
    if not text:
        return None
    for fmt in ("%H:%M", "%H:%M:%S", "%H点%M"):
        try:
            return datetime.strptime(text, fmt).time()
        except ValueError:
            continue
    return None


def _gpa_fallback(score: float) -> float:
    """没有绩点列时的保守换算：60 分以下 0，60-100 映射到 0-4。"""
    return round(max(0.0, min(4.0, (score - 50) / 10)), 2)


def _managed_semester_label(db: Session, value: str) -> str:
    """管理端配置过显示名时优先用配置名，与学生端 /api/academic/semesters 一致。"""
    row = db.query(Semester).filter(Semester.value == value).first()
    return row.label if row else _semester_label(value)


def _exam_text(exam: Exam) -> str:
    return (
        f"{exam.course_name}：{exam.exam_date.isoformat()} "
        f"{exam.start_time.strftime('%H:%M')}-{exam.end_time.strftime('%H:%M')}，"
        f"{exam.location}"
    )


def _notify_exam(db: Session, exam: Exam, title: str, sender_id: int) -> None:
    send_notification(
        db,
        exam.student_id,
        title=title,
        content=_exam_text(exam),
        notification_type=NotificationType.SYSTEM,
        link="/student/schedule?tab=grades",
        related_id=exam.id,
        sender_id=sender_id,
    )


class GradeNotifyIn(BaseModel):
    student_ids: list[int] = Field(min_length=1, max_length=500)
    semester: str = Field(min_length=1, max_length=20)


class GradeUpdateIn(BaseModel):
    """管理员纠错：只改分数/学分/绩点，课程名与学期仍由导入或课程维护决定。"""

    score: float = Field(ge=0, le=100)
    credit: float | None = Field(default=None, ge=0, le=30)
    gpa: float | None = Field(default=None, ge=0, le=5)


@router.get("/class-groups/{class_group_id}/teaching")
def admin_class_teaching(
    class_group_id: int,
    semester: str = Query(..., min_length=1, max_length=20),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """班级教学详情：课表课程 + 每个学生的学期出分/未结束/未录入状态。"""
    class_group = db.get(ClassGroup, class_group_id)
    if not class_group:
        raise HTTPException(404, detail="班级不存在")
    major = db.get(Major, class_group.major_id) if class_group.major_id else None
    college = db.get(College, major.college_id) if major else None

    courses = (
        db.query(Course)
        .filter(Course.class_group_id == class_group_id, Course.semester == semester)
        .order_by(Course.day_of_week, Course.start_period)
        .all()
    )
    students = (
        db.query(User)
        .filter(User.role == UserRole.STUDENT, User.class_group_id == class_group_id)
        .order_by(User.username)
        .all()
    )
    student_ids = [student.id for student in students]
    grades = (
        db.query(Grade)
        .filter(
            Grade.student_id.in_(student_ids),
            Grade.semester == semester,
        )
        .all()
        if student_ids
        else []
    )
    grades_by_student: dict[int, list[Grade]] = defaultdict(list)
    for grade in grades:
        grades_by_student[grade.student_id].append(grade)

    end_date = _semester_end(semester)
    ended = end_date is not None and date.today() > end_date

    rows = []
    for student in students:
        course_rows = _student_course_rows(
            courses, grades_by_student.get(student.id, []), ended
        )
        rows.append(
            {
                "student_id": student.id,
                "name": student.name,
                "username": student.username,
                "class_name": student.class_name or class_group.name,
                "courses": course_rows,
                **_student_summary(course_rows),
            }
        )

    return {
        "class": {
            "id": class_group.id,
            "name": class_group.name,
            "grade": class_group.grade,
            "college_name": college.name if college else "",
            "major_name": major.name if major else "",
            "student_count": len(students) or class_group.student_count or 0,
        },
        "semester": semester,
        "semester_label": _managed_semester_label(db, semester),
        "semester_ended": ended,
        "semester_end_date": end_date.isoformat() if end_date else None,
        "course_count": len(courses),
        "students": rows,
    }


@router.post("/grades/notify")
def admin_notify_grades(
    payload: GradeNotifyIn,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """把学生本学期成绩（或未结束/未录入状态）通过站内通知发送给学生。"""
    students = (
        db.query(User)
        .filter(User.id.in_(payload.student_ids), User.role == UserRole.STUDENT)
        .all()
    )
    found = {student.id: student for student in students}
    end_date = _semester_end(payload.semester)
    ended = end_date is not None and date.today() > end_date
    label = _managed_semester_label(db, payload.semester)
    sent = 0
    skipped = 0

    for student_id in payload.student_ids:
        student = found.get(student_id)
        if not student:
            skipped += 1
            continue
        courses = (
            db.query(Course)
            .filter(
                Course.class_group_id == student.class_group_id,
                Course.semester == payload.semester,
            )
            .order_by(Course.day_of_week, Course.start_period)
            .all()
            if student.class_group_id
            else []
        )
        grades = (
            db.query(Grade)
            .filter(
                Grade.student_id == student.id,
                Grade.semester == payload.semester,
            )
            .all()
        )
        rows = _student_course_rows(courses, grades, ended)
        graded = [row for row in rows if row["status"] == "graded"]
        if graded:
            details = "；".join(
                f"{row['course_name']} {row['score']} 分" for row in graded[:8]
            )
            more = "更多课程请登录查看。" if len(graded) > 8 else ""
            title = f"{label}成绩通知"
            content = f"{label}成绩：{details}。{more}"
        elif ended:
            title = f"{label}成绩待录入"
            content = f"{label}成绩尚未录入，请联系教务确认。"
        else:
            title = f"{label}课程进行中"
            content = f"{label}课程尚未结束，成绩发布后会在这里更新。"

        send_notification(
            db,
            student.id,
            title=title,
            content=content,
            notification_type=NotificationType.SYSTEM,
            link="/student/schedule?tab=grades",
            sender_id=user.id,
        )
        sent += 1

    return {"sent": sent, "skipped": skipped}


@router.get("/grades")
def admin_list_grades(
    student_id: int | None = Query(None),
    semester: str | None = Query(None),
    keyword: str | None = Query(None),
    limit: int = Query(200, ge=1, le=1000),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    query = db.query(Grade)
    if student_id:
        query = query.filter(Grade.student_id == student_id)
    if semester:
        query = query.filter(Grade.semester == semester)
    rows = query.order_by(Grade.semester.desc(), Grade.student_id, Grade.course_name).limit(limit).all()
    users = {
        u.id: u
        for u in db.query(User).filter(User.id.in_({r.student_id for r in rows})).all()
    } if rows else {}
    result = []
    for r in rows:
        stu = users.get(r.student_id)
        if keyword and keyword not in (r.course_name or "") and keyword not in (stu.name if stu else "") and keyword not in (stu.username if stu else ""):
            continue
        result.append({
            "id": r.id,
            "student_id": r.student_id,
            "student_name": stu.name if stu else "",
            "student_no": stu.username if stu else "",
            "course_name": r.course_name,
            "score": r.score,
            "credit": r.credit,
            "gpa": r.gpa,
            "semester": r.semester,
        })
    return result


@router.put("/grades/{grade_id}")
def admin_update_grade(
    grade_id: int,
    payload: GradeUpdateIn,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """单条成绩纠错：分数必填，学分/绩点不传则保留原值并重算绩点。"""
    row = db.get(Grade, grade_id)
    if not row:
        raise HTTPException(404, detail="成绩记录不存在")
    row.score = payload.score
    if payload.credit is not None:
        row.credit = payload.credit
    row.gpa = payload.gpa if payload.gpa is not None else _gpa_fallback(payload.score)
    db.commit()
    db.refresh(row)
    stats = academic_warning_service.scan(
        db, student_ids=[row.student_id], semester=row.semester
    )
    return {
        "id": row.id,
        "student_id": row.student_id,
        "course_name": row.course_name,
        "score": row.score,
        "credit": row.credit,
        "gpa": row.gpa,
        "semester": row.semester,
        "warnings_created": stats["created"],
        "warnings_dismissed": stats["dismissed"],
    }


@router.delete("/grades/{grade_id}")
def admin_delete_grade(
    grade_id: int,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    row = db.get(Grade, grade_id)
    if not row:
        raise HTTPException(404, detail="成绩记录不存在")
    student_id, semester = row.student_id, row.semester
    db.delete(row)
    db.commit()
    academic_warning_service.scan(db, student_ids=[student_id], semester=semester)
    return {"ok": True}


@router.post("/grades/import", response_model=ImportResult)
async def admin_import_grades(
    file: UploadFile = File(...),
    semester: str | None = Query(None),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    """导入成绩：列名支持 学号/课程名称/成绩/学分/绩点/学期。

    同一学生 + 课程 + 学期已存在时更新，不重复插入。
    """
    contents = await file.read()
    headers, rows = _read_rows(contents, file.filename or "")
    idx_no = _find_col(headers, "学号", "student_no", "username", "student_id")
    idx_course = _find_col(headers, "课程名称", "课程", "course_name", "course", "name")
    idx_score = _find_col(headers, "成绩", "分数", "score")
    idx_credit = _find_col(headers, "学分", "credit")
    idx_gpa = _find_col(headers, "绩点", "gpa")
    idx_semester = _find_col(headers, "学期", "semester")
    if idx_no < 0 or idx_course < 0 or idx_score < 0:
        raise HTTPException(400, detail="Excel 缺少必要列：学号、课程名称、成绩")

    result = ImportResult()
    affected: dict[str, set[int]] = {}
    for row_idx, row in enumerate(rows, start=2):
        student_no = _norm(_cell(row, idx_no))
        course_name = _norm(_cell(row, idx_course))
        if not student_no or not course_name:
            result.errors.append({"row": row_idx, "msg": "学号或课程名称为空"})
            continue
        student = db.query(User).filter(User.username == student_no, User.role == UserRole.STUDENT).first()
        if not student:
            if student_no not in result.unmatched_students:
                result.unmatched_students.append(student_no)
            result.errors.append({"row": row_idx, "msg": f"未找到学号「{student_no}」"})
            continue
        score = _to_float(_cell(row, idx_score))
        if score is None:
            result.errors.append({"row": row_idx, "msg": "成绩不是有效数字"})
            continue
        if score < 0 or score > 100:
            result.errors.append({"row": row_idx, "msg": "成绩需在 0-100 之间"})
            continue
        credit = _to_float(_cell(row, idx_credit))
        if credit is None or credit < 0:
            result.errors.append({"row": row_idx, "msg": "学分不是有效数字"})
            continue
        gpa = _to_float(_cell(row, idx_gpa))
        sem = _norm(_cell(row, idx_semester)) or (semester or "未设置")
        affected.setdefault(sem, set()).add(student.id)
        result.total += 1
        existing = (
            db.query(Grade)
            .filter(
                Grade.student_id == student.id,
                Grade.course_name == course_name,
                Grade.semester == sem,
            )
            .first()
        )
        if existing:
            existing.score = score
            existing.credit = credit
            existing.gpa = gpa if gpa is not None else _gpa_fallback(score)
            result.updated += 1
        else:
            db.add(Grade(
                student_id=student.id,
                course_name=course_name,
                score=score,
                credit=credit,
                gpa=gpa if gpa is not None else _gpa_fallback(score),
                semester=sem,
            ))
            result.created += 1
    db.commit()

    # 成绩导入后立即评估预警；按学期分组，避免拿错学期
    for sem, student_ids in affected.items():
        stats = academic_warning_service.scan(
            db, student_ids=sorted(student_ids), semester=sem
        )
        result.warnings_created += stats["created"]
        result.warnings_updated += stats["updated"]
        result.warnings_dismissed += stats["dismissed"]
    return result


@router.get("/exams")
def admin_list_exams(
    student_id: int | None = Query(None),
    class_group_id: int | None = Query(None),
    limit: int = Query(500, ge=1, le=2000),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    query = db.query(Exam)
    if student_id:
        query = query.filter(Exam.student_id == student_id)
    if class_group_id:
        student_ids = [
            uid
            for (uid,) in db.query(User.id)
            .filter(
                User.class_group_id == class_group_id,
                User.role == UserRole.STUDENT,
            )
            .all()
        ]
        if not student_ids:
            return []
        query = query.filter(Exam.student_id.in_(student_ids))
    rows = query.order_by(Exam.exam_date, Exam.start_time).limit(limit).all()
    users = {
        u.id: u
        for u in db.query(User).filter(User.id.in_({r.student_id for r in rows})).all()
    } if rows else {}
    return [
        {
            "id": r.id,
            "student_id": r.student_id,
            "student_name": users.get(r.student_id).name if users.get(r.student_id) else "",
            "student_no": users.get(r.student_id).username if users.get(r.student_id) else "",
            "course_name": r.course_name,
            "exam_date": r.exam_date.isoformat(),
            "start_time": r.start_time.strftime("%H:%M"),
            "end_time": r.end_time.strftime("%H:%M"),
            "location": r.location,
        }
        for r in rows
    ]


@router.post("/exams")
def admin_create_exam(
    payload: ExamIn,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    if not db.get(User, payload.student_id):
        raise HTTPException(404, detail="学生不存在")
    if payload.end_time <= payload.start_time:
        raise HTTPException(400, detail="结束时间必须晚于开始时间")
    exam = Exam(**payload.model_dump())
    db.add(exam)
    db.commit()
    db.refresh(exam)
    _notify_exam(db, exam, "新增考试安排", user.id)
    return {"id": exam.id}


@router.put("/exams/{exam_id}")
def admin_update_exam(
    exam_id: int,
    payload: ExamIn,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    exam = db.get(Exam, exam_id)
    if not exam:
        raise HTTPException(404, detail="考试不存在")
    if payload.end_time <= payload.start_time:
        raise HTTPException(400, detail="结束时间必须晚于开始时间")
    for key, value in payload.model_dump().items():
        setattr(exam, key, value)
    db.commit()
    db.refresh(exam)
    _notify_exam(db, exam, "考试安排变更", user.id)
    return {"ok": True}


@router.delete("/exams/{exam_id}")
def admin_delete_exam(
    exam_id: int,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    exam = db.get(Exam, exam_id)
    if not exam:
        raise HTTPException(404, detail="考试不存在")
    snapshot = Exam(
        student_id=exam.student_id,
        course_name=exam.course_name,
        exam_date=exam.exam_date,
        start_time=exam.start_time,
        end_time=exam.end_time,
        location=exam.location,
    )
    snapshot.id = exam.id
    db.delete(exam)
    db.commit()
    _notify_exam(db, snapshot, "考试安排取消", user.id)
    return {"ok": True}


@router.post("/exams/import", response_model=ImportResult)
async def admin_import_exams(
    file: UploadFile = File(...),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    contents = await file.read()
    headers, rows = _read_rows(contents, file.filename or "")
    idx_no = _find_col(headers, "学号", "student_no", "username", "student_id")
    idx_course = _find_col(headers, "课程名称", "课程", "course_name", "course")
    idx_date = _find_col(headers, "考试日期", "日期", "exam_date", "date")
    idx_start = _find_col(headers, "开始时间", "开始", "start_time", "start")
    idx_end = _find_col(headers, "结束时间", "结束", "end_time", "end")
    idx_loc = _find_col(headers, "地点", "考场", "location")
    if idx_no < 0 or idx_course < 0 or idx_date < 0 or idx_start < 0 or idx_end < 0:
        raise HTTPException(400, detail="Excel 缺少必要列：学号、课程名称、考试日期、开始时间、结束时间")

    result = ImportResult()
    for row_idx, row in enumerate(rows, start=2):
        student_no = _norm(_cell(row, idx_no))
        course_name = _norm(_cell(row, idx_course))
        if not student_no or not course_name:
            result.errors.append({"row": row_idx, "msg": "学号或课程名称为空"})
            continue
        student = db.query(User).filter(User.username == student_no, User.role == UserRole.STUDENT).first()
        if not student:
            if student_no not in result.unmatched_students:
                result.unmatched_students.append(student_no)
            result.errors.append({"row": row_idx, "msg": f"未找到学号「{student_no}」"})
            continue
        exam_date = _to_date(_cell(row, idx_date))
        start_time = _to_time(_cell(row, idx_start))
        end_time = _to_time(_cell(row, idx_end))
        if not exam_date or not start_time or not end_time:
            result.errors.append({"row": row_idx, "msg": "日期或时间格式无效"})
            continue
        if end_time <= start_time:
            result.errors.append({"row": row_idx, "msg": "结束时间必须晚于开始时间"})
            continue
        location = _norm(_cell(row, idx_loc)) or "待定"
        result.total += 1
        existing = (
            db.query(Exam)
            .filter(
                Exam.student_id == student.id,
                Exam.course_name == course_name,
                Exam.exam_date == exam_date,
            )
            .first()
        )
        if existing:
            existing.start_time = start_time
            existing.end_time = end_time
            existing.location = location
            result.updated += 1
        else:
            db.add(Exam(
                student_id=student.id,
                course_name=course_name,
                exam_date=exam_date,
                start_time=start_time,
                end_time=end_time,
                location=location,
            ))
            result.created += 1
    db.commit()
    return result