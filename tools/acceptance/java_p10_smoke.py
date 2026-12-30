"""P10 验收：AI 完整收口 + 管理端运维，31 接口对拍与端到端冒烟。

用法：python tools/acceptance/java_p10_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库。

覆盖范围（contract/route-index.json 口径 31 个接口）：
- /api/teacher-tasks/*（6）：summary / auto-generate / list / create / patch / delete
- /api/mentor/scenes + /api/admin/mentor/scenes*（6）
- /api/admin/dashboard + trends + messages（3）
- /api/admin/courses/sync/xique + xique/config 读写（3）
- /api/butler/*（3）
- /api/settings/wechat-mp/*（3）
- /api/admin/system/*（7）

对拍口径：
- 读接口逐字节精确对拍（动态时间戳 generated_at 等忽略；列表/字典顺序保持一致）；
- 写接口只在 Java 侧执行，随后用 mysql 校验落库副作用（任务状态机/成长档案/提示词版本/
  设置加密/审计日志/备份文件），并校验两侧对同一副作用的后续读取一致；
- 业务 400/404 连 detail 文案一起比（parity_detail）；422 的 detail 是数组，只比状态码；
- 已知差异（Python 遗留缺陷，Java 未照搬）：
  * `/api/admin/system/overview` 的 `database.table_counts`：Python 用双引号包表名
    在默认 sql_mode 下语法报错被吞，恒为空 `{}`；Java 返回真实计数（脚本单独断言两端口径）；
  * 动态字段（服务时间/运行时长/日志尾部/备份文件名时间戳）按语义校验。
"""
from __future__ import annotations

import datetime
import hashlib
import json
import re
import sys
import time
from pathlib import Path
from urllib.parse import quote

sys.path.insert(0, str(Path(__file__).resolve().parent))

from java_p5b_smoke import (  # noqa: E402
    JAVA,
    PY,
    ROOT,
    check,
    login,
    mysql,
    parity_status,
    req,
    results,
)

PREFIX = "【验收】P10"
MENTOR_KEY = "p10_accept"
BACKUP_DIR = ROOT / "backup"
SETTING_KEYS = [
    "xqe_root_url", "xqe_username", "xqe_password", "xqe_school_year", "xqe_term",
    "wechat_mp_appid", "wechat_mp_appsecret", "wechat_mp_h5_url", "wechat_mp_upload_key",
]

SNAPSHOT: dict[str, str | None] = {}
BASE_MAX_TASK = 0
BASE_AUDIT_ID = 0
CREATED_BACKUPS: list[str] = []


# ── SQL / 设置辅助 ──────────────────────────────────────────


def q(text: str) -> str:
    return "'" + str(text).replace("\\", "\\\\").replace("'", "\\'") + "'"


def snapshot_settings() -> dict[str, str | None]:
    snap: dict[str, str | None] = {}
    for key in SETTING_KEYS:
        exists = mysql(f"SELECT COUNT(*) FROM system_settings WHERE `key`={q(key)}")
        snap[key] = mysql(f"SELECT value FROM system_settings WHERE `key`={q(key)} LIMIT 1") if exists != "0" else None
    return snap


def clear_settings() -> None:
    mysql("DELETE FROM system_settings WHERE `key` IN (" + ",".join(q(k) for k in SETTING_KEYS) + ")")


def restore_settings(snap: dict[str, str | None]) -> None:
    clear_settings()
    for key, value in snap.items():
        if value is not None:
            mysql(f"INSERT INTO system_settings (`key`, value) VALUES ({q(key)}, {q(value)})")


def set_setting(key: str, value: str) -> None:
    mysql(f"DELETE FROM system_settings WHERE `key`={q(key)}")
    mysql(f"INSERT INTO system_settings (`key`, value) VALUES ({q(key)}, {q(value)})")


def del_setting(key: str) -> None:
    mysql(f"DELETE FROM system_settings WHERE `key`={q(key)}")


def cleanup() -> None:
    mysql(f"DELETE FROM teacher_tasks WHERE title LIKE {q(PREFIX + '%')}")
    if BASE_MAX_TASK:
        mysql(f"DELETE FROM teacher_tasks WHERE id>{BASE_MAX_TASK} AND teacher_id=1 "
              f"AND source_type='ALERT' AND rule_code='crisis_open'")
    mysql(f"DELETE FROM growth_records WHERE title LIKE {q('跟进办结 · ' + PREFIX + '%')}")

    scene_ids = [x for x in mysql(
        f"SELECT id FROM mentor_scenes WHERE `key`={q(MENTOR_KEY)} OR title LIKE {q(PREFIX + '%')}").split() if x]
    if scene_ids:
        joined = ",".join(scene_ids)
        mysql(f"DELETE FROM mentor_prompt_versions WHERE scene_id IN ({joined})")
        mysql(f"DELETE FROM mentor_scenes WHERE id IN ({joined})")

    mysql("DELETE FROM password_reset_requests WHERE username LIKE 'p10snap_%'")
    mysql(f"DELETE FROM feedbacks WHERE title LIKE {q(PREFIX + '%')}")
    if BASE_AUDIT_ID:
        mysql(f"DELETE FROM admin_audit_logs WHERE id>{BASE_AUDIT_ID} "
              f"AND action IN ('system.backup', 'system.backup_delete')")
    for name in list(CREATED_BACKUPS):
        path = BACKUP_DIR / name
        if path.exists():
            path.unlink()
        CREATED_BACKUPS.remove(name)
    restore_settings(SNAPSHOT)


# ── 对拍辅助 ────────────────────────────────────────────────


def parity_json(name: str, path: str, token: str | None,
                ignore: tuple[str, ...] = (), retries: int = 1) -> None:
    jb = pb = None
    for attempt in range(retries):
        jr = req("GET", JAVA, path, token)
        pr = req("GET", PY, path, token)
        if jr.status_code != pr.status_code:
            check(name, False, f"status java={jr.status_code} py={pr.status_code} "
                               f"java={jr.text[:160]} py={pr.text[:160]}")
            return
        try:
            jb, pb = jr.json(), pr.json()
        except Exception:
            check(name, False, f"non-json java={jr.text[:100]} py={pr.text[:100]}")
            return
        if isinstance(jb, dict) and isinstance(pb, dict):
            for key in ignore:
                jb.pop(key, None)
                pb.pop(key, None)
        if jb == pb:
            break
        if attempt + 1 < retries:
            time.sleep(1)
    ok = jb == pb
    detail = "" if ok else (f"java={json.dumps(jb, ensure_ascii=False)[:280]} "
                            f"py={json.dumps(pb, ensure_ascii=False)[:280]}")
    check(name, ok, detail)


def parity_body(name: str, method: str, path: str, token: str | None,
                data: dict, expected: int = 200,
                ignore: tuple[str, ...] = ()) -> tuple[dict, dict]:
    jr = req(method, JAVA, path, token, json=data)
    pr = req(method, PY, path, token, json=data)
    jb = jr.json() if jr.headers.get("content-type", "").startswith("application/json") else {}
    pb = pr.json() if pr.headers.get("content-type", "").startswith("application/json") else {}
    if isinstance(jb, dict) and isinstance(pb, dict):
        for key in ignore:
            jb.pop(key, None)
            pb.pop(key, None)
    ok = jr.status_code == expected and pr.status_code == expected and jb == pb
    detail = "" if ok else (f"java={jr.status_code}/{json.dumps(jb, ensure_ascii=False)[:220]} "
                            f"py={pr.status_code}/{json.dumps(pb, ensure_ascii=False)[:220]}")
    check(name, ok, detail)
    return jb, pb


def parity_detail(name: str, method: str, path: str, token: str | None,
                  expected: int, **kw) -> None:
    jr = req(method, JAVA, path, token, **kw)
    pr = req(method, PY, path, token, **kw)
    try:
        jd = jr.json().get("detail")
    except Exception:
        jd = jr.text[:100]
    try:
        pd = pr.json().get("detail")
    except Exception:
        pd = pr.text[:100]
    ok = jr.status_code == expected and pr.status_code == expected
    if ok and isinstance(jd, str) and isinstance(pd, str):
        ok = jd == pd
    detail = f"java={jr.status_code}/{jd} py={pr.status_code}/{pd} expect={expected}"
    check(name, ok, detail)


def backup_names() -> list[str]:
    return sorted(p.name for p in BACKUP_DIR.glob("*.sql"))


# ── 测试主体 ────────────────────────────────────────────────


