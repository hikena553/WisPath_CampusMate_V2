"""绵小城划词/全文翻译服务。

链路：优先走平台 LLM（与 AI 导师同一套 Key/模型）；Key 未配置、401 或超时时
降级公共翻译源（Google gtx 长块优先 + MyMemory 小块兜底，支持分块与并发），
保证演示环境里整页英文化与资讯全文译文始终可用。
"""
from __future__ import annotations

import asyncio
import hashlib
import html
import json
import logging
import os
import re

import httpx

logger = logging.getLogger(__name__)

_MAX_CHARS = 800
_CACHE_MAX = 512
_CACHE: dict[str, dict] = {}

_LLM_PROMPT = (
    "你是绵小城校园 AI 助手。请把下面这段英文翻译成自然、准确的简体中文，"
    "保留专有名词和数字；只输出译文，不要解释、不要加引号、不要分点：\n"
)


def _chunks(text: str, size: int = 350) -> list[str]:
    """按中英文句读分块（兼容 CJK 标点后无空格的情况），超长句硬切到 size 内。"""
    text = (text or "").strip()
    if len(text) <= size:
        return [text] if text else []
    pieces: list[str] = []
    for raw in re.split(r"(?<=[.!?。！？；;\n])", text):
        raw = raw.strip()
        if not raw:
            continue
        for i in range(0, len(raw), size):
            pieces.append(raw[i:i + size])
    parts: list[str] = []
    buf = ""
    for piece in pieces:
        if buf and len(buf) + len(piece) > size:
            parts.append(buf.strip())
            buf = piece
        else:
            buf = f"{buf} {piece}".strip() if buf else piece
    if buf.strip():
        parts.append(buf.strip())
    return parts


def _mymemory_chunk(text: str, langpair: str = "en|zh-CN") -> str:
    params: dict[str, str] = {"q": text, "langpair": langpair}
    email = os.getenv("MYMEMORY_EMAIL", "").strip()
    if email:
        params["de"] = email
    with httpx.Client(timeout=10.0) as client:
        resp = client.get(
            "https://api.mymemory.translated.net/get",
            params=params,
        )
        resp.raise_for_status()
        data = resp.json()
    translated = ((data.get("responseData") or {}).get("translatedText") or "").strip()
    if not translated or "MYMEMORY WARNING" in translated.upper():
        raise RuntimeError("MyMemory 返回异常")
    return html.unescape(translated)


_GOOGLE_HOSTS = (
    "https://translate.google.com/translate_a/single",
    "https://translate.google.com.hk/translate_a/single",
)


def _google_gtx_chunk(text: str, src: str, dst: str) -> str:
    """Google 网页公开 gtx 接口：支持长文本（单块建议 ≤1000 字）。"""
    last_err: Exception | None = None
    for url in _GOOGLE_HOSTS:
        try:
            with httpx.Client(timeout=12.0) as client:
                resp = client.get(
                    url,
                    params={"client": "gtx", "sl": src, "tl": dst, "dt": "t", "q": text},
                )
                resp.raise_for_status()
                data = resp.json()
            segments = [seg[0] for seg in (data[0] or []) if isinstance(seg, list) and seg and seg[0]]
            result = "".join(segments).strip()
            if result:
                return html.unescape(result)
            last_err = RuntimeError("Google 返回空译文")
        except Exception as exc:  # noqa: BLE001 - 换镜像或下一翻译源
            last_err = exc
    raise RuntimeError(f"Google 翻译不可用：{last_err}")


async def _external_translate(text: str, src: str, dst: str) -> tuple[str, str]:
    """非 LLM 公共翻译源：Google gtx（长块）优先，失败按句分小块走 MyMemory 兜底。

    返回 (译文, provider)。分块仅发生在当前文本内部，保证段落边界不被打乱。
    """
    if len(text) <= 1000:
        try:
            value = await asyncio.to_thread(_google_gtx_chunk, text, src, dst)
            if value.strip():
                return value.strip(), "Google"
        except Exception:  # noqa: BLE001 - 继续尝试 MyMemory
            pass
    else:
        big_parts = _chunks(text, 900)
        sem_g = asyncio.Semaphore(4)

        async def g_one(chunk: str) -> str:
            async with sem_g:
                return await asyncio.to_thread(_google_gtx_chunk, chunk, src, dst)

        try:
            parts = await asyncio.gather(*(g_one(c) for c in big_parts))
            joined = "".join(parts).strip() if dst.startswith("zh") else " ".join(parts).strip()
            if joined:
                return joined, "Google"
        except Exception:  # noqa: BLE001 - 再降级 MyMemory 小块
            pass

    small = _chunks(text, 320)
    sem_m = asyncio.Semaphore(3)
    langpair = f"{src}|{dst}"

    async def m_one(chunk: str) -> str:
        async with sem_m:
            return await asyncio.to_thread(_mymemory_chunk, chunk, langpair)

    parts = await asyncio.gather(*(m_one(c) for c in small))
    joined = "".join(parts).strip() if dst.startswith("zh") else " ".join(parts).strip()
    if not joined:
        raise RuntimeError("公共翻译源均返回空")
    return joined, "MyMemory"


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
        logger.info("[划词翻译] LLM 不可用，降级公共翻译源：%s", e)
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
        translation, provider = await _external_translate(text, "en", "zh-CN")
        if not translation:
            raise RuntimeError("翻译服务暂不可用")
        result = {"translation": translation, "provider": provider}

    if len(_CACHE) >= _CACHE_MAX:
        _CACHE.pop(next(iter(_CACHE)))
    _CACHE[key] = result
    return result


