package com.mian02.campus.module.community.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.ai.service.AiProviderService;
import com.mian02.campus.module.campus.service.ArticleReaderService;
import com.mian02.campus.module.community.entity.CommunityPost;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 交流社区帖子摘要（对应 Python app/services/community_summary.py）。
 *
 * 口径：
 * 1. 正文里本来就有摘要（转发帖的 summary 段、汇总帖导语）→ 直接用；
 * 2. 正文没有摘要但有原文链接 → 抓原文正文，先让 LLM 写摘要；
 * 3. LLM 未配置 / 调用失败 / 超时 → 退化为本地抽取式摘要，保证详情页始终有摘要；
 * 4. 都拿不到 → 用标题 + 来源拼一句兜底说明，不编造内容。
 *
 * 抓取与 LLM 都有超时；结果按「帖子 id + 正文哈希」缓存在进程内，同一条帖子反复打开不重复抓取。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommunitySummaryService {

    private static final int SUMMARY_LIMIT = 320;
    private static final int CACHE_MAX = 512;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    private static final Pattern URL_RE = Pattern.compile("https?://[^\\s，。；;、）)\\]】\"'<>]+");
    private static final Pattern NUMBERED_RE = Pattern.compile("^\\s*\\d+[.、]\\s*(.+?)\\s*$");
    private static final Pattern SOURCE_LINE_RE = Pattern.compile("^(来源|原文链接|原文)[：:]");
    private static final Pattern SOURCE_LABEL_RE = Pattern.compile("^来源[：:]\\s*(.+)$", Pattern.MULTILINE);
    private static final Pattern INLINE_IMG_RE = Pattern.compile("<img[^>]+src=[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPACE_RE = Pattern.compile("\\s+");
    private static final Pattern H_SPACE_RE = Pattern.compile("[ \t]+");

    private static final List<String> BAD_IMAGE_HINTS = List.of(
            "logo", "icon", "qrcode", "avatar", "spacer", "blank", "1x1", "pixel",
            "photoalbum/templet", "photoalbum/page/performance", "newslog",
            "opengraph.githubassets", "githubassets.com",
            "social_preview", "social-preview", "social_card", "social-card");

    private final AiProviderService providerService;
    private final ArticleReaderService articleReaderService;
    private final ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.ALWAYS)
            .build();

    private record CacheEntry(String hash, Map<String, Object> value) {
    }

    private final Map<Integer, CacheEntry> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, CacheEntry> eldest) {
                    return size() > CACHE_MAX;
                }
            });

    // ==================== 正文清洗与抽取 ====================

    /** HTML/纯文本统一成保留换行的纯文本（不用整段解析，避免未闭合 img 吞掉后续条目）。 */
    static String plainText(String raw) {
        String text = raw == null ? "" : raw;
        text = text.replaceAll("(?is)<script.*?</script>", " ");
        text = text.replaceAll("(?is)<style.*?</style>", " ");
        text = text.replaceAll("(?i)<br\\s*/?>", "\n");
        text = text.replaceAll("(?i)</(p|div|li|h[1-6]|tr)>", "\n");
        text = text.replaceAll("<[a-zA-Z/!][^>\\n]*>?", "");
        text = Parser.unescapeEntities(text, false).replace("\u00a0", " ");
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            String cleaned = H_SPACE_RE.matcher(line).replaceAll(" ").strip();
            if (!cleaned.isEmpty()) {
                lines.add(cleaned);
            }
        }
        return String.join("\n", lines);
    }

    /** 去掉来源行、原文链接行与自动整理落款，只留正文/摘要本身。 */
    static String cleanPostText(String content) {
        List<String> lines = new ArrayList<>();
        for (String raw : plainText(content).split("\n", -1)) {
            String line = raw.strip();
            if (line.isEmpty() || SOURCE_LINE_RE.matcher(line).find() || line.startsWith("—— 以上内容由")) {
                continue;
            }
            lines.add(line);
        }
        return String.join("\n", lines);
    }

    static String sourceLabel(String content) {
        Matcher m = SOURCE_LABEL_RE.matcher(plainText(content));
        return m.find() ? m.group(1).strip() : "外部资讯源";
    }

    /** 从正文里抽「原文链接」，并尽量配上条目标题（最多 8 条，按 URL 去重）。 */
    public static List<Map<String, Object>> extractSourceLinks(String content, String fallbackTitle) {
        List<Map<String, Object>> links = new ArrayList<>();
        String currentTitle = "";
        for (String raw : plainText(content).split("\n", -1)) {
            String line = raw.strip();
            if (line.isEmpty()) {
                continue;
            }
            Matcher numbered = NUMBERED_RE.matcher(line);
            if (numbered.matches()) {
                currentTitle = numbered.group(1).strip();
                continue;
            }
            if (!SOURCE_LINE_RE.matcher(line).find()) {
                continue;
            }
            Matcher urls = URL_RE.matcher(line);
            while (urls.find()) {
                String url = stripUrlTail(urls.group());
                if (url.contains("…") || url.length() < 12) {
                    continue;
                }
                Map<String, Object> link = new LinkedHashMap<>();
                link.put("title", currentTitle.isEmpty() ? (fallbackTitle == null ? "" : fallbackTitle) : currentTitle);
                link.put("url", url);
                links.add(link);
            }
        }
        Set<String> seen = new LinkedHashSet<>();
        List<Map<String, Object>> unique = new ArrayList<>();
        for (Map<String, Object> item : links) {
            if (seen.add((String) item.get("url"))) {
                unique.add(item);
            }
        }
        return unique.size() > 8 ? new ArrayList<>(unique.subList(0, 8)) : unique;
    }

    private static String stripUrlTail(String url) {
        String tail = ".,;:!?)]}，。；：！？）】";
        int end = url.length();
        while (end > 0 && tail.indexOf(url.charAt(end - 1)) >= 0) {
            end--;
        }
        return url.substring(0, end);
    }

    /** 判断一张图是否适合当封面（过滤分享卡/logo/占位图）。 */
    public static boolean isUsableCover(String url) {
        return imageOk(url);
    }

    private static boolean imageOk(String url) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            return false;
        }
        String low = url.toLowerCase(Locale.ROOT);
        for (String hint : BAD_IMAGE_HINTS) {
            if (low.contains(hint)) {
                return false;
            }
        }
        return true;
    }

    /** 从正文 HTML 片段里取第一张可用图（不发网络请求）。 */
    public static String extractInlineCover(String content) {
        Matcher m = INLINE_IMG_RE.matcher(content == null ? "" : content);
        String url = m.find() ? m.group(1).strip() : "";
        return imageOk(url) ? url : "";
    }

    static String localSummary(String text, int limit) {
        List<String> lines = new ArrayList<>();
        for (String raw : (text == null ? "" : text).split("\n", -1)) {
            String s = raw.strip();
            if (s.isEmpty() || s.startsWith("△") || s.startsWith("▲")
                    || s.startsWith("图：") || s.startsWith("图片来源")) {
                continue;
            }
            lines.add(s);
        }
        String joined = SPACE_RE.matcher(String.join(" ", lines)).replaceAll(" ").strip();
        if (joined.isEmpty()) {
            return "";
        }
        String out = "";
        for (String sentence : joined.split("(?<=[。！？!?；;])\\s*")) {
            String s = sentence.strip();
            if (s.length() < 8) {
                continue;
            }
            if (!out.isEmpty() && out.length() + s.length() > limit) {
                break;
            }
            out += s;
        }
        if (out.isEmpty()) {
            out = joined.substring(0, Math.min(limit, joined.length()));
        }
        return out.length() <= limit ? out : out.substring(0, limit).stripTrailing() + "…";
    }

    // ==================== 摘要主流程 ====================

    public Map<String, Object> build(CommunityPost post) {
        String content = post.getContent() == null ? "" : post.getContent();
        String hash = sha1(content);
        CacheEntry cached = cache.get(post.getId());
        if (cached != null && hash.equals(cached.hash())) {
            return cached.value();
        }

        List<Map<String, Object>> links = extractSourceLinks(content, post.getTitle());
        String body = cleanPostText(content);
        String summary = "";
        boolean aiGenerated = false;

        String intro = body.contains("\n") ? body.substring(0, body.indexOf('\n')).strip() : body.strip();
        if (links.size() >= 3) {
            List<String> titles = new ArrayList<>();
            for (Map<String, Object> link : links) {
                String title = String.valueOf(link.get("title") == null ? "" : link.get("title")).strip();
                if (!title.isEmpty() && !titles.contains(title)) {
                    titles.add(title);
                }
            }
            String lead = intro.isEmpty() ? "本期汇总 " + links.size() + " 条资讯" : stripLeadTail(intro);
            if (!titles.isEmpty()) {
                StringBuilder sb = new StringBuilder(lead).append("：");
                sb.append(String.join("；", titles.subList(0, Math.min(5, titles.size()))));
                sb.append(titles.size() > 5 ? "等。" : "。");
                summary = sb.toString();
                if (summary.length() > SUMMARY_LIMIT) {
                    summary = summary.substring(0, SUMMARY_LIMIT - 1).stripTrailing() + "…";
                }
            } else {
                summary = intro;
            }
        } else if (!body.isEmpty()) {
            summary = localSummary(body, SUMMARY_LIMIT);
        }

        // 没有现成摘要，或正文里没有可用封面图 → 抓原文（摘要优先用现成的，图则补封面）
        String coverImage = "";
        String images = post.getImages() == null ? "" : post.getImages();
        boolean imagesEmpty = images.strip().isEmpty() || "[]".equals(images.strip());
        boolean needCover = imagesEmpty && !content.toLowerCase(Locale.ROOT).contains("<img");
        if (!links.isEmpty() && (summary.isEmpty() || needCover)) {
            String source = sourceLabel(content);
            String original = "";
            try {
                Original fetched = fetchOriginal(String.valueOf(links.get(0).get("url")));
                original = fetched.text();
                coverImage = fetched.cover();
            } catch (Exception e) {
                log.info("[社区摘要] 原文抓取失败 {}：{}", links.get(0).get("url"), e.getMessage());
            }
            if (summary.isEmpty() && !original.isEmpty()) {
                String aiText = aiSummary(post.getTitle(), original, source);
                if (aiText != null) {
                    summary = aiText;
                    aiGenerated = true;
                } else {
                    summary = localSummary(original, SUMMARY_LIMIT);
                }
            }
        }

        if (summary.isEmpty() && !links.isEmpty()) {
            String source = sourceLabel(content);
            summary = "本条资讯来自" + source + "，主要内容为：" + post.getTitle()
                    + "。点击下方原文链接查看完整报道。";
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", summary.isEmpty() ? null : summary);
        result.put("ai_generated", aiGenerated);
        result.put("source_links", links);
        result.put("source_url", links.isEmpty() ? null : links.get(0).get("url"));
        result.put("cover_image", coverImage.isEmpty() ? null : coverImage);
        cache.put(post.getId(), new CacheEntry(hash, result));
        return result;
    }

    private static String stripLeadTail(String intro) {
        String tail = "：:，,。 ";
        int end = intro.length();
        while (end > 0 && tail.indexOf(intro.charAt(end - 1)) >= 0) {
            end--;
        }
        return intro.substring(0, end);
    }

    private static String sha1(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return text;
        }
    }

    // ==================== LLM 摘要 ====================

    private String aiSummary(String title, String text, String source) {
        String prompt = "你是校园资讯编辑。请用中文为下面这篇资讯写一段摘要。要求："
                + (SUMMARY_LIMIT - 40) + "-" + SUMMARY_LIMIT + " 字，只陈述原文事实，"
                + "不分点、不加标题、不使用 emoji，不要编造原文没有的信息。\n"
                + "标题：" + title + "\n来源：" + source + "\n正文："
                + text.substring(0, Math.min(3500, text.length()));
        try {
            AiProviderService.ResolvedProvider cfg = providerService.resolveChat();
            if (!cfg.hasKey() || cfg.baseUrl() == null || cfg.baseUrl().isBlank()) {
                return null;
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", cfg.model());
            payload.put("messages", List.of(Map.of("role", "user", "content", prompt)));
            payload.put("temperature", 0.3);
            payload.put("max_tokens", 700);
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(cfg.baseUrl().replaceAll("/+$", "") + "/chat/completions"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + cfg.apiKey().trim())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + response.statusCode());
            }
            String content = objectMapper.readTree(response.body())
                    .path("choices").path(0).path("message").path("content").asText("");
            String result = stripQuotes(content == null ? "" : content.strip());
            if (result.isEmpty()) {
                return null;
            }
            return result.length() > SUMMARY_LIMIT * 2 ? result.substring(0, SUMMARY_LIMIT * 2) : result;
        } catch (Exception e) {
            log.info("[社区摘要] LLM 不可用，降级本地摘要：{}", e.getMessage());
            return null;
        }
    }

    private static String stripQuotes(String text) {
        int start = 0;
        int end = text.length();
        String quotes = "\"“”";
        while (start < end && quotes.indexOf(text.charAt(start)) >= 0) {
            start++;
        }
        while (end > start && quotes.indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        return text.substring(start, end);
    }

    // ==================== 原文抓取 ====================

    private record Original(String text, String cover) {
    }

    private Original fetchOriginal(String url) throws Exception {
        assertPublicUrl(url);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url.trim()))
                .timeout(Duration.ofSeconds(8))
                .header("User-Agent", UA)
                .GET()
                .build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("HTTP " + response.statusCode());
        }
        byte[] raw = response.body();
        if (raw.length > MAX_BYTES) {
            throw new IllegalStateException("原文页面过大，放弃抓取");
        }
        String contentType = response.headers().firstValue("content-type").orElse("");
        String html = decode(raw, contentType);
        String finalUrl = response.uri().toString();
        String cover = extractCoverImage(html, finalUrl);

        String embedded = extractEmbeddedArticleHtml(html);
        if (!embedded.isEmpty()) {
            String text = plainText(embedded);
            if (text.length() >= 80) {
                return new Original(text, cover);
            }
        }

        try {
            Map<String, Object> article = articleReaderService.extractArticle(html, finalUrl);
            if (article.get("content_html") instanceof String contentHtml && !contentHtml.isEmpty()) {
                String text = plainText(contentHtml);
                if (text.length() >= 80) {
                    return new Original(text, cover);
                }
            }
        } catch (Exception ignored) {
            // 第三方页面结构千奇百怪，失败就换兜底
        }

        Document doc = Jsoup.parse(html, finalUrl);
        doc.select("script, style, noscript, nav, footer, header, aside, form").remove();
        String desc = "";
        Element meta = doc.selectFirst("meta[name=description]");
        if (meta == null) {
            meta = doc.selectFirst("meta[property=og:description]");
        }
        if (meta != null) {
            desc = meta.attr("content").strip();
        }
        List<String> paragraphs = new ArrayList<>();
        for (Element p : doc.select("p")) {
            String text = p.text().strip();
            if (text.length() >= 24) {
                paragraphs.add(text);
            }
            if (paragraphs.size() >= 12) {
                break;
            }
        }
        String text = String.join("\n", paragraphs).strip();
        if (text.length() < 60) {
            text = desc;
        }
        return new Original(text, cover);
    }

    private static void assertPublicUrl(String url) {
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("原文地址不合法");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                || uri.getHost() == null || uri.getHost().isEmpty()) {
            throw new IllegalArgumentException("原文地址不合法");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(uri.getHost());
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("原文域名无法解析");
        }
        for (InetAddress address : addresses) {
            if (address.isSiteLocalAddress() || address.isLoopbackAddress()
                    || address.isLinkLocalAddress() || address.isMulticastAddress()
                    || address.isAnyLocalAddress()) {
                throw new IllegalArgumentException("原文地址指向内网，已拒绝抓取");
            }
        }
    }

    private static String decode(byte[] raw, String contentType) {
        Matcher matcher = Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE).matcher(contentType);
        if (matcher.find()) {
            try {
                return new String(raw, Charset.forName(matcher.group(1)));
            } catch (Exception ignored) {
                // 换默认编码
            }
        }
        return new String(raw, StandardCharsets.UTF_8);
    }

    private static String extractEmbeddedArticleHtml(String html) {
        for (String name : List.of("contentdate", "articleBody", "article_content", "content")) {
            Matcher m = Pattern.compile("var\\s+" + name + "\\s*=\\s*'(.*?)'\\s*(?:;|\\r?\\n|</script>)",
                    Pattern.DOTALL).matcher(html);
            if (!m.find()) {
                continue;
            }
            String raw = m.group(1)
                    .replace("\\'", "'")
                    .replace("\\\"", "\"")
                    .replace("\\n", "\n")
                    .replace("\\t", " ")
                    .replace("\\\\", "\\");
            if (raw.length() > 200) {
                return raw;
            }
        }
        return "";
    }

    private static String extractCoverImage(String html, String baseUrl) {
        String host = "";
        try {
            host = URI.create(baseUrl).getHost();
        } catch (Exception ignored) {
            // 保持空
        }
        host = host == null ? "" : host.toLowerCase(Locale.ROOT);
        if (host.endsWith("github.com") || host.endsWith("githubusercontent.com")) {
            return "";
        }
        String embedded = extractEmbeddedArticleHtml(html);
        if (!embedded.isEmpty()) {
            String found = firstContentImage(embedded, baseUrl);
            if (!found.isEmpty()) {
                return found;
            }
        }
        Document doc = Jsoup.parse(html, baseUrl);
        for (String prop : List.of("og:image", "twitter:image")) {
            Element tag = null;
            for (Element meta : doc.select("meta")) {
                if (prop.equals(meta.attr("property")) || prop.equals(meta.attr("name"))) {
                    tag = meta;
                    break;
                }
            }
            if (tag != null) {
                String url = resolveUrl(baseUrl, tag.attr("content").strip());
                if (imageOk(url)) {
                    return url;
                }
            }
        }
        return firstContentImage(html, baseUrl);
    }

    private static String firstContentImage(String html, String baseUrl) {
        Document doc = Jsoup.parse(html, baseUrl);
        for (Element img : doc.select("img")) {
            String src = img.attr("src");
            if (src.isEmpty()) {
                src = img.attr("data-src");
            }
            if (src.isEmpty()) {
                src = img.attr("data-original");
            }
            if (src.isEmpty()) {
                continue;
            }
            String url = resolveUrl(baseUrl, src.strip());
            if (imageOk(url)) {
                return url;
            }
        }
        return "";
    }

    private static String resolveUrl(String baseUrl, String location) {
        try {
            return URI.create(baseUrl).resolve(location).toString();
        } catch (Exception e) {
            return location;
        }
    }
}
