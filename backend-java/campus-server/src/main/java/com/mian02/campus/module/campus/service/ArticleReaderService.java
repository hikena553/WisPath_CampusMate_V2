package com.mian02.campus.module.campus.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 校内页面阅读器（对应 Python app/services/article_reader.py）。
 *
 * <p>校站都设 X-Frame-Options: SAMEORIGIN，不能 iframe；这里由后端代抓 + 白名单校验
 * （仅 *.mycc.edu.cn）+ 正文净化后返回。内容页返回正文与附件，列表页返回链接清单。</p>
 */
@Service
public class ArticleReaderService {

    public static final String ALLOWED_HOST_SUFFIX = "mycc.edu.cn";

    /** 正文判定的最小文本长度：低于该值视为「列表页」而非「内容页」 */
    private static final int MIN_ARTICLE_CHARS = 180;
    private static final int MAX_LINKS = 80;
    private static final int MAX_ATTACHMENTS = 10;
    private static final Duration TIMEOUT = Duration.ofSeconds(12);

    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    /** 正文容器候选选择器；前 STRONG_SELECTOR_COUNT 项是各 CMS 专用容器，命中即可信 */
    private static final List<String> CONTENT_SELECTORS = List.of(
            "div.v_news_content", "div#vsb_content", "div#vsb_content_2", "div.wp_articlecontent",
            "div.v_news_content_box", "div.Article_Content", "div.article-content", "div.articleContent",
            "div.art_content", "div.news_content", "div.newscon", "div.show_content", "div.entry-content",
            "div.main-content", "div.content", "div#content", "div.cont", "div.txt", "article");
    private static final int STRONG_SELECTOR_COUNT = 13;

    private static final List<String> HEADER_SELECTORS = List.of(
            "div.art-tit", "div.cont-tit", "div.article-title", "div.news_title",
            "div.news-title", "div.info", "div.article-info", "div.pub-info");

    private static final List<String> TITLE_SELECTORS = List.of(
            "meta[property='og:title']", "h1", "div.article-title", "div.news_title",
            "h2.title", "div.title", "title");

    private static final List<String> STRIP_TAGS = List.of(
            "script", "style", "noscript", "iframe", "object", "embed", "form", "svg", "canvas");

    /** 正文由脚本注入的站点：原页渲染必然白屏，只能走纯净正文 */
    private static final List<String> JS_ONLY_HOSTS = List.of("lib.mycc.edu.cn", "passport2.chaoxing.com");

