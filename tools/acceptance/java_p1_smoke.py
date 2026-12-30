"""P1 验收：Python/Java 响应结构对拍 + P1 全流程冒烟（写操作使用唯一前缀，结束后清理）。

用法：<python> tools/acceptance/java_p1_smoke.py
前置：Python :8000、Java :8081、Redis、MySQL 已启动；Java 处于 P1 阶段。
"""
from __future__ import annotations

import base64
import json
import re
import subprocess
import sys
import time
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


def redis_cmd(*args: str) -> str:
    try:
        out = subprocess.run([REDIS_CLI, "-p", "6379", *args], capture_output=True, text=True, timeout=5)
        return out.stdout.strip()
    except Exception:
        return ""


def clear_login_rate_limits():
    keys = redis_cmd("--scan", "--pattern", "ratelimit:login:*").splitlines()
    for k in keys:
        if k.strip():
            redis_cmd("DEL", k.strip())


def mysql_exec(sql: str):
    env = load_env()
    m = re.match(r"mysql\+pymysql://([^:]+):([^@]+)@([^:/]+):(\d+)/([^?]+)", env["DATABASE_URL"])
    user, pwd, host, port, db = m.groups()
    subprocess.run([MYSQL, f"-u{user}", f"-p{pwd}", f"-h{host}", f"-P{port}", db, "-e", sql],
                   capture_output=True, text=True, timeout=15)


def login(base: str, username: str, password: str):
    clear_login_rate_limits()
    r = httpx.post(f"{base}/api/auth/login", json={"username": username, "password": password},
                   headers={"X-Requested-With": "XMLHttpRequest"}, timeout=15)
    if r.status_code != 200:
        return None, r
    return r.json(), r


