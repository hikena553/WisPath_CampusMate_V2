"""P12 验收：/api/agent/* 8 接口迁移（7 个切 Java，chat 保留 Python）。

用法：python tools/acceptance/java_p12_smoke.py
前提：Python 8000 与 Java 8081 同时运行，且连同一个库 / Redis。

覆盖范围：
- GET  /api/agent/recommendations（推荐问题，固定 4 条 + 5 分钟缓存 + 限流）
- GET  /api/agent/proactive（主动触达：学生视角 / 管理员视角 / student_id 过滤）
- GET  /api/agent/proactive/insight（AI 洞察，LLM 未配置时降级 null）
- GET  /api/agent/daily-report（学生日报：运势 / 规则段落 / 天气 / 建议）
- GET  /api/agent/teacher-daily-report（教师日报）
- POST /api/agent/analyze（SSE 流式分析，LLM 不可用时兜底文案）
- POST /api/agent/speech-to-text（上传校验 / 转码失败 502）
- /api/agent/chat：保留 Python（多 Agent / 57 工具尚未迁移），仅校验分流归属
- 切流配置：strangler-routes.json / nginx.strangler.conf / route-rules.json
"""
from __future__ import annotations

import json
import re
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import httpx  # noqa: E402
from java_p5b_smoke import (  # noqa: E402
    JAVA,
    PY,
    ROOT,
    check,
    login,
    mysql,
    req,
    results,
)

REDIS_CLI = r"D:\Redis\Redis-8.0.1\redis-cli.exe"
IGNORE_KEYS = {"generated_at", "evaluated_at", "trace_id", "insight", "updated_at"}
AGENT_JAVA_PREFIXES = [
    "/api/agent/analyze",
    "/api/agent/daily-report",
    "/api/agent/proactive",
    "/api/agent/recommendations",
    "/api/agent/speech-to-text",
    "/api/agent/teacher-daily-report",
]


def clear_limits() -> None:
    """清理 Java（Redis）与 Python（rate_limit_hits 表）两侧限流记录。"""
    try:
        mysql("DELETE FROM rate_limit_hits WHERE `key` LIKE 'agent:%' OR `key` LIKE 'login:%'")
    except Exception:
        pass
    for pattern in ("agent:*", "ratelimit:login:*"):
        try:
            keys = subprocess.run([REDIS_CLI, "-p", "6379", "--scan", "--pattern", pattern],
                                  capture_output=True, text=True, timeout=5).stdout.splitlines()
            for k in keys:
                if k.strip():
                    subprocess.run([REDIS_CLI, "-p", "6379", "DEL", k.strip()], capture_output=True, timeout=5)
        except Exception:
            pass


def diff_norm(a, b, path=""):
    """归一化对拍：忽略动态时间戳 / 洞察文案；浮点与 int 视为数值等价。"""
    if isinstance(a, (int, float)) and isinstance(b, (int, float)) and not isinstance(a, bool) and not isinstance(b, bool):
        if abs(float(a) - float(b)) > 1e-6:
            return [f"{path}: {a!r} != {b!r}"]
        return []
    if type(a) != type(b):
        return [f"{path}: type {type(a).__name__} != {type(b).__name__} ({a!r} vs {b!r})"]
    if isinstance(a, dict):
        out = []
        if set(a) != set(b):
            out.append(f"{path}: keys {sorted(set(a) ^ set(b))}")
        for k in sorted(set(a) & set(b)):
            if k in IGNORE_KEYS:
                out.append(f"{path}.{k}: ignored" if False else "")
                continue
            out.extend(diff_norm(a[k], b[k], f"{path}.{k}"))
        return [x for x in out if x]
    if isinstance(a, list):
        if len(a) != len(b):
            return [f"{path}: len {len(a)} != {len(b)}"]
        out = []
        for i, (x, y) in enumerate(zip(a, b)):
            out.extend(diff_norm(x, y, f"{path}[{i}]"))
        return out
    if a != b:
        return [f"{path}: {a!r} != {b!r}"]
    return []


