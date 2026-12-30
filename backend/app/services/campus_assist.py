"""资讯阅读器正文底部辅助：AI 摘要与全文译文（与 Java CampusArticleAssistService 同口径）。"""
from __future__ import annotations

import asyncio
import logging
import re
import threading

from bs4 import BeautifulSoup

from app.services.article_reader import is_allowed_url, read_url
from app.services.translate_service import translate_list

logger = logging.getLogger(__name__)

_SUMMARY_LIMIT = 260
_MAX_TRANSLATE_PARAS = 120
_MAX_TRANSLATE_CHARS = 20000

_summary_cache: dict[str, tuple[str, dict]] = {}
_cache_lock = threading.Lock()


def _load_article(url: str) -> tuple[list[str], str]:
    if not is_allowed_url(url):
        raise PermissionError("仅支持校内站点链接")
    try:
        data = read_url(url)
    except PermissionError:
        raise
    except RuntimeError as exc:
        raise RuntimeError(f"页面抓取失败：{exc}") from exc
    except Exception as exc:  # noqa: BLE001
        raise RuntimeError("页面解析失败") from exc
    if data.get("kind") != "article":
        raise ValueError("该页面没有可读正文")
    html = data.get("content_html") or ""
    title = (data.get("title") or "").strip()
    return _extract_paragraphs(html), title


def _extract_paragraphs(html: str) -> list[str]:
    if not html or not html.strip():
        return []
    soup = BeautifulSoup(html, "html.parser")
    for tag in soup.select("script, style"):
        tag.decompose()
    out: list[str] = []
    last = ""
    for el in soup.select("p, li, h2, h3, h4"):
        t = re.sub(r"\s+", " ", el.get_text().replace("\xa0", " ")).strip()
        if len(t) < 2 or t == last:
            continue
        out.append(t)
        last = t
    p_chars = sum(len(x) for x in out)
    whole = re.sub(r"\s+", " ", soup.get_text()).strip()
    if not out or (p_chars < len(whole) * 0.5 and len(whole) > p_chars):
        fallback = []
        for line in soup.get_text("\n").split("\n"):
            t = line.replace("\xa0", " ").strip()
            if len(t) >= 2:
                fallback.append(t)
        if sum(len(x) for x in fallback) > p_chars:
            return fallback
    return out


def _local_summary(text: str, limit: int = _SUMMARY_LIMIT) -> str:
    joined = re.sub(r"\s+", " ", text).strip()
    out = ""
    for s in re.split(r"(?<=[。！？!?；;])\s*", joined):
        s = s.strip()
        if len(s) < 8:
            continue
        if out and len(out) + len(s) > limit:
            break
        out += s
    if not out:
        out = joined[:limit]
    return out if len(out) <= limit else out[:limit].rstrip() + "…"


async def _ai_summary(title: str, text: str) -> str | None:
    from app.services import llm_service

    prompt = (
        "你是校园资讯编辑。请用简体中文为下面这篇校园资讯写一段导读摘要。要求："
        "120-200 字，涵盖核心事项、关键时间/对象与注意事项，只陈述原文事实，"
        "不分点、不加标题、不使用 emoji，不要编造原文没有的信息。\n"
        f"标题：{title}\n正文：\n{text[:6000]}"
    )
    try:
        res = await asyncio.wait_for(
            llm_service.complete(prompt, temperature=0.3, max_tokens=600), timeout=15
        )
    except Exception as exc:  # noqa: BLE001
        logger.info("[资讯摘要] LLM 不可用，降级本地摘要：%s", exc)
        return None
    res = (res or "").strip()
    return res or None


async def build_summary(url: str) -> dict:
    paras, title = await asyncio.to_thread(_load_article, url)
    full_text = "\n".join(paras).strip()
    if not full_text:
        raise ValueError("正文为空，暂不能生成摘要")
    sig = f"{len(full_text)}:{hash(full_text)}"
    with _cache_lock:
        cached = _summary_cache.get(url)
        if cached and cached[0] == sig:
            return {**cached[1], "url": url, "title": title}
    ai_text = await _ai_summary(title, full_text)
    ai_gen = bool(ai_text and ai_text.strip())
    summary = ai_text.strip() if ai_gen else _local_summary(full_text)
    payload = {"summary": summary, "ai_generated": ai_gen}
    with _cache_lock:
        if len(_summary_cache) >= 512:
            _summary_cache.pop(next(iter(_summary_cache)))
        _summary_cache[url] = (sig, payload)
    return {**payload, "url": url, "title": title}


def _detect_source_lang(text: str) -> str:
    cjk = sum(1 for c in text[:3000] if "\u4e00" <= c <= "\u9fff")
    return "zh" if cjk >= 10 else "en"


def _normalize_target(requested: str | None, source_lang: str) -> str:
    if requested:
        r = requested.strip().lower()
        if r.startswith("zh"):
            return "zh"
        if r.startswith("en"):
            return "en"
    return "en" if source_lang == "zh" else "zh"


async def translate_article(url: str, target_lang: str | None = None) -> dict:
    paras_all, title = await asyncio.to_thread(_load_article, url)
    if not paras_all:
        raise ValueError("正文为空，暂不能生成译文")
    paras: list[str] = []
    chars = 0
    for p in paras_all:
        if len(paras) >= _MAX_TRANSLATE_PARAS or chars + len(p) > _MAX_TRANSLATE_CHARS:
            break
        paras.append(p)
        chars += len(p)

    source_lang = _detect_source_lang(title + "\n" + "\n".join(paras))
    target = _normalize_target(target_lang, source_lang)
    translated, provider, ai_gen = await translate_list([title, *paras], target)
    pairs = [
        {"source": paras[i], "translated": translated[i + 1] if i + 1 < len(translated) else paras[i]}
        for i in range(len(paras))
    ]
    return {
        "url": url,
        "title": title,
        "title_translated": translated[0] if translated else "",
        "source_lang": source_lang,
        "target_lang": target,
        "provider": provider,
        "ai_generated": ai_gen,
        "pairs": pairs,
        "translation_text": "\n\n".join(p["translated"] for p in pairs),
    }
