"""由 route-index.json 生成：
   1. backend-java/.../resources/security/route-rules.json  —— Spring Security 鉴权矩阵
   2. contract/strangler-routes.json                      —— 绞杀式分流前缀表（Vite/Nginx 唯一来源）

用法：<python> tools/contract/gen_routes.py
当前已切到 Java 的阶段来自 contract/strangler-state.json（默认空 → 全部 Python）。
"""
from __future__ import annotations

import json
import re
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CONTRACT = ROOT / "contract"
STATE = CONTRACT / "strangler-state.json"
JAVA_RULES = (
    ROOT
    / "backend-java"
    / "campus-server"
    / "src"
    / "main"
    / "resources"
    / "security"
    / "route-rules.json"
)
OUT_ROUTES = CONTRACT / "strangler-routes.json"
NGINX_OUT = ROOT / "deploy" / "nginx.strangler.conf"


def spring_pattern(path: str) -> str:
    # FastAPI 的 /uploads/{path:path} → Spring 的 /uploads/{*path}
    p = re.sub(r"\{([^}:]+):path\}", r"{*\1}", path)
    # 其他类型转换器 {id:int} → {id}
    p = re.sub(r"\{([^}:]+):[^}]+\}", r"{\1}", p)
    return p


def literal_count(path: str) -> int:
    return sum(1 for s in path.strip("/").split("/") if s and not s.startswith("{"))


def build_security_rules(ops: list[dict]) -> list[dict]:
    rules = []
    for r in ops:
        if r["phase"] in ("DELETE", "LEGACY"):
            continue
        rule = {
            "method": r["method"],
            "path": spring_pattern(r["path"]),
            "auth": r["auth"],
            "roles": r["roles"],
        }
        rules.append(rule)
        # WebSocket 在 Spring Security 眼里就是一次 HTTP GET 握手；
        # 不补这条会被同路径的 /{id} GET 规则拦成 401（FastAPI 侧 WS 路由独立匹配）。
        if r["method"] == "WS":
            rules.append({**rule, "method": "GET"})
    # Java 侧新增（Python 没有）的管理端路由：仅管理员可访问（服务商管理等）
    extra_admin_prefixes = ["/api/admin/ai/**", "/api/admin/career/**", "/api/admin/schools/**", "/api/admin/enterprises/**"]
    for method in ("GET", "POST", "PUT", "PATCH", "DELETE"):
        for path in extra_admin_prefixes:
            rules.append({"method": method, "path": path, "auth": "required", "roles": ["admin"]})
    # 阶段三 Java 新增：公开学校目录 + 企业端工作台
    rules.append({"method": "GET", "path": "/api/schools", "auth": "none", "roles": []})
    for method in ("GET", "POST", "PUT", "PATCH", "DELETE"):
        rules.append({"method": method, "path": "/api/enterprise/**", "auth": "required",
                      "roles": ["enterprise", "admin"]})
    # 更具体的字面量路径优先匹配（如 /api/admin/students/export 先于 /api/admin/students/{id}）
    rules.sort(key=lambda x: (-literal_count(x["path"]), -len(x["path"]), x["path"], x["method"]))
    return rules


def _in_prefix(path: str, prefix: str) -> bool:
    return path == prefix or path.startswith(prefix.rstrip("/") + "/")


def build_strangler_routes(ops: list[dict], java_phases: set[str], java_prefixes: list[str], python_prefixes: list[str] | None = None) -> list[dict]:
    candidates = [r for r in ops if r["phase"] not in ("DELETE", "LEGACY")]
    py_explicit = list(python_prefixes or [])

    def split_segs(path: str) -> list[str]:
        return [s for s in path.strip("/").split("/") if s]

    result: dict[str, dict] = {}

    def recurse(items: list[dict], depth: int) -> None:
        groups: dict[str, list[dict]] = defaultdict(list)
        max_depth = max(len(split_segs(i["path"])) for i in items)
        if depth > max_depth:
            # 兜底：同一路径组
            for it in items:
                result[it["path"]] = {
                    "prefix": it["path"],
                    "phase": it["phase"],
                    "backend": "java" if it["phase"] in java_phases else "python",
                    "count": 1,
                }
            return
        for r in items:
            segs = split_segs(r["path"])
            key = "/" + "/".join(segs[: min(depth, len(segs))])
            groups[key].append(r)
        for key, members in groups.items():
            phases = {m["phase"] for m in members}
            if len(phases) == 1:
                phase = next(iter(phases))
                result[key] = {
                    "prefix": key,
                    "phase": phase,
                    "backend": "java" if phase in java_phases else "python",
                    "count": len(members),
                }
            else:
                recurse(members, depth + 1)

    recurse(candidates, 2)

    # 试点覆盖：允许把单个/一组前缀单独切到 Java（P1 未全部完成时先切已实现的接口）
    for p in java_prefixes:
        matched = [r for r in candidates if r["path"] == p or r["path"].startswith(p.rstrip("/") + "/")]
        # 允许 Java 新增（Python 没有）的路由前缀：即使没有匹配的 legacy operation 也登记到 Java
        result[p] = {
            "prefix": p,
            "phase": "PILOT" if matched else "CUSTOM",
            "backend": "java",
            "count": len(matched),
        }

    # Python 保留覆盖：即使该阶段已切 Java，这些前缀仍固定走 Python（如 /api/settings/tts/test）
    for p in py_explicit:
        matched = [r for r in candidates if r["path"] == p or r["path"].startswith(p.rstrip("/") + "/")]
        if matched:
            result[p] = {
                "prefix": p,
                "phase": matched[0]["phase"],
                "backend": "python",
                "count": len(matched),
            }

    def sort_key(item: dict):
        segs = split_segs(item["prefix"])
        literal = sum(1 for s in segs if not s.startswith("{"))
        return (-literal, -len(segs), item["prefix"])

    def prefix_matches(path: str, prefix: str) -> bool:
        if "{" not in prefix:
            return _in_prefix(path, prefix)
        return re.match(regex_of_prefix(prefix), path) is not None

    # 前缀顺序：字面量多、层级深的在前，便于 Vite/Nginx/正则按顺序匹配
    ordered = sorted(result.values(), key=sort_key)

    # 去掉永远不会命中的自动分组（已被更具体前缀遮蔽，例如 P10 切流后残留的
    # /api/admin/courses/sync、/api/admin/courses/xique、/api/mentor 等 Python 分组）；
    # 显式登记的前缀（含 Java 新增路由 /api/admin/ai）始终保留。
    explicit = set(java_prefixes) | set(py_explicit)
    winners: set[str] = set()
    for op in candidates:
        for r in ordered:
            if prefix_matches(op["path"], r["prefix"]):
                winners.add(r["prefix"])
                break
    return [r for r in ordered if r["prefix"] in explicit or r["prefix"] in winners]


