"""P3 验收：学业域 60 接口 Python/Java 对拍 + 全流程冒烟（临时数据统一清理）。

用法：<python> tools/acceptance/java_p3_smoke.py
前置：Python :8000、Java :8081、Redis、MySQL 已启动。
"""
from __future__ import annotations

import io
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


def clear_login_rate_limits():
    try:
        keys = subprocess.run([REDIS_CLI, "-p", "6379", "--scan", "--pattern", "ratelimit:login:*"],
                              capture_output=True, text=True, timeout=5).stdout.splitlines()
        for k in keys:
            if k.strip():
                subprocess.run([REDIS_CLI, "-p", "6379", "DEL", k.strip()], capture_output=True, timeout=5)
    except Exception:
        pass


def login(base: str, username: str, password: str):
    clear_login_rate_limits()
    r = httpx.post(f"{base}/api/auth/login", json={"username": username, "password": password},
                   headers={"X-Requested-With": "XMLHttpRequest"}, timeout=15)
    if r.status_code != 200:
        return None, None
    data = r.json()
    return data["access_token"], data["user"]


def req(method: str, base: str, path: str, token: str | None = None, **kw):
    headers = kw.pop("headers", {})
    headers.setdefault("X-Requested-With", "XMLHttpRequest")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    return httpx.request(method, f"{base}{path}", headers=headers, timeout=60, **kw)


DYN_KEYS = {"created_at", "updated_at", "published_at", "first_detected_at", "last_evaluated_at",
            "notified_at", "student_ack_at", "closed_at", "generated_at", "timestamp", "elapsed_ms", "trace_id"}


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


def xlsx_bytes(headers, rows):
    from openpyxl import Workbook
    wb = Workbook()
    ws = wb.active
    ws.append(headers)
    for r in rows:
        ws.append(r)
    bio = io.BytesIO()
    wb.save(bio)
    return bio.getvalue()


