"""外部资讯摘要补全：按需抓取原文并提取约 300 字摘要。

背景：HTML 抓取类资讯源（如央视新闻）只入库标题与链接，summary 为空；
详情页需要一段可读摘要。这里在管理员首次查看详情时按需抓取原文，
提取正文前约 300 字并回写 ExternalFeedItem.summary，后续直接命中缓存。

安全约束（SSRF）：
- 仅允许 http/https；
- 解析域名后拒绝内网 / 回环 / 链路本地 / 保留地址；
- 手动跟随最多 3 次重定向，每次重新校验目标地址；
- 超时 8s，正文最多读取 2MB。
"""
from __future__ import annotations

import ipaddress
import re
import socket
from urllib.parse import urljoin, urlparse

import httpx
from bs4 import BeautifulSoup

from app.services.article_reader import extract_article

SUMMARY_LIMIT = 300
MIN_SUMMARY_CHARS = 40
_MAX_BYTES = 2 * 1024 * 1024
_TIMEOUT = 8.0
_HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    ),
    "Accept": "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8",
    "Accept-Language": "zh-CN,zh;q=0.9,en;q=0.8",
}
_REDIRECT_CODES = {301, 302, 303, 307, 308}


class UnsafeUrlError(ValueError):
    """目标地址不是可安全抓取的公网 HTTP(S) 地址。"""


def _assert_public_url(url: str) -> None:
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https"):
        raise UnsafeUrlError("仅支持 http/https 链接")
    host = parsed.hostname
    if not host:
        raise UnsafeUrlError("链接缺少主机名")
    try:
        infos = socket.getaddrinfo(host, None)
    except OSError as exc:
        raise UnsafeUrlError("域名解析失败") from exc
    for info in infos:
        ip = ipaddress.ip_address(info[4][0])
        if (
            ip.is_private
            or ip.is_loopback
            or ip.is_link_local
            or ip.is_reserved
            or ip.is_multicast
            or ip.is_unspecified
        ):
            raise UnsafeUrlError("不允许访问内网地址")


def _decode(content: bytes, content_type: str) -> str:
    match = re.search(r"charset=([\w-]+)", content_type, re.I)
    encodings = [match.group(1)] if match else []
    encodings += ["utf-8", "gb18030"]
    for encoding in encodings:
        try:
            return content.decode(encoding)
        except (LookupError, UnicodeDecodeError):
            continue
    return content.decode("utf-8", errors="replace")


def _fetch_html(url: str) -> str | None:
    """抓取公网 HTML；非 HTML、超限或重定向异常返回 None。"""
    current = url
    with httpx.Client(timeout=_TIMEOUT, headers=_HEADERS, follow_redirects=False) as client:
        for _ in range(4):
            _assert_public_url(current)
            with client.stream("GET", current) as resp:
                if resp.status_code in _REDIRECT_CODES:
                    location = resp.headers.get("location")
                    if not location:
                        return None
                    current = urljoin(current, location)
                    continue
                if resp.status_code >= 400:
                    return None
                content_type = resp.headers.get("content-type", "")
                if "html" not in content_type.lower():
                    return None
                buf = bytearray()
                for chunk in resp.iter_bytes():
                    buf.extend(chunk)
                    if len(buf) >= _MAX_BYTES:
                        break
                return _decode(bytes(buf), content_type)
        return None


def _clean(text: str) -> str:
    return re.sub(r"\s+", " ", text or "").strip()


def _cut_summary(text: str, limit: int = SUMMARY_LIMIT) -> str:
    text = _clean(text)
    if len(text) <= limit:
        return text
    head = text[:limit]
    # 尽量在句末断开，避免半句话结尾
    cut = max(head.rfind("。"), head.rfind("！"), head.rfind("？"), head.rfind(". "))
    if cut >= limit - 60:
        head = head[: cut + 1]
    return head.rstrip("，,、；;：: ") + "…"


def _meta_description(soup: BeautifulSoup) -> str:
    for attrs in (
        {"name": "description"},
        {"property": "og:description"},
        {"name": "twitter:description"},
    ):
        tag = soup.find("meta", attrs=attrs)
        if tag and tag.get("content"):
            text = _clean(str(tag["content"]))
            if len(text) >= MIN_SUMMARY_CHARS:
                return text
    return ""


def _is_chrome(text: str) -> bool:
    """过滤面包屑 / 菜单 / 分享 / 日期等页面外壳文本。"""
    lowered = text.lower()
    if lowered.startswith(
        (
            "breadcrumb",
            "skip to",
            "menu",
            "search",
            "share",
            "sign in",
            "log in",
            "cookie",
            "subscribe",
            "follow us",
        )
    ):
        return True
    # 以日期开头的版权/导航行，如 "Dec 09, 2026 | ..." / "December 9, 2026 Global Affairs"
    if re.match(r"^[A-Z][a-z]{2,8}\.?\s+\d{1,2},\s+\d{4}", text):
        return True
    # 社交分享按钮拼接成的短行
    if "facebook" in lowered and "linkedin" in lowered:
        return True
    # 页脚版权 / 备案 / 责任编辑
    return any(
        marker in text.lower()
        for marker in ("icp备", "版权所有", "copyright", "责任编辑", "免责声明")
    )


def _paragraph_text(soup: BeautifulSoup) -> str:
    """按文档顺序拼接正文段落，过滤导航性短句。"""
    texts: list[str] = []
    for node in soup.find_all(["p", "blockquote"]):
        text = _clean(node.get_text(" ", strip=True))
        if len(text) < 30 or _is_chrome(text):
            continue
        texts.append(text)
    return " ".join(texts)


def summarize_html(html: str, url: str, limit: int = SUMMARY_LIMIT) -> str | None:
    """从 HTML 提取摘要：meta 描述 + 正文段落，正文不足时回退整页正文容器。"""
    soup = BeautifulSoup(html, "html.parser")
    meta = _meta_description(soup)
    paragraphs = _paragraph_text(soup)

    body = paragraphs
    if len(body) < MIN_SUMMARY_CHARS:
        try:
            article = extract_article(html, url)
        except Exception:  # 页面结构千奇百怪，解析失败不应影响详情页
            article = {}
        if article.get("kind") == "article" and article.get("content_html"):
            body = _clean(
                BeautifulSoup(article["content_html"], "html.parser").get_text(" ", strip=True)
            )

    if meta and meta not in body:
        text = f"{meta} {body}".strip()
    else:
        text = body or meta
    if not text or len(text) < MIN_SUMMARY_CHARS:
        return None
    return _cut_summary(text, limit)


def build_summary(url: str | None, limit: int = SUMMARY_LIMIT) -> str | None:
    """抓取原文并返回约 ``limit`` 字摘要；失败返回 None。"""
    if not url:
        return None
    try:
        html = _fetch_html(url)
    except (UnsafeUrlError, httpx.HTTPError, OSError):
        return None
    if not html:
        return None
    try:
        return summarize_html(html, url, limit)
    except Exception:
        return None