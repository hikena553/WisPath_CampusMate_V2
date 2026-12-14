"""匿名问卷：学生/分院目标、量化评分、匿名约束与小样本保护。"""
from app.models.academic import College
from app.models.peer_survey import PeerSurveyResponse
from app.models.user import UserRole


def _login(client, user) -> dict:
    resp = client.post(
        "/api/auth/login",
        json={"username": user.username, "password": "TestPass123"},
        headers={"X-Requested-With": "XMLHttpRequest"},
    )
    assert resp.status_code == 200, resp.text
    return {"Authorization": f"Bearer {resp.json()['access_token']}"}


QUESTIONS = [
    {"key": "attitude", "label": "学习态度", "max": 5},
    {"key": "teamwork", "label": "协作沟通", "max": 5},
]


def _create_open_survey(api, headers, target_student_id, title="2026 学生综合表现评价"):
    resp = api.post(
        "/api/peer-surveys",
        json={
            "title": title,
            "target_type": "student",
            "target_scope": "student",
            "target_id": target_student_id,
            "period": "2026-spring",
            "questions": QUESTIONS,
            "status": "open",
        },
        headers=headers,
    )
    assert resp.status_code == 200, resp.text
    return resp.json()["id"]


def test_survey_submit_dedup_and_anonymity(client, api, make_user, db):
    creator = make_user(role=UserRole.ADMIN)
    target = make_user(role=UserRole.STUDENT)
    c_headers = _login(client, creator)

    survey_id = _create_open_survey(api, c_headers, target.id)

    first = api.post(
        f"/api/peer-surveys/{survey_id}/responses",
        json={"scores": {"attitude": 5, "teamwork": 4}, "suggestion": "多组织班级协作活动"},
        headers=c_headers,
    )
    assert first.status_code == 200, first.text
    assert "匿名" in first.json()["message"]

    # 防重：同一人 + 同一问卷 第二次提交被拒
    dup = api.post(
        f"/api/peer-surveys/{survey_id}/responses",
        json={"scores": {"attitude": 4, "teamwork": 4}},
        headers=c_headers,
    )
    assert dup.status_code == 409

    # 数据库层不存在提交人字段；仅存匿名令牌
    row = db.query(PeerSurveyResponse).filter(PeerSurveyResponse.survey_id == survey_id).first()
    assert row is not None
    assert not hasattr(row, "submitter_id")
    assert row.anonymous_token


def test_survey_result_masks_small_sample_and_never_leaks_token(client, api, make_user, db):
    creator = make_user(role=UserRole.ADMIN)
    target = make_user(role=UserRole.STUDENT)
    c_headers = _login(client, creator)
    survey_id = _create_open_survey(api, c_headers, target.id)

    api.post(
        f"/api/peer-surveys/{survey_id}/responses",
        json={"scores": {"attitude": 5, "teamwork": 5}, "suggestion": "很好"},
        headers=c_headers,
    )

    # 样本不足：不出分布 / 均分 / 建议
    small = api.get(f"/api/peer-surveys/{survey_id}/result", headers=c_headers)
    assert small.status_code == 200, small.text
    data = small.json()
    assert data["response_count"] == 1
    assert data["enough_sample"] is False
    assert data["overall_average"] is None
    assert data["suggestions"] == []
    assert all(q["average"] is None and q["distribution"] == {} for q in data["questions"])

    # 补足到 5 份（不同提交人 → 不同匿名令牌），分布与均分出现
    for _ in range(4):
        other = make_user(role=UserRole.ADMIN)
        headers = _login(client, other)
        resp = api.post(
            f"/api/peer-surveys/{survey_id}/responses",
            json={"scores": {"attitude": 4, "teamwork": 5}},
            headers=headers,
        )
        assert resp.status_code == 200, resp.text

    full = api.get(f"/api/peer-surveys/{survey_id}/result", headers=c_headers).json()
    assert full["enough_sample"] is True
    assert full["response_count"] == 5
    assert full["overall_average"] is not None

    # 结果体不得含匿名令牌 / 提交人信息
    raw = api.get(f"/api/peer-surveys/{survey_id}/result", headers=c_headers).text
    assert "anonymous_token" not in raw
    token = db.query(PeerSurveyResponse).filter(PeerSurveyResponse.survey_id == survey_id).first().anonymous_token
    assert token not in raw


