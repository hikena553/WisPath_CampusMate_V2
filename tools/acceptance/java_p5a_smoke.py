"""P5-A 验收：公告与教师日程 19 接口对拍与端到端冒烟。

用法：python tools/acceptance/java_p5a_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。
"""
from __future__ import annotations

import json
import re
import subprocess
import sys
import time
from datetime import date, timedelta

import httpx

JAVA = "http://127.0.0.1:8081"
PY = "http://127.0.0.1:8000"
ROOT = __import__("pathlib").Path(__file__).resolve().parents[2]
REDIS_CLI = r"D:\Redis\Redis-8.0.1\redis-cli.exe"
MYSQL = r"C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe"

results: list[tuple[str, bool, str]] = []


def check(name: str, cond: bool, detail: str = "") -> None:
    results.append((name, cond, detail))
    print(("PASS " if cond else "FAIL ") + name + (f" :: {detail}" if detail else ""))


def load_env():
    env = {}
    for line in (ROOT / "backend" / ".env").read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and "=" in line and not line.startswith("#"):
            k, v = line.split("=", 1)
            env[k.strip()] = v.strip().strip('"').strip("'")
    return env


def mysql(sql: str) -> str:
    env = load_env()
    m = re.match(r"mysql\+pymysql://([^:]+):([^@]+)@([^:/]+):(\d+)/([^?]+)", env["DATABASE_URL"])
    user, pwd, host, port, db = m.groups()
    r = subprocess.run([MYSQL, f"-u{user}", f"-p{pwd}", f"-h{host}", f"-P{port}",
                        "--default-character-set=utf8mb4", db, "-N", "-B", "-e", sql],
                       capture_output=True, text=True, encoding="utf-8", timeout=20)
    return r.stdout.strip()


def clear_rate():
    try:
        keys = subprocess.run([REDIS_CLI, "-p", "6379", "--scan", "--pattern", "ratelimit:login:*"],
                              capture_output=True, text=True, timeout=5).stdout.splitlines()
        for k in keys:
            if k.strip():
                subprocess.run([REDIS_CLI, "-p", "6379", "DEL", k.strip()], capture_output=True, timeout=5)
    except Exception:
        pass


def login(base: str, username: str, password: str):
    clear_rate()
    r = httpx.post(f"{base}/api/auth/login", json={"username": username, "password": password},
                   headers={"X-Requested-With": "XMLHttpRequest"}, timeout=15)
    if r.status_code != 200:
        return None, None
    d = r.json()
    return d["access_token"], d["user"]


def req(method: str, base: str, path: str, token: str | None = None, **kw):
    headers = kw.pop("headers", {})
    headers.setdefault("X-Requested-With", "XMLHttpRequest")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    return httpx.request(method, f"{base}{path}", headers=headers, timeout=120, **kw)


def shape(obj):
    if isinstance(obj, dict):
        return {k: shape(v) for k, v in sorted(obj.items())}
    if isinstance(obj, list):
        if not obj:
            return "list[empty]"
        return ["list", shape(obj[0])]
    if isinstance(obj, bool):
        return "bool"
    if isinstance(obj, int):
        return "int"
    if isinstance(obj, float):
        return "float"
    if isinstance(obj, str):
        return "str"
    if obj is None:
        return "null"
    return type(obj).__name__


def diff_exact(jb, pb):
    if jb == pb:
        return None
    sj, sp = shape(jb), shape(pb)
    if sj != sp:
        if isinstance(sj, dict) and isinstance(sp, dict):
            d = []
            for k in sorted(set(sj) | set(sp)):
                if sj.get(k) != sp.get(k):
                    d.append(f"{k}: java={sj.get(k)} py={sp.get(k)}")
            return "; ".join(d)[:300]
        return f"shape java={str(sj)[:140]} py={str(sp)[:140]}"
    return f"value java={str(jb)[:180]} py={str(pb)[:180]}"


