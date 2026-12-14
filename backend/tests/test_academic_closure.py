"""学业中心闭环回归：学期口径、修读进度、成绩纠错、请假撤销、资源数据源。"""
import uuid
from datetime import date, datetime, time

import pytest

from app.models.academic import ClassGroup, College, Course, Exam, Grade, Major
from app.models.leave import LeaveRequest, LeaveStatus, LeaveType
from app.models.study_resource import StudyResource
from app.models.user import UserRole
from app.services import proactive_signals
from app.services.academic_calendar import (
    current_semester_value,
    semester_end,
    teaching_week,
)
from app.services.proactive_signals import StudentSignals, _load_courses

CSRF_HEADER = {"X-Requested-With": "XMLHttpRequest"}
CURRENT_SEM = "2026-2027-1"
OLD_SEM = "2024-2025-1"


def _login(client, user) -> dict:
    resp = client.post(
        "/api/auth/login",
        json={"username": user.username, "password": "TestPass123"},
        headers=CSRF_HEADER,
    )
    assert resp.status_code == 200, resp.text
    return {"Authorization": f"Bearer {resp.json()['access_token']}"}


def _course(class_group_id: int, name: str, semester: str, **kwargs) -> Course:
    return Course(
        class_group_id=class_group_id,
        name=name,
        teacher="测试老师",
        location="测试楼101",
        day_of_week=kwargs.pop("day_of_week", 1),
        start_period=kwargs.pop("start_period", 1),
        end_period=kwargs.pop("end_period", 2),
        week_start=kwargs.pop("week_start", 1),
        week_end=kwargs.pop("week_end", 19),
        semester=semester,
        credit=kwargs.pop("credit", 3),
        **kwargs,
    )


@pytest.fixture()
def academic_setup(db, make_user):
    suffix = uuid.uuid4().hex[:8]
    college = College(name=f"测试学院{suffix}", code=f"C{suffix}")
    db.add(college)
    db.commit()
    db.refresh(college)
    major = Major(college_id=college.id, name=f"测试专业{suffix}", code=f"M{suffix}")
    db.add(major)
    db.commit()
    db.refresh(major)
    cg = ClassGroup(major_id=major.id, name=f"测试班{suffix}", grade=2024)
    db.add(cg)
    db.commit()
    db.refresh(cg)

    student = make_user(UserRole.STUDENT)
    student.class_group_id = cg.id
    db.commit()
    db.refresh(student)

    # 当前学期：A 有成绩、B 无成绩（未结束）
    course_a = _course(cg.id, f"闭环课程A{suffix}", CURRENT_SEM, day_of_week=1)
    course_b = _course(cg.id, f"闭环课程B{suffix}", CURRENT_SEM, day_of_week=2, start_period=3, end_period=4)
    # 历史学期：O1 有成绩、O2 无成绩（未录入）
    course_o1 = _course(cg.id, f"历史课程O1{suffix}", OLD_SEM, day_of_week=1)
    course_o2 = _course(cg.id, f"历史课程O2{suffix}", OLD_SEM, day_of_week=2, start_period=3, end_period=4)
    # 改名测试用：单独时段，避免与 A 冲突
    course_r = _course(cg.id, f"待改课程R{suffix}", CURRENT_SEM, day_of_week=3, start_period=5, end_period=6)
    db.add_all([course_a, course_b, course_o1, course_o2, course_r])
    db.commit()
    for course in (course_a, course_b, course_o1, course_o2, course_r):
        db.refresh(course)

    grade_a = Grade(
        student_id=student.id,
        course_name=course_a.name,
        score=82,
        credit=3,
        gpa=3.2,
        semester=CURRENT_SEM,
    )
    grade_o1 = Grade(
        student_id=student.id,
        course_name=course_o1.name,
        score=55,
        credit=3,
        gpa=0.5,
        semester=OLD_SEM,
    )
    grade_r = Grade(
        student_id=student.id,
        course_name=course_r.name,
        score=76,
        credit=3,
        gpa=2.6,
        semester=CURRENT_SEM,
    )
    exam_r = Exam(
        student_id=student.id,
        course_name=course_r.name,
        exam_date=date.today(),
        start_time=time(9, 0),
        end_time=time(11, 0),
        location="测试考场",
    )
    db.add_all([grade_a, grade_o1, grade_r, exam_r])
    db.commit()
    for row in (grade_a, grade_o1, grade_r, exam_r):
        db.refresh(row)

    yield {
        "suffix": suffix,
        "student": student,
        "cg": cg,
        "course_a": course_a,
        "course_b": course_b,
        "course_o1": course_o1,
        "course_o2": course_o2,
        "course_r": course_r,
        "grade_a": grade_a,
        "grade_o1": grade_o1,
        "grade_r": grade_r,
        "exam_r": exam_r,
    }

    db.query(Grade).filter(Grade.student_id == student.id).delete()
    db.query(Exam).filter(Exam.student_id == student.id).delete()
    db.query(Course).filter(Course.class_group_id == cg.id).delete()
    student.class_group_id = None
    db.commit()
    db.delete(cg)
    db.delete(major)
    db.delete(college)
    db.commit()


def test_academic_calendar_boundaries():
    assert current_semester_value(date(2026, 12, 13)) == CURRENT_SEM
    assert current_semester_value(date(2027, 2, 19)) == "2026-2027-1"
    assert current_semester_value(date(2027, 2, 20)) == "2026-2027-2"
    assert current_semester_value(date(2027, 3, 1)) == "2026-2027-2"
    assert teaching_week(CURRENT_SEM, date(2026, 9, 1)) == 1
    assert teaching_week(CURRENT_SEM, date(2026, 12, 13)) == 15
    assert semester_end(CURRENT_SEM) == date(2027, 1, 31)
    assert semester_end("2026-2027-2") == date(2027, 7, 31)


def test_course_progress_reports_graded_ongoing_missing(api, client, academic_setup):
    student = academic_setup["student"]
    headers = _login(client, student)

    current = api.get(
        f"/api/academic/course-progress?semester={CURRENT_SEM}", headers=headers
    )
    assert current.status_code == 200, current.text
    body = current.json()
    assert body["semester"] == CURRENT_SEM
    assert body["semester_ended"] is False
    rows = {row["course_name"]: row for row in body["rows"]}
    assert rows[academic_setup["course_a"].name]["status"] == "graded"
    assert rows[academic_setup["course_b"].name]["status"] == "ongoing"
    assert body["summary"]["graded_count"] >= 1
    assert body["summary"]["ongoing_count"] >= 1

    old = api.get(
        f"/api/academic/course-progress?semester={OLD_SEM}", headers=headers
    )
    assert old.status_code == 200, old.text
    old_rows = {row["course_name"]: row for row in old.json()["rows"]}
    assert old.json()["semester_ended"] is True
    assert old_rows[academic_setup["course_o1"].name]["status"] == "graded"
    assert old_rows[academic_setup["course_o2"].name]["status"] == "missing"


def test_admin_update_grade_visible_to_student(api, client, login_token, academic_setup):
    admin = login_token(UserRole.ADMIN)
    student = academic_setup["student"]
    grade = academic_setup["grade_a"]

    resp = api.put(
        f"/api/admin/grades/{grade.id}",
        json={"score": 95, "credit": 3.5, "gpa": 4.0},
        headers=admin["headers"],
    )
    assert resp.status_code == 200, resp.text
    assert resp.json()["score"] == 95

    grades = api.get("/api/academic/grades", headers=_login(client, student))
    assert grades.status_code == 200, grades.text
    row = next(g for g in grades.json() if g["id"] == grade.id)
    assert row["score"] == 95
    assert row["credit"] == 3.5
    assert row["gpa"] == 4.0

    # 班级详情行必须带 grade_id，管理端抽屉才能直接编辑/删除
    teaching = api.get(
        f"/api/admin/class-groups/{academic_setup['cg'].id}/teaching?semester={CURRENT_SEM}",
        headers=admin["headers"],
    )
    assert teaching.status_code == 200, teaching.text
    student_row = next(s for s in teaching.json()["students"] if s["student_id"] == student.id)
    course_row = next(c for c in student_row["courses"] if c["course_name"] == academic_setup["course_a"].name)
    assert course_row["grade_id"] == grade.id


def test_leave_revoke_only_pending(api, client, academic_setup, db):
    student = academic_setup["student"]
    headers = _login(client, student)

    pending = LeaveRequest(
        student_id=student.id,
        start_date=date(2026, 12, 20),
        end_date=date(2026, 12, 21),
        reason="测试待审批请假",
        leave_type=LeaveType.PERSONAL,
        status=LeaveStatus.PENDING,
    )
    approved = LeaveRequest(
        student_id=student.id,
        start_date=date(2026, 12, 10),
        end_date=date(2026, 12, 11),
        reason="测试已通过请假",
        leave_type=LeaveType.PERSONAL,
        status=LeaveStatus.APPROVED,
    )
    db.add_all([pending, approved])
    db.commit()
    db.refresh(pending)
    db.refresh(approved)

    ok = api.delete(f"/api/leave/{pending.id}", headers=headers)
    assert ok.status_code == 200, ok.text
    denied = api.delete(f"/api/leave/{approved.id}", headers=headers)
    assert denied.status_code == 400, denied.text


def test_resources_items_include_published_study_resource(api, client, academic_setup, db):
    suffix = academic_setup["suffix"]
    published = StudyResource(
        title=f"发布资源{suffix}",
        category="学习资料",
        resource_type="link",
        description="学生应能看到",
        link_url="https://example.com/published",
        status="published",
    )
    draft = StudyResource(
        title=f"草稿资源{suffix}",
        category="学习资料",
        resource_type="link",
        description="学生不应看到",
        link_url="https://example.com/draft",
        status="draft",
    )
    db.add_all([published, draft])
    db.commit()
    try:
        headers = _login(client, academic_setup["student"])
        resp = api.get(
            f"/api/resources/items?category=learning&q={suffix}&page_size=50",
            headers=headers,
        )
        assert resp.status_code == 200, resp.text
        titles = [row["title"] for row in resp.json()]
        assert f"发布资源{suffix}" in titles
        assert f"草稿资源{suffix}" not in titles
    finally:
        db.query(StudyResource).filter(StudyResource.id.in_([published.id, draft.id])).delete()
        db.commit()


def test_proactive_courses_filter_semester_week_and_skip(api, db, academic_setup, monkeypatch):
    suffix = academic_setup["suffix"]
    cg = academic_setup["cg"]
    # 固定到 2026-12-07（周一），第 15 教学周
    other_old = _course(cg.id, f"旧学期课程{suffix}", OLD_SEM, day_of_week=1)
    short_course = _course(
        cg.id, f"已结课课程{suffix}", CURRENT_SEM, day_of_week=1, week_start=1, week_end=1
    )
    skipped = _course(
        cg.id, f"本周停课{suffix}", CURRENT_SEM, day_of_week=1, skip_weeks="15"
    )
    db.add_all([other_old, short_course, skipped])
    db.commit()

    class FixedDateTime(datetime):
        @classmethod
        def now(cls, tz=None):
            return cls(2026, 12, 7, 10, 0, 0)

    monkeypatch.setattr(proactive_signals, "datetime", FixedDateTime)
    monkeypatch.setattr(proactive_signals, "current_semester_value", lambda: CURRENT_SEM)
    monkeypatch.setattr(proactive_signals, "teaching_week", lambda value=None: 15)

    sig = StudentSignals()
    _load_courses(db, academic_setup["student"], sig)
    names = [course.name for course in sig.today_courses]
    assert academic_setup["course_a"].name in names
    assert other_old.name not in names
    assert short_course.name not in names
    assert skipped.name not in names

    db.query(Course).filter(Course.id.in_([other_old.id, short_course.id, skipped.id])).delete()
    db.commit()


def test_course_rename_syncs_grade_and_exam(api, login_token, academic_setup, db):
    admin = login_token(UserRole.ADMIN)
    course = academic_setup["course_r"]
    new_name = f"改名后课程{academic_setup['suffix']}"
    payload = {
        "class_group_id": academic_setup["cg"].id,
        "name": new_name,
        "teacher": "测试老师",
        "location": "测试楼101",
        "day_of_week": 3,
        "start_period": 5,
        "end_period": 6,
        "week_start": 1,
        "week_end": 19,
        "semester": CURRENT_SEM,
        "credit": 3,
    }
    resp = api.put(f"/api/admin/courses/{course.id}", json=payload, headers=admin["headers"])
    assert resp.status_code == 200, resp.text

    db.expire_all()
    grade = db.get(Grade, academic_setup["grade_r"].id)
    exam = db.get(Exam, academic_setup["exam_r"].id)
    assert grade.course_name == new_name
    assert exam.course_name == new_name
