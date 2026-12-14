"""P2 验收：知识库/管理端 Agent/服务商管理（类 ccswitch）对拍与冒烟。

用法：<python> tools/acceptance/java_p2_smoke.py
前置：Python :8000、Java :8081、Redis、MySQL 已启动。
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

results: list[tuple[str, bool, str]] = []


def check(name: str, cond: bool, detail: str = "") -> None:
    results.append((name, cond, detail))
    print(("PASS " if cond else "FAIL ") + name + (f" :: {detail}" if detail else ""))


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
        return None
    return r.json()["access_token"]


def req(method: str, base: str, path: str, token: str | None = None, **kw):
    headers = kw.pop("headers", {})
    headers.setdefault("X-Requested-With", "XMLHttpRequest")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    return httpx.request(method, f"{base}{path}", headers=headers, timeout=60, **kw)


DYN_KEYS = {"created_at", "updated_at", "generated_at", "elapsed_ms", "trace_id", "timestamp"}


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

    admin = login(JAVA, "admin", "admin123")
    student = login(JAVA, "2024001", "123456")
    check("logins", bool(admin and student))
    if not admin or not student:
        return 1

    # ==================== 1. 响应结构对拍 ====================
    pairs = [
        ("GET", "/api/admin/knowledge?page=1&page_size=5", admin),
        ("GET", "/api/admin/knowledge/documents", admin),
        ("GET", "/api/admin/knowledge/source-stats", admin),
        ("GET", "/api/admin/knowledge/index-status", admin),
        ("GET", "/api/admin/knowledge/embedding-config", admin),
        ("GET", "/api/admin/agents", admin),
        ("GET", "/api/admin/agents/master/versions", admin),
        ("GET", "/api/admin/agent-runs?days=7&limit=5", admin),
        ("GET", "/api/admin/agent-runs/page?days=7&page=1&page_size=5", admin),
    ]
    for method, path, token in pairs:
        jr = req(method, JAVA, path, token)
        pr = req(method, PY, path, token)
        if jr.status_code != pr.status_code:
            check(f"parity {path}", False, f"status java={jr.status_code} py={pr.status_code} body={jr.text[:120]}")
            continue
        try:
            jb, pb = jr.json(), pr.json()
        except Exception:
            check(f"parity {path}", True, f"status={jr.status_code}")
            continue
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

    # /api/knowledge/search 结构（结果依赖向量服务，仅校验顶层结构）
    jr = req("GET", JAVA, "/api/knowledge/search?q=选课&limit=3", student)
    pr = req("GET", PY, "/api/knowledge/search?q=选课&limit=3", student)
    jb, pb = jr.json() if jr.status_code == 200 else {}, pr.json() if pr.status_code == 200 else {}
    ok = (jr.status_code == pr.status_code == 200 and set(jb.keys()) == set(pb.keys())
          and set(jb.get("meta", {}).keys()) == set(pb.get("meta", {}).keys()))
    check("parity /api/knowledge/search", ok,
          f"java={jr.status_code} py={pr.status_code} keys={sorted(jb.keys())} meta_diff={set(jb.get('meta', {})) ^ set(pb.get('meta', {}))}")

    # ==================== 2. 权限边界（新管理端接口） ====================
    r = req("GET", JAVA, "/api/admin/ai/providers", student)
    check("student blocked from admin/ai 403", r.status_code == 403 and r.json().get("detail") == "权限不足",
          f"{r.status_code} {r.text[:80]}")
    r = req("GET", JAVA, "/api/admin/ai/providers")
    check("anonymous blocked admin/ai 401", r.status_code == 401, f"{r.status_code}")

    # ==================== 3. 服务商配置 CRUD / 路由（类 ccswitch） ====================
    suffix = uuid.uuid4().hex[:6]
    pname = f"冒烟服务商{suffix}"
    r = req("POST", JAVA, "/api/admin/ai/providers", admin, json={
        "name": pname, "protocol": "OPENAI_COMPATIBLE", "base_url": "http://127.0.0.1:9/v1",
        "api_key": "sk-smoke-12345678", "chat_model": "smoke-model", "embedding_model": "smoke-embed",
        "enabled": False,
    })
    ok = r.status_code == 200 and r.json().get("name") == pname and r.json().get("has_api_key") is True
    check("provider create", ok, f"{r.status_code} {r.text[:160]}")
    pid = r.json().get("id") if ok else None
    if pid:
        masked = r.json().get("api_key_masked", "")
        check("provider key masked", "****" in masked and "sk-smoke-12345678" not in masked, masked)
        # duplicate name
        r2 = req("POST", JAVA, "/api/admin/ai/providers", admin, json={"name": pname, "base_url": "http://x"})
        check("provider duplicate name 400", r2.status_code == 400 and r2.json().get("detail") == "配置档名称已存在",
              f"{r2.status_code} {r2.text[:80]}")
        # update keeps key when blank
        r = req("PUT", JAVA, f"/api/admin/ai/providers/{pid}", admin, json={
            "name": pname, "protocol": "OPENAI_COMPATIBLE", "base_url": "http://127.0.0.1:9/v1",
            "api_key": "", "chat_model": "smoke-model-v2", "embedding_model": "smoke-embed", "enabled": False,
        })
        check("provider update keeps key", r.status_code == 200 and r.json().get("has_api_key") is True
              and r.json().get("chat_model") == "smoke-model-v2", f"{r.status_code} {r.text[:140]}")
        # test connectivity (invalid host -> ok false gracefully)
        r = req("POST", JAVA, f"/api/admin/ai/providers/{pid}/test", admin, json={})
        ok = r.status_code == 200 and r.json().get("ok") is False and "latency_ms" in r.json()
        check("provider test fails gracefully", ok, f"{r.status_code} {r.text[:140]}")
        # activate CHAT route
        r = req("POST", JAVA, f"/api/admin/ai/providers/{pid}/activate", admin, json={"capability": "CHAT"})
        ok = r.status_code == 200 and r.json().get("CHAT", {}).get("profile_id") == pid
        check("provider activate CHAT route", ok, f"{r.status_code} {r.text[:200]}")
        # list shows capabilities
        lst = req("GET", JAVA, "/api/admin/ai/providers", admin).json()
        me = next((x for x in lst if x["id"] == pid), {})
        check("provider list shows CHAT capability", "CHAT" in (me.get("capabilities") or []), str(me.get("capabilities")))
        # routes update reset CHAT to null -> fallback legacy
        r = req("PUT", JAVA, "/api/admin/ai/routes", admin, json={"routes": {"CHAT": None}})
        chat_route = (r.json() or {}).get("CHAT", {}) if r.status_code == 200 else {}
        check("routes reset CHAT to legacy", r.status_code == 200 and chat_route.get("source") == "legacy",
              f"{r.status_code} {chat_route}")
        # delete
        r = req("DELETE", JAVA, f"/api/admin/ai/providers/{pid}", admin)
        check("provider delete", r.status_code == 200 and r.json().get("ok") is True, f"{r.status_code}")

    # ==================== 4. 知识库问答对 CRUD ====================
    marker = f"冒烟问答{suffix}"
    r = req("POST", JAVA, "/api/admin/knowledge", admin, json={
        "category": "冒烟测试", "question": f"{marker}的问题", "answer": "这是答案", "tags": "smoke,java",
    })
    ok = r.status_code == 200 and r.json().get("question") == f"{marker}的问题"
    check("knowledge create QA", ok, f"{r.status_code} {r.text[:120]}")
    item_id = r.json().get("id") if ok else None
    if item_id:
        r = req("GET", JAVA, f"/api/admin/knowledge?search={marker}&page=1&page_size=10", admin)
        check("knowledge search find QA", r.status_code == 200 and r.json().get("total") == 1, f"{r.status_code} {r.text[:100]}")
        r = req("PUT", JAVA, f"/api/admin/knowledge/{item_id}", admin, json={"answer": "更新后的答案"})
        check("knowledge update QA", r.status_code == 200 and r.json().get("answer") == "更新后的答案", f"{r.status_code}")
        r = req("GET", JAVA, "/api/knowledge/search", student, params={"q": marker, "limit": 5})
        jb = r.json() if r.status_code == 200 else {}
        check("public knowledge search hits QA", r.status_code == 200 and jb.get("count", 0) >= 1
              and any(x.get("type") == "qa" for x in jb.get("results", [])), f"{r.status_code} {str(jb)[:160]}")
        r = req("DELETE", JAVA, f"/api/admin/knowledge/{item_id}", admin)
        check("knowledge delete QA", r.status_code == 200 and r.json().get("message") == "删除成功", f"{r.status_code}")

    # ==================== 5. 文档上传 / 分块 / 删除 ====================
    doc_text = ("绵小城冒烟测试文档。" * 60) + "\n" + ("第二段内容用于测试分块与检索。" * 80)
    r = req("POST", JAVA, "/api/admin/knowledge/upload", admin,
            files={"file": (f"smoke_{suffix}.txt", doc_text.encode("utf-8"), "text/plain")})
    ok = r.status_code == 200 and r.json().get("message") == "上传成功" and r.json().get("chunk_count", 0) >= 1
    check("knowledge upload txt", ok, f"{r.status_code} {r.text[:160]}")
    doc_id = r.json().get("document_id") if ok else None
    if doc_id:
        r = req("GET", JAVA, f"/api/admin/knowledge/documents/{doc_id}/chunks?page=1&page_size=24", admin)
        jb = r.json() if r.status_code == 200 else {}
        chunks = jb.get("items", [])
        check("document chunks list", r.status_code == 200 and jb.get("total", 0) >= 1 and chunks,
              f"{r.status_code} total={jb.get('total')}")
        if chunks:
            cid = chunks[0]["id"]
            r = req("PUT", JAVA, f"/api/admin/knowledge/chunks/{cid}", admin, json={"content": "修改后的分块内容"})
            check("update chunk clears index", r.status_code == 200 and r.json().get("ok") is True, f"{r.status_code}")
            r = req("GET", JAVA, f"/api/admin/knowledge/documents/{doc_id}/chunks?page=1&page_size=2", admin)
            first = (r.json().get("items") or [{}])[0]
            check("chunk reindexed state false after edit", first.get("indexed") is False or first.get("content") != "修改后的分块内容",
                  str(first)[:120])
        r = req("POST", JAVA, "/api/admin/knowledge/reindex", admin)
        ok = r.status_code == 200 and "indexed" in r.json() and "message" in r.json()
        check("reindex endpoint responds", ok, f"{r.status_code} {r.text[:160]}")
        r = req("DELETE", JAVA, f"/api/admin/knowledge/documents/{doc_id}", admin)
        check("delete document", r.status_code == 200 and r.json().get("message") == "删除成功", f"{r.status_code}")
    r = req("POST", JAVA, "/api/admin/knowledge/upload", admin,
            files={"file": ("bad.exe", b"MZ", "application/octet-stream")})
    check("upload unsupported ext 400", r.status_code == 400 and "仅支持" in r.json().get("detail", ""), f"{r.status_code}")

    # 索引/来源统计
    r = req("GET", JAVA, "/api/admin/knowledge/index-status", admin)
    jb = r.json() if r.status_code == 200 else {}
    check("index-status keys", r.status_code == 200 and {"segmenter", "embedding_model", "qa_count", "document_count",
                                                         "total_chunks", "indexed_chunks", "index_coverage"} <= set(jb.keys()),
          f"{r.status_code} {sorted(jb.keys())[:10]}")
    r = req("GET", JAVA, "/api/admin/knowledge/source-stats", admin)
    jb = r.json() if r.status_code == 200 else {}
    check("source-stats keys", r.status_code == 200 and {"total", "file_count", "url_count"} <= set(jb.keys()), str(jb))

    # ==================== 6. 管理端 Agent CRUD / 版本回滚 ====================
    code = f"smoke_{suffix}"
    r = req("POST", JAVA, "/api/admin/agents", admin, json={
        "code": code, "name": "冒烟Agent", "description": "smoke", "system_prompt": "第一版提示词",
        "tools_json": "[\"query_grades\"]", "trigger_keywords": "冒烟,测试", "temperature": 0.6, "max_tokens": 1024,
    })
    ok = r.status_code == 201 and r.json().get("code") == code and r.json().get("is_builtin") is False and r.json().get("sort_order") == 5
    check("agent create (201, sort auto)", ok, f"{r.status_code} {r.text[:180]}")
    if ok:
        r2 = req("POST", JAVA, "/api/admin/agents", admin, json={"code": code, "name": "x", "system_prompt": "x"})
        check("agent duplicate code 409", r2.status_code == 409 and r2.json().get("detail") == "Agent Key 已存在", f"{r2.status_code}")
        # update prompt -> v2
        r = req("PUT", JAVA, f"/api/admin/agents/{code}", admin, json={"system_prompt": "第二版提示词", "model": "smoke-m"})
        check("agent update prompt", r.status_code == 200 and r.json().get("system_prompt") == "第二版提示词"
              and r.json().get("model") == "smoke-m", f"{r.status_code} {r.text[:140]}")
        r = req("GET", JAVA, f"/api/admin/agents/{code}/versions", admin)
        versions = r.json() if r.status_code == 200 else []
        check("agent versions has 2", r.status_code == 200 and len(versions) >= 2 and versions[0].get("version") == 2,
              f"{r.status_code} versions={[v.get('version') for v in versions]}")
        if versions:
            v1 = next((v for v in versions if v.get("version") == 1), versions[-1])
            r = req("POST", JAVA, f"/api/admin/agents/{code}/rollback/{v1['version']}", admin)
            check("agent rollback", r.status_code == 200 and r.json().get("system_prompt") == "第一版提示词", f"{r.status_code} {r.text[:120]}")
        r = req("DELETE", JAVA, f"/api/admin/agents/{code}", admin)
        check("agent delete custom", r.status_code == 200 and r.json().get("ok") is True, f"{r.status_code}")
        r = req("DELETE", JAVA, "/api/admin/agents/master", admin)
        check("builtin agent cannot delete", r.status_code == 400 and "内置" in r.json().get("detail", ""), f"{r.status_code}")

    # ==================== 7. 清理上传文档文件（已在删除文档时清理） ====================
    doc_file = ROOT / "backend" / "uploads" / "documents" / f"smoke_{suffix}.txt"
    doc_file.unlink(missing_ok=True)

    fails = [x for x in results if not x[1]]
    print(f"\n{len(results) - len(fails)}/{len(results)} checks passed")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
