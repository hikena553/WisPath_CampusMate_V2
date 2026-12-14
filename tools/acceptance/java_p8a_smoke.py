"""P8-A 验收：请假 10 接口（/api/leave/*）+ 统一审批门面 5 接口（/api/approval/*）。

用法：python tools/acceptance/java_p8a_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

对拍口径：
- 只读接口（my/all/pending/stats/suggest/flows/approval pending/stats）两侧逐字节精确对拍；
- 写接口只在 Java 侧执行并校验落库，随后两侧读同一张表做精确对拍
  （创建/撤销/审批会改状态，两侧都跑会互相污染）；
- /api/leave/{id}/analyze 走 LLM，输出非确定，仅比对状态码与结构；
- 收尾清理本批新建的 leave_requests / approval_instances / approval_steps /
  notifications / teacher_tasks(ALERT) / learning_events。
"""
from __future__ import annotations

import sys
import time
from datetime import date, timedelta
from pathlib import Path

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parent))
from java_p5b_smoke import (  # noqa: E402
    JAVA, PY, check, diff_exact, login, mysql, parity, parity_status, req, results,
)

MARK = "P8A-"
STUDENT_ID = 9  # 2024001 张三


def sql(query: str) -> str:
    return mysql(query)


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


def cleanup(leave_ids: list[int], alert_task_id: int, alert_task_max: int) -> None:
    if leave_ids:
        joined = ",".join(str(i) for i in leave_ids)
        sql(f"DELETE FROM approval_steps WHERE instance_id IN "
            f"(SELECT id FROM approval_instances WHERE business_type='leave' AND business_id IN ({joined}))")
        sql(f"DELETE FROM approval_instances WHERE business_type='leave' AND business_id IN ({joined})")
        sql(f"DELETE FROM notifications WHERE type='LEAVE' AND related_id IN ({joined})")
        sql(f"DELETE FROM notifications WHERE title='学生已销假' AND related_id IN ({joined})")
        sql(f"DELETE FROM learning_events WHERE object_type='leave' AND object_id IN ({joined})")
        sql(f"DELETE FROM leave_requests WHERE id IN ({joined})")
    # 只清理本次新建的频繁请假提醒任务，避免误删历史待办
    if alert_task_id > alert_task_max:
        sql(f"DELETE FROM teacher_tasks WHERE id={alert_task_id} AND source_type='ALERT'")


