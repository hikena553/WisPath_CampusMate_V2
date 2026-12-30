"""P7-B 验收：群聊 19 接口（/api/groups/*）对拍与端到端冒烟。

用法：python tools/acceptance/java_p7b_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

对拍口径：
- 只读接口两侧逐字节精确对拍；`online_count` 是进程内 WebSocket 连接数，
  两侧各自维护，不参与比较（另在 ws_flow 中专项断言实时推送）；
- 写接口只在 Java 侧执行并校验落库，随后两侧读同一张表做精确对拍
  （「标记已读」「退群」「解散」等二次执行语义会变，不能两侧都跑）；
- 收尾按名称 P7B- 清理 groups / group_members / group_messages。
"""
from __future__ import annotations

import asyncio
import json
import sys
import time
from pathlib import Path

import httpx
import websockets

sys.path.insert(0, str(Path(__file__).resolve().parent))
from java_p5b_smoke import (  # noqa: E402
    JAVA, PY, check, diff_exact, login, mysql, parity, parity_status, req, results,
)

WS_URL = "ws://127.0.0.1:8081/api/messages/ws"
MARK = "P7B-"


def parity_group(token: str, path: str, label: str = "") -> None:
    """群列表 / 群详情对拍：online_count 是进程内连接状态，两侧各自维护，不参与比较。"""
    jr = req("GET", JAVA, path, token)
    pr = req("GET", PY, path, token)
    name = f"parity GET {path}" + (f" {label}" if label else "")
    if jr.status_code != pr.status_code:
        check(name, False, f"status java={jr.status_code} py={pr.status_code} {jr.text[:120]}")
        return
    java_body, py_body = jr.json(), pr.json()
    for item in (java_body if isinstance(java_body, list) else [java_body]):
        if isinstance(item, dict):
            item["online_count"] = None
    for item in (py_body if isinstance(py_body, list) else [py_body]):
        if isinstance(item, dict):
            item["online_count"] = None
    diff = diff_exact(java_body, py_body)
    check(name, diff is None, diff or f"status={jr.status_code}")


def sql(query: str) -> str:
    return mysql(query)


def cleanup() -> None:
    sql("DELETE gm FROM group_messages gm JOIN `groups` g ON g.id=gm.group_id "
        "WHERE g.name LIKE 'P7B-%'")
    sql("DELETE mem FROM group_members mem JOIN `groups` g ON g.id=mem.group_id "
        "WHERE g.name LIKE 'P7B-%'")
    sql("DELETE FROM `groups` WHERE name LIKE 'P7B-%'")


def wait_health() -> None:
    for base in (JAVA, PY):
        for _ in range(40):
            try:
                if httpx.get(f"{base}/api/health", timeout=2).status_code == 200:
                    break
            except Exception:
                pass
            time.sleep(1)


async def drain(ws, seconds: float = 1.5):
    """读取并丢弃 presence 广播，返回第一条非 presence 事件（没有则 None）。"""
    try:
        while True:
            event = json.loads(await asyncio.wait_for(ws.recv(), timeout=seconds))
            if event.get("type") != "presence":
                return event
    except asyncio.TimeoutError:
        return None


