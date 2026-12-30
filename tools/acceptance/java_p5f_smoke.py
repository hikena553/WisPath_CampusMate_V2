"""P5-F 验收：管理端统一内容列表 + 资讯摘要补全（/api/admin/contents 共 2 个接口）。

用法：python tools/acceptance/java_p5f_smoke.py
前提：Python 8000 与 Java 8081 同时运行、连同一个库。

口径：
- 列表接口两侧精确对拍（study/feed/all、q、category、分页、非法参数）；
- 为了覆盖 study 分支，测试前插入一条学习资源、测试后清理；
- 摘要接口：缓存命中 / 不可抓取回落 / 非 feed / 不存在 两侧精确对拍；
- 真实抓取路径用两条同样的外网链接分别打 Java / Python，比对提取文本与落库结果。
"""
from __future__ import annotations

import pathlib
import sys
import time

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import java_p5b_smoke as base  # noqa: E402  复用对拍/登录/DB 助手

check = base.check
parity = base.parity
parity_status = base.parity_status
req = base.req
mysql = base.mysql
JAVA = base.JAVA
PY = base.PY

ITEM_KEYS = {
    "content_type", "id", "title", "category", "category_label", "summary", "description",
    "source", "link", "file_url", "link_url", "cover_url", "status", "status_label",
    "is_highlight", "course_id", "sub_type", "sub_type_label", "created_at", "published_at",
}

PROBE_URL = "https://example.com/"


def insert_feed(title: str, summary_sql: str, link: str) -> int:
    out = mysql(
        "INSERT INTO external_feed_items "
        "(source_type, feed_key, title, summary, link, is_highlight, review_status, created_at, updated_at) "
        f"VALUES ('news', 'p5f-smoke', '{title}', {summary_sql}, '{link}', 0, 'approved', "
        "DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)); "
        "SELECT LAST_INSERT_ID();"
    )
    return int(out.splitlines()[-1].strip())


