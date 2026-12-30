package com.mian02.campus.module.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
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
import com.mian02.campus.module.school.entity.School;
import com.mian02.campus.module.school.mapper.SchoolMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 外部资讯（对应 Python app/api/feeds.py 与 app/api/admin/feeds.py）。
 *
 * 范围：资讯流读取、移动端资讯分类、资讯源 CRUD、管理端条目分页/审核/删除。
 * 抓取管道（POST /api/feeds/refresh、POST /api/admin/feeds/refresh）依赖多站点解析器，
 * 仍留在 Python 侧（见 docs/java/P5进度.md）。
 */
@Service
@RequiredArgsConstructor
public class FeedService {

    private static final Set<String> ALLOWED_TYPES = Set.of(
            "papers", "agents", "opensource", "news", "ai_news", "rankings", "cn_ai", "career", "gig");
    private static final Set<String> ALLOWED_KINDS = Set.of(
            "rss", "html", "arxiv", "github", "gitee", "lmarena");
    private static final Set<String> REVIEW_STATUSES = Set.of("pending", "approved", "rejected");
    private static final int STATION_ID = 1;
    private static final Set<String> PRIVATE_HOST_EXACT = Set.of("localhost");
    private static final List<String> PRIVATE_HOST_SUFFIXES = List.of(".localhost", ".local", ".internal", ".lan");

    private final ExternalFeedItemMapper itemMapper;
    private final FeedSourceMapper sourceMapper;
    private final MediaAccountMapper accountMapper;
    private final MediaStationConfigMapper stationMapper;
    private final MediaSourceLinkMapper linkMapper;
    private final UserMapper userMapper;
    private final SchoolMapper schoolMapper;
    private final ObjectMapper objectMapper;

    // ==================== 资讯流 ====================

    public List<Map<String, Object>> list(boolean admin, Integer userId, String sourceType, Integer accountId, int limit, String q) {
        if (limit < 1 || limit > 50) {
            throw BizException.unprocessable("limit 需在 1-50 之间");
        }
        String type = sourceType == null ? "all" : sourceType;
        QueryWrapper<ExternalFeedItem> qw = new QueryWrapper<>();
        if (!admin) {
            qw.eq("review_status", "approved");
            // 阶段三：资讯源按学校隔离 —— 仅展示「通用源 + 本校源」的内容；
            // 校外人员 / 企业（school_id 为空）只能看到通用源。
            Integer userSchoolId = null;
            if (userId != null) {
                User user = userMapper.selectById(userId);
                userSchoolId = user == null ? null : user.getSchoolId();
            }
            List<FeedSource> scoped = sourceMapper.selectList(new LambdaQueryWrapper<FeedSource>()
                    .isNotNull(FeedSource::getSchoolId));
            List<String> excludedKeys = new ArrayList<>();
            for (FeedSource s : scoped) {
                if (s.getFeedKey() == null || s.getFeedKey().isEmpty()) {
                    continue;
                }
                if (userSchoolId == null || !userSchoolId.equals(s.getSchoolId())) {
                    excludedKeys.add(s.getFeedKey());
                }
            }
            if (!excludedKeys.isEmpty()) {
                qw.notIn("feed_key", excludedKeys);
            }
        }
        if (accountId != null) {
            MediaAccount account = visibleAccount(accountId);
            if (account == null) {
                return List.of();
            }
            Set<String> feedKeys = linkedFeedKeys(account);
            if (feedKeys != null && feedKeys.isEmpty()) {
                return List.of();
            }
            if (feedKeys != null) {
                qw.in("feed_key", feedKeys);
            }
            List<String> scope = jsonList(account.getContentScope());
            if (!scope.isEmpty()) {
                qw.in("source_type", scope);
            }
        }
        if (ALLOWED_TYPES.contains(type)) {
            qw.eq("source_type", type);
        } else if (!"all".equals(type)) {
            throw BizException.badRequest("不支持的资讯类型");
        }
        if (q != null && q.length() > 60) {
            throw BizException.unprocessable("q 不能超过 60 字");
        }
        String kw = q == null ? "" : q.strip();
        if (!kw.isEmpty()) {
            qw.and(w -> w.like("title", kw).or().like("summary", kw));
        }
        qw.orderByDesc("is_highlight").orderByDesc("published_at").orderByDesc("id")
                .last("LIMIT " + limit);
        return toItemList(itemMapper.selectList(qw), false);
    }

