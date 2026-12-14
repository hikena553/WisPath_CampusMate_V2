"""绵小城划词翻译：选中的英文段落 → 简体中文。

优先走平台 LLM（与 AI 导师同一套 Key/模型）；Key 未配置或 401 时
降级到 MyMemory 公共翻译接口，保证划词翻译在演示环境里始终可用。
"""
from __future__ import annotations

import asyncio
import hashlib
import html
import json
import logging
import re

import httpx

logger = logging.getLogger(__name__)

_MAX_CHARS = 800
_CHUNK_SIZE = 450
_CACHE_MAX = 512
_CACHE: dict[str, dict] = {}

_LLM_PROMPT = (
    "你是绵小城校园 AI 助手。请把下面这段英文翻译成自然、准确的简体中文，"
    "保留专有名词和数字；只输出译文，不要解释、不要加引号、不要分点：\n"
)


def _chunks(text: str, size: int = _CHUNK_SIZE) -> list[str]:
    if len(text) <= size:
        return [text]
    parts: list[str] = []
    buf = ""
    for sentence in re.split(r"(?<=[.!?。！？])\s+", text):
        sentence = sentence.strip()
        if not sentence:
            continue
        if buf and len(buf) + len(sentence) + 1 > size:
            parts.append(buf.strip())
            buf = sentence
        else:
            buf = f"{buf} {sentence}".strip()
    if buf:
        parts.append(buf.strip())
    return parts


def _mymemory_chunk(text: str, langpair: str = "en|zh-CN") -> str:
    with httpx.Client(timeout=10.0) as client:
        resp = client.get(
            "https://api.mymemory.translated.net/get",
            params={"q": text, "langpair": langpair},
        )
        resp.raise_for_status()
        data = resp.json()
    translated = ((data.get("responseData") or {}).get("translatedText") or "").strip()
    if not translated or "MYMEMORY WARNING" in translated.upper():
        raise RuntimeError("MyMemory 返回异常")
    return html.unescape(translated)


async def _llm_translate(text: str) -> str | None:
    from app.services import llm_service

    try:
        result = await asyncio.wait_for(
            llm_service.complete(
                _LLM_PROMPT + text,
                temperature=0.2,
                max_tokens=min(1600, max(160, len(text) * 4)),
            ),
            timeout=15,
        )
    except Exception as e:  # noqa: BLE001 - Key 失效 / 超时统一降级
        logger.info("[划词翻译] LLM 不可用，降级 MyMemory：%s", e)
        return None
    result = (result or "").strip().strip('"“”')
    return result or None


async def translate_to_zh(text: str) -> dict:
    text = (text or "").strip()
    key = hashlib.sha1(text.encode("utf-8")).hexdigest()
    cached = _CACHE.get(key)
    if cached is not None:
        return cached

    llm_text = await _llm_translate(text)
    if llm_text:
        result = {"translation": llm_text, "provider": "绵小城 AI"}
    else:
        parts = []
        for chunk in _chunks(text):
            parts.append(
                await asyncio.wait_for(
                    asyncio.to_thread(_mymemory_chunk, chunk), timeout=15
                )
            )
        translation = "".join(parts).strip()
        if not translation:
            raise RuntimeError("翻译服务暂不可用")
        result = {"translation": translation, "provider": "MyMemory"}

    if len(_CACHE) >= _CACHE_MAX:
        _CACHE.pop(next(iter(_CACHE)))
    _CACHE[key] = result
    return result


# ==================== 整页英文化（中文 → English） ====================
# 语言切换需要把当前页面的所有 UI 文案与内容一次性翻成英文。
# 优先一次 LLM 调用翻译整个数组；解析失败或 Key 不可用时，
# 逐条降级 MyMemory（并发受限），保证演示环境仍能工作。

_EN_CACHE: dict[str, str] = {}
_EN_PROMPT = (
    "You are a translation engine for a Chinese campus web app. "
    "Translate every Chinese string in the JSON array below into natural, concise English. "
    "Keep numbers, names and UI terms accurate. "
    "Return ONLY a JSON array of strings with exactly the same length and order; "
    "no markdown, no explanation.\n"
)


def _parse_json_array(text: str, expected: int) -> list[str] | None:
    raw = (text or "").strip().strip("`")
    if raw.lower().startswith("json"):
        raw = raw[4:].strip()
    start, end = raw.find("["), raw.rfind("]")
    if start < 0 or end <= start:
        return None
    try:
        data = json.loads(raw[start:end + 1])
    except Exception:  # noqa: BLE001
        return None
    if not isinstance(data, list) or len(data) != expected:
        return None
    return [str(item) for item in data]


async def _llm_translate_en_batch(texts: list[str]) -> list[str] | None:
    from app.services import llm_service

    payload = json.dumps(texts, ensure_ascii=False)
    try:
        result = await asyncio.wait_for(
            llm_service.complete(
                _EN_PROMPT + payload,
                temperature=0.1,
                max_tokens=min(4000, max(400, len(payload) * 3)),
            ),
            timeout=25,
        )
    except Exception as e:  # noqa: BLE001
        logger.info("[整页翻译] LLM 不可用，降级 MyMemory：%s", e)
        return None
    return _parse_json_array(result, len(texts))


async def _mymemory_one(text: str) -> str:
    return await asyncio.to_thread(_mymemory_chunk, text, "zh-CN|en")


async def translate_to_en_batch(texts: list[str]) -> list[str]:
    texts = [(t or "").strip() for t in texts]
    if not texts:
        return []
    out: list[str] = [""] * len(texts)
    missing: list[int] = []
    for i, text in enumerate(texts):
        if not text:
            out[i] = ""
        elif text in _EN_CACHE:
            out[i] = _EN_CACHE[text]
        else:
            missing.append(i)

    if missing:
        # 内部分块：单次 LLM 输出有 token 上限，整页 60+ 条会截断成非法 JSON，
        # 之后整批降级 MyMemory 又会超客户端 60s。按 24 条/块处理，块内失败只影响本块。
        CHUNK = 24
        for start in range(0, len(missing), CHUNK):
            idxs = missing[start:start + CHUNK]
            payload = [texts[i] for i in idxs]
            translated = await _llm_translate_en_batch(payload)
            if translated is None:
                sem = asyncio.Semaphore(4)

                async def one(item: str) -> str:
                    async with sem:
                        try:
                            return await asyncio.wait_for(_mymemory_one(item), timeout=10)
                        except Exception:  # noqa: BLE001
                            return item

                translated = await asyncio.gather(*(one(t) for t in payload))
            for idx, original, value in zip(idxs, payload, translated):
                # 空译文或与原文相同视为失败，保留中文，避免整页空白
                out[idx] = value.strip() if value and value.strip() else original
                if out[idx] != original:
                    if len(_EN_CACHE) >= _CACHE_MAX:
                        _EN_CACHE.pop(next(iter(_EN_CACHE)))
                    _EN_CACHE[original] = out[idx]
    return out