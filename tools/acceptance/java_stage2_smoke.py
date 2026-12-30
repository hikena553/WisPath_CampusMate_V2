"""阶段二验收：情绪 × 生活习性 × 实时关怀（Java）。

用法：python tools/acceptance/java_stage2_smoke.py
前提：Java 8081 运行，MySQL / Redis 可用，Alembic 已迁移到 c3e4f5a6b7c8。

覆盖范围：
- 分流：/api/emotions 与 /api/care-center 归属 java；
- 情绪触发标签：record 写入 trigger_tag、history 回显、stats.triggers 汇总、非法值忽略；
- 情绪节律报告：curve 14 天、habits、high_risk_windows、triggers、summary、suggestions；
- 权限：未登录 401；学生访问管理端实时关怀 403；管理员可读 signals；
- 实时关怀信号：合成中高危预警（含超 24h）与连续负向情绪学生，signals 能命中；
  闭环时效 timeliness 字段齐全且与合成数据一致；
- SSE：/api/care-center/realtime/stream 支持 ?token=，首帧下发 event:signals 快照；
- 一键发起关怀：管理员 POST /api/care-center/events 成功并可查询；
- 测试数据用后清理（不会污染真实学生）。
"""
from __future__ import annotations

import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(ROOT / "backend"))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import httpx  # noqa: E402
import pymysql  # noqa: E402

from java_p5b_smoke import JAVA, check, login, results  # noqa: E402


def finish() -> int:
    passed = sum(1 for _, ok, _ in results if ok)
    print(f"\n{passed}/{len(results)} passed")
    for name, ok, detail in results:
        if not ok:
            print("FAILED:", name, detail)
    return 0 if passed == len(results) else 1

STUDENT = ("2024001", "123456")
ADMIN = ("admin", "admin123")
SMOKE_PREFIX = "SMOKE-STAGE2"
SMOKE_USER = f"smoke_stage2_{int(time.time())}"


def req(method: str, path: str, token: str | None = None, **kw):
    headers = kw.pop("headers", {})
    headers.setdefault("X-Requested-With", "XMLHttpRequest")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    with httpx.Client(trust_env=False, timeout=30) as c:
        return c.request(method, f"{JAVA}{path}", headers=headers, **kw)


def jbody(resp):
    try:
        return resp.json()
    except Exception:
        return {"_text": resp.text[:300]}


def _db():
    env = {}
    for line in (ROOT / "backend" / ".env").read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.strip().startswith("#"):
            k, v = line.split("=", 1)
            env[k.strip()] = v.strip().strip('"').strip("'")
    url = env["DATABASE_URL"]
    body = url.split("://", 1)[1]
    cred, rest = body.split("@", 1)
    user, pwd = cred.split(":", 1)
    hostport, db = rest.split("/", 1)
    host, port = hostport.split(":", 1)
    db = db.split("?", 1)[0]
    return pymysql.connect(host=host, port=int(port), user=user, password=pwd, database=db,
                           charset="utf8mb4", autocommit=True)


def sql_exec(sql: str, params=None):
    conn = _db()
    try:
        with conn.cursor() as cur:
            cur.execute(sql, params or ())
            return cur.lastrowid
    finally:
        conn.close()


def sql_rows(sql: str, params=None):
    conn = _db()
    try:
        with conn.cursor() as cur:
            cur.execute(sql, params or ())
            cols = [d[0] for d in cur.description]
            return [dict(zip(cols, row)) for row in cur.fetchall()]
    finally:
        conn.close()


def cleanup(smoke_user_id: int | None):
    sql_exec("DELETE FROM emotion_records WHERE source = 'stage2_smoke'")
    sql_exec("DELETE FROM care_events WHERE title LIKE %s", (f"%{SMOKE_PREFIX}%",))
    sql_exec("DELETE FROM ai_dialog_summaries WHERE summary LIKE %s", (f"%{SMOKE_PREFIX}%",))
    ids = [smoke_user_id] if smoke_user_id else []
    ids += [r["id"] for r in sql_rows("SELECT id FROM users WHERE username LIKE %s", ("smoke_stage2_%",))]
    for uid in {i for i in ids if i}:
        sql_exec("DELETE FROM emotion_records WHERE user_id = %s", (uid,))
        sql_exec("DELETE FROM care_events WHERE student_id = %s", (uid,))
        sql_exec("DELETE FROM notifications WHERE user_id = %s OR sender_id = %s", (uid, uid))
        try:
            sql_exec("DELETE FROM sms_logs WHERE user_id = %s", (uid,))
        except Exception:
            pass
        try:
            sql_exec("DELETE FROM users WHERE id = %s", (uid,))
        except Exception:
            pass


