"""P1 引擎回归：RAG 引用落库 + 通用多级审批。"""
from app.models.agent_audit import MessageCitation
from app.models.approval import ApprovalFlow, ApprovalFlowNode, ApprovalInstance
from app.models.conversation import Conversation, ConversationMessage
from app.models.knowledge import KnowledgeItem
from app.models.learning_event import LearningEvent
from datetime import date

from app.models.plan import PlanStatus, PlanTask, StudyPlan
from app.models.user import UserRole
from app.services import agent_service, approval_engine


def test_rag_citations_are_saved_with_message(db, make_user):
    user = make_user(UserRole.STUDENT)
    item = KnowledgeItem(
        category="P1测试",
        question="P1引用测试：校园网如何报修？",
        answer="在办事服务中提交网络报修工单。",
        tags="报修,校园网",
    )
    db.add(item)
    db.commit()

    context, citations = agent_service.build_context_with_citations("P1引用测试 校园网报修", user, db)
    assert context and citations
    assert any(c["source_type"] == "qa" and c["source_id"] == item.id for c in citations)

    conv = Conversation(user_id=user.id, title="新对话")
    db.add(conv)
    db.commit()
    db.refresh(conv)
    agent_service._save_assistant_response(
        conv.id, "请在办事服务提交报修。", "校园网怎么报修", user, "", citations
    )
    msg = db.query(ConversationMessage).filter(
        ConversationMessage.conversation_id == conv.id
    ).order_by(ConversationMessage.id.desc()).first()
    assert msg is not None
    saved = db.query(MessageCitation).filter(MessageCitation.message_id == msg.id).all()
    assert saved and any(c.source_type == "qa" and c.source_id == item.id for c in saved)


def test_plan_checkin_emits_learning_event_and_weekly_report(api, login_token, db):
    login = login_token(UserRole.STUDENT)
    user = login["user"]
    plan = StudyPlan(
        student_id=user.id,
        title="P1 周报测试计划",
        start_date=date(2026, 12, 1),
        end_date=date(2026, 12, 31),
        status=PlanStatus.ACTIVE,
    )
    db.add(plan)
    db.commit()
    db.refresh(plan)

    resp = api.post(
        "/api/plan/checkin",
        json={"plan_id": plan.id, "task_id": None, "minutes": 45, "note": "P1测试打卡"},
        headers=login["headers"],
    )
    assert resp.status_code == 200, resp.text
    assert db.query(LearningEvent).filter(
        LearningEvent.actor_id == user.id,
        LearningEvent.verb == "plan.checkin",
    ).count() >= 1

    report = api.get("/api/plan/weekly-report", headers=login["headers"])
    assert report.status_code == 200, report.text
    body = report.json()
    assert body["checkin_count"] >= 1
    assert body["minutes"] >= 45
    assert len(body["by_day"]) == 7


def test_multi_level_approval_engine(db, make_user):
    teacher = make_user(UserRole.TEACHER)
    admin = make_user(UserRole.ADMIN)
    student = make_user(UserRole.STUDENT, tutor_id=teacher.id)

    flow = ApprovalFlow(business_type="p1_multi", name="P1 多级测试", enabled=True)
    db.add(flow)
    db.commit()
    db.refresh(flow)
    db.add_all([
        ApprovalFlowNode(flow_id=flow.id, seq=1, name="导师审批", approver_type="tutor", mode="any"),
        ApprovalFlowNode(flow_id=flow.id, seq=2, name="管理员审批", approver_type="admin", mode="any"),
    ])
    db.commit()

    instance = approval_engine.start(db, "p1_multi", 900001, student.id)
    assert instance.status == "pending"
    first = approval_engine.act(
        db,
        business_type="p1_multi",
        business_id=900001,
        applicant_id=student.id,
        user=teacher,
        action="approve",
        comment="导师同意",
    )
    assert first["status"] == "pending" and not first["final"]
    second = approval_engine.act(
        db,
        business_type="p1_multi",
        business_id=900001,
        applicant_id=student.id,
        user=admin,
        action="approve",
        comment="管理员同意",
    )
    assert second["status"] == "approved" and second["final"]
    db.refresh(instance)
    assert instance.status == "approved"
    assert instance.current_seq == 2