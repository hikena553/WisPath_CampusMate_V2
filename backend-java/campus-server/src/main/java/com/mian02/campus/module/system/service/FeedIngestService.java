package com.mian02.campus.module.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.content.entity.ExternalFeedItem;
import com.mian02.campus.module.content.entity.FeedSource;
import com.mian02.campus.module.content.entity.MediaAccount;
import com.mian02.campus.module.content.entity.MediaSourceLink;
import com.mian02.campus.module.content.entity.MediaStationConfig;
import com.mian02.campus.module.content.mapper.ExternalFeedItemMapper;
import com.mian02.campus.module.content.mapper.FeedSourceMapper;
import com.mian02.campus.module.content.mapper.MediaAccountMapper;
import com.mian02.campus.module.content.mapper.MediaSourceLinkMapper;
import com.mian02.campus.module.content.mapper.MediaStationConfigMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Service;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 外部资讯抓取（对应 Python app/services/feed_ingest.py 的 ingest_all 主链路）：
 * 内置源同步 → 资讯站画布连接判断 → 按 kind（arxiv/rss/html/github/gitee/lmarena）抓取
 * → 按 link 去重入库（已存在则轻量更新）→ 每类每来源裁剪到上限。
 * 单个来源失败仅记入 stats.errors，不阻塞其它来源。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeedIngestService {

    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0 Safari/537.36";
    private static final String ATOM_NS = "http://www.w3.org/2005/Atom";
    private static final String ARXIV_NS = "http://arxiv.org/schemas/atom";
    private static final int STATION_ID = 1;
    private static final String STATION_DEFAULT_NAME = "绵小城 AI 资讯站";
    private static final String LMArena_LEADERBOARD =
            "https://storage.googleapis.com/chatbot-arena-leaderboard/leaderboard.json";

    private static final Map<String, Integer> PER_SOURCE_LIMIT = new LinkedHashMap<>();

    static {
        PER_SOURCE_LIMIT.put("papers", 200);
        PER_SOURCE_LIMIT.put("opensource", 60);
        PER_SOURCE_LIMIT.put("agents", 60);
        PER_SOURCE_LIMIT.put("news", 120);
        PER_SOURCE_LIMIT.put("ai_news", 60);
        PER_SOURCE_LIMIT.put("rankings", 60);
        PER_SOURCE_LIMIT.put("cn_ai", 60);
    }

    private static final List<String> BAD_LINK_PARTS = List.of(
            "javascript", "login", "register", "search", "sitemap", "rss", "video", "photo",
            "special/", ".css", ".js", "down/", "apps/", "about", "contact", "help");
    private static final List<String> BAD_TITLE_PARTS = List.of(
            "skip to", "menu", "sign in", "log in", "search", "download the app",
            "联系我们", "登录", "注册");
    private static final Pattern TITLE_DATE_RE =
            Pattern.compile("(20\\d{2})\\s*[年/.-]\\s*(\\d{1,2})\\s*[月/. -]?\\s*(\\d{1,2})");

    private final ExternalFeedItemMapper itemMapper;
    private final FeedSourceMapper sourceMapper;
    private final MediaAccountMapper accountMapper;
    private final MediaStationConfigMapper stationMapper;
    private final MediaSourceLinkMapper linkMapper;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    // ==================== HTTP ====================

    private static String encodeParams(Map<String, String> params) {
        if (params == null || params.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    private String getText(String url, Map<String, String> params, Map<String, String> headers, int retries) {
        String full = url;
        String qs = encodeParams(params);
        if (!qs.isEmpty()) {
            full = url + (url.contains("?") ? "&" : "?") + qs;
        }
        Exception last = null;
        for (int attempt = 0; attempt <= retries; attempt++) {
            try {
                HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(full))
                        .timeout(Duration.ofSeconds(15))
                        .header("User-Agent", UA)
                        .header("Accept", "application/json,text/xml,application/xml,text/html,*/*")
                        .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                        .header("Connection", "keep-alive")
                        .GET();
                if (headers != null) {
                    for (Map.Entry<String, String> e : headers.entrySet()) {
                        b.header(e.getKey(), e.getValue());
                    }
                }
                HttpResponse<String> resp = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() >= 400) {
                    throw new RuntimeException("HTTP " + resp.statusCode());
                }
                return resp.body() == null ? "" : resp.body();
            } catch (Exception e) {
                last = e;
                if (attempt >= retries) {
                    break;
                }
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw new RuntimeException(last == null ? "请求失败" : last.getMessage());
    }

    private String getText(String url) {
        return getText(url, null, null, 1);
    }

    private String getText(String url, Map<String, String> params) {
        return getText(url, params, null, 1);
    }

    // ==================== 工具 ====================

    private static String strip(String s) {
        if (s == null) {
            return null;
        }
        String t = s.replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? null : t;
    }

    private static LocalDateTime toNaive(LocalDateTime dt) {
        return dt;
    }

    private static LocalDateTime parseIsoToNaiveUtc(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String t = s.trim().replace("Z", "+00:00");
        try {
            return OffsetDateTime.parse(t).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (Exception ignored) {
            // 继续尝试无时区格式
        }
        try {
            Instant instant = Instant.parse(s.trim());
            return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
        } catch (Exception ignored) {
            // 继续尝试本地时间
        }
        try {
            return LocalDateTime.parse(t);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static LocalDateTime parseHttpDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        try {
            ZonedDateTime zdt = ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME);
            return zdt.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (Exception ignored) {
            // 尝试 ISO
        }
        LocalDateTime iso = parseIsoToNaiveUtc(s);
        if (iso != null) {
            return iso;
        }
        for (DateTimeFormatter fmt : List.of(
                DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss Z", Locale.ENGLISH),
                DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.ENGLISH))) {
            try {
                return ZonedDateTime.parse(s, fmt).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            } catch (Exception ignored) {
                // 下一格式
            }
        }
        return null;
    }

    private static String jsonStr(Map<String, Object> meta) {
        try {
            return new ObjectMapper().writeValueAsString(meta == null ? Map.of() : meta);
        } catch (Exception e) {
            return "{}";
        }
    }

    // ==================== 内置预设源 ====================

    private static Map<String, Object> builtin(String name, String kind, String sourceType, String url,
                                               String query, String baseUrl, List<String> filterKw,
                                               boolean dateOnly, int perPage) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("kind", kind);
        m.put("source_type", sourceType);
        m.put("url", url);
        m.put("query", query);
        m.put("base_url", baseUrl);
        m.put("filter_kw", filterKw);
        m.put("date_only", dateOnly);
        m.put("per_page", perPage);
        return m;
    }

    private static final List<Map<String, Object>> BUILTIN_SOURCES = List.of(
            builtin("arXiv AI 论文", "arxiv", "papers", "https://export.arxiv.org/api/query",
                    "cat:cs.AI OR cat:cs.LG OR cat:cs.CL", null, null, false, 20),
            builtin("OpenAI 官方", "rss", "ai_news", "https://openai.com/news/rss.xml",
                    null, null, null, false, 12),
            builtin("Google AI Blog", "rss", "ai_news", "https://blog.google/technology/ai/rss/",
                    null, null, null, false, 12),
            builtin("DeepMind 官方", "rss", "ai_news", "https://deepmind.google/blog/rss.xml",
                    null, null, null, false, 12),
            builtin("MIT Technology Review", "rss", "ai_news",
                    "https://www.technologyreview.com/topic/artificial-intelligence/feed/",
                    null, null, null, false, 12),
            builtin("DeepSeek 官方", "html", "cn_ai", "https://www.deepseek.com/news",
                    null, "https://www.deepseek.com/", null, false, 10),
            builtin("豆包(火山引擎)", "html", "cn_ai", "https://www.volcengine.com/",
                    null, "https://www.volcengine.com/",
                    List.of("豆包", "Doubao", "大模型", "AI", "智能", "Agent"), false, 10),
            builtin("通义(阿里)", "html", "cn_ai", "https://tongyi.aliyun.com/",
                    null, "https://tongyi.aliyun.com/",
                    List.of("Qwen", "Wan", "通义", "上架百炼", "发布", "模型"), false, 10),
            builtin("Kimi(月之暗面)", "html", "cn_ai", "https://www.moonshot.cn/",
                    null, "https://www.moonshot.cn/", null, true, 10),
            builtin("MiniMax", "html", "cn_ai", "https://www.minimaxi.com/",
                    null, "https://www.minimaxi.com/",
                    List.of("MiniMax", "模型", "M3", "M2", "Speech", "Music", "Code", "Design", "H3"), false, 10),
            builtin("GitHub 智能体榜", "github", "agents", "https://api.github.com/search/repositories",
                    "topic:ai-agent sort:stars", null, null, false, 20),
            builtin("GitHub 最热", "github", "opensource", "https://api.github.com/search/repositories",
                    "AI topic:ai sort:stars", null, null, false, 20),
            builtin("GitHub 最活跃", "github", "opensource", "https://api.github.com/search/repositories",
                    "AI topic:machine-learning sort:updated", null, null, false, 20),
            builtin("Gitee 智能体榜", "gitee", "agents", "https://gitee.com/api/v5/search/repositories",
                    "AI agent", null, null, false, 20),
            builtin("新华网 · 时政", "html", "news", "https://www.news.cn/politics/index.htm",
                    null, null, null, false, 18),
            builtin("中国政府网 · 要闻", "html", "news", "https://www.gov.cn/yaowen/liebiao/",
                    null, null, null, false, 18),
            builtin("央视网 · 要闻", "html", "news", "https://news.cctv.com/",
                    null, null, null, false, 18),
            builtin("LMArena Chatbot Arena", "lmarena", "rankings", LMArena_LEADERBOARD,
                    null, null, null, false, 30)
    );

    public int syncBuiltinSources() {
        int created = 0;
        for (Map<String, Object> b : BUILTIN_SOURCES) {
            String kind = (String) b.get("kind");
            String url = (String) b.get("url");
            Long exists = sourceMapper.selectCount(new LambdaQueryWrapper<FeedSource>()
                    .eq(FeedSource::getKind, kind)
                    .eq(FeedSource::getUrl, url));
            if (exists != null && exists > 0) {
                continue;
            }
            @SuppressWarnings("unchecked")
            List<String> filterKw = (List<String>) b.get("filter_kw");
            FeedSource src = new FeedSource();
            src.setName((String) b.get("name"));
            src.setKind(kind);
            src.setSourceType((String) b.get("source_type"));
            src.setUrl(url);
            src.setQuery((String) b.get("query"));
            src.setBaseUrl((String) b.get("base_url"));
            src.setFilterKw(filterKw == null ? null : jsonStr(Map.of("kw", filterKw)));
            // filter_kw 在 Java 侧以 JSON 数组字符串落库（与 Python JSON 列一致）
            if (filterKw != null) {
                try {
                    src.setFilterKw(objectMapper.writeValueAsString(filterKw));
                } catch (Exception ignored) {
                    src.setFilterKw("[]");
                }
            }
            src.setDateOnly(Boolean.TRUE.equals(b.get("date_only")));
            src.setPerPage((Integer) b.get("per_page"));
            src.setIsBuiltin(true);
            src.setEnabled(true);
            src.setSortOrder(0);
            sourceMapper.insert(src);
            created++;
        }
        return created;
    }

    // ==================== 画布连接 ====================

    public MediaStationConfig getStationConfig() {
        MediaStationConfig station = stationMapper.selectById(STATION_ID);
        if (station == null) {
            station = new MediaStationConfig();
            station.setId(STATION_ID);
            station.setName(STATION_DEFAULT_NAME);
            station.setIsEnabled(true);
            station.setIngestIntervalMinutes(30);
            station.setDigestHour(8);
            station.setPublishMode("auto");
            station.setGraphInitialized(false);
            stationMapper.insert(station);
        }
        return station;
    }

    private static List<String> parseScope(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = new ObjectMapper().readTree(raw);
            List<String> out = new ArrayList<>();
            if (node.isArray()) {
                for (JsonNode it : node) {
                    out.add(it.asText());
                }
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    public int ensureStationGraph() {
        MediaStationConfig station = getStationConfig();
        if (Boolean.TRUE.equals(station.getGraphInitialized())) {
            return 0;
        }
        List<MediaAccount> accounts = accountMapper.selectList(new LambdaQueryWrapper<MediaAccount>()
                .orderByAsc(MediaAccount::getId));
        if (accounts.isEmpty()) {
            return 0;
        }
        List<FeedSource> sources = sourceMapper.selectList(new LambdaQueryWrapper<FeedSource>()
                .eq(FeedSource::getEnabled, true)
                .orderByAsc(FeedSource::getSortOrder)
                .orderByAsc(FeedSource::getId));
        if (sources.isEmpty()) {
            return 0;
        }
        Set<String> existing = new HashSet<>();
        for (MediaSourceLink link : linkMapper.selectList(null)) {
            existing.add(link.getAccountId() + ":" + link.getFeedSourceId());
        }
        int added = 0;
        for (MediaAccount account : accounts) {
            List<String> scope = parseScope(account.getContentScope());
            for (FeedSource src : sources) {
                if (!scope.isEmpty() && !scope.contains(src.getSourceType())) {
                    continue;
                }
                String key = account.getId() + ":" + src.getId();
                if (existing.contains(key)) {
                    continue;
                }
                MediaSourceLink link = new MediaSourceLink();
                link.setAccountId(account.getId());
                link.setFeedSourceId(src.getId());
                String name = src.getName() == null || src.getName().isEmpty() ? "资讯源" : src.getName();
                link.setName(name.length() > 60 ? name.substring(0, 60) : name);
                link.setEnabled(true);
                link.setSortOrder(0);
                linkMapper.insert(link);
                existing.add(key);
                added++;
            }
        }
        station.setGraphInitialized(true);
        stationMapper.updateById(station);
        return added;
    }

    private Set<Integer> linkedSourceIds() {
        List<Integer> activeAccounts = accountMapper.selectList(new LambdaQueryWrapper<MediaAccount>()
                        .eq(MediaAccount::getIsEnabled, true)
                        .eq(MediaAccount::getStationConnected, true))
                .stream().map(MediaAccount::getId).toList();
        if (activeAccounts.isEmpty()) {
            return Set.of();
        }
        List<MediaSourceLink> links = linkMapper.selectList(new LambdaQueryWrapper<MediaSourceLink>()
                .eq(MediaSourceLink::getEnabled, true)
                .in(MediaSourceLink::getAccountId, activeAccounts));
        Set<Integer> ids = new LinkedHashSet<>();
        for (MediaSourceLink link : links) {
            ids.add(link.getFeedSourceId());
        }
        return ids;
    }

    // ==================== 各 kind 抓取 ====================

    private String feedKeyForUrl(FeedSource source) {
        if (source.getFeedKey() != null && !source.getFeedKey().isEmpty()) {
            return source.getFeedKey();
        }
        String host = "source";
        try {
            String h = URI.create(source.getUrl()).getHost();
            if (h != null && !h.isEmpty()) {
                host = h;
            }
        } catch (Exception ignored) {
            // 非法 URL 用默认 host
        }
        host = host.replace(".", "_");
        String key = host + "_" + source.getId();
        source.setFeedKey(key);
        sourceMapper.updateById(source);
        return key;
    }

    private List<Map<String, Object>> fetchArxiv(int maxResults, String searchQuery) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("search_query", searchQuery == null || searchQuery.isEmpty()
                ? "cat:cs.AI OR cat:cs.LG OR cat:cs.CL" : searchQuery);
        params.put("sortBy", "submittedDate");
        params.put("sortOrder", "descending");
        params.put("max_results", String.valueOf(maxResults));
        String xml = getText("https://export.arxiv.org/api/query", params);
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(true);
            org.w3c.dom.Document doc = dbf.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            NodeList entries = doc.getElementsByTagNameNS(ATOM_NS, "entry");
            for (int i = 0; i < entries.getLength(); i++) {
                org.w3c.dom.Element entry = (org.w3c.dom.Element) entries.item(i);
                String title = strip(childText(entry, ATOM_NS, "title"));
                title = title == null ? "" : title;
                if (title.isEmpty()) {
                    continue;
                }
                String aid = childText(entry, ARXIV_NS, "id");
                aid = aid == null ? "" : aid;
                String link = childText(entry, ATOM_NS, "id");
                if (link == null || link.isEmpty()) {
                    link = "https://arxiv.org/abs/" + aid;
                }
                String summaryRaw = childText(entry, ATOM_NS, "summary");
                String summary = strip(summaryRaw);
                summary = summary == null ? "" : summary;
                if (summary.length() > 400) {
                    summary = summary.substring(0, 400);
                }
                List<String> authors = new ArrayList<>();
                NodeList authorNodes = entry.getElementsByTagNameNS(ATOM_NS, "author");
                for (int a = 0; a < authorNodes.getLength(); a++) {
                    org.w3c.dom.Element authorEl = (org.w3c.dom.Element) authorNodes.item(a);
                    authors.add(childText(authorEl, ATOM_NS, "name"));
                }
                LocalDateTime pub = parseIsoToNaiveUtc(childText(entry, ATOM_NS, "published"));
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("arxivid", aid);
                meta.put("authors", authors.size() > 3 ? authors.subList(0, 3) : authors);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("source_type", "papers");
                item.put("feed_key", "arxiv");
                item.put("title", title);
                item.put("summary", summary);
                item.put("link", link);
                item.put("author", authors.isEmpty() ? null : authors.get(0));
                item.put("source_name", "arXiv AI");
                item.put("meta", meta);
                item.put("published_at", pub);
                out.add(item);
            }
        } catch (Exception e) {
            throw new RuntimeException("arXiv 解析失败: " + e.getMessage(), e);
        }
        return out;
    }

    private static String childText(org.w3c.dom.Element parent, String ns, String local) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && local.equals(n.getLocalName())
                    && (ns == null || ns.equals(n.getNamespaceURI()))) {
                return n.getTextContent();
            }
        }
        return null;
    }

    private static List<org.w3c.dom.Element> childElements(org.w3c.dom.Element parent) {
        List<org.w3c.dom.Element> out = new ArrayList<>();
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE) {
                out.add((org.w3c.dom.Element) n);
            }
        }
        return out;
    }

    private List<Map<String, Object>> parseRss(String xmlText) {
        List<Map<String, Object>> out = new ArrayList<>();
        org.w3c.dom.Document doc;
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(true);
            doc = dbf.newDocumentBuilder().parse(new ByteArrayInputStream(xmlText.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new RuntimeException("RSS 解析失败: " + e.getMessage(), e);
        }
        NodeList items = doc.getElementsByTagName("item");
        boolean atom = false;
        if (items.getLength() == 0) {
            items = doc.getElementsByTagNameNS(ATOM_NS, "entry");
            atom = true;
        }
        for (int i = 0; i < items.getLength(); i++) {
            org.w3c.dom.Element it = (org.w3c.dom.Element) items.item(i);
            String title;
            String link;
            String summary;
            String pub;
            LocalDateTime pubdt;
            if (atom) {
                title = strip(childText(it, ATOM_NS, "title"));
                link = childText(it, ATOM_NS, "link");
                if (link == null) {
                    link = "";
                }
                if (!link.startsWith("http")) {
                    for (org.w3c.dom.Element el : childElements(it)) {
                        if ("link".equals(el.getLocalName()) && ATOM_NS.equals(el.getNamespaceURI())) {
                            String href = el.getAttribute("href");
                            if (href != null && href.startsWith("http")) {
                                link = href;
                                break;
                            }
                        }
                    }
                }
                String s1 = strip(childText(it, ATOM_NS, "summary"));
                String s2 = strip(childText(it, ATOM_NS, "content"));
                summary = s1 != null ? s1 : s2;
                String p1 = strip(childText(it, ATOM_NS, "published"));
                String p2 = strip(childText(it, ATOM_NS, "updated"));
                pub = p1 != null ? p1 : p2;
                pubdt = parseIsoToNaiveUtc(pub);
            } else {
                title = strip(childText(it, null, "title"));
                link = strip(childText(it, null, "link"));
                String desc = strip(childText(it, null, "description"));
                if (desc == null) {
                    desc = strip(childText(it, null, "encoded"));
                }
                if (desc == null) {
                    // namespace content:encoded
                    NodeList encoded = it.getElementsByTagNameNS("*", "encoded");
                    if (encoded.getLength() > 0) {
                        desc = strip(encoded.item(0).getTextContent());
                    }
                }
                summary = desc;
                String p1 = strip(childText(it, null, "pubDate"));
                String p2 = strip(childText(it, null, "date"));
                pub = p1 != null ? p1 : p2;
                pubdt = pub == null ? null : parseHttpDate(pub);
            }
            if (title == null || title.isEmpty() || link == null || link.isEmpty()) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", title);
            m.put("link", link);
            m.put("summary", summary == null ? null : (summary.length() > 400 ? summary.substring(0, 400) : summary));
            m.put("published_at", pubdt);
            out.add(m);
        }
        return out;
    }

    private static String absLink(String href, String baseUrl) {
        if (href == null) {
            return null;
        }
        String h = href.trim();
        if (h.isEmpty()) {
            return null;
        }
        if (h.startsWith("//")) {
            return "https:" + h;
        }
        if (h.startsWith("http://") || h.startsWith("https://")) {
            return h;
        }
        if (h.startsWith("/")) {
            try {
                return URI.create(baseUrl).resolve(h).toString();
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    private LocalDate parseTitleDate(String title) {
        if (title == null) {
            return null;
        }
        Matcher m = TITLE_DATE_RE.matcher(title);
        if (!m.find()) {
            return null;
        }
        try {
            return LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)));
        } catch (Exception e) {
            return null;
        }
    }

    private List<Map<String, Object>> parseNewsPage(String html, String baseUrl, int limit) {
        Document soup = Jsoup.parse(html == null ? "" : html);
        Set<String> seen = new HashSet<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Element a : soup.select("a[href]")) {
            String url = absLink(a.attr("href"), baseUrl);
            if (url == null || url.isEmpty()) {
                continue;
            }
            String title = a.text().replaceAll("\\s+", " ").trim();
            if (title.length() < 8) {
                continue;
            }
            String lowerUrl = url.toLowerCase(Locale.ROOT);
            if (BAD_LINK_PARTS.stream().anyMatch(lowerUrl::contains)) {
                continue;
            }
            String lowerTitle = title.toLowerCase(Locale.ROOT);
            if (BAD_TITLE_PARTS.stream().anyMatch(lowerTitle::contains)) {
                continue;
            }
            if (!seen.add(url)) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", title);
            m.put("link", url);
            out.add(m);
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    private List<Map<String, Object>> fetchHtml(FeedSource source, String key, int per) {
        String html = getText(source.getUrl());
        String base = source.getBaseUrl() == null || source.getBaseUrl().isEmpty()
                ? source.getUrl() : source.getBaseUrl();
        List<Map<String, Object>> items = parseNewsPage(html, base, per * 3);
        List<String> filterKw = List.of();
        if (source.getFilterKw() != null && !source.getFilterKw().isEmpty()) {
            try {
                JsonNode node = objectMapper.readTree(source.getFilterKw());
                if (node.isArray()) {
                    filterKw = new ArrayList<>();
                    for (JsonNode n : node) {
                        filterKw.add(n.asText().toLowerCase(Locale.ROOT));
                    }
                }
            } catch (Exception ignored) {
                // 非法过滤配置按无过滤处理
            }
        }
        if (!filterKw.isEmpty()) {
            List<String> kws = filterKw;
            items = items.stream().filter(i -> {
                String t = String.valueOf(i.get("title")).toLowerCase(Locale.ROOT);
                return kws.stream().anyMatch(t::contains);
            }).collect(Collectors.toList());
        }
        if (Boolean.TRUE.equals(source.getDateOnly())) {
            items = items.stream().filter(i -> parseTitleDate(String.valueOf(i.get("title"))) != null)
                    .collect(Collectors.toList());
        }
        items.sort((a, b) -> {
            LocalDate da = parseTitleDate(String.valueOf(a.get("title")));
            LocalDate db = parseTitleDate(String.valueOf(b.get("title")));
            return (db == null ? LocalDate.MIN : db).compareTo(da == null ? LocalDate.MIN : da);
        });
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < items.size() && i < per; i++) {
            Map<String, Object> it = items.get(i);
            String title = String.valueOf(it.get("title"));
            String link = String.valueOf(it.get("link"));
            LocalDate d = parseTitleDate(title);
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("raw_date", d == null ? null : d.format(DateTimeFormatter.ISO_LOCAL_DATE));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("source_type", source.getSourceType());
            m.put("feed_key", key);
            m.put("title", title.length() > 120 ? title.substring(0, 120) : title);
            m.put("summary", null);
            m.put("link", link.length() > 700 ? link.substring(0, 700) : link);
            m.put("author", null);
            m.put("source_name", source.getName());
            m.put("meta", meta);
            m.put("published_at", d == null ? null : d.atStartOfDay());
            out.add(m);
        }
        return out;
    }

    private Map<String, String> githubHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "application/vnd.github+json");
        String token = ProjectPaths.envOrDotEnv("GITHUB_TOKEN");
        if (token != null && !token.isEmpty()) {
            h.put("Authorization", "Bearer " + token);
        }
        return h;
    }

    private Map<String, Object> repoToItem(JsonNode item, String sourceType, String feedKey, String sourceName) {
        String desc = item.path("description").isTextual() ? item.path("description").asText().strip() : "";
        String title = firstText(item, "full_name", "name", "full_path");
        String link = firstText(item, "html_url", "url");
        String author = firstText(item, "full_name", "namespace");
        String owner = null;
        if (item.has("owner") && item.get("owner").isObject()) {
            JsonNode login = item.get("owner").get("login");
            owner = login == null || login.isNull() ? null : login.asText();
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("stars", jsonValue(item, "stargazers_count"));
        meta.put("forks", jsonValue(item, "forks_count"));
        meta.put("language", jsonValue(item, "language"));
        meta.put("open_issues", jsonValue(item, "open_issues_count"));
        meta.put("owner", owner);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source_type", sourceType);
        m.put("feed_key", feedKey);
        m.put("title", title);
        m.put("summary", desc.isEmpty() ? null : (desc.length() > 400 ? desc.substring(0, 400) : desc));
        m.put("link", link);
        m.put("author", author);
        m.put("source_name", sourceName);
        m.put("meta", meta);
        m.put("published_at", null);
        return m;
    }

    private static String firstText(JsonNode item, String... fields) {
        for (String f : fields) {
            JsonNode v = item.get(f);
            if (v != null && !v.isNull() && !v.asText().isEmpty()) {
                return v.asText();
            }
        }
        return "";
    }

    private static Object jsonValue(JsonNode item, String field) {
        JsonNode v = item.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        if (v.isIntegralNumber()) {
            return v.asLong();
        }
        if (v.isNumber()) {
            return v.asDouble();
        }
        if (v.isBoolean()) {
            return v.asBoolean();
        }
        return v.asText();
    }

    private List<Map<String, Object>> fetchGithub(FeedSource source, String key, int per) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("q", source.getQuery() == null ? "" : source.getQuery());
        params.put("sort", "stars");
        params.put("order", "desc");
        params.put("per_page", String.valueOf(per));
        String body = getText(source.getUrl(), params, githubHeaders(), 1);
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            JsonNode data = objectMapper.readTree(body);
            JsonNode items = data.path("items");
            if (items.isArray()) {
                for (int i = 0; i < items.size() && i < per; i++) {
                    out.add(repoToItem(items.get(i), source.getSourceType(), key, source.getName()));
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("GitHub 响应解析失败: " + e.getMessage(), e);
        }
        return out;
    }

    private List<Map<String, Object>> fetchGitee(FeedSource source, String key, int per) {
        String token = ProjectPaths.envOrDotEnv("GITEE_TOKEN");
        if (token == null || token.isEmpty()) {
            log.info("未配置 GITEE_TOKEN，跳过 Gitee 源({})", source.getName());
            return List.of();
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("q", source.getQuery() == null ? "" : source.getQuery());
        params.put("sort", "stars_count");
        params.put("order", "desc");
        params.put("per_page", String.valueOf(per));
        params.put("access_token", token);
        String body = getText(source.getUrl(), params);
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            JsonNode arr = objectMapper.readTree(body);
            if (arr.isArray()) {
                for (int i = 0; i < arr.size() && i < per; i++) {
                    out.add(repoToItem(arr.get(i), source.getSourceType(), key, source.getName()));
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("Gitee 响应解析失败: " + e.getMessage(), e);
        }
        return out;
    }

    private List<Map<String, Object>> fetchLmarena(FeedSource source, String key, int per) {
        JsonNode data;
        try {
            data = objectMapper.readTree(getText(source.getUrl()));
        } catch (Exception e) {
            log.warn("LMArena 权威排行榜暂不可达（{}）", e.getMessage());
            return List.of();
        }
        JsonNode rows = null;
        for (String field : List.of("rankings", "leaderboard", "models")) {
            if (data.has(field) && data.get(field).isArray()) {
                rows = data.get(field);
                break;
            }
        }
        List<Map<String, Object>> parsed = new ArrayList<>();
        if (rows != null) {
            for (JsonNode r : rows) {
                String name = firstText(r, "model", "name", "id").strip();
                if (name.isEmpty()) {
                    continue;
                }
                String org = firstText(r, "organization", "org", "vendor").strip();
                Double score = null;
                for (String f : List.of("styleControlElo_score", "elo_score", "score", "elo")) {
                    JsonNode v = r.get(f);
                    if (v != null && !v.isNull()) {
                        String txt = v.asText();
                        if (txt != null && !txt.isEmpty()) {
                            try {
                                double d = v.isNumber() ? v.asDouble() : Double.parseDouble(txt);
                                if (d != 0.0) {
                                    score = d;
                                    break;
                                }
                            } catch (Exception ignored) {
                                // 尝试下一个字段
                            }
                        }
                    }
                }
                Object votes = null;
                for (String f : List.of("vote_count", "num_battles", "votes")) {
                    JsonNode v = r.get(f);
                    if (v != null && !v.isNull()) {
                        votes = jsonValue(r, f);
                        break;
                    }
                }
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("name", name);
                p.put("org", org);
                p.put("score", score);
                p.put("votes", votes);
                parsed.add(p);
            }
        }
        parsed.sort((a, b) -> {
            double sa = a.get("score") == null ? -1.0 : (Double) a.get("score");
            double sb = b.get("score") == null ? -1.0 : (Double) b.get("score");
            return Double.compare(sb, sa);
        });
        if (parsed.isEmpty()) {
            log.warn("LMArena 排行榜数据为空或结构已变化");
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < parsed.size() && i < per; i++) {
            Map<String, Object> row = parsed.get(i);
            String name = (String) row.get("name");
            String org = (String) row.get("org");
            Double score = (Double) row.get("score");
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("rank", i + 1);
            meta.put("score", score);
            meta.put("votes", row.get("votes"));
            meta.put("org", org);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("source_type", "rankings");
            m.put("feed_key", "lmarena");
            m.put("title", org.isEmpty() ? name : org + " · " + name);
            m.put("summary", score == null ? null : "Chatbot Arena Elo: " + score);
            m.put("link", "https://lmarena.ai/leaderboard");
            m.put("author", name);
            m.put("source_name", source.getName());
            m.put("meta", meta);
            m.put("published_at", null);
            out.add(m);
        }
        return out;
    }

    private List<Map<String, Object>> fetchOne(FeedSource source, String key) {
        int per = source.getPerPage() == null || source.getPerPage() == 0 ? 10 : source.getPerPage();
        String kind = source.getKind() == null ? "" : source.getKind();
        switch (kind) {
            case "arxiv":
                return fetchArxiv(per, source.getQuery());
            case "rss": {
                List<Map<String, Object>> parsed = parseRss(getText(source.getUrl()));
                parsed.sort((a, b) -> {
                    LocalDateTime da = (LocalDateTime) a.get("published_at");
                    LocalDateTime db = (LocalDateTime) b.get("published_at");
                    return (db == null ? LocalDateTime.MIN : db)
                            .compareTo(da == null ? LocalDateTime.MIN : da);
                });
                List<Map<String, Object>> out = new ArrayList<>();
                for (int i = 0; i < parsed.size() && i < per; i++) {
                    Map<String, Object> it = parsed.get(i);
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("source_type", source.getSourceType());
                    m.put("feed_key", key);
                    m.put("title", it.get("title"));
                    m.put("summary", it.get("summary"));
                    m.put("link", it.get("link"));
                    m.put("author", null);
                    m.put("source_name", source.getName());
                    m.put("meta", new LinkedHashMap<>());
                    m.put("published_at", it.get("published_at"));
                    out.add(m);
                }
                return out;
            }
            case "html":
                return fetchHtml(source, key, per);
            case "github":
                return fetchGithub(source, key, per);
            case "gitee":
                return fetchGitee(source, key, per);
            case "lmarena":
                return fetchLmarena(source, key, per);
            default:
                log.warn("未知源类型: {}", kind);
                return List.of();
        }
    }

    // ==================== 入库 / 裁剪 ====================

    private int upsertFeeds(List<Map<String, Object>> items) {
        List<Map<String, Object>> clean = new ArrayList<>();
        for (Map<String, Object> it : items) {
            String link = it.get("link") == null ? "" : String.valueOf(it.get("link")).trim();
            String title = it.get("title") == null ? "" : String.valueOf(it.get("title")).trim();
            if (!link.isEmpty() && !title.isEmpty()) {
                clean.add(it);
            }
        }
        if (clean.isEmpty()) {
            return 0;
        }
        List<String> links = clean.stream()
                .map(it -> String.valueOf(it.get("link")).trim())
                .distinct().toList();
        Map<String, ExternalFeedItem> existing = new HashMap<>();
        if (!links.isEmpty()) {
            List<ExternalFeedItem> rows = itemMapper.selectList(new LambdaQueryWrapper<ExternalFeedItem>()
                    .in(ExternalFeedItem::getLink, links));
            for (ExternalFeedItem row : rows) {
                existing.put(row.getLink(), row);
            }
        }
        int inserted = 0;
        Set<String> seen = new HashSet<>();
        for (Map<String, Object> it : clean) {
            String link = String.valueOf(it.get("link")).trim();
            String title = String.valueOf(it.get("title")).trim();
            if (!seen.add(link)) {
                continue;
            }
            ExternalFeedItem row = existing.get(link);
            String summary = it.get("summary") == null ? null : String.valueOf(it.get("summary"));
            if (row != null) {
                row.setTitle(title.length() > 500 ? title.substring(0, 500) : title);
                if (summary != null && !summary.isEmpty()) {
                    row.setSummary(summary.length() > 2000 ? summary.substring(0, 2000) : summary);
                }
                Object meta = it.get("meta");
                row.setMeta(jsonStr(meta instanceof Map<?, ?> m ? castMap(m) : Map.of()));
                if (it.get("source_name") != null && !String.valueOf(it.get("source_name")).isEmpty()) {
                    row.setSourceName(String.valueOf(it.get("source_name")));
                }
                row.setFeedKey(String.valueOf(it.get("feed_key")));
                row.setSourceType(String.valueOf(it.get("source_type")));
                itemMapper.updateById(row);
                continue;
            }
            ExternalFeedItem fresh = new ExternalFeedItem();
            fresh.setSourceType(String.valueOf(it.get("source_type")));
            fresh.setFeedKey(String.valueOf(it.get("feed_key")));
            fresh.setTitle(title.length() > 500 ? title.substring(0, 500) : title);
            fresh.setSummary(summary == null || summary.isEmpty() ? null
                    : (summary.length() > 2000 ? summary.substring(0, 2000) : summary));
            fresh.setLink(link.length() > 700 ? link.substring(0, 700) : link);
            String author = it.get("author") == null ? null : String.valueOf(it.get("author"));
            fresh.setAuthor(author == null || author.isEmpty() ? null
                    : (author.length() > 200 ? author.substring(0, 200) : author));
            String sourceName = it.get("source_name") == null ? null : String.valueOf(it.get("source_name"));
            fresh.setSourceName(sourceName == null || sourceName.isEmpty() ? null
                    : (sourceName.length() > 100 ? sourceName.substring(0, 100) : sourceName));
            Object meta = it.get("meta");
            fresh.setMeta(jsonStr(meta instanceof Map<?, ?> m ? castMap(m) : Map.of()));
            fresh.setPublishedAt((LocalDateTime) it.get("published_at"));
            fresh.setIsHighlight(false);
            fresh.setReviewStatus("approved");
            itemMapper.insert(fresh);
            inserted++;
        }
        return inserted;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }

    private void trim() {
        for (Map.Entry<String, Integer> e : PER_SOURCE_LIMIT.entrySet()) {
            String stype = e.getKey();
            int limit = e.getValue();
            List<Object> keyObjs = itemMapper.selectObjs(new QueryWrapper<ExternalFeedItem>()
                    .select("DISTINCT feed_key")
                    .eq("source_type", stype));
            for (Object keyObj : keyObjs) {
                String key = keyObj == null ? null : String.valueOf(keyObj);
                if (key == null) {
                    continue;
                }
                List<ExternalFeedItem> rows = itemMapper.selectList(new LambdaQueryWrapper<ExternalFeedItem>()
                        .select(ExternalFeedItem::getId)
                        .eq(ExternalFeedItem::getSourceType, stype)
                        .eq(ExternalFeedItem::getFeedKey, key)
                        .orderByDesc(ExternalFeedItem::getCreatedAt)
                        .orderByDesc(ExternalFeedItem::getId)
                        .last("LIMIT " + limit));
                if (rows.isEmpty()) {
                    continue;
                }
                List<Integer> keep = rows.stream().map(ExternalFeedItem::getId).toList();
                itemMapper.delete(new LambdaQueryWrapper<ExternalFeedItem>()
                        .eq(ExternalFeedItem::getSourceType, stype)
                        .eq(ExternalFeedItem::getFeedKey, key)
                        .notIn(ExternalFeedItem::getId, keep));
            }
        }
    }

    // ==================== 入口 ====================

    public Map<String, Object> ingestAll(String only) {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("inserted", 0);
        Map<String, Object> sourceStats = new LinkedHashMap<>();
        stats.put("sources", sourceStats);
        List<String> errors = new ArrayList<>();
        stats.put("errors", errors);

        syncBuiltinSources();
        ensureStationGraph();
        MediaStationConfig station = getStationConfig();
        if (!Boolean.TRUE.equals(station.getIsEnabled())) {
            log.warn("资讯站已停用，跳过本轮抓取");
            return stats;
        }
        LambdaQueryWrapper<FeedSource> q = new LambdaQueryWrapper<FeedSource>()
                .eq(FeedSource::getEnabled, true)
                .orderByAsc(FeedSource::getSortOrder)
                .orderByAsc(FeedSource::getId);
        if (only != null && !only.isEmpty()) {
            q.eq(FeedSource::getSourceType, only);
        }
        List<FeedSource> sources = sourceMapper.selectList(q);
        boolean hasActiveAccount = accountMapper.selectCount(new LambdaQueryWrapper<MediaAccount>()
                .eq(MediaAccount::getIsEnabled, true)
                .eq(MediaAccount::getStationConnected, true)) > 0;
        if (hasActiveAccount) {
            Set<Integer> linked = linkedSourceIds();
            sources = sources.stream().filter(s -> linked.contains(s.getId())).collect(Collectors.toList());
        }
        if (sources.isEmpty()) {
            log.warn("画布上没有已连接的启用的资讯源，跳过抓取");
        }
        try {
            for (FeedSource src : sources) {
                try {
                    String key = feedKeyForUrl(src);
                    List<Map<String, Object>> items = fetchOne(src, key);
                    if (items.isEmpty()) {
                        continue;
                    }
                    int inserted = upsertFeeds(items);
                    stats.put("inserted", ((Number) stats.get("inserted")).intValue() + inserted);
                    Map<String, Object> s = new LinkedHashMap<>();
                    s.put("fetched", items.size());
                    s.put("inserted", inserted);
                    sourceStats.put(src.getName(), s);
                } catch (Exception ex) {
                    log.warn("来源[{}]失败: {}", src.getName(), ex.getMessage());
                    errors.add(src.getName());
                }
            }
        } finally {
            try {
                trim();
            } catch (Exception ex) {
                log.warn("资讯条目裁剪失败: {}", ex.getMessage());
            }
        }
        return stats;
    }
}
