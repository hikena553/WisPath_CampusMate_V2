#!/usr/bin/env python3
"""本地 OpenAI 兼容 mock 上游（仅标准库）。

用途：在没有有效 LLM / ASR 凭据的环境里，验证 Python 与 Java 两端的
「LLM 改写 / 流式分析 / 语音转写」真实代码路径（请求体、转码结果、响应解析、降级）。

端点：
  POST /compatible-mode/v1/chat/completions      OpenAI 兼容对话（支持 stream 与非流式）
  POST /api/v1/services/aigc/multimodal-generation/generation   DashScope 风格 ASR
  GET  /__log                                     读取已记录的请求（脱敏）
  POST /__reset                                   清空记录
  POST /__ctl                                     控制返回行为，JSON：
       {"asr_status": 200|400|500, "asr_text": "...",
        "llm_status": 200|401|500, "llm_mode": "ok"|"bad_json"|"empty"|"quoted",
        "stream_chunk_size": 7}

用法：
  python tools/contract/mock_llm_server.py [--port 8099]
"""
from __future__ import annotations

import argparse
import base64
import io
import itertools
import json
import struct
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

STATE = {
    "asr_status": 200,
    "asr_text": "今天天气不错，我准备去图书馆复习高数。",
    "llm_status": 200,
    "llm_mode": "ok",
    "stream_chunk_size": 7,
    "llm_fail_first": 0,  # 接下来 N 次 LLM 请求先返回 500，用于验证客户端重试
}
LOCK = threading.Lock()
LOG: list[dict] = []
PROMPT_SEQ = itertools.count(1)  # 全局自增，避免 reset_log 后序号归零覆盖提示词文件
PROMPT_DIR: str = ""  # 设置后把每个 prompt 落盘，便于双端逐字对拍


def _mask(auth: str | None) -> str:
    if not auth:
        return ""
    return auth[:12] + "****" if len(auth) > 12 else "****"


def _wav_info(raw: bytes) -> dict:
    info = {"bytes": len(raw), "riff": False, "fmt": None, "rate": None,
            "channels": None, "bits": None, "data_bytes": 0, "duration_ms": None}
    if len(raw) < 44 or raw[0:4] != b"RIFF" or raw[8:12] != b"WAVE":
        return info
    info["riff"] = True
    pos = 12
    while pos + 8 <= len(raw):
        cid = raw[pos:pos + 4]
        size = struct.unpack("<I", raw[pos + 4:pos + 8])[0]
        body = raw[pos + 8:pos + 8 + size]
        if cid == b"fmt " and len(body) >= 16:
            fmt, ch, rate, _brate, _align, bits = struct.unpack("<HHIIHH", body[:16])
            info.update(fmt=fmt, channels=ch, rate=rate, bits=bits)
        elif cid == b"data":
            info["data_bytes"] = size
        pos += 8 + size + (size & 1)
    if info["rate"] and info["channels"] and info["bits"]:
        info["duration_ms"] = round(info["data_bytes"] * 8 / (info["rate"] * info["channels"] * info["bits"]) * 1000)
    return info


STUDENT_REPORT = {
    "sections": [
        {"key": "review", "title": "昨日回顾(LLM)", "items": ["LLM:昨天完成高数复习 2 小时", "LLM:英语打卡已坚持 3 天", "LLM:多出来的第三条应被截断"]},
        {"key": "today", "title": "今日安排(LLM)", "items": ["LLM:09:00-10:00 复习线性代数", "LLM:14:00-16:00 完成实验报告", "LLM:20:30 复盘"]},
        {"key": "task", "title": "任务重点(LLM)", "items": ["LLM:优先提交数据结构作业"]},
        {"key": "mood", "title": "", "items": ["LLM:状态平稳，继续保持"]},
        {"key": "weather", "title": "天气(LLM)", "items": ["LLM:今天有雨，记得带伞"]},
        {"key": "achievement", "title": "成长积累(LLM)", "items": ["LLM:又完成一次打卡"]},
        {"key": "bogus", "title": "非法段落", "items": ["LLM:不应出现的段落"]},
    ],
    "fortune": {"keyword": "LLM关键词", "summary": "LLM运势摘要：保持节奏，稳步前进", "extra": "应被忽略"},
}

