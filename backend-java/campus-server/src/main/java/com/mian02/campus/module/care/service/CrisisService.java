package com.mian02.campus.module.care.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.huaban.analysis.jieba.JiebaSegmenter;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.ai.service.LlmChatService;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.entity.CrisisIntervention;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.care.mapper.CrisisInterventionMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.service.entity.TeacherTask;
import com.mian02.campus.module.service.mapper.TeacherTaskMapper;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 心理预警工作台（对应 Python app/api/crisis.py + services/crisis_service.py 的读侧与处置侧）。
 *
 * 口径要点：
 * - 预警等级库里存枚举名（SEVERE/MODERATE/MILD/NORMAL），对外是小写值；
 * - 干预类型库里存枚举名（TALK/PARENT_MEETING/PSYCHOLOGY_REFERRAL/OTHER），对外是中文值；
 * - `created_at` 是数据库本地时间，SLA 计算时按 UTC 解释（与 Python 一致）；
 * - 趋势/时限等都基于全量预警（admin 口径）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CrisisService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("MM-dd");
    private static final DateTimeFormatter MICROS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS");

    public static final List<String> CRISIS_KEYWORDS = List.of(
            "失眠", "睡不着", "焦虑", "抑郁", "压力大", "不想活", "自杀",
            "自残", "想死", "没意思", "活着累", "撑不住", "崩溃", "绝望",
            "不想上学", "害怕", "心慌", "难受", "想哭");

    private static final String SETTING_CRISIS_KEYWORDS = "crisis_keywords";
    private static final String SETTING_NOTIFY_COUNSELOR = "auto_notify_counselor";

    /** 词云停用词：与 Python _CRISIS_STOPWORDS 完全一致。 */
    private static final Set<String> STOPWORDS = Set.of(
            "的", "了", "和", "是", "在", "我", "你", "他", "她", "它", "我们", "你们", "他们",
            "有", "就", "不", "都", "也", "很", "吗", "啊", "呢", "吧", "个", "这", "那",
            "等", "与", "及", "或", "从", "去", "为", "之", "对", "到", "中", "上", "下",
            "一个", "没有", "可以", "希望", "觉得", "感觉");

    private static final int SLA_OVERDUE_HOURS = 24;
    private static final int SLA_DUE_SOON_HOURS = 12;
    private static final int SLA_ITEM_LIMIT = 5;

    private static final Pattern SINGLE_ASCII = Pattern.compile("[\\dA-Za-z]");
    private static final Pattern SINGLE_HAN = Pattern.compile("[\\u4e00-\\u9fa5]");
    private static final Pattern HAS_WORD_CHAR = Pattern.compile("[\\u4e00-\\u9fa5a-zA-Z0-9]");
    // 与 Python `\w` 的 Unicode 语义对齐：不带该标志时 Java 会把汉字当作非单词字符，词云会被整段过滤
    private static final Pattern DIGIT_PUNCT_ONLY = Pattern.compile("[\\d\\W_]+", Pattern.UNICODE_CHARACTER_CLASS);

    /** 等级名 → 中文标签 */
    private static final Map<String, String> LEVEL_LABEL = Map.of(
            "severe", "高危", "moderate", "中度", "mild", "轻度", "normal", "正常");

    /** 干预类型中文值 → 库内枚举名 */
    private static final Map<String, String> INTERVENTION_NAME = Map.of(
            "谈话", "TALK",
            "约谈家长", "PARENT_MEETING",
            "转介心理咨询", "PSYCHOLOGY_REFERRAL",
            "其他", "OTHER");

    /** 干预类型枚举名 → 中文值 */
    private static final Map<String, String> INTERVENTION_LABEL = Map.of(
            "TALK", "谈话",
            "PARENT_MEETING", "约谈家长",
            "PSYCHOLOGY_REFERRAL", "转介心理咨询",
            "OTHER", "其他");

    /** 触发信号分类（脱敏导出用） */
    private static final List<String[]> SIGNAL_CATEGORY = List.of(
            new String[]{"极端行为信号", "自杀", "自残", "不想活", "想死", "轻生", "了结", "割腕", "跳楼", "安眠药"},
            new String[]{"睡眠困扰", "失眠", "睡不着", "熬夜"},
            new String[]{"情绪低落", "抑郁", "没意思", "活着累", "撑不住", "崩溃", "绝望", "想哭", "难受", "消极"},
            new String[]{"焦虑压力", "焦虑", "压力大", "心慌", "害怕", "紧张"},
            new String[]{"适应困扰", "不想上学", "厌学", "逃避"});

    private static final String[] EXPORT_HEADERS = {
            "学生", "时间", "触发信号分类", "等级", "摘要", "干预类型", "处置记录",
            "随访日期", "闭环状态", "闭环时间", "处置人"};
    private static final String[] EXPORT_KEYS = {
            "student_name", "date", "signal_category", "level", "summary", "intervention",
            "intervention_note", "follow_up_date", "resolved", "resolved_at", "resolver"};
    private static final int[] EXPORT_WIDTHS = {10, 18, 14, 8, 40, 12, 40, 12, 10, 18, 10};

    private final AIDialogSummaryMapper alertMapper;
    private final CrisisInterventionMapper interventionMapper;
    private final UserMapper userMapper;
    private final SystemSettingMapper settingMapper;
    private final TeacherTaskMapper taskMapper;
    private final NotificationService notificationService;
    private final LlmChatService llmChatService;
    private final GuardianService guardianService;

    private final JiebaSegmenter segmenter = new JiebaSegmenter();

    // ══════════════════════════ 公共小工具 ══════════════════════════

    public User requireCurrentUser(int id) {
        User user = userMapper.selectById(id);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }

    public static boolean isAdmin(User user) {
        return user != null && "ADMIN".equalsIgnoreCase(user.getRole());
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static String nowIsoMicros() {
        return LocalDateTime.now(ZoneOffset.UTC).format(MICROS) + "+00:00";
    }

    private static String iso(LocalDateTime value) {
        return value == null ? null : value.format(ISO);
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static int clamp(Integer value, int fallback, int min, int max) {
        int raw = value == null ? fallback : value;
        return Math.max(min, Math.min(raw, max));
    }

    /** 等级名统一成小写值；未知按 normal 处理。 */
    public static String levelValue(String stored) {
        String name = lower(stored);
        if (name == null) {
            return "normal";
        }
        return switch (name) {
            case "severe", "moderate", "mild", "normal" -> name;
            default -> "normal";
        };
    }

    private static String interventionLabel(String stored) {
        return stored == null ? null : INTERVENTION_LABEL.getOrDefault(stored.toUpperCase(Locale.ROOT), lower(stored));
    }

    /** 中文干预类型 → 库内枚举名，非法抛 400。 */
    public static String interventionName(String value) {
        String name = INTERVENTION_NAME.get(value);
        if (name == null) {
            throw BizException.badRequest("无效干预类型: " + value);
        }
        return name;
    }

    // ══════════════════════════ 配置 ══════════════════════════

    private String settingValue(String key) {
        SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, key).last("LIMIT 1"));
        return row == null ? null : row.getValue();
    }

    public List<String> crisisKeywords() {
        String raw = settingValue(SETTING_CRISIS_KEYWORDS);
        if (raw != null && !raw.isBlank()) {
            List<String> custom = new ArrayList<>();
            for (String piece : raw.split("[,，、;；\\s]+")) {
                if (!piece.isBlank()) {
                    custom.add(piece.trim());
                }
            }
            if (!custom.isEmpty()) {
                return custom;
            }
        }
        return List.copyOf(CRISIS_KEYWORDS);
    }

    /** auto_notify_counselor：未配置默认开启。 */
    public boolean notifyCounselorEnabled() {
        String raw = settingValue(SETTING_NOTIFY_COUNSELOR);
        if (raw == null) {
            return true;
        }
        String v = raw.trim().toLowerCase(Locale.ROOT);
        return !Set.of("0", "false", "off", "no").contains(v);
    }

    public Map<String, Object> config(User user) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅管理员可查看");
        }
        boolean notify = "true".equals(settingValue(SETTING_NOTIFY_COUNSELOR));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keywords", crisisKeywords());
        out.put("notify_counselor", notify);
        out.put("default_keywords", CRISIS_KEYWORDS);
        return out;
    }

    @Transactional
    public Map<String, Object> saveConfig(User user, List<String> keywords, Boolean notifyCounselor) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅管理员可设置");
        }
        List<String> custom = new ArrayList<>();
        if (keywords != null) {
            for (String k : keywords) {
                if (k != null && !k.trim().isEmpty()) {
                    custom.add(k.trim());
                }
            }
        }
        if (custom.isEmpty()) {
            throw BizException.badRequest("预警敏感词不能为空");
        }
        boolean notify = Boolean.TRUE.equals(notifyCounselor);
        upsertSetting(SETTING_CRISIS_KEYWORDS, String.join(",", custom));
        upsertSetting(SETTING_NOTIFY_COUNSELOR, notify ? "true" : "false");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "算法配置已保存");
        out.put("keywords", custom);
        out.put("notify_counselor", notify);
        return out;
    }

    private void upsertSetting(String key, String value) {
        SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, key).last("LIMIT 1"));
        if (row != null) {
            settingMapper.update(null, new LambdaUpdateWrapper<SystemSetting>()
                    .eq(SystemSetting::getKey, key)
                    .set(SystemSetting::getValue, value)
                    .set(SystemSetting::getUpdatedAt, LocalDateTime.now().withNano(0)));
        } else {
            SystemSetting created = new SystemSetting();
            created.setKey(key);
            created.setValue(value);
            created.setUpdatedAt(LocalDateTime.now().withNano(0));
            settingMapper.insert(created);
        }
    }

    // ══════════════════════════ 列表 / 详情 ══════════════════════════

    private Map<String, Object> alertOut(AIDialogSummary a, String studentName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", a.getId());
        out.put("student_id", a.getStudentId());
        out.put("student_name", studentName == null ? "" : studentName);
        out.put("summary", a.getSummary());
        out.put("level", levelValue(a.getLevel()));
        out.put("keywords_matched", a.getKeywordsMatched());
        out.put("resolved", Boolean.TRUE.equals(a.getResolved()));
        out.put("created_at", a.getCreatedAt() == null ? "" : a.getCreatedAt().format(ISO));
        out.put("intervention_type", interventionLabel(a.getInterventionType()));
        out.put("intervention_note", a.getInterventionNote());
        out.put("resolved_by", a.getResolvedBy());
        out.put("resolved_at", iso(a.getResolvedAt()));
        out.put("follow_up_date", a.getFollowUpDate() == null ? null : a.getFollowUpDate().toString());
        return out;
    }

    private String userName(Integer id) {
        if (id == null) {
            return "";
        }
        User user = userMapper.selectById(id);
        return user == null ? "" : (user.getName() == null ? "" : user.getName());
    }

    public List<Map<String, Object>> alerts(User user, Boolean resolved) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅教师可查看");
        }
        LambdaQueryWrapper<AIDialogSummary> wrapper = new LambdaQueryWrapper<AIDialogSummary>()
                .orderByDesc(AIDialogSummary::getCreatedAt);
        if (resolved != null) {
            wrapper.eq(AIDialogSummary::getResolved, resolved);
        }
        Map<Integer, String> names = new HashMap<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (AIDialogSummary a : alertMapper.selectList(wrapper)) {
            out.add(alertOut(a, names.computeIfAbsent(a.getStudentId(), this::userName)));
        }
        return out;
    }

    public List<Map<String, Object>> studentAlerts(User user, int studentId) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅教师可查看");
        }
        List<AIDialogSummary> rows = alertMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getStudentId, studentId)
                .orderByDesc(AIDialogSummary::getCreatedAt));
        String name = userName(studentId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (AIDialogSummary a : rows) {
            out.add(alertOut(a, name));
        }
        return out;
    }

    public List<Map<String, Object>> followUpDue(User user) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅教师可查看");
        }
        LocalDate today = LocalDate.now();
        List<AIDialogSummary> rows = alertMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getResolved, false)
                .isNotNull(AIDialogSummary::getFollowUpDate)
                .le(AIDialogSummary::getFollowUpDate, today)
                .orderByAsc(AIDialogSummary::getFollowUpDate));
        Map<Integer, String> names = new HashMap<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (AIDialogSummary a : rows) {
            out.add(alertOut(a, names.computeIfAbsent(a.getStudentId(), this::userName)));
        }
        return out;
    }

    // ══════════════════════════ 聚合分析 ══════════════════════════

    public Map<String, Object> analytics(Integer days, Integer topN) {
        int span = clamp(days, 30, 1, 365);
        int top = clamp(topN, 40, 1, 200);
        List<AIDialogSummary> rows = alertMapper.selectList(new LambdaQueryWrapper<>());

        Map<String, Object> levelDist = new LinkedHashMap<>();
        levelDist.put("severe", 0);
        levelDist.put("moderate", 0);
        levelDist.put("mild", 0);
        levelDist.put("normal", 0);

        int intervened = 0;
        int following = 0;
        int closed = 0;
        int unresolved = 0;
        int highRisk = 0;
        for (AIDialogSummary row : rows) {
            String level = levelValue(row.getLevel());
            levelDist.put(level, (Integer) levelDist.get(level) + 1);
            if (row.getInterventionType() != null) {
                intervened++;
            }
            if (Boolean.TRUE.equals(row.getResolved())) {
                closed++;
            } else {
                unresolved++;
                if (row.getFollowUpDate() != null) {
                    following++;
                }
                if ("severe".equals(level)) {
                    highRisk++;
                }
            }
        }
        Map<String, Object> stage = new LinkedHashMap<>();
        stage.put("found", rows.size());
        stage.put("intervened", intervened);
        stage.put("following", following);
        stage.put("closed", closed);

        // 趋势：以本地日期为锚，近 days 天逐日计数（补齐 0 值）
        LocalDate today = LocalDate.now();
        LocalDate start = today.minusDays(span - 1L);
        Map<LocalDate, Integer> buckets = new HashMap<>();
        for (AIDialogSummary row : rows) {
            if (row.getCreatedAt() == null) {
                continue;
            }
            LocalDate d = row.getCreatedAt().toLocalDate();
            if (!d.isBefore(start) && !d.isAfter(today)) {
                buckets.merge(d, 1, Integer::sum);
            }
        }
        List<Map<String, Object>> trend = new ArrayList<>();
        for (int i = 0; i < span; i++) {
            LocalDate d = start.plusDays(i);
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("day", d.format(DAY_MONTH));
            point.put("count", buckets.getOrDefault(d, 0));
            trend.add(point);
        }

        // 时限：未闭环按创建时间计算 SLA 滞留时长
        LocalDateTime now = utcNow();
        List<AIDialogSummary> slaRows = new ArrayList<>();
        int overdue = 0;
        int dueSoon = 0;
        for (AIDialogSummary row : rows) {
            if (Boolean.TRUE.equals(row.getResolved()) || row.getCreatedAt() == null) {
                continue;
            }
            double hours = Duration.between(row.getCreatedAt(), now).getSeconds() / 3600.0;
            if (hours > SLA_OVERDUE_HOURS) {
                slaRows.add(row);
                overdue++;
            } else if (hours >= SLA_DUE_SOON_HOURS) {
                slaRows.add(row);
                dueSoon++;
            }
        }
        slaRows.sort(Comparator.comparing(AIDialogSummary::getCreatedAt));
        List<Map<String, Object>> items = new ArrayList<>();
        Map<Integer, String> names = new HashMap<>();
        for (AIDialogSummary row : slaRows.subList(0, Math.min(SLA_ITEM_LIMIT, slaRows.size()))) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.getId());
            item.put("student_name", names.computeIfAbsent(row.getStudentId(), this::userName));
            item.put("summary", row.getSummary() == null ? "" : row.getSummary());
            item.put("created_at", row.getCreatedAt() == null ? "" : row.getCreatedAt().format(ISO));
            items.add(item);
        }
        Map<String, Object> sla = new LinkedHashMap<>();
        sla.put("overdue", overdue);
        sla.put("due_soon", dueSoon);
        sla.put("items", items);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("level_dist", levelDist);
        out.put("stage", stage);
        out.put("trend", trend);
        out.put("keywords", keywords(rows, top));
        out.put("sla", sla);
        out.put("total", rows.size());
        out.put("unresolved", unresolved);
        out.put("high_risk", highRisk);
        return out;
    }

    /** jieba 分词 + 停用词 + 相邻双词组合，口径与 Python _crisis_keywords 一致。 */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> keywords(List<AIDialogSummary> rows, int topN) {
        List<String> pieces = new ArrayList<>();
        for (AIDialogSummary row : rows) {
            if (row.getKeywordsMatched() != null && !row.getKeywordsMatched().isEmpty()) {
                pieces.add(row.getKeywordsMatched());
            }
            if (row.getSummary() != null && !row.getSummary().isEmpty()) {
                pieces.add(row.getSummary());
            }
        }
        String fullText = String.join("\n", pieces);
        if (fullText.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        try {
            for (String token : segmenter.sentenceProcess(fullText)) {
                String w = token == null ? "" : token.trim();
                if (w.isEmpty()) {
                    continue;
                }
                if (SINGLE_ASCII.matcher(w).matches()) {
                    continue;
                }
                if (w.length() < 2 && !SINGLE_HAN.matcher(w).matches()) {
                    continue;
                }
                if (STOPWORDS.contains(w)) {
                    continue;
                }
                if (!HAS_WORD_CHAR.matcher(w).find()) {
                    continue;
                }
                if (DIGIT_PUNCT_ONLY.matcher(w).matches()) {
                    continue;
                }
                tokens.add(w);
            }
        } catch (Throwable ex) {
            log.warn("分词失败，跳过词云: {}", ex.getMessage());
            return List.of();
        }

        Map<String, Integer> counter = new LinkedHashMap<>();
        for (String token : tokens) {
            counter.merge(token, 1, Integer::sum);
        }
        for (int i = 0; i < tokens.size() - 1; i++) {
            String left = tokens.get(i);
            String right = tokens.get(i + 1);
            if (left.length() >= 2 && right.length() >= 2) {
                counter.merge(left + right, 1, Integer::sum);
            }
        }

        // Counter.most_common：按次数降序，次数相同保持首次出现顺序
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(counter.entrySet());
        entries.sort((a, b) -> b.getValue().compareTo(a.getValue()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : entries.subList(0, Math.min(topN, entries.size()))) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("word", entry.getKey());
            item.put("count", entry.getValue());
            out.add(item);
        }
        return out;
    }

    // ══════════════════════════ 智能研判 ══════════════════════════

    @SuppressWarnings("unchecked")
    private String insightFacts(Map<String, Object> data, int days) {
        List<Map<String, Object>> trend = (List<Map<String, Object>>) data.get("trend");
        int recent7 = 0;
        for (Map<String, Object> p : trend.subList(Math.max(0, trend.size() - 7), trend.size())) {
            recent7 += (Integer) p.get("count");
        }
        Map<String, Object> stage = (Map<String, Object>) data.get("stage");
        int total = (Integer) data.get("total");
        int closeRate = total == 0 ? 0 : Math.round((Integer) stage.get("closed") * 100f / total);
        List<Map<String, Object>> kws = (List<Map<String, Object>>) data.get("keywords");
        StringBuilder topKw = new StringBuilder();
        for (Map<String, Object> k : kws.subList(0, Math.min(6, kws.size()))) {
            if (topKw.length() > 0) {
                topKw.append("、");
            }
            topKw.append(k.get("word")).append("(").append(k.get("count")).append(")");
        }
        Map<String, Object> dist = (Map<String, Object>) data.get("level_dist");
        Map<String, Object> sla = (Map<String, Object>) data.get("sla");
        return "趋势区间：近 " + days + " 天\n"
                + "预警总数（全量口径，不是近 " + days + " 天）" + total + "，未闭环 " + data.get("unresolved")
                + "，其中高危未闭环 " + data.get("high_risk") + "\n"
                + "等级分布：高危 " + dist.get("severe") + "，中度 " + dist.get("moderate")
                + "，轻度 " + dist.get("mild") + "，正常 " + dist.get("normal") + "\n"
                + "处置阶段：发现 " + stage.get("found") + "，已干预 " + stage.get("intervened")
                + "，随访中 " + stage.get("following") + "，已闭环 " + stage.get("closed")
                + "（闭环率 " + closeRate + "%）\n"
                + "处置时限：超过 24 小时未办结 " + sla.get("overdue") + " 条，12~24 小时临期 "
                + sla.get("due_soon") + " 条\n"
                + "近 7 天新增预警 " + recent7 + " 条\n"
                + "高频敏感词：" + (topKw.length() == 0 ? "无" : topKw.toString());
    }

    private String insightPrompt(Map<String, Object> data, int days) {
        return "你是高校辅导员心理预警工作台的研判助手。请只依据下面的统计结果，"
                + "输出一段态势研判和今天就能执行的处置建议。\n\n"
                + insightFacts(data, days) + "\n\n"
                + "要求：\n"
                + "1. 只能使用上面的数字与词条，不得编造学生姓名、事件或数据；"
                + "描述预警总数时用全量口径，只有趋势可以写「近 " + days + " 天」；\n"
                + "2. summary 为 60~100 字的态势判断，点出风险集中点与当前处置压力"
                + "（如高危未闭环、超时积压、近期趋势），并给出总体判断；\n"
                + "3. advice 给 2~3 条当日可执行的处置建议，每条不超过 30 字，按优先级排序；\n"
                + "4. 语气专业克制，不做医学诊断，不夸大风险；\n"
                + "5. 只输出 JSON，不要代码块与解释："
                + "{\"summary\": \"…\", \"advice\": [\"…\", \"…\"]}";
    }

    @SuppressWarnings("unchecked")
    private List<Object> parseInsight(String text) {
        String raw = text == null ? "" : text.strip();
        if (raw.isEmpty()) {
            return null;
        }
        int left = raw.indexOf('{');
        int right = raw.lastIndexOf('}');
        if (left != -1 && right > left) {
            raw = raw.substring(left, right + 1);
        }
        Map<String, Object> obj = LlmChatService.parseJsonLoose(raw);
        if (obj == null) {
            return null;
        }
        String summary = obj.get("summary") == null ? "" : String.valueOf(obj.get("summary")).strip();
        List<String> advice = new ArrayList<>();
        Object rawAdvice = obj.get("advice");
        if (rawAdvice instanceof List<?> list) {
            for (Object item : list) {
                String s = item == null ? "" : String.valueOf(item).strip();
                if (!s.isEmpty()) {
                    advice.add(s);
                }
            }
        }
        if (summary.length() < 8 || advice.isEmpty()) {
            return null;
        }
        return List.of(summary.substring(0, Math.min(240, summary.length())),
                advice.subList(0, Math.min(3, advice.size())));
    }

    private Map<String, Object> ruleInsight(Map<String, Object> data) {
        String now = nowIsoMicros();
        int total = (Integer) data.get("total");
        Map<String, Object> out = new LinkedHashMap<>();
        if (total <= 0) {
            out.put("summary", "暂未发现预警记录，整体风险平稳，保持日常观察即可。");
            out.put("advice", List.of(
                    "留意近期情绪波动较大的学生，发现异常及时登记预警。",
                    "对已闭环学生保持每周一次的回访，确认状态稳定。"));
            out.put("source", "rule");
            out.put("generated_at", now);
            return out;
        }
        int unresolved = (Integer) data.get("unresolved");
        int highRisk = (Integer) data.get("high_risk");
        Map<String, Object> sla = (Map<String, Object>) data.get("sla");
        int overdue = (Integer) sla.get("overdue");
        int dueSoon = (Integer) sla.get("due_soon");

        List<String> parts = new ArrayList<>();
        parts.add("当前共 " + total + " 条预警，未闭环 " + unresolved + " 条");
        if (highRisk > 0) {
            parts.add("高危未闭环 " + highRisk + " 条");
        }
        if (overdue > 0) {
            parts.add("超 24 小时未办结 " + overdue + " 条");
        }
        if (dueSoon > 0) {
            parts.add("临期 " + dueSoon + " 条");
        }
        String summary = String.join("，", parts) + "。";
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> kws = (List<Map<String, Object>>) data.get("keywords");
        List<Map<String, Object>> topKw = kws.subList(0, Math.min(3, kws.size()));
        if (!topKw.isEmpty()) {
            List<String> words = new ArrayList<>();
            for (Map<String, Object> k : topKw) {
                words.add(String.valueOf(k.get("word")));
            }
            summary += "高频信号集中在「" + String.join("、", words) + "」。";
        }

        List<String> advice = new ArrayList<>();
        if (highRisk > 0) {
            advice.add("优先面谈 " + highRisk + " 名高危学生，今日完成干预登记。");
        }
        if (overdue > 0) {
            advice.add(overdue + " 条预警已超 24 小时，今日补齐处置记录。");
        }
        if (dueSoon > 0) {
            advice.add(dueSoon + " 条预警将在 12~24 小时到期，提前安排跟进。");
        }
        if (advice.size() < 2 && unresolved > 0) {
            int rest = Math.max(unresolved - highRisk, 0);
            if (rest > 0) {
                advice.add("其余 " + rest + " 条未闭环预警分批安排谈话，避免积压。");
            }
        }
        if (advice.size() < 2) {
            advice.add("保持与班级心理委员的联系，持续收集新的情绪信号。");
        }
        out.put("summary", summary.substring(0, Math.min(240, summary.length())));
        out.put("advice", advice.subList(0, Math.min(3, advice.size())));
        out.put("source", "rule");
        out.put("generated_at", now);
        return out;
    }

    public Map<String, Object> insight(Integer days) {
        int span = clamp(days, 30, 1, 365);
        Map<String, Object> data = analytics(span, 40);
        Map<String, Object> fallback = ruleInsight(data);
        if ((Integer) data.get("total") <= 0) {
            return fallback;
        }
        try {
            List<Object> parsed = parseInsight(llmChatService.complete(insightPrompt(data, span), 0.3, 700));
            if (parsed == null) {
                return fallback;
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("summary", parsed.get(0));
            out.put("advice", parsed.get(1));
            out.put("source", "ai");
            out.put("generated_at", nowIsoMicros());
            return out;
        } catch (Exception ex) {
            log.warn("危机智能分析生成失败，使用规则化研判: {}", ex.getMessage());
            return fallback;
        }
    }

    /** 近 5 次预警趋势：worsening / improving / stable。 */
    public String crisisTrend(int studentId) {
        List<AIDialogSummary> rows = alertMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getStudentId, studentId)
                .orderByDesc(AIDialogSummary::getCreatedAt)
                .last("LIMIT 5"));
        if (rows.size() < 2) {
            return "stable";
        }
        Map<String, Integer> risk = Map.of("normal", 0, "mild", 1, "moderate", 2, "severe", 3);
        List<Integer> levels = new ArrayList<>();
        for (AIDialogSummary row : rows) {
            levels.add(risk.getOrDefault(levelValue(row.getLevel()), 0));
        }
        boolean desc = true;
        boolean asc = true;
        for (int i = 1; i < levels.size(); i++) {
            if (levels.get(i) > levels.get(i - 1)) {
                desc = false;
            }
            if (levels.get(i) < levels.get(i - 1)) {
                asc = false;
            }
        }
        if (desc) {
            return "worsening";
        }
        if (asc) {
            return "improving";
        }
        return "stable";
    }

    // ══════════════════════════ 处置建议 ══════════════════════════

    public AIDialogSummary requireAlert(int alertId) {
        AIDialogSummary alert = alertMapper.selectById(alertId);
        if (alert == null) {
            throw BizException.notFound("预警记录不存在");
        }
        return alert;
    }

    private Map<String, Object> ruleAdvice(AIDialogSummary alert, String trend) {
        String level = levelValue(alert.getLevel());
        Map<String, Object> out = new LinkedHashMap<>();
        if ("severe".equals(level)) {
            out.put("scheme", "转介心理咨询");
            out.put("steps", new ArrayList<>(List.of(
                    "24 小时内完成一次面对面谈话，确认当前安全状态",
                    "联系学校心理中心进行专业评估与转介",
                    "告知监护人，约定共同关注方案")));
            out.put("rationale", "高危预警按规程须当日面谈并转介专业评估；趋势为 " + trend);
            out.put("taboo", List.of("避免追问细节或评判", "不独自承诺保密", "避免刺激性话题"));
            return out;
        }
        if ("moderate".equals(level)) {
            out.put("scheme", "谈话");
            out.put("steps", new ArrayList<>(List.of(
                    "48 小时内安排一次谈心谈话，了解近况与压力源",
                    "设置 7 天内随访，观察情绪变化",
                    "必要时联系心理中心咨询")));
            out.put("rationale", "中度预警需在两日内建立联系并持续随访；趋势为 " + trend);
            out.put("taboo", List.of("避免追问学业压力", "多倾听少建议"));
            return out;
        }
        out.put("scheme", "谈话");
        out.put("steps", new ArrayList<>(List.of(
                "本周内安排一次轻松场合的交流",
                "保持每周观察，登记情绪台账变化")));
        out.put("rationale", "轻度预警以观察和日常关怀为主；趋势为 " + trend);
        out.put("taboo", List.of("避免过度关注造成压力"));
        return out;
    }

    private String advicePrompt(String facts) {
        return "你是高校辅导员的心理危机处置助手。只依据下面的事实清单，为这条预警给出处置建议。\n\n"
                + facts + "\n"
                + "要求：\n"
                + "1. 只能使用事实清单中的信息，不得编造；\n"
                + "2. scheme 从「谈话 / 转介心理咨询 / 约谈家长 / 建议休养观察」中选一个；\n"
                + "3. steps 给 2~4 步当日可执行动作，每步不超过 25 字；\n"
                + "4. rationale 60 字以内说明推荐理由；\n"
                + "5. taboo 给 2~3 条沟通禁忌，每条不超过 15 字；\n"
                + "6. 语气专业克制，不做医学诊断；\n"
                + "7. 只输出 JSON：{\"scheme\": \"…\", \"steps\": [\"…\"], \"rationale\": \"…\", \"taboo\": [\"…\"]}";
    }

    private String adviceFacts(AIDialogSummary alert) {
        String studentName = userName(alert.getStudentId());
        if (studentName.isEmpty()) {
            studentName = "未知";
        }
        List<AIDialogSummary> history = alertMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getStudentId, alert.getStudentId())
                .orderByDesc(AIDialogSummary::getCreatedAt)
                .last("LIMIT 10"));
        List<String> pastInterventions = new ArrayList<>();
        Map<String, Integer> levelCounts = new HashMap<>();
        for (AIDialogSummary h : history) {
            levelCounts.merge(levelValue(h.getLevel()), 1, Integer::sum);
            if (h.getInterventionType() != null && !h.getId().equals(alert.getId())) {
                pastInterventions.add((h.getCreatedAt() == null ? "?" : h.getCreatedAt().format(DAY_MONTH))
                        + " " + interventionLabel(h.getInterventionType())
                        + (Boolean.TRUE.equals(h.getResolved()) ? "（已闭环）" : "（未闭环）"));
            }
        }
        String trend = crisisTrend(alert.getStudentId());
        String keywords = alert.getKeywordsMatched() == null ? ""
                : alert.getKeywordsMatched().replace(",", "、");
        String summary = alert.getSummary() == null ? "" : alert.getSummary();
        if (summary.length() > 150) {
            summary = summary.substring(0, 150);
        }
        return "学生：" + studentName + "（历史预警 " + history.size() + " 条，其中高危 "
                + levelCounts.getOrDefault("severe", 0) + "、中度 " + levelCounts.getOrDefault("moderate", 0) + "）\n"
                + "本条预警：等级 " + LEVEL_LABEL.getOrDefault(levelValue(alert.getLevel()), levelValue(alert.getLevel()))
                + "，触发信号：" + (keywords.isEmpty() ? "未记录" : keywords) + "\n"
                + "脱敏摘要：" + summary + "\n"
                + "近 5 次预警趋势：" + trend + "（worsening=恶化/improving=好转/stable=平稳）\n"
                + "既往干预：" + (pastInterventions.isEmpty() ? "无"
                : String.join("；", pastInterventions.subList(0, Math.min(5, pastInterventions.size())))) + "\n";
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseAdvice(String text) {
        String raw = text == null ? "" : text.strip();
        int left = raw.indexOf('{');
        int right = raw.lastIndexOf('}');
        if (left == -1 || right <= left) {
            return null;
        }
        Map<String, Object> obj = LlmChatService.parseJsonLoose(raw.substring(left, right + 1));
        if (obj == null) {
            return null;
        }
        String scheme = obj.get("scheme") == null ? "" : String.valueOf(obj.get("scheme")).strip();
        List<String> steps = new ArrayList<>();
        if (obj.get("steps") instanceof List<?> list) {
            for (Object item : list) {
                String s = item == null ? "" : String.valueOf(item).strip();
                if (!s.isEmpty() && steps.size() < 4) {
                    steps.add(s);
                }
            }
        }
        String rationale = obj.get("rationale") == null ? "" : String.valueOf(obj.get("rationale")).strip();
        if (rationale.length() > 200) {
            rationale = rationale.substring(0, 200);
        }
        List<String> taboo = new ArrayList<>();
        if (obj.get("taboo") instanceof List<?> list) {
            for (Object item : list) {
                String s = item == null ? "" : String.valueOf(item).strip();
                if (!s.isEmpty() && taboo.size() < 3) {
                    taboo.add(s);
                }
            }
        }
        if (scheme.isEmpty() || steps.isEmpty() || rationale.isEmpty()) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scheme", scheme);
        out.put("steps", steps);
        out.put("rationale", rationale);
        out.put("taboo", taboo);
        return out;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> advice(User user, int alertId) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅教师可查看");
        }
        AIDialogSummary alert = requireAlert(alertId);
        String trend = crisisTrend(alert.getStudentId());
        Map<String, Object> fallback = ruleAdvice(alert, trend);
        String level = levelValue(alert.getLevel());
        if ("severe".equals(level)) {
            List<String> steps = (List<String>) fallback.get("steps");
            if (steps.stream().noneMatch(s -> s.contains("24 小时"))) {
                steps.add(0, "24 小时内完成面对面谈话");
            }
        }
        try {
            Map<String, Object> parsed = parseAdvice(
                    llmChatService.complete(advicePrompt(adviceFacts(alert)), 0.3, 500));
            if (parsed == null) {
                fallback.put("source", "rule");
                fallback.put("generated_at", nowIsoMicros());
                return fallback;
            }
            if ("severe".equals(level)) {
                List<String> steps = (List<String>) parsed.get("steps");
                if (steps.stream().noneMatch(s -> s.contains("24 小时"))) {
                    steps.add(0, "24 小时内完成面对面谈话");
                }
            }
            parsed.put("source", "ai");
            parsed.put("generated_at", nowIsoMicros());
            return parsed;
        } catch (Exception ex) {
            log.warn("处置建议生成失败，使用规则化建议 alert={}: {}", alertId, ex.getMessage());
            fallback.put("source", "rule");
            fallback.put("generated_at", nowIsoMicros());
            return fallback;
        }
    }

    // ══════════════════════════ 干预记录 / 闭环 ══════════════════════════

    private void requireOperable(User user, AIDialogSummary alert) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("无权操作该预警");
        }
    }

    public List<Map<String, Object>> interventions(User user, int alertId) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅教师可查看");
        }
        AIDialogSummary alert = requireAlert(alertId);
        requireOperable(user, alert);
        List<Map<String, Object>> out = new ArrayList<>();
        for (CrisisIntervention r : interventionMapper.selectList(new LambdaQueryWrapper<CrisisIntervention>()
                .eq(CrisisIntervention::getAlertId, alertId)
                .orderByDesc(CrisisIntervention::getCreatedAt))) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", r.getId());
            item.put("alert_id", r.getAlertId());
            item.put("teacher_id", r.getTeacherId());
            item.put("intervention_type", r.getInterventionType() == null ? ""
                    : interventionLabel(r.getInterventionType()));
            item.put("note", r.getNote() == null ? "" : r.getNote());
            item.put("follow_up_date", r.getFollowUpDate() == null ? null : r.getFollowUpDate().toString());
            item.put("created_at", r.getCreatedAt() == null ? "" : r.getCreatedAt().format(ISO));
            out.add(item);
        }
        return out;
    }

    @Transactional
    public Map<String, Object> resolve(User user, int alertId, Boolean resolved) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅教师可操作");
        }
        AIDialogSummary alert = requireAlert(alertId);
        requireOperable(user, alert);
        boolean target = !Boolean.FALSE.equals(resolved);
        if (target) {
            Long count = interventionMapper.selectCount(new LambdaQueryWrapper<CrisisIntervention>()
                    .eq(CrisisIntervention::getAlertId, alertId));
            boolean hasIntervention = count != null && count > 0;
            if (!hasIntervention && alert.getInterventionType() == null) {
                throw BizException.badRequest("请先登记干预记录再闭环");
            }
            alert.setResolved(true);
            alert.setResolvedBy(user.getId());
            alert.setResolvedAt(utcNow());
        } else {
            alert.setResolved(false);
            alert.setResolvedBy(null);
            alert.setResolvedAt(null);
        }
        // MyBatis-Plus updateById 忽略 null 字段，恢复待办必须显式清空 resolved_by / resolved_at
        LambdaUpdateWrapper<AIDialogSummary> update = new LambdaUpdateWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getId, alert.getId())
                .set(AIDialogSummary::getResolved, alert.getResolved())
                .set(AIDialogSummary::getResolvedBy, alert.getResolvedBy())
                .set(AIDialogSummary::getResolvedAt, alert.getResolvedAt());
        alertMapper.update(null, update);
        syncCrisisTask(alert);
        if (target) {
            notifyStudentCare(alert);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已更新");
        return out;
    }

    @Transactional
    public Map<String, Object> intervene(User user, int alertId, Map<String, Object> body) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅教师可操作");
        }
        AIDialogSummary alert = requireAlert(alertId);
        requireOperable(user, alert);

        Object rawType = body == null ? null : body.get("intervention_type");
        String interventionType = interventionName(rawType == null ? "" : String.valueOf(rawType));
        String note = body.get("intervention_note") == null ? null : String.valueOf(body.get("intervention_note"));
        boolean resolved = body.get("resolved") == null || Boolean.TRUE.equals(body.get("resolved"));
        Object rawFollowUp = body.get("follow_up_date");
        LocalDate followUp = null;
        if (rawFollowUp != null && !String.valueOf(rawFollowUp).isEmpty()) {
            try {
                followUp = LocalDate.parse(String.valueOf(rawFollowUp));
            } catch (DateTimeParseException ex) {
                throw BizException.badRequest("follow_up_date 格式应为 YYYY-MM-DD");
            }
        }

        CrisisIntervention record = new CrisisIntervention();
        record.setAlertId(alert.getId());
        record.setTeacherId(user.getId());
        // crisis_interventions.intervention_type 列是中文枚举（谈话/约谈家长/...），不是英文枚举名
        record.setInterventionType(interventionLabel(interventionType));
        record.setNote(note);
        record.setFollowUpDate(followUp);
        // Python CrisisIntervention.created_at 是 naive UTC
        record.setCreatedAt(utcNow());
        interventionMapper.insert(record);

        alert.setInterventionType(interventionType);
        alert.setInterventionNote(note);
        alert.setFollowUpDate(followUp);
        alert.setResolved(resolved);
        if (resolved) {
            alert.setResolvedBy(user.getId());
            alert.setResolvedAt(utcNow());
        } else {
            alert.setResolvedBy(null);
            alert.setResolvedAt(null);
        }
        // 可空字段（note / follow_up_date / resolved_by / resolved_at）必须显式写 NULL
        LambdaUpdateWrapper<AIDialogSummary> update = new LambdaUpdateWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getId, alert.getId())
                .set(AIDialogSummary::getInterventionType, alert.getInterventionType())
                .set(AIDialogSummary::getInterventionNote, alert.getInterventionNote())
                .set(AIDialogSummary::getFollowUpDate, alert.getFollowUpDate())
                .set(AIDialogSummary::getResolved, alert.getResolved())
                .set(AIDialogSummary::getResolvedBy, alert.getResolvedBy())
                .set(AIDialogSummary::getResolvedAt, alert.getResolvedAt());
        alertMapper.update(null, update);
        syncCrisisTask(alert);
        notifyStudentCare(alert);

        // 家校沟通挂接点（A9）：约谈家长时同步生成沟通台账，失败不阻断主流程
        if ("PARENT_MEETING".equals(interventionType)) {
            try {
                guardianService.createLog(user.getId(), alert.getStudentId(),
                        note == null || note.isEmpty() ? "危机干预约谈家长" : note,
                        null, "crisis", "note", false);
            } catch (Exception ex) {
                log.warn("危机约谈台账生成失败 alert={}: {}", alertId, ex.getMessage());
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "干预记录已保存");
        return out;
    }

    /** 把危机状态同步到对应教师任务：闭环办结，重开恢复 pending。 */
    public void syncCrisisTask(AIDialogSummary alert) {
        try {
            List<TeacherTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<TeacherTask>()
                    .eq(TeacherTask::getSourceType, "ALERT")
                    .eq(TeacherTask::getStudentId, alert.getStudentId())
                    .and(w -> w.eq(TeacherTask::getSourceId, alert.getId())
                            .or().eq(TeacherTask::getRuleCode, "crisis_open")));
            LocalDateTime now = utcNow();
            for (TeacherTask task : tasks) {
                LambdaUpdateWrapper<TeacherTask> update = new LambdaUpdateWrapper<TeacherTask>()
                        .eq(TeacherTask::getId, task.getId());
                boolean changed = false;
                if (Boolean.TRUE.equals(alert.getResolved())) {
                    update.set(TeacherTask::getStatus, "DONE").set(TeacherTask::getDoneAt, now);
                    changed = true;
                } else if ("DONE".equalsIgnoreCase(task.getStatus())) {
                    // 恢复待办必须显式清空 done_at
                    update.set(TeacherTask::getStatus, "PENDING").set(TeacherTask::getDoneAt, null);
                    changed = true;
                }
                if (!changed) {
                    continue;
                }
                update.set(TeacherTask::getUpdatedAt, LocalDateTime.now().withNano(0));
                taskMapper.update(null, update);
            }
        } catch (Exception ex) {
            log.warn("危机任务状态同步失败 alert={}: {}", alert.getId(), ex.getMessage());
        }
    }

    /** 给被关注学生发一条脱敏关怀提醒（按 alert 去重）。 */
    public void notifyStudentCare(AIDialogSummary alert) {
        String title = "老师想关心你一下";
        Long exists = notificationMapperCount(alert.getStudentId(), alert.getId(), title);
        if (exists != null && exists > 0) {
            return;
        }
        try {
            notificationService.sendNotification(alert.getStudentId(), title,
                    "最近如果觉得压力有点大，记得照顾好自己。有需要可以随时联系老师，或到「我的关怀」看看。",
                    "SYSTEM", "/student/care", alert.getId(), null, NotificationService.LEVEL_NORMAL);
        } catch (Exception ex) {
            log.debug("学生关怀提醒发送失败 alert={}", alert.getId());
        }
    }

    private final com.mian02.campus.module.message.mapper.NotificationMapper notificationMapper;

    private Long notificationMapperCount(int studentId, Integer alertId, String title) {
        return notificationMapper.selectCount(
                new LambdaQueryWrapper<com.mian02.campus.module.message.entity.Notification>()
                        .eq(com.mian02.campus.module.message.entity.Notification::getUserId, studentId)
                        .eq(com.mian02.campus.module.message.entity.Notification::getRelatedId, alertId)
                        .eq(com.mian02.campus.module.message.entity.Notification::getTitle, title));
    }

    // ══════════════════════════ 导出 / 月报 ══════════════════════════

    private String signalCategory(String keywordsMatched) {
        if (keywordsMatched == null || keywordsMatched.isBlank()) {
            return "情绪信号";
        }
        List<String> kws = new ArrayList<>();
        for (String piece : keywordsMatched.split(",")) {
            if (!piece.trim().isEmpty()) {
                kws.add(piece.trim());
            }
        }
        for (String[] category : SIGNAL_CATEGORY) {
            for (int i = 1; i < category.length; i++) {
                String word = category[i];
                for (String kw : kws) {
                    if (kw.contains(word) || word.contains(kw)) {
                        return category[0];
                    }
                }
            }
        }
        return "情绪信号";
    }

    private Map<String, Object> exportRow(AIDialogSummary a) {
        String studentName = userName(a.getStudentId());
        String resolver = a.getResolvedBy() == null ? "" : userName(a.getResolvedBy());
        String summary = a.getSummary() == null ? "" : a.getSummary();
        if (summary.length() > 120) {
            summary = summary.substring(0, 120);
        }
        String note = a.getInterventionNote() == null ? "" : a.getInterventionNote();
        if (note.length() > 120) {
            note = note.substring(0, 120);
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("student_name", studentName);
        row.put("date", a.getCreatedAt() == null ? "" : a.getCreatedAt().format(MINUTE));
        row.put("signal_category", signalCategory(a.getKeywordsMatched()));
        row.put("level", LEVEL_LABEL.getOrDefault(levelValue(a.getLevel()), "正常"));
        row.put("summary", summary);
        row.put("intervention", a.getInterventionType() == null ? "未登记" : interventionLabel(a.getInterventionType()));
        row.put("intervention_note", note);
        row.put("follow_up_date", a.getFollowUpDate() == null ? "" : a.getFollowUpDate().toString());
        row.put("resolved", Boolean.TRUE.equals(a.getResolved()) ? "已闭环" : "未闭环");
        row.put("resolved_at", a.getResolvedAt() == null ? "" : a.getResolvedAt().format(MINUTE));
        row.put("resolver", resolver);
        return row;
    }

    public static class ExportFile {
        public final String filename;
        public final byte[] content;

        public ExportFile(String filename, byte[] content) {
            this.filename = filename;
            this.content = content;
        }
    }

    public ExportFile exportArchive(User user, int studentId, String start, String end, String level,
                                    String interventionType, Boolean resolved) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅教师可导出");
        }
        User student = userMapper.selectById(studentId);
        if (student == null) {
            throw BizException.notFound("学生不存在");
        }
        LambdaQueryWrapper<AIDialogSummary> wrapper = new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getStudentId, studentId);
        if (start != null && !start.isEmpty()) {
            try {
                wrapper.ge(AIDialogSummary::getCreatedAt, parseFlexDate(start).atStartOfDay());
            } catch (DateTimeParseException ex) {
                throw BizException.badRequest("start 格式应为 YYYY-MM-DD");
            }
        }
        if (end != null && !end.isEmpty()) {
            try {
                wrapper.lt(AIDialogSummary::getCreatedAt, parseFlexDate(end).plusDays(1).atStartOfDay());
            } catch (DateTimeParseException ex) {
                throw BizException.badRequest("end 格式应为 YYYY-MM-DD");
            }
        }
        if (level != null && !level.isEmpty()) {
            // Python CrisisLevel(level) 只接受小写枚举值，大写会 400
            if (!Set.of("severe", "moderate", "mild", "normal").contains(level)) {
                throw BizException.badRequest("无效等级: " + level);
            }
            wrapper.eq(AIDialogSummary::getLevel, level.toUpperCase(Locale.ROOT));
        }
        if (interventionType != null && !interventionType.isEmpty()) {
            wrapper.eq(AIDialogSummary::getInterventionType, interventionName(interventionType));
        }
        if (resolved != null) {
            wrapper.eq(AIDialogSummary::getResolved, resolved);
        }
        wrapper.orderByAsc(AIDialogSummary::getCreatedAt);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (AIDialogSummary a : alertMapper.selectList(wrapper)) {
            rows.add(exportRow(a));
        }
        log.info("[AUDIT][crisis-export] teacher={} student={} rows={} range={}~{} level={} intervention={} resolved={}",
                user.getId(), studentId, rows.size(), start, end, level, interventionType, resolved);

        byte[] body = buildXlsx(rows);
        String filename = "crisis-archive-" + (student.getName() == null || student.getName().isEmpty()
                ? String.valueOf(studentId) : student.getName()) + ".xlsx";
        return new ExportFile(filename, body);
    }

    private byte[] buildXlsx(List<Map<String, Object>> rows) {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("干预档案");
            Row header = sheet.createRow(0);
            for (int i = 0; i < EXPORT_HEADERS.length; i++) {
                header.createCell(i).setCellValue(EXPORT_HEADERS[i]);
            }
            int rowIndex = 1;
            for (Map<String, Object> data : rows) {
                Row row = sheet.createRow(rowIndex++);
                for (int i = 0; i < EXPORT_KEYS.length; i++) {
                    Object value = data.get(EXPORT_KEYS[i]);
                    Cell cell = row.createCell(i);
                    if (value == null) {
                        continue;
                    }
                    if (value instanceof Number number) {
                        cell.setCellValue(number.doubleValue());
                    } else {
                        String text = String.valueOf(value);
                        // 空串与 Python openpyxl 写入后读回 None 的口径对齐：留空白单元格
                        if (!text.isEmpty()) {
                            cell.setCellValue(text);
                        }
                    }
                }
            }
            // 空行 + 汇总行
            rowIndex++;
            Row summary = sheet.createRow(rowIndex);
            int severe = 0;
            int moderate = 0;
            int closed = 0;
            for (Map<String, Object> data : rows) {
                if ("高危".equals(data.get("level"))) {
                    severe++;
                }
                if ("中度".equals(data.get("level"))) {
                    moderate++;
                }
                if ("已闭环".equals(data.get("resolved"))) {
                    closed++;
                }
            }
            summary.createCell(0).setCellValue("汇总：共");
            summary.createCell(1).setCellValue(rows.size());
            summary.createCell(2).setCellValue("条");
            summary.createCell(3).setCellValue("高危 " + severe);
            summary.createCell(4).setCellValue("中度 " + moderate);
            summary.createCell(5).setCellValue("已闭环 " + closed);
            for (int i = 0; i < EXPORT_WIDTHS.length; i++) {
                sheet.setColumnWidth(i, EXPORT_WIDTHS[i] * 256);
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("导出 Excel 失败: " + ex.getMessage(), ex);
        }
    }

    public Map<String, Object> monthlyReport(User user, String month, Integer classGroupId, Integer days) {
        int span;
        if (month != null && !month.isEmpty()) {
            try {
                java.time.YearMonth ym = java.time.YearMonth.parse(month, DateTimeFormatter.ofPattern("uuuu-M"));
                long diff = Duration.between(ym.atDay(1).atStartOfDay(), utcNow()).toDays() + 1;
                span = (int) Math.max(1, diff);
            } catch (Exception ex) {
                throw BizException.badRequest("month 格式应为 YYYY-MM");
            }
        } else {
            span = clamp(days, 30, 1, Integer.MAX_VALUE);
        }
        Map<String, Object> data = analytics(span, 40);

        String targetMonth = (month == null || month.isEmpty()) ? LocalDate.now(ZoneOffset.UTC).format(MONTH) : month;
        List<Map<String, Object>> rows = new ArrayList<>();
        if (classGroupId != null) {
            List<Integer> studentIds = new ArrayList<>();
            for (User u : userMapper.selectList(new LambdaQueryWrapper<User>()
                    .eq(User::getClassGroupId, classGroupId))) {
                studentIds.add(u.getId());
            }
            if (!studentIds.isEmpty()) {
                for (AIDialogSummary a : alertMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                        .in(AIDialogSummary::getStudentId, studentIds))) {
                    if (a.getCreatedAt() != null && a.getCreatedAt().format(MONTH).equals(targetMonth)) {
                        rows.add(exportRow(a));
                    }
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("month", targetMonth);
        out.put("analytics", data);
        out.put("rows", rows);
        return out;
    }

    /** 与 Python strptime('%Y-%m-%d') 一致：允许月份/日期不补零。 */
    private static LocalDate parseFlexDate(String text) {
        return LocalDate.parse(text, DateTimeFormatter.ofPattern("uuuu-M-d"));
    }

    /** 供其它服务复用：把秒级时间格式化为 ISO（无 null 处理）。 */
    public static String formatIso(LocalDateTime value) {
        return value == null ? "" : value.format(ISO);
    }

    /** 供其它服务复用：URL 编码（等价 Python urllib.parse.quote，safe="/"）。 */
    public static String urlQuote(String text) {
        StringBuilder sb = new StringBuilder();
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~' || c == '/') {
                sb.append((char) c);
            } else {
                sb.append('%').append(String.format("%02X", c));
            }
        }
        return sb.toString();
    }

    /** 供其它服务复用：干预类型中文标签。 */
    public static String interventionLabelOf(String stored) {
        return interventionLabel(stored);
    }

    /** 供其它服务复用：等级中文标签。 */
    public static String levelLabelOf(String stored) {
        return LEVEL_LABEL.getOrDefault(levelValue(stored), "正常");
    }
}
