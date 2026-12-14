"""P4-C 验收：外部学习平台（platforms + admin/platforms 9 接口）对拍与冒烟。

用法：<python> tools/acceptance/java_p4c_smoke.py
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
    subprocess.run([MYSQL, f"-u{user}", f"-p{pwd}", f"-h{host}", f"-P{port}",
                    "--default-character-set=utf8mb4", db, "-e", sql],
                   capture_output=True, text=True, encoding="utf-8", timeout=20)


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


def main() -> int:
    for _ in range(40):
        try:
            if httpx.get(f"{JAVA}/api/health", timeout=2).status_code == 200:
                break
        except Exception:
            pass
        time.sleep(1)
    admin, admin_info = login(JAVA, "admin", "admin123")
    student, stu = login(JAVA, "2024001", "123456")
    check("logins", bool(admin and student))
    if not admin or not student:
        return 1

    # ==================== 1. 对拍（读写同一库，除时间戳外序列化确定，做精确比对） ====================
    parity_calls = [
        ("GET", "/api/platforms/catalog", student, None),
        ("POST", "/api/platforms/validate", student, {"url": "https://www.bilibili.com/video/BV1xx411c7mD"}),
        ("POST", "/api/platforms/validate", student, {"url": "https://leetcode.com/problemset/all/"}),
        ("POST", "/api/platforms/validate", student, {"url": "https://www.custom-smoke.edu.cn/course?id=1#frag"}),
        ("POST", "/api/platforms/validate", student, {"url": "HTTPS://WWW.Bilibili.com/video/abc?p=1#x"}),
        ("POST", "/api/platforms/validate", student, {"url": "ftp://x.com"}),
        ("POST", "/api/platforms/validate", student, {"url": "https://user:pass@x.com/a"}),
        ("GET", "/api/platforms", student, None),
        ("GET", "/api/platforms", admin, None),
        ("GET", "/api/admin/platforms", admin, None),
    ]
    for i, (method, path, token, payload) in enumerate(parity_calls):
        kw = {"json": payload} if payload is not None else {}
        jr = req(method, JAVA, path, token, **kw)
        pr = req(method, PY, path, token, **kw)
        if jr.status_code != pr.status_code:
            check(f"parity#{i+1} {method} {path}", False, f"java={jr.status_code} py={pr.status_code} body={jr.text[:140]}")
            continue
        diff = diff_exact(jr.json(), pr.json())
        check(f"parity#{i+1} {method} {path} {str(payload or '')[:42]}", diff is None, diff or f"status={jr.status_code}")

    # ==================== 2. 权限 ====================
    r = req("GET", JAVA, "/api/admin/platforms", student)
    check("student admin platforms 403", r.status_code == 403, f"{r.status_code}")
    r = req("GET", JAVA, "/api/admin/platforms")
    check("anonymous admin platforms 401", r.status_code == 401, f"{r.status_code}")
    r = req("GET", JAVA, "/api/platforms")
    check("anonymous platforms 401", r.status_code == 401, f"{r.status_code}")
    r = req("POST", JAVA, "/api/platforms/validate", student, json={"url": ""})
    check("validate empty url 422", r.status_code == 422, f"{r.status_code} {r.text[:100]}")

    suffix = uuid.uuid4().hex[:6]
    tmp_uid = None
    admin_platform_id = None
    custom_name = f"冒烟自建{suffix}"
    sys_name = f"冒烟系统平台{suffix}"
    try:
        # ==================== 3. 注册临时用户 ====================
        clear_rate()
        opts = req("GET", JAVA, "/api/auth/register/options").json()
        college = opts["colleges"][0]
        major = next(m for m in opts["majors"] if m["college_id"] == college["id"])
        cap = req("GET", JAVA, "/api/auth/captcha").json()
        code = redis_get(f"auth:captcha:{cap['captcha_id']}")
        username = "8" + str(int(time.time()))[-9:]
        phone = "138" + str(int(time.time()))[-8:]
        r = req("POST", JAVA, "/api/auth/register", json={
            "role": "student", "student_no": username, "password": "SmokePass1", "name": "平台冒烟",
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

        # ==================== 4. URL 校验 ====================
        custom_url_raw = f"HTTPS://WWW.Custom-{suffix}.EDU.CN/Course/1?x=2#frag"
        r = req("POST", JAVA, "/api/platforms/validate", tok, json={"url": custom_url_raw})
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and jb.get("supported") is False and jb.get("can_add_manual") is True \
            and jb.get("normalized_url") == f"https://custom-{suffix}.edu.cn/Course/1?x=2" \
            and jb.get("metrics") == ["minutes", "count", "score", "times"]
        check("validate custom url", ok, f"{r.status_code} {r.text[:180]}")

        # ==================== 5. 学生自建平台 ====================
        r = req("GET", JAVA, "/api/platforms", tok)
        jb = r.json() if r.status_code == 200 else []
        ok = r.status_code == 200 and isinstance(jb, list) and all(x.get("owner_id") != tmp_uid for x in jb)
        check("temp user starts with system platforms only", ok, f"{r.status_code} count={len(jb) if isinstance(jb, list) else '?'}")

        r = req("POST", JAVA, "/api/platforms", tok, json={"url": f"https://custom-{suffix}.edu.cn/"})
        check("add unknown without allow_manual 400", r.status_code == 400
              and "目录暂未收录该平台" in r.json().get("detail", ""), f"{r.status_code} {r.text[:120]}")

        r = req("POST", JAVA, "/api/platforms", tok, json={
            "url": custom_url_raw, "name": custom_name, "allow_manual": True,
        })
        jb = r.json() if r.status_code == 200 else {}
        custom_id = jb.get("id")
        ok = r.status_code == 200 and bool(custom_id) and jb.get("name") == custom_name \
            and jb.get("domain") == f"custom-{suffix}.edu.cn" and jb.get("category") == "other" \
            and jb.get("deep_link") == f"https://custom-{suffix}.edu.cn/Course/1?x=2" \
            and jb.get("description") == "学生自建平台，手动回填学习记录" \
            and jb.get("requires_login") is False and jb.get("enabled") is True \
            and jb.get("sort_order") == 910 and jb.get("owner_id") == tmp_uid \
            and jb.get("connector_key") is None and jb.get("data_mode") == "manual" \
            and jb.get("metrics") == ["minutes", "count", "score", "times"] \
            and jb.get("is_custom") is True and jb.get("source") == "student"
        check("add custom platform", ok, f"{r.status_code} {r.text[:200]}")

        r = req("POST", JAVA, "/api/platforms", tok, json={
            "url": f"http://custom-{suffix}.edu.cn/other", "name": "另一个名字", "allow_manual": True,
        })
        jb2 = r.json() if r.status_code == 200 else {}
        check("add same host returns existing", r.status_code == 200 and jb2.get("id") == custom_id
              and jb2.get("name") == custom_name, f"{r.status_code} {r.text[:160]}")

        r = req("POST", JAVA, "/api/platforms", tok, json={
            "url": "https://www.bilibili.com/video/1", "name": "别的",
        })
        jb3 = r.json() if r.status_code == 200 else {}
        check("add catalog url returns system platform", r.status_code == 200
              and jb3.get("owner_id") is None and jb3.get("source") == "system"
              and jb3.get("connector_key") == "bilibili", f"{r.status_code} {r.text[:160]}")

        r = req("GET", JAVA, "/api/platforms", tok)
        jb = r.json() if r.status_code == 200 else []
        ok = r.status_code == 200 and any(x.get("id") == custom_id for x in jb)
        check("list platforms contains custom", ok, f"{r.status_code}")
        pr = req("GET", PY, "/api/platforms", tok)
        check("parity temp user platform list", pr.status_code == 200 and diff_exact(jb, pr.json()) is None,
              diff_exact(jb, pr.json()) or "")

        r = req("DELETE", JAVA, f"/api/platforms/{custom_id}", student)
        check("other student cannot delete custom 404", r.status_code == 404
              and r.json().get("detail") == "平台不存在或不可删除", f"{r.status_code}")

        r = req("DELETE", JAVA, f"/api/platforms/{custom_id}", tok)
        check("delete own platform", r.status_code == 200 and r.json().get("ok") is True, f"{r.status_code} {r.text[:100]}")
        r = req("GET", JAVA, "/api/platforms", tok)
        jb = r.json() if r.status_code == 200 else []
        check("deleted platform hidden from list", r.status_code == 200 and all(x.get("id") != custom_id for x in jb),
              f"{r.status_code}")
        r = req("GET", JAVA, "/api/admin/platforms", admin)
        jb_admin = r.json() if r.status_code == 200 else []
        found = next((x for x in jb_admin if x.get("id") == custom_id), None)
        check("deleted platform soft-disabled in admin list", found is not None and found.get("enabled") is False,
              str(found)[:160])
        pr = req("GET", PY, "/api/admin/platforms", admin)
        check("parity admin platform list after soft delete",
              pr.status_code == 200 and diff_exact(jb_admin, pr.json()) is None, diff_exact(jb_admin, pr.json()) or "")

        # ==================== 6. 管理端 CRUD ====================
        r = req("POST", JAVA, "/api/admin/platforms", student, json={
            "name": "x", "deep_link": "https://x.com/"})
        check("student admin create 403", r.status_code == 403, f"{r.status_code}")

        r = req("POST", JAVA, "/api/admin/platforms", admin, json={
            "name": f" {sys_name} ", "domain": "smoke-platform.edu.cn", "logo_url": None,
            "category": "other", "deep_link": "https://smoke-platform.edu.cn/",
            "description": "管理端冒烟", "requires_login": True, "enabled": True,
            "sort_order": 77, "connector_key": "smoke_key", "data_mode": "api",
            "metrics": "score,minutes,unknown",
        })
        jb = r.json() if r.status_code == 200 else {}
        admin_platform_id = jb.get("id")
        ok = r.status_code == 200 and bool(admin_platform_id) and jb.get("name") == sys_name \
            and jb.get("owner_id") is None and jb.get("source") == "system" and jb.get("is_custom") is False \
            and jb.get("metrics") == ["score", "minutes"] and jb.get("data_mode") == "api" \
            and jb.get("connector_key") == "smoke_key" and jb.get("sort_order") == 77 \
            and jb.get("requires_login") is True and jb.get("enabled") is True
        check("admin create platform", ok, f"{r.status_code} {r.text[:200]}")

        r = req("POST", JAVA, "/api/admin/platforms", admin, json={
            "name": sys_name, "deep_link": "https://smoke-platform.edu.cn/"})
        check("admin create duplicate name 400", r.status_code == 400
              and r.json().get("detail") == "平台名称已存在", f"{r.status_code}")

        r = req("PUT", JAVA, f"/api/admin/platforms/{admin_platform_id}", admin, json={
            "name": f"冒烟系统平台改{suffix}", "category": "mooc",
            "deep_link": "https://smoke-platform.edu.cn/new", "domain": None,
            "description": None, "sort_order": 78,
        })
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and jb.get("name") == f"冒烟系统平台改{suffix}" \
            and jb.get("category") == "mooc" and jb.get("deep_link") == "https://smoke-platform.edu.cn/new" \
            and jb.get("domain") is None and jb.get("description") is None \
            and jb.get("requires_login") is False and jb.get("enabled") is True \
            and jb.get("sort_order") == 78 and jb.get("connector_key") == "smoke_key" \
            and jb.get("data_mode") == "api" and jb.get("metrics") == ["score", "minutes"]
        check("admin update full replace preserves optional", ok, f"{r.status_code} {r.text[:220]}")

        r = req("PUT", JAVA, f"/api/admin/platforms/{admin_platform_id}", admin, json={
            "name": "中国大学MOOC", "deep_link": "https://x.com/"})
        check("admin update duplicate name 400", r.status_code == 400
              and r.json().get("detail") == "平台名称已存在", f"{r.status_code}")
        r = req("PUT", JAVA, "/api/admin/platforms/999999999", admin, json={
            "name": "nope", "deep_link": "https://x.com/"})
        check("admin update missing 404", r.status_code == 404
              and r.json().get("detail") == "平台不存在", f"{r.status_code}")

        r = req("GET", JAVA, "/api/admin/platforms", admin)
        jb_admin = r.json() if r.status_code == 200 else []
        pr = req("GET", PY, "/api/admin/platforms", admin)
        check("parity admin platform list after create/update",
              pr.status_code == 200 and diff_exact(jb_admin, pr.json()) is None, diff_exact(jb_admin, pr.json()) or "")

        r = req("DELETE", JAVA, f"/api/admin/platforms/{admin_platform_id}", admin)
        check("admin delete platform", r.status_code == 200 and r.json().get("ok") is True, f"{r.status_code}")
        admin_platform_id = None
        r = req("DELETE", JAVA, "/api/admin/platforms/999999999", admin)
        check("admin delete missing 404", r.status_code == 404
              and r.json().get("detail") == "平台不存在", f"{r.status_code}")

    finally:
        if admin_platform_id:
            req("DELETE", JAVA, f"/api/admin/platforms/{admin_platform_id}", admin)
        if tmp_uid:
            mysql_exec(
                f"DELETE FROM external_platforms WHERE owner_id={tmp_uid};"
                f"DELETE FROM external_platforms WHERE name LIKE '冒烟%';"
                f"DELETE FROM student_profile_snapshots WHERE student_id={tmp_uid};"
                f"DELETE FROM daily_presences WHERE student_id={tmp_uid};"
                f"DELETE FROM learning_events WHERE actor_id={tmp_uid};"
                f"DELETE FROM users WHERE id={tmp_uid};"
            )
            print("cleaned temp user", tmp_uid)

    fails = [x for x in results if not x[1]]
    print(f"\n{len(results) - len(fails)}/{len(results)} checks passed")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
