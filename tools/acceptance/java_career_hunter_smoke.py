"""阶段新增验收：BossHunter 式智能投递（/api/career/hunter/*）。

用法：python tools/acceptance/java_career_hunter_smoke.py
前提：Java 8081 运行、MySQL 可用。

覆盖范围：
- 登录拦截 / 配置与安全边界（预设、硬性下限、提示规则、每日额度）
- 岗位采集（仅已审核资讯、按关键词/城市过滤、幂等更新、两阶段评分、问候语）
- 手动添加岗位（校验 / 去重 / 平台 / 链接协议）
- 投递清单预览（节奏参数、时间窗口校验、非法参数拒绝、窗口外提示、已投递岗位不重复）
- 人工确认（未 confirmed 拒绝、创建任务、单用户并发限制）
- 调度引擎（按设定间隔逐条投递、生成 job_applications、更新岗位池、完成后状态）
- 运行中调节速度（合法参数生效、非法参数拒绝）
- 暂停 / 继续 / 终止（未投递岗位退回岗位池）
- 风控熔断暂停（backoff_level 递增、日志记录）
- 时间窗口外自动顺延（不发送）
- 每日上限保护（今日已投超出上限时拒绝新建）
- 越权隔离（他人任务/岗位不可见不可操作）与未登录拦截
- 岗位删除
"""
from __future__ import annotations

import json
import sys
import time
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(ROOT / "backend"))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import httpx  # noqa: E402

from java_p5b_smoke import JAVA, check, login, mysql, results  # noqa: E402

SMOKE_USER = "hunter_smoke"
SMOKE_PWD = "123456"
OTHER_USER = ("2024001", "123456")
LINK_JAVA = "https://www.zhipin.com/job_detail/smoke-hunter-java-1.html"
LINK_FE = "https://www.zhipin.com/job_detail/smoke-hunter-fe-2.html"
LINK_BJ = "https://www.zhipin.com/job_detail/smoke-hunter-bj-3.html"
LINK_DESIGN = "https://www.zhipin.com/job_detail/smoke-hunter-design-4.html"
LINK_PENDING = "https://www.zhipin.com/job_detail/smoke-hunter-pending-5.html"
SMOKE_LINKS_SQL = (
    f"'{LINK_JAVA}','{LINK_FE}','{LINK_BJ}','{LINK_DESIGN}','{LINK_PENDING}'"
)


def req(method: str, path: str, token: str | None = None, **kw):
    headers = kw.pop("headers", {})
    headers.setdefault("X-Requested-With", "XMLHttpRequest")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    with httpx.Client(trust_env=False, timeout=40) as c:
        return c.request(method, f"{JAVA}{path}", headers=headers, **kw)


def jbody(resp):
    try:
        return resp.json()
    except Exception:
        return {"_text": resp.text[:300]}


def detail_of(resp) -> str:
    body = jbody(resp)
    return str(body.get("detail") or body.get("message") or body)[:200]


def cleanup_smoke() -> None:
    mysql(
        "DELETE l FROM career_delivery_logs l JOIN users u ON u.id = l.user_id WHERE u.username = 'hunter_smoke';"
        "DELETE i FROM career_delivery_items i JOIN users u ON u.id = i.user_id WHERE u.username = 'hunter_smoke';"
        "DELETE t FROM career_delivery_tasks t JOIN users u ON u.id = t.user_id WHERE u.username = 'hunter_smoke';"
        "DELETE p FROM career_job_pool p JOIN users u ON u.id = p.user_id WHERE u.username = 'hunter_smoke';"
        "DELETE a FROM job_applications a JOIN users u ON u.id = a.user_id WHERE u.username = 'hunter_smoke';"
        f"DELETE FROM external_feed_items WHERE link IN ({SMOKE_LINKS_SQL});"
        "DELETE FROM users WHERE username = 'hunter_smoke';"
    )


def setup_smoke_user() -> int | None:
    mysql(
        "INSERT INTO users (username, password_hash, name, role, college, skills_json, education, is_active, password_changed, school_id) "
        "SELECT 'hunter_smoke', password_hash, 'SMOKE-投递测试', 'STUDENT', '人工智能学院', "
        "'{\"skills\":[{\"name\":\"Java\"},{\"name\":\"Spring Boot\"},{\"name\":\"Vue\"}]}', '本科', 1, 1, school_id "
        "FROM users WHERE username = '2024001' LIMIT 1;"
    )
    raw = mysql("SELECT id FROM users WHERE username = 'hunter_smoke' LIMIT 1").strip()
    return int(raw) if raw.isdigit() else None


