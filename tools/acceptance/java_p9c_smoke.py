"""P9-C 验收：crisis 13 + guardians 16 = 29 接口对拍与端到端冒烟。

用法：python tools/acceptance/java_p9c_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

对拍口径：
- 读接口逐字节精确对拍（动态时间戳 generated_at 忽略；列表/字典顺序保持一致）；
- Excel 导出（crisis 档案 / guardian 台账 / 导入模板）按 sheet 名 + 单元格内容对拍
  （openpyxl 读回；二进制 ZIP 头不做字节级比较）；
- 写接口只在 Java 侧执行，随后用 mysql 校验落库副作用（干预历史 / UTC 时间口径 /
  教师任务同步 / 学生关怀通知 / 危机约谈台账 / 成长档案 / 短信预留桩 / 分享链接）；
- 鉴权 4xx 只比状态码，业务 4xx 连 detail 文案一起比（422 的 detail 是数组，不比文案）；
- 已知差异：Python `/api/crisis/monthly-report?month=` 因 naive/aware datetime 相减
  抛 500，Java 侧解析为本地月起始后正常返回 200（见 P9 进度文档）。
"""
from __future__ import annotations

import datetime
import io
import json
import sys
import time
from pathlib import Path
from urllib.parse import quote

from openpyxl import Workbook, load_workbook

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

PREFIX = "【验收】P9C"


# ── 对拍辅助 ────────────────────────────────────────────────


def parity_detail(name: str, method: str, path: str, token: str | None,
                  expected: int, **kw) -> None:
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


def parity_json(name: str, path: str, token: str | None,
                ignore: tuple[str, ...] = (), sort_list: bool = False) -> None:
    jr = req("GET", JAVA, path, token)
    pr = req("GET", PY, path, token)
    if jr.status_code != pr.status_code:
        check(name, False, f"status java={jr.status_code} py={pr.status_code} "
                           f"java={jr.text[:120]} py={pr.text[:120]}")
        return
    try:
        jb, pb = jr.json(), pr.json()
    except Exception:
        check(name, False, f"non-json java={jr.text[:100]} py={pr.text[:100]}")
        return
    if isinstance(jb, dict) and isinstance(pb, dict):
        for key in ignore:
            jb.pop(key, None)
            pb.pop(key, None)
    if sort_list and isinstance(jb, list) and isinstance(pb, list):
        key = lambda x: json.dumps(x, ensure_ascii=False, sort_keys=True)  # noqa: E731
        jb, pb = sorted(jb, key=key), sorted(pb, key=key)
    ok = jb == pb
    detail = "" if ok else (f"java={json.dumps(jb, ensure_ascii=False)[:260]} "
                            f"py={json.dumps(pb, ensure_ascii=False)[:260]}")
    check(name, ok, detail)


def _norm(v):
    if isinstance(v, float) and v.is_integer():
        return int(v)
    return v


def parity_xlsx(name: str, path: str, token: str | None) -> None:
    jr = req("GET", JAVA, path, token)
    pr = req("GET", PY, path, token)
    if jr.status_code != 200 or pr.status_code != 200:
        check(name, False, f"status java={jr.status_code} py={pr.status_code}")
        return
    try:
        wj = load_workbook(io.BytesIO(jr.content), data_only=True)
        wp = load_workbook(io.BytesIO(pr.content), data_only=True)
    except Exception as ex:  # noqa: BLE001
        check(name, False, f"解析失败: {ex}")
        return
    sj, sp = wj.active, wp.active
    rows_j = [[_norm(c.value) for c in row] for row in sj.iter_rows()]
    rows_p = [[_norm(c.value) for c in row] for row in sp.iter_rows()]
    ok = wj.sheetnames == wp.sheetnames and rows_j == rows_p
    detail = ""
    if not ok:
        if wj.sheetnames != wp.sheetnames:
            detail = f"sheets java={wj.sheetnames} py={wp.sheetnames}"
        else:
            detail = f"rows java={len(rows_j)} py={len(rows_p)}"
            for i in range(max(len(rows_j), len(rows_p))):
                rj = rows_j[i] if i < len(rows_j) else None
                rp = rows_p[i] if i < len(rows_p) else None
                if rj != rp:
                    detail += f" 首个差异行#{i + 1} java={rj} py={rp}"
                    break
    check(name, ok, detail)


# ── 数据准备 / 清理 ─────────────────────────────────────────


def cleanup() -> None:
    aids = [x.strip() for x in
            mysql(f"SELECT id FROM ai_dialog_summaries WHERE summary LIKE '{PREFIX}%'").split() if x.strip()]
    if aids:
        joined = ",".join(aids)
        mysql(f"DELETE FROM crisis_interventions WHERE alert_id IN ({joined})")
        mysql(f"DELETE FROM notifications WHERE related_id IN ({joined}) "
              f"AND title='老师想关心你一下'")
        mysql(f"DELETE FROM ai_dialog_summaries WHERE id IN ({joined})")
    mysql(f"DELETE FROM teacher_tasks WHERE title LIKE '{PREFIX}%'")

    lids = [x.strip() for x in
            mysql(f"SELECT id FROM guardian_contact_logs WHERE content_summary LIKE '{PREFIX}%'").split()
            if x.strip()]
    if lids:
        joined = ",".join(lids)
        mysql(f"DELETE FROM guardian_share_links WHERE log_id IN ({joined})")
        mysql(f"DELETE FROM notifications WHERE related_id IN ({joined}) "
              f"AND title='家长已查看沟通记录'")
        mysql(f"DELETE FROM guardian_contact_logs WHERE id IN ({joined})")
    mysql(f"DELETE FROM guardians WHERE name LIKE '{PREFIX}%'")
    mysql(f"DELETE FROM growth_records WHERE title LIKE '家校沟通（%' "
          f"AND description LIKE '{PREFIX}%'")
    mysql(f"DELETE FROM sms_logs WHERE content LIKE '{PREFIX}%'")


