"""第一批剩余闭环：成绩目标、考试/课程通知、成长记录编辑删除、重修意向。"""
from datetime import date

from app.models.academic import Course, Exam, Grade, StudentSemesterGoal
from app.models.growth import GrowthRecord
from app.models.notification import Notification
from app.models.retake import RetakeIntent
from app.models.user import UserRole

CSRF_HEADER = {"X-Requested-With": "XMLHttpRequest"}
CURRENT = "2026-2027-1"


def _login(client, user) -> dict:
    resp = client.post(
        "/api/auth/login",
        json={"username": user.username, "password": "TestPass123"},
        headers=CSRF_HEADER,
    )
    assert resp.status_code == 200, resp.text
    return {"Authorization": f"Bearer {resp.json()['access_token']}"}


def _student(db, make_user, academic_class):
    student = make_user(UserRole.STUDENT)
    student.class_group_id = academic_class["class_group"].id
    student.major_id = academic_class["major"].id
    student.grade = "2024"
    db.commit()
    db.refresh(student)
    return student


def test_semester_goal_persists(api, client, db, make_user, academic_class):
    student = _student(db, make_user, academic_class)
    headers = _login(client, student)
    put = api.put(
        f"/api/academic/semester-goals/{CURRENT}",
        json={"target_gpa": 3.7},
        headers=headers,
    )
    assert put.status_code == 200, put.text
    listed = api.get("/api/academic/semester-goals", headers=headers)
    assert listed.status_code == 200, listed.text
    assert listed.json() == [{"semester": CURRENT, "target_gpa": 3.7}]
    assert db.query(StudentSemesterGoal).filter(StudentSemesterGoal.student_id == student.id).count() == 1


def test_exam_and_course_notifications(api, client, db, make_user, login_token, academic_class):
    admin = login_token(UserRole.ADMIN)
    student = _student(db, make_user, academic_class)
    headers = _login(client, student)

    exam = api.post(
        "/api/admin/exams",
        json={
            "student_id": student.id,
            "course_name": "通知测试课程",
            "exam_date": "2026-12-20",
            "start_time": "09:00",
            "end_time": "11:00",
            "location": "教学楼A101",
        },
        headers=admin["headers"],
    )
    assert exam.status_code == 200, exam.text
    exam_id = exam.json()["id"]
    assert db.query(Notification).filter(
        Notification.user_id == student.id,
        Notification.title == "新增考试安排",
    ).count() == 1

    updated_exam = api.put(
        f"/api/admin/exams/{exam_id}",
        json={
            "student_id": student.id,
            "course_name": "通知测试课程",
            "exam_date": "2026-12-21",
            "start_time": "09:00",
            "end_time": "11:00",
            "location": "教学楼B202",
        },
        headers=admin["headers"],
    )
    assert updated_exam.status_code == 200, updated_exam.text
    assert db.query(Notification).filter(
        Notification.user_id == student.id,
        Notification.title == "考试安排变更",
    ).count() == 1

    course = api.post(
        "/api/admin/courses",
        json={
            "class_group_id": academic_class["class_group"].id,
            "name": "通知测试课程表",
            "teacher": "测试老师",
            "location": "教学楼A101",
            "day_of_week": 1,
            "start_period": 1,
            "end_period": 2,
            "week_start": 1,
            "week_end": 16,
            "semester": CURRENT,
            "credit": 3,
        },
        headers=admin["headers"],
    )
    assert course.status_code == 200, course.text
    course_id = course.json()["id"]
    assert db.query(Notification).filter(
        Notification.user_id == student.id,
        Notification.title == "新增课程安排",
    ).count() == 1

    # 只改学分不通知
    before = db.query(Notification).filter(Notification.user_id == student.id).count()
    api.put(
        f"/api/admin/courses/{course_id}",
        json={
            "class_group_id": academic_class["class_group"].id,
            "name": "通知测试课程表",
            "teacher": "测试老师",
            "location": "教学楼A101",
            "day_of_week": 1,
            "start_period": 1,
            "end_period": 2,
            "week_start": 1,
            "week_end": 16,
            "semester": CURRENT,
            "credit": 4,
        },
        headers=admin["headers"],
    )
    assert db.query(Notification).filter(Notification.user_id == student.id).count() == before

    # 改地点要通知
    api.put(
        f"/api/admin/courses/{course_id}",
        json={
            "class_group_id": academic_class["class_group"].id,
            "name": "通知测试课程表",
            "teacher": "测试老师",
            "location": "教学楼C303",
            "day_of_week": 1,
            "start_period": 1,
            "end_period": 2,
            "week_start": 1,
            "week_end": 16,
            "semester": CURRENT,
            "credit": 4,
        },
        headers=admin["headers"],
    )
    assert db.query(Notification).filter(
        Notification.user_id == student.id,
        Notification.title == "课程安排变更",
    ).count() == 1


