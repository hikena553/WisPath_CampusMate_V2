package com.mian02.campus.module.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.campus.service.ArticleReaderService;
import com.mian02.campus.module.content.entity.ExternalFeedItem;
import com.mian02.campus.module.content.mapper.ExternalFeedItemMapper;
import com.mian02.campus.module.resource.entity.StudyResource;
import com.mian02.campus.module.resource.mapper.StudyResourceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 管理端统一内容列表：学习资源（study）与外部资讯（feed）归一化分页，
 * 以及外部资讯摘要按需抓取回写。语义对齐 Python
 * `app/api/admin/contents.py` 与 `app/services/content_summary.py`。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminContentService {

    private static final Set<String> CONTENT_TYPES = Set.of("all", "study", "feed");
    private static final Map<String, String> STUDY_STATUS_LABELS =
            Map.of("published", "已发布", "draft", "草稿");
    private static final Map<String, String> FEED_STATUS_LABELS =
            Map.of("approved", "已通过", "pending", "待审核", "rejected", "已驳回");
    private static final Map<String, String> STUDY_TYPE_LABELS =
            Map.of("course", "课程", "document", "文档", "video", "视频", "link", "外链");
    private static final Map<String, String> FEED_TYPE_LABELS = Map.of(
            "papers", "AI 论文",
            "opensource", "开源项目榜",
            "agents", "智能体榜",
            "news", "时政要闻",
            "ai_news", "AI 行业",
            "rankings", "权威排行榜",
            "cn_ai", "国产模型",
            "career", "招考公告",
            "gig", "兼职接单");

    private static final int SUMMARY_LIMIT = 300;
    private static final int MIN_SUMMARY_CHARS = 40;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final Set<Integer> REDIRECT_CODES = Set.of(301, 302, 303, 307, 308);
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0 Safari/537.36";
    private static final Pattern TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern SPACE_PATTERN = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern CHARSET_PATTERN =
            Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DATE_LINE_PATTERN =
            Pattern.compile("^[A-Z][a-z]{2,8}\\.?\\s+\\d{1,2},\\s+\\d{4}");

    private final StudyResourceMapper studyResourceMapper;
    private final ExternalFeedItemMapper feedItemMapper;
    private final ArticleReaderService articleReaderService;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    // ==================== 统一内容列表 ====================

    public Map<String, Object> list(String contentType, String q, String category, int page, int pageSize) {
        if (q != null && q.length() > 60) {
            throw BizException.unprocessable("q 不能超过 60 字");
        }
        if (category != null && category.length() > 30) {
            throw BizException.unprocessable("category 不能超过 30 字");
        }
        if (page < 1 || pageSize < 1 || pageSize > 100) {
            throw BizException.unprocessable("page/page_size 超出范围");
        }
        String type = CONTENT_TYPES.contains(contentType) ? contentType : "all";
        String kw = q == null ? "" : q.strip();
        String cat = category == null || category.isEmpty() ? null : category;

        List<Map<String, Object>> rows = new ArrayList<>();
        List<LocalDateTime> sortAts = new ArrayList<>();
        if (!"feed".equals(type)) {
            collectStudy(rows, sortAts, kw, cat);
        }
        if (!"study".equals(type)) {
            collectFeed(rows, sortAts, kw, cat);
        }

        Integer[] order = new Integer[rows.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> {
            LocalDateTime left = sortAts.get(a);
            LocalDateTime right = sortAts.get(b);
            if (left == null && right != null) {
                return 1;
            }
            if (left != null && right == null) {
                return -1;
            }
            if (left != null && right != null) {
                int cmp = right.compareTo(left);
                if (cmp != 0) {
                    return cmp;
                }
            }
            return Integer.compare((Integer) rows.get(b).get("id"), (Integer) rows.get(a).get("id"));
        });

        int total = rows.size();
        int totalPages = total == 0 ? 0 : (total + pageSize - 1) / pageSize;
        int from = Math.min((page - 1) * pageSize, total);
        int to = Math.min(from + pageSize, total);
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = from; i < to; i++) {
            items.add(rows.get(order[i]));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("total_pages", totalPages);
        return out;
    }

    private void collectStudy(List<Map<String, Object>> rows, List<LocalDateTime> sortAts,
                              String kw, String category) {
        LambdaQueryWrapper<StudyResource> wrapper = new LambdaQueryWrapper<StudyResource>()
                .orderByDesc(StudyResource::getId);
        if (!kw.isEmpty()) {
            wrapper.and(w -> w.like(StudyResource::getTitle, kw)
                    .or().like(StudyResource::getDescription, kw));
        }
        if (category != null) {
            wrapper.eq(StudyResource::getCategory, category);
        }
        for (StudyResource resource : studyResourceMapper.selectList(wrapper)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("content_type", "study");
            item.put("id", resource.getId());
            item.put("title", resource.getTitle());
            item.put("category", resource.getCategory());
            item.put("category_label", resource.getCategory());
            item.put("summary", cleanSummary(resource.getDescription(), SUMMARY_LIMIT));
            item.put("description", resource.getDescription());
            item.put("source", "学习资源库");
            item.put("link", resource.getFileUrl() != null ? resource.getFileUrl() : resource.getLinkUrl());
            item.put("file_url", resource.getFileUrl());
            item.put("link_url", resource.getLinkUrl());
            item.put("cover_url", resource.getCoverUrl());
            item.put("status", resource.getStatus());
            item.put("status_label", STUDY_STATUS_LABELS.getOrDefault(resource.getStatus(), resource.getStatus()));
            item.put("is_highlight", false);
            item.put("course_id", resource.getCourseId());
            item.put("sub_type", resource.getResourceType());
            item.put("sub_type_label", resource.getResourceType() == null ? null
                    : STUDY_TYPE_LABELS.get(resource.getResourceType()));
            item.put("created_at", resource.getCreatedAt());
            item.put("published_at", resource.getCreatedAt());
            rows.add(item);
            sortAts.add(resource.getCreatedAt());
        }
    }

    private void collectFeed(List<Map<String, Object>> rows, List<LocalDateTime> sortAts,
                             String kw, String category) {
        LambdaQueryWrapper<ExternalFeedItem> wrapper = new LambdaQueryWrapper<ExternalFeedItem>()
                .orderByDesc(ExternalFeedItem::getId);
        if (!kw.isEmpty()) {
            wrapper.and(w -> w.like(ExternalFeedItem::getTitle, kw)
                    .or().like(ExternalFeedItem::getSummary, kw));
        }
        if (category != null) {
            wrapper.eq(ExternalFeedItem::getSourceType, category);
        }
        for (ExternalFeedItem item : feedItemMapper.selectList(wrapper)) {
            String status = item.getReviewStatus() == null ? "approved" : item.getReviewStatus();
            LocalDateTime sortAt = item.getPublishedAt() != null ? item.getPublishedAt() : item.getCreatedAt();
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("content_type", "feed");
            data.put("id", item.getId());
            data.put("title", item.getTitle());
            data.put("category", item.getSourceType());
            data.put("category_label", FEED_TYPE_LABELS.getOrDefault(item.getSourceType(), item.getSourceType()));
            data.put("summary", cleanSummary(item.getSummary(), SUMMARY_LIMIT));
            data.put("description", null);
            data.put("source", item.getSourceName() != null ? item.getSourceName() : item.getFeedKey());
            data.put("link", item.getLink());
            data.put("file_url", null);
            data.put("link_url", null);
            data.put("cover_url", null);
            data.put("status", status);
            data.put("status_label", FEED_STATUS_LABELS.getOrDefault(status, status));
            data.put("is_highlight", Boolean.TRUE.equals(item.getIsHighlight()));
            data.put("course_id", null);
            data.put("sub_type", null);
            data.put("sub_type_label", null);
            data.put("created_at", item.getCreatedAt());
            data.put("published_at", item.getPublishedAt());
            rows.add(data);
            sortAts.add(sortAt);
        }
    }

    // ==================== 摘要按需提取 ====================

    @Transactional
    public Map<String, Object> generateSummary(String contentType, int itemId) {
        if (!"feed".equals(contentType)) {
            throw BizException.badRequest("仅外部资讯支持自动提取摘要");
        }
        ExternalFeedItem item = feedItemMapper.selectById(itemId);
        if (item == null) {
            throw BizException.notFound("资讯条目不存在");
        }
        String existing = cleanSummary(item.getSummary(), SUMMARY_LIMIT);
        if (existing == null) {
            existing = "";
        }
        if (existing.length() >= 220) {
            return summaryResult(existing, true);
        }
        String summary = cleanSummary(buildSummary(item.getLink()), SUMMARY_LIMIT);
        if (summary == null) {
            summary = "";
        }
        if (summary.isEmpty()) {
            if (!existing.isEmpty()) {
                return summaryResult(existing, true);
            }
            throw BizException.unprocessable("未能从原文提取摘要，请打开原文查看");
        }
        if (summary.length() > existing.length()) {
            item.setSummary(summary);
            feedItemMapper.updateById(item);
            return summaryResult(summary, false);
        }
        return summaryResult(existing.isEmpty() ? summary : existing, true);
    }

    private Map<String, Object> summaryResult(String summary, boolean cached) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("summary", summary);
        out.put("cached", cached);
        return out;
    }

    private String buildSummary(String url) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        try {
            String html = fetchHtml(url);
            if (html == null || html.isEmpty()) {
                return null;
            }
            return summarizeHtml(html, url, SUMMARY_LIMIT);
        } catch (Exception e) {
            return null;
        }
    }

    /** 抓取公网 HTML：手动跟随最多 3 次重定向、每次重新校验地址、超时 8s、正文上限 2MB。 */
    private String fetchHtml(String url) throws Exception {
        String current = url;
        for (int hop = 0; hop < 4; hop++) {
            assertPublicUrl(current);
            HttpRequest request = HttpRequest.newBuilder(URI.create(current.trim()))
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", UA)
                    .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                    .GET()
                    .build();
            HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            int code = response.statusCode();
            if (REDIRECT_CODES.contains(code)) {
                String location = response.headers().firstValue("location").orElse(null);
                if (location == null || location.isEmpty()) {
                    return null;
                }
                current = resolve(current, location);
                continue;
            }
            if (code >= 400) {
                return null;
            }
            String contentType = response.headers().firstValue("content-type").orElse("");
            if (!contentType.toLowerCase(Locale.ROOT).contains("html")) {
                return null;
            }
            byte[] raw = response.body();
            if (raw.length > MAX_BYTES) {
                raw = Arrays.copyOf(raw, MAX_BYTES);
            }
            return decode(raw, contentType);
        }
        return null;
    }

    private static String resolve(String baseUrl, String location) throws Exception {
        return URI.create(baseUrl).resolve(location).toString();
    }

    private static void assertPublicUrl(String url) {
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("链接无效");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            throw new IllegalArgumentException("仅支持 http/https 链接");
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            throw new IllegalArgumentException("链接缺少主机名");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("域名解析失败");
        }
        for (InetAddress address : addresses) {
            if (address.isSiteLocalAddress() || address.isLoopbackAddress()
                    || address.isLinkLocalAddress() || address.isMulticastAddress()
                    || address.isAnyLocalAddress()) {
                throw new IllegalArgumentException("不允许访问内网地址");
            }
        }
    }

    private static String decode(byte[] raw, String contentType) {
        Matcher matcher = CHARSET_PATTERN.matcher(contentType);
        List<String> candidates = new ArrayList<>();
        if (matcher.find()) {
            candidates.add(matcher.group(1));
        }
        candidates.add("utf-8");
        candidates.add("gb18030");
        for (String name : candidates) {
            try {
                return Charset.forName(name).newDecoder().decode(ByteBuffer.wrap(raw)).toString();
            } catch (Exception ignored) {
                // 换下一个编码继续尝试
            }
        }
        return new String(raw, StandardCharsets.UTF_8);
    }

    private String summarizeHtml(String html, String url, int limit) {
        Document doc = Jsoup.parse(html, url);
        String meta = metaDescription(doc);
        String paragraphs = paragraphText(doc);

        String body = paragraphs;
        if (body.length() < MIN_SUMMARY_CHARS) {
            try {
                Map<String, Object> article = articleReaderService.extractArticle(html, url);
                if ("article".equals(article.get("kind")) && article.get("content_html") instanceof String content
                        && !content.isEmpty()) {
                    body = clean(Jsoup.parse(content).text());
                }
            } catch (Exception ignored) {
                // 页面结构千奇百怪，解析失败不应影响详情页
            }
        }

        String text;
        if (!meta.isEmpty() && !body.contains(meta)) {
            text = clean(meta + " " + body);
        } else {
            text = body.isEmpty() ? meta : body;
        }
        if (text.isEmpty() || text.length() < MIN_SUMMARY_CHARS) {
            return null;
        }
        return cutSummary(text, limit);
    }

    private static String metaDescription(Document doc) {
        String[][] selectors = {
                {"meta[name=description]", "content"},
                {"meta[property=og:description]", "content"},
                {"meta[name=twitter:description]", "content"}};
        for (String[] selector : selectors) {
            Element tag = doc.selectFirst(selector[0]);
            if (tag != null && !tag.attr(selector[1]).isEmpty()) {
                String text = clean(tag.attr(selector[1]));
                if (text.length() >= MIN_SUMMARY_CHARS) {
                    return text;
                }
            }
        }
        return "";
    }

    private static String paragraphText(Document doc) {
        List<String> texts = new ArrayList<>();
        for (Element node : doc.select("p, blockquote")) {
            String text = clean(node.text());
            if (text.length() < 30 || isChrome(text)) {
                continue;
            }
            texts.add(text);
        }
        return String.join(" ", texts);
    }

    /** 过滤面包屑 / 菜单 / 分享 / 日期等页面外壳文本。 */
    private static boolean isChrome(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        for (String prefix : List.of("breadcrumb", "skip to", "menu", "search", "share",
                "sign in", "log in", "cookie", "subscribe", "follow us")) {
            if (lowered.startsWith(prefix)) {
                return true;
            }
        }
        if (DATE_LINE_PATTERN.matcher(text).find()) {
            return true;
        }
        if (lowered.contains("facebook") && lowered.contains("linkedin")) {
            return true;
        }
        for (String marker : List.of("icp备", "版权所有", "copyright", "责任编辑", "免责声明")) {
            if (lowered.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    static String cutSummary(String text, int limit) {
        String cleaned = clean(text);
        if (cleaned.length() <= limit) {
            return cleaned;
        }
        String head = cleaned.substring(0, limit);
        int cut = Math.max(Math.max(head.lastIndexOf("。"), head.lastIndexOf("！")),
                Math.max(head.lastIndexOf("？"), head.lastIndexOf(". ")));
        if (cut >= limit - 60) {
            head = head.substring(0, cut + 1);
        }
        return stripTail(head) + "…";
    }

    private static String stripTail(String text) {
        int end = text.length();
        while (end > 0 && "，,、；;：: ".indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        return text.substring(0, end);
    }

    /** 去 HTML 标签/实体并压到约 limit 字（对应 Python `_clean_summary`）。 */
    static String cleanSummary(String text, int limit) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        String plain = TAG_PATTERN.matcher(text).replaceAll(" ");
        plain = org.jsoup.parser.Parser.unescapeEntities(plain, true);
        String cleaned = clean(plain);
        if (cleaned.isEmpty()) {
            return null;
        }
        if (cleaned.length() <= limit) {
            return cleaned;
        }
        String head = cleaned.substring(0, limit);
        int cut = Math.max(Math.max(head.lastIndexOf("。"), head.lastIndexOf("！")),
                Math.max(head.lastIndexOf("？"), head.lastIndexOf(". ")));
        if (cut >= limit - 60) {
            head = head.substring(0, cut + 1);
        }
        return stripTail(head) + "…";
    }

    private static String clean(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return SPACE_PATTERN.matcher(text).replaceAll(" ").strip();
    }
}