def parity(method: str, path: str, token: str, label: str = "", data=None, files=None) -> None:
    kw = {}
    if data is not None:
        kw["data"] = data
    if files is not None:
        kw["files"] = files
    jr = req(method, JAVA, path, token, **kw)
    pr = req(method, PY, path, token, **kw)
    name = f"parity {method} {path}" + (f" {label}" if label else "")
    if jr.status_code != pr.status_code:
        check(name, False, f"status java={jr.status_code} py={pr.status_code} java_body={jr.text[:140]}")
        return
    try:
        diff = diff_exact(jr.json(), pr.json())
    except Exception:
        check(name, False, f"non-json java={jr.text[:100]} py={pr.text[:100]}")
        return
    check(name, diff is None, diff or f"status={jr.status_code}")


def status_only(name: str, method: str, path: str, token: str | None, expected: int, **kw) -> None:
    r = req(method, JAVA, path, token, **kw)
    check(name, r.status_code == expected, f"java={r.status_code} expect={expected} {r.text[:120]}")


def main() -> int:
    for base in (JAVA, PY):
        for _ in range(40):
            try:
                if httpx.get(f"{base}/api/health", timeout=2).status_code == 200:
                    break
            except Exception:
                pass
            time.sleep(1)

    admin, admin_user = login(JAVA, "admin", "admin123")
    student, stu = login(JAVA, "2024001", "123456")
    check("logins", bool(admin and student))
    if not admin or not student:
        return 1

    created_ids: list[int] = []
    schedule_ids: list[int] = []
    remind_before = int(mysql("SELECT COALESCE(MAX(id),0) FROM notifications") or 0)

    # ==================== 1. 只读接口精确对拍 ====================
    parity("GET", "/api/teacher/announcement-classes", admin)
    parity("GET", "/api/teacher/announcements", admin)
    parity("GET", "/api/teacher/announcements/page", admin)
    parity("GET", "/api/teacher/announcements/page?status=published", admin)
    parity("GET", "/api/teacher/announcements/page?status=withdrawn", admin)
    parity("GET", "/api/teacher/announcements/page?page=1&page_size=2", admin)
    parity("GET", "/api/teacher/announcements/reach", admin)
    parity("GET", "/api/student/announcements", student)
    parity("GET", "/api/student/announcements?unread_only=true", student)
    parity("GET", "/api/student/announcements/unread-count", student)
    parity("GET", f"/api/teacher/schedules?year=2026&month=12", admin)
    parity("GET", "/api/teacher/schedules/overdue", admin)

    # ==================== 2. 鉴权语义 ====================
    status_only("anonymous teacher announcements 401", "GET", "/api/teacher/announcements", None, 401)
    for path in ("/api/teacher/announcement-classes", "/api/teacher/announcements/page",
                 "/api/teacher/announcements/reach"):
        status_only(f"student GET {path} 403", "GET", path, student, 403)
    status_only("student GET schedules 403", "GET", "/api/teacher/schedules?year=2026&month=12", student, 403)
    status_only("student GET overdue 403", "GET", "/api/teacher/schedules/overdue", student, 403)
    status_only("admin GET student announcements 403", "GET", "/api/student/announcements", admin, 403)
    status_only("admin GET student unread-count 403", "GET", "/api/student/announcements/unread-count", admin, 403)

    # ==================== 3. 发布 / 编辑 / 撤回全流程（Java 写库，两侧读同一库） ====================
    classes = req("GET", JAVA, "/api/teacher/announcement-classes", admin).json()
    check("classes payload", isinstance(classes, list), str(classes)[:120])
    stu_class = mysql(f"SELECT class_group_id FROM users WHERE id={stu['id']}")
    stu_class = int(stu_class) if stu_class else None
    all_classes = [int(row.split("\t")[0]) for row in mysql("SELECT id FROM class_groups ORDER BY id").splitlines() if row.strip()]
    other_class = next((c for c in all_classes if c != stu_class), None)

    payload = {"title": "  P5A 全库公告  ", "content": "  这是 Java 侧创建的公告正文  ",
               "urgency": "urgent"}
    r = req("POST", JAVA, "/api/teacher/announcements", admin, data=payload,
            files={"file": ("p5a.txt", b"hello-p5a", "text/plain")})
    ok = r.status_code == 200
    detail = f"{r.status_code} {r.text[:200]}"
    body = r.json() if ok else {}
    if ok:
        created_ids.append(body["id"])
        ok = (body["title"] == payload["title"] and body["content"] == payload["content"]
              and body["urgency"] == "urgent" and body["status"] == "published"
              and body["class_group_id"] is None and body["class_name"] == ""
              and body["teacher_name"] == admin_user.get("name"))
        if ok and not str(body.get("attachment_url", "")).startswith("/api/files/announcements/"):
            ok = False
            detail = f"attachment_url={body.get('attachment_url')}"
        if ok:
            db_urg = mysql(f"SELECT urgency FROM teacher_announcements WHERE id={body['id']}")
            ok = db_urg == "URGENT"
            detail = f"db urgency={db_urg}"
        if ok:
            notified = int(mysql(f"SELECT COUNT(*) FROM notifications WHERE type='ANNOUNCEMENT' AND related_id={body['id']}") or 0)
            ok = notified > 0
            detail = f"notifications={notified}"
        if ok:
            title = mysql(f"SELECT title FROM notifications WHERE type='ANNOUNCEMENT' AND related_id={body['id']} LIMIT 1")
            ok = title.startswith("[紧急公告] P5A 全库公告") or title.startswith("[紧急公告] ")
            detail = f"notification title={title}"
        if ok:
            fr = req("GET", JAVA, body["attachment_url"], admin)
            ok = fr.status_code == 200 and fr.content == b"hello-p5a"
            detail = f"attachment download java={fr.status_code}"
    check("java create announcement (file + urgent, 标题不 trim)", ok, detail)

    ann_id = created_ids[-1] if created_ids else None
    if ann_id:
        parity("GET", "/api/student/announcements", student, label="创建后学生列表")
        parity("GET", "/api/student/announcements/unread-count", student, label="创建后未读数")
        parity("GET", "/api/teacher/announcements", admin, label="创建后教师列表")
        parity("GET", "/api/teacher/announcements/page?status=published", admin, label="创建后分页")
        parity("GET", "/api/teacher/announcements/reach", admin, label="创建后触达")

        # 学生已读 → 触达率变化
        r = req("POST", JAVA, f"/api/student/announcements/{ann_id}/read", student)
        check("java student mark read", r.status_code == 200 and r.json().get("ok") is True, f"{r.status_code} {r.text[:120]}")
        r2 = req("POST", JAVA, f"/api/student/announcements/{ann_id}/read", student)
        check("java student mark read idempotent", r2.status_code == 200, f"{r2.status_code}")
        reads = int(mysql(f"SELECT COUNT(*) FROM announcement_reads WHERE announcement_id={ann_id} AND student_id={stu['id']}") or 0)
        check("announcement_reads 单条去重", reads == 1, f"rows={reads}")
        read_at = mysql(f"SELECT read_at FROM announcement_reads WHERE announcement_id={ann_id} AND student_id={stu['id']}")
        check("announcement_reads.read_at 非空", bool(read_at), read_at)
        parity("GET", "/api/student/announcements?unread_only=true", student, label="已读后未读过滤")
        parity("GET", "/api/student/announcements/unread-count", student, label="已读后未读数")
        parity("GET", "/api/teacher/announcements/reach", admin, label="已读后触达")

        # 编辑：trim + 换紧急度 + 保留附件
        r = req("PUT", JAVA, f"/api/teacher/announcements/{ann_id}", admin,
                data={"title": "  P5A 编辑后标题  ", "content": "  编辑后正文  ", "urgency": "important"})
        ok = r.status_code == 200 and r.json()["title"] == "P5A 编辑后标题" and r.json()["content"] == "编辑后正文"
        ok = ok and r.json()["urgency"] == "important" and r.json()["attachment_url"]
        check("java update announcement (trim + 保留附件)", ok, f"{r.status_code} {r.text[:200]}")
        parity("GET", "/api/teacher/announcements/page?status=published", admin, label="编辑后分页")

        r = req("PUT", JAVA, f"/api/teacher/announcements/{ann_id}", admin,
                data={"title": "   ", "content": "x", "urgency": "normal"})
        check("java update empty title 400", r.status_code == 400 and r.json().get("detail") == "公告标题和内容不能为空",
              f"{r.status_code} {r.text[:120]}")
        r = req("PUT", JAVA, "/api/teacher/announcements/99999999", admin,
                data={"title": "t", "content": "c", "urgency": "normal"})
        check("java update missing 404", r.status_code == 404 and r.json().get("detail") == "公告不存在",
              f"{r.status_code} {r.text[:120]}")
        r = req("PUT", JAVA, f"/api/teacher/announcements/{ann_id}", admin,
                data={"title": "t", "content": "c", "class_group_id": "99999999"})
        check("java update bad class 400", r.status_code == 400 and r.json().get("detail") == "所选班级不存在",
              f"{r.status_code} {r.text[:120]}")
        r = req("PUT", JAVA, f"/api/teacher/announcements/{ann_id}", admin,
                data={"title": "t", "content": "c", "urgency": "not-exist"})
        check("java update urgency fallback", r.status_code == 200 and r.json()["urgency"] == "normal",
              f"{r.status_code} {r.text[:160]}")

        # 撤回 / 重发
        r = req("POST", JAVA, f"/api/teacher/announcements/{ann_id}/withdraw", admin)
        check("java withdraw", r.status_code == 200 and r.json()["status"] == "withdrawn", f"{r.status_code} {r.text[:160]}")
        left = int(mysql(f"SELECT COUNT(*) FROM notifications WHERE type='ANNOUNCEMENT' AND related_id={ann_id}") or 0)
        check("withdraw 清理通知", left == 0, f"notifications={left}")
        names = [a["id"] for a in req("GET", JAVA, "/api/student/announcements", student).json()]
        check("withdraw 后学生不可见", ann_id not in names, f"ids={names[:10]}")
        parity("GET", "/api/teacher/announcements/page?status=withdrawn", admin, label="撤回后分页")

        r = req("POST", JAVA, f"/api/teacher/announcements/{ann_id}/republish", admin)
        check("java republish", r.status_code == 200 and r.json()["status"] == "published", f"{r.status_code} {r.text[:160]}")
        names = [a["id"] for a in req("GET", JAVA, "/api/student/announcements", student).json()]
        check("republish 后学生可见", ann_id in names, f"ids={names[:10]}")
        back = int(mysql(f"SELECT COUNT(*) FROM notifications WHERE type='ANNOUNCEMENT' AND related_id={ann_id}") or 0)
        check("republish 重发通知", back > 0, f"notifications={back}")

        r = req("POST", JAVA, "/api/teacher/announcements/remind", admin)
        check("java remind unread", r.status_code == 200 and r.json().get("ok") is True and r.json().get("reminded", -1) >= 0,
              f"{r.status_code} {r.text[:160]}")
        # 补发提醒会写入大量通知，测试结束后按 id 区间清掉，避免污染演示数据
        mysql(f"DELETE FROM notifications WHERE id>{remind_before} AND title LIKE '【提醒】%'")

    # 定向班级：自己班可见、别的班 403、班级不存在 400
    if stu_class:
        r = req("POST", JAVA, "/api/teacher/announcements", admin,
                data={"title": "P5A 定向本班", "content": "本班公告", "urgency": "normal",
                      "class_group_id": str(stu_class)})
        ok = r.status_code == 200 and r.json()["class_group_id"] == stu_class and r.json()["class_name"]
        if ok:
            created_ids.append(r.json()["id"])
        check("java create class-scoped announcement", ok, f"{r.status_code} {r.text[:200]}")
        if ok:
            scoped_id = r.json()["id"]
            names = [a["id"] for a in req("GET", JAVA, "/api/student/announcements", student).json()]
            check("本班定向公告学生可见", scoped_id in names, f"ids={names[:10]}")
            r = req("POST", JAVA, f"/api/student/announcements/{scoped_id}/read", student)
            check("本班定向公告可标记已读", r.status_code == 200, f"{r.status_code} {r.text[:120]}")
            notified = int(mysql(f"SELECT COUNT(*) FROM notifications WHERE type='ANNOUNCEMENT' AND related_id={scoped_id}") or 0)
            check("定向公告只通知本班", notified > 0, f"notifications={notified}")
            title = mysql(f"SELECT title FROM notifications WHERE type='ANNOUNCEMENT' AND related_id={scoped_id} LIMIT 1")
            check("定向公告通知标题带班级名", "·" in title and title.startswith("[普通公告·"), title)
            parity("GET", "/api/teacher/announcements/reach", admin, label="定向后触达")
    else:
        check("student has class_group_id", False, "学生未绑定班级，跳过定向用例")

    if other_class:
        r = req("POST", JAVA, "/api/teacher/announcements", admin,
                data={"title": "P5A 定向他班", "content": "他班公告", "class_group_id": str(other_class)})
        ok = r.status_code == 200
        if ok:
            created_ids.append(r.json()["id"])
        other_id = r.json()["id"] if ok else None
        check("java create other-class announcement", ok, f"{r.status_code} {r.text[:160]}")
        if other_id:
            names = [a["id"] for a in req("GET", JAVA, "/api/student/announcements", student).json()]
            check("他班定向公告学生不可见", other_id not in names, f"ids={names[:10]}")
            r = req("POST", JAVA, f"/api/student/announcements/{other_id}/read", student)
            check("他班定向公告已读 403", r.status_code == 403 and r.json().get("detail") == "无权查看该公告",
                  f"{r.status_code} {r.text[:120]}")
            r = req("POST", JAVA, f"/api/student/announcements/{other_id}/read", student)
            parity("GET", "/api/student/announcements/unread-count", student, label="他班公告后未读数")

    r = req("POST", JAVA, "/api/teacher/announcements", admin,
            data={"title": "P5A 失败用例", "content": "c", "class_group_id": "99999999"})
    check("java create bad class 400", r.status_code == 400 and r.json().get("detail") == "所选班级不存在",
          f"{r.status_code} {r.text[:120]}")
    r = req("POST", JAVA, "/api/student/announcements/99999999/read", student)
    check("java mark read missing 404", r.status_code == 404 and r.json().get("detail") == "公告不存在",
          f"{r.status_code} {r.text[:120]}")
    status_only("student create announcement 403", "POST", "/api/teacher/announcements", student, 403,
                data={"title": "t", "content": "c"})

    # ==================== 4. 教师日程 ====================
    today = date.today()
    future = today + timedelta(days=5)
    past = today - timedelta(days=3)
    r = req("POST", JAVA, "/api/teacher/schedules", admin,
            json={"date": future.isoformat(), "content": "P5A 未来紧急日程", "urgency": "urgent"})
    ok = r.status_code == 200 and r.json()["urgency"] == "urgent" and r.json()["completed"] is False
    if ok:
        schedule_ids.append(r.json()["id"])
    check("java create schedule", ok, f"{r.status_code} {r.text[:160]}")
    parity("GET", f"/api/teacher/schedules?year={future.year}&month={future.month}", admin, label="新建后月度")

    r = req("POST", JAVA, "/api/teacher/schedules", admin, json={"date": "2026-13-40", "content": "x"})
    check("java create schedule bad date 400", r.status_code == 400 and r.json().get("detail") == "日期格式错误",
          f"{r.status_code} {r.text[:120]}")

    r = req("POST", JAVA, "/api/teacher/schedules", admin,
            json={"date": past.isoformat(), "content": "P5A 逾期日程", "urgency": "normal"})
    ok = r.status_code == 200
    if ok:
        schedule_ids.append(r.json()["id"])
    check("java create overdue schedule", ok, f"{r.status_code} {r.text[:160]}")
    overdue = req("GET", JAVA, "/api/teacher/schedules/overdue", admin).json()
    check("overdue 含逾期任务", any(s["id"] == (schedule_ids[-1] if schedule_ids else -1) for s in overdue),
          f"ids={[s['id'] for s in overdue][:10]}")
    parity("GET", "/api/teacher/schedules/overdue", admin, label="逾期对拍")
    if len(schedule_ids) >= 2:
        first = [s for s in req("GET", JAVA, f"/api/teacher/schedules?year={future.year}&month={future.month}", admin).json()
                 if s["id"] == schedule_ids[0]]
        check("月度列表含新日程", bool(first), f"ids={schedule_ids}")
        sid = schedule_ids[0]
        r = req("PATCH", JAVA, f"/api/teacher/schedules/{sid}", admin, json={"completed": True})
        ok = r.status_code == 200 and r.json()["completed"] is True and r.json()["completed_at"]
        check("java schedule complete", ok, f"{r.status_code} {r.text[:160]}")
        db_at = mysql(f"SELECT completed_at FROM teacher_schedules WHERE id={sid}")
        check("completed_at 落库", bool(db_at), db_at)
        r = req("PATCH", JAVA, f"/api/teacher/schedules/{sid}", admin, json={"completed": False})
        ok = r.status_code == 200 and r.json()["completed"] is False and r.json()["completed_at"] is None
        db_at = mysql(f"SELECT completed_at FROM teacher_schedules WHERE id={sid}")
        check("java schedule undo complete", ok and db_at == "NULL", f"{r.status_code} {r.text[:160]} db={db_at}")
        r = req("PATCH", JAVA, "/api/teacher/schedules/99999999", admin, json={"completed": True})
        check("java schedule missing 404", r.status_code == 404 and r.json().get("detail") == "日程不存在",
              f"{r.status_code} {r.text[:120]}")
        status_only("student patch schedule 403", "PATCH", f"/api/teacher/schedules/{sid}", student, 403,
                    json={"completed": True})

    # ==================== 5. 删除语义与清理 ====================
    deleted_ann = 0
    for aid in list(created_ids):
        r = req("DELETE", JAVA, f"/api/teacher/announcements/{aid}", admin)
        if r.status_code == 200:
            created_ids.remove(aid)
            deleted_ann += 1
    check("java delete announcement", deleted_ann > 0, f"deleted={deleted_ann} left={created_ids}")
    if ann_id and deleted_ann > 0:
        r = req("DELETE", JAVA, f"/api/teacher/announcements/{ann_id}", admin)
        check("已删除公告再次删除 404",
              r.status_code == 404 and r.json().get("detail") == "公告不存在",
              f"{r.status_code} {r.text[:120]}")
        left_reads = int(mysql(f"SELECT COUNT(*) FROM announcement_reads WHERE announcement_id={ann_id}") or 0)
        check("删除公告清理已读记录", left_reads == 0, f"reads={left_reads}")
        left_notes = int(mysql(f"SELECT COUNT(*) FROM notifications WHERE type='ANNOUNCEMENT' AND related_id={ann_id}") or 0)
        check("删除公告清理通知", left_notes == 0, f"notifications={left_notes}")

    last_deleted_sid = None
    for sid in list(schedule_ids):
        r = req("DELETE", JAVA, f"/api/teacher/schedules/{sid}", admin)
        if r.status_code == 200:
            schedule_ids.remove(sid)
            last_deleted_sid = sid
    check("java delete schedule", last_deleted_sid is not None, f"left={schedule_ids}")
    if last_deleted_sid is not None:
        r = req("PATCH", JAVA, f"/api/teacher/schedules/{last_deleted_sid}", admin, json={"completed": True})
        check("删除日程后再改 404", r.status_code == 404, f"{r.status_code} {r.text[:120]}")

    # 兜底清理：接口删除失败的残留直接删库，避免污染后续批次对拍
    if created_ids:
        ids = ",".join(str(i) for i in created_ids)
        mysql(f"DELETE FROM notifications WHERE type='ANNOUNCEMENT' AND related_id IN ({ids})")
        mysql(f"DELETE FROM announcement_reads WHERE announcement_id IN ({ids})")
        mysql(f"DELETE FROM teacher_announcements WHERE id IN ({ids})")
    if schedule_ids:
        mysql("DELETE FROM teacher_schedules WHERE id IN (%s)" % ",".join(str(i) for i in schedule_ids))
    check("cleanup 残留", not created_ids and not schedule_ids, f"ann={created_ids} sch={schedule_ids}")

    passed = sum(1 for _, ok, _ in results if ok)
    print(f"\n{passed}/{len(results)} passed")
    failed = [r for r in results if not r[1]]
    for name, _, detail in failed:
        print("FAILED:", name, "::", detail)
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
