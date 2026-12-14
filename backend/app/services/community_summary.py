"""交流社区帖子摘要：详情页「摘要 + 原文链接」的数据来源。

资讯账号转发的帖子往往只有一行来源和一个原文地址（甚至正文只有 HTML 图片），
详情页需要一段能读的摘要。这里的口径：

1. 正文里本来就有摘要（转发帖的 summary 段、汇总帖导语）→ 直接用；
2. 正文没有摘要但有原文链接 → 抓原文正文，先让 LLM 写摘要；
3. LLM 未配置 / 调用失败 / 超时 → 退化为本地抽取式摘要，保证详情页始终有摘要；
4. 都拿不到 → 用标题 + 来源拼一句兜底说明，不编造内容。

所有网络抓取与 LLM 调用都有超时；结果按「帖子 id + 正文哈希」缓存在进程内，
同一条帖子反复打开不会重复抓取。
"""
from __future__ import annotations

import asyncio
import hashlib
import ipaddress
import logging
import re
import socket
from html import unescape
from urllib.parse import urljoin, urlparse

import httpx
from bs4 import BeautifulSoup

from app.models.community import CommunityPost

logger = logging.getLogger(__name__)

_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"
)
_URL_RE = re.compile(r"https?://[^\s，。；;、）)\]】\"'<>]+")
_NUMBERED_RE = re.compile(r"^\s*\d+[.、]\s*(.+?)\s*$")
_SOURCE_LINE_RE = re.compile(r"^(来源|原文链接|原文)[：:]")
_SUMMARY_LIMIT = 320
_CACHE_MAX = 512
# (post_id, 正文哈希) -> 结果；正文被编辑后哈希变化，自动失效
_CACHE: dict[tuple[int, str], dict] = {}


def _plain_text(raw: str) -> str:
    """HTML/纯文本统一成保留换行的纯文本。

    资讯汇总帖的正文是「纯文本 + 零散 <img> 片段」，不能用 BeautifulSoup 整段解析：
    未闭合的 <img> 会把后面的条目吞成属性。这里只做标签级替换，保留原有行结构。
    """
    text = raw or ""
    text = re.sub(r"<script.*?</script>", " ", text, flags=re.S | re.I)
    text = re.sub(r"<style.*?</style>", " ", text, flags=re.S | re.I)
    text = re.sub(r"<br\s*/?>", "\n", text, flags=re.I)
    text = re.sub(r"</(p|div|li|h[1-6]|tr)>", "\n", text, flags=re.I)
    # 只删到行尾：汇总帖里的 <img> 常被截断成 `<img src="…`（没有闭合 >），
    # 用 `<[^>]*>` 会跨行吞掉后面几条条目的标题
    text = re.sub(r"<[a-zA-Z/!][^>\n]*>?", "", text)
    text = unescape(text).replace("\xa0", " ")
    lines = [re.sub(r"[ \t]+", " ", line).strip() for line in text.splitlines()]
    return "\n".join(line for line in lines if line)


def _clean_post_text(content: str) -> str:
    """去掉来源行、原文链接行与自动整理落款，只留正文/摘要本身。"""
    lines = []
    for line in _plain_text(content).splitlines():
        line = line.strip()
        if not line:
            continue
        if _SOURCE_LINE_RE.match(line):
            continue
        if line.startswith("—— 以上内容由"):
            continue
        lines.append(line)
    return "\n".join(lines)


def _source_label(content: str) -> str:
    m = re.search(r"^来源[：:]\s*(.+)$", _plain_text(content), re.M)
    return m.group(1).strip() if m else "外部资讯源"


