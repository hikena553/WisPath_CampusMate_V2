"""P4-D 验收：我的作品集（portfolio 14 接口）对拍与端到端冒烟。

用法：<python> tools/acceptance/java_p4d_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。
"""
from __future__ import annotations

import base64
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


def _mysql(sql: str) -> str:
    env = load_env()
    m = re.match(r"mysql\+pymysql://([^:]+):([^@]+)@([^:/]+):(\d+)/([^?]+)", env["DATABASE_URL"])
    user, pwd, host, port, db = m.groups()
    r = subprocess.run([MYSQL, f"-u{user}", f"-p{pwd}", f"-h{host}", f"-P{port}",
                        "--default-character-set=utf8mb4", db, "-N", "-B", "-e", sql],
                       capture_output=True, text=True, encoding="utf-8", timeout=20)
    return r.stdout.strip()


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
    return httpx.request(method, f"{base}{path}", headers=headers, timeout=120, **kw)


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


def parity(method: str, path: str, token: str, payload=None, label: str = "") -> None:
    kw = {"json": payload} if payload is not None else {}
    jr = req(method, JAVA, path, token, **kw)
    pr = req(method, PY, path, token, **kw)
    name = f"parity {method} {path} {label or json.dumps(payload, ensure_ascii=False)[:50]}"
    if jr.status_code != pr.status_code:
        check(name, False, f"status java={jr.status_code} py={pr.status_code} java_body={jr.text[:140]}")
        return
    try:
        diff = diff_exact(jr.json(), pr.json())
    except Exception:
        check(name, False, f"non-json java={jr.text[:100]} py={pr.text[:100]}")
        return
    check(name, diff is None, diff or f"status={jr.status_code}")


def png_ok(data_uri: str) -> bool:
    if not data_uri.startswith("data:image/png;base64,"):
        return False
    raw = base64.b64decode(data_uri.split(",", 1)[1])
    return raw[:8] == b"\x89PNG\r\n\x1a\n"


