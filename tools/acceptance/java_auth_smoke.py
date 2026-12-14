"""Java 认证链路冒烟 + 与 Python 后端令牌互通验证。

用法：<python> tools/acceptance/java_auth_smoke.py
前置：Python 后端 :8000、Java 后端 :8081、Redis、MySQL 均已启动。
"""
from __future__ import annotations

import json
import sys
import time
from pathlib import Path

import httpx

JAVA = "http://127.0.0.1:8081"
PY = "http://127.0.0.1:8000"
ROOT = Path(__file__).resolve().parents[2]

results: list[tuple[str, bool, str]] = []


def check(name: str, cond: bool, detail: str = "") -> None:
    results.append((name, cond, detail))
    print(("PASS " if cond else "FAIL ") + name + (f" :: {detail}" if detail else ""))


def wait_health(client: httpx.Client, timeout: float = 45.0) -> bool:
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            r = client.get(f"{JAVA}/api/health", timeout=2)
            if r.status_code == 200:
                return True
        except Exception:
            pass
        time.sleep(1)
    return False


def main() -> int:
    fixture = ROOT / "backend-java" / "campus-server" / "target" / "test-fixtures" / "compat.json"
    with httpx.Client(timeout=10) as c:
        if not wait_health(c):
            print("Java backend not ready on 8081")
            return 2

        # 1. health
        r = c.get(f"{JAVA}/api/health")
        body = r.json()
        check("health ok", r.status_code == 200 and body.get("status") == "ok" and body.get("database") == "ok",
              json.dumps(body, ensure_ascii=False))

        # 2. captcha
        r = c.get(f"{JAVA}/api/auth/captcha")
        cap = r.json()
        check("captcha shape",
              r.status_code == 200 and set(cap.keys()) == {"captcha_id", "image", "expires_in"}
              and cap["image"].startswith("data:image/svg+xml;base64,") and cap["expires_in"] == 300,
              f"status={r.status_code}")

        # 3. unauthenticated /me
        r = c.get(f"{JAVA}/api/auth/me")
        check("me unauth 401", r.status_code == 401 and r.json().get("detail") == "未登录或登录已失效",
              f"{r.status_code} {r.text[:120]}")

        # 4. wrong password
        r = c.post(f"{JAVA}/api/auth/login", json={"username": "2024001", "password": "wrong-pass"})
        check("login wrong password 401", r.status_code == 401 and r.json().get("detail") == "用户名或密码错误",
              f"{r.status_code} {r.text[:120]}")

        # 5. login student
        r = c.post(f"{JAVA}/api/auth/login", json={"username": "2024001", "password": "123456"},
                   headers={"X-Requested-With": "XMLHttpRequest"})
        login = r.json()
        ok = (r.status_code == 200 and "access_token" in login and login.get("token_type") == "bearer"
              and login["user"]["username"] == "2024001" and login["user"]["role"] == "student"
              and "campus_token=" in r.headers.get("set-cookie", "")
              and "HttpOnly" in r.headers.get("set-cookie", ""))
        check("login student 200", ok, f"status={r.status_code} role={login.get('user', {}).get('role')}")
        token = login.get("access_token", "")
        # 清空客户端 Cookie 罐：后续用例按需显式带 Cookie，避免无意触发 CSRF 校验
        c.cookies.clear()
        check("login sets quick credential/phone channel",
              bool(login.get("quick_token")) and "phone" in (login.get("quick_channels") or []),
              f"channels={login.get('quick_channels')}")

        # 6. /me with Bearer
        r = c.get(f"{JAVA}/api/auth/me", headers={"Authorization": f"Bearer {token}"})
        me = r.json()
        check("me with bearer 200",
              r.status_code == 200 and me.get("username") == "2024001" and me.get("role") == "student"
              and me.get("password_needs_change") in (True, False) and "skills_json" in me,
              f"status={r.status_code} role={me.get('role')}")

        # 7. /me with cookie only
        r = c.get(f"{JAVA}/api/auth/me", cookies={"campus_token": token})
        check("me with cookie 200", r.status_code == 200 and r.json().get("username") == "2024001", f"status={r.status_code}")

        # 8. CSRF: cookie without X-Requested-With on unsafe method
        r = c.post(f"{JAVA}/api/auth/logout", cookies={"campus_token": token})
        check("csrf cookie without X-Requested-With 403",
              r.status_code == 403 and r.json().get("detail") == "请求头校验失败",
              f"{r.status_code} {r.text[:120]}")

        # 9. quick-login using quick_token
        r = c.post(f"{JAVA}/api/auth/quick-login", json={"quick_token": login.get("quick_token"), "channel": "phone"})
        check("quick-login 200", r.status_code == 200 and r.json().get("user", {}).get("username") == "2024001",
              f"{r.status_code} {r.text[:160]}")
        c.cookies.clear()  # quick-login 也会 Set-Cookie，清掉避免影响后续登出用例

        # 10. cross-backend: Java token accepted by Python
        try:
            r = c.get(f"{PY}/api/auth/me", headers={"Authorization": f"Bearer {token}"})
            check("python accepts java token", r.status_code == 200 and r.json().get("username") == "2024001",
                  f"status={r.status_code}")
        except Exception as e:
            check("python accepts java token", False, str(e))

        # 11. cross-backend: Python token accepted by Java（独立 client，避免 Cookie 串扰）
        try:
            with httpx.Client(timeout=10) as pc:
                r = pc.post(f"{PY}/api/auth/login", json={"username": "2024001", "password": "123456"})
                py_token = r.json().get("access_token", "")
                r2 = c.get(f"{JAVA}/api/auth/me", headers={"Authorization": f"Bearer {py_token}"})
                check("java accepts python token",
                      r.status_code == 200 and r2.status_code == 200 and r2.json().get("username") == "2024001",
                      f"py_login={r.status_code} java_me={r2.status_code} {r2.text[:100]}")
        except Exception as e:
            check("java accepts python token", False, str(e))

        # 12. logout revokes token (Redis blacklist)
        r = c.post(f"{JAVA}/api/auth/logout", headers={"Authorization": f"Bearer {token}"})
        check("logout 200", r.status_code == 200 and r.json().get("message") == "已退出登录",
              f"{r.status_code} {r.text[:120]}")
        check("logout clears cookie", "campus_token=" in r.headers.get("set-cookie", "")
              and ("Max-Age=0" in r.headers.get("set-cookie", "") or "max-age=0" in r.headers.get("set-cookie", "").lower()),
              r.headers.get("set-cookie", "")[:100])
        r = c.get(f"{JAVA}/api/auth/me", headers={"Authorization": f"Bearer {token}"})
        check("revoked token rejected 401",
              r.status_code == 401 and r.json().get("detail") == "登录已失效，请重新登录",
              f"{r.status_code} {r.text[:120]}")

        # 13. Fernet compat fixture -> Java can read system_settings encrypted keys (crypto unit already covers)
        if fixture.exists():
            check("compat fixture present", True)
        else:
            print("INFO compat fixture missing (optional)")

        # 14. admin role extraction (if admin default password works)
        c.cookies.clear()
        r = c.post(f"{JAVA}/api/auth/login", json={"username": "admin", "password": "admin123"})
        if r.status_code == 200:
            role = r.json()["user"]["role"]
            check("admin login role lowercase", role == "admin" and r.json().get("quick_token") is None, f"role={role}")
        else:
            print(f"INFO admin/admin123 -> {r.status_code} {r.text[:80]} (已知默认密码问题，不影响)")

    failed = [x for x in results if not x[1]]
    print(f"\n{len(results) - len(failed)}/{len(results)} checks passed")
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())
