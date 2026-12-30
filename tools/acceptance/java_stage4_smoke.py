"""阶段四验收：今日工作台「今日达标」聚合接口（Java）。

用法：python tools/acceptance/java_stage4_smoke.py
前提：Java 8081 运行，MySQL / Redis 可用。

覆盖范围：
- 分流：/api/plan 归属 java，/api/plan/achievement 不需要新增分流前缀；
- 未登录 401；学生登录后获取今日达标：score 0-100、五项 item、五步 workflow、
  状态/阈值一致、score == 各项之和；
- daily_achievements 落库 upsert（同一用户同一日期唯一）；
- 勋章目录新增「今日达标 / 日日达标」并出现在 /api/badges/me。
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(ROOT / "backend"))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import httpx  # noqa: E402

from java_p5b_smoke import JAVA, check, login, mysql, results  # noqa: E402

STUDENT = ("2024001", "123456")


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
        return {"_text": resp.text[:200]}


def mysql_rows(sql: str):
    """执行 SELECT 并返回 list[dict]（复用 mysql 帮助函数不易取行，这里用 PyMySQL）。"""
    import pymysql

    env = {}
    for line in (ROOT / "backend" / ".env").read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.strip().startswith("#"):
            k, v = line.split("=", 1)
            env[k.strip()] = v.strip().strip('"').strip("'")
    url = env["DATABASE_URL"]
    # mysql+pymysql://user:pass@host:port/db
    body = url.split("://", 1)[1]
    cred, rest = body.split("@", 1)
    user, pwd = cred.split(":", 1)
    hostport, db = rest.split("/", 1)
    host, port = hostport.split(":", 1)
    db = db.split("?", 1)[0]
    conn = pymysql.connect(host=host, port=int(port), user=user, password=pwd, database=db, charset="utf8mb4")
    try:
        with conn.cursor() as cur:
            cur.execute(sql)
            cols = [d[0] for d in cur.description]
            return [dict(zip(cols, row)) for row in cur.fetchall()]
    finally:
        conn.close()


def main() -> int:
    # ---------- 分流表 ----------
    routes = json.loads((ROOT / "contract" / "strangler-routes.json").read_text(encoding="utf-8"))
    route_list = routes.get("routes", routes)
    by_prefix = {r["prefix"]: r for r in route_list}
    check("分流表 /api/plan -> java", by_prefix.get("/api/plan", {}).get("backend") == "java")

    # ---------- 未登录 ----------
    r = req("GET", "/api/plan/achievement")
    check("未登录访问 /api/plan/achievement -> 401", r.status_code == 401, f"status={r.status_code}")

    # ---------- 登录 ----------
    st, st_user = login(JAVA, *STUDENT)
    check("学生登录成功", bool(st), str((st_user or {}).get("username")))
    if not st:
        return 1
    uid = (st_user or {}).get("id")

    # ---------- 今日达标 ----------
    r = req("GET", "/api/plan/achievement", st)
    check("GET /api/plan/achievement -> 200", r.status_code == 200, f"status={r.status_code} body={r.text[:120]}")
    if r.status_code != 200:
        failed = [x for x in results if not x[1]]
        print(f"\n合计 {len(results)} 项，通过 {len(results) - len(failed)} 项，失败 {len(failed)} 项")
        return 1
    data = jbody(r)
    check("返回日期为 YYYY-MM-DD", isinstance(data.get("date"), str) and len(data.get("date", "")) == 10, str(data.get("date")))
    score = data.get("score")
    check("score 为 0-100 整数", isinstance(score, int) and 0 <= score <= 100, str(score))
    check("目标分为 60", data.get("target_score") == 60, str(data.get("target_score")))
    expected_status = "achieved" if score >= 60 else "ongoing" if score >= 30 else "pending"
    check("status 与分数阈值一致", data.get("status") == expected_status, f"{data.get('status')} vs {expected_status}")
    check("status_label 非空", bool(data.get("status_label")), str(data.get("status_label")))
    check("连续达标天数为非负整数", isinstance(data.get("streak_days"), int) and data.get("streak_days") >= 0, str(data.get("streak_days")))

    items = data.get("items") or []
    keys = [it.get("key") for it in items]
    check("五项指标齐全", keys == ["course", "tasks", "focus", "mood", "plan"], str(keys))
    check("各项满分合计 100", sum(it.get("max", 0) for it in items) == 100, str([it.get("max") for it in items]))
    check("各项得分不超过满分且为非负整数",
          all(isinstance(it.get("score"), int) and 0 <= it["score"] <= it.get("max", 0) for it in items),
          str([(it.get("key"), it.get("score"), it.get("max")) for it in items]))
    check("score == 各项得分之和", score == sum(it.get("score", 0) for it in items),
          f"{score} vs {sum(it.get('score', 0) for it in items)}")
    check("每个指标带 text/hint/action", all(it.get("text") and it.get("hint") and it.get("action") for it in items))

    workflow = data.get("workflow") or []
    wf_keys = [s.get("key") for s in workflow]
    check("工作流五步齐全", wf_keys == ["morning_plan", "study", "wrap_up", "review", "report"], str(wf_keys))
    check("工作流每步带 hint/action/done",
          all(isinstance(s.get("done"), bool) and s.get("hint") and s.get("action") for s in workflow))
    check("今日报告步骤与达标状态一致", any(s.get("key") == "report" and s.get("done") == (score >= 60) for s in workflow))

    metrics = data.get("metrics") or {}
    check("metrics 含五项统计字段",
          {"tasks_total", "tasks_done", "focus_minutes", "mood_recorded", "course_count", "plan_tasks_total", "plan_tasks_done"} <= set(metrics),
          str(sorted(metrics.keys())))

    # ---------- 落库与幂等 ----------
    rows = mysql_rows(
        f"SELECT user_id, stat_date, score, status FROM daily_achievements WHERE user_id={int(uid)} AND stat_date='{data['date']}'"
    )
    check("daily_achievements 已写入今日记录", len(rows) == 1, str(rows))
    if rows:
        check("落库 score/status 与接口一致", rows[0]["score"] == score and rows[0]["status"] == data.get("status"), str(rows[0]))
    r2 = req("GET", "/api/plan/achievement", st)
    rows2 = mysql_rows(
        f"SELECT COUNT(*) AS c FROM daily_achievements WHERE user_id={int(uid)} AND stat_date='{data['date']}'"
    )
    check("重复获取不产生重复记录（upsert）", r2.status_code == 200 and rows2[0]["c"] == 1, str(rows2))

    # ---------- 勋章联动 ----------
    r = req("GET", "/api/badges/me", st)
    check("GET /api/badges/me -> 200", r.status_code == 200, f"status={r.status_code}")
    wall = jbody(r) if r.status_code == 200 else {}
    all_badges = {b.get("code") for b in (wall.get("earned") or []) + (wall.get("locked") or [])}
    check("勋章目录包含今日达标 / 日日达标",
          {"daily_achiever", "daily_achiever7"} <= all_badges, str(sorted(all_badges))[:200])

    failed = [x for x in results if not x[1]]
    print(f"\n合计 {len(results)} 项，通过 {len(results) - len(failed)} 项，失败 {len(failed)} 项")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