def extract_source_links(content: str, fallback_title: str = "") -> list[dict]:
    """从正文里抽「原文链接」，并尽量配上条目标题。

    支持两种写法：
    - 转发帖：``原文链接：https://…``
    - 汇总帖：``1. 标题 / 来源：… / 原文：https://…``
    被 content[:5000] 截断、尾部带省略号的 URL 直接丢弃（点了也打不开）。
    """
    links: list[dict] = []
    current_title = ""
    for raw in _plain_text(content).splitlines():
        line = raw.strip()
        if not line:
            continue
        numbered = _NUMBERED_RE.match(line)
        if numbered:
            current_title = numbered.group(1).strip()
            continue
        if not _SOURCE_LINE_RE.match(line):
            continue
        for url in _URL_RE.findall(line):
            url = url.rstrip(".,;:!?)]}，。；：！？）】")
            if "…" in url or len(url) < 12:
                continue
            links.append({"title": current_title or fallback_title, "url": url})
    # 按 URL 去重；同一链接保留第一次出现的标题
    seen: set[str] = set()
    unique = []
    for item in links:
        if item["url"] in seen:
            continue
        seen.add(item["url"])
        unique.append(item)
    return unique[:8]


def _assert_public_url(url: str) -> None:
    """摘要会去抓原文，必须挡住内网地址：帖子正文是用户可写的，不能当 SSRF 跳板。"""
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        raise ValueError("原文地址不合法")
    try:
        infos = socket.getaddrinfo(parsed.hostname, None)
    except OSError as e:
        raise ValueError(f"原文域名无法解析：{e}") from e
    for info in infos:
        ip = ipaddress.ip_address(info[4][0])
        if (
            ip.is_private
            or ip.is_loopback
            or ip.is_link_local
            or ip.is_reserved
            or ip.is_multicast
        ):
            raise ValueError("原文地址指向内网，已拒绝抓取")


def _extract_embedded_article_html(html: str) -> str:
    """部分新闻站（如央视网）把正文塞在 `var contentdate = '...'` 的脚本里，
    服务端直出的 HTML 中正文容器是空的；摘要要够长就必须把这层取出来。"""
    for name in ("contentdate", "articleBody", "article_content", "content"):
        # 正文串里基本不会出现英文单引号；匹配到闭合引号后的换行/分号/</script>
        m = re.search(
            rf"var\s+{name}\s*=\s*'(.*?)'\s*(?:;|\r?\n|</script>)", html, re.S
        )
        if not m:
            continue
        raw = (
            m.group(1)
            .replace("\\'", "'")
            .replace('\\"', '"')
            .replace("\\n", "\n")
            .replace("\\t", " ")
            .replace("\\\\", "\\")
        )
        if len(raw) > 200:
            return raw
    return ""


_BAD_IMAGE_HINTS = (
    "logo", "icon", "qrcode", "avatar", "spacer", "blank", "1x1", "pixel",
    # 央视网的模板占位图：不是文章配图，拿来当封面会很怪
    "photoalbum/templet", "photoalbum/page/performance", "newslog",
    # GitHub / 社交平台的自动分享卡与 UI 资源：宽幅文字卡裁成 4:5 会只剩半截字
    "opengraph.githubassets", "githubassets.com",
    "social_preview", "social-preview", "social_card", "social-card",
)


def _image_ok(url: str) -> bool:
    if not url or not url.startswith(("http://", "https://")):
        return False
    low = url.lower()
    return not any(hint in low for hint in _BAD_IMAGE_HINTS)


def is_usable_cover(url: str) -> bool:
    """给帖子出参复用：判断一张图是否适合当封面（过滤分享卡/logo/占位图）。"""
    return _image_ok(url)


def _first_content_image(html: str, base_url: str) -> str:
    soup = BeautifulSoup(html, "html.parser")
    for img in soup.find_all("img"):
        src = img.get("src") or img.get("data-src") or img.get("data-original")
        if not src:
            continue
        url = urljoin(base_url, src.strip())
        if _image_ok(url):
            return url
    return ""


def extract_inline_cover(content: str) -> str:
    """从帖子正文 HTML 片段里取第一张可用图（不发网络请求）。

    列表接口为了省流量会把正文截到 120 字，客户端自己从截断正文里取图会和
    详情页（完整正文）取到不同的图；封面统一由服务端基于完整正文算好再下发。
    """
    m = re.search(r'<img[^>]+src=["\']([^"\']+)["\']', content or "", re.I)
    url = (m.group(1) if m else "").strip()
    return url if _image_ok(url) else ""


