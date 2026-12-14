"""心理关怀台账：风险分层、处理进度、打卡/情绪详情与 AI 关怀指令。"""
from datetime import date, datetime

from app.models.care_center import CareEvent
from app.models.crisis import AIDialogSummary, CrisisLevel
from app.models.emotion import EmotionRecord
from app.models.notification import Notification
from app.models.plan import PlanCheckin, StudyPlan
from app.models.proactive import ProactiveAction
from app.models.profile import StudentProfileSnapshot
from app.models.user import UserRole


def test_care_psychology_overview_detail_and_ai_care(client, login_token, db, make_user):
    admin = login_token(UserRole.ADMIN)
    student = make_user(role=UserRole.STUDENT)
    student.class_name = "2024级心理台账测试班"
    headers = {**admin["headers"], "X-Requested-With": "XMLHttpRequest"}
    today = date.today()

    snapshot = StudentProfileSnapshot(
        student_id=student.id,
        snapshot_date=today,
        academic_score=55,
        psychological_risk=82,
        engagement_score=45,
        growth_score=50,
        overall_risk=76,
        behavioral_patterns={},
        key_insights=["测试高风险画像"],
    )
    alert = AIDialogSummary(
        student_id=student.id,
        summary="测试预警：近期情绪持续低落",
        level=CrisisLevel.SEVERE,
        resolved=False,
        created_at=datetime.now(),
    )
    plan = StudyPlan(
        student_id=student.id,
        title="心理台账测试计划",
        start_date=today,
    )
    db.add_all([snapshot, alert, plan])
    db.flush()
    checkin = PlanCheckin(
        student_id=student.id,
        plan_id=plan.id,
        check_date=today,
        minutes=45,
        note="完成一次专注学习",
    )
    emotion = EmotionRecord(
        user_id=student.id,
        emotion="sad",
        confidence=0.9,
        source="manual",
    )
    db.add_all([checkin, emotion])
    db.commit()
    db.refresh(alert)

    try:
        overview = client.get(
            "/api/care-center/psychology/overview",
            headers=headers,
            params={"keyword": "心理台账测试"},
        )
        assert overview.status_code == 200, overview.text
        body = overview.json()
        row = next(r for r in body["students"] if r["student_id"] == student.id)
        assert row["risk_level"] == "severe"
        assert row["risk_label"] == "高危"
        assert row["process_stage"] == "pending_intervention"
        assert row["process_label"] == "待干预"
        assert row["checkin_7d"] == 1
        assert row["last_emotion"] == "sad"

        detail = client.get(
            f"/api/care-center/psychology/students/{student.id}",
            headers=headers,
        )
        assert detail.status_code == 200, detail.text
        data = detail.json()
        assert data["risk"]["level"] == "severe"
        assert len(data["checkins"]) == 1
        assert len(data["emotions"]) == 1
        assert data["emotions"][0]["emotion"] == "sad"
        assert data["process"]["stage"] == "pending_intervention"
        assert data["process"]["alert_id"] == alert.id
        assert any(step["key"] == "assess" and step["done"] for step in data["process"]["steps"])

        cared = client.post(
            f"/api/care-center/psychology/students/{student.id}/ai-care",
            json={"instruction": "最近考试压力大，记得照顾好自己", "tone": "warm"},
            headers=headers,
        )
        assert cared.status_code == 200, cared.text
        result = cared.json()
        assert "最近考试压力大" in result["content"]
        assert result["event_id"] and result["notification_id"] and result["proactive_id"]

        db.expire_all()
        event = db.get(CareEvent, result["event_id"])
        assert event is not None and event.title.startswith("AI 关怀指令")
        notification = db.get(Notification, result["notification_id"])
        assert notification is not None and notification.user_id == student.id
        action = db.get(ProactiveAction, result["proactive_id"])
        assert action is not None and action.rule_code == "admin_ai_care"
    finally:
        # 清理 AI 关怀产生的数据 + 测试画像/预警/打卡/情绪
        for event in db.query(CareEvent).filter(CareEvent.student_id == student.id).all():
            for action in db.query(ProactiveAction).filter(
                ProactiveAction.student_id == student.id
            ).all():
                db.delete(action)
            for notif in db.query(Notification).filter(
                Notification.user_id == student.id
            ).all():
                db.delete(notif)
            db.delete(event)
        db.query(EmotionRecord).filter(EmotionRecord.user_id == student.id).delete()
        db.query(PlanCheckin).filter(PlanCheckin.student_id == student.id).delete()
        db.query(StudyPlan).filter(StudyPlan.student_id == student.id).delete()
        db.query(AIDialogSummary).filter(AIDialogSummary.student_id == student.id).delete()
        db.query(StudentProfileSnapshot).filter(
            StudentProfileSnapshot.student_id == student.id
        ).delete()
        db.commit()