def setup_feed_items() -> None:
    mysql(
        "INSERT INTO external_feed_items (source_type, feed_key, title, summary, link, source_name, is_highlight, review_status, published_at, created_at, updated_at) VALUES "
        f"('gig', 'smoke_hunter', 'SMOKE-Java 后端开发工程师（成都）', '岗位职责：负责 Java 后端服务开发，熟悉 Spring Boot、MySQL；工作地点：成都，薪资 8-12K。', '{LINK_JAVA}', 'BOSS直聘', 0, 'approved', '2026-12-26 09:00:00', NOW(), NOW()),"
        f"('gig', 'smoke_hunter', 'SMOKE-前端开发工程师（成都）', '岗位职责：负责 Vue3 + TypeScript 前端开发，配合 Java 后端接口联调；工作地点：成都，薪资 7-11K。', '{LINK_FE}', 'BOSS直聘', 0, 'approved', '2026-12-26 09:05:00', NOW(), NOW()),"
        f"('gig', 'smoke_hunter', 'SMOKE-数据分析实习生（北京）', '使用 Python 与 SQL 完成数据分析报表；工作地点：北京，薪资 200元/天。', '{LINK_BJ}', 'BOSS直聘', 0, 'approved', '2026-12-26 09:10:00', NOW(), NOW()),"
        f"('gig', 'smoke_hunter', 'SMOKE-平面设计师（上海）', '负责品牌海报与视觉设计；工作地点：上海，薪资 6-9K。', '{LINK_DESIGN}', 'BOSS直聘', 0, 'approved', '2026-12-26 09:15:00', NOW(), NOW()),"
        f"('gig', 'smoke_hunter', 'SMOKE-Java 待审核岗位（成都）', 'Java 后端，工作地点：成都。', '{LINK_PENDING}', 'BOSS直聘', 0, 'pending', '2026-12-26 09:20:00', NOW(), NOW());"
    )


def task_detail(token: str, task_id: int):
    r = req("GET", f"/api/career/hunter/tasks/{task_id}", token)
    return jbody(r) if r.status_code == 200 else {}


def wait_task_status(token: str, task_id: int, statuses: set[str], timeout: float = 25.0) -> dict:
    deadline = time.time() + timeout
    last: dict = {}
    while time.time() < deadline:
        last = task_detail(token, task_id)
        if last.get("status") in statuses:
            return last
        time.sleep(0.5)
    return last


def wait_delivered(token: str, task_id: int, minimum: int, timeout: float = 12.0) -> dict:
    deadline = time.time() + timeout
    last: dict = {}
    while time.time() < deadline:
        last = task_detail(token, task_id)
        if int(last.get("delivered_count") or 0) >= minimum:
            return last
        time.sleep(0.4)
    return last


def parse_dt(s: str | None) -> datetime | None:
    if not s:
        return None
    try:
        return datetime.fromisoformat(s.replace("Z", ""))
    except Exception:
        return None


def cleanup_all():
    """清理测试用户与数据（静默执行）。"""
    try:
        cleanup_smoke()
    except Exception:
        pass