TEACHER_REPORT = {
    "sections": [
        {"key": "review", "title": "昨日复盘(LLM)", "items": ["LLM:昨天办结 3 项任务", "LLM:有 1 项逾期", "LLM:新增 2 条待办", "LLM:第四条应被截断"]},
        {"key": "today", "title": "今日梳理(LLM)", "items": ["LLM:优先审批请假", "LLM:跟进预警学生", "LLM:整理成长档案"]},
        {"key": "student", "title": "学生成长关注(LLM)", "items": ["LLM:关注沉默学生"]},
        {"key": "plan", "title": "明日规划(LLM)", "items": ["LLM:明天上午集中备课", "LLM:下午约谈学生"]},
        {"key": "unknown", "title": "非法", "items": ["LLM:不应出现"]},
    ],
    "fortune": {"keyword": "LLM教师", "summary": "LLM教师运势：劳逸结合", "level": "大吉"},
}

INSIGHT_TEXT = "LLM洞察：先把临近的考试复习拆成 25 分钟的小块，再处理逾期任务。"


def _route(prompt: str) -> str:
    if "辅导员" in prompt or "学生成长关注" in prompt:
        return "teacher_report"
    if "写今天的日报" in prompt or '"achievement"' in prompt or "achievement" in prompt:
        return "student_report"
    if "主动提醒" in prompt:
        return "insight"
    return "analyze"