def test_auth(admin: str, student: str) -> None:
    # 未登录 401
    for path in ("/api/teacher-tasks", "/api/butler/briefing", "/api/mentor/scenes",
                 "/api/admin/dashboard", "/api/admin/system/overview",
                 "/api/settings/wechat-mp/info", "/api/admin/courses/xique/config"):
        parity_status(f"401 未登录 GET {path}", "GET", path, None, 401)

    # 学生访问管理员接口 403
    student_cases = [
        ("GET", "/api/teacher-tasks", None),
        ("GET", "/api/teacher-tasks/summary", None),
        ("POST", "/api/teacher-tasks", {"title": "x"}),
        ("POST", "/api/teacher-tasks/auto-generate", None),
        ("GET", "/api/admin/mentor/scenes", None),
        ("POST", "/api/admin/mentor/scenes", {"key": "xx", "title": "x", "prompt": "p"}),
        ("GET", "/api/admin/dashboard", None),
        ("GET", "/api/admin/dashboard/trends", None),
        ("GET", "/api/admin/messages", None),
        ("GET", "/api/admin/courses/xique/config", None),
        ("POST", "/api/admin/courses/xique/config", {"root_url": "https://x", "username": "u"}),
        ("POST", "/api/admin/courses/sync/xique", {}),
        ("GET", "/api/settings/wechat-mp/info", None),
        ("POST", "/api/settings/wechat-mp/verify", {}),
        ("POST", "/api/settings/wechat-mp/deploy", {}),
        ("GET", "/api/admin/system/overview", None),
        ("POST", "/api/admin/system/maintenance", {"action": "reindex_knowledge"}),
        ("GET", "/api/admin/system/logs", None),
        ("POST", "/api/admin/system/backup", None),
        ("GET", "/api/admin/system/backups", None),
        ("GET", "/api/admin/system/backups/nope.sql", None),
        ("DELETE", "/api/admin/system/backups/nope.sql", None),
    ]
    for method, path, body in student_cases:
        kw = {"json": body} if body is not None else {}
        parity_status(f"403 学生 {method} {path}", method, path, student, 403, **kw)


def test_butler(admin: str, student: str) -> None:
    parity_json("butler-简报-默认", "/api/butler/briefing", student, ignore=("generated_at",))
    parity_json("butler-简报-admin角色", "/api/butler/briefing", admin, ignore=("generated_at",))
    parity_json("butler-简报-limit", "/api/butler/briefing?limit=3", student, ignore=("generated_at",))
    parity_json("butler-简报-limit20", "/api/butler/briefing?limit=20", student, ignore=("generated_at",))
    parity_json("butler-简报-分类", "/api/butler/briefing?source_type=news", student,
                ignore=("generated_at",))
    parity_json("butler-简报-分类papers", "/api/butler/briefing?source_type=papers&limit=5", student,
                ignore=("generated_at",))
    parity_json("butler-简报-非法分类回落all", "/api/butler/briefing?source_type=bogus", student,
                ignore=("generated_at",))
    for bad in ("limit=0", "limit=21", "limit=abc"):
        parity_status(f"butler-简报-参数非法 {bad}", "GET", f"/api/butler/briefing?{bad}", student, 422)

    # 简报结构校验
    jb = req("GET", JAVA, "/api/butler/briefing?limit=4&source_type=news", student).json()
    check("butler-简报-结构",
          set(jb) == {"generated_at", "greeting", "digest", "items"}
          and len(jb["items"]) <= 4 and jb["greeting"].endswith("同学")
          and re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}", jb["generated_at"]) is not None
          and all(set(it) == {"id", "title", "summary", "link", "source_name",
                              "source_type", "source_label", "published_at"} for it in jb["items"]),
          json.dumps(jb, ensure_ascii=False)[:260])

    # 总结 / 对话：确定性降级分支逐字节对拍
    parity_body("butler-总结-空列表", "POST", "/api/butler/summarize", student,
                {"messages": []})
    parity_body("butler-总结-空对象体", "POST", "/api/butler/summarize", student, {})
    parity_body("butler-总结-空白内容", "POST", "/api/butler/summarize", student,
                {"messages": [{"role": "user", "content": "   "}, {"role": "assistant", "content": ""}]})
    parity_body("butler-对话-空消息体", "POST", "/api/butler/chat", student,
                {"message": "   ", "history": []})
    parity_body("butler-对话-关键词转总结空历史", "POST", "/api/butler/chat", student,
                {"message": "帮我总结一下刚才的内容", "history": []})
    parity_body("butler-对话-关键词汇总", "POST", "/api/butler/chat", student,
                {"message": "给我做个汇总", "history": []})
    parity_body("butler-对话-关键词小结", "POST", "/api/butler/chat", admin,
                {"message": "来个小结", "history": []})

    parity_status("butler-总结-非法body", "POST", "/api/butler/summarize", student, 422,
                  json={"messages": "notalist"})
    parity_status("butler-总结-messages为null", "POST", "/api/butler/summarize", student, 422,
                  json={"messages": None})
    parity_status("butler-总结-元素非对象", "POST", "/api/butler/summarize", student, 422,
                  json={"messages": [1]})
    parity_status("butler-对话-history非列表", "POST", "/api/butler/chat", student, 422,
                  json={"message": "你好", "history": "abc"})
    parity_status("butler-对话-history元素非对象", "POST", "/api/butler/chat", student, 422,
                  json={"message": "你好", "history": [1]})
    parity_status("butler-对话-空message", "POST", "/api/butler/chat", student, 422,
                  json={"message": ""})
    parity_status("butler-对话-缺message", "POST", "/api/butler/chat", student, 422, json={})
    parity_status("butler-对话-超长message", "POST", "/api/butler/chat", student, 422,
                  json={"message": "x" * 2001})
    parity_status("butler-对话-message非串", "POST", "/api/butler/chat", student, 422,
                  json={"message": 123})

    # 非降级分支（LLM 真实调用）：只校验两侧 200 且回复非空、结构一致
    for load in (
        {"message": "介绍一下学校的自习室安排", "history": [{"role": "user", "content": "你好"}]},
        {"messages": [{"role": "user", "content": "下周有两门考试，怎么安排复习？"}]},
    ):
        path = "/api/butler/chat" if "message" in load else "/api/butler/summarize"
        jr = req("POST", JAVA, path, student, json=load)
        pr = req("POST", PY, path, student, json=load)
        jb = jr.json() if jr.status_code == 200 else {}
        pb = pr.json() if pr.status_code == 200 else {}
        check(f"butler-模型分支 {path}",
              jr.status_code == 200 and pr.status_code == 200
              and isinstance(jb.get("reply"), str) and bool(jb["reply"].strip())
              and isinstance(pb.get("reply"), str) and bool(pb["reply"].strip())
              and set(jb) == set(pb) == {"reply"},
              f"java={jr.status_code}/{(jb.get('reply') or '')[:40]} "
              f"py={pr.status_code}/{(pb.get('reply') or '')[:40]}")