def get_json(base: str, path: str, token: str | None = None):
    headers = {"X-Requested-With": "XMLHttpRequest"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    r = httpx.get(f"{base}{path}", headers=headers, timeout=20)
    try:
        return r.status_code, r.json()
    except Exception:
        return r.status_code, None


DYN_KEYS = {"timestamp", "last_active_at", "created_at", "updated_at", "generated_at",
            "advice", "degrade_reason", "submitted_at", "handled_at"}


def shape(obj):
    """结构签名：键 + 值类型；动态字段只记类型。"""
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


def compare_endpoints(admin_token: str, student_token: str):
    pairs = [
        ("GET", "/api/settings", admin_token),
        ("GET", "/api/settings/public", None),
        ("GET", "/api/settings/voice/info", admin_token),
        ("GET", "/api/settings/site_name", admin_token),
        ("GET", "/api/admin/colleges", admin_token),
        ("GET", "/api/admin/majors", admin_token),
        ("GET", "/api/admin/class-groups", admin_token),
        ("GET", "/api/admin/org-scope", admin_token),
        ("GET", "/api/admin/students?page=1&page_size=5", admin_token),
        ("GET", "/api/admin/students/stats", admin_token),
        ("GET", "/api/admin/students/9", admin_token),
        ("GET", "/api/admin/password-reset-requests", admin_token),
        ("GET", "/api/auth/teachers", student_token),
        ("GET", "/api/auth/register/options", None),
        ("GET", "/api/profile/me", student_token),
        ("GET", "/api/profile/student/9", admin_token),
        ("GET", "/api/profile/student/9/trends", admin_token),
        ("GET", "/api/teacher/students/9/insight", admin_token),
    ]
    for method, path, token in pairs:
        js, jb = get_json(JAVA, path, token)
        ps, pb = get_json(PY, path, token)
        if js != ps:
            check(f"parity {path}", False, f"status java={js} py={ps} body={str(jb)[:120]}")
            continue
        if jb is None or pb is None:
            check(f"parity {path}", True, f"status={js} (binary/non-json)")
            continue
        sj, sp = shape(jb), shape(pb)
        if sj != sp:
            # 具体指出差异键
            diff = []
            if isinstance(sj, dict) and isinstance(sp, dict):
                for k in sorted(set(sj) | set(sp)):
                    if sj.get(k) != sp.get(k):
                        diff.append(f"{k}: java={sj.get(k)} py={sp.get(k)}")
            check(f"parity {path}", False, "; ".join(diff)[:260])
        else:
            check(f"parity {path}", True, f"status={js}")


def main() -> int:
    # 1. 服务就绪
    for _ in range(40):
        try:
            if httpx.get(f"{JAVA}/api/health", timeout=2).status_code == 200:
                break
        except Exception:
            pass
        time.sleep(1)
    clear_login_rate_limits()

    admin, r = login(JAVA, "admin", "admin123")
    check("java admin login", admin is not None, f"{r.status_code} {r.text[:80]}")
    if not admin:
        print("cannot continue without admin login")
        return 1
    admin_token = admin["access_token"]
    student, r = login(JAVA, "2024001", "123456")
    check("java student login", student is not None, f"{r.status_code} {r.text[:80]}")
    if not student:
        return 1
    student_token = student["access_token"]

    # 2. 响应结构对拍
    compare_endpoints(admin_token, student_token)

    # 3. 权限边界
    s, b = get_json(JAVA, "/api/admin/students?page=1&page_size=1", student_token)
    check("student blocked from admin api 403", s == 403 and b and b.get("detail") == "权限不足", f"{s} {b}")
    s, b = get_json(JAVA, "/api/admin/colleges", None)
    check("anonymous blocked admin api 401", s == 401 and b and b.get("detail") == "未登录或登录已失效", f"{s}")
    s, b = get_json(JAVA, "/api/settings", None)
    check("anonymous blocked settings 401", s == 401, f"{s}")
    s, b = get_json(JAVA, "/api/settings/public", None)
    check("public settings anonymous 200", s == 200 and "site_name" in (b or {}), f"{s}")

    # 4. 组织架构增删改（唯一前缀，结束后清理）
    suffix = str(int(time.time()))[-6:]
    cname = f"冒烟学院{suffix}"
    h = {"X-Requested-With": "XMLHttpRequest", "Authorization": f"Bearer {admin_token}"}
    r = httpx.post(f"{JAVA}/api/admin/colleges", headers=h, json={"name": cname, "code": f"SMK{suffix}", "description": "java-smoke"})
    check("create college", r.status_code == 200 and r.json().get("name") == cname, f"{r.status_code} {r.text[:100]}")
    college_id = r.json().get("id") if r.status_code == 200 else None
    r2 = httpx.post(f"{JAVA}/api/admin/colleges", headers=h, json={"name": cname, "code": f"SMK{suffix}2"})
    check("duplicate college 400", r2.status_code == 400 and r2.json().get("detail") == "学院名称已存在", f"{r2.status_code} {r2.text[:80]}")
    major_id = cg_id = user_id = None
    try:
        r = httpx.post(f"{JAVA}/api/admin/majors", headers=h, json={"college_id": college_id, "name": f"冒烟专业{suffix}", "code": f"MJ{suffix}"})
        check("create major", r.status_code == 200 and r.json().get("college_name") == cname, f"{r.status_code} {r.text[:120]}")
        major_id = r.json().get("id")
        r = httpx.post(f"{JAVA}/api/admin/class-groups", headers=h, json={"major_id": major_id, "name": f"冒烟班{suffix}", "grade": 2026})
        check("create class group", r.status_code == 200 and r.json().get("major_name") == f"冒烟专业{suffix}", f"{r.status_code} {r.text[:120]}")
        cg_id = r.json().get("id")
        s, b = get_json(JAVA, f"/api/admin/class-groups?major_id={major_id}", admin_token)
        check("list class groups by major", s == 200 and len(b) == 1 and b[0]["student_count"] == 0, f"{s} {b}")
        r = httpx.delete(f"{JAVA}/api/admin/majors/{major_id}", headers=h)
        check("delete major with class blocked", r.status_code == 400 and "班级" in r.json().get("detail", ""), f"{r.status_code} {r.text[:80]}")
        r = httpx.put(f"{JAVA}/api/admin/class-groups/{cg_id}", headers=h, json={"major_id": major_id, "name": f"冒烟班改{suffix}", "grade": 2026})
        check("update class group", r.status_code == 200 and r.json().get("name") == f"冒烟班改{suffix}", f"{r.status_code}")
        r = httpx.put(f"{JAVA}/api/admin/colleges/{college_id}", headers=h, json={"name": cname + "改", "code": f"SMK{suffix}"})
        check("update college", r.status_code == 200 and r.json().get("name") == cname + "改", f"{r.status_code}")
    finally:
        if cg_id:
            httpx.delete(f"{JAVA}/api/admin/class-groups/{cg_id}", headers=h)
        if major_id:
            r = httpx.delete(f"{JAVA}/api/admin/majors/{major_id}", headers=h)
            check("delete major", r.status_code == 200, f"{r.status_code}")
        if college_id:
            r = httpx.delete(f"{JAVA}/api/admin/colleges/{college_id}", headers=h)
            check("delete college", r.status_code == 200, f"{r.status_code}")

    # 5. 上传 / 下载
    png = base64.b64decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
    sh = {"X-Requested-With": "XMLHttpRequest", "Authorization": f"Bearer {student_token}"}
    r = httpx.post(f"{JAVA}/api/upload", headers=sh, files={"file": ("smoke.png", png, "image/png")})
    check("upload png", r.status_code == 200 and r.json().get("url", "").startswith("/api/files/root/"), f"{r.status_code} {r.text[:120]}")
    url = r.json().get("url") if r.status_code == 200 else None
    if url:
        rr = httpx.get(f"{JAVA}{url}", headers={"Authorization": f"Bearer {student_token}"})
        check("download uploaded file with auth", rr.status_code == 200 and rr.content == png, f"{rr.status_code} ct={rr.headers.get('content-type')}")
        rr = httpx.get(f"{JAVA}{url}")
        check("download root file anonymous 401", rr.status_code == 401, f"{rr.status_code}")
        fname = url.split("/")[-1]
        try:
            (ROOT / "backend" / "uploads" / fname).unlink(missing_ok=True)
        except BaseException:
            # 受环境删除拦截时忽略（残留单个测试图片可接受）
            pass
    r = httpx.post(f"{JAVA}/api/upload", headers=sh, files={"file": ("bad.exe", b"MZ", "application/octet-stream")})
    check("upload bad ext 400", r.status_code == 400 and "不支持的文件类型" in r.json().get("detail", ""), f"{r.status_code} {r.text[:80]}")

    # 6. 注册 → 改资料 → 改密（新用户，结束后清理）
    clear_login_rate_limits()
    cap = httpx.get(f"{JAVA}/api/auth/captcha").json()
    code = redis_cmd("GET", f"auth:captcha:{cap['captcha_id']}")
    check("captcha stored in redis", len(code) == 4, f"code_len={len(code)}")
    options = httpx.get(f"{JAVA}/api/auth/register/options").json()
    college = options["colleges"][0]
    major = next(m for m in options["majors"] if m["college_id"] == college["id"])
    username = "9" + str(int(time.time()))[-9:]
    phone = "139" + str(int(time.time()))[-8:]
    reg_payload = {
        "role": "student", "student_no": username, "password": "SmokePass1", "name": "冒烟测试",
        "college_id": college["id"], "major_id": major["id"], "class_group_id": 0,
        "grade": "", "education": "本科", "phone": phone, "qq": "",
        "interests": ["测试"], "short_term_goal": "冒烟短期目标", "long_term_goal": "冒烟长期目标",
        "captcha_id": cap["captcha_id"], "captcha_code": code,
    }
    clear_login_rate_limits()
    r = httpx.post(f"{JAVA}/api/auth/register", headers={"X-Requested-With": "XMLHttpRequest"}, json=reg_payload)
    reg_ok = r.status_code == 200 and r.json().get("user", {}).get("username") == username
    check("register new student", reg_ok, f"{r.status_code} {r.text[:160]}")
    reg_token = r.json().get("access_token") if reg_ok else None
    if reg_ok:
        user_id = r.json()["user"]["id"]
        rh = {"X-Requested-With": "XMLHttpRequest", "Authorization": f"Bearer {reg_token}"}
        r = httpx.put(f"{JAVA}/api/auth/profile", headers=rh, json={"signature": "smoke-sig", "qq": "123456"})
        check("update profile", r.status_code == 200 and r.json().get("signature") == "smoke-sig" and r.json().get("qq") == "123456", f"{r.status_code} {r.text[:100]}")
        # change-password with captcha
        cap2 = httpx.get(f"{JAVA}/api/auth/captcha").json()
        code2 = redis_cmd("GET", f"auth:captcha:{cap2['captcha_id']}")
        r = httpx.put(f"{JAVA}/api/auth/change-password", headers=rh,
                      json={"old_password": "SmokePass1", "new_password": "SmokePass2", "captcha_id": cap2["captcha_id"], "captcha_code": code2})
        check("change password", r.status_code == 200 and r.json().get("message") == "密码修改成功", f"{r.status_code} {r.text[:100]}")
        clear_login_rate_limits()
        new_login, _ = login(JAVA, username, "SmokePass2")
        check("login with new password", new_login is not None, "")
        # disable account -> token should be rejected 403
        r = httpx.put(f"{JAVA}/api/admin/users/{user_id}/status", headers=h, json={"is_active": False})
        check("admin disable user", r.status_code == 200 and r.json().get("is_active") is False, f"{r.status_code}")
        s, b = get_json(JAVA, "/api/auth/me", reg_token)
        check("disabled user rejected 403", s == 403 and b and b.get("detail") == "账号已被禁用，请联系管理员", f"{s} {b}")
        r = httpx.put(f"{JAVA}/api/admin/users/{user_id}/status", headers=h, json={"is_active": True})
        check("admin re-enable user", r.status_code == 200 and r.json().get("is_active") is True, f"{r.status_code}")
        # teacher insight for new student via admin
        s, b = get_json(JAVA, f"/api/teacher/students/{user_id}/insight", admin_token)
        check("insight for new student", s == 200 and b.get("student_id") == user_id and "evidence" in b.get("profile", {}), f"{s}")

    # 7. 短信验证码登录（debug 通道）+ 忘记密码审批闭环（使用新注册用户）
    if reg_ok:
        clear_login_rate_limits()
        r = httpx.post(f"{JAVA}/api/auth/sms/send", json={"phone": phone, "purpose": "login"},
                       headers={"X-Requested-With": "XMLHttpRequest"})
        ok = r.status_code == 200 and r.json().get("provider") == "debug" and r.json().get("debug_code")
        check("sms send debug code", ok, f"{r.status_code} {r.text[:120]}")
        if ok:
            sms_code = r.json()["debug_code"]
            clear_login_rate_limits()
            r = httpx.post(f"{JAVA}/api/auth/phone-login", json={"phone": phone, "code": sms_code},
                           headers={"X-Requested-With": "XMLHttpRequest"})
            check("phone login", r.status_code == 200 and r.json().get("user", {}).get("username") == username, f"{r.status_code} {r.text[:120]}")
            r = httpx.post(f"{JAVA}/api/auth/phone-login", json={"phone": phone, "code": sms_code},
                           headers={"X-Requested-With": "XMLHttpRequest"})
            check("sms code one-time", r.status_code == 400, f"{r.status_code}")

        # forgot password flow using new user's phone & name
        clear_login_rate_limits()
        cap3 = httpx.get(f"{JAVA}/api/auth/captcha").json()
        code3 = redis_cmd("GET", f"auth:captcha:{cap3['captcha_id']}")
        r = httpx.post(f"{JAVA}/api/auth/forgot-password",
                       json={"username": username, "name": "冒烟测试", "contact": phone, "reason": "java-smoke-verify",
                             "captcha_id": cap3["captcha_id"], "captcha": code3},
                       headers={"X-Requested-With": "XMLHttpRequest"})
        ok = r.status_code == 200 and r.json().get("status") == "pending"
        check("forgot-password submit", ok, f"{r.status_code} {r.text[:140]}")
        if ok:
            req_id = r.json()["id"]
            s, b = get_json(JAVA, f"/api/auth/forgot-password/{req_id}?username={username}", None)
            check("forgot-password status", s == 200 and b.get("status") == "pending", f"{s} {b}")
            r = httpx.post(f"{JAVA}/api/admin/password-reset-requests/{req_id}/reject?note=冒烟拒绝", headers=h)
            check("admin reject reset", r.status_code == 200 and r.json().get("message") == "已驳回该申请", f"{r.status_code} {r.text[:80]}")
            s, b = get_json(JAVA, f"/api/auth/forgot-password/{req_id}?username={username}", None)
            check("forgot-password rejected status", s == 200 and b.get("status") == "rejected" and "冒烟拒绝" in b.get("message", ""), f"{s} {b}")
            # admin approve flow on second request
            clear_login_rate_limits()
            cap4 = httpx.get(f"{JAVA}/api/auth/captcha").json()
            code4 = redis_cmd("GET", f"auth:captcha:{cap4['captcha_id']}")
            r = httpx.post(f"{JAVA}/api/auth/forgot-password",
                           json={"username": username, "name": "冒烟测试", "contact": phone, "reason": "java-smoke-verify-2",
                                 "captcha_id": cap4["captcha_id"], "captcha": code4},
                           headers={"X-Requested-With": "XMLHttpRequest"})
            if r.status_code == 200:
                req2 = r.json()["id"]
                r = httpx.post(f"{JAVA}/api/admin/password-reset-requests/{req2}/approve", headers=h)
                check("admin approve reset", r.status_code == 200 and r.json().get("initial_password") == "123456", f"{r.status_code} {r.text[:100]}")

    # 8. 管理端学生列表中文搜索 + 详情
    s, b = get_json(JAVA, "/api/admin/students?search=2024001&page=1&page_size=5", admin_token)
    check("admin students search", s == 200 and b.get("total", 0) >= 1 and b["items"], f"{s} total={b.get('total') if b else None}")

    # 9. 清理新注册用户相关数据
    if reg_ok and user_id:
        mysql_exec(
            f"DELETE FROM growth_goals WHERE student_id={user_id};"
            f"DELETE FROM student_profile_snapshots WHERE student_id={user_id};"
            f"DELETE FROM daily_presences WHERE student_id={user_id};"
            f"DELETE FROM sms_logs WHERE user_id={user_id} OR receiver_phone='{phone}';"
            f"DELETE FROM notifications WHERE user_id={user_id} OR sender_id={user_id};"
            f"DELETE FROM password_reset_requests WHERE user_id={user_id};"
            f"DELETE FROM users WHERE id={user_id};"
        )
        print("cleaned up test user", user_id)

    # 清理测试图
    fails = [x for x in results if not x[1]]
    print(f"\n{len(results) - len(fails)}/{len(results)} checks passed")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