# ==================== 批量 / 全文段落翻译（中英双向） ====================

_EN_CACHE: dict[str, str] = {}
_ZH_LIST_CACHE: dict[str, str] = {}
_EN_PROMPT = (
    "You are a translation engine for a Chinese campus web app. "
    "Translate every Chinese string in the JSON array below into natural, concise English. "
    "Keep numbers, names and UI terms accurate. "
    "Return ONLY a JSON array of strings with exactly the same length and order; "
    "no markdown, no explanation.\n"
)
_ZH_BATCH_PROMPT = (
    "You are a translation engine for a Chinese campus web app. "
    "Translate every English string in the JSON array below into natural Simplified Chinese. "
    "Keep numbers, names and terms accurate. "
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


async def _llm_translate_list(texts: list[str], target_lang: str) -> list[str] | None:
    from app.services import llm_service

    prompt = _EN_PROMPT if target_lang == "en" else _ZH_BATCH_PROMPT
    payload = json.dumps(texts, ensure_ascii=False)
    try:
        result = await asyncio.wait_for(
            llm_service.complete(
                prompt + payload,
                temperature=0.1,
                max_tokens=min(4000, max(400, len(payload) * 3)),
            ),
            timeout=25,
        )
    except Exception as e:  # noqa: BLE001
        logger.info("[批量翻译] LLM 不可用，降级公共翻译源：%s", e)
        return None
    return _parse_json_array(result, len(texts))


async def translate_list(
    texts: list[str],
    target_lang: str = "en",
) -> tuple[list[str], str, bool]:
    """批量/全文段落翻译通用入口：LLM 优先，逐条多源降级（分块 + 并发）。

    返回 (译文列表, provider 说明, 是否纯 AI 生成)。
    单条全部上游失败时保留原文（与既有约定一致，避免空白），并记录告警日志。
    """
    target = "zh-CN" if target_lang.startswith("zh") else "en"
    src = "zh-CN" if target == "en" else "en"
    cleaned = [(t or "").strip() for t in texts]
    if not cleaned:
        return [], "", False

    cache = _EN_CACHE if target == "en" else _ZH_LIST_CACHE
    out: list[str] = [""] * len(cleaned)
    missing: list[int] = []
    for i, text in enumerate(cleaned):
        if not text:
            out[i] = ""
        elif text in cache:
            out[i] = cache[text]
        else:
            missing.append(i)

    providers: set[str] = set()
    if missing:
        CHUNK = 24
        for start in range(0, len(missing), CHUNK):
            idxs = missing[start:start + CHUNK]
            payload = [cleaned[i] for i in idxs]
            llm_res = await _llm_translate_list(payload, target)
            sem = asyncio.Semaphore(6)

            async def one(item: str) -> tuple[str, str]:
                async with sem:
                    try:
                        return await asyncio.wait_for(_external_translate(item, src, target), timeout=35)
                    except Exception as exc:  # noqa: BLE001
                        logger.warning("[翻译] 降级源失败保留原文：%s", str(exc)[:120])
                        return item, "fallback"

            fallback_tasks: list[tuple[int, str, asyncio.Task]] = []
            for j, orig in enumerate(payload):
                lv = llm_res[j] if llm_res is not None and j < len(llm_res) else ""
                if lv and lv.strip():
                    providers.add("绵小城 AI")
                    out[idxs[j]] = lv.strip()
                else:
                    fallback_tasks.append((j, orig, asyncio.create_task(one(orig))))
            for j, orig, task in fallback_tasks:
                val, prov = await task
                val = val.strip()
                out[idxs[j]] = val or orig
                if prov != "fallback" and val != orig:
                    providers.add(prov)

    for i, text in enumerate(cleaned):
        if out[i] and out[i] != text:
            if len(cache) >= _CACHE_MAX:
                cache.pop(next(iter(cache)))
            cache[text] = out[i]
    label = " + ".join(sorted(providers)) if providers else "缓存"
    return out, label, bool(providers) and providers == {"绵小城 AI"}


async def translate_to_en_batch(texts: list[str]) -> list[str]:
    out, _provider, _ai = await translate_list(texts, "en")
    return out