def test_mentor(admin: str, student: str) -> None:
    parity_json("mentor-学生场景", "/api/mentor/scenes", student)
    parity_json("mentor-管理员场景", "/api/mentor/scenes", admin)
    parity_json("mentor-后台场景列表", "/api/admin/mentor/scenes", admin)

    scene1 = int(mysql("SELECT id FROM mentor_scenes WHERE `key`='plan' LIMIT 1"))
    scene1_versions_before = mysql(f"SELECT COUNT(*) FROM mentor_prompt_versions WHERE scene_id={scene1}")

    # 入参校验（422 两侧同状态码）
    base_scene = {"key": "p10_bad", "title": "验收场景", "prompt": "提示词"}
    bad_bodies = [
        (f"缺key", {k: v for k, v in base_scene.items() if k != "key"}),
        (f"缺title", {k: v for k, v in base_scene.items() if k != "title"}),
        (f"缺prompt", {k: v for k, v in base_scene.items() if k != "prompt"}),
        ("key过短", {**base_scene, "key": "p"}),
        ("key过长", {**base_scene, "key": "k" * 31}),
        ("title空", {**base_scene, "title": ""}),
        ("title过长", {**base_scene, "title": "标" * 51}),
        ("description过长", {**base_scene, "description": "d" * 121}),
        ("glyph过长", {**base_scene, "glyph": "字" * 5}),
        ("color过长", {**base_scene, "color": "c" * 21}),
        ("tint过长", {**base_scene, "tint": "t" * 21}),
        ("prompt空", {**base_scene, "prompt": ""}),
        ("knowledge_categories过长", {**base_scene, "knowledge_categories": "k" * 301}),
        ("enabled非布尔", {**base_scene, "enabled": "maybe"}),
        ("enabled为null", {**base_scene, "enabled": None}),
        ("glyph为null", {**base_scene, "glyph": None}),
        ("sort_order非数", {**base_scene, "sort_order": "x"}),
        ("sort_order为null", {**base_scene, "sort_order": None}),
    ]
    for label, body in bad_bodies:
        parity_status(f"mentor-新增校验-{label}", "POST", "/api/admin/mentor/scenes", admin, 422,
                      json=body)
    # Pydantic 宽松类型转换对齐（不落库：目标不存在 → 两侧均应通过校验后返回 404）
    parity_detail("mentor-更新-宽松类型转换对齐", "PUT", "/api/admin/mentor/scenes/999999",
                  admin, 404,
                  json={"key": "p10_ghost", "title": "幽灵", "prompt": "p",
                        "enabled": "yes", "sort_order": "3"})
    parity_detail("mentor-新增-重复key", "POST", "/api/admin/mentor/scenes", admin, 400,
                  json={"key": "plan", "title": "重复", "prompt": "p"})
    parity_detail("mentor-更新-不存在", "PUT", "/api/admin/mentor/scenes/999999", admin, 404,
                  json={"key": "p10_ghost", "title": "幽灵", "prompt": "p"})
    parity_detail("mentor-更新-重复key", "PUT", f"/api/admin/mentor/scenes/{scene1}", admin, 400,
                  json={"key": "major", "title": "重复", "prompt": "p"})
    parity_detail("mentor-删除-不存在", "DELETE", "/api/admin/mentor/scenes/999999", admin, 404)
    parity_detail("mentor-版本-不存在", "GET", "/api/admin/mentor/scenes/999999/versions", admin, 404)

    # Java 创建场景
    create_body = {
        "key": MENTOR_KEY, "title": PREFIX + "场景", "description": "验收用场景",
        "glyph": "验", "color": "#112233", "tint": "#f0f0f0",
        "prompt": "请结合成长档案给出建议。", "knowledge_categories": "care,plan",
        "enabled": True, "sort_order": 9,
    }
    jr = req("POST", JAVA, "/api/admin/mentor/scenes", admin, json=create_body)
    scene = jr.json() if jr.status_code == 200 else {}
    scene_id = int(scene.get("id") or 0)
    check("mentor-新增-响应",
          jr.status_code == 200 and scene_id > 0 and scene.get("key") == MENTOR_KEY
          and scene.get("title") == PREFIX + "场景" and scene.get("description") == "验收用场景"
          and scene.get("glyph") == "验" and scene.get("color") == "#112233"
          and scene.get("tint") == "#f0f0f0" and scene.get("prompt") == "请结合成长档案给出建议。"
          and scene.get("knowledge_categories") == "care,plan" and scene.get("enabled") is True
          and scene.get("sort_order") == 9 and scene.get("version") == 1
          and isinstance(scene.get("updated_at"), str),
          f"status={jr.status_code} body={jr.text[:260]}")
    if not scene_id:
        return
    rows = mysql(f"SELECT `key`,version,enabled,sort_order FROM mentor_scenes WHERE id={scene_id}")
    check("mentor-新增-落库", rows.split("\t")[:4] == [MENTOR_KEY, "1", "1", "9"], rows)
    vers = mysql(f"SELECT version,created_by,prompt FROM mentor_prompt_versions "
                 f"WHERE scene_id={scene_id} ORDER BY id")
    check("mentor-新增-写入版本1", vers == f"1\t1\t请结合成长档案给出建议。", vers)

    parity_json("mentor-学生场景-含新建", "/api/mentor/scenes", student)
    parity_json("mentor-后台场景-含新建", "/api/admin/mentor/scenes", admin)
    parity_json("mentor-版本-新建", f"/api/admin/mentor/scenes/{scene_id}/versions", admin)

    # 更新但 prompt 不变（前后空白差异视为不变）→ 不升版本
    upd_same = {**create_body, "title": PREFIX + "场景改名", "description": None,
                "enabled": False, "sort_order": 3, "prompt": "  请结合成长档案给出建议。  "}
    jr = req("PUT", JAVA, f"/api/admin/mentor/scenes/{scene_id}", admin, json=upd_same)
    up = jr.json() if jr.status_code == 200 else {}
    check("mentor-更新-prompt未变不升版",
          jr.status_code == 200 and up.get("version") == 1
          and up.get("title") == PREFIX + "场景改名" and up.get("enabled") is False
          and up.get("sort_order") == 3 and up.get("description") is None,
          f"status={jr.status_code} body={jr.text[:240]}")
    cnt = mysql(f"SELECT COUNT(*) FROM mentor_prompt_versions WHERE scene_id={scene_id}")
    check("mentor-更新-未变版本数仍1", cnt == "1", cnt)
    parity_json("mentor-后台场景-更新后", "/api/admin/mentor/scenes", admin)
    # 停用后学生端不再返回
    scenes_j = req("GET", JAVA, "/api/mentor/scenes", student).json()
    check("mentor-停用后学生端隐藏", all(s.get("id") != scene_id for s in scenes_j))
    parity_json("mentor-学生场景-停用后", "/api/mentor/scenes", student)

    # 更新 prompt 变化 → version+1 并新增版本记录
    upd_changed = {**create_body, "title": PREFIX + "场景改名", "enabled": True,
                   "description": "新描述", "prompt": "新的提示词内容：请给出三条建议。",
                   "sort_order": 4}
    jr = req("PUT", JAVA, f"/api/admin/mentor/scenes/{scene_id}", admin, json=upd_changed)
    up = jr.json() if jr.status_code == 200 else {}
    check("mentor-更新-prompt变更升版",
          jr.status_code == 200 and up.get("version") == 2
          and up.get("prompt") == "新的提示词内容：请给出三条建议。"
          and up.get("enabled") is True and up.get("description") == "新描述",
          f"status={jr.status_code} body={jr.text[:240]}")
    vers = mysql(f"SELECT version,created_by FROM mentor_prompt_versions WHERE scene_id={scene_id} "
                 f"ORDER BY version DESC")
    check("mentor-更新-新增版本2", vers == "2\t1\n1\t1", vers)
    parity_json("mentor-版本-两个版本", f"/api/admin/mentor/scenes/{scene_id}/versions", admin)
    # 版本创建时间格式
    vj = req("GET", JAVA, f"/api/admin/mentor/scenes/{scene_id}/versions", admin).json()
    check("mentor-版本-字段与时间格式",
          isinstance(vj, list) and len(vj) == 2
          and all(set(v) == {"id", "version", "prompt", "created_by", "created_at"} for v in vj)
          and all(re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}", v["created_at"] or "")
                  for v in vj),
          json.dumps(vj, ensure_ascii=False)[:220])

    # 更新为相同 prompt 再次 PUT → 仍为 2 版
    jr = req("PUT", JAVA, f"/api/admin/mentor/scenes/{scene_id}", admin, json=upd_changed)
    check("mentor-更新-重复相同prompt不升版",
          jr.status_code == 200 and jr.json().get("version") == 2,
          f"status={jr.status_code} body={jr.text[:200]}")
    cnt = mysql(f"SELECT COUNT(*) FROM mentor_prompt_versions WHERE scene_id={scene_id}")
    check("mentor-更新-重复相同prompt版本数", cnt == "2", cnt)

    # 删除场景（连同版本）→ 再查 404
    jr = req("DELETE", JAVA, f"/api/admin/mentor/scenes/{scene_id}", admin)
    check("mentor-删除-响应", jr.status_code == 200 and jr.json().get("message") == "已删除",
          f"status={jr.status_code} body={jr.text[:160]}")
    check("mentor-删除-场景与版本清理",
          mysql(f"SELECT COUNT(*) FROM mentor_scenes WHERE id={scene_id}") == "0"
          and mysql(f"SELECT COUNT(*) FROM mentor_prompt_versions WHERE scene_id={scene_id}") == "0")
    parity_detail("mentor-删除-再删404", "DELETE", f"/api/admin/mentor/scenes/{scene_id}", admin, 404)
    parity_detail("mentor-版本-删除后404", "GET",
                  f"/api/admin/mentor/scenes/{scene_id}/versions", admin, 404)
    parity_json("mentor-学生场景-恢复", "/api/mentor/scenes", student)
    parity_json("mentor-后台场景-恢复", "/api/admin/mentor/scenes", admin)
    # 默认场景未被本批写入版本（确认校验路径无副作用）
    after_versions = mysql(f"SELECT COUNT(*) FROM mentor_prompt_versions WHERE scene_id={scene1}")
    check("mentor-校验失败不改默认场景", after_versions == scene1_versions_before,
          f"before={scene1_versions_before} after={after_versions}")


def read_task_views(admin: str, tag: str) -> None:
    parity_json(f"teacher-tasks-汇总-{tag}", "/api/teacher-tasks/summary", admin)
    parity_json(f"teacher-tasks-列表默认-{tag}", "/api/teacher-tasks", admin)
    parity_json(f"teacher-tasks-列表分页-{tag}", "/api/teacher-tasks?limit=5&offset=2", admin)
    parity_json(f"teacher-tasks-按状态pending-{tag}", "/api/teacher-tasks?status=pending", admin)
    parity_json(f"teacher-tasks-按状态done-{tag}", "/api/teacher-tasks?status=done&limit=5", admin)
    parity_json(f"teacher-tasks-按状态非法回落-{tag}", "/api/teacher-tasks?status=whatever", admin)
    parity_json(f"teacher-tasks-按来源ALERT-{tag}", "/api/teacher-tasks?source_type=alert", admin)
    parity_json(f"teacher-tasks-按优先级-{tag}", "/api/teacher-tasks?priority=high", admin)
    parity_json(f"teacher-tasks-逾期-{tag}", "/api/teacher-tasks?due=overdue", admin)
    parity_json(f"teacher-tasks-今日到期-{tag}", "/api/teacher-tasks?due=today", admin)
    parity_json(f"teacher-tasks-待提醒-{tag}", "/api/teacher-tasks?due=remind", admin)


