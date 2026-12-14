"""培养方案与学分审计：课程名匹配、及格计分、重修去重、计划外、Excel 导入。"""
from app.models.academic import Grade
from app.models.curriculum import CurriculumPlan, CurriculumPlanItem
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


def _grade(db, student, course, score, gpa, credit, semester=CURRENT):
    db.add(Grade(
        student_id=student.id, course_name=course, score=score,
        credit=credit, gpa=gpa, semester=semester,
    ))
    db.commit()


def test_curriculum_audit_and_excel_import(api, client, db, make_user, login_token, academic_class):
    admin = login_token(UserRole.ADMIN)
    student = _student(db, make_user, academic_class)

    created = api.post(
        "/api/admin/curriculum/plans",
        json={
            "major_id": academic_class["major"].id,
            "enroll_year": 2024,
            "name": "2024级测试专业培养方案",
            "version": "v1",
            "total_credits": 14,
            "required_credits": 11,
            "elective_credits": 3,
        },
        headers=admin["headers"],
    )
    assert created.status_code == 200, created.text
    plan_id = created.json()["id"]

    items = [
        {"course_name": "高等数学(上)", "course_type": "required", "credit": 4, "suggested_term": 1},
        {"course_name": "数据结构", "course_type": "required", "credit": 4, "suggested_term": 3},
        {"course_name": "大学英语(1)", "course_type": "elective", "credit": 3, "suggested_term": 1},
        {"course_name": "线性代数", "course_type": "required", "credit": 3, "suggested_term": 2},
    ]
    for item in items:
        resp = api.post(
            f"/api/admin/curriculum/plans/{plan_id}/items",
            json=item,
            headers=admin["headers"],
        )
        assert resp.status_code == 200, resp.text

    published = api.post(
        f"/api/admin/curriculum/plans/{plan_id}/publish",
        headers=admin["headers"],
    )
    assert published.status_code == 200, published.text

    # 全角括号也应匹配；数据结构不及格；英语通过；体育是计划外
    _grade(db, student, "高等数学（上）", 85, 3.8, 4)
    _grade(db, student, "数据结构", 50, 0, 4)
    _grade(db, student, "大学英语(1)", 75, 3.0, 3)
    _grade(db, student, "线性代数", 45, 0, 3)
    _grade(db, student, "体育", 90, 4.0, 2)
    # 重修取最高分，不重复计学分
    _grade(db, student, "数据结构", 88, 3.8, 4, semester="2025-2026-2")

    headers = _login(client, student)
    audit = api.get("/api/academic/curriculum", headers=headers)
    assert audit.status_code == 200, audit.text
    body = audit.json()
    assert body["plan"]["id"] == plan_id
    assert body["summary"]["earned_credits"] == 11
    assert body["summary"]["required_credits"] == 14
    assert body["summary"]["missing_credits"] == 3
    assert body["summary"]["extra_credits"] == 2
    assert body["summary"]["completed_count"] == 3
    assert body["summary"]["total_count"] == 4
    assert body["summary"]["weighted_gpa"] is not None

    missing = {row["course_name"]: row for row in body["missing_items"]}
    assert missing["线性代数"]["status"] == "failed"
    all_items = {row["course_name"]: row for row in body["items"]}
    assert all_items["数据结构"]["status"] == "completed"  # 重修最高分通过
    assert body["extra_courses"][0]["course_name"] == "体育"

    # Excel/CSV 导入新增条目
    csv = (
        "课程名称,课程类型,学分,建议学期,课程代码,要求组\n"
        "操作系统,必修,4,4,CS301,专业核心\n"
    ).encode("utf-8-sig")
    imported = api.post(
        f"/api/admin/curriculum/plans/{plan_id}/items/import",
        files={"file": ("items.csv", csv, "text/csv")},
        headers=admin["headers"],
    )
    assert imported.status_code == 200, imported.text
    assert imported.json()["created"] == 1

    batch = api.get(
        f"/api/admin/curriculum/audit?major_id={academic_class['major'].id}&enroll_year=2024",
        headers=admin["headers"],
    )
    assert batch.status_code == 200, batch.text
    assert any(row["student_id"] == student.id for row in batch.json()["students"])

    db.query(CurriculumPlanItem).filter(CurriculumPlanItem.plan_id == plan_id).delete()
    db.query(CurriculumPlan).filter(CurriculumPlan.id == plan_id).delete()
    db.commit()


def test_no_plan_returns_empty(client, db, make_user, academic_class):
    student = _student(db, make_user, academic_class)
    headers = _login(client, student)
    audit = client.get("/api/academic/credit-audit", headers=headers)
    assert audit.status_code == 200, audit.text
    assert audit.json()["plan"] is None
    assert audit.json()["summary"]["required_credits"] == 0
