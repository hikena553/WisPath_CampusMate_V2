package com.mian02.campus.module.campus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.campus.util.AnnouncementParser;
import com.mian02.campus.module.campus.util.AnnouncementParser.AnnouncementItem;
import com.mian02.campus.module.content.entity.CampusImpressionItem;
import com.mian02.campus.module.content.mapper.CampusImpressionItemMapper;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 绵城印象爬虫：抓取 → 增量入库 → 更新缓存（对应 Python app/services/impression_crawler.py）。
 *
 * <p>缓存采用 stale-while-revalidate：过期只代表「该刷新了」，仍返回旧数据，
 * 刷新放到后台线程，接口永远秒开。刷新是同步阻塞网络请求（十余个校站 + 详情页并发取图），
 * 同一时刻只允许一个刷新在跑。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ImpressionCrawlerService {

    public static final String JWC_BASE = "https://jwc.mycc.edu.cn";
    /** 内置绵城院 school_id（历史爬虫条目归属） */
    public static final int BUILTIN_SCHOOL_ID = 1;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0 Safari/537.36";
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** source → [path, urlMarker] */
    private static final Map<String, String[]> JWC_PAGES = Map.of(
            "jwc_jxdt", new String[]{"/jwgl/jxdt.htm", "info/1012/"},
            "jwc_tzgg", new String[]{"/jwgl/tzgg.htm", "info/1011/"},
            "jwc_gjxx", new String[]{"/gjxx.htm", null},
            "jwc_jxjs", new String[]{"/jxjs.htm", "info/"}
    );

    /** 「教务系统入口」网格中不展示的项（按标题 / 链接双重匹配） */
    private static final List<String> HIDDEN_ENTRY_TITLES = List.of("课表查询", "教学校历", "作息时间");
    private static final List<String> HIDDEN_ENTRY_URLS = List.of("/jwgl/kbcx.htm", "/jwgl/jxxl.htm", "/jwgl/zxsj.htm");

    private static final Map<String, String> COLLEGES = new LinkedHashMap<>();

    static {
        COLLEGES.put("马克思主义学院", "https://mksxy.mycc.edu.cn/");
        COLLEGES.put("人工智能学院", "https://xdjsxy.mycc.edu.cn/");
        COLLEGES.put("智能制造与工程学院", "https://xdcsjsxy.mycc.edu.cn/");
        COLLEGES.put("健康与教育学院", "https://xdfw.mycc.edu.cn/");
        COLLEGES.put("商学院", "https://jgxy.mycc.edu.cn/");
        COLLEGES.put("创意设计学院", "https://cysjxy.mycc.edu.cn/");
        COLLEGES.put("终身教育学院", "https://jxjy.mycc.edu.cn/");
    }

    private static final long IMPRESSION_TTL_MS = 300_000L;
    private static final int IMPRESSION_RETENTION_DAYS = 7;
    private static final String STATS_KEY = "campus_impression_stats";

    private final CampusImpressionItemMapper itemMapper;
    private final SystemSettingMapper settingMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private volatile List<Map<String, Object>> cache;
    private volatile long cacheTs;
    private final AtomicBoolean refreshing = new AtomicBoolean(false);

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(TIMEOUT)
            .build();

    // ==================== 缓存 ====================

    /** 读内存缓存：有数据就返回；过期时启动后台刷新，本次仍返回旧数据。 */
    public List<Map<String, Object>> getImpressionCache() {
        List<Map<String, Object>> current = cache;
        if (current == null) {
            return null;
        }
        if (System.currentTimeMillis() - cacheTs >= IMPRESSION_TTL_MS) {
            refreshInBackground();
        }
        return current;
    }

    private void refreshInBackground() {
        if (!refreshing.compareAndSet(false, true)) {
            return;
        }
        Thread worker = new Thread(() -> {
            try {
                refreshImpressionData();
            } finally {
                refreshing.set(false);
            }
        }, "impression-refresh");
        worker.setDaemon(true);
        worker.start();
    }

    /** 定时任务：先增量入库，再从库里回读全部保留数据更新缓存。 */
    @Scheduled(initialDelay = 300_000L, fixedDelay = 1_800_000L)
    public List<Map<String, Object>> scheduledRefresh() {
        if (!refreshing.compareAndSet(false, true)) {
            return cache == null ? List.of() : cache;
        }
        try {
            return refreshImpressionData();
        } finally {
            refreshing.set(false);
        }
    }

    public List<Map<String, Object>> refreshImpressionData() {
        try {
            List<AnnouncementItem> items = crawlAll();
            saveToDb(items);
            List<Map<String, Object>> data = loadImpressionRows();
            cache = data;
            cacheTs = System.currentTimeMillis();
            return data;
        } catch (Exception e) {
            log.error("refresh impression failed", e);
            return cache == null ? List.of() : cache;
        }
    }

    /** 每周清理：删除抓取时间超过保留期的资讯，并把累计删除量写入系统设置。 */
    @Scheduled(initialDelay = 600_000L, fixedDelay = 604_800_000L)
    public int purgeExpiredImpressions() {
        return purgeExpiredImpressions(IMPRESSION_RETENTION_DAYS);
    }

    public int purgeExpiredImpressions(int retentionDays) {
        try {
            String cutoff = LocalDateTime.now().minusDays(retentionDays).format(TS);
            int deleted = itemMapper.delete(new LambdaQueryWrapper<CampusImpressionItem>()
                    .lt(CampusImpressionItem::getFetchedAt, cutoff));
            Map<String, Object> stats = readStats();
            stats.put("total_purged", intOf(stats.get("total_purged")) + deleted);
            stats.put("last_purge_at", LocalDateTime.now().format(TS));
            stats.put("last_purge_deleted", deleted);
            stats.put("last_purge_retention_days", retentionDays);
            writeStats(stats);
            cache = loadImpressionRows();
            cacheTs = System.currentTimeMillis();
            if (deleted > 0) {
                log.info("[资讯保留] 已清理 {} 条超过 {} 天的资讯", deleted, retentionDays);
            }
            return deleted;
        } catch (Exception e) {
            log.error("purge impression failed", e);
            return 0;
        }
    }

    // ==================== 抓取 ====================

    private List<AnnouncementItem> crawlAll() {
        List<AnnouncementItem> results = new ArrayList<>();
        results.addAll(fetchJwcEntries());
        results.addAll(fetchJwcJxdt());
        for (String source : List.of("jwc_tzgg", "jwc_gjxx", "jwc_jxjs")) {
            results.addAll(fetchJwcSimple(source));
        }
        results.addAll(fetchCollegeNews());
        return results;
    }

    private List<AnnouncementItem> fetchJwcEntries() {
        String html = get(JWC_BASE + "/");
        List<AnnouncementItem> items = new ArrayList<>();
        for (AnnouncementItem it : AnnouncementParser.parseSystemEntries(html, JWC_BASE)) {
            if (!isHiddenEntry(it)) {
                items.add(it);
            }
        }
        items.forEach(it -> it.source = "jwc_entries");
        return items;
    }

    /** 教学动态：列表 + 详情页取首图，无图丢弃。 */
    private List<AnnouncementItem> fetchJwcJxdt() {
        String[] page = JWC_PAGES.get("jwc_jxdt");
        String html = get(JWC_BASE + page[0]);
        List<AnnouncementItem> items = new ArrayList<>(
                AnnouncementParser.parseNewsList(html, JWC_BASE, page[1]));
        items = new ArrayList<>(items.subList(0, Math.min(10, items.size())));
        items.forEach(it -> it.source = "jwc_jxdt");
        return attachFirstImages(items, true);
    }

    private List<AnnouncementItem> fetchJwcSimple(String source) {
        String[] page = JWC_PAGES.get(source);
        String html = get(JWC_BASE + page[0]);
        List<AnnouncementItem> items = new ArrayList<>(
                AnnouncementParser.parseNewsList(html, JWC_BASE, page[1]));
        items.forEach(it -> it.source = source);
        items = new ArrayList<>(items.subList(0, Math.min(10, items.size())));
        if ("jwc_gjxx".equals(source)) {
            // 高教信息条目全是外链（教育部/省考试院等），不去外站抓图（慢、易被防盗链）
            return items;
        }
        return attachFirstImages(items, false);
    }

    private List<AnnouncementItem> fetchCollegeNews() {
        List<AnnouncementItem> items = new ArrayList<>();
        for (Map.Entry<String, String> entry : COLLEGES.entrySet()) {
            String name = entry.getKey();
            String url = entry.getValue();
            String html;
            try {
                html = get(url);
            } catch (Exception e) {
                log.warn("college {} fetch failed: {}", name, e.getMessage());
                continue;
            }
            List<AnnouncementItem> parsed = AnnouncementParser.parseCollegeNews(html, name, url);
            List<AnnouncementItem> top = parsed.subList(0, Math.min(2, parsed.size()));
            top.forEach(it -> it.source = "college_news");
            items.addAll(top);
        }
        return attachFirstImages(items, false);
    }

    /** 并发进详情页取正文首图（只认 __local/，天然跳过站点图标）；dropWithoutImage 沿用老规则。 */
    private List<AnnouncementItem> attachFirstImages(List<AnnouncementItem> items, boolean dropWithoutImage) {
        if (items.isEmpty()) {
            return items;
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (AnnouncementItem it : items) {
                futures.add(pool.submit(() -> {
                    try {
                        return get(it.url);
                    } catch (Exception e) {
                        return null;
                    }
                }));
            }
            List<AnnouncementItem> result = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                AnnouncementItem it = items.get(i);
                String html;
                try {
                    html = futures.get(i).get();
                } catch (Exception e) {
                    html = null;
                }
                String img = html == null ? null : AnnouncementParser.parseDetailFirstImage(html, detailBase(it.url));
                if (img != null && !img.isEmpty()) {
                    it.imageUrl = img;
                } else if (dropWithoutImage) {
                    continue;
                }
                result.add(it);
            }
            return result;
        } finally {
            pool.shutdown();
        }
    }

    private static boolean isHiddenEntry(AnnouncementItem item) {
        String title = item.title == null ? "" : item.title;
        String url = item.url == null ? "" : item.url.replaceAll("/+$", "");
        return HIDDEN_ENTRY_TITLES.stream().anyMatch(title::contains)
                || HIDDEN_ENTRY_URLS.stream().anyMatch(url::endsWith);
    }

    private static String detailBase(String url) {
        try {
            URI uri = URI.create(url);
            return uri.getScheme() + "://" + uri.getHost();
        } catch (Exception e) {
            return AnnouncementParser.DEFAULT_BASE;
        }
    }

    private String get(String url) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(TIMEOUT)
                .header("User-Agent", UA)
                .GET()
                .build();
        try {
            HttpResponse<byte[]> resp = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode() + " for " + url);
            }
            return new String(resp.body(), StandardCharsets.UTF_8);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("抓取失败: " + url, e);
        }
    }

    // ==================== 入库 / 回读 / 统计 ====================

    /** 增量入库：按 URL（空 URL 用 source|title）去重，返回本次新增条数。 */
    public int saveToDb(List<AnnouncementItem> items) {
        try {
            Set<String> existing = new LinkedHashSet<>();
            for (CampusImpressionItem row : itemMapper.selectList(
                    new LambdaQueryWrapper<CampusImpressionItem>()
                            .select(CampusImpressionItem::getUrl, CampusImpressionItem::getSource,
                                    CampusImpressionItem::getTitle))) {
                String url = row.getUrl() == null ? "" : row.getUrl().trim();
                existing.add(url.isEmpty() ? row.getSource() + "|" + row.getTitle() : url);
            }
            String now = LocalDateTime.now().format(TS);
            int inserted = 0;
            for (AnnouncementItem it : items) {
                String url = it.url == null ? "" : it.url.trim();
                String key = url.isEmpty() ? it.source + "|" + it.title : url;
                if (!existing.add(key)) {
                    continue;
                }
                CampusImpressionItem row = new CampusImpressionItem();
                row.setSource(it.source);
                row.setCollegeKey(it.collegeKey);
                row.setTitle(it.title);
                row.setImageUrl(it.imageUrl);
                row.setUrl(url);
                row.setDate(it.date);
                row.setFetchedAt(now);
                row.setOwnerType("school");
                row.setOwnerId(BUILTIN_SCHOOL_ID);
                itemMapper.insert(row);
                inserted++;
            }
            if (inserted > 0) {
                Map<String, Object> stats = readStats();
                stats.put("total_crawled", intOf(stats.get("total_crawled")) + inserted);
                stats.put("last_crawl_at", now);
                stats.put("last_crawl_new", inserted);
                stats.put("last_crawl_total", (int) (long) itemMapper.selectCount(null));
                writeStats(stats);
            }
            return inserted;
        } catch (Exception e) {
            log.error("save impression failed", e);
            return 0;
        }
    }

    /** 从库里读取全部保留期内的资讯：发布日期倒序，无日期排最后。 */
    public List<Map<String, Object>> loadImpressionRows() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CampusImpressionItem r : itemMapper.selectList(new QueryWrapper<CampusImpressionItem>()
                .orderByAsc("date IS NULL")
                .orderByDesc("date")
                .orderByDesc("id"))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("source", r.getSource());
            m.put("college_key", r.getCollegeKey());
            m.put("title", r.getTitle());
            m.put("image_url", r.getImageUrl());
            m.put("url", r.getUrl());
            m.put("date", r.getDate());
            m.put("fetched_at", r.getFetchedAt());
            m.put("owner_type", r.getOwnerType());
            m.put("owner_id", r.getOwnerId());
            out.add(m);
        }
        return out;
    }

    private Map<String, Object> readStats() {
        SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, STATS_KEY));
        if (row == null || row.getValue() == null || row.getValue().isEmpty()) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(row.getValue(), Map.class);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private void writeStats(Map<String, Object> stats) {
        String payload;
        try {
            payload = objectMapper.writeValueAsString(stats);
        } catch (Exception e) {
            return;
        }
        SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, STATS_KEY));
        if (row != null) {
            row.setValue(payload);
            settingMapper.updateById(row);
        } else {
            SystemSetting created = new SystemSetting();
            created.setKey(STATS_KEY);
            created.setValue(payload);
            created.setDescription("校园资讯抓取累计统计");
            settingMapper.insert(created);
        }
    }

    private static int intOf(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }
}
