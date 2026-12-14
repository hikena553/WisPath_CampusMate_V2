"""P9-A 验收：人文关怀中心 24 接口（/api/care-center/*）对拍与端到端冒烟。

用法：python tools/acceptance/java_p9a_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

覆盖：
- 概览 1、关怀日历 6（列表/新增/更新/删除/自动生成/按学生）、家访 4、正向激励 3、
  AI 建议 3（表扬/家访/关怀事项）、导出 5、心理台账 3（总览/详情/AI 关怀指令）。

对拍口径：
- 读接口逐字节精确对拍；
- CSV 导出按原始字节对拍（UTF-8 BOM + CRLF + 最小引号），并校验附件头；
- 写接口只在 Java 侧执行，随后两侧读取同一张表对拍，并用 mysql 校验落库副作用
  （通知 / 成长档案 / 家校台账 / 主动触达）；
- 鉴权 4xx 只比状态码，业务 4xx 连 detail 文案一起比（422 的 detail 是数组，不比文案）。
"""
from __future__ import annotations

import datetime
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from java_p5b_smoke import (  # noqa: E402
    JAVA,
    PY,
    check,
    login,
    mysql,
    parity_status,
    req,
    results,
)

PREFIX = "【验收】P9A"


def parity_detail(name: str, method: str, path: str, token: str | None, expected: int, **kw) -> None:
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
    detail = "" if ok else f"java={json.dumps(jb, ensure_ascii=False)[:300]} py={json.dumps(pb, ensure_ascii=False)[:300]}"
    check(name, ok, detail)


def parity_csv(name: str, path: str, token: str) -> None:
    jr = req("GET", JAVA, path, token)
    pr = req("GET", PY, path, token)
    ok = jr.status_code == 200 and pr.status_code == 200 and jr.content == pr.content
    detail = ""
    if not ok:
        detail = (f"status java={jr.status_code} py={pr.status_code} "
                  f"java_head={jr.content[:80]!r} py_head={pr.content[:80]!r}")
    check(name, ok, detail)


def cleanup(notif_base: int = 0) -> None:
    """清掉本轮与历史中断遗留的验收数据（按文案前缀 + 通知水位）。"""
    event_ids = mysql(f"SELECT id FROM care_events WHERE title LIKE '{PREFIX}%'").split()
    if event_ids:
        joined = ",".join(x.strip() for x in event_ids if x.strip())
        mysql(f"DELETE FROM care_events WHERE id IN ({joined})")
    mysql(f"DELETE FROM home_visit_records WHERE content LIKE '{PREFIX}%'")
    mysql(f"DELETE FROM praise_records WHERE reason LIKE '{PREFIX}%'")
    mysql(f"DELETE FROM growth_records WHERE description LIKE '{PREFIX}%'")
    mysql(f"DELETE FROM guardian_contact_logs WHERE content_summary LIKE '%{PREFIX}%'")
    mysql(f"DELETE FROM proactive_actions WHERE content LIKE '%{PREFIX}%'")
    if notif_base:
        mysql(f"DELETE FROM notifications WHERE id > {notif_base} "
              f"AND link IN ('/student/care','/student')")


