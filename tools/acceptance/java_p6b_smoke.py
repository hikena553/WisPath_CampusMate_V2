"""P6-B 验收：社交关系与好友设置 11 个接口（/api/social/*）对拍与端到端冒烟。

用法：python tools/acceptance/java_p6b_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

对拍口径：
- 只读接口两侧逐字节精确对拍（同库同数据：关系、通讯录、互动消息、好友设置）；
- 写接口先只在 Java 侧执行并校验落库，再用两侧读同一张表做精确对拍
  （关注/取关虽然幂等，但「标记已读」二次执行会返回 0，不能两侧都跑）；
- 互动消息的 created_at 由 SQL 精确指定，保证倒序稳定；
- 收尾按 id 清理 user_follows / forum_messages / user_friend_settings / 新建帖子。
"""
from __future__ import annotations

import sys
import time
from pathlib import Path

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


def main() -> int:
    wait_health()
    student, stu = login(JAVA, "2024001", "123456")   # id=9 张三
    student2, stu2 = login(JAVA, "2024002", "123456")  # id=10 李四
    admin, admin_user = login(JAVA, "admin", "admin123")
    check("logins", bool(student and student2 and admin))
    if not (student and student2 and admin):
        return 1
    uid1, uid2, uid_admin = stu["id"], stu2["id"], admin_user["id"]
    stamp = int(time.time())
    created_posts: list[int] = []

    def cleanup() -> None:
        ids = f"({uid_admin},{uid1},{uid2})"
        sql(f"DELETE FROM user_follows WHERE follower_id IN {ids} OR following_id IN {ids}")
        sql(f"DELETE FROM forum_messages WHERE user_id IN {ids} OR actor_id IN {ids}")
        sql(f"DELETE FROM user_friend_settings WHERE user_id IN {ids} OR peer_id IN {ids}")
        for pid in created_posts:
            sql(f"DELETE FROM community_posts WHERE id = {pid}")

    cleanup()

    try:
        # ==================== 1. 鉴权语义 ====================
        parity_status("no token relation 401", "GET", f"/api/social/relation/{uid2}", None, 401)
        parity_status("no token follow 401", "POST", f"/api/social/follow/{uid2}", None, 401)
        parity_status("no token contacts 401", "GET", "/api/social/contacts", None, 401)
        parity_status("no token suggestions 401", "GET", "/api/social/suggestions", None, 401)
        parity_status("no token forum-messages 401", "GET", "/api/social/forum-messages", None, 401)
        parity_status("no token forum read 401", "PUT", "/api/social/forum-messages/read", None, 401)
        parity_status("no token unread-count 401", "GET", "/api/social/forum-messages/unread-count",
                      None, 401)
        parity_status("no token friend-settings 401", "GET", "/api/social/friend-settings", None, 401)
        parity_status("no token friend-setting 401", "GET",
                      f"/api/social/friend-settings/{uid2}", None, 401)
        parity_status("no token friend-setting put 401", "PUT",
                      f"/api/social/friend-settings/{uid2}", None, 401, json={"care": True})

        # ==================== 2. 关注关系只读 ====================
        parity("GET", f"/api/social/relation/{uid2}", student, label="初始未关注")
        relation = req("GET", JAVA, f"/api/social/relation/{uid2}", student).json()
        check("relation 字段集",
              set(relation) == {"is_following", "is_follower", "is_friend",
                                "following", "followers", "friends"}, str(list(relation)))
        check("relation 初始全 false",
              relation["is_following"] is False and relation["is_follower"] is False
              and relation["is_friend"] is False, str(relation))
        parity("GET", f"/api/social/relation/{uid1}", student, label="看自己")
        parity_status("relation 用户不存在 404", "GET", "/api/social/relation/99999999",
                      student, 404)

        # ==================== 3. 关注 / 取关写链路 ====================
        parity("POST", f"/api/social/follow/{uid2}", student, label="首次关注")
        check("关注落库",
              sql(f"SELECT COUNT(*) FROM user_follows WHERE follower_id={uid1} "
                  f"AND following_id={uid2}") == "1")
        msg = sql(f"SELECT kind, content FROM forum_messages WHERE user_id={uid2} "
                  f"AND actor_id={uid1} AND kind='FOLLOW'")
        check("关注推送新粉丝消息", msg.startswith("FOLLOW\t") and "关注了你" in msg, msg)
        parity("POST", f"/api/social/follow/{uid2}", student, label="重复关注幂等")
        parity_status("关注自己 400", "POST", f"/api/social/follow/{uid1}", student, 400)
        parity_status("关注不存在 404", "POST", "/api/social/follow/99999999", student, 404)

        parity("GET", "/api/social/contacts?tab=following", student)
        following = req("GET", JAVA, "/api/social/contacts?tab=following", student).json()
        check("following 页签含被关注者",
              [row["id"] for row in following] == [uid2], str([r["id"] for r in following]))
        if following:
            check("contact 字段集",
                  set(following[0]) == {"id", "name", "username", "avatar", "role", "college",
                                        "class_name", "signature", "is_following", "is_follower",
                                        "is_friend"}, str(list(following[0])))
            check("contact 关系标记", following[0]["is_following"] is True
                  and following[0]["is_follower"] is False
                  and following[0]["is_friend"] is False, str(following[0]))
        parity("GET", "/api/social/contacts?tab=followers", student2)
        parity("GET", "/api/social/contacts", student, label="friends 默认空")
        parity("GET", f"/api/social/contacts?tab=following&keyword={stu2['name'][:1]}", student)
        parity("GET", f"/api/social/contacts?tab=following&keyword=zzzz", student)

        # 互关 → 好友
        parity("POST", f"/api/social/follow/{uid1}", student2, label="回关成好友")
        parity("GET", "/api/social/contacts", student, label="好友页签")
        parity("GET", "/api/social/contacts", student2, label="好友页签对侧")
        friends = req("GET", JAVA, "/api/social/contacts", student).json()
        check("friends 页签是互关",
              [row["id"] for row in friends] == [uid2] and friends[0]["is_friend"] is True,
              str([(r["id"], r["is_friend"]) for r in friends]))
        parity("GET", f"/api/social/relation/{uid2}", student, label="互关后")
        relation = req("GET", JAVA, f"/api/social/relation/{uid2}", student).json()
        check("互关关系标记", relation["is_following"] is True and relation["is_follower"] is True
              and relation["is_friend"] is True and relation["friends"] >= 1, str(relation))

        # 推荐关注：排除自己与已关注
        parity("GET", "/api/social/suggestions", student)
        parity("GET", "/api/social/suggestions?limit=3", student2)
        suggests = req("GET", JAVA, "/api/social/suggestions", student).json()
        check("suggestions 不含自己与已关注",
              uid1 not in [u["id"] for u in suggests] and uid2 not in [u["id"] for u in suggests],
              str([u["id"] for u in suggests])[:120])
        if suggests:
            check("suggest 字段集",
                  set(suggests[0]) == {"id", "name", "username", "avatar", "role", "college",
                                       "class_name", "signature"}, str(list(suggests[0])))

        parity("DELETE", f"/api/social/follow/{uid2}", student, label="取关")
        check("取关落库",
              sql(f"SELECT COUNT(*) FROM user_follows WHERE follower_id={uid1} "
                  f"AND following_id={uid2}") == "0")
        check("取关撤回未读新粉丝消息",
              sql(f"SELECT COUNT(*) FROM forum_messages WHERE user_id={uid2} "
                  f"AND actor_id={uid1} AND kind='FOLLOW'") == "0")
        parity("DELETE", f"/api/social/follow/{uid2}", student, label="重复取关")
        parity_status("取关自己 400", "DELETE", f"/api/social/follow/{uid1}", student, 400)
        parity_status("取关不存在 404", "DELETE", "/api/social/follow/99999999", student, 404)

        # ==================== 4. 参数边界 ====================
        parity_status("contacts 非法页签 400", "GET", "/api/social/contacts?tab=bogus", student, 400)
        parity_status("contacts limit=0 422", "GET", "/api/social/contacts?limit=0", student, 422)
        parity_status("contacts limit=501 422", "GET", "/api/social/contacts?limit=501", student, 422)
        parity_status("suggestions limit=0 422", "GET", "/api/social/suggestions?limit=0",
                      student, 422)
        parity_status("suggestions limit=31 422", "GET", "/api/social/suggestions?limit=31",
                      student, 422)

        # ==================== 5. 论坛互动消息 ====================
        r = req("POST", JAVA, "/api/community/posts", student2,
                json={"category": "分享", "title": f"P6B 互动帖 {stamp}",
                      "content": "对拍用的帖子正文，互动消息封面取它的首图。",
                      "images": ["https://example.com/p6b-cover.png"]})
        check("造帖 200", r.status_code == 200, f"{r.status_code} {r.text[:160]}")
        pid = r.json().get("id") if r.status_code == 200 else None
        if pid:
            created_posts.append(pid)
        check("造帖成功", bool(pid), str(r.text[:160]))

        pairs = [
            (f"{uid2}", f"{uid1}", "LIKE", f"{pid}", "'P6B 互动帖'", "NULL", 0, "3"),
            (f"{uid2}", f"{uid1}", "COMMENT", f"{pid}", "'P6B 互动帖'", "'很棒的内容'", 0, "2"),
            (f"{uid2}", f"{uid1}", "FOLLOW", "NULL", "NULL", "'张三 关注了你'", 1, "1"),
            (f"{uid2}", f"{uid_admin}", "FAVORITE", "99999999", "'已删除的帖子'", "NULL", 0, "0"),
            (f"{uid2}", "987654", "LIKE", "NULL", "NULL", "NULL", 0, "4"),
        ]
        for user_id, actor_id, kind, post_id, title, content, is_read, minutes in pairs:
            sql("INSERT INTO forum_messages (user_id, actor_id, kind, post_id, post_title, content,"
                f" is_read, created_at) VALUES ({user_id}, {actor_id}, '{kind}', {post_id}, {title},"
                f" {content}, {is_read}, DATE_SUB(NOW(), INTERVAL {minutes} MINUTE))")

        parity("GET", "/api/social/forum-messages", student2)
        parity("GET", "/api/social/forum-messages?kind=like", student2)
        parity("GET", "/api/social/forum-messages?kind=comment", student2)
        parity("GET", "/api/social/forum-messages?kind=follow", student2)
        parity("GET", "/api/social/forum-messages?unread_only=true", student2)
        parity("GET", "/api/social/forum-messages?limit=2&offset=1", student2)
        parity("GET", "/api/social/forum-messages", student, label="他人消息为空")
        messages = req("GET", JAVA, "/api/social/forum-messages", student2).json()
        check("互动消息条数", len(messages) == 5, f"count={len(messages)}")
        if messages:
            check("forum message 字段集",
                  set(messages[0]) == {"id", "kind", "actor_id", "post_id", "post_title",
                                       "post_cover", "content", "is_read", "created_at",
                                       "actor_name", "actor_avatar"}, str(list(messages[0])))
            by_kind = {m["kind"]: m for m in messages}
            check("kind 输出小写", set(by_kind) == {"like", "comment", "follow", "favorite"},
                  str(sorted(by_kind)))
            check("互动消息封面取帖子首图",
                  by_kind["like"].get("post_cover") == "https://example.com/p6b-cover.png"
                  or any(m.get("post_cover") == "https://example.com/p6b-cover.png" for m in messages),
                  str([(m["kind"], m["post_cover"]) for m in messages]))
            check("帖子不存在时封面为空",
                  by_kind["favorite"]["post_cover"] is None
                  and by_kind["favorite"]["post_title"] == "已删除的帖子",
                  str(by_kind["favorite"]))
            check("已注销用户兜底",
                  any(m["actor_name"] == "已注销用户" for m in messages),
                  str([(m["actor_id"], m["actor_name"]) for m in messages]))
            created = [m["created_at"] for m in messages]
            check("互动消息按时间倒序", created == sorted(created, reverse=True), str(created))
        parity_status("forum kind 非法 400", "GET", "/api/social/forum-messages?kind=zzz",
                      student2, 400)
        parity_status("forum limit=0 422", "GET", "/api/social/forum-messages?limit=0",
                      student2, 422)
        parity_status("forum limit=101 422", "GET", "/api/social/forum-messages?limit=101",
                      student2, 422)
        parity_status("forum offset=-1 422", "GET", "/api/social/forum-messages?offset=-1",
                      student2, 422)

        parity("GET", "/api/social/forum-messages/unread-count", student2)
        unread = req("GET", JAVA, "/api/social/forum-messages/unread-count", student2).json()
        db_unread = sql(f"SELECT COUNT(*) FROM forum_messages WHERE user_id={uid2} "
                        f"AND is_read=0")
        check("未读数与库一致", str(unread.get("count")) == db_unread,
              f"api={unread} db={db_unread}")
        check("未读数 > 0", unread.get("count", 0) > 0, str(unread))

        # 标记已读：只在 Java 侧执行（二次执行会返回 0，不能两侧都跑）
        target_ids = [m["id"] for m in messages[:2]]
        id_list = ",".join(str(i) for i in target_ids)
        unread_before = int(sql(f"SELECT COUNT(*) FROM forum_messages WHERE user_id={uid2} "
                               f"AND is_read=0 AND id IN ({id_list})"))
        r = req("PUT", JAVA, "/api/social/forum-messages/read", student2, json={"ids": target_ids})
        check("标记已读 200", r.status_code == 200, f"{r.status_code} {r.text[:120]}")
        check("标记已读条数", r.json().get("updated") == unread_before,
              f"api={r.text[:120]} expect={unread_before}")
        parity("GET", "/api/social/forum-messages?unread_only=true", student2, label="已读后")
        r = req("PUT", JAVA, "/api/social/forum-messages/read", student2, json={})
        check("全部已读 200", r.status_code == 200, f"{r.status_code} {r.text[:120]}")
        check("全部已读条数", r.json().get("updated", 0) >= 1, str(r.text[:120]))
        parity("GET", "/api/social/forum-messages/unread-count", student2, label="全部已读")
        parity("GET", "/api/social/forum-messages", student2, label="已读态快照")

        # ==================== 6. 好友设置 ====================
        # 先建立双向好友关系，后续设置互不干扰
        req("POST", JAVA, f"/api/social/follow/{uid2}", student)
        req("POST", JAVA, f"/api/social/follow/{uid1}", student2)

        parity("GET", "/api/social/friend-settings", student, label="初始空")
        parity("GET", f"/api/social/friend-settings/{uid2}", student, label="初始默认")
        state = req("GET", JAVA, f"/api/social/friend-settings/{uid2}", student).json()
        check("friend setting state 结构", set(state) == {"mine", "peer"}, str(list(state)))
        check("friend setting 字段集",
              set(state["mine"]) == {"peer_id", "remark", "care", "mute", "blocked",
                                     "hide_peer_posts", "hide_my_posts", "intimacy"},
              str(list(state["mine"])))
        check("friend setting 默认值", state["mine"]["remark"] == ""
              and state["mine"]["intimacy"] == "" and state["mine"]["care"] is False,
              str(state["mine"]))

        r = req("PUT", JAVA, f"/api/social/friend-settings/{uid2}", student,
                json={"remark": "小李", "care": True, "intimacy": "buddy"})
        check("好友设置写 200", r.status_code == 200, f"{r.status_code} {r.text[:160]}")
        mine = r.json().get("mine", {}) if r.status_code == 200 else {}
        check("好友设置写回值", mine.get("remark") == "小李" and mine.get("care") is True
              and mine.get("intimacy") == "buddy" and mine.get("peer_id") == uid2, str(mine))
        check("好友设置落库",
              sql(f"SELECT CONCAT(remark,'|',care,'|',intimacy) FROM user_friend_settings "
                  f"WHERE user_id={uid1} AND peer_id={uid2}") == "小李|1|buddy")
        parity("GET", f"/api/social/friend-settings/{uid2}", student, label="写入后")
        parity("GET", "/api/social/friend-settings", student, label="列表一条")

        # 单向动态权限：李四不让张三看自己的动态
        r = req("PUT", JAVA, f"/api/social/friend-settings/{uid1}", student2,
                json={"hide_my_posts": True})
        check("对侧设置写 200", r.status_code == 200, f"{r.status_code} {r.text[:160]}")
        parity("GET", f"/api/social/friend-settings/{uid2}", student, label="对方设置可见")
        state = req("GET", JAVA, f"/api/social/friend-settings/{uid2}", student).json()
        check("peer 单向生效", state["peer"]["hide_my_posts"] is True
              and state["mine"]["hide_my_posts"] is False, str(state))
        parity("GET", "/api/social/friend-settings", student2, label="对侧列表")

        parity("PUT", f"/api/social/friend-settings/{uid2}", student, label="空 patch 无副作用",
               data={})
        parity("PUT", f"/api/social/friend-settings/{uid2}", student, label="未知字段忽略",
               data={"unknown_field": 1, "mute": True})
        parity("PUT", f"/api/social/friend-settings/{uid2}", student, label="清空亲密关系",
               data={"intimacy": ""})
        check("亲密关系已清空",
              sql(f"SELECT intimacy FROM user_friend_settings WHERE user_id={uid1} "
                  f"AND peer_id={uid2}") == "")

        parity_status("非法亲密关系 400", "PUT", f"/api/social/friend-settings/{uid2}", student, 400,
                      json={"intimacy": "stranger"})
        parity_status("备注超长 422", "PUT", f"/api/social/friend-settings/{uid2}", student, 422,
                      json={"remark": "字" * 33})
        parity_status("亲密关系超长 422", "PUT", f"/api/social/friend-settings/{uid2}", student, 422,
                      json={"intimacy": "x" * 17})
        parity_status("对自己设置 400", "PUT", f"/api/social/friend-settings/{uid1}", student, 400,
                      json={"care": True})
        parity_status("读取自己设置 400", "GET", f"/api/social/friend-settings/{uid1}", student, 400)
        parity_status("对方不存在 404", "PUT", "/api/social/friend-settings/99999999", student, 404,
                      json={"care": True})
        parity_status("读取对方不存在 404", "GET", "/api/social/friend-settings/99999999",
                      student, 404)

        # 备注/亲密关系都清空后「全默认」，其余开关保留
        parity("PUT", f"/api/social/friend-settings/{uid2}", student, label="重置备注",
               data={"remark": "", "care": False})
        status_only("好友设置最终读取", "GET", "/api/social/friend-settings", student, 200)
    finally:
        cleanup()

    passed = sum(1 for _, ok, _ in results if ok)
    failed = [(name, detail) for name, ok, detail in results if not ok]
    print(f"\n{passed}/{len(results)} passed")
    for name, detail in failed:
        print(f"FAILED {name} :: {detail}")
    return 0 if not failed else 1


if __name__ == "__main__":
    raise SystemExit(main())
