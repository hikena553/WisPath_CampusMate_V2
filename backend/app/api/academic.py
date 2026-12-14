from datetime import date

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from app.core.database import get_db
from app.core.deps import get_current_user
from app.models.academic import Course, Exam, Grade, Semester, StudentSemesterGoal
from app.models.user import User, UserRole
from app.schemas.academic import (
    AcademicSemesterOut,
    CourseOut,
    CourseProgressOut,
    ExamOut,
    GradeOut,
)
from app.services.academic_calendar import (
    current_semester_value,
    semester_end,
    semester_label,
)
from app.services.grade_status import student_course_rows, student_summary

router = APIRouter(prefix="/api/academic", tags=["academic"])


class SemesterGoalIn(BaseModel):
    target_gpa: float = Field(ge=0, le=5)


@router.get("/semester-goals")
def list_semester_goals(
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    rows = (
        db.query(StudentSemesterGoal)
        .filter(StudentSemesterGoal.student_id == current_user.id)
        .order_by(StudentSemesterGoal.semester.desc())
        .all()
    )
    return [
        {"semester": row.semester, "target_gpa": row.target_gpa}
        for row in rows
    ]


@router.put("/semester-goals/{semester}")
def save_semester_goal(
    semester: str,
    payload: SemesterGoalIn,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    semester = semester.strip()
    if not semester or len(semester) > 20:
        raise HTTPException(status_code=400, detail="学期值不合法")
    row = (
        db.query(StudentSemesterGoal)
        .filter(
            StudentSemesterGoal.student_id == current_user.id,
            StudentSemesterGoal.semester == semester,
        )
        .first()
    )
    if row:
        row.target_gpa = payload.target_gpa
    else:
        db.add(
            StudentSemesterGoal(
                student_id=current_user.id,
                semester=semester,
                target_gpa=payload.target_gpa,
            )
        )
    db.commit()
    return {"semester": semester, "target_gpa": payload.target_gpa}


@router.get("/courses", response_model=list[CourseOut])
def list_courses(
    semester: str | None = Query(None, description="学期筛选"),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """获取课程列表：管理员看全部，学生只看本班课程。"""
    if current_user.role == UserRole.ADMIN:
        query = db.query(Course)
        if semester:
            query = query.filter(Course.semester == semester)
        return query.order_by(Course.day_of_week, Course.start_period).all()

    # 学生: 通过班级查看课程
    if not current_user.class_group_id:
        return []
    query = db.query(Course).filter(Course.class_group_id == current_user.class_group_id)
    if semester:
        query = query.filter(Course.semester == semester)
    return query.order_by(Course.day_of_week, Course.start_period).all()


@router.get("/semesters", response_model=list[AcademicSemesterOut])
def list_semesters(
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """学生端学期下拉：管理端配置的显示名优先，未配置时用通用名兜底。"""
    managed = {row.value: row.label for row in db.query(Semester).all()}

    values: set[str] = set()
    if current_user.role == UserRole.ADMIN or current_user.class_group_id:
        query = db.query(Course.semester)
        if current_user.role != UserRole.ADMIN:
            query = query.filter(Course.class_group_id == current_user.class_group_id)
        values.update(value for (value,) in query.distinct().all() if value)

    values.update(managed)
    current = current_semester_value()
    values.add(current)

    return [
        AcademicSemesterOut(
            value=value,
            label=managed.get(value) or semester_label(value),
            current=value == current,
        )
        for value in sorted(values, reverse=True)
    ]


@router.get("/grades", response_model=list[GradeOut])
def list_grades(
    student_id: int | None = None,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    query = db.query(Grade)

    if current_user.role == UserRole.ADMIN:
        pass
    else:
        query = query.filter(Grade.student_id == current_user.id)

    if student_id:
        if current_user.role == UserRole.STUDENT and student_id != current_user.id:
            raise HTTPException(status_code=403, detail="无权访问其他学生的数据")
        query = query.filter(Grade.student_id == student_id)

    return query.order_by(Grade.semester.desc()).all()


@router.get("/course-progress", response_model=CourseProgressOut)
def course_progress(
    semester: str | None = Query(None, max_length=20, description="学期，默认当前学期"),
    student_id: int | None = Query(None, description="管理员可指定学生"),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    """本学期修读进度：已出分 / 未结束 / 未录入。

    与管理端班级详情共用 ``grade_status`` 的判定，避免两边对同一门课
    给出不同状态。管理员可传 ``student_id`` 查看指定学生。
    """
    target_id = current_user.id
    if student_id is not None and student_id != current_user.id:
        if current_user.role != UserRole.ADMIN:
            raise HTTPException(status_code=403, detail="无权访问其他学生的数据")
        target_id = student_id

    student = db.get(User, target_id)
    if not student:
        raise HTTPException(status_code=404, detail="学生不存在")

    sem = semester or current_semester_value()
    courses: list[Course] = []
    if student.class_group_id:
        courses = (
            db.query(Course)
            .filter(
                Course.class_group_id == student.class_group_id,
                Course.semester == sem,
            )
            .order_by(Course.day_of_week, Course.start_period)
            .all()
        )
    grades = (
        db.query(Grade)
        .filter(Grade.student_id == target_id, Grade.semester == sem)
        .all()
    )

    end_date = semester_end(sem)
    ended = end_date is not None and date.today() > end_date
    rows = student_course_rows(courses, grades, ended)

    return CourseProgressOut(
        semester=sem,
        semester_label=semester_label(sem),
        semester_ended=ended,
        semester_end_date=end_date,
        rows=rows,
        summary=student_summary(rows),
    )


@router.get("/exams", response_model=list[ExamOut])
def list_exams(
    student_id: int | None = None,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_user),
):
    query = db.query(Exam)

    if current_user.role == UserRole.ADMIN:
        pass
    else:
        query = query.filter(Exam.student_id == current_user.id)

    if student_id:
        if current_user.role == UserRole.STUDENT and student_id != current_user.id:
            raise HTTPException(status_code=403, detail="无权访问其他学生的数据")
        query = query.filter(Exam.student_id == student_id)

    return query.order_by(Exam.exam_date.asc(), Exam.start_time.asc()).all()