def main() -> int:
    wait_health()
    student, stu = login(JAVA, "2024001", "123456")
    student2, _ = login(JAVA, "2024002", "123456")
    admin, admin_user = login(JAVA, "admin", "admin123")
    check("三个账号登录成功", bool(student and student2 and admin))
    if not (student and student2 and admin):
        return 1

    tutor_id = sql(f"SELECT IFNULL(tutor_id,0) FROM users WHERE id={STUDENT_ID}").strip()
    alert_task_max = int((sql("SELECT IFNULL(MAX(id),0) FROM teacher_tasks") or "0").strip() or 0)
    today = date.today()
    created: list[int] = []
    stamp = str(int(time.time()))

    try:
        # ==================== 1. 只读接口精确对拍 ====================
        parity_get("/api/leave/my", student)
        parity_get("/api/leave/my", admin, "管理员本人")
        parity_get("/api/leave/all", admin)
        parity_get("/api/leave/all?status=approved", admin, "按状态")
        parity_get(f"/api/leave/all?student_id={STUDENT_ID}", admin, "按学生")
        parity_get("/api/leave/pending", admin)
        parity_get("/api/leave/stats", admin)
        parity_get("/api/approval/flows", admin)
        parity_get("/api/approval/pending", admin)
        parity_get("/api/approval/pending?kind=leave", admin, "只看请假")
        parity_get("/api/approval/pending?status=pending", admin, "只看待处理")
        parity_get("/api/approval/pending?kind=ticket&status=approved", admin, "工单已通过")
        parity_get("/api/approval/pending?kind=material", admin, "材料档案")
        parity_get("/api/approval/stats", admin)
        parity_get("/api/approval/stats?days=7", admin, "近七天")
        parity_get(f"/api/approval/stats?student_id={STUDENT_ID}", admin, "按学生")

        existing = req("GET", JAVA, "/api/leave/my", student).json()
        check("学生存在历史请假", len(existing) >= 1, str(len(existing)))
        for row in existing[:2]:
            parity_get(f"/api/leave/{row['id']}/suggest", admin,
                       f"建议（{row['leave_type']}/{row['status']}）")

        # ==================== 2. 鉴权与参数校验 ====================
        parity_status("匿名我的请假 401", "GET", "/api/leave/my", None, 401)
        parity_status("匿名新建请假 401", "POST", "/api/leave/create", None, 401,
                      json={"start_date": str(today), "end_date": str(today), "reason": "x",
                            "leave_type": "sick"})
        parity_status("匿名待审 401", "GET", "/api/leave/pending", None, 401)
        parity_status("匿名审批待办 401", "GET", "/api/approval/pending", None, 401)
        parity_status("学生访问待审 403", "GET", "/api/leave/pending", student, 403)
        parity_status("学生访问全量 403", "GET", "/api/leave/all", student, 403)
        parity_status("学生访问请假统计 403", "GET", "/api/leave/stats", student, 403)
        parity_status("学生访问审批待办 403", "GET", "/api/approval/pending", student, 403)
        parity_status("学生访问审批统计 403", "GET", "/api/approval/stats", student, 403)
        parity_status("开始日期早于今天 400", "POST", "/api/leave/create", student, 400,
                      json={"start_date": str(today - timedelta(days=1)),
                            "end_date": str(today), "reason": "测试", "leave_type": "sick"})
        parity_status("结束早于开始 400", "POST", "/api/leave/create", student, 400,
                      json={"start_date": str(today), "end_date": str(today - timedelta(days=1)),
                            "reason": "测试", "leave_type": "sick"})
        parity_status("请假超 15 天 400", "POST", "/api/leave/create", student, 400,
                      json={"start_date": str(today), "end_date": str(today + timedelta(days=20)),
                            "reason": "测试", "leave_type": "sick"})
        parity_status("缺字段 422", "POST", "/api/leave/create", student, 422,
                      json={"start_date": str(today), "end_date": str(today)})
        parity_status("撤销不存在 404", "DELETE", "/api/leave/999999999", student, 404)
        parity_status("销假不存在 404", "POST", "/api/leave/999999999/return", student, 404)
        parity_status("建议不存在 404", "GET", "/api/leave/999999999/suggest", admin, 404)
        parity_status("分析不存在 404", "GET", "/api/leave/999999999/analyze", admin, 404)
        parity_status("请假 ID 非数字 422", "GET", "/api/leave/abc/suggest", admin, 422)
        parity_status("审批不存在请假 404", "POST", "/api/approval/leave/999999999/review",
                      admin, 404, json={"action": "approve"})
        parity_status("审批类型非法 400", "POST", "/api/approval/weird/1/review",
                      admin, 400, json={"action": "approve"})
        parity_status("审批待办类型非法 400", "GET", "/api/approval/pending?kind=weird", admin, 400)
        parity_status("审批统计天数越界 422", "GET", "/api/approval/stats?days=0", admin, 422)
        parity_status("流程业务类型非法 400", "PUT", "/api/approval/flows/weird", admin, 400,
                      json={"nodes": [{"seq": 1}]})
        parity_status("流程缺节点 422", "PUT", "/api/approval/flows/leave", admin, 422, json={})
        parity_status("流程空节点 400", "PUT", "/api/approval/flows/leave", admin, 400,
                      json={"nodes": []})
        parity_status("流程节点重复 400", "PUT", "/api/approval/flows/leave", admin, 400,
                      json={"nodes": [{"seq": 1}, {"seq": 1}]})
        parity_status("流程节点从 0 开始 400", "PUT", "/api/approval/flows/leave", admin, 400,
                      json={"nodes": [{"seq": 0}]})

        # ==================== 3. 学生建假条 → 撤销 ====================
        reason_a = f"{MARK}撤销用例-{stamp}，身体不适需要外出就医检查"
        resp = req("POST", JAVA, "/api/leave/create", student,
                   json={"start_date": str(today), "end_date": str(today),
                         "reason": reason_a, "leave_type": "sick"})
        check("新建请假 200", resp.status_code == 200, resp.text[:200])
        leave_a = resp.json()
        created.append(leave_a["id"])
        check("新建请假字段完整",
              leave_a["student_id"] == STUDENT_ID and leave_a["student_name"] == "张三"
              and leave_a["start_date"] == str(today) and leave_a["end_date"] == str(today)
              and leave_a["leave_type"] == "sick" and leave_a["status"] == "pending"
              and leave_a["reject_reason"] is None and leave_a["return_confirmed"] is False
              and leave_a["return_confirmed_at"] is None
              and len(leave_a["created_at"]) == 19 and len(leave_a["updated_at"]) == 19,
              str(leave_a)[:260])
        check("新建请假落库（枚举名大写 / 本地时间）",
              sql(f"SELECT status,leave_type,return_confirmed,tutor_id IS NULL FROM leave_requests "
                  f"WHERE id={leave_a['id']}") == "PENDING\tSICK\t0\t1")
        check("学情事件写入 leave.apply",
              sql(f"SELECT COUNT(*) FROM learning_events WHERE object_type='leave' "
                  f"AND object_id={leave_a['id']} AND verb='leave.apply'") == "1")
        parity_get("/api/leave/my", student, "新建后我的请假")
        parity_get("/api/leave/pending", admin, "新建后待审")
        parity_get("/api/approval/pending?kind=leave&status=pending", admin, "新建后审批待办")
        parity_get(f"/api/leave/{leave_a['id']}/suggest", admin, "新建后建议")

        resp = req("DELETE", JAVA, f"/api/leave/{leave_a['id']}", student)
        check("撤销待审请假 200", resp.status_code == 200 and resp.json() == {"message": "已撤销"},
              resp.text[:160])
        check("撤销后行已删除",
              sql(f"SELECT COUNT(*) FROM leave_requests WHERE id={leave_a['id']}") == "0")
        parity_status("重复撤销 404", "DELETE", f"/api/leave/{leave_a['id']}", student, 404)

        # ==================== 4. 审批通过 → 销假 ====================
        resp = req("POST", JAVA, "/api/leave/create", student,
                   json={"start_date": str(today), "end_date": str(today + timedelta(days=1)),
                         "reason": f"{MARK}通过用例-{stamp}，参加学院组织的学科竞赛", "leave_type": "competition"})
        check("新建待通过请假 200", resp.status_code == 200, resp.text[:200])
        leave_b = resp.json()
        created.append(leave_b["id"])
        parity_status("非审批人不能审批（学生）403", "POST", f"/api/leave/{leave_b['id']}/review",
                      student, 403, json={"action": "approve"})
        parity_status("审批动作非法 400", "POST", f"/api/leave/{leave_b['id']}/review", admin, 400,
                      json={"action": "boom"})

        resp = req("POST", JAVA, f"/api/leave/{leave_b['id']}/review", admin, json={"action": "approve"})
        check("审批通过 200", resp.status_code == 200 and resp.json() == {"message": "已approve"},
              resp.text[:200])
        check("审批通过落库（状态/审批人）",
              sql(f"SELECT status,IFNULL(tutor_id,0),reject_reason IS NULL FROM leave_requests "
                  f"WHERE id={leave_b['id']}") == f"APPROVED\t{admin_user['id']}\t1",
              sql(f"SELECT status,IFNULL(tutor_id,0) FROM leave_requests WHERE id={leave_b['id']}"))
        check("审批实例与步骤落库",
              sql(f"SELECT i.status,i.current_seq,s.action FROM approval_instances i "
                  f"JOIN approval_steps s ON s.instance_id=i.id "
                  f"WHERE i.business_type='leave' AND i.business_id={leave_b['id']}") == "approved\t1\tapproved",
              sql(f"SELECT i.status,i.current_seq,s.action FROM approval_instances i "
                  f"JOIN approval_steps s ON s.instance_id=i.id "
                  f"WHERE i.business_type='leave' AND i.business_id={leave_b['id']}"))
        check("审批结果通知申请人",
              sql(f"SELECT content FROM notifications WHERE type='LEAVE' AND related_id={leave_b['id']} "
                  f"AND user_id={STUDENT_ID} ORDER BY id DESC LIMIT 1")
              == f"你的请假申请（competition，{today}~{today + timedelta(days=1)}）已通过",
              sql(f"SELECT content FROM notifications WHERE type='LEAVE' AND related_id={leave_b['id']} "
                  f"AND user_id={STUDENT_ID} ORDER BY id DESC LIMIT 1"))
        parity_status("已结束审批不可重复 400", "POST", f"/api/leave/{leave_b['id']}/review",
                      admin, 400, json={"action": "approve"})
        parity_get("/api/leave/my", student, "通过后我的请假")
        parity_get("/api/leave/pending", admin, "通过后待审")
        parity_get("/api/leave/stats", admin, "通过后统计")

        resp = req("POST", JAVA, f"/api/leave/{leave_b['id']}/return", student)
        check("销假 200", resp.status_code == 200
              and resp.json() == {"message": "已销假", "return_confirmed": True}, resp.text[:160])
        check("销假落库", sql(f"SELECT return_confirmed,return_confirmed_at IS NOT NULL "
                           f"FROM leave_requests WHERE id={leave_b['id']}") == "1\t1")
        if tutor_id and tutor_id != "0":
            check("销假通知导师",
                  sql(f"SELECT COUNT(*) FROM notifications WHERE title='学生已销假' "
                      f"AND related_id={leave_b['id']} AND user_id={tutor_id}") == "1")
        again = req("POST", JAVA, f"/api/leave/{leave_b['id']}/return", student)
        check("重复销假幂等", again.status_code == 200
              and again.json() == {"message": "已销假", "return_confirmed": True}, again.text[:160])
        parity_get("/api/leave/my", student, "销假后我的请假")

        # ==================== 5. 审批驳回 ====================
        resp = req("POST", JAVA, "/api/leave/create", student,
                   json={"start_date": str(today), "end_date": str(today),
                         "reason": "临时有事", "leave_type": "other"})
        check("新建待驳请假 200", resp.status_code == 200, resp.text[:200])
        leave_c = resp.json()
        created.append(leave_c["id"])
        reject_reason = "证明材料不足，请补充后重新提交"
        resp = req("POST", JAVA, f"/api/approval/leave/{leave_c['id']}/review", admin,
                   json={"action": "reject", "reject_reason": reject_reason})
        check("门面驳回 200", resp.status_code == 200 and resp.json() == {"message": "已reject"},
              resp.text[:200])
        check("驳回落库（状态/原因）",
              sql(f"SELECT status,reject_reason FROM leave_requests WHERE id={leave_c['id']}")
              == f"REJECTED\t{reject_reason}")
        check("驳回通知内容",
              sql(f"SELECT content FROM notifications WHERE type='LEAVE' AND related_id={leave_c['id']} "
                  f"AND user_id={STUDENT_ID} ORDER BY id DESC LIMIT 1")
              == f"你的请假申请已未通过，原因：{reject_reason}",
              sql(f"SELECT content FROM notifications WHERE type='LEAVE' AND related_id={leave_c['id']} "
                  f"AND user_id={STUDENT_ID} ORDER BY id DESC LIMIT 1"))
        parity_get(f"/api/leave/{leave_c['id']}/suggest", admin, "驳回后建议（风险项）")
        parity_get("/api/leave/all?status=rejected", admin, "驳回后按状态")
        parity_get("/api/approval/pending?kind=leave&status=rejected", admin, "驳回后审批待办")

        # ==================== 6. 频繁请假闭环（ALERT 待办） ====================
        freq_ids: list[int] = []
        for idx in range(2):
            resp = req("POST", JAVA, "/api/leave/create", student,
                       json={"start_date": str(today), "end_date": str(today),
                             "reason": f"{MARK}频繁请假{idx}-{stamp}，外出参加比赛", "leave_type": "competition"})
            row = resp.json()
            created.append(row["id"])
            freq_ids.append(row["id"])
            req("POST", JAVA, f"/api/leave/{row['id']}/review", admin, json={"action": "approve"})
        if tutor_id and tutor_id != "0":
            alert = sql("SELECT id,title,detail,status FROM teacher_tasks WHERE source_type='ALERT' "
                        f"AND source_id={STUDENT_ID} AND teacher_id={tutor_id} ORDER BY id DESC LIMIT 1")
            check("频繁请假生成跟进待办",
                  "频繁请假跟进：张三" in alert and "近30天" in alert, alert)
            check("跟进待办未办结", alert.endswith("PENDING"), alert)
            alert_id = int(alert.split("\t")[0]) if alert else 0
        else:
            alert_id = 0
            check("学生无导师，跳过频繁请假待办", True, "tutor_id=0")

        # ==================== 7. AI 分析（内容非确定，仅校验结构） ====================
        jr = req("GET", JAVA, f"/api/leave/{leave_c['id']}/analyze", admin)
        check("AI 分析返回 200", jr.status_code == 200, jr.text[:160])
        body = jr.json() if jr.status_code == 200 else {}
        check("AI 分析结构完整",
              isinstance(body.get("suggestion"), str) and isinstance(body.get("reason"), str)
              and body.get("suggestion") in ("approve", "reject") and len(body.get("reason")) > 0,
              str(body)[:200])

        # ==================== 8. 收尾对拍 ====================
        parity_get("/api/leave/my", student, "收尾我的请假")
        parity_get("/api/leave/all", admin, "收尾全量")
        parity_get("/api/leave/pending", admin, "收尾待审")
        parity_get("/api/leave/stats", admin, "收尾请假统计")
        parity_get("/api/approval/pending", admin, "收尾审批待办")
        parity_get("/api/approval/stats", admin, "收尾审批统计")
        parity_get("/api/approval/flows", admin, "收尾流程配置")
        check("收尾：本批假条均已落库", all(
            sql(f"SELECT COUNT(*) FROM leave_requests WHERE id={i}") == "1" for i in freq_ids))
        check("他人请假不串号",
              all(row["student_id"] == STUDENT_ID for row in req("GET", JAVA, "/api/leave/my", student).json()))
    finally:
        cleanup(created, locals().get("alert_id", 0), alert_task_max)

    passed = sum(1 for _, ok, _ in results if ok)
    failed = [(name, detail) for name, ok, detail in results if not ok]
    print(f"\n{passed}/{len(results)} passed")
    for name, detail in failed:
        print(f"FAILED {name} :: {detail}")
    return 0 if not failed else 1


if __name__ == "__main__":
    raise SystemExit(main())