    /** 移动端资讯分类：启用 + 已接入资讯站的账号，附可见源数与条目数。 */
    public List<Map<String, Object>> listAccounts() {
        if (!stationIsOn()) {
            return List.of();
        }
        List<MediaAccount> accounts = accountMapper.selectList(new LambdaQueryWrapper<MediaAccount>()
                .eq(MediaAccount::getIsEnabled, true)
                .eq(MediaAccount::getStationConnected, true)
                .orderByAsc(MediaAccount::getId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (MediaAccount account : accounts) {
            User user = userMapper.selectById(account.getUserId());
            if (user == null) {
                continue;
            }
            Set<String> feedKeys = linkedFeedKeys(account);
            long sourceCount = linkMapper.selectCount(new LambdaQueryWrapper<MediaSourceLink>()
                    .eq(MediaSourceLink::getAccountId, account.getId())
                    .eq(MediaSourceLink::getEnabled, true)
                    .inSql(MediaSourceLink::getFeedSourceId,
                            "SELECT id FROM feed_sources WHERE enabled = 1"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", account.getId());
            m.put("name", user.getName());
            m.put("avatar", user.getAvatar());
            m.put("signature", user.getSignature());
            m.put("content_scope", jsonList(account.getContentScope()));
            m.put("source_count", (int) sourceCount);
            m.put("item_count", accountItemCount(account, feedKeys));
            out.add(m);
        }
        return out;
    }

    // ==================== 资讯源（学生端只读 + 管理） ====================

    public List<Map<String, Object>> listSources(String sourceType) {
        List<FeedSource> rows = sourceMapper.selectList(new LambdaQueryWrapper<FeedSource>()
                .orderByAsc(FeedSource::getSortOrder)
                .orderByAsc(FeedSource::getId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (FeedSource s : rows) {
            if (ALLOWED_TYPES.contains(sourceType) && !sourceType.equals(s.getSourceType())) {
                continue;
            }
            out.add(sourceOut(s));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> createSource(Map<String, Object> body, boolean admin) {
        String name = str(body.get("name"));
        String kind = str(body.get("kind"));
        String sourceType = str(body.get("source_type"));
        String url = str(body.get("url"));
        validateSourceFields(name, kind, sourceType, url, body);
        requireHostname(url);
        validateSourceUrl(url);
        FeedSource dup = sourceMapper.selectOne(new LambdaQueryWrapper<FeedSource>()
                .eq(FeedSource::getKind, kind)
                .eq(FeedSource::getUrl, url)
                .last("LIMIT 1"));
        if (dup != null) {
            throw BizException.conflict(admin ? "相同地址的资讯源已存在" : "相同 URL 已存在");
        }
        FeedSource src = new FeedSource();
        src.setName(name);
        src.setKind(kind);
        src.setSourceType(sourceType);
        src.setUrl(url);
        src.setQuery(str(body.get("query")));
        src.setBaseUrl(str(body.get("base_url")));
        src.setFilterKw(writeJson(body.get("filter_kw")));
        src.setDateOnly(Boolean.TRUE.equals(body.get("date_only")));
        src.setPerPage(body.get("per_page") == null ? 10 : ((Number) body.get("per_page")).intValue());
        src.setIsBuiltin(false);
        src.setEnabled(admin ? !Boolean.FALSE.equals(body.get("enabled")) : true);
        src.setSortOrder(0);
        src.setSchoolId(resolveSchoolId(body.get("school_id")));
        // 插入时 created_at / updated_at 均为 UTC（Python 模型默认 datetime.now(timezone.utc)）
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        src.setCreatedAt(now);
        src.setUpdatedAt(now);
        sourceMapper.insert(src);
        // 与 Python _feed_key_for_url 同口径：新建即回写稳定的去重标识（域名_源ID），
        // 学校隔离 / 账号连线 / 抓取入库都以 feed_key 关联，不能等到首次抓取才补。
        String host = hostnameOf(url);
        String keyBase = host == null ? "source" : host.replace(".", "_").replace(":", "_");
        String keySuffix = "_" + src.getId();
        if (keyBase.length() + keySuffix.length() > 50) {
            keyBase = keyBase.substring(0, 50 - keySuffix.length());
        }
        src.setFeedKey(keyBase + keySuffix);
        sourceMapper.updateById(src);
        return admin ? adminSourceOut(src, 0, null) : sourceOut(src);
    }

    @Transactional
    public Map<String, Object> updateSource(int sourceId, Map<String, Object> body, boolean admin) {
        FeedSource src = sourceMapper.selectById(sourceId);
        if (src == null) {
            throw BizException.notFound("资讯源不存在");
        }
        String url = str(body.get("url"));
        if (url != null) {
            if (url.length() < 5 || url.length() > 700) {
                throw BizException.unprocessable("url 长度需在 5-700 之间");
            }
            validateSourceUrl(url);
            src.setUrl(url);
        }
        String name = str(body.get("name"));
        if (name != null) {
            if (name.isEmpty() || name.length() > 100) {
                throw BizException.unprocessable("name 长度需在 1-100 之间");
            }
            src.setName(name);
        }
        Object enabled = body.get("enabled");
        if (enabled instanceof Boolean b) {
            src.setEnabled(b);
        }
        if (body.get("query") != null) {
            String query = str(body.get("query"));
            if (query.length() > 500) {
                throw BizException.unprocessable("query 不能超过 500 字");
            }
            src.setQuery(query);
        }
        if (body.get("base_url") != null) {
            String baseUrl = str(body.get("base_url"));
            if (baseUrl.length() > 300) {
                throw BizException.unprocessable("base_url 不能超过 300 字");
            }
            src.setBaseUrl(baseUrl);
        }
        if (body.get("filter_kw") != null) {
            src.setFilterKw(writeJson(body.get("filter_kw")));
        }
        Object dateOnly = body.get("date_only");
        if (dateOnly instanceof Boolean b) {
            src.setDateOnly(b);
        }
        Object perPage = body.get("per_page");
        if (perPage instanceof Number n) {
            if (n.intValue() < 1 || n.intValue() > 50) {
                throw BizException.unprocessable("per_page 需在 1-50 之间");
            }
            src.setPerPage(n.intValue());
        }
        boolean hasSchoolField = body.containsKey("school_id");
        Integer resolvedSchoolId = hasSchoolField ? resolveSchoolId(body.get("school_id")) : null;
        if (hasSchoolField && resolvedSchoolId != null) {
            src.setSchoolId(resolvedSchoolId);
        }
        src.setUpdatedAt(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
        sourceMapper.updateById(src);
        if (hasSchoolField && resolvedSchoolId == null) {
            // MyBatis-Plus updateById 忽略 null 字段：重置为通用源必须显式 set null
            sourceMapper.update(null, new LambdaUpdateWrapper<FeedSource>()
                    .eq(FeedSource::getId, sourceId)
                    .set(FeedSource::getSchoolId, null));
            src.setSchoolId(null);
        }
        if (!admin) {
            return sourceOut(src);
        }
        Map<String, Long> keyCounts = new HashMap<>();
        Map<String, Long> typeCounts = new HashMap<>();
        Map<String, LocalDateTime> lastSeen = new HashMap<>();
        collectCounts(keyCounts, typeCounts, lastSeen);
        int count = src.getFeedKey() != null && !src.getFeedKey().isEmpty()
                ? keyCounts.getOrDefault(src.getFeedKey(), 0L).intValue()
                : typeCounts.getOrDefault(src.getSourceType(), 0L).intValue();
        return adminSourceOut(src, count, src.getFeedKey() == null ? null : lastSeen.get(src.getFeedKey()));
    }

    @Transactional
    public Map<String, Object> deleteSource(int sourceId, boolean admin) {
        FeedSource src = sourceMapper.selectById(sourceId);
        if (src == null) {
            throw BizException.notFound("资讯源不存在");
        }
        if (Boolean.TRUE.equals(src.getIsBuiltin())) {
            throw BizException.forbidden("内置预设源不可删除，可停用");
        }
        sourceMapper.deleteById(sourceId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        if (admin) {
            out.put("message", "已删除资讯源「" + src.getName() + "」");
        }
        return out;
    }

    // ==================== 管理端资讯源 ====================

    public List<Map<String, Object>> adminSources(String sourceType) {
        List<FeedSource> rows = sourceMapper.selectList(new LambdaQueryWrapper<FeedSource>()
                .orderByAsc(FeedSource::getSortOrder)
                .orderByAsc(FeedSource::getId));
        Map<String, Long> keyCounts = new HashMap<>();
        Map<String, Long> typeCounts = new HashMap<>();
        Map<String, LocalDateTime> lastSeen = new HashMap<>();
        collectCounts(keyCounts, typeCounts, lastSeen);
        List<Map<String, Object>> out = new ArrayList<>();
        for (FeedSource s : rows) {
            if (ALLOWED_TYPES.contains(sourceType) && !sourceType.equals(s.getSourceType())) {
                continue;
            }
            if (s.getFeedKey() != null && !s.getFeedKey().isEmpty()) {
                out.add(adminSourceOut(s, keyCounts.getOrDefault(s.getFeedKey(), 0L).intValue(),
                        lastSeen.get(s.getFeedKey())));
            } else {
                out.add(adminSourceOut(s, typeCounts.getOrDefault(s.getSourceType(), 0L).intValue(), null));
            }
        }
        return out;
    }

    // ==================== 管理端条目 ====================

    public Map<String, Object> adminItems(String sourceType, String q, String feedKey, String reviewStatus,
                                          int page, int pageSize) {
        if (page < 1 || pageSize < 1 || pageSize > 200) {
            throw BizException.unprocessable("page/page_size 超出范围");
        }
        if (q != null && q.length() > 60) {
            throw BizException.unprocessable("q 不能超过 60 字");
        }
        if (feedKey != null && feedKey.length() > 50) {
            throw BizException.unprocessable("feed_key 不能超过 50 字");
        }
        QueryWrapper<ExternalFeedItem> qw = new QueryWrapper<>();
        String type = sourceType == null ? "all" : sourceType;
        if (ALLOWED_TYPES.contains(type)) {
            qw.eq("source_type", type);
        } else if (!"all".equals(type)) {
            throw BizException.badRequest("不支持的资讯类型");
        }
        if (feedKey != null && !feedKey.isEmpty()) {
            qw.eq("feed_key", feedKey);
        }
        if (reviewStatus != null && REVIEW_STATUSES.contains(reviewStatus)) {
            qw.eq("review_status", reviewStatus);
        }
        String kw = q == null ? "" : q.strip();
        if (!kw.isEmpty()) {
            qw.and(w -> w.like("title", kw).or().like("summary", kw));
        }
        long total = itemMapper.selectCount(qw);
        qw.orderByDesc("is_highlight").orderByDesc("published_at").orderByDesc("id")
                .last("LIMIT " + pageSize + " OFFSET " + ((page - 1) * pageSize));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", toItemList(itemMapper.selectList(qw), true));
        out.put("total", total);
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("total_pages", (int) ((total + pageSize - 1) / pageSize));
        return out;
    }

    @Transactional
    public Map<String, Object> updateItem(int itemId, Boolean isHighlight, String reviewStatus, String reviewNote) {
        ExternalFeedItem item = itemMapper.selectById(itemId);
        if (item == null) {
            throw BizException.notFound("资讯条目不存在");
        }
        if (isHighlight != null) {
            item.setIsHighlight(isHighlight);
        }
        if (reviewStatus != null && REVIEW_STATUSES.contains(reviewStatus)) {
            item.setReviewStatus(reviewStatus);
        }
        if (reviewNote != null) {
            item.setReviewNote(cut(reviewNote, 200));
        }
        item.setUpdatedAt(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
        itemMapper.updateById(item);
        return itemOut(item, true);
    }

    @Transactional
    public Map<String, Object> deleteItem(int itemId) {
        ExternalFeedItem item = itemMapper.selectById(itemId);
        if (item == null) {
            throw BizException.notFound("资讯条目不存在");
        }
        itemMapper.deleteById(itemId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    // ==================== 账号可见性（与 Python media_account_service 同口径） ====================

    private boolean stationIsOn() {
        MediaStationConfig station = stationMapper.selectById(STATION_ID);
        return station == null || Boolean.TRUE.equals(station.getIsEnabled());
    }

    private MediaAccount visibleAccount(int accountId) {
        if (!stationIsOn()) {
            return null;
        }
        MediaAccount account = accountMapper.selectById(accountId);
        if (account == null) {
            return null;
        }
        if (!Boolean.TRUE.equals(account.getIsEnabled()) || !Boolean.TRUE.equals(account.getStationConnected())) {
            return null;
        }
        return account;
    }

    /** null = 账号未配置连接线（沿用旧的内容方向过滤）；空集 = 连接线全断。 */
    private Set<String> linkedFeedKeys(MediaAccount account) {
        List<MediaSourceLink> links = linkMapper.selectList(new LambdaQueryWrapper<MediaSourceLink>()
                .eq(MediaSourceLink::getAccountId, account.getId()));
        if (links.isEmpty()) {
            return null;
        }
        Set<String> keys = new LinkedHashSet<>();
        for (MediaSourceLink link : links) {
            if (!Boolean.TRUE.equals(link.getEnabled())) {
                continue;
            }
            FeedSource source = sourceMapper.selectById(link.getFeedSourceId());
            if (source != null && Boolean.TRUE.equals(source.getEnabled())
                    && source.getFeedKey() != null && !source.getFeedKey().isEmpty()) {
                keys.add(source.getFeedKey());
            }
        }
        return keys;
    }

    private int accountItemCount(MediaAccount account, Set<String> feedKeys) {
        if (feedKeys != null && feedKeys.isEmpty()) {
            return 0;
        }
        QueryWrapper<ExternalFeedItem> qw = new QueryWrapper<>();
        if (feedKeys != null) {
            qw.in("feed_key", feedKeys);
        }
        List<String> scope = jsonList(account.getContentScope());
        if (!scope.isEmpty()) {
            qw.in("source_type", scope);
        }
        return itemMapper.selectCount(qw).intValue();
    }

    private void collectCounts(Map<String, Long> keyCounts, Map<String, Long> typeCounts,
                               Map<String, LocalDateTime> lastSeen) {
        QueryWrapper<ExternalFeedItem> byKey = new QueryWrapper<>();
        byKey.select("feed_key", "COUNT(id) AS cnt").groupBy("feed_key");
        for (Map<String, Object> row : itemMapper.selectMaps(byKey)) {
            Object key = row.get("feed_key");
            Object cnt = row.get("cnt");
            if (key != null) {
                keyCounts.put(String.valueOf(key), cnt instanceof Number n ? n.longValue() : 0L);
            }
        }
        QueryWrapper<ExternalFeedItem> byType = new QueryWrapper<>();
        byType.select("source_type", "COUNT(id) AS cnt").groupBy("source_type");
        for (Map<String, Object> row : itemMapper.selectMaps(byType)) {
            Object key = row.get("source_type");
            Object cnt = row.get("cnt");
            if (key != null) {
                typeCounts.put(String.valueOf(key), cnt instanceof Number n ? n.longValue() : 0L);
            }
        }
        QueryWrapper<ExternalFeedItem> last = new QueryWrapper<>();
        last.select("feed_key", "MAX(created_at) AS last_at").groupBy("feed_key");
        for (Map<String, Object> row : itemMapper.selectMaps(last)) {
            Object key = row.get("feed_key");
            Object at = row.get("last_at");
            LocalDateTime parsed = toLocalDateTime(at);
            if (key != null && parsed != null) {
                lastSeen.put(String.valueOf(key), parsed);
            }
        }
    }

    private static LocalDateTime toLocalDateTime(Object value) {
        if (value instanceof LocalDateTime dt) {
            return dt;
        }
        if (value instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime();
        }
        if (value instanceof java.util.Date date) {
            return LocalDateTime.ofInstant(date.toInstant(), ZoneOffset.UTC);
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return LocalDateTime.parse(s.replace(' ', 'T'));
            } catch (Exception ignored) {
                return null;
            }
        }
        return null;
    }

    // ==================== 序列化与校验 ====================

    private List<Map<String, Object>> toItemList(List<ExternalFeedItem> rows, boolean admin) {
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (ExternalFeedItem it : rows) {
            out.add(itemOut(it, admin));
        }
        return out;
    }

    private Map<String, Object> itemOut(ExternalFeedItem it, boolean admin) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", it.getId());
        m.put("source_type", it.getSourceType());
        m.put("feed_key", it.getFeedKey());
        m.put("title", it.getTitle());
        m.put("summary", it.getSummary());
        m.put("link", it.getLink());
        m.put("author", it.getAuthor());
        m.put("source_name", it.getSourceName());
        m.put("is_highlight", it.getIsHighlight());
        if (admin) {
            m.put("review_status", it.getReviewStatus() == null ? "approved" : it.getReviewStatus());
            m.put("review_note", it.getReviewNote());
        }
        m.put("meta", jsonAny(it.getMeta()));
        m.put("published_at", it.getPublishedAt());
        if (admin) {
            m.put("created_at", it.getCreatedAt());
        }
        return m;
    }

    private Map<String, Object> sourceOut(FeedSource s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("name", s.getName());
        m.put("kind", s.getKind());
        m.put("source_type", s.getSourceType());
        m.put("url", s.getUrl());
        m.put("query", s.getQuery());
        m.put("base_url", s.getBaseUrl());
        m.put("filter_kw", jsonList(s.getFilterKw()));
        m.put("date_only", s.getDateOnly());
        m.put("per_page", s.getPerPage());
        m.put("is_builtin", s.getIsBuiltin());
        m.put("enabled", s.getEnabled());
        m.put("sort_order", s.getSortOrder());
        m.put("feed_key", s.getFeedKey());
        m.put("school_id", s.getSchoolId());
        String schoolName = null;
        if (s.getSchoolId() != null) {
            School school = schoolMapper.selectById(s.getSchoolId());
            schoolName = school == null ? null : school.getName();
        }
        m.put("school_name", schoolName);
        return m;
    }

    /** 学校维度校验：空 / 0 表示通用源；非空必须是已存在学校 */
    private Integer resolveSchoolId(Object raw) {
        if (raw == null) {
            return null;
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty() || "0".equals(text) || "null".equalsIgnoreCase(text)) {
            return null;
        }
        int schoolId;
        try {
            schoolId = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw BizException.unprocessable("school_id 不合法");
        }
        if (schoolId <= 0) {
            return null;
        }
        School school = schoolMapper.selectById(schoolId);
        if (school == null) {
            throw BizException.badRequest("所选学校不存在");
        }
        return schoolId;
    }

    private Map<String, Object> adminSourceOut(FeedSource s, int itemCount, LocalDateTime lastIngestedAt) {
        Map<String, Object> m = sourceOut(s);
        m.put("item_count", itemCount);
        m.put("last_ingested_at", lastIngestedAt);
        return m;
    }

    /** 端点层校验（对齐 Python `urlparse(url).hostname` 判空）。 */
    private void requireHostname(String url) {
        if (hostnameOf(url) == null) {
            throw BizException.badRequest("URL 无效，缺少域名");
        }
    }

    /** 资讯源地址安全校验（防 SSRF）：仅 http/https，禁止本机/内网与解析到内网的域名。 */
    private void validateSourceUrl(String url) {
        String scheme = schemeOf(url);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw BizException.badRequest("仅支持 http/https 协议的资讯源地址");
        }
        String host = hostnameOf(url);
        if (host == null || host.isEmpty()) {
            throw BizException.badRequest("URL 无效，缺少域名");
        }
        String normalized = host.replace("[", "").replace("]", "").toLowerCase(Locale.ROOT);
        if (PRIVATE_HOST_EXACT.contains(normalized)) {
            throw BizException.badRequest("不允许配置本机/内网地址作为资讯源");
        }
        for (String suffix : PRIVATE_HOST_SUFFIXES) {
            if (normalized.endsWith(suffix)) {
                throw BizException.badRequest("不允许配置本机/内网地址作为资讯源");
            }
        }
        if (isPrivateLiteral(normalized)) {
            throw BizException.badRequest("不允许配置本机/内网地址作为资讯源");
        }
        try {
            for (InetAddress addr : InetAddress.getAllByName(normalized)) {
                if (isPrivateAddress(addr)) {
                    throw BizException.badRequest("不允许配置解析到内网地址的资讯源");
                }
            }
        } catch (java.net.UnknownHostException e) {
            // 解析失败放行：真正的抓取失败由抓取流程容错
        }
    }

    /** 取 scheme（小写）；无 "://" 前缀时与 Python urlparse 一样视为空。 */
    private static String schemeOf(String url) {
        int idx = url.indexOf("://");
        if (idx <= 0) {
            return "";
        }
        String scheme = url.substring(0, idx).toLowerCase(Locale.ROOT);
        if (!scheme.matches("^[a-z][a-z0-9+.-]*$")) {
            return "";
        }
        return scheme;
    }

    /** 取 hostname（去掉 userinfo / 端口 / 路径；IPv6 保留方括号内内容），无则 null。 */
    private static String hostnameOf(String url) {
        int idx = url.indexOf("://");
        if (idx <= 0) {
            return null;
        }
        String rest = url.substring(idx + 3);
        int end = rest.length();
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        String authority = rest.substring(0, end);
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = authority.substring(at + 1);
        }
        String host;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close < 0) {
                return null;
            }
            host = authority.substring(0, close + 1);
        } else {
            int colon = authority.lastIndexOf(':');
            host = colon >= 0 ? authority.substring(0, colon) : authority;
        }
        host = host.trim();
        return host.isEmpty() ? null : host;
    }

    private static boolean isPrivateLiteral(String host) {
        if (!host.matches("^[0-9.]+$") && !host.contains(":")) {
            return false;
        }
        try {
            return isPrivateAddress(InetAddress.getByName(host));
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isPrivateAddress(InetAddress addr) {
        return addr.isSiteLocalAddress() || addr.isLoopbackAddress() || addr.isLinkLocalAddress()
                || addr.isAnyLocalAddress() || addr.isMulticastAddress();
    }

    private void validateSourceFields(String name, String kind, String sourceType, String url,
                                      Map<String, Object> body) {
        if (name == null || name.isEmpty() || name.length() > 100) {
            throw BizException.unprocessable("name 长度需在 1-100 之间");
        }
        if (kind == null || !ALLOWED_KINDS.contains(kind)) {
            throw BizException.unprocessable("kind 不合法");
        }
        if (sourceType == null || !ALLOWED_TYPES.contains(sourceType)) {
            throw BizException.unprocessable("source_type 不合法");
        }
        if (url == null || url.length() < 5 || url.length() > 700) {
            throw BizException.unprocessable("url 长度需在 5-700 之间");
        }
        String query = str(body.get("query"));
        if (query != null && query.length() > 500) {
            throw BizException.unprocessable("query 不能超过 500 字");
        }
        String baseUrl = str(body.get("base_url"));
        if (baseUrl != null && baseUrl.length() > 300) {
            throw BizException.unprocessable("base_url 不能超过 300 字");
        }
        if (body.get("per_page") instanceof Number n && (n.intValue() < 1 || n.intValue() > 50)) {
            throw BizException.unprocessable("per_page 需在 1-50 之间");
        }
    }

    private List<String> jsonList(String raw) {
        if (raw == null || raw.isBlank() || "null".equals(raw.trim())) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(raw, new TypeReference<List<String>>() {
            });
            return parsed == null ? List.of() : parsed;
        } catch (Exception e) {
            return List.of();
        }
    }

    private Object jsonAny(String raw) {
        if (raw == null || raw.isBlank() || "null".equals(raw.trim())) {
            return new LinkedHashMap<String, Object>();
        }
        try {
            Object parsed = objectMapper.readValue(raw, Object.class);
            return parsed == null ? new LinkedHashMap<String, Object>() : parsed;
        } catch (Exception e) {
            return new LinkedHashMap<String, Object>();
        }
    }

    private String writeJson(Object value) {
        if (value == null) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String cut(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
