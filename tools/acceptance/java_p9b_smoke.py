"""P9-B 验收：care-records 5 + student/care 6 + emotions 6 + proactive 5 接口对拍与冒烟。

用法：python tools/acceptance/java_p9b_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

对拍口径：
- 读接口逐字节精确对拍（仅有序不确定的列表按内容排序后比较）；
- 写接口只在 Java 侧执行，随后两侧读取同一张表对拍，并用 mysql 校验落库副作用
  （教师待办闭环 / 学情事件 / 激励确认 / 情绪消化 / 主动触达状态与 UTC 时间口径）；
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

PREFIX = "【验收】P9B"
SRC = "p9b_acceptance"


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


def parity_json(name: str, path: str, token: str, sort_list: bool = False) -> None:
    jr = req("GET", JAVA, path, token)
    pr = req("GET", PY, path, token)
    if jr.status_code != pr.status_code:
        check(name, False, f"status java={jr.status_code} py={pr.status_code}")
        return
    jb, pb = jr.json(), pr.json()
    if sort_list and isinstance(jb, list) and isinstance(pb, list):
        key = lambda x: json.dumps(x, ensure_ascii=False, sort_keys=True)  # noqa: E731
        jb, pb = sorted(jb, key=key), sorted(pb, key=key)
    ok = jb == pb
    detail = "" if ok else f"java={json.dumps(jb, ensure_ascii=False)[:300]} py={json.dumps(pb, ensure_ascii=False)[:300]}"
    check(name, ok, detail)


def cleanup() -> None:
    """清掉本轮与历史中断遗留的验收数据。"""
    ids = [x.strip() for x in mysql(f"SELECT id FROM care_records WHERE content LIKE '{PREFIX}%'").split() if x.strip()]
    if ids:
        joined = ",".join(ids)
        mysql(f"DELETE FROM learning_events WHERE object_type='care_record' AND object_id IN ({joined})")
        mysql(f"DELETE FROM care_records WHERE id IN ({joined})")
    mysql(f"DELETE FROM praise_records WHERE reason LIKE '{PREFIX}%'")
    mysql(f"DELETE FROM teacher_tasks WHERE title LIKE '{PREFIX}%'")
    mysql(f"DELETE FROM proactive_actions WHERE rule_code LIKE '{SRC}%'")
    mysql(f"DELETE FROM emotion_records WHERE source='{SRC}' OR note LIKE '{PREFIX}%'")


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

    # ══════════════ A. 教师侧写记录 /api/care-records（5） ══════════════
    parity_json("care-records-工作量", "/api/care-records/workload", admin)
    parity_json("care-records-列表-默认", "/api/care-records", admin)
    parity_json("care-records-列表-分页", "/api/care-records?limit=1&offset=0", admin)
    parity_detail("care-records-列表-limit越界", "GET", "/api/care-records?limit=201", admin, 422)
    parity_detail("care-records-列表-offset负值", "GET", "/api/care-records?offset=-1", admin, 422)
    parity_status("权限-学生访问写记录", "GET", "/api/care-records", student_token, 403)

    # 任务闭环前置：一条 PENDING 待办
    mysql(f"INSERT INTO teacher_tasks (teacher_id, source_type, student_id, title, status, priority, "
          f"created_at, updated_at) VALUES ({admin_id},'MANUAL',{sid},'{PREFIX}待办任务','PENDING','MID',NOW(),NOW())")
    task_id = int(mysql(f"SELECT id FROM teacher_tasks WHERE title='{PREFIX}待办任务' ORDER BY id DESC LIMIT 1"))

    body = {"student_id": sid, "record_type": "talk", "content": PREFIX + "谈心记录",
            "is_private": False, "task_id": task_id}
    r = req("POST", JAVA, "/api/care-records", admin, json=body)
    rec = r.json() if r.status_code == 200 else {}
    check("care-records-新增",
          r.status_code == 200 and rec.get("record_type") == "talk" and rec.get("is_private") is False
          and rec.get("task_id") == task_id and rec.get("student_name") != "" and rec.get("teacher_name") != "",
          f"status={r.status_code} {json.dumps(rec, ensure_ascii=False)[:200]}")
    rid = rec.get("id", 0)
    check("care-records-任务闭环", mysql(f"SELECT status FROM teacher_tasks WHERE id={task_id}") == "CARED")
    check("care-records-学情事件",
          mysql(f"SELECT COUNT(*) FROM learning_events WHERE verb='care.record' AND "
                f"object_type='care_record' AND object_id={rid}") == "1")
    check("care-records-落库类型", mysql(f"SELECT record_type FROM care_records WHERE id={rid}") == "TALK")

    parity_json("care-records-新增后列表", "/api/care-records", admin)
    parity_json("care-records-按学生", f"/api/care-records?student_id={sid}", admin)
    parity_json("care-records-按类型", "/api/care-records?record_type=talk", admin)
    parity_json("care-records-按类型-评语", "/api/care-records?record_type=comment", admin)

    r = req("PATCH", JAVA, f"/api/care-records/{rid}", admin,
            json={"content": PREFIX + "谈心记录-改", "is_private": True})
    upd = r.json() if r.status_code == 200 else {}
    check("care-records-修改",
          r.status_code == 200 and upd.get("content") == PREFIX + "谈心记录-改" and upd.get("is_private") is True,
          json.dumps(upd, ensure_ascii=False)[:200])
    parity_json("care-records-修改后列表", f"/api/care-records?student_id={sid}", admin)
    parity_detail("care-records-修改不存在", "PATCH", "/api/care-records/999999", admin, 404,
                  json={"content": "x"})
    parity_detail("care-records-新增空内容", "POST", "/api/care-records", admin, 422,
                  json={"student_id": sid, "content": ""})

    # 非法 record_type 回落 CARE
    r = req("POST", JAVA, "/api/care-records", admin,
            json={"student_id": sid, "record_type": "bogus", "content": PREFIX + "非法类型"})
    fallback = r.json() if r.status_code == 200 else {}
    check("care-records-非法类型回落", r.status_code == 200 and fallback.get("record_type") == "care"
          and fallback.get("is_private") is True, json.dumps(fallback, ensure_ascii=False)[:160])

    r = req("DELETE", JAVA, f"/api/care-records/{rid}", admin)
    check("care-records-删除", r.status_code == 200 and r.json().get("message") == "已删除", r.text[:120])
    parity_json("care-records-删除后列表", f"/api/care-records?student_id={sid}", admin)
    parity_detail("care-records-重复删除", "DELETE", f"/api/care-records/{rid}", admin, 404)
    parity_detail("care-records-修改已删除", "PATCH", f"/api/care-records/{rid}", admin, 404,
                  json={"content": "x"})

    # ══════════════ B. 学生端我的关怀 /api/student/care（6） ══════════════
    mysql(f"INSERT INTO praise_records (student_id, teacher_id, praise_type, badge_name, reason, "
          f"occurred_on, is_deleted, created_at) VALUES ({sid},{admin_id},'BADGE','验收徽章',"
          f"'{PREFIX}表扬','{today}',0,NOW())")
    pid = int(mysql(f"SELECT id FROM praise_records WHERE reason='{PREFIX}表扬' ORDER BY id DESC LIMIT 1"))

    parity_json("student-care-概览", "/api/student/care/summary", student_token)
    parity_json("student-care-激励", "/api/student/care/praises", student_token)
    parity_json("student-care-记录", "/api/student/care/records", student_token)
    parity_json("student-care-家访", "/api/student/care/visits", student_token)
    parity_json("student-care-关怀事项", "/api/student/care/events", student_token)
    parity_status("权限-管理员访问学生关怀", "GET", "/api/student/care/summary", admin, 403)
    parity_detail("student-care-确认不存在", "POST", "/api/student/care/praises/999999/ack",
                  student_token, 404)

    r = req("POST", JAVA, f"/api/student/care/praises/{pid}/ack", student_token)
    check("student-care-确认激励", r.status_code == 200 and r.json().get("message") == "已确认", r.text[:120])
    check("student-care-确认落库",
          mysql(f"SELECT acknowledged_at IS NOT NULL FROM praise_records WHERE id={pid}") == "1")
    pr = req("POST", PY, f"/api/student/care/praises/{pid}/ack", student_token)
    check("student-care-确认幂等", pr.status_code == 200 and pr.json() == r.json(),
          f"java={r.text[:80]} py={pr.text[:80]}")
    parity_json("student-care-确认后激励", "/api/student/care/praises", student_token)
    parity_json("student-care-确认后概览", "/api/student/care/summary", student_token)

    # ══════════════ C. 情绪垃圾桶 /api/emotions（6） ══════════════
    path = f"/api/emotions/record?emotion=happy&confidence=0.73215&source={SRC}&note={PREFIX}开心"
    r = req("POST", JAVA, path, student_token)
    jrec = r.json() if r.status_code == 200 else {}
    check("emotions-记录", r.status_code == 200 and jrec.get("ok") is True
          and isinstance(jrec.get("id"), int), r.text[:160])
    jid = jrec.get("id", 0)
    pr = req("POST", PY, path, student_token)
    pyid = pr.json().get("id", 0) if pr.status_code == 200 else 0
    rows = mysql(f"SELECT emotion,confidence,source,note FROM emotion_records WHERE id IN ({jid},{pyid})")
    check("emotions-记录一致", len(set(rows.splitlines())) == 1 and rows != "", rows)

    path = f"/api/emotions/record?emotion=weird&confidence=2&source={SRC}"
    r = req("POST", JAVA, path, student_token)
    pr = req("POST", PY, path, student_token)
    jn = mysql(f"SELECT emotion,confidence FROM emotion_records WHERE id={r.json().get('id', 0)}")
    pn = mysql(f"SELECT emotion,confidence FROM emotion_records WHERE id={pr.json().get('id', 0)}")
    check("emotions-非法情绪回落", jn == pn and jn.startswith("neutral"), f"java={jn} py={pn}")

    batch = {"records": [{"emotion": "sad", "confidence": 0.5, "source": SRC},
                          {"emotion": "weird", "confidence": 2.0, "source": SRC}]}
    r = req("POST", JAVA, "/api/emotions/record/batch", student_token, json=batch)
    check("emotions-批量", r.status_code == 200 and r.json() == {"ok": True, "count": 2}, r.text[:120])
    pr = req("POST", PY, "/api/emotions/record/batch", student_token, json=batch)
    check("emotions-批量对拍", pr.status_code == 200 and pr.json() == r.json(), pr.text[:120])
    check("emotions-批量落库", mysql(f"SELECT COUNT(*) FROM emotion_records WHERE source='{SRC}'") == "8")

    parity_json("emotions-历史", "/api/emotions/history?days=1&limit=200&status=all", student_token,
                sort_list=True)
    parity_json("emotions-历史-待消化", "/api/emotions/history?days=1&status=pending", student_token,
                sort_list=True)
    parity_json("emotions-统计", "/api/emotions/stats?days=1", student_token)
    parity_detail("emotions-历史-limit越界", "GET", "/api/emotions/history?limit=1001", student_token, 422)
    parity_detail("emotions-历史-status非法", "GET", "/api/emotions/history?status=bad", student_token, 422)

    r = req("PUT", JAVA, f"/api/emotions/{jid}/resolve", student_token, json={"resolved": True})
    res = r.json() if r.status_code == 200 else {}
    check("emotions-标记已消化", r.status_code == 200 and res.get("ok") is True and res.get("resolved_at"),
          json.dumps(res, ensure_ascii=False)[:160])
    check("emotions-标记落库", mysql(f"SELECT resolved_at IS NOT NULL FROM emotion_records WHERE id={jid}") == "1")
    pr = req("PUT", PY, f"/api/emotions/{pyid}/resolve", student_token, json={"resolved": True})
    check("emotions-标记对拍", pr.status_code == 200 and set(pr.json()) == set(res)
          and pr.json().get("ok") is True, pr.text[:160])
    parity_json("emotions-历史-已消化", "/api/emotions/history?days=1&status=resolved", student_token,
                sort_list=True)

    r = req("PUT", JAVA, f"/api/emotions/{jid}/resolve", student_token, json={"resolved": False})
    check("emotions-取消消化", r.status_code == 200 and r.json().get("resolved_at") is None
          and mysql(f"SELECT resolved_at IS NULL FROM emotion_records WHERE id={jid}") == "1", r.text[:160])
    parity_detail("emotions-标记不存在", "PUT", "/api/emotions/999999/resolve", student_token, 404,
                  json={"resolved": True})

    mysql(f"INSERT INTO emotion_records (user_id, emotion, confidence, source, created_at) "
          f"VALUES ({sid},'happy',0.5,'{SRC}',NOW()),({sid},'happy',0.5,'{SRC}',NOW())")
    r = req("DELETE", JAVA, "/api/emotions/clear?days=1", student_token)
    check("emotions-清空", r.status_code == 200 and r.json().get("ok") is True
          and r.json().get("deleted", 0) >= 2, r.text[:160])
    check("emotions-清空落库",
          mysql(f"SELECT COUNT(*) FROM emotion_records WHERE user_id={sid} "
                f"AND created_at >= DATE_SUB(UTC_TIMESTAMP(), INTERVAL 1 DAY)") == "0")
    pr = req("DELETE", PY, "/api/emotions/clear?days=1", student_token)
    check("emotions-清空对拍", pr.status_code == 200 and pr.json() == {"ok": True, "deleted": 0},
          pr.text[:160])

    # ══════════════ D. 主动触达 /api/proactive（5） ══════════════
    aids = []
    for i in range(3):
        mysql(f"INSERT INTO proactive_actions (student_id, rule_code, title, content, status, created_at) "
              f"VALUES ({sid},'{SRC}_{i}','{PREFIX}提醒{i}','{PREFIX}内容{i}','PENDING',"
              f"DATE_SUB(NOW(), INTERVAL {i} SECOND))")
        aids.append(int(mysql(f"SELECT id FROM proactive_actions WHERE rule_code='{SRC}_{i}' ORDER BY id DESC LIMIT 1")))
    a, b, c = aids

    parity_json("proactive-列表", "/api/proactive/actions", student_token)
    parity_json("proactive-待处理", "/api/proactive/actions?status=pending", student_token)
    parity_json("proactive-大写状态", "/api/proactive/actions?status=PENDING", student_token)
    parity_json("proactive-未知状态", "/api/proactive/actions?status=BOGUS", student_token)
    parity_json("proactive-计数", "/api/proactive/actions/count", student_token)
    parity_detail("proactive-limit越界", "GET", "/api/proactive/actions?limit=201", student_token, 422)
    parity_detail("proactive-不存在", "POST", "/api/proactive/actions/999999/read", student_token, 404)

    r = req("POST", JAVA, f"/api/proactive/actions/{a}/read", student_token)
    check("proactive-已读", r.status_code == 200 and r.json().get("message") == "已读", r.text[:120])
    check("proactive-已读落库", mysql(f"SELECT status FROM proactive_actions WHERE id={a}") == "READ")
    pr = req("POST", PY, f"/api/proactive/actions/{a}/read", student_token)
    check("proactive-已读对拍", pr.status_code == 200 and pr.json() == r.json(), pr.text[:120])
    parity_json("proactive-已读列表", "/api/proactive/actions?status=read", student_token)

    r = req("POST", JAVA, f"/api/proactive/actions/{b}/dismiss", student_token)
    check("proactive-忽略", r.status_code == 200 and r.json().get("message") == "已忽略", r.text[:120])
    check("proactive-忽略落库",
          mysql(f"SELECT status, acted_at IS NOT NULL FROM proactive_actions WHERE id={b}") == "DISMISSED\t1")
    diff = mysql(f"SELECT ABS(TIMESTAMPDIFF(SECOND, acted_at, UTC_TIMESTAMP())) FROM proactive_actions WHERE id={b}")
    check("proactive-acted_at为UTC时间", diff.isdigit() and int(diff) < 120, f"diff={diff}s")
    parity_json("proactive-忽略列表", "/api/proactive/actions?status=dismissed", student_token)

    r = req("POST", JAVA, f"/api/proactive/actions/{c}/acted", student_token)
    check("proactive-已处理", r.status_code == 200 and r.json().get("message") == "已标记处理", r.text[:120])
    check("proactive-已处理落库",
          mysql(f"SELECT status, acted_at IS NOT NULL FROM proactive_actions WHERE id={c}") == "ACTED\t1")
    parity_json("proactive-已处理列表", "/api/proactive/actions?status=acted", student_token)
    parity_json("proactive-处理后列表", "/api/proactive/actions", student_token)

    # ══════════════ 清理与汇总 ══════════════
    cleanup()
    leftover = mysql(f"SELECT COUNT(*) FROM care_records WHERE content LIKE '{PREFIX}%'")
    check("清理-验收数据", leftover == "0", f"left={leftover}")

    passed = sum(1 for _, ok, _ in results if ok)
    print(f"\n===== P9-B 验收：{passed}/{len(results)} 通过 =====")
    for name, ok, detail in results:
        if not ok:
            print(f"FAIL {name} :: {detail}")
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
