"""P7-C 验收：AI 对话（会话）8 接口（/api/agent/conversations/*）。

用法：python tools/acceptance/java_p7c_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

对拍口径：
- 只读接口两侧逐字节精确对拍（会话列表 / 归档视图 / 搜索 / 消息含引用）；
- 写接口只在 Java 侧执行并校验落库，随后两侧读同一张表做精确对拍
  （软删除、恢复、批量操作二次执行语义会变，不能两侧都跑）；
- /api/realtime/stream 是 SSE，前端未使用，保留在 Python（不参与本批验收）；
- 收尾按标题 P7C- 及本批新建 id 清理 conversations / conversation_messages。
"""
from __future__ import annotations

import sys
import time
from pathlib import Path

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parent))
from java_p5b_smoke import (  # noqa: E402
    JAVA, PY, check, diff_exact, login, mysql, parity, parity_status, req, results,
)

MARK = "P7C-"
BASE = "/api/agent/conversations"


def sql(query: str) -> str:
    return mysql(query)


def cleanup(ids: list[int]) -> None:
    if ids:
        joined = ",".join(str(i) for i in ids)
        sql(f"DELETE FROM conversation_messages WHERE conversation_id IN ({joined})")
        sql(f"DELETE FROM conversations WHERE id IN ({joined})")
    matched = f"SELECT id FROM conversations WHERE title LIKE '{MARK}%'"
    rows = [r for r in sql(matched).splitlines() if r.strip()]
    if rows:
        joined = ",".join(r.strip() for r in rows)
        sql(f"DELETE FROM conversation_messages WHERE conversation_id IN ({joined})")
        sql(f"DELETE FROM conversations WHERE id IN ({joined})")


def wait_health() -> None:
    for base in (JAVA, PY):
        for _ in range(40):
            try:
                if httpx.get(f"{base}/api/health", timeout=2).status_code == 200:
                    break
            except Exception:
                pass
            time.sleep(1)


def parity_list(token: str, query: str = "", label: str = "") -> None:
    path = BASE + (f"?{query}" if query else "")
    jr = req("GET", JAVA, path, token)
    pr = req("GET", PY, path, token)
    name = f"parity GET {path}" + (f" {label}" if label else "")
    if jr.status_code != pr.status_code:
        check(name, False, f"status java={jr.status_code} py={pr.status_code} {jr.text[:120]}")
        return
    diff = diff_exact(jr.json(), pr.json())
    check(name, diff is None, diff or f"status={jr.status_code}")