def test_teacher_tasks(admin: str, student: str) -> None:
    today = datetime.date.today()
    sid = int(mysql("SELECT id FROM users WHERE username='2024001'"))
    sname = mysql(f"SELECT name FROM users WHERE id={sid}")

    # 读接口基线对拍
    read_task_views(admin, "基线")
    for bad in ("limit=0", "limit=201", "offset=-1", "limit=abc"):
        parity_status(f"teacher-tasks-查询非法 {bad}", "GET", f"/api/teacher-tasks?{bad}", admin, 422)

    # 智能生成：Java 新生效 → Java/Python 再调均应幂等 0
    jr = req("POST", JAVA, "/api/teacher-tasks/auto-generate", admin)
    gen = jr.json() if jr.status_code == 200 else {}
    check("teacher-tasks-自动生成-响应结构",
          jr.status_code == 200
          and set(gen) == {"created", "date", "breakdown", "items"}
          and gen.get("date") == today.isoformat()
          and set(gen.get("breakdown", {})) == {"rule", "crisis", "suggest"}
          and gen.get("created") == sum(gen.get("breakdown", {}).values())
          and isinstance(gen.get("items"), list),
          f"status={jr.status_code} body={jr.text[:260]}")
    new_task_count = int(mysql(
        f"SELECT COUNT(*) FROM teacher_tasks WHERE id>{BASE_MAX_TASK} AND teacher_id=1 "
        f"AND source_type='ALERT' AND rule_code='crisis_open'"))
    check("teacher-tasks-自动生成-落库条数",
          new_task_count == int(gen.get("created") or 0) and new_task_count >= 1,
          f"created={gen.get('created')} db={new_task_count}")
    if new_task_count:
        row = mysql(f"SELECT status,priority,title,remind_at,due_at FROM teacher_tasks "
                    f"WHERE id>{BASE_MAX_TASK} AND teacher_id=1 AND source_type='ALERT' "
                    f"ORDER BY id LIMIT 1")
        parts = row.split("\t")
        check("teacher-tasks-自动生成-任务字段",
              parts[0] == "PENDING" and parts[1] in ("HIGH", "MID")
              and parts[2].startswith("心理预警跟进：")
              and parts[3] == (today + datetime.timedelta(days=1)).isoformat()
              and parts[4] == (today + datetime.timedelta(days=1)).isoformat(), row)
    jr2 = req("POST", JAVA, "/api/teacher-tasks/auto-generate", admin)
    check("teacher-tasks-自动生成-重复执行created=0",
          jr2.status_code == 200 and jr2.json().get("created") == 0
          and jr2.json().get("items") == [],
          f"status={jr2.status_code} body={jr2.text[:200]}")
    pr2 = req("POST", PY, "/api/teacher-tasks/auto-generate", admin)
    check("teacher-tasks-自动生成-Python兼容去重",
          pr2.status_code == 200 and pr2.json().get("created") == 0
          and pr2.json().get("items") == [] and pr2.json().get("breakdown")
          == {"rule": 0, "crisis": 0, "suggest": 0},
          f"status={pr2.status_code} body={pr2.text[:220]}")

    # 写后读对拍（包含自动生成任务）
    read_task_views(admin, "自动生成后")

    # 创建接口校验（两侧 422）
    parity_status("teacher-tasks-创建-空体", "POST", "/api/teacher-tasks", admin, 422, json={})
    parity_status("teacher-tasks-创建-title空", "POST", "/api/teacher-tasks", admin, 422,
                  json={"title": ""})
    parity_status("teacher-tasks-创建-title过长", "POST", "/api/teacher-tasks", admin, 422,
                  json={"title": "题" * 201})
    parity_status("teacher-tasks-创建-日期格式非法", "POST", "/api/teacher-tasks", admin, 422,
                  json={"title": PREFIX + "非法日期", "due_at": "2026/01/01"})
    parity_status("teacher-tasks-创建-类型非法", "POST", "/api/teacher-tasks", admin, 422,
                  json={"title": PREFIX + "非法学生", "student_id": "abc"})
    parity_status("teacher-tasks-创建-title非串", "POST", "/api/teacher-tasks", admin, 422,
                  json={"title": 123})

    # Java 创建任务1（完整字段）
    body1 = {
        "title": PREFIX + "手动任务", "detail": "验收详情", "student_id": sid,
        "priority": "high", "due_at": (today + datetime.timedelta(days=2)).isoformat(),
        "remind_at": (today + datetime.timedelta(days=1)).isoformat(),
        "source_type": "manual",
    }
    jr = req("POST", JAVA, "/api/teacher-tasks", admin, json=body1)
    t1 = jr.json() if jr.status_code == 200 else {}
    tid = int(t1.get("id") or 0)
    check("teacher-tasks-创建-响应字段",
          jr.status_code == 200 and tid > 0 and t1.get("teacher_id") == 1
          and t1.get("source_type") == "manual" and t1.get("source_id") is None
          and t1.get("student_id") == sid and t1.get("student_name") == sname
          and t1.get("title") == PREFIX + "手动任务" and t1.get("detail") == "验收详情"
          and t1.get("rule_code") is None and t1.get("status") == "pending"
          and t1.get("priority") == "high"
          and t1.get("remind_at") == body1["remind_at"]
          and t1.get("due_at") == body1["due_at"]
          and t1.get("remind_due") is False and t1.get("overdue") is False
          and t1.get("done_at") is None
          and re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?",
                           t1.get("created_at") or "") is not None,
          f"status={jr.status_code} body={jr.text[:300]}")
    if not tid:
        return
    db_row = mysql(f"SELECT CONCAT_WS('|',teacher_id,source_type,IFNULL(student_id,'NULL'),"
                   f"IFNULL(source_id,'NULL'),status,priority,due_at,remind_at,IFNULL(rule_code,'NULL')) "
                   f"FROM teacher_tasks WHERE id={tid}")
    check("teacher-tasks-创建-落库",
          db_row == f"1|MANUAL|{sid}|NULL|PENDING|HIGH|{body1['due_at']}|{body1['remind_at']}|NULL",
          db_row)

    # Java 创建任务2（非法枚举回落 manual/mid）
    jr = req("POST", JAVA, "/api/teacher-tasks", admin, json={
        "title": PREFIX + "回落枚举任务", "priority": "bogus", "source_type": "weird"})
    t2 = jr.json() if jr.status_code == 200 else {}
    tid2 = int(t2.get("id") or 0)
    check("teacher-tasks-创建-枚举回落",
          jr.status_code == 200 and tid2 > 0 and t2.get("priority") == "mid"
          and t2.get("source_type") == "manual" and t2.get("student_id") is None
          and t2.get("student_name") == "",
          f"status={jr.status_code} body={jr.text[:220]}")
    check("teacher-tasks-创建-枚举回落落库",
          mysql(f"SELECT CONCAT_WS('|',source_type,priority,IFNULL(student_id,'NULL')) "
                f"FROM teacher_tasks WHERE id={tid2}") == "MANUAL|MID|NULL")

    # 写后读对拍（含手动任务）
    read_task_views(admin, "手动创建后")

    # PATCH 状态机：PENDING → CONTACTED → CARED → DONE
    jr = req("PATCH", JAVA, f"/api/teacher-tasks/{tid}", admin, json={"status": "contacted"})
    check("teacher-tasks-流转-待联系",
          jr.status_code == 200 and jr.json().get("status") == "contacted"
          and jr.json().get("done_at") is None
          and mysql(f"SELECT status FROM teacher_tasks WHERE id={tid}") == "CONTACTED",
          f"status={jr.status_code} body={jr.text[:180]}")
    jr = req("PATCH", JAVA, f"/api/teacher-tasks/{tid}", admin, json={"status": "CARED"})
    check("teacher-tasks-流转-已关怀",
          jr.status_code == 200 and jr.json().get("status") == "cared"
          and mysql(f"SELECT status FROM teacher_tasks WHERE id={tid}") == "CARED",
          f"status={jr.status_code} body={jr.text[:180]}")
    jr = req("PATCH", JAVA, f"/api/teacher-tasks/{tid}", admin, json={"status": "done"})
    done = jr.json() if jr.status_code == 200 else {}
    check("teacher-tasks-流转-办结",
          jr.status_code == 200 and done.get("status") == "done"
          and isinstance(done.get("done_at"), str) and done.get("done_at") != ""
          and mysql(f"SELECT status, done_at IS NOT NULL FROM teacher_tasks WHERE id={tid}")
          == "DONE\t1",
          f"status={jr.status_code} body={jr.text[:220]}")
    grow_title = "跟进办结 · " + PREFIX + "手动任务"
    grow = mysql(f"SELECT student_id,type,title,IFNULL(description,'NULL'),date FROM growth_records "
                 f"WHERE title={q(grow_title)}")
    check("teacher-tasks-办结-成长档案落库",
          grow == f"{sid}\tcare\t{grow_title}\t验收详情\t{today.isoformat()}", grow)

    # 重复办结幂等：不重复写成长档案
    jr = req("PATCH", JAVA, f"/api/teacher-tasks/{tid}", admin, json={"status": "done"})
    cnt = mysql(f"SELECT COUNT(*) FROM growth_records WHERE title={q(grow_title)}")
    check("teacher-tasks-办结-重复幂等",
          jr.status_code == 200 and jr.json().get("status") == "done" and cnt == "1",
          f"status={jr.status_code} growth_count={cnt}")

    # 办结 → 重开 pending：done_at 必须被显式清空
    jr = req("PATCH", JAVA, f"/api/teacher-tasks/{tid}", admin, json={"status": "pending"})
    check("teacher-tasks-流转-重开清空done_at",
          jr.status_code == 200 and jr.json().get("status") == "pending"
          and jr.json().get("done_at") is None
          and mysql(f"SELECT status, IFNULL(done_at,'NULL') FROM teacher_tasks WHERE id={tid}")
          == "PENDING\tNULL",
          f"status={jr.status_code} body={jr.text[:220]}")
    # 未知状态归一 pending
    jr = req("PATCH", JAVA, f"/api/teacher-tasks/{tid}", admin, json={"status": "bogus"})
    check("teacher-tasks-流转-未知状态归pending",
          jr.status_code == 200 and jr.json().get("status") == "pending",
          f"status={jr.status_code} body={jr.text[:180]}")

    # 非法流转（任务2 先办结，再尝试 done → contacted）两侧 400 且文案一致
    req("PATCH", JAVA, f"/api/teacher-tasks/{tid2}", admin, json={"status": "done"})
    parity_detail("teacher-tasks-流转-非法done到contacted", "PATCH",
                  f"/api/teacher-tasks/{tid2}", admin, 400, json={"status": "contacted"})
    check("teacher-tasks-流转-非法不落库",
          mysql(f"SELECT status FROM teacher_tasks WHERE id={tid2}") == "DONE")

    # PATCH 字段更新
    upd = {
        "title": PREFIX + "改标题", "detail": "新详情",
        "due_at": (today + datetime.timedelta(days=5)).isoformat(),
        "remind_at": None, "student_id": sid, "priority": "low",
    }
    jr = req("PATCH", JAVA, f"/api/teacher-tasks/{tid}", admin, json=upd)
    up = jr.json() if jr.status_code == 200 else {}
    check("teacher-tasks-更新-字段",
          jr.status_code == 200 and up.get("title") == PREFIX + "改标题"
          and up.get("detail") == "新详情" and up.get("remind_at") is None
          and up.get("due_at") == upd["due_at"] and up.get("student_id") == sid
          and up.get("priority") == "low" and up.get("status") == "pending",
          f"status={jr.status_code} body={jr.text[:260]}")
    check("teacher-tasks-更新-落库",
          mysql(f"SELECT CONCAT_WS('|',title,detail,priority,due_at,IFNULL(remind_at,'NULL')) "
                f"FROM teacher_tasks WHERE id={tid}")
          == f"{PREFIX}改标题|新详情|LOW|{upd['due_at']}|NULL")

    # PATCH 显式清空可空字段（detail/student_id/remind_at/due_at 置 NULL）
    jr = req("PATCH", JAVA, f"/api/teacher-tasks/{tid}", admin,
             json={"detail": None, "student_id": None, "remind_at": None, "due_at": None})
    up = jr.json() if jr.status_code == 200 else {}
    check("teacher-tasks-更新-清空可空字段",
          jr.status_code == 200 and up.get("detail") is None and up.get("student_id") is None
          and up.get("student_name") == "" and up.get("remind_at") is None
          and up.get("due_at") is None,
          f"status={jr.status_code} body={jr.text[:240]}")
    check("teacher-tasks-更新-清空落库",
          mysql(f"SELECT CONCAT_WS('|',IFNULL(detail,'NULL'),IFNULL(student_id,'NULL'),"
                f"IFNULL(remind_at,'NULL'),IFNULL(due_at,'NULL')) FROM teacher_tasks WHERE id={tid}")
          == "NULL|NULL|NULL|NULL")

    # PATCH 非法优先级回落 mid
    jr = req("PATCH", JAVA, f"/api/teacher-tasks/{tid}", admin, json={"priority": "whatever"})
    check("teacher-tasks-更新-优先级回落mid",
          jr.status_code == 200 and jr.json().get("priority") == "mid"
          and mysql(f"SELECT priority FROM teacher_tasks WHERE id={tid}") == "MID",
          f"status={jr.status_code} body={jr.text[:160]}")

    # PATCH 边界校验
    parity_status("teacher-tasks-更新-title过长", "PATCH", f"/api/teacher-tasks/{tid}", admin, 422,
                  json={"title": "题" * 201})
    parity_status("teacher-tasks-更新-日期非法", "PATCH", f"/api/teacher-tasks/{tid}", admin, 422,
                  json={"due_at": "2026/01/01"})
    parity_detail("teacher-tasks-更新-不存在", "PATCH", "/api/teacher-tasks/999999", admin, 404,
                  json={"status": "pending"})

    # 非本人任务（teacher_id=2）不可见：PATCH / DELETE 均 404
    mysql(f"INSERT INTO teacher_tasks (teacher_id, source_type, student_id, title, status, priority, "
          f"created_at, updated_at) VALUES (2, 'MANUAL', {sid}, {q(PREFIX + '他人任务')}, "
          f"'PENDING', 'MID', NOW(), NOW())")
    other_id = int(mysql(f"SELECT id FROM teacher_tasks WHERE title={q(PREFIX + '他人任务')} LIMIT 1"))
    parity_detail("teacher-tasks-更新-他人任务404", "PATCH", f"/api/teacher-tasks/{other_id}",
                  admin, 404, json={"status": "contacted"})
    parity_detail("teacher-tasks-删除-他人任务404", "DELETE",
                  f"/api/teacher-tasks/{other_id}", admin, 404)

    # 删除任务2并验证 404
    jr = req("DELETE", JAVA, f"/api/teacher-tasks/{tid2}", admin)
    check("teacher-tasks-删除-响应",
          jr.status_code == 200 and jr.json() == {"message": "已删除"}
          and mysql(f"SELECT COUNT(*) FROM teacher_tasks WHERE id={tid2}") == "0",
          f"status={jr.status_code} body={jr.text[:160]}")
    parity_detail("teacher-tasks-删除-再删404", "DELETE", f"/api/teacher-tasks/{tid2}", admin, 404)

    # 删除任务1
    jr = req("DELETE", JAVA, f"/api/teacher-tasks/{tid}", admin)
    check("teacher-tasks-删除-任务1",
          jr.status_code == 200 and mysql(f"SELECT COUNT(*) FROM teacher_tasks WHERE id={tid}") == "0",
          f"status={jr.status_code}")
    parity_json("teacher-tasks-汇总-删除后", "/api/teacher-tasks/summary", admin)
    parity_json("teacher-tasks-列表-删除后", "/api/teacher-tasks", admin)


