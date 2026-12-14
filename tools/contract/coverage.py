"""合并 OpenAPI + 权限矩阵 + 前端调用清单，生成：
    contract/route-index.json     （每条路由：阶段/模块/鉴权/前端是否调用）
    docs/java/接口覆盖清单.md      （主链路范围与阶段归属，作为迁移验收依据）
"""
from __future__ import annotations

import json
import re
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CONTRACT = ROOT / "contract"
DOCS = ROOT / "docs" / "java"

PHASE_NAME = {
    "P0": "基座",
    "P1": "认证与用户",
    "P2": "AI 基座/知识库",
    "P3": "学业",
    "P4": "计划/成长/资源",
    "P5": "内容/公告/资讯",
    "P6": "社区/社交",
    "P7": "消息/实时",
    "P8": "服务/请假/审批/问卷",
    "P9": "关怀/危机/家校/情绪",
    "P10": "AI 完整/管理端收口",
    "LEGACY": "保留 Python",
    "DELETE": "删除",
}

# Python 模块 -> 迁移阶段（以 endpoint.__module__ 为准，避免被 admin 前缀误导）
MODULE_PHASE = {
    "app.main": "P0",
    "app.api.auth": "P1",
    "app.api.profile": "P1",
    "app.api.organization": "P1",
    "app.api.setting": "P1",
    "app.api.branding": "P1",
    "app.api.upload": "P1",
    "app.api.files": "P1",
    "app.api.admin.users": "P1",
    "app.api.admin.password_reset": "P1",
    "app.api.admin.org_scope": "P1",
    "app.api.agent": "P2",
    "app.api.knowledge": "P2",
    "app.api.admin.knowledge": "P2",
    "app.api.admin.agents": "P2",
    "app.api.academic": "P3",
    "app.api.curriculum": "P3",
    "app.api.grade_analysis": "P3",
    "app.api.academic_warning": "P3",
    "app.api.retake": "P3",
    "app.api.admin.courses": "P3",
    "app.api.admin.grades": "P3",
    "app.api.admin.curriculum": "P3",
    "app.api.plan": "P4",
    "app.api.growth": "P4",
    "app.api.portfolio": "P4",
    "app.api.badge": "P4",
    "app.api.study_room": "P4",
    "app.api.study_resource": "P4",
    "app.api.resources": "P4",
    "app.api.external_platform": "P4",
    "app.api.material": "P4",
    "app.api.admin.platforms": "P4",
    "app.api.announcement": "P5",
    "app.api.campus": "P5",
    "app.api.feeds": "P5",
    "app.api.lost_found": "P5",
    "app.api.feedback": "P5",
    "app.api.admin.feeds": "P5",
    "app.api.admin.contents": "P5",
    "app.api.admin.media_accounts": "P5",
    "app.api.admin.media_station": "P5",
    "app.api.admin.study_resources": "P4",
    "app.api.community": "P6",
    "app.api.social": "P6",
    "app.api.messages": "P7",
    "app.api.groups": "P7",
    "app.api.notification": "P7",
    "app.api.conversations": "P7",
    "app.api.realtime": "P7",
    "app.api.voice": "LEGACY",
    "app.api.service": "P8",
    "app.api.leave": "P8",
    "app.api.approval": "P8",
    "app.api.help_request": "P8",
    "app.api.peer_survey": "P8",
    "app.api.care_center": "P9",
    "app.api.care_record": "P9",
    "app.api.care_student": "P9",
    "app.api.care_psychology": "P9",
    "app.api.care_ai": "P9",
    "app.api.care_export": "P9",
    "app.api.crisis": "P9",
    "app.api.guardian": "P9",
    "app.api.emotions": "P9",
    "app.api.proactive": "P9",
    "app.api.butler": "P10",
    "app.api.mentor": "P10",
    "app.api.wechat_mp": "P10",
    "app.api.teacher_task": "P10",
    "app.api.admin.dashboard": "P10",
    "app.api.admin.system": "P10",
    "app.api.admin.messages": "P10",
    "app.api.admin.xique": "P10",
    "app.api.ml_training": "LEGACY",
    # 教师端残留（P0 用前端调用清单复核后决定是否删除）
    "app.api.teacher": "DELETE",
    "app.api.teacher_ai": "DELETE",
    "app.api.teacher_portfolio": "DELETE",
    "app.api.teacher_me": "DELETE",
    "app.api.teaching": "DELETE",
    "app.api.schedule_change": "DELETE",
    "app.api.admin.academic_warnings": "P3",
    "app.api.admin.retake_intents": "P3",
    "app.api.admin.exams": "P3",
    "app.api.admin.semesters": "P3",
    "app.api.admin.org": "P1",
    "app.api.admin.import_export": "P1",
}