def test_growth_record_edit_delete(api, client, db, make_user, login_token, academic_class):
    student = _student(db, make_user, academic_class)
    headers = _login(client, student)
    another = _student(db, make_user, academic_class)

    record = GrowthRecord(
        student_id=student.id,
        type="honor",
        title="原始成长记录",
        description="原说明",
        date=date(2026, 12, 1),
        honor_level="校级",
    )
    db.add(record)
    db.commit()
    db.refresh(record)

    updated = api.put(
        f"/api/growth/records/{record.id}",
        json={"title": "修改后的标题", "type": "competition", "organizer": "测试主办方"},
        headers=headers,
    )
    assert updated.status_code == 200, updated.text
    assert updated.json()["title"] == "修改后的标题"
    assert updated.json()["type"] == "competition"
    assert updated.json()["honor_level"] is None  # 类型切换清空旧专有字段
    assert updated.json()["organizer"] == "测试主办方"

    denied = api.put(
        f"/api/growth/records/{record.id}",
        json={"title": "越权修改"},
        headers=_login(client, another),
    )
    assert denied.status_code == 403, denied.text

    deleted = api.delete(f"/api/growth/records/{record.id}", headers=headers)
    assert deleted.status_code == 200, deleted.text
    record_id = record.id
    db.expire_all()
    assert db.get(GrowthRecord, record_id) is None


def test_retake_intent_flow(api, client, db, make_user, login_token, academic_class):
    student = _student(db, make_user, academic_class)
    headers = _login(client, student)

    created = api.post(
        "/api/academic/retake-intents",
        json={"course_name": "高等数学(上)", "semester": CURRENT, "reason": "未通过"},
        headers=headers,
    )
    assert created.status_code == 200, created.text
    intent_id = created.json()["id"]
    assert created.json()["status"] == "pending"

    duplicate = api.post(
        "/api/academic/retake-intents",
        json={"course_name": "高等数学(上)", "semester": CURRENT},
        headers=headers,
    )
    assert duplicate.status_code == 400, duplicate.text

    admin = login_token(UserRole.ADMIN)
    listed = api.get("/api/admin/retake-intents?status=pending", headers=admin["headers"])
    assert listed.status_code == 200, listed.text
    assert any(row["id"] == intent_id for row in listed.json()["items"])

    reviewed = api.put(
        f"/api/admin/retake-intents/{intent_id}",
        json={"action": "accept", "review_note": "已登记，请到教务选课"},
        headers=admin["headers"],
    )
    assert reviewed.status_code == 200, reviewed.text
    assert reviewed.json()["status"] == "accepted"
    assert db.query(Notification).filter(
        Notification.user_id == student.id,
        Notification.title == "重修意向审核结果",
    ).count() == 1

    cancelled = api.delete(f"/api/academic/retake-intents/{intent_id}", headers=headers)
    assert cancelled.status_code == 400, cancelled.text