def ws_flow(tok9: str, tok10: str, group_id: int, marker: str) -> None:
    """Java 侧群聊实时推送：入群通知 / 新消息 / 免打扰不推送。"""

    async def run() -> None:
        async with websockets.connect(f"{WS_URL}?token={tok10}") as ws10:
            await drain(ws10)  # 自身 presence
            async with websockets.connect(f"{WS_URL}?token={tok9}") as ws9:
                await drain(ws9)
                await drain(ws10, 0.5)

                joined = req("POST", JAVA, "/api/groups/join", tok10,
                             json={"code": sql(f"SELECT invite_code FROM `groups` WHERE id={group_id}")})
                check("ws 场景下扫码入群成功", joined.status_code == 200
                      and joined.json().get("already_member") is False, joined.text[:160])
                event = await drain(ws9, 5)
                check("ws 群主实时收到 group_member_joined",
                      event is not None and event.get("type") == "group_member_joined"
                      and event.get("group_id") == group_id and event.get("user_id") == 10
                      and event.get("user_name") == "李四", str(event)[:200])

                sent = req("POST", JAVA, f"/api/groups/{group_id}/send", tok9,
                           json={"content": marker})
                check("ws 场景下群发消息成功", sent.status_code == 200, sent.text[:120])
                msg_id = sent.json().get("id")
                pushed = await drain(ws10, 5)
                check("ws 群成员实时收到 new_group_message",
                      pushed is not None and pushed.get("type") == "new_group_message"
                      and pushed.get("group_id") == group_id and pushed.get("id") == msg_id
                      and pushed.get("sender_id") == 9 and pushed.get("content") == marker,
                      str(pushed)[:200])

                muted = req("PATCH", JAVA, f"/api/groups/{group_id}/mute", tok10,
                            json={"muted": True})
                check("ws 场景下免打扰设置成功", muted.status_code == 200, muted.text[:120])
                req("POST", JAVA, f"/api/groups/{group_id}/send", tok9,
                    json={"content": marker + "-muted"})
                silent = await drain(ws10, 2)
                check("ws 免打扰成员收不到群消息推送", silent is None, str(silent)[:200])
                req("PATCH", JAVA, f"/api/groups/{group_id}/mute", tok10, json={"muted": False})

    asyncio.run(run())


