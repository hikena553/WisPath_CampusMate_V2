"""P5-E 验收：管理端资讯账号与资讯站（/api/admin/media 共 12 个接口）对拍与冒烟。

用法：python tools/acceptance/java_p5e_smoke.py
前提：Python 8000 与 Java 8081 同时运行、连同一个库。

口径：
- 只读接口（账号列表 / 资讯站配置 / 画布图谱）两侧精确对拍；
- 写操作只在 Java 侧执行，随后两侧读取同一张表对拍，并在结束时清理测试数据；
- 发布链路会创建社区帖子，只对 Java 侧执行并校验库内落点。
"""
from __future__ import annotations

import pathlib
import re
import sys
import time

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import java_p5b_smoke as base  # noqa: E402  复用对拍/登录/DB 助手

check = base.check
parity = base.parity
parity_status = base.parity_status
req = base.req
mysql = base.mysql

ACCOUNT_KEYS = {"id", "user_id", "username", "name", "avatar", "signature", "is_enabled",
                "station_connected", "content_scope", "relay_interval_minutes", "post_count",
                "last_posted_at", "created_at"}
STATION_KEYS = {"id", "name", "is_enabled", "ingest_interval_minutes", "digest_hour",
                "publish_mode", "description", "updated_at"}
LINK_KEYS = {"id", "account_id", "feed_source_id", "name", "enabled", "source_name",
             "source_type", "source_kind", "source_enabled", "feed_key", "url"}
