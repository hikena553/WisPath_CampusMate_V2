"""P7-A 验收：单聊消息 + 站内通知 16 个接口（/api/messages/*、/api/notifications/*）。

用法：python tools/acceptance/java_p7a_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

对拍口径：
- 只读接口两侧逐字节精确对拍（同库同数据）；
- 写接口只在 Java 侧执行并校验落库，随后两侧读同一张表做精确对拍
  （「标记已读」「清除未读」二次执行会返回 0，不能两侧都跑）；
- WebSocket 只在 Java 侧验证（连接鉴权 4001、presence 上下线广播、new_message 推送）；
- 收尾按内容标记 P7A- 清理 messages / notifications / pins / hidden。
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
MARK = "P7A-"


def parity_conversations(token: str, label: str = "") -> None:
    """会话列表对拍：online 是进程内 WebSocket 连接状态，两侧各自维护，不参与比较。

    （迁移完成后在线判定全部由 Java 侧 ChatPresenceService 提供，
    见 ws_flow 中对 online 字段的专项断言。）
    """
    jr = req("GET", JAVA, "/api/messages/conversations", token)
    pr = req("GET", PY, "/api/messages/conversations", token)
    name = "parity GET /api/messages/conversations" + (f" {label}" if label else "")
    if jr.status_code != pr.status_code:
        check(name, False, f"status java={jr.status_code} py={pr.status_code} {jr.text[:120]}")
        return
    java_body, py_body = jr.json(), pr.json()
    for item in java_body + py_body:
        item["online"] = None
    diff = diff_exact(java_body, py_body)
    check(name, diff is None, diff or f"status={jr.status_code}")


def sql(query: str) -> str:
    return mysql(query)


def cleanup() -> None:
    sql(f"DELETE FROM messages WHERE content LIKE '{MARK}%' OR content LIKE '%{MARK.lower()}%'")
    sql(f"DELETE FROM notifications WHERE content LIKE '%{MARK}%'")
    sql("DELETE FROM message_session_pins WHERE user_id IN (9,10) AND session_key IN ('s-9','s-10')")
    sql("DELETE FROM message_session_hidden WHERE user_id IN (9,10) AND session_key IN ('s-9','s-10')")


def wait_health() -> None:
    for base in (JAVA, PY):
        for _ in range(40):
            try:
                if httpx.get(f"{base}/api/health", timeout=2).status_code == 200:
                    break
            except Exception:
                pass
            time.sleep(1)


def ws_flow(tok9: str, tok10: str, marker: str) -> None:
    """Java 侧 WebSocket：鉴权失败关闭码 / presence 广播 / 在线推送不落通知。"""

    async def run() -> None:
        code = None
        detail = ""
        try:
            async with websockets.connect(f"{WS_URL}?token=not-a-token") as bad:
                try:
                    await asyncio.wait_for(bad.recv(), timeout=5)
                except websockets.exceptions.ConnectionClosed as exc:
                    code = exc.rcvd.code if exc.rcvd else None
                    detail = repr(exc)
        except Exception as exc:  # 交握阶段就被关闭
            code = getattr(getattr(exc, "rcvd", None), "code", None)
            detail = repr(exc)
        check("ws 无效 token 以 4001 关闭", code == 4001, f"code={code} {detail[:160]}")

        async with websockets.connect(f"{WS_URL}?token={tok10}") as ws10:
            event = json.loads(await asyncio.wait_for(ws10.recv(), timeout=5))
            check("ws 首个连接收到自身在线",
                  event == {"type": "presence", "user_id": 10, "online": True}, str(event))

            async with websockets.connect(f"{WS_URL}?token={tok9}") as ws9:
                event = json.loads(await asyncio.wait_for(ws10.recv(), timeout=5))
                check("ws 广播他人上线",
                      event == {"type": "presence", "user_id": 9, "online": True}, str(event))
                own = json.loads(await asyncio.wait_for(ws9.recv(), timeout=5))
                check("ws 新连接收到自己在线",
                      own.get("user_id") == 9 and own.get("online") is True, str(own))

                conv = req("GET", JAVA, "/api/messages/conversations", tok10).json()
                peer = next((c for c in conv if c["user_id"] == 9), None)
                check("ws 在线状态落到会话列表 online=true",
                      peer is not None and peer["online"] is True, str(peer)[:160])

                resp = req("POST", JAVA, "/api/messages/send", tok9,
                           json={"receiver_id": 10, "content": marker})
                check("ws 场景下发送成功", resp.status_code == 200, resp.text[:120])
                msg_id = resp.json().get("id")
                pushed = json.loads(await asyncio.wait_for(ws10.recv(), timeout=5))
                check("ws 在线实时收到 new_message",
                      pushed.get("type") == "new_message" and pushed.get("id") == msg_id
                      and pushed.get("sender_id") == 9 and pushed.get("content") == marker,
                      str(pushed)[:200])
                check("ws 在线时不落离线通知",
                      sql(f"SELECT COUNT(*) FROM notifications WHERE related_id={msg_id} AND user_id=10") == "0")

            offline = json.loads(await asyncio.wait_for(ws10.recv(), timeout=5))
            check("ws 广播他人下线",
                  offline == {"type": "presence", "user_id": 9, "online": False}, str(offline))
            conv = req("GET", JAVA, "/api/messages/conversations", tok10).json()
            peer = next((c for c in conv if c["user_id"] == 9), None)
            check("ws 下线状态落到会话列表 online=false",
                  peer is not None and peer["online"] is False, str(peer)[:160])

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

    try:
        # ==================== 1. 只读接口精确对拍 ====================
        parity_conversations(student)
        parity_conversations(student2, label="李四视角")
        parity("GET", "/api/messages/pins", student)
        parity("GET", "/api/messages/unread-summary", student)
        parity("GET", "/api/messages/files?limit=20", student)
        parity("GET", "/api/messages/files?file_type=image", student, label="image")
        parity("GET", "/api/messages/files?file_type=voice", student, label="voice")
        parity("GET", f"/api/messages/files?keyword={MARK}", student, label="keyword")
        parity("GET", "/api/messages/10", student, label="历史消息")
        parity("GET", "/api/messages/9", student2, label="历史消息反向")
        parity("GET", "/api/notifications?page=1&page_size=10", student)
        parity("GET", "/api/notifications?is_read=false&page_size=10", student, label="未读")
        parity("GET", "/api/notifications?is_read=true&page_size=5", student, label="已读")
        parity("GET", "/api/notifications?type=system&page_size=5", student, label="type=system")
        parity("GET", "/api/notifications?page=2&page_size=3", student, label="第二页")
        parity("GET", "/api/notifications?page=1&page_size=5", admin, label="管理员")
        parity("GET", "/api/notifications/count", student)
        parity("GET", "/api/notifications/count", admin, label="管理员")

        # ==================== 2. 鉴权语义 ====================
        for path in ("/api/messages/conversations", "/api/messages/pins", "/api/messages/unread-summary",
                     "/api/messages/files", "/api/messages/9", "/api/notifications",
                     "/api/notifications/count"):
            parity_status(f"匿名 {path} 401", "GET", path, None, 401)
        parity_status("匿名发送 401", "POST", "/api/messages/send", None, 401,
                      json={"receiver_id": 10, "content": "x"})
        parity_status("匿名清除未读 401", "PUT", "/api/messages/read-all", None, 401)
        parity_status("匿名标记已读 401", "PUT", "/api/messages/read/9", None, 401)
        parity_status("匿名删除会话 401", "DELETE", "/api/messages/sessions/s-9", None, 401)
        parity_status("匿名置顶 401", "PUT", "/api/messages/pins", None, 401, json={"session_key": "s-9",
                                                                                   "pinned": True})
        parity_status("匿名通知已读 401", "PUT", "/api/notifications/read", None, 401,
                      json={"notification_ids": [1]})
        parity_status("匿名通知删除 401", "DELETE", "/api/notifications/1", None, 401)

        # ==================== 3. 参数校验 ====================
        parity_status("files limit=0 422", "GET", "/api/messages/files?limit=0", student, 422)
        parity_status("files limit=501 422", "GET", "/api/messages/files?limit=501", student, 422)
        parity_status("files limit=abc 422", "GET", "/api/messages/files?limit=abc", student, 422)
        parity_status("通知 page=0 422", "GET", "/api/notifications?page=0", student, 422)
        parity_status("通知 page_size=0 422", "GET", "/api/notifications?page_size=0", student, 422)
        parity_status("通知 page_size=101 422", "GET", "/api/notifications?page_size=101", student, 422)
        parity_status("历史消息非数字 422", "GET", "/api/messages/abc", student, 422)
        parity_status("通知删除非数字 422", "DELETE", "/api/notifications/abc", student, 422)
        parity_status("发送缺 content 422", "POST", "/api/messages/send", student, 422,
                      json={"receiver_id": 10})
        parity_status("发送接收人不存在 404", "POST", "/api/messages/send", student, 404,
                      json={"receiver_id": 99999999, "content": f"{MARK}nobody-{stamp}"})
        parity_status("删除会话格式错 400", "DELETE", "/api/messages/sessions/abc", student, 400)
        parity_status("删除会话前缀错 400", "DELETE", "/api/messages/sessions/x-9", student, 400)
        parity_status("置顶空 key 400", "PUT", "/api/messages/pins", student, 400,
                      json={"session_key": "   ", "pinned": True})
        parity_status("置顶 key 过长 400", "PUT", "/api/messages/pins", student, 400,
                      json={"session_key": "x" * 65, "pinned": True})
        parity_status("置顶缺 pinned 422", "PUT", "/api/messages/pins", student, 422,
                      json={"session_key": "s-10"})
        parity_status("标记已读对方无消息", "PUT", "/api/messages/read/99999999", student2, 200)

        # ==================== 4. 发送 + 离线通知落库 ====================
        text = f"{MARK}text-{stamp}"
        resp = req("POST", JAVA, "/api/messages/send", student, json={"receiver_id": 10, "content": text})
        check("发送文本消息 200", resp.status_code == 200, resp.text[:160])
        body = resp.json()
        msg_id = body.get("id")
        check("发送返回 id/created_at", isinstance(msg_id, int) and isinstance(body.get("created_at"), str)
              and len(body.get("created_at", "")) >= 19, str(body))
        row = sql(f"SELECT sender_id,receiver_id,content,`read` FROM messages WHERE id={msg_id}")
        check("文本消息落库", row == f"9\t10\t{text}\t0", row)

        notice = sql(f"SELECT user_id,title,content,type,level,is_read,link,related_id,sender_id "
                     f"FROM notifications WHERE related_id={msg_id} AND user_id=10")
        check("离线兜底生成站内通知",
              notice == f"10\t张三 发来消息\t{text}\tMESSAGE\tNORMAL\t0\t/student/messages\t{msg_id}\t9",
              notice)
        drift = sql(f"SELECT ABS(TIMESTAMPDIFF(SECOND, created_at, NOW())) "
                    f"FROM notifications WHERE related_id={msg_id} AND user_id=10")
        check("通知时间用数据库本地时间（与 Python server_default 一致）",
              drift.isdigit() and int(drift) < 120, f"drift={drift}s")
        notice_id = sql(f"SELECT id FROM notifications WHERE related_id={msg_id} AND user_id=10")

        parity_conversations(student2, label="新消息后会话")
        parity("GET", "/api/messages/unread-summary", student2, label="新消息后未读")
        parity("GET", f"/api/notifications?is_read=false&page_size=10", student2, label="新通知未读")
        parity("GET", "/api/notifications?type=message&page_size=10", student2, label="type=message")
        parity("GET", "/api/messages/9", student2, label="历史消息含新消息")

        # ==================== 5. 附件消息 + 文件页 ====================
        attach_file = json.dumps({"type": "file", "text": f"{MARK}报告-{stamp}.pdf",
                                  "url": f"/api/files/chat/{MARK.lower()}report-{stamp}.pdf", "size": 1234},
                                 ensure_ascii=False)
        attach_image = json.dumps({"type": "image", "text": "",
                                   "url": f"/api/files/chat/{MARK.lower()}photo-{stamp}.jpg"}, ensure_ascii=False)
        attach_voice = json.dumps({"type": "voice", "text": "",
                                   "url": f"/api/files/voice/{MARK.lower()}voice-{stamp}.mp3", "duration": 75},
                                  ensure_ascii=False)
        for content in (attach_file, attach_image, attach_voice):
            r = req("POST", JAVA, "/api/messages/send", student, json={"receiver_id": 10, "content": content})
            check(f"发送附件消息 {content[:20]}…", r.status_code == 200, r.text[:120])
            # messages.created_at 只有秒级精度：拉开 1s 保证「最后一条」顺序稳定
            time.sleep(1.05)

        listed = req("GET", JAVA, f"/api/messages/files?keyword={MARK}", student).json()
        names = {i["name"]: i for i in listed["items"]}
        check("文件页包含 PDF 附件", any(n.endswith(".pdf") for n in names), str(list(names))[:200])
        check("文件页 total 与 items 一致", listed["total"] == len(listed["items"]), str(listed["total"]))
        sample = listed["items"][0]
        check("文件页字段集",
              set(sample) == {"id", "message_id", "file_type", "name", "url", "size", "duration",
                              "session_key", "session_name", "is_group", "sender_name", "created_at"},
              str(sorted(sample)))
        # 语音/图片附件的 text 为空，keyword 只匹配文件名，所以单独取一次全量列表
        voices = req("GET", JAVA, "/api/messages/files?file_type=voice&limit=200", student).json()
        voice = next((i for i in voices["items"]
                      if i["url"] == f"/api/files/voice/{MARK.lower()}voice-{stamp}.mp3"), None)
        check("语音附件 duration 透传", voice is not None and voice["duration"] == 75, str(voice)[:200])
        check("单聊附件按「我/对方」标 sender_name",
              all(i["sender_name"] in ("我", "李四") for i in listed["items"]),
              str([i["sender_name"] for i in listed["items"]])[:160])

        parity("GET", f"/api/messages/files?keyword={MARK}", student, label="附件后文件页")
        parity("GET", "/api/messages/files?file_type=voice&limit=20", student, label="语音过滤")
        parity("GET", "/api/messages/files?file_type=image&limit=20", student, label="图片过滤")
        parity_conversations(student, label="附件后会话摘要")

        preview = req("GET", JAVA, "/api/messages/conversations", student).json()
        conv10 = next((c for c in preview if c["user_id"] == 10), None)
        check("会话摘要把语音渲染成 [语音 1′15″]",
              conv10 is not None and conv10["last_message"] == "[语音 1′15″]", str(conv10)[:200])

        # ==================== 6. 已读回执 ====================
        unread_before = sql("SELECT COUNT(*) FROM messages WHERE sender_id=9 AND receiver_id=10 AND `read`=0")
        resp = req("PUT", JAVA, "/api/messages/read/9", student2)
        check("标记已读返回条数", resp.status_code == 200
              and str(resp.json().get("count")) == unread_before, f"{resp.text[:120]} db={unread_before}")
        check("标记已读落库", sql("SELECT COUNT(*) FROM messages WHERE sender_id=9 AND receiver_id=10 AND `read`=1") != "0")
        again = req("PUT", JAVA, "/api/messages/read/9", student2)
        check("重复标记已读返回 0", again.json().get("count") == 0, again.text[:120])
        parity("GET", "/api/messages/unread-summary", student2, label="已读后未读")
        parity("GET", "/api/messages/10", student, label="已读后历史")

        # ==================== 7. 会话置顶 ====================
        resp = req("PUT", JAVA, "/api/messages/pins", student, json={"session_key": " s-10 ", "pinned": True})
        check("置顶返回裁剪后的 key", resp.status_code == 200
              and resp.json() == {"key": "s-10", "pinned": True}, resp.text[:160])
        check("置顶落库", sql("SELECT COUNT(*) FROM message_session_pins WHERE user_id=9 AND session_key='s-10'") == "1")
        parity("GET", "/api/messages/pins", student, label="置顶后")
        req("PUT", JAVA, "/api/messages/pins", student, json={"session_key": "s-10", "pinned": True})
        check("重复置顶幂等", sql("SELECT COUNT(*) FROM message_session_pins WHERE user_id=9 AND session_key='s-10'") == "1")
        req("PUT", JAVA, "/api/messages/pins", student, json={"session_key": "s-10", "pinned": False})
        check("取消置顶落库",
              sql("SELECT COUNT(*) FROM message_session_pins WHERE user_id=9 AND session_key='s-10'") == "0")
        parity("GET", "/api/messages/pins", student, label="取消置顶后")

        # ==================== 8. 删除会话（用户级隐藏） ====================
        latest = sql("SELECT COALESCE(MAX(id),0) FROM messages "
                     "WHERE (sender_id=9 AND receiver_id=10) OR (sender_id=10 AND receiver_id=9)")
        resp = req("DELETE", JAVA, "/api/messages/sessions/s-9", student2)
        check("删除会话返回隐藏水位", resp.status_code == 200
              and str(resp.json().get("hidden_upto_id")) == latest, f"{resp.text[:160]} latest={latest}")
        check("删除会话写隐藏水位",
              sql("SELECT COUNT(*) FROM message_session_hidden WHERE user_id=10 AND session_key='s-9'") == "1")
        parity_conversations(student2, label="删除会话后")
        conv = req("GET", JAVA, "/api/messages/conversations", student2).json()
        check("删除后会话不再出现", all(c["user_id"] != 9 for c in conv), str(conv)[:160])
        check("删除会话同时清未读",
              sql("SELECT COUNT(*) FROM messages WHERE sender_id=9 AND receiver_id=10 AND `read`=0") == "0")

        marker = f"{MARK}revive-{stamp}"
        req("POST", JAVA, "/api/messages/send", student, json={"receiver_id": 10, "content": marker})
        parity_conversations(student2, label="新消息恢复会话")
        conv = req("GET", JAVA, "/api/messages/conversations", student2).json()
        check("新消息让会话重新出现", any(c["user_id"] == 9 for c in conv), str(conv)[:160])

        # ==================== 9. 一键清除未读 ====================
        chat_unread = sql("SELECT COUNT(*) FROM messages WHERE receiver_id=10 AND `read`=0")
        group_rows = sql("SELECT COUNT(*) FROM group_members WHERE user_id=10")
        resp = req("PUT", JAVA, "/api/messages/read-all", student2)
        payload = resp.json()
        check("清除未读返回 chat 条数", str(payload.get("chat")) == chat_unread, f"{resp.text[:160]} db={chat_unread}")
        check("清除未读返回 group 条数", str(payload.get("group")) == group_rows, f"{resp.text[:160]} db={group_rows}")
        check("清除未读文案", payload.get("message") == "已清除未读", resp.text[:120])
        parity("GET", "/api/messages/unread-summary", student2, label="清除未读后")

        # ==================== 10. 通知已读 / 删除 ====================
        notice_id = sql(f"SELECT id FROM notifications WHERE related_id={msg_id} AND user_id=10") or notice_id
        resp = req("PUT", JAVA, "/api/notifications/read", student2,
                   json={"notification_ids": [int(notice_id)]})
        check("标记单条通知已读", resp.status_code == 200
              and resp.json().get("message") == "已标记 1 条通知为已读", resp.text[:160])
        check("通知已读落库", sql(f"SELECT is_read FROM notifications WHERE id={notice_id}") == "1")
        parity("GET", "/api/notifications?type=message&page_size=10", student2, label="通知已读后")

        resp = req("DELETE", JAVA, f"/api/notifications/{notice_id}", student2)
        check("删除通知 200", resp.status_code == 200 and resp.json().get("message") == "通知已删除",
              resp.text[:160])
        check("删除通知落库", sql(f"SELECT COUNT(*) FROM notifications WHERE id={notice_id}") == "0")
        parity_status("重复删除通知 404", "DELETE", f"/api/notifications/{notice_id}", student2, 404)

        prior_ids = [i for i in (sql("SELECT GROUP_CONCAT(id) FROM notifications "
                                     "WHERE user_id=10 AND is_read=0").split(",")) if i]
        resp = req("PUT", JAVA, "/api/notifications/read-all", student2)
        check("通知全部已读条数", resp.json().get("message") == f"已标记 {len(prior_ids)} 条通知为已读",
              f"{resp.text[:160]} db={len(prior_ids)}")
        check("通知全部已读落库",
              sql("SELECT COUNT(*) FROM notifications WHERE user_id=10 AND is_read=0") == "0")
        if prior_ids:
            sql(f"UPDATE notifications SET is_read=0 WHERE id IN ({','.join(prior_ids)})")
        parity("GET", "/api/notifications/count", student2, label="全部已读后")

        # ==================== 11. WebSocket ====================
        ws_flow(student, student2, f"{MARK}ws-{stamp}")

        # ==================== 12. 收尾对拍 ====================
        parity_conversations(student, label="收尾")
        parity_conversations(student2, label="收尾")
        parity("GET", "/api/messages/files?limit=50", student, label="收尾")
        parity("GET", "/api/messages/unread-summary", student, label="收尾")
        parity("GET", "/api/notifications?page_size=5", student2, label="收尾")
        parity("GET", "/api/notifications/count", student2, label="收尾")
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
