"""成绩与考试管理：Excel/CSV 导入 + 手动维护。

成绩闭环的关键缺口：此前 Grade/Exam 只有 seed 数据和只读接口，
管理员无法把教务成绩/考试安排导入系统。这里提供最小可用的导入与 CRUD，
供管理端「成绩与考试」页使用；学生/教师仍走 /api/academic 只读接口。
"""
from __future__ import annotations

import csv
import io
from datetime import date, datetime, time
from typing import Any

from fastapi import APIRouter, Depends, File, HTTPException, Query, UploadFile
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import require_role
from app.models.academic import Exam, Grade
from app.models.user import User, UserRole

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


@router.delete("/grades/{grade_id}")
def admin_delete_grade(
    grade_id: int,
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    row = db.get(Grade, grade_id)
    if not row:
        raise HTTPException(404, detail="成绩记录不存在")
    db.delete(row)
    db.commit()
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
        credit = _to_float(_cell(row, idx_credit))
        if credit is None or credit < 0:
            result.errors.append({"row": row_idx, "msg": "学分不是有效数字"})
            continue
        gpa = _to_float(_cell(row, idx_gpa))
        sem = _norm(_cell(row, idx_semester)) or (semester or "未设置")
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
    return result


@router.get("/exams")
def admin_list_exams(
    student_id: int | None = Query(None),
    limit: int = Query(500, ge=1, le=2000),
    user: User = Depends(require_role(UserRole.ADMIN)),
    db: Session = Depends(get_db),
):
    query = db.query(Exam)
    if student_id:
        query = query.filter(Exam.student_id == student_id)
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
    db.delete(exam)
    db.commit()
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