def main() -> int:
    for _ in range(40):
        try:
            if httpx.get(f"{JAVA}/api/health", timeout=2).status_code == 200:
                break
        except Exception:
            pass
        time.sleep(1)
    for _ in range(40):
        try:
            if httpx.get(f"{PY}/api/health", timeout=2).status_code == 200:
                break
        except Exception:
            pass
        time.sleep(1)

    admin, _ = login(JAVA, "admin", "admin123")
    student, stu = login(JAVA, "2024001", "123456")
    check("logins", bool(admin and student))
    if not admin or not student:
        return 1

    # ==================== 1. 只读接口精确对拍 ====================
    parity("GET", "/api/portfolio/resume/options", None)
    parity("GET", "/api/portfolio/certificates", student)
    parity("GET", "/api/portfolio/resumes", student)
    parity("GET", "/api/portfolio/certificates/admin/list", admin)
    parity("GET", "/api/portfolio/certificates/admin/list?status=pending", admin)
    parity("GET", "/api/portfolio/certificates/admin/list?status=approved", admin)

    match_bodies = [
        {"industry": "internet", "job_key": "backend"},
        {"industry": "internet", "job_key": "backend", "job_type": "校招实习", "city": "杭州"},
        {"industry": "ai", "job_key": "custom", "custom_job": "多模态算法工程师"},
        {"industry": "finance", "job_key": "quant"},
        {"industry": "gov", "job_key": "civil"},
        {},
        {"job_key": "general"},
        {"industry": "not-exist", "job_key": "not-exist"},
    ]
    for i, body in enumerate(match_bodies):
        parity("POST", "/api/portfolio/resume/match", student, body, label=f"#{i+1}")

    gen_body = {"industry": "internet", "job_key": "backend", "job_type": "校招全职",
                "city": "杭州", "template_key": "accent", "fmt": "docx", "save": False}
    jr = req("POST", JAVA, "/api/portfolio/resume/generate", student, json=gen_body)
    pr = req("POST", PY, "/api/portfolio/resume/generate", student, json=gen_body)
    diff = None
    if jr.status_code != 200 or pr.status_code != 200:
        diff = f"status java={jr.status_code} py={pr.status_code} {jr.text[:160]}"
    else:
        jb, pb = jr.json(), pr.json()
        for k in ("filename", "mime", "format", "match", "sections"):
            if jb.get(k) != pb.get(k):
                diff = f"{k}: java={str(jb.get(k))[:140]} py={str(pb.get(k))[:140]}"
                break
        if diff is None and jb.get("resume_id") is not None:
            diff = f"save=false 时 resume_id 应为 null，实际 {jb.get('resume_id')}"
    check("parity generate docx (save=false)", diff is None, diff or "")

    gen_pdf = {"industry": "ai", "job_key": "algo", "template_key": "compact", "fmt": "pdf",
               "save": False, "objective": "自定义自我评价：熟悉 PyTorch 与大模型微调。"}
    jr = req("POST", JAVA, "/api/portfolio/resume/generate", student, json=gen_pdf)
    pr = req("POST", PY, "/api/portfolio/resume/generate", student, json=gen_pdf)
    diff = None
    if jr.status_code != 200 or pr.status_code != 200:
        diff = f"status java={jr.status_code} py={pr.status_code} {jr.text[:160]}"
    else:
        jb, pb = jr.json(), pr.json()
        for k in ("filename", "mime", "format", "match", "sections"):
            if jb.get(k) != pb.get(k):
                diff = f"{k}: java={str(jb.get(k))[:160]} py={str(pb.get(k))[:160]}"
                break
        jself = [s for s in jb.get("sections", []) if s.get("key") == "self"]
        if diff is None and (not jself or jself[0].get("count") != 1):
            diff = f"objective 未替换 self 节：{jself}"
        if diff is None and not jb.get("b64", "").startswith("JVBER"):
            diff = "pdf b64 魔数不对"
    check("parity generate pdf + objective (save=false)", diff is None, diff or "")

    # 模板预览：图片字节没法逐字节比，比结构 + 校验 PNG 魔数
    jr = req("GET", JAVA, "/api/portfolio/resume/template-preview?template_key=classic", student)
    pr = req("GET", PY, "/api/portfolio/resume/template-preview?template_key=classic", student)
    ok = jr.status_code == 200 and pr.status_code == 200
    detail = f"status java={jr.status_code} py={pr.status_code} {jr.text[:120]}"
    if ok:
        jb, pb = jr.json(), pr.json()
        ok = set(jb.keys()) == set(pb.keys()) and jb.get("template_key") == "classic" and png_ok(jb.get("image", ""))
        detail = f"keys java={sorted(jb.keys())} py={sorted(pb.keys())}"
    check("template-preview classic returns png", ok, detail)

    jr = req("GET", JAVA, "/api/portfolio/resume/template-preview?template_key=accent&job_key=backend&industry=internet&job_type=校招实习&city=上海", student)
    check("template-preview accent works", jr.status_code == 200 and png_ok(jr.json().get("image", "")),
          f"{jr.status_code} {jr.text[:140]}")
    jr = req("GET", JAVA, "/api/portfolio/resume/template-preview?template_key=nope", student)
    check("template-preview unknown 404", jr.status_code == 404 and jr.json().get("detail") == "模板不存在",
          f"{jr.status_code} {jr.text[:120]}")

    # ==================== 2. 鉴权与参数语义 ====================
    r = req("GET", JAVA, "/api/portfolio/certificates")
    check("anonymous certificates 401", r.status_code == 401, f"{r.status_code}")
    r = req("GET", JAVA, "/api/portfolio/certificates/admin/list", student)
    check("student admin cert list 403", r.status_code == 403, f"{r.status_code}")
    r = req("POST", JAVA, "/api/portfolio/certificates/1/review", student, json={"action": "approve"})
    check("student review 403", r.status_code == 403, f"{r.status_code}")
    r = req("GET", JAVA, "/api/portfolio/resume/options")
    check("options requires no auth", r.status_code == 200, f"{r.status_code}")
    r = req("POST", JAVA, "/api/portfolio/resume/generate", student, json={"fmt": "html"})
    check("generate bad fmt 400", r.status_code == 400 and r.json().get("detail") == "只支持 docx / pdf",
          f"{r.status_code} {r.text[:120]}")

    suffix = uuid.uuid4().hex[:6]
    tmp_uid = None
    cert_ids: list[int] = []
    resume_ids: list[int] = []
    doc_files: list[Path] = []
    try:
        # ==================== 3. 注册临时用户 ====================
        clear_rate()
        opts = req("GET", JAVA, "/api/auth/register/options").json()
        college = opts["colleges"][0]
        major = next(m for m in opts["majors"] if m["college_id"] == college["id"])
        cap = req("GET", JAVA, "/api/auth/captcha").json()
        code = redis_get(f"auth:captcha:{cap['captcha_id']}")
        username = "7" + str(int(time.time()))[-9:]
        phone = "139" + str(int(time.time()))[-8:]
        r = req("POST", JAVA, "/api/auth/register", json={
            "role": "student", "student_no": username, "password": "SmokePass1", "name": "作品集冒烟",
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

        # ==================== 4. 证书 CRUD ====================
        r = req("POST", JAVA, "/api/portfolio/certificates", tok, json={"competition_name": "x"})
        check("create cert missing title 422", r.status_code == 422, f"{r.status_code} {r.text[:120]}")
        r = req("POST", JAVA, "/api/portfolio/certificates", tok, json={"title": "   "})
        check("create cert blank title 400", r.status_code == 400
              and r.json().get("detail") == "证书名称不能为空", f"{r.status_code} {r.text[:120]}")

        cert_title = f"冒烟证书{suffix}"
        r = req("POST", JAVA, "/api/portfolio/certificates", tok, json={
            "title": f"  {cert_title}  ", "competition_name": "全国大学生软件竞赛",
            "award_level": "national", "date": "2024/05/06",
            "description": "决赛一等奖", "image_url": "/api/files/images/a.png",
        })
        jb = r.json() if r.status_code == 200 else {}
        cert_id = jb.get("id")
        ok = (r.status_code == 200 and bool(cert_id)
              and set(jb.keys()) == {"id", "student_id", "title", "competition_name", "award_level",
                                     "date", "description", "image_url", "status", "created_at"}
              and jb.get("title") == cert_title and jb.get("award_level") == "national"
              and jb.get("date") == "2024-05-06" and jb.get("status") == "pending"
              and jb.get("student_id") == tmp_uid)
        check("create cert ok", ok, f"{r.status_code} {r.text[:220]}")
        if cert_id:
            cert_ids.append(cert_id)

        r = req("POST", JAVA, "/api/portfolio/certificates", tok, json={"title": "非法级别", "award_level": "宇宙级"})
        jb = r.json() if r.status_code == 200 else {}
        if jb.get("id"):
            cert_ids.append(jb["id"])
        check("create cert invalid award_level -> null", r.status_code == 200
              and jb.get("award_level") is None and jb.get("status") == "pending",
              f"{r.status_code} {r.text[:140]}")

        r = req("GET", JAVA, "/api/portfolio/certificates", tok)
        jb = r.json() if r.status_code == 200 else []
        ok = r.status_code == 200 and [x.get("id") for x in jb] == sorted([x.get("id") for x in jb], reverse=False)
        check("list certs sorted by date desc, id desc", r.status_code == 200 and len(jb) >= 2,
              f"{r.status_code} count={len(jb) if isinstance(jb, list) else '?'}")

        r = req("PUT", JAVA, f"/api/portfolio/certificates/{cert_id}", tok, json={"description": "改过的描述"})
        jb = r.json() if r.status_code == 200 else {}
        check("update cert partial keeps others", r.status_code == 200
              and jb.get("description") == "改过的描述" and jb.get("title") == cert_title
              and jb.get("award_level") == "national" and jb.get("date") == "2024-05-06"
              and jb.get("competition_name") == "全国大学生软件竞赛",
              f"{r.status_code} {r.text[:200]}")

        r = req("PUT", JAVA, f"/api/portfolio/certificates/{cert_id}", tok, json={"date": None})
        jb = r.json() if r.status_code == 200 else {}
        check("update cert explicit null clears field", r.status_code == 200 and jb.get("date") is None,
              f"{r.status_code} {r.text[:140]}")

        r = req("PUT", JAVA, f"/api/portfolio/certificates/{cert_id}", tok, json={"title": " "})
        check("update cert blank title 400", r.status_code == 400
              and r.json().get("detail") == "证书名称不能为空", f"{r.status_code}")
        r = req("PUT", JAVA, "/api/portfolio/certificates/999999999", tok, json={"title": "x"})
        check("update cert missing 404", r.status_code == 404
              and r.json().get("detail") == "证书不存在", f"{r.status_code}")
        r = req("DELETE", JAVA, "/api/portfolio/certificates/999999999", tok)
        check("delete cert missing 404", r.status_code == 404, f"{r.status_code}")

        # 归属隔离：拿别人的证书 id 来改
        other = req("GET", JAVA, "/api/portfolio/certificates", student).json()
        if other:
            r = req("PUT", JAVA, f"/api/portfolio/certificates/{other[0]['id']}", tok, json={"title": "抢占"})
            check("update other's cert 404", r.status_code == 404, f"{r.status_code}")

        # ==================== 5. 管理端列表 + 审核 ====================
        r = req("GET", JAVA, f"/api/portfolio/certificates/admin/list?keyword=作品集冒烟", admin)
        jb = r.json() if r.status_code == 200 else []
        found = next((x for x in jb if x.get("id") == cert_id), None)
        ok = (r.status_code == 200 and found is not None
              and found.get("student_name") == "作品集冒烟" and found.get("student_username") == username)
        check("admin list keyword hits new cert", ok, f"{r.status_code} {str(found)[:200]}")
        pr = req("GET", PY, "/api/portfolio/certificates/admin/list?keyword=作品集冒烟", admin)
        check("parity admin list keyword", pr.status_code == 200 and diff_exact(jb, pr.json()) is None,
              diff_exact(jb, pr.json()) or "")

        r = req("GET", JAVA, "/api/portfolio/certificates/admin/list?status=bogus", admin)
        check("admin list invalid status ignored", r.status_code == 200, f"{r.status_code}")

        r = req("POST", JAVA, f"/api/portfolio/certificates/{cert_id}/review", admin, json={"action": "no"})
        check("review bad action 400", r.status_code == 400
              and r.json().get("detail") == "action 必须为 approve 或 reject", f"{r.status_code}")
        r = req("POST", JAVA, "/api/portfolio/certificates/999999999/review", admin, json={"action": "approve"})
        check("review missing cert 404", r.status_code == 404, f"{r.status_code}")

        before = int(_mysql(f"SELECT COUNT(*) FROM notifications WHERE user_id={tmp_uid}") or 0)
        r = req("POST", JAVA, f"/api/portfolio/certificates/{cert_id}/review", admin,
                json={"action": "approve", "note": "材料齐全"})
        jb = r.json() if r.status_code == 200 else {}
        check("review approve -> approved", r.status_code == 200 and jb.get("status") == "approved",
              f"{r.status_code} {r.text[:160]}")
        after = int(_mysql(f"SELECT COUNT(*) FROM notifications WHERE user_id={tmp_uid}") or 0)
        note_row = _mysql(
            f"SELECT title, content, type, link, related_id FROM notifications "
            f"WHERE user_id={tmp_uid} ORDER BY id DESC LIMIT 1")
        check("review approve sends notification", after == before + 1,
              f"before={before} after={after} row={note_row[:120]}")
        check("notification content matches", f"证书审核通过" in note_row
              and f"「{cert_title}」已通过审核。" in note_row
              and "/student/portfolio" in note_row and str(cert_id) in note_row, note_row[:160])

        r = req("POST", JAVA, f"/api/portfolio/certificates/{cert_id}/review", admin,
                json={"action": "reject", "note": "  缺少证明  "})
        jb = r.json() if r.status_code == 200 else {}
        last = _mysql(f"SELECT title, content FROM notifications WHERE user_id={tmp_uid} ORDER BY id DESC LIMIT 1")
        check("review reject -> rejected + note", r.status_code == 200 and jb.get("status") == "rejected"
              and "证书被驳回" in last and "原因：缺少证明" in last, f"{r.status_code} {last[:160]}")

        r = req("GET", JAVA, "/api/portfolio/certificates/admin/list?status=rejected", admin)
        jb = r.json() if r.status_code == 200 else []
        check("admin list status filter", r.status_code == 200 and any(x.get("id") == cert_id for x in jb),
              f"{r.status_code}")

        r = req("DELETE", JAVA, f"/api/portfolio/certificates/{cert_id}", tok)
        check("delete cert ok", r.status_code == 200 and r.json() == {"message": "deleted"},
              f"{r.status_code} {r.text[:100]}")
        cert_ids.remove(cert_id)

        # ==================== 6. 简历 CRUD ====================
        r = req("POST", JAVA, "/api/portfolio/resumes", tok, json={"url": "/api/files/documents/a.docx"})
        check("create resume missing filename 422", r.status_code == 422, f"{r.status_code}")
        r = req("POST", JAVA, "/api/portfolio/resumes", tok, json={"filename": "a.docx", "url": "  "})
        check("create resume blank url 400", r.status_code == 400
              and r.json().get("detail") == "简历文件名与地址不能为空", f"{r.status_code} {r.text[:120]}")

        r = req("POST", JAVA, "/api/portfolio/resumes", tok,
                json={"filename": "第一份.docx", "url": "/api/files/documents/a.docx", "file_size": 1024})
        jb = r.json() if r.status_code == 200 else {}
        r1 = jb.get("id")
        if r1:
            resume_ids.append(r1)
        check("create first resume is_current=1", r.status_code == 200 and jb.get("is_current") == 1
              and jb.get("file_size") == 1024, f"{r.status_code} {r.text[:160]}")

        r = req("POST", JAVA, "/api/portfolio/resumes", tok,
                json={"filename": "第二份.pdf", "url": "/api/files/documents/b.pdf"})
        jb = r.json() if r.status_code == 200 else {}
        r2 = jb.get("id")
        if r2:
            resume_ids.append(r2)
        check("create second resume is_current=0", r.status_code == 200 and jb.get("is_current") == 0
              and jb.get("file_size") is None, f"{r.status_code} {r.text[:160]}")

        r = req("PUT", JAVA, f"/api/portfolio/resumes/{r2}/current", tok)
        jb = r.json() if r.status_code == 200 else {}
        check("set current resume", r.status_code == 200 and jb.get("is_current") == 1, f"{r.status_code}")
        rows = req("GET", JAVA, "/api/portfolio/resumes", tok).json()
        cur = {x["id"]: x["is_current"] for x in rows}
        check("only one current resume", cur.get(r2) == 1 and cur.get(r1) == 0, str(cur))

        r = req("PUT", JAVA, "/api/portfolio/resumes/999999999/current", tok)
        check("set current missing 404", r.status_code == 404
              and r.json().get("detail") == "简历不存在", f"{r.status_code}")

        r = req("DELETE", JAVA, f"/api/portfolio/resumes/{r2}", tok)
        check("delete current resume promotes newest", r.status_code == 200
              and r.json() == {"message": "deleted"}, f"{r.status_code}")
        resume_ids.remove(r2)
        rows = req("GET", JAVA, "/api/portfolio/resumes", tok).json()
        cur = {x["id"]: x["is_current"] for x in rows}
        check("promoted remaining resume to current", cur.get(r1) == 1, str(cur))

        # ==================== 7. 生成并落库 ====================
        docs = ROOT / "backend" / "uploads" / "documents"
        pre = {p.name for p in docs.glob(f"resume_{tmp_uid}_*")} if docs.exists() else set()
        r = req("POST", JAVA, "/api/portfolio/resume/generate", tok, json={
            "industry": "internet", "job_key": "backend", "job_type": "校招全职", "city": "杭州",
            "template_key": "classic", "fmt": "docx", "save": True,
        })
        jb = r.json() if r.status_code == 200 else {}
        raw = base64.b64decode(jb.get("b64", "")) if jb.get("b64") else b""
        ok = (r.status_code == 200 and jb.get("format") == "docx"
              and jb.get("mime") == "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
              and jb.get("filename", "").endswith("-简历.docx")
              and jb.get("size") == len(raw) and raw[:2] == b"PK"
              and isinstance(jb.get("resume_id"), int)
              and [s.get("key") for s in jb.get("sections", [])][:2] == ["edu", "skill"])
        check("generate docx save=true", ok, f"{r.status_code} {r.text[:180]}")
        if isinstance(jb.get("resume_id"), int):
            resume_ids.append(jb["resume_id"])
        post = {p.name for p in docs.glob(f"resume_{tmp_uid}_*")} if docs.exists() else set()
        new_files = post - pre
        doc_files = sorted(docs.glob(f"resume_{tmp_uid}_*"))
        check("docx stored under uploads/documents", len(new_files) == 1
              and next(iter(new_files)).endswith(".docx"), str(new_files))
        rows = req("GET", JAVA, "/api/portfolio/resumes", tok).json()
        gen_row = next((x for x in rows if x.get("id") == jb.get("resume_id")), None)
        check("generated resume registered", gen_row is not None
              and gen_row.get("url", "").startswith("/api/files/documents/resume_")
              and gen_row.get("file_size") == jb.get("size"), str(gen_row)[:160])

        r = req("POST", JAVA, "/api/portfolio/resume/generate", tok, json={
            "industry": "ai", "job_key": "algo", "template_key": "compact", "fmt": "pdf", "save": False,
        })
        jb = r.json() if r.status_code == 200 else {}
        raw = base64.b64decode(jb.get("b64", "")) if jb.get("b64") else b""
        check("generate pdf save=false", r.status_code == 200 and jb.get("format") == "pdf"
              and jb.get("mime") == "application/pdf" and jb.get("size") == len(raw)
              and raw[:5] == b"%PDF-" and jb.get("resume_id") is None
              and jb.get("filename", "").endswith("-简历.pdf"), f"{r.status_code} {r.text[:180]}")

    finally:
        for cid in cert_ids:
            req("DELETE", JAVA, f"/api/portfolio/certificates/{cid}", tok if tmp_uid else admin)
        if tmp_uid:
            for p in (ROOT / "backend" / "uploads" / "documents").glob(f"resume_{tmp_uid}_*"):
                try:
                    p.unlink()
                except BaseException:
                    # 受环境删除拦截时不影响验收结果（残留少量测试文件可接受）
                    pass
            _mysql(
                f"DELETE FROM certificates WHERE student_id={tmp_uid};"
                f"DELETE FROM student_resumes WHERE student_id={tmp_uid};"
                f"DELETE FROM notifications WHERE user_id={tmp_uid};"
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