def _content_for(kind: str, mode: str) -> str:
    if mode == "bad_json":
        return "抱歉，我现在没法输出 JSON。"
    if mode == "empty":
        return ""
    if kind == "student_report":
        return json.dumps(STUDENT_REPORT, ensure_ascii=False)
    if kind == "teacher_report":
        return json.dumps(TEACHER_REPORT, ensure_ascii=False)
    if kind == "insight":
        return f'  "{INSIGHT_TEXT}"  ' if mode == "quoted" else INSIGHT_TEXT
    # 流式分析：故意把 <ds_safety> 标签切在 token 边界上，验证双端剥离逻辑
    return "<ds_safety>内部推理不允许输出</ds_safety>这是流式分析结果：先复习高数，再整理笔记。"


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # noqa: D401 - 静默访问日志
        return

    def _send(self, status: int, body: bytes, ctype: str = "application/json"):
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _json(self, status: int, obj) -> None:
        self._send(status, json.dumps(obj, ensure_ascii=False).encode("utf-8"))

    def _body(self) -> bytes:
        n = int(self.headers.get("Content-Length") or 0)
        return self.rfile.read(n) if n else b""

    def do_GET(self):  # noqa: N802
        if self.path == "/__log":
            with LOCK:
                return self._json(200, LOG)
        return self._json(404, {"error": "not found"})

    def do_POST(self):  # noqa: N802
        raw = self._body()
        if self.path == "/__reset":
            with LOCK:
                LOG.clear()
            return self._json(200, {"ok": True, "count": 0})
        if self.path == "/__ctl":
            with LOCK:
                STATE.update(json.loads(raw or b"{}"))
                return self._json(200, dict(STATE))
        auth = self.headers.get("Authorization") or ""
        entry = {"ts": round(time.time(), 3), "path": self.path, "auth": _mask(auth)}
        try:
            body = json.loads(raw) if raw else {}
        except Exception:
            body = {"_raw": raw[:200].decode("utf-8", "ignore")}

        if self.path.endswith("/multimodal-generation/generation"):
            return self._asr(entry, body, auth)
        if self.path.endswith("/chat/completions"):
            return self._chat(entry, body, auth)
        return self._json(404, {"error": "unknown path", "path": self.path})

    # ---------------- ASR ----------------
    def _asr(self, entry: dict, body: dict, auth: str) -> None:
        data_uri = ""
        try:
            data_uri = body["input"]["messages"][0]["content"][0]["input_audio"]["data"]
        except Exception:
            pass
        wav = b""
        if "," in data_uri:
            try:
                wav = base64.b64decode(data_uri.split(",", 1)[1])
            except Exception:
                wav = b""
        entry.update(kind="asr", model=body.get("model"), parameters=body.get("parameters"),
                     data_uri_prefix=data_uri.split(",", 1)[0][:40], wav=_wav_info(wav))
        with LOCK:
            LOG.append(entry)
            st = dict(STATE)
        if not auth.startswith("Bearer "):
            return self._json(401, {"error": {"message": "Invalid API-key provided.", "type": "invalid_request_error"}})
        info = entry["wav"]
        valid = info["riff"] and info["fmt"] == 1 and info["rate"] == 16000 and info["channels"] == 1 and info["bits"] == 16
        if not valid or body.get("parameters") != {"format": "wav", "sample_rate": 16000} \
                or body.get("model") != "qwen-audio-3.0-asr-flash":
            return self._json(400, {"code": "InvalidParameter", "message": "audio must be 16k mono pcm wav"})
        if st["asr_status"] != 200:
            return self._json(st["asr_status"], {"code": "MockError", "message": "mock asr failure"})
        return self._json(200, {"output": {"text": st["asr_text"]}, "usage": {"input_tokens": 1}})

    # ---------------- Chat ----------------
    def _chat(self, entry: dict, body: dict, auth: str) -> None:
        messages = body.get("messages") or []
        last = str((messages[-1] or {}).get("content") or "") if messages else ""
        has_system = bool(messages) and (messages[0] or {}).get("role") == "system"
        kind = _route(last)
        entry.update(kind=kind, model=body.get("model"), stream=bool(body.get("stream")),
                     temperature=body.get("temperature"), max_tokens=body.get("max_tokens"),
                     roles=[(m or {}).get("role") for m in messages],
                     prompt_len=len(last), system_len=len(str((messages[0] or {}).get("content") or "")) if has_system else 0,
                     extra_body=body.get("extra_body"))
        if PROMPT_DIR:
            import os
            seq = next(PROMPT_SEQ)
            with open(os.path.join(PROMPT_DIR, f"{seq:04d}-{kind}-{'java' if has_system else 'user'}.txt"), "w", encoding="utf-8") as f:
                f.write(last)
            if has_system:
                with open(os.path.join(PROMPT_DIR, f"{seq:04d}-{kind}-system.txt"), "w", encoding="utf-8") as f:
                    f.write(str((messages[0] or {}).get("content") or ""))
        with LOCK:
            LOG.append(entry)
            st = dict(STATE)
            remaining = st.get("llm_fail_first", 0)
            if remaining > 0:
                STATE["llm_fail_first"] = remaining - 1
                fail_first = True
            else:
                fail_first = False
        if st["llm_status"] == 401 or not auth.startswith("Bearer "):
            return self._json(401, {"error": {"message": "Invalid API-key provided.", "type": "invalid_request_error"}})
        if fail_first:
            return self._json(500, {"error": {"message": "mock transient failure", "type": "server_error"}})
        if st["llm_status"] != 200:
            return self._json(st["llm_status"], {"error": {"message": "mock failure", "type": "server_error"}})
        text = _content_for(kind, st["llm_mode"])
        rid = f"mock-{len(LOG)}"
        if body.get("stream"):
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream; charset=utf-8")
            self.send_header("Cache-Control", "no-cache")
            self.send_header("Transfer-Encoding", "chunked")
            self.end_headers()
            n = max(1, int(st["stream_chunk_size"]))
            pieces = [text[i:i + n] for i in range(0, len(text), n)]
            try:
                for i, piece in enumerate(pieces):
                    chunk = {"id": rid, "object": "chat.completion.chunk", "created": 1700000000,
                             "model": body.get("model"),
                             "choices": [{"index": 0, "delta": {"content": piece}, "finish_reason": None}]}
                    self._chunk(f"data: {json.dumps(chunk, ensure_ascii=False)}\n\n".encode("utf-8"))
                self._chunk(b"data: [DONE]\n\n")
                self.wfile.write(b"0\r\n\r\n")
                self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
                pass
            return
        self._json(200, {"id": rid, "object": "chat.completion", "created": 1700000000,
                         "model": body.get("model"),
                         "choices": [{"index": 0, "message": {"role": "assistant", "content": text},
                                      "finish_reason": "stop"}],
                         "usage": {"prompt_tokens": 1, "completion_tokens": 1, "total_tokens": 2}})

    def _chunk(self, data: bytes) -> None:
        self.wfile.write(f"{len(data):x}\r\n".encode("ascii") + data + b"\r\n")
        self.wfile.flush()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8099)
    ap.add_argument("--prompt-dir", default="")
    args = ap.parse_args()
    if args.prompt_dir:
        import os
        os.makedirs(args.prompt_dir, exist_ok=True)
        globals()["PROMPT_DIR"] = args.prompt_dir
    srv = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    srv.daemon_threads = True
    print(f"mock llm upstream listening on http://127.0.0.1:{args.port}", flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    return 0


if __name__ == "__main__":
    sys.exit(main())