def main() -> int:
    for host in (base.JAVA, base.PY):
        for _ in range(40):
            try:
                if req("GET", host, "/api/health").status_code == 200:
                    break
            except Exception:
                pass
            time.sleep(1)

    admin, _ = base.login(base.JAVA, "admin", "admin123")
    stu, _ = base.login(base.JAVA, "2024001", "123456")
    check("logins", bool(admin and stu))
    if not (admin and stu):
        return 1

    stamp = int(time.time() % 1000000)
    study_id = None
    feed_ids: list[int] = []
    try:
        # ==================== 1. 列表：只读对拍 ====================
        parity("GET", "/api/admin/contents", admin, label="默认第一页")
        parity("GET", "/api/admin/contents?page_size=5", admin, label="page_size=5")
        parity("GET", "/api/admin/contents?page=2&page_size=10", admin, label="第二页")
        parity("GET", "/api/admin/contents?content_type=feed", admin, label="仅资讯")
        parity("GET", "/api/admin/contents?content_type=study", admin, label="仅学习资源")
        parity("GET", "/api/admin/contents?content_type=unknown", admin, label="非法类型回落 all")
        parity("GET", "/api/admin/contents?page=9999", admin, label="越界页")
        parity("GET", f"/api/admin/contents?q=p5f-no-such-{stamp}", admin, label="无结果关键词")

        jr = req("GET", JAVA, "/api/admin/contents?page_size=5", admin)
        body = jr.json() if jr.status_code == 200 else {}
        items = body.get("items") or []
        check("列表响应结构", set(body) == {"items", "total", "page", "page_size", "total_pages"},
              str(sorted(body)))
        check("列表项字段集", bool(items) and set(items[0]) == ITEM_KEYS, str(sorted(items[0]) if items else []))

        total_db = mysql("SELECT (SELECT COUNT(*) FROM study_resources) + "
                         "(SELECT COUNT(*) FROM external_feed_items)")
        check("total 等于两表行数之和", str(body.get("total")) == total_db,
              f"java={body.get('total')} db={total_db}")

        # 资讯分类过滤：取首页某条资讯的 source_type
        feed_item = next((i for i in items if i["content_type"] == "feed"), None)
        if not feed_item:
            feed_item = next((i for i in req("GET", JAVA, "/api/admin/contents?content_type=feed",
                                             admin).json()["items"]), None)
        if feed_item:
            parity("GET", f"/api/admin/contents?content_type=feed&category={feed_item['category']}",
                   admin, label=f"category={feed_item['category']}")
            word = (feed_item["title"] or "")[:6]
            if word:
                parity("GET", f"/api/admin/contents?content_type=feed&q={word}", admin,
                       label=f"q={word}")
        check("取到资讯条目用于过滤器", bool(feed_item))

        # ==================== 2. 列表：study 分支（插入测试数据） ====================
        study_title = f"P5F学习资源{stamp}"
        out = mysql(
            "INSERT INTO study_resources "
            "(title, category, resource_type, description, file_url, link_url, cover_url, status, "
            "uploaded_by, view_count, download_count, created_at, updated_at) VALUES "
            f"('{study_title}', '学习资料', 'document', '<b>P5F</b> 学习资源简介 {stamp}', "
            f"'https://cdn.example.com/{stamp}.pdf', 'https://example.com/doc', NULL, 'published', 1, 0, 0, "
            "NOW(), NOW()); SELECT LAST_INSERT_ID();"
        )
        study_id = int(out.splitlines()[-1].strip())

        parity("GET", f"/api/admin/contents?content_type=study&q={stamp}", admin, label="study 关键词")
        parity("GET", f"/api/admin/contents?q={stamp}", admin, label="all 命中新资源")

        rows = req("GET", JAVA, f"/api/admin/contents?q={stamp}", admin).json()["items"]
        row = rows[0] if rows else {}
        ok = (row.get("content_type") == "study" and row.get("id") == study_id
              and row.get("category_label") == "学习资料"
              and row.get("source") == "学习资源库"
              and row.get("link") == f"https://cdn.example.com/{stamp}.pdf"
              and row.get("file_url") == f"https://cdn.example.com/{stamp}.pdf"
              and row.get("link_url") == "https://example.com/doc"
              and row.get("status_label") == "已发布"
              and row.get("sub_type") == "document"
              and row.get("sub_type_label") == "文档"
              and row.get("is_highlight") is False
              and row.get("summary") == f"P5F 学习资源简介 {stamp}"
              and row.get("published_at") == row.get("created_at"))
        check("study 映射（标签/链接/summary 去标签）", ok, str(row)[:400])

        parity("GET", "/api/admin/contents?content_type=study&category=学习资料", admin, label="study 分类")

        # ==================== 3. 列表：参数校验与鉴权 ====================
        parity_status("q 超长 422", "GET", "/api/admin/contents?q=" + "x" * 61, admin, 422)
        parity_status("category 超长 422", "GET", "/api/admin/contents?category=" + "x" * 31, admin, 422)
        parity_status("page=0 422", "GET", "/api/admin/contents?page=0", admin, 422)
        parity_status("page_size=0 422", "GET", "/api/admin/contents?page_size=0", admin, 422)
        parity_status("page_size=101 422", "GET", "/api/admin/contents?page_size=101", admin, 422)
        parity_status("page 非数字 422", "GET", "/api/admin/contents?page=abc", admin, 422)
        parity_status("匿名 401", "GET", "/api/admin/contents", None, 401)
        parity_status("学生 403", "GET", "/api/admin/contents", stu, 403)
        parity_status("学生摘要 403", "POST", "/api/admin/contents/feed/1/summary", stu, 403)
        parity_status("匿名摘要 401", "POST", "/api/admin/contents/feed/1/summary", None, 401)

        # ==================== 4. 摘要：非 feed / 不存在 / 缓存命中 ====================
        parity_status("study 摘要 400", "POST", f"/api/admin/contents/study/{study_id}/summary", admin, 400)
        jr = req("POST", JAVA, f"/api/admin/contents/study/{study_id}/summary", admin)
        pr = req("POST", PY, f"/api/admin/contents/study/{study_id}/summary", admin)
        check("study 摘要错误文案一致", jr.json() == pr.json() == {"detail": "仅外部资讯支持自动提取摘要"},
              f"java={jr.text[:120]} py={pr.text[:120]}")
        parity_status("摘要不存在 404", "POST", "/api/admin/contents/feed/99999999/summary", admin, 404)

        long_summary = "P5F 缓存摘要。" + "测试内容用于覆盖缓存命中路径。" * 20
        cached_id = insert_feed(f"P5F缓存条目{stamp}", f"'{long_summary}'", f"https://p5f.example.com/{stamp}")
        feed_ids.append(cached_id)
        jr = req("POST", JAVA, f"/api/admin/contents/feed/{cached_id}/summary", admin)
        check("缓存摘要直接返回", jr.status_code == 200 and jr.json().get("cached") is True
              and jr.json().get("summary"), f"{jr.status_code} {jr.text[:160]}")
        parity("POST", f"/api/admin/contents/feed/{cached_id}/summary", admin, label="缓存命中对拍")

        # 链接缺失（空串）→ 抓不到且无缓存 → 422
        empty_id = insert_feed(f"P5F空链条目{stamp}", "NULL", "")
        feed_ids.append(empty_id)
        parity("POST", f"/api/admin/contents/feed/{empty_id}/summary", admin, label="无链接无缓存 422")
        jr = req("POST", JAVA, f"/api/admin/contents/feed/{empty_id}/summary", admin)
        pr = req("POST", PY, f"/api/admin/contents/feed/{empty_id}/summary", admin)
        check("无摘要错误文案一致",
              jr.json() == pr.json() == {"detail": "未能从原文提取摘要，请打开原文查看"},
              f"java={jr.text[:150]} py={pr.text[:150]}")

        # 短摘要 + 域名解析失败 → 回落已有摘要（cached=True），两侧一致
        short_id = insert_feed(f"P5F短摘要条目{stamp}", f"'P5F 短摘要 {stamp}'",
                              f"https://p5f-no-such-host-{stamp}.invalid/article")
        feed_ids.append(short_id)
        parity("POST", f"/api/admin/contents/feed/{short_id}/summary", admin, label="抓不到回落已有摘要")
        kept = mysql(f"SELECT summary FROM external_feed_items WHERE id={short_id}")
        check("回落不覆写库内摘要", kept == f"P5F 短摘要 {stamp}", kept)

        # ==================== 5. 摘要：真实抓取路径（两侧各一条同链接数据） ====================
        java_probe = insert_feed(f"P5F抓取条目J{stamp}", "NULL", PROBE_URL + f"?p5f=j{stamp}")
        py_probe = insert_feed(f"P5F抓取条目P{stamp}", "NULL", PROBE_URL + f"?p5f=p{stamp}")
        feed_ids += [java_probe, py_probe]
        jr = pr = None
        for attempt in range(2):
            jr = req("POST", JAVA, f"/api/admin/contents/feed/{java_probe}/summary", admin)
            pr = req("POST", PY, f"/api/admin/contents/feed/{py_probe}/summary", admin)
            if jr.status_code == pr.status_code == 200:
                break
            if attempt == 0:
                # 外网抓取偶发抖动：清空回写摘要后重试一次
                mysql(f"UPDATE external_feed_items SET summary=NULL "
                      f"WHERE id IN ({java_probe},{py_probe})")
        check("真实抓取状态一致", jr.status_code == pr.status_code == 200,
              f"java={jr.status_code} py={pr.status_code} java_body={jr.text[:120]} py_body={pr.text[:120]}")
        if jr.status_code == 200 and pr.status_code == 200:
            jb, pb = jr.json(), pr.json()
            check("真实抓取摘要文本一致", jb.get("summary") == pb.get("summary") and jb.get("summary"),
                  f"java={str(jb)[:160]} py={str(pb)[:160]}")
            check("真实抓取首次未命中缓存", jb.get("cached") is False and pb.get("cached") is False,
                  f"java={jb.get('cached')} py={pb.get('cached')}")
            stored = mysql(f"SELECT summary FROM external_feed_items WHERE id={java_probe}")
            check("抓取结果已回写库", stored == jb.get("summary"), f"db={stored[:80]}")
        else:
            check("抓取路径两侧同为失败", jr.status_code == pr.status_code,
                  f"java={jr.status_code} py={pr.status_code}")

        # ==================== 6. 清理 ====================
    finally:
        if study_id:
            mysql(f"DELETE FROM study_resources WHERE id={study_id}")
        if feed_ids:
            mysql("DELETE FROM external_feed_items WHERE id IN (" + ",".join(map(str, feed_ids)) + ")")
        left = mysql("SELECT COUNT(*) FROM external_feed_items WHERE feed_key='p5f-smoke'")
        check("cleanup 测试数据", left == "0", left)

    passed = sum(1 for _, ok, _ in results if ok)
    print(f"\n{passed}/{len(results)} passed")
    for name, ok, detail in results:
        if not ok:
            print("FAILED:", name, "::", detail)
    return 0 if passed == len(results) else 1


# 复用基类的收集容器，便于 finally 后统一汇总
results = base.results

if __name__ == "__main__":
    sys.exit(main())
