"""阶段五验收：智能体全面接管（工具补全 + ui_action 接管 UI + 主动介入闭环）。

用法：python tools/acceptance/java_stage5_smoke.py
前提：Java 8081、Python 8000 运行，MySQL / Redis 可用。

覆盖范围：
- 分流归属：/api/agent/chat 走 Python、/api/agent/proactive 走 Java、/api/agent-actions 不被 Java 接管；
- 工具补全：11 个新工具已进 TOOL_DEFINITIONS 且 dispatcher 已注册（逐个真实调用）；
  写工具（记情绪 / 导出简历 / 提交反馈）验证落库并在结束时清理；
- Agent 白名单：内置 career / growth / planner / resource 已同步新工具（管理端 /api/admin/agents 可查）；
- ui_action 白名单：非法 type / 外部 URL 被拒，合法动作带 id/label/payload；
- SSE 接管：/api/agent/chat 对明确“打开/帮我填…”指令输出 event: ui_action，普通问句不误触发；
- 主动介入：Java /api/agent/proactive 对连续负向情绪、待投递停滞给出新触发器 + rule_code/actionable/cta_label；
- 一键代办：POST /api/agent-actions/proactive/act 按 rule_code 执行（建今日补救任务 / 打开情绪回收站 /
  忽略），写 proactive_actions 回执（status / acted_at），校验 401/403/422。
"""
from __future__ import annotations

import asyncio
import json
import re
import sys
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(ROOT / "backend"))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import httpx  # noqa: E402
import pymysql  # noqa: E402

from java_p5b_smoke import JAVA, check, login, results  # noqa: E402

PY = "http://127.0.0.1:8000"
STUDENT = ("2024001", "123456")
ADMIN = ("admin", "admin123")

NEW_TOOLS = [
    "match_jobs", "generate_resume", "export_resume", "query_gig_jobs",
    "record_emotion", "query_emotion_habits", "query_materials", "submit_feedback",
    "ui_navigate", "ui_open_dialog", "ui_prefill_form",
]
EMO_TAG = "STAGE5-SMOKE-EMO"
APP_TITLE = "STAGE5测试岗位"
TOOL_EMO_NOTE = "STAGE5-SMOKE-TOOL-EMO"
TOOL_FEEDBACK_CONTACT = "stage5-smoke@example.local"


# ---------- 数据库小工具（PyMySQL，dry-run 用后即清） ----------
def _db_conf() -> dict:
    env = {}
    for line in (ROOT / "backend" / ".env").read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.strip().startswith("#"):
            k, v = line.split("=", 1)
            env[k.strip()] = v.strip().strip('"').strip("'")
    m = re.match(r"mysql\+pymysql://([^:]+):([^@]+)@([^:/]+):(\d+)/([^?]+)", env["DATABASE_URL"])
    user, pwd, host, port, db = m.groups()
    return {"host": host, "port": int(port), "user": user, "password": pwd, "database": db.split("?")[0]}


def sql_query(sql: str, params: tuple | None = None) -> list[dict]:
    conn = pymysql.connect(**_db_conf(), charset="utf8mb4", cursorclass=pymysql.cursors.DictCursor, autocommit=True)
    try:
        with conn.cursor() as cur:
            cur.execute(sql, params or ())
            return list(cur.fetchall())
    finally:
        conn.close()


def sql_exec(sql: str, params: tuple | None = None) -> int:
    conn = pymysql.connect(**_db_conf(), charset="utf8mb4", autocommit=True)
    try:
        with conn.cursor() as cur:
            n = cur.execute(sql, params or ())
        return n
    finally:
        conn.close()


# ---------- HTTP 小工具 ----------
def req(method: str, base: str, path: str, token: str | None = None, **kw):
    headers = kw.pop("headers", {})
    headers.setdefault("X-Requested-With", "XMLHttpRequest")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    with httpx.Client(trust_env=False, timeout=40) as c:
        return c.request(method, f"{base}{path}", headers=headers, **kw)


def jbody(resp) -> dict:
    try:
        return resp.json()
    except Exception:
        return {"_text": resp.text[:200]}


