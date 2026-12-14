"""P4-E 验收：学习计划（plan 32 接口）对拍与端到端冒烟。

用法：<python> tools/acceptance/java_p4e_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。
"""
from __future__ import annotations

import json
import re
import subprocess
import sys
import time
from datetime import date, timedelta
from pathlib import Path

import httpx

JAVA = "http://127.0.0.1:8081"
PY = "http://127.0.0.1:8000"
ROOT = Path(__file__).resolve().parents[2]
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


def _mysql(sql: str) -> str:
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


def redis_get(key: str) -> str:
    return subprocess.run([REDIS_CLI, "-p", "6379", "GET", key], capture_output=True, text=True, timeout=5).stdout.strip()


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
            return "; ".join(d)[:320]
        return f"shape java={str(sj)[:150]} py={str(sp)[:150]}"
    return f"value java={str(jb)[:180]} py={str(pb)[:180]}"


def parity(method: str, path: str, token: str, payload=None, label: str = "") -> None:
    kw = {"json": payload} if payload is not None else {}
    jr = req(method, JAVA, path, token, **kw)
    pr = req(method, PY, path, token, **kw)
    name = f"parity {method} {path} {label or json.dumps(payload, ensure_ascii=False)[:50]}"
    if jr.status_code != pr.status_code:
        check(name, False, f"status java={jr.status_code} py={pr.status_code} java_body={jr.text[:150]}")
        return
    try:
        diff = diff_exact(jr.json(), pr.json())
    except Exception:
        check(name, False, f"non-json java={jr.text[:110]} py={pr.text[:110]}")
        return
    check(name, diff is None, diff or f"status={jr.status_code}")


