"""P4-A 验收：材料档案 / 学习资源 / 资源中心 / 自习室 / 勋章（26 接口）对拍与冒烟。

用法：<python> tools/acceptance/java_p4a_smoke.py
前置：Python :8000、Java :8081、Redis、MySQL 已启动。
"""
from __future__ import annotations

import json
import re
import subprocess
import sys
import time
import uuid
from pathlib import Path

import httpx

JAVA = "http://127.0.0.1:8081"
PY = "http://127.0.0.1:8000"
ROOT = Path(__file__).resolve().parents[2]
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


def mysql_exec(sql: str):
    env = load_env()
    m = re.match(r"mysql\+pymysql://([^:]+):([^@]+)@([^:/]+):(\d+)/([^?]+)", env["DATABASE_URL"])
    user, pwd, host, port, db = m.groups()
    subprocess.run([MYSQL, f"-u{user}", f"-p{pwd}", f"-h{host}", f"-P{port}", db, "-e", sql],
                   capture_output=True, text=True, timeout=20)


def clear_rate():
    try:
        keys = subprocess.run([REDIS_CLI, "-p", "6379", "--scan", "--pattern", "ratelimit:login:*"],
                              capture_output=True, text=True, timeout=5).stdout.splitlines()
        for k in keys:
            if k.strip():
                subprocess.run([REDIS_CLI, "-p", "6379", "DEL", k.strip()], capture_output=True, timeout=5)
    except Exception:
        pass


def redis_get(key: str) -> str:
    return subprocess.run([REDIS_CLI, "-p", "6379", "GET", key], capture_output=True, text=True, timeout=5).stdout.strip()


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
    return httpx.request(method, f"{base}{path}", headers=headers, timeout=60, **kw)


DYN_KEYS = {"created_at", "updated_at", "awarded_at", "start_time", "end_time"}


def shape(obj):
    if isinstance(obj, dict):
        return {k: ("<dyn>" if k in DYN_KEYS else shape(v)) for k, v in sorted(obj.items())}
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


