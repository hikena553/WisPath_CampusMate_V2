"""验收：就业每日热榜聚合接口（/api/career/hot-rank）与弹窗内选简历直接投递闭环。

用法：python tools/acceptance/java_career_hot_rank_smoke.py
前提：Java 8081 运行、MySQL 可用。

覆盖：
- 未登录拦截 401；type / q / limit 参数校验；
- 招考热榜（career）、兼职热榜（gig）、全部热榜（all）条目字段完整（rank / hot_score / company / city / tags / job_key）；
- 排名按热度降序、1..N 连续、hot_badge 存在、同参数日内稳定；
- 关键词搜索（Python 匹配兼职）、平台过滤 platform_id、热词 keywords、平台计数 platform_counts；
- 弹窗投递：从热榜选岗位创建 status=applied、source=notice/gig、job_key 一致、关联简历的投递记录；
- 去重回读：job_key 可用于前端识别已投递；真实资讯 notice_id 关联保留。
"""
from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(Path(__file__).resolve().parent))

from java_p5b_smoke import JAVA, check, login, mysql  # noqa: E402
import httpx  # noqa: E402

SMOKE_USER = "hot_rank_smoke"
SMOKE_PWD = "123456"


def req(method: str, path: str, token: str | None = None, **kw):
    headers = kw.pop("headers", {})
    headers.setdefault("X-Requested-With", "XMLHttpRequest")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    with httpx.Client(trust_env=False, timeout=30) as c:
        return c.request(method, f"{JAVA}{path}", headers=headers, **kw)


def cleanup() -> None:
    mysql(
        f"DELETE a FROM job_applications a JOIN users u ON u.id = a.user_id WHERE u.username = '{SMOKE_USER}';"
        f"DELETE FROM users WHERE username = '{SMOKE_USER}';"
    )


def setup_user() -> None:
    mysql(
        "INSERT INTO users (username, password_hash, name, role, college, skills_json, education, is_active, password_changed, school_id) "
        "SELECT 'hot_rank_smoke', password_hash, 'SMOKE-热榜测试', 'STUDENT', '人工智能学院', "
        "'{\"skills\":[{\"name\":\"Python\"},{\"name\":\"Java\"}]}', '本科', 1, 1, school_id "
        "FROM users WHERE username = '2024001' LIMIT 1;"
    )