def main() -> int:
    for _ in range(40):
        try:
            if httpx.get(f"{JAVA}/api/health", timeout=2).status_code == 200:
                break
        except Exception:
            pass
        time.sleep(1)
    for _ in range(40):
        try:
            if httpx.get(f"{PY}/api/health", timeout=2).status_code == 200:
                break
        except Exception:
            pass
        time.sleep(1)

    admin, _ = login(JAVA, "admin", "admin123")
    student, stu = login(JAVA, "2024001", "123456")
    check("logins", bool(admin and student))
    if not admin or not student:
        return 1

    today = date.today()
    iso_today = today.isoformat()

    # ==================== 1. 只读接口精确对拍 ====================
    parity("GET", "/api/plan/goals", student)
    parity("GET", "/api/plan/plans", student)
    parity("GET", "/api/plan/plans?status=active", student)
    parity("GET", "/api/plan/plans?status=expired", student)
    parity("GET", "/api/plan/plans?status=completed", student)
    parity("GET", "/api/plan/tasks", student)
    parity("GET", "/api/plan/tasks?status=todo", student)
    parity("GET", "/api/plan/tasks?status=done", student)
    parity("GET", "/api/plan/checkins", student)
    parity("GET", "/api/plan/streak", student)
    parity("GET", "/api/plan/today", student)
    parity("GET", "/api/plan/insights", student)
    parity("GET", "/api/plan/weekly-report", student)

    plans = req("GET", JAVA, "/api/plan/plans", student).json()
    check("student has plan data", isinstance(plans, list) and len(plans) > 0, f"count={len(plans) if isinstance(plans, list) else '?'}")
    if isinstance(plans, list) and plans:
        pid = plans[0]["id"]
        parity("GET", f"/api/plan/plans/{pid}/stages", student)
        parity("GET", f"/api/plan/tasks?plan_id={pid}", student)
        parity("POST", f"/api/plan/plans/{pid}/rebalance", student, {"apply": False})
        parity("POST", f"/api/plan/plans/{pid}/rebalance", student, {"apply": False, "keep_finished": False})
        parity("POST", "/api/plan/ai-suggest", student, None)
        parity("POST", f"/api/plan/ai-suggest?plan_id={pid}", student, None)
        parity("GET", f"/api/plan/plans/{pid}/stages", student, label="repeat")

    r = req("POST", JAVA, "/api/plan/generate", student, json={})
    check("generate missing plan_title 422", r.status_code == 422, f"{r.status_code} {r.text[:120]}")
    r = req("POST", JAVA, "/api/plan/generate", admin, json={"plan_title": "管理员计划", "weeks": 4})
    rp = req("POST", PY, "/api/plan/generate", admin, json={"plan_title": "管理员计划", "weeks": 4})
    check("generate admin 403 parity", r.status_code == 403 and rp.status_code == 403
          and r.json().get("detail") == rp.json().get("detail"),
          f"java={r.status_code} {r.text[:100]} py={rp.status_code} {rp.text[:100]}")
    r = req("GET", JAVA, "/api/plan/goals", None)
    check("goals without token 401", r.status_code == 401, f"{r.status_code}")

    # ==================== 2. 临时用户写流程 ====================
    tmp_uid = None
    plan_id = None
    goal_id = None
    goal2_id = None
    plan2_id = None
    try:
        clear_rate()
        opts = req("GET", JAVA, "/api/auth/register/options").json()
        college = opts["colleges"][0]
        major = next(m for m in opts["majors"] if m["college_id"] == college["id"])
        cap = req("GET", JAVA, "/api/auth/captcha").json()
        code = redis_get(f"auth:captcha:{cap['captcha_id']}")
        username = "8" + str(int(time.time()))[-9:]
        phone = "138" + str(int(time.time()))[-8:]
        r = req("POST", JAVA, "/api/auth/register", json={
            "role": "student", "student_no": username, "password": "SmokePass1", "name": "计划冒烟",
            "college_id": college["id"], "major_id": major["id"], "class_group_id": 0,
            "grade": "", "education": "本科", "phone": phone, "qq": "",
            "captcha_id": cap["captcha_id"], "captcha_code": code,
        })
        ok = r.status_code == 200 and r.json().get("user", {}).get("username") == username
        check("register temp user", ok, f"{r.status_code} {r.text[:140]}")
        if not ok:
            raise RuntimeError("register failed")
        tmp = r.json()
        tok = tmp["access_token"]
        tmp_uid = tmp["user"]["id"]

        # ---- 长期目标 ----
        r = req("POST", JAVA, "/api/plan/goals", tok, json={"title": "x"})
        check("create goal missing title is not 422", r.status_code == 200, f"{r.status_code} {r.text[:100]}")
        goal_id = r.json().get("id") if r.status_code == 200 else None
        r = req("POST", JAVA, "/api/plan/goals", tok, json={})
        check("create goal missing title 422", r.status_code == 422, f"{r.status_code} {r.text[:120]}")

        r = req("POST", JAVA, "/api/plan/goals", tok, json={
            "title": "  考上研究生  ", "goal_type": "考研", "target_date": (today + timedelta(days=200)).isoformat(),
            "note": "每天两小时"})
        jb = r.json() if r.status_code == 200 else {}
        goal_id = jb.get("id")
        ok = (r.status_code == 200 and bool(goal_id)
              and set(jb.keys()) == {"id", "student_id", "goal_type", "title", "target_date", "status",
                                     "progress", "note", "created_at", "plan_count"}
              and jb.get("title") == "考上研究生" and jb.get("goal_type") == "考研"
              and jb.get("status") == "active" and jb.get("progress") == 0 and jb.get("plan_count") == 0
              and jb.get("target_date") == (today + timedelta(days=200)).isoformat())
        check("create goal ok", ok, f"{r.status_code} {r.text[:220]}")

        r = req("PUT", JAVA, f"/api/plan/goals/{goal_id}", tok, json={"progress": 30, "title": "考研上岸"})
        jb = r.json() if r.status_code == 200 else {}
        check("update goal partial", r.status_code == 200 and jb.get("progress") == 30
              and jb.get("title") == "考研上岸"
              and jb.get("target_date") == (today + timedelta(days=200)).isoformat(), f"{r.status_code} {r.text[:180]}")
        r = req("PUT", JAVA, "/api/plan/goals/999999", tok, json={"progress": 1})
        check("update missing goal 404", r.status_code == 404 and r.json().get("detail") == "目标不存在",
              f"{r.status_code} {r.text[:120]}")

        # ---- 学习计划 ----
        r = req("POST", JAVA, "/api/plan/plans", tok, json={"title": "P"})
        check("create plan missing start_date 422", r.status_code == 422, f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, "/api/plan/plans", tok, json={
            "title": "  冒烟计划  ", "objective": "跑通闭环", "start_date": iso_today, "goal_id": goal_id})
        jb = r.json() if r.status_code == 200 else {}
        plan_id = jb.get("id")
        ok = (r.status_code == 200 and bool(plan_id)
              and set(jb.keys()) == {"id", "student_id", "goal_id", "title", "objective", "stage",
                                     "start_date", "end_date", "status", "created_at", "task_total",
                                     "task_done", "done_rate", "overdue", "goal_title", "checkin_days"}
              and jb.get("title") == "冒烟计划" and jb.get("status") == "active"
              and jb.get("start_date") == iso_today and jb.get("end_date") is None
              and jb.get("goal_title") == "考研上岸" and jb.get("task_total") == 0 and jb.get("done_rate") == 0)
        check("create plan ok", ok, f"{r.status_code} {r.text[:240]}")

        r = req("POST", JAVA, "/api/plan/plans", tok, json={"title": "P2", "start_date": "2026-13-01"})
        check("create plan bad date 400", r.status_code == 400, f"{r.status_code} {r.text[:120]}")

        r = req("GET", JAVA, "/api/plan/goals", tok)
        jb = r.json()
        g0 = next((g for g in jb if g.get("id") == goal_id), {}) if isinstance(jb, list) else {}
        check("goal plan_count after plan", r.status_code == 200 and g0.get("plan_count") == 1,
              f"{r.status_code} {json.dumps(jb, ensure_ascii=False)[:160]}")

        # ---- 任务 ----
        r = req("POST", JAVA, "/api/plan/tasks", tok, json={"plan_id": plan_id})
        check("create task missing title 422", r.status_code == 422, f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, "/api/plan/tasks", tok, json={"plan_id": 999999, "title": "x"})
        check("create task missing plan 404", r.status_code == 404 and r.json().get("detail") == "计划不存在",
              f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, "/api/plan/tasks", tok, json={"plan_id": plan_id, "title": "x", "kind": "bad"})
        check("create task bad kind 400", r.status_code == 400 and r.json().get("detail") == "任务类型不合法",
              f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, "/api/plan/tasks", tok, json={"plan_id": plan_id, "title": "x", "metric": "bad"})
        check("create task bad metric 400", r.status_code == 400 and r.json().get("detail") == "统计指标不合法",
              f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, "/api/plan/tasks", tok,
                json={"plan_id": plan_id, "title": "x", "platform_id": 999999})
        check("create task bad platform 404", r.status_code == 404
              and r.json().get("detail") == "学习平台不存在或已停用", f"{r.status_code} {r.text[:120]}")

        r = req("POST", JAVA, "/api/plan/tasks", tok, json={
            "plan_id": plan_id, "title": "  背单词  ", "due_date": iso_today, "priority": "high",
            "estimated_minutes": 30, "estimated_pomodoros": 2, "tags": "英语,单词"})
        jb = r.json() if r.status_code == 200 else {}
        t1 = jb.get("id")
        ok = (r.status_code == 200 and bool(t1)
              and set(jb.keys()) == {"id", "plan_id", "stage_id", "title", "description", "due_date",
                                     "priority", "status", "order_index", "created_at", "plan_title",
                                     "checked_today", "estimated_minutes", "estimated_pomodoros", "tags",
                                     "focus_minutes_today", "focus_sessions_today", "kind", "platform_id",
                                     "platform_name", "metric", "target_value", "current_value",
                                     "progress_pct", "record_count"}
              and jb.get("title") == "背单词" and jb.get("priority") == "high" and jb.get("status") == "todo"
              and jb.get("plan_title") == "冒烟计划" and jb.get("kind") == "study"
              and jb.get("metric") == "minutes" and jb.get("target_value") is None
              and jb.get("current_value") == 0 and jb.get("record_count") == 0)
        check("create task ok", ok, f"{r.status_code} {r.text[:260]}")
        db_pri = _mysql(f"SELECT priority,status,kind,metric FROM plan_tasks WHERE id={t1}")
        check("task stored uppercase enum", db_pri == "HIGH\tTODO\tstudy\tminutes", db_pri)

        r = req("POST", JAVA, "/api/plan/tasks", tok, json={
            "plan_id": plan_id, "title": "刷题 3 道", "kind": "practice", "metric": "count", "target_value": 3})
        t2 = r.json().get("id") if r.status_code == 200 else None
        check("create count task target", r.status_code == 200 and r.json().get("target_value") == 3
              and r.json().get("current_value") == 0, f"{r.status_code} {r.text[:160]}")

        r = req("POST", JAVA, "/api/plan/tasks", tok, json={
            "plan_id": plan_id, "title": "无截止任务", "priority": "medium"})
        t3 = r.json().get("id") if r.status_code == 200 else None
        check("create task without due", r.status_code == 200 and r.json().get("due_date") is None,
              f"{r.status_code} {r.text[:120]}")

        # ---- 一句话任务 ----
        r = req("POST", JAVA, "/api/plan/quick-task", tok, json={})
        check("quick-task missing title 422", r.status_code == 422, f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, "/api/plan/quick-task", tok, json={"title": "  顺手加一条  ", "note": "备注"})
        jb = r.json() if r.status_code == 200 else {}
        t4 = jb.get("id")
        ok = (r.status_code == 200 and jb.get("title") == "顺手加一条" and jb.get("plan_id") == plan_id
              and jb.get("due_date") == iso_today and jb.get("priority") == "medium"
              and jb.get("order_index") == 99 and jb.get("description") == "备注"
              and jb.get("status") == "todo")
        check("quick-task ok", ok, f"{r.status_code} {r.text[:220]}")

        # ---- 任务记录（count） ----
        r = req("POST", JAVA, f"/api/plan/tasks/{t2}/records", tok, json={"metric": "minutes", "value": 1})
        check("record metric mismatch 400", r.status_code == 400 and "计量" in r.json().get("detail", ""),
              f"{r.status_code} {r.text[:140]}")
        r = req("POST", JAVA, f"/api/plan/tasks/{t2}/records", tok, json={"value": -1})
        check("record negative 400", r.status_code == 400 and r.json().get("detail") == "记录值不能为负数",
              f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, f"/api/plan/tasks/{t2}/records", tok, json={"value": 1})
        jb = r.json() if r.status_code == 200 else {}
        ok = (r.status_code == 200 and jb.get("current_value") == 1 and jb.get("progress_pct") == 33
              and jb.get("target_value") == 3 and jb.get("task_done") is False and jb.get("passed") is False
              and jb.get("study_date") == iso_today)
        check("record 1/3 -> 33%", ok, f"{r.status_code} {r.text[:200]}")
        r = req("POST", JAVA, f"/api/plan/tasks/{t2}/records", tok, json={"value": 2})
        jb = r.json() if r.status_code == 200 else {}
        check("record 3/3 -> done", r.status_code == 200 and jb.get("current_value") == 3
              and jb.get("progress_pct") == 100 and jb.get("task_done") is True,
              f"{r.status_code} {r.text[:200]}")
        st = _mysql(f"SELECT status FROM plan_tasks WHERE id={t2}")
        check("task auto DONE in db", st == "DONE", st)

        # ---- minutes 记录会产生 study_sessions ----
        r = req("POST", JAVA, f"/api/plan/tasks/{t1}/records", tok, json={"value": 0})
        check("minutes record 0 -> 400", r.status_code == 400
              and r.json().get("detail") == "分钟数需在 1-1440 之间", f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, f"/api/plan/tasks/{t1}/records", tok, json={"value": 25})
        jb = r.json() if r.status_code == 200 else {}
        check("minutes record ok", r.status_code == 200 and jb.get("value") == 25
              and jb.get("metric") == "minutes", f"{r.status_code} {r.text[:180]}")
        sess = _mysql(f"SELECT mode,tag,source,actual_minutes FROM study_sessions WHERE student_id={tmp_uid} ORDER BY id DESC LIMIT 1")
        check("study_session external import", sess == f"focus\t英语\texternal\t25", sess)

        # ---- 打卡 ----
        r = req("POST", JAVA, "/api/plan/checkin", tok, json={})
        check("checkin missing plan_id 422", r.status_code == 422, f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, "/api/plan/checkin", tok, json={"plan_id": 999999})
        check("checkin missing plan 404", r.status_code == 404 and r.json().get("detail") == "计划不存在",
              f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, "/api/plan/checkin", tok, json={"plan_id": plan_id, "task_id": t3, "minutes": 9999})
        jb = r.json() if r.status_code == 200 else {}
        c1 = jb.get("id")
        ok = (r.status_code == 200 and set(jb.keys()) == {"id", "plan_id", "task_id", "check_date",
                                                          "minutes", "note", "plan_title"}
              and jb.get("minutes") == 600 and jb.get("check_date") == iso_today
              and jb.get("plan_title") == "冒烟计划")
        check("checkin clamp 600", ok, f"{r.status_code} {r.text[:200]}")

        r = req("POST", JAVA, "/api/plan/checkin", tok, json={"plan_id": plan_id, "task_id": t1, "minutes": 40, "note": "背完"})
        jb = r.json() if r.status_code == 200 else {}
        c2 = jb.get("id")
        check("checkin task done", r.status_code == 200 and jb.get("minutes") == 40 and jb.get("note") == "背完",
              f"{r.status_code} {r.text[:180]}")
        st = _mysql(f"SELECT status FROM plan_tasks WHERE id={t1}")
        check("checkin marks task DONE", st == "DONE", st)

        r = req("GET", JAVA, "/api/plan/streak", tok)
        jb = r.json()
        check("streak today_checked", r.status_code == 200 and jb.get("today_checked") is True
              and jb.get("current") >= 1 and iso_today in jb.get("days", []),
              f"{r.status_code} {json.dumps(jb, ensure_ascii=False)[:160]}")

        r = req("GET", JAVA, "/api/plan/checkins", tok)
        jb = r.json()
        check("list checkins", r.status_code == 200 and len(jb) == 3
              and all(x.get("plan_title") == "冒烟计划" for x in jb)
              and any(x.get("note") == "任务达标自动打卡" for x in jb),
              f"{r.status_code} {json.dumps(jb, ensure_ascii=False)[:220]}")

        r = req("DELETE", JAVA, f"/api/plan/checkins/{c2}", tok)
        st = _mysql(f"SELECT status FROM plan_tasks WHERE id={t1}")
        check("delete checkin reverts task DOING", r.status_code == 200 and st == "DOING", f"{r.status_code} {st}")
        r = req("DELETE", JAVA, "/api/plan/checkins/999999", tok)
        check("delete missing checkin 404", r.status_code == 404
              and r.json().get("detail") == "打卡记录不存在", f"{r.status_code} {r.text[:120]}")

        # ---- 打卡分享 ----
        r = req("POST", JAVA, f"/api/plan/checkins/{c1}/share", tok, json={})
        jb = r.json() if r.status_code == 200 else {}
        post_id = jb.get("post_id")
        ok = (r.status_code == 200 and set(jb.keys()) == {"post_id", "title"}
              and jb.get("title") == "学习打卡 · 冒烟计划")
        check("share checkin default title", ok, f"{r.status_code} {r.text[:180]}")
        row = _mysql(f"SELECT category,shared_from_type FROM community_posts WHERE id={post_id}")
        check("shared post row", row == "打卡\tcheckin", row)
        r = req("POST", JAVA, f"/api/plan/checkins/{c1}/share", tok, json={"title": "自定义", "content": "自定义内容"})
        check("share checkin custom", r.status_code == 200 and r.json().get("title") == "自定义",
              f"{r.status_code} {r.text[:140]}")

        # ---- 今日视图 ----
        r = req("GET", JAVA, "/api/plan/today", tok)
        jb = r.json()
        keys = {"task_id", "title", "due_date", "priority", "status", "plan_id", "plan_title",
                "checked_today", "checkin_id", "estimated_minutes", "estimated_pomodoros", "tags",
                "focus_minutes_today", "focus_sessions_today", "kind", "platform_id", "platform_name",
                "metric", "target_value", "current_value", "progress_pct", "record_count"}
        ok = r.status_code == 200 and bool(jb) and set(jb[0].keys()) == keys
        dues = [(x.get("due_date") is None, x.get("due_date")) for x in jb] if jb else []
        ok = ok and dues == sorted(dues)
        has_t3 = any(x.get("task_id") == t3 for x in jb)
        check("today view sorted & shape", ok and has_t3, f"{r.status_code} n={len(jb) if isinstance(jb, list) else '?'} t3={has_t3}")

        # ---- 阶段闯关 ----
        r = req("POST", JAVA, f"/api/plan/plans/{plan_id}/stages", tok, json={"title": "阶段一"})
        check("create stage missing plan_id 422", r.status_code == 422, f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, f"/api/plan/plans/{plan_id}/stages", tok, json={"plan_id": plan_id, "title": " 阶段一 ", "goal": "打基础"})
        jb = r.json() if r.status_code == 200 else {}
        s1 = jb.get("id")
        keys = {"id", "plan_id", "title", "goal", "order_index", "status", "ai_generated", "score",
                "evaluation", "weaknesses", "suggestions", "submitted_result", "submitted_at",
                "created_at", "task_total", "task_done", "done_rate"}
        check("create stage active", r.status_code == 200 and set(jb.keys()) == keys
              and jb.get("status") == "active" and jb.get("ai_generated") is False
              and jb.get("title") == "阶段一" and jb.get("order_index") == 0,
              f"{r.status_code} {r.text[:220]}")
        r = req("POST", JAVA, f"/api/plan/plans/{plan_id}/stages", tok, json={"plan_id": plan_id, "title": "阶段二"})
        jb = r.json() if r.status_code == 200 else {}
        s2 = jb.get("id")
        check("second stage locked", r.status_code == 200 and jb.get("status") == "locked"
              and jb.get("order_index") == 1, f"{r.status_code} {r.text[:180]}")

        r = req("POST", JAVA, f"/api/plan/plans/{plan_id}/stages/ai-generate", tok)
        check("ai-generate conflict existing", r.status_code == 409
              and r.json().get("detail") == "该计划已有阶段，可继续手动添加或直接闯关", f"{r.status_code} {r.text[:140]}")

        r = req("PUT", JAVA, f"/api/plan/stages/{s1}", tok, json={"status": "done"})
        jb = r.json() if r.status_code == 200 else {}
        st2 = _mysql(f"SELECT status FROM plan_stages WHERE id={s2}")
        check("stage done unlocks next", r.status_code == 200 and jb.get("status") == "done" and st2 == "ACTIVE",
              f"{r.status_code} next={st2}")

        r = req("POST", JAVA, f"/api/plan/stages/{s2}/submit", tok, json={"result": "   "})
        check("submit blank result 400", r.status_code == 400
              and r.json().get("detail") == "请填写阶段成果说明", f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, f"/api/plan/stages/{s1}/submit", tok, json={"result": "x"})
        check("submit done stage 400", r.status_code == 400
              and r.json().get("detail") == "该阶段已完成，无需重复提交", f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, f"/api/plan/stages/{s2}/submit", tok, json={"result": "  完成了基础训练  "})
        jb = r.json() if r.status_code == 200 else {}
        ok = (r.status_code == 200 and set(jb.keys()) == {"id", "status", "score", "evaluation",
                                                          "weaknesses", "suggestions"}
              and jb.get("status") == "submitted" and isinstance(jb.get("score"), int))
        check("submit stage evaluated", ok, f"{r.status_code} {r.text[:220]}")
        row = _mysql(f"SELECT status,LEFT(submitted_result,20),submitted_at IS NOT NULL FROM plan_stages WHERE id={s2}")
        check("stage submitted persisted", row.startswith("SUBMITTED\t完成了基础训练\t1"), row)

        r = req("PUT", JAVA, "/api/plan/stages/999999", tok, json={"title": "x"})
        check("update missing stage 404", r.status_code == 404, f"{r.status_code} {r.text[:100]}")

        # ---- 动态调整 ----
        r = req("POST", JAVA, "/api/plan/tasks", tok, json={
            "plan_id": plan_id, "title": "逾期任务", "due_date": (today - timedelta(days=3)).isoformat()})
        t5 = r.json().get("id") if r.status_code == 200 else None
        check("create overdue task", r.status_code == 200, f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, f"/api/plan/plans/{plan_id}/rebalance", tok, json={"apply": True})
        jb = r.json() if r.status_code == 200 else {}
        changed = {c["task_id"]: c for c in jb.get("changes", [])}
        ok = (r.status_code == 200 and set(jb.keys()) == {"plan_id", "applied", "summary", "changes"}
              and jb.get("applied") is True and t5 in changed and len(changed) == 1)
        if t5 in changed:
            cx = changed[t5]
            ok = ok and set(cx.keys()) == {"task_id", "title", "old_due", "new_due", "old_priority",
                                           "new_priority", "reason"}
            ok = ok and cx.get("old_due") == (today - timedelta(days=3)).isoformat()
            ok = ok and cx.get("new_due") == (today + timedelta(days=1)).isoformat()
            ok = ok and cx.get("reason") == "逾期任务顺延" and cx.get("new_priority") == "high"
        check("rebalance apply", ok, f"{r.status_code} {json.dumps(jb, ensure_ascii=False)[:260]}")
        row = _mysql(f"SELECT due_date,priority FROM plan_tasks WHERE id={t5}")
        check("rebalance persisted", row == f"{(today + timedelta(days=1)).isoformat()}\tHIGH", row)

        # ---- 顺延建议（规则版） ----
        r = req("POST", JAVA, "/api/plan/ai-suggest", tok)
        jb = r.json() if r.status_code == 200 else {}
        check("ai-suggest shape", r.status_code == 200 and "summary" in jb and isinstance(jb.get("items"), list),
              f"{r.status_code} {r.text[:200]}")

        # ---- 计划状态与删除 ----
        r = req("GET", JAVA, "/api/plan/plans", tok)
        jb = r.json()
        check("plan stats computed", r.status_code == 200 and len(jb) == 1
              and jb[0].get("task_total") == 5 and jb[0].get("task_done") == 2
              and jb[0].get("done_rate") == 40 and jb[0].get("checkin_days") == 2
              and jb[0].get("overdue") == 0,
              f"{json.dumps(jb, ensure_ascii=False)[:240]}")

        r = req("PUT", JAVA, f"/api/plan/plans/{plan_id}", tok, json={"status": "completed"})
        jb = r.json() if r.status_code == 200 else {}
        check("update plan completed", r.status_code == 200 and jb.get("status") == "completed",
              f"{r.status_code} {r.text[:160]}")
        r1 = req("GET", JAVA, "/api/plan/plans", tok).json()
        r2 = req("GET", JAVA, "/api/plan/plans?status=completed", tok).json()
        check("completed plan hidden by default", r1 == [] and len(r2) == 1,
              f"default={len(r1)} completed={len(r2)}")

        # ---- 目标解绑 ----
        r = req("POST", JAVA, "/api/plan/goals", tok, json={"title": "临时目标"})
        goal2_id = r.json().get("id")
        r = req("POST", JAVA, "/api/plan/plans", tok, json={"title": "挂目标计划", "start_date": iso_today, "goal_id": goal2_id})
        plan2_id = r.json().get("id")
        r = req("DELETE", JAVA, f"/api/plan/goals/{goal2_id}", tok)
        row = _mysql(f"SELECT IFNULL(goal_id,'NULL') FROM study_plans WHERE id={plan2_id}")
        check("delete goal unbinds plans", r.status_code == 200 and r.json().get("message") == "deleted"
              and row == "NULL", f"{r.status_code} {row}")
        goal2_id = None

        # ---- 一键生成成长计划 ----
        r = req("POST", JAVA, "/api/plan/generate", tok, json={"plan_title": "生成计划", "weeks": 1})
        check("generate weeks out of range 422", r.status_code == 422, f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, "/api/plan/generate", tok, json={"plan_title": "生成计划", "hours_per_week": 0})
        check("generate hours out of range 422", r.status_code == 422, f"{r.status_code} {r.text[:120]}")
        gen_start = (today + timedelta(days=1)).isoformat()
        r = req("POST", JAVA, "/api/plan/generate", tok, json={
            "plan_title": "  生成计划  ", "goal_title": "四个月上岸", "goal_type": "考研",
            "weeks": 4, "hours_per_week": 5, "start_date": gen_start})
        jb = r.json() if r.status_code == 200 else {}
        ok = (r.status_code == 200 and set(jb.keys()) == {"plan", "goal_id", "summary", "stages"}
              and isinstance(jb.get("goal_id"), int) and jb["plan"].get("goal_id") == jb["goal_id"]
              and jb["plan"].get("title") == "生成计划"
              and jb["plan"].get("end_date") == (date.fromisoformat(gen_start) + timedelta(weeks=4)).isoformat()
              and jb["plan"].get("objective") == "每周投入约 5 小时，持续 4 周"
              and jb["plan"].get("stage") == "4 周成长计划"
              and len(jb.get("stages", [])) >= 3 and isinstance(jb.get("summary"), str) and jb.get("summary"))
        check("generate plan ok", ok, f"{r.status_code} {r.text[:260]}")
        gen_plan_id = jb["plan"]["id"] if r.status_code == 200 else None
        if jb.get("stages"):
            statuses = [s.get("status") for s in jb["stages"]]
            check("generated stages status chain", statuses[0] == "active"
                  and all(x == "locked" for x in statuses[1:]), str(statuses))
            n_stage_tasks = int(_mysql(f"SELECT COUNT(*) FROM plan_tasks WHERE plan_id={gen_plan_id}"))
            check("generated stage tasks", n_stage_tasks >= len(jb["stages"]), f"tasks={n_stage_tasks}")
            r = req("POST", JAVA, f"/api/plan/plans/{gen_plan_id}/stages/ai-generate", tok)
            check("ai-generate existing 409", r.status_code == 409, f"{r.status_code} {r.text[:120]}")
            r = req("POST", JAVA, f"/api/plan/plans/{gen_plan_id}/stages/ai-generate?force=true", tok)
            jb2 = r.json() if r.status_code == 200 else {}
            check("ai-generate force rebuild", r.status_code == 200 and len(jb2.get("stages", [])) >= 3,
                  f"{r.status_code} {r.text[:160]}")

        # ---- 提醒（临时用户：逾期任务触发） ----
        req("POST", JAVA, "/api/plan/tasks", tok, json={
            "plan_id": gen_plan_id, "title": "昨晚该交的任务",
            "due_date": (today - timedelta(days=2)).isoformat()})
        _mysql(f"DELETE FROM notifications WHERE user_id={tmp_uid}")
        pr = req("GET", PY, "/api/plan/reminders", tok)
        py_triggered = pr.json().get("triggered") if pr.status_code == 200 else None
        _mysql(f"DELETE FROM notifications WHERE user_id={tmp_uid}")
        jr = req("GET", JAVA, "/api/plan/reminders", tok)
        jb = jr.json() if jr.status_code == 200 else {}
        check("reminders parity (temp user)",
              jr.status_code == 200 and pr.status_code == 200
              and jb.get("triggered") == py_triggered and jb.get("count") == len(jb.get("triggered", []))
              and jb.get("count", 0) >= 1,
              f"java={json.dumps(jb, ensure_ascii=False)[:200]} py={json.dumps(py_triggered, ensure_ascii=False)[:160]}")
        _mysql(f"DELETE FROM notifications WHERE user_id={tmp_uid}")

        # ---- 洞察 / 周报（临时用户） ----
        r = req("GET", JAVA, "/api/plan/insights", tok)
        jb = r.json() if r.status_code == 200 else {}
        ok = (r.status_code == 200 and set(jb.keys()) == {
            "total_plans", "completed_plans", "active_plans", "expired_plans", "task_total", "task_done",
            "done_rate", "checkin_total", "minutes_total", "focus_minutes_total", "focus_sessions_total",
            "focus_days", "last_focus_at", "risk"} and isinstance(jb.get("risk"), list))
        check("insights shape", ok, f"{r.status_code} {r.text[:220]}")

        r = req("GET", JAVA, "/api/plan/weekly-report", tok)
        jb = r.json() if r.status_code == 200 else {}
        ok = (r.status_code == 200 and "streak" in jb and "plan_events" in jb
              and isinstance(jb.get("plan_events"), list) and "by_day" in jb)
        check("weekly-report shape", ok, f"{r.status_code} {r.text[:180]}")

        # ---- 删除计划级联 ----
        r = req("DELETE", JAVA, f"/api/plan/plans/{plan_id}", tok)
        left = _mysql(
            f"SELECT (SELECT COUNT(*) FROM plan_tasks WHERE plan_id={plan_id}),"
            f"(SELECT COUNT(*) FROM plan_stages WHERE plan_id={plan_id}),"
            f"(SELECT COUNT(*) FROM plan_checkins WHERE plan_id={plan_id})")
        check("delete plan cascade", r.status_code == 200 and r.json().get("message") == "deleted"
              and left == "0\t0\t0", f"{r.status_code} {left}")
        plan_id = None

        r = req("DELETE", JAVA, f"/api/plan/tasks/999999", tok)
        check("delete missing task 404", r.status_code == 404 and r.json().get("detail") == "任务不存在",
              f"{r.status_code} {r.text[:120]}")

    finally:
        if tmp_uid:
            _mysql(
                f"DELETE FROM plan_checkins WHERE student_id={tmp_uid};"
                f"DELETE FROM plan_task_records WHERE student_id={tmp_uid};"
                f"DELETE FROM study_sessions WHERE student_id={tmp_uid};"
                f"DELETE FROM plan_tasks WHERE plan_id IN (SELECT id FROM study_plans WHERE student_id={tmp_uid});"
                f"DELETE FROM plan_stages WHERE plan_id IN (SELECT id FROM study_plans WHERE student_id={tmp_uid});"
                f"DELETE FROM study_plans WHERE student_id={tmp_uid};"
                f"DELETE FROM growth_goals WHERE student_id={tmp_uid};"
                f"DELETE FROM community_posts WHERE student_id={tmp_uid};"
                f"DELETE FROM notifications WHERE user_id={tmp_uid};"
                f"DELETE FROM user_badges WHERE user_id={tmp_uid};"
                f"DELETE FROM learning_events WHERE actor_id={tmp_uid};"
                f"DELETE FROM daily_presences WHERE student_id={tmp_uid};"
                f"DELETE FROM student_profile_snapshots WHERE student_id={tmp_uid};"
                f"DELETE FROM users WHERE id={tmp_uid};"
            )
            print("cleaned temp user", tmp_uid)

    fails = [x for x in results if not x[1]]
    print(f"\n{len(results) - len(fails)}/{len(results)} checks passed")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
