"""P12b 验收：LLM / ASR 正常路径与降级路径的双端对拍（依赖本地 mock 上游）。

用法：
  1) 启动 mock：      python tools/contract/mock_llm_server.py --port 8099
  2) 把数据库 system_settings.llm_base_url 临时改为
     http://127.0.0.1:8099/compatible-mode/v1（测试完改回去），并重启 Python / Java
     使双端进程的 PATH 能找到 ffmpeg；Python 进程还需 LLM_BASE_URL 指向同一地址
     （语音原生接口根地址由 .env 推导）。
  3) python tools/acceptance/java_p12b_llm_stt_smoke.py

注意：日报（10 分钟）与洞察（30 分钟）按「用户 + 事实指纹」缓存，且每个用户在同一模式下
只测一次，因此**每次运行前应重启双端**以清空进程内缓存，否则会命中上一轮缓存导致断言失败。
覆盖范围：
- POST /api/agent/speech-to-text：mp3 / webm / 44.1kHz 立体声 WAV 三种输入，
  双端均须转码为 16kHz 单声道 PCM WAV 后再送上游；上游 400 / 401 / 500 的文案与状态码
- GET  /api/agent/daily-report：LLM 改写段落覆盖规则段落、非法段落过滤、条数截断、空标题回退
- GET  /api/agent/teacher-daily-report：同上（教师四段）
- GET  /api/agent/proactive/insight：LLM 洞察文本、引号剥离、二次请求命中缓存
- POST /api/agent/analyze：流式输出、<ds_safety> 标签跨 token 剥离、请求参数
- 降级：LLM 返回非 JSON / 上游 500 / 上游 401 时双端回退规则文案或兜底文案
- 提示词对拍：analyze system prompt 与日报 prompt 双端逐字比较
"""
from __future__ import annotations

import math
import os
import struct
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import httpx  # noqa: E402
from java_p12_smoke import clear_limits, parity_norm  # noqa: E402
from java_p5b_smoke import JAVA, PY, check, login, mysql, req, results  # noqa: E402

MOCK = os.environ.get("LLM_MOCK_URL", "http://127.0.0.1:8099").rstrip("/")
PROMPT_DIR = Path(os.environ.get("LLM_MOCK_PROMPT_DIR", str(Path(__file__).resolve().parents[2] / "logs" / "p12b" / "prompts")))
MOCK_BASE_URL = MOCK + "/compatible-mode/v1"

ASR_TEXT = "今天天气不错，我准备去图书馆复习高数。"
INSIGHT_TEXT = "LLM洞察：先把临近的考试复习拆成 25 分钟的小块，再处理逾期任务。"
ANALYZE_TEXT = "这是流式分析结果：先复习高数，再整理笔记。"
FALLBACK_TEXT = "抱歉，分析暂时不可用，请稍后再试。"
STUDENT_KEYS = ["review", "today", "task", "mood", "weather", "achievement"]
TEACHER_KEYS = ["review", "today", "student", "plan"]

mc = httpx.Client(trust_env=False, timeout=15)


def ctl(**kw) -> None:
    mc.post(MOCK + "/__ctl", json=kw).raise_for_status()


def reset_log() -> None:
    mc.post(MOCK + "/__reset").raise_for_status()


def mock_log() -> list[dict]:
    mc.get(MOCK + "/__log").raise_for_status()
    return mc.get(MOCK + "/__log").json()


def make_audio(tmp: Path) -> dict[str, bytes]:
    """生成 1 秒 44.1kHz 立体声正弦波，并用 ffmpeg 转出 mp3 / webm 两种容器。"""
    sr = 44100
    src = tmp / "src44k.wav"
    with wave.open(str(src), "wb") as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(sr)
        frames = bytearray()
        for i in range(sr):
            v = int(12000 * math.sin(2 * math.pi * 440 * i / sr))
            frames += struct.pack("<hh", v, v)
        w.writeframes(bytes(frames))
    mp3, webm = tmp / "t.mp3", tmp / "t.webm"
    for out, extra in ((mp3, ["-c:a", "libmp3lame", "-b:a", "64k"]), (webm, ["-c:a", "libopus"])):
        subprocess.run(["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-i", str(src), *extra, str(out)],
                       check=True, timeout=60)
    return {"voice.mp3": mp3.read_bytes(), "voice.webm": webm.read_bytes(), "voice.wav": src.read_bytes()}


