"""P8-C 验收：匿名问卷互评 13 接口（/api/peer-surveys/*）对拍与端到端冒烟。

用法：python tools/acceptance/java_p8c_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

对拍口径：
- 读接口（列表 / 总览 / 我的结果 / 聚合结果 / 智能分析）逐字节精确对拍；
  analysis 的 generated_at 是服务器当前时间，单独排除；
- 写接口只在 Java 侧执行，随后两侧读取同一张表做精确对拍；
- 匿名令牌用 Python 侧 HMAC 算法独立重算，确认两侧「同一学生同一问卷」令牌逐位一致，
  否则 my_submitted 会一侧 true 一侧 false；
- 鉴权类 4xx（401 / 角色 403）只比状态码，业务类 4xx（400/404/409）连 detail 文案一起比。
"""
from __future__ import annotations

import hashlib
import hmac
import json
import re
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from java_p5b_smoke import (  # noqa: E402
    JAVA,
    PY,
    check,
    load_env,
    login,
    mysql,
    parity_status,
    req,
    results,
)

TITLE = "【验收】P8C 匿名评价"


def parity_detail(name: str, method: str, path: str, token: str | None, expected: int, **kw) -> None:
    """状态码一致；两侧 detail 都是字符串时再逐字比对（422 的 detail 是数组，不参与比较）。"""
    jr = req(method, JAVA, path, token, **kw)
    pr = req(method, PY, path, token, **kw)
    try:
        jd = jr.json().get("detail")
    except Exception:
        jd = jr.text[:100]
    try:
        pd = pr.json().get("detail")
    except Exception:
        pd = pr.text[:100]
    same_text = isinstance(jd, str) and isinstance(pd, str)
    ok = jr.status_code == expected and pr.status_code == expected and (jd == pd if same_text else True)
    detail = f"java={jr.status_code}/{jd} py={pr.status_code}/{pd} expect={expected}"
    check(name, ok, detail)


def parity_json(name: str, path: str, token: str, ignore: tuple[str, ...] = ()) -> None:
    jr = req("GET", JAVA, path, token)
    pr = req("GET", PY, path, token)
    if jr.status_code != pr.status_code:
        check(name, False, f"status java={jr.status_code} py={pr.status_code}")
        return
    jb, pb = jr.json(), pr.json()
    if isinstance(jb, dict) and isinstance(pb, dict):
        for key in ignore:
            jb.pop(key, None)
            pb.pop(key, None)
    ok = jb == pb
    detail = "" if ok else f"java={json.dumps(jb, ensure_ascii=False)[:260]} py={json.dumps(pb, ensure_ascii=False)[:260]}"
    check(name, ok, detail)


def cleanup() -> None:
    """清掉上一次中断留下的验收数据。"""
    ids = mysql(f"SELECT id FROM peer_surveys WHERE title LIKE '{TITLE}%'")
    survey_ids = [line.strip() for line in ids.splitlines() if line.strip()]
    if not survey_ids:
        return
    joined = ",".join(survey_ids)
    mysql(f"DELETE FROM notifications WHERE type='SYSTEM' AND related_id IN ({joined})")
    mysql(f"DELETE FROM peer_survey_responses WHERE survey_id IN ({joined})")
    mysql(f"DELETE FROM peer_surveys WHERE id IN ({joined})")


def expected_token(user_id: int, survey_id: int) -> str:
    secret = load_env()["SECRET_KEY"]
    msg = f"peer-survey:{survey_id}:{user_id}".encode("utf-8")
    return hmac.new(secret.encode("utf-8"), msg, hashlib.sha256).hexdigest()[:48]


