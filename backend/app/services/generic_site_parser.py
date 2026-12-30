"""通用官网解析器：按 URL 直抓首页/列表页，宽松提取候选链接（标题 + 绝对链接 + 邻近日期）。

与绵城院专用爬虫解耦；站点结构不统一时只做兜底，失败或无 URL 返回空列表。
"""
import re
from urllib.parse import urljoin

from bs4 import BeautifulSoup

_DATE_RE = re.compile(r"(\d{4})\s*[-./年]\s*(\d{1,2})\s*[-./月]\s*(\d{1,2})\s*日?")
_PLACEHOLDER_TITLES = {
    "首页", "登录", "注册", "更多", "更多查看", "更多内容", "联系我们", "关于我们",
    "网站地图", "搜索", "返回顶部", "EN", "English",
}
_TITLE_MAX = 40


def _extract_date(anchor) -> str | None:
    around = anchor.get_text(strip=True)
    parent = anchor.parent
    if parent is not None:
        around = parent.get_text(strip=True)
    m = _DATE_RE.search(around)
    if m:
        return f"{m.group(1)}-{int(m.group(2)):02d}-{int(m.group(3)):02d}"
    return None


def parse(html: str, base_url: str, limit: int = 15) -> list[dict]:
    """解析页面 HTML，返回 [{source, title, url, date, image_url}]，缺字段为空。"""
    out: list[dict] = []
    if not html:
        return out
    soup = BeautifulSoup(html, "html.parser")
    seen: set[str] = set()
    for anchor in soup.select("a[href]"):
        title = anchor.get_text(strip=True)
        href = urljoin(base_url, anchor.get("href", ""))
        if len(title) < 6 or not href.startswith("http"):
            continue
        if href.endswith("#"):
            continue
        if title in _PLACEHOLDER_TITLES:
            continue
        if href in seen:
            continue
        seen.add(href)
        if len(title) > _TITLE_MAX:
            title = title[:_TITLE_MAX]
        out.append({
            "source": "website",
            "title": title,
            "url": href,
            "date": _extract_date(anchor),
            "image_url": None,
        })
        if len(out) >= limit:
            break
    return out