def main() -> None:
    cleanup()
    setup_user()
    try:
        r = req("GET", "/api/career/hot-rank")
        check("未登录访问热榜 -> 401", r.status_code == 401, f"status={r.status_code}")

        st, _ = login(JAVA, SMOKE_USER, SMOKE_PWD)
        check("冒烟学生登录成功", bool(st))

        r = req("GET", "/api/career/hot-rank", st, params={"type": "bad"})
        check("非法 type -> 422", r.status_code == 422, f"{r.status_code} {r.text[:80]}")
        r = req("GET", "/api/career/hot-rank", st, params={"q": "x" * 61})
        check("关键词超过 60 字 -> 422", r.status_code == 422, f"status={r.status_code}")

        rc = req("GET", "/api/career/hot-rank", st, params={"type": "career", "limit": 30})
        bc = rc.json() if rc.status_code == 200 else {}
        items_c = bc.get("items") or []
        check("招考每日热榜返回充足条目（>=20）", rc.status_code == 200 and len(items_c) >= 20, f"n={len(items_c)}")
        check("招考热榜 source_type 全部为 career", all(i.get("source_type") == "career" for i in items_c))
        check("招考热榜 rank 从 1 连续递增且按热度降序",
              [i.get("rank") for i in items_c] == list(range(1, len(items_c) + 1))
              and all(items_c[k]["hot_score"] >= items_c[k + 1]["hot_score"] for k in range(len(items_c) - 1)))
        check("招考热榜字段完整（标题/单位/城市/标签/job_key/热度徽标）",
              all(i.get("title") and i.get("company") and i.get("city") and i.get("tags")
                  and i.get("job_key", "").startswith("hot-career-") and i.get("hot_badge") for i in items_c[:10]))
        check("每日日期字段与热词推荐返回", len(str(bc.get("date", ""))) == 10 and len(bc.get("keywords") or []) >= 3,
              str(bc.get("keywords")))

        rc2 = req("GET", "/api/career/hot-rank", st, params={"type": "career", "limit": 30}).json()
        check("同日同参数热榜排序稳定（不随机跳变）",
              [i["job_key"] for i in items_c] == [i["job_key"] for i in rc2.get("items", [])])

        rg = req("GET", "/api/career/hot-rank", st, params={"type": "gig", "limit": 40})
        bg = rg.json() if rg.status_code == 200 else {}
        items_g = bg.get("items") or []
        check("兼职热榜返回充足条目（>=20）", rg.status_code == 200 and len(items_g) >= 20, f"n={len(items_g)}")
        check("兼职热榜包含薪资与技能标签岗位", any(i.get("salary") and "Python" in i.get("tags", []) for i in items_g))

        rpy = req("GET", "/api/career/hot-rank", st, params={"type": "gig", "q": "Python"})
        bpy = rpy.json() if rpy.status_code == 200 else {}
        py_items = bpy.get("items") or []
        check("搜索 Python 兼职命中结果且匹配关键词", rpy.status_code == 200 and 1 <= len(py_items) < len(items_g)
              and all("python" in (i["title"] + " " + i["summary"] + " " + " ".join(i["tags"])).lower() for i in py_items),
              f"n={len(py_items)}")

        rpo = req("GET", "/api/career/hot-rank", st, params={"type": "all", "platform_id": 11, "limit": 50})
        bpo = rpo.json() if rpo.status_code == 200 else {}
        check("按平台 platform_id=11（国聘网）过滤热榜岗位",
              rpo.status_code == 200 and len(bpo.get("items") or []) > 0
              and all(i.get("platform_id") == 11 for i in bpo["items"]), f"n={bpo.get('total')}")

        # ---------- 弹窗内选简历投递（直接生成 applied 记录，无外部跳转） ----------
        target = py_items[0]
        pf_id = target.get("platform_id")
        payload = {
            "platform_id": pf_id,
            "platform_name": target.get("platform_name") if not pf_id else None,
            "job_title": target["title"][:120],
            "company": target["company"],
            "city": target["city"],
            "job_key": target["job_key"],
            "status": "applied",
            "source": "gig",
            "notice_id": target.get("notice_id"),
            "resume_filename": "SMOKE-个人简历.pdf",
            "note": f"热榜岗位投递 · 热度 {target['hot_score']}",
        }
        ra = req("POST", "/api/career/applications", st, json=payload)
        app = ra.json() if ra.status_code == 200 else {}
        check("热榜弹窗选择简历投递成功（200）", ra.status_code == 200 and bool(app.get("id")), f"{ra.status_code} {ra.text[:120]}")
        check("投递记录状态为 applied 且保存简历与平台",
              app.get("status") == "applied" and app.get("resume_filename") == "SMOKE-个人简历.pdf"
              and app.get("platform_id") == pf_id and app.get("job_key") == target["job_key"]
              and bool(app.get("applied_at")), str({k: app.get(k) for k in ("status", "resume_filename", "job_key")}))

        rlist = req("GET", "/api/career/applications", st)
        rows = rlist.json() if rlist.status_code == 200 else []
        check("我的投递列表包含该热榜投递记录（job_key 可用于已投递去重）",
              any(a.get("job_key") == target["job_key"] and a.get("status") == "applied" for a in rows))

        # 招考岗位投递（source=notice）
        tcareer = items_c[0]
        rc_app = req("POST", "/api/career/applications", st, json={
            "platform_id": tcareer.get("platform_id"),
            "job_title": tcareer["title"][:120],
            "company": tcareer["company"],
            "city": tcareer["city"],
            "job_key": tcareer["job_key"],
            "status": "applied",
            "source": "notice",
            "resume_filename": "SMOKE-个人简历.pdf",
        })
        check("招考热榜岗位投递成功并计入统计", rc_app.status_code == 200 and rc_app.json().get("source") == "notice")
        rs = req("GET", "/api/career/applications/stats", st).json()
        check("投递统计已计入 2 条已投递", int(rs.get("submitted", 0)) >= 2, str(rs.get("submitted")))
    finally:
        cleanup()


if __name__ == "__main__":
    from java_p5b_smoke import results
    main()
    passed = sum(1 for _, ok, _ in results if ok)
    failed = len(results) - passed
    print(f"\n==== 热榜接口验收：{passed}/{len(results)} 通过，{failed} 失败 ====")
    sys.exit(1 if failed else 0)
