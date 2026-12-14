"""P4-B 验收：成长档案 / 作品集 / 技能标签 / 成长规划总览（growth 12 接口）对拍与冒烟。

用法：<python> tools/acceptance/java_p4b_smoke.py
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


DYN_KEYS = {"created_at", "updated_at"}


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
    admin, admin_info = login(JAVA, "admin", "admin123")
    student, stu = login(JAVA, "2024001", "123456")
    check("logins", bool(admin and student))
    if not admin or not student:
        return 1
    sid = stu["id"]

    # ==================== 1. 对拍 ====================
    pairs = [
        ("GET", "/api/growth/profile", student),
        ("GET", "/api/growth/records", student),
        ("GET", f"/api/growth/records?student_id={sid}", admin),
        ("GET", "/api/growth/projects", student),
        ("GET", f"/api/growth/users/{sid}/projects", student),
        ("GET", "/api/growth/plan-overview", student),
    ]
    for method, path, token in pairs:
        jr = req(method, JAVA, path, token)
        pr = req(method, PY, path, token)
        if jr.status_code != pr.status_code:
            check(f"parity {path}", False, f"java={jr.status_code} py={pr.status_code} body={jr.text[:140]}")
            continue
        jb, pb = jr.json(), pr.json()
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

    # 非学生 plan-overview / 学生查他人记录 权限
    r = req("GET", JAVA, "/api/growth/plan-overview", admin)
    check("admin plan-overview 403", r.status_code == 403 and r.json().get("detail") == "仅学生可查看成长规划总览", f"{r.status_code}")
    r = req("GET", JAVA, f"/api/growth/records?student_id={admin_info['id']}", student)
    check("student other records 403", r.status_code == 403 and r.json().get("detail") == "无权访问其他学生的数据", f"{r.status_code}")
    r = req("GET", JAVA, "/api/growth/users/999999999/projects", student)
    check("user projects 404", r.status_code == 404 and r.json().get("detail") == "用户不存在", f"{r.status_code}")

    suffix = uuid.uuid4().hex[:6]
    tmp_uid = None
    record_ids: list[int] = []
    project_ids: list[int] = []
    try:
        # ==================== 2. 注册临时用户 ====================
        clear_rate()
        opts = req("GET", JAVA, "/api/auth/register/options").json()
        college = opts["colleges"][0]
        major = next(m for m in opts["majors"] if m["college_id"] == college["id"])
        cap = req("GET", JAVA, "/api/auth/captcha").json()
        code = redis_get(f"auth:captcha:{cap['captcha_id']}")
        username = "7" + str(int(time.time()))[-9:]
        phone = "137" + str(int(time.time()))[-8:]
        r = req("POST", JAVA, "/api/auth/register", json={
            "role": "student", "student_no": username, "password": "SmokePass1", "name": "成长冒烟",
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

        # ==================== 3. 技能标签 ====================
        r = req("PUT", JAVA, "/api/growth/skills", tok, json={"skills": ["Python", "Vue"], "interests": ["编程", "跑步"]})
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and isinstance(jb, dict) and len(jb.get("skills", [])) == 2 \
            and jb["skills"][0] == {"name": "Python", "context": ""} and jb.get("interests") == ["编程", "跑步"]
        check("skills update", ok, f"{r.status_code} {r.text[:160]}")
        r = req("GET", JAVA, "/api/growth/profile", tok)
        jb = r.json() if r.status_code == 200 else {}
        skills = jb.get("skills", [])
        names_in_items = [x.get("name") for x in jb.get("skill_items", [])]
        ok = r.status_code == 200 and "Python" in skills and "Vue" in skills and jb.get("total_skills") == len(skills) \
            and isinstance(jb.get("skill_items"), list) and isinstance(jb.get("radar"), list) and len(jb.get("radar", [])) == 5
        check("profile derives stored skills", ok, f"{r.status_code} skills={skills[:6]}")

        # ==================== 4. 成长记录 CRUD ====================
        r = req("POST", JAVA, "/api/growth/records", tok, json={
            "type": "honor", "title": "冒烟荣誉", "description": "python 编程 竞赛 项目",
            "date": "2026-01-02", "honor_level": "校级", "attachment_url": "/x.pdf",
        })
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and jb.get("type") == "honor" and jb.get("student_id") == tmp_uid \
            and jb.get("date") == "2026-01-02" and jb.get("honor_level") == "校级"
        check("record create (student self)", ok, f"{r.status_code} {r.text[:180]}")
        rid = jb.get("id")
        if rid:
            record_ids.append(rid)
            r = req("PUT", JAVA, f"/api/growth/records/{rid}", tok, json={
                "type": "competition", "title": "冒烟竞赛", "organizer": "全国赛", "competition_level": "国家级",
            })
            jb = r.json() if r.status_code == 200 else {}
            ok = r.status_code == 200 and jb.get("type") == "competition" and jb.get("organizer") == "全国赛" \
                and jb.get("honor_level") is None and jb.get("title") == "冒烟竞赛"
            check("record update clears old type fields", ok, f"{r.status_code} {r.text[:200]}")
            r = req("GET", JAVA, "/api/growth/records", tok)
            check("record list contains", r.status_code == 200 and any(x["id"] == rid for x in r.json()), f"{r.status_code}")
            r = req("GET", JAVA, f"/api/growth/records?student_id={tmp_uid}", admin)
            check("admin record list by student", r.status_code == 200 and any(x["id"] == rid for x in r.json()), f"{r.status_code}")
            r = req("PUT", JAVA, f"/api/growth/records/{rid}", student, json={"title": "hack"})
            check("other student cannot edit record 403", r.status_code == 403 and r.json().get("detail") == "无权编辑其他学生的记录", f"{r.status_code}")
            r = req("DELETE", JAVA, f"/api/growth/records/{rid}", student)
            check("other student cannot delete record 403", r.status_code == 403 and r.json().get("detail") == "无权删除其他学生的记录", f"{r.status_code}")
            r = req("DELETE", JAVA, f"/api/growth/records/{rid}", tok)
            check("record delete", r.status_code == 200 and r.json().get("message") == "deleted", f"{r.status_code}")
            record_ids.remove(rid)
        r = req("POST", JAVA, "/api/growth/records", admin, json={"type": "paper", "title": "缺学生", "date": "2026-01-01"})
        check("admin record requires student_id 400", r.status_code == 400 and r.json().get("detail") == "管理员必须提供 student_id", f"{r.status_code}")
        r = req("POST", JAVA, "/api/growth/records", admin, json={
            "student_id": tmp_uid, "type": "paper", "title": "管理员建记录", "paper_type": "期刊论文",
            "paper_name": "冒烟论文", "date": "2026-02-03",
        })
        ok = r.status_code == 200 and r.json().get("student_id") == tmp_uid and r.json().get("type") == "paper"
        check("admin record create for student", ok, f"{r.status_code} {r.text[:160]}")
        if ok:
            new_rid = r.json().get("id")
            record_ids.append(new_rid)
            r = req("DELETE", JAVA, f"/api/growth/records/{new_rid}", admin)
            check("admin record delete", r.status_code == 200, f"{r.status_code}")
            if new_rid in record_ids:
                record_ids.remove(new_rid)
        r = req("POST", JAVA, "/api/growth/records", tok, json={"type": "honor", "title": "坏日期", "date": "2026/01/02"})
        check("record invalid date 422", r.status_code == 422, f"{r.status_code} {r.text[:100]}")

        # ==================== 5. 作品集项目 ====================
        r = req("POST", JAVA, "/api/growth/projects", tok, json={
            "project_name": f"冒烟项目{suffix}", "start_date": "2026-01-01", "end_date": "",
            "is_team": True, "team_members": "张三,李四", "tech_stack": "Java Vue", "my_role": "后端",
            "description": "冒烟项目描述", "images": ["https://img/a.png", "https://img/b.png"], "cover_url": "ignored",
        })
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and jb.get("project_name") == f"冒烟项目{suffix}" and jb.get("images") == ["https://img/a.png", "https://img/b.png"] \
            and jb.get("cover_url") == "https://img/a.png" and jb.get("end_date") is None and jb.get("is_team") is True
        check("project create (images/cover derived)", ok, f"{r.status_code} {r.text[:200]}")
        pid = jb.get("id")
        if pid:
            project_ids.append(pid)
            many = [f"https://img/{i}.png" for i in range(8)]
            r = req("PUT", JAVA, f"/api/growth/projects/{pid}", tok, json={
                "project_name": f"冒烟项目改{suffix}", "start_date": "2026-01-01", "end_date": "2026-06-01",
                "is_team": False, "images": many, "tech_stack": "Java", "my_role": "全栈",
            })
            jb = r.json() if r.status_code == 200 else {}
            ok = r.status_code == 200 and len(jb.get("images", [])) == 6 and jb.get("cover_url") == "https://img/0.png" \
                and jb.get("end_date") == "2026-06-01" and jb.get("is_team") is False
            check("project update caps images to 6", ok, f"{r.status_code} {r.text[:200]}")
            r = req("GET", JAVA, "/api/growth/projects", tok)
            check("project list own", r.status_code == 200 and any(x["id"] == pid for x in r.json()), f"{r.status_code}")
            r = req("GET", JAVA, f"/api/growth/users/{tmp_uid}/projects", student)
            check("other user projects readable", r.status_code == 200 and any(x["id"] == pid and x["project_name"] == f"冒烟项目改{suffix}" for x in r.json()), f"{r.status_code}")
            r = req("PUT", JAVA, f"/api/growth/projects/{pid}", student, json={"project_name": "hack", "start_date": "2026-01-01"})
            check("other user cannot update project 404", r.status_code == 404 and r.json().get("detail") == "项目不存在", f"{r.status_code}")
            r = req("DELETE", JAVA, f"/api/growth/projects/{pid}", tok)
            check("project delete", r.status_code == 200 and r.json().get("message") == "deleted", f"{r.status_code}")
            project_ids.remove(pid)

        # ==================== 6. 成长规划总览 ====================
        r = req("GET", JAVA, "/api/growth/plan-overview", tok)
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and jb.get("basic", {}).get("username") == username \
            and jb.get("tasks", {}).get("total") == 0 and jb.get("checkins", {}).get("days") == 0 \
            and isinstance(jb.get("radar"), list) and len(jb.get("radar", [])) == 5 \
            and jb.get("profile") is not None and "snapshot_date" in jb.get("profile", {}) \
            and isinstance(jb.get("goals"), list) and isinstance(jb.get("recent_records"), list)
        check("plan-overview for temp student", ok, f"{r.status_code} {str(jb)[:200]}")
    finally:
        for rid in record_ids:
            req("DELETE", JAVA, f"/api/growth/records/{rid}", admin)
        for pid in project_ids:
            req("DELETE", JAVA, f"/api/growth/projects/{pid}", admin if False else admin)
        if tmp_uid:
            mysql_exec(
                f"DELETE FROM growth_records WHERE student_id={tmp_uid};"
                f"DELETE FROM student_projects WHERE student_id={tmp_uid};"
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