def main() -> int:
    for _ in range(40):
        try:
            if httpx.get(f"{JAVA}/api/health", timeout=2).status_code == 200:
                break
        except Exception:
            pass
        time.sleep(1)
    admin, _ = login(JAVA, "admin", "admin123")
    student, stu = login(JAVA, "2024001", "123456")
    check("logins", bool(admin and student))
    if not admin or not student:
        return 1
    sid = stu["id"]

    # ==================== 1. 对拍 ====================
    pairs = [
        ("GET", "/api/materials", student),
        ("GET", "/api/materials?status=pending", student),
        ("GET", "/api/resources/study", student),
        ("GET", "/api/resources/study?category=学习资料&limit=10", student),
        ("GET", "/api/resources/items?category=all&page=1&page_size=10", student),
        ("GET", "/api/resources/items?category=learning&q=学习&page=1&page_size=5", student),
        ("GET", "/api/resources/favorites", student),
        ("GET", "/api/resources/history?limit=10", student),
        ("GET", "/api/study-room/overview?days=7", student),
        ("GET", "/api/badges/me", student),
        ("GET", f"/api/badges/user/{sid}", student),
        ("GET", f"/api/badges/user/{sid}/homepage", student),
        ("GET", "/api/admin/study-resources", admin),
    ]
    for method, path, token in pairs:
        jr = req(method, JAVA, path, token)
        pr = req(method, PY, path, token)
        if jr.status_code != pr.status_code:
            check(f"parity {path}", False, f"java={jr.status_code} py={pr.status_code} body={jr.text[:120]}")
            continue
        jb, pb = jr.json(), pr.json()
        # 列表若首元素类型因真实数据为空/非空不同，做空列表容错
        sj, sp = shape(jb), shape(pb)
        if sj != sp:
            diff = []
            if isinstance(sj, dict) and isinstance(sp, dict):
                for k in sorted(set(sj) | set(sp)):
                    if sj.get(k) != sp.get(k):
                        diff.append(f"{k}: java={sj.get(k)} py={sp.get(k)}")
            check(f"parity {path}", False, "; ".join(diff)[:260])
        else:
            check(f"parity {path}", True, f"status={jr.status_code}")

    # recommend（LLM 输出不定：仅校验 200 与字段结构）
    jr = req("GET", JAVA, "/api/resources/recommend?limit=3", student)
    ok = jr.status_code == 200 and isinstance(jr.json(), list) and len(jr.json()) <= 3
    if ok and jr.json():
        ok = {"item_type", "item_id", "title", "category", "summary", "link", "source", "extra", "reason"} <= set(jr.json()[0].keys())
    check("recommend shape", ok, f"{jr.status_code} {jr.text[:160]}")

    # 权限边界：学生不能访问 admin/study-resources
    r = req("GET", JAVA, "/api/admin/study-resources", student)
    check("student blocked admin study-resources 403", r.status_code == 403, f"{r.status_code}")

    suffix = uuid.uuid4().hex[:6]
    tmp_uid = None
    material_id = None
    resource_ids: list[int] = []
    try:
        # ==================== 2. 注册临时用户 ====================
        clear_rate()
        opts = req("GET", JAVA, "/api/auth/register/options").json()
        college = opts["colleges"][0]
        major = next(m for m in opts["majors"] if m["college_id"] == college["id"])
        cap = req("GET", JAVA, "/api/auth/captcha").json()
        code = redis_get(f"auth:captcha:{cap['captcha_id']}")
        username = "8" + str(int(time.time()))[-9:]
        phone = "138" + str(int(time.time()))[-8:]
        r = req("POST", JAVA, "/api/auth/register", json={
            "role": "student", "student_no": username, "password": "SmokePass1", "name": "资源冒烟",
            "college_id": college["id"], "major_id": major["id"], "class_group_id": 0,
            "grade": "", "education": "本科", "phone": phone, "qq": "",
            "captcha_id": cap["captcha_id"], "captcha_code": code,
        })
        ok = r.status_code == 200 and r.json().get("user", {}).get("username") == username
        check("register temp user", ok, f"{r.status_code} {r.text[:140]}")
        if not ok:
            raise RuntimeError("register failed")
        tmp = r.json()
        tok = tmp["access_token"]
        tmp_uid = tmp["user"]["id"]

        # ==================== 3. 材料档案 ====================
        r = req("POST", JAVA, "/api/materials", tok, json={
            "title": f"冒烟材料{suffix}", "category": "identity", "file_url": "/api/files/root/a.png",
            "file_name": "a.png", "file_type": "image/png", "remark": "冒烟",
        })
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and jb.get("category") == "identity" and jb.get("category_label") == "证件" and jb.get("status") == "pending"
        check("material create", ok, f"{r.status_code} {r.text[:160]}")
        material_id = jb.get("id")
        r = req("POST", JAVA, "/api/materials", tok, json={"title": "", "file_url": "/x"})
        check("material empty title 400", r.status_code == 400 and r.json().get("detail") == "材料标题不能为空", f"{r.status_code}")
        r = req("POST", JAVA, "/api/materials", tok, json={"title": "x", "file_url": "  "})
        check("material empty file 400", r.status_code == 400 and "请先上传材料文件" in r.json().get("detail", ""), f"{r.status_code}")
        if material_id:
            r = req("GET", JAVA, f"/api/materials/{material_id}", tok)
            check("material get", r.status_code == 200 and r.json().get("title") == f"冒烟材料{suffix}", f"{r.status_code}")
            ml = req("GET", JAVA, "/api/materials?status=pending", tok).json()
            check("material list pending", any(m["id"] == material_id for m in ml), f"count={len(ml)}")
            r = req("GET", JAVA, f"/api/materials/{material_id}", student)
            check("material other user 403", r.status_code == 403 and r.json().get("detail") == "无权查看该材料", f"{r.status_code}")
            r = req("DELETE", JAVA, f"/api/materials/{material_id}", tok)
            check("material delete", r.status_code == 200 and r.json().get("message") == "已删除", f"{r.status_code}")

        # ==================== 4. 学习资源管理端 ====================
        rtitle = f"冒烟资源{suffix}"
        r = req("POST", JAVA, "/api/admin/study-resources", admin, json={
            "title": rtitle, "category": "学习资料", "resource_type": "link", "description": "冒烟描述",
            "link_url": "https://example.com/smoke", "status": "published",
        })
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and jb.get("title") == rtitle and jb.get("view_count") == 0 and jb.get("download_count") == 0
        check("study resource create", ok, f"{r.status_code} {r.text[:160]}")
        rid = jb.get("id")
        if rid:
            resource_ids.append(rid)
            r = req("POST", JAVA, "/api/admin/study-resources", admin, json={"title": "x", "category": "乱写", "resource_type": "link", "link_url": "https://x"})
            check("study resource bad category 400", r.status_code == 400 and "分类必须是" in r.json().get("detail", ""), f"{r.status_code}")
            r = req("POST", JAVA, "/api/admin/study-resources", admin, json={"title": "x", "category": "学习资料", "resource_type": "link"})
            check("study resource missing url 400", r.status_code == 400 and "至少填一个" in r.json().get("detail", ""), f"{r.status_code}")
            r = req("PUT", JAVA, f"/api/admin/study-resources/{rid}", admin, json={
                "title": rtitle + "改", "category": "学习资料", "resource_type": "document", "description": "改描述",
                "file_url": "/api/files/root/demo.pdf", "status": "published",
            })
            check("study resource update", r.status_code == 200 and r.json().get("title") == rtitle + "改"
                  and r.json().get("resource_type") == "document", f"{r.status_code} {r.text[:140]}")
            sl = req("GET", JAVA, f"/api/resources/study?q={rtitle}", tok).json()
            check("student study list search", len(sl) >= 1 and sl[0]["title"] == rtitle + "改", f"len={len(sl)}")

            # ==================== 5. 资源中心收藏/埋点/历史 ====================
            r = req("POST", JAVA, "/api/resources/favorites", tok, json={"item_type": "study", "item_id": rid})
            jb = r.json() if r.status_code == 200 else {}
            ok = r.status_code == 200 and jb.get("title") == rtitle + "改" and jb.get("link") == "/api/files/root/demo.pdf" or jb.get("link") == "https://example.com/smoke"
            check("favorite create (study override)", r.status_code == 200 and jb.get("title") == rtitle + "改", f"{r.status_code} {r.text[:160]}")
            fav_id = jb.get("id")
            r2 = req("POST", JAVA, "/api/resources/favorites", tok, json={"item_type": "study", "item_id": rid})
            check("favorite idempotent", r2.status_code == 200 and r2.json().get("id") == fav_id, f"{r2.status_code}")
            r = req("POST", JAVA, "/api/resources/favorites", tok, json={"item_type": "bad_type", "item_id": 1})
            check("favorite bad type 400", r.status_code == 400 and r.json().get("detail") == "不支持的资源类型", f"{r.status_code}")
            r = req("GET", JAVA, "/api/resources/favorites", tok)
            check("favorite list", r.status_code == 200 and any(f["id"] == fav_id for f in r.json()), f"{r.status_code}")
            r = req("POST", JAVA, "/api/resources/track", tok, json={"item_type": "study", "item_id": rid, "action": "view", "duration_seconds": 12})
            check("track view increments", r.status_code == 200 and r.json().get("ok") is True and r.json().get("view_count") == 1, f"{r.status_code} {r.text[:120]}")
            r = req("POST", JAVA, "/api/resources/track", tok, json={"item_type": "study", "item_id": rid, "action": "download", "duration_seconds": 3})
            check("track download increments", r.status_code == 200 and r.json().get("download_count") == 1 and r.json().get("view_count") == 1, f"{r.status_code} {r.text[:120]}")
            r = req("POST", JAVA, "/api/resources/track", tok, json={"item_type": "study", "item_id": rid, "action": "bad"})
            check("track bad action 400", r.status_code == 400 and r.json().get("detail") == "不支持的动作", f"{r.status_code}")
            r = req("GET", JAVA, "/api/resources/history?limit=10", tok)
            hist = r.json()
            check("history includes tracked study", r.status_code == 200 and any(h["item_id"] == rid and h["title"] == rtitle + "改" for h in hist),
                  f"{r.status_code} {str(hist)[:140]}")
            r = req("GET", JAVA, f"/api/resources/items?category=learning&q={rtitle}&page=1&page_size=5", tok)
            items = r.json()
            check("items search finds study resource", r.status_code == 200 and any(x["item_id"] == rid and x["item_type"] == "study" for x in items),
                  f"{r.status_code} {str(items)[:140]}")
            if fav_id:
                r = req("DELETE", JAVA, f"/api/resources/favorites/{fav_id}", tok)
                check("favorite delete", r.status_code == 200 and r.json().get("message") == "deleted", f"{r.status_code}")

        # ==================== 6. 自习室 ====================
        cid = f"smoke-{suffix}"
        r = req("POST", JAVA, "/api/study-room/sessions", tok, json={
            "mode": "focus", "planned_minutes": 25, "actual_minutes": 20, "completed": True,
            "task_title": "冒烟专注", "source": "timer", "client_session_id": cid,
        })
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and jb.get("actual_minutes") == 20 and jb.get("task_title") == "冒烟专注" \
            and re.fullmatch(r"\d{2}:\d{2}", jb.get("start_time") or "") is not None
        check("study session create", ok, f"{r.status_code} {r.text[:160]}")
        sess_id = jb.get("id")
        if sess_id:
            r2 = req("POST", JAVA, "/api/study-room/sessions", tok, json={
                "mode": "focus", "planned_minutes": 25, "actual_minutes": 10, "client_session_id": cid,
            })
            check("study session idempotent by client_session_id", r2.status_code == 200 and r2.json().get("id") == sess_id, f"{r2.status_code}")
        r = req("POST", JAVA, "/api/study-room/sessions", tok, json={"mode": "bad", "planned_minutes": 25, "actual_minutes": 10})
        check("study session bad mode 400", r.status_code == 400 and r.json().get("detail") == "未知的计时模式", f"{r.status_code}")
        r = req("POST", JAVA, "/api/study-room/sessions", tok, json={"mode": "short_break", "planned_minutes": 25, "actual_minutes": 10})
        check("study session break 400", r.status_code == 400 and "休息时段不记录" in r.json().get("detail", ""), f"{r.status_code}")
        r = req("POST", JAVA, "/api/study-room/sessions", tok, json={"mode": "focus", "planned_minutes": 25, "actual_minutes": 30})
        check("study session actual>planned 400", r.status_code == 400 and "实际时长不能超过计划时长" in r.json().get("detail", ""), f"{r.status_code}")
        r = req("POST", JAVA, "/api/study-room/sessions", tok, json={"mode": "focus", "planned_minutes": 25, "actual_minutes": 10, "source": "x"})
        check("study session bad source 400", r.status_code == 400 and r.json().get("detail") == "来源不合法", f"{r.status_code}")
        r = req("GET", JAVA, "/api/study-room/overview?days=7", tok)
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and jb.get("today", {}).get("focus_minutes") == 20 and jb.get("today", {}).get("session_count") == 1 \
            and len(jb.get("days", [])) == 7 and jb.get("week", {}).get("completed_count") == 1
        check("study overview", ok, f"{r.status_code} {str(jb)[:180]}")

        # ==================== 7. 勋章 ====================
        r = req("GET", JAVA, "/api/badges/me", tok)
        jb = r.json() if r.status_code == 200 else {}
        earned_codes = [x["code"] for x in jb.get("earned", [])] if jb else []
        ok = r.status_code == 200 and "level" in jb and "bronze_base" in earned_codes \
            and earned_codes[0] == "bronze_base" and jb.get("earned_count") == len(jb.get("earned", [])) \
            and jb.get("total_count") == jb.get("earned_count", 0) + len(jb.get("locked", []))
        check("badge wall default bronze_base first", ok, f"{r.status_code} earned={earned_codes[:4]}")
        r = req("POST", JAVA, "/api/badges/sync", tok, json={})
        new_codes = [x["code"] for x in (r.json() or {}).get("new", [])] if r.status_code == 200 else []
        check("badge sync awards hello (activity>=1)", r.status_code == 200 and "hello" in new_codes, f"{r.status_code} new={new_codes}")
        r = req("POST", JAVA, "/api/badges/seen", tok, json={})
        check("badge seen clears queue", r.status_code == 200 and r.json().get("message") == "已读" and r.json().get("count", 0) >= 1, f"{r.status_code} {r.text[:100]}")
        r = req("POST", JAVA, "/api/badges/sync", tok, json={})
        check("badge sync second time empty", r.status_code == 200 and r.json().get("new") == [], f"{r.status_code} {r.text[:100]}")
        r = req("PUT", JAVA, "/api/badges/signature", tok, json={"signature": f"冒烟签名{suffix}"})
        check("signature update", r.status_code == 200 and r.json().get("signature") == f"冒烟签名{suffix}", f"{r.status_code}")
        r = req("GET", JAVA, f"/api/badges/user/{tmp_uid}", tok)
        check("temp user wall", r.status_code == 200 and "level" in r.json(), f"{r.status_code}")
        r = req("GET", JAVA, f"/api/badges/user/{tmp_uid}/homepage", student)
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and jb.get("signature") == f"冒烟签名{suffix}" and "mutual" in jb and "highlights" in jb \
            and isinstance(jb.get("stats"), list) and "badges" in jb
        check("homepage as another viewer", ok, f"{r.status_code} {str(jb)[:180]}")
        r = req("GET", JAVA, "/api/badges/user/999999999", student)
        check("wall nonexistent 404", r.status_code == 404 and r.json().get("detail") == "用户不存在", f"{r.status_code}")
    finally:
        for rid in resource_ids:
            req("DELETE", JAVA, f"/api/admin/study-resources/{rid}", admin)
        if tmp_uid:
            mid = material_id if material_id else -1
            mysql_exec(
                f"DELETE FROM notifications WHERE related_id IN ({mid}) AND title='新的材料待归档';"
                f"DELETE FROM resource_favorites WHERE user_id={tmp_uid};"
                f"DELETE FROM resource_views WHERE user_id={tmp_uid};"
                f"DELETE FROM learning_events WHERE actor_id={tmp_uid};"
                f"DELETE FROM study_sessions WHERE student_id={tmp_uid};"
                f"DELETE FROM user_badges WHERE user_id={tmp_uid};"
                f"DELETE FROM material_archives WHERE student_id={tmp_uid};"
                f"DELETE FROM student_profile_snapshots WHERE student_id={tmp_uid};"
                f"DELETE FROM daily_presences WHERE student_id={tmp_uid};"
                f"DELETE FROM users WHERE id={tmp_uid};"
            )
            print("cleaned temp user", tmp_uid, "materials", mid)

    fails = [x for x in results if not x[1]]
    print(f"\n{len(results) - len(fails)}/{len(results)} checks passed")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