PUBLISH_KEYS = {"posted", "message", "post_id", "title"}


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

    stamp = int(time.time() % 100000)
    account_id = None
    user_id = None
    link2_id = None
    station_backup = None

    # ==================== 1. 只读对拍 ====================
    parity("GET", "/api/admin/media/accounts", admin)
    parity("GET", "/api/admin/media/station", admin)
    parity("GET", "/api/admin/media/graph", admin)
    parity("GET", "/api/admin/media/accounts", stu, label="学生 403")
    parity("GET", "/api/admin/media/graph", stu, label="图谱学生 403")
    parity_status("anonymous 401", "GET", "/api/admin/media/accounts", None, 401)

    accounts = req("GET", base.JAVA, "/api/admin/media/accounts", admin).json()
    check("账号字段集", bool(accounts) and set(accounts[0]) == ACCOUNT_KEYS,
          str(sorted(accounts[0]) if accounts else "empty"))
    station = req("GET", base.JAVA, "/api/admin/media/station", admin).json()
    check("资讯站字段集", set(station) == STATION_KEYS, str(sorted(station)))
    station_backup = {k: station[k] for k in
                      ("name", "is_enabled", "ingest_interval_minutes", "digest_hour",
                       "publish_mode", "description")}
    graph = req("GET", base.JAVA, "/api/admin/media/graph", admin).json()
    check("图谱字段集", set(graph) == {"station", "accounts", "sources"}, str(sorted(graph)))
    check("图谱账号带连接线", bool(graph["accounts"]) and "links" in graph["accounts"][0],
          str(sorted(graph["accounts"][0]) if graph["accounts"] else "empty"))
    link_sample = next((l for acc in graph["accounts"] for l in acc["links"]), None)
    check("连接线字段集", link_sample is not None and set(link_sample) == LINK_KEYS,
          str(sorted(link_sample) if link_sample else "无连接线"))
    keyed_source = next((s for s in graph["sources"] if s["feed_key"] and not s["enabled"] is None), None)
    check("图谱资讯源含条目统计", all(isinstance(s["item_count"], int) for s in graph["sources"]))

    # ==================== 2. 创建资讯账号 ====================
    body = {"name": f"P5E 测试账号 {stamp}", "avatar": "", "signature": "  ",
            "content_scope": ["papers", "bogus"], "relay_interval_minutes": 45,
            "is_enabled": True}
    r = req("POST", base.JAVA, "/api/admin/media/accounts", admin, json=body)
    ok = r.status_code == 200
    acc = r.json() if ok else {}
    check("创建资讯账号", ok and set(acc) == ACCOUNT_KEYS and acc["name"] == f"P5E 测试账号 {stamp}"
          and acc["avatar"] is None and acc["signature"] is None
          and acc["content_scope"] == ["papers"] and acc["relay_interval_minutes"] == 30
          and acc["is_enabled"] is True and acc["station_connected"] is True
          and acc["post_count"] == 0 and acc["last_posted_at"] is None,
          f"{r.status_code} {r.text[:260]}")
    account_id, user_id = acc.get("id"), acc.get("user_id")
    check("账号名自动生成 media_xxxx", bool(re.fullmatch(r"media_\d{4}", acc.get("username", ""))),
          str(acc.get("username")))
    row = mysql(f"SELECT CONCAT(role,'|',password_changed,'|',IFNULL(avatar,'-'),'|',IFNULL(signature,'-')) "
                f"FROM users WHERE id={user_id}")
    check("资讯账号用户落库（MEDIA / 免改密）", row == "MEDIA|1|-|-", row)
    row = mysql(f"SELECT CONCAT(is_enabled,'|',station_connected,'|',JSON_LENGTH(content_scope),'|',"
                f"relay_interval_minutes,'|',IF(ABS(TIMESTAMPDIFF(SECOND, created_at, UTC_TIMESTAMP()))<120,"
                f"'utc','bad')) FROM media_accounts WHERE id={account_id}")
    check("资讯账号配置落库（UTC 创建时间）", row == "1|1|1|30|utc", row)
    parity("GET", "/api/admin/media/accounts", admin, label="创建后账号列表")

    parity_status("创建缺 name 422", "POST", "/api/admin/media/accounts", admin, 422,
                  json={"name": None})
    parity_status("创建空 name 422", "POST", "/api/admin/media/accounts", admin, 422,
                  json={"name": ""})
    parity_status("创建 avatar 超长 422", "POST", "/api/admin/media/accounts", admin, 422,
                  json={"name": "超长头像", "avatar": "a" * 256})
    r = req("POST", base.JAVA, "/api/admin/media/accounts", admin,
            json={"name": f"P5E 空方向 {stamp}", "content_scope": ["bogus"]})
    extra_id = r.json().get("id") if r.status_code == 200 else None
    check("非法内容方向归一为 null", r.status_code == 200 and r.json()["content_scope"] is None,
          f"{r.status_code} {r.text[:160]}")

    # ==================== 3. 编辑资讯账号 ====================
    r = req("PATCH", base.JAVA, f"/api/admin/media/accounts/{account_id}", admin,
            json={"name": f"P5E 改名 {stamp}", "avatar": None, "signature": "资讯签名",
                  "content_scope": ["agents"], "relay_interval_minutes": 60, "is_enabled": False})
    ok = r.status_code == 200
    acc = r.json() if ok else {}
    check("编辑资讯账号", ok and acc["name"] == f"P5E 改名 {stamp}" and acc["avatar"] is None
          and acc["signature"] == "资讯签名" and acc["content_scope"] == ["agents"]
          and acc["relay_interval_minutes"] == 60 and acc["is_enabled"] is False,
          f"{r.status_code} {r.text[:260]}")
    row = mysql(f"SELECT CONCAT(m.is_enabled,'|',m.relay_interval_minutes,'|',JSON_LENGTH(m.content_scope),"
                f"'|',u.signature,'|',IFNULL(u.avatar,'-')) FROM media_accounts m JOIN users u "
                f"ON u.id=m.user_id WHERE m.id={account_id}")
    check("资讯账号编辑落库", row == "0|60|1|资讯签名|-", row)
    parity("GET", "/api/admin/media/accounts", admin, label="编辑后账号列表")

    parity_status("编辑不存在账号 404", "PATCH", "/api/admin/media/accounts/99999999", admin, 404,
                  json={"name": "x"})
    parity_status("编辑空 name 422", "PATCH", f"/api/admin/media/accounts/{account_id}", admin, 422,
                  json={"name": ""})
    parity_status("编辑签名超长 422", "PATCH", f"/api/admin/media/accounts/{account_id}", admin, 422,
                  json={"signature": "字" * 61})

    # ==================== 4. 资讯站配置 ====================
    r = req("PATCH", base.JAVA, "/api/admin/media/station", admin,
            json={"name": f"P5E 资讯站 {stamp}", "ingest_interval_minutes": 45, "digest_hour": 9,
                  "publish_mode": "digest", "description": "P5E 描述", "is_enabled": True})
    ok = r.status_code == 200
    st = r.json() if ok else {}
    check("编辑资讯站配置", ok and st["name"] == f"P5E 资讯站 {stamp}"
          and st["ingest_interval_minutes"] == 45 and st["digest_hour"] == 9
          and st["publish_mode"] == "digest" and st["description"] == "P5E 描述",
          f"{r.status_code} {r.text[:260]}")
    row = mysql("SELECT CONCAT(ingest_interval_minutes,'|',digest_hour,'|',publish_mode,'|',name) "
                "FROM media_station_config WHERE id=1")
    check("资讯站配置落库", row == f"45|9|digest|P5E 资讯站 {stamp}", row)
    parity("GET", "/api/admin/media/station", admin, label="编辑后资讯站")
    parity_status("站点间隔越界 422", "PATCH", "/api/admin/media/station", admin, 422,
                  json={"ingest_interval_minutes": 4})
    parity_status("站点时刻越界 422", "PATCH", "/api/admin/media/station", admin, 422,
                  json={"digest_hour": 24})
    parity_status("站点发布模式非法 422", "PATCH", "/api/admin/media/station", admin, 422,
                  json={"publish_mode": "bogus"})

    # ==================== 5. 资讯站连接开关 ====================
    r = req("PATCH", base.JAVA, f"/api/admin/media/accounts/{account_id}/station-link", admin,
            json={"connected": False})
    ok = r.status_code == 200
    check("断开资讯站连接", ok and r.json()["station_connected"] is False,
          f"{r.status_code} {r.text[:200]}")
    check("连接断开落库", mysql(f"SELECT station_connected FROM media_accounts WHERE id={account_id}") == "0")
    r = req("PATCH", base.JAVA, f"/api/admin/media/accounts/{account_id}/station-link", admin,
            json={"connected": True})
    check("重连资讯站", r.status_code == 200 and r.json()["station_connected"] is True,
          f"{r.status_code} {r.text[:200]}")
    parity_status("连接开关缺参 422", "PATCH", f"/api/admin/media/accounts/{account_id}/station-link",
                  admin, 422, json={})
    parity_status("连接开关账号不存在 404", "PATCH", "/api/admin/media/accounts/99999999/station-link",
                  admin, 404, json={"connected": True})

    # ==================== 6. 连接线 CRUD ====================
    source = next((s for s in graph["sources"] if s["feed_key"]), None)
    check("存在带 feed_key 的资讯源", source is not None)
    link_id = None
    if source:
        r = req("POST", base.JAVA, f"/api/admin/media/accounts/{account_id}/source-links", admin,
                json={"feed_source_id": source["id"], "name": "  P5E 连线  "})
        ok = r.status_code == 200
        link = r.json() if ok else {}
        link_id = link.get("id")
        check("创建连接线（名称 trim）", ok and set(link) == LINK_KEYS and link["name"] == "P5E 连线"
              and link["enabled"] is True and link["feed_key"] == source["feed_key"],
              f"{r.status_code} {r.text[:240]}")
        check("连接线落库（UTC 时间）",
              mysql(f"SELECT CONCAT(enabled,'|',sort_order,'|',"
                    f"IF(ABS(TIMESTAMPDIFF(SECOND, created_at, UTC_TIMESTAMP()))<120,'utc','bad')) "
                    f"FROM media_source_links WHERE id={link_id}") == "1|0|utc")
        parity_status("重复连接 400", "POST", f"/api/admin/media/accounts/{account_id}/source-links",
                      admin, 400, json={"feed_source_id": source["id"]})
        parity_status("连接线缺源 400", "POST", f"/api/admin/media/accounts/{account_id}/source-links",
                      admin, 400, json={"feed_source_id": 99999999})
        parity_status("连接线缺参 422", "POST", f"/api/admin/media/accounts/{account_id}/source-links",
                      admin, 422, json={})

        r = req("PATCH", base.JAVA, f"/api/admin/media/source-links/{link_id}", admin,
                json={"name": "P5E 连线改", "enabled": False})
        ok = r.status_code == 200
        check("编辑连接线", ok and r.json()["name"] == "P5E 连线改" and r.json()["enabled"] is False,
              f"{r.status_code} {r.text[:200]}")
        check("连接线编辑落库",
              mysql(f"SELECT CONCAT(enabled,'|',name) FROM media_source_links WHERE id={link_id}") == "0|P5E 连线改")
        parity_status("编辑不存在连接线 404", "PATCH", "/api/admin/media/source-links/99999999",
                      admin, 404, json={"enabled": True})
        parity("GET", "/api/admin/media/graph", admin, label="连接线创建后的图谱")

        r = req("DELETE", base.JAVA, f"/api/admin/media/source-links/{link_id}", admin)
        check("删除连接线", r.status_code == 200 and r.json() == {"message": "deleted"}
              and mysql(f"SELECT COUNT(*) FROM media_source_links WHERE id={link_id}") == "0",
              f"{r.status_code} {r.text[:160]}")
        parity_status("删除不存在连接线 404", "DELETE", "/api/admin/media/source-links/99999999",
                      admin, 404)
        parity("GET", "/api/admin/media/graph", admin, label="连接线删除后的图谱")

    # ==================== 7. 手动发布汇总帖 ====================
    parity_status("发布账号不存在 404", "POST", "/api/admin/media/accounts/99999999/publish", admin, 404)
    parity_status("停用账号发布 400", "POST", f"/api/admin/media/accounts/{account_id}/publish",
                  admin, 400)
    req("PATCH", base.JAVA, f"/api/admin/media/accounts/{account_id}", admin,
        json={"is_enabled": True, "content_scope": None})

    item_link = f"https://example.com/p5e/item-{stamp}"
    mysql("INSERT INTO external_feed_items (source_type, feed_key, title, summary, link, author, "
          "source_name, is_highlight, review_status, review_note, meta, published_at, created_at, updated_at) "
          f"VALUES ('papers','{source['feed_key']}','P5E 汇总条目 {stamp}','条目摘要','{item_link}',"
          "'作者','P5E 来源',1,'approved',NULL,NULL,UTC_TIMESTAMP(),UTC_TIMESTAMP(),UTC_TIMESTAMP())")
    if source:
        r = req("POST", base.JAVA, f"/api/admin/media/accounts/{account_id}/source-links", admin,
                json={"feed_source_id": source["id"]})
        check("发布前建立连接线", r.status_code == 200, f"{r.status_code} {r.text[:160]}")
        link2_id = r.json().get("id") if r.status_code == 200 else None

    r = req("POST", base.JAVA, f"/api/admin/media/accounts/{account_id}/publish", admin)
    ok = r.status_code == 200
    res = r.json() if ok else {}
    post_id = res.get("post_id")
    check("发布今日汇总帖", ok and set(res) == PUBLISH_KEYS and res["posted"] is True
          and res["message"] == "已发布今日汇总帖" and isinstance(post_id, int)
          and re.fullmatch(r"每日资讯汇总 · \d{1,2}月\d{1,2}日", res.get("title") or "") is not None,
          f"{r.status_code} {r.text[:260]}")
    row = mysql(f"SELECT CONCAT(kind,'|',digest_date,'|',account_user_id) FROM media_posts "
                f"WHERE post_id={post_id}")
    check("汇总帖流水落库", row == f"digest|{time.strftime('%Y-%m-%d')}|{user_id}", row)
    row = mysql(f"SELECT CONCAT(category,'|',student_id,'|',IF(circle_id IS NULL,'-','有'),'|',"
                f"IF(INSTR(content,'P5E 汇总条目 {stamp}')>0,'含条目','缺条目')) "
                f"FROM community_posts WHERE id={post_id}")
    check("社区帖子落库（分类/作者/圈子/条目）", row == f"资讯|{user_id}|有|含条目", row)
    check("汇总帖正文含来源标注",
          mysql(f"SELECT IF(INSTR(content,'自动整理自外部资讯源')>0,'yes','no') FROM community_posts "
                f"WHERE id={post_id}") == "yes")

    r = req("POST", base.JAVA, f"/api/admin/media/accounts/{account_id}/publish", admin)
    res = r.json() if r.status_code == 200 else {}
    check("当日重复发布拦截", r.status_code == 200 and res["posted"] is False
          and res["message"] == "该账号今日已发布过汇总帖" and res["post_id"] is None
          and res["title"] is None, f"{r.status_code} {r.text[:220]}")

    r = req("POST", base.JAVA, f"/api/admin/media/accounts/{account_id}/publish?force=true", admin)
    res = r.json() if r.status_code == 200 else {}
    new_post_id = res.get("post_id")
    check("强制重发替换旧帖", r.status_code == 200 and res["posted"] is True
          and isinstance(new_post_id, int) and new_post_id != post_id,
          f"{r.status_code} {r.text[:220]}")
    check("旧帖已清理",
          mysql(f"SELECT COUNT(*) FROM community_posts WHERE id={post_id}") == "0"
          and mysql(f"SELECT COUNT(*) FROM media_posts WHERE post_id={post_id}") == "0")
    check("同一账号当日仅一条汇总流水",
          mysql(f"SELECT COUNT(*) FROM media_posts WHERE account_user_id={user_id} "
                f"AND kind='digest' AND digest_date=CURDATE()") == "1")

    # 无可汇总条目（断开连接线 → feed_key 集合为空）
    mysql(f"DELETE FROM external_feed_items WHERE link='{item_link}'")
    if link2_id:
        req("PATCH", base.JAVA, f"/api/admin/media/source-links/{link2_id}", admin, json={"enabled": False})
    r = req("POST", base.JAVA, f"/api/admin/media/accounts/{account_id}/publish?force=true", admin)
    res = r.json() if r.status_code == 200 else {}
    check("无可汇总条目提示", r.status_code == 200 and res["posted"] is False
          and "无可汇总的资讯条目" in (res["message"] or ""), f"{r.status_code} {r.text[:220]}")

    # ==================== 8. 删除账号与清理 ====================
    r = req("DELETE", base.JAVA, f"/api/admin/media/accounts/{account_id}", admin)
    check("删除资讯账号", r.status_code == 200 and r.json() == {"message": "deleted"},
          f"{r.status_code} {r.text[:160]}")
    row = mysql(f"SELECT CONCAT((SELECT COUNT(*) FROM users WHERE id={user_id}),'|',"
                f"(SELECT COUNT(*) FROM media_accounts WHERE id={account_id}),'|',"
                f"(SELECT COUNT(*) FROM media_posts WHERE account_user_id={user_id}),'|',"
                f"(SELECT COUNT(*) FROM media_source_links WHERE account_id={account_id}),'|',"
                f"(SELECT COUNT(*) FROM community_posts WHERE student_id={user_id}))")
    check("删除级联清理（用户/配置/流水/连接线/帖子）", row == "0|0|0|0|0", row)
    parity_status("删除不存在账号 404", "DELETE", "/api/admin/media/accounts/99999999", admin, 404)

    # 恢复资讯站配置并清理测试数据
    restore = dict(station_backup)
    if restore.get("description") is None:
        restore["description"] = ""
    req("PATCH", base.JAVA, "/api/admin/media/station", admin, json=restore)
    for pid in ([account_id, extra_id]):
        if pid:
            req("DELETE", base.JAVA, f"/api/admin/media/accounts/{pid}", admin)
    mysql("DELETE FROM external_feed_items WHERE link='" + item_link + "'")
    mysql("DELETE FROM community_circles WHERE name LIKE 'P5E%' OR owner_id IN "
          "(SELECT id FROM users WHERE name LIKE 'P5E%')")
    left = mysql("SELECT (SELECT COUNT(*) FROM users WHERE name LIKE 'P5E %') + "
                 "(SELECT COUNT(*) FROM media_accounts WHERE relay_interval_minutes=60 AND "
                 " user_id IN (SELECT id FROM users WHERE name LIKE 'P5E %'))")
    check("cleanup", left == "0", left)
    parity("GET", "/api/admin/media/station", admin, label="恢复后的资讯站")
    parity("GET", "/api/admin/media/graph", admin, label="清理后的图谱")

    passed = sum(1 for _, ok, _ in base.results if ok)
    print(f"\n{passed}/{len(base.results)} passed")
    for name, ok, detail in base.results:
        if not ok:
            print("FAILED:", name, "::", detail)
    return 0 if passed == len(base.results) else 1


if __name__ == "__main__":
    sys.exit(main())
