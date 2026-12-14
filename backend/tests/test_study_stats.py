"""学习统计：打卡与专注分开、周报合并、连击含专注、平台补录。"""
from datetime import date, timedelta

from app.models.external_platform import ExternalPlatform
from app.models.plan import PlanCheckin, PlanStatus, PlanTask, StudyPlan
from app.models.study_session import StudySession
from app.models.user import UserRole
from app.services.plan_streak import compute_streak, local_today
from app.services.study_stats import summarize_week

CSRF_HEADER = {"X-Requested-With": "XMLHttpRequest"}


def _login(client, user) -> dict:
    resp = client.post(
        "/api/auth/login",
        json={"username": user.username, "password": "TestPass123"},
        headers=CSRF_HEADER,
    )
    assert resp.status_code == 200, resp.text
    return {"Authorization": f"Bearer {resp.json()['access_token']}"}


def _student(db, make_user):
    student = make_user(UserRole.STUDENT)
    db.commit()
    db.refresh(student)
    return student


def test_weekly_report_focus_checkin_and_streak(db, make_user):
    student = _student(db, make_user)
    today = local_today()
    plan = StudyPlan(
        student_id=student.id,
        title="周报测试计划",
        start_date=today,
        status=PlanStatus.ACTIVE,
    )
    db.add(plan)
    db.commit()
    db.refresh(plan)

    db.add(StudySession(
        student_id=student.id,
        mode="focus",
        task_title="数学",
        planned_minutes=25,
        actual_minutes=25,
        completed=True,
        study_date=today,
        tag="数学",
    ))
    db.add(PlanCheckin(
        student_id=student.id,
        plan_id=plan.id,
        check_date=today,
        minutes=30,
        source="manual",
    ))
    db.commit()

    report = summarize_week(db, student.id, today - timedelta(days=6), today)
    assert report["focus_minutes"] == 25
    assert report["focus_sessions"] == 1
    assert report["checkin_minutes"] == 30
    assert report["learning_minutes"] == 30  # 按天取 max，不重复相加
    assert report["active_days"] == 1
    assert report["by_day"][-1]["focus_minutes"] == 25
    assert report["by_day"][-1]["learning_minutes"] == 30
    assert any(row["tag"] == "数学" for row in report["tags"])

    streak = compute_streak(db, student.id, today)
    assert streak["today_checked"] is True
    assert streak["current"] >= 1

    # 清理手工写入的计划打卡（计划 id=1 可能不存在，避免残留）
    db.query(PlanCheckin).filter(PlanCheckin.student_id == student.id).delete()
    db.query(StudySession).filter(StudySession.student_id == student.id).delete()
    db.query(StudyPlan).filter(StudyPlan.id == plan.id).delete()
    db.commit()


def test_study_session_idempotency_and_task_link(api, client, db, make_user):
    student = _student(db, make_user)
    plan = StudyPlan(
        student_id=student.id,
        title="测试计划",
        start_date=local_today(),
        status=PlanStatus.ACTIVE,
    )
    db.add(plan)
    db.commit()
    db.refresh(plan)
    task = PlanTask(
        plan_id=plan.id,
        title="测试任务",
        due_date=local_today(),
        estimated_minutes=30,
        tags="数学",
    )
    db.add(task)
    db.commit()
    db.refresh(task)

    headers = _login(client, student)
    payload = {
        "mode": "focus",
        "task_title": "测试任务",
        "planned_minutes": 30,
        "actual_minutes": 30,
        "completed": True,
        "plan_id": plan.id,
        "task_id": task.id,
        "tag": "数学",
        "client_session_id": "test-session-001",
    }
    first = api.post("/api/study-room/sessions", json=payload, headers=headers)
    assert first.status_code == 200, first.text
    second = api.post("/api/study-room/sessions", json=payload, headers=headers)
    assert second.status_code == 200, second.text
    assert first.json()["id"] == second.json()["id"]
    assert db.query(StudySession).filter(
        StudySession.student_id == student.id,
        StudySession.client_session_id == "test-session-001",
    ).count() == 1

    today = api.get("/api/plan/today", headers=headers)
    assert today.status_code == 200, today.text
    assert any(row["task_id"] == task.id and row["focus_minutes_today"] == 30 for row in today.json())

    db.query(PlanTask).filter(PlanTask.id == task.id).delete()
    db.query(StudyPlan).filter(StudyPlan.id == plan.id).delete()
    db.commit()


def test_external_platform_manual_record(api, client, db, make_user, login_token):
    student = _student(db, make_user)
    platform = ExternalPlatform(
        name="测试外部平台",
        category="coding",
        deep_link="https://example.com/learn",
        enabled=True,
        requires_login=False,
    )
    db.add(platform)
    db.commit()
    db.refresh(platform)

    headers = _login(client, student)
    yesterday = (local_today() - timedelta(days=1)).isoformat()
    created = api.post(
        "/api/study-room/sessions",
        json={
            "mode": "focus",
            "task_title": "力扣每日一题",
            "planned_minutes": 40,
            "actual_minutes": 40,
            "completed": True,
            "study_date": yesterday,
            "source": "external",
            "platform_id": platform.id,
            "tag": "算法",
        },
        headers=headers,
    )
    assert created.status_code == 200, created.text
    assert created.json()["source"] == "external"
    assert created.json()["platform_id"] == platform.id

    report = api.get("/api/plan/weekly-report", headers=headers)
    assert report.status_code == 200, report.text
    assert report.json()["external_minutes"] >= 40
    assert any(row["platform_id"] == platform.id for row in report.json()["platforms"])

    admin = login_token(UserRole.ADMIN)
    listed = api.get("/api/admin/platforms", headers=admin["headers"])
    assert listed.status_code == 200
    assert any(row["id"] == platform.id for row in listed.json())

    db.query(StudySession).filter(StudySession.student_id == student.id).delete()
    db.query(ExternalPlatform).filter(ExternalPlatform.id == platform.id).delete()
    db.commit()
