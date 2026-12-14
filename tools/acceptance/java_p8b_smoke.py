"""P8-B 验收：求助 6 接口（/api/help-requests/*）+ 办事工单 5 接口（/api/service/tickets/*）。

用法：python tools/acceptance/java_p8b_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

对拍口径：只读接口两侧逐字节精确对拍；写接口只在 Java 侧执行并校验落库，
随后两侧读同一张表再精确对拍；收尾清理本批新建的四张表数据与通知。
"""
from __future__ import annotations

import sys
import time
from pathlib import Path

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parent))
from java_p5b_smoke import (  # noqa: E402
    JAVA, PY, check, diff_exact, login, mysql, parity_status, req, results,
)

MARK = "P8B-"
STUDENT_ID = 9


def sql(query: str) -> str:
    return mysql(query)


def max_of(table: str) -> int:
    raw = (sql(f"SELECT IFNULL(MAX(id),0) FROM {table}") or "0").strip() or "0"
    return int(raw)


def wait_health() -> None:
    for base in (JAVA, PY):
        for _ in range(40):
            try:
                if httpx.get(f"{base}/api/health", timeout=2).status_code == 200:
                    break
            except Exception:
                pass
            time.sleep(1)


def parity_get(path: str, token: str, label: str = "") -> None:
    jr = req("GET", JAVA, path, token)
    pr = req("GET", PY, path, token)
    name = f"parity GET {path}" + (f" {label}" if label else "")
    if jr.status_code != pr.status_code:
        check(name, False, f"status java={jr.status_code} py={pr.status_code} {jr.text[:120]}")
        return
    try:
        diff = diff_exact(jr.json(), pr.json())
    except Exception:
        check(name, False, f"non-json java={jr.text[:100]} py={pr.text[:100]}")
        return
    check(name, diff is None, diff or f"status={jr.status_code}")


def cleanup(help_ids: list[int], ticket_ids: list[int], marks: dict[str, int]) -> None:
    if ticket_ids:
        joined = ",".join(str(i) for i in ticket_ids)
        sql(f"DELETE FROM approval_steps WHERE instance_id IN (SELECT id FROM approval_instances "
            f"WHERE business_type='ticket' AND business_id IN ({joined}))")
        sql(f"DELETE FROM approval_instances WHERE business_type='ticket' AND business_id IN ({joined})")
        sql(f"DELETE FROM notifications WHERE type='APPROVAL' AND related_id IN ({joined})")
        sql(f"DELETE FROM service_tickets WHERE id IN ({joined})")
    if help_ids:
        joined = ",".join(str(i) for i in help_ids)
        sql(f"DELETE FROM notifications WHERE type='SYSTEM' AND related_id IN ({joined})")
        sql(f"DELETE FROM help_requests WHERE id IN ({joined})")
    # 危机预警 / 关怀台账只清理本次新增（按 max(id) 与判定字段双重约束，避免误删历史）
    sql(f"DELETE FROM care_events WHERE id > {marks['care']} AND care_method='危机转介'")
    sql(f"DELETE FROM ai_dialog_summaries WHERE id > {marks['summary']} "
        f"AND judge_reason='help_request_ai'")


