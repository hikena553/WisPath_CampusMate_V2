"""AI 关怀助手：表扬/家访建议、求助分诊闭环与 CSV 导出。"""
from datetime import date

from app.models.care_center import CareEvent
from app.models.crisis import AIDialogSummary, CrisisLevel
from app.models.help_request import HelpRequest
from app.models.notification import Notification
from app.models.profile import StudentProfileSnapshot
from app.models.user import UserRole


def _headers(token: dict) -> dict:
    return {**token["headers"], "X-Requested-With": "XMLHttpRequest"}


def test_care_ai_suggestions_help_triage_and_export(client, login_token, db, make_user):
    admin = login_token(UserRole.ADMIN)
    student = make_user(role=UserRole.STUDENT)
    headers = _headers(admin)

    snapshot = StudentProfileSnapshot(
        student_id=student.id,
        snapshot_date=date.today(),
        academic_score=50,
        psychological_risk=85,
        engagement_score=40,
        growth_score=45,
        overall_risk=78,
        behavioral_patterns={},
        key_insights=["测试高风险"],
    )
    alert = AIDialogSummary(
        student_id=student.id,
        summary="测试预警：近期情绪持续低落",
        level=CrisisLevel.SEVERE,
        resolved=False,
    )
    db.add_all([snapshot, alert])
    db.commit()

    help_mild = HelpRequest(
        student_id=student.id,
        category="academic",
        content="作业不会写，想要一些学习建议",
    )
    help_severe = HelpRequest(
        student_id=student.id,
        category="mental",
        content="我不想活了，感觉撑不下去",
    )
    db.add_all([help_mild, help_severe])
    db.commit()
    db.refresh(help_mild)
    db.refresh(help_severe)

    try:
        praise = client.get(
            f"/api/care-center/ai/praise-suggestion/{student.id}", headers=headers
        )
        assert praise.status_code == 200, praise.text
        p = praise.json()
        assert p["risk_level"] == "severe"
        assert p["badge_name"]
        assert p["reason"]
        assert p["basis"]

        visit = client.get(
            f"/api/care-center/ai/visit-suggestion/{student.id}", headers=headers
        )
        assert visit.status_code == 200, visit.text
        v = visit.json()
        assert v["method"] == "school"
        assert "预警" in v["content"]
        assert v["follow_up"]

        mild = client.post(
            f"/api/help-requests/{help_mild.id}/ai-handle", headers=headers
        )
        assert mild.status_code == 200, mild.text
        mild_body = mild.json()
        assert mild_body["ai_level"] == "mild"
        assert mild_body["required_human"] is False
        assert mild_body["request"]["ai_handled"] is True
        assert mild_body["request"]["status"] == "resolved"
        assert mild_body["reply"]

        severe = client.post(
            f"/api/help-requests/{help_severe.id}/ai-handle", headers=headers
        )
        assert severe.status_code == 200, severe.text
        severe_body = severe.json()
        assert severe_body["ai_level"] == "severe"
        assert severe_body["required_human"] is True
        assert severe_body["request"]["ai_handled"] is False
        assert severe_body["request"]["status"] == "processing"

        db.expire_all()
        assert (
            db.query(AIDialogSummary)
            .filter(
                AIDialogSummary.student_id == student.id,
                AIDialogSummary.judge_reason == "help_request_ai",
            )
            .count()
            >= 1
        )
        assert (
            db.query(CareEvent)
            .filter(
                CareEvent.student_id == student.id,
                CareEvent.title.like("AI 求助分诊%"),
            )
            .count()
            >= 1
        )

        export = client.get("/api/care-center/export/help.csv", headers=headers)
        assert export.status_code == 200, export.text
        assert "text/csv" in export.headers.get("content-type", "")
        text = export.content.decode("utf-8-sig")
        assert "AI等级" in text
        assert "学业困扰" in text
    finally:
        db.query(Notification).filter(Notification.user_id == student.id).delete()
        db.query(CareEvent).filter(CareEvent.student_id == student.id).delete()
        db.query(AIDialogSummary).filter(AIDialogSummary.student_id == student.id).delete()
        db.query(HelpRequest).filter(HelpRequest.student_id == student.id).delete()
        db.query(StudentProfileSnapshot).filter(
            StudentProfileSnapshot.student_id == student.id
        ).delete()
        db.commit()