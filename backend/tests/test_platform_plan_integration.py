"""外部平台接入与学生自建 + 计划任务进度/自测记录。"""
from app.models.external_platform import ExternalPlatform
from app.models.plan import PlanStatus, StudyPlan
from app.models.user import UserRole
from app.services.plan_streak import local_today


def _student(login_token):
    session = login_token(UserRole.STUDENT)
    return session["user"], session["headers"]


def _plan(db, student):
    plan = StudyPlan(
        student_id=student.id,
        title="平台接入测试计划",
        start_date=local_today(),
        status=PlanStatus.ACTIVE,
    )
    db.add(plan)
    db.commit()
    db.refresh(plan)
    return plan


def _platform(db, name="力扣 LeetCode") -> ExternalPlatform:
    row = db.query(ExternalPlatform).filter(
        ExternalPlatform.name == name,
        ExternalPlatform.owner_id.is_(None),
    ).first()
    assert row is not None, f"种子平台缺失: {name}"
    return row


def test_platform_validate_and_student_add(api, login_token, db):
    _, headers = _student(login_token)

    catalog = api.get("/api/platforms/catalog", headers=headers)
    assert catalog.status_code == 200
    keys = {row["key"] for row in catalog.json()["platforms"]}
    assert "leetcode" in keys and "icourse163" in keys

    ok = api.post(
        "/api/platforms/validate",
        json={"url": "https://www.leetcode.cn/problemset/"},
        headers=headers,
    )
    assert ok.status_code == 200
    body = ok.json()
    assert body["supported"] is True
    assert "count" in body["metrics"]
    assert body["normalized_url"] == "https://leetcode.cn/problemset/"

    bad = api.post("/api/platforms/validate", json={"url": "ftp://x"}, headers=headers)
    assert bad.status_code == 200
    assert bad.json()["supported"] is False

    unknown = api.post(
        "/api/platforms/validate",
        json={"url": "https://learn.example-course.test/"},
        headers=headers,
    )
    assert unknown.json()["supported"] is False
    assert unknown.json()["can_add_manual"] is True

    refused = api.post(
        "/api/platforms",
        json={"url": "https://learn.example-course.test/"},
        headers=headers,
    )
    assert refused.status_code == 400

    added = api.post(
        "/api/platforms",
        json={
            "url": "https://learn.example-course.test/",
            "name": "我的测试平台",
            "allow_manual": True,
        },
        headers=headers,
    )
    assert added.status_code == 200, added.text
    created = added.json()
    assert created["source"] == "student"
    assert created["is_custom"] is True
    assert set(created["metrics"]) >= {"minutes", "score"}

    mine = api.get("/api/platforms", headers=headers)
    assert any(row["id"] == created["id"] for row in mine.json())

    # 个人平台不能被其他学生使用
    _, other_headers = _student(login_token)
    other = api.post(
        "/api/study-room/sessions",
        json={
            "mode": "focus",
            "planned_minutes": 10,
            "actual_minutes": 10,
            "completed": True,
            "source": "external",
            "platform_id": created["id"],
        },
        headers=other_headers,
    )
    assert other.status_code == 404