def main() -> int:
    wait_health()
    student, _ = login(JAVA, "2024001", "123456")   # id=9 张三
    student2, _ = login(JAVA, "2024002", "123456")  # id=10 李四
    admin, _ = login(JAVA, "admin", "admin123")     # id=1
    check("三个账号登录成功", bool(student and student2 and admin))
    if not (student and student2 and admin):
        return 1

    stamp = str(int(time.time()))
    cleanup()
    gid = None

    try:
        # ==================== 1. 建群与成员落库 ====================
        name = f"{MARK}group-{stamp}"
        resp = req("POST", JAVA, "/api/groups/create", student,
                   json={"name": name, "member_ids": [10, 1]})
        check("建群 200", resp.status_code == 200, resp.text[:160])
        gid = resp.json().get("id")
        check("建群返回 id/name", isinstance(gid, int) and resp.json().get("name") == name,
              resp.text[:160])
        roles = sql(f"SELECT GROUP_CONCAT(CONCAT(user_id,':',role) ORDER BY user_id) "
                    f"FROM group_members WHERE group_id={gid}")
        check("建群成员与角色落库", roles == "1:member,9:owner,10:member", roles)
        check("成员 joined_at 已写 UTC",
              sql(f"SELECT COUNT(*) FROM group_members WHERE group_id={gid} AND joined_at IS NULL") == "0")
        check("群 created_at 已写入",
              sql(f"SELECT COUNT(*) FROM `groups` WHERE id={gid} AND created_at IS NOT NULL") == "1")

        # ==================== 2. 只读接口精确对拍 ====================
        parity("GET", "/api/groups/search/users?keyword=张", student, label="按姓名")
        parity("GET", "/api/groups/search/users?keyword=2024", student, label="按账号")
        parity("GET", "/api/groups/search/users?keyword=李", student2, label="李四视角")
        parity_group(student, "/api/groups", "群列表")
        parity_group(student2, "/api/groups", "群列表李四")
        parity_group(admin, "/api/groups", "群列表管理员")
        parity_group(student, f"/api/groups/{gid}", "群详情")
        parity_group(student2, f"/api/groups/{gid}", "群详情李四")
        parity("GET", f"/api/groups/{gid}/members", student, label="成员列表")
        parity("GET", f"/api/groups/{gid}/messages", student, label="空消息列表")
        parity("GET", f"/api/groups/{gid}/invite", student, label="邀请码")

        # ==================== 3. 鉴权与参数校验 ====================
        for path in ("/api/groups", "/api/groups/search/users?keyword=张", f"/api/groups/{gid}",
                     f"/api/groups/{gid}/members", f"/api/groups/{gid}/messages",
                     f"/api/groups/{gid}/invite"):
            parity_status(f"匿名 {path} 401", "GET", path, None, 401)
        parity_status("匿名建群 401", "POST", "/api/groups/create", None, 401, json={"name": "x"})
        parity_status("匿名入群 401", "POST", "/api/groups/join", None, 401, json={"code": "x"})
        parity_status("匿名发群消息 401", "POST", f"/api/groups/{gid}/send", None, 401,
                      json={"content": "x"})
        parity_status("匿名解散 401", "DELETE", f"/api/groups/{gid}", None, 401)

        parity_status("搜索缺 keyword 422", "GET", "/api/groups/search/users", student, 422)
        parity_status("搜索空 keyword 422", "GET", "/api/groups/search/users?keyword=", student, 422)
        parity_status("群 ID 非数字 422", "GET", "/api/groups/abc", student, 422)
        parity_status("建群缺 name 422", "POST", "/api/groups/create", student, 422, json={})
        parity_status("入群缺 code 422", "POST", "/api/groups/join", student, 422, json={})
        parity_status("群发缺 content 422", "POST", f"/api/groups/{gid}/send", student, 422, json={})
        parity_status("群名过长 400", "PATCH", "/api/groups/999999/name", student, 400,
                      json={"name": "x" * 51})
        parity_status("群名空白 400", "PATCH", "/api/groups/999999/name", student, 400,
                      json={"name": "   "})
        parity_status("邀请码空白 400", "POST", "/api/groups/join", student, 400, json={"code": "  "})
        parity_status("邀请码无效 404", "POST", "/api/groups/join", student, 404,
                      json={"code": f"nope-{stamp}"})
        parity_status("非成员看群详情 403", "GET", "/api/groups/999999", student, 403)
        parity_status("非成员看成员 403", "GET", "/api/groups/999999/members", student, 403)
        parity_status("非成员发消息 403", "POST", "/api/groups/999999/send", student, 403,
                      json={"content": "x"})
        parity_status("非成员标记已读 403", "POST", "/api/groups/999999/read", student, 403)
        parity_status("非成员退群 403", "POST", "/api/groups/999999/leave", student, 403)
        parity_status("非群主解散 403", "DELETE", "/api/groups/999999", student, 403)
        parity_status("普通成员改公告 403", "PUT", f"/api/groups/{gid}/announcement", student2, 403,
                      json={"announcement": "x"})
        parity_status("普通成员改头像 403", "PATCH", f"/api/groups/{gid}/avatar", student2, 403,
                      json={"avatar_url": "/api/files/avatar/x.png"})
        parity_status("普通成员改群名 403", "PATCH", f"/api/groups/{gid}/name", student2, 403,
                      json={"name": f"{MARK}x-{stamp}"})
        parity_status("普通成员取邀请码 403", "GET", f"/api/groups/{gid}/invite", student2, 403)

        # ==================== 4. 群消息 + 未读 ====================
        text = f"{MARK}hello-{stamp}"
        resp = req("POST", JAVA, f"/api/groups/{gid}/send", student, json={"content": text})
        check("群发消息 200", resp.status_code == 200, resp.text[:160])
        group_msg_id = resp.json().get("id")
        check("群发返回 id/created_at",
              isinstance(group_msg_id, int) and len(str(resp.json().get("created_at", ""))) >= 19,
              resp.text[:160])
        check("群消息落库",
              sql(f"SELECT group_id,sender_id,content FROM group_messages WHERE id={group_msg_id}")
              == f"{gid}\t9\t{text}")
        parity("GET", f"/api/groups/{gid}/messages", student, label="含新消息")
        parity_group(student2, f"/api/groups/{gid}", "李四未读 1")
        parity_group(student, f"/api/groups/{gid}", "自己消息不计未读")

        resp = req("POST", JAVA, f"/api/groups/{gid}/read", student2)
        check("群标记已读文案", resp.status_code == 200
              and resp.json().get("message") == "已标记为已读", resp.text[:160])
        check("群标记已读落库",
              sql(f"SELECT COUNT(*) FROM group_members WHERE group_id={gid} AND user_id=10 "
                  f"AND last_read_at IS NOT NULL") == "1")
        parity_group(student2, f"/api/groups/{gid}", "已读后未读 0")

        # ==================== 5. 免打扰 ====================
        resp = req("PATCH", JAVA, f"/api/groups/{gid}/mute", student2, json={"muted": True})
        check("免打扰返回 muted=true", resp.status_code == 200 and resp.json().get("muted") is True,
              resp.text[:160])
        parity_group(student2, f"/api/groups/{gid}", "免打扰后")
        # 已读水位与消息创建时间均为秒级 DATETIME，同秒内无法区分先后，等一秒再发免打扰消息
        time.sleep(1.1)
        req("POST", JAVA, f"/api/groups/{gid}/send", student, json={"content": text + "-muted"})
        parity_group(student2, f"/api/groups/{gid}", "免打扰不计未读")
        muted_unread = req("GET", JAVA, f"/api/groups/{gid}", student2).json()["unread_count"]
        check("免打扰群未读被清零", muted_unread == 0, str(muted_unread))
        req("PATCH", JAVA, f"/api/groups/{gid}/mute", student2, json={"muted": False})
        parity_group(student2, f"/api/groups/{gid}", "取消免打扰")
        unmuted_unread = req("GET", JAVA, f"/api/groups/{gid}", student2).json()["unread_count"]
        check("取消免打扰后未读恢复", unmuted_unread == 1, str(unmuted_unread))

        # ==================== 6. 群设置 ====================
        announcement = f"{MARK}公告-{stamp}"
        resp = req("PUT", JAVA, f"/api/groups/{gid}/announcement", student,
                   json={"announcement": announcement})
        check("更新群公告 200", resp.status_code == 200
              and resp.json().get("announcement") == announcement, resp.text[:160])
        parity_group(student, f"/api/groups/{gid}", "公告后")
        resp = req("PUT", JAVA, f"/api/groups/{gid}/announcement", student, json={"announcement": ""})
        check("空公告存为 null", resp.status_code == 200 and resp.json().get("announcement") is None,
              resp.text[:160])
        req("PUT", JAVA, f"/api/groups/{gid}/announcement", student,
            json={"announcement": announcement})

        avatar = f"/api/files/avatar/{MARK.lower()}group-{stamp}.png"
        resp = req("PATCH", JAVA, f"/api/groups/{gid}/avatar", student, json={"avatar_url": avatar})
        check("更新群头像 200", resp.status_code == 200 and resp.json().get("avatar") == avatar,
              resp.text[:160])
        parity_group(student, f"/api/groups/{gid}", "头像后")

        new_name = f"{MARK}renamed-{stamp}"
        resp = req("PATCH", JAVA, f"/api/groups/{gid}/name", student, json={"name": new_name})
        check("更新群名 200", resp.status_code == 200 and resp.json().get("name") == new_name,
              resp.text[:160])
        parity_group(student, f"/api/groups/{gid}", "改名后")

        # ==================== 7. 邀请码 ====================
        invite = req("GET", JAVA, f"/api/groups/{gid}/invite", student).json()
        check("邀请码字段集", set(invite) == {"group_id", "group_name", "code"}, str(sorted(invite)))
        check("邀请码 12 位 URL-safe", isinstance(invite.get("code"), str)
              and len(invite["code"]) == 12 and "/" not in invite["code"]
              and "+" not in invite["code"], str(invite.get("code")))
        old_code = invite["code"]
        reset = req("POST", JAVA, f"/api/groups/{gid}/invite/reset", student).json()
        check("重置邀请码生效", reset.get("code") != old_code and len(reset.get("code", "")) == 12,
              str(reset))
        check("重置邀请码落库",
              sql(f"SELECT invite_code FROM `groups` WHERE id={gid}") == reset["code"])
        parity_group(student, f"/api/groups/{gid}", "重置邀请码后")
        code = reset["code"]

        # ==================== 8. 成员增删 / 入群 / 退群 ====================
        resp = req("POST", JAVA, f"/api/groups/{gid}/members", student, json={"user_ids": [10, 11]})
        check("添加成员只算新增", resp.status_code == 200 and resp.json().get("added") == 1,
              resp.text[:160])
        again = req("POST", JAVA, f"/api/groups/{gid}/members", student, json={"user_ids": [11]})
        check("重复添加返回 0", again.json().get("added") == 0, again.text[:160])
        parity("GET", f"/api/groups/{gid}/members", student, label="新增成员后")

        resp = req("DELETE", JAVA, f"/api/groups/{gid}/members/11", student)
        check("移除成员 200", resp.status_code == 200 and resp.json().get("message") == "已移除",
              resp.text[:160])
        resp = req("DELETE", JAVA, f"/api/groups/{gid}/members/11", student)
        check("重复移除返回不在群内", resp.status_code == 200
              and resp.json().get("message") == "成员不在群内", resp.text[:160])
        parity_status("群主移除自己 400", "DELETE", f"/api/groups/{gid}/members/9", student, 400)

        resp = req("DELETE", JAVA, f"/api/groups/{gid}/members/10", student)
        check("移除普通成员 200", resp.status_code == 200 and resp.json().get("message") == "已移除",
              resp.text[:160])
        parity("GET", f"/api/groups/{gid}/members", student, label="移除李四后")

        joined = req("POST", JAVA, "/api/groups/join", student2, json={"code": code})
        check("扫码入群", joined.status_code == 200 and joined.json().get("already_member") is False
              and joined.json().get("role") == "member", joined.text[:160])
        joined_again = req("POST", JAVA, "/api/groups/join", student2, json={"code": code})
        check("已在群内幂等返回", joined_again.status_code == 200
              and joined_again.json().get("already_member") is True, joined_again.text[:160])
        parity_group(student2, f"/api/groups/{gid}", "重新入群后")
        parity("GET", f"/api/groups/{gid}/members", student, label="重新入群后")

        resp = req("POST", JAVA, f"/api/groups/{gid}/leave", student2)
        check("退群 200", resp.status_code == 200 and resp.json().get("message") == "已退出群聊",
              resp.text[:160])
        parity_status("群主退群 400", "POST", f"/api/groups/{gid}/leave", student, 400)
        parity("GET", f"/api/groups/{gid}/members", student, label="退群后")

        # ==================== 9. 实时推送 ====================
        ws_name = f"{MARK}ws-{stamp}"
        ws_group = req("POST", JAVA, "/api/groups/create", student, json={"name": ws_name})
        ws_gid = ws_group.json().get("id")
        check("建群（实时用例）200", ws_group.status_code == 200 and isinstance(ws_gid, int),
              ws_group.text[:160])
        req("GET", JAVA, f"/api/groups/{ws_gid}/invite", student)  # 惰性生成邀请码
        ws_flow(student, student2, ws_gid, f"{MARK}wsmsg-{stamp}")

        # ==================== 10. 解散群聊 ====================
        resp = req("DELETE", JAVA, f"/api/groups/{ws_gid}", student)
        check("解散群聊 200", resp.status_code == 200 and resp.json().get("message") == "群聊已解散",
              resp.text[:160])
        parity_group(student, f"/api/groups/{ws_gid}", "解散后详情")
        dismissed = req("GET", JAVA, f"/api/groups/{ws_gid}", student).json()
        check("解散标记落库", dismissed.get("is_dismissed") is True, str(dismissed)[:160])
        parity_status("解散后的群扫码入群 400", "POST", "/api/groups/join", student2, 400,
                      json={"code": sql(f"SELECT invite_code FROM `groups` WHERE id={ws_gid}")})

        resp = req("DELETE", JAVA, f"/api/groups/{gid}", student)
        check("解散主测试群 200", resp.status_code == 200, resp.text[:160])

        # ==================== 11. 收尾对拍 ====================
        parity_group(student, "/api/groups", "收尾群列表")
        parity_group(student2, "/api/groups", "收尾群列表李四")
        parity_group(admin, "/api/groups", "收尾群列表管理员")
        parity("GET", "/api/groups/search/users?keyword=张", student, label="收尾搜索")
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