def main() -> int:
    cleanup_smoke()
    feed_id_ok = False
    try:
        uid = setup_smoke_user()
        check("创建冒烟学生账号 hunter_smoke", bool(uid), f"uid={uid}")
        if not uid:
            return 1
        setup_feed_items()
        feed_id_ok = True

        # ---------- 未登录拦截 ----------
        for path in ("/api/career/hunter/config", "/api/career/hunter/pool", "/api/career/hunter/tasks/current"):
            r = req("GET", path)
            check(f"未登录访问 {path} -> 401", r.status_code == 401, f"status={r.status_code}")

        st, user = login(JAVA, SMOKE_USER, SMOKE_PWD)
        check("冒烟学生登录成功", bool(st), str((user or {}).get("username")))
        if not st:
            return 1

        # ---------- 配置与安全边界 ----------
        r = req("GET", "/api/career/hunter/config", st)
        cfg = jbody(r) if r.status_code == 200 else {}
        presets = {p.get("preset"): p for p in cfg.get("presets", [])}
        bounds = cfg.get("bounds", {})
        check("GET /api/career/hunter/config -> 200", r.status_code == 200 and bool(cfg), f"status={r.status_code}")
        check("配置包含三档速度预设（保守/均衡/较快）", set(presets) == {"conservative", "balanced", "fast"}, str(list(presets)))
        check("硬性安全下限：间隔≥3s、轮间≥30s、日上限≤100、目标≤50",
              bounds.get("min_interval_sec") == 3 and bounds.get("min_round_gap_sec") == 30
              and bounds.get("max_daily_limit") == 100 and bounds.get("max_target_count") == 50, str(bounds))
        check("安全规则提示 >= 5 条且含人工确认/风控熔断",
              len(cfg.get("safety_rules", [])) >= 5 and any("人工确认" in x for x in cfg.get("safety_rules", []))
              and any("风控" in x or "验证码" in x for x in cfg.get("safety_rules", [])))
        check("配置返回今日额度（初始 0/100）",
              cfg.get("quota", {}).get("daily_cap") == 100 and cfg.get("quota", {}).get("delivered_today") == 0
              and cfg.get("quota", {}).get("remaining") == 100, str(cfg.get("quota")))

        r = req("GET", "/api/career/hunter/pool", st)
        pool0 = jbody(r)
        check("初始岗位池为空、当前任务为 null",
              r.status_code == 200 and pool0.get("total") == 0
              and req("GET", "/api/career/hunter/tasks/current", st).json().get("task") is None)

        # ---------- 岗位采集：仅已审核 + 关键词/城市过滤 + 幂等 ----------
        r = req("POST", "/api/career/hunter/pool/collect", st, json={"keyword": "Java", "city": "成都", "limit": 20})
        col = jbody(r) if r.status_code == 200 else {}
        col_items = col.get("items", [])
        check("采集 Java+成都：新增 2 个岗位（已审核资讯）",
              r.status_code == 200 and col.get("added") == 2 and col.get("total") == 2, f"status={r.status_code} body={str(col)[:160]}")
        check("待审核资讯不被采集", all(LINK_PENDING not in (i.get("job_url") or "") for i in col_items))
        check("非目标城市（北京/上海）不被采集", all(i.get("city") == "成都" for i in col_items), str([i.get("city") for i in col_items]))
        check("采集岗位两阶段评分：预筛=100 且匹配分>=60",
              all(i.get("prefilter_score") == 100 and int(i.get("match_score") or 0) >= 60 for i in col_items),
              str([(i.get("prefilter_score"), i.get("match_score")) for i in col_items]))
        check("采集岗位匹配理由与招呼语已生成",
              all(i.get("score_reason") and i.get("greeting") and "SMOKE-投递测试" in i.get("greeting", "") for i in col_items),
              str([i.get("score_reason") for i in col_items])[:160])
        check("采集岗位按域名匹配到 BOSS直聘平台",
              all(i.get("platform_name") == "BOSS直聘" for i in col_items), str([i.get("platform_name") for i in col_items]))
        check("采集结果带回学生技能标签（Java/Spring Boot/Vue）",
              {"Java", "Spring Boot", "Vue"} <= set(col.get("skills") or []), str(col.get("skills")))

        r = req("POST", "/api/career/hunter/pool/collect", st, json={"keyword": "Java", "city": "成都", "limit": 20})
        col2 = jbody(r)
        check("重复采集幂等：added=0、updated=2", r.status_code == 200 and col2.get("added") == 0 and col2.get("updated") == 2,
              f"added={col2.get('added')} updated={col2.get('updated')}")

        r = req("POST", "/api/career/hunter/pool/collect", st, json={"keyword": "Java", "city": "北京", "limit": 20})
        col3 = jbody(r)
        check("城市不匹配时不采集（Java+北京 -> 0）", r.status_code == 200 and col3.get("added") == 0, f"added={col3.get('added')}")

        r = req("POST", "/api/career/hunter/pool/collect", st, json={"keyword": "设计师", "limit": 20})
        col4 = jbody(r)
        check("无城市限制按关键词采集到设计岗位", r.status_code == 200 and col4.get("added") == 1, f"added={col4.get('added')}")

        r = req("GET", "/api/career/hunter/pool?status=pending", st)
        pl = jbody(r)
        check("岗位池列表：pending=3 且 summary 正确",
              r.status_code == 200 and pl.get("total") == 3 and pl.get("summary", {}).get("pending") == 3,
              f"total={pl.get('total')} summary={pl.get('summary')}")
        r = req("GET", "/api/career/hunter/pool?status=bad", st)
        check("岗位池非法状态 -> 422", r.status_code == 422, f"status={r.status_code}")

        # ---------- 手动添加岗位 ----------
        r = req("POST", "/api/career/hunter/pool", st, json={
            "job_title": "SMOKE-手工 Java 开发", "company": "SMOKE科技", "city": "成都", "salary": "10-15K",
            "job_url": "https://example.com/jobs/smoke-hunter-1",
            "jd_text": "Java Spring Boot MySQL 后端开发，负责接口设计与性能优化", "keyword": "Java",
        })
        manual = jbody(r) if r.status_code == 200 else {}
        manual_id = manual.get("id")
        check("手动添加岗位成功并自动评分/生成招呼语",
              r.status_code == 200 and bool(manual_id) and manual.get("status") == "pending"
              and manual.get("source") == "manual" and int(manual.get("match_score") or 0) > 0
              and bool(manual.get("greeting")) and manual.get("platform_name") == "BOSS直聘", str(manual)[:180])
        check("手动岗位招呼语包含企业名与岗位名",
              "SMOKE科技" in (manual.get("greeting") or "") and "SMOKE-手工 Java 开发" in (manual.get("greeting") or ""),
              str(manual.get("greeting"))[:80])

        r = req("POST", "/api/career/hunter/pool", st, json={"job_title": "SMOKE-手工 Java 开发", "company": "SMOKE科技", "city": "成都"})
        check("重复手动岗位 -> 409", r.status_code == 409, f"status={r.status_code}")
        r = req("POST", "/api/career/hunter/pool", st, json={"job_title": "  "})
        check("手动岗位名称为空 -> 422", r.status_code == 422, f"status={r.status_code}")
        r = req("POST", "/api/career/hunter/pool", st, json={"job_title": "SMOKE-非法链接", "job_url": "javascript:alert(1)"})
        check("手动岗位非法链接协议 -> 422", r.status_code == 422, f"status={r.status_code}")
        r = req("POST", "/api/career/hunter/pool", st, json={"job_title": "SMOKE-平台不存在", "platform_id": 999999})
        check("手动岗位平台不存在 -> 422", r.status_code == 422, f"status={r.status_code}")

        # ---------- 投递清单预览与安全参数校验 ----------
        base_preview = {"keyword": "Java", "city": "成都", "target_count": 3, "speed_preset": "balanced"}
        r = req("POST", "/api/career/hunter/plan/preview", st, json=base_preview)
        pv = jbody(r) if r.status_code == 200 else {}
        check("预览 Java+成都 -> 3 个岗位", r.status_code == 200 and pv.get("total") == 3 and pv.get("eligible_count") == 3,
              f"status={r.status_code} total={pv.get('total')} eligible={pv.get('eligible_count')} detail={detail_of(r)}")
        check("预览节奏为均衡：20-45s / 每 4 条 / 轮间 90s / 日上限 40",
              pv.get("pace", {}).get("preset") == "balanced" and pv.get("pace", {}).get("interval_min_sec") == 20
              and pv.get("pace", {}).get("interval_max_sec") == 45 and pv.get("pace", {}).get("round_size") == 4
              and pv.get("pace", {}).get("round_gap_sec") == 90 and pv.get("pace", {}).get("daily_limit") == 40,
              str(pv.get("pace")))
        check("预览返回预计耗时、招呼语预览与安全规则",
              int(pv.get("estimated_seconds") or 0) > 0 and bool(pv.get("greeting_preview"))
              and len(pv.get("safety_rules") or []) >= 3, str(pv.get("greeting_preview"))[:60])
        check("预览岗位均带招呼语且属于匹配关键词",
              all(j.get("greeting") for j in pv.get("jobs", []))
              and all(("java" in (j.get("job_title", "") + (j.get("jd_text") or "")).lower()) for j in pv.get("jobs", [])))

        r = req("POST", "/api/career/hunter/plan/preview", st, json={**base_preview, "target_count": 10})
        pv2 = jbody(r)
        check("目标数超过可投数量时仅返回可投岗位（3 个）", r.status_code == 200 and pv2.get("total") == 3, f"total={pv2.get('total')}")

        r = req("POST", "/api/career/hunter/plan/preview", st, json={**base_preview, "speed_preset": "fast"})
        pv3 = jbody(r)
        check("预览切换较快节奏：8-18s / 每 5 条 / 轮间 45s / 日上限 60",
              r.status_code == 200 and pv3.get("pace", {}).get("interval_min_sec") == 8
              and pv3.get("pace", {}).get("interval_max_sec") == 18 and pv3.get("pace", {}).get("round_size") == 5
              and pv3.get("pace", {}).get("round_gap_sec") == 45 and pv3.get("pace", {}).get("daily_limit") == 60,
              str(pv3.get("pace")))

        def preview_custom(**over):
            body = {
                "keyword": "Java", "city": "成都", "target_count": 1, "speed_preset": "custom",
                "interval_min_sec": 5, "interval_max_sec": 10, "round_size": 3, "round_gap_sec": 60, "daily_limit": 10,
            }
            body.update(over)
            return req("POST", "/api/career/hunter/plan/preview", st, json=body)

        r = preview_custom(interval_min_sec=1)
        check("安全下限：最短间隔 1s -> 422 且提示安全下限", r.status_code == 422 and "安全下限" in detail_of(r), f"{r.status_code} {detail_of(r)}")
        r = preview_custom(interval_min_sec=20, interval_max_sec=10)
        check("最长间隔小于最短间隔 -> 422", r.status_code == 422, f"{r.status_code} {detail_of(r)}")
        r = preview_custom(round_gap_sec=10)
        check("轮间休息低于 30s -> 422", r.status_code == 422 and "30" in detail_of(r), f"{r.status_code} {detail_of(r)}")
        r = preview_custom(daily_limit=101)
        check("每日上限超过 100 -> 422", r.status_code == 422, f"{r.status_code} {detail_of(r)}")
        r = preview_custom(round_size=11)
        check("每轮条数超过 10 -> 422", r.status_code == 422, f"{r.status_code} {detail_of(r)}")
        r = preview_custom(target_count=0)
        check("目标数量为 0 -> 422", r.status_code == 422, f"{r.status_code} {detail_of(r)}")
        r = preview_custom(target_count=60)
        check("目标数量超过 50 -> 422", r.status_code == 422, f"{r.status_code} {detail_of(r)}")
        r = preview_custom(target_count=5, daily_limit=3)
        check("目标数量超过每日上限 -> 422", r.status_code == 422 and "每日上限" in detail_of(r), f"{r.status_code} {detail_of(r)}")
        r = preview_custom(speed_preset="turbo")
        check("未知速度方案 -> 422", r.status_code == 422, f"{r.status_code} {detail_of(r)}")
        r = preview_custom(time_start="22:00", time_end="08:00")
        check("时间窗口起止颠倒 -> 422", r.status_code == 422, f"{r.status_code} {detail_of(r)}")
        r = preview_custom(time_start="8:00")
        check("时间窗口格式非法 -> 422", r.status_code == 422, f"{r.status_code} {detail_of(r)}")
        r = preview_custom(time_start="00:00", time_end="00:01")
        pv_win = jbody(r)
        check("时间窗口外预览提示 outside_window", r.status_code == 200 and pv_win.get("outside_window") is True
              and bool(pv_win.get("next_window_start")), f"{r.status_code} {pv_win.get('outside_window')}")

        # ---------- 创建任务：必须先人工确认 ----------
        r = req("POST", "/api/career/hunter/tasks", st, json={**base_preview, "confirmed": False})
        check("未人工确认（confirmed=false）创建任务 -> 422", r.status_code == 422 and "人工确认" in detail_of(r),
              f"{r.status_code} {detail_of(r)}")

        task1_body = {
            "confirmed": True, "resume_filename": "SMOKE简历_Java.docx", "keyword": "Java", "city": "成都",
            "target_count": 3, "speed_preset": "custom", "interval_min_sec": 3, "interval_max_sec": 3,
            "round_size": 5, "round_gap_sec": 30, "daily_limit": 10, "time_start": "00:00", "time_end": "23:59",
            "browse_before_send": False, "random_rest_pct": 0,
            "greeting_template": "您好，我是{name}，应聘{company}的「{job_title}」，熟悉{skills}，期待沟通！",
        }
        r = req("POST", "/api/career/hunter/tasks", st, json=task1_body)
        task1 = jbody(r) if r.status_code == 200 else {}
        task1_id = task1.get("id")
        # 调度引擎 1 秒轮询，3 秒间隔下创建响应返回前首条可能已开始执行，故只校验任务结构与明细状态合法
        valid_item_states = {"pending", "delivered", "failed", "skipped"}
        check("人工确认后创建任务成功（状态 running / 3 条任务明细）",
              r.status_code == 200 and bool(task1_id) and task1.get("status") in ("running", "completed")
              and task1.get("total_count") == 3 and len(task1.get("items", [])) == 3
              and all(i.get("status") in valid_item_states for i in task1.get("items", [])),
              f"status={r.status_code} body={str(task1)[:160]} detail={detail_of(r)}")
        check("任务保存安全节奏与简历信息",
              task1.get("speed_preset") == "custom" and task1.get("interval_min_sec") == 3 and task1.get("interval_max_sec") == 3
              and task1.get("round_size") == 5 and task1.get("round_gap_sec") == 30 and task1.get("daily_limit") == 10
              and task1.get("resume_filename") == "SMOKE简历_Java.docx" and task1.get("browse_before_send") is False,
              str({k: task1.get(k) for k in ("speed_preset", "interval_min_sec", "round_size", "round_gap_sec", "daily_limit")}))
        check("创建日志含「人工确认通过」",
              any("人工确认通过" in l.get("message", "") for l in task1.get("logs", [])),
              str([l.get("message") for l in task1.get("logs", [])])[:120])

        r = req("POST", "/api/career/hunter/tasks", st, json={**task1_body})
        check("已有进行中任务时重复创建 -> 409", r.status_code == 409, f"{r.status_code} {detail_of(r)}")

        # 等待引擎按 3 秒间隔跑完 3 条
        done1 = wait_task_status(st, task1_id, {"completed"}, timeout=25)
        check("调度引擎自动完成 3 条投递（status=completed）",
              done1.get("status") == "completed" and done1.get("delivered_count") == 3 and done1.get("failed_count") == 0
              and bool(done1.get("finished_at")), f"status={done1.get('status')} delivered={done1.get('delivered_count')} failed={done1.get('failed_count')}")
        items1 = done1.get("items", [])
        check("任务明细全部 delivered 并生成 application_id",
              len(items1) == 3 and all(i.get("status") == "delivered" and i.get("application_id") for i in items1),
              str([(i.get("status"), i.get("application_id")) for i in items1]))
        times = [parse_dt(i.get("executed_at")) for i in items1]
        check("执行时间按 3 秒间隔逐条推进（安全节奏生效）",
              all(t is not None for t in times) and len(times) == 3
              and (times[1] - times[0]).total_seconds() >= 2.5 and (times[2] - times[1]).total_seconds() >= 2.5,
              str([i.get("executed_at") for i in items1]))
        check("自定义招呼语模板已渲染（含岗位名与技能）",
              all("您好，我是SMOKE-投递测试，应聘" in (i.get("greeting") or "") and "「" in (i.get("greeting") or "")
                  for i in items1), str(items1[0].get("greeting"))[:80] if items1 else "")
        check("完成日志与逐条投递日志齐全",
              any("投递任务完成" in l.get("message", "") for l in done1.get("logs", []))
              and len([l for l in done1.get("logs", []) if l.get("level") == "ok" and "已投递" in l.get("message", "")]) >= 3,
              f"logs={len(done1.get('logs', []))}")

        r = req("GET", "/api/career/applications", st)
        apps = jbody(r) if r.status_code == 200 else []
        hunter_apps = [a for a in apps if a.get("source") == "hunter"]
        check("投递记录已写入我的投递（source=hunter, status=applied, 关联简历）",
              len(hunter_apps) == 3 and all(a.get("status") == "applied" and a.get("resume_filename") == "SMOKE简历_Java.docx" for a in hunter_apps),
              f"n={len(hunter_apps)}")
        check("投递记录备注含匹配分与招呼语，平台快照为 BOSS直聘",
              all("智能投递" in (a.get("note") or "") and "招呼语" in (a.get("note") or "") and a.get("platform_name") == "BOSS直聘" for a in hunter_apps),
              str(hunter_apps[0].get("note"))[:80] if hunter_apps else "")
        r = req("GET", "/api/career/applications/stats", st)
        sstats = jbody(r)
        check("投递统计计入智能投递（已投递 >= 3）", r.status_code == 200 and int(sstats.get("submitted", 0)) >= 3 and int(sstats.get("total", 0)) >= 3,
              str({k: sstats.get(k) for k in ("total", "submitted")}))

        r = req("GET", "/api/career/hunter/pool?status=delivered", st)
        delivered_pool = jbody(r)
        check("岗位池同步为 delivered（3 个，带 delivered_at）",
              r.status_code == 200 and delivered_pool.get("total") == 3
              and all(i.get("delivered_at") for i in delivered_pool.get("items", [])), f"total={delivered_pool.get('total')}")

        r = req("GET", "/api/career/hunter/tasks/current", st)
        cur = jbody(r)
        check("GET /tasks/current 返回 {task: 最新任务}",
              r.status_code == 200 and isinstance(cur.get("task"), dict) and cur.get("task", {}).get("id") == task1_id)

        # 已投递岗位不再进入新清单（去重）
        r = req("POST", "/api/career/hunter/plan/preview", st, json={"keyword": "Java", "city": "成都", "target_count": 5})
        pv_done = jbody(r)
        check("已投递岗位不重复进入投递清单", r.status_code == 200 and pv_done.get("total") == 0, f"total={pv_done.get('total')}")

        # ---------- 第二个任务：调节速度 / 暂停 / 继续 / 终止 ----------
        for idx, title in enumerate(["Vue 前端", "React 前端", "小程序前端"], start=1):
            r = req("POST", "/api/career/hunter/pool", st, json={
                "job_title": f"SMOKE-手工{title}开发", "company": f"SMOKE前端{idx}公司", "city": "成都",
                "salary": "8-13K", "jd_text": f"{title} 开发，熟悉 Vue3 / TypeScript / Java 接口联调", "keyword": "前端",
            })
            check(f"添加前端候选岗位 {idx} 成功", r.status_code == 200, f"{r.status_code} {detail_of(r)}")

        task2_body = {
            "confirmed": True, "resume_filename": "SMOKE简历_前端.docx", "keyword": "前端", "city": "成都",
            "target_count": 3, "speed_preset": "custom", "interval_min_sec": 3, "interval_max_sec": 3,
            "round_size": 5, "round_gap_sec": 30, "daily_limit": 10, "time_start": "00:00", "time_end": "23:59",
            "browse_before_send": False, "random_rest_pct": 0,
        }
        r = req("POST", "/api/career/hunter/tasks", st, json=task2_body)
        task2 = jbody(r) if r.status_code == 200 else {}
        task2_id = task2.get("id")
        check("创建第二个任务（前端 3 条）成功", r.status_code == 200 and bool(task2_id) and task2.get("total_count") == 3,
              f"{r.status_code} {detail_of(r)}")

        r = req("PATCH", f"/api/career/hunter/tasks/{task2_id}/pace", st, json={"speed_preset": "balanced"})
        p2 = jbody(r)
        check("运行中调节速度为「均衡」生效（20-45s / 4 条 / 90s / 40 条）",
              r.status_code == 200 and p2.get("speed_preset") == "balanced" and p2.get("interval_min_sec") == 20
              and p2.get("interval_max_sec") == 45 and p2.get("round_size") == 4 and p2.get("round_gap_sec") == 90
              and p2.get("daily_limit") == 40, f"{r.status_code} {str(p2)[:120]}")
        check("调节速度日志已记录", any("投递速度已调整" in l.get("message", "") for l in p2.get("logs", [])))
        r = req("PATCH", f"/api/career/hunter/tasks/{task2_id}/pace", st, json={"speed_preset": "custom", "interval_min_sec": 1, "interval_max_sec": 5, "round_size": 2, "round_gap_sec": 60, "daily_limit": 10})
        check("运行中调节为非法速度（1s）-> 422", r.status_code == 422, f"{r.status_code} {detail_of(r)}")

        r = req("POST", f"/api/career/hunter/tasks/{task2_id}/pause", st, json={"reason": "SMOKE 手动暂停"})
        paused = jbody(r)
        check("暂停任务成功且记录原因", r.status_code == 200 and paused.get("status") == "paused"
              and "SMOKE 手动暂停" in (paused.get("last_error") or ""), f"{r.status_code} {paused.get('status')}")
        time.sleep(0.5)
        g1 = task_detail(st, task2_id).get("delivered_count")
        time.sleep(2.2)
        g2 = task_detail(st, task2_id).get("delivered_count")
        check("暂停期间不继续投递", g1 == g2, f"delivered {g1} -> {g2}")
        r = req("POST", f"/api/career/hunter/tasks/{task2_id}/pause", st, json={})
        check("已暂停任务再次暂停 -> 409", r.status_code == 409, f"{r.status_code}")

        r = req("POST", f"/api/career/hunter/tasks/{task2_id}/resume", st)
        resumed = jbody(r)
        check("继续投递成功（status=running）", r.status_code == 200 and resumed.get("status") == "running", f"{r.status_code} {detail_of(r)}")

        r = req("POST", f"/api/career/hunter/tasks/{task2_id}/stop", st)
        stopped = jbody(r)
        skipped = [i for i in stopped.get("items", []) if i.get("status") == "skipped"]
        delivered2 = int(stopped.get("delivered_count") or 0)
        check("终止任务成功：未投递岗位标记 skipped",
              r.status_code == 200 and stopped.get("status") == "stopped" and bool(stopped.get("finished_at"))
              and len(skipped) == 3 - delivered2 and delivered2 + len(skipped) == 3,
              f"{r.status_code} delivered={delivered2} skipped={len(skipped)} status={stopped.get('status')}")
        r = req("GET", "/api/career/hunter/pool", st)
        pl_after_stop = jbody(r)
        check("终止后 queued 清空，未投递岗位退回岗位池",
              all(i.get("status") != "queued" for i in pl_after_stop.get("items", []))
              and pl_after_stop.get("summary", {}).get("queued", 0) == 0
              and pl_after_stop.get("summary", {}).get("pending", 0) >= len(skipped),
              f"summary={pl_after_stop.get('summary')}")
        r = req("POST", f"/api/career/hunter/tasks/{task2_id}/resume", st)
        check("已终止任务不可继续 -> 409", r.status_code == 409, f"{r.status_code}")

        # ---------- 第三个任务：风控熔断暂停 ----------
        pending_ids = [i["id"] for i in pl_after_stop.get("items", []) if i.get("status") == "pending"]
        check("岗位池存在可复用的待投递岗位", len(pending_ids) >= 1, f"pending={len(pending_ids)}")
        r = req("POST", "/api/career/hunter/tasks", st, json={
            "confirmed": True, "job_ids": pending_ids[:1], "target_count": 1, "speed_preset": "conservative",
            "time_start": "00:00", "time_end": "23:59", "browse_before_send": True, "random_rest_pct": 5,
        })
        task3 = jbody(r) if r.status_code == 200 else {}
        task3_id = task3.get("id")
        check("按 job_ids 创建单条任务成功", r.status_code == 200 and bool(task3_id) and task3.get("total_count") == 1,
              f"{r.status_code} {detail_of(r)} body={str(task3)[:120]}")
        r = req("POST", f"/api/career/hunter/tasks/{task3_id}/report-risk", st, json={"reason": "SMOKE 模拟平台验证码"})
        risk = jbody(r)
        check("风控熔断：任务暂停、退避级别 +1、错误原因与日志记录",
              r.status_code == 200 and risk.get("status") == "paused" and int(risk.get("backoff_level") or 0) >= 1
              and "SMOKE 模拟平台验证码" in (risk.get("last_error") or "")
              and any("风控熔断暂停" in l.get("message", "") for l in risk.get("logs", [])),
              f"{r.status_code} {str(risk)[:160]}")
        req("POST", f"/api/career/hunter/tasks/{task3_id}/stop", st)

        # ---------- 时间窗口外自动顺延（不发送） ----------
        r = req("POST", "/api/career/hunter/tasks", st, json={
            "confirmed": True, "job_ids": pending_ids, "target_count": 1, "speed_preset": "conservative",
            "time_start": "00:00", "time_end": "00:01", "daily_limit": 20,
        })
        task4 = jbody(r) if r.status_code == 200 else {}
        task4_id = task4.get("id")
        check("时间窗口外创建任务成功并顺延（next_run_in_sec > 60）",
              r.status_code == 200 and bool(task4_id) and int(task4.get("next_run_in_sec") or 0) > 60,
              f"{r.status_code} next_run_in_sec={task4.get('next_run_in_sec')} detail={detail_of(r)}")
        time.sleep(2.2)
        t4 = task_detail(st, task4_id)
        check("窗口外不发送投递（delivered_count=0，日志提示顺延）",
              int(t4.get("delivered_count") or 0) == 0
              and any("不在投递时间窗口" in l.get("message", "") for l in t4.get("logs", [])),
              f"delivered={t4.get('delivered_count')} logs={[l.get('message') for l in t4.get('logs', [])][-2:]}")
        req("POST", f"/api/career/hunter/tasks/{task4_id}/stop", st)

        # ---------- 每日上限保护 ----------
        r = req("GET", "/api/career/hunter/config", st)
        quota_now = jbody(r).get("quota", {})
        check("今日已投递计数 >= 3 且剩余额度同步扣减",
              int(quota_now.get("delivered_today") or 0) >= 3 and int(quota_now.get("remaining") or 0) == 100 - int(quota_now.get("delivered_today") or 0),
              str(quota_now))
        r = req("POST", "/api/career/hunter/tasks", st, json={
            "confirmed": True, "keyword": "前端", "city": "成都", "target_count": 1, "speed_preset": "custom",
            "interval_min_sec": 5, "interval_max_sec": 10, "round_size": 2, "round_gap_sec": 60, "daily_limit": 2,
        })
        check("今日已投超过任务每日上限 -> 422 今日投递上限", r.status_code == 422 and "今日投递上限" in detail_of(r),
              f"{r.status_code} {detail_of(r)}")

        # ---------- 删除岗位 ----------
        r = req("POST", "/api/career/hunter/pool", st, json={"job_title": "SMOKE-待删除岗位", "city": "成都"})
        del_item = jbody(r)
        r = req("DELETE", f"/api/career/hunter/pool/{del_item.get('id')}", st)
        check("删除待投递岗位成功", r.status_code == 200 and (jbody(r) or {}).get("ok") is True, f"{r.status_code}")
        r = req("GET", "/api/career/hunter/pool", st)
        check("删除后岗位池不再包含该岗位",
              all(i.get("id") != del_item.get("id") for i in jbody(r).get("items", [])))

        # ---------- 越权隔离 ----------
        ot, _ = login(JAVA, *OTHER_USER)
        check("其他学生登录成功", bool(ot))
        r = req("GET", f"/api/career/hunter/tasks/{task1_id}", ot)
        check("他人访问我的任务 -> 403", r.status_code == 403, f"{r.status_code}")
        r = req("POST", f"/api/career/hunter/tasks/{task1_id}/pause", ot, json={})
        check("他人暂停我的任务 -> 403", r.status_code == 403, f"{r.status_code}")
        r = req("PATCH", f"/api/career/hunter/tasks/{task1_id}/pace", ot, json={"speed_preset": "fast"})
        check("他人调整我的任务速度 -> 403", r.status_code == 403, f"{r.status_code}")
        r = req("DELETE", f"/api/career/hunter/pool/{manual_id}", ot)
        check("他人删除我的岗位 -> 404", r.status_code == 404, f"{r.status_code}")
        r = req("GET", "/api/career/hunter/pool", ot)
        other_pool = jbody(r)
        check("岗位池按用户隔离（他人列表不含我的岗位）",
              r.status_code == 200 and all(i.get("id") != manual_id for i in other_pool.get("items", [])))
        r = req("POST", "/api/career/hunter/tasks", ot, json={**base_preview, "confirmed": True, "job_ids": pending_ids[:1]})
        check("他人无法用我的 job_ids 创建任务 -> 422", r.status_code == 422, f"{r.status_code} {detail_of(r)}")
    finally:
        cleanup_all()

    passed = sum(1 for _, ok, _ in results if ok)
    failed = len(results) - passed
    print(f"\n==== BossHunter 智能投递验收：{passed}/{len(results)} 通过，{failed} 失败 ====")
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