def test_task_count_progress_and_auto_complete(api, login_token, db):
    student, headers = _student(login_token)
    plan = _plan(db, student)
    platform = _platform(db)

    created = api.post(
        "/api/plan/tasks",
        json={
            "plan_id": plan.id,
            "title": "刷两道力扣",
            "kind": "practice",
            "platform_id": platform.id,
            "metric": "count",
            "target_value": 2,
        },
        headers=headers,
    )
    assert created.status_code == 200, created.text
    task = created.json()
    assert task["kind"] == "practice"
    assert task["platform_name"] == "力扣 LeetCode"
    assert task["target_value"] == 2
    assert task["current_value"] == 0

    first = api.post(
        f"/api/plan/tasks/{task['id']}/records",
        json={"metric": "count", "value": 1, "note": "第一题"},
        headers=headers,
    )
    assert first.status_code == 200, first.text
    assert first.json()["task_done"] is False
    assert first.json()["current_value"] == 1

    second = api.post(
        f"/api/plan/tasks/{task['id']}/records",
        json={"metric": "count", "value": 1},
        headers=headers,
    )
    assert second.status_code == 200
    assert second.json()["task_done"] is True
    assert second.json()["current_value"] == 2
    assert second.json()["progress_pct"] == 100

    listed = api.get("/api/plan/tasks", headers=headers, params={"plan_id": plan.id})
    row = next(item for item in listed.json() if item["id"] == task["id"])
    assert row["status"] == "done"
    assert row["record_count"] == 2

    # 带任务记录的任务可正常删除（外键清理）
    removed = api.delete(f"/api/plan/tasks/{task['id']}", headers=headers)
    assert removed.status_code == 200, removed.text


def test_minutes_record_feeds_study_session_and_weekly(api, login_token, db):
    student, headers = _student(login_token)
    plan = _plan(db, student)
    platform = _platform(db)

    created = api.post(
        "/api/plan/tasks",
        json={
            "plan_id": plan.id,
            "title": "力扣专注 30 分钟",
            "kind": "study",
            "platform_id": platform.id,
            "metric": "minutes",
            "target_value": 30,
        },
        headers=headers,
    )
    task = created.json()

    rec = api.post(
        f"/api/plan/tasks/{task['id']}/records",
        json={"metric": "minutes", "value": 30},
        headers=headers,
    )
    assert rec.status_code == 200, rec.text
    assert rec.json()["current_value"] == 30
    assert rec.json()["task_done"] is True

    report = api.get("/api/plan/weekly-report", headers=headers)
    assert report.status_code == 200
    platforms = report.json()["platforms"]
    assert any(row["platform_id"] == platform.id and row["minutes"] >= 30 for row in platforms)


def test_study_session_minutes_auto_completes_task(api, login_token, db):
    student, headers = _student(login_token)
    plan = _plan(db, student)
    platform = _platform(db)

    created = api.post(
        "/api/plan/tasks",
        json={
            "plan_id": plan.id,
            "title": "番茄钟达标",
            "kind": "study",
            "platform_id": platform.id,
            "metric": "minutes",
            "target_value": 20,
        },
        headers=headers,
    )
    task = created.json()

    session = api.post(
        "/api/study-room/sessions",
        json={
            "mode": "focus",
            "task_title": "番茄钟达标",
            "planned_minutes": 20,
            "actual_minutes": 20,
            "completed": True,
            "source": "timer",
            "task_id": task["id"],
            "platform_id": platform.id,
        },
        headers=headers,
    )
    assert session.status_code == 200, session.text

    listed = api.get("/api/plan/tasks", headers=headers, params={"plan_id": plan.id})
    row = next(item for item in listed.json() if item["id"] == task["id"])
    assert row["current_value"] == 20
    assert row["status"] == "done"


def test_quiz_task_score_record(api, login_token, db):
    student, headers = _student(login_token)
    plan = _plan(db, student)

    created = api.post(
        "/api/plan/tasks",
        json={
            "plan_id": plan.id,
            "title": "阶段自测",
            "kind": "quiz",
            "metric": "score",
            "target_value": 80,
        },
        headers=headers,
    )
    task = created.json()

    low = api.post(
        f"/api/plan/tasks/{task['id']}/records",
        json={"metric": "score", "value": 70, "passed": False},
        headers=headers,
    )
    assert low.status_code == 200
    assert low.json()["task_done"] is False
    assert low.json()["current_value"] == 70

    high = api.post(
        f"/api/plan/tasks/{task['id']}/records",
        json={"metric": "score", "value": 86, "passed": True},
        headers=headers,
    )
    assert high.status_code == 200
    assert high.json()["task_done"] is True
    assert high.json()["current_value"] == 86
    assert high.json()["progress_pct"] == 100