def main() -> int:
    wait_health()
    student, _ = login(JAVA, "2024001", "123456")   # id=9 张三
    student2, _ = login(JAVA, "2024002", "123456")  # id=10 李四
    admin, _ = login(JAVA, "admin", "admin123")     # id=1
    check("三个账号登录成功", bool(student and student2 and admin))
    if not (student and student2 and admin):
        return 1

    stamp = str(int(time.time()))
    created: list[int] = []
    # 已有带引用的消息，用于验证 citations 透出
    cited_conv = sql(
        "SELECT DISTINCT m.conversation_id FROM message_citations c "
        "JOIN conversation_messages m ON m.id = c.message_id LIMIT 1")
    cited_conv = int(cited_conv) if cited_conv.strip().isdigit() else None

    try:
        # ==================== 1. 只读接口精确对拍 ====================
        parity_list(student)
        parity_list(student, "limit=2", "前两条")
        parity_list(student, "offset=2&limit=2", "第二页")
        parity_list(student, "q=请假", "标题搜索")
        parity_list(student, "q=竞赛", "项目类型搜索")
        parity_list(student, "q=competition", "项目 key 搜索")
        parity_list(student, "archived=true", "归档视图")
        parity_list(student2, label="李四视角")
        parity_list(admin, "limit=5", "管理员")
        if cited_conv is not None:
            parity("GET", f"{BASE}/{cited_conv}/messages", student, label="消息含引用")

        own = req("GET", JAVA, BASE, student).json()["items"]
        conv_id = own[0]["id"] if own else None
        check("当前用户存在历史会话", conv_id is not None, str(len(own)))

        # ==================== 2. 鉴权与参数校验 ====================
        parity_status("匿名列表 401", "GET", BASE, None, 401)
        parity_status("匿名新建 401", "POST", BASE, None, 401, json={"title": "x"})
        parity_status("匿名更新 401", "PUT", f"{BASE}/1", None, 401, json={"title": "x"})
        parity_status("匿名删除 401", "DELETE", f"{BASE}/1", None, 401)
        parity_status("匿名批量 401", "POST", f"{BASE}/batch", None, 401,
                      json={"action": "pin", "ids": [1]})
        parity_status("匿名消息 401", "GET", f"{BASE}/1/messages", None, 401)
        parity_status("offset 负数 422", "GET", f"{BASE}?offset=-1", student, 422)
        parity_status("limit 0 422", "GET", f"{BASE}?limit=0", student, 422)
        parity_status("limit 101 422", "GET", f"{BASE}?limit=101", student, 422)
        parity_status("会话 ID 非数字 422", "GET", f"{BASE}/abc/messages", student, 422)
        parity_status("会话不存在 404", "GET", f"{BASE}/999999999/messages", student, 404)
        peer_conv = sql("SELECT id FROM conversations WHERE user_id=10 LIMIT 1").strip()
        if peer_conv.isdigit():
            parity_status("他人会话不可更新 404", "PUT", f"{BASE}/{peer_conv}", student, 404,
                          json={"title": "x"})
            parity_status("他人会话消息不可读 404", "GET", f"{BASE}/{peer_conv}/messages",
                          student, 404)
        parity_status("更新不存在 404", "PUT", f"{BASE}/999999999", student, 404,
                      json={"title": "x"})
        parity_status("删除不存在 404", "DELETE", f"{BASE}/999999999", student, 404)
        parity_status("恢复不存在 404", "POST", f"{BASE}/999999999/restore", student, 404)
        parity_status("对话类型无效 400", "POST", BASE, student, 400, json={"type": "weird"})
        parity_status("项目类型无效 400", "POST", BASE, student, 400,
                      json={"type": "project", "project_template": "weird"})
        parity_status("标题过长 400", "POST", BASE, student, 400, json={"title": "x" * 201})
        if conv_id:
            parity_status("无更新字段 400", "PUT", f"{BASE}/{conv_id}", student, 400, json={})
            parity_status("普通会话设阶段 400", "PUT", f"{BASE}/{conv_id}", student, 400,
                          json={"project_stage": "选题开题"})
            parity_status("消息 role 非法 400", "POST", f"{BASE}/{conv_id}/messages", student, 400,
                          json={"role": "system", "content": "x"})
            parity_status("消息内容为空 400", "POST", f"{BASE}/{conv_id}/messages", student, 400,
                          json={"role": "user", "content": "   "})
        parity_status("批量动作非法 400", "POST", f"{BASE}/batch", student, 400,
                      json={"action": "boom", "ids": [1]})
        parity_status("批量空 ids 400", "POST", f"{BASE}/batch", student, 400,
                      json={"action": "pin", "ids": []})
        parity_status("批量 ids 非整数 400", "POST", f"{BASE}/batch", student, 400,
                      json={"action": "pin", "ids": ["abc"]})

        # ==================== 3. 普通会话：新建 / 消息 / 自动标题 ====================
        resp = req("POST", JAVA, BASE, student, json={"title": f"{MARK}normal-{stamp}"})
        check("新建普通会话 200", resp.status_code == 200, resp.text[:160])
        normal = resp.json()
        created.append(normal["id"])
        check("新建会话字段完整",
              normal["title"] == f"{MARK}normal-{stamp}" and normal["type"] == "normal"
              and normal["pinned"] is False and normal["archived"] is False
              and normal["is_active"] is True and normal["project_stage"] is None
              and normal["created_at"] and normal["updated_at"], str(normal)[:200])
        check("会话落库（类型/归档/删除标记）",
              sql(f"SELECT type,is_active,deleted_at IS NULL,archived_at IS NULL,pinned_at IS NULL "
                  f"FROM conversations WHERE id={normal['id']}") == "NORMAL\t1\t1\t1\t1")
        parity_list(student, label="新建后列表")

        msg = req("POST", JAVA, f"{BASE}/{normal['id']}/messages", student,
                  json={"role": "user", "content": f"{MARK}第一条-{stamp}"})
        check("追加消息 200", msg.status_code == 200, msg.text[:160])
        check("追加消息返回 id/时间戳/标题",
              isinstance(msg.json().get("id"), int) and len(msg.json().get("timestamp", "")) >= 19
              and msg.json().get("title") == f"{MARK}normal-{stamp}", msg.text[:200])
        parity("GET", f"{BASE}/{normal['id']}/messages", student, label="普通会话消息")

        # 标题仍是「新对话」时会用首条用户消息自动命名（超过 20 字截断加省略号）
        fresh = req("POST", JAVA, BASE, student, json={}).json()
        created.append(fresh["id"])
        check("缺省标题为新对话", fresh["title"] == "新对话", str(fresh)[:160])
        long_text = f"{MARK}自动标题-{stamp}这是一段很长的首条用户消息"
        auto = req("POST", JAVA, f"{BASE}/{fresh['id']}/messages", student,
                   json={"role": "user", "content": long_text, "user_message": long_text})
        expected_title = long_text.replace("\n", " ")[:20] + "…"
        check("首条消息自动生成标题", auto.status_code == 200
              and auto.json().get("title") == expected_title,
              f"{auto.text[:160]} expected={expected_title}")
        parity_list(student, label="自动标题后列表")

        # ==================== 4. 项目会话：欢迎语与阶段 ====================
        project = req("POST", JAVA, BASE, student,
                      json={"type": "project", "project_template": "thesis",
                            "title": f"{MARK}论文-{stamp}"}).json()
        created.append(project["id"])
        check("项目会话默认停在第一阶段",
              project["type"] == "project" and project["project_template"] == "thesis"
              and project["project_stage"] == "选题开题", str(project)[:200])
        greeting = req("GET", JAVA, f"{BASE}/{project['id']}/messages", student).json()
        check("项目会话自动写入欢迎语", len(greeting) == 1
              and greeting[0]["role"] == "assistant"
              and f"{MARK}论文-{stamp}" in greeting[0]["content"]
              and "毕业论文项目" in greeting[0]["content"], str(greeting)[:240])
        parity("GET", f"{BASE}/{project['id']}/messages", student, label="项目欢迎语")

        custom = req("POST", JAVA, BASE, student,
                     json={"type": "project", "project_template": "custom"}).json()
        created.append(custom["id"])
        check("自定义项目模板无阶段", custom["title"] == "自定义项目"
              and custom["project_stage"] is None, str(custom)[:200])
        custom_msg = req("GET", JAVA, f"{BASE}/{custom['id']}/messages", student).json()
        check("自定义项目欢迎语", len(custom_msg) == 1
              and "自定义项目" in custom_msg[0]["content"], str(custom_msg)[:240])

        competition = req("POST", JAVA, BASE, student,
                          json={"type": "project", "project_template": "competition"}).json()
        created.append(competition["id"])
        check("项目模板缺省标题取模板名", competition["title"] == "学科竞赛",
              str(competition)[:200])
        comp_msg = req("GET", JAVA, f"{BASE}/{competition['id']}/messages", student).json()
        check("竞赛项目欢迎语带 agent_name", len(comp_msg) == 1
              and "绵小城" in comp_msg[0]["content"] and "学科竞赛" in comp_msg[0]["content"],
              str(comp_msg)[:240])

        # ==================== 5. 更新：标题 / 阶段 / 置顶 / 归档 ====================
        renamed = f"{MARK}改名-{stamp}"
        resp = req("PUT", JAVA, f"{BASE}/{project['id']}", student, json={"title": renamed})
        check("更新标题 200", resp.status_code == 200 and resp.json()["title"] == renamed,
              resp.text[:160])
        resp = req("PUT", JAVA, f"{BASE}/{project['id']}", student, json={"project_stage": "文献综述"})
        check("更新项目阶段 200", resp.status_code == 200
              and resp.json()["project_stage"] == "文献综述", resp.text[:160])
        parity_status("非法阶段 400", "PUT", f"{BASE}/{project['id']}", student, 400,
                      json={"project_stage": "瞎写"})

        resp = req("PUT", JAVA, f"{BASE}/{project['id']}", student, json={"pinned": True})
        check("置顶 200", resp.status_code == 200 and resp.json()["pinned"] is True, resp.text[:160])
        parity_list(student, "limit=3", "置顶后在首位")
        first = req("GET", JAVA, BASE, student).json()["items"][0]
        check("置顶会话排在首位", first["id"] == project["id"], str(first)[:160])

        resp = req("PUT", JAVA, f"{BASE}/{project['id']}", student, json={"archived": True})
        check("归档 200", resp.status_code == 200 and resp.json()["archived"] is True,
              resp.text[:160])
        parity_list(student, label="归档后默认列表")
        parity_list(student, "archived=true", "归档列表")
        archived_ids = [i["id"] for i in req("GET", JAVA, f"{BASE}?archived=true", student).json()["items"]]
        check("归档会话只在归档视图", project["id"] in archived_ids, str(archived_ids)[:160])
        default_ids = [i["id"] for i in req("GET", JAVA, BASE, student).json()["items"]]
        check("归档会话不在默认列表", project["id"] not in default_ids, str(default_ids)[:160])

        # ==================== 6. 软删除 / 恢复 ====================
        resp = req("DELETE", JAVA, f"{BASE}/{normal['id']}", student)
        check("软删除 200", resp.status_code == 200 and resp.json() ==
              {"message": "deleted", "id": normal["id"], "soft": True}, resp.text[:160])
        check("软删除落库", sql(f"SELECT deleted_at IS NOT NULL FROM conversations "
                             f"WHERE id={normal['id']}") == "1")
        parity_list(student, label="软删除后列表")
        parity("GET", f"{BASE}/{normal['id']}/messages", student, label="已删会话仍可读消息")
        parity_status("已删会话不可更新 404", "PUT", f"{BASE}/{normal['id']}", student, 404,
                      json={"title": "x"})

        resp = req("POST", JAVA, f"{BASE}/{normal['id']}/restore", student)
        check("恢复 200", resp.status_code == 200
              and resp.json()["message"] == "restored"
              and resp.json()["conversation"]["id"] == normal["id"], resp.text[:200])
        check("恢复清空 deleted_at",
              sql(f"SELECT deleted_at IS NULL FROM conversations WHERE id={normal['id']}") == "1")
        again = req("POST", JAVA, f"{BASE}/{normal['id']}/restore", student)
        check("重复恢复返回 not_deleted", again.status_code == 200
              and again.json()["message"] == "not_deleted", again.text[:200])
        parity_list(student, label="恢复后列表")

        # ==================== 7. 批量操作 ====================
        resp = req("POST", JAVA, f"{BASE}/batch", student,
                   json={"action": "pin", "ids": [normal["id"], project["id"], 999999999]})
        check("批量置顶只作用于本人会话", resp.status_code == 200
              and resp.json()["updated"] == 2
              and resp.json()["requested"] == 3, resp.text[:200])
        check("批量置顶落库",
              sql(f"SELECT COUNT(*) FROM conversations WHERE id IN ({normal['id']},{project['id']}) "
                  f"AND pinned_at IS NOT NULL") == "2")
        parity_list(student, "limit=5", "批量置顶后")
        resp = req("POST", JAVA, f"{BASE}/batch", student,
                   json={"action": "unpin", "ids": [normal["id"], project["id"]]})
        check("批量取消置顶 200", resp.json()["updated"] == 2, resp.text[:200])
        check("批量取消置顶落库",
              sql(f"SELECT COUNT(*) FROM conversations WHERE id IN ({normal['id']},{project['id']}) "
                  f"AND pinned_at IS NULL") == "2")
        resp = req("POST", JAVA, f"{BASE}/batch", student,
                   json={"action": "archive", "ids": [normal["id"]]})
        check("批量归档 200", resp.json()["updated"] == 1, resp.text[:200])
        resp = req("POST", JAVA, f"{BASE}/batch", student,
                   json={"action": "unarchive", "ids": [normal["id"]]})
        check("批量取消归档 200", resp.json()["updated"] == 1, resp.text[:200])
        resp = req("POST", JAVA, f"{BASE}/batch", student,
                   json={"action": "delete", "ids": [normal["id"]]})
        check("批量软删除 200", resp.json()["updated"] == 1, resp.text[:200])
        resp = req("POST", JAVA, f"{BASE}/batch", student,
                   json={"action": "restore", "ids": [normal["id"]]})
        check("批量恢复 200", resp.json()["updated"] == 1, resp.text[:200])
        parity_list(student, "limit=5", "批量操作后")

        # ==================== 8. 隔离：他人会话不可见 ====================
        peer_ids = [i["id"] for i in req("GET", JAVA, BASE, student2).json()["items"]]
        check("删除/恢复只作用于本人会话",
              project["id"] not in peer_ids and normal["id"] not in peer_ids,
              str(peer_ids)[:160])
        parity_list(student2, "limit=5", "收尾李四列表")

        # ==================== 9. 收尾对拍 ====================
        resp = req("DELETE", JAVA, f"{BASE}/{project['id']}", student)
        check("收尾软删除项目会话", resp.status_code == 200, resp.text[:160])
        parity_list(student, label="收尾列表")
        parity_list(student, "archived=true", "收尾归档列表")
    finally:
        cleanup(created)

    passed = sum(1 for _, ok, _ in results if ok)
    failed = [(name, detail) for name, ok, detail in results if not ok]
    print(f"\n{passed}/{len(results)} passed")
    for name, detail in failed:
        print(f"FAILED {name} :: {detail}")
    return 0 if not failed else 1


if __name__ == "__main__":
    raise SystemExit(main())
