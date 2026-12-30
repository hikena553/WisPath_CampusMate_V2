package com.mian02.campus.module.campus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.campus.util.AnnouncementParser;
import com.mian02.campus.module.campus.util.AnnouncementParser.AnnouncementItem;
import com.mian02.campus.module.campus.util.GenericSiteParser;
import com.mian02.campus.module.content.entity.CampusArticleSocial;
import com.mian02.campus.module.content.entity.CampusImpressionItem;
import com.mian02.campus.module.content.entity.CampusScenery;
import com.mian02.campus.module.content.mapper.CampusImpressionItemMapper;
import com.mian02.campus.module.content.mapper.CampusSceneryMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import com.mian02.campus.module.school.entity.School;
import com.mian02.campus.module.school.mapper.SchoolMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 校园资讯聚合（对应 Python app/api/campus.py 的景点/图集/公告/印象/阅读段）。
 *
 * <p>图集与公告来自校站抓取，统一走 5 分钟内存缓存：校站响应常 1~3 秒，
 * 每次请求都直连会把首页拖垮；抓取失败不抛错，返回空列表让前端优雅降级。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CampusService {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final long CACHE_TTL_MS = 300_000L;
    private static final int ANNOUNCEMENT_LIMIT = 20;
    private static final String CAMPUS_BASE = "https://www.mycc.edu.cn";
    private static final String GALLERY_URL = "https://www.mycc.edu.cn/mcyx/xyfg.htm";
    private static final String ANNOUNCEMENT_URL = "https://jwc.mycc.edu.cn/jwgl/tzgg.htm";
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    private final CampusSceneryMapper sceneryMapper;
    private final CampusImpressionItemMapper impressionMapper;
    private final UserMapper userMapper;
    private final SchoolMapper schoolMapper;
    private final ArticleReaderService readerService;
    private final CampusSocialService socialService;
    private final ImpressionCrawlerService impressionCrawlerService;

    private record CacheEntry(long ts, List<Map<String, Object>> data) {
    }

    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(TIMEOUT)
            .build();

    // ==================== 校园景点 ====================

    public List<CampusScenery> listSceneries(String area) {
        LambdaQueryWrapper<CampusScenery> query = new LambdaQueryWrapper<>();
        if (area != null && !area.isEmpty()) {
            query.eq(CampusScenery::getArea, area);
        }
        return sceneryMapper.selectList(query);
    }

    // ==================== 校园图集 ====================

    public List<Map<String, Object>> listGallery() {
        List<Map<String, Object>> cached = readCache("gallery");
        if (cached != null) {
            return cached;
        }
        try {
            String html = fetchText(GALLERY_URL);
            List<Map<String, Object>> items = new ArrayList<>();
            for (Element li : Jsoup.parse(html).select(".main-pic-list li")) {
                Element a = li.selectFirst("a");
                Element img = li.selectFirst("img");
                if (a == null || img == null) {
                    continue;
                }
                String title = a.attr("title").trim();
                String src = img.attr("src");
                if (src.isEmpty() || title.isEmpty()) {
                    continue;
                }
                if (!src.startsWith("http")) {
                    src = CAMPUS_BASE + src;
                }
                String campus = title.contains("安州") ? "安州" : title.contains("游仙") ? "游仙" : "未知";
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("title", title);
                item.put("image_url", src);
                item.put("campus", campus);
                items.add(item);
            }
            writeCache("gallery", items);
            return items;
        } catch (Exception e) {
            log.warn("gallery fetch failed: {}", e.getMessage());
            return List.of();
        }
    }

    // ==================== 校园公告 ====================

    /** 教务处通知公告：抓整页列表，按日期降序取前 20 条（无日期排末尾）。按单位开放，仅内置绵城院有现成公告爬虫。 */
    public List<Map<String, Object>> listAnnouncements(long userId) {
        OwnerScope scope = requireScope(userId);
        if (!"school".equals(scope.ownerType()) || scope.ownerId() != ImpressionCrawlerService.BUILTIN_SCHOOL_ID) {
            return List.of();
        }
        List<Map<String, Object>> cached = readCache("announcements");
        if (cached != null) {
            return cached;
        }
        try {
            String html = fetchText(ANNOUNCEMENT_URL);
            List<AnnouncementItem> parsed = new ArrayList<>(
                    AnnouncementParser.parseAnnouncementList(html, AnnouncementParser.DEFAULT_BASE));
            parsed.sort(Comparator.comparing((AnnouncementItem p) -> p.date == null ? "" : p.date).reversed());
            List<Map<String, Object>> items = new ArrayList<>();
            for (AnnouncementItem p : parsed.subList(0, Math.min(ANNOUNCEMENT_LIMIT, parsed.size()))) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("title", p.title);
                m.put("date", p.date);
                m.put("url", p.url);
                items.add(m);
            }
            writeCache("announcements", items);
            return items;
        } catch (Exception e) {
            log.warn("announcements fetch failed: {}", e.getMessage());
            return List.of();
        }
    }

    // ==================== 绵城印象 ====================

    /** 缓存 → 数据库 → 实时爬取兜底（与 Python 同序）；按当前用户单位过滤。 */
    public List<Map<String, Object>> listImpression(long userId) {
        OwnerScope scope = requireScope(userId);
        List<Map<String, Object>> cached = impressionCrawlerService.getImpressionCache();
        if (cached != null) {
            return filterByScope(cached, scope);
        }
        List<CampusImpressionItem> rows = impressionMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<CampusImpressionItem>()
                        .eq("owner_type", scope.ownerType())
                        .eq("owner_id", scope.ownerId())
                        .orderByAsc("date IS NULL")
                        .orderByDesc("date")
                        .orderByDesc("id"));
        if (!rows.isEmpty()) {
            List<Map<String, Object>> data = new ArrayList<>();
            for (CampusImpressionItem r : rows) {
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
                data.add(m);
            }
            return data;
        }
        if ("school".equals(scope.ownerType())
                && scope.ownerId() == ImpressionCrawlerService.BUILTIN_SCHOOL_ID) {
            return filterByScope(impressionCrawlerService.refreshImpressionData(), scope);
        }
        return genericFallback(scope);
    }

    /** 通用官网兜底：库内无条目时，按单位官网直抓首页/列表页宽松解析；无 URL 或失败返回空。 */
    private List<Map<String, Object>> genericFallback(OwnerScope scope) {
        String url = resolveSourceUrl(scope);
        if (!isNotBlank(url)) {
            return List.of();
        }
        try {
            String html = fetchText(url);
            List<Map<String, Object>> parsed = GenericSiteParser.parse(html, url);
            List<Map<String, Object>> out = new ArrayList<>();
            for (Map<String, Object> p : parsed) {
                p.put("owner_type", scope.ownerType());
                p.put("owner_id", scope.ownerId());
                out.add(p);
            }
            return out;
        } catch (Exception e) {
            log.warn("generic website fallback failed [{}]: {}", url, e.getMessage());
            return List.of();
        }
    }

    private String resolveSourceUrl(OwnerScope scope) {
        if ("enterprise".equals(scope.ownerType())) {
            User enterprise = userMapper.selectById(scope.ownerId());
            return enterprise == null ? null : enterprise.getWebsiteUrl();
        }
        if ("school".equals(scope.ownerType())) {
            School school = schoolMapper.selectById(scope.ownerId());
            if (school == null) {
                return null;
            }
            return isNotBlank(school.getNewsUrl()) ? school.getNewsUrl() : school.getWebsiteUrl();
        }
        return null;
    }

    // ==================== 单位归属解析 ====================

    /** 资讯归属单位：学生 → 学校，企业 → 本企业；未绑定单位为 null。 */
    private record OwnerScope(String ownerType, int ownerId) {
    }

    private OwnerScope requireScope(long userId) {
        OwnerScope scope = resolveScope(userId);
        if (scope == null) {
            throw BizException.forbidden("未绑定单位，暂不开放资讯中心");
        }
        return scope;
    }

    private OwnerScope resolveScope(long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            return null;
        }
        String role = user.getRole() == null ? "" : user.getRole().toUpperCase();
        if ("ENTERPRISE".equals(role)) {
            if (isNotBlank(user.getWebsiteUrl()) && isNotBlank(user.getCompanyName())) {
                return new OwnerScope("enterprise", (int) user.getId());
            }
            return null;
        }
        if ("STUDENT".equals(role)) {
            if (user.getSchoolId() != null) {
                return new OwnerScope("school", user.getSchoolId());
            }
            return null;
        }
        return null;
    }

    /** 按归属过滤；缓存/历史条目缺归属字段时，仅兼容内置绵城院（school/1）。 */
    private List<Map<String, Object>> filterByScope(List<Map<String, Object>> data, OwnerScope scope) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> item : data) {
            Object ownerType = item.get("owner_type");
            Object ownerId = item.get("owner_id");
            if (ownerType == null && ownerId == null) {
                if ("school".equals(scope.ownerType()) && scope.ownerId() == ImpressionCrawlerService.BUILTIN_SCHOOL_ID) {
                    out.add(item);
                }
                continue;
            }
            if (scope.ownerType().equals(ownerType) && Integer.valueOf(scope.ownerId()).equals(ownerId)) {
                out.add(item);
            }
        }
        return out;
    }

    private static boolean isNotBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    // ==================== 站内阅读 ====================

    /** 白名单判断（controller 的 embed 入参拦截复用同一套规则）。 */
    public boolean isAllowedUrl(String url) {
        return readerService.isAllowedUrl(url);
    }

    /** 入参长度约束：与 Python Query(min_length=8, max_length=700) 对齐。 */
    public void requireUrlShape(String url) {
        if (url == null || url.length() < 8 || url.length() > 700) {
            throw BizException.unprocessable("url 长度需在 8-700 之间");
        }
    }

    /** 代理抓取校内页面并提取正文/链接清单；附带能否「原页渲染」的标记。 */
    public Map<String, Object> readArticle(String url) {
        requireUrlShape(url);
        if (!readerService.isAllowedUrl(url)) {
            throw BizException.badRequest("仅支持校内站点链接");
        }
        Map<String, Object> data;
        try {
            data = readerService.readUrl(url);
        } catch (ArticleReaderService.PageFetchException e) {
            throw new BizException(502, "页面抓取失败：" + e.getMessage());
        } catch (Exception e) {
            log.warn("reader parse failed: {} ({})", url, e.getMessage());
            throw new BizException(502, "页面解析失败");
        }
        data.put("supports_original", !readerService.requiresJs(url));
        return data;
    }

    /**
     * 资讯详情子页：正文（或链接清单）+ 互动状态。
     * 浏览数在这里 +1；抓取失败不 502，改为 kind=error 让互动区仍可用。
     */
    public Map<String, Object> articleDetail(String url, long userId) {
        requireUrlShape(url);
        if (!readerService.isAllowedUrl(url)) {
            throw BizException.badRequest("仅支持校内站点链接");
        }
        CampusArticleSocial row = socialService.bumpView(url);
        Map<String, Object> article;
        try {
            article = readerService.readUrl(url);
            article.put("supports_original", !readerService.requiresJs(url));
            Object title = article.get("title");
            if (title != null && !String.valueOf(title).isBlank()) {
                socialService.refreshTitleIfAny(url, String.valueOf(title));
            }
        } catch (Exception e) {
            log.warn("campus article detail fetch failed: {} ({})", url, e.getMessage());
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("kind", "error");
            err.put("title", row != null && row.getTitle() != null ? row.getTitle() : "");
            err.put("date", null);
            err.put("content_html", null);
            err.put("links", List.of());
            err.put("attachments", List.of());
            err.put("source_url", url);
            err.put("supports_original", false);
            article = err;
        }
        Object title = article.get("title");
        Map<String, Object> social = socialService.articleSocial(url, userId,
                title == null ? null : String.valueOf(title));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("article", article);
        out.put("social", social);
        return out;
    }

    // ==================== 内部：抓取与缓存 ====================

    private String fetchText(String url) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(TIMEOUT)
                .header("User-Agent", UA)
                .GET()
                .build();
        try {
            HttpResponse<byte[]> resp = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode());
            }
            return new String(resp.body(), StandardCharsets.UTF_8);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("抓取被中断", e);
        } catch (Exception e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private List<Map<String, Object>> readCache(String key) {
        CacheEntry entry = cache.get(key);
        if (entry != null && System.currentTimeMillis() - entry.ts() < CACHE_TTL_MS) {
            return entry.data();
        }
        return null;
    }

    private void writeCache(String key, List<Map<String, Object>> data) {
        cache.put(key, new CacheEntry(System.currentTimeMillis(), data));
    }
}