PARAM_RE = re.compile(r"\{[^}]*\}")

# 个别接口虽然定义在教师路由文件里，但管理端学生详情页仍在调用，必须保留迁移
PATH_OVERRIDES = {
    "/api/teacher/students/{student_id}/insight": "P1",
}


def norm(path: str) -> str:
    p = PARAM_RE.sub("{}", path)
    if len(p) > 1:
        p = p.rstrip("/")
    return p


def split_segs(path: str) -> list[str]:
    return [s for s in path.strip("/").split("/") if s != ""]


def route_matches(route_path: str, call_path: str) -> bool:
    """按路径段匹配：路由里的 {param} 匹配任意单段，其余必须相等。"""
    rs = split_segs(route_path)
    cs = split_segs(call_path)
    if len(rs) != len(cs):
        return False
    for r, c in zip(rs, cs):
        if r.startswith("{") and r.endswith("}"):
            continue
        if r != c:
            return False
    return True


def phase_of(module: str, path: str) -> str:
    if path in PATH_OVERRIDES:
        return PATH_OVERRIDES[path]
    if module in MODULE_PHASE:
        return MODULE_PHASE[module]
    # 兜底：按种子路由文件前缀判断
    if module.startswith("app.api.admin."):
        sub = module.split(".")[-1]
        return MODULE_PHASE.get(f"app.api.admin.{sub}", "P10")
    return "P10"