def test_survey_student_target_visibility_and_self_exclusion(client, api, make_user):
    creator = make_user(role=UserRole.ADMIN)
    target = make_user(role=UserRole.STUDENT)
    other = make_user(role=UserRole.STUDENT)
    # 被评学生未分班时，问卷范围回退到同学院；两生同学院才可互相评价
    target.college = "测试学院"
    other.college = "测试学院"
    from app.core.database import SessionLocal
    _db = SessionLocal()
    _db.query(type(target)).filter(type(target).id.in_([target.id, other.id])).update(
        {type(target).college: "测试学院"}, synchronize_session=False
    )
    _db.commit()
    _db.close()
    c_headers = _login(client, creator)
    survey_id = _create_open_survey(api, c_headers, target.id)

    target_list = api.get("/api/peer-surveys", headers=_login(client, target)).json()
    assert all(item["id"] != survey_id for item in target_list)

    other_list = api.get("/api/peer-surveys", headers=_login(client, other)).json()
    assert any(item["id"] == survey_id for item in other_list)

    # 被评学生本人不能提交
    blocked = api.post(
        f"/api/peer-surveys/{survey_id}/responses",
        json={"scores": {"attitude": 5, "teamwork": 5}},
        headers=_login(client, target),
    )
    assert blocked.status_code == 403

    ok = api.post(
        f"/api/peer-surveys/{survey_id}/responses",
        json={"scores": {"attitude": 4, "teamwork": 4}},
        headers=_login(client, other),
    )
    assert ok.status_code == 200, ok.text


def test_survey_college_target_visibility(client, api, make_user, db):
    college = db.query(College).first()
    assert college is not None
    in_college = make_user(role=UserRole.STUDENT)
    in_college.college = college.name
    out_college = make_user(role=UserRole.STUDENT)
    out_college.college = "其他学院"
    db.commit()

    creator = make_user(role=UserRole.ADMIN)
    c_headers = _login(client, creator)
    resp = api.post(
        "/api/peer-surveys",
        json={
            "title": "分院学生表现评价",
            "target_type": "student",
            "target_scope": "college",
            "target_id": college.id,
            "questions": QUESTIONS,
            "status": "open",
        },
        headers=c_headers,
    )
    assert resp.status_code == 200, resp.text
    survey_id = resp.json()["id"]
    assert resp.json()["target_name"] == college.name

    in_list = api.get("/api/peer-surveys", headers=_login(client, in_college)).json()
    assert any(item["id"] == survey_id for item in in_list)

    out_list = api.get("/api/peer-surveys", headers=_login(client, out_college)).json()
    assert all(item["id"] != survey_id for item in out_list)


def test_survey_open_required(client, api, make_user):
    creator = make_user(role=UserRole.ADMIN)
    target = make_user(role=UserRole.STUDENT)
    c_headers = _login(client, creator)

    draft = api.post(
        "/api/peer-surveys",
        json={
            "title": "草稿问卷",
            "target_type": "student",
            "target_scope": "student",
            "target_id": target.id,
            "questions": QUESTIONS,
            "status": "draft",
        },
        headers=c_headers,
    ).json()
    blocked = api.post(
        f"/api/peer-surveys/{draft['id']}/responses",
        json={"scores": {"attitude": 5, "teamwork": 5}},
        headers=c_headers,
    )
    assert blocked.status_code == 400

    # 开放后可提交，结果按目标聚合
    api.patch(
        f"/api/peer-surveys/{draft['id']}/status", json={"status": "open"}, headers=c_headers
    )
    ok = api.post(
        f"/api/peer-surveys/{draft['id']}/responses",
        json={"scores": {"attitude": 5, "teamwork": 5}},
        headers=c_headers,
    )
    assert ok.status_code == 200, ok.text

    result = api.get(f"/api/peer-surveys/{draft['id']}/result", headers=c_headers)
    assert result.status_code == 200, result.text
    assert result.json()["response_count"] == 1
    assert result.json()["target_name"] == target.name