def regex_of_prefix(prefix: str) -> str:
    """把含 {param} 的前缀转成正则（Nginx/Vite 通用）。"""
    segs = []
    for s in prefix.strip("/").split("/"):
        if s.startswith("{") and s.endswith("}"):
            segs.append("[^/]+")
        else:
            segs.append(re.escape(s))
    return "^/" + "/".join(segs) + "(/|$)"


def write_nginx_conf(routes: list[dict], out: Path) -> None:
    """生成 Nginx 分流片段（include 进 server 块）：Java 前缀优先，其余回 Python。"""
    lines = [
        "# @generated by tools/contract/gen_routes.py —— 勿手改",
        "# 用法：在 nginx.conf 的 server{} 中 `include /etc/nginx/strangler.conf;`",
        "# 并在 http{} 中定义 upstream python_backend / java_backend。",
        "",
    ]
    # 所有显式前缀（含 Python 覆盖项）按最具体优先输出；剩余走末尾 /api/ 回落
    for r in routes:
        prefix = r["prefix"]
        upstream = "java_backend" if r["backend"] == "java" else "python_backend"
        if "{" in prefix:
            lines.append(f"location ~ {regex_of_prefix(prefix)} {{")
        else:
            lines.append(f"location {prefix} {{")
        lines.append(f"    proxy_pass http://{upstream};")
        lines.append("    proxy_http_version 1.1;")
        lines.append("    proxy_set_header Host $host;")
        lines.append("    proxy_set_header X-Real-IP $remote_addr;")
        lines.append("    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;")
        lines.append("    proxy_set_header X-Forwarded-Proto $scheme;")
        lines.append("    proxy_set_header Upgrade $http_upgrade;")
        lines.append("    proxy_set_header Connection $connection_upgrade;")
        lines.append("    proxy_read_timeout 600s;")
        lines.append("}")
        lines.append("")
    lines.append("# 默认回落到 Python 兼容后端")
    lines.append("location /api/ {")
    lines.append("    proxy_pass http://python_backend;")
    lines.append("    proxy_http_version 1.1;")
    lines.append("    proxy_set_header Host $host;")
    lines.append("    proxy_set_header X-Real-IP $remote_addr;")
    lines.append("    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;")
    lines.append("    proxy_set_header Upgrade $http_upgrade;")
    lines.append("    proxy_set_header Connection $connection_upgrade;")
    lines.append("    proxy_read_timeout 600s;")
    lines.append("}")
    lines.append("location /uploads/ {")
    lines.append("    proxy_pass http://python_backend;")
    lines.append("    proxy_set_header Host $host;")
    lines.append("}")
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main() -> None:
    idx = json.loads((CONTRACT / "route-index.json").read_text(encoding="utf-8"))
    ops = idx["operations"]

    rules = build_security_rules(ops)
    JAVA_RULES.parent.mkdir(parents=True, exist_ok=True)
    JAVA_RULES.write_text(json.dumps(rules, ensure_ascii=False, indent=1), encoding="utf-8")

    java_phases: set[str] = set()
    java_prefixes: list[str] = []
    python_prefixes: list[str] = []
    if STATE.exists():
        state = json.loads(STATE.read_text(encoding="utf-8"))
        java_phases = set(state.get("java_phases", []))
        java_prefixes = list(state.get("java_prefixes", []))
        python_prefixes = list(state.get("python_prefixes", []))
    routes = build_strangler_routes(ops, java_phases, java_prefixes, python_prefixes)
    OUT_ROUTES.write_text(
        json.dumps(
            {
                "generated_by": "tools/contract/gen_routes.py",
                "java_phases": sorted(java_phases),
                "java_prefixes": java_prefixes,
                "python_prefixes": python_prefixes,
                "routes": routes,
            },
            ensure_ascii=False,
            indent=1,
        ),
        encoding="utf-8",
    )
    write_nginx_conf(routes, NGINX_OUT)

    print(f"security rules: {len(rules)} -> {JAVA_RULES}")
    by_phase: dict[str, int] = defaultdict(int)
    for r in routes:
        by_phase[r["phase"]] += 1
    print(f"strangler prefixes: {len(routes)} java_phases={sorted(java_phases)} pilot={len(java_prefixes)}")
    print("prefixes by phase:", dict(sorted(by_phase.items())))
    java_cnt = sum(1 for r in routes if r["backend"] == "java")
    print(f"java prefixes={java_cnt} python prefixes={len(routes) - java_cnt}")
    print("nginx:", NGINX_OUT)


if __name__ == "__main__":
    main()