    private static final Pattern DATE_RE = Pattern.compile("(\\d{4})\\s*[-/年.]\\s*(\\d{1,2})\\s*[-/月.]\\s*(\\d{1,2})");
    private static final Pattern ALIGN_STYLE_RE =
            Pattern.compile("text-align\\s*:\\s*(left|right|center|justify)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTACH_EXT_RE =
            Pattern.compile("\\.(pdf|docx?|xlsx?|pptx?|zip|rar|7z|txt)(?:$|[?#])", Pattern.CASE_INSENSITIVE);
    private static final List<String> ATTACH_HREF_HINTS = List.of("download.jsp", "downloadattachurl", "wbfileid");
    private static final Pattern ATTACH_NAME_PREFIX = Pattern.compile("^附件\\s*[：:]\\s*");
    private static final Pattern TITLE_SPLIT = Pattern.compile("\\s*[-|_—]\\s*");
    private static final Pattern WS = Pattern.compile("\\s+");

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(TIMEOUT)
            .build();

    /** 非白名单地址（接口层转 400）。 */
    public static class UrlNotAllowedException extends RuntimeException {
        public UrlNotAllowedException(String message) {
            super(message);
        }
    }

    /** 抓取失败（接口层转 502）。 */
    public static class PageFetchException extends RuntimeException {
        public PageFetchException(String message) {
            super(message);
        }
    }

    /** 抓取结果：最终地址 + 解码后的 HTML。 */
    public record FetchedPage(String finalUrl, String html) {
    }

    // ==================== 白名单与抓取 ====================

    public boolean isAllowedUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                return false;
            }
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return false;
            }
            host = host.toLowerCase(Locale.ROOT);
            return host.equals(ALLOWED_HOST_SUFFIX) || host.endsWith("." + ALLOWED_HOST_SUFFIX);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** 该地址是否只能靠 JS 渲染（前端据此隐藏「原页渲染」）。 */
    public boolean requiresJs(String url) {
        String host = hostOf(url);
        if (host.isEmpty()) {
            return false;
        }
        return JS_ONLY_HOSTS.stream().anyMatch(h -> host.equals(h) || host.endsWith("." + h));
    }

    private static String hostOf(String url) {
        try {
            String host = URI.create(url == null ? "" : url).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    public FetchedPage fetchHtml(String url) {
        if (!isAllowedUrl(url)) {
            throw new UrlNotAllowedException("仅支持校内站点链接");
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(url.trim()))
                .timeout(TIMEOUT)
                .header("User-Agent", UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                .GET()
                .build();
        HttpResponse<byte[]> resp;
        try {
            resp = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new PageFetchException("无法访问该页面（网络异常）");
        }
        if (resp.statusCode() >= 400) {
            throw new PageFetchException("页面返回 " + resp.statusCode());
        }
        String contentType = resp.headers().firstValue("content-type").orElse("");
        String finalUrl = resp.uri() == null ? url : resp.uri().toString();
        return new FetchedPage(finalUrl, decode(resp.body(), contentType));
    }

    /** 按 Content-Type 声明解码；缺失时依次尝试 utf-8 / gb18030（老站常用 gb2312）。 */
    private static String decode(byte[] raw, String contentType) {
        String charset = null;
        Matcher m = Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE).matcher(contentType);
        if (m.find()) {
            charset = m.group(1);
        }
        List<String> candidates = new ArrayList<>();
        if (charset != null) {
            candidates.add(charset);
        }
        candidates.addAll(List.of("utf-8", "gb18030", "latin-1"));
        for (String enc : candidates) {
            try {
                Charset cs = Charset.forName(enc);
                return cs.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
            } catch (Exception ignored) {
                // 换下一个编码继续尝试
            }
        }
        return new String(raw, StandardCharsets.UTF_8);
    }

    // ==================== 解析 ====================

    /**
     * 纯解析：内容页（正文 ≥ 180 字）返回 kind=article，否则视为列表页返回 kind=links。
     */
    public Map<String, Object> extractArticle(String html, String url) {
        Document doc = Jsoup.parse(html, url);
        Element baseTag = doc.selectFirst("base[href]");
        String baseUrl = baseTag != null ? resolve(url, baseTag.attr("href")) : url;

        String title = extractTitle(doc);
        if (title.isEmpty()) {
            String path = URI.create(url).getPath();
            String last = path == null ? "" : path.substring(path.lastIndexOf('/') + 1);
            title = last.isEmpty() ? "校内资讯" : last;
        }
        Element content = pickContent(doc);
        if (content != null) {
            String bodyText = textOf(content);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("kind", "article");
            out.put("title", title);
            out.put("date", extractDate(title, truncate(bodyText, 120), headerText(doc)));
            out.put("content_html", sanitize(content, baseUrl));
            out.put("links", List.of());
            out.put("attachments", collectAttachments(doc, baseUrl));
            out.put("source_url", url);
            return out;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kind", "links");
        out.put("title", title);
        out.put("date", extractDate(title));
        out.put("content_html", null);
        out.put("links", collectLinks(doc, baseUrl, url));
        out.put("attachments", List.of());
        out.put("source_url", url);
        return out;
    }

    /** 解析校内页面：抓取后交给 extractArticle。 */
    public Map<String, Object> readUrl(String url) {
        FetchedPage page = fetchHtml(url);
        return extractArticle(page.html(), page.finalUrl());
    }

    private static String textOf(Element node) {
        return WS.matcher(node.text()).replaceAll(" ").trim();
    }

    private static String extractTitle(Document doc) {
        for (String sel : TITLE_SELECTORS) {
            Element el = doc.selectFirst(sel);
            if (el == null) {
                continue;
            }
            String value = "meta".equals(el.tagName()) ? el.attr("content") : el.text();
            value = value == null ? "" : value.trim();
            if (!value.isEmpty()) {
                String[] parts = TITLE_SPLIT.split(value, 2);
                return parts.length > 0 && !parts[0].trim().isEmpty() ? parts[0].trim() : value;
            }
        }
        return "";
    }

    private static String extractDate(String... texts) {
        for (String t : texts) {
            if (t == null) {
                continue;
            }
            Matcher m = DATE_RE.matcher(t);
            if (m.find()) {
                return String.format("%s-%02d-%02d", m.group(1),
                        Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            }
        }
        return null;
    }

    private static String headerText(Document doc) {
        List<String> parts = new ArrayList<>();
        for (String sel : HEADER_SELECTORS) {
            for (Element node : doc.select(sel)) {
                String text = textOf(node);
                // 头部块通常很短；过长说明选择器命中了整页容器，不可信
                if (!text.isEmpty() && text.length() < 300) {
                    parts.add(text);
                }
            }
        }
        return String.join(" ", parts);
    }

    /** 候选容器里取正文：专用选择器命中即返回，通用选择器取最长且需超过长度门槛。 */
    private static Element pickContent(Document doc) {
        Element best = null;
        int bestLen = 0;
        for (int idx = 0; idx < CONTENT_SELECTORS.size(); idx++) {
            String sel = CONTENT_SELECTORS.get(idx);
            if (idx < STRONG_SELECTOR_COUNT) {
                Element node = doc.selectFirst(sel);
                if (node != null) {
                    return node;
                }
            }
            for (Element node : doc.select(sel)) {
                int length = textOf(node).length();
                if (length > bestLen) {
                    best = node;
                    bestLen = length;
                }
            }
        }
        return best != null && bestLen >= MIN_ARTICLE_CHARS ? best : null;
    }

    /** 净化正文：移除脚本/样式/表单与事件属性，相对地址改写为绝对地址。 */
    private static String sanitize(Element node, String baseUrl) {
        for (Element tag : node.select(String.join(", ", STRIP_TAGS))) {
            tag.remove();
        }
        for (Element tag : node.getAllElements()) {
            if (tag == node) {
                continue;
            }
            for (Attribute attr : new ArrayList<>(tag.attributes().asList())) {
                String low = attr.getKey().toLowerCase(Locale.ROOT);
                if (low.startsWith("on") || low.equals("class") || low.equals("id")) {
                    tag.removeAttr(attr.getKey());
                } else if (low.equals("style")) {
                    Matcher align = ALIGN_STYLE_RE.matcher(attr.getValue());
                    if (align.find()) {
                        tag.attr(attr.getKey(), "text-align: " + align.group(1).toLowerCase(Locale.ROOT));
                    } else {
                        tag.removeAttr(attr.getKey());
                    }
                }
            }
            if ("img".equals(tag.tagName())) {
                String src = tag.attr("src");
                if (src.isEmpty()) {
                    src = tag.attr("data-src");
                }
                if (src.isEmpty()) {
                    src = tag.attr("data-original");
                }
                if (src.isEmpty()) {
                    tag.remove();
                    continue;
                }
                tag.attr("src", resolve(baseUrl, src));
            }
            if ("a".equals(tag.tagName())) {
                String href = tag.attr("href");
                if (!href.isEmpty()) {
                    tag.attr("href", resolve(baseUrl, href));
                }
                tag.removeAttr("target");
            }
            if ("table".equals(tag.tagName()) || "td".equals(tag.tagName()) || "th".equals(tag.tagName())) {
                tag.removeAttr("width");
            }
        }
        return node.html();
    }

    /** 正文之外的附件下载链接（校站常把「附件【xxx】」放在正文容器外）。 */
    private static List<Map<String, Object>> collectAttachments(Document doc, String baseUrl) {
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Element a : doc.select("a[href]")) {
            String href = a.attr("href").trim();
            if (href.isEmpty() || href.startsWith("#") || href.startsWith("javascript:")
                    || href.startsWith("mailto:") || href.startsWith("tel:")) {
                continue;
            }
            String absolute = resolve(baseUrl, href);
            if (!isAllowedStatic(absolute)) {
                continue;
            }
            String text = textOf(a);
            if (text.isEmpty()) {
                continue;
            }
            String lower = absolute.toLowerCase(Locale.ROOT);
            boolean isFile = ATTACH_EXT_RE.matcher(absolute).find()
                    || ATTACH_HREF_HINTS.stream().anyMatch(lower::contains);
            if (!isFile && !ATTACH_EXT_RE.matcher(text).find()) {
                continue;
            }
            if (!seen.add(absolute)) {
                continue;
            }
            String name = ATTACH_NAME_PREFIX.matcher(text).replaceFirst("").trim();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", name.isEmpty() ? "附件" : name);
            item.put("url", absolute);
            out.add(item);
            if (out.size() >= MAX_ATTACHMENTS) {
                break;
            }
        }
        return out;
    }

    private static boolean isAllowedStatic(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                return false;
            }
        } catch (IllegalArgumentException e) {
            return false;
        }
        String host = hostOf(url);
        if (host.isEmpty()) {
            return false;
        }
        return host.equals(ALLOWED_HOST_SUFFIX) || host.endsWith("." + ALLOWED_HOST_SUFFIX);
    }

    /** 列表页：抽取校内文章链接（标题 / 绝对地址 / 日期）。 */
    private static List<Map<String, Object>> collectLinks(Document doc, String baseUrl, String sourceUrl) {
        List<Map<String, Object>> links = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Element a : doc.select("a[href]")) {
            String href = a.attr("href").trim();
            if (href.isEmpty() || href.startsWith("#") || href.startsWith("javascript:")
                    || href.startsWith("mailto:") || href.startsWith("tel:")) {
                continue;
            }
            String absolute = resolve(baseUrl, href);
            if (!isAllowedStatic(absolute)) {
                continue;
            }
            if (stripSlash(absolute).equals(stripSlash(sourceUrl))) {
                continue;
            }
            String text = textOf(a);
            if (text.length() < 4) {
                continue;
            }
            if (!seen.add(absolute)) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("title", truncate(text, 120));
            item.put("url", absolute);
            item.put("date", extractDate(text, a.attr("title"), nearbyText(a)));
            links.add(item);
            if (links.size() >= MAX_LINKS) {
                break;
            }
        }
        return links;
    }

    private static String nearbyText(Element a) {
        Element parent = a.parent();
        return parent == null ? "" : textOf(parent);
    }

    private static String stripSlash(String value) {
        return value == null ? "" : value.replaceAll("/+$", "");
    }

    private static String truncate(String value, int max) {
        return value.length() > max ? value.substring(0, max) : value;
    }

    /** urljoin 语义：解析失败时退回字符串拼接，避免相对链接直接丢成空。 */
    public static String resolve(String baseUrl, String href) {
        if (href == null) {
            return "";
        }
        String h = href.trim();
        if (h.isEmpty()) {
            return baseUrl;
        }
        try {
            URI base = URI.create(baseUrl.trim());
            return base.resolve(h).toString();
        } catch (IllegalArgumentException e) {
            if (h.startsWith("http")) {
                return h;
            }
            return stripSlash(baseUrl) + "/" + h.replaceAll("^/+", "");
        }
    }
}