def build_import_xlsx(rows: list[tuple], header: tuple = ("学号", "姓名", "场景", "渠道", "内容摘要", "记录时间")) -> bytes:
    wb = Workbook()
    ws = wb.active
    ws.title = "台账导入"
    ws.append(list(header))
    for row in rows:
        ws.append(list(row))
    buf = io.BytesIO()
    wb.save(buf)
    return buf.getvalue()


def main() -> int:
    admin, admin_user = login(JAVA, "admin", "admin123")
    student_token, _ = login(JAVA, "2024001", "123456")
    check("logins", bool(admin and student_token))
    if not admin or not student_token:
        return 1

    cleanup()
    admin_id = int(admin_user["id"])
    sid = int(mysql("SELECT id FROM users WHERE username='2024001'"))
    today = datetime.date.today().isoformat()
    today_month = today[:7]
    cjk_parent = quote("约谈家长")

    # ══════════════ A. crisis 读接口 / 鉴权 / 导出（13 接口覆盖） ══════════════
    parity_json("crisis-配置", "/api/crisis/config", admin)
    parity_json("crisis-分析-默认", "/api/crisis/analytics", admin)
    parity_json("crisis-分析-参数", "/api/crisis/analytics?days=90&top_n=5", admin)
    parity_json("crisis-研判-默认", "/api/crisis/analytics/insight", admin, ignore=("generated_at",))
    parity_json("crisis-研判-参数", "/api/crisis/analytics/insight?days=7", admin, ignore=("generated_at",))
    parity_json("crisis-待随访", "/api/crisis/follow-up-due", admin)
    parity_json("crisis-预警列表", "/api/crisis/alerts", admin)
    parity_json("crisis-预警-已闭环", "/api/crisis/alerts?resolved=true", admin)
    parity_json("crisis-预警-未闭环", "/api/crisis/alerts?resolved=false", admin)
    parity_json("crisis-学生预警", "/api/crisis/students/939/alerts", admin)
    parity_json("crisis-月报-默认", "/api/crisis/monthly-report", admin)
    parity_json("crisis-月报-指定天数", "/api/crisis/monthly-report?days=7", admin)
    parity_json("crisis-月报-班级", "/api/crisis/monthly-report?class_group_id=1", admin)
    parity_detail("crisis-月报-非法月份", "GET", "/api/crisis/monthly-report?month=2026-13", admin, 400)

    # Python 现状：指定 month 因 naive/aware 相减抛 500；Java 修复后正常返回
    jr = req("GET", JAVA, "/api/crisis/monthly-report?month=2026-11", admin)
    pr = req("GET", PY, "/api/crisis/monthly-report?month=2026-11", admin)
    jb = jr.json() if jr.status_code == 200 else {}
    check("crisis-月报-指定月-Java修复",
          jr.status_code == 200 and jb.get("month") == "2026-11"
          and isinstance(jb.get("analytics"), dict) and isinstance(jb.get("rows"), list),
          f"java={jr.status_code} month={jb.get('month')}")
    check("crisis-月报-指定月-Python现状500", pr.status_code == 500,
          f"py={pr.status_code}")

    parity_detail("crisis-预警-不存在学生预警为空", "GET", "/api/crisis/students/999999/alerts", admin, 200)
    parity_json("crisis-建议-轻度", "/api/crisis/222/advice", admin, ignore=("generated_at",))
    parity_detail("crisis-建议-不存在", "GET", "/api/crisis/999999/advice", admin, 404)
    parity_detail("crisis-干预历史-不存在", "GET", "/api/crisis/999999/interventions", admin, 404)

    parity_xlsx("crisis-档案导出-全部", "/api/crisis/students/939/export", admin)
    parity_xlsx("crisis-档案导出-等级", "/api/crisis/students/939/export?level=severe", admin)
    parity_xlsx("crisis-档案导出-干预类型",
                f"/api/crisis/students/939/export?intervention_type={cjk_parent}", admin)
    parity_xlsx("crisis-档案导出-闭环", "/api/crisis/students/939/export?resolved=true", admin)
    parity_xlsx("crisis-档案导出-时间范围",
                "/api/crisis/students/939/export?start=2026-01-01&end=2026-12-31", admin)
    parity_detail("crisis-导出-非法等级", "GET",
                  "/api/crisis/students/939/export?level=bogus", admin, 400)
    parity_detail("crisis-导出-非法干预类型", "GET",
                  f"/api/crisis/students/939/export?intervention_type={quote('乱写')}", admin, 400)
    parity_detail("crisis-导出-非法日期", "GET",
                  "/api/crisis/students/939/export?start=2026/01/01", admin, 400)
    parity_detail("crisis-导出-学生不存在", "GET",
                  "/api/crisis/students/999999/export", admin, 404)

    hdr = req("GET", JAVA, f"/api/crisis/students/{sid}/export", admin)
    check("crisis-导出-响应头",
          "spreadsheetml" in hdr.headers.get("content-type", "")
          and "attachment; filename*=UTF-8''crisis-archive-" in hdr.headers.get("content-disposition", ""),
          f"ct={hdr.headers.get('content-type')} cd={hdr.headers.get('content-disposition')}")

    parity_status("权限-学生访问危机列表", "GET", "/api/crisis/alerts", student_token, 403)
    parity_status("权限-学生访问危机分析", "GET", "/api/crisis/analytics", student_token, 403)
    parity_status("权限-学生访问危机配置", "GET", "/api/crisis/config", student_token, 403)
    parity_status("权限-学生改危机配置", "PUT", "/api/crisis/config", student_token, 403,
                  json={"keywords": ["x"], "notify_counselor": True})
    parity_status("权限-学生访问月报", "GET", "/api/crisis/monthly-report", student_token, 403)
    parity_status("权限-学生导出档案", "GET", f"/api/crisis/students/{sid}/export",
                  student_token, 403)

    # ══════════════ B. crisis 写接口：干预 / 闭环 / 重开 ══════════════
    mysql(f"INSERT INTO ai_dialog_summaries (student_id, summary, level, keywords_matched, resolved, "
          f"created_at, triage_status) VALUES ({sid}, '{PREFIX}测试预警', 'MILD', '失眠,焦虑', 0, "
          f"UTC_TIMESTAMP(), 'alert')")
    aid = int(mysql(f"SELECT id FROM ai_dialog_summaries WHERE summary='{PREFIX}测试预警' "
                    f"ORDER BY id DESC LIMIT 1"))
    mysql(f"INSERT INTO teacher_tasks (teacher_id, source_type, source_id, student_id, title, detail, "
          f"status, priority, rule_code, created_at, updated_at) VALUES "
          f"({admin_id},'ALERT',{aid},{sid},'{PREFIX}危机跟进任务','验收用','PENDING','MID',"
          f"'crisis_open',NOW(),NOW())")
    tid = int(mysql(f"SELECT id FROM teacher_tasks WHERE title='{PREFIX}危机跟进任务' "
                    f"ORDER BY id DESC LIMIT 1"))

    parity_json("crisis-预警列表-含测试预警", "/api/crisis/alerts", admin)
    parity_json("crisis-学生预警-含测试预警", f"/api/crisis/students/{sid}/alerts", admin)
    parity_detail("crisis-闭环-未登记干预", "POST", f"/api/crisis/{aid}/resolve", admin, 400,
                  json={"resolved": True})
    parity_detail("crisis-干预-非法类型", "POST", f"/api/crisis/{aid}/intervene", admin, 400,
                  json={"intervention_type": "乱写"})
    parity_detail("crisis-闭环-不存在", "POST", "/api/crisis/999999/resolve", admin, 404,
                  json={"resolved": True})
    parity_detail("crisis-干预-不存在", "POST", "/api/crisis/999999/intervene", admin, 404,
                  json={"intervention_type": "约谈家长"})
    jr = req("POST", JAVA, f"/api/crisis/{aid}/intervene", admin,
             json={"intervention_type": "谈话", "follow_up_date": "2026/12/01"})
    pr = req("POST", PY, f"/api/crisis/{aid}/intervene", admin,
             json={"intervention_type": "谈话", "follow_up_date": "2026/12/01"})
    check("crisis-干预-非法随访日期-Java校验400",
          jr.status_code == 400 and "follow_up_date" in str(jr.json().get("detail")),
          f"java={jr.status_code} {jr.text[:120]}")
    check("crisis-干预-非法随访日期-Python现状500", pr.status_code == 500,
          f"py={pr.status_code}")

    note1 = PREFIX + "约谈家长记录"
    r = req("POST", JAVA, f"/api/crisis/{aid}/intervene", admin,
            json={"intervention_type": "约谈家长", "intervention_note": note1,
                  "follow_up_date": today, "resolved": False})
    check("crisis-干预-约谈家长", r.status_code == 200
          and r.json().get("message") == "干预记录已保存", r.text[:160])
    iv = mysql(f"SELECT intervention_type, note, follow_up_date FROM crisis_interventions "
               f"WHERE alert_id={aid} ORDER BY id DESC LIMIT 1")
    check("crisis-干预-历史落库",
          iv == f"约谈家长\t{note1}\t{today}", repr(iv))
    diff = mysql(f"SELECT ABS(TIMESTAMPDIFF(SECOND, created_at, UTC_TIMESTAMP())) "
                 f"FROM crisis_interventions WHERE alert_id={aid} ORDER BY id DESC LIMIT 1")
    check("crisis-干预-历史UTC时间", diff.isdigit() and int(diff) < 120, f"diff={diff}s")
    al = mysql(f"SELECT intervention_type, intervention_note, follow_up_date, resolved, "
               f"resolved_by IS NULL, resolved_at IS NULL FROM ai_dialog_summaries WHERE id={aid}")
    check("crisis-干预-预警字段",
          al == f"PARENT_MEETING\t{note1}\t{today}\t0\t1\t1", repr(al))
    tk = mysql(f"SELECT status, done_at IS NULL FROM teacher_tasks WHERE id={tid}")
    check("crisis-干预-未闭环任务仍待办", tk == "PENDING\t1", repr(tk))
    n = mysql(f"SELECT COUNT(*) FROM notifications WHERE user_id={sid} AND related_id={aid} "
              f"AND title='老师想关心你一下' AND type='SYSTEM' AND link='/student/care' "
              f"AND level='NORMAL'")
    check("crisis-干预-学生关怀通知", n == "1", f"count={n}")
    gl = mysql(f"SELECT scene, channel, status, student_id, teacher_id, guardian_id IS NULL, "
               f"is_deleted FROM guardian_contact_logs WHERE content_summary='{note1}'")
    check("crisis-干预-约谈家长台账",
          gl == f"CRISIS\tNOTE\tDRAFT\t{sid}\t{admin_id}\t1\t0", repr(gl))
    crisis_log_raw = mysql(f"SELECT id FROM guardian_contact_logs WHERE "
                           f"content_summary='{note1}' ORDER BY id DESC LIMIT 1")
    crisis_log_id = int(crisis_log_raw) if crisis_log_raw.isdigit() else 0

    jr = req("GET", JAVA, f"/api/crisis/{aid}/interventions", admin)
    pr = req("GET", PY, f"/api/crisis/{aid}/interventions", admin)
    jl = jr.json() if jr.status_code == 200 else []
    first = jl[0] if jl else {}
    check("crisis-干预历史-Java读取",
          jr.status_code == 200 and len(jl) == 1 and first.get("alert_id") == aid
          and first.get("teacher_id") == admin_id and first.get("intervention_type") == "约谈家长"
          and first.get("note") == note1 and first.get("follow_up_date") == today
          and bool(first.get("created_at")),
          json.dumps(jl, ensure_ascii=False)[:260])
    check("crisis-干预历史-Python现状500", pr.status_code == 500, f"py={pr.status_code}")
    parity_json("crisis-预警列表-干预后", "/api/crisis/alerts", admin)
    parity_json("crisis-待随访-对拍", "/api/crisis/follow-up-due", admin)
    parity_xlsx("crisis-档案导出-测试学生", f"/api/crisis/students/{sid}/export", admin)

    r = req("POST", JAVA, f"/api/crisis/{aid}/resolve", admin, json={"resolved": True})
    check("crisis-闭环-成功", r.status_code == 200 and r.json().get("message") == "已更新", r.text[:160])
    al = mysql(f"SELECT resolved, resolved_by, resolved_at IS NOT NULL, "
               f"ABS(TIMESTAMPDIFF(SECOND, resolved_at, UTC_TIMESTAMP())) "
               f"FROM ai_dialog_summaries WHERE id={aid}")
    parts = al.split("\t")
    check("crisis-闭环-预警落库", parts[:3] == ["1", str(admin_id), "1"],
          repr(al))
    check("crisis-闭环-UTC时间", len(parts) == 4 and parts[3].isdigit() and int(parts[3]) < 120,
          repr(al))
    tk = mysql(f"SELECT status, done_at IS NOT NULL, "
               f"ABS(TIMESTAMPDIFF(SECOND, done_at, UTC_TIMESTAMP())) FROM teacher_tasks WHERE id={tid}")
    tparts = tk.split("\t")
    check("crisis-闭环-任务办结", tparts[:2] == ["DONE", "1"], repr(tk))
    check("crisis-闭环-任务UTC时间", len(tparts) == 3 and tparts[2].isdigit() and int(tparts[2]) < 120,
          repr(tk))
    n = mysql(f"SELECT COUNT(*) FROM notifications WHERE user_id={sid} AND related_id={aid} "
              f"AND title='老师想关心你一下'")
    check("crisis-闭环-关怀通知去重", n == "1", f"count={n}")
    parity_json("crisis-预警列表-闭环后", "/api/crisis/alerts", admin)
    parity_json("crisis-预警-已闭环-含测试", "/api/crisis/alerts?resolved=true", admin)
    parity_json("crisis-预警-未闭环-不含测试", "/api/crisis/alerts?resolved=false", admin)
    parity_json("crisis-待随访-闭环后", "/api/crisis/follow-up-due", admin)
    parity_xlsx("crisis-档案导出-闭环后", f"/api/crisis/students/{sid}/export", admin)

    r = req("POST", JAVA, f"/api/crisis/{aid}/resolve", admin, json={"resolved": False})
    check("crisis-重开-成功", r.status_code == 200 and r.json().get("message") == "已更新", r.text[:160])
    al = mysql(f"SELECT resolved, resolved_by IS NULL, resolved_at IS NULL "
               f"FROM ai_dialog_summaries WHERE id={aid}")
    check("crisis-重开-清空闭环字段", al == "0\t1\t1", repr(al))
    tk = mysql(f"SELECT status, done_at IS NULL FROM teacher_tasks WHERE id={tid}")
    check("crisis-重开-恢复待办", tk == "PENDING\t1", repr(tk))
    parity_json("crisis-预警列表-重开后", "/api/crisis/alerts", admin)
    parity_json("crisis-待随访-重开后", "/api/crisis/follow-up-due", admin)

    time.sleep(1.1)
    note2 = PREFIX + "二次谈话"
    r = req("POST", JAVA, f"/api/crisis/{aid}/intervene", admin,
            json={"intervention_type": "谈话", "intervention_note": note2, "resolved": True})
    check("crisis-干预-谈话并闭环", r.status_code == 200
          and r.json().get("message") == "干预记录已保存", r.text[:160])
    al = mysql(f"SELECT intervention_type, intervention_note, follow_up_date IS NULL, resolved, "
               f"resolved_by, resolved_at IS NOT NULL FROM ai_dialog_summaries WHERE id={aid}")
    check("crisis-干预-可空字段显式清空",
          al == f"TALK\t{note2}\t1\t1\t{admin_id}\t1", repr(al))
    tk = mysql(f"SELECT status, done_at IS NOT NULL FROM teacher_tasks WHERE id={tid}")
    check("crisis-干预-闭环任务办结", tk == "DONE\t1", repr(tk))
    ivcount = mysql(f"SELECT COUNT(*) FROM crisis_interventions WHERE alert_id={aid}")
    check("crisis-干预-多次留历史", ivcount == "2", f"count={ivcount}")
    jr = req("GET", JAVA, f"/api/crisis/{aid}/interventions", admin)
    pr = req("GET", PY, f"/api/crisis/{aid}/interventions", admin)
    jl = jr.json() if jr.status_code == 200 else []
    check("crisis-干预历史-两次Java读取",
          jr.status_code == 200 and len(jl) == 2
          and jl[0].get("intervention_type") == "谈话" and jl[0].get("note") == note2
          and jl[0].get("follow_up_date") is None
          and jl[1].get("intervention_type") == "约谈家长" and jl[1].get("note") == note1
          and jl[1].get("follow_up_date") == today,
          json.dumps(jl, ensure_ascii=False)[:300])
    check("crisis-干预历史-两次Python现状500", pr.status_code == 500, f"py={pr.status_code}")
    parity_xlsx("crisis-档案导出-最终态", f"/api/crisis/students/{sid}/export", admin)
    parity_xlsx("crisis-档案导出-已闭环筛选",
                f"/api/crisis/students/{sid}/export?resolved=true", admin)

    # 配置读写 + 恢复原值
    cfg0 = req("GET", JAVA, "/api/crisis/config", admin).json()
    try:
        parity_detail("crisis-配置-空敏感词", "PUT", "/api/crisis/config", admin, 400,
                      json={"keywords": ["", "  "], "notify_counselor": True})
        r = req("PUT", JAVA, "/api/crisis/config", admin,
                json={"keywords": [PREFIX + "失眠", " " + PREFIX + "焦虑 ", ""],
                      "notify_counselor": False})
        saved = r.json() if r.status_code == 200 else {}
        check("crisis-配置-保存",
              r.status_code == 200 and saved == {
                  "message": "算法配置已保存",
                  "keywords": [PREFIX + "失眠", PREFIX + "焦虑"],
                  "notify_counselor": False},
              f"status={r.status_code} {json.dumps(saved, ensure_ascii=False)[:200]}")
        db_cfg = mysql("SELECT value FROM system_settings WHERE `key`='crisis_keywords'")
        db_notify = mysql("SELECT value FROM system_settings WHERE `key`='auto_notify_counselor'")
        check("crisis-配置-落库",
              db_cfg == PREFIX + "失眠," + PREFIX + "焦虑" and db_notify == "false",
              f"keywords={db_cfg} notify={db_notify}")
        parity_json("crisis-配置-保存后对拍", "/api/crisis/config", admin)
    finally:
        req("PUT", JAVA, "/api/crisis/config", admin,
            json={"keywords": cfg0.get("keywords", []),
                  "notify_counselor": cfg0.get("notify_counselor", False)})
    parity_json("crisis-配置-恢复后对拍", "/api/crisis/config", admin)
    check("crisis-配置-恢复原值",
          req("GET", JAVA, "/api/crisis/config", admin).json() == cfg0, "")

    # ══════════════ C. guardians 读接口 / 鉴权（16 接口覆盖） ══════════════
    parity_json("guardians-联系人列表", f"/api/guardians?student_id={sid}", admin)
    parity_json("guardians-联系人-无学生为空", "/api/guardians?student_id=999999", admin)
    parity_json("guardians-台账列表", "/api/guardians/logs", admin)
    parity_json("guardians-台账按学生", f"/api/guardians/logs?student_id={sid}", admin)
    parity_json("guardians-台账分页", "/api/guardians/logs/page", admin)
    parity_json("guardians-台账分页-参数",
                "/api/guardians/logs/page?page=1&page_size=2&scene=care&channel=note", admin)
    parity_json("guardians-台账分页-关键词",
                f"/api/guardians/logs/page?keyword={quote('家长')}", admin)
    parity_json("guardians-概览", "/api/guardians/overview", admin)
    parity_json("guardians-概览-天数", "/api/guardians/overview?days=7", admin)
    parity_json("guardians-概览-学生", f"/api/guardians/overview?days=30&student_id={sid}", admin)

    parity_detail("guardians-联系人缺学生参数", "GET", "/api/guardians", admin, 422)
    parity_detail("guardians-概览-days越界", "GET", "/api/guardians/overview?days=0", admin, 422)
    parity_detail("guardians-分页-page非法", "GET", "/api/guardians/logs/page?page=0", admin, 422)
    parity_detail("guardians-分页-page_size越界", "GET",
                  "/api/guardians/logs/page?page_size=101", admin, 422)
    parity_detail("guardians-分页-非法日期", "GET",
                  "/api/guardians/logs/page?start=2026/01/01", admin, 422)

    parity_xlsx("guardians-导出-全部", "/api/guardians/logs/export", admin)
    parity_xlsx("guardians-导出-按学生", f"/api/guardians/logs/export?student_id={sid}", admin)
    parity_xlsx("guardians-导出-筛选", "/api/guardians/logs/export?scene=care&channel=note", admin)
    parity_xlsx("guardians-导入模板", "/api/guardians/logs/import-template", admin)

    gx = req("GET", JAVA, "/api/guardians/logs/export", admin)
    check("guardians-导出-响应头",
          "spreadsheetml" in gx.headers.get("content-type", "")
          and "attachment; filename*=UTF-8''" in gx.headers.get("content-disposition", ""),
          f"ct={gx.headers.get('content-type')} cd={gx.headers.get('content-disposition')}")

    parity_status("权限-学生访问联系人", "GET", f"/api/guardians?student_id={sid}",
                  student_token, 403)
    parity_status("权限-学生访问台账", "GET", "/api/guardians/logs", student_token, 403)
    parity_status("权限-学生访问概览", "GET", "/api/guardians/overview", student_token, 403)
    parity_status("权限-学生访问导出", "GET", "/api/guardians/logs/export", student_token, 403)
    parity_status("权限-学生访问模板", "GET", "/api/guardians/logs/import-template",
                  student_token, 403)
    parity_status("权限-未登录访问分享无效token", "GET", "/api/guardians/share/bogus-token",
                  None, 404)

    # ══════════════ D. 联系人 CRUD ══════════════
    r = req("POST", JAVA, "/api/guardians", admin,
            json={"student_id": sid, "name": PREFIX + "王女士", "relation": "母亲",
                  "phone": "13812345678", "is_primary": True, "remark": PREFIX + "备注"})
    g = r.json() if r.status_code == 200 else {}
    check("guardians-联系人新增",
          r.status_code == 200 and g.get("student_id") == sid and g.get("student_name") == "张三"
          and g.get("name") == PREFIX + "王女士" and g.get("relation") == "母亲"
          and g.get("phone_masked") == "138****5678" and g.get("is_primary") is True
          and g.get("remark") == PREFIX + "备注" and bool(g.get("created_at")),
          json.dumps(g, ensure_ascii=False)[:260])
    gid = g.get("id", 0)
    raw = mysql(f"SELECT phone, is_primary, is_deleted FROM guardians WHERE id={gid}")
    check("guardians-联系人落库", raw == "13812345678\t1\t0", repr(raw))
    parity_json("guardians-联系人-新增后列表", f"/api/guardians?student_id={sid}", admin)

    parity_detail("guardians-联系人-空姓名", "POST", "/api/guardians", admin, 422,
                  json={"student_id": sid, "name": ""})

    r = req("PATCH", JAVA, f"/api/guardians/{gid}", admin,
            json={"name": PREFIX + "王女士改", "phone": "13900001111",
                  "is_primary": False, "remark": PREFIX + "更新备注"})
    g2 = r.json() if r.status_code == 200 else {}
    check("guardians-联系人修改",
          r.status_code == 200 and g2.get("name") == PREFIX + "王女士改"
          and g2.get("phone_masked") == "139****1111" and g2.get("is_primary") is False
          and g2.get("remark") == PREFIX + "更新备注",
          json.dumps(g2, ensure_ascii=False)[:220])
    raw = mysql(f"SELECT phone, is_primary, relation FROM guardians WHERE id={gid}")
    check("guardians-联系人修改落库", raw == "13900001111\t0\t母亲", repr(raw))
    parity_json("guardians-联系人-修改后列表", f"/api/guardians?student_id={sid}", admin)
    parity_detail("guardians-联系人-修改不存在", "PATCH", "/api/guardians/999999", admin, 404,
                  json={"name": "x"})

    # ══════════════ E. 沟通台账写接口 + 副作用 ══════════════
    summary1 = PREFIX + "首次沟通记录"
    r = req("POST", JAVA, "/api/guardians/logs", admin,
            json={"student_id": sid, "guardian_id": gid, "scene": "care",
                  "channel": "note", "content_summary": summary1, "send_sms": False})
    lg = r.json() if r.status_code == 200 else {}
    check("guardians-台账新增",
          r.status_code == 200 and lg.get("student_id") == sid and lg.get("guardian_id") == gid
          and lg.get("guardian_name") == "" and lg.get("teacher_id") == admin_id
          and lg.get("scene") == "care" and lg.get("channel") == "note"
          and lg.get("status") == "draft" and lg.get("content_summary") == summary1
          and bool(lg.get("created_at")),
          json.dumps(lg, ensure_ascii=False)[:260])
    lid = lg.get("id", 0)
    raw = mysql(f"SELECT scene, channel, status, teacher_id, guardian_id, is_deleted "
                f"FROM guardian_contact_logs WHERE id={lid}")
    check("guardians-台账落库", raw == f"CARE\tNOTE\tDRAFT\t{admin_id}\t{gid}\t0", repr(raw))
    gr = mysql(f"SELECT type, title, description, date FROM growth_records "
               f"WHERE student_id={sid} AND description='{summary1}'")
    check("guardians-台账-同步成长档案",
          gr == f"care\t家校沟通（{today}）\t{summary1}\t{today}", repr(gr))

    sms_summary = PREFIX + "短信通知"
    r = req("POST", JAVA, "/api/guardians/logs", admin,
            json={"student_id": sid, "guardian_id": gid, "scene": "academic",
                  "channel": "sms", "content_summary": sms_summary, "send_sms": True})
    sms_log = r.json() if r.status_code == 200 else {}
    check("guardians-台账-短信预留桩",
          r.status_code == 200 and sms_log.get("scene") == "academic"
          and sms_log.get("channel") == "sms" and sms_log.get("status") == "pending",
          json.dumps(sms_log, ensure_ascii=False)[:220])
    sms_lid = sms_log.get("id", 0)
    sm = mysql(f"SELECT status, receiver_phone, provider, template, error "
               f"FROM sms_logs WHERE content='{sms_summary}' ORDER BY id DESC LIMIT 1")
    check("guardians-台账-短信日志回落",
          sm == "not_configured\t13900001111\treserved\t家校沟通提示\t短信通道为预留桩，尚未接入服务商",
          repr(sm))

    # 非法 scene / channel 回落 + 不发短信
    fallback_summary = PREFIX + "非法场景渠道"
    r = req("POST", JAVA, "/api/guardians/logs", admin,
            json={"student_id": sid, "scene": "bogus", "channel": "bogus",
                  "content_summary": fallback_summary})
    fb = r.json() if r.status_code == 200 else {}
    check("guardians-台账-非法枚举回落",
          r.status_code == 200 and fb.get("scene") == "other" and fb.get("channel") == "note"
          and fb.get("status") == "draft",
          json.dumps(fb, ensure_ascii=False)[:200])
    parity_json("guardians-台账-新增后列表", f"/api/guardians/logs?student_id={sid}", admin)
    parity_json("guardians-台账-分页-新增后", "/api/guardians/logs/page", admin)
    parity_json("guardians-概览-新增后", "/api/guardians/overview", admin)

    parity_detail("guardians-台账-缺摘要", "POST", "/api/guardians/logs", admin, 422,
                  json={"student_id": sid, "content_summary": ""})
    parity_detail("guardians-台账-联系人不匹配", "POST", "/api/guardians/logs", admin, 400,
                  json={"student_id": sid, "guardian_id": 17,
                        "content_summary": PREFIX + "不匹配"})

    # 删除一条独立台账
    tmp_summary = PREFIX + "待删除记录"
    r = req("POST", JAVA, "/api/guardians/logs", admin,
            json={"student_id": sid, "scene": "other", "channel": "note",
                  "content_summary": tmp_summary})
    dlid = r.json().get("id", 0) if r.status_code == 200 else 0
    check("guardians-台账-待删除创建", bool(dlid), f"status={r.status_code}")
    r = req("DELETE", JAVA, f"/api/guardians/logs/{dlid}", admin)
    check("guardians-台账-删除", r.status_code == 200 and r.json().get("message") == "已删除",
          r.text[:140])
    check("guardians-台账-软删除落库",
          mysql(f"SELECT is_deleted FROM guardian_contact_logs WHERE id={dlid}") == "1")
    parity_detail("guardians-台账-重复删除", "DELETE", f"/api/guardians/logs/{dlid}", admin, 404)
    parity_json("guardians-台账-删除后列表", f"/api/guardians/logs?student_id={sid}", admin)
    check("guardians-成长档案-当天幂等",
          mysql(f"SELECT COUNT(*) FROM growth_records WHERE student_id={sid} "
                f"AND title='家校沟通（{today}）' AND description LIKE '{PREFIX}%'") == "1")

    # 删除联系人（放在台账创建之后，验证已删联系人仍能在历史台账/导出中回显姓名）
    r = req("DELETE", JAVA, f"/api/guardians/{gid}", admin)
    check("guardians-联系人删除", r.status_code == 200 and r.json().get("message") == "已删除",
          r.text[:140])
    check("guardians-联系人软删除落库",
          mysql(f"SELECT is_deleted FROM guardians WHERE id={gid}") == "1")
    parity_json("guardians-联系人-删除后列表", f"/api/guardians?student_id={sid}", admin)
    parity_detail("guardians-联系人-重复删除", "DELETE", f"/api/guardians/{gid}", admin, 404)
    parity_detail("guardians-联系人-修改已删除", "PATCH", f"/api/guardians/{gid}", admin, 404,
                  json={"name": "x"})
    parity_json("guardians-台账-删除联系人后列表", f"/api/guardians/logs?student_id={sid}", admin)
    parity_xlsx("guardians-导出-含已删联系人", f"/api/guardians/logs/export?student_id={sid}", admin)

    # ══════════════ F. 导入 / 导出（含 400 校验） ══════════════
    import_rows = [
        ("2024001", "张三", "日常关怀", "留痕", PREFIX + "导入有效记录", "2026-12-01 09:30:00"),
        ("2024001", "张三", "日常关怀", "留痕", summary1, "2026-12-01 09:30:00"),
        ("2024001", "张三", "日常关怀", "留痕", "", "2026-12-01 09:30:00"),
        ("999999", "不存在", "日常关怀", "留痕", PREFIX + "未匹配", "2026-12-01 09:30:00"),
        ("", "张三", "学业预警", "短信", PREFIX + "按姓名导入", "2026-12-02"),
    ]
    content = build_import_xlsx(import_rows)
    r = req("POST", JAVA, "/api/guardians/logs/import", admin,
            files={"file": ("台账导入.xlsx", content,
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")})
    imp = r.json() if r.status_code == 200 else {}
    check("guardians-导入-结果",
          r.status_code == 200 and imp.get("created") == 2
          and len(imp.get("skipped", [])) == 1 and "第 3 行" in imp.get("skipped", [""])[0]
          and len(imp.get("errors", [])) == 2
          and "第 4 行" in imp.get("errors", ["", ""])[0]
          and "第 5 行" in imp.get("errors", ["", ""])[1],
          f"status={r.status_code} {json.dumps(imp, ensure_ascii=False)[:280]}")
    imp_row = mysql(f"SELECT scene, channel, status, teacher_id, is_deleted, created_at "
                    f"FROM guardian_contact_logs WHERE content_summary='{PREFIX}导入有效记录'")
    check("guardians-导入-落库",
          imp_row == f"CARE\tNOTE\tSENT\t{admin_id}\t0\t2026-12-01 09:30:00", repr(imp_row))
    imp_row2 = mysql(f"SELECT scene, channel, status, created_at "
                     f"FROM guardian_contact_logs WHERE content_summary='{PREFIX}按姓名导入'")
    check("guardians-导入-按姓名匹配", imp_row2 == "ACADEMIC\tSMS\tSENT\t2026-12-02 00:00:00",
          repr(imp_row2))
    parity_json("guardians-台账-导入后列表", f"/api/guardians/logs?student_id={sid}", admin)
    parity_json("guardians-台账-导入后分页", "/api/guardians/logs/page?keyword=" + quote(PREFIX), admin)
    parity_xlsx("guardians-导出-导入后", f"/api/guardians/logs/export?student_id={sid}", admin)

    parity_detail("guardians-导入-扩展名非法", "POST", "/api/guardians/logs/import", admin, 400,
                  files={"file": ("bad.txt", b"hello", "text/plain")})
    parity_detail("guardians-导入-内容非法", "POST", "/api/guardians/logs/import", admin, 400,
                  files={"file": ("bad.xlsx", b"not-an-excel", "application/octet-stream")})
    no_name = build_import_xlsx([("2024001", "张三")], header=("学号", "姓名"))  # 占位再改表头
    wb = Workbook()
    wb.active.title = "缺姓名"
    wb.active.append(["学号", "场景"])
    wb.active.append(["2024001", "日常关怀"])
    buf = io.BytesIO()
    wb.save(buf)
    parity_detail("guardians-导入-缺姓名表头", "POST", "/api/guardians/logs/import", admin, 400,
                  files={"file": ("noname.xlsx", buf.getvalue(),
                                  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")})

    # ══════════════ G. 分享链接（公开只读 / 撤销 / 过期 / 危机禁分享） ══════════════
    parity_json("guardians-分享链接-暂无", f"/api/guardians/logs/{lid}/share-link", admin)
    parity_detail("guardians-分享链接-记录不存在", "GET",
                  "/api/guardians/logs/999999/share-link", admin, 404)
    parity_detail("guardians-分享链接-危机禁分享", "POST",
                  f"/api/guardians/logs/{crisis_log_id}/share-link", admin, 400)
    parity_detail("guardians-分享链接-创建不存在记录", "POST",
                  "/api/guardians/logs/999999/share-link", admin, 404)
    parity_detail("guardians-撤销-不存在链接", "POST",
                  "/api/guardians/share-links/999999/revoke", admin, 404)

    r = req("POST", JAVA, f"/api/guardians/logs/{lid}/share-link", admin)
    link1 = r.json() if r.status_code == 200 else {}
    check("guardians-分享链接-创建",
          r.status_code == 200 and link1.get("log_id") == lid and len(link1.get("token", "")) >= 20
          and link1.get("path") == "/share/guardian/" + link1.get("token", "")
          and bool(link1.get("expires_at")) and link1.get("revoked") is False
          and link1.get("view_count") == 0 and link1.get("last_viewed_at") is None,
          json.dumps(link1, ensure_ascii=False)[:260])
    link1_id = link1.get("id", 0)
    token1 = link1.get("token", "")
    exp_diff = mysql(f"SELECT ABS(TIMESTAMPDIFF(SECOND, expires_at, NOW() + INTERVAL 7 DAY)) "
                     f"FROM guardian_share_links WHERE id={link1_id}")
    check("guardians-分享链接-7天有效", exp_diff.isdigit() and int(exp_diff) <= 120,
          f"diff={exp_diff}s")
    parity_json("guardians-分享链接-创建后回显",
                f"/api/guardians/logs/{lid}/share-link", admin)

    # 公开访问：Java 先访问（首次查看，发通知），Python 再访问（view_count 递增，不重复通知）
    parity_json("guardians-公开分享-查看", f"/api/guardians/share/{token1}", None)
    vc = mysql(f"SELECT view_count, last_viewed_at IS NOT NULL, revoked "
               f"FROM guardian_share_links WHERE id={link1_id}")
    check("guardians-公开分享-计数递增", vc == "2\t1\t0", repr(vc))
    n = mysql(f"SELECT COUNT(*) FROM notifications WHERE user_id={admin_id} "
              f"AND title='家长已查看沟通记录' AND related_id={lid} "
              f"AND link='/teacher/care-center?tab=guardian' AND type='SYSTEM' "
              f"AND level='NORMAL' AND is_read=0 AND content LIKE '{PREFIX}%'")
    check("guardians-公开分享-首次查看通知", n == "1", f"count={n}")
    parity_detail("guardians-公开分享-无效token", "GET",
                  "/api/guardians/share/bogus-token", None, 404)

    # 撤销
    r = req("POST", JAVA, f"/api/guardians/share-links/{link1_id}/revoke", admin)
    rev = r.json() if r.status_code == 200 else {}
    check("guardians-分享链接-撤销",
          r.status_code == 200 and rev.get("id") == link1_id and rev.get("revoked") is True,
          json.dumps(rev, ensure_ascii=False)[:220])
    check("guardians-分享链接-撤销落库",
          mysql(f"SELECT revoked FROM guardian_share_links WHERE id={link1_id}") == "1")
    parity_detail("guardians-公开分享-已撤销", "GET",
                  f"/api/guardians/share/{token1}", None, 410)

    # 过期（新建一条后把过期时间改到昨天）
    r = req("POST", JAVA, f"/api/guardians/logs/{lid}/share-link", admin)
    link2 = r.json() if r.status_code == 200 else {}
    link2_id = link2.get("id", 0)
    token2 = link2.get("token", "")
    check("guardians-分享链接-再创建",
          r.status_code == 200 and bool(link2_id) and token2 and token2 != token1,
          json.dumps(link2, ensure_ascii=False)[:200])
    mysql(f"UPDATE guardian_share_links SET expires_at = DATE_SUB(NOW(), INTERVAL 1 DAY) "
          f"WHERE id={link2_id}")
    parity_detail("guardians-公开分享-已过期", "GET",
                  f"/api/guardians/share/{token2}", None, 410)
    vc = mysql(f"SELECT view_count FROM guardian_share_links WHERE id={link2_id}")
    check("guardians-公开分享-过期不计数", vc == "0", f"view_count={vc}")
    parity_json("guardians-分享链接-最新回显",
                f"/api/guardians/logs/{lid}/share-link", admin)

    # ══════════════ H. 清理与汇总 ══════════════
    cleanup()
    leftover = mysql(
        f"SELECT (SELECT COUNT(*) FROM ai_dialog_summaries WHERE summary LIKE '{PREFIX}%')"
        f" + (SELECT COUNT(*) FROM guardian_contact_logs WHERE content_summary LIKE '{PREFIX}%')"
        f" + (SELECT COUNT(*) FROM guardians WHERE name LIKE '{PREFIX}%')")
    check("清理-验收数据", leftover == "0", f"left={leftover}")

    passed = sum(1 for _, ok, _ in results if ok)
    print(f"\n===== P9-C 验收：{passed}/{len(results)} 通过 =====")
    for name, ok, detail in results:
        if not ok:
            print(f"FAIL {name} :: {detail}")
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
