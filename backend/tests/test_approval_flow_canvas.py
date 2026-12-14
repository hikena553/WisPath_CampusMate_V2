"""审批流程画布：节点坐标持久化 + 多级流程真正驱动审批引擎。"""
from app.models.approval import (
    ApprovalFlow,
    ApprovalFlowNode,
    ApprovalInstance,
    ApprovalStep,
)
from app.models.user import UserRole


def test_flow_positions_and_multilevel_engine(client, login_token, db, make_user):
    admin = login_token(UserRole.ADMIN)
    student = make_user(role=UserRole.STUDENT)
    headers = {**admin["headers"], "X-Requested-With": "XMLHttpRequest"}
    business_id = 987654

    payload = {
        "name": "画布两级流程",
        "enabled": True,
        "nodes": [
            {
                "seq": 1, "name": "第一级审批", "approver_type": "admin", "mode": "any",
                "pos_x": 80, "pos_y": 160,
            },
            {
                "seq": 2, "name": "第二级审批", "approver_type": "admin", "mode": "any",
                "pos_x": 300, "pos_y": 160,
            },
        ],
    }
    saved = client.put("/api/approval/flows/schedule", json=payload, headers=headers)
    assert saved.status_code == 200, saved.text

    flows = client.get("/api/approval/flows", headers=headers).json()
    flow = next(f for f in flows if f["business_type"] == "schedule")
    assert [(n["pos_x"], n["pos_y"]) for n in flow["nodes"]] == [(80, 160), (300, 160)]

    from app.services import approval_engine

    try:
        # 第一级：不应直接结束
        first = approval_engine.act(
            db,
            business_type="schedule",
            business_id=business_id,
            applicant_id=student.id,
            user=admin["user"],
            action="approve",
        )
        assert first["final"] is False
        assert "下一级" in first["message"]
        instance = (
            db.query(ApprovalInstance)
            .filter(
                ApprovalInstance.business_type == "schedule",
                ApprovalInstance.business_id == business_id,
            )
            .first()
        )
        assert instance is not None
        assert instance.current_seq == 2

        # 第二级：流程结束
        second = approval_engine.act(
            db,
            business_type="schedule",
            business_id=business_id,
            applicant_id=student.id,
            user=admin["user"],
            action="approve",
        )
        assert second["final"] is True
        assert second["status"] == "approved"
        db.refresh(instance)
        assert instance.status == "approved"
    finally:
        instance = (
            db.query(ApprovalInstance)
            .filter(
                ApprovalInstance.business_type == "schedule",
                ApprovalInstance.business_id == business_id,
            )
            .first()
        )
        if instance:
            db.query(ApprovalStep).filter(
                ApprovalStep.instance_id == instance.id
            ).delete()
            db.delete(instance)
        flow = (
            db.query(ApprovalFlow)
            .filter(ApprovalFlow.business_type == "schedule")
            .first()
        )
        if flow:
            db.query(ApprovalFlowNode).filter(
                ApprovalFlowNode.flow_id == flow.id
            ).delete()
            db.delete(flow)
        db.commit()


def test_flow_edit_versions_keep_inflight_instance_on_old_flow(
    client, login_token, db, make_user
):
    """已有审批实例时保存新流程：旧流程保留给在途实例，新申请使用新版本。"""
    admin = login_token(UserRole.ADMIN)
    student = make_user(role=UserRole.STUDENT)
    headers = {**admin["headers"], "X-Requested-With": "XMLHttpRequest"}
    business_id = 987655

    def save(name: str, nodes: list[dict]):
        return client.put(
            "/api/approval/flows/schedule",
            json={"name": name, "enabled": True, "nodes": nodes},
            headers=headers,
        )

    first = save("旧版两级流程", [
        {"seq": 1, "name": "第一级", "approver_type": "admin", "mode": "any",
         "pos_x": 180, "pos_y": 160},
        {"seq": 2, "name": "第二级", "approver_type": "admin", "mode": "any",
         "pos_x": 400, "pos_y": 160},
    ])
    assert first.status_code == 200, first.text

    from app.services import approval_engine

    try:
        # 先在旧流程上走一级，产生在途实例
        step1 = approval_engine.act(
            db,
            business_type="schedule",
            business_id=business_id,
            applicant_id=student.id,
            user=admin["user"],
            action="approve",
        )
        assert step1["final"] is False

        instance = (
            db.query(ApprovalInstance)
            .filter(
                ApprovalInstance.business_type == "schedule",
                ApprovalInstance.business_id == business_id,
            )
            .first()
        )
        assert instance is not None
        old_flow_id = instance.flow_id

        # 保存新版单级流程
        second = save("新版单级流程", [
            {"seq": 1, "name": "合并审批", "approver_type": "admin", "mode": "any",
             "pos_x": 180, "pos_y": 220},
        ])
        assert second.status_code == 200, second.text
        assert second.json()["versioned"] is True

        # 管理端只看到最新版本
        flows = client.get("/api/approval/flows", headers=headers).json()
        schedule = next(f for f in flows if f["business_type"] == "schedule")
        assert schedule["name"] == "新版单级流程"
        assert len(schedule["nodes"]) == 1
        assert schedule["nodes"][0]["pos_y"] == 220

        # 旧流程仍在，且在途实例继续指向旧流程
        db.expire_all()
        old_flow = db.get(ApprovalFlow, old_flow_id)
        assert old_flow is not None
        assert old_flow.enabled is False
        assert (
            db.query(ApprovalFlowNode)
            .filter(ApprovalFlowNode.flow_id == old_flow_id)
            .count()
            == 2
        )
        db.refresh(instance)
        assert instance.flow_id == old_flow_id
        assert instance.current_seq == 2

        # 在途实例仍能按旧流程完成第二级
        step2 = approval_engine.act(
            db,
            business_type="schedule",
            business_id=business_id,
            applicant_id=student.id,
            user=admin["user"],
            action="approve",
        )
        assert step2["final"] is True
        assert step2["status"] == "approved"
    finally:
        instance = (
            db.query(ApprovalInstance)
            .filter(
                ApprovalInstance.business_type == "schedule",
                ApprovalInstance.business_id == business_id,
            )
            .first()
        )
        if instance:
            db.query(ApprovalStep).filter(
                ApprovalStep.instance_id == instance.id
            ).delete()
            db.delete(instance)
        flows = (
            db.query(ApprovalFlow)
            .filter(ApprovalFlow.business_type == "schedule")
            .all()
        )
        for flow in flows:
            db.query(ApprovalFlowNode).filter(
                ApprovalFlowNode.flow_id == flow.id
            ).delete()
            db.delete(flow)
        db.commit()