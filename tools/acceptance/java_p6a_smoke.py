"""P6-A 验收：交流社区 19 个接口（/api/community/*，翻译 2 个留 Python）对拍与端到端冒烟。

用法：python tools/acceptance/java_p6a_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

对拍口径：
- 只读接口两侧逐字节精确对拍（同库同数据，含 like/follow 状态）；
- 写接口只在 Java 侧执行，随后两侧读取同一张表再对拍，并校验落库；
- 帖子详情会自增浏览数，对拍前把 view_count 归零，保证两侧返回同一条记录；
- 摘要接口用「无外链」与「三条外链 + 正文有图」两类帖子，走确定性分支
  （不触发外网抓取，也不依赖 LLM），逐字对拍。
"""
from __future__ import annotations

import sys
import time
from pathlib import Path
from urllib.parse import quote

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parent))
from java_p5b_smoke import (  # noqa: E402
    JAVA, PY, check, diff_exact, login, mysql, parity, parity_status, req, results, status_only,
)


def wait_health() -> None:
    for base in (JAVA, PY):
        for _ in range(40):
            try:
                if httpx.get(f"{base}/api/health", timeout=2).status_code == 200:
                    break
            except Exception:
                pass
            time.sleep(1)


def sql(query: str) -> str:
    return mysql(query)


def detail_parity(path: str, token: str, post_id: int, label: str) -> None:
    """帖子详情：先归零浏览数，分别请求，两侧再逐字节比对。"""
    sql(f"UPDATE community_posts SET view_count = 0 WHERE id = {post_id}")
    jr = req("GET", JAVA, path, token)
    sql(f"UPDATE community_posts SET view_count = 0 WHERE id = {post_id}")
    pr = req("GET", PY, path, token)
    if jr.status_code != pr.status_code:
        check(f"parity {path} {label}", False, f"status java={jr.status_code} py={pr.status_code}")
        return
    diff = diff_exact(jr.json(), pr.json())
    check(f"parity {path} {label}", diff is None, diff or "ok")