def test_dashboard_messages(admin: str, student: str) -> None:
    parity_json("dashboard-统计默认", "/api/admin/dashboard", admin)
    parity_json("dashboard-趋势默认", "/api/admin/dashboard/trends", admin)
    parity_json("dashboard-趋势7天", "/api/admin/dashboard/trends?days=7", admin)
    parity_json("dashboard-趋势90天", "/api/admin/dashboard/trends?days=90", admin)
    parity_json("dashboard-趋势下限截断", "/api/admin/dashboard/trends?days=1", admin)
    parity_json("dashboard-趋势上限截断", "/api/admin/dashboard/trends?days=120", admin)
    parity_status("dashboard-趋势非法days", "GET", "/api/admin/dashboard/trends?days=abc", admin, 422)

    jb = req("GET", JAVA, "/api/admin/dashboard", admin).json()
    check("dashboard-统计字段集",
          set(jb) == {"teacher_count", "admin_count", "student_count", "college_count",
                      "knowledge_count", "document_count", "student_gender_stats",
                      "teacher_gender_stats", "conversation_count", "message_count",
                      "college_stats", "teacher_college_stats", "crisis_stats",
                      "avg_response_time"}
          and jb.get("teacher_count") == 0
          and isinstance(jb.get("crisis_stats"), list)
          and jb.get("teacher_college_stats") == [],
          json.dumps(jb, ensure_ascii=False)[:240])
    tb = req("GET", JAVA, "/api/admin/dashboard/trends?days=7", admin).json()
    check("dashboard-趋势字段与长度",
          set(tb) == {"days", "dau", "messages", "tool_calls", "resource_views",
                      "checkins", "top_resources"}
          and len(tb["days"]) == 7 == len(tb["dau"]) == len(tb["messages"])
          and tb["days"][-1] == datetime.date.today().isoformat(),
          json.dumps({k: v for k, v in tb.items() if k != "top_resources"}, ensure_ascii=False)[:240])

    # 顶栏消息中心：基线
    parity_json("admin-messages-基线", "/api/admin/messages", admin)
    base = req("GET", JAVA, "/api/admin/messages", admin).json()
    base_counts = base.get("counts", {})

    # 造两条待办（密码重置申请 + 反馈）验证聚合与跳转链接
    stamp = int(time.time())
    uname = f"p10snap_{stamp}"
    sid = int(mysql("SELECT id FROM users WHERE username='2024001'"))
    mysql(f"INSERT INTO password_reset_requests (user_id, username, name, contact, reason, status, "
          f"created_at) VALUES ({sid}, {q(uname)}, '验收学生', '13800000001', "
          f"{q(PREFIX + '忘记密码')}, 'PENDING', NOW())")
    rid = int(mysql(f"SELECT id FROM password_reset_requests WHERE username={q(uname)} LIMIT 1"))
    mysql(f"INSERT INTO feedbacks (user_id, type, title, content, contact, status, created_at) "
          f"VALUES ({sid}, 'BUG', {q(PREFIX + '消息反馈')}, {q(PREFIX + '反馈内容详情')}, "
          f"'13800000001', 'PENDING', NOW())")
    fid = int(mysql(f"SELECT id FROM feedbacks WHERE title={q(PREFIX + '消息反馈')} LIMIT 1"))

    parity_json("admin-messages-含测试待办", "/api/admin/messages", admin)
    msg = req("GET", JAVA, "/api/admin/messages", admin).json()
    reset_item = next((it for it in msg.get("items", []) if it.get("id") == f"password-reset-{rid}"), None)
    fb_item = next((it for it in msg.get("items", []) if it.get("id") == f"feedback-{fid}"), None)
    sname = mysql("SELECT name FROM users WHERE username='2024001'")
    check("admin-messages-密码重置项",
          reset_item is not None and reset_item.get("kind") == "password_reset"
          and reset_item.get("level") == "important"
          and reset_item.get("title") == f"验收学生（{uname}）申请重置密码"
          and reset_item.get("content") == f"{PREFIX}忘记密码 · 联系方式 13800000001，请前往学生管理重置"
          and reset_item.get("link") == f"/admin/students?focus={uname}"
          and isinstance(reset_item.get("created_at"), str),
          json.dumps(reset_item, ensure_ascii=False))
    check("admin-messages-反馈项",
          fb_item is not None and fb_item.get("kind") == "feedback"
          and fb_item.get("level") == "normal"
          and fb_item.get("title") == f"用户反馈：{PREFIX}消息反馈"
          and fb_item.get("content") == f"{sname}：{PREFIX}反馈内容详情"
          and fb_item.get("link") == f"/admin/feedbacks?focus={fid}",
          json.dumps(fb_item, ensure_ascii=False))
    check("admin-messages-计数递增",
          msg.get("counts", {}).get("password_reset") == base_counts.get("password_reset", 0) + 1
          and msg.get("counts", {}).get("feedback") == base_counts.get("feedback", 0) + 1
          and msg.get("unread") == base.get("unread", 0) + 2,
          f"base={base.get('counts')} now={msg.get('counts')} unread={base.get('unread')}->{msg.get('unread')}")

    mysql(f"DELETE FROM password_reset_requests WHERE id={rid}")
    mysql(f"DELETE FROM feedbacks WHERE id={fid}")
    parity_json("admin-messages-清理后", "/api/admin/messages", admin)