def main() -> None:
    openapi = json.loads((CONTRACT / "openapi.json").read_text(encoding="utf-8"))
    auth = json.loads((CONTRACT / "auth-matrix.json").read_text(encoding="utf-8"))
    front = json.loads((CONTRACT / "frontend-calls.json").read_text(encoding="utf-8"))

    ops = {}
    for r in auth["routes"]:
        key = (r["method"], norm(r["path"]))
        ops[key] = dict(r, phase=phase_of(r["module"], r["path"]), used=False, used_by=[])

    # 补上 openapi 中存在但权限矩阵遗漏的 operation（理论应为 0）
    missing = []
    for path, methods in openapi["paths"].items():
        for m in methods:
            method = m.upper()
            if method == "PARAMETERS":
                continue
            key = (method, norm(path))
            if key not in ops:
                missing.append(f"{method} {path}")

    # 前端调用匹配
    unmatched = []
    front_routes = {}
    ops_by_method = defaultdict(list)
    for key, r in ops.items():
        ops_by_method[key[0]].append(r)

    def find_target(method: str, path: str):
        cands = ops_by_method.get(method, [])
        for r in cands:
            if route_matches(r["path"], path):
                return r
        return None

    for c in front["calls"]:
        method = c["method"]
        call_path = c["path"]
        # 模板串里拼接的查询串占位（如 /api/messages/ws${tokenParam}）还原成基础路径
        call_path = re.sub(r"(?<=[A-Za-z0-9])\{p\}", "", call_path)
        target = find_target(method, call_path)
        if target is None and method in ("GET", "POST"):
            alt = "POST" if method == "GET" else "GET"
            target = find_target(alt, call_path)
        if target is None:
            unmatched.append(c)
            continue
        target["used"] = True
        for f in c["files"]:
            if f not in target["used_by"]:
                target["used_by"].append(f)
        front_routes[(target["method"], norm(target["path"]))] = c

    # 写出 route-index.json
    index = {
        "generated_by": "tools/contract/coverage.py",
        "total_operations": len(ops),
        "operations": [
            {
                "method": r["method"],
                "path": r["path"],
                "phase": r["phase"],
                "module": r["module"],
                "auth": r["auth"],
                "roles": r["roles"],
                "used": r["used"],
                "used_by": r["used_by"],
            }
            for r in sorted(ops.values(), key=lambda x: (x["phase"], x["path"], x["method"]))
        ],
        "unmatched_frontend": unmatched,
        "openapi_missing_in_matrix": missing,
    }
    (CONTRACT / "route-index.json").write_text(
        json.dumps(index, ensure_ascii=False, indent=1), encoding="utf-8"
    )

    # 统计
    by_phase = defaultdict(lambda: {"total": 0, "used": 0, "modules": set(), "legacy_used": 0})
    for r in ops.values():
        b = by_phase[r["phase"]]
        b["total"] += 1
        b["used"] += 1 if r["used"] else 0
        b["modules"].add(r["module"].replace("app.api.", ""))
    for c in unmatched:
        pass

    # 教师残留使用情况
    teacher_used = [r for r in ops.values() if r["phase"] == "DELETE" and r["used"]]
    teacher_all = [r for r in ops.values() if r["phase"] == "DELETE"]

    # 生成 markdown
    lines = []
    lines.append("# Java 化接口覆盖清单（主链路范围）\n")
    lines.append("> 由 `tools/contract/coverage.py` 自动生成，勿手改。\n")
    lines.append(f"- 后端 operation 总数：**{len(ops)}**")
    lines.append(f"- 前端唯一调用（去重）：**{front['unique']}**，调用点：**{front['call_sites']}**")
    lines.append(f"- 前端调用未匹配到后端路由：**{len(unmatched)}**（见文末，需人工复核）")
    lines.append(f"- OpenAPI 有、权限矩阵无：**{len(missing)}**\n")
    lines.append("## 1. 阶段汇总\n")
    lines.append("| 阶段 | 名称 | 接口数 | 前端在用 | 涉及模块 |")
    lines.append("|---|---|---:|---:|---|")
    order = [f"P{i}" for i in range(11)] + ["LEGACY", "DELETE"]
    for ph in order:
        if ph not in by_phase:
            continue
        b = by_phase[ph]
        mods = "、".join(sorted(b["modules"]))[:200]
        lines.append(f"| {ph} | {PHASE_NAME.get(ph, '')} | {b['total']} | {b['used']} | {mods} |")
    lines.append("")
    lines.append("## 2. 教师端残留（DELETE 阶段）\n")
    lines.append(f"共 {len(teacher_all)} 条，其中前端仍在调用 **{len(teacher_used)}** 条：\n")
    if teacher_used:
        lines.append("| 方法 | 路径 | 模块 | 调用方 |")
        lines.append("|---|---|---|---|")
        for r in teacher_used:
            lines.append(
                f"| {r['method']} | `{r['path']}` | {r['module'].replace('app.api.', '')} | {'<br>'.join(r['used_by'][:3])} |"
            )
    else:
        lines.append("无（可安全删除）。")
    lines.append("")
    lines.append("## 3. 各阶段接口明细\n")
    for ph in order:
        items = [r for r in ops.values() if r["phase"] == ph]
        if not items:
            continue
        lines.append(f"### {ph} · {PHASE_NAME.get(ph, '')}（{len(items)} 条，前端在用 {sum(1 for x in items if x['used'])}）\n")
        lines.append("| 方法 | 路径 | 鉴权 | 角色 | 模块 | 前端在用 |")
        lines.append("|---|---|---|---|---|---|")
        for r in sorted(items, key=lambda x: (x["path"], x["method"])):
            roles = ",".join(r["roles"]) or "-"
            lines.append(
                f"| {r['method']} | `{r['path']}` | {r['auth']} | {roles} | {r['module'].replace('app.api.', '')} | {'✓' if r['used'] else ''} |"
            )
        lines.append("")
    lines.append("## 4. 前端调用未匹配（需人工复核）\n")
    if unmatched:
        lines.append("| 方法 | 路径 | 来源 |")
        lines.append("|---|---|---|")
        for c in sorted(unmatched, key=lambda x: x["path"]):
            lines.append(f"| {c['method']} | `{c['path']}` | {', '.join(c['files'][:2])} |")
    else:
        lines.append("无。")
    lines.append("")

    DOCS.mkdir(parents=True, exist_ok=True)
    (DOCS / "接口覆盖清单.md").write_text("\n".join(lines), encoding="utf-8")

    print(f"operations={len(ops)} used={sum(1 for r in ops.values() if r['used'])}")
    print(f"frontend unique={front['unique']} unmatched={len(unmatched)} missing_in_matrix={len(missing)}")
    print(f"teacher DELETE={len(teacher_all)} teacher_used_by_frontend={len(teacher_used)}")
    for ph in order:
        if ph in by_phase:
            b = by_phase[ph]
            print(f"  {ph:6s} total={b['total']:3d} used={b['used']:3d}")
    print("written", DOCS / "接口覆盖清单.md")


if __name__ == "__main__":
    main()
