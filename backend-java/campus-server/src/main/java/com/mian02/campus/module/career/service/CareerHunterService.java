package com.mian02.campus.module.career.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.career.entity.CareerDeliveryItem;
import com.mian02.campus.module.career.entity.CareerDeliveryLog;
import com.mian02.campus.module.career.entity.CareerDeliveryTask;
import com.mian02.campus.module.career.entity.CareerJobPool;
import com.mian02.campus.module.career.entity.JobApplication;
import com.mian02.campus.module.career.entity.JobPlatform;
import com.mian02.campus.module.career.mapper.CareerDeliveryItemMapper;
import com.mian02.campus.module.career.mapper.CareerDeliveryLogMapper;
import com.mian02.campus.module.career.mapper.CareerDeliveryTaskMapper;
import com.mian02.campus.module.career.mapper.CareerJobPoolMapper;
import com.mian02.campus.module.career.mapper.JobApplicationMapper;
import com.mian02.campus.module.career.mapper.JobPlatformMapper;
import com.mian02.campus.module.content.entity.ExternalFeedItem;
import com.mian02.campus.module.content.mapper.ExternalFeedItemMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * BossHunter 式智能投递（参考 github.com/shengjidaguai-china/BossHunter 的流程与安全边界）：
 *
 * <pre>
 * 岗位采集 → 关键词预筛 + 深度评分（两阶段）→ 人工确认层 → 个性化招呼语
 * → 安全节奏投递（随机间隔 / 分轮休息 / 每日上限 / 时间窗口 / 发送前浏览 / 随机休息 / 渐进退避 / 风控熔断）
 * </pre>
 *
 * 安全是硬约束：所有低于安全下限的节奏参数在服务端一律拒绝；投递任务必须显式 confirmed=true
 * 才会创建；同一用户同一时刻只允许一个进行中的任务；同一岗位去重不重复投递；不保存任何招聘平台账号密码。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CareerHunterService {

    private static final ZoneId CST = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter LOG_TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final Pattern HHMM = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");
    private static final Pattern URL_PATTERN = Pattern.compile("^https?://[^\\s]+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SALARY_PATTERN = Pattern.compile(
            "(?:\\d+(?:\\.\\d+)?\\s*[kK千万]?\\s*[-–~至]\\s*\\d+(?:\\.\\d+)?\\s*[kK千万]?(?:元)?\\s*(?:/\\s*[天日周月年]|每月|每天)?"
                    + "|\\d+(?:\\.\\d+)?\\s*元\\s*/\\s*(?:天|时|小时))");

    private static final Set<String> POOL_STATUSES = Set.of("pending", "queued", "delivered", "skipped");
    private static final Set<String> TASK_STATUSES = Set.of("running", "paused", "completed", "stopped");
    private static final List<String> CITY_NAMES = List.of(
            "北京", "上海", "广州", "深圳", "杭州", "成都", "南京", "武汉", "西安", "苏州", "重庆", "天津",
            "长沙", "郑州", "合肥", "福州", "厦门", "济南", "青岛", "大连", "沈阳", "哈尔滨", "昆明", "贵阳",
            "南昌", "石家庄", "太原", "南宁", "海口", "兰州", "银川", "西宁", "呼和浩特", "乌鲁木齐", "绵阳", "远程");

    /** 安全硬下限（对应 BossHunter 的界面拦截更小值） */
    public static final int MIN_INTERVAL_SEC = 3;
    public static final int MAX_INTERVAL_SEC = 300;
    public static final int MIN_ROUND_GAP_SEC = 30;
    public static final int MIN_ROUND_SIZE = 1;
    public static final int MAX_ROUND_SIZE = 10;
    public static final int MAX_DAILY_LIMIT = 100;
    public static final int MAX_TARGET_COUNT = 50;
    public static final int MAX_RANDOM_REST_PCT = 20;
    public static final int SYSTEM_DAILY_CAP = 100;

    public record Pace(String preset, String label, int intervalMin, int intervalMax, int roundSize,
                       int roundGap, int dailyLimit) {
        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("preset", preset);
            m.put("label", label);
            m.put("interval_min_sec", intervalMin);
            m.put("interval_max_sec", intervalMax);
            m.put("round_size", roundSize);
            m.put("round_gap_sec", roundGap);
            m.put("daily_limit", dailyLimit);
            return m;
        }
    }

    private record Score(int prefilter, int score, String reason) {
    }

    private static final Map<String, Pace> PRESETS = new LinkedHashMap<>();

    static {
        PRESETS.put("conservative", new Pace("conservative", "保守", 45, 90, 3, 180, 20));
        PRESETS.put("balanced", new Pace("balanced", "均衡", 20, 45, 4, 90, 40));
        PRESETS.put("fast", new Pace("fast", "较快", 8, 18, 5, 45, 60));
    }

    private final CareerJobPoolMapper poolMapper;
    private final CareerDeliveryTaskMapper taskMapper;
    private final CareerDeliveryItemMapper itemMapper;
    private final CareerDeliveryLogMapper logMapper;
    private final JobApplicationMapper applicationMapper;
    private final JobPlatformMapper platformMapper;
    private final ExternalFeedItemMapper feedItemMapper;
    private final UserMapper userMapper;
    private final ObjectMapper objectMapper;

    // ==================== 基础工具 ====================

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC).withNano(0);
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).strip();
    }

    private static String strOrNull(Object v) {
        String s = str(v);
        return s.isEmpty() ? null : s;
    }

    private static String trim(String v, int max, String label) {
        if (v == null) {
            return null;
        }
        String s = v.strip();
        if (s.length() > max) {
            throw BizException.unprocessable(label + "不能超过 " + max + " 字");
        }
        return s;
    }

    private static int intOf(Object v, int fallback) {
        if (v == null) {
            return fallback;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) {
            return fallback;
        }
        try {
            return (int) Math.round(Double.parseDouble(s));
        } catch (NumberFormatException e) {
            throw BizException.unprocessable("数值参数格式不合法：" + s);
        }
    }

    private static Integer intOrNull(Object v) {
        if (v == null || str(v).isEmpty()) {
            return null;
        }
        return intOf(v, -1);
    }

    private static boolean boolOf(Object v, boolean fallback) {
        if (v == null) {
            return fallback;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        String s = String.valueOf(v).trim().toLowerCase(Locale.ROOT);
        if (s.equals("true") || s.equals("1") || s.equals("yes")) {
            return true;
        }
        if (s.equals("false") || s.equals("0") || s.equals("no")) {
            return false;
        }
        return fallback;
    }

    private static int nvl(Integer v) {
        return v == null ? 0 : v;
    }

    private static String trunc(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String sha20(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 20);
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    private static List<String> tokens(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String t : raw.toLowerCase(Locale.ROOT).split("[\\s,，、;/|]+")) {
            String x = t.strip();
            if (!x.isEmpty() && x.length() <= 30 && !out.contains(x)) {
                out.add(x);
            }
            if (out.size() >= 6) {
                break;
            }
        }
        return out;
    }

    private static void validateHttpUrl(String url, String label) {
        if (url == null || url.isEmpty()) {
            return;
        }
        if (url.length() > 600 || !URL_PATTERN.matcher(url).matches()) {
            throw BizException.unprocessable(label + "需为 http/https 链接且不超过 600 字");
        }
        try {
            URI u = URI.create(url);
            if (u.getHost() == null) {
                throw BizException.unprocessable(label + "格式不合法");
            }
        } catch (IllegalArgumentException e) {
            throw BizException.unprocessable(label + "格式不合法");
        }
    }

    private User requireUser(int userId) {
        User u = userMapper.selectById(userId);
        if (u == null) {
            throw BizException.notFound("用户不存在");
        }
        return u;
    }

    private List<String> userSkills(User user) {
        List<String> out = new ArrayList<>();
        if (user == null || user.getSkillsJson() == null || user.getSkillsJson().isBlank()) {
            return out;
        }
        try {
            JsonNode root = objectMapper.readTree(user.getSkillsJson());
            JsonNode skills = root.isArray() ? root : root.get("skills");
            if (skills != null && skills.isArray()) {
                for (JsonNode n : skills) {
                    String name = n.isTextual() ? n.asText() : (n.has("name") ? n.get("name").asText() : "");
                    if (name != null && !name.isBlank() && !out.contains(name.strip())) {
                        out.add(name.strip());
                    }
                    if (out.size() >= 12) {
                        break;
                    }
                }
            }
        } catch (Exception ignored) {
            // 技能字段是自由 JSON，解析失败时按无技能处理
        }
        return out;
    }

    // ==================== 速度与安全参数 ====================

    private Pace resolvePace(Map<String, Object> body) {
        String preset = strOrNull(body.get("speed_preset"));
        String normalized = preset == null ? "balanced" : preset.toLowerCase(Locale.ROOT);
        boolean hasCustom = body.containsKey("interval_min_sec") || body.containsKey("interval_max_sec")
                || body.containsKey("round_size") || body.containsKey("round_gap_sec") || body.containsKey("daily_limit");
        Pace base = PRESETS.get(normalized);
        if (base == null && !"custom".equals(normalized)) {
            throw BizException.unprocessable("不支持的投递速度方案：" + preset);
        }
        if (base != null && !hasCustom) {
            return base;
        }
        Pace def = base != null ? base : PRESETS.get("balanced");
        int min = intOf(body.get("interval_min_sec"), def.intervalMin());
        int max = intOf(body.get("interval_max_sec"), def.intervalMax());
        int roundSize = intOf(body.get("round_size"), def.roundSize());
        int roundGap = intOf(body.get("round_gap_sec"), def.roundGap());
        int dailyLimit = intOf(body.get("daily_limit"), def.dailyLimit());
        validatePace(min, max, roundSize, roundGap, dailyLimit);
        return new Pace("custom", "自定义", min, max, roundSize, roundGap, dailyLimit);
    }

    private static void validatePace(int min, int max, int roundSize, int roundGap, int dailyLimit) {
        if (min < MIN_INTERVAL_SEC) {
            throw BizException.unprocessable("投递间隔不得低于安全下限 " + MIN_INTERVAL_SEC + " 秒");
        }
        if (max < min) {
            throw BizException.unprocessable("最长间隔不能小于最短间隔");
        }
        if (max > MAX_INTERVAL_SEC) {
            throw BizException.unprocessable("投递间隔不能超过 " + MAX_INTERVAL_SEC + " 秒");
        }
        if (roundSize < MIN_ROUND_SIZE || roundSize > MAX_ROUND_SIZE) {
            throw BizException.unprocessable("每轮条数需在 " + MIN_ROUND_SIZE + "–" + MAX_ROUND_SIZE + " 之间");
        }
        if (roundGap < MIN_ROUND_GAP_SEC) {
            throw BizException.unprocessable("轮与轮之间休息不得低于 " + MIN_ROUND_GAP_SEC + " 秒");
        }
        if (roundGap > 1800) {
            throw BizException.unprocessable("轮与轮之间休息不能超过 1800 秒");
        }
        if (dailyLimit < 1 || dailyLimit > MAX_DAILY_LIMIT) {
            throw BizException.unprocessable("每日上限需在 1–" + MAX_DAILY_LIMIT + " 之间");
        }
    }

    private static String validateTime(String raw, String label, String fallback) {
        String v = raw == null || raw.isBlank() ? fallback : raw.strip();
        if (!HHMM.matcher(v).matches()) {
            throw BizException.unprocessable(label + "需为 HH:mm 格式");
        }
        return v;
    }

    private static void validateWindow(String start, String end) {
        if (start.compareTo(end) >= 0) {
            throw BizException.unprocessable("投递时间窗口的起始时间需早于结束时间");
        }
    }

    private static int resolveTarget(Map<String, Object> body, Pace pace) {
        int target = intOf(body.get("target_count"), Math.min(10, pace.dailyLimit()));
        if (target < 1 || target > MAX_TARGET_COUNT) {
            throw BizException.unprocessable("目标投递数量需在 1–" + MAX_TARGET_COUNT + " 之间");
        }
        if (target > pace.dailyLimit()) {
            throw BizException.unprocessable("目标数量不能超过每日上限（当前每日上限 " + pace.dailyLimit() + " 条）");
        }
        return target;
    }

    private static int estimateSeconds(int count, Pace pace, boolean browse, int randomRestPct) {
        if (count <= 1) {
            return 0;
        }
        int avg = (pace.intervalMin() + pace.intervalMax()) / 2;
        int per = avg + (browse ? 2 : 0);
        int total = (count - 1) * per;
        int rounds = (count - 1) / Math.max(1, pace.roundSize());
        total += rounds * pace.roundGap();
        if (randomRestPct > 0) {
            total += (int) Math.round(total * randomRestPct / 100.0);
        }
        return total;
    }

    // ==================== 配置总览 ====================

    public Map<String, Object> config(int userId) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> presets = new ArrayList<>();
        for (Pace p : PRESETS.values()) {
            Map<String, Object> m = p.toMap();
            m.put("desc", switch (p.preset()) {
                case "conservative" -> "最稳妥：适合刚注册或重视账号安全的同学";
                case "fast" -> "仍受安全下限约束：每条最快 8 秒、轮间 45 秒";
                default -> "推荐：接近真人节奏，兼顾效率与安全";
            });
            presets.add(m);
        }
        out.put("presets", presets);

        Map<String, Object> bounds = new LinkedHashMap<>();
        bounds.put("min_interval_sec", MIN_INTERVAL_SEC);
        bounds.put("max_interval_sec", MAX_INTERVAL_SEC);
        bounds.put("min_round_gap_sec", MIN_ROUND_GAP_SEC);
        bounds.put("min_round_size", MIN_ROUND_SIZE);
        bounds.put("max_round_size", MAX_ROUND_SIZE);
        bounds.put("max_daily_limit", MAX_DAILY_LIMIT);
        bounds.put("max_target_count", MAX_TARGET_COUNT);
        bounds.put("max_random_rest_pct", MAX_RANDOM_REST_PCT);
        bounds.put("default_time_start", "08:00");
        bounds.put("default_time_end", "22:00");
        out.put("bounds", bounds);

        List<String> rules = List.of(
                "投递前必须人工确认：逐条核对岗位清单、招呼语与预计耗时",
                "硬性安全下限：每条间隔 ≥ " + MIN_INTERVAL_SEC + " 秒、轮间休息 ≥ " + MIN_ROUND_GAP_SEC + " 秒、每日上限 ≤ " + MAX_DAILY_LIMIT + " 条",
                "发送前随机浏览岗位页；小概率触发随机休息，降低机械感",
                "默认仅在 08:00–22:00 时间窗口内投递，窗口外自动顺延",
                "连续失败自动进入渐进退避，≥ 3 次自动暂停任务",
                "遇到验证码 / 限流 / 登录墙可一键风控熔断暂停，不尝试绕过",
                "不保存招聘平台账号密码；岗位池与任务按用户隔离；同一岗位只投一次");
        out.put("safety_rules", rules);
        out.put("quota", quotaOut(userId));
        return out;
    }

    private Map<String, Object> quotaOut(int userId) {
        int today = todayDelivered(userId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("daily_cap", SYSTEM_DAILY_CAP);
        m.put("delivered_today", today);
        m.put("remaining", Math.max(0, SYSTEM_DAILY_CAP - today));
        return m;
    }

    private int todayDelivered(int userId) {
        LocalDateTime startUtc = LocalDate.now(CST).atStartOfDay(CST)
                .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        Long n = itemMapper.selectCount(new LambdaQueryWrapper<CareerDeliveryItem>()
                .eq(CareerDeliveryItem::getUserId, userId)
                .eq(CareerDeliveryItem::getStatus, "delivered")
                .ge(CareerDeliveryItem::getExecutedAt, startUtc));
        return n == null ? 0 : n.intValue();
    }

    // ==================== 岗位池：采集 / 手动添加 / 列表 / 删除 ====================

    public Map<String, Object> listPool(int userId, String status) {
        LambdaQueryWrapper<CareerJobPool> qw = new LambdaQueryWrapper<CareerJobPool>()
                .eq(CareerJobPool::getUserId, userId);
        if (status != null && !status.isBlank() && !"all".equals(status)) {
            if (!POOL_STATUSES.contains(status)) {
                throw BizException.unprocessable("不支持的岗位池状态");
            }
            qw.eq(CareerJobPool::getStatus, status);
        }
        qw.orderByDesc(CareerJobPool::getMatchScore).orderByDesc(CareerJobPool::getId);
        List<Map<String, Object>> items = new ArrayList<>();
        for (CareerJobPool p : poolMapper.selectList(qw)) {
            items.add(poolOut(p));
        }
        Map<String, Integer> summary = new LinkedHashMap<>();
        for (String s : List.of("pending", "queued", "delivered", "skipped")) {
            summary.put(s, 0);
        }
        for (Map<String, Object> item : items) {
            String st = String.valueOf(item.get("status"));
            summary.merge(st, 1, Integer::sum);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("summary", summary);
        out.put("total", items.size());
        return out;
    }

    private Map<String, Object> poolOut(CareerJobPool p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("platform_id", p.getPlatformId());
        m.put("platform_name", p.getPlatformName());
        m.put("job_key", p.getJobKey());
        m.put("job_title", p.getJobTitle());
        m.put("company", p.getCompany());
        m.put("city", p.getCity());
        m.put("salary", p.getSalary());
        m.put("job_url", p.getJobUrl());
        m.put("jd_text", p.getJdText());
        m.put("source", p.getSource());
        m.put("source_name", p.getSourceName());
        m.put("prefilter_score", nvl(p.getPrefilterScore()));
        m.put("match_score", nvl(p.getMatchScore()));
        m.put("score_reason", p.getScoreReason());
        m.put("greeting", p.getGreeting());
        m.put("status", p.getStatus());
        m.put("task_id", p.getTaskId());
        m.put("delivered_at", p.getDeliveredAt() == null ? null : p.getDeliveredAt().format(ISO));
        m.put("created_at", p.getCreatedAt() == null ? null : p.getCreatedAt().format(ISO));
        return m;
    }

    public Map<String, Object> collectPool(int userId, Map<String, Object> body) {
        return collectInternal(userId, body);
    }

    private Map<String, Object> collectInternal(int userId, Map<String, Object> body) {
        User user = requireUser(userId);
        List<String> skills = userSkills(user);
        String keyword = trim(strOrNull(body.get("keyword")), 60, "关键词");
        String city = trim(strOrNull(body.get("city")), 30, "城市");
        Integer platformId = intOrNull(body.get("platform_id"));
        String resumeFilename = trim(strOrNull(body.get("resume_filename")), 255, "简历文件名");
        int limit = Math.max(1, Math.min(intOf(body.get("limit"), 20), 50));

        List<JobPlatform> platforms = platformMapper.selectList(new LambdaQueryWrapper<JobPlatform>()
                .eq(JobPlatform::getEnabled, true).orderByAsc(JobPlatform::getSortOrder));
        JobPlatform chosen = null;
        if (platformId != null) {
            chosen = platforms.stream().filter(p -> p.getId().equals(platformId)).findFirst().orElse(null);
            if (chosen == null) {
                throw BizException.notFound("目标就业平台不存在或已停用");
            }
        }

        List<String> kt = tokens(keyword);
        LambdaQueryWrapper<ExternalFeedItem> qw = new LambdaQueryWrapper<>();
        qw.eq(ExternalFeedItem::getReviewStatus, "approved");
        qw.in(ExternalFeedItem::getSourceType, List.of("career", "gig", "job_exchange"));
        if (!kt.isEmpty()) {
            qw.and(w -> {
                boolean first = true;
                for (String t : kt) {
                    if (first) {
                        w.like(ExternalFeedItem::getTitle, t).or().like(ExternalFeedItem::getSummary, t);
                    } else {
                        w.or().like(ExternalFeedItem::getTitle, t).or().like(ExternalFeedItem::getSummary, t);
                    }
                    first = false;
                }
            });
        }
        qw.orderByDesc(ExternalFeedItem::getPublishedAt).orderByDesc(ExternalFeedItem::getId).last("LIMIT 200");
        List<ExternalFeedItem> feeds = feedItemMapper.selectList(qw);

        List<Map<String, Object>> candidates = new ArrayList<>();
        for (ExternalFeedItem it : feeds) {
            String title = str(it.getTitle());
            String summary = str(it.getSummary());
            String haystack = (title + " " + summary).toLowerCase(Locale.ROOT);
            if (city != null) {
                String parsed = parseCity(title + " " + summary, null);
                if (!haystack.contains(city.toLowerCase(Locale.ROOT)) && !city.equals(parsed)) {
                    continue;
                }
            }
            JobPlatform pf = resolvePlatform(platforms, it.getLink(), chosen);
            String jobCity = parseCity(title + " " + summary, city);
            String salary = parseSalary(title + " " + summary);
            Score sc = scoreJob(title, null, jobCity, summary, keyword, city, skills);
            String greeting = buildGreeting(user.getName(), skills, title, null, jobCity, null);
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("platform", pf);
            c.put("job_key", "fe-" + sha20(str(it.getLink()).isEmpty() ? title : it.getLink()));
            c.put("job_title", trunc(title, 200));
            c.put("company", null);
            c.put("city", jobCity);
            c.put("salary", salary);
            c.put("job_url", trunc(it.getLink(), 600));
            c.put("jd_text", trunc(summary, 4000));
            c.put("source", "feed");
            c.put("source_name", trunc(str(it.getSourceName()), 120));
            c.put("prefilter", sc.prefilter());
            c.put("score", sc.score());
            c.put("reason", sc.reason());
            c.put("greeting", greeting);
            candidates.add(c);
        }
        candidates.sort((a, b) -> Integer.compare((int) b.get("score"), (int) a.get("score")));
        if (candidates.size() > limit) {
            candidates = new ArrayList<>(candidates.subList(0, limit));
        }

        int added = 0;
        int updated = 0;
        LocalDateTime now = utcNow();
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> c : candidates) {
            String jobKey = (String) c.get("job_key");
            CareerJobPool existing = poolMapper.selectOne(new LambdaQueryWrapper<CareerJobPool>()
                    .eq(CareerJobPool::getUserId, userId).eq(CareerJobPool::getJobKey, jobKey).last("LIMIT 1"));
            JobPlatform pf = (JobPlatform) c.get("platform");
            if (existing != null) {
                existing.setPlatformId(pf == null ? existing.getPlatformId() : pf.getId());
                existing.setPlatformName(pf == null ? existing.getPlatformName() : pf.getName());
                existing.setJobTitle((String) c.get("job_title"));
                existing.setCity((String) c.get("city"));
                existing.setSalary((String) c.get("salary"));
                existing.setJdText((String) c.get("jd_text"));
                existing.setSourceName((String) c.get("source_name"));
                existing.setPrefilterScore((int) c.get("prefilter"));
                existing.setMatchScore((int) c.get("score"));
                existing.setScoreReason((String) c.get("reason"));
                if ("pending".equals(existing.getStatus()) || existing.getGreeting() == null) {
                    existing.setGreeting((String) c.get("greeting"));
                }
                existing.setUpdatedAt(now);
                poolMapper.updateById(existing);
                updated++;
                items.add(poolOut(existing));
            } else {
                CareerJobPool p = new CareerJobPool();
                p.setUserId(userId);
                p.setPlatformId(pf == null ? null : pf.getId());
                p.setPlatformName(pf == null ? "BOSS直聘" : pf.getName());
                p.setJobKey(jobKey);
                p.setJobTitle((String) c.get("job_title"));
                p.setCompany(null);
                p.setCity((String) c.get("city"));
                p.setSalary((String) c.get("salary"));
                p.setJobUrl((String) c.get("job_url"));
                p.setJdText((String) c.get("jd_text"));
                p.setSource("feed");
                p.setSourceName((String) c.get("source_name"));
                p.setPrefilterScore((int) c.get("prefilter"));
                p.setMatchScore((int) c.get("score"));
                p.setScoreReason((String) c.get("reason"));
                p.setGreeting((String) c.get("greeting"));
                p.setStatus("pending");
                p.setCreatedAt(now);
                p.setUpdatedAt(now);
                poolMapper.insert(p);
                added++;
                items.add(poolOut(p));
            }
        }
        // 刷新按用户技能评分的招呼语（仅在未指定自定义模板时由预览/任务重建）
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("added", added);
        out.put("updated", updated);
        out.put("items", items);
        out.put("total", items.size());
        out.put("keyword", keyword);
        out.put("city", city);
        out.put("skills", skills);
        out.put("resume_filename", resumeFilename);
        return out;
    }

    private JobPlatform resolvePlatform(List<JobPlatform> platforms, String link, JobPlatform chosen) {
        if (chosen != null) {
            return chosen;
        }
        String lower = link == null ? "" : link.toLowerCase(Locale.ROOT);
        for (JobPlatform p : platforms) {
            if (p.getDomains() == null || p.getDomains().isBlank()) {
                continue;
            }
            try {
                JsonNode arr = objectMapper.readTree(p.getDomains());
                if (arr.isArray()) {
                    for (JsonNode d : arr) {
                        String dom = d.asText("").strip().toLowerCase(Locale.ROOT);
                        if (!dom.isEmpty() && lower.contains(dom)) {
                            return p;
                        }
                    }
                }
            } catch (Exception ignored) {
                // 域名配置异常时跳过该平台
            }
        }
        return platforms.stream().filter(p -> "boss".equals(p.getCode())).findFirst()
                .orElse(platforms.isEmpty() ? null : platforms.get(0));
    }

    public Map<String, Object> addPoolItem(int userId, Map<String, Object> body) {
        String jobTitle = trim(strOrNull(body.get("job_title")), 200, "岗位名称");
        if (jobTitle == null || jobTitle.isEmpty()) {
            throw BizException.unprocessable("岗位名称不能为空");
        }
        User user = requireUser(userId);
        List<String> skills = userSkills(user);
        Integer platformId = intOrNull(body.get("platform_id"));
        JobPlatform pf = null;
        if (platformId != null) {
            pf = platformMapper.selectById(platformId);
            if (pf == null || !Boolean.TRUE.equals(pf.getEnabled())) {
                throw BizException.unprocessable("目标就业平台不存在或已停用");
            }
        } else {
            pf = platformMapper.selectList(new LambdaQueryWrapper<JobPlatform>()
                            .eq(JobPlatform::getEnabled, true).orderByAsc(JobPlatform::getSortOrder).last("LIMIT 20"))
                    .stream().filter(p -> "boss".equals(p.getCode())).findFirst().orElse(null);
        }
        String company = trim(strOrNull(body.get("company")), 160, "企业名称");
        String city = trim(strOrNull(body.get("city")), 60, "城市");
        String salary = trim(strOrNull(body.get("salary")), 80, "薪资");
        String jobUrl = trim(strOrNull(body.get("job_url")), 600, "岗位链接");
        validateHttpUrl(jobUrl, "岗位链接");
        String jdText = trim(strOrNull(body.get("jd_text")), 4000, "岗位描述");
        String template = trim(strOrNull(body.get("greeting_template")), 600, "招呼语模板");
        String keyword = trim(strOrNull(body.get("keyword")), 60, "关键词");

        String jobKey = "mn-" + sha20((jobTitle + "|" + (company == null ? "" : company) + "|" + (city == null ? "" : city))
                .toLowerCase(Locale.ROOT));
        CareerJobPool existing = poolMapper.selectOne(new LambdaQueryWrapper<CareerJobPool>()
                .eq(CareerJobPool::getUserId, userId).eq(CareerJobPool::getJobKey, jobKey).last("LIMIT 1"));
        if (existing != null) {
            throw BizException.conflict("岗位池中已存在该岗位，无需重复添加");
        }
        Score sc = scoreJob(jobTitle, company, city, jdText, keyword, city, skills);
        LocalDateTime now = utcNow();
        CareerJobPool p = new CareerJobPool();
        p.setUserId(userId);
        p.setPlatformId(pf == null ? null : pf.getId());
        p.setPlatformName(pf == null ? "BOSS直聘" : pf.getName());
        p.setJobKey(jobKey);
        p.setJobTitle(jobTitle);
        p.setCompany(company);
        p.setCity(city);
        p.setSalary(salary);
        p.setJobUrl(jobUrl);
        p.setJdText(jdText);
        p.setSource("manual");
        p.setSourceName("手动添加");
        p.setPrefilterScore(sc.prefilter());
        p.setMatchScore(sc.score());
        p.setScoreReason(sc.reason());
        p.setGreeting(buildGreeting(user.getName(), skills, jobTitle, company, city, template));
        p.setStatus("pending");
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        poolMapper.insert(p);
        return poolOut(p);
    }

    public Map<String, Object> deletePoolItem(int userId, long id) {
        CareerJobPool p = poolMapper.selectById(id);
        if (p == null || p.getUserId() == null || p.getUserId() != userId) {
            throw BizException.notFound("岗位不存在");
        }
        if ("queued".equals(p.getStatus())) {
            throw BizException.conflict("该岗位正在投递任务中，请先暂停或停止任务");
        }
        poolMapper.deleteById(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    // ==================== 两阶段评分 / 招呼语 ====================

    private Score scoreJob(String title, String company, String city, String jd, String keyword,
                           String cityFilter, List<String> skills) {
        String titleL = (title == null ? "" : title).toLowerCase(Locale.ROOT);
        String companyL = (company == null ? "" : company).toLowerCase(Locale.ROOT);
        String jdL = (jd == null ? "" : jd).toLowerCase(Locale.ROOT);
        String allL = titleL + " " + companyL + " " + jdL;
        List<String> tokens = tokens(keyword);
        List<String> reasons = new ArrayList<>();

        int hitTokens = 0;
        int titleHits = 0;
        for (String t : tokens) {
            boolean inTitle = titleL.contains(t);
            boolean inAll = allL.contains(t);
            if (inTitle) {
                titleHits++;
            }
            if (inAll) {
                hitTokens++;
            }
        }
        int prefilter = tokens.isEmpty() ? 60 : Math.round(100f * hitTokens / tokens.size());

        int score = 25;
        if (!tokens.isEmpty()) {
            if (hitTokens == 0) {
                score = 18;
                reasons.add("未命中关键词「" + keyword + "」");
            } else {
                int titlePts = Math.min(35, titleHits * 20);
                int jdPts = Math.min(15, (hitTokens - titleHits) * 10);
                score += titlePts + jdPts;
                if (titleHits > 0) {
                    reasons.add("岗位标题命中关键词（" + titleHits + " 项）");
                } else {
                    reasons.add("岗位描述命中关键词");
                }
            }
        }
        if (skills != null && !skills.isEmpty()) {
            List<String> matched = new ArrayList<>();
            for (String s : skills) {
                String sl = s.toLowerCase(Locale.ROOT);
                if (!sl.isEmpty() && allL.contains(sl)) {
                    matched.add(s);
                }
            }
            if (!matched.isEmpty()) {
                score += Math.min(25, matched.size() * 9);
                reasons.add("技能匹配：" + String.join(" / ", matched.subList(0, Math.min(4, matched.size()))));
            }
        }
        if (cityFilter != null && !cityFilter.isBlank()) {
            String cf = cityFilter.toLowerCase(Locale.ROOT);
            String cl = city == null ? "" : city.toLowerCase(Locale.ROOT);
            if (cl.isEmpty()) {
                score += 4;
                reasons.add("岗位未标注城市，按投递范围处理");
            } else if (cl.contains(cf) || cf.contains(cl)) {
                score += 15;
                reasons.add("城市匹配：" + city);
            } else {
                score -= 12;
                reasons.add("城市不同：" + city);
            }
        } else if (city != null && !city.isBlank()) {
            score += 6;
            reasons.add("工作城市：" + city);
        }
        if (jd != null && jd.length() >= 40) {
            score += 5;
            reasons.add("岗位描述完整");
        }
        if (reasons.isEmpty()) {
            reasons.add("基础匹配（待补充关键词与技能）");
        }
        int finalScore = Math.max(0, Math.min(100, score));
        if (!tokens.isEmpty() && hitTokens == 0) {
            finalScore = Math.min(finalScore, 35);
        }
        return new Score(prefilter, finalScore, trunc(String.join("；", reasons), 500));
    }

    private String buildGreeting(String userName, List<String> skills, String jobTitle, String company,
                                 String city, String template) {
        String self = userName == null || userName.isBlank() ? "求职者" : userName;
        String skillText = (skills == null || skills.isEmpty()) ? "相关专业技能" : String.join("、", skills.subList(0, Math.min(4, skills.size())));
        String tpl = template == null || template.isBlank()
                ? "您好，我是{name}，看到{company}的「{job_title}」岗位后很感兴趣。我在{skills}方面有课程与项目实践，希望能有机会与您进一步沟通，谢谢！"
                : template;
        String text = tpl
                .replace("{name}", self)
                .replace("{job_title}", jobTitle == null ? "该" : jobTitle)
                .replace("{jobTitle}", jobTitle == null ? "该" : jobTitle)
                .replace("{company}", company == null || company.isBlank() ? "贵司" : company)
                .replace("{skills}", skillText)
                .replace("{city}", city == null ? "" : city);
        return trunc(text, 600);
    }

    private static String parseSalary(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher m = SALARY_PATTERN.matcher(text);
        if (m.find()) {
            return trunc(m.group().strip(), 80);
        }
        return null;
    }

    private static String parseCity(String text, String fallback) {
        if (fallback != null && !fallback.isBlank()) {
            return fallback.strip();
        }
        if (text == null) {
            return null;
        }
        for (String c : CITY_NAMES) {
            if (text.contains(c)) {
                return c;
            }
        }
        return null;
    }

    // ==================== 投递清单：筛选 / 预览 / 创建任务 ====================

    private List<CareerJobPool> pickJobs(int userId, Map<String, Object> body, int target) {
        List<Long> jobIds = new ArrayList<>();
        Object rawIds = body.get("job_ids");
        if (rawIds instanceof List<?> list) {
            for (Object o : list) {
                if (o != null) {
                    try {
                        jobIds.add(Long.parseLong(String.valueOf(o)));
                    } catch (NumberFormatException ignored) {
                        // 非法 id 忽略
                    }
                }
            }
        }
        String keyword = strOrNull(body.get("keyword"));
        List<String> kt = tokens(keyword);
        String city = strOrNull(body.get("city"));
        Integer platformId = intOrNull(body.get("platform_id"));

        List<CareerJobPool> rows = poolMapper.selectList(new LambdaQueryWrapper<CareerJobPool>()
                .eq(CareerJobPool::getUserId, userId)
                .eq(CareerJobPool::getStatus, "pending")
                .orderByDesc(CareerJobPool::getMatchScore)
                .orderByDesc(CareerJobPool::getPrefilterScore)
                .orderByDesc(CareerJobPool::getId)
                .last("LIMIT 300"));
        List<CareerJobPool> filtered = new ArrayList<>();
        for (CareerJobPool row : rows) {
            if (!jobIds.isEmpty() && !jobIds.contains(row.getId())) {
                continue;
            }
            if (platformId != null && !platformId.equals(row.getPlatformId())) {
                continue;
            }
            if (city != null && !cityContains(row.getCity(), city)) {
                continue;
            }
            if (!kt.isEmpty()) {
                String text = ((row.getJobTitle() == null ? "" : row.getJobTitle()) + " "
                        + (row.getCompany() == null ? "" : row.getCompany()) + " "
                        + (row.getJdText() == null ? "" : row.getJdText())).toLowerCase(Locale.ROOT);
                boolean hit = kt.stream().anyMatch(text::contains);
                if (!hit) {
                    continue;
                }
            }
            filtered.add(row);
        }
        filtered.sort(Comparator.comparingInt((CareerJobPool p) -> nvl(p.getMatchScore())).reversed()
                .thenComparing(Comparator.comparingInt((CareerJobPool p) -> nvl(p.getPrefilterScore())).reversed())
                .thenComparing(CareerJobPool::getId, Comparator.reverseOrder()));
        return filtered.size() > target ? new ArrayList<>(filtered.subList(0, target)) : filtered;
    }

    private static boolean cityContains(String jobCity, String cityFilter) {
        if (cityFilter == null || cityFilter.isBlank()) {
            return true;
        }
        if (jobCity == null || jobCity.isBlank()) {
            return false;
        }
        String a = jobCity.toLowerCase(Locale.ROOT);
        String b = cityFilter.toLowerCase(Locale.ROOT);
        return a.contains(b) || b.contains(a);
    }

    public Map<String, Object> planPreview(int userId, Map<String, Object> body) {
        Pace pace = resolvePace(body);
        int target = resolveTarget(body, pace);
        String start = validateTime(strOrNull(body.get("time_start")), "时间窗口开始时间", "08:00");
        String end = validateTime(strOrNull(body.get("time_end")), "时间窗口结束时间", "22:00");
        validateWindow(start, end);
        boolean browse = boolOf(body.get("browse_before_send"), true);
        int restPct = Math.max(0, Math.min(intOf(body.get("random_rest_pct"), 5), MAX_RANDOM_REST_PCT));

        // 一键求职：预览前先自动采集并评分（仅新增/更新岗位池，不会发送任何投递）
        Map<String, Object> collectBody = new LinkedHashMap<>();
        collectBody.put("keyword", body.get("keyword"));
        collectBody.put("city", body.get("city"));
        collectBody.put("platform_id", body.get("platform_id"));
        collectBody.put("resume_filename", body.get("resume_filename"));
        collectBody.put("limit", Math.max(target, 20));
        Map<String, Object> collected = collectInternal(userId, collectBody);

        List<CareerJobPool> chosen = pickJobs(userId, body, target);
        User user = requireUser(userId);
        List<String> skills = userSkills(user);
        String template = trim(strOrNull(body.get("greeting_template")), 600, "招呼语模板");
        List<Map<String, Object>> jobs = new ArrayList<>();
        for (CareerJobPool p : chosen) {
            Map<String, Object> m = poolOut(p);
            m.put("greeting", buildGreeting(user.getName(), skills, p.getJobTitle(), p.getCompany(), p.getCity(), template));
            jobs.add(m);
        }
        boolean outside = !inWindow(start, end, utcNow());
        LocalDateTime startAt = utcNow();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobs", jobs);
        out.put("total", jobs.size());
        out.put("eligible_count", pickJobs(userId, body, 300).size());
        out.put("target_count", target);
        out.put("pace", pace.toMap());
        out.put("browse_before_send", browse);
        out.put("random_rest_pct", restPct);
        out.put("time_start", start);
        out.put("time_end", end);
        out.put("estimated_seconds", estimateSeconds(jobs.size(), pace, browse, restPct));
        out.put("outside_window", outside);
        out.put("next_window_start", outside ? nextWindowStart(start, end, startAt).format(ISO) : null);
        out.put("quota", quotaOut(userId));
        out.put("collected_added", collected.get("added"));
        out.put("collected_updated", collected.get("updated"));
        out.put("greeting_preview", jobs.isEmpty() ? buildGreeting(user.getName(), skills, "目标岗位", null, null, template)
                : jobs.get(0).get("greeting"));
        out.put("safety_rules", configSafetyRules());
        return out;
    }

    private static List<String> configSafetyRules() {
        return List.of(
                "人工确认：确认前不会发送任何投递",
                "硬性下限：间隔 ≥ " + MIN_INTERVAL_SEC + "s，轮间 ≥ " + MIN_ROUND_GAP_SEC + "s",
                "时间窗口内投递，窗口外自动顺延",
                "每日上限保护 + 连续失败自动退避/暂停");
    }

    public Map<String, Object> createTask(int userId, Map<String, Object> body) {
        if (!boolOf(body.get("confirmed"), false)) {
            throw BizException.unprocessable("投递前必须经过人工确认（需 confirmed=true）");
        }
        Long active = taskMapper.selectCount(new LambdaQueryWrapper<CareerDeliveryTask>()
                .eq(CareerDeliveryTask::getUserId, userId).in(CareerDeliveryTask::getStatus, "running", "paused"));
        if (active != null && active > 0) {
            throw BizException.conflict("已有进行中的投递任务，请先暂停或停止后再创建新任务");
        }
        Pace pace = resolvePace(body);
        int target = resolveTarget(body, pace);
        String start = validateTime(strOrNull(body.get("time_start")), "时间窗口开始时间", "08:00");
        String end = validateTime(strOrNull(body.get("time_end")), "时间窗口结束时间", "22:00");
        validateWindow(start, end);
        boolean browse = boolOf(body.get("browse_before_send"), true);
        int restPct = Math.max(0, Math.min(intOf(body.get("random_rest_pct"), 5), MAX_RANDOM_REST_PCT));
        String keyword = trim(strOrNull(body.get("keyword")), 60, "关键词");
        String city = trim(strOrNull(body.get("city")), 30, "城市");
        Integer platformId = intOrNull(body.get("platform_id"));
        String resumeFilename = trim(strOrNull(body.get("resume_filename")), 255, "简历文件名");
        Integer resumeId = intOrNull(body.get("resume_id"));
        String template = trim(strOrNull(body.get("greeting_template")), 600, "招呼语模板");

        if (todayDelivered(userId) >= pace.dailyLimit()) {
            throw BizException.unprocessable("已达到今日投递上限（" + pace.dailyLimit() + " 条），请明天再试或降低目标数量");
        }

        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("keyword", keyword);
        filter.put("city", city);
        filter.put("platform_id", platformId);
        filter.put("resume_filename", resumeFilename);
        filter.put("job_ids", body.get("job_ids"));
        Map<String, Object> collectBody = new LinkedHashMap<>();
        collectBody.put("keyword", keyword);
        collectBody.put("city", city);
        collectBody.put("platform_id", platformId);
        collectBody.put("resume_filename", resumeFilename);
        collectBody.put("limit", Math.max(target, 20));
        collectInternal(userId, collectBody);

        List<CareerJobPool> chosen = pickJobs(userId, filter, target);
        if (chosen.isEmpty()) {
            throw BizException.unprocessable("没有可投递的匹配岗位，请调整关键词 / 城市或先在岗位池添加岗位");
        }
        User user = requireUser(userId);
        List<String> skills = userSkills(user);
        JobPlatform pfm = platformId == null ? null : platformMapper.selectById(platformId);
        LocalDateTime now = utcNow();

        CareerDeliveryTask task = new CareerDeliveryTask();
        task.setUserId(userId);
        task.setResumeId(resumeId);
        task.setResumeFilename(resumeFilename);
        task.setKeyword(keyword);
        task.setCity(city);
        task.setPlatformId(platformId);
        task.setPlatformName(pfm == null ? null : pfm.getName());
        task.setSpeedPreset(pace.preset());
        task.setIntervalMinSec(pace.intervalMin());
        task.setIntervalMaxSec(pace.intervalMax());
        task.setRoundSize(pace.roundSize());
        task.setRoundGapSec(pace.roundGap());
        task.setDailyLimit(pace.dailyLimit());
        task.setTargetCount(target);
        task.setTimeStart(start);
        task.setTimeEnd(end);
        task.setBrowseBeforeSend(browse ? 1 : 0);
        task.setRandomRestPct(restPct);
        task.setGreetingTemplate(template);
        task.setStatus("running");
        task.setTotalCount(chosen.size());
        task.setDeliveredCount(0);
        task.setFailedCount(0);
        task.setBackoffLevel(0);
        task.setStartedAt(now);
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        boolean outside = !inWindow(start, end, now);
        // 不在时间窗口内：顺延到下一个窗口开始时间（与 BossHunter 仅在窗口内发送一致）
        LocalDateTime firstRun = outside ? nextWindowStart(start, end, now) : now;
        task.setNextRunAt(firstRun);
        taskMapper.insert(task);

        int order = 0;
        for (CareerJobPool p : chosen) {
            order++;
            CareerDeliveryItem item = new CareerDeliveryItem();
            item.setTaskId(task.getId());
            item.setUserId(userId);
            item.setPoolId(p.getId());
            item.setPlatformId(p.getPlatformId());
            item.setPlatformName(p.getPlatformName());
            item.setJobKey(p.getJobKey());
            item.setJobTitle(trunc(p.getJobTitle(), 200));
            item.setCompany(p.getCompany());
            item.setCity(p.getCity());
            item.setSalary(p.getSalary());
            item.setJobUrl(p.getJobUrl());
            item.setMatchScore(nvl(p.getMatchScore()));
            item.setGreeting(buildGreeting(user.getName(), skills, p.getJobTitle(), p.getCompany(), p.getCity(), template));
            item.setStatus("pending");
            item.setOrderNo(order);
            item.setAttempts(0);
            item.setCreatedAt(now);
            item.setUpdatedAt(now);
            itemMapper.insert(item);

            p.setStatus("queued");
            p.setTaskId(task.getId());
            p.setGreeting(item.getGreeting());
            p.setUpdatedAt(now);
            poolMapper.updateById(p);
        }
        addLog(task.getId(), userId, "ok", "人工确认通过：共 " + chosen.size() + " 个岗位，开始按安全节奏投递");
        addLog(task.getId(), userId, "info", "节奏「" + pace.label() + "」：每条 " + pace.intervalMin() + "–" + pace.intervalMax()
                + " 秒 · 每 " + pace.roundSize() + " 条休息 " + pace.roundGap() + " 秒 · 每日上限 " + pace.dailyLimit()
                + " 条 · 时间窗口 " + start + "–" + end + (browse ? " · 发送前浏览" : ""));
        if (outside) {
            addLog(task.getId(), userId, "warn", "当前不在投递时间窗口 " + start + "–" + end + " 内，任务已顺延至 "
                    + nextWindowStart(start, end, now).atOffset(ZoneOffset.UTC).atZoneSameInstant(CST).format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) + " 开始");
        }
        return taskDetail(userId, task.getId());
    }

    // ==================== 任务查询 / 控制 ====================

    public List<Map<String, Object>> listTasks(int userId) {
        List<CareerDeliveryTask> rows = taskMapper.selectList(new LambdaQueryWrapper<CareerDeliveryTask>()
                .eq(CareerDeliveryTask::getUserId, userId).orderByDesc(CareerDeliveryTask::getId).last("LIMIT 10"));
        List<Map<String, Object>> out = new ArrayList<>();
        for (CareerDeliveryTask t : rows) {
            out.add(taskOut(t));
        }
        return out;
    }

    public Map<String, Object> currentTask(int userId) {
        CareerDeliveryTask t = taskMapper.selectOne(new LambdaQueryWrapper<CareerDeliveryTask>()
                .eq(CareerDeliveryTask::getUserId, userId).orderByDesc(CareerDeliveryTask::getId).last("LIMIT 1"));
        if (t == null) {
            return null;
        }
        return taskDetail(userId, t.getId());
    }

    public Map<String, Object> taskDetail(int userId, long taskId) {
        CareerDeliveryTask t = requireOwnTask(userId, taskId);
        List<CareerDeliveryItem> items = itemMapper.selectList(new LambdaQueryWrapper<CareerDeliveryItem>()
                .eq(CareerDeliveryItem::getTaskId, taskId).orderByAsc(CareerDeliveryItem::getOrderNo));
        List<CareerDeliveryLog> logs = logMapper.selectList(new LambdaQueryWrapper<CareerDeliveryLog>()
                .eq(CareerDeliveryLog::getTaskId, taskId).orderByDesc(CareerDeliveryLog::getId).last("LIMIT 80"));
        List<Map<String, Object>> logOuts = new ArrayList<>();
        for (int i = logs.size() - 1; i >= 0; i--) {
            logOuts.add(logOut(logs.get(i)));
        }
        Map<String, Object> out = taskOut(t);
        List<Map<String, Object>> itemOuts = new ArrayList<>();
        for (CareerDeliveryItem it : items) {
            itemOuts.add(itemOut(it));
        }
        out.put("items", itemOuts);
        out.put("logs", logOuts);
        return out;
    }

    private CareerDeliveryTask requireOwnTask(int userId, long taskId) {
        CareerDeliveryTask t = taskMapper.selectById(taskId);
        if (t == null) {
            throw BizException.notFound("投递任务不存在");
        }
        if (t.getUserId() == null || t.getUserId() != userId) {
            throw BizException.forbidden("无权操作该投递任务");
        }
        return t;
    }

    private Map<String, Object> taskOut(CareerDeliveryTask t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("resume_id", t.getResumeId());
        m.put("resume_filename", t.getResumeFilename());
        m.put("keyword", t.getKeyword());
        m.put("city", t.getCity());
        m.put("platform_id", t.getPlatformId());
        m.put("platform_name", t.getPlatformName());
        m.put("speed_preset", t.getSpeedPreset());
        m.put("interval_min_sec", t.getIntervalMinSec());
        m.put("interval_max_sec", t.getIntervalMaxSec());
        m.put("round_size", t.getRoundSize());
        m.put("round_gap_sec", t.getRoundGapSec());
        m.put("daily_limit", t.getDailyLimit());
        m.put("target_count", t.getTargetCount());
        m.put("time_start", t.getTimeStart());
        m.put("time_end", t.getTimeEnd());
        m.put("browse_before_send", nvl(t.getBrowseBeforeSend()) == 1);
        m.put("random_rest_pct", nvl(t.getRandomRestPct()));
        m.put("greeting_template", t.getGreetingTemplate());
        m.put("status", t.getStatus());
        m.put("total_count", nvl(t.getTotalCount()));
        m.put("delivered_count", nvl(t.getDeliveredCount()));
        m.put("failed_count", nvl(t.getFailedCount()));
        m.put("backoff_level", nvl(t.getBackoffLevel()));
        m.put("last_error", t.getLastError());
        m.put("next_run_in_sec", nextRunInSec(t));
        m.put("estimated_seconds", estimateSeconds(nvl(t.getTotalCount()), new Pace(t.getSpeedPreset(), "", nvl(t.getIntervalMinSec()),
                nvl(t.getIntervalMaxSec()), Math.max(1, nvl(t.getRoundSize())), nvl(t.getRoundGapSec()), nvl(t.getDailyLimit())),
                nvl(t.getBrowseBeforeSend()) == 1, nvl(t.getRandomRestPct())));
        m.put("started_at", t.getStartedAt() == null ? null : t.getStartedAt().format(ISO));
        m.put("finished_at", t.getFinishedAt() == null ? null : t.getFinishedAt().format(ISO));
        m.put("created_at", t.getCreatedAt() == null ? null : t.getCreatedAt().format(ISO));
        m.put("updated_at", t.getUpdatedAt() == null ? null : t.getUpdatedAt().format(ISO));
        return m;
    }

    private static int nextRunInSec(CareerDeliveryTask t) {
        if (!"running".equals(t.getStatus()) || t.getNextRunAt() == null) {
            return 0;
        }
        long sec = Duration.between(utcNow(), t.getNextRunAt()).getSeconds();
        return (int) Math.max(0, Math.min(sec, 86400));
    }

    private Map<String, Object> itemOut(CareerDeliveryItem it) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", it.getId());
        m.put("pool_id", it.getPoolId());
        m.put("platform_id", it.getPlatformId());
        m.put("platform_name", it.getPlatformName());
        m.put("job_key", it.getJobKey());
        m.put("job_title", it.getJobTitle());
        m.put("company", it.getCompany());
        m.put("city", it.getCity());
        m.put("salary", it.getSalary());
        m.put("job_url", it.getJobUrl());
        m.put("match_score", nvl(it.getMatchScore()));
        m.put("greeting", it.getGreeting());
        m.put("status", it.getStatus());
        m.put("order_no", nvl(it.getOrderNo()));
        m.put("attempts", nvl(it.getAttempts()));
        m.put("error", it.getError());
        m.put("executed_at", it.getExecutedAt() == null ? null : it.getExecutedAt().format(ISO));
        m.put("application_id", it.getApplicationId());
        return m;
    }

    private Map<String, Object> logOut(CareerDeliveryLog l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", l.getId());
        m.put("level", l.getLevel());
        m.put("message", l.getMessage());
        m.put("created_at", l.getCreatedAt() == null ? null : l.getCreatedAt().format(ISO));
        String time = l.getCreatedAt() == null ? "" : l.getCreatedAt().atOffset(ZoneOffset.UTC)
                .atZoneSameInstant(CST).format(LOG_TIME);
        m.put("time", time);
        return m;
    }

    private void addLog(long taskId, int userId, String level, String message) {
        CareerDeliveryLog l = new CareerDeliveryLog();
        l.setTaskId(taskId);
        l.setUserId(userId);
        l.setLevel(level);
        l.setMessage(trunc(message, 400));
        l.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC).withNano(0));
        logMapper.insert(l);
    }

    public Map<String, Object> patchPace(int userId, long taskId, Map<String, Object> body) {
        CareerDeliveryTask t = requireOwnTask(userId, taskId);
        if (!"running".equals(t.getStatus()) && !"paused".equals(t.getStatus())) {
            throw BizException.conflict("仅进行中的任务可以调整投递速度");
        }
        Pace pace = resolvePace(body);
        t.setSpeedPreset(pace.preset());
        t.setIntervalMinSec(pace.intervalMin());
        t.setIntervalMaxSec(pace.intervalMax());
        t.setRoundSize(pace.roundSize());
        t.setRoundGapSec(pace.roundGap());
        t.setDailyLimit(pace.dailyLimit());
        t.setUpdatedAt(utcNow());
        if ("running".equals(t.getStatus())) {
            int wait = Math.max(MIN_INTERVAL_SEC, ThreadLocalRandom.current().nextInt(pace.intervalMin(), pace.intervalMax() + 1));
            t.setNextRunAt(utcNow().plusSeconds(wait));
        }
        taskMapper.updateById(t);
        addLog(taskId, userId, "info", "投递速度已调整为「" + pace.label() + "」：每条 " + pace.intervalMin() + "–" + pace.intervalMax()
                + " 秒 · 每 " + pace.roundSize() + " 条休息 " + pace.roundGap() + " 秒 · 每日上限 " + pace.dailyLimit() + " 条，新节奏将在下一条生效");
        return taskDetail(userId, taskId);
    }

    public Map<String, Object> pauseTask(int userId, long taskId, String reason) {
        CareerDeliveryTask t = requireOwnTask(userId, taskId);
        if (!"running".equals(t.getStatus())) {
            throw BizException.conflict("只有进行中的任务可以暂停");
        }
        t.setStatus("paused");
        t.setNextRunAt(null);
        t.setLastError(trunc(reason == null || reason.isBlank() ? "已手动暂停" : reason, 300));
        t.setUpdatedAt(utcNow());
        taskMapper.updateById(t);
        addLog(taskId, userId, "warn", "任务已暂停" + (reason == null || reason.isBlank() ? "" : "：" + reason.strip()));
        return taskDetail(userId, taskId);
    }

    public Map<String, Object> resumeTask(int userId, long taskId) {
        CareerDeliveryTask t = requireOwnTask(userId, taskId);
        if (!"paused".equals(t.getStatus())) {
            throw BizException.conflict("只有已暂停的任务可以继续");
        }
        if (todayDelivered(userId) >= nvl(t.getDailyLimit()) || todayDelivered(userId) >= SYSTEM_DAILY_CAP) {
            throw BizException.unprocessable("已达到今日投递上限，请明天再继续（或提高每日上限后新建任务）");
        }
        LocalDateTime now = utcNow();
        t.setStatus("running");
        t.setLastError(null);
        boolean outside = !inWindow(t.getTimeStart(), t.getTimeEnd(), now);
        t.setNextRunAt(outside ? nextWindowStart(t.getTimeStart(), t.getTimeEnd(), now) : now);
        t.setUpdatedAt(now);
        taskMapper.updateById(t);
        addLog(taskId, userId, "info", outside ? "任务已恢复；当前不在时间窗口 " + t.getTimeStart() + "–" + t.getTimeEnd() + " 内，已顺延" : "任务已恢复，继续按安全节奏投递");
        return taskDetail(userId, taskId);
    }

    public Map<String, Object> stopTask(int userId, long taskId) {
        CareerDeliveryTask t = requireOwnTask(userId, taskId);
        if (!"running".equals(t.getStatus()) && !"paused".equals(t.getStatus())) {
            throw BizException.conflict("任务已结束，无需停止");
        }
        LocalDateTime now = utcNow();
        List<CareerDeliveryItem> pending = itemMapper.selectList(new LambdaQueryWrapper<CareerDeliveryItem>()
                .eq(CareerDeliveryItem::getTaskId, taskId).eq(CareerDeliveryItem::getStatus, "pending"));
        for (CareerDeliveryItem it : pending) {
            it.setStatus("skipped");
            it.setUpdatedAt(now);
            itemMapper.updateById(it);
            if (it.getPoolId() != null) {
                CareerJobPool p = poolMapper.selectById(it.getPoolId());
                if (p != null && "queued".equals(p.getStatus())) {
                    p.setStatus("pending");
                    p.setTaskId(null);
                    p.setUpdatedAt(now);
                    poolMapper.updateById(p);
                }
            }
        }
        t.setStatus("stopped");
        t.setNextRunAt(null);
        t.setFinishedAt(now);
        t.setLastError(null);
        t.setUpdatedAt(now);
        taskMapper.updateById(t);
        addLog(taskId, userId, "warn", "任务已终止，" + pending.size() + " 个未投递岗位已退回岗位池");
        return taskDetail(userId, taskId);
    }

    /** 风控熔断：学生发现验证码 / 限流 / 登录墙时一键暂停，引擎不做任何绕过尝试 */
    public Map<String, Object> reportRisk(int userId, long taskId, String reason) {
        CareerDeliveryTask t = requireOwnTask(userId, taskId);
        if (!"running".equals(t.getStatus()) && !"paused".equals(t.getStatus())) {
            throw BizException.conflict("任务已结束，无需风控暂停");
        }
        String msg = reason == null || reason.isBlank()
                ? "检测到平台风控信号（验证码 / 限流 / 登录墙），已自动熔断暂停，请人工处理后再继续"
                : reason.strip();
        t.setStatus("paused");
        t.setNextRunAt(null);
        t.setBackoffLevel(Math.min(5, nvl(t.getBackoffLevel()) + 1));
        t.setLastError(trunc(msg, 300));
        t.setUpdatedAt(utcNow());
        taskMapper.updateById(t);
        addLog(taskId, userId, "error", trunc("风控熔断暂停：" + msg, 400));
        return taskDetail(userId, taskId);
    }

    // ==================== 定时调度引擎（安全节奏执行器） ====================

    @Scheduled(initialDelay = 4000, fixedDelay = 1000)
    public void engineTick() {
        List<CareerDeliveryTask> due;
        try {
            due = taskMapper.selectList(new LambdaQueryWrapper<CareerDeliveryTask>()
                    .eq(CareerDeliveryTask::getStatus, "running")
                    .and(w -> w.isNull(CareerDeliveryTask::getNextRunAt).or().le(CareerDeliveryTask::getNextRunAt, utcNow()))
                    .orderByAsc(CareerDeliveryTask::getNextRunAt)
                    .last("LIMIT 20"));
        } catch (Exception e) {
            log.warn("career hunter engine tick query failed: {}", e.getMessage());
            return;
        }
        for (CareerDeliveryTask t : due) {
            try {
                processTask(t.getId());
            } catch (Exception e) {
                log.warn("career hunter task {} tick failed: {}", t.getId(), e.getMessage());
            }
        }
    }

    private void processTask(long taskId) {
        CareerDeliveryTask task = taskMapper.selectById(taskId);
        if (task == null || !"running".equals(task.getStatus())) {
            return;
        }
        LocalDateTime now = utcNow();
        if (task.getNextRunAt() != null && task.getNextRunAt().isAfter(now)) {
            return;
        }
        // 1) 时间窗口保护：窗口外顺延到下一个窗口开始（不发送）
        if (!inWindow(task.getTimeStart(), task.getTimeEnd(), now)) {
            LocalDateTime next = nextWindowStart(task.getTimeStart(), task.getTimeEnd(), now);
            task.setNextRunAt(next);
            task.setUpdatedAt(now);
            taskMapper.updateById(task);
            addLog(taskId, task.getUserId(), "warn", "当前不在投递时间窗口 " + task.getTimeStart() + "–" + task.getTimeEnd()
                    + " 内，已顺延至下一个窗口开始");
            return;
        }
        // 2) 每日额度保护（任务日上限 + 系统硬上限）
        int today = todayDelivered(task.getUserId());
        if (today >= nvl(task.getDailyLimit()) || today >= SYSTEM_DAILY_CAP) {
            autoPause(task, "已达到今日投递上限（" + Math.min(nvl(task.getDailyLimit()), SYSTEM_DAILY_CAP) + " 条），已自动暂停，明天可继续", "warn");
            return;
        }
        // 3) 取下一条待投递岗位
        CareerDeliveryItem next = itemMapper.selectOne(new LambdaQueryWrapper<CareerDeliveryItem>()
                .eq(CareerDeliveryItem::getTaskId, taskId).eq(CareerDeliveryItem::getStatus, "pending")
                .orderByAsc(CareerDeliveryItem::getOrderNo).last("LIMIT 1"));
        if (next == null) {
            completeTask(task, now);
            return;
        }
        // 4) 执行单条投递
        boolean ok = false;
        try {
            deliverItem(task, next, now);
            ok = true;
        } catch (Exception e) {
            markFailure(task, next, e, now);
        }
        // 5) 重新读取任务，判断是否完成 / 自动暂停，否则排下一条
        CareerDeliveryTask fresh = taskMapper.selectById(taskId);
        if (fresh == null || !"running".equals(fresh.getStatus())) {
            return;
        }
        int done = nvl(fresh.getDeliveredCount()) + nvl(fresh.getFailedCount());
        CareerDeliveryItem pendingNext = itemMapper.selectOne(new LambdaQueryWrapper<CareerDeliveryItem>()
                .eq(CareerDeliveryItem::getTaskId, taskId).eq(CareerDeliveryItem::getStatus, "pending")
                .orderByAsc(CareerDeliveryItem::getOrderNo).last("LIMIT 1"));
        if (pendingNext == null || done >= nvl(fresh.getTargetCount()) || done >= nvl(fresh.getTotalCount())) {
            completeTask(fresh, now);
            return;
        }
        if (nvl(fresh.getBackoffLevel()) >= 3 && !ok) {
            autoPause(fresh, "连续失败已达 3 次，已自动暂停并进入渐进退避，请检查后手动继续", "error");
            return;
        }
        int delay = nextDelaySeconds(fresh, next);
        fresh.setNextRunAt(now.plusSeconds(delay));
        fresh.setUpdatedAt(now);
        taskMapper.updateById(fresh);
    }

    private void deliverItem(CareerDeliveryTask task, CareerDeliveryItem item, LocalDateTime now) {
        String pfName = item.getPlatformName() == null || item.getPlatformName().isBlank() ? "BOSS直聘" : item.getPlatformName();
        JobApplication app = new JobApplication();
        app.setUserId(task.getUserId());
        app.setPlatformId(item.getPlatformId());
        app.setPlatformName(trunc(pfName, 80));
        app.setJobKey(trunc(item.getJobKey(), 60));
        app.setJobTitle(trunc(item.getJobTitle(), 120));
        app.setCompany(trunc(item.getCompany(), 120));
        app.setCity(trunc(item.getCity(), 60));
        app.setStatus("applied");
        app.setSource("hunter");
        app.setResumeFilename(task.getResumeFilename());
        String note = "智能投递 · 匹配分 " + nvl(item.getMatchScore()) + " · 招呼语：" + (item.getGreeting() == null ? "" : item.getGreeting());
        app.setNote(trunc(note, 500));
        app.setAppliedAt(now);
        app.setCreatedAt(now);
        app.setUpdatedAt(now);
        applicationMapper.insert(app);

        item.setStatus("delivered");
        item.setExecutedAt(now);
        item.setApplicationId(app.getId());
        item.setAttempts(nvl(item.getAttempts()) + 1);
        item.setError(null);
        item.setUpdatedAt(now);
        itemMapper.updateById(item);

        if (item.getPoolId() != null) {
            CareerJobPool p = poolMapper.selectById(item.getPoolId());
            if (p != null) {
                p.setStatus("delivered");
                p.setDeliveredAt(now);
                p.setUpdatedAt(now);
                poolMapper.updateById(p);
            }
        }
        task.setDeliveredCount(nvl(task.getDeliveredCount()) + 1);
        task.setBackoffLevel(0);
        task.setLastError(null);
        task.setUpdatedAt(now);
        taskMapper.updateById(task);

        int seq = nvl(task.getDeliveredCount()) + nvl(task.getFailedCount());
        String company = item.getCompany() == null || item.getCompany().isBlank() ? "" : "·" + item.getCompany();
        addLog(task.getId(), task.getUserId(), "ok", "已投递「" + trunc(item.getJobTitle(), 40) + "」" + trunc(company, 30)
                + "（第 " + seq + "/" + nvl(task.getTargetCount()) + " 条）· 匹配分 " + nvl(item.getMatchScore()) + " · 招呼语已记录");
    }

    private void markFailure(CareerDeliveryTask task, CareerDeliveryItem item, Exception e, LocalDateTime now) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        item.setStatus("failed");
        item.setError(trunc(msg, 300));
        item.setAttempts(nvl(item.getAttempts()) + 1);
        item.setExecutedAt(now);
        item.setUpdatedAt(now);
        itemMapper.updateById(item);
        if (item.getPoolId() != null) {
            CareerJobPool p = poolMapper.selectById(item.getPoolId());
            if (p != null && "queued".equals(p.getStatus())) {
                p.setStatus("pending");
                p.setTaskId(null);
                p.setUpdatedAt(now);
                poolMapper.updateById(p);
            }
        }
        task.setFailedCount(nvl(task.getFailedCount()) + 1);
        task.setBackoffLevel(Math.min(5, nvl(task.getBackoffLevel()) + 1));
        task.setLastError(trunc("投递失败：" + msg, 300));
        task.setUpdatedAt(now);
        taskMapper.updateById(task);
        addLog(task.getId(), task.getUserId(), "error", "投递失败「" + trunc(item.getJobTitle(), 40) + "」：" + trunc(msg, 120)
                + "（已进入渐进退避 Lv." + nvl(task.getBackoffLevel()) + "）");
    }

    /** 计算下一条间隔：随机区间 + 发送前浏览 + 分轮休息 + 小概率随机休息 + 渐进退避 */
    private int nextDelaySeconds(CareerDeliveryTask task, CareerDeliveryItem current) {
        int min = Math.max(MIN_INTERVAL_SEC, nvl(task.getIntervalMinSec()));
        int max = Math.max(min, nvl(task.getIntervalMaxSec()));
        int base = ThreadLocalRandom.current().nextInt(min, max + 1);
        if (nvl(task.getBrowseBeforeSend()) == 1) {
            base += ThreadLocalRandom.current().nextInt(1, 4); // 发送前浏览 1–3 秒
        }
        int done = nvl(task.getDeliveredCount()) + nvl(task.getFailedCount());
        int roundSize = Math.max(1, nvl(task.getRoundSize()));
        int roundGap = Math.max(MIN_ROUND_GAP_SEC, nvl(task.getRoundGapSec()));
        if (done > 0 && done % roundSize == 0) {
            base += roundGap;
            addLog(task.getId(), task.getUserId(), "info", "本轮（" + roundSize + " 条）完成，按安全策略休息 " + roundGap + " 秒后进入下一轮");
        }
        int restPct = Math.max(0, Math.min(nvl(task.getRandomRestPct()), MAX_RANDOM_REST_PCT));
        if (restPct > 0 && ThreadLocalRandom.current().nextInt(100) < restPct) {
            base += roundGap;
            addLog(task.getId(), task.getUserId(), "info", "触发随机休息，额外等待 " + roundGap + " 秒");
        }
        if (nvl(task.getBackoffLevel()) > 0) {
            base = (int) Math.min(600, Math.round(base * (1 + 0.5 * nvl(task.getBackoffLevel()))));
            addLog(task.getId(), task.getUserId(), "warn", "渐进退避 Lv." + nvl(task.getBackoffLevel()) + "：下一条间隔延长至约 " + base + " 秒");
        }
        return Math.max(1, base);
    }

    private void completeTask(CareerDeliveryTask task, LocalDateTime now) {
        task.setStatus("completed");
        task.setNextRunAt(null);
        task.setLastError(null);
        task.setFinishedAt(now);
        task.setUpdatedAt(now);
        taskMapper.updateById(task);
        addLog(task.getId(), task.getUserId(), "ok", "投递任务完成：已投递 " + nvl(task.getDeliveredCount()) + " 条，失败 "
                + nvl(task.getFailedCount()) + " 条，共 " + nvl(task.getTotalCount()) + " 条");
    }

    private void autoPause(CareerDeliveryTask task, String reason, String level) {
        task.setStatus("paused");
        task.setNextRunAt(null);
        task.setLastError(trunc(reason, 300));
        task.setUpdatedAt(utcNow());
        taskMapper.updateById(task);
        addLog(task.getId(), task.getUserId(), level, reason);
    }

    private boolean inWindow(String start, String end, LocalDateTime nowUtc) {
        LocalTime t = nowUtc.atOffset(ZoneOffset.UTC).atZoneSameInstant(CST).toLocalTime();
        LocalTime s = LocalTime.parse(start == null || start.isBlank() ? "00:00" : start);
        LocalTime e = LocalTime.parse(end == null || end.isBlank() ? "23:59" : end);
        return !t.isBefore(s) && t.isBefore(e);
    }

    private LocalDateTime nextWindowStart(String start, String end, LocalDateTime nowUtc) {
        ZonedDateTime nowCst = nowUtc.atOffset(ZoneOffset.UTC).atZoneSameInstant(CST);
        LocalTime s = LocalTime.parse(start == null || start.isBlank() ? "00:00" : start);
        ZonedDateTime candidate = nowCst.toLocalDate().atTime(s).atZone(CST);
        if (!candidate.toInstant().isAfter(nowCst.toInstant())) {
            candidate = candidate.plusDays(1);
        }
        return LocalDateTime.ofInstant(candidate.toInstant(), ZoneOffset.UTC);
    }
}