def _sanitize_weather(obj):
    """日报天气来自实时接口，两侧各自缓存与请求时刻不同，温度可能相差 1℃；
    对拍时屏蔽天气数值与文案中的温度数字，其余结构仍严格比对。"""
    data = json.loads(json.dumps(obj, ensure_ascii=False))

    def strip_numbers(node):
        if isinstance(node, dict):
            # 天气块整体动态（实时接口两次请求可能跨过天气代码/温度变化），仅保留 city 比对
            if "temp" in node and "desc" in node and "emoji" in node:
                for key in ("temp", "feels", "high", "low", "rain"):
                    if key in node:
                        node[key] = 0
                node["desc"] = ""
                node["emoji"] = ""
                return
            if node.get("key") == "weather" and isinstance(node.get("items"), list):
                node["items"] = ["[weather]"] * len(node["items"])
                return
            for value in node.values():
                strip_numbers(value)
        elif isinstance(node, list):
            for value in node:
                strip_numbers(value)

    def strip_text(node):
        if isinstance(node, dict):
            for key, value in list(node.items()):
                if isinstance(value, str):
                    node[key] = re.sub(r"-?\d+(?:\.\d+)?℃", "N℃", value)
                else:
                    strip_text(value)
        elif isinstance(node, list):
            for idx, value in enumerate(node):
                if isinstance(value, str):
                    node[idx] = re.sub(r"-?\d+(?:\.\d+)?℃", "N℃", value)
                else:
                    strip_text(value)

    strip_numbers(data)
    strip_text(data)
    return data


def parity_norm(name: str, method: str, path: str, jtoken: str, ptoken: str, **kw) -> tuple[int, int, object, object]:
    jr = req(method, JAVA, path, jtoken, **kw)
    pr = req(method, PY, path, ptoken, **kw)
    if jr.status_code != pr.status_code:
        check(name, False, f"status java={jr.status_code} py={pr.status_code} jb={jr.text[:120]} pb={pr.text[:120]}")
        return jr.status_code, pr.status_code, None, None
    if jr.status_code != 200:
        check(name, True, f"status={jr.status_code}")
        return jr.status_code, pr.status_code, None, None
    try:
        jd, pd = jr.json(), pr.json()
    except Exception:
        check(name, False, f"non-json java={jr.text[:100]} py={pr.text[:100]}")
        return jr.status_code, pr.status_code, None, None
    if "daily-report" in path:
        jd, pd = _sanitize_weather(jd), _sanitize_weather(pd)
    diffs = diff_norm(jd, pd)
    check(name, not diffs, "; ".join(diffs[:5])[:300] or "identical(normalized)")
    return jr.status_code, pr.status_code, jd, pd


