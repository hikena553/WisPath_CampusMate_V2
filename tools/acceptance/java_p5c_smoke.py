"""P5-C 验收：反馈（7 个 Java 端点）+ 失物招领（7 个）对拍与端到端冒烟。

用法：python tools/acceptance/java_p5c_smoke.py
前提：Python 8000 与 Java 8081 同时运行、连同一个库。

口径：
- 只读接口两侧精确对拍（同一份库数据）；
- 写操作只在 Java 侧执行，随后两侧读取同一张表对拍；
- 反馈词云依赖 jieba 分词仍留在 Python 侧，不在本脚本对拍范围。
"""
from __future__ import annotations

import pathlib
import re
import sys
import time

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import java_p5b_smoke as base  # noqa: E402  复用对拍/登录/DB 助手

DT_RE = re.compile(r"^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$")
ISO_RE = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}$")

check = base.check
parity = base.parity
parity_status = base.parity_status
status_only = base.status_only
req = base.req
mysql = base.mysql


def main() -> int:
    admin, admin_user = base.login(base.JAVA, "admin", "admin123")
    stu, stu_user = base.login(base.JAVA, "2024001", "123456")
    stu2, _ = base.login(base.JAVA, "2024002", "123456")
    check("logins", bool(admin and stu and stu2))
    if not (admin and stu and stu2):
        return 1

    # ==================== 1. 反馈：只读对拍 ====================
    parity("GET", "/api/feedbacks", admin)
    parity("GET", "/api/feedbacks?status=pending", admin, label="status=pending")
    parity("GET", "/api/feedbacks?type=feature", admin, label="type=feature")
    parity("GET", "/api/feedbacks?status=unknown", admin, label="未知 status → []")
    parity("GET", "/api/feedbacks?page=2&page_size=5", admin, label="第二页")
    parity("GET", "/api/feedbacks/page", admin)
    parity("GET", "/api/feedbacks/page?q=课表", admin, label="关键词")
    parity("GET", "/api/feedbacks/page?status=processing&type=feature", admin, label="组合筛选")
    parity("GET", "/api/feedbacks/stats", admin)
    parity("GET", "/api/feedbacks", stu, label="学生只看自己")
    parity("GET", "/api/feedbacks/stats", stu, label="学生统计")

    all_fb = req("GET", base.JAVA, "/api/feedbacks?page_size=100", admin).json()
    others = [f for f in all_fb if f["user_id"] != stu_user["id"]]
    if others:
        parity("GET", f"/api/feedbacks/{others[0]['id']}", stu, label="他人反馈 403")
    parity("GET", "/api/feedbacks/99999999", admin, label="不存在 404")
    parity_status("anonymous feedbacks 401", "GET", "/api/feedbacks", None, 401)
    parity_status("anonymous stats 401", "GET", "/api/feedbacks/stats", None, 401)
    parity_status("page_size=101 → 422", "GET", "/api/feedbacks?page_size=101", admin, 422)
    parity_status("page=0 → 422", "GET", "/api/feedbacks?page=0", admin, 422)
    parity_status("POST 缺 title 422", "POST", "/api/feedbacks", stu, 422,
                  json={"type": "bug", "title": None, "content": "x"})

    # ==================== 2. 反馈：写链路（Java 写） ====================
    r = req("POST", base.JAVA, "/api/feedbacks", stu,
            json={"type": "NotAType", "title": "P5C 测试反馈", "content": "页面加载很慢，希望优化",
                  "contact": "13800000000"})
    ok = r.status_code == 200
    fb = r.json() if ok else {}
    ok = (ok and fb["type"] == "other" and fb["status"] == "pending" and fb["replied_at"] == ""
          and fb["replier_name"] is None and fb["replied_by"] is None
          and fb["user_name"] == stu_user["name"] and fb["contact"] == "13800000000"
          and DT_RE.match(fb["created_at"]))
    fid = fb.get("id")
    check("create feedback（类型兜底 other + 时间格式）", ok, f"{r.status_code} {r.text[:200]}")
    row = mysql(f"SELECT CONCAT(type,'|',status,'|',user_id,'|',"
                f"IF(ABS(TIMESTAMPDIFF(SECOND, created_at, NOW()))<120,'fresh','stale')) "
                f"FROM feedbacks WHERE id={fid}")
    check("feedback 落库（枚举大写 + created_at 本地时间）", row == f"OTHER|PENDING|{stu_user['id']}|fresh", row)

    parity("GET", "/api/feedbacks", stu, label="新反馈进列表")
    parity("GET", "/api/feedbacks/page?q=P5C", stu, label="关键词命中新反馈")
    parity("GET", f"/api/feedbacks/{fid}", stu, label="详情")
    parity("GET", f"/api/feedbacks/{fid}", admin, label="管理员看详情")

    parity_status("学生标记处理中 403", "PUT", f"/api/feedbacks/{fid}/processing", stu, 403)
    r = req("PUT", base.JAVA, f"/api/feedbacks/{fid}/processing", admin)
    check("管理员标记处理中", r.status_code == 200 and r.json()["status"] == "processing",
          f"{r.status_code} {r.text[:160]}")
    status = mysql(f"SELECT status FROM feedbacks WHERE id={fid}")
    check("库内状态 PROCESSING", status == "PROCESSING", status)
    notes = mysql(f"SELECT COUNT(*) FROM notifications WHERE type='FEEDBACK' AND related_id={fid} "
                  f"AND title='你的反馈已受理'")
    check("受理通知已发", notes == "1", notes)
    r = req("PUT", base.JAVA, f"/api/feedbacks/{fid}/processing", admin)
    check("重复标记幂等且不重复通知", r.status_code == 200 and r.json()["status"] == "processing"
          and mysql(f"SELECT COUNT(*) FROM notifications WHERE type='FEEDBACK' AND related_id={fid}") == "1",
          f"{r.status_code} {r.text[:160]}")
    parity("GET", f"/api/feedbacks/{fid}", stu, label="处理后详情")

    r = req("PUT", base.JAVA, f"/api/feedbacks/{fid}/reply", admin,
            json={"reply": "已修复，请刷新", "status": "rejected"})
    ok = r.status_code == 200
    fb = r.json() if ok else {}
    ok = (ok and fb["status"] == "rejected" and fb["reply"] == "已修复，请刷新"
          and fb["replied_by"] == admin_user["id"] and fb["replier_name"] == admin_user["name"]
          and DT_RE.match(fb["replied_at"]))
    check("回复反馈（status=rejected + 回复人信息）", ok, f"{r.status_code} {r.text[:200]}")
    notes = mysql(f"SELECT title,content FROM notifications WHERE type='FEEDBACK' AND related_id={fid} "
                  f"ORDER BY id DESC LIMIT 1")
    check("办结通知（rejected → 已处理）",
          notes.startswith("你的反馈已处理") and "P5C 测试反馈" in notes, notes)
    parity_status("已办结再回复 400", "PUT", f"/api/feedbacks/{fid}/reply", admin, 400,
                  json={"reply": "again", "status": "resolved"})
    parity_status("已办结再处理 400", "PUT", f"/api/feedbacks/{fid}/processing", admin, 400)
    parity("GET", f"/api/feedbacks/{fid}", stu, label="办结后详情")
    parity("GET", "/api/feedbacks/stats", admin, label="办结后统计")

    # 非法 status → 收敛到 resolved
    r = req("POST", base.JAVA, "/api/feedbacks", stu,
            json={"type": "bug", "title": "P5C 二次反馈", "content": "签到按钮没反应"})
    fid2 = r.json().get("id") if r.status_code == 200 else None
    check("create 第二条反馈", fid2 is not None, f"{r.status_code} {r.text[:160]}")
    if fid2:
        r = req("PUT", base.JAVA, f"/api/feedbacks/{fid2}/reply", admin,
                json={"reply": "已修复", "status": "unknown"})
        check("非法 reply.status → resolved", r.status_code == 200 and r.json()["status"] == "resolved",
              f"{r.status_code} {r.text[:160]}")
        parity("GET", f"/api/feedbacks/{fid2}", admin, label="二次反馈详情")

    # ==================== 3. 失物招领：只读对拍 ====================
    parity("GET", "/api/lost-found/items", stu)
    parity("GET", "/api/lost-found/items?sort=hot", stu, label="sort=hot")
    parity("GET", "/api/lost-found/items?type=lost&status=open", stu, label="类型+状态")
    parity("GET", "/api/lost-found/search?q=保温杯", stu)
    parity("GET", "/api/lost-found/search?q=校园卡&type=found", stu, label="限定 found")
    parity("GET", "/api/lost-found/search?q=水杯&type=lost&limit=2", stu, label="limit=2")
    parity_status("search 空关键词 422", "GET", "/api/lost-found/search?q=", stu, 422)
    parity_status("search limit=0 422", "GET", "/api/lost-found/search?q=杯子&limit=0", stu, 422)
    parity_status("search limit=21 422", "GET", "/api/lost-found/search?q=杯子&limit=21", stu, 422)
    parity_status("anonymous items 401", "GET", "/api/lost-found/items", None, 401)

    items = req("GET", base.JAVA, "/api/lost-found/items", stu).json()
    if items:
        parity("GET", f"/api/lost-found/items/{items[0]['id']}", stu, label="详情含留言")
    parity("GET", "/api/lost-found/items/99999999", stu, label="不存在 404")

    # ==================== 4. 失物招领：写链路（Java 写） ====================
    stamp = int(time.time())
    r = req("POST", base.JAVA, "/api/lost-found/items", stu,
            json={"type": "found", "title": f"P5C 测试保温杯 {stamp}", "description": "在图书馆捡到",
                  "location": "图书馆二楼", "contact": "13800000000"})
    ok = r.status_code == 200
    it = r.json() if ok else {}
    ok = (ok and it["status"] == "open" and it["type"] == "found" and it["comment_count"] == 0
          and it["comments"] == [] and it["user_name"] == stu_user["name"]
          and it["image_url"] is None and ISO_RE.match(it["created_at"]))
    item_id = it.get("id")
    check("create 失物（UTC ISO 时间 + 空留言）", ok, f"{r.status_code} {r.text[:220]}")
    row = mysql(f"SELECT CONCAT(status,'|',user_id,'|',"
                f"IF(ABS(TIMESTAMPDIFF(SECOND, created_at, UTC_TIMESTAMP()))<120,'utc','bad')) "
                f"FROM lost_found_items WHERE id={item_id}")
    check("失物落库（created_at 存 UTC）", row == f"open|{stu_user['id']}|utc", row)

    parity_status("非法类型 400", "POST", "/api/lost-found/items", stu, 400,
                  json={"type": "xxx", "title": "t"})
    parity("GET", "/api/lost-found/items", stu, label="新失物进列表")
    parity("GET", "/api/lost-found/items?sort=hot", stu, label="新失物 hot 列表")
    jr = req("GET", base.JAVA, f"/api/lost-found/search?q=保温杯{stamp}", stu).json()
    check("search 命中新失物", jr["found"] is True and any(m["id"] == item_id for m in jr["matched"]),
          f"found={jr['found']} matched={[m['id'] for m in jr['matched']][:5]}")

    parity_status("认领缺姓名 400", "PUT", f"/api/lost-found/items/{item_id}/status", stu, 400,
                  json={"status": "claimed"})
    r = req("PUT", base.JAVA, f"/api/lost-found/items/{item_id}/status", stu,
            json={"status": "claimed", "claimant_name": "  张三  ", "claimant_contact": " 13900000000 ",
                  "claim_note": "  已核对学号  "})
    ok = r.status_code == 200
    it = r.json() if ok else {}
    ok = (ok and it["status"] == "claimed" and it["claimant_name"] == "张三"
          and it["claimant_contact"] == "13900000000" and it["claim_note"] == "已核对学号"
          and it["claimed_by"] == stu_user["id"] and it["claimed_at"] is not None)
    check("认领核验（trim + claimed_by/at）", ok, f"{r.status_code} {r.text[:220]}")
    row = mysql(f"SELECT IF(ABS(TIMESTAMPDIFF(SECOND, claimed_at, UTC_TIMESTAMP()))<120,'utc','bad') "
                f"FROM lost_found_items WHERE id={item_id}")
    check("claimed_at 存 UTC", row == "utc", row)

    parity_status("他人改状态 403", "PUT", f"/api/lost-found/items/{item_id}/status", stu2, 403,
                  json={"status": "open"})
    r = req("PUT", base.JAVA, f"/api/lost-found/items/{item_id}/status", stu, json={"status": "open"})
    ok = r.status_code == 200
    it = r.json() if ok else {}
    ok = (ok and it["status"] == "open" and it["claimant_name"] is None and it["claimant_contact"] is None
          and it["claim_note"] is None and it["claimed_by"] is None and it["claimed_at"] is None)
    check("离开认领态清空快照", ok, f"{r.status_code} {r.text[:220]}")

    r = req("PUT", base.JAVA, f"/api/lost-found/items/{item_id}/status", stu, json={"status": "closed"})
    check("关闭物品", r.status_code == 200 and r.json()["status"] == "closed", f"{r.status_code} {r.text[:160]}")
    parity_status("终态不可再流转 400", "PUT", f"/api/lost-found/items/{item_id}/status", stu, 400,
                  json={"status": "open"})

    r = req("POST", base.JAVA, f"/api/lost-found/items/{item_id}/comments", admin, json={"content": "  还有吗  "})
    ok = r.status_code == 200
    c = r.json() if ok else {}
    ok = ok and c["content"] == "还有吗" and c["user_name"] == admin_user["name"] and ISO_RE.match(c["created_at"])
    check("留言（trim + 作者名）", ok, f"{r.status_code} {r.text[:200]}")
    parity_status("空留言 400", "POST", f"/api/lost-found/items/{item_id}/comments", stu, 400,
                  json={"content": "   "})
    parity_status("不存在物品留言 404", "POST", "/api/lost-found/items/99999999/comments", stu, 404,
                  json={"content": "hi"})
    parity_status("anonymous 留言 401", "POST", f"/api/lost-found/items/{item_id}/comments", None, 401,
                  json={"content": "hi"})
    parity("GET", f"/api/lost-found/items/{item_id}", stu, label="详情含新留言")

    parity_status("他人删除 403", "DELETE", f"/api/lost-found/items/{item_id}", stu2, 403)
    r = req("DELETE", base.JAVA, f"/api/lost-found/items/{item_id}", admin)
    check("管理员删他人失物", r.status_code == 200 and r.json() == {"message": "已删除"},
          f"{r.status_code} {r.text[:160]}")
    parity("GET", f"/api/lost-found/items/{item_id}", stu, label="删除后 404")
    left = mysql(f"SELECT (SELECT COUNT(*) FROM lost_found_items WHERE id={item_id}) + "
                 f"(SELECT COUNT(*) FROM lost_found_comments WHERE item_id={item_id})")
    check("失物与留言级联清理", left == "0", left)

    # ==================== 5. 清理 ====================
    ids = [i for i in (fid, fid2) if i]
    if ids:
        mysql(f"DELETE FROM notifications WHERE type='FEEDBACK' AND related_id IN ({','.join(map(str, ids))})")
        mysql(f"DELETE FROM feedbacks WHERE id IN ({','.join(map(str, ids))})")
    left = mysql("SELECT COUNT(*) FROM feedbacks WHERE title LIKE 'P5C %'")
    check("cleanup 反馈", left == "0", left)
    parity("GET", "/api/feedbacks/stats", admin, label="清理后统计")

    passed = sum(1 for _, ok, _ in base.results if ok)
    print(f"\n{passed}/{len(base.results)} passed")
    for name, ok, detail in base.results:
        if not ok:
            print("FAILED:", name, "::", detail)
    return 0 if passed == len(base.results) else 1


if __name__ == "__main__":
    sys.exit(main())
