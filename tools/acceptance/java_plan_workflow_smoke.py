"""个人计划改版契约冒烟：外部平台内置弹窗数据 + 工作流画布 CRUD / 推荐 / 转打卡 / 进度。

运行前需 Java(8081) + MySQL + Redis 已启动。
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(ROOT / "backend"))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import httpx  # noqa: E402
from java_p5b_smoke import JAVA, login  # noqa: E402

STUDENT = ("2024001", "123456")
results = []


def check(name: str, ok: bool, detail: str = ""):
    results.append((name, bool(ok), detail))
    print(("PASS " if ok else "FAIL ") + name)


def req(method: str, path: str, token: str, **kw):
    headers = kw.pop("headers", {})
    headers.setdefault("X-Requested-With", "XMLHttpRequest")
    headers["Authorization"] = f"Bearer {token}"
    with httpx.Client(trust_env=False, timeout=30) as c:
        return c.request(method, f"{JAVA}{path}", headers=headers, **kw)


def main():
    token, user = login(JAVA, *STUDENT)
    check("登录学生账号", bool(token), results)

    # 外部平台目录：内置弹窗与搜索依赖此数据
    r = req("GET", "/api/platforms", token)
    platforms = r.json() if r.status_code == 200 else []
    check("GET /api/platforms 返回平台列表", r.status_code == 200 and len(platforms) >= 10, results)
    check("平台含 deep_link / category / metrics", all(
        "deep_link" in p and "category" in p for p in platforms[:3]), results)
    r = req("GET", "/api/platforms/catalog", token)
    check("GET /api/platforms/catalog 返回目录", r.status_code == 200 and len(r.json().get("platforms", [])) > 0, results)

    # 计划列表 -> 选第一个计划做画布测试
    plans = req("GET", "/api/plan/plans", token).json()
    check("GET /api/plan/plans 非空", len(plans) > 0, results)
    pid = plans[0]["id"]

    g = req("GET", f"/api/plan/workflow?plan_id={pid}", token)
    check("GET /api/plan/workflow 200", g.status_code == 200, results)
    graph = g.json()
    for key in ("plan", "root", "nodes", "edges", "stats"):
        check(f"画布含 {key}", key in graph, results)
    check("画布根节点=最终工作节点", graph["root"]["plan_id"] == pid, results)
    check("画布节点统计一致", graph["stats"]["node_count"] == len(graph["nodes"]) + 1, results)
    if graph["nodes"]:
        n = graph["nodes"][0]
        for key in ("task_id", "title", "status", "pos_x", "pos_y", "recommended_platforms"):
            check(f"节点含 {key}", key in n, results)
        check("节点推荐学习平台非空", len(n["recommended_platforms"]) > 0, results)
        check("推荐平台含 deep_link", all("deep_link" in p for p in n["recommended_platforms"]), results)

        # 坐标保存
        r = req("POST", "/api/plan/workflow/nodes", token,
                json={"plan_id": pid, "nodes": [{"task_id": n["task_id"], "pos_x": 321, "pos_y": 234}]})
        check("POST /api/plan/workflow/nodes 200", r.status_code == 200 and r.json()["saved"] == 1, results)
        g2 = req("GET", f"/api/plan/workflow?plan_id={pid}", token).json()
        n2 = next(x for x in g2["nodes"] if x["task_id"] == n["task_id"])
        check("节点坐标持久化", n2["pos_x"] == 321 and n2["pos_y"] == 234, results)

        # 依赖边保存
        if len(graph["nodes"]) >= 2:
            tid2 = graph["nodes"][1]["task_id"]
            r = req("POST", "/api/plan/workflow/edges", token,
                    json={"plan_id": pid, "edges": [{"from_task_id": n["task_id"], "to_task_id": tid2}]})
            check("POST /api/plan/workflow/edges 200", r.status_code == 200 and r.json()["saved"] >= 0, results)
            g3 = req("GET", f"/api/plan/workflow?plan_id={pid}", token).json()
            check("依赖边可读回", {"from_task_id": n["task_id"], "to_task_id": tid2} in g3["edges"], results)

        # 总体进度调整（调整后恢复原值）
        orig = graph["root"]["done_rate"]
        r = req("POST", "/api/plan/workflow/progress", token, json={"plan_id": pid, "progress_pct": 40})
        check("POST /api/plan/workflow/progress 40%", r.status_code == 200 and r.json()["done_rate"] == 40, results)
        req("POST", "/api/plan/workflow/progress", token, json={"plan_id": pid, "progress_pct": orig})
        g4 = req("GET", f"/api/plan/workflow?plan_id={pid}", token).json()
        check("总体进度可恢复", g4["root"]["done_rate"] == orig, results)

    # 无权访问他人计划应 404
    r = req("GET", "/api/plan/workflow?plan_id=999999", token)
    check("不存在计划返回 404", r.status_code == 404, results)

    passed = sum(1 for _, ok, _ in results if ok)
    print(f"\n=== 个人计划工作流契约冒烟：{passed}/{len(results)} 通过 ===")
    for name, ok, detail in results:
        if not ok:
            print(f"  FAIL {name}: {detail}")
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    raise SystemExit(main())