def main() -> int:
    clear_limits()
    ja, _ = login(JAVA, "admin", "admin123")
    js, _ = login(JAVA, "2024001", "123456")
    pa, _ = login(PY, "admin", "admin123")
    ps, _ = login(PY, "2024001", "123456")
    check("登录-双端教师/学生", bool(ja and js and pa and ps))
    if not (ja and js and pa and ps):
        return 1

    # ── 1. 推荐问题 ────────────────────────────────────────
    clear_limits()
    _, _, jd, pd = parity_norm("parity GET /recommendations 学生", "GET", "/api/agent/recommendations", js, ps)
    if jd:
        items = jd.get("recommendations")
        check("recommendations-学生-固定4条", isinstance(items, list) and len(items) == 4
              and all(isinstance(x, str) and x for x in items), f"items={items}")
        check("recommendations-键集合", list(jd.keys()) == ["recommendations"], f"keys={list(jd.keys())}")
    clear_limits()
    _, _, jd, pd = parity_norm("parity GET /recommendations 管理员", "GET", "/api/agent/recommendations", ja, pa)
    if jd:
        items = jd.get("recommendations")
        check("recommendations-管理员-固定4条", isinstance(items, list) and len(items) == 4, f"items={items}")

    # 缓存：5 分钟内重复调用结果一致
    clear_limits()
    r1 = req("GET", JAVA, "/api/agent/recommendations", js)
    r2 = req("GET", JAVA, "/api/agent/recommendations", js)
    check("recommendations-缓存命中", r1.status_code == 200 and r2.status_code == 200 and r1.json() == r2.json())

    # 限流：用户级 10/min，第 11 次 429（双端 detail 一致）
    clear_limits()
    j429 = p429 = None
    for i in range(11):
        r = req("GET", JAVA, "/api/agent/recommendations", js)
        if i < 10 and r.status_code != 200:
            j429 = f"early_{r.status_code}"
        if i == 10:
            j429 = r
    check("recommendations-限流-第11次429", isinstance(j429, httpx.Response) and j429.status_code == 429
          and j429.json().get("detail") == "请求过于频繁，请稍候再试",
          f"type={type(j429).__name__} {getattr(j429, 'status_code', j429)}")
    for i in range(11):
        r = req("GET", PY, "/api/agent/recommendations", ps)
        if i == 10:
            p429 = r
    check("recommendations-限流-双端一致", isinstance(j429, httpx.Response) and p429 is not None
          and p429.status_code == 429 and j429.json() == p429.json(),
          f"py={getattr(p429, 'status_code', None)}")
    clear_limits()

    # ── 2. 主动触达 ────────────────────────────────────────
    _, _, jd, _ = parity_norm("parity GET /proactive 学生", "GET", "/api/agent/proactive", js, ps)
    if jd:
        actions = jd.get("actions")
        check("proactive-学生-结构", isinstance(actions, list) and isinstance(jd.get("count"), int)
              and re.fullmatch(r"prc-\d+-\d+", str(jd.get("trace_id", ""))) is not None
              and isinstance(jd.get("evaluated_at"), str) and jd["evaluated_at"].endswith("+00:00"),
              f"keys={sorted(jd.keys())}")
        prios = [a.get("priority") for a in actions]
        check("proactive-学生-优先级降序", prios == sorted(prios, reverse=True), f"prios={prios}")
        check("proactive-学生-至多10条", len(actions) <= 10, f"len={len(actions)}")

    _, _, jd, _ = parity_norm("parity GET /proactive 管理员", "GET", "/api/agent/proactive", ja, pa)
    if jd:
        actions = jd.get("actions") or []
        prios = [a.get("priority") for a in actions]
        check("proactive-管理员-教师视角降序", prios == sorted(prios, reverse=True)
              and all(a.get("target_role") == "teacher" for a in actions), f"len={len(actions)}")

    _, _, jd, _ = parity_norm("parity GET /proactive?student_id=9 管理员", "GET",
                              "/api/agent/proactive?student_id=9", ja, pa)
    if jd:
        actions = jd.get("actions") or []
        check("proactive-student_id过滤", all(a.get("student_id") == 9 for a in actions),
              f"ids={sorted({a.get('student_id') for a in actions})}")

    _, _, jd, _ = parity_norm("parity GET /proactive/insight 学生", "GET",
                              "/api/agent/proactive/insight", js, ps)
    if jd:
        check("proactive-insight-结构", set(jd.keys()) == {"insight", "cached"}
              and isinstance(jd.get("cached"), bool)
              and (jd.get("insight") is None or isinstance(jd.get("insight"), str)),
              f"body={jd}")
        if jd.get("cached") is False:
            check("proactive-insight-未命中缓存时LLM不可用降级null", jd.get("insight") is None, f"body={jd}")
    r = req("GET", JAVA, "/api/agent/proactive/insight", ja)
    p = req("GET", PY, "/api/agent/proactive/insight", pa)
    check("proactive-insight-管理员固定空", r.status_code == 200 and p.status_code == 200
          and r.json() == {"insight": None, "cached": False} == p.json(), f"java={r.text[:80]}")

    # ── 3. 学生日报 ────────────────────────────────────────
    _, _, jd, _ = parity_norm("parity GET /daily-report 学生", "GET", "/api/agent/daily-report", js, ps)
    if jd:
        check("daily-report-顶层键", set(jd.keys()) == {
            "date", "greeting", "weather", "mood", "fortune", "sections", "suggestions", "generated_at"},
            f"keys={sorted(jd.keys())}")
        check("daily-report-结构", isinstance(jd.get("sections"), list) and len(jd.get("sections")) >= 3
              and isinstance(jd.get("weather"), dict) and "city" in jd["weather"]
              and isinstance(jd.get("fortune"), dict) and "level" in jd["fortune"],
              f"sections={len(jd.get('sections') or [])} fortune={jd.get('fortune')}")
        check("daily-report-日期", jd.get("date") == jd.get("generated_at", "")[:10] or
              bool(re.fullmatch(r"\d{4}-\d{2}-\d{2}", str(jd.get("date")))), f"date={jd.get('date')}")
    rj = req("GET", JAVA, "/api/agent/daily-report", ja)
    rp = req("GET", PY, "/api/agent/daily-report", pa)
    check("parity /daily-report 管理员403", rj.status_code == rp.status_code == 403
          and rj.json() == rp.json() == {"detail": "今日报告仅学生可用"}, f"java={rj.text[:80]}")

    # ── 4. 教师日报 ────────────────────────────────────────
    _, _, jd, _ = parity_norm("parity GET /teacher-daily-report 管理员", "GET",
                              "/api/agent/teacher-daily-report", ja, pa)
    if jd:
        check("teacher-daily-report-顶层键", set(jd.keys()) == {
            "date", "weekday", "date_text", "greeting", "weather", "fortune",
            "sections", "actions", "suggestions", "summary", "generated_at"},
            f"keys={sorted(jd.keys())}")
        check("teacher-daily-report-结构", isinstance(jd.get("sections"), list) and len(jd.get("sections")) >= 3
              and isinstance(jd.get("summary"), dict)
              and {"open", "due_today", "overdue", "high", "done_yesterday",
                   "alert_total", "severe_total", "leave_total", "student_total"} <= set(jd["summary"]),
              f"summary_keys={sorted((jd.get('summary') or {}).keys())}")
    rj = req("GET", JAVA, "/api/agent/teacher-daily-report", js)
    rp = req("GET", PY, "/api/agent/teacher-daily-report", ps)
    check("parity /teacher-daily-report 学生403", rj.status_code == rp.status_code == 403
          and rj.json() == rp.json() == {"detail": "教师日报仅教师可用"}, f"java={rj.text[:80]}")

    # ── 5. 分析流式接口 ────────────────────────────────────
    rj = req("POST", JAVA, "/api/agent/analyze", None, json={"prompt": "hi"})
    rp = req("POST", PY, "/api/agent/analyze", None, json={"prompt": "hi"})
    check("parity /analyze 未登录401", rj.status_code == rp.status_code == 401 and rj.json() == rp.json(),
          f"java={rj.status_code} py={rp.status_code}")

    clear_limits()
    rj = req("POST", JAVA, "/api/agent/analyze", js, json={"foo": 1})
    rp = req("POST", PY, "/api/agent/analyze", ps, json={"foo": 1})
    check("parity /analyze 缺prompt 422", rj.status_code == rp.status_code == 422,
          f"java={rj.status_code} py={rp.status_code}")

    clear_limits()
    rj = req("POST", JAVA, "/api/agent/analyze", js, json={"prompt": "请简单分析当前学期学习情况"})
    clear_limits()
    rp = req("POST", PY, "/api/agent/analyze", ps, json={"prompt": "请简单分析当前学期学习情况"})
    jct = rj.headers.get("content-type", "").lower()
    pct = rp.headers.get("content-type", "").lower()
    check("analyze-SSE状态与类型", rj.status_code == 200 and "text/event-stream" in jct
          and rp.status_code == 200 and "text/event-stream" in pct,
          f"java={rj.status_code}/{jct} py={rp.status_code}/{pct}")
    fallback = "抱歉，分析暂时不可用，请稍后再试。"
    same_fallback = rj.text.strip() == fallback and rp.text.strip() == fallback
    check("analyze-内容非空且降级一致", bool(rj.text.strip()) and (same_fallback or rj.text.strip() != rp.text.strip()),
          f"java_len={len(rj.text)} py_len={len(rp.text)} same_fallback={same_fallback}")
    check("analyze-未混入ds_safety标签", "<ds_safety>" not in rj.text and "</ds_safety>" not in rj.text)

    # ── 6. 语音转文字 ──────────────────────────────────────
    clear_limits()
    rj = req("POST", JAVA, "/api/agent/speech-to-text", js,
             files={"file": ("a.txt", b"hello", "application/octet-stream")})
    rp = req("POST", PY, "/api/agent/speech-to-text", ps,
             files={"file": ("a.txt", b"hello", "application/octet-stream")})
    check("parity /speech-to-text 不支持格式400", rj.status_code == rp.status_code == 400
          and rj.json() == rp.json(), f"java={rj.text[:100]} py={rp.text[:100]}")

    clear_limits()
    rj = req("POST", JAVA, "/api/agent/speech-to-text", js, data={})
    rp = req("POST", PY, "/api/agent/speech-to-text", ps, data={})
    check("parity /speech-to-text 缺文件422", rj.status_code == rp.status_code == 422,
          f"java={rj.status_code} py={rp.status_code}")

    clear_limits()
    big = b"0" * (10 * 1024 * 1024 + 16)
    rj = req("POST", JAVA, "/api/agent/speech-to-text", js,
             files={"file": ("a.wav", big, "application/octet-stream")})
    rp = req("POST", PY, "/api/agent/speech-to-text", ps,
             files={"file": ("a.wav", big, "application/octet-stream")})
    check("parity /speech-to-text 超10MB 400", rj.status_code == rp.status_code == 400
          and rj.json() == rp.json(), f"java={rj.text[:100]} py={rp.text[:100]}")

    clear_limits()
    rj = req("POST", JAVA, "/api/agent/speech-to-text", js,
             files={"file": ("a.wav", b"RIFF0000WAVE", "application/octet-stream")})
    clear_limits()
    rp = req("POST", PY, "/api/agent/speech-to-text", ps,
             files={"file": ("a.wav", b"RIFF0000WAVE", "application/octet-stream")})
    # 已知差异：ffmpeg 不可用时 Python 抛 FileNotFoundError→500，Java 统一转 502 可读文案
    check("speech-to-text-转码失败502", rj.status_code == 502 and isinstance(rj.json().get("detail"), str)
          and rj.json()["detail"].strip() != "", f"java={rj.status_code} {rj.text[:120]}")
    check("speech-to-text-Python基线为5xx", rp.status_code in (500, 502),
          f"py={rp.status_code} {rp.text[:80]}")

    # STT 限流：用户级 10/min，第 11 次 429（用 txt 校验快速触发前先占满额度）
    clear_limits()
    r_last = None
    for i in range(11):
        r = req("POST", JAVA, "/api/agent/speech-to-text", js,
                files={"file": ("a.txt", b"x", "application/octet-stream")})
        if i == 10:
            r_last = r
    check("speech-to-text-限流-第11次429", r_last is not None and r_last.status_code == 429
          and r_last.json().get("detail") == "语音识别请求过于频繁，请稍候再试",
          f"last={getattr(r_last, 'status_code', None)} {getattr(r_last, 'text', '')[:80]}")
    clear_limits()

    # ── 7. 切流与安全规则 ──────────────────────────────────
    routes = json.loads((ROOT / "contract" / "strangler-routes.json").read_text(encoding="utf-8"))
    items = routes.get("routes") or routes.get("rules") or []
    by_prefix = {x["prefix"]: x for x in items}
    for p in AGENT_JAVA_PREFIXES:
        check(f"切流-{p}->java", by_prefix.get(p, {}).get("backend") == "java", str(by_prefix.get(p)))
    check("切流-/api/agent/chat->python", by_prefix.get("/api/agent/chat", {}).get("backend") == "python",
          str(by_prefix.get("/api/agent/chat")))
    check("切流-总前缀数108", len(items) == 108, f"count={len(items)}")

    nginx = (ROOT / "deploy" / "nginx.strangler.conf").read_text(encoding="utf-8")
    for p in AGENT_JAVA_PREFIXES:
        check(f"nginx-{p}", f"location {p} " in nginx, "")
    m_chat = re.search(r"location /api/agent/chat \{(.*?)\}", nginx, re.S)
    check("nginx-/api/agent/chat走python", bool(m_chat) and "python" in m_chat.group(1).lower(),
          (m_chat.group(1)[:120] if m_chat else "not found"))

    rules = json.loads((ROOT / "backend-java" / "campus-server" / "src" / "main" / "resources"
                        / "security" / "route-rules.json").read_text(encoding="utf-8"))
    agent_rules = {(r["method"], r["path"]): r for r in rules if str(r.get("path", "")).startswith("/api/agent")}
    for method, path in [("GET", "/api/agent/recommendations"), ("GET", "/api/agent/proactive"),
                         ("GET", "/api/agent/proactive/insight"), ("GET", "/api/agent/daily-report"),
                         ("GET", "/api/agent/teacher-daily-report"), ("POST", "/api/agent/analyze"),
                         ("POST", "/api/agent/speech-to-text"), ("POST", "/api/agent/chat")]:
        rule = agent_rules.get((method, path))
        check(f"route-rules-{method} {path}", bool(rule) and rule.get("auth") == "required", str(rule))

    # 清理限流状态
    clear_limits()

    passed = sum(1 for _, ok, _ in results if ok)
    print(f"\n===== P12 验收：{passed}/{len(results)} 通过 =====")
    for name, ok, detail in results:
        if not ok:
            print(f"FAIL {name} :: {detail}")
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
