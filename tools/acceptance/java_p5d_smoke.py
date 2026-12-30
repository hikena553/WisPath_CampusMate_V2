"""P5-D 验收：外部资讯（/api/feeds 7 + /api/admin/feeds 7，共 13 个 Java 端点）对拍与冒烟。

用法：python tools/acceptance/java_p5d_smoke.py
前提：Python 8000 与 Java 8081 同时运行、连同一个库。

口径：
- 只读接口两侧精确对拍（同一份库数据）；
- 写操作只在 Java 侧执行，随后两侧读取同一张表对拍；
- 抓取管道（POST /api/feeds/refresh、POST /api/admin/feeds/refresh）仍留在 Python 侧，不在对拍范围。
"""
from __future__ import annotations

import pathlib
import sys
import time
from urllib.parse import quote

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import java_p5b_smoke as base  # noqa: E402  复用对拍/登录/DB 助手

check = base.check
parity = base.parity
parity_status = base.parity_status
status_only = base.status_only
req = base.req
mysql = base.mysql

SOURCE_KEYS = {"id", "name", "kind", "source_type", "url", "query", "base_url", "filter_kw",
               "date_only", "per_page", "is_builtin", "enabled", "sort_order",
               "feed_key", "school_id", "school_name"}
ADMIN_SOURCE_KEYS = SOURCE_KEYS | {"item_count", "last_ingested_at"}
ITEM_KEYS = {"id", "source_type", "feed_key", "title", "summary", "link", "author",
             "source_name", "is_highlight", "meta", "published_at"}
ADMIN_ITEM_KEYS = ITEM_KEYS | {"review_status", "review_note", "created_at"}


