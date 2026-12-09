"""学习资源：管理端维护 + 学生端分类浏览。"""
from app.models.user import UserRole


def test_admin_study_resource_crud_and_student_list(api, login_token):
    admin = login_token(UserRole.ADMIN)
    student = login_token(UserRole.STUDENT)

    created = api.post(
        "/api/admin/study-resources",
        json={
            "title": "P3 专业课程资料",
            "category": "专业课程",
            "resource_type": "link",
            "description": "课程配套资料",
            "link_url": "https://example.edu.cn/course/p3",
            "status": "published",
        },
        headers=admin["headers"],
    )
    assert created.status_code == 200, created.text
    row = created.json()
    assert student["user"].role == UserRole.STUDENT

    listed = api.get(
        "/api/resources/study",
        params={"category": "专业课程"},
        headers=student["headers"],
    )
    assert listed.status_code == 200, listed.text
    assert any(r["id"] == row["id"] and r["title"] == "P3 专业课程资料" for r in listed.json())

    # 学生不能调用管理端接口
    forbidden = api.post(
        "/api/admin/study-resources",
        json={
            "title": "越权资源",
            "category": "学习资料",
            "resource_type": "link",
            "link_url": "https://example.edu.cn/x",
        },
        headers=student["headers"],
    )
    assert forbidden.status_code == 403

    deleted = api.delete(f"/api/admin/study-resources/{row['id']}", headers=admin["headers"])
    assert deleted.status_code == 200, deleted.text
    after = api.get("/api/resources/study", headers=student["headers"])
    assert all(r["id"] != row["id"] for r in after.json())