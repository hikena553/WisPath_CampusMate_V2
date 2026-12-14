"""P5-B 验收：校园资讯 15 接口（/api/campus/*）对拍与端到端冒烟。

用法：python tools/acceptance/java_p5b_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

对拍口径：
- 公开抓取类（gallery/announcements）与库内数据（sceneries/impression）逐字节精确对拍；
- reader/embed 依赖校站真实页面，正文 HTML 因解析库不同无法逐字节相同，
  因此比较「结构化字段 + 去标签后的正文文本」，确保语义一致；
- 写操作只在 Java 侧执行，随后两侧读取同一张表做精确对拍。
"""
from __future__ import annotations

import html as htmllib
import json
import re
import subprocess
import sys
import time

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


def parity(method: str, path: str, token: str | None, label: str = "", data=None) -> None:
    kw = {}
    if data is not None:
        kw["json"] = data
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


def parity_status(name: str, method: str, path: str, token: str | None, expected: int, **kw) -> None:
    jr = req(method, JAVA, path, token, **kw)
    pr = req(method, PY, path, token, **kw)
    ok = jr.status_code == expected and pr.status_code == expected
    detail = f"java={jr.status_code} py={pr.status_code} expect={expected}"
    if not ok:
        detail += f" java_body={jr.text[:120]} py_body={pr.text[:120]}"
    check(name, ok, detail)


def status_only(name: str, method: str, path: str, token: str | None, expected: int, **kw) -> None:
    r = req(method, JAVA, path, token, **kw)
    check(name, r.status_code == expected, f"java={r.status_code} expect={expected} {r.text[:120]}")


