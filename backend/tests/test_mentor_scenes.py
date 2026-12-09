"""AI 导师场景配置：默认场景、管理端 CRUD、提示词版本、学生端只读。"""
import uuid

from app.models.user import UserRole


def test_mentor_scene_crud_and_versions(api, login_token):
    admin = login_token(UserRole.ADMIN)
    student = login_token(UserRole.STUDENT)

    defaults = api.get("/api/mentor/scenes", headers=student["headers"])
    assert defaults.status_code == 200, defaults.text
    assert len(defaults.json()) >= 4

    key = f"scene_{uuid.uuid4().hex[:6]}"
    created = api.post(
        "/api/admin/mentor/scenes",
        json={
            "key": key,
            "title": "测试导师场景",
            "description": "P3 测试",
            "glyph": "测",
            "prompt": "请结合我的画像给出建议。",
            "knowledge_categories": "学习方法,就业政策",
            "enabled": True,
            "sort_order": 99,
        },
        headers=admin["headers"],
    )
    assert created.status_code == 200, created.text
    scene = created.json()
    assert scene["version"] == 1

    visible = api.get("/api/mentor/scenes", headers=student["headers"])
    assert any(s["key"] == key for s in visible.json())

    updated = api.put(
        f"/api/admin/mentor/scenes/{scene['id']}",
        json={
            "key": key,
            "title": "测试导师场景",
            "description": "P3 测试更新",
            "glyph": "测",
            "prompt": "请结合我的画像给出更具体的建议。",
            "knowledge_categories": "学习方法",
            "enabled": True,
            "sort_order": 99,
        },
        headers=admin["headers"],
    )
    assert updated.status_code == 200, updated.text
    assert updated.json()["version"] == 2

    versions = api.get(
        f"/api/admin/mentor/scenes/{scene['id']}/versions", headers=admin["headers"]
    )
    assert versions.status_code == 200, versions.text
    assert [v["version"] for v in versions.json()] == [2, 1]

    deleted = api.delete(
        f"/api/admin/mentor/scenes/{scene['id']}", headers=admin["headers"]
    )
    assert deleted.status_code == 200, deleted.text
    after = api.get("/api/mentor/scenes", headers=student["headers"])
    assert all(s["key"] != key for s in after.json())