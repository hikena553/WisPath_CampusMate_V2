"""P0 闭环回归：成绩/考试导入、危机干预与任务联动、主动触达状态。"""
from datetime import date, datetime, time, timezone

from app.models.academic import Exam, Grade
from app.models.crisis import AIDialogSummary, CrisisIntervention, CrisisLevel, InterventionType
from app.models.proactive import ProactiveAction, ProactiveActionStatus
from app.models.teacher_task import TaskSourceType, TaskStatus, TeacherTask
from app.models.user import UserRole

CSRF_HEADER = {"X-Requested-With": "XMLHttpRequest"}


def _login(client, user) -> dict:
    """用 make_user 创建的真实用户登录（不能用 login_token，它会新建另一个用户）。"""
    resp = client.post(
        "/api/auth/login",
        json={"username": user.username, "password": "TestPass123"},
        headers=CSRF_HEADER,
    )
    assert resp.status_code == 200, resp.text
    return {"Authorization": f"Bearer {resp.json()['access_token']}"}


def test_grade_and_exam_import_flow(client, api, login_token, make_user, db):
    admin = login_token(UserRole.ADMIN)
    student = make_user(UserRole.STUDENT)

    grades_csv = (
        "学号,课程名称,成绩,学分,绩点,学期\n"
        f"{student.username},高等数学,88,4,3.8,2026-2027-1\n"
        f"{student.username},大学英语,92,3,4.0,2026-2027-1\n"
    ).encode("utf-8-sig")
    resp = api.post(
        "/api/admin/grades/import?semester=2026-2027-1",
        files={"file": ("grades.csv", grades_csv, "text/csv")},
        headers=admin["headers"],
    )
    assert resp.status_code == 200, resp.text
    body = resp.json()
    assert body["created"] == 2 and body["updated"] == 0 and not body["errors"]

    # 重复导入走更新，不重复插入
    resp2 = api.post(
        "/api/admin/grades/import?semester=2026-2027-1",
        files={"file": ("grades.csv", grades_csv, "text/csv")},
        headers=admin["headers"],
    )
    assert resp2.status_code == 200, resp2.text
    assert resp2.json()["created"] == 0 and resp2.json()["updated"] == 2

    listed = api.get(f"/api/admin/grades?student_id={student.id}", headers=admin["headers"])
    assert listed.status_code == 200, listed.text
    assert len(listed.json()) == 2

    # 学生端立即能读到
    grades = api.get("/api/academic/grades", headers=_login(client, student))
    assert grades.status_code == 200, grades.text
    assert any(g["course_name"] == "高等数学" and g["score"] == 88 for g in grades.json())

    exams_csv = (
        "学号,课程名称,考试日期,开始时间,结束时间,地点\n"
        f"{student.username},高等数学,2026-12-20,09:00,11:00,教A101\n"
    ).encode("utf-8-sig")
    resp3 = api.post(
        "/api/admin/exams/import",
        files={"file": ("exams.csv", exams_csv, "text/csv")},
        headers=admin["headers"],
    )
    assert resp3.status_code == 200, resp3.text
    assert resp3.json()["created"] == 1

    exams = api.get(f"/api/academic/exams?student_id={student.id}", headers=admin["headers"])
    assert exams.status_code == 200, exams.text
    assert any(e["course_name"] == "高等数学" and e["location"] == "教A101" for e in exams.json())


def test_crisis_intervention_history_and_task_sync(client, api, login_token, make_user, db):
    teacher = make_user(UserRole.TEACHER)
    student = make_user(UserRole.STUDENT, tutor_id=teacher.id)
    alert = AIDialogSummary(
        student_id=student.id,
        summary="P0 测试预警：持续情绪低落",
        level=CrisisLevel.MODERATE,
        resolved=False,
        triage_status=AIDialogSummary.TRIAGE_ALERT,
    )
    db.add(alert)
    db.commit()
    db.refresh(alert)

    # 中/重度预警落库即生成教师任务（由通知流程统一触发）
    from app.services import crisis_service

    crisis_service._notify_crisis_alert(db, student.id, "moderate", alert.summary, alert.id)
    task = (
        db.query(TeacherTask)
        .filter(
            TeacherTask.teacher_id == teacher.id,
            TeacherTask.source_type == TaskSourceType.ALERT,
            TeacherTask.source_id == alert.id,
        )
        .first()
    )
    assert task is not None, "危机预警应自动生成教师任务"

    t_headers = _login(client, teacher)
    resp = api.post(
        f"/api/crisis/{alert.id}/intervene",
        json={
            "intervention_type": InterventionType.TALK.value,
            "intervention_note": "已约谈，持续跟进",
            "resolved": False,
        },
        headers=t_headers,
    )
    assert resp.status_code == 200, resp.text
    db.refresh(alert)
    assert alert.resolved is False
    assert alert.resolved_at is None, "持续跟进不能写闭环时间"

    hist = api.get(f"/api/crisis/{alert.id}/interventions", headers=t_headers)
    assert hist.status_code == 200, hist.text
    assert len(hist.json()) == 1
    assert hist.json()[0]["note"] == "已约谈，持续跟进"

    # 没有干预记录时不能直接闭环
    other = AIDialogSummary(
        student_id=student.id,
        summary="P0 测试预警：待登记",
        level=CrisisLevel.MILD,
        resolved=False,
        triage_status=AIDialogSummary.TRIAGE_ALERT,
    )
    db.add(other)
    db.commit()
    db.refresh(other)
    blocked = api.post(
        f"/api/crisis/{other.id}/resolve", json={"resolved": True}, headers=t_headers
    )
    assert blocked.status_code == 400, blocked.text

    done = api.post(
        f"/api/crisis/{alert.id}/resolve", json={"resolved": True}, headers=t_headers
    )
    assert done.status_code == 200, done.text
    db.refresh(alert)
    db.refresh(task)
    assert alert.resolved is True and alert.resolved_at is not None
    assert task.status == TaskStatus.DONE, "危机闭环应自动办结对应教师任务"


def test_proactive_action_state(client, api, login_token, make_user, db):
    student = make_user(UserRole.STUDENT)
    action = ProactiveAction(
        student_id=student.id,
        rule_code="p0_test",
        title="P0 提醒",
        content="这是一条测试提醒",
    )
    db.add(action)
    db.commit()
    db.refresh(action)

    s_headers = _login(client, student)
    listed = api.get("/api/proactive/actions", headers=s_headers)
    assert listed.status_code == 200, listed.text
    assert any(a["id"] == action.id for a in listed.json())

    read = api.post(f"/api/proactive/actions/{action.id}/read", headers=s_headers)
    assert read.status_code == 200, read.text
    db.refresh(action)
    assert action.status == ProactiveActionStatus.READ

    dismissed = api.post(f"/api/proactive/actions/{action.id}/dismiss", headers=s_headers)
    assert dismissed.status_code == 200, dismissed.text
    db.refresh(action)
    assert action.status == ProactiveActionStatus.DISMISSED
    assert action.acted_at is not None