def main() -> int:
    wait_health()
    student, stu = login(JAVA, "2024001", "123456")   # id=9 张三
    student2, stu2 = login(JAVA, "2024002", "123456")  # id=10 李四
    admin, admin_user = login(JAVA, "admin", "admin123")
    check("logins", bool(student and student2 and admin))
    if not (student and student2 and admin):
        return 1
    uid1, uid2 = stu["id"], stu2["id"]

    stamp = int(time.time())
    created_posts: list[int] = []
    created_circles: list[int] = []

    try:
        # ==================== 1. 鉴权语义 ====================
        parity_status("no token circles 401", "GET", "/api/community/circles", None, 401)
        status_only("no token posts 401", "GET", "/api/community/posts", None, 401)
        status_only("no token hot 401", "GET", "/api/community/hot", None, 401)

        # ==================== 2. 圈子只读对拍 ====================
        parity("GET", "/api/community/circles", student)
        parity("GET", "/api/community/circles", student2)
        circles = req("GET", JAVA, "/api/community/circles", student).json()
        check("circles 非空", len(circles) > 0, f"count={len(circles)}")
        if circles:
            first = circles[0]
            check("circle 字段集",
                  set(first) == {"id", "name", "description", "category", "owner_id", "owner_name",
                                 "member_count", "joined", "is_owner", "is_media", "created_at"},
                  str(list(first)))
            joined_first = [c["joined"] for c in circles]
            check("circles 已加入优先", joined_first == sorted(joined_first, reverse=True), str(joined_first[:6]))

        # ==================== 3. 帖子列表只读对拍 ====================
        parity("GET", "/api/community/posts", student)
        parity("GET", "/api/community/posts?page_size=5&page=2", student)
        parity("GET", "/api/community/posts?sort=hot&page_size=5", student)
        parity("GET", "/api/community/posts?sort=new&page_size=3", student2)
        parity("GET", "/api/community/posts/mine", student)
        parity("GET", "/api/community/posts/mine?limit=3", student2)
        parity("GET", f"/api/community/users/{uid1}/posts", student2)
        parity("GET", f"/api/community/users/{uid2}/posts", student)
        parity("GET", f"/api/community/users/1/posts?limit=5", student)
        parity("GET", "/api/community/following", student)
        parity("GET", "/api/community/recommend?limit=8&days=365", student)
        parity("GET", "/api/community/hot?limit=5", student)

        posts = req("GET", JAVA, "/api/community/posts?page_size=5", student).json()
        if posts:
            p0 = posts[0]
            check("post 字段集",
                  set(p0) == {"id", "student_id", "category", "title", "content", "cover_text",
                              "view_count", "like_count", "comment_count", "created_at",
                              "author_name", "author_avatar", "author_is_following", "liked",
                              "images", "cover_image", "summary", "summary_ai",
                              "circle_id", "circle_name"},
                  str(list(p0)))
            check("列表正文截断 120 字",
                  len(p0["content"]) <= 121, f"len={len(p0['content'])}")
            keyword = p0["title"][:2]
            parity("GET", f"/api/community/posts?q={quote(keyword)}&page_size=5", student,
                   label=f"q={keyword}")
            category = p0["category"]
            parity("GET", f"/api/community/posts?category={quote(category)}&page_size=5", student,
                   label=f"category={category}")
            if p0["circle_id"]:
                parity("GET", f"/api/community/posts?circle_id={p0['circle_id']}", student)
            detail_parity(f"/api/community/posts/{p0['id']}", student, p0["id"], "existing post")
            parity("GET", f"/api/community/posts/{p0['id']}/comments", student)

        # ==================== 4. 圈子写链路 ====================
        circle_name = f"P6A-circle-{stamp}"
        r = req("POST", JAVA, "/api/community/circles", student,
                json={"name": circle_name, "description": "对拍用圈子", "category": "技术"})
        check("create circle 200", r.status_code == 200, f"{r.status_code} {r.text[:160]}")
        circle = r.json() if r.status_code == 200 else {}
        cid = circle.get("id")
        if cid:
            created_circles.append(cid)
        check("create circle 字段", circle.get("name") == circle_name and circle.get("category") == "技术"
              and circle.get("owner_id") == uid1 and circle.get("member_count") == 1
              and circle.get("joined") is True and circle.get("is_owner") is True
              and circle.get("is_media") is False, str(circle))

        parity_status("dup circle 400", "POST", "/api/community/circles", student, 400,
                      json={"name": circle_name})
        parity_status("short name 422/400", "POST", "/api/community/circles", student, 400,
                      json={"name": "x"})
        status_only("circle 落库", "GET", "/api/community/circles", student, 200)
        db_members = sql(f"SELECT COUNT(*) FROM community_circle_members WHERE circle_id = {cid}")
        check("圈主成员已落库", db_members == "1", f"members={db_members}")

        if cid:
            parity("POST", f"/api/community/circles/{cid}/join", student2, label="join")
            parity("GET", "/api/community/circles", student2, label="after join")
            parity_status("owner leave 400", "DELETE", f"/api/community/circles/{cid}/join", student, 400)
            parity("DELETE", f"/api/community/circles/{cid}/join", student2, label="student2 leave")
            # 退圈后重新加入，后面的「圈内发帖」用得到成员身份
            req("POST", JAVA, f"/api/community/circles/{cid}/join", student2)
            status_only("join nonexistent 404", "POST", "/api/community/circles/99999999/join", student, 404)

        # ==================== 5. 发帖写链路 ====================
        long_content = "第一段：这是对拍用的帖子正文内容。" * 12
        parity_status("bad category 400", "POST", "/api/community/posts", student2, 400,
                      json={"category": "不存在", "title": "t", "content": "c"})
        parity_status("empty title 400", "POST", "/api/community/posts", student2, 400,
                      json={"category": "技术", "title": "   ", "content": "c"})
        parity_status("long title 400", "POST", "/api/community/posts", student2, 400,
                      json={"category": "技术", "title": "x" * 101, "content": "c"})
        parity_status("empty content 400", "POST", "/api/community/posts", student2, 400,
                      json={"category": "技术", "title": "标题", "content": "  "})
        parity_status("missing title 422", "POST", "/api/community/posts", student2, 422,
                      json={"category": "技术", "content": "c"})
        status_only("circle post not member 400", "POST", "/api/community/posts", admin,
                   400, json={"category": "技术", "title": "圈外发帖", "content": "c", "circle_id": cid})
        status_only("circle post missing circle 404", "POST", "/api/community/posts", student,
                    404, json={"category": "技术", "title": "圈外发帖", "content": "c", "circle_id": 99999999})

        if cid:
            r = req("POST", JAVA, "/api/community/posts", student2,
                    json={"category": "技术", "title": f"  P6A 圈子帖 {stamp}  ",
                          "content": long_content, "cover_text": "  封面语  ",
                          "circle_id": cid,
                          "images": ["https://cdn.example.com/p6a-1.png",
                                     " https://cdn.example.com/p6a-2.png ", ""]})
            check("create circle post 200", r.status_code == 200, f"{r.status_code} {r.text[:160]}")
            cp = r.json() if r.status_code == 200 else {}
            pid_circle = cp.get("id")
            if pid_circle:
                created_posts.append(pid_circle)
            check("create post 字段",
                  cp.get("title") == f"P6A 圈子帖 {stamp}" and cp.get("cover_text") == "封面语"
                  and cp.get("circle_id") == cid and cp.get("circle_name") == circle_name
                  and cp.get("images") == ["https://cdn.example.com/p6a-1.png",
                                           "https://cdn.example.com/p6a-2.png"]
                  and cp.get("cover_image") == "https://cdn.example.com/p6a-1.png"
                  and cp.get("view_count") == 0 and cp.get("like_count") == 0
                  and cp.get("comment_count") == 0, str(cp)[:300])
            db_images = sql(f"SELECT images FROM community_posts WHERE id = {pid_circle}")
            check("images 落库为 JSON 数组", db_images.startswith("[\"https://cdn.example.com/p6a-1.png\""),
                  db_images[:120])
            if pid_circle:
                detail_parity(f"/api/community/posts/{pid_circle}", student, pid_circle, "circle post")

        r = req("POST", JAVA, "/api/community/posts", student,
                json={"category": "分享", "title": f"P6A 广场帖 {stamp}", "content": long_content})
        check("create global post 200", r.status_code == 200, f"{r.status_code} {r.text[:160]}")
        gp = r.json() if r.status_code == 200 else {}
        pid = gp.get("id")
        if pid:
            created_posts.append(pid)
        check("global post 默认无图", gp.get("images") == [] and gp.get("cover_image") is None,
              str(gp.get("images")))
        check("列表正文截断", len(gp.get("content") or "") == len(long_content), "详情全文")

        if pid:
            parity("GET", f"/api/community/posts?q={quote('P6A 广场帖')}", student, label="search new post")
            parity("GET", "/api/community/posts/mine", student, label="mine after create")
            parity("GET", f"/api/community/users/{uid1}/posts", student2, label="user posts after create")
            detail_parity(f"/api/community/posts/{pid}", student, pid, "global post")
            list_view = req("GET", JAVA, f"/api/community/posts?q={quote('P6A 广场帖')}", student).json()
            check("广场帖出现在搜索列表", any(p["id"] == pid for p in list_view), str(len(list_view)))
            check("列表里正文被截断",
                  all(len(p["content"]) <= 121 for p in list_view),
                  str([len(p["content"]) for p in list_view]))

            # ==================== 6. 点赞 ====================
            r1 = req("POST", JAVA, f"/api/community/posts/{pid}/like", student2)
            check("like 200 首次", r1.status_code == 200 and r1.json() == {"liked": True, "count": 1},
                  f"{r1.status_code} {r1.text[:120]}")
            r2 = req("POST", PY, f"/api/community/posts/{pid}/like", student2)
            check("unlike(Python) 计数归零", r2.json() == {"liked": False, "count": 0}, r2.text[:120])
            req("POST", JAVA, f"/api/community/posts/{pid}/like", student2)
            detail_parity(f"/api/community/posts/{pid}", student, pid, "liked state")
            likes = sql(f"SELECT COUNT(*) FROM community_likes WHERE post_id = {pid}")
            check("like 落库", likes == "1", likes)
            msg_kind = sql(f"SELECT kind FROM forum_messages WHERE user_id = {uid1} AND post_id = {pid} LIMIT 1")
            check("点赞写入论坛互动消息", msg_kind == "LIKE", msg_kind)
            status_only("like self 不打扰", "POST", f"/api/community/posts/{pid}/like", student, 200)
            self_msg = sql(f"SELECT COUNT(*) FROM forum_messages WHERE user_id = {uid1} AND post_id = {pid} AND actor_id = {uid1}")
            check("自己赞自己不写消息", self_msg == "0", self_msg)

            # ==================== 7. 评论 ====================
            r = req("POST", JAVA, f"/api/community/posts/{pid}/comments", student2,
                    json={"content": f"  P6A 评论 {stamp}  "})
            check("create comment 200", r.status_code == 200, f"{r.status_code} {r.text[:160]}")
            comment = r.json() if r.status_code == 200 else {}
            comment_id = comment.get("id")
            check("comment 字段", comment.get("content") == f"P6A 评论 {stamp}"
                  and comment.get("post_id") == pid and comment.get("student_id") == uid2
                  and comment.get("author_name") == stu2["name"], str(comment)[:200])
            parity("GET", f"/api/community/posts/{pid}/comments", student, label="after comment")
            parity_status("comment 空内容 400", "POST", f"/api/community/posts/{pid}/comments",
                          student2, 400, json={"content": "   "})
            parity_status("comment 缺字段 422", "POST", f"/api/community/posts/{pid}/comments",
                          student2, 422, json={})
            db_count = sql(f"SELECT comment_count FROM community_posts WHERE id = {pid}")
            check("comment_count 自增", db_count == "1", db_count)
            msg_kind = sql(f"SELECT kind FROM forum_messages WHERE user_id = {uid1} AND post_id = {pid} AND kind = 'COMMENT' LIMIT 1")
            check("评论写入论坛互动消息", msg_kind == "COMMENT", msg_kind)

            # 第三方删评论 403；评主删自己的评论 200
            if comment_id:
                parity_status("第三方删评论 403", "DELETE", f"/api/community/comments/{comment_id}",
                              admin, 403)
                status_only("comment owner delete 200", "DELETE",
                            f"/api/community/comments/{comment_id}", student2, 200)
                db_count = sql(f"SELECT comment_count FROM community_posts WHERE id = {pid}")
                check("comment_count 回落", db_count == "0", db_count)
            r = req("POST", JAVA, f"/api/community/posts/{pid}/comments", admin, json={"content": "管理员评论"})
            admin_comment = r.json() if r.status_code == 200 else {}
            if admin_comment.get("id"):
                status_only("post owner delete other's comment 200", "DELETE",
                            f"/api/community/comments/{admin_comment['id']}", student, 200)
            parity_status("delete missing comment 404", "DELETE",
                          "/api/community/comments/99999999", student, 404)

            # ==================== 8. 编辑帖子 ====================
            r = req("PUT", JAVA, f"/api/community/posts/{pid}", student,
                    json={"title": f"P6A 改标题 {stamp}"})
            check("update post 200", r.status_code == 200
                  and r.json().get("title") == f"P6A 改标题 {stamp}"
                  and r.json().get("content") == long_content, f"{r.status_code} {r.text[:160]}")
            r = req("PUT", JAVA, f"/api/community/posts/{pid}", student,
                    json={"images": ["https://cdn.example.com/p6a-upd.png"], "cover_text": " 新封面 "})
            check("update images/cover", r.status_code == 200
                  and r.json().get("images") == ["https://cdn.example.com/p6a-upd.png"]
                  and r.json().get("cover_text") == "新封面"
                  and r.json().get("cover_image") == "https://cdn.example.com/p6a-upd.png",
                  f"{r.status_code} {r.text[:200]}")
            parity_status("update bad category 400", "PUT", f"/api/community/posts/{pid}",
                          student, 400, json={"category": "不存在"})
            parity_status("update other's post 404", "PUT", f"/api/community/posts/{pid}",
                          student2, 404, json={"title": "x"})

            # ==================== 9. 摘要 ====================
            r = req("POST", JAVA, "/api/community/posts", student,
                    json={"category": "分享", "title": f"P6A 摘要帖 {stamp}",
                          "content": "今天学校举办了程序设计大赛，共有三百名同学参加。"
                                     "比赛持续六个小时，最终评出一等奖十名。\n来源：绵小城新闻网"})
            sp1 = r.json().get("id") if r.status_code == 200 else None
            if sp1:
                created_posts.append(sp1)
            r = req("POST", JAVA, "/api/community/posts", student,
                    json={"category": "资讯", "title": f"P6A 汇总帖 {stamp}",
                          "content": "本期导读：校园资讯速览。\n"
                                     "1. 学校召开教学工作会议\n"
                                     "来源：https://www.mycc.edu.cn/p6a/news-1.htm\n"
                                     "2. 图书馆延长开放时间\n"
                                     "来源：https://www.mycc.edu.cn/p6a/news-2.htm\n"
                                     "3. 冬季运动会报名开始\n"
                                     "来源：https://www.mycc.edu.cn/p6a/news-3.htm\n"
                                     '<img src="https://cdn.example.com/p6a-cover.png">'})
            sp2 = r.json().get("id") if r.status_code == 200 else None
            if sp2:
                created_posts.append(sp2)

            if sp1:
                parity("GET", f"/api/community/posts/{sp1}/summary", student, label="local summary")
                body = req("GET", JAVA, f"/api/community/posts/{sp1}/summary", student).json()
                check("摘要字段集",
                      set(body) == {"summary", "ai_generated", "source_links", "source_url", "cover_image"},
                      str(list(body)))
                check("本地摘要不造假", body["summary"].startswith("今天学校举办了程序设计大赛")
                      and body["source_links"] == [] and body["cover_image"] is None, str(body)[:200])
            if sp2:
                # 首次调用会把抓到的封面回填进 images，之后两侧的「是否需要抓原文」判断会不同，
                # 因此先取 Java 结果，清空 images 后再取 Python 结果，逐字对拍。
                jr = req("GET", JAVA, f"/api/community/posts/{sp2}/summary", student)
                sql(f"UPDATE community_posts SET images = NULL WHERE id = {sp2}")
                pr = req("GET", PY, f"/api/community/posts/{sp2}/summary", student)
                diff = diff_exact(jr.json(), pr.json()) if jr.status_code == pr.status_code == 200 else \
                    f"status java={jr.status_code} py={pr.status_code}"
                check("parity digest summary", diff is None, diff or "ok")
                body = jr.json()
                check("汇总摘要带三条链接", len(body["source_links"]) == 3
                      and body["source_url"] == "https://www.mycc.edu.cn/p6a/news-1.htm",
                      str(body)[:300])
                check("汇总摘要含条目标题", "学校召开教学工作会议" in (body["summary"] or "")
                      and "冬季运动会报名开始" in (body["summary"] or ""), str(body["summary"])[:200])
                # 汇总帖正文里的配图属于各条资讯，不当封面（统一文字封面）
                detail_parity(f"/api/community/posts/{sp2}", student, sp2, "digest post")
                digest = req("GET", JAVA, f"/api/community/posts/{sp2}", student).json()
                check("汇总帖不拿正文配图当封面", digest.get("cover_image") is None
                      and digest.get("images") == [] and body.get("cover_image") is None,
                      str(digest.get("cover_image")))
                db_images = sql(f"SELECT IFNULL(images, 'NULL') FROM community_posts WHERE id = {sp2}")
                check("无需回填 images", db_images == "NULL", db_images[:160])
            parity_status("summary missing post 404", "GET", "/api/community/posts/99999999/summary",
                          student, 404)

            # ==================== 10. 删除帖子 ====================
            parity_status("delete other's post 403", "DELETE", f"/api/community/posts/{pid}",
                          student2, 403)
            status_only("admin delete post 200", "DELETE", f"/api/community/posts/{pid}", admin, 200)
            status_only("deleted post 404", "GET", f"/api/community/posts/{pid}", student, 404)
            created_posts = [p for p in created_posts if p != pid]
            left = sql(f"SELECT COUNT(*) FROM community_likes WHERE post_id = {pid}")
            check("删除帖子级联清点赞", left == "0", left)

        # ==================== 11. 参数校验 ====================
        parity_status("page=0 → 422", "GET", "/api/community/posts?page=0", student, 422)
        parity_status("page_size=51 → 422", "GET", "/api/community/posts?page_size=51", student, 422)
        parity_status("q 超长 → 422", "GET", f"/api/community/posts?q={'x' * 51}", student, 422)
        parity_status("mine limit=0 → 422", "GET", "/api/community/posts/mine?limit=0", student, 422)
        parity_status("mine limit=201 → 422", "GET", "/api/community/posts/mine?limit=201", student, 422)
        parity_status("user posts limit=101 → 422", "GET", f"/api/community/users/{uid1}/posts?limit=101",
                      student, 422)
        parity_status("recommend limit=31 → 422", "GET", "/api/community/recommend?limit=31", student, 422)
        parity_status("recommend days=0 → 422", "GET", "/api/community/recommend?days=0", student, 422)
        parity_status("hot limit=21 → 422", "GET", "/api/community/hot?limit=21", student, 422)
        parity_status("user posts missing user 404", "GET", "/api/community/users/99999999/posts",
                      student, 404)

        # ==================== 12. 收尾对拍 ====================
        parity("GET", "/api/community/circles", student, label="final")
        parity("GET", "/api/community/posts?page_size=10", student, label="final")
        parity("GET", "/api/community/recommend?limit=8", student, label="final")
        parity("GET", "/api/community/hot?limit=5", student, label="final")
        parity("GET", "/api/community/following", student, label="final")
    finally:
        # ==================== 13. 清理测试数据 ====================
        try:
            if created_posts:
                ids = ",".join(str(i) for i in created_posts)
                sql(f"DELETE FROM community_comments WHERE post_id IN ({ids})")
                sql(f"DELETE FROM community_likes WHERE post_id IN ({ids})")
                sql(f"DELETE FROM forum_messages WHERE post_id IN ({ids})")
                sql(f"DELETE FROM community_posts WHERE id IN ({ids})")
            sql(f"DELETE FROM community_posts WHERE title LIKE 'P6A %'")
            sql(f"DELETE FROM forum_messages WHERE post_title LIKE 'P6A %'")
            if created_circles:
                cids = ",".join(str(i) for i in created_circles)
                sql(f"DELETE FROM community_circle_members WHERE circle_id IN ({cids})")
                sql(f"DELETE FROM community_circles WHERE id IN ({cids})")
            sql(f"DELETE FROM community_circles WHERE name LIKE 'P6A-circle-%'")
            sql(f"DELETE FROM notifications WHERE title = '学生新建圈子' AND content LIKE '%P6A-circle-%'")
            check("测试数据已清理",
                  sql("SELECT COUNT(*) FROM community_posts WHERE title LIKE 'P6A %'") == "0")
        except Exception as exc:  # noqa: BLE001
            check("测试数据清理", False, str(exc))

    passed = sum(1 for _, ok, _ in results if ok)
    failed = len(results) - passed
    print(f"\n==== P6-A 结果：{passed}/{len(results)} 通过，{failed} 失败 ====")
    for name, ok, detail in results:
        if not ok:
            print(f"FAIL {name} :: {detail}")
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
