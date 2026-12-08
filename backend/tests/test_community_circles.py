"""贴吧式学习圈子：创建/加入/圈内发帖/退出。"""
import uuid

from app.models.user import UserRole


def test_circle_create_join_post_and_leave(api, login_token):
    owner = login_token(UserRole.STUDENT)
    member = login_token(UserRole.STUDENT)
    name = f"P2圈子{uuid.uuid4().hex[:6]}"

    created = api.post(
        "/api/community/circles",
        json={"name": name, "description": "P2 圈子测试", "category": "学习"},
        headers=owner["headers"],
    )
    assert created.status_code == 200, created.text
    circle = created.json()
    assert circle["joined"] is True and circle["is_owner"] is True
    assert circle["member_count"] == 1

    listed = api.get("/api/community/circles", headers=member["headers"])
    assert listed.status_code == 200, listed.text
    assert any(c["id"] == circle["id"] for c in listed.json())

    joined = api.post(f"/api/community/circles/{circle['id']}/join", headers=member["headers"])
    assert joined.status_code == 200, joined.text
    assert joined.json()["joined"] is True
    assert joined.json()["member_count"] == 2

    post = api.post(
        "/api/community/posts",
        json={
            "category": "分享",
            "title": "圈子测试帖",
            "content": "这是一条圈内学习动态",
            "circle_id": circle["id"],
        },
        headers=member["headers"],
    )
    assert post.status_code == 200, post.text
    assert post.json()["circle_id"] == circle["id"]
    assert post.json()["circle_name"] == name

    feed = api.get(
        "/api/community/posts",
        params={"circle_id": circle["id"]},
        headers=member["headers"],
    )
    assert feed.status_code == 200, feed.text
    assert any(p["title"] == "圈子测试帖" for p in feed.json())

    owner_leave = api.delete(f"/api/community/circles/{circle['id']}/join", headers=owner["headers"])
    assert owner_leave.status_code == 400

    member_leave = api.delete(f"/api/community/circles/{circle['id']}/join", headers=member["headers"])
    assert member_leave.status_code == 200, member_leave.text
    assert member_leave.json()["joined"] is False