def main() -> int:
    for base in (JAVA, PY):
        for _ in range(40):
            try:
                if req("GET", base, "/api/health").status_code == 200:
                    break
            except Exception:
                pass
            time.sleep(1)

    admin, _ = login(JAVA, "admin", "admin123")
    s1, _ = login(JAVA, "2024001", "123456")  # 张三 id=9，人工智能学院 1 班
    s2, _ = login(JAVA, "2024002", "123456")  # 李四 id=10，同班
    s3, _ = login(JAVA, "2024003", "123456")  # 王五 id=11，3 班
    s4, _ = login(JAVA, "2024004", "123456")
    s5, _ = login(JAVA, "2024005", "123456")
    outsider, _ = login(JAVA, "2024006", "123456")  # 智能制造与工程学院
    check("logins", all([admin, s1, s2, s3, s4, s5, outsider]))
    if not all([admin, s1, s2, s3, s4, s5, outsider]):
        return 1

    cleanup()
    stamp = int(time.time())
    created: list[int] = []

    # ==================== 1. 读接口精确对拍（库内演示问卷） ====================
    parity_json("parity GET /api/peer-surveys admin", "/api/peer-surveys", admin)
    parity_json("parity GET /api/peer-surveys student", "/api/peer-surveys", s1)
    parity_json("parity GET /api/peer-surveys 分页", "/api/peer-surveys?limit=2&offset=1", admin)
    parity_json("parity GET /api/peer-surveys/overview", "/api/peer-surveys/overview", admin)
    parity_json("parity GET /api/peer-surveys/mine", "/api/peer-surveys/mine", admin)
    for survey_id in (6, 7, 8):
        parity_json(f"parity GET /api/peer-surveys/{survey_id}/result",
                    f"/api/peer-surveys/{survey_id}/result", admin)
    parity_json("parity GET result 指定对象", "/api/peer-surveys/8/result?target_teacher_id=9", admin)
    parity_json("parity GET /api/peer-surveys/8/analysis", "/api/peer-surveys/8/analysis", admin,
                ignore=("generated_at",))

    # ==================== 2. AI 兜底（模型不可用时两侧都应走本地规则） ====================
    for body in ({"scene": "", "target_type": "peer"},
                 {"scene": "期中教学反馈，想了解学生对课堂的意见", "target_type": "student"}):
        label = body["scene"][:8] or "空场景"
        jr = req("POST", JAVA, "/api/peer-surveys/ai-draft", admin, json=body)
        pr = req("POST", PY, "/api/peer-surveys/ai-draft", admin, json=body)
        same = jr.status_code == pr.status_code
        jb = jr.json() if same else {}
        pb = pr.json() if same else {}
        if same and jb.get("source") == "rule" and pb.get("source") == "rule":
            check(f"parity POST /ai-draft {label}", jb == pb,
                  f"java={json.dumps(jb, ensure_ascii=False)[:200]} py={json.dumps(pb, ensure_ascii=False)[:200]}")
        else:
            check(f"parity POST /ai-draft {label}（结构）",
                  same and set(jb) == set(pb) == {"title", "questions", "source"},
                  f"java={jr.status_code} py={pr.status_code} source={jb.get('source')}/{pb.get('source')}")

    sugg = {"brief": "想给同班同学提一点学习建议", "points": ["课堂参与", "作业完成"],
            "reference": "这学期你课堂发言很积极，作业也很认真。", "max_length": 200}
    jr = req("POST", JAVA, "/api/peer-surveys/ai-suggestion", s1, json=sugg)
    pr = req("POST", PY, "/api/peer-surveys/ai-suggestion", s1, json=sugg)
    jb = jr.json() if jr.status_code == 200 else {}
    pb = pr.json() if pr.status_code == 200 else {}
    if jb.get("source") == "rule" and pb.get("source") == "rule":
        check("parity POST /ai-suggestion", jb == pb,
              f"java={json.dumps(jb, ensure_ascii=False)[:200]} py={json.dumps(pb, ensure_ascii=False)[:200]}")
    else:
        check("parity POST /ai-suggestion（结构）", set(jb) == set(pb) == {"text", "source"},
              f"java={jr.status_code} py={pr.status_code} source={jb.get('source')}/{pb.get('source')}")

    # ==================== 3. 鉴权与入参校验（两侧都应是 4xx，不产生写入） ====================
    parity_status("401 未登录列表", "GET", "/api/peer-surveys", None, 401)
    parity_status("403 学生看总览", "GET", "/api/peer-surveys/overview", s1, 403)
    parity_status("403 学生看我的结果", "GET", "/api/peer-surveys/mine", s1, 403)
    parity_status("403 学生新建问卷", "POST", "/api/peer-surveys", s1, 403,
                  json={"title": "x", "target_id": 1, "questions": [{"key": "a", "label": "b"}]})
    parity_status("403 学生用 AI 发起", "POST", "/api/peer-surveys/ai-draft", s1, 403, json={"scene": "x"})
    parity_status("403 学生改问卷", "PUT", "/api/peer-surveys/6", s1, 403, json={"title": "x"})
    parity_status("403 学生删问卷", "DELETE", "/api/peer-surveys/6", s1, 403)
    parity_status("403 学生改状态", "PATCH", "/api/peer-surveys/6/status", s1, 403, json={"status": "closed"})
    parity_status("403 学生看结果", "GET", "/api/peer-surveys/6/result", s1, 403)
    parity_status("403 学生看分析", "GET", "/api/peer-surveys/6/analysis", s1, 403)
    parity_status("403 管理员用学生 AI 建议", "POST", "/api/peer-surveys/ai-suggestion", admin, 403,
                  json={"brief": "x"})
    parity_detail("422 limit=0", "GET", "/api/peer-surveys?limit=0", admin, 422)
    parity_detail("422 limit=301", "GET", "/api/peer-surveys?limit=301", admin, 422)
    parity_detail("422 offset=-1", "GET", "/api/peer-surveys?offset=-1", admin, 422)
    parity_detail("422 空请求体", "POST", "/api/peer-surveys", admin, 422)
    parity_detail("422 标题超长", "POST", "/api/peer-surveys", admin, 422,
                  json={"title": "长" * 201, "target_id": 1,
                        "questions": [{"key": "a", "label": "b"}]})
    parity_detail("422 target_id=0", "POST", "/api/peer-surveys", admin, 422,
                  json={"title": "x", "target_id": 0, "questions": [{"key": "a", "label": "b"}]})
    parity_detail("400 对象只能是学生", "POST", "/api/peer-surveys", admin, 400,
                  json={"title": "x", "target_type": "peer", "target_id": 1,
                        "questions": [{"key": "a", "label": "b"}]})
    parity_detail("400 分院不存在", "POST", "/api/peer-surveys", admin, 400,
                  json={"title": "x", "target_scope": "college", "target_id": 999999,
                        "questions": [{"key": "a", "label": "b"}]})
    parity_detail("400 学生不存在", "POST", "/api/peer-surveys", admin, 400,
                  json={"title": "x", "target_scope": "student", "target_id": 999999,
                        "questions": [{"key": "a", "label": "b"}]})
    parity_detail("400 无评价维度", "POST", "/api/peer-surveys", admin, 400,
                  json={"title": "x", "target_id": 1, "questions": []})
    parity_detail("404 改不存在问卷", "PUT", "/api/peer-surveys/999999", admin, 404, json={"title": "x"})
    parity_detail("404 删不存在问卷", "DELETE", "/api/peer-surveys/999999", admin, 404)
    parity_detail("404 不存在 duplicate", "POST", "/api/peer-surveys/999999/duplicate", admin, 404)
    parity_detail("404 不存在 status", "PATCH", "/api/peer-surveys/999999/status", admin, 404,
                  json={"status": "open"})
    parity_detail("404 不存在 responses", "POST", "/api/peer-surveys/999999/responses", s1, 404,
                  json={"scores": {}})
    parity_detail("404 不存在 result", "GET", "/api/peer-surveys/999999/result", admin, 404)
    parity_detail("404 不存在 analysis", "GET", "/api/peer-surveys/999999/analysis", admin, 404)

    # ==================== 4. 写链路（仅 Java），两侧读同库对拍 ====================
    create_body = {
        "title": f"{TITLE} {stamp}",
        "target_type": "student",
        "target_scope": "college",
        "target_id": 1,
        "period": "2026-2027-1",
        "questions": [
            {"key": "Care-Score", "label": "  关心程度  ", "max": 1},
            {"key": "care-score", "label": "关心程度重复", "max": 12},
            {"key": "", "label": "沟通情况", "max": "4"},
            {"key": "   ", "label": "", "max": 5},
        ],
    }
    r = req("POST", JAVA, "/api/peer-surveys", admin, json=create_body)
    check("创建问卷 200", r.status_code == 200, f"{r.status_code} {r.text[:160]}")
    if r.status_code != 200:
        return 1
    survey = r.json()
    sid = survey["id"]
    created.append(sid)
    expected_questions = [
        {"key": "carescore", "label": "关心程度", "max": 2},
        {"key": "q2_1", "label": "关心程度重复", "max": 10},
        {"key": "q3", "label": "沟通情况", "max": 4},
    ]
    check("创建：维度清洗", survey["questions"] == expected_questions,
          json.dumps(survey["questions"], ensure_ascii=False))
    check("创建：默认字段", survey["status"] == "draft" and survey["target_type"] == "student"
          and survey["target_name"] == "人工智能学院" and survey["created_by"] == 1
          and survey["response_count"] == 0 and survey["my_submitted"] is False,
          json.dumps(survey, ensure_ascii=False)[:200])
    check("创建：created_at 秒级 ISO",
          bool(re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}", survey["created_at"])),
          survey["created_at"])
    row = mysql(f"SELECT status,target_type,target_scope,target_id,scale_hint,"
                f"JSON_EXTRACT(questions_json,'$[0].key') FROM peer_surveys WHERE id={sid}")
    check("创建：落库", row == 'DRAFT\tSTUDENT\tcollege\t1\t1 分最低，5 分最高\t"carescore"', row)

    # 编辑：标题 / 周期 / 评分说明（整体覆盖）
    r = req("PUT", JAVA, f"/api/peer-surveys/{sid}", admin,
            json={"title": f"{TITLE} {stamp}（改）", "period": "2026-2027-2", "scale_hint": "  1 分最低  "})
    check("编辑问卷 200", r.status_code == 200, r.text[:160])
    edited = r.json()
    check("编辑：标题/周期/说明", edited["title"] == f"{TITLE} {stamp}（改）"
          and edited["period"] == "2026-2027-2" and edited["scale_hint"] == "1 分最低",
          json.dumps(edited, ensure_ascii=False)[:200])
    r = req("PUT", JAVA, f"/api/peer-surveys/{sid}", admin, json={"scale_hint": ""})
    check("编辑：评分说明清空", r.status_code == 200 and r.json()["scale_hint"] is None
          and r.json()["title"] == f"{TITLE} {stamp}（改）", r.text[:200])

    # 复制
    r = req("POST", JAVA, f"/api/peer-surveys/{sid}/duplicate", admin)
    check("复制问卷 200", r.status_code == 200, r.text[:160])
    copy = r.json()
    created.append(copy["id"])
    check("复制：标题副本 / 草稿 / 无答卷",
          copy["title"] == f"{TITLE} {stamp}（改）（副本）" and copy["status"] == "draft"
          and copy["response_count"] == 0, json.dumps(copy, ensure_ascii=False)[:200])

    # 开放问卷 → 通知范围内学生
    r = req("PATCH", JAVA, f"/api/peer-surveys/{sid}/status", admin, json={"status": "open"})
    check("开放问卷 200", r.status_code == 200 and r.json()["status"] == "open", r.text[:160])
    audience = int(mysql("SELECT COUNT(*) FROM users WHERE role='STUDENT' AND college='人工智能学院'"))
    notices = int(mysql(f"SELECT COUNT(*) FROM notifications WHERE type='SYSTEM' "
                        f"AND related_id={sid} AND title='新的匿名评价问卷'"))
    check("开放：通知范围内学生", notices == audience, f"notices={notices} audience={audience}")
    body = mysql(f"SELECT content FROM notifications WHERE related_id={sid} "
                 f"AND title='新的匿名评价问卷' LIMIT 1")
    check("开放：通知文案", body == f"「{TITLE} {stamp}（改）」已开放，欢迎参与匿名评价。", body)

    # 学生可见 + 未提交
    items = req("GET", JAVA, "/api/peer-surveys", s1).json()
    mine = next((item for item in items if item["id"] == sid), None)
    check("学生可见新问卷且未提交", mine is not None and mine["my_submitted"] is False,
          json.dumps(mine, ensure_ascii=False)[:200] if mine else "missing")
    parity_json("parity 学生列表（新问卷在列）", "/api/peer-surveys", s1)

    # ==================== 5. 匿名提交 ====================
    scores = {"carescore": 2, "q2_1": 2, "q3": 4}
    r = req("POST", JAVA, f"/api/peer-surveys/{sid}/responses", s1,
            json={"scores": scores, "suggestion": "  建议加强沟通  "})
    check("学生提交 200", r.status_code == 200 and r.json() == {"message": "提交成功（匿名）"},
          f"{r.status_code} {r.text[:160]}")
    db_row = mysql(f"SELECT target_teacher_id,scores_json,suggestion,anonymous_token FROM peer_survey_responses "
                   f"WHERE survey_id={sid} ORDER BY id DESC LIMIT 1")
    parts = db_row.split("\t")
    check("提交：匿名令牌与 Python HMAC 一致", parts[3] == expected_token(9, sid),
          f"db={parts[3][:16]} expect={expected_token(9, sid)[:16]}")
    check("提交：分数与建议落库", parts[0] == "1" and parts[1] == json.dumps(scores, ensure_ascii=False)
          and parts[2] == "建议加强沟通", db_row)

    # 已提交：列表标记 + 两侧一致（令牌不一致会在这里暴露）
    items = req("GET", JAVA, "/api/peer-surveys", s1).json()
    mine = next((item for item in items if item["id"] == sid), None)
    check("提交后 my_submitted=true", mine is not None and mine["my_submitted"] is True,
          json.dumps(mine, ensure_ascii=False)[:200] if mine else "missing")
    parity_json("parity 学生列表（已提交）", "/api/peer-surveys", s1)

    parity_detail("409 重复提交", "POST", f"/api/peer-surveys/{sid}/responses", s1, 409,
                  json={"scores": scores})
    parity_detail("403 非本院学生提交", "POST", f"/api/peer-surveys/{sid}/responses", outsider, 403,
                  json={"scores": scores})
    parity_detail("422 分数非整数", "POST", f"/api/peer-surveys/{sid}/responses", s2, 422,
                  json={"scores": {"carescore": "abc"}})

    # 已有答卷：禁止改对象 / 改维度
    parity_detail("400 有答卷禁改维度", "PUT", f"/api/peer-surveys/{sid}", admin, 400,
                  json={"questions": [{"key": "other", "label": "新维度"}]})
    parity_detail("400 有答卷禁改对象", "PUT", f"/api/peer-surveys/{sid}", admin, 400,
                  json={"target_scope": "college", "target_id": 2})

    # 未达标样本：不出均分
    res = req("GET", JAVA, f"/api/peer-surveys/{sid}/result", admin).json()
    check("结果：样本不足不出均分", res["enough_sample"] is False and res["overall_average"] is None
          and res["response_count"] == 1 and res["suggestions"] == []
          and all(q["average"] is None and q["distribution"] == {} for q in res["questions"]),
          json.dumps(res, ensure_ascii=False)[:260])
    parity_json("parity 结果（样本不足）", f"/api/peer-surveys/{sid}/result", admin)

    # 关闭问卷 → 未开放不可提交
    r = req("PATCH", JAVA, f"/api/peer-surveys/{sid}/status", admin, json={"status": "closed"})
    check("关闭问卷 200", r.status_code == 200 and r.json()["status"] == "closed", r.text[:160])
    parity_detail("400 未开放不可提交", "POST", f"/api/peer-surveys/{sid}/responses", s2, 400,
                  json={"scores": scores})

    # 重新开放 → 补齐 5 份
    req("PATCH", JAVA, f"/api/peer-surveys/{sid}/status", admin, json={"status": "open"})
    extra_scores = [{"carescore": 2, "q2_1": 3, "q3": 3},
                    {"carescore": 2, "q2_1": 4, "q3": 3},
                    {"carescore": 1, "q2_1": 5, "q3": 2},
                    {"carescore": 1, "q2_1": 6, "q3": 2}]
    for index, (token, body_scores) in enumerate(zip([s2, s3, s4, s5], extra_scores), start=1):
        r = req("POST", JAVA, f"/api/peer-surveys/{sid}/responses", token,
                json={"scores": body_scores, "suggestion": f"第{index}条建议"})
        check(f"补充提交 {index}", r.status_code == 200, f"{r.status_code} {r.text[:120]}")

    res = req("GET", JAVA, f"/api/peer-surveys/{sid}/result", admin).json()
    check("结果：样本达标出均分", res["enough_sample"] is True and res["response_count"] == 5
          and isinstance(res["overall_average"], float)
          and all(isinstance(q["average"], float) and sum(q["distribution"].values()) == 5
                  for q in res["questions"])
          and len(res["suggestions"]) == 5,
          json.dumps(res, ensure_ascii=False)[:260])
    parity_json("parity 结果（样本达标）", f"/api/peer-surveys/{sid}/result", admin)
    parity_json("parity 总览（含新问卷）", "/api/peer-surveys/overview", admin)
    parity_json("parity 列表（全部问卷）", "/api/peer-surveys", admin)
    parity_json("parity 智能分析（新问卷）", f"/api/peer-surveys/{sid}/analysis", admin,
                ignore=("generated_at",))

    # ==================== 6. 学生对象问卷（同班可见，本人不可评） ====================
    r = req("POST", JAVA, "/api/peer-surveys", admin, json={
        "title": f"{TITLE} 学生对象 {stamp}",
        "target_type": "student",
        "target_scope": "student",
        "target_id": 9,
        "questions": [{"key": "attitude", "label": "学习态度", "max": 5}],
    })
    check("创建学生对象问卷 200", r.status_code == 200, r.text[:160])
    if r.status_code == 200:
        stu_survey = r.json()
        created.append(stu_survey["id"])
        check("学生对象：target_name", stu_survey["target_name"] == "张三",
              json.dumps(stu_survey, ensure_ascii=False)[:200])
        req("PATCH", JAVA, f"/api/peer-surveys/{stu_survey['id']}/status", admin, json={"status": "open"})
        parity_detail("403 被评学生本人不可提交", "POST",
                      f"/api/peer-surveys/{stu_survey['id']}/responses", s1, 403,
                      json={"scores": {"attitude": 5}})
        parity_detail("403 非同班学生不可提交", "POST",
                      f"/api/peer-surveys/{stu_survey['id']}/responses", s3, 403,
                      json={"scores": {"attitude": 5}})
        r = req("POST", JAVA, f"/api/peer-surveys/{stu_survey['id']}/responses", s2,
                json={"scores": {"attitude": 4}})
        check("同班学生可提交", r.status_code == 200, f"{r.status_code} {r.text[:120]}")
        parity_json("parity 学生列表（学生对象问卷）", "/api/peer-surveys", s2)

    # ==================== 7. 删除与清理 ====================
    r = req("DELETE", JAVA, f"/api/peer-surveys/{sid}", admin)
    check("删除问卷 200", r.status_code == 200
          and r.json() == {"message": "问卷已删除", "deleted_responses": 5}, r.text[:160])
    check("删除：答卷一并清理",
          mysql(f"SELECT COUNT(*) FROM peer_survey_responses WHERE survey_id={sid}") == "0"
          and mysql(f"SELECT COUNT(*) FROM peer_surveys WHERE id={sid}") == "0")
    parity_detail("404 删除后不可见", "GET", f"/api/peer-surveys/{sid}/result", admin, 404)

    for extra in created[1:]:
        req("DELETE", JAVA, f"/api/peer-surveys/{extra}", admin)
    joined = ",".join(str(i) for i in created)
    mysql(f"DELETE FROM notifications WHERE type='SYSTEM' AND related_id IN ({joined})")
    leftover = mysql(f"SELECT COUNT(*) FROM peer_surveys WHERE title LIKE '{TITLE}%'")
    check("清理：无残留问卷", leftover == "0", f"leftover={leftover}")
    leftover_notice = mysql(f"SELECT COUNT(*) FROM notifications WHERE type='SYSTEM' "
                            f"AND related_id IN ({joined})")
    check("清理：无残留通知", leftover_notice == "0", f"leftover={leftover_notice}")

    passed = sum(1 for _, ok, _ in results if ok)
    print(f"\n{passed}/{len(results)} 通过")
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