def test_xique(admin: str) -> None:
    sid = int(mysql("SELECT id FROM users WHERE username='2024001'"))
    parity_json("xique-配置-初始空", "/api/admin/courses/xique/config", admin)
    parity_detail("xique-同步-未配置地址", "POST", "/api/admin/courses/sync/xique", admin, 400,
                  json={})

    parity_detail("xique-保存-地址协议非法", "POST", "/api/admin/courses/xique/config", admin, 400,
                  json={"root_url": "ftp://jwgl.example.edu.cn", "username": "u", "password": "p"})
    parity_detail("xique-保存-学号为空", "POST", "/api/admin/courses/xique/config", admin, 400,
                  json={"root_url": "https://jwgl.example.edu.cn/", "username": "   ",
                        "password": "p"})

    # Java 保存
    payload_a = {"root_url": " https://jwgl.example.edu.cn/// ", "username": " 2024001 ",
                 "password": "SecretP10A", "school_year": 2024, "term": 1}
    jr = req("POST", JAVA, "/api/admin/courses/xique/config", admin, json=payload_a)
    cfg = jr.json() if jr.status_code == 200 else {}
    check("xique-保存-响应",
          jr.status_code == 200 and cfg == {
              "configured": True, "root_url": "https://jwgl.example.edu.cn",
              "username": "2024001", "password_set": True, "school_year": 2024,
              "term": 1, "semester": "2024-2025-2", "hint": ""},
          f"status={jr.status_code} body={jr.text[:260]}")
    stored_a = mysql("SELECT value FROM system_settings WHERE `key`='xqe_password'")
    md5_a = hashlib.md5(b"SecretP10A").hexdigest()
    check("xique-保存-密码md5后加密",
          stored_a not in ("", "SecretP10A", md5_a) and len(stored_a) > 30
          and mysql("SELECT value FROM system_settings WHERE `key`='xqe_root_url'")
          == "https://jwgl.example.edu.cn"
          and mysql("SELECT value FROM system_settings WHERE `key`='xqe_school_year'") == "2024"
          and mysql("SELECT value FROM system_settings WHERE `key`='xqe_term'") == "1",
          f"stored_len={len(stored_a)}")
    parity_json("xique-配置-Java保存后", "/api/admin/courses/xique/config", admin)

    # Python 保存边界值（school_year=1999、term=5 应被忽略），再 Java 保存同一 payload 对拍响应
    payload_b = {"root_url": "https://jwgl2.example.edu.cn/", "username": "2024002",
                 "password": "SecretP10B", "school_year": 1999, "term": 5}
    pr = req("POST", PY, "/api/admin/courses/xique/config", admin, json=payload_b)
    pb = pr.json() if pr.status_code == 200 else {}
    check("xique-保存-边界忽略",
          pr.status_code == 200 and pb.get("root_url") == "https://jwgl2.example.edu.cn"
          and pb.get("username") == "2024002" and pb.get("password_set") is True
          and pb.get("school_year") == 2024 and pb.get("term") == 1
          and pb.get("semester") == "2024-2025-2" and pb.get("configured") is True,
          f"status={pr.status_code} body={pr.text[:240]}")
    jr = req("POST", JAVA, "/api/admin/courses/xique/config", admin, json=payload_b)
    check("xique-保存-Python与Java响应一致",
          jr.status_code == 200 and jr.json() == pb,
          f"java={jr.text[:240]} py={json.dumps(pb, ensure_ascii=False)[:240]}")
    stored_b = mysql("SELECT value FROM system_settings WHERE `key`='xqe_password'")
    md5_b = hashlib.md5(b"SecretP10B").hexdigest()
    check("xique-保存-重置密码为B密文",
          stored_b not in ("", "SecretP10B", md5_b) and stored_b != stored_a,
          f"stored_len={len(stored_b)}")
    parity_json("xique-配置-保存B后", "/api/admin/courses/xique/config", admin)

    # 同步缺失配置分支（通过直接增删设置项构造）
    set_setting("xqe_root_url", "https://jwgl.example.edu.cn")
    set_setting("xqe_username", "2024001")
    set_setting("xqe_school_year", "2024")
    set_setting("xqe_term", "1")
    set_setting("xqe_password", stored_b)
    del_setting("xqe_username")
    parity_detail("xique-同步-缺学号", "POST", "/api/admin/courses/sync/xique", admin, 400, json={})
    set_setting("xqe_username", "2024001")
    del_setting("xqe_school_year")
    parity_detail("xique-同步-缺学年", "POST", "/api/admin/courses/sync/xique", admin, 400, json={})
    set_setting("xqe_school_year", "2024")
    del_setting("xqe_password")
    parity_detail("xique-同步-缺密码", "POST", "/api/admin/courses/sync/xique", admin, 400, json={})
    set_setting("xqe_password", stored_b)

    # 网络不可达 → 两侧 502（detail 异常文案依赖底层库，只比状态码）
    parity_status("xique-同步-网络不可达502", "POST", "/api/admin/courses/sync/xique", admin, 502,
                  json={"root_url": "http://127.0.0.1:1", "username": "2024001",
                        "password": "whatever", "school_year": 2024, "term": 1})
    # 使用存储密文作为密码（不传 password）同样应进入网络分支；
    # 该请求会先解密 Python 保存的密文，验证 Java 侧解密链路
    parity_status("xique-同步-存储密文网络不可达502", "POST", "/api/admin/courses/sync/xique",
                  admin, 502,
                  json={"root_url": "http://127.0.0.1:1", "username": "2024001",
                        "school_year": 2024, "term": 1})


