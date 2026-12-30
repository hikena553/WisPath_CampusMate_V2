"""阶段三验收：注册多学校 / 校外人员 / 企业角色 / 学校管理 / 资讯按学校隔离。

用法：python tools/acceptance/java_stage3_smoke.py
前提：Java 8081、Python 8000 运行，MySQL / Redis 可用。

覆盖范围：
- 公开学校目录与注册选项（schools / educations / roles）；
- 管理员学校 CRUD（内置不可删除/停用、重名冲突、学生数统计、权限 401/403）；
- 学生注册：学校维度（非本校不要求院系）、学历枚举校验、非法学校/学历拦截；
- 校外人员注册：手机号为账号、无学校、identity=external、仅通用资讯；
- 企业注册：role=enterprise + 企业名称、企业工作台 overview / profile、学生访问 403；
- 资讯学校隔离：绑定学校源仅本校学生可见，通用源所有人可见；
- 清理全部测试数据（用户 / 学校 / 资讯源 / 资讯条目 / 投递记录）。
"""
from __future__ import annotations

import random
import re
import subprocess
import sys
import time
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import httpx  # noqa: E402
import pymysql  # noqa: E402

from java_p5b_smoke import JAVA, check, results  # noqa: E402

REDIS_CLI = r"D:\Redis\Redis-8.0.1\redis-cli.exe"
STUDENT = ("2024001", "123456")
ADMIN = ("admin", "admin123")
PASSWORD = "Stage3Pass1"
TS = str(int(time.time()))[-8:]
TAG = f"stage3{TS}"


# ---------- 数据库 / Redis / HTTP 小工具 ----------
def _db_conf() -> dict:
    env = {}
    for line in (ROOT / "backend" / ".env").read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.strip().startswith("#"):
            k, v = line.split("=", 1)
            env[k.strip()] = v.strip().strip('"').strip("'")
    m = re.match(r"mysql\+pymysql://([^:]+):([^@]+)@([^:/]+):(\d+)/([^?]+)", env["DATABASE_URL"])
    user, pwd, host, port, db = m.groups()
    return {"host": host, "port": int(port), "user": user, "password": pwd, "database": db.split("?")[0]}


def sql_query(sql: str, params: tuple | None = None) -> list[dict]:
    conn = pymysql.connect(**_db_conf(), charset="utf8mb4", cursorclass=pymysql.cursors.DictCursor, autocommit=True)
    try:
        with conn.cursor() as cur:
            cur.execute(sql, params or ())
            return list(cur.fetchall())
    finally:
        conn.close()


def sql_exec(sql: str, params: tuple | None = None) -> int:
    conn = pymysql.connect(**_db_conf(), charset="utf8mb4", autocommit=True)
    try:
        with conn.cursor() as cur:
            n = cur.execute(sql, params or ())
        return n
    finally:
        conn.close()


def redis_cmd(*args: str) -> str:
    try:
        out = subprocess.run([REDIS_CLI, "-p", "6379", *args], capture_output=True, text=True, timeout=5)
        return out.stdout.strip()
    except Exception:
        return ""


def clear_rate():
    keys = redis_cmd("--scan", "--pattern", "ratelimit:login:*").splitlines()
    for k in keys:
        if k.strip():
            redis_cmd("DEL", k.strip())


def req(method: str, base: str, path: str, token: str | None = None, **kw):
    headers = kw.pop("headers", {})
    headers.setdefault("X-Requested-With", "XMLHttpRequest")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    with httpx.Client(trust_env=False, timeout=40) as c:
        return c.request(method, f"{base}{path}", headers=headers, **kw)


def jbody(resp) -> dict:
    try:
        return resp.json()
    except Exception:
        return {"_text": resp.text[:200]}


def login(username: str, password: str):
    clear_rate()
    r = req("POST", JAVA, "/api/auth/login", json={"username": username, "password": password})
    if r.status_code != 200:
        return None, None, r
    d = r.json()
    return d.get("access_token"), d.get("user"), r


def fresh_captcha() -> tuple[str, str]:
    cap = req("GET", JAVA, "/api/auth/captcha").json()
    code = redis_cmd("GET", f"auth:captcha:{cap['captcha_id']}")
    return cap["captcha_id"], code


