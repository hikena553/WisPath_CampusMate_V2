"""从运行态 FastAPI 路由表提取鉴权矩阵（contract/auth-matrix.json）。

用法（backend 目录下，使用项目 Python 环境）：
    python ../tools/contract/extract_auth.py

输出每条路由的：
    method / path / auth(none|optional|required) / roles([student,admin]) / module / endpoint
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

BACKEND = Path(__file__).resolve().parents[2] / "backend"
OUT = Path(__file__).resolve().parents[2] / "contract" / "auth-matrix.json"

sys.path.insert(0, str(BACKEND))


def _dependency_names(dependant, acc: list) -> None:
    for sub in dependant.dependencies:
        fn = sub.call
        acc.append(fn)
        _dependency_names(sub, acc)


def _roles_of(fn) -> list[str]:
    """require_role 返回的 role_checker 闭包持有 roles 元组。"""
    roles: list[str] = []
    closure = getattr(fn, "__closure__", None) or ()
    for cell in closure:
        try:
            value = cell.cell_contents
        except ValueError:
            continue
        if isinstance(value, tuple):
            for item in value:
                v = getattr(item, "value", None)
                if isinstance(v, str):
                    roles.append(v)
    return roles


def extract() -> dict:
    from app.main import app  # noqa: E402
    from fastapi.routing import APIRoute, APIWebSocketRoute  # noqa: E402

    routes = []

    def collect(r, method_list, dependant):
        fns: list = []
        _dependency_names(dependant, fns)
        qualnames = [getattr(f, "__qualname__", "") for f in fns]
        names = [getattr(f, "__name__", "") for f in fns]
        auth = "none"
        roles: list[str] = []
        if "get_current_user" in names or any("role_checker" in q for q in qualnames):
            auth = "required"
        elif "get_optional_user" in names:
            auth = "optional"
        for f in fns:
            if "role_checker" in getattr(f, "__qualname__", ""):
                roles.extend(_roles_of(f))
        endpoint = r.endpoint
        module = getattr(endpoint, "__module__", "")
        for method in method_list:
            routes.append(
                {
                    "method": method,
                    "path": r.path,
                    "auth": auth,
                    "roles": sorted(set(roles)),
                    "module": module,
                    "endpoint": getattr(endpoint, "__qualname__", r.name),
                }
            )

    for r in app.routes:
        if isinstance(r, APIRoute):
            collect(r, sorted(r.methods or []), r.dependant)
        elif isinstance(r, APIWebSocketRoute):
            collect(r, ["WS"], r.dependant)

    routes.sort(key=lambda x: (x["path"], x["method"]))
    return {"generated_by": "tools/contract/extract_auth.py", "routes": routes}


def main() -> None:
    data = extract()
    routes = data["routes"]
    by_auth: dict[str, int] = {}
    by_module: dict[str, int] = {}
    by_surface: dict[str, int] = {}
    for r in routes:
        by_auth[r["auth"]] = by_auth.get(r["auth"], 0) + 1
        by_module[r["module"]] = by_module.get(r["module"], 0) + 1
        parts = r["path"].strip("/").split("/")
        key = "/".join(parts[:2]) if parts and parts[0] == "api" else (parts[0] if parts else "")
        if len(parts) >= 3 and parts[0] == "api" and parts[1] == "admin":
            key = "/api/admin/" + parts[2]
        by_surface[key] = by_surface.get(key, 0) + 1

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    summary = {
        "routes": len(routes),
        "by_auth": by_auth,
        "by_module": dict(sorted(by_module.items(), key=lambda kv: -kv[1])),
        "by_surface": dict(sorted(by_surface.items(), key=lambda kv: -kv[1])),
    }
    (OUT.parent / "auth-matrix.summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=1), encoding="utf-8"
    )
    print(f"routes={len(routes)} auth={by_auth}")
    print(f"modules={len(by_module)} surfaces={len(by_surface)}")
    print("written", OUT)


if __name__ == "__main__":
    main()