def test_wechat(admin: str) -> None:
    parity_json("wechat-信息-初始空", "/api/settings/wechat-mp/info", admin)
    parity_body("wechat-校验-空配置", "POST", "/api/settings/wechat-mp/verify", admin, {})
    parity_body("wechat-校验-仅appid", "POST", "/api/settings/wechat-mp/verify", admin,
                {"appid": "wx_test_only", "appsecret": ""})
    parity_body("wechat-校验-掩码回落空", "POST", "/api/settings/wechat-mp/verify", admin,
                {"appid": "wx****abcd", "appsecret": "****"})
    parity_body("wechat-部署-空配置", "POST", "/api/settings/wechat-mp/deploy", admin, {})
    parity_body("wechat-部署-空配置uploadfalse", "POST", "/api/settings/wechat-mp/deploy", admin,
                {"upload": False})

    # 部分配置：只有 appid + h5_url（缺 AppSecret）
    set_setting("wechat_mp_appid", "wx1234567890abcdef")
    set_setting("wechat_mp_h5_url", "https://m.mycc.edu.cn/p10")
    parity_json("wechat-信息-部分配置", "/api/settings/wechat-mp/info", admin)
    info = req("GET", JAVA, "/api/settings/wechat-mp/info", admin).json()
    check("wechat-信息-部分配置字段",
          info.get("appid_configured") is True and info.get("appsecret_configured") is False
          and info.get("h5_url_configured") is True and info.get("upload_key_configured") is False
          and info.get("appid") == "wx1234567890abcdef"
          and info.get("h5_url") == "https://m.mycc.edu.cn/p10"
          and info.get("node_available") is True and info.get("project_generated") is False
          and info.get("generated_at") is None,
          json.dumps(info, ensure_ascii=False))
    parity_body("wechat-校验-配置缺secret", "POST", "/api/settings/wechat-mp/verify", admin,
                {"appid": "wx****cdef", "appsecret": ""})
    parity_body("wechat-部署-缺AppSecret", "POST", "/api/settings/wechat-mp/deploy", admin, {})

    # 补齐 secret + upload_key（明文存储也可被两侧解密逻辑原样读取）
    set_setting("wechat_mp_appsecret", "p10_fake_secret_value")
    set_setting("wechat_mp_upload_key", "p10_fake_upload_key")
    parity_json("wechat-信息-完整配置", "/api/settings/wechat-mp/info", admin)

    # 完整配置下的真实微信校验：假凭据 → ok=false / errcode 40013（errmsg 含随机 rid，不比整串）
    jr = req("POST", JAVA, "/api/settings/wechat-mp/verify", admin, json={})
    pr = req("POST", PY, "/api/settings/wechat-mp/verify", admin, json={})
    jb = jr.json() if jr.status_code == 200 else {}
    pb = pr.json() if pr.status_code == 200 else {}
    prefix_hint = "AppID 无效，请核对小程序 AppID（errcode=40013, "
    check("wechat-校验-无效凭据40013",
          jr.status_code == 200 and pr.status_code == 200
          and jb.get("ok") is False and pb.get("ok") is False
          and jb.get("errcode") == 40013 and pb.get("errcode") == 40013
          and jb.get("expires_in") == 0 and pb.get("expires_in") == 0
          and (jb.get("hint") or "").startswith(prefix_hint)
          and (pb.get("hint") or "").startswith(prefix_hint),
          f"java={jr.status_code}/{json.dumps(jb, ensure_ascii=False)[:200]} "
          f"py={pr.status_code}/{json.dumps(pb, ensure_ascii=False)[:200]}")

    # 部署链路：配置读取 ok → 校验凭据 failed，停在第二步
    jr = req("POST", JAVA, "/api/settings/wechat-mp/deploy", admin, json={"upload": False})
    pr = req("POST", PY, "/api/settings/wechat-mp/deploy", admin, json={"upload": False})
    jb = jr.json() if jr.status_code == 200 else {}
    pb = pr.json() if pr.status_code == 200 else {}
    jsteps = jb.get("steps") or []
    psteps = pb.get("steps") or []
    ok_deploy = (jr.status_code == 200 and pr.status_code == 200
                 and jb.get("ok") is False and pb.get("ok") is False
                 and len(jsteps) == 2 == len(psteps)
                 and [s.get("key") for s in jsteps] == ["config", "verify"]
                 and [s.get("key") for s in psteps] == ["config", "verify"]
                 and [s.get("status") for s in jsteps] == ["ok", "failed"]
                 and [s.get("status") for s in psteps] == ["ok", "failed"]
                 and jsteps[0] == psteps[0] == {
                     "key": "config", "title": "读取配置", "status": "ok",
                     "message": "AppID=wx1234567890abcdef，H5=https://m.mycc.edu.cn/p10"}
                 and jsteps[1].get("title") == psteps[1].get("title") == "校验 AppID / AppSecret"
                 and (jsteps[1].get("message") or "").startswith(prefix_hint)
                 and (psteps[1].get("message") or "").startswith(prefix_hint))
    check("wechat-部署-凭据失败停在第二步", ok_deploy,
          f"java={jr.status_code}/{json.dumps(jb, ensure_ascii=False)[:240]} "
          f"py={pr.status_code}/{json.dumps(pb, ensure_ascii=False)[:240]}")