def phone_of(prefix: str = "138") -> str:
    return prefix + f"{random.randint(0, 99999999):08d}"


def cleanup(usernames: list[str], phones: list[str], feed_keys: list[str], app_ids: list[int]):
    for uname in usernames:
        rows = sql_query("SELECT id FROM users WHERE username=%s", (uname,))
        for row in rows:
            uid = row["id"]
            for table in ("growth_goals", "student_profile_snapshots", "daily_presences"):
                sql_exec(f"DELETE FROM {table} WHERE student_id=%s", (uid,))
            sql_exec("DELETE FROM sms_logs WHERE user_id=%s", (uid,))
            sql_exec("DELETE FROM notifications WHERE user_id=%s OR sender_id=%s", (uid, uid))
            sql_exec("DELETE FROM password_reset_requests WHERE user_id=%s", (uid,))
            sql_exec("DELETE FROM users WHERE id=%s", (uid,))
    for phone in phones:
        sql_exec("DELETE FROM sms_logs WHERE receiver_phone=%s", (phone,))
    for fk in feed_keys:
        sql_exec("DELETE FROM external_feed_items WHERE feed_key=%s", (fk,))
    for aid in app_ids:
        sql_exec("DELETE FROM job_applications WHERE id=%s", (aid,))


def main() -> int:
    usernames: list[str] = []
    phones: list[str] = []
    feed_keys: list[str] = []
    app_ids: list[int] = []
    source_ids: list[int] = []
    created_school_ids: list[int] = []

    # 先清理上一次异常中断残留
    cleanup([], [], [f"stage3test_{TS}"], [])

    admin_tok, admin_user, r = login(*ADMIN)
    check("admin 登录成功", bool(admin_tok), f"status={r.status_code}")
    stud_tok, stud_user, r = login(*STUDENT)
    check("学生 2024001 登录成功", bool(stud_tok), f"status={r.status_code}")
    check("既有学生默认归属绵阳城市学院",
          bool(stud_user and stud_user.get("school_id") and stud_user.get("school_name")),
          f"school={stud_user.get('school_name') if stud_user else None}")

    # ==================== 1. 公开学校目录 / 注册选项 ====================
    r = req("GET", JAVA, "/api/schools")
    schools = jbody(r) if r.status_code == 200 else []
    by_code = {s.get("code"): s for s in schools} if isinstance(schools, list) else {}
    check("GET /api/schools 匿名可访问", r.status_code == 200 and len(schools) >= 5,
          f"status={r.status_code} count={len(schools) if isinstance(schools, list) else '?'}")
    mycc = by_code.get("mycc") or {}
    swust = by_code.get("swust") or {}
    check("内置学校 mycc（有院系数据）", mycc.get("is_builtin") is True and mycc.get("has_org") is True,
          str(mycc)[:120])
    check("示例学校 swust（无院系数据）", swust.get("has_org") is False, str(swust)[:120])
    check("公开目录仅含启用学校", all(s.get("status") == "active" for s in schools))

    r = req("GET", JAVA, "/api/auth/register/options")
    opts = jbody(r)
    check("注册选项含 schools / educations / roles",
          r.status_code == 200 and len(opts.get("schools") or []) >= 5
          and opts.get("educations") == ["研究生", "本科", "专科"]
          and {x.get("value") for x in (opts.get("roles") or [])} == {"student", "external", "enterprise"},
          f"edu={opts.get('educations')} roles={[x.get('value') for x in (opts.get('roles') or [])]}")

    # ==================== 2. 管理员学校管理 ====================
    r = req("GET", JAVA, "/api/admin/schools")
    check("管理端学校列表匿名 401", r.status_code == 401, f"status={r.status_code}")
    r = req("GET", JAVA, "/api/admin/schools", token=stud_tok)
    check("管理端学校列表学生 403", r.status_code == 403, f"status={r.status_code}")
    r = req("GET", JAVA, "/api/admin/schools", token=admin_tok)
    admin_schools = jbody(r) if r.status_code == 200 else []
    mycc_admin = next((s for s in admin_schools if s.get("code") == "mycc"), {}) if isinstance(admin_schools, list) else {}
    check("管理员可查看学校列表（含用户数）",
          r.status_code == 200 and len(admin_schools) >= 5 and (mycc_admin.get("student_count") or 0) > 0,
          f"mycc_count={mycc_admin.get('student_count')}")

    new_code = f"st3{TS}"
    new_name = f"阶段三测试大学{TS}"
    r = req("POST", JAVA, "/api/admin/schools", token=admin_tok,
            json={"name": new_name, "code": new_code, "province": "四川", "city": "成都", "sort_order": 88})
    created = jbody(r)
    check("新增学校成功", r.status_code == 200 and created.get("id") and created.get("is_builtin") is False
          and created.get("status") == "active", f"{r.status_code} {str(created)[:120]}")
    if created.get("id"):
        created_school_ids.append(created["id"])
    r = req("POST", JAVA, "/api/admin/schools", token=admin_tok,
            json={"name": new_name + "2", "code": new_code})
    check("学校代码重复 409", r.status_code == 409, f"{r.status_code} {r.text[:80]}")
    r = req("POST", JAVA, "/api/admin/schools", token=admin_tok,
            json={"name": new_name, "code": new_code + "b"})
    check("学校名称重复 409", r.status_code == 409, f"{r.status_code} {r.text[:80]}")

    r = req("PUT", JAVA, f"/api/admin/schools/{created.get('id')}", token=admin_tok,
            json={"city": "绵阳", "status": "disabled"})
    updated = jbody(r)
    check("停用并更新学校", r.status_code == 200 and updated.get("status") == "disabled" and updated.get("city") == "绵阳",
          f"{r.status_code} {str(updated)[:100]}")
    r = req("GET", JAVA, "/api/schools")
    check("停用学校不再出现在公开目录",
          all(s.get("id") != created.get("id") for s in (jbody(r) or [])), f"status={r.status_code}")

    r = req("DELETE", JAVA, f"/api/admin/schools/{mycc_admin.get('id')}", token=admin_tok)
    check("内置学校不可删除 403", r.status_code == 403, f"{r.status_code} {r.text[:80]}")
    r = req("PUT", JAVA, f"/api/admin/schools/{mycc_admin.get('id')}", token=admin_tok, json={"status": "disabled"})
    check("内置学校不可停用 400", r.status_code == 400, f"{r.status_code} {r.text[:80]}")
    r = req("DELETE", JAVA, f"/api/admin/schools/{created.get('id')}", token=admin_tok)
    check("删除新建学校成功", r.status_code == 200 and jbody(r).get("ok") is True, f"{r.status_code} {r.text[:80]}")
    if r.status_code == 200 and created.get("id") in created_school_ids:
        created_school_ids.remove(created["id"])

    # ==================== 3. 学生注册（多学校 + 学历枚举） ====================
    stu_no = "9" + TS + "1"
    stu_phone = phone_of("138")
    usernames.append(stu_no)
    phones.append(stu_phone)
    cid, code = fresh_captcha()
    r = req("POST", JAVA, "/api/auth/register", json={
        "role": "student", "student_no": stu_no, "password": PASSWORD, "name": "阶段三学生",
        "school_id": swust.get("id"), "college_id": 0, "major_id": 0, "class_group_id": 0,
        "grade": "", "education": "专科", "phone": stu_phone, "qq": "",
        "captcha_id": cid, "captcha_code": code,
    })
    body = jbody(r)
    reg_user = body.get("user") or {}
    check("外校学生注册（无院系要求）成功",
          r.status_code == 200 and reg_user.get("username") == stu_no
          and reg_user.get("school_id") == swust.get("id")
          and reg_user.get("school_name") == "西南科技大学"
          and reg_user.get("identity") == "student" and reg_user.get("education") == "专科",
          f"{r.status_code} {str(reg_user)[:160]}")
    swust_stu_tok = body.get("access_token")

    # 学历枚举校验
    cid, code = fresh_captcha()
    bad_phone = phone_of("135")
    phones.append(bad_phone)
    r = req("POST", JAVA, "/api/auth/register", json={
        "role": "student", "student_no": "9" + TS + "2", "password": PASSWORD, "name": "学历非法",
        "school_id": swust.get("id"), "education": "博士", "phone": bad_phone,
        "captcha_id": cid, "captcha_code": code,
    })
    check("学历非枚举值被拦截 400", r.status_code == 400 and "学历" in jbody(r).get("detail", ""),
          f"{r.status_code} {r.text[:100]}")
    # 非法学校
    cid, code = fresh_captcha()
    r = req("POST", JAVA, "/api/auth/register", json={
        "role": "student", "student_no": "9" + TS + "3", "password": PASSWORD, "name": "学校非法",
        "school_id": 999999, "education": "本科", "phone": bad_phone,
        "captcha_id": cid, "captcha_code": code,
    })
    check("不存在的学校被拦截 400", r.status_code == 400 and "学校" in jbody(r).get("detail", ""),
          f"{r.status_code} {r.text[:100]}")
    # 本校必须选学院
    cid, code = fresh_captcha()
    r = req("POST", JAVA, "/api/auth/register", json={
        "role": "student", "student_no": "9" + TS + "4", "password": PASSWORD, "name": "缺学院",
        "school_id": mycc.get("id"), "education": "本科", "phone": bad_phone,
        "captcha_id": cid, "captcha_code": code,
    })
    check("本校学生未选学院被拦截 400", r.status_code == 400 and "学院" in jbody(r).get("detail", ""),
          f"{r.status_code} {r.text[:100]}")

    if swust_stu_tok:
        r = req("GET", JAVA, "/api/auth/me", token=swust_stu_tok)
        me = jbody(r)
        check("外校学生 /auth/me 回显学校与身份",
              r.status_code == 200 and me.get("school_name") == "西南科技大学" and me.get("identity") == "student",
              f"{r.status_code} school={me.get('school_name')} identity={me.get('identity')}")
        tok2, u2, _ = login(stu_no, PASSWORD)
        check("外校学生可用学号登录", bool(tok2) and u2.get("school_id") == swust.get("id"))

    # ==================== 4. 校外人员注册（手机号账号） ====================
    ext_phone = phone_of("137")
    phones.append(ext_phone)
    usernames.append(ext_phone)
    cid, code = fresh_captcha()
    r = req("POST", JAVA, "/api/auth/register", json={
        "role": "external", "password": PASSWORD, "name": "校外访客",
        "education": "研究生", "phone": ext_phone, "qq": "",
        "captcha_id": cid, "captcha_code": code,
    })
    body = jbody(r)
    ext_user = body.get("user") or {}
    check("校外人员注册成功（手机号为账号）",
          r.status_code == 200 and ext_user.get("username") == ext_phone and ext_user.get("role") == "student"
          and ext_user.get("school_id") is None and ext_user.get("identity") == "external"
          and ext_user.get("education") == "研究生",
          f"{r.status_code} {str(ext_user)[:160]}")
    ext_tok, ext_login_user, _ = login(ext_phone, PASSWORD)
    check("校外人员可用手机号登录", bool(ext_tok) and ext_login_user.get("identity") == "external")
    cid, code = fresh_captcha()
    r = req("POST", JAVA, "/api/auth/register", json={
        "role": "external", "password": PASSWORD, "name": "重复访客",
        "education": "本科", "phone": ext_phone,
        "captcha_id": cid, "captcha_code": code,
    })
    check("校外人员同一手机号重复注册被拦截", r.status_code in (400, 409), f"{r.status_code} {r.text[:90]}")

    # ==================== 5. 企业注册与企业工作台 ====================
    ent_phone = phone_of("136")
    phones.append(ent_phone)
    usernames.append(ent_phone)
    company = f"阶段三测试企业{TS}"
    cid, code = fresh_captcha()
    r = req("POST", JAVA, "/api/auth/register", json={
        "role": "enterprise", "password": PASSWORD, "name": "企业联系人",
        "company_name": company, "phone": ent_phone, "qq": "",
        "captcha_id": cid, "captcha_code": code,
    })
    body = jbody(r)
    ent_user = body.get("user") or {}
    check("企业注册成功",
          r.status_code == 200 and ent_user.get("role") == "enterprise" and ent_user.get("identity") == "enterprise"
          and ent_user.get("company_name") == company and ent_user.get("school_id") is None,
          f"{r.status_code} {str(ent_user)[:160]}")
    ent_tok, ent_login_user, _ = login(ent_phone, PASSWORD)
    check("企业账号可登录并回显企业信息",
          bool(ent_tok) and ent_login_user.get("role") == "enterprise"
          and ent_login_user.get("company_name") == company)

    # 详情：企业资料校验
    cid, code = fresh_captcha()
    r = req("POST", JAVA, "/api/auth/register", json={
        "role": "enterprise", "password": PASSWORD, "name": "缺企业名",
        "company_name": "", "phone": phone_of("134"),
        "captcha_id": cid, "captcha_code": code,
    })
    check("企业注册缺企业名称被拦截 400", r.status_code == 400 and "企业名称" in jbody(r).get("detail", ""),
          f"{r.status_code} {r.text[:100]}")

    r = req("GET", JAVA, "/api/enterprise/overview")
    check("企业工作台匿名 401", r.status_code == 401, f"status={r.status_code}")
    if stud_tok:
        r = req("GET", JAVA, "/api/enterprise/overview", token=stud_tok)
        check("学生访问企业工作台 403", r.status_code == 403, f"status={r.status_code}")
    if ext_tok:
        r = req("GET", JAVA, "/api/enterprise/overview", token=ext_tok)
        check("校外人员访问企业工作台 403", r.status_code == 403, f"status={r.status_code}")

    if ent_tok:
        r = req("GET", JAVA, "/api/enterprise/overview", token=ent_tok)
        ov = jbody(r)
        prof = ov.get("profile") or {}
        stats = ov.get("stats") or {}
        check("企业工作台概览可访问",
              r.status_code == 200 and prof.get("company_name") == company
              and "total" in stats and "by_platform" in ov and ov.get("dispatch_enabled") is False,
              f"{r.status_code} total={stats.get('total')}")

        company2 = company + "改"
        r = req("PUT", JAVA, "/api/enterprise/profile", token=ent_tok,
                json={"company_name": company2, "name": "新联系人"})
        prof2 = jbody(r)
        check("企业可更新资料", r.status_code == 200 and prof2.get("company_name") == company2
              and prof2.get("name") == "新联系人", f"{r.status_code} {str(prof2)[:120]}")
        r = req("PUT", JAVA, "/api/enterprise/profile", token=ent_tok, json={"company_name": "a"})
        check("企业名称过短被拦截 422", r.status_code == 422, f"{r.status_code} {r.text[:80]}")
        company = company2

        # 插入一条该企业的学生投递，验证概览统计
        if stud_user:
            now = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
            sql_exec(
                "INSERT INTO job_applications (user_id, platform_name, job_key, job_title, company, city, status, source, "
                "applied_at, created_at, updated_at) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)",
                (stud_user["id"], "国聘网", f"stage3-{TS}", "阶段三测试岗位", company, "绵阳", "applied",
                 "manual", now, now, now),
            )
            rows = sql_query("SELECT id FROM job_applications WHERE job_key=%s", (f"stage3-{TS}",))
            app_ids.extend(row["id"] for row in rows)
        r = req("GET", JAVA, "/api/enterprise/overview", token=ent_tok)
        ov2 = jbody(r)
        apps = ov2.get("applications") or []
        check("企业概览聚合收到的投递",
              r.status_code == 200 and (ov2.get("stats") or {}).get("total", 0) >= 1
              and any(a.get("job_title") == "阶段三测试岗位" for a in apps),
              f"total={(ov2.get('stats') or {}).get('total')} apps={len(apps)}")

    # ==================== 6. 资讯按学校隔离 ====================
    feed_key = f"stage3test_{TS}"
    feed_keys.append(feed_key)
    cid_url = f"https://stage3-{TS}.example.com/feed"
    r = req("POST", JAVA, "/api/admin/feeds/sources", token=admin_tok, json={
        "name": f"阶段三测试源{TS}", "kind": "rss", "source_type": "news", "url": cid_url,
        "school_id": mycc.get("id"), "enabled": True, "per_page": 10,
    })
    src = jbody(r)
    if src.get("id"):
        source_ids.append(src["id"])
    created_feed_key = src.get("feed_key") or feed_key
    feed_keys.append(created_feed_key)
    check("资讯源可绑定学校（返回 school_id/school_name）",
          r.status_code == 200 and src.get("school_id") == mycc.get("id") and src.get("school_name") == "绵阳城市学院",
          f"{r.status_code} {str(src)[:140]}")

    # 绑定到 swust（外校），验证只有 swust 学生可见
    if src.get("id"):
        r = req("PATCH", JAVA, f"/api/admin/feeds/sources/{src['id']}", token=admin_tok,
                json={"school_id": swust.get("id")})
        src2 = jbody(r)
        check("资讯源可切换归属学校", r.status_code == 200 and src2.get("school_id") == swust.get("id")
              and src2.get("school_name") == "西南科技大学", f"{r.status_code} {str(src2)[:120]}")

    sql_exec("DELETE FROM external_feed_items WHERE feed_key=%s", (created_feed_key,))
    now = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    sql_exec(
        "INSERT INTO external_feed_items (source_type, feed_key, title, summary, link, author, source_name, "
        "is_highlight, meta, published_at, created_at, updated_at, review_status) "
        "VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)",
        ("news", created_feed_key, f"阶段三学校隔离测试{TS}", "隔离测试摘要", cid_url, None, "阶段三测试源",
         0, "{}", now, now, now, "approved"),
    )

    def feed_titles(tok: str | None, limit: int = 50) -> list[str]:
        r = req("GET", JAVA, f"/api/feeds?source_type=news&limit={limit}", token=tok)
        if r.status_code != 200:
            return []
        items = jbody(r)
        return [x.get("title", "") for x in items] if isinstance(items, list) else []

    title = f"阶段三学校隔离测试{TS}"
    swust_titles = feed_titles(swust_stu_tok)
    mycc_titles = feed_titles(stud_tok)
    ext_titles = feed_titles(ext_tok)
    ent_titles = feed_titles(ent_tok)
    admin_titles = feed_titles(admin_tok)
    check("绑定 swust 的源：swust 学生可见", title in swust_titles, f"count={len(swust_titles)}")
    check("绑定 swust 的源：mycc 学生不可见", title not in mycc_titles, f"count={len(mycc_titles)}")
    check("绑定 swust 的源：校外人员不可见", title not in ext_titles, f"count={len(ext_titles)}")
    check("绑定 swust 的源：企业账号不可见", title not in ent_titles, f"count={len(ent_titles)}")
    check("绑定 swust 的源：管理员可见", title in admin_titles, f"count={len(admin_titles)}")

    # 改为通用源：所有角色可见
    if src.get("id"):
        r = req("PATCH", JAVA, f"/api/admin/feeds/sources/{src['id']}", token=admin_tok, json={"school_id": None})
        check("资讯源可重置为通用源", r.status_code == 200 and jbody(r).get("school_id") is None,
              f"{r.status_code} {str(jbody(r))[:100]}")
    check("通用源：mycc 学生可见", title in feed_titles(stud_tok))
    check("通用源：校外人员可见", title in feed_titles(ext_tok))
    check("通用源：企业账号可见", title in feed_titles(ent_tok))
    check("通用源：swust 学生可见", title in feed_titles(swust_stu_tok))

    # 非法学校绑定
    r = req("POST", JAVA, "/api/admin/feeds/sources", token=admin_tok, json={
        "name": "非法学校源", "kind": "rss", "source_type": "news",
        "url": f"https://stage3-bad-{TS}.example.com/feed", "school_id": 999999,
    })
    check("资讯源绑定不存在的学校被拦截 400", r.status_code == 400, f"{r.status_code} {r.text[:80]}")

    # 清理资讯源
    if src.get("id"):
        r = req("DELETE", JAVA, f"/api/admin/feeds/sources/{src['id']}", token=admin_tok)
        check("清理测试资讯源", r.status_code == 200, f"{r.status_code}")

    # ==================== 清理 ====================
    cleanup(usernames, phones, feed_keys, app_ids)
    for sid in created_school_ids:
        sql_exec("DELETE FROM schools WHERE id=%s", (sid,))
    remain = sql_query("SELECT COUNT(*) AS c FROM users WHERE username IN (%s)" % ",".join(["%s"] * len(usernames)),
                       tuple(usernames)) if usernames else [{"c": 0}]
    check("测试用户已清理", remain[0]["c"] == 0, f"remain={remain[0]['c']}")

    passed = sum(1 for _, ok, _ in results if ok)
    total = len(results)
    print(f"\n== STAGE3 RESULT: {passed}/{total} passed ==")
    return 0 if passed == total else 1


if __name__ == "__main__":
    raise SystemExit(main())