def text_of(html: str | None) -> str:
    """去标签 + 反转义 + 压缩空白后的正文文本，用于跨解析库的语义对拍。"""
    if not html:
        return ""
    plain = htmllib.unescape(re.sub(r"<[^>]+>", " ", html))
    return re.sub(r"\s+", " ", plain).strip()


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

    stamp = int(time.time())
    article_url = f"https://www.mycc.edu.cn/p5b/smoke-{stamp}.htm"
    missing_url = f"https://www.mycc.edu.cn/p5b/missing-{stamp}.htm"
    real_url = None

    # ==================== 1. 公开数据精确对拍 ====================
    parity("GET", "/api/campus/sceneries", None)
    sceneries = req("GET", JAVA, "/api/campus/sceneries").json()
    if sceneries:
        check("sceneries 字段集", set(sceneries[0]) == {"id", "title", "image_url", "description",
                                                    "location", "area"}, str(list(sceneries[0])))
        area = sceneries[0]["area"]
        parity("GET", f"/api/campus/sceneries?area={area}", None, label=f"area={area}")
        check("sceneries area 过滤生效",
              all(s["area"] == area for s in req("GET", JAVA, f"/api/campus/sceneries?area={area}").json()))
    parity("GET", "/api/campus/gallery", None)
    parity("GET", "/api/campus/announcements", None)
    parity("GET", "/api/campus/impression", None)

    gallery = req("GET", JAVA, "/api/campus/gallery").json()
    if gallery:
        check("gallery 字段集", set(gallery[0]) == {"title", "image_url", "campus"}, str(list(gallery[0])))
    announcements = req("GET", JAVA, "/api/campus/announcements").json()
    if announcements:
        check("announcements 字段集", set(announcements[0]) == {"title", "date", "url"}, str(list(announcements[0])))
        dates = [a["date"] or "" for a in announcements]
        check("announcements 日期降序", dates == sorted(dates, reverse=True), str(dates[:5]))

    impression = req("GET", JAVA, "/api/campus/impression").json()
    if impression:
        check("impression 字段集", set(impression[0]) == {"source", "college_key", "title", "image_url",
                                                         "url", "date", "fetched_at"}, str(list(impression[0])))
        order = [(1 if r["date"] is None else 0, -(int(r["date"].replace("-", "")) if r["date"] else 0))
                 for r in impression]
        check("impression 日期降序且 null 末尾", order == sorted(order), str(order[:5]))
        real_url = next((r["url"] for r in impression if r["url"].endswith(".htm")), None)
    check("取到真实校内文章用于 reader/embed", bool(real_url), str(real_url))

    # ==================== 2. 鉴权语义 ====================
    parity_status("anonymous interactions 401", "GET", "/api/campus/interactions", None, 401)
    parity_status("anonymous reader 401", "GET",
                  f"/api/campus/reader?url={article_url}", None, 401)
    parity_status("anonymous comments 401", "GET",
                  f"/api/campus/articles/comments?url={article_url}", None, 401)
    parity_status("anonymous detail 401", "GET",
                  f"/api/campus/articles/detail?url={article_url}", None, 401)
    parity_status("anonymous like 401", "POST", "/api/campus/articles/like", None, 401,
                  json={"url": article_url})
    parity_status("anonymous favorites 401", "GET", "/api/campus/articles/favorites", None, 401)

    # embed 是公开接口（iframe 跨源带不上 Cookie）
    jr = req("GET", JAVA, "/api/campus/embed?url=" + (real_url or article_url))
    pr = req("GET", PY, "/api/campus/embed?url=" + (real_url or article_url))
    check("anonymous embed 不走鉴权", jr.status_code != 401 and pr.status_code != 401,
          f"java={jr.status_code} py={pr.status_code}")

    # ==================== 3. 阅读器 / 原页渲染 ====================
    parity_status("reader 短 url 422", "GET", "/api/campus/reader?url=abc", admin, 422)
    parity_status("reader 站外域名 400", "GET", "/api/campus/reader?url=https://example.com/abcdefgh",
                  admin, 400)
    parity_status("embed 短 url 422", "GET", "/api/campus/embed?url=abc", None, 422)
    parity_status("embed 站外域名 400", "GET", "/api/campus/embed?url=https://example.com/abcdefgh",
                  None, 400)
    parity_status("detail 站外域名 400", "GET",
                  "/api/campus/articles/detail?url=https://example.com/abcdefgh", student, 400)

    if real_url:
        jr = req("GET", JAVA, f"/api/campus/reader?url={real_url}", admin)
        pr = req("GET", PY, f"/api/campus/reader?url={real_url}", admin)
        ok = jr.status_code == pr.status_code == 200
        detail = f"java={jr.status_code} py={pr.status_code}"
        if ok:
            jb, pb = jr.json(), pr.json()
            same_meta = all(jb.get(k) == pb.get(k) for k in
                            ("kind", "title", "date", "source_url", "supports_original"))
            same_links = jb.get("links") == pb.get("links")
            same_atts = jb.get("attachments") == pb.get("attachments")
            same_text = text_of(jb.get("content_html")) == text_of(pb.get("content_html"))
            ok = same_meta and same_links and same_atts and same_text
            detail = (f"kind={jb.get('kind')} title_eq={jb.get('title') == pb.get('title')} "
                      f"links_eq={same_links} atts_eq={same_atts} text_eq={same_text} "
                      f"j_len={len(jb.get('content_html') or '')} p_len={len(pb.get('content_html') or '')}")
        check("reader 真实文章语义对拍", ok, detail)

        jr = req("GET", JAVA, f"/api/campus/embed?url={real_url}")
        html = jr.text or ""
        ok = (jr.status_code == 200 and "campus-reader" in html and "<base" in html
              and "viewport" in html)
        check("embed 真实页面 200 + 注入 base/桥接/viewport", ok,
              f"status={jr.status_code} len={len(html)}")
        check("embed 响应头 no-store + CSP",
              jr.headers.get("cache-control") == "no-store" and "frame-ancestors 'self'" in
              (jr.headers.get("content-security-policy") or ""),
              f"cache={jr.headers.get('cache-control')} csp={(jr.headers.get('content-security-policy') or '')[:60]}")
        check("embed 去掉了学校站 base/x-frame", 'http-equiv="x-frame-options"' not in html.lower())

    jr = req("GET", JAVA, f"/api/campus/embed?url={missing_url}")
    pr = req("GET", PY, f"/api/campus/embed?url={missing_url}")
    check("embed 抓取失败 502 可读错误页",
          jr.status_code == pr.status_code == 502 and "页面暂不可用" in jr.text,
          f"java={jr.status_code} py={pr.status_code} has_text={'页面暂不可用' in jr.text}")
    parity_status("reader 抓取失败 502", "GET", f"/api/campus/reader?url={missing_url}", admin, 502)

    # ==================== 4. 互动全链路（Java 写库，两侧同库读取） ====================
    before = mysql(f"SELECT COUNT(*) FROM campus_article_socials WHERE url='{article_url}'")
    check("测试文章初始无汇总行", before == "0", before)

    r = req("GET", JAVA, f"/api/campus/articles/detail?url={article_url}", student)
    ok = r.status_code == 200
    body = r.json() if ok else {}
    ok = ok and body["article"]["kind"] == "error" and body["article"]["source_url"] == article_url
    ok = ok and body["article"]["supports_original"] is False and body["social"]["view_count"] == 1
    check("detail 抓取失败降级 kind=error 且浏览 +1", ok, f"{r.status_code} {r.text[:200]}")

    r2 = req("GET", PY, f"/api/campus/articles/detail?url={article_url}", student)
    ok = r2.status_code == 200
    body2 = r2.json() if ok else {}
    if ok:
        jb = dict(body["social"])
        pb = dict(body2["social"])
        jb.pop("view_count", None), pb.pop("view_count", None)
        jb.pop("updated_at", None), pb.pop("updated_at", None)
        check("detail social 结构对拍（忽略浏览数/更新时间）",
              body["article"] == body2["article"] and jb == pb,
              f"article_eq={body['article'] == body2['article']} social_eq={jb == pb}")
        check("detail 浏览数两侧各自 +1", body2["social"]["view_count"] == 2,
              str(body2["social"]["view_count"]))

    parity("GET", f"/api/campus/interactions?urls={article_url}", student, label="详情后互动")
    parity("GET", f"/api/campus/interactions?urls={article_url}&urls=https://www.mycc.edu.cn/p5b/unknown-{stamp}.htm",
           student, label="含未互动文章")
    parity("GET", "/api/campus/interactions", student, label="空 urls")

    # 点赞切换
    r = req("POST", JAVA, "/api/campus/articles/like", student, json={"url": article_url})
    ok = r.status_code == 200 and r.json() == {"liked": True, "count": 1}
    check("like 首次点赞", ok, f"{r.status_code} {r.text[:160]}")
    r = req("POST", JAVA, "/api/campus/articles/like", student, json={"url": article_url})
    check("like 再次点击取消", r.status_code == 200 and r.json() == {"liked": False, "count": 0},
          f"{r.status_code} {r.text[:160]}")
    r = req("POST", JAVA, "/api/campus/articles/like", student, json={"url": article_url})
    check("like 第三次恢复点赞", r.status_code == 200 and r.json() == {"liked": True, "count": 1},
          f"{r.status_code} {r.text[:160]}")
    likes = mysql(f"SELECT COUNT(*) FROM campus_article_likes WHERE article_url='{article_url}'")
    check("点赞明细唯一", likes == "1", likes)
    parity("GET", f"/api/campus/interactions?urls={article_url}", student, label="点赞后互动")

    # 收藏切换
    r = req("POST", JAVA, "/api/campus/articles/favorite", student, json={"url": article_url})
    check("favorite 首次收藏", r.status_code == 200 and r.json() == {"favorited": True, "count": 1},
          f"{r.status_code} {r.text[:160]}")
    parity("GET", "/api/campus/articles/favorites?limit=1", student, label="收藏后列表")
    favs = req("GET", JAVA, "/api/campus/articles/favorites?limit=1", student).json()
    check("收藏项字段集", bool(favs) and set(favs[0]) == {
        "id", "url", "title", "source", "image_url", "created_at"}, str(favs[:1]))
    check("收藏项标题回退为链接", bool(favs) and favs[0]["url"] == article_url and favs[0]["title"] == article_url,
          str(favs[:1]))
    parity_status("favorites limit=0 422", "GET", "/api/campus/articles/favorites?limit=0", student, 422)
    r = req("POST", JAVA, "/api/campus/articles/favorite", student, json={"url": article_url})
    check("favorite 再次点击取消", r.status_code == 200 and r.json() == {"favorited": False, "count": 0},
          f"{r.status_code} {r.text[:160]}")
    parity("GET", "/api/campus/articles/favorites?limit=60", student, label="取消收藏后列表")

    # 评论
    r = req("POST", JAVA, "/api/campus/articles/comments", student,
            json={"url": article_url, "content": "  P5B 评论  "})
    ok = r.status_code == 200
    cb = r.json() if ok else {}
    ok = ok and cb["content"] == "P5B 评论" and cb["mine"] is True and cb["user_id"] == stu["id"]
    ok = ok and cb["author_name"] == stu.get("name") and cb["author_avatar"] == stu.get("avatar")
    comment_id = cb.get("id")
    check("create comment（trim + mine + 作者信息）", ok, f"{r.status_code} {r.text[:200]}")
    cnt = mysql(f"SELECT comment_count FROM campus_article_socials WHERE url='{article_url}'")
    check("评论计数 +1", cnt == "1", cnt)
    parity("GET", f"/api/campus/articles/comments?url={article_url}", student, label="评论列表")
    parity("GET", f"/api/campus/articles/comments?url={article_url}&page=2", student, label="评论第二页")
    parity_status("comments page_size=0 422", "GET",
                  f"/api/campus/articles/comments?url={article_url}&page_size=0", student, 422)
    parity_status("create comment 空串 422", "POST", "/api/campus/articles/comments", student, 422,
                  json={"url": article_url, "content": ""})
    parity_status("create comment 空白 400", "POST", "/api/campus/articles/comments", student, 400,
                  json={"url": article_url, "content": "   "})
    parity_status("create comment 超长 422", "POST", "/api/campus/articles/comments", student, 422,
                  json={"url": article_url, "content": "x" * 501})
    parity_status("delete comment 不存在 404", "DELETE",
                  "/api/campus/articles/comments/99999999", student, 404)

    # 越权删除：管理员评论，学生删 → 403；管理员自己删 → 200
    r = req("POST", JAVA, "/api/campus/articles/comments", admin,
            json={"url": article_url, "content": "P5B 管理员评论"})
    admin_comment = r.json().get("id") if r.status_code == 200 else None
    check("admin create comment", admin_comment is not None, f"{r.status_code} {r.text[:160]}")
    if admin_comment:
        parity_status("student 删他人评论 403", "DELETE",
                      f"/api/campus/articles/comments/{admin_comment}", student, 403)
        r = req("DELETE", JAVA, f"/api/campus/articles/comments/{admin_comment}", admin)
        check("admin 删他人评论 200", r.status_code == 200 and r.json() == {"ok": True},
              f"{r.status_code} {r.text[:160]}")
        cnt = mysql(f"SELECT comment_count FROM campus_article_socials WHERE url='{article_url}'")
        check("删评论计数回落到 1", cnt == "1", cnt)

    if comment_id:
        # 删除是「只在一侧执行」的写操作：Java 删成功后 Python 再删必然 404，故只校验 Java 侧
        status_only("删自己评论 200", "DELETE", f"/api/campus/articles/comments/{comment_id}", student, 200)
        left = mysql(f"SELECT COUNT(*) FROM campus_article_comments WHERE article_url='{article_url}'")
        check("评论明细已清空", left == "0", left)
        cnt = mysql(f"SELECT comment_count FROM campus_article_socials WHERE url='{article_url}'")
        check("删评论计数回落 0", cnt == "0", cnt)

    # 转发（不去重）
    r = req("POST", JAVA, "/api/campus/articles/repost", student,
            json={"url": article_url, "content": "  P5B 转发  "})
    check("repost 首次", r.status_code == 200 and r.json() == {"ok": True, "count": 1},
          f"{r.status_code} {r.text[:160]}")
    r = req("POST", JAVA, "/api/campus/articles/repost", student, json={"url": article_url, "content": ""})
    check("repost 第二次不去重", r.status_code == 200 and r.json() == {"ok": True, "count": 2},
          f"{r.status_code} {r.text[:160]}")
    reposts = mysql(f"SELECT COUNT(*) FROM campus_article_reposts WHERE article_url='{article_url}'")
    check("转发明细 2 行", reposts == "2", reposts)
    content = mysql(f"SELECT content FROM campus_article_reposts WHERE article_url='{article_url}' ORDER BY id LIMIT 1")
    check("转发附言 trim", content == "P5B 转发", content)
    parity_status("repost 附言超长 422", "POST", "/api/campus/articles/repost", student, 422,
                  json={"url": article_url, "content": "x" * 121})
    parity_status("like 短 url 422", "POST", "/api/campus/articles/like", student, 422,
                  json={"url": "abc"})

    parity("GET", f"/api/campus/interactions?urls={article_url}", student, label="全链路后互动")

    # ==================== 5. 清理 ====================
    for table in ("campus_article_comments", "campus_article_likes", "campus_article_favorites",
                  "campus_article_reposts", "campus_article_socials"):
        mysql(f"DELETE FROM {table} WHERE article_url='{article_url}' AND article_url LIKE '%/p5b/smoke-%'")
    mysql("DELETE FROM campus_article_socials WHERE url LIKE '%/p5b/smoke-%'")
    mysql("DELETE FROM campus_article_comments WHERE article_url LIKE '%/p5b/%'")
    mysql("DELETE FROM campus_article_likes WHERE article_url LIKE '%/p5b/%'")
    mysql("DELETE FROM campus_article_favorites WHERE article_url LIKE '%/p5b/%'")
    mysql("DELETE FROM campus_article_reposts WHERE article_url LIKE '%/p5b/%'")
    left = mysql(f"SELECT COUNT(*) FROM campus_article_socials WHERE url='{article_url}'")
    check("cleanup 汇总行", left == "0", left)

    passed = sum(1 for _, ok, _ in results if ok)
    print(f"\n{passed}/{len(results)} passed")
    failed = [r for r in results if not r[1]]
    for name, _, detail in failed:
        print("FAILED:", name, "::", detail)
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