def main() -> int:
    wait_health()
    student, stu = login(JAVA, "2024001", "123456")
    admin, admin_user = login(JAVA, "admin", "admin123")
    check("账号登录成功", bool(student and admin))
    if not (student and admin):
        return 1
    admin_name = (sql(f"SELECT name FROM users WHERE id={admin_user['id']}") or "").strip()
    tutor_id = (sql(f"SELECT IFNULL(tutor_id,0) FROM users WHERE id={STUDENT_ID}") or "0").strip()
    marks = {"care": max_of("care_events"), "summary": max_of("ai_dialog_summaries")}
    help_ids: list[int] = []
    ticket_ids: list[int] = []
    stamp = str(int(time.time()))

    try:
        # ==================== 1. 只读接口精确对拍 ====================
        parity_get("/api/help-requests", admin)
        parity_get("/api/help-requests?status=pending", admin, "只看待处理")
        parity_get("/api/help-requests?status=resolved", admin, "只看已解决")
        parity_get("/api/help-requests?status=weird", admin, "非法状态（忽略过滤）")
        parity_get("/api/help-requests/overview", admin)
        parity_get("/api/help-requests/mine", student)
        parity_get("/api/service/tickets", admin, "共享待办队列")
        parity_get("/api/service/tickets?status=approved", admin, "已通过")
        parity_get("/api/service/tickets?scope=mine", admin, "我受理的")
        parity_get(f"/api/service/tickets?student_id={STUDENT_ID}", admin, "按学生")
        parity_get("/api/service/tickets", student, "学生本人")

        # ==================== 2. 鉴权与参数校验 ====================
        parity_status("匿名求助列表 401", "GET", "/api/help-requests", None, 401)
        parity_status("匿名提交求助 401", "POST", "/api/help-requests", None, 401,
                      json={"content": "x"})
        parity_status("学生查看求助列表 403", "GET", "/api/help-requests", student, 403)
        parity_status("学生查看求助概览 403", "GET", "/api/help-requests/overview", student, 403)
        parity_status("管理员看我的求助 403", "GET", "/api/help-requests/mine", admin, 403)
        parity_status("管理员提交求助 403", "POST", "/api/help-requests", admin, 403,
                      json={"content": "x"})
        parity_status("求助内容为空 422", "POST", "/api/help-requests", student, 422,
                      json={"content": ""})
        parity_status("求助内容超长 422", "POST", "/api/help-requests", student, 422,
                      json={"content": "a" * 1001})
        parity_status("求助不存在 404", "POST", "/api/help-requests/999999999/ai-handle", admin, 404)
        parity_status("回复不存在 404", "PUT", "/api/help-requests/999999999/reply", admin, 404,
                      json={"reply": "x"})
        parity_status("工单缺类型 422", "POST", "/api/service/tickets", student, 422,
                      json={"title": "x"})
        parity_status("工单状态过滤非法 400", "GET", "/api/service/tickets?status=bogus", admin, 400)
        parity_status("工单 scope 非法 400", "GET", "/api/service/tickets?scope=bogus", admin, 400)
        parity_status("受理不存在工单 404", "PUT", "/api/service/tickets/999999999/claim", admin, 404)
        parity_status("审批不存在工单 404", "PUT", "/api/service/tickets/999999999/approve",
                      admin, 404, json={"action": "approve"})
        parity_status("审批动作非法 400", "PUT", "/api/service/tickets/999999999/approve",
                      admin, 400, json={"action": "boom"})
        parity_status("撤销不存在工单 404", "PUT", "/api/service/tickets/999999999/cancel",
                      student, 404)

        # ==================== 3. 求助：提交 / 分诊 / 回复 ====================
        content_a = f"{MARK}学业求助-{stamp}，最近课程跟不上，想请老师帮忙规划复习节奏"
        resp = req("POST", JAVA, "/api/help-requests", student,
                   json={"category": "academic", "content": content_a})
        check("提交求助 200", resp.status_code == 200, resp.text[:200])
        help_a = resp.json()
        help_ids.append(help_a["id"])
        check("求助字段完整",
              help_a["student_id"] == STUDENT_ID and help_a["student_name"] == "张三"
              and help_a["anonymous"] is False and help_a["category"] == "academic"
              and help_a["content"] == content_a and help_a["status"] == "pending"
              and help_a["teacher_id"] is None and help_a["teacher_name"] == ""
              and help_a["reply"] is None and help_a["replied_at"] == ""
              and help_a["ai_level"] is None and help_a["ai_handled"] is False
              and len(help_a["created_at"]) == 19 and help_a["created_at"][10] == " ",
              str(help_a)[:280])
        check("求助落库（is_deleted/枚举名）",
              sql(f"SELECT status,is_deleted,anonymous,ai_handled FROM help_requests "
                  f"WHERE id={help_a['id']}") == "PENDING\t0\t0\t0")
        if tutor_id != "0":
            check("导师收到新求助通知",
                  sql(f"SELECT CONCAT(title,'|',LEFT(content,3)) FROM notifications "
                      f"WHERE type='SYSTEM' AND related_id={help_a['id']} ORDER BY id DESC LIMIT 1")
                  == "新的学生求助（学业困扰）|张三：",
                  sql(f"SELECT title,content FROM notifications WHERE type='SYSTEM' "
                      f"AND related_id={help_a['id']} ORDER BY id DESC LIMIT 1"))
        parity_get("/api/help-requests?status=pending", admin, "新增后待处理")
        parity_get("/api/help-requests/overview", admin, "新增后概览")
        parity_get("/api/help-requests/mine", student, "新增后我的求助")

        resp = req("POST", JAVA, "/api/help-requests", student,
                   json={"category": "life", "content": f"{MARK}匿名求助-{stamp}，生活费周转有困难",
                         "anonymous": True})
        help_b = resp.json()
        help_ids.append(help_b["id"])
        check("匿名求助本人可见姓名", help_b["anonymous"] is True and help_b["student_name"] == "张三",
              str(help_b)[:200])
        check("匿名求助落库", sql(f"SELECT anonymous FROM help_requests WHERE id={help_b['id']}") == "1")
        teacher_list = req("GET", JAVA, "/api/help-requests?status=pending", admin).json()
        anon_row = next((r for r in teacher_list if r["id"] == help_b["id"]), None)
        check("匿名求助对辅导员隐藏姓名", anon_row is not None and anon_row["student_name"] == "",
              str(anon_row)[:200])
        parity_get("/api/help-requests?status=pending", admin, "匿名后待处理")

        resp = req("POST", JAVA, f"/api/help-requests/{help_a['id']}/ai-handle", admin)
        check("AI 分诊（轻度）200", resp.status_code == 200, resp.text[:200])
        triage_a = resp.json()
        check("轻度求助自动办结",
              triage_a["ai_level"] == "mild" and triage_a["required_human"] is False
              and isinstance(triage_a["reply"], str) and len(triage_a["reply"]) > 10
              and triage_a["request"]["status"] == "resolved"
              and triage_a["request"]["ai_handled"] is True
              and len(triage_a["request"]["replied_at"]) == 19,
              str(triage_a)[:300])
        check("轻度求助落库",
              sql(f"SELECT status,ai_level,ai_handled,teacher_id FROM help_requests "
                  f"WHERE id={help_a['id']}") == f"RESOLVED\tmild\t1\t{admin_user['id']}")
        check("轻度求助通知学生",
              sql(f"SELECT title FROM notifications WHERE type='SYSTEM' "
                  f"AND related_id={help_a['id']} AND user_id={STUDENT_ID} ORDER BY id DESC LIMIT 1")
              == "AI 关怀助手回复了你的求助")
        parity_status("已解决求助不可再分诊 400", "POST",
                      f"/api/help-requests/{help_a['id']}/ai-handle", admin, 400)

        resp = req("POST", JAVA, "/api/help-requests", student,
                   json={"category": "mental", "content": f"{MARK}情绪求助-{stamp}，最近焦虑失眠"})
        help_c = resp.json()
        help_ids.append(help_c["id"])
        triage_c = req("POST", JAVA, f"/api/help-requests/{help_c['id']}/ai-handle", admin).json()
        check("心理类求助转人工",
              triage_c["ai_level"] == "moderate" and triage_c["required_human"] is True
              and triage_c["request"]["status"] == "processing",
              str(triage_c)[:240])

        resp = req("POST", JAVA, "/api/help-requests", student,
                   json={"category": "mental", "content": f"{MARK}高危求助-{stamp}，我不想活了，想死"})
        help_d = resp.json()
        help_ids.append(help_d["id"])
        triage_d = req("POST", JAVA, f"/api/help-requests/{help_d['id']}/ai-handle", admin).json()
        check("高危求助转人工",
              triage_d["ai_level"] == "severe" and triage_d["required_human"] is True
              and triage_d["request"]["status"] == "processing",
              str(triage_d)[:240])
        check("高危落危机预警",
              sql(f"SELECT level,triage_status,judge_reason FROM ai_dialog_summaries "
                  f"WHERE id > {marks['summary']} AND student_id={STUDENT_ID} "
                  f"ORDER BY id DESC LIMIT 1") == "SEVERE\talert\thelp_request_ai",
              sql(f"SELECT level,triage_status,judge_reason FROM ai_dialog_summaries "
                  f"WHERE id > {marks['summary']} ORDER BY id DESC LIMIT 1"))
        check("高危落关怀台账",
              sql(f"SELECT event_type,status,auto_generated,care_method FROM care_events "
                  f"WHERE id > {marks['care']} AND student_id={STUDENT_ID} "
                  f"ORDER BY id DESC LIMIT 1") == "OTHER\tPENDING\t0\t危机转介",
              sql(f"SELECT event_type,status,auto_generated,care_method FROM care_events "
                  f"WHERE id > {marks['care']} ORDER BY id DESC LIMIT 1"))
        again = req("POST", JAVA, f"/api/help-requests/{help_d['id']}/ai-handle", admin)
        check("重复分诊幂等（不重复落危机）",
              again.status_code == 200 and again.json()["ai_level"] == "severe"
              and sql(f"SELECT COUNT(*) FROM ai_dialog_summaries WHERE id > {marks['summary']}") == "1",
              f"{again.status_code} {sql('SELECT COUNT(*) FROM ai_dialog_summaries')}")

        resp = req("PUT", JAVA, f"/api/help-requests/{help_c['id']}/reply", admin,
                   json={"reply": "已知悉，明天下午到办公室聊一聊安排。", "status": "resolved"})
        check("辅导员回复 200", resp.status_code == 200, resp.text[:200])
        replied = resp.json()
        check("回复字段完整",
              replied["status"] == "resolved" and replied["teacher_id"] == admin_user["id"]
              and replied["teacher_name"] == admin_name
              and replied["reply"].startswith("已知悉") and len(replied["replied_at"]) == 19,
              str(replied)[:260])
        check("回复通知学生",
              sql(f"SELECT title FROM notifications WHERE type='SYSTEM' "
                  f"AND related_id={help_c['id']} AND user_id={STUDENT_ID} ORDER BY id DESC LIMIT 1")
              == "辅导员回复了你的求助")
        resp = req("PUT", JAVA, f"/api/help-requests/{help_d['id']}/reply", admin,
                   json={"reply": "已转介心理中心，请保持联系。", "status": "weird"})
        check("非法回复状态回落 resolved",
              resp.status_code == 200 and resp.json()["status"] == "resolved", resp.text[:160])
        parity_get("/api/help-requests", admin, "分诊后列表")
        parity_get("/api/help-requests/overview", admin, "分诊后概览")
        parity_get("/api/help-requests/mine", student, "分诊后我的求助")

        # ==================== 4. 办事工单：提交 / 受理 / 审批 / 撤销 ====================
        resp = req("POST", JAVA, "/api/service/tickets", student,
                   json={"type": "project", "title": f"{MARK}竞赛报备-{stamp}",
                         "content": "报名参加省赛，需要学院盖章",
                         "form_data": {"competition": "省赛", "team_size": 3},
                         "attachments": ["a.pdf", "b.pdf"]})
        check("提交工单 200", resp.status_code == 200, resp.text[:200])
        ticket_a = resp.json()
        ticket_ids.append(ticket_a["id"])
        check("工单字段完整",
              ticket_a["type"] == "project" and ticket_a["status"] == "pending"
              and ticket_a["applicant_id"] == STUDENT_ID and ticket_a["applicant_name"] == "张三"
              and ticket_a["form_data"] == {"competition": "省赛", "team_size": 3}
              and ticket_a["attachments"] == ["a.pdf", "b.pdf"]
              and ticket_a["approver_name"] is None and ticket_a["review_comment"] is None
              and len(ticket_a["created_at"]) == 19 and ticket_a["created_at"][10] == "T",
              str(ticket_a)[:320])
        check("工单落库（枚举名大写）",
              sql(f"SELECT type,status,form_data->>'$.competition' FROM service_tickets "
                  f"WHERE id={ticket_a['id']}") == "PROJECT\tPENDING\t省赛")
        parity_get("/api/service/tickets", admin, "新增后队列")
        parity_get("/api/service/tickets", student, "新增后我的工单")
        parity_status("学生无权受理 403", "PUT", f"/api/service/tickets/{ticket_a['id']}/claim",
                      student, 403)

        resp = req("PUT", JAVA, f"/api/service/tickets/{ticket_a['id']}/claim", admin)
        check("受理工单 200", resp.status_code == 200, resp.text[:200])
        check("受理后状态与受理人",
              resp.json()["status"] == "processing" and resp.json()["approver_name"] == admin_name,
              str(resp.json())[:200])
        check("受理落库",
              sql(f"SELECT status,approver_id,approver_name FROM service_tickets "
                  f"WHERE id={ticket_a['id']}") == f"PROCESSING\t{admin_user['id']}\t{admin_name}")
        parity_get("/api/service/tickets?status=processing", admin, "受理后处理中队列")
        parity_get("/api/service/tickets?scope=mine", admin, "受理后我受理的")

        resp = req("PUT", JAVA, f"/api/service/tickets/{ticket_a['id']}/approve", admin,
                   json={"action": "approve", "comment": "材料齐全，同意盖章"})
        check("审批通过 200", resp.status_code == 200 and resp.json() == {"message": "ticket approved"},
              resp.text[:200])
        check("审批通过落库",
              sql(f"SELECT status,review_comment,approver_name FROM service_tickets "
                  f"WHERE id={ticket_a['id']}") == f"APPROVED\t材料齐全，同意盖章\t{admin_name}")
        check("审批实例落库",
              sql(f"SELECT i.status,s.action FROM approval_instances i JOIN approval_steps s "
                  f"ON s.instance_id=i.id WHERE i.business_type='ticket' "
                  f"AND i.business_id={ticket_a['id']}") == "approved\tapproved")
        check("工单结果通知申请人",
              sql(f"SELECT title,content FROM notifications WHERE type='APPROVAL' "
                  f"AND related_id={ticket_a['id']} AND user_id={STUDENT_ID} ORDER BY id DESC LIMIT 1")
              == f"工单审批结果\t你的工单「{MARK}竞赛报备-{stamp}」审批结果：已通过")
        parity_status("终态重复审批 400", "PUT", f"/api/service/tickets/{ticket_a['id']}/approve",
                      admin, 400, json={"action": "approve"})
        parity_get("/api/service/tickets?status=approved", admin, "通过后已通过队列")

        resp = req("POST", JAVA, "/api/service/tickets", student,
                   json={"type": "certificate", "title": f"{MARK}待撤销-{stamp}", "content": "试试撤销"})
        ticket_b = resp.json()
        ticket_ids.append(ticket_b["id"])
        resp = req("PUT", JAVA, f"/api/service/tickets/{ticket_b['id']}/cancel", student)
        check("撤销待审工单 200", resp.status_code == 200 and resp.json() == {"message": "申请已撤销"},
              resp.text[:160])
        check("撤销后行已删除",
              sql(f"SELECT COUNT(*) FROM service_tickets WHERE id={ticket_b['id']}") == "0")
        parity_status("重复撤销 404", "PUT", f"/api/service/tickets/{ticket_b['id']}/cancel", student, 404)

        resp = req("POST", JAVA, "/api/service/tickets", student,
                   json={"type": "leave", "title": f"{MARK}处理中-{stamp}", "content": "已受理后不可撤销"})
        ticket_c = resp.json()
        ticket_ids.append(ticket_c["id"])
        req("PUT", JAVA, f"/api/service/tickets/{ticket_c['id']}/claim", admin)
        parity_status("处理中不可撤销 400", "PUT", f"/api/service/tickets/{ticket_c['id']}/cancel",
                      student, 400)
        resp = req("PUT", JAVA, f"/api/service/tickets/{ticket_c['id']}/approve", admin,
                   json={"action": "reject"})
        check("审批驳回 200", resp.status_code == 200 and resp.json() == {"message": "ticket rejectd"},
              resp.text[:200])
        check("驳回落库", sql(f"SELECT status FROM service_tickets WHERE id={ticket_c['id']}") == "REJECTED")

        # ==================== 5. 收尾对拍 ====================
        parity_get("/api/help-requests", admin, "收尾求助列表")
        parity_get("/api/help-requests/overview", admin, "收尾概览")
        parity_get("/api/help-requests/mine", student, "收尾我的求助")
        parity_get("/api/service/tickets", admin, "收尾共享队列")
        parity_get("/api/service/tickets?status=rejected", admin, "收尾已驳回")
        parity_get(f"/api/service/tickets?student_id={STUDENT_ID}", admin, "收尾按学生")
        parity_get("/api/service/tickets", student, "收尾学生本人")
        check("他人求助不串号",
              all(r["student_id"] == STUDENT_ID for r in req("GET", JAVA, "/api/help-requests/mine", student).json()))
    finally:
        cleanup(help_ids, ticket_ids, marks)

    passed = sum(1 for _, ok, _ in results if ok)
    failed = [(name, detail) for name, ok, detail in results if not ok]
    print(f"\n{passed}/{len(results)} passed")
    for name, detail in failed:
        print(f"FAILED {name} :: {detail}")
    return 0 if not failed else 1


if __name__ == "__main__":
    raise SystemExit(main())