def _extract_cover_image(html: str, base_url: str) -> str:
    """从原文里找封面图：正文第一张 > og:image > 页面第一张非 logo 图。"""
    host = (urlparse(base_url).hostname or "").lower()
    # GitHub 仓库页的图基本是 README 截图 / 自动分享卡，不适合当 4:5 封面
    if host.endswith("github.com") or host.endswith("githubusercontent.com"):
        return ""
    embedded = _extract_embedded_article_html(html)
    if embedded:
        found = _first_content_image(embedded, base_url)
        if found:
            return found
    soup = BeautifulSoup(html, "html.parser")
    for prop in ("og:image", "twitter:image"):
        meta = soup.find("meta", attrs={"property": prop}) or soup.find(
            "meta", attrs={"name": prop}
        )
        if meta:
            url = urljoin(base_url, (meta.get("content") or "").strip())
            if _image_ok(url):
                return url
    return _first_content_image(html, base_url)


def _fetch_original(url: str) -> tuple[str, str]:
    """抓原文，返回 ``(正文纯文本, 封面图 URL)``。"""
    _assert_public_url(url)
    with httpx.Client(
        follow_redirects=True, timeout=8.0, headers={"User-Agent": _UA}
    ) as client:
        resp = client.get(url)
        resp.raise_for_status()
    if len(resp.content) > 2_000_000:
        raise ValueError("原文页面过大，放弃抓取")
    html = resp.text
    final_url = str(resp.url)
    cover_image = _extract_cover_image(html, final_url)

    # 央视网等站点：正文在脚本变量里，先把这层取出来
    embedded = _extract_embedded_article_html(html)
    if embedded:
        text = _plain_text(embedded)
        if len(text) >= 80:
            return text, cover_image

    try:
        from app.services.article_reader import extract_article

        article = extract_article(html, final_url)
        if article.get("content_html"):
            text = _plain_text(article["content_html"])
            if len(text) >= 80:
                return text, cover_image
    except Exception:  # noqa: BLE001 - 第三方页面结构千奇百怪，失败就换兜底
        pass

    soup = BeautifulSoup(html, "html.parser")
    for tag in soup(["script", "style", "noscript", "nav", "footer", "header", "aside", "form"]):
        tag.decompose()
    desc = ""
    meta = soup.find("meta", attrs={"name": "description"}) or soup.find(
        "meta", attrs={"property": "og:description"}
    )
    if meta:
        desc = (meta.get("content") or "").strip()
    paragraphs = [
        p.get_text(" ", strip=True)
        for p in soup.find_all("p")
        if len(p.get_text(" ", strip=True)) >= 24
    ]
    text = "\n".join(paragraphs[:12]).strip()
    if len(text) < 60:
        text = desc
    return text, cover_image


def _fetch_original_text(url: str) -> str:
    """兼容旧调用：只要正文。"""
    return _fetch_original(url)[0]


def _local_summary(text: str, limit: int = _SUMMARY_LIMIT) -> str:
    """本地抽取式摘要：按句号切句，取前几句到字数上限，不编造内容。"""
    # 图片说明（△浙江省径山村 / 图：…）对摘要没有信息量，先按行剔除
    lines = []
    for line in (text or "").splitlines():
        s = line.strip()
        if not s or s.startswith(("△", "▲", "图：", "图片来源")):
            continue
        lines.append(s)
    text = re.sub(r"\s+", " ", " ".join(lines)).strip()
    if not text:
        return ""
    sentences = re.split(r"(?<=[。！？!?；;])\s*", text)
    out = ""
    for sentence in sentences:
        sentence = sentence.strip()
        if len(sentence) < 8:
            continue
        if out and len(out) + len(sentence) > limit:
            break
        out += sentence
    if not out:
        out = text[:limit]
    return out if len(out) <= limit else out[:limit].rstrip() + "…"