def main() -> int:
    admin, _ = login(JAVA, "admin", "admin123")
    student_token, stu = login(JAVA, "2024001", "123456")
    check("logins", bool(admin and student_token))
    if not admin or not student_token:
        return 1

    notif_base = int(mysql("SELECT COALESCE(MAX(id),0) FROM notifications"))
    cleanup()
    sid = int(mysql("SELECT id FROM users WHERE username='2024001'"))
    today = datetime.date.today().isoformat()
    month = today[:7]
    prev_month = (datetime.date.today().replace(day=1) - datetime.timedelta(days=1)).isoformat()[:7]

    # ── 读接口对拍 ────────────────────────────────────────────
    parity_json("概览-默认月", "/api/care-center/overview", admin)
    parity_json("概览-指定月", f"/api/care-center/overview?month={prev_month}", admin)
    parity_json("关怀日历-列表", "/api/care-center/events", admin)
    parity_json("关怀日历-按月", f"/api/care-center/events?month={prev_month}", admin)
    parity_json("关怀日历-按学生", f"/api/care-center/events?student_id={sid}", admin)
    parity_json("家访-列表", "/api/care-center/visits", admin)
    parity_json("家访-按学生", f"/api/care-center/visits?student_id={sid}", admin)
    parity_json("激励-列表", "/api/care-center/praises", admin)
    parity_json("激励-按学生", f"/api/care-center/praises?student_id={sid}", admin)
    parity_json("AI-表扬建议", f"/api/care-center/ai/praise-suggestion/{sid}", admin)
    parity_json("AI-家访建议", f"/api/care-center/ai/visit-suggestion/{sid}", admin)
    parity_json("心理台账-总览", "/api/care-center/psychology/overview", admin)
    parity_json("心理台账-按等级", "/api/care-center/psychology/overview?level=severe", admin)
    parity_json("心理台账-按关键词", "/api/care-center/psychology/overview?keyword=张", admin)
    parity_json("心理台账-学生详情", f"/api/care-center/psychology/students/{sid}", admin)
    parity_json("心理台账-学生详情-指定月", f"/api/care-center/psychology/students/{sid}?month={prev_month}", admin)

    # ── 导出 CSV 对拍 ─────────────────────────────────────────
    parity_csv("导出-关怀事项", "/api/care-center/export/events.csv", admin)
    parity_csv("导出-家访", "/api/care-center/export/visits.csv", admin)
    parity_csv("导出-正向激励", "/api/care-center/export/praises.csv", admin)
    parity_csv("导出-匿名求助", "/api/care-center/export/help.csv", admin)
    parity_csv("导出-匿名求助-按状态", "/api/care-center/export/help.csv?status=pending", admin)
    parity_csv("导出-心理台账", "/api/care-center/export/psychology.csv", admin)
    csv = req("GET", JAVA, "/api/care-center/export/events.csv", admin)
    check("导出-BOM与附件头",
          csv.content.startswith(b"\xef\xbb\xbf")
          and 'attachment; filename="care-events.csv"' in csv.headers.get("content-disposition", ""),
          f"bom={csv.content[:3]!r} cd={csv.headers.get('content-disposition')}")

    # ── 鉴权 / 业务 4xx ───────────────────────────────────────
    parity_status("权限-学生访问关怀中心", "GET", "/api/care-center/overview", student_token, 403)
    parity_status("权限-学生访问心理台账", "GET", "/api/care-center/psychology/overview", student_token, 403)
    parity_detail("心理台账-学生不存在", "GET", "/api/care-center/psychology/students/999999", admin, 404)
    parity_detail("心理台账-月份非法", "GET", f"/api/care-center/psychology/students/{sid}?month=2026-13", admin, 400)
    parity_detail("AI-表扬建议-学生不存在", "GET", "/api/care-center/ai/praise-suggestion/999999", admin, 404)
    parity_detail("AI-家访建议-学生不存在", "GET", "/api/care-center/ai/visit-suggestion/999999", admin, 404)
    parity_detail("关怀日历-更新不存在", "PATCH", "/api/care-center/events/999999", admin, 404,
                  json={"status": "done"})
    parity_detail("家访-更新不存在", "PATCH", "/api/care-center/visits/999999", admin, 404,
                  json={"follow_up_status": "done"})
    parity_detail("激励-删除不存在", "DELETE", "/api/care-center/praises/999999", admin, 404)
    parity_detail("关怀日历-新增缺日期", "POST", "/api/care-center/events", admin, 422,
                  json={"title": PREFIX + "缺日期"})
    parity_detail("关怀日历-新增空标题", "POST", "/api/care-center/events", admin, 422,
                  json={"title": "", "event_date": today})
    parity_detail("家访-新增空内容", "POST", "/api/care-center/visits", admin, 422,
                  json={"student_id": sid, "visit_date": today, "content": ""})
    parity_detail("AI关怀指令-过短", "POST", f"/api/care-center/psychology/students/{sid}/ai-care", admin, 422,
                  json={"instruction": "短"})
    parity_detail("AI关怀指令-学生不存在", "POST", "/api/care-center/psychology/students/999999/ai-care",
                  admin, 404, json={"instruction": "请多关注这名学生的情绪状态"})

    # ── 写接口：关怀日历 ──────────────────────────────────────
    body = {"title": PREFIX + "关怀事项", "event_date": today, "note": "验收备注",
            "event_type": "difficulty", "care_method": "心理疏导", "student_id": sid}
    r = req("POST", JAVA, "/api/care-center/events", admin, json=body)
    created = r.json() if r.status_code == 200 else {}
    check("关怀日历-新增", r.status_code == 200, f"status={r.status_code} {r.text[:160]}")
    check("关怀日历-新增字段",
          created.get("event_type") == "difficulty" and created.get("care_method") == "心理疏导"
          and created.get("student_name") != "" and created.get("status") == "pending"
          and created.get("auto_generated") is False,
          json.dumps(created, ensure_ascii=False)[:200])
    eid = created.get("id", 0)
    notice = mysql(f"SELECT COUNT(*) FROM notifications WHERE related_id={eid} "
                   f"AND user_id={sid} AND link='/student/care'")
    check("关怀日历-新增通知", notice == "1", f"count={notice}")

    r = req("PATCH", JAVA, f"/api/care-center/events/{eid}", admin, json={"status": "done"})
    done = r.json() if r.status_code == 200 else {}
    check("关怀日历-完成", r.status_code == 200 and done.get("status") == "done"
          and bool(done.get("done_at")), json.dumps(done, ensure_ascii=False)[:200])
    r = req("PATCH", JAVA, f"/api/care-center/events/{eid}", admin, json={"status": "pending"})
    reopened = r.json() if r.status_code == 200 else {}
    check("关怀日历-恢复待办", r.status_code == 200 and reopened.get("status") == "pending"
          and reopened.get("done_at") is None, json.dumps(reopened, ensure_ascii=False)[:200])
    parity_json("关怀日历-新增后列表", "/api/care-center/events", admin)

    r = req("DELETE", JAVA, f"/api/care-center/events/{eid}", admin)
    check("关怀日历-删除", r.status_code == 200 and r.json().get("message") == "已删除", r.text[:120])
    parity_detail("关怀日历-重复删除", "DELETE", f"/api/care-center/events/{eid}", admin, 404)

    # ── 写接口：家访 ──────────────────────────────────────────
    body = {"student_id": sid, "visit_date": today, "method": "home",
            "content": PREFIX + "家访沟通内容", "follow_up": "一周后回访", "sync_to_guardian": True}
    r = req("POST", JAVA, "/api/care-center/visits", admin, json=body)
    visit = r.json() if r.status_code == 200 else {}
    check("家访-新增", r.status_code == 200 and visit.get("method") == "home"
          and visit.get("follow_up_status") == "pending" and visit.get("student_name") != "",
          f"status={r.status_code} {json.dumps(visit, ensure_ascii=False)[:200]}")
    vid = visit.get("id", 0)
    guardian = mysql(f"SELECT COUNT(*) FROM guardian_contact_logs WHERE student_id={sid} "
                     f"AND scene='CARE' AND channel='NOTE' AND status='DRAFT' "
                     f"AND content_summary LIKE '%{PREFIX}%'")
    growth = mysql(f"SELECT COUNT(*) FROM growth_records WHERE student_id={sid} AND type='CARE' "
                   f"AND title='家访记录（{today}）'")
    check("家访-同步家校台账", guardian == "1", f"count={guardian}")
    check("家访-同步成长档案", int(growth) >= 1, f"count={growth}")

    r = req("PATCH", JAVA, f"/api/care-center/visits/{vid}", admin,
            json={"follow_up_status": "done", "follow_up": "已完成回访"})
    updated = r.json() if r.status_code == 200 else {}
    check("家访-回访完成", r.status_code == 200 and updated.get("follow_up_status") == "done"
          and updated.get("follow_up_done_at") != "" and updated.get("follow_up") == "已完成回访",
          json.dumps(updated, ensure_ascii=False)[:200])
    notice = mysql(f"SELECT COUNT(*) FROM notifications WHERE related_id={vid} AND user_id={sid} "
                   f"AND title='老师的回访已完成'")
    check("家访-回访通知", notice == "1", f"count={notice}")
    parity_json("家访-新增后列表", f"/api/care-center/visits?student_id={sid}", admin)

    r = req("DELETE", JAVA, f"/api/care-center/visits/{vid}", admin)
    check("家访-删除", r.status_code == 200 and r.json().get("message") == "已删除", r.text[:120])
    parity_detail("家访-重复删除", "DELETE", f"/api/care-center/visits/{vid}", admin, 404)
    parity_json("家访-删除后列表", "/api/care-center/visits", admin)

    # ── 写接口：正向激励 ──────────────────────────────────────
    body = {"student_id": sid, "praise_type": "badge", "badge_name": "验收徽章",
            "reason": PREFIX + "表扬事由", "occurred_on": today}
    r = req("POST", JAVA, "/api/care-center/praises", admin, json=body)
    praise = r.json() if r.status_code == 200 else {}
    check("激励-新增", r.status_code == 200 and praise.get("praise_type") == "badge"
          and praise.get("occurred_on") == today and praise.get("student_name") != "",
          f"status={r.status_code} {json.dumps(praise, ensure_ascii=False)[:200]}")
    pid = praise.get("id", 0)
    notice = mysql(f"SELECT COUNT(*) FROM notifications WHERE related_id={pid} AND user_id={sid} "
                   f"AND title='你收到了一条正向激励'")
    check("激励-新增通知", notice == "1", f"count={notice}")
    parity_json("激励-新增后列表", f"/api/care-center/praises?student_id={sid}", admin)
    r = req("DELETE", JAVA, f"/api/care-center/praises/{pid}", admin)
    check("激励-删除", r.status_code == 200, r.text[:120])
    parity_detail("激励-重复删除", "DELETE", f"/api/care-center/praises/{pid}", admin, 404)

    # ── AI 关怀事项建议（先跑，避免自动生成占用待办） ────────
    r = req("POST", JAVA, "/api/care-center/ai/care-events?limit=2", admin)
    suggestion = r.json() if r.status_code == 200 else {}
    items = suggestion.get("items", [])
    check("AI-关怀事项建议", r.status_code == 200 and suggestion.get("created") == len(items) <= 2,
          json.dumps(suggestion, ensure_ascii=False)[:220])
    if items:
        notes = mysql(f"SELECT note FROM care_events WHERE id={items[0]['id']}")
        check("AI-关怀事项落库", "风险等级" in notes, notes[:120])
    parity_json("关怀日历-AI建议后列表", "/api/care-center/events", admin)

    # ── 自动生成关怀事项 ──────────────────────────────────────
    event_base = int(mysql("SELECT COALESCE(MAX(id),0) FROM care_events"))
    r = req("POST", JAVA, f"/api/care-center/events/generate?month={month}", admin)
    generated = r.json() if r.status_code == 200 else {}
    check("关怀日历-自动生成", r.status_code == 200 and isinstance(generated.get("created"), int)
          and generated.get("message") == f"已生成 {generated.get('created')} 条关怀事项",
          json.dumps(generated, ensure_ascii=False)[:160])
    r = req("POST", JAVA, f"/api/care-center/events/generate?month={month}", admin)
    again = r.json() if r.status_code == 200 else {}
    check("关怀日历-自动生成幂等", r.status_code == 200 and again.get("created") == 0, r.text[:120])
    parity_json("关怀日历-自动生成后列表", "/api/care-center/events", admin)

    # ── AI 关怀指令 ───────────────────────────────────────────
    instruction = PREFIX + "请多关注这名学生的情绪变化"
    r = req("POST", JAVA, f"/api/care-center/psychology/students/{sid}/ai-care", admin,
            json={"instruction": instruction, "tone": "warm"})
    care = r.json() if r.status_code == 200 else {}
    check("AI关怀指令-下发", r.status_code == 200 and care.get("ok") is True
          and instruction in str(care.get("content")) and care.get("event_id") and care.get("proactive_id"),
          f"status={r.status_code} {json.dumps(care, ensure_ascii=False)[:220]}")
    event_id = care.get("event_id", 0)
    note = mysql(f"SELECT note FROM care_events WHERE id={event_id}")
    proactive = mysql(f"SELECT COUNT(*) FROM proactive_actions WHERE id={care.get('proactive_id', 0)} "
                      f"AND rule_code='admin_ai_care' AND student_id={sid}")
    check("AI关怀指令-落库", note == instruction and proactive == "1", f"note={note[:80]} proactive={proactive}")
    parity_json("心理台账-AI指令后详情", f"/api/care-center/psychology/students/{sid}", admin)

    # ── 清理与汇总 ────────────────────────────────────────────
    cleanup(notif_base)
    mysql(f"DELETE FROM care_events WHERE id > {event_base} AND auto_generated=1")
    leftover = mysql(f"SELECT COUNT(*) FROM care_events WHERE title LIKE '{PREFIX}%'")
    check("清理-验收数据", leftover == "0", f"left={leftover}")

    passed = sum(1 for _, ok, _ in results if ok)
    print(f"\n===== P9-A 验收：{passed}/{len(results)} 通过 =====")
    for name, ok, detail in results:
        if not ok:
            print(f"FAIL {name} :: {detail}")
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