def stt(base: str, token: str, filename: str, content: bytes):
    return req("POST", base, "/api/agent/speech-to-text", token, files={"file": (filename, content, "application/octet-stream")})


def check_wav(entries: list[dict], label: str) -> None:
    ok = len(entries) == 2
    check(f"{label}-双端各发出1次上游请求", ok, f"n={len(entries)}")
    for e in entries:
        w = e.get("wav") or {}
        good = (w.get("riff") is True and w.get("fmt") == 1 and w.get("rate") == 16000
                and w.get("channels") == 1 and w.get("bits") == 16 and 900 <= (w.get("duration_ms") or 0) <= 1100)
        check(f"{label}-上游收到16kHz单声道PCM({e['auth'][:10]})", bool(good), f"wav={w}")
        check(f"{label}-上游请求参数", e.get("model") == "qwen-audio-3.0-asr-flash"
              and e.get("parameters") == {"format": "wav", "sample_rate": 16000}
              and e.get("data_uri_prefix") == "data:audio/wav;base64"
              and str(e.get("auth", "")).startswith("Bearer "), f"model={e.get('model')} params={e.get('parameters')}")


def llm_entries(kind: str) -> list[dict]:
    return [e for e in mock_log() if e.get("kind") == kind]


def check_llm_request(kind: str, *, stream: bool, temperature, max_tokens, roles: list[str], label: str) -> None:
    es = llm_entries(kind)
    check(f"{label}-双端各调用1次LLM", len(es) == 2, f"n={len(es)}")
    for e in es:
        good = (e.get("stream") is stream and abs(float(e.get("temperature")) - temperature) < 1e-9
                and e.get("max_tokens") == max_tokens and e.get("roles") == roles)
        check(f"{label}-LLM请求参数", bool(good),
              f"stream={e.get('stream')} temp={e.get('temperature')} max={e.get('max_tokens')} roles={e.get('roles')}")
    models = {e.get("model") for e in es}
    check(f"{label}-双端model一致", len(models) == 1, f"models={models}")


def sections_of(report: dict) -> dict[str, dict]:
    return {s["key"]: s for s in report.get("sections", [])}


def has_llm(report: dict) -> bool:
    return any("LLM:" in i for s in report.get("sections", []) for i in s.get("items", []))


def latest_prompt_pairs(suffix: str) -> list[tuple[Path, Path]]:
    files = sorted(PROMPT_DIR.glob(f"*-{suffix}.txt")) if PROMPT_DIR.exists() else []
    return [(files[i], files[i + 1]) for i in range(0, len(files) - 1, 2)]


def compare_prompt(suffix: str, label: str) -> None:
    pairs = latest_prompt_pairs(suffix)
    if not pairs:
        check(f"{label}-提示词落盘", False, f"未找到 *-{suffix}.txt 于 {PROMPT_DIR}")
        return
    a, b = pairs[-1]
    ta, tb = a.read_text(encoding="utf-8"), b.read_text(encoding="utf-8")
    same = ta == tb
    detail = "identical"
    if not same:
        la, lb = ta.splitlines(), tb.splitlines()
        diffs = [f"L{i + 1}: {x!r} != {y!r}" for i, (x, y) in enumerate(zip(la, lb)) if x != y][:4]
        detail = f"len {len(ta)} vs {len(tb)}; lines {len(la)} vs {len(lb)}; " + "; ".join(diffs)[:400]
    check(f"{label}-双端提示词逐字一致", same, detail)