def main() -> int:
    smoke_user_id = None
    try:
        cleanup(None)

        # ---------- 分流表 ----------
        routes = __import__("json").loads((ROOT / "contract" / "strangler-routes.json").read_text(encoding="utf-8"))
        route_list = routes.get("routes", routes)
        by_prefix = {r["prefix"]: r for r in route_list}
        check("分流表 /api/emotions -> java", by_prefix.get("/api/emotions", {}).get("backend") == "java")
        check("分流表 /api/care-center -> java", by_prefix.get("/api/care-center", {}).get("backend") == "java")

        # ---------- 未登录 ----------
        r = req("GET", "/api/emotions/rhythm")
        check("未登录访问 /emotions/rhythm 返回 401", r.status_code == 401, str(r.status_code))
        r = req("GET", "/api/care-center/realtime/signals")
        check("未登录访问实时关怀 signals 返回 401", r.status_code == 401, str(r.status_code))
        r = req("GET", "/api/care-center/realtime/stream")
        check("未登录访问实时关怀 stream 返回 401", r.status_code == 401, str(r.status_code))

        # ---------- 学生登录 ----------
        student_token, student = login(JAVA, *STUDENT)
        check("学生登录成功", bool(student_token), "")
        if not student_token:
            return finish()

        # 写入带触发标签的情绪记录
        r = req("POST", "/api/emotions/record", student_token, params={
            "emotion": "sad", "confidence": "1", "source": "stage2_smoke",
            "note": f"{SMOKE_PREFIX} 学习有点压力", "trigger_tag": "study",
        })
        check("情绪记录携带 trigger_tag 写入成功", r.status_code == 200 and jbody(r).get("ok") is True, str(r.status_code))
        record_id = jbody(r).get("id")

        r = req("POST", "/api/emotions/record", student_token, params={
            "emotion": "neutral", "confidence": "1", "source": "stage2_smoke",
            "note": f"{SMOKE_PREFIX} 非法触发标签应忽略", "trigger_tag": "not_exist",
        })
        check("非法 trigger_tag 被忽略（仍写入成功）", r.status_code == 200 and jbody(r).get("ok") is True, str(r.status_code))
        record_id2 = jbody(r).get("id")

        rows = sql_rows("SELECT trigger_tag FROM emotion_records WHERE id IN (%s, %s)", (record_id, record_id2))
        tags = {row["trigger_tag"] for row in rows}
        check("DB 中 trigger_tag 落库正确（study + 空）", tags == {"study", None}, str(tags))

        # history 回显
        r = req("GET", "/api/emotions/history", student_token, params={"days": 30, "limit": 200, "status": "all"})
        body = jbody(r)
        rec = next((x for x in body if x.get("id") == record_id), None) if isinstance(body, list) else None
        check("history 返回 trigger_tag / trigger_label",
              rec is not None and rec.get("trigger_tag") == "study" and rec.get("trigger_label") == "学习压力",
              str(rec and (rec.get("trigger_tag"), rec.get("trigger_label"))))

        # stats.triggers
        r = req("GET", "/api/emotions/stats", student_token, params={"days": 30})
        body = jbody(r)
        triggers = body.get("triggers") if isinstance(body, dict) else None
        study_stat = next((t for t in (triggers or []) if t.get("tag") == "study"), None)
        check("stats.triggers 汇总触发标签", study_stat is not None and study_stat.get("count", 0) >= 1
              and study_stat.get("label") == "学习压力", str(study_stat))

        # ---------- 情绪节律报告 ----------
        r = req("GET", "/api/emotions/rhythm", student_token, params={"days": 14})
        check("GET /emotions/rhythm 返回 200", r.status_code == 200, str(r.status_code))
        rhythm = jbody(r)
        curve = rhythm.get("curve") or []
        check("节律 curve 长度 = 14", len(curve) == 14, str(len(curve)))
        check("节律 curve 点位字段齐全",
              bool(curve) and all(k in curve[0] for k in ("date", "iso_date", "weekday", "score", "count",
                                                          "focus_minutes", "checkin")),
              str(sorted(curve[0].keys()) if curve else []))
        habits = rhythm.get("habits") or {}
        check("节律 habits 包含习性画像字段", all(k in habits for k in (
            "chronotype", "chronotype_label", "night_events_7d", "focus_minutes_7d",
            "checkin_streak", "task_completion_rate", "messages_7d", "mood_avg_7d",
            "mood_avg_prev7d", "mood_delta")), str(sorted(habits.keys())[:8]))
        check("节律高危急时段为数组", isinstance(rhythm.get("high_risk_windows"), list), str(rhythm.get("high_risk_windows")))
        check("节律小结非空", bool((rhythm.get("summary") or "").strip()), rhythm.get("summary", "")[:40])
        check("节律建议非空且含行动类型",
              bool(rhythm.get("suggestions")) and all("action" in s for s in rhythm.get("suggestions", [])),
              str([s.get("action") for s in rhythm.get("suggestions", [])]))
        trig = rhythm.get("triggers") or []
        check("节律 triggers 含 study", any(t.get("tag") == "study" for t in trig), str(trig))

        r = req("GET", "/api/emotions/rhythm", student_token, params={"days": 3})
        check("节律 days 越界返回 422", r.status_code == 422, str(r.status_code))

        # ---------- 权限：学生不能看管理端实时关怀 ----------
        r = req("GET", "/api/care-center/realtime/signals", student_token)
        check("学生访问实时关怀 signals 返回 403", r.status_code == 403, str(r.status_code))
        r = req("GET", "/api/care-center/realtime/stream", student_token, params={"token": student_token})
        check("学生访问实时关怀 stream 返回 403", r.status_code == 403, str(r.status_code))

        # ---------- 合成实时关怀数据 ----------
        smoke_user_id = sql_exec(
            "INSERT INTO users (username, password_hash, name, role, class_name, password_changed, is_active, last_active_at) "
            "VALUES (%s, 'x', %s, 'STUDENT', '软件2401', 0, 1, UTC_TIMESTAMP() - INTERVAL 10 DAY)",
            (SMOKE_USER, "阶段二冒烟学生"),
        )
        for offset_h in (2, 26, 50):
            sql_exec(
                "INSERT INTO emotion_records (user_id, emotion, confidence, source, note, trigger_tag, created_at) "
                "VALUES (%s, 'sad', 1, 'stage2_smoke', %s, 'sleep', UTC_TIMESTAMP() - INTERVAL %s HOUR)",
                (smoke_user_id, f"{SMOKE_PREFIX} 连续低落", offset_h),
            )
        alert_recent = sql_exec(
            "INSERT INTO ai_dialog_summaries (student_id, summary, level, keywords_matched, resolved, triage_status, created_at) "
            "VALUES (%s, %s, 'MODERATE', '压力', 0, 'alert', UTC_TIMESTAMP() - INTERVAL 2 HOUR)",
            (smoke_user_id, f"{SMOKE_PREFIX} 中危预警"),
        )
        alert_overdue = sql_exec(
            "INSERT INTO ai_dialog_summaries (student_id, summary, level, keywords_matched, resolved, triage_status, created_at) "
            "VALUES (%s, %s, 'SEVERE', '不想活', 0, 'alert', UTC_TIMESTAMP() - INTERVAL 3 DAY)",
            (smoke_user_id, f"{SMOKE_PREFIX} 超时高危预警"),
        )

        admin_token, admin = login(JAVA, *ADMIN)
        check("管理员登录成功", bool(admin_token), "")
        if not admin_token:
            return finish()

        r = req("GET", "/api/care-center/realtime/signals", admin_token)
        check("管理员 GET /realtime/signals 返回 200", r.status_code == 200, str(r.status_code))
        signals = jbody(r)
        for key in ("generated_at", "alerts", "mood_waves", "inactive", "timeliness", "counts"):
            check(f"signals 含字段 {key}", key in signals, "")
        alerts = signals.get("alerts") or []
        recent_item = next((a for a in alerts if a.get("id") == alert_recent), None)
        overdue_item = next((a for a in alerts if a.get("id") == alert_overdue), None)
        check("signals.alerts 命中新中危预警", recent_item is not None
              and recent_item.get("student_name") == "阶段二冒烟学生"
              and recent_item.get("level") == "moderate" and recent_item.get("overdue") is False,
              str(recent_item))
        check("signals.alerts 标记超 24h 未处置", overdue_item is not None and overdue_item.get("overdue") is True
              and overdue_item.get("level") == "severe", str(overdue_item))
        waves = signals.get("mood_waves") or []
        wave = next((w for w in waves if w.get("student_id") == smoke_user_id), None)
        check("signals.mood_waves 命中连续负向波动学生", wave is not None
              and wave.get("negative_count_3d", 0) >= 3 and wave.get("consecutive_days", 0) >= 2,
              str(wave))
        inactive = signals.get("inactive") or []
        inactive_item = next((u for u in inactive if u.get("student_id") == smoke_user_id), None)
        check("signals.inactive 命中长期未活跃学生（10 天未上线）", inactive_item is not None
              and inactive_item.get("days_inactive", 0) >= 9, str(inactive_item))
        tl = signals.get("timeliness") or {}
        check("timeliness 字段齐全", all(k in tl for k in (
            "open_total", "overdue_24h", "overdue_48h", "resolved_7d",
            "avg_resolve_hours_7d", "avg_first_contact_hours_7d", "response_rate_7d",
            "created_7d", "responded_7d")), str(sorted(tl.keys())))
        check("timeliness.open_total / overdue_24h 计入合成预警",
              tl.get("open_total", 0) >= 2 and tl.get("overdue_24h", 0) >= 1 and tl.get("overdue_48h", 0) >= 1, str(tl))

        # ---------- SSE 首帧 ----------
        with httpx.Client(trust_env=False, timeout=10) as c:
            with c.stream("GET", f"{JAVA}/api/care-center/realtime/stream",
                          params={"token": admin_token}, headers={"X-Requested-With": "XMLHttpRequest"}) as resp:
                check("SSE stream 返回 200 + text/event-stream",
                      resp.status_code == 200 and "text/event-stream" in resp.headers.get("content-type", ""),
                      f"{resp.status_code} {resp.headers.get('content-type')}")
                buf = ""
                deadline = time.time() + 8
                for chunk in resp.iter_text():
                    buf += chunk
                    if "event:signals" in buf and "timeliness" in buf:
                        break
                    if time.time() > deadline:
                        break
                check("SSE 首帧下发 event:signals 快照", "event:signals" in buf and '"timeliness"' in buf,
                      buf[:80].replace("\n", " "))

        # ---------- 一键发起关怀 ----------
        r = req("POST", "/api/care-center/events", admin_token, json={
            "title": f"{SMOKE_PREFIX} 实时关怀 · 阶段二冒烟学生",
            "event_date": time.strftime("%Y-%m-%d"),
            "event_type": "other",
            "care_method": "谈心谈话",
            "student_id": smoke_user_id,
            "note": "来自实时关怀雷达冒烟测试",
        })
        check("管理员一键发起关怀（创建关怀事项）", r.status_code in (200, 201), f"{r.status_code} {str(jbody(r))[:80]}")

        # 清理实时数据后再核对 signals 不再命中（避免下次断言误报）
        sql_exec("UPDATE ai_dialog_summaries SET resolved = 1 WHERE id IN (%s, %s)", (alert_recent, alert_overdue))
        r = req("GET", "/api/care-center/realtime/signals", admin_token)
        after = jbody(r)
        check("闭环后 signals.alerts 不再包含该预警",
              all(a.get("id") not in (alert_recent, alert_overdue) for a in (after.get("alerts") or [])), "")

    finally:
        cleanup(smoke_user_id)

    return finish()


if __name__ == "__main__":
    raise SystemExit(main())