def test_system(admin: str) -> None:
    # 总览：忽略动态字段与服务/数据库差异后逐键对拍
    jr = req("GET", JAVA, "/api/admin/system/overview", admin)
    pr = req("GET", PY, "/api/admin/system/overview", admin)
    jb = jr.json() if jr.status_code == 200 else {}
    pb = pr.json() if pr.status_code == 200 else {}
    if jb and pb:
        # python 为各自运行环境版本号，跟随机房环境漂移，不参与对拍
        skip_svc = ("server_time", "started_at", "uptime_seconds", "python")
        jsvc = {k: v for k, v in jb.get("service", {}).items() if k not in skip_svc}
        psvc = {k: v for k, v in pb.get("service", {}).items() if k not in skip_svc}
        jdb = dict(jb.get("database", {}))
        pdb = dict(pb.get("database", {}))
        jdb.pop("table_counts", None)
        pdb.pop("table_counts", None)
        # 阶段五起 /api/agent-actions 按绞杀策略仅由 Python 承接，模块清单允许该 Python 独有前缀
        py_only = ("/api/agent-actions",)
        jmods = [m for m in jb.get("modules", []) if m.get("prefix") not in py_only]
        pmods = [m for m in pb.get("modules", []) if m.get("prefix") not in py_only]
        jcopy = {k: v for k, v in jb.items() if k not in ("service", "database", "modules")}
        pcopy = {k: v for k, v in pb.items() if k not in ("service", "database", "modules")}
        same = jsvc == psvc and jdb == pdb and jmods == pmods and jcopy == pcopy
        diff = ""
        if not same:
            diff = (f"service={jsvc==psvc} db={jdb==pdb} modules={jmods==pmods} "
                    f"other={jcopy==pcopy}")
        check("system-总览-结构对拍（忽略动态字段）",
              jr.status_code == 200 and pr.status_code == 200 and same,
              diff or f"java={jr.status_code} py={pr.status_code}")
        # 已知差异：Python table_counts 恒为空（双引号表名语法错误）；Java 返回真实计数
        jcounts = jb.get("database", {}).get("table_counts", {})
        pcounts = pb.get("database", {}).get("table_counts", {})
        expect_ok = pcounts == {} and "users" in jcounts and jcounts.get("users", 0) > 0
        monitor = ["users", "documents", "document_chunks", "knowledge_base",
                   "feed_sources", "external_feed_items", "conversations",
                   "conversation_messages", "ai_dialog_summaries", "notifications"]
        for table in monitor:
            actual = int(mysql(f"SELECT COUNT(*) FROM `{table}`"))
            if jcounts.get(table) != actual:
                expect_ok = False
        check("system-总览-数据库计数（Java真实计数/Python遗留空）",
              expect_ok and set(jcounts) <= set(monitor + ["feedback"]),
              f"java={json.dumps(jcounts, ensure_ascii=False)[:220]} py={pcounts}")
        check("system-总览-服务动态字段",
              re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?\+00:00",
                           jb.get("service", {}).get("server_time", "")) is not None
              and isinstance(jb.get("service", {}).get("uptime_seconds"), int)
              and isinstance(jb.get("service", {}).get("started_at"), str),
              json.dumps(jb.get("service"), ensure_ascii=False)[:220])
    else:
        check("system-总览-请求成功", False, f"java={jr.status_code} py={pr.status_code}")

    # 运行日志：尾部可能随时间变化，允许重试；结构/过滤语义单独校验
    parity_json("system-日志-尾部10", "/api/admin/system/logs?lines=10", admin, retries=3)
    parity_json("system-日志-尾部50", "/api/admin/system/logs?lines=50", admin, retries=3)
    parity_json("system-日志-等级过滤", "/api/admin/system/logs?lines=200&level=ERROR", admin,
                retries=3)
    parity_json("system-日志-关键词过滤", "/api/admin/system/logs?lines=200&q=zzz_no_such_key",
                admin, retries=3)
    parity_status("system-日志-lines非法", "GET", "/api/admin/system/logs?lines=abc", admin, 422)
    logs = req("GET", JAVA, "/api/admin/system/logs?lines=20&level=info", admin).json()
    check("system-日志-过滤语义与结构",
          set(logs) == {"lines", "path", "exists", "total"}
          and logs.get("exists") is True and isinstance(logs.get("total"), int)
          and 10 <= logs.get("total") <= 2000 and isinstance(logs.get("lines"), list)
          and all("info" in line.lower() for line in logs["lines"]),
          json.dumps({k: v for k, v in logs.items() if k != "lines"}, ensure_ascii=False)[:220])

    # 维护动作：非法 action / 空 body 两侧 400/422；reindex_knowledge 走确定性结果
    parity_detail("system-维护-不支持动作", "POST", "/api/admin/system/maintenance", admin, 400,
                  json={"action": "bogus"})
    parity_status("system-维护-空body", "POST", "/api/admin/system/maintenance", admin, 422,
                  json={})
    jb, pb = parity_body("system-维护-reindex_knowledge", "POST",
                         "/api/admin/system/maintenance", admin,
                         {"action": "reindex_knowledge"})
    check("system-维护-reindex_knowledge-结构",
          jb.get("action") == "reindex_knowledge" and set(jb.get("result", {}))
          == {"indexed", "skipped", "error"} and pb == jb,
          json.dumps(jb, ensure_ascii=False)[:220])

    # 备份：列表基线对拍
    parity_json("system-备份-列表基线", "/api/admin/system/backups", admin)
    base_names = backup_names()

    # 错误路径
    parity_detail("system-备份-下载-非法文件名", "GET", "/api/admin/system/backups/a.txt",
                  admin, 400)
    parity_detail("system-备份-下载-不存在", "GET", "/api/admin/system/backups/nope_p10.sql",
                  admin, 404)
    parity_detail("system-备份-删除-非法文件名", "DELETE", "/api/admin/system/backups/a.txt",
                  admin, 400)
    parity_detail("system-备份-删除-不存在", "DELETE",
                  "/api/admin/system/backups/nope_p10.sql", admin, 404)

    # Java 创建备份（真实 mysqldump）
    jr = req("POST", JAVA, "/api/admin/system/backup", admin)
    bk = jr.json() if jr.status_code == 200 else {}
    name = bk.get("name", "")
    if jr.status_code != 200 or not name:
        check("system-备份-创建", False, f"status={jr.status_code} body={jr.text[:260]}")
        return
    CREATED_BACKUPS.append(name)
    path = BACKUP_DIR / name
    size_ok = False
    head_ok = False
    if path.is_file():
        st = path.stat()
        size_ok = abs(bk.get("size_mb", -1) - round(st.st_size / 1024 / 1024, 2)) < 1e-9
        with path.open("rb") as fh:
            head = fh.read(64)
        head_ok = head.startswith(b"-- MySQL dump") or head.startswith(b"-- MariaDB dump")
    check("system-备份-创建",
          re.fullmatch(r"smart_campus_manual_\d{8}_\d{6}\.sql", name) is not None
          and isinstance(bk.get("size_mb"), (int, float)) and bk.get("size_mb") > 0
          and path.is_file() and size_ok and head_ok,
          f"body={bk} exists={path.is_file()} size_ok={size_ok} head_ok={head_ok}")

    # 列表包含新备份，两侧一致
    parity_json("system-备份-列表含新备份", "/api/admin/system/backups", admin)
    jlist = req("GET", JAVA, "/api/admin/system/backups", admin).json()
    hit = next((it for it in jlist if it.get("name") == name), None)
    check("system-备份-列表项字段",
          hit is not None and set(hit) == {"name", "size_mb", "created_at"}
          and hit.get("size_mb") == bk.get("size_mb")
          and re.fullmatch(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}", hit.get("created_at") or "")
          is not None,
          json.dumps(hit, ensure_ascii=False))

    # 审计日志落库
    audit = mysql(f"SELECT admin_id,detail_json FROM admin_audit_logs "
                  f"WHERE action='system.backup' AND target={q(name)} ORDER BY id DESC LIMIT 1")
    try:
        detail = json.loads(audit.split("\t")[1]) if audit else {}
    except Exception:
        detail = {}
    check("system-备份-审计落库",
          audit.startswith("1\t") and detail.get("size_mb") == bk.get("size_mb"),
          audit[:160])

    # 下载新备份：Java/Python 字节一致 + 响应头
    jr = req("GET", JAVA, f"/api/admin/system/backups/{quote(name)}", admin)
    pr = req("GET", PY, f"/api/admin/system/backups/{quote(name)}", admin)
    disk = path.read_bytes() if path.is_file() else b""
    check("system-备份-下载内容",
          jr.status_code == 200 and pr.status_code == 200
          and len(disk) > 1024 and jr.content == disk and pr.content == disk,
          f"java={jr.status_code}/{len(jr.content)} py={pr.status_code}/{len(pr.content)} "
          f"disk={len(disk)}")
    check("system-备份-下载响应头",
          "application/sql" in jr.headers.get("content-type", "")
          and "attachment" in jr.headers.get("content-disposition", "")
          and name in jr.headers.get("content-disposition", "")
          and "application/sql" in pr.headers.get("content-type", "")
          and "attachment" in pr.headers.get("content-disposition", ""),
          f"java ct={jr.headers.get('content-type')} cd={jr.headers.get('content-disposition')} "
          f"py ct={pr.headers.get('content-type')} cd={pr.headers.get('content-disposition')}")

    # 删除备份
    jr = req("DELETE", JAVA, f"/api/admin/system/backups/{name}", admin)
    check("system-备份-删除",
          jr.status_code == 200 and jr.json() == {"ok": True} and not path.exists(),
          f"status={jr.status_code} body={jr.text[:160]} exists={path.exists()}")
    if name in CREATED_BACKUPS:
        CREATED_BACKUPS.remove(name)
    audit_del = mysql(f"SELECT admin_id FROM admin_audit_logs "
                      f"WHERE action='system.backup_delete' AND target={q(name)} ORDER BY id DESC LIMIT 1")
    check("system-备份-删除审计", audit_del == "1", audit_del)
    parity_detail("system-备份-删除后再删404", "DELETE",
                  f"/api/admin/system/backups/{name}", admin, 404)
    check("system-备份-列表清理后恢复",
          backup_names() == base_names, f"before={base_names[:3]} after={backup_names()[:3]}")
    parity_json("system-备份-列表恢复后", "/api/admin/system/backups", admin)


def main() -> int:
    global SNAPSHOT, BASE_MAX_TASK, BASE_AUDIT_ID

    admin, admin_user = login(JAVA, "admin", "admin123")
    student_token, _ = login(JAVA, "2024001", "123456")
    check("logins", bool(admin and student_token))
    if not admin or not student_token:
        return 1

    SNAPSHOT = snapshot_settings()
    clear_settings()
    # 清理历史遗留的固定测试标记（不动真实业务数据）
    mysql(f"DELETE FROM teacher_tasks WHERE title LIKE {q(PREFIX + '%')}")
    mysql(f"DELETE FROM growth_records WHERE title LIKE {q('跟进办结 · ' + PREFIX + '%')}")
    scene_ids = [x for x in mysql(
        f"SELECT id FROM mentor_scenes WHERE `key`={q(MENTOR_KEY)} OR title LIKE {q(PREFIX + '%')}").split() if x]
    if scene_ids:
        joined = ",".join(scene_ids)
        mysql(f"DELETE FROM mentor_prompt_versions WHERE scene_id IN ({joined})")
        mysql(f"DELETE FROM mentor_scenes WHERE id IN ({joined})")
    mysql("DELETE FROM password_reset_requests WHERE username LIKE 'p10snap_%'")
    mysql(f"DELETE FROM feedbacks WHERE title LIKE {q(PREFIX + '%')}")

    BASE_MAX_TASK = int(mysql("SELECT IFNULL(MAX(id),0) FROM teacher_tasks"))
    BASE_AUDIT_ID = int(mysql("SELECT IFNULL(MAX(id),0) FROM admin_audit_logs"))

    try:
        test_auth(admin, student_token)
        test_butler(admin, student_token)
        test_mentor(admin, student_token)
        test_teacher_tasks(admin, student_token)
        test_dashboard_messages(admin, student_token)
        test_xique(admin)
        test_wechat(admin)
        test_system(admin)
    finally:
        cleanup()

    # 清理校验
    leftover = mysql(
        f"SELECT (SELECT COUNT(*) FROM teacher_tasks WHERE title LIKE {q(PREFIX + '%')})"
        f" + (SELECT COUNT(*) FROM growth_records WHERE title LIKE {q('跟进办结 · ' + PREFIX + '%')})"
        f" + (SELECT COUNT(*) FROM mentor_scenes WHERE `key`={q(MENTOR_KEY)} OR title LIKE {q(PREFIX + '%')})"
        f" + (SELECT COUNT(*) FROM password_reset_requests WHERE username LIKE 'p10snap_%')"
        f" + (SELECT COUNT(*) FROM feedbacks WHERE title LIKE {q(PREFIX + '%')})")
    check("清理-验收数据", leftover == "0", f"left={leftover}")
    check("清理-备份文件", all(not (BACKUP_DIR / n).exists() for n in CREATED_BACKUPS))
    restored = snapshot_settings()
    check("清理-系统设置恢复", restored == SNAPSHOT, "settings restored")

    passed = sum(1 for _, ok, _ in results if ok)
    print(f"\n===== P10 验收：{passed}/{len(results)} 通过 =====")
    for name, ok, detail in results:
        if not ok:
            print(f"FAIL {name} :: {detail}")
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