def main() -> int:
    try:
        mc.get(MOCK + "/__log").raise_for_status()
    except Exception as e:
        print(f"mock 上游不可达：{MOCK} ({e})；请先启动 tools/contract/mock_llm_server.py")
        return 2
    db_url = (mysql("SELECT value FROM system_settings WHERE `key`='llm_base_url'") or "").strip()
    check("前置-数据库 llm_base_url 指向 mock", MOCK_BASE_URL in db_url, f"db={db_url!r}")
    if MOCK_BASE_URL not in db_url:
        print("请先把 system_settings.llm_base_url 临时改为 " + MOCK_BASE_URL + " 并重启双端")
        return 2

    clear_limits()
    js, _ = login(JAVA, "2024001", "123456")
    ps, _ = login(PY, "2024001", "123456")
    ja, _ = login(JAVA, "admin", "admin123")
    pa, _ = login(PY, "admin", "admin123")
    j2, _ = login(JAVA, "2024002", "123456")
    p2, _ = login(PY, "2024002", "123456")
    j3, _ = login(JAVA, "2024003", "123456")
    p3, _ = login(PY, "2024003", "123456")
    j4, _ = login(JAVA, "2024004", "123456")
    p4, _ = login(PY, "2024004", "123456")
    check("登录-学生/管理员/第二至第四学生", all([js, ps, ja, pa, j2, p2, j3, p3, j4, p4]))
    if not (js and ps and ja and pa):
        return 1

    with tempfile.TemporaryDirectory() as td:
        audio = make_audio(Path(td))

        # ── 1. 语音转文字：成功链路 ─────────────────────────────
        for label, (fname, content) in {"STT-mp3": ("voice.mp3", audio["voice.mp3"]),
                                        "STT-webm": ("voice.webm", audio["voice.webm"]),
                                        "STT-44.1k立体声wav": ("voice.wav", audio["voice.wav"])}.items():
            ctl(asr_status=200, asr_text=ASR_TEXT)
            reset_log()
            clear_limits()
            jr, pr = stt(JAVA, js, fname, content), stt(PY, ps, fname, content)
            check(f"{label}-双端200且文本一致", jr.status_code == pr.status_code == 200
                  and jr.json().get("text") == pr.json().get("text") == ASR_TEXT,
                  f"java={jr.status_code} {jr.text[:80]} py={pr.status_code} {pr.text[:80]}")
            check_wav([e for e in mock_log() if e.get("kind") == "asr"], label)

        # ── 2. 语音转文字：上游异常 ─────────────────────────────
        for status, text in ((400, "没有识别到语音内容，请靠近麦克风完整说一句再试"),
                             (401, "语音识别服务暂时不可用（401）"),
                             (500, "语音识别服务暂时不可用（500）")):
            ctl(asr_status=status)
            clear_limits()
            jr, pr = stt(JAVA, js, "voice.mp3", audio["voice.mp3"]), stt(PY, ps, "voice.mp3", audio["voice.mp3"])
            check(f"STT-上游{status}-双端502且文案一致", jr.status_code == pr.status_code == 502
                  and text in jr.text and text in pr.text, f"java={jr.status_code} {jr.text[:80]} py={pr.status_code} {pr.text[:80]}")
        ctl(asr_status=200)

        # ── 3. 学生日报：LLM 改写 ───────────────────────────────
        ctl(llm_status=200, llm_mode="ok")
        reset_log()
        clear_limits()
        _, _, jd, pd = parity_norm("parity GET /daily-report 学生(LLM)", "GET", "/api/agent/daily-report", js, ps)
        if jd:
            secs = sections_of(jd)
            check("日报-段落键顺序", [s["key"] for s in jd["sections"]] == STUDENT_KEYS, f"keys={list(secs)}")
            check("日报-非法段落被过滤", "bogus" not in secs and "LLM:不应出现的段落" not in str(jd.get("sections")))
            check("日报-LLM段落覆盖规则段落", has_llm(jd), f"sections={str(jd.get('sections'))[:200]}")
            check("日报-review截断为2条", len(secs.get("review", {}).get("items", [])) == 2, f"review={secs.get('review')}")
            check("日报-空标题回退为key", secs.get("mood", {}).get("title") == "mood", f"mood={secs.get('mood')}")
            f = jd.get("fortune") or {}
            check("日报-运势patch", f.get("keyword") == "LLM关键词" and str(f.get("summary", "")).startswith("LLM运势摘要"), f"fortune={f}")
        check_llm_request("student_report", stream=False, temperature=0.7, max_tokens=900, roles=["user"], label="日报")
        compare_prompt("student_report-user", "日报prompt")

        # ── 4. 教师日报：LLM 改写 ───────────────────────────────
        reset_log()
        clear_limits()
        _, _, jd, pd = parity_norm("parity GET /teacher-daily-report(LLM)", "GET", "/api/agent/teacher-daily-report", ja, pa)
        if jd:
            secs = sections_of(jd)
            check("教师日报-段落键顺序", [s["key"] for s in jd["sections"]] == TEACHER_KEYS, f"keys={list(secs)}")
            check("教师日报-非法段落被过滤", "unknown" not in secs and "LLM:不应出现" not in str(jd.get("sections")))
            check("教师日报-LLM段落生效", has_llm(jd))
            check("教师日报-review截断为3条", len(secs.get("review", {}).get("items", [])) == 3, f"review={secs.get('review')}")
            f = jd.get("fortune") or {}
            check("教师日报-运势patch", f.get("keyword") == "LLM教师" and str(f.get("summary", "")).startswith("LLM教师运势"), f"fortune={f}")
        check_llm_request("teacher_report", stream=False, temperature=0.7, max_tokens=800, roles=["user"], label="教师日报")
        compare_prompt("teacher_report-user", "教师日报prompt")

        # ── 5. AI 洞察 ─────────────────────────────────────────
        reset_log()
        clear_limits()
        jr = req("GET", JAVA, "/api/agent/proactive", js)
        has_actions = bool((jr.json() or {}).get("actions"))
        ctl(llm_mode="quoted")
        _, _, jd, pd = parity_norm("parity GET /proactive/insight(LLM)", "GET", "/api/agent/proactive/insight", js, ps)
        if has_actions:
            check("洞察-LLM文本且剥离引号", (jd or {}).get("insight") == INSIGHT_TEXT and (pd or {}).get("insight") == INSIGHT_TEXT,
                  f"java={(jd or {}).get('insight')!r} py={(pd or {}).get('insight')!r}")
            check("洞察-首次未命中缓存", (jd or {}).get("cached") is False, f"cached={(jd or {}).get('cached')}")
            check_llm_request("insight", stream=False, temperature=0.6, max_tokens=120, roles=["user"], label="洞察")
            reset_log()
            jr, pr = req("GET", JAVA, "/api/agent/proactive/insight", js), req("GET", PY, "/api/agent/proactive/insight", ps)
            check("洞察-二次请求命中缓存不再调LLM", (jr.json() or {}).get("cached") is True and (pr.json() or {}).get("cached") is True
                  and not llm_entries("insight"), f"java={jr.text[:80]} py={pr.text[:80]} n={len(llm_entries('insight'))}")
        else:
            check("洞察-学生无主动动作，跳过LLM断言", True, "proactive.actions 为空")
        ctl(llm_mode="ok")

        # ── 6. 流式分析 ────────────────────────────────────────
        ctl(llm_status=200)
        reset_log()
        clear_limits()
        jr = req("POST", JAVA, "/api/agent/analyze", js, json={"prompt": "帮我分析一下这周的学习安排"})
        pr = req("POST", PY, "/api/agent/analyze", ps, json={"prompt": "帮我分析一下这周的学习安排"})
        check("analyze-双端200且event-stream", jr.status_code == pr.status_code == 200
              and "text/event-stream" in jr.headers.get("content-type", "")
              and "text/event-stream" in pr.headers.get("content-type", ""),
              f"java={jr.status_code} {jr.headers.get('content-type')} py={pr.status_code} {pr.headers.get('content-type')}")
        check("analyze-流式文本一致且剥离<ds_safety>", jr.text.strip() == pr.text.strip() == ANALYZE_TEXT,
              f"java={jr.text[:120]!r} py={pr.text[:120]!r}")
        check_llm_request("analyze", stream=True, temperature=0.5, max_tokens=2048, roles=["system", "user"], label="analyze")
        compare_prompt("analyze-system", "analyze system prompt")

        # ── 7. 降级路径 ────────────────────────────────────────
        if j2 and p2:
            ctl(llm_mode="bad_json")
            reset_log()
            clear_limits()
            _, _, jd, pd = parity_norm("parity GET /daily-report(LLM返回非JSON)", "GET", "/api/agent/daily-report", j2, p2)
            check("日报-非JSON回退规则文案", bool(jd) and not has_llm(jd) and not has_llm(pd or {}) and len(llm_entries("student_report")) == 2,
                  f"java_has_llm={has_llm(jd or {})} n={len(llm_entries('student_report'))}")
            ctl(llm_mode="ok")
        if j3 and p3:
            # openai-python 默认 max_retries=2（共 3 次），Java 侧重试策略已对齐：
            # 两端各 3 次 = 6 次上游调用；最终均回退规则文案。
            ctl(llm_status=500, llm_fail_first=0)
            reset_log()
            clear_limits()
            _, _, jd, pd = parity_norm("parity GET /daily-report(LLM上游500)", "GET", "/api/agent/daily-report", j3, p3)
            n = len(llm_entries("student_report"))
            check("日报-上游500回退规则文案", bool(jd) and not has_llm(jd or {}) and not has_llm(pd or {}) and n == 6,
                  f"java_has_llm={has_llm(jd or {})} py_has_llm={has_llm(pd or {})} n={n} (期望双端各3次=6)")
        if j4 and p4:
            # 上游瞬时 500 后恢复：两端都应通过重试拿到 LLM 结果，而非直接退回规则文案。
            # llm_fail_first=2 → 每个客户端前 2 次请求 500、第 3 次成功；双端各 3 次 = 6。
            ctl(llm_status=200, llm_mode="ok", llm_fail_first=2)
            reset_log()
            clear_limits()
            _, _, jd, pd = parity_norm("parity GET /daily-report(上游瞬时500后恢复)", "GET", "/api/agent/daily-report", j4, p4)
            n = len(llm_entries("student_report"))
            check("日报-瞬时500重试后仍得到LLM文案", bool(jd) and has_llm(jd or {}) and has_llm(pd or {}) and 4 <= n <= 6,
                  f"java_has_llm={has_llm(jd or {})} py_has_llm={has_llm(pd or {})} n={n} (共享失败计数：先重试的一端3次、后请求的一端故障已过1次，期望4~6)")
            ctl(llm_fail_first=0)
        ctl(llm_status=401)
        reset_log()
        clear_limits()
        jr = req("POST", JAVA, "/api/agent/analyze", js, json={"prompt": "随便分析一下"})
        pr = req("POST", PY, "/api/agent/analyze", ps, json={"prompt": "随便分析一下"})
        check("analyze-上游401双端兜底文案", jr.text.strip() == pr.text.strip() == FALLBACK_TEXT,
              f"java={jr.text[:80]!r} py={pr.text[:80]!r}")
        ctl(llm_status=200, llm_mode="ok")
        reset_log()

    failed = [r for r in results if not r[1]]
    print(f"\njava_p12b_llm_stt_smoke: {len(results) - len(failed)}/{len(results)} 通过")
    for name, _, detail in failed:
        print(f"  FAIL {name} :: {detail}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
