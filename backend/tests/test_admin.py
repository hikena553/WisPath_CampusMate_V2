"""管理端核心链路：学生管理权限 / 密码重置 / 账号启停。

教师端已下线，原教师账号创建/列表测试随之移除。
"""
from app.models.user import UserRole


def test_student_forbidden_on_admin_endpoints(api, login_token):
    """非管理员访问管理端接口一律 403 权限不足。"""
    login = login_token(UserRole.STUDENT)
    resp = api.get("/api/admin/students", headers=login["headers"])
    assert resp.status_code == 403
    assert resp.json()["detail"] == "权限不足"


def test_reset_password_unknown_user_404(api, login_token):
    login = login_token(UserRole.ADMIN)
    resp = api.post("/api/admin/reset-password/99999999", headers=login["headers"])
    assert resp.status_code == 404
    assert resp.json()["detail"] == "用户不存在"


def test_admin_can_disable_and_enable_student(api, login_token, make_user, db):
    admin = login_token(UserRole.ADMIN)
    student = make_user(UserRole.STUDENT, name="启停测试学生")
    resp = api.put(
        f"/api/admin/users/{student.id}/status",
        json={"is_active": False},
        headers=admin["headers"],
    )
    assert resp.status_code == 200, resp.text
    assert resp.json()["is_active"] is False

    db.refresh(student)
    assert student.is_active is False

    # 再启用，避免影响其他用例
    again = api.put(
        f"/api/admin/users/{student.id}/status",
        json={"is_active": True},
        headers=admin["headers"],
    )
    assert again.status_code == 200
    assert again.json()["is_active"] is True