def sse_chat(token: str, message: str) -> tuple[int, list[tuple[str, object]]]:
    """POST /api/agent/chat 并解析 SSE 事件列表 [(event, parsed_data)]。"""
    headers = {
        "Authorization": f"Bearer {token}",
        "X-Requested-With": "XMLHttpRequest",
        "Content-Type": "application/json",
    }
    events: list[tuple[str, object]] = []
    with httpx.Client(trust_env=False, timeout=60) as c:
        with c.stream("POST", f"{PY}/api/agent/chat", headers=headers, json={
            "message": message, "history": [], "multi_agent": False,
        }) as resp:
            status = resp.status_code
            cur_event = "message"
            for line in resp.iter_lines():
                if line.startswith("event: "):
                    cur_event = line[7:].strip()
                elif line.startswith("data: "):
                    raw = line[6:].strip()
                    try:
                        parsed = json.loads(raw)
                    except Exception:
                        parsed = raw
                    events.append((cur_event, parsed))
    return status, events


def first_ui_action(events: list[tuple[str, object]]) -> dict | None:
    for ev, data in events:
        if ev == "ui_action" and isinstance(data, dict):
            return data
    return None


def main() -> int:
    # =====================================================================
    # A. 分流归属 + 工具定义 / 注册
    # =====================================================================
    routes = json.loads((ROOT / "contract" / "strangler-routes.json").read_text(encoding="utf-8"))
    route_list = routes.get("routes", routes)
    by_prefix = {r["prefix"]: r for r in route_list}
    check("分流表 /api/agent/chat -> python", by_prefix.get("/api/agent/chat", {}).get("backend") == "python")
    check("分流表 /api/agent/proactive -> java", by_prefix.get("/api/agent/proactive", {}).get("backend") == "java")
    java_agent_actions = [
        r for r in route_list
        if r.get("backend") == "java" and str(r.get("prefix", "")).startswith("/api/agent-actions")
    ]
    check("分流表 /api/agent-actions 未被 Java 接管（由 Python 承接）", not java_agent_actions, str(java_agent_actions)[:120])

    from app.services.tools.definitions import TOOL_DEFINITIONS
    from app.services.tools import execute_tool
    from app.services.tools.sanitize import _tool_call_counters
    from app.services import ui_actions

    names = [t["function"]["name"] for t in TOOL_DEFINITIONS]
    check("TOOL_DEFINITIONS 名称唯一", len(names) == len(set(names)), f"total={len(names)}")
    missing_def = [n for n in NEW_TOOLS if n not in names]
    check("11 个阶段五工具均已写入工具定义", not missing_def, str(missing_def))
    defs = {t["function"]["name"]: t["function"] for t in TOOL_DEFINITIONS}
    bad_schema = [
        n for n in NEW_TOOLS
        if n in defs and (not defs[n].get("description") or defs[n].get("parameters", {}).get("type") != "object")
    ]
    check("新工具均有中文描述与 object 参数 Schema", not bad_schema, str(bad_schema))

    # ui_action 白名单：非法 type / 非白名单路由被拒
    check("ui_action 白名单拒绝非法 type", ui_actions.normalize_ui_action({"type": "eval", "target": "/student/emotion"}) is None)
    check("ui_action 白名单拒绝外部 URL", ui_actions.normalize_ui_action({"type": "navigate", "target": "https://evil.example/x"}) is None)
    check("ui_action 白名单拒绝 javascript: 注入",
          ui_actions.normalize_ui_action({"type": "navigate", "target": "javascript:alert(1)"}) is None)
    ok_action = ui_actions.normalize_ui_action(
        {"type": "navigate", "target": "/student/growth?tab=applications", "payload": {"bad key!": "x", "tab2": "y"}})
    check("ui_action 合法路由规整为 path + payload",
          bool(ok_action) and ok_action["target"] == "/student/growth" and ok_action["payload"].get("tab") == "applications"
          and "bad key!" not in ok_action["payload"] and ok_action["id"].startswith("ui-"), str(ok_action))

    # =====================================================================
    # B. 登录（Java 统一签发 token，两侧共验）
    # =====================================================================
    st, st_user = login(JAVA, *STUDENT)
    check("学生登录成功", bool(st), str((st_user or {}).get("username")))
    if not st:
        failed = [x for x in results if not x[1]]
        print(f"\n合计 {len(results)} 项，通过 {len(results) - len(failed)} 项，失败 {len(failed)} 项")
        return 1
    uid = int((st_user or {}).get("id"))
    ad, _ = login(JAVA, *ADMIN)
    check("管理员登录成功", bool(ad))

    # =====================================================================
    # C. 工具真实调用（在进程内走 execute_tool，与智能体调用同一条链路）
    # =====================================================================
    from app.core.database import SessionLocal
    from app.models.user import User

    db = SessionLocal()
    try:
        stu = db.get(User, uid)
    finally:
        db.close()
    if stu is None:
        check("测试学生存在", False, f"uid={uid}")
        failed = [x for x in results if not x[1]]
        print(f"\n合计 {len(results)} 项，通过 {len(results) - len(failed)} 项，失败 {len(failed)} 项")
        return 1

    _tool_call_counters.clear()

    async def _tools():
        out: dict[str, dict] = {}
        cases = [
            ("query_emotion_habits", {"days": 7}),
            ("query_materials", {}),
            ("query_gig_jobs", {}),
            ("match_jobs", {"keyword": "Java"}),
            ("generate_resume", {"job_key": "backend", "industry": "internet"}),
            ("record_emotion", {"emotion": "sad", "note": TOOL_EMO_NOTE, "trigger_tag": "study"}),
            ("submit_feedback", {"type": "bug", "title": "阶段五冒烟反馈", "content": "阶段五冒烟测试：按钮点击无响应", "contact": TOOL_FEEDBACK_CONTACT}),
            ("export_resume", {"job_key": "backend", "industry": "internet", "fmt": "docx"}),
            ("ui_navigate", {"target": "/student/emotion", "reason": "冒烟测试"}),
            ("ui_navigate", {"target": "https://evil.example/x"}),
            ("ui_open_dialog", {"target": "resume-export"}),
            ("ui_prefill_form", {"target": "job-application", "payload": {"job_title": "Java 开发", "platform_name": "BOSS直聘"}}),
        ]
        for name, args in cases:
            try:
                out[f"{name}#{len(out)}"] = await execute_tool(name, args, stu)
            except Exception as exc:  # noqa: BLE001
                out[f"{name}#{len(out)}"] = {"error": f"exception: {exc}"}
        return out

    t = asyncio.run(_tools())
    tool_results = list(t.values())

    # 逐个断言（顺序与 cases 一致）
    habit, materials, gigs, match, resume_draft, rec_emo, fb, exp_resume, ui_nav, ui_nav_bad, ui_dlg, ui_prefill = tool_results

    check("query_emotion_habits 返回近 7 天节律", habit.get("success") is True and habit.get("days") == 7,
          str(list(habit.keys()))[:120])
    check("query_materials 查询成功（含列表与总量）",
          materials.get("success") is True and isinstance(materials.get("materials"), list) and "total" in materials)
    check("query_gig_jobs 查询成功（兼职条目列表）",
          gigs.get("success") is True and isinstance(gigs.get("gigs"), list) and "total" in gigs,
          str(list(gigs.keys()))[:120])
    check("match_jobs 返回四维匹配结果", match.get("success") is True and isinstance(match.get("matches"), list),
          f"total={match.get('total')}")
    check("generate_resume 输出简历草稿（不落盘）",
          resume_draft.get("success") is True and len(resume_draft.get("sections") or []) > 0,
          f"sections={len(resume_draft.get('sections') or [])}")

    rec = rec_emo.get("record") or {}
    check("record_emotion 写入情绪记录（带触发标签）",
          rec_emo.get("success") is True and isinstance(rec.get("id"), int) and rec.get("trigger_tag") == "study",
          f"id={rec.get('id')}")
    if rec.get("id"):
        row = sql_query("SELECT emotion, source, trigger_tag, note FROM emotion_records WHERE id=%s", (rec["id"],))
        check("record_emotion 落库字段正确（ai_dialog / study）",
              bool(row) and row[0]["emotion"] == "sad" and row[0]["source"] == "ai_dialog"
              and row[0]["trigger_tag"] == "study" and row[0]["note"] == TOOL_EMO_NOTE, str(row))
        sql_exec("DELETE FROM emotion_records WHERE id=%s", (rec["id"],))

    check("submit_feedback 提交反馈并返回编号",
          fb.get("success") is True and isinstance(fb.get("feedback_id"), int) and fb.get("type") == "问题反馈",
          f"id={fb.get('feedback_id')}")
    if fb.get("feedback_id"):
        row = sql_query("SELECT type, status, title FROM feedbacks WHERE id=%s", (fb["feedback_id"],))
        check("submit_feedback 落库（bug / pending）",
              bool(row) and str(row[0]["type"]).lower() == "bug" and str(row[0]["status"]).lower() == "pending",
              str(row))
        sql_exec("DELETE FROM feedbacks WHERE id=%s", (fb["feedback_id"],))

    check("export_resume 生成文件并登记「我的简历」",
          exp_resume.get("success") is True and isinstance(exp_resume.get("resume_id"), int)
          and str(exp_resume.get("url", "")).startswith("/api/files/documents/"),
          f"resume_id={exp_resume.get('resume_id')}")
    rid = exp_resume.get("resume_id")
    if rid:
        row = sql_query("SELECT filename, url FROM student_resumes WHERE id=%s", (rid,))
        check("export_resume 落库 student_resumes", bool(row), str(row))
        if row:
            stored = str(row[0]["url"]).rsplit("/", 1)[-1]
            f = ROOT / "backend" / "uploads" / "documents" / stored
            check("导出文件真实落盘（uploads/documents）", f.exists() and f.stat().st_size > 0, str(f))
            try:
                f.unlink(missing_ok=True)
            except BaseException:
                # 受环境删除拦截时不影响验收结果
                pass
        sql_exec("DELETE FROM student_resumes WHERE id=%s", (rid,))

    check("ui_navigate 合法目标返回 ui_action",
          ui_nav.get("success") is True and (ui_nav.get("ui_action") or {}).get("type") == "navigate"
          and (ui_nav.get("ui_action") or {}).get("target") == "/student/emotion", str(ui_nav.get("ui_action")))
    check("ui_navigate 非法目标被拒绝（不返回 ui_action）",
          ui_nav_bad.get("success") is False and not ui_nav_bad.get("ui_action"), str(ui_nav_bad.get("message"))[:80])
    check("ui_open_dialog 白名单弹窗", (ui_dlg.get("ui_action") or {}).get("type") == "open_dialog"
          and (ui_dlg.get("ui_action") or {}).get("target") == "resume-export")
    check("ui_prefill_form 预填 payload 保留",
          (ui_prefill.get("ui_action") or {}).get("type") == "prefill_form"
          and ((ui_prefill.get("ui_action") or {}).get("payload") or {}).get("job_title") == "Java 开发")

    # 工具层角色门控：管理员不能调用学生端新工具
    db = SessionLocal()
    try:
        admin_user = db.query(User).filter(User.username == ADMIN[0]).first()
    finally:
        db.close()
    _tool_call_counters.clear()
    gate = asyncio.run(execute_tool("record_emotion", {"emotion": "sad"}, admin_user)) if admin_user else {}
    check("角色门控：管理员调用学生端新工具被拒绝", gate.get("error") == "无权调用工具: record_emotion", str(gate)[:120])

    # =====================================================================
    # D. Agent 白名单同步（管理端接口读同一库）
    # =====================================================================
    if ad:
        r = req("GET", JAVA, "/api/admin/agents", ad)
        agents = jbody(r) if r.status_code == 200 else []
        if isinstance(agents, dict):
            agents = agents.get("items") or agents.get("agents") or []
        amap = {a.get("code"): a for a in agents if isinstance(a, dict)}
        career_tools = set(json.loads(amap.get("career", {}).get("tools_json") or "[]"))
        growth_tools = set(json.loads(amap.get("growth", {}).get("tools_json") or "[]"))
        check("管理端 /api/admin/agents -> 200 且 5 个内置 Agent 在线",
              r.status_code == 200 and {"master", "planner", "resource", "career", "growth"} <= set(amap), str(list(amap)))
        check("career Agent 已同步简历/匹配/兼职/接管工具",
              {"match_jobs", "generate_resume", "export_resume", "query_gig_jobs", "ui_navigate", "ui_open_dialog", "ui_prefill_form"} <= career_tools,
              str(sorted(career_tools))[:200])
        check("growth Agent 已同步情绪/材料/反馈/接管工具",
              {"record_emotion", "query_emotion_habits", "query_materials", "submit_feedback", "ui_navigate", "ui_open_dialog", "ui_prefill_form"} <= growth_tools,
              str(sorted(growth_tools))[:200])

    # =====================================================================
    # E. SSE ui_action 接管链路（/api/agent/chat，本地规则兜底，不依赖 LLM）
    # =====================================================================
    status, evs = sse_chat(st, "帮我打开情绪树洞")
    act = first_ui_action(evs)
    check("SSE 打开情绪树洞 -> 200 且下发 ui_action",
          status == 200 and bool(act) and act.get("type") == "navigate" and act.get("target") == "/student/emotion",
          str(act)[:160])
    check("ui_action 带 label 与学生可读回复",
          bool(act) and bool(act.get("label")) and any(ev == "content" and isinstance(d, str) and d for ev, d in evs))

    status2, evs2 = sse_chat(st, "打开简历导出向导")
    act2 = first_ui_action(evs2)
    check("SSE 打开简历导出向导 -> open_dialog:resume-export",
          status2 == 200 and bool(act2) and act2.get("type") == "open_dialog" and act2.get("target") == "resume-export",
          str(act2)[:160])

    status3, evs3 = sse_chat(st, "帮我填一条投递：Java 后端开发 @ BOSS直聘")
    act3 = first_ui_action(evs3)
    check("SSE 帮我填投递 -> prefill_form:job-application",
          status3 == 200 and bool(act3) and act3.get("type") == "prefill_form" and act3.get("target") == "job-application",
          str(act3)[:200])
    payload3 = (act3 or {}).get("payload") or {}
    check("投递预填解析出岗位与平台",
          payload3.get("job_title") == "Java 后端开发" and payload3.get("platform_name") == "BOSS直聘", str(payload3))

    status4, evs4 = sse_chat(st, "帮我打开学习计划")
    act4 = first_ui_action(evs4)
    check("SSE 打开学习计划 -> navigate:/student/plan",
          status4 == 200 and bool(act4) and act4.get("target") == "/student/plan", str(act4)[:160])

    status5, evs5 = sse_chat(st, "我的投递有哪些")
    check("普通问句不误触发 ui_action（不被本地规则截胡）",
          status5 == 200 and first_ui_action(evs5) is None,
          str([e for e, _ in evs5])[:120])

    # =====================================================================
    # F. Java 主动提醒：新信号 + 新触发器 + 代办元数据
    # =====================================================================
    emo_ids: list[int] = []
    try:
        for days_ago, emotion in ((1, "sad"), (2, "fearful")):
            sql_exec(
                "INSERT INTO emotion_records (user_id, emotion, confidence, source, created_at, note, trigger_tag) "
                "VALUES (%s, %s, %s, %s, DATE_SUB(NOW(), INTERVAL %s DAY), %s, %s)",
                (uid, emotion, 0.92, "smoke", days_ago, EMO_TAG, "study"),
            )
        emo_ids = [r["id"] for r in sql_query("SELECT id FROM emotion_records WHERE note=%s AND user_id=%s", (EMO_TAG, uid))]
        check("造数：近 3 天 2 天负向情绪", len(emo_ids) == 2, str(emo_ids))

        # 待投递停滞：6 天前创建且状态 todo
        sql_exec("DELETE FROM job_applications WHERE user_id=%s AND job_title=%s", (uid, APP_TITLE))
        sql_exec(
            "INSERT INTO job_applications (user_id, platform_name, job_title, company, city, status, source, note, created_at, updated_at) "
            "VALUES (%s, %s, %s, %s, %s, 'todo', 'manual', %s, DATE_SUB(NOW(), INTERVAL 6 DAY), NOW())",
            (uid, "BOSS直聘", APP_TITLE, "冒烟测试公司", "杭州", "STAGE5-SMOKE"),
        )
        app_ids = [r["id"] for r in sql_query(
            "SELECT id FROM job_applications WHERE user_id=%s AND job_title=%s", (uid, APP_TITLE))]
        check("造数：停在待投递 6 天的岗位", len(app_ids) == 1, str(app_ids))

        r = req("GET", JAVA, "/api/agent/proactive", st)
        check("Java GET /api/agent/proactive -> 200", r.status_code == 200, f"status={r.status_code}")
        body = jbody(r) if r.status_code == 200 else {}
        actions = body.get("actions") or []
        by_trigger = {a.get("trigger"): a for a in actions if isinstance(a, dict)}

        emo_act = by_trigger.get("emotion_negative")
        emo_days = 0
        if emo_act:
            m_days = re.search(r"近 \d+ 天里有 (\d+) 天", str(emo_act.get("content", "")))
            emo_days = int(m_days.group(1)) if m_days else 0
        check("Java 触发器：情绪连续负向（emotion_negative）",
              emo_days >= 2 and "记录了" in str((emo_act or {}).get("content", "")), str(emo_act)[:160])
        check("emotion_negative 带一键代办元数据",
              bool(emo_act) and emo_act.get("rule_code") == "emotion_negative"
              and emo_act.get("actionable") is True and bool(emo_act.get("cta_label")),
              str({k: emo_act.get(k) for k in ("rule_code", "actionable", "cta_label")}) if emo_act else "")

        app_act = by_trigger.get("application_stalled")
        check("Java 触发器：投递停在待投递（application_stalled）",
              bool(app_act) and APP_TITLE in str(app_act.get("content", "")), str(app_act)[:160])
        check("application_stalled 带一键代办元数据",
              bool(app_act) and app_act.get("rule_code") == "application_stalled"
              and app_act.get("actionable") is True and app_act.get("cta_label") == "查看投递",
              str({k: app_act.get(k) for k in ("rule_code", "actionable", "cta_label")}) if app_act else "")

        student_actions = [a for a in actions if isinstance(a, dict) and a.get("target_role") == "student"]
        check("学生端提醒均带 rule_code / actionable / cta_label 字段",
              bool(student_actions) and all(
                  isinstance(a.get("rule_code"), str) and a["rule_code"]
                  and isinstance(a.get("actionable"), bool) and isinstance(a.get("cta_label"), str)
                  for a in student_actions),
              f"count={len(student_actions)}")
    finally:
        if emo_ids:
            sql_exec("DELETE FROM emotion_records WHERE note=%s AND user_id=%s", (EMO_TAG, uid))
        sql_exec("DELETE FROM job_applications WHERE user_id=%s AND job_title=%s", (uid, APP_TITLE))

    # =====================================================================
    # G. 一键代办闭环 POST /api/agent-actions/proactive/act（Python）
    # =====================================================================
    # G1 情绪类 → 打开情绪回收站 + 回执
    r = req("POST", PY, "/api/agent-actions/proactive/act", st, json={
        "rule_code": "emotion_negative", "title": "最近心情有点沉",
        "content": "近 3 天里有 2 天记录了难过的情绪。要不要写下来放下它？", "decision": "act",
    })
    body = jbody(r)
    check("POST 代办 emotion_negative -> 200 success", r.status_code == 200 and body.get("success") is True,
          f"status={r.status_code} body={str(body)[:120]}")
    check("情绪代办返回 open_dialog:emotion-shredder",
          (body.get("ui_action") or {}).get("type") == "open_dialog"
          and (body.get("ui_action") or {}).get("target") == "emotion-shredder", str(body.get("ui_action"))[:160])
    receipt1 = body.get("receipt_id")
    check("情绪代办返回回执编号与 acted 状态", isinstance(receipt1, int) and body.get("status") == "acted", str(receipt1))
    if isinstance(receipt1, int):
        rows = sql_query("SELECT rule_code, status, acted_at FROM proactive_actions WHERE id=%s", (receipt1,))
        check("回执写入 proactive_actions（acted + acted_at）",
              bool(rows) and rows[0]["rule_code"] == "emotion_negative"
              and str(rows[0]["status"]).lower() == "acted" and rows[0]["acted_at"] is not None, str(rows))
        sql_exec("DELETE FROM proactive_actions WHERE id=%s", (receipt1,))

    # G2 忽略类 → dismissed + 无 ui_action
    dismiss_title = "STAGE5-SMOKE 投递停在待投递"
    r = req("POST", PY, "/api/agent-actions/proactive/act", st, json={
        "rule_code": "application_stalled", "title": dismiss_title, "content": "冒烟忽略", "decision": "dismiss",
    })
    body = jbody(r)
    check("POST 代办 decision=dismiss -> dismissed 且无 ui_action",
          r.status_code == 200 and body.get("status") == "dismissed" and body.get("ui_action") is None,
          f"status={r.status_code} body={str(body)[:120]}")
    if isinstance(body.get("receipt_id"), int):
        rows = sql_query("SELECT status FROM proactive_actions WHERE id=%s", (body["receipt_id"],))
        check("忽略回执落库（dismissed）", bool(rows) and str(rows[0]["status"]).lower() == "dismissed", str(rows))
        sql_exec("DELETE FROM proactive_actions WHERE id=%s", (body["receipt_id"],))

    # G3 计划停滞 → 今日补救任务真实落库
    before_id = (sql_query("SELECT COALESCE(MAX(id), 0) AS m FROM plan_tasks")[0] or {}).get("m", 0)
    r = req("POST", PY, "/api/agent-actions/proactive/act", st, json={
        "rule_code": "plan_stall", "title": "学习计划停下来了",
        "content": "进行中的计划已经 6 天没有打卡，今天先安排一件 15 分钟的小事重新启动吧。", "decision": "act",
    })
    body = jbody(r)
    check("POST 代办 plan_stall -> 200 且 navigate:/student/plan",
          r.status_code == 200 and body.get("status") == "acted"
          and (body.get("ui_action") or {}).get("target") == "/student/plan", str(body)[:200])
    new_tasks = sql_query(
        "SELECT id, title, due_date, status FROM plan_tasks WHERE id > %s AND title LIKE %s ORDER BY id DESC",
        (before_id, "%今天先完成一件小事%"),
    )
    check("plan_stall 代办在今日计划里创建补救任务",
          bool(new_tasks) and str(new_tasks[0]["due_date"]) == date.today().isoformat()
          and str(new_tasks[0]["status"]).upper() == "TODO",
          str(new_tasks[:1]))
    for task in new_tasks:
        sql_exec("DELETE FROM plan_tasks WHERE id=%s", (task["id"],))
    if isinstance(body.get("receipt_id"), int):
        sql_exec("DELETE FROM proactive_actions WHERE id=%s", (body["receipt_id"],))

    # G4 校验与权限
    r = req("POST", PY, "/api/agent-actions/proactive/act", st, json={"rule_code": "emotion_negative", "decision": "act"})
    check("缺少 title -> 422", r.status_code == 422, f"status={r.status_code}")
    r = req("POST", PY, "/api/agent-actions/proactive/act", json={"rule_code": "emotion_negative", "title": "x"})
    check("未登录调用代办 -> 401", r.status_code == 401, f"status={r.status_code}")
    if ad:
        r = req("POST", PY, "/api/agent-actions/proactive/act", ad, json={"rule_code": "emotion_negative", "title": "x"})
        check("管理员调用学生代办 -> 403", r.status_code == 403, f"status={r.status_code}")

    failed = [x for x in results if not x[1]]
    print(f"\n合计 {len(results)} 项，通过 {len(results) - len(failed)} 项，失败 {len(failed)} 项")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
