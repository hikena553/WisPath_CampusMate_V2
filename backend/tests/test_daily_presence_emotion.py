"""每日上线出勤（上线即打卡）与情绪回收站（便签/已消化）的闭环测试"""
from urllib.parse import urlencode

from app.models.emotion import EmotionRecord
from app.models.plan import DailyPresence, PlanCheckin
from app.services.plan_streak import compute_streak, local_today


def test_first_request_creates_one_presence(api, login_token, db):
    """登录后第一个已登录请求写一条出勤；同日重复请求不重复写。"""
    login = login_token()
    user = login["user"]

    r1 = api.get("/api/plan/streak", headers=login["headers"])
    assert r1.status_code == 200, r1.text
    assert r1.json()["today_checked"] is True

    api.get("/api/plan/streak", headers=login["headers"])
    rows = db.query(DailyPresence).filter(DailyPresence.student_id == user.id).all()
    assert len(rows) == 1
    assert rows[0].check_date == local_today()


def test_presence_counts_toward_streak_without_plan(api, login_token, db):
    """没有学习计划也有连续天数；出勤不写任务打卡表、不产生学习时长。"""
    login = login_token()
    user = login["user"]

    api.get("/api/plan/streak", headers=login["headers"])
    streak = compute_streak(db, user.id)
    assert streak["today_checked"] is True
    assert streak["current"] >= 1
    assert db.query(PlanCheckin).filter(PlanCheckin.student_id == user.id).count() == 0


def test_emotion_note_resolve_and_stats(api, login_token, db):
    """情绪回收站：便签落库、可标记已消化、统计区分待消化/已消化。"""
    login = login_token()

    rec = api.post(
        "/api/emotions/record?" + urlencode({
            "emotion": "sad", "confidence": 1, "source": "shredder", "note": "今天有点累",
        }),
        headers=login["headers"],
    )
    assert rec.status_code == 200, rec.text
    rid = rec.json()["id"]

    hist = api.get("/api/emotions/history", headers=login["headers"]).json()
    item = next(x for x in hist if x["id"] == rid)
    assert item["note"] == "今天有点累"
    assert item["resolved_at"] is None

    ok = api.put(
        f"/api/emotions/{rid}/resolve", json={"resolved": True}, headers=login["headers"]
    )
    assert ok.status_code == 200, ok.text

    resolved = api.get(
        "/api/emotions/history", params={"status": "resolved"}, headers=login["headers"]
    ).json()
    assert any(x["id"] == rid and x["resolved_at"] for x in resolved)

    stats = api.get("/api/emotions/stats", headers=login["headers"]).json()
    assert stats["resolved"] >= 1
    assert stats["pending"] >= 0


def test_negative_emotion_included_in_stats(api, login_token, db):
    """AI 对话台账写入的 negative 也要有中文标签并计入统计。"""
    login = login_token()
    user = login["user"]
    db.add(EmotionRecord(
        user_id=user.id, emotion="negative", confidence=0.6,
        source="ai_dialog", note="对话中出现情绪信号",
    ))
    db.commit()

    stats = api.get("/api/emotions/stats", headers=login["headers"]).json()
    neg = next(b for b in stats["breakdown"] if b["emotion"] == "negative")
    assert neg["count"] == 1
    assert neg["label"] == "低落"
