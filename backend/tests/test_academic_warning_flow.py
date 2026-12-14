"""成绩驱动学业预警：规则、去重、恢复、权限、任务与通知。"""
from datetime import date

from app.models.academic import Grade
from app.models.academic_warning import AcademicWarning
from app.models.notification import Notification
from app.models.teacher_task import TeacherTask
from app.models.user import UserRole
from app.services import academic_warning_service

CSRF_HEADER = {"X-Requested-With": "XMLHttpRequest"}
CURRENT = "2026-2027-1"
PREV = "2025-2026-2"


def _login(client, user) -> dict:
    resp = client.post(
        "/api/auth/login",
        json={"username": user.username, "password": "TestPass123"},
        headers=CSRF_HEADER,
    )
    assert resp.status_code == 200, resp.text
    return {"Authorization": f"Bearer {resp.json()['access_token']}"}


def _student(db, make_user, academic_class, tutor_id=None):
    student = make_user(UserRole.STUDENT, tutor_id=tutor_id)
    student.class_group_id = academic_class["class_group"].id
    student.major_id = academic_class["major"].id
    student.grade = "2024"
    db.commit()
    db.refresh(student)
    return student


def _grade(db, student, course, score, gpa, semester=CURRENT, credit=3):
    row = Grade(
        student_id=student.id,
        course_name=course,
        score=score,
        credit=credit,
        gpa=gpa,
        semester=semester,
    )
    db.add(row)
    db.commit()
    return row


def test_warning_rules_dedup_and_notifications(client, api, db, make_user, login_token, academic_class):
    admin = make_user(UserRole.ADMIN)
    student = _student(db, make_user, academic_class, tutor_id=admin.id)
    _grade(db, student, "通过课", 85, 3.5, semester=PREV)
    _grade(db, student, "挂科一", 40, 0)
    _grade(db, student, "挂科二", 55, 0)
    _grade(db, student, "挂科三", 58, 0)
    _grade(db, student, "低分课", 70, 2.7)

    stats = academic_warning_service.scan(
        db, student_ids=[student.id], semester=CURRENT
    )
    assert stats["created"] >= 6, stats
    assert stats["notified"] >= 1

    rows = db.query(AcademicWarning).filter(AcademicWarning.student_id == student.id).all()
    rules = {row.rule_code for row in rows}
    assert {"fail_course", "fail_count", "gpa_low", "gpa_drop"} <= rules
    fail_courses = {row.course_name for row in rows if row.rule_code == "fail_course"}
    assert fail_courses == {"挂科一", "挂科二", "挂科三"}

    # 同一份成绩重复扫描只更新，不重复插入
    again = academic_warning_service.scan(
        db, student_ids=[student.id], semester=CURRENT
    )
    assert again["created"] == 0
    assert again["updated"] >= 6

    # 学生与导师都收到通知
    assert db.query(Notification).filter(Notification.user_id == student.id).count() >= 1
    assert db.query(Notification).filter(Notification.user_id == admin.id).count() >= 1

    admin_headers = login_token(UserRole.ADMIN)["headers"]
    listed = api.get(
        f"/api/admin/academic-warnings?student_id={student.id}",
        headers=admin_headers,
    )
    assert listed.status_code == 200, listed.text
    assert listed.json()["total"] >= 6

    summary = api.get("/api/admin/academic-warnings/summary", headers=admin_headers)
    assert summary.status_code == 200
    assert summary.json()["pending"] >= 6

    student_headers = _login(client, student)
    mine = api.get("/api/student/academic-warnings?status=all", headers=student_headers)
    assert mine.status_code == 200, mine.text
    warning_id = mine.json()[0]["id"]
    ack = api.post(f"/api/student/academic-warnings/{warning_id}/ack", headers=student_headers)
    assert ack.status_code == 200, ack.text
    assert ack.json()["student_ack_at"]


def test_warning_auto_dismiss_after_score_fixed(client, api, db, make_user, login_token, academic_class):
    student = _student(db, make_user, academic_class)
    grade = _grade(db, student, "待修复课程", 45, 0)
    academic_warning_service.scan(db, student_ids=[student.id], semester=CURRENT)
    row = (
        db.query(AcademicWarning)
        .filter(
            AcademicWarning.student_id == student.id,
            AcademicWarning.rule_code == "fail_course",
        )
        .first()
    )
    assert row and row.status == "pending"

    grade.score = 88
    grade.gpa = 3.8
    db.commit()
    academic_warning_service.scan(db, student_ids=[student.id], semester=CURRENT)
    db.refresh(row)
    assert row.status == "dismissed"
    assert "指标已恢复" in (row.resolution_note or "")


def test_warning_admin_task_and_patch(client, api, db, make_user, login_token, academic_class):
    student = _student(db, make_user, academic_class)
    _grade(db, student, "挂科课程", 35, 0)
    academic_warning_service.scan(db, student_ids=[student.id], semester=CURRENT)
    warning = db.query(AcademicWarning).filter(AcademicWarning.student_id == student.id).first()
    assert warning

    admin = login_token(UserRole.ADMIN)
    task = api.post(
        f"/api/admin/academic-warnings/{warning.id}/task",
        headers=admin["headers"],
    )
    assert task.status_code == 200, task.text
    assert db.query(TeacherTask).filter(TeacherTask.id == task.json()["task_id"]).first()

    patched = api.patch(
        f"/api/admin/academic-warnings/{warning.id}",
        json={"status": "closed", "resolution_note": "已约谈"},
        headers=admin["headers"],
    )
    assert patched.status_code == 200, patched.text
    assert patched.json()["status"] == "closed"
    assert patched.json()["resolution_note"] == "已约谈"

    # 其他学生不能确认别人的预警
    other = _student(db, make_user, academic_class)
    other_headers = _login(client, other)
    denied = api.post(
        f"/api/student/academic-warnings/{warning.id}/ack",
        headers=other_headers,
    )
    assert denied.status_code == 404, denied.text
