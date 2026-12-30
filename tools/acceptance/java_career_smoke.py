"""阶段一验收：求职中心（简历投递闭环）。

用法：python tools/acceptance/java_career_smoke.py
前提：Java 8081（及按需 Python 8000）运行，MySQL / Redis 可用。

覆盖范围：
- 分流：/api/career 与 /api/admin/career 归属 java；
- 学生端：就业平台列表、招考/兼职公告、投递记录 CRUD、统计；
- 管理端：平台 CRUD / 启停 / 内置保护 / 统计看板，学生越权 403；
- 公告数据：直接写入 approved / pending 条目，验证仅展示已审核条目；
- Python 智能体工具：query_job_platforms / recommend_job_notices /
  query_my_applications / create_job_application / update_job_application_status；
- 智能体内置定义：专业发展 Agent 已补齐 5 个就业工具。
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
ADMIN = ("admin", "admin123")
SMOKE_LINK_CAREER = "https://smoke.example.com/career/notice-1"
SMOKE_LINK_GIG = "https://smoke.example.com/gig/notice-1"
SMOKE_LINK_PENDING = "https://smoke.example.com/career/pending-1"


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


def cleanup_smoke() -> None:
    mysql(
        "DELETE FROM job_applications WHERE job_title LIKE 'SMOKE-%';"
        f"DELETE FROM external_feed_items WHERE link IN ('{SMOKE_LINK_CAREER}','{SMOKE_LINK_GIG}','{SMOKE_LINK_PENDING}');"
        "DELETE FROM job_platforms WHERE code LIKE 'smoke_%';"
    )


def main() -> int:
    cleanup_smoke()

    # ---------- 分流表 ----------
    routes = json.loads((ROOT / "contract" / "strangler-routes.json").read_text(encoding="utf-8"))
    route_list = routes.get("routes", routes)
    by_prefix = {r["prefix"]: r for r in route_list}
    check("分流表 /api/career -> java", by_prefix.get("/api/career", {}).get("backend") == "java")
    check("分流表 /api/admin/career -> java", by_prefix.get("/api/admin/career", {}).get("backend") == "java")

    # ---------- 登录 ----------
    st, st_user = login(JAVA, *STUDENT)
    ad, ad_user = login(JAVA, *ADMIN)
    check("学生登录成功", bool(st), str((st_user or {}).get("username")))
    check("管理员登录成功", bool(ad), str((ad_user or {}).get("username")))
    if not st or not ad:
        return 1

    # ---------- 学生端：未登录拦截 ----------
    r = req("GET", "/api/career/platforms")
    check("未登录访问 /api/career/platforms -> 401", r.status_code == 401, f"status={r.status_code}")

    # ---------- 学生端：就业平台 ----------
    r = req("GET", "/api/career/platforms", st)
    platforms = jbody(r) if r.status_code == 200 else []
    check("GET /api/career/platforms -> 200 列表", r.status_code == 200 and isinstance(platforms, list), f"status={r.status_code}")
    names = {p.get("name") for p in platforms}
    check("平台包含 BOSS/国聘/前程无忧/国家就业服务平台",
          {"BOSS直聘", "国聘网", "前程无忧", "国家大学生就业服务平台"} <= names, f"count={len(platforms)}")
    check("平台字段完整（entry_url/domain/enabled）",
          bool(platforms) and all(p.get("entry_url") and p.get("enabled") for p in platforms))
    r114 = req("GET", "/api/career/platforms?category=soe", st)
    check("平台按分类筛选（soe 全为央国企）",
          r114.status_code == 200 and all(p.get("category") == "soe" for p in (jbody(r114) or [])),
          f"n={len(jbody(r114) or [])}")
    r115 = req("GET", "/api/career/platforms?category=bad", st)
    check("平台非法分类 -> 422", r115.status_code == 422, f"status={r115.status_code}")

    # ---------- 公告数据准备（直接写库，验证审核状态过滤） ----------
    mysql(
        "INSERT INTO external_feed_items (source_type, feed_key, title, summary, link, source_name, is_highlight, review_status, published_at, created_at, updated_at) VALUES "
        f"('career', 'smoke_plan', 'SMOKE-2027 国家电网校园招聘公告', '面向 2027 届毕业生招聘电气/计算机类岗位', '{SMOKE_LINK_CAREER}', '国聘网', 1, 'approved', '2026-12-20 08:00:00', NOW(), NOW()),"
        f"('gig', 'smoke_plan', 'SMOKE-前端外包小时工单', 'Vue3 页面开发，按单结算', '{SMOKE_LINK_GIG}', '码市', 0, 'approved', '2026-12-21 08:00:00', NOW(), NOW()),"
        f"('career', 'smoke_plan', 'SMOKE-待审核公告不应可见', 'pending 状态', '{SMOKE_LINK_PENDING}', '国聘网', 1, 'pending', '2026-12-22 08:00:00', NOW(), NOW());"
    )

    r = req("GET", "/api/career/notices?notice_type=all&limit=50", st)
    notices = jbody(r) if r.status_code == 200 else []
    links = {n.get("link") for n in notices}
    check("GET /api/career/notices?notice_type=all -> 200", r.status_code == 200 and isinstance(notices, list))
    check("公告仅返回已审核 career/gig 条目",
          SMOKE_LINK_CAREER in links and SMOKE_LINK_GIG in links, f"links_smoke={links & {SMOKE_LINK_CAREER, SMOKE_LINK_GIG}}")
    check("待审核公告不出现在学生端", SMOKE_LINK_PENDING not in links)
    r = req("GET", "/api/career/notices?notice_type=career&limit=50", st)
    only_career = jbody(r) or []
    check("notice_type=career 仅返回招考公告",
          r.status_code == 200 and all(n.get("source_type") == "career" for n in only_career) and SMOKE_LINK_CAREER in {n.get("link") for n in only_career})
    r = req("GET", "/api/career/notices?notice_type=gig&limit=50", st)
    only_gig = jbody(r) or []
    check("notice_type=gig 仅返回兼职信息",
          r.status_code == 200 and all(n.get("source_type") == "gig" for n in only_gig) and SMOKE_LINK_GIG in {n.get("link") for n in only_gig})
    r = req("GET", "/api/career/notices?notice_type=all&q=国家电网&limit=50", st)
    q_rows = jbody(r) or []
    check("公告关键词搜索命中并过滤",
          r.status_code == 200 and any(SMOKE_LINK_CAREER == n.get("link") for n in q_rows)
          and all("国家电网" in (n.get("title", "") + (n.get("summary") or "")) for n in q_rows), f"n={len(q_rows)}")
    r = req("GET", "/api/career/notices?notice_type=bad", st)
    check("公告非法类型 -> 422", r.status_code == 422, f"status={r.status_code}")

    # ---------- 学生端：投递记录 CRUD ----------
    boss = next((p for p in platforms if p.get("code") == "boss"), platforms[0] if platforms else None)
    check("取得内置 BOSS 平台", bool(boss))
    r = req("POST", "/api/career/applications", st, json={
        "platform_id": boss["id"], "job_title": "SMOKE-Java 后端开发工程师", "company": "测试企业",
        "city": "成都", "status": "todo", "resume_filename": "测试简历_v1.docx", "note": "内推码 ABC",
    })
    app = jbody(r)
    check("POST /api/career/applications -> 创建成功", r.status_code in (200, 201) and bool(app.get("id")), f"status={r.status_code}")
    check("创建返回平台名称快照与默认状态",
          app.get("platform_name") == boss["name"] and app.get("status") == "todo" and app.get("applied_at") is None, str(app)[:160])
    app_id = app.get("id")

    r = req("POST", "/api/career/applications", st, json={"platform_id": boss["id"], "job_title": "  "})
    check("岗位名称为空 -> 422", r.status_code == 422, f"status={r.status_code}")
    r = req("POST", "/api/career/applications", st, json={"platform_id": 999999, "job_title": "SMOKE-无效平台"})
    check("不存在的平台 -> 404", r.status_code == 404, f"status={r.status_code}")
    r = req("POST", "/api/career/applications", st, json={"platform_id": boss["id"], "job_title": "SMOKE-非法状态", "status": "unknown"})
    check("非法投递状态 -> 422", r.status_code == 422, f"status={r.status_code}")

    r = req("GET", "/api/career/applications", st)
    my_apps = jbody(r) if r.status_code == 200 else []
    check("GET /api/career/applications 包含新建记录", r.status_code == 200 and any(a.get("id") == app_id for a in my_apps))

    r = req("PATCH", f"/api/career/applications/{app_id}", st, json={"status": "applied", "note": "已投递，等回复"})
    updated = jbody(r)
    check("PATCH 更新为已投递并回填 applied_at",
          r.status_code == 200 and updated.get("status") == "applied" and bool(updated.get("applied_at")), str(updated)[:160])
    r = req("PATCH", f"/api/career/applications/{app_id}", st, json={"status": "bad-status"})
    check("PATCH 非法状态 -> 422", r.status_code == 422, f"status={r.status_code}")

    # 越权：管理员无权改学生记录（走学生接口也需本人）
    r = req("PATCH", f"/api/career/applications/{app_id}", ad, json={"status": "offer"})
    check("他人（管理员）更新该投递记录被拒绝", r.status_code in (403, 404), f"status={r.status_code}")

    r = req("GET", "/api/career/applications/stats", st)
    stats = jbody(r) if r.status_code == 200 else {}
    check("GET /api/career/applications/stats -> 200 且统计正确",
          r.status_code == 200 and stats.get("total", 0) >= 1 and stats.get("by_status", {}).get("applied", 0) >= 1
          and "by_platform" in stats and "reply_rate" in stats, str(stats)[:200])

    r = req("DELETE", f"/api/career/applications/{app_id}", st)
    check("DELETE 投递记录成功", r.status_code == 200 and (jbody(r) or {}).get("ok") is True, f"status={r.status_code}")
    r = req("GET", "/api/career/applications", st)
    check("删除后列表不再包含该记录", not any(a.get("id") == app_id for a in (jbody(r) or [])))

    # ---------- 管理端：权限与平台管控 ----------
    r = req("GET", "/api/admin/career/platforms", st)
    check("学生访问管理端平台接口 -> 403", r.status_code == 403, f"status={r.status_code}")
    r = req("GET", "/api/admin/career/platforms", ad)
    all_platforms = jbody(r) if r.status_code == 200 else []
    check("管理员获取平台列表（含内置平台）",
          r.status_code == 200 and len(all_platforms) >= 8 and any(p.get("is_builtin") for p in all_platforms),
          f"n={len(all_platforms)}")
    r = req("GET", "/api/admin/career/stats", ad)
    astats = jbody(r) if r.status_code == 200 else {}
    check("管理端看板字段齐全",
          r.status_code == 200 and {"platform_total", "platform_enabled", "total", "notice_total", "notice_pending", "by_status"} <= set(astats.keys()),
          str(astats)[:200])
    check("管理端待审核公告计数 >= 1", astats.get("notice_pending", 0) >= 1, f"pending={astats.get('notice_pending')}")

    r = req("POST", "/api/admin/career/platforms", ad, json={
        "code": "smoke_job", "name": "SMOKE-测试招聘平台", "category": "campus",
        "entry_url": "https://smoke.example.com/jobs", "search_url_template": "https://smoke.example.com/jobs?q={keyword}",
        "domains": "smoke.example.com", "sort_order": 5, "remark": "冒烟测试平台",
    })
    newp = jbody(r)
    check("新增自定义平台成功", r.status_code in (200, 201) and newp.get("code") == "smoke_job" and newp.get("is_builtin") is False, str(newp)[:160])
    new_id = newp.get("id")
    r = req("POST", "/api/admin/career/platforms", ad, json={
        "code": "smoke_job", "name": "重复平台", "category": "campus", "entry_url": "https://smoke.example.com/jobs",
    })
    check("重复平台标识 -> 409", r.status_code == 409, f"status={r.status_code}")
    r = req("POST", "/api/admin/career/platforms", ad, json={
        "code": "BAD CODE", "name": "x", "category": "campus", "entry_url": "https://x.com",
    })
    check("非法平台标识 -> 422", r.status_code == 422, f"status={r.status_code}")
    r = req("POST", "/api/admin/career/platforms", ad, json={
        "code": "smoke_badurl", "name": "x", "category": "campus", "entry_url": "javascript:alert(1)",
    })
    check("非法入口协议 -> 422", r.status_code == 422, f"status={r.status_code}")

    r = req("PATCH", f"/api/admin/career/platforms/{new_id}", ad, json={"enabled": False, "name": "SMOKE-测试招聘平台（停用）"})
    check("编辑平台（停用+改名）成功", r.status_code == 200 and (jbody(r) or {}).get("enabled") is False, f"status={r.status_code}")
    r = req("GET", "/api/career/platforms", st)
    check("停用平台不在学生端展示", all(p.get("id") != new_id for p in (jbody(r) or [])))

    r = req("DELETE", f"/api/admin/career/platforms/{new_id}", ad)
    check("删除自定义平台成功", r.status_code == 200 and (jbody(r) or {}).get("ok") is True, f"status={r.status_code}")
    r = req("DELETE", f"/api/admin/career/platforms/{boss['id']}", ad)
    check("内置平台禁止删除 -> 400", r.status_code == 400, f"status={r.status_code}")

    # ---------- Python 智能体工具 ----------
    from app.core.database import SessionLocal  # noqa: E402
    from app.models.user import User  # noqa: E402
    from app.services import agent_registry  # noqa: E402
    from app.services.tools.career import (  # noqa: E402
        _create_job_application, _query_job_platforms, _query_my_applications,
        _recommend_job_notices, _update_job_application_status,
    )

    db = SessionLocal()
    try:
        user = db.query(User).filter(User.username == STUDENT[0]).first()
        out = _query_job_platforms(db, {"category": "all"}, user)
        check("工具 query_job_platforms 返回启用平台",
              out.get("success") and out.get("total", 0) >= 8 and any(p["name"] == "BOSS直聘" for p in out["platforms"]))
        out = _recommend_job_notices(db, {"notice_type": "career", "keyword": "国家电网"}, user)
        check("工具 recommend_job_notices 命中已审核公告",
              out.get("success") and any(SMOKE_LINK_CAREER == n["link"] for n in out["notices"]))
        out = _create_job_application(db, {
            "platform_name": "BOSS直聘", "job_title": "SMOKE-前端开发工程师", "company": "工具测试公司", "city": "绵阳",
        }, user)
        check("工具 create_job_application 创建成功", out.get("success") and out.get("application", {}).get("status") == "todo", str(out)[:160])
        tid = out.get("application", {}).get("id")
        out = _query_my_applications(db, {}, user)
        check("工具 query_my_applications 可查到新记录",
              out.get("success") and any(a["id"] == tid for a in out["applications"]))
        out = _update_job_application_status(db, {"application_id": tid, "status": "applied"}, user)
        check("工具 update_job_application_status 更新为已投递",
              out.get("success") and out.get("application", {}).get("status") == "applied" and out["application"].get("applied_at"))
        out = _update_job_application_status(db, {"application_id": 999999, "status": "applied"}, user)
        check("工具更新不存在的记录被拒绝", out.get("success") is False)

        # 智能体工具白名单补齐
        agent_registry.ensure_defaults(db)
        career_agent = agent_registry.get_agent(db, "career")
        tools = json.loads(career_agent.tools_json or "[]") if career_agent else []
        need = {"query_job_platforms", "recommend_job_notices", "query_my_applications",
                "create_job_application", "update_job_application_status"}
        check("专业发展 Agent 已挂载 5 个就业工具", need <= set(tools), f"tools={tools}")
        kws = agent_registry.trigger_keywords(career_agent) if career_agent else []
        check("专业发展 Agent 触发词含 招考/兼职/投递", {"招考", "兼职", "投递"} <= set(kws), f"kw_count={len(kws)}")
    finally:
        db.close()

    cleanup_smoke()

    failed = [r for r in results if not r[1]]
    print(f"\n合计 {len(results)} 项，通过 {len(results) - len(failed)} 项，失败 {len(failed)} 项")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