def main() -> int:
    for host in (base.JAVA, base.PY):
        for _ in range(40):
            try:
                if req("GET", host, "/api/health").status_code == 200:
                    break
            except Exception:
                pass
            time.sleep(1)

    admin, admin_user = base.login(base.JAVA, "admin", "admin123")
    stu, stu_user = base.login(base.JAVA, "2024001", "123456")
    check("logins", bool(admin and stu))
    if not (admin and stu):
        return 1

    stamp = int(time.time())

    # ==================== 1. 资讯流只读对拍 ====================
    parity("GET", "/api/feeds", admin)
    parity("GET", "/api/feeds?limit=5", admin, label="limit=5")
    parity("GET", "/api/feeds?source_type=papers&limit=5", admin, label="papers")
    parity("GET", "/api/feeds?source_type=ai_news&limit=3", admin, label="ai_news")
    parity("GET", "/api/feeds", stu, label="学生只看 approved")
    parity_status("不支持的分类 400", "GET", "/api/feeds?source_type=bogus", admin, 400)
    parity_status("limit=0 → 422", "GET", "/api/feeds?limit=0", admin, 422)
    parity_status("limit=51 → 422", "GET", "/api/feeds?limit=51", admin, 422)
    parity_status("anonymous 401", "GET", "/api/feeds", None, 401)

    items = req("GET", base.JAVA, "/api/admin/feeds/items?page_size=1", admin).json()["items"]
    if items:
        kw = (items[0]["title"] or "")[:4]
        if kw.strip():
            parity("GET", "/api/feeds?q=" + quote(kw), admin, label=f"关键词 {kw}")
    check("资讯流字段集", bool(items) and set(items[0]) == ADMIN_ITEM_KEYS,
          str(sorted(items[0]) if items else "empty"))

    # ==================== 2. 移动端资讯分类 ====================
    parity("GET", "/api/feeds/accounts", admin)
    parity("GET", "/api/feeds/accounts", stu, label="学生视角")
    accounts = req("GET", base.JAVA, "/api/feeds/accounts", stu).json()
    if accounts:
        check("accounts 字段集", set(accounts[0]) == {"id", "name", "avatar", "signature",
                                                     "content_scope", "source_count", "item_count"},
              str(sorted(accounts[0])))
        for acc in accounts[:2]:
            parity("GET", f"/api/feeds?account_id={acc['id']}", stu, label=f"account {acc['id']}")
            scope = acc.get("content_scope") or []
            if scope:
                parity("GET", f"/api/feeds?account_id={acc['id']}&source_type={scope[0]}", stu,
                       label=f"account {acc['id']} + {scope[0]}")
    parity("GET", "/api/feeds?account_id=99999999", stu, label="不可见账号 → []")

    # ==================== 3. 资讯源只读对拍 ====================
    parity("GET", "/api/feeds/sources", admin)
    parity("GET", "/api/feeds/sources?source_type=news", admin, label="source_type=news")
    parity("GET", "/api/feeds/sources", stu, label="学生 403")
    parity_status("anonymous sources 401", "GET", "/api/feeds/sources", None, 401)
    sources = req("GET", base.JAVA, "/api/feeds/sources", admin).json()
    check("学生端资讯源字段集", bool(sources) and set(sources[0]) == SOURCE_KEYS,
          str(sorted(sources[0]) if sources else "empty"))
    builtin = next((s for s in sources if s["is_builtin"]), None)
    check("存在内置预设源（用于删除拦截校验）", builtin is not None)

    parity("GET", "/api/admin/feeds/sources", admin)
    parity("GET", "/api/admin/feeds/sources?source_type=ai_news", admin, label="ai_news")
    parity("GET", "/api/admin/feeds/sources", stu, label="学生 403")
    admin_sources = req("GET", base.JAVA, "/api/admin/feeds/sources", admin).json()
    check("管理端资讯源字段集", bool(admin_sources) and set(admin_sources[0]) == ADMIN_SOURCE_KEYS,
          str(sorted(admin_sources[0]) if admin_sources else "empty"))
    if admin_sources:
        check("管理端 item_count 为整数",
              all(isinstance(s["item_count"], int) for s in admin_sources))
        keyed = next((s for s in admin_sources if s["item_count"] > 0), None)
        if keyed:
            check("有条目时 last_ingested_at 非空", keyed["last_ingested_at"] is not None,
                  str(keyed["last_ingested_at"]))

    # ==================== 4. 管理端条目分页对拍 ====================
    parity("GET", "/api/admin/feeds/items", admin)
    parity("GET", "/api/admin/feeds/items?page=2&page_size=10", admin, label="第二页")
    parity("GET", "/api/admin/feeds/items?source_type=papers&page_size=5", admin, label="papers")
    parity("GET", "/api/admin/feeds/items?q=AI&page_size=5", admin, label="关键词")
    parity("GET", "/api/admin/feeds/items?review_status=approved&page_size=5", admin, label="review approved")
    first = req("GET", base.JAVA, "/api/admin/feeds/items?page_size=1", admin).json()["items"]
    if first and first[0]["feed_key"]:
        fk = first[0]["feed_key"]
        parity("GET", f"/api/admin/feeds/items?feed_key={fk}&page_size=5", admin, label=f"feed_key={fk}")
    parity("GET", "/api/admin/feeds/items", stu, label="学生 403")
    parity_status("items 类型错误 400", "GET", "/api/admin/feeds/items?source_type=bogus", admin, 400)
    parity_status("items page=0 → 422", "GET", "/api/admin/feeds/items?page=0", admin, 422)
    parity_status("items page_size=201 → 422", "GET", "/api/admin/feeds/items?page_size=201", admin, 422)
    parity_status("items q 超长 422", "GET", "/api/admin/feeds/items?q=" + "x" * 61, admin, 422)
    page = req("GET", base.JAVA, "/api/admin/feeds/items?page_size=7", admin).json()
    check("管理端分页字段集", set(page) == {"items", "total", "page", "page_size", "total_pages"},
          str(sorted(page)))
    check("total_pages 计算", page["total_pages"] == (page["total"] + 6) // 7,
          f"total={page['total']} pages={page['total_pages']}")

    # ==================== 5. 资讯源写链路（Java 写） ====================
    url = f"https://example.com/p5d/feed-{stamp}.xml"
    body = {"name": f"P5D 测试源 {stamp}", "kind": "rss", "source_type": "news", "url": url,
            "query": None, "base_url": None, "filter_kw": None, "date_only": False, "per_page": 10}
    r = req("POST", base.JAVA, "/api/feeds/sources", admin, json=body)
    ok = r.status_code == 200
    src = r.json() if ok else {}
    check("创建资讯源（学生端路由）", ok and set(src) == SOURCE_KEYS and src["enabled"] is True
          and src["is_builtin"] is False and src["filter_kw"] == [] and src["sort_order"] == 0
          and src["per_page"] == 10, f"{r.status_code} {r.text[:220]}")
    src_id = src.get("id")
    row = mysql(f"SELECT CONCAT(enabled,'|',is_builtin,'|',per_page,'|',sort_order,'|',"
                f"IFNULL(feed_key,'-'),'|',JSON_LENGTH(filter_kw),'|',"
                f"IF(ABS(TIMESTAMPDIFF(SECOND, created_at, UTC_TIMESTAMP()))<120,'utc','bad')) "
                f"FROM feed_sources WHERE id={src_id}")
    check("资讯源落库（UTC 创建时间 + JSON 过滤词）",
          row == f"1|0|10|0|example_com_{src_id}|0|utc", row)

    parity_status("重复源 409", "POST", "/api/feeds/sources", admin, 409, json=body)
    bad = dict(body, url=f"ftp://example.com/p5d/{stamp}")
    parity_status("非 http/https 400", "POST", "/api/feeds/sources", admin, 400, json=bad)
    bad = dict(body, url="abcdef")
    parity_status("缺域名 400", "POST", "/api/feeds/sources", admin, 400, json=bad)
    bad = dict(body, url=f"http://127.0.0.1/p5d/{stamp}")
    parity_status("内网 IP 400", "POST", "/api/feeds/sources", admin, 400, json=bad)
    bad = dict(body, url=f"http://localhost/p5d/{stamp}")
    parity_status("localhost 400", "POST", "/api/feeds/sources", admin, 400, json=bad)
    bad = dict(body, kind="ftp")
    parity_status("非法 kind 422", "POST", "/api/feeds/sources", admin, 422, json=bad)
    bad = dict(body, per_page=0)
    parity_status("per_page=0 → 422", "POST", "/api/feeds/sources", admin, 422, json=bad)

    r = req("PATCH", base.JAVA, f"/api/feeds/sources/{src_id}", admin,
            json={"enabled": False, "name": f"P5D 改名源 {stamp}", "per_page": 5,
                  "filter_kw": ["AI", "模型"]})
    ok = r.status_code == 200
    src = r.json() if ok else {}
    check("编辑资讯源（启停 + 过滤词）", ok and src["enabled"] is False and src["per_page"] == 5
          and src["filter_kw"] == ["AI", "模型"] and src["name"] == f"P5D 改名源 {stamp}",
          f"{r.status_code} {r.text[:220]}")
    row = mysql(f"SELECT CONCAT(enabled,'|',per_page,'|',JSON_LENGTH(filter_kw),'|',"
                f"IF(ABS(TIMESTAMPDIFF(SECOND, updated_at, NOW()))<120,'local','bad')) "
                f"FROM feed_sources WHERE id={src_id}")
    check("资讯源编辑落库（filter_kw JSON + 本地更新时间）", row == "0|5|2|local", row)
    parity("GET", "/api/feeds/sources", admin, label="编辑后源列表")
    parity("GET", "/api/admin/feeds/sources", admin, label="编辑后管理端源列表")

    parity_status("编辑不存在源 404", "PATCH", "/api/feeds/sources/99999999", admin, 404,
                  json={"per_page": 5})
    parity_status("编辑 per_page 越界 422", "PATCH", f"/api/feeds/sources/{src_id}", admin, 422,
                  json={"per_page": 99})
    parity_status("编辑 url 为内网 400", "PATCH", f"/api/feeds/sources/{src_id}", admin, 400,
                  json={"url": f"http://192.168.1.1/p5d/{stamp}"})
    if builtin:
        parity_status("删除内置源 403", "DELETE", f"/api/feeds/sources/{builtin['id']}", admin, 403)
    parity_status("删除不存在源 404", "DELETE", "/api/feeds/sources/99999999", admin, 404)

    # ==================== 6. 管理端资讯源写链路 ====================
    admin_url = f"https://example.com/p5d/admin-{stamp}.xml"
    admin_body = {"name": f"P5D 管理端源 {stamp}", "kind": "html", "source_type": "rankings",
                  "url": admin_url, "date_only": True, "per_page": 20, "enabled": False,
                  "filter_kw": ["排行"]}
    r = req("POST", base.JAVA, "/api/admin/feeds/sources", admin, json=admin_body)
    ok = r.status_code == 200
    src2 = r.json() if ok else {}
    check("管理端创建资讯源（含计数位）", ok and set(src2) == ADMIN_SOURCE_KEYS
          and src2["enabled"] is False and src2["item_count"] == 0
          and src2["last_ingested_at"] is None and src2["date_only"] is True,
          f"{r.status_code} {r.text[:240]}")
    src2_id = src2.get("id")

    r = req("PATCH", base.JAVA, f"/api/admin/feeds/sources/{src2_id}", admin, json={"enabled": True})
    ok = r.status_code == 200
    src2 = r.json() if ok else {}
    check("管理端编辑资讯源（返回计数）", ok and set(src2) == ADMIN_SOURCE_KEYS
          and src2["enabled"] is True and isinstance(src2["item_count"], int),
          f"{r.status_code} {r.text[:200]}")

    r = req("DELETE", base.JAVA, f"/api/admin/feeds/sources/{src2_id}", admin)
    ok = r.status_code == 200
    gone = mysql(f"SELECT COUNT(*) FROM feed_sources WHERE id={src2_id}")
    check("管理端删除资讯源（带提示语）", ok and gone == "0"
          and r.json() == {"ok": True, "message": f"已删除资讯源「P5D 管理端源 {stamp}」"},
          f"{r.status_code} {r.text[:200]} left={gone}")

    r = req("DELETE", base.JAVA, f"/api/feeds/sources/{src_id}", admin)
    check("学生端路由删除资讯源", r.status_code == 200 and r.json() == {"ok": True}
          and mysql(f"SELECT COUNT(*) FROM feed_sources WHERE id={src_id}") == "0",
          f"{r.status_code} {r.text[:160]}")

    # ==================== 7. 管理端条目审核 / 删除 ====================
    link = f"https://example.com/p5d/item-{stamp}"
    mysql("INSERT INTO external_feed_items (source_type, feed_key, title, summary, link, author, "
          "source_name, is_highlight, review_status, review_note, meta, published_at, created_at, updated_at) "
          f"VALUES ('papers','p5d-smoke','P5D 测试条目 {stamp}','摘要','{link}','作者','来源',"
          "0,'approved',NULL,NULL,UTC_TIMESTAMP(),UTC_TIMESTAMP(),UTC_TIMESTAMP())")
    item_id = mysql(f"SELECT id FROM external_feed_items WHERE link='{link}'")

    parity("GET", "/api/admin/feeds/items?feed_key=p5d-smoke", admin, label="测试条目可见")
    parity("GET", "/api/feeds?q=" + quote(f"P5D 测试条目 {stamp}"), admin, label="资讯流命中测试条目")

    note = "长" * 250
    r = req("PATCH", base.JAVA, f"/api/admin/feeds/items/{item_id}", admin,
            json={"is_highlight": True, "review_status": "pending", "review_note": note})
    ok = r.status_code == 200
    it = r.json() if ok else {}
    check("审核条目（置顶 + 状态 + 备注截断）", ok and set(it) == ADMIN_ITEM_KEYS
          and it["is_highlight"] is True and it["review_status"] == "pending"
          and it["review_note"] == "长" * 200, f"{r.status_code} {r.text[:220]}")
    row = mysql(f"SELECT CONCAT(is_highlight,'|',review_status,'|',CHAR_LENGTH(review_note)) "
                f"FROM external_feed_items WHERE id={item_id}")
    check("条目审核落库（备注截断 200）", row == "1|pending|200", row)
    parity("GET", "/api/admin/feeds/items?feed_key=p5d-smoke", admin, label="审核后条目")
    parity("GET", "/api/admin/feeds/items?review_status=pending&page_size=5", admin, label="pending 列表")

    r = req("PATCH", base.JAVA, f"/api/admin/feeds/items/{item_id}", admin,
            json={"review_status": "approved", "review_note": None})
    ok = r.status_code == 200
    it = r.json() if ok else {}
    check("复核条目（非法状态忽略 + 备注保留）", ok and it["review_status"] == "approved"
          and it["review_note"] == "长" * 200 and it["is_highlight"] is True,
          f"{r.status_code} {r.text[:220]}")

    parity_status("审核不存在条目 404", "PATCH", "/api/admin/feeds/items/99999999", admin, 404,
                  json={"is_highlight": True})
    r = req("DELETE", base.JAVA, f"/api/admin/feeds/items/{item_id}", admin)
    left = mysql(f"SELECT COUNT(*) FROM external_feed_items WHERE link='{link}'")
    check("删除资讯条目", r.status_code == 200 and r.json() == {"ok": True} and left == "0",
          f"{r.status_code} {r.text[:160]} left={left}")
    parity_status("删除不存在条目 404", "DELETE", "/api/admin/feeds/items/99999999", admin, 404)
    parity("GET", "/api/admin/feeds/items?feed_key=p5d-smoke", admin, label="删除后空列表")

    # ==================== 8. 清理 ====================
    mysql(f"DELETE FROM feed_sources WHERE name LIKE 'P5D %'")
    mysql(f"DELETE FROM external_feed_items WHERE feed_key='p5d-smoke'")
    left = mysql("SELECT (SELECT COUNT(*) FROM feed_sources WHERE name LIKE 'P5D %') + "
                 "(SELECT COUNT(*) FROM external_feed_items WHERE feed_key='p5d-smoke')")
    check("cleanup", left == "0", left)

    passed = sum(1 for _, ok, _ in base.results if ok)
    print(f"\n{passed}/{len(base.results)} passed")
    for name, ok, detail in base.results:
        if not ok:
            print("FAILED:", name, "::", detail)
    return 0 if passed == len(base.results) else 1


if __name__ == "__main__":
    sys.exit(main())
