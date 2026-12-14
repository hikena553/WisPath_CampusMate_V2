"""管理端统一内容列表：学习资源 + 外部资讯聚合、类型筛选与权限。"""
import uuid

from app.models.feed import ExternalFeedItem
from app.models.study_resource import StudyResource
from app.models.user import UserRole


def test_admin_contents_unifies_study_and_feed(api, login_token, db):
    admin = login_token(UserRole.ADMIN)
    suffix = uuid.uuid4().hex[:8]
    study = StudyResource(
        title=f"统一内容测试资源-{suffix}",
        category="学习资料",
        resource_type="link",
        link_url=f"https://example.com/study/{suffix}",
        status="published",
    )
    feed = ExternalFeedItem(
        source_type="news",
        feed_key="test-unified",
        title=f"统一内容测试资讯-{suffix}",
        link=f"https://example.com/feed/{suffix}",
        review_status="approved",
    )
    db.add_all([study, feed])
    db.commit()
    db.refresh(study)
    db.refresh(feed)

    try:
        resp = api.get(
            "/api/admin/contents",
            headers=admin["headers"],
            params={"q": "统一内容测试", "page_size": 50},
        )
        assert resp.status_code == 200, resp.text
        body = resp.json()
        by_title = {item["title"]: item for item in body["items"]}
        assert study.title in by_title and feed.title in by_title
        assert by_title[study.title]["content_type"] == "study"
        assert by_title[study.title]["category_label"] == "学习资料"
        assert by_title[study.title]["status_label"] == "已发布"
        assert by_title[feed.title]["content_type"] == "feed"
        assert by_title[feed.title]["category_label"] == "时政要闻"
        assert by_title[feed.title]["status_label"] == "已通过"

        study_only = api.get(
            "/api/admin/contents",
            headers=admin["headers"],
            params={"content_type": "study", "q": "统一内容测试", "page_size": 50},
        ).json()
        assert study_only["total"] == 1
        assert study_only["items"][0]["id"] == study.id

        feed_only = api.get(
            "/api/admin/contents",
            headers=admin["headers"],
            params={"content_type": "feed", "q": "统一内容测试", "page_size": 50},
        ).json()
        assert feed_only["total"] == 1
        assert feed_only["items"][0]["id"] == feed.id
    finally:
        db.delete(study)
        db.delete(feed)
        db.commit()


def test_admin_contents_requires_admin(api, login_token):
    student = login_token(UserRole.STUDENT)
    resp = api.get("/api/admin/contents", headers=student["headers"])
    assert resp.status_code == 403


def test_admin_contents_summary_generation(api, login_token, db, monkeypatch):
    """外部资讯缺摘要时按需提取，清洗 HTML 并截到约 300 字后缓存。"""
    admin = login_token(UserRole.ADMIN)
    feed = ExternalFeedItem(
        source_type="news",
        feed_key="test-summary",
        title="摘要生成测试资讯",
        link="https://example.com/summary-test",
        summary="<img src=x> 太短的旧摘要",
    )
    db.add(feed)
    db.commit()
    db.refresh(feed)

    try:
        monkeypatch.setattr(
            "app.api.admin.contents.build_summary",
            lambda url: "这是一段用于测试约三百字摘要的正文内容。" * 30,
        )
        resp = api.post(
            f"/api/admin/contents/feed/{feed.id}/summary",
            headers=admin["headers"],
        )
        assert resp.status_code == 200, resp.text
        body = resp.json()
        assert body["cached"] is False
        assert "<img" not in body["summary"]
        assert 280 <= len(body["summary"]) <= 302

        db.refresh(feed)
        assert feed.summary and len(feed.summary) <= 302

        again = api.post(
            f"/api/admin/contents/feed/{feed.id}/summary",
            headers=admin["headers"],
        ).json()
        assert again["cached"] is True
        assert again["summary"] == body["summary"]

        bad = api.post(
            "/api/admin/contents/study/1/summary",
            headers=admin["headers"],
        )
        assert bad.status_code == 400
    finally:
        db.delete(feed)
        db.commit()