async def _ai_summary(title: str, text: str, source: str) -> str | None:
    """让 LLM 写摘要；未配置 Key / 401 / 超时都返回 None，由调用方降级。"""
    from app.services import llm_service

    prompt = (
        "你是校园资讯编辑。请用中文为下面这篇资讯写一段摘要。要求："
        f"{_SUMMARY_LIMIT - 40}-{_SUMMARY_LIMIT} 字，只陈述原文事实，"
        "不分点、不加标题、不使用 emoji，不要编造原文没有的信息。\n"
        f"标题：{title}\n来源：{source}\n正文：{text[:3500]}"
    )
    try:
        result = await asyncio.wait_for(
            llm_service.complete(prompt, temperature=0.3, max_tokens=700),
            timeout=15,
        )
    except Exception as e:  # noqa: BLE001 - Key 失效/网络超时统一降级
        logger.info("[社区摘要] LLM 不可用，降级本地摘要：%s", e)
        return None
    result = (result or "").strip().strip('"“”')
    return result[: _SUMMARY_LIMIT * 2] or None


async def build_post_summary(post: CommunityPost) -> dict:
    """返回 {summary, ai_generated, source_links, source_url}。"""
    content = post.content or ""
    cache_key = (post.id, hashlib.sha1(content.encode("utf-8")).hexdigest())
    cached = _CACHE.get(cache_key)
    if cached is not None:
        return cached

    links = extract_source_links(content, post.title)
    body = _clean_post_text(content)
    summary = ""
    ai_generated = False

    # 汇总帖：正文是条目清单，用导语 + 前几条标题拼一段概览，
    # 避免摘要和正文第一行一字不差
    intro = body.split("\n", 1)[0].strip() if body else ""
    if len(links) >= 3:
        titles = [item["title"].strip() for item in links if item["title"].strip()]
        # 同一标题可能对应多个原文地址（转载/系列文），摘要里只保留一次
        titles = list(dict.fromkeys(titles))
        lead = intro.rstrip("：:，,。 ") if intro else f"本期汇总 {len(links)} 条资讯"
        if titles:
            summary = f"{lead}：{'；'.join(titles[:5])}" + ("等。" if len(titles) > 5 else "。")
            if len(summary) > _SUMMARY_LIMIT:
                summary = summary[: _SUMMARY_LIMIT - 1].rstrip() + "…"
        else:
            summary = intro
    elif body and len(body) <= 800:
        # 转发帖：正文本身通常就是资讯源给的摘要
        summary = _local_summary(body)
    elif body:
        summary = _local_summary(body)

    # 没有现成摘要，或正文里没有可用封面图 → 抓原文（摘要优先用现成的，图则补封面）
    cover_image = ""
    images_empty = (post.images or "").strip() in ("", "[]")
    need_cover = images_empty and "<img" not in content.lower()
    if links and (not summary or need_cover):
        source = _source_label(content)
        original = ""
        try:
            original, cover_image = await asyncio.wait_for(
                asyncio.to_thread(_fetch_original, links[0]["url"]), timeout=10
            )
        except Exception as e:  # noqa: BLE001
            logger.info("[社区摘要] 原文抓取失败 %s：%s", links[0]["url"], e)
        if not summary and original:
            ai_text = await _ai_summary(post.title, original, source)
            if ai_text:
                summary = ai_text
                ai_generated = True
            else:
                summary = _local_summary(original)

    if not summary and links:
        source = _source_label(content)
        summary = f"本条资讯来自{source}，主要内容为：{post.title}。点击下方原文链接查看完整报道。"

    result = {
        "summary": summary or None,
        "ai_generated": ai_generated,
        "source_links": links,
        "source_url": links[0]["url"] if links else None,
        "cover_image": cover_image or None,
    }
    if len(_CACHE) >= _CACHE_MAX:
        _CACHE.pop(next(iter(_CACHE)))
    _CACHE[cache_key] = result
    return result