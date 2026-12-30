package com.mian02.campus.module.career.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.career.entity.JobApplication;
import com.mian02.campus.module.career.entity.JobPlatform;
import com.mian02.campus.module.career.mapper.JobApplicationMapper;
import com.mian02.campus.module.career.mapper.JobPlatformMapper;
import com.mian02.campus.module.content.entity.ExternalFeedItem;
import com.mian02.campus.module.content.mapper.ExternalFeedItemMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 就业投递（阶段一）：就业平台目录、招考/兼职资讯读取、投递记录与统计。
 *
 * 设计口径：
 * - 平台由管理员维护，学生端只读启用的平台；投递采用「半自动」：系统生成简历文件 + 记录任务 +
 *   跳转平台投递入口，状态由学生回填，adapter 字段预留后续官方 API 适配；
 * - 招考公告（source_type=career）与兼职外包（source_type=gig）复用既有外部资讯表与抓取管线，
 *   这里只读已审核通过的条目；
 * - 时间字段与项目其余部分一致，使用 naive UTC（不带时区）。
 */
@Service
@RequiredArgsConstructor
public class CareerService {

    private static final Set<String> PLATFORM_CATEGORIES = Set.of("comprehensive", "soe", "campus", "gig");
    private static final Set<String> APPLICATION_STATUSES = Set.of(
            "todo", "applied", "viewed", "interview", "offer", "rejected", "archived");
    private static final Set<String> NOTICE_TYPES = Set.of("career", "gig");
    private static final Set<String> APPLICATION_SOURCES = Set.of("manual", "recommend", "notice", "gig");
    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_\\-]{1,39}$");
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final JobPlatformMapper platformMapper;
    private final JobApplicationMapper applicationMapper;
    private final ExternalFeedItemMapper itemMapper;
    private final ObjectMapper objectMapper;

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value).strip();
    }

    private static String strOrNull(Object value) {
        String s = str(value);
        return s.isEmpty() ? null : s;
    }

    private static int intOf(Object value, int fallback) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean boolOf(Object value, boolean fallback) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value == null) {
            return fallback;
        }
        String s = String.valueOf(value).trim().toLowerCase(Locale.ROOT);
        return s.equals("true") || s.equals("1") || s.equals("yes");
    }

    private static String trim(String value, int max, String label) {
        if (value == null) {
            return null;
        }
        String s = value.strip();
        if (s.length() > max) {
            throw BizException.unprocessable(label + " 不能超过 " + max + " 字");
        }
        return s;
    }

    private static void validateUrl(String url, String label, boolean allowTemplate) {
        if (url == null || url.isEmpty()) {
            throw BizException.unprocessable(label + " 不能为空");
        }
        String probe = allowTemplate ? url.replace("{keyword}", "test") : url;
        try {
            URI uri = URI.create(probe);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) {
                throw BizException.unprocessable(label + " 需为 http/https 链接");
            }
        } catch (IllegalArgumentException e) {
            throw BizException.unprocessable(label + " 格式不合法");
        }
    }

    private Object parseJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(raw, new TypeReference<Object>() {
            });
        } catch (Exception e) {
            return raw;
        }
    }

    private String domainsJson(Object raw) {
        if (raw == null) {
            return null;
        }
        Object value = raw;
        if (raw instanceof String s) {
            String t = s.strip();
            if (t.isEmpty()) {
                return null;
            }
            try {
                value = objectMapper.readValue(t, new TypeReference<Object>() {
                });
            } catch (Exception e) {
                // 兼容逗号 / 空白分隔的文本输入
                List<String> parts = new ArrayList<>();
                for (String p : t.split("[,，\\s]+")) {
                    if (!p.isBlank()) {
                        parts.add(p.strip().toLowerCase(Locale.ROOT));
                    }
                }
                value = parts;
            }
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== 就业平台（学生端只读） ====================

    public List<Map<String, Object>> listPlatforms(String category, boolean includeDisabled) {
        LambdaQueryWrapper<JobPlatform> qw = new LambdaQueryWrapper<>();
        if (!includeDisabled) {
            qw.eq(JobPlatform::getEnabled, true);
        }
        if (category != null && !category.isBlank() && !"all".equals(category)) {
            if (!PLATFORM_CATEGORIES.contains(category)) {
                throw BizException.unprocessable("不支持的平台分类");
            }
            qw.eq(JobPlatform::getCategory, category);
        }
        qw.orderByAsc(JobPlatform::getSortOrder).orderByAsc(JobPlatform::getId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (JobPlatform p : platformMapper.selectList(qw)) {
            out.add(platformOut(p));
        }
        return out;
    }

    private Map<String, Object> platformOut(JobPlatform p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("code", p.getCode());
        m.put("name", p.getName());
        m.put("category", p.getCategory());
        m.put("entry_url", p.getEntryUrl());
        m.put("search_url_template", p.getSearchUrlTemplate());
        m.put("domains", parseJson(p.getDomains()));
        m.put("enabled", Boolean.TRUE.equals(p.getEnabled()));
        m.put("sort_order", p.getSortOrder() == null ? 0 : p.getSortOrder());
        m.put("adapter", p.getAdapter());
        m.put("is_builtin", Boolean.TRUE.equals(p.getIsBuiltin()));
        m.put("remark", p.getRemark());
        m.put("created_at", p.getCreatedAt());
        m.put("updated_at", p.getUpdatedAt());
        return m;
    }

    // ==================== 招考公告 / 兼职信息（已审核） ====================

    public List<Map<String, Object>> listNotices(String noticeType, String q, int limit) {
        int size = Math.max(1, Math.min(limit <= 0 ? 30 : limit, 50));
        String type = noticeType == null ? "all" : noticeType.strip();
        QueryWrapper<ExternalFeedItem> qw = new QueryWrapper<>();
        qw.eq("review_status", "approved");
        if (NOTICE_TYPES.contains(type)) {
            qw.eq("source_type", type);
        } else if (!"all".equals(type)) {
            throw BizException.unprocessable("不支持的条目类型");
        } else {
            qw.in("source_type", "career", "gig");
        }
        String kw = q == null ? "" : q.strip();
        if (kw.length() > 60) {
            throw BizException.unprocessable("q 不能超过 60 字");
        }
        if (!kw.isEmpty()) {
            qw.and(w -> w.like("title", kw).or().like("summary", kw));
        }
        qw.orderByDesc("is_highlight").orderByDesc("published_at").orderByDesc("id").last("LIMIT " + size);
        List<Map<String, Object>> out = new ArrayList<>();
        for (ExternalFeedItem it : itemMapper.selectList(qw)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", it.getId());
            m.put("source_type", it.getSourceType());
            m.put("title", it.getTitle());
            m.put("summary", it.getSummary());
            m.put("link", it.getLink());
            m.put("source_name", it.getSourceName());
            m.put("is_highlight", Boolean.TRUE.equals(it.getIsHighlight()));
            m.put("meta", parseJson(it.getMeta()));
            m.put("published_at", it.getPublishedAt());
            out.add(m);
        }
        return out;
    }

    // ==================== 投递记录（学生端） ====================

    public List<Map<String, Object>> listApplications(int userId) {
        List<JobApplication> rows = applicationMapper.selectList(new LambdaQueryWrapper<JobApplication>()
                .eq(JobApplication::getUserId, userId)
                .orderByDesc(JobApplication::getCreatedAt)
                .orderByDesc(JobApplication::getId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (JobApplication a : rows) {
            out.add(applicationOut(a));
        }
        return out;
    }

    private Map<String, Object> applicationOut(JobApplication a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("platform_id", a.getPlatformId());
        m.put("platform_name", a.getPlatformName());
        m.put("job_key", a.getJobKey());
        m.put("job_title", a.getJobTitle());
        m.put("company", a.getCompany());
        m.put("city", a.getCity());
        m.put("status", a.getStatus());
        m.put("source", a.getSource());
        m.put("notice_id", a.getNoticeId());
        m.put("resume_filename", a.getResumeFilename());
        m.put("note", a.getNote());
        m.put("applied_at", a.getAppliedAt() == null ? null : a.getAppliedAt().format(ISO));
        m.put("created_at", a.getCreatedAt() == null ? null : a.getCreatedAt().format(ISO));
        m.put("updated_at", a.getUpdatedAt() == null ? null : a.getUpdatedAt().format(ISO));
        return m;
    }

    @Transactional
    public Map<String, Object> createApplication(int userId, Map<String, Object> body) {
        JobApplication app = new JobApplication();
        app.setUserId(userId);

        String jobTitle = trim(str(body.get("job_title")), 120, "岗位名称");
        if (jobTitle == null || jobTitle.isEmpty()) {
            throw BizException.unprocessable("岗位名称不能为空");
        }
        app.setJobTitle(jobTitle);

        Integer platformId = null;
        if (body.get("platform_id") != null && !str(body.get("platform_id")).isEmpty()) {
            platformId = intOf(body.get("platform_id"), -1);
            if (platformId <= 0) {
                throw BizException.unprocessable("platform_id 不合法");
            }
        }
        if (platformId != null) {
            JobPlatform platform = platformMapper.selectById(platformId);
            if (platform == null) {
                throw BizException.notFound("就业平台不存在");
            }
            if (!Boolean.TRUE.equals(platform.getEnabled())) {
                throw BizException.unprocessable("该就业平台已停用");
            }
            app.setPlatformId(platform.getId());
            app.setPlatformName(platform.getName());
        } else {
            String platformName = trim(str(body.get("platform_name")), 80, "平台名称");
            if (platformName == null || platformName.isEmpty()) {
                throw BizException.unprocessable("请选择投递平台");
            }
            app.setPlatformName(platformName);
        }

        String status = strOrNull(body.get("status"));
        if (status == null) {
            status = "todo";
        }
        if (!APPLICATION_STATUSES.contains(status)) {
            throw BizException.unprocessable("投递状态不合法");
        }
        app.setStatus(status);

        String source = strOrNull(body.get("source"));
        if (source == null || !APPLICATION_SOURCES.contains(source)) {
            source = "manual";
        }
        app.setSource(source);

        app.setJobKey(trim(strOrNull(body.get("job_key")), 60, "岗位标识"));
        app.setCompany(trim(strOrNull(body.get("company")), 120, "企业名称"));
        app.setCity(trim(strOrNull(body.get("city")), 60, "城市"));
        app.setResumeFilename(trim(strOrNull(body.get("resume_filename")), 255, "简历文件名"));
        app.setNote(trim(strOrNull(body.get("note")), 500, "备注"));
        if (body.get("notice_id") != null && !str(body.get("notice_id")).isEmpty()) {
            app.setNoticeId(intOf(body.get("notice_id"), 0));
        }

        LocalDateTime now = utcNow();
        if (!"todo".equals(status)) {
            app.setAppliedAt(parseLocalDateTime(body.get("applied_at"), now));
        } else {
            app.setAppliedAt(parseLocalDateTime(body.get("applied_at"), null));
        }
        app.setCreatedAt(now);
        app.setUpdatedAt(now);
        applicationMapper.insert(app);
        return applicationOut(applicationMapper.selectById(app.getId()));
    }

    private static LocalDateTime parseLocalDateTime(Object raw, LocalDateTime fallback) {
        if (raw == null) {
            return fallback;
        }
        String s = String.valueOf(raw).strip();
        if (s.isEmpty()) {
            return fallback;
        }
        try {
            return LocalDateTime.parse(s, ISO);
        } catch (DateTimeParseException ignored) {
            // 兼容 "yyyy-MM-dd HH:mm:ss" / "yyyy-MM-dd"
            try {
                String normalized = s.replace(' ', 'T');
                if (normalized.length() == 10) {
                    normalized = normalized + "T00:00:00";
                }
                return LocalDateTime.parse(normalized);
            } catch (DateTimeParseException e) {
                throw BizException.unprocessable("投递时间格式不合法");
            }
        }
    }

    private JobApplication requireOwned(int userId, int id) {
        JobApplication app = applicationMapper.selectById(id);
        if (app == null) {
            throw BizException.notFound("投递记录不存在");
        }
        if (app.getUserId() == null || app.getUserId() != userId) {
            throw BizException.forbidden("无权操作该投递记录");
        }
        return app;
    }

    @Transactional
    public Map<String, Object> updateApplication(int userId, int id, Map<String, Object> body) {
        JobApplication app = requireOwned(userId, id);
        LocalDateTime now = utcNow();
        if (body.containsKey("status")) {
            String status = str(body.get("status"));
            if (!APPLICATION_STATUSES.contains(status)) {
                throw BizException.unprocessable("投递状态不合法");
            }
            app.setStatus(status);
            if (!"todo".equals(status) && app.getAppliedAt() == null) {
                app.setAppliedAt(parseLocalDateTime(body.get("applied_at"), now));
            }
        }
        if (body.containsKey("note")) {
            app.setNote(trim(strOrNull(body.get("note")), 500, "备注"));
        }
        if (body.containsKey("company")) {
            app.setCompany(trim(strOrNull(body.get("company")), 120, "企业名称"));
        }
        if (body.containsKey("city")) {
            app.setCity(trim(strOrNull(body.get("city")), 60, "城市"));
        }
        if (body.containsKey("job_title")) {
            String jobTitle = trim(str(body.get("job_title")), 120, "岗位名称");
            if (jobTitle == null || jobTitle.isEmpty()) {
                throw BizException.unprocessable("岗位名称不能为空");
            }
            app.setJobTitle(jobTitle);
        }
        if (body.containsKey("resume_filename")) {
            app.setResumeFilename(trim(strOrNull(body.get("resume_filename")), 255, "简历文件名"));
        }
        if (body.containsKey("applied_at")) {
            app.setAppliedAt(parseLocalDateTime(body.get("applied_at"), app.getAppliedAt()));
        }
        app.setUpdatedAt(now);
        applicationMapper.updateById(app);
        return applicationOut(applicationMapper.selectById(app.getId()));
    }

    @Transactional
    public Map<String, Object> deleteApplication(int userId, int id) {
        requireOwned(userId, id);
        applicationMapper.deleteById(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    public Map<String, Object> applicationStats(int userId) {
        List<JobApplication> rows = applicationMapper.selectList(new LambdaQueryWrapper<JobApplication>()
                .eq(JobApplication::getUserId, userId));
        return statsOf(rows);
    }

    private Map<String, Object> statsOf(List<JobApplication> rows) {
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        for (String s : List.of("todo", "applied", "viewed", "interview", "offer", "rejected", "archived")) {
            byStatus.put(s, 0);
        }
        Map<String, Integer> byPlatform = new LinkedHashMap<>();
        for (JobApplication a : rows) {
            String st = a.getStatus() == null ? "todo" : a.getStatus();
            byStatus.merge(st, 1, Integer::sum);
            byPlatform.merge(a.getPlatformName() == null ? "未知平台" : a.getPlatformName(), 1, Integer::sum);
        }
        int total = rows.size();
        int submitted = byStatus.get("applied") + byStatus.get("viewed") + byStatus.get("interview")
                + byStatus.get("offer") + byStatus.get("rejected");
        int replied = byStatus.get("viewed") + byStatus.get("interview") + byStatus.get("offer")
                + byStatus.get("rejected");
        int interviewed = byStatus.get("interview") + byStatus.get("offer");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("submitted", submitted);
        out.put("by_status", byStatus);
        out.put("reply_rate", rate(replied, submitted));
        out.put("interview_rate", rate(interviewed, submitted));
        out.put("offer_rate", rate(byStatus.get("offer"), submitted));
        List<Map<String, Object>> platforms = new ArrayList<>();
        byPlatform.entrySet().stream()
                .sorted((x, y) -> Integer.compare(y.getValue(), x.getValue()))
                .forEach(e -> {
                    Map<String, Object> p = new LinkedHashMap<>();
                    p.put("platform_name", e.getKey());
                    p.put("count", e.getValue());
                    platforms.add(p);
                });
        out.put("by_platform", platforms);
        return out;
    }

    private static double rate(int numerator, int denominator) {
        if (denominator <= 0) {
            return 0.0;
        }
        return new BigDecimal(numerator * 100.0 / denominator).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    // ==================== 管理端：平台管控 ====================

    @Transactional
    public Map<String, Object> createPlatform(Map<String, Object> body) {
        String code = str(body.get("code")).toLowerCase(Locale.ROOT);
        if (!CODE_PATTERN.matcher(code).matches()) {
            throw BizException.unprocessable("平台标识需为 2-40 位小写字母、数字、下划线或中划线");
        }
        Long dup = platformMapper.selectCount(new LambdaQueryWrapper<JobPlatform>().eq(JobPlatform::getCode, code));
        if (dup != null && dup > 0) {
            throw BizException.conflict("平台标识已存在");
        }
        JobPlatform p = new JobPlatform();
        p.setCode(code);
        p.setIsBuiltin(false);
        applyPlatformFields(p, body, true);
        LocalDateTime now = utcNow();
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        platformMapper.insert(p);
        return platformOut(platformMapper.selectById(p.getId()));
    }

    @Transactional
    public Map<String, Object> updatePlatform(int id, Map<String, Object> body) {
        JobPlatform p = platformMapper.selectById(id);
        if (p == null) {
            throw BizException.notFound("就业平台不存在");
        }
        applyPlatformFields(p, body, false);
        p.setUpdatedAt(utcNow());
        platformMapper.updateById(p);
        return platformOut(platformMapper.selectById(p.getId()));
    }

    private void applyPlatformFields(JobPlatform p, Map<String, Object> body, boolean creating) {
        if (creating || body.containsKey("name")) {
            String name = trim(str(body.get("name")), 80, "平台名称");
            if (name == null || name.isEmpty()) {
                throw BizException.unprocessable("平台名称不能为空");
            }
            p.setName(name);
        }
        if (creating || body.containsKey("category")) {
            String category = strOrNull(body.get("category"));
            if (category == null) {
                category = "comprehensive";
            }
            if (!PLATFORM_CATEGORIES.contains(category)) {
                throw BizException.unprocessable("平台分类不合法");
            }
            p.setCategory(category);
        }
        if (creating || body.containsKey("entry_url")) {
            String entryUrl = trim(strOrNull(body.get("entry_url")), 500, "平台入口");
            validateUrl(entryUrl, "平台入口", false);
            p.setEntryUrl(entryUrl);
        }
        if (body.containsKey("search_url_template")) {
            String tpl = trim(strOrNull(body.get("search_url_template")), 500, "搜索链接模板");
            if (tpl != null) {
                validateUrl(tpl, "搜索链接模板", true);
            }
            p.setSearchUrlTemplate(tpl);
        }
        if (body.containsKey("domains")) {
            p.setDomains(domainsJson(body.get("domains")));
        }
        if (creating || body.containsKey("enabled")) {
            p.setEnabled(boolOf(body.get("enabled"), true));
        }
        if (creating || body.containsKey("sort_order")) {
            p.setSortOrder(intOf(body.get("sort_order"), 10));
        }
        if (creating || body.containsKey("adapter")) {
            String adapter = strOrNull(body.get("adapter"));
            p.setAdapter(adapter == null ? "semi_auto" : adapter);
        }
        if (body.containsKey("remark")) {
            p.setRemark(trim(strOrNull(body.get("remark")), 200, "备注"));
        }
    }

    @Transactional
    public Map<String, Object> deletePlatform(int id) {
        JobPlatform p = platformMapper.selectById(id);
        if (p == null) {
            throw BizException.notFound("就业平台不存在");
        }
        if (Boolean.TRUE.equals(p.getIsBuiltin())) {
            throw BizException.badRequest("内置平台不可删除，可停用");
        }
        platformMapper.deleteById(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    public Map<String, Object> adminStats() {
        List<JobPlatform> platforms = platformMapper.selectList(null);
        long enabledPlatforms = platforms.stream().filter(p -> Boolean.TRUE.equals(p.getEnabled())).count();
        List<JobApplication> apps = applicationMapper.selectList(null);
        Map<String, Object> stats = statsOf(apps);

        LocalDateTime dayStart = utcNow().minusDays(1);
        long todayCount = apps.stream().filter(a -> a.getCreatedAt() != null && !a.getCreatedAt().isBefore(dayStart)).count();

        QueryWrapper<ExternalFeedItem> noticeQw = new QueryWrapper<>();
        noticeQw.in("source_type", "career", "gig");
        long noticeTotal = itemMapper.selectCount(noticeQw);
        QueryWrapper<ExternalFeedItem> pendingQw = new QueryWrapper<>();
        pendingQw.in("source_type", "career", "gig").eq("review_status", "pending");
        long noticePending = itemMapper.selectCount(pendingQw);

        Map<String, Object> out = new LinkedHashMap<>(stats);
        out.put("platform_total", platforms.size());
        out.put("platform_enabled", (int) enabledPlatforms);
        out.put("recent_24h", todayCount);
        out.put("notice_total", (int) noticeTotal);
        out.put("notice_pending", (int) noticePending);
        return out;
    }
}