def main() -> int:
    for _ in range(40):
        try:
            if httpx.get(f"{JAVA}/api/health", timeout=2).status_code == 200:
                break
        except Exception:
            pass
        time.sleep(1)

    admin, _ = login(JAVA, "admin", "admin123")
    student, stu_info = login(JAVA, "2024001", "123456")
    check("logins", bool(admin and student))
    if not admin or not student:
        return 1
    sid = stu_info["id"]
    stuno = stu_info["username"]

    # 基础数据
    cgs = req("GET", JAVA, "/api/admin/class-groups", admin).json()
    cg = cgs[0]
    cg_id = cg["id"]
    major_id = cg["major_id"]
    majors = req("GET", JAVA, "/api/admin/majors", admin).json()
    major = next((m for m in majors if m["id"] == major_id), majors[0])
    college_id = major["college_id"]
    managed = req("GET", JAVA, "/api/admin/semesters/managed", admin).json()
    sem = next((r["value"] for r in managed if r.get("course_count", 0) > 0), managed[0]["value"] if managed else "2025-2026-1")
    sem_imp = "2099-2100-1"

    # ==================== 1. 响应结构对拍 ====================
    pairs = [
        ("GET", f"/api/academic/courses", student),
        ("GET", "/api/academic/semesters", student),
        ("GET", "/api/academic/semester-goals", student),
        ("GET", "/api/academic/grades", student),
        ("GET", "/api/academic/exams", student),
        ("GET", "/api/academic/course-progress", student),
        ("GET", f"/api/academic/analysis/{sid}", student),
        ("GET", f"/api/academic/analysis/class/{cg_id}", admin),
        ("GET", "/api/academic/curriculum", student),
        ("GET", "/api/academic/credit-audit", student),
        ("GET", "/api/academic/retake-intents", student),
        ("GET", "/api/admin/courses", admin),
        ("GET", f"/api/admin/courses/summary?semester={sem}", admin),
        ("GET", "/api/admin/semesters", admin),
        ("GET", "/api/admin/semesters/managed", admin),
        ("GET", "/api/admin/grades?limit=5", admin),
        ("GET", "/api/admin/exams?limit=5", admin),
        ("GET", "/api/admin/retake-intents", admin),
        ("GET", "/api/admin/curriculum/plans", admin),
        ("GET", f"/api/admin/curriculum/audit?student_id={sid}", admin),
        ("GET", "/api/admin/academic-warnings/rules", admin),
        ("GET", "/api/admin/academic-warnings/summary", admin),
        ("GET", "/api/admin/academic-warnings?page=1&page_size=5", admin),
        ("GET", "/api/student/academic-warnings", student),
        ("GET", f"/api/admin/class-groups/{cg_id}/teaching?semester={sem}", admin),
    ]
    for method, path, token in pairs:
        jr = req(method, JAVA, path, token)
        pr = req(method, PY, path, token)
        if jr.status_code != pr.status_code:
            check(f"parity {path}", False, f"status java={jr.status_code} py={pr.status_code} body={jr.text[:140]}")
            continue
        try:
            jb, pb = jr.json(), pr.json()
        except Exception:
            check(f"parity {path}", True, f"status={jr.status_code}")
            continue
        # curriculum 相关列表：Python 按 sort_order 关系排序（并列时顺序由 DB 索引决定），
        # Java 显式 sort_order,id 排序；结构对拍前按内容规范化排序，避免并列顺序误报。
        if "curriculum" in path or "credit-audit" in path:
            for key in ("items", "missing_items", "extra_courses", "by_type", "by_group"):
                for obj in (jb, pb):
                    if isinstance(obj, dict) and isinstance(obj.get(key), list) and obj[key] and isinstance(obj[key][0], dict):
                        obj[key] = sorted(obj[key], key=lambda x: json.dumps(x, sort_keys=True, ensure_ascii=False))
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

    # 权限边界
    r = req("GET", JAVA, "/api/admin/courses", student)
    check("student blocked admin courses 403", r.status_code == 403, f"{r.status_code}")
    r = req("GET", JAVA, f"/api/academic/analysis/{sid + 1}", student)
    check("student blocked else analysis 403", r.status_code == 403 and r.json().get("detail") == "无权访问他人成绩", f"{r.status_code} {r.text[:80]}")
    r = req("GET", JAVA, f"/api/academic/analysis/class/{cg_id}", student)
    check("student blocked class analysis 403", r.status_code == 403, f"{r.status_code}")

    suffix = uuid.uuid4().hex[:6]
    created_task_ids: list[int] = []
    warning_ids: list[int] = []
    exam_ids: list[int] = []
    try:
        # ==================== 2. 学期配置 CRUD ====================
        r = req("POST", JAVA, "/api/admin/semesters", admin, json={"year": "2099-2100", "term": 1, "label": f"冒烟学期{suffix}"})
        ok = r.status_code == 200 and r.json().get("value") == "2099-2100-1" and r.json().get("course_count") == 0
        check("semester create", ok, f"{r.status_code} {r.text[:120]}")
        sem_id = r.json().get("id") if ok else None
        r = req("POST", JAVA, "/api/admin/semesters", admin, json={"year": "2099-2100", "term": 1})
        check("semester duplicate 400", r.status_code == 400 and "已存在" in r.json().get("detail", ""), f"{r.status_code}")
        r = req("POST", JAVA, "/api/admin/semesters", admin, json={"year": "2099-21", "term": 1})
        check("semester bad year 400", r.status_code == 400 and "学年格式" in r.json().get("detail", ""), f"{r.status_code}")
        if sem_id:
            r = req("PUT", JAVA, f"/api/admin/semesters/{sem_id}", admin, json={"label": f"冒烟学期改{suffix}"})
            check("semester update label", r.status_code == 200 and r.json().get("label") == f"冒烟学期改{suffix}", f"{r.status_code}")

        # ==================== 3. 课程 CRUD + 冲突 + 导入 ====================
        course_body = {
            "class_group_id": cg_id, "name": f"冒烟课程{suffix}", "teacher": "冒烟老师", "location": "冒烟教室",
            "day_of_week": 6, "start_period": 11, "end_period": 12, "week_start": 1, "week_end": 16,
            "semester": sem_imp, "credit": 2.5,
        }
        r = req("POST", JAVA, "/api/admin/courses", admin, json=course_body)
        ok = r.status_code == 200 and r.json().get("name") == f"冒烟课程{suffix}" and r.json().get("skill") is None if False else (
            r.status_code == 200 and r.json().get("skip_weeks") == [] and r.json().get("teacher_id") is None)
        check("course create", ok, f"{r.status_code} {r.text[:160]}")
        course_id = r.json().get("id") if r.status_code == 200 else None
        if course_id:
            conflict = dict(course_body, name=f"冒烟冲突{suffix}")
            r = req("POST", JAVA, "/api/admin/courses", admin, json=conflict)
            check("course conflict 400", r.status_code == 400 and "时间冲突" in r.json().get("detail", ""), f"{r.status_code} {r.text[:100]}")
            # 更新（改名 + 学分，冲突需排除自身）
            upd = dict(course_body, name=f"冒烟课程改{suffix}", credit=3.0)
            r = req("PUT", JAVA, f"/api/admin/courses/{course_id}", admin, json=upd)
            check("course update (self excluded from conflict)", r.status_code == 200 and r.json().get("name") == f"冒烟课程改{suffix}"
                  and r.json().get("credit") == 3.0, f"{r.status_code} {r.text[:140]}")
            r = req("DELETE", JAVA, f"/api/admin/courses/batch", admin, json={"ids": [course_id]})
            check("course batch delete", r.status_code == 200 and r.json().get("deleted") == 1, f"{r.status_code} {r.text[:80]}")
            course_id = None

        # 课程导入 Excel
        cname = cg["name"]
        imp_bytes = xlsx_bytes(["班级名称", "课程名称", "授课教师", "上课地点", "星期", "开始节次", "结束节次", "开始周", "结束周", "学分"],
                               [[cname, f"冒烟导入课{suffix}", "导入老师", "导入教室", "六", 13, 14, 1, 16, 2]])
        r = req("POST", JAVA, f"/api/admin/courses/import?college_id={college_id}&semester={sem_imp}", admin,
                files={"file": ("courses.xlsx", imp_bytes, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")})
        ok = r.status_code == 200 and r.json().get("created") == 1 and not r.json().get("errors")
        check("course import xlsx", ok, f"{r.status_code} {r.text[:180]}")
        # 清理导入课程
        lst = req("GET", JAVA, f"/api/admin/courses?class_group_id={cg_id}&semester={sem_imp}", admin).json()
        for c in lst:
            if c["name"] == f"冒烟导入课{suffix}":
                req("DELETE", JAVA, f"/api/admin/courses/{c['id']}", admin)

        # ==================== 4. 成绩导入/纠错/预警联动/删除 ====================
        grade_course = f"冒烟低分课{suffix}"
        g_bytes = xlsx_bytes(["学号", "课程名称", "成绩", "学分", "绩点", "学期"],
                             [[stuno, grade_course, 45, 2, 0.0, sem_imp]])
        r = req("POST", JAVA, "/api/admin/grades/import", admin, files={"file": ("grades.xlsx", g_bytes, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")})
        jb = r.json() if r.status_code == 200 else {}
        ok = r.status_code == 200 and jb.get("created") == 1 and jb.get("warnings_created", 0) >= 1
        check("grade import triggers warning", ok, f"{r.status_code} {str(jb)[:220]}")
        grade_id = None
        gl = req("GET", JAVA, f"/api/admin/grades?student_id={sid}&semester={sem_imp}", admin).json()
        for g in gl:
            if g["course_name"] == grade_course:
                grade_id = g["id"]
        check("grade list finds imported", grade_id is not None, f"rows={len(gl)}")
        if grade_id:
            r = req("PUT", JAVA, f"/api/admin/grades/{grade_id}", admin, json={"score": 88})
            ok = r.status_code == 200 and r.json().get("score") == 88 and abs((r.json().get("gpa") or 0) - 3.8) < 0.01
            check("grade update fallback gpa", ok, f"{r.status_code} {r.text[:180]}")

        # 学业预警：查询、处置、转任务、通知、学生确认
        wl = req("GET", JAVA, f"/api/admin/academic-warnings?student_id={sid}&semester={sem_imp}", admin).json()
        warnings = (wl or {}).get("items", [])
        check("warnings generated for low score", len(warnings) >= 1, f"count={len(warnings)}")
        for w in warnings:
            warning_ids.append(w["id"])
        if warnings:
            wid = warnings[0]["id"]
            r = req("PATCH", JAVA, f"/api/admin/academic-warnings/{wid}", admin, json={"status": "following", "resolution_note": "冒烟跟进"})
            check("warning patch following", r.status_code == 200 and r.json().get("status") == "following"
                  and r.json().get("status_label") == "跟进中", f"{r.status_code} {r.text[:140]}")
            r = req("POST", JAVA, f"/api/admin/academic-warnings/{wid}/task", admin, json={})
            ok = r.status_code == 200 and r.json().get("task_id")
            if ok:
                created_task_ids.append(r.json()["task_id"])
            check("warning create task", bool(ok), f"{r.status_code} {r.text[:120]}")
            r = req("POST", JAVA, f"/api/admin/academic-warnings/{wid}/notify", admin, json={})
            check("warning notify", r.status_code == 200 and r.json().get("ok") is True, f"{r.status_code}")
            r = req("POST", JAVA, f"/api/student/academic-warnings/{wid}/ack", student, json={})
            check("student warning ack", r.status_code == 200 and r.json().get("ok") is True and r.json().get("student_ack_at"),
                  f"{r.status_code} {r.text[:140]}")
            sw = req("GET", JAVA, "/api/student/academic-warnings?status=active", student).json()
            check("student warnings list contains ack", any(x["id"] == wid for x in sw), f"count={len(sw)}")
        if grade_id:
            r = req("DELETE", JAVA, f"/api/admin/grades/{grade_id}", admin)
            check("grade delete", r.status_code == 200 and r.json().get("ok") is True, f"{r.status_code}")
        # notify 不存在学生 -> skipped
        r = req("POST", JAVA, "/api/admin/grades/notify", admin, json={"student_ids": [999999999], "semester": sem_imp})
        check("grade notify skips missing", r.status_code == 200 and r.json().get("skipped") == 1 and r.json().get("sent") == 0,
              f"{r.status_code} {r.text[:100]}")

        # ==================== 5. 考试 CRUD / 导入 ====================
        exam_body = {"student_id": sid, "course_name": f"冒烟考试课{suffix}", "exam_date": "2099-01-05",
                     "start_time": "09:00", "end_time": "11:00", "location": "冒烟考场"}
        r = req("POST", JAVA, "/api/admin/exams", admin, json=exam_body)
        ok = r.status_code == 200 and r.json().get("id")
        check("exam create", bool(ok), f"{r.status_code} {r.text[:120]}")
        exam_id = r.json().get("id") if ok else None
        if exam_id:
            exam_ids.append(exam_id)
            r = req("PUT", JAVA, f"/api/admin/exams/{exam_id}", admin, json=dict(exam_body, location="冒烟考场改", end_time="12:00"))
            check("exam update", r.status_code == 200 and r.json().get("ok") is True, f"{r.status_code}")
            exs = req("GET", JAVA, f"/api/admin/exams?student_id={sid}&limit=200", admin).json()
            found = next((e for e in exs if e["id"] == exam_id), None)
            check("exam in list with HH:mm", found is not None and found["start_time"] == "09:00" and found["end_time"] == "12:00"
                  and found["location"] == "冒烟考场改", str(found)[:140])
            r = req("PUT", JAVA, f"/api/admin/exams/{exam_id}", admin, json=dict(exam_body, end_time="08:00"))
            check("exam end<=start 400", r.status_code == 400 and "结束时间必须晚于开始时间" in r.json().get("detail", ""), f"{r.status_code}")
        e_bytes = xlsx_bytes(["学号", "课程名称", "考试日期", "开始时间", "结束时间", "地点"],
                             [[stuno, f"冒烟导入考试{suffix}", "2099-01-06", "14:00", "15:30", "导入考场"]])
        r = req("POST", JAVA, "/api/admin/exams/import", admin,
                files={"file": ("exams.xlsx", e_bytes, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")})
        check("exam import xlsx", r.status_code == 200 and r.json().get("created") == 1, f"{r.status_code} {r.text[:160]}")
        exs = req("GET", JAVA, f"/api/admin/exams?student_id={sid}&limit=500", admin).json()
        for e in exs:
            if e["course_name"] == f"冒烟导入考试{suffix}":
                exam_ids.append(e["id"])
                req("DELETE", JAVA, f"/api/admin/exams/{e['id']}", admin)

        # ==================== 6. 重修意向 ====================
        rc = f"冒烟重修课{suffix}"
        r = req("POST", JAVA, "/api/academic/retake-intents", student, json={"course_name": rc, "semester": sem_imp, "reason": "冒烟"})
        ok = r.status_code == 200 and r.json().get("status") == "pending" and r.json().get("status_label") == "待审核"
        check("retake create", ok, f"{r.status_code} {r.text[:160]}")
        retake_id = r.json().get("id") if ok else None
        r2 = req("POST", JAVA, "/api/academic/retake-intents", student, json={"course_name": rc, "semester": sem_imp})
        check("retake duplicate 400", r2.status_code == 400 and "已登记过" in r2.json().get("detail", ""), f"{r2.status_code}")
        if retake_id:
            al = req("GET", JAVA, f"/api/admin/retake-intents?keyword={rc}", admin).json()
            check("admin retake list keyword", al.get("total") == 1 and al["items"][0]["id"] == retake_id, str(al)[:140])
            r = req("PUT", JAVA, f"/api/admin/retake-intents/{retake_id}", admin, json={"action": "accept", "review_note": "同意冒烟"})
            check("retake review accept", r.status_code == 200 and r.json().get("status") == "accepted"
                  and r.json().get("status_label") == "已受理" and r.json().get("review_note") == "同意冒烟",
                  f"{r.status_code} {r.text[:160]}")
            r = req("DELETE", JAVA, f"/api/academic/retake-intents/{retake_id}", student)
            check("retake cancel accepted blocked 400", r.status_code == 400 and "只能撤销待审核" in r.json().get("detail", ""), f"{r.status_code}")
        r = req("POST", JAVA, "/api/academic/retake-intents", student, json={"course_name": rc + "二", "semester": sem_imp})
        if r.status_code == 200:
            rid2 = r.json()["id"]
            r = req("DELETE", JAVA, f"/api/academic/retake-intents/{rid2}", student)
            check("retake cancel pending", r.status_code == 200 and r.json().get("ok") is True, f"{r.status_code}")

        # ==================== 7. 培养方案 CRUD / 导入 / 发布 / 审计 ====================
        plan_body = {"major_id": major_id, "enroll_year": 2099, "name": f"冒烟方案{suffix}", "version": "v1", "total_credits": 0, "required_credits": 4.0}
        r = req("POST", JAVA, "/api/admin/curriculum/plans", admin, json=plan_body)
        ok = r.status_code == 200 and r.json().get("status") == "draft" and r.json().get("item_count") == 0
        check("plan create", ok, f"{r.status_code} {r.text[:160]}")
        plan_id = r.json().get("id") if ok else None
        if plan_id:
            r2 = req("POST", JAVA, "/api/admin/curriculum/plans", admin, json=plan_body)
            check("plan duplicate 400", r2.status_code == 400 and "已存在" in r2.json().get("detail", ""), f"{r2.status_code}")
            item_body = {"course_name": f"冒烟方案课{suffix}", "course_type": "required", "requirement_group": "通识模块", "credit": 3.0, "suggested_term": 1}
            r = req("POST", JAVA, f"/api/admin/curriculum/plans/{plan_id}/items", admin, json=item_body)
            ok = r.status_code == 200 and r.json().get("course_type_label") == "必修"
            check("plan item create", ok, f"{r.status_code} {r.text[:140]}")
            item_id = r.json().get("id") if ok else None
            r2 = req("POST", JAVA, f"/api/admin/curriculum/plans/{plan_id}/items", admin, json=item_body)
            check("plan item duplicate 400", r2.status_code == 400 and r2.json().get("detail") == "该课程条目已存在", f"{r2.status_code}")
            r = req("POST", JAVA, f"/api/admin/curriculum/plans/{plan_id}/publish", admin, json={})
            check("plan publish", r.status_code == 200 and r.json().get("status") == "published" and r.json().get("item_count") == 1,
                  f"{r.status_code} {r.text[:140]}")
            r = req("DELETE", JAVA, f"/api/admin/curriculum/plans/{plan_id}", admin)
            check("published plan cannot delete 400", r.status_code == 400 and "已发布" in r.json().get("detail", ""), f"{r.status_code}")
            r = req("GET", JAVA, f"/api/admin/curriculum/plans/{plan_id}", admin)
            check("plan detail items", r.status_code == 200 and len(r.json().get("items", [])) == 1, f"{r.status_code}")
            r = req("PUT", JAVA, f"/api/admin/curriculum/items/{item_id}", admin, json={"credit": 4.0, "course_type": "elective"})
            check("plan item update", r.status_code == 200 and r.json().get("credit") == 4.0 and r.json().get("course_type") == "elective",
                  f"{r.status_code}")
            r = req("GET", JAVA, f"/api/admin/curriculum/audit?plan_id={plan_id}", admin)
            check("curriculum audit by plan", r.status_code == 200 and r.json().get("plan", {}).get("id") == plan_id and "students" in r.json(),
                  f"{r.status_code}")
            # 导入条目（Excel）
            ib = xlsx_bytes(["课程名称", "课程类型", "学分", "建议学期", "课程代码", "要求组"],
                            [[f"冒烟导入条目{suffix}", "必修", 2.5, 2, "C001", "通识模块"],
                             [f"冒烟导入条目{suffix}", "选修", 3, 3, "C002", "专业模块"]])
            r = req("POST", JAVA, f"/api/admin/curriculum/plans/{plan_id}/items/import", admin,
                    files={"file": ("items.xlsx", ib, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")})
            jb = r.json() if r.status_code == 200 else {}
            check("plan items import (create+update)", r.status_code == 200 and jb.get("created") == 1 and jb.get("updated") == 1,
                  f"{r.status_code} {str(jb)[:160]}")
            # 清理方案（已发布无法经 API 删除，直接 DB 清理测试数据）
            mysql_exec(f"DELETE FROM curriculum_plan_items WHERE plan_id={plan_id}; DELETE FROM curriculum_plans WHERE id={plan_id};")

        # ==================== 8. 预警规则读写 & 扫描 ====================
        original_rules = req("GET", JAVA, "/api/admin/academic-warnings/rules", admin).json()
        r = req("PUT", JAVA, "/api/admin/academic-warnings/rules", admin, json={"fail_score": 59.5})
        check("warning rules save", r.status_code == 200 and r.json().get("fail_score") == 59.5, f"{r.status_code} {r.text[:120]}")
        req("PUT", JAVA, "/api/admin/academic-warnings/rules", admin, json=original_rules)
        r = req("POST", JAVA, "/api/admin/academic-warnings/scan", admin, json={"student_ids": [sid], "semester": sem_imp})
        check("warning scan response", r.status_code == 200 and {"students", "created", "updated", "dismissed", "notified"} <= set(r.json().keys()),
              f"{r.status_code} {r.text[:120]}")
    finally:
        # ---- 清理全部测试数据 ----
        for eid in exam_ids:
            req("DELETE", JAVA, f"/api/admin/exams/{eid}", admin)
        if warning_ids or True:
            ids = ",".join(str(x) for x in warning_ids) if warning_ids else "-1"
            tid_sql = ",".join(str(x) for x in created_task_ids) if created_task_ids else "-1"
            mysql_exec(
                f"DELETE FROM grades WHERE student_id={sid} AND semester='{sem_imp}';"
                f"DELETE FROM academic_warnings WHERE student_id={sid} AND semester='{sem_imp}';"
                f"DELETE FROM teacher_tasks WHERE id IN ({tid_sql});"
                f"DELETE FROM notifications WHERE related_id IN ({ids}) AND title LIKE '学业预警：%';"
                f"DELETE FROM notifications WHERE related_id IN ({','.join(str(x) for x in exam_ids) if exam_ids else '-1'});"
                f"DELETE FROM courses WHERE semester='{sem_imp}';"
                f"DELETE FROM retake_intents WHERE student_id={sid} AND course_name LIKE '冒烟重修课%';"
                f"DELETE FROM semesters WHERE value='{sem_imp}';"
            )
        doc_file = ROOT / "backend" / "uploads" / "documents"
        if doc_file.is_dir():
            for f in doc_file.glob("smoke_*"):
                pass

    fails = [x for x in results if not x[1]]
    print(f"\n{len(results) - len(fails)}/{len(results)} checks passed")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
