package com.mian02.campus.module.care.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.entity.CareEvent;
import com.mian02.campus.module.care.entity.CrisisIntervention;
import com.mian02.campus.module.care.entity.EmotionRecord;
import com.mian02.campus.module.care.entity.ProactiveAction;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.care.mapper.CareEventMapper;
import com.mian02.campus.module.care.mapper.CrisisInterventionMapper;
import com.mian02.campus.module.care.mapper.EmotionRecordMapper;
import com.mian02.campus.module.care.mapper.ProactiveActionMapper;
import com.mian02.campus.module.message.entity.Notification;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import com.mian02.campus.module.user.entity.StudentProfileSnapshot;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.StudentProfileSnapshotMapper;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 心理关怀台账（对应 Python app/api/care_psychology.py）。
 *
 * 数据来源：StudentProfileSnapshot / AIDialogSummary / CrisisIntervention /
 * PlanCheckin / EmotionRecord / CareEvent。
 * 输出字段与 Python 逐字段一致：风险分层（画像 + 未闭环预警取高）、处理阶段、
 * 打卡与最近情绪、处理进度五步链路。
 */
@Service
@RequiredArgsConstructor
public class CarePsychologyService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter MONTH_OUT = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter MONTH_IN = DateTimeFormatter.ofPattern("yyyy-M");

    public static final Map<String, String> LEVEL_LABEL = Map.of(
            "severe", "高危", "moderate", "中危", "mild", "轻度", "normal", "正常", "unassessed", "未评估");
    private static final Map<String, Integer> LEVEL_ORDER = Map.of(
            "severe", 0, "moderate", 1, "mild", 2, "normal", 3, "unassessed", 4);
    private static final Map<String, Integer> LEVEL_SCORE = Map.of(
            "severe", 80, "moderate", 60, "mild", 40, "normal", 0, "unassessed", 0);
    private static final Map<String, Integer> ALERT_LEVEL_ORDER = Map.of(
            "normal", 0, "mild", 1, "moderate", 2, "severe", 3);

    public static final Map<String, String> EMOTION_LABELS = Map.ofEntries(
            Map.entry("neutral", "平静"), Map.entry("happy", "开心"), Map.entry("sad", "难过"),
            Map.entry("angry", "生气"), Map.entry("fearful", "害怕"), Map.entry("disgusted", "厌恶"),
            Map.entry("surprised", "惊讶"), Map.entry("negative", "低落"), Map.entry("positive", "积极"));

    private static final Map<String, String> PROCESS_LABEL = Map.of(
            "pending_intervention", "待干预", "following", "跟进中", "follow_up_due", "待随访",
            "closed", "已闭环", "watch", "重点关注", "normal", "常规关注");
    private static final Map<String, Integer> STAGE_ORDER = Map.of(
            "pending_intervention", 0, "follow_up_due", 1, "following", 2,
            "watch", 3, "closed", 4, "normal", 5);

    /** InterventionType 枚举值：库里存枚举名，对外是中文枚举值（谈话 / 约谈家长 / 转介心理咨询 / 其他）。 */
    private static final Map<String, String> INTERVENTION_LABEL = Map.of(
            "TALK", "谈话", "PARENT_MEETING", "约谈家长",
            "PSYCHOLOGY_REFERRAL", "转介心理咨询", "OTHER", "其他");

    private final UserMapper userMapper;
    private final StudentProfileSnapshotMapper snapshotMapper;
    private final EmotionRecordMapper emotionMapper;
    private final PlanCheckinMapper checkinMapper;
    private final StudyPlanMapper planMapper;
    private final AIDialogSummaryMapper alertMapper;
    private final CrisisInterventionMapper interventionMapper;
    private final CareEventMapper careEventMapper;
    private final ProactiveActionMapper proactiveActionMapper;
    private final NotificationService notificationService;

    public record AiCarePayload(String instruction, String tone) {
    }

    // ==================== 基础工具 ====================

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).toLowerCase(Locale.ROOT);
    }

    private static String emotionLabel(String emotion) {
        return emotion == null ? null : EMOTION_LABELS.getOrDefault(emotion, emotion);
    }

    private static String interventionLabel(String name) {
        return name == null ? null : INTERVENTION_LABEL.getOrDefault(name, name);
    }

    /** Python round(x, 1)：对 double 的二进制精确值做 half-even。 */
    private static double round1(double value) {
        return new BigDecimal(value).setScale(1, RoundingMode.HALF_EVEN).doubleValue();
    }

    private static String levelFromRisk(Float score) {
        double value = score == null ? 0 : score.doubleValue();
        if (value >= 60) {
            return "severe";
        }
        if (value >= 40) {
            return "moderate";
        }
        if (value >= 20) {
            return "mild";
        }
        return "normal";
    }

    private static String maxLevel(String a, String b) {
        return ALERT_LEVEL_ORDER.getOrDefault(a, 0) >= ALERT_LEVEL_ORDER.getOrDefault(b, 0) ? a : b;
    }

    private static String alertLevel(AIDialogSummary alert) {
        return alert == null ? "normal" : lower(alert.getLevel());
    }

    private static String iso(LocalDateTime value) {
        return value == null ? null : value.format(ISO);
    }

    private static String weekdayZh(LocalDate date) {
        String[] names = {"一", "二", "三", "四", "五", "六", "日"};
        return names[date.getDayOfWeek().getValue() - 1];
    }

    private record MonthRange(String month, LocalDate start, LocalDate end) {
    }

    private MonthRange monthRange(String month) {
        int year;
        int mon;
        if (month != null && !month.isBlank()) {
            try {
                YearMonth ym = YearMonth.parse(month.trim(), MONTH_IN);
                year = ym.getYear();
                mon = ym.getMonthValue();
            } catch (DateTimeParseException e) {
                throw BizException.badRequest("月份格式应为 YYYY-MM");
            }
        } else {
            LocalDate today = LocalDate.now();
            year = today.getYear();
            mon = today.getMonthValue();
        }
        LocalDate start = LocalDate.of(year, mon, 1);
        return new MonthRange(String.format(Locale.ROOT, "%04d-%02d", year, mon), start,
                start.withDayOfMonth(start.lengthOfMonth()));
    }

    private static LocalDate toLocalDate(Object value) {
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate();
        }
        if (value instanceof java.util.Date date) {
            return new java.sql.Date(date.getTime()).toLocalDate();
        }
        if (value instanceof CharSequence text) {
            try {
                return LocalDate.parse(text.toString().substring(0, 10));
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }

    // ==================== 聚合 ====================

    private Map<Integer, StudentProfileSnapshot> latestSnapshots() {
        List<StudentProfileSnapshot> rows = snapshotMapper.selectList(
                new LambdaQueryWrapper<StudentProfileSnapshot>()
                        .orderByDesc(StudentProfileSnapshot::getSnapshotDate)
                        .orderByDesc(StudentProfileSnapshot::getId));
        Map<Integer, StudentProfileSnapshot> out = new HashMap<>();
        for (StudentProfileSnapshot row : rows) {
            out.putIfAbsent(row.getStudentId(), row);
        }
        return out;
    }

    private Map<Integer, EmotionRecord> latestEmotions() {
        List<EmotionRecord> rows = emotionMapper.selectList(new LambdaQueryWrapper<EmotionRecord>()
                .orderByDesc(EmotionRecord::getCreatedAt)
                .orderByDesc(EmotionRecord::getId));
        Map<Integer, EmotionRecord> out = new HashMap<>();
        for (EmotionRecord row : rows) {
            out.putIfAbsent(row.getUserId(), row);
        }
        return out;
    }

    private static final class CheckinStats {
        private final Map<Integer, Integer> last30 = new HashMap<>();
        private final Map<Integer, Integer> last7 = new HashMap<>();
        private final Map<Integer, LocalDate> latest = new HashMap<>();
    }

    private CheckinStats checkinStats(LocalDate today) {
        LocalDate since30 = today.minusDays(30);
        LocalDate since7 = today.minusDays(7);
        CheckinStats stats = new CheckinStats();
        List<PlanCheckin> rows = checkinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .ge(PlanCheckin::getCheckDate, since30));
        for (PlanCheckin row : rows) {
            Integer sid = row.getStudentId();
            if (sid == null || row.getCheckDate() == null) {
                continue;
            }
            stats.last30.merge(sid, 1, Integer::sum);
            if (!row.getCheckDate().isBefore(since7)) {
                stats.last7.merge(sid, 1, Integer::sum);
            }
        }
        QueryWrapper<PlanCheckin> latest = new QueryWrapper<>();
        latest.select("student_id", "MAX(check_date) AS last_date").groupBy("student_id");
        for (Map<String, Object> row : checkinMapper.selectMaps(latest)) {
            Object sid = row.get("student_id");
            LocalDate date = toLocalDate(row.get("last_date"));
            if (sid instanceof Number number && date != null) {
                stats.latest.put(number.intValue(), date);
            }
        }
        return stats;
    }

    private String processStage(AIDialogSummary alert, boolean hasIntervention, String riskLevel, LocalDate today) {
        if (alert != null && !Boolean.TRUE.equals(alert.getResolved())) {
            if (!hasIntervention && alert.getInterventionType() == null) {
                return "pending_intervention";
            }
            if (alert.getFollowUpDate() != null && !alert.getFollowUpDate().isAfter(today)) {
                return "follow_up_due";
            }
            return "following";
        }
        if (alert != null) {
            return "closed";
        }
        if ("severe".equals(riskLevel) || "moderate".equals(riskLevel)) {
            return "watch";
        }
        return "normal";
    }

    /** 心理台账总览行（overview 与导出、AI 关怀建议共用）。 */
    public List<Map<String, Object>> overviewRows() {
        LocalDate today = LocalDate.now();
        List<User> students = userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT"));
        Map<Integer, StudentProfileSnapshot> snapshots = latestSnapshots();
        Map<Integer, EmotionRecord> emotions = latestEmotions();
        CheckinStats stats = checkinStats(today);

        List<AIDialogSummary> alerts = alertMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .orderByDesc(AIDialogSummary::getCreatedAt));
        Map<Integer, AIDialogSummary> latestAlert = new HashMap<>();
        Map<Integer, List<AIDialogSummary>> unresolved = new HashMap<>();
        for (AIDialogSummary alert : alerts) {
            latestAlert.putIfAbsent(alert.getStudentId(), alert);
            if (!Boolean.TRUE.equals(alert.getResolved())) {
                unresolved.computeIfAbsent(alert.getStudentId(), key -> new ArrayList<>()).add(alert);
            }
        }

        Set<Integer> intervenedAlertIds = new LinkedHashSet<>();
        for (CrisisIntervention row : interventionMapper.selectList(null)) {
            if (row.getAlertId() != null) {
                intervenedAlertIds.add(row.getAlertId());
            }
        }

        Map<Integer, Integer> careOpen = new HashMap<>();
        for (CareEvent row : careEventMapper.selectList(new LambdaQueryWrapper<CareEvent>()
                .eq(CareEvent::getStatus, "PENDING")
                .isNotNull(CareEvent::getStudentId))) {
            careOpen.merge(row.getStudentId(), 1, Integer::sum);
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        for (User student : students) {
            StudentProfileSnapshot snapshot = snapshots.get(student.getId());
            AIDialogSummary alert = latestAlert.get(student.getId());
            List<AIDialogSummary> unresolvedList = unresolved.getOrDefault(student.getId(), List.of());
            String unresolvedLevel = "normal";
            for (AIDialogSummary item : unresolvedList) {
                unresolvedLevel = maxLevel(unresolvedLevel, alertLevel(item));
            }

            String profileLevel = snapshot == null ? "unassessed" : levelFromRisk(snapshot.getOverallRisk());
            String riskLevel = maxLevel(profileLevel, unresolvedLevel);
            double riskScore = Math.max(
                    snapshot == null || snapshot.getOverallRisk() == null ? 0 : snapshot.getOverallRisk().doubleValue(),
                    LEVEL_SCORE.getOrDefault(unresolvedLevel, 0));

            AIDialogSummary processAlert = unresolvedList.isEmpty() ? alert : unresolvedList.get(0);
            boolean hasIntervention = processAlert != null
                    && (processAlert.getInterventionType() != null
                    || intervenedAlertIds.contains(processAlert.getId()));
            String stage = processStage(processAlert, hasIntervention, riskLevel, today);
            EmotionRecord emotion = emotions.get(student.getId());

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("student_id", student.getId());
            row.put("name", student.getName());
            row.put("username", student.getUsername());
            row.put("class_name", student.getClassName() == null ? "" : student.getClassName());
            row.put("grade", student.getGrade() == null ? "" : student.getGrade());
            row.put("college", student.getCollege() == null ? "" : student.getCollege());
            row.put("risk_level", riskLevel);
            row.put("risk_label", LEVEL_LABEL.getOrDefault(riskLevel, riskLevel));
            row.put("risk_score", round1(riskScore));
            row.put("psychological_risk", snapshot == null || snapshot.getPsychologicalRisk() == null
                    ? 0.0 : round1(snapshot.getPsychologicalRisk().doubleValue()));
            row.put("overall_risk", snapshot == null || snapshot.getOverallRisk() == null
                    ? 0.0 : round1(snapshot.getOverallRisk().doubleValue()));
            row.put("snapshot_date", snapshot == null || snapshot.getSnapshotDate() == null
                    ? null : snapshot.getSnapshotDate().toString());
            row.put("alert_id", alert == null ? null : alert.getId());
            row.put("alert_level", alert == null ? null : alertLevel(alert));
            row.put("alert_summary", alert == null ? null : alert.getSummary());
            row.put("alert_created_at", alert == null ? null : iso(alert.getCreatedAt()));
            row.put("alert_resolved", alert == null ? null : Boolean.TRUE.equals(alert.getResolved()));
            row.put("intervention_type", alert == null || alert.getInterventionType() == null
                    ? null : interventionLabel(alert.getInterventionType()));
            row.put("intervention_note", alert == null ? null : alert.getInterventionNote());
            row.put("follow_up_date", alert == null || alert.getFollowUpDate() == null
                    ? null : alert.getFollowUpDate().toString());
            row.put("process_stage", stage);
            row.put("process_label", PROCESS_LABEL.getOrDefault(stage, stage));
            row.put("checkin_7d", stats.last7.getOrDefault(student.getId(), 0));
            row.put("checkin_30d", stats.last30.getOrDefault(student.getId(), 0));
            LocalDate lastCheckin = stats.latest.get(student.getId());
            row.put("last_checkin", lastCheckin == null ? null : lastCheckin.toString());
            row.put("last_emotion", emotion == null ? null : emotion.getEmotion());
            row.put("last_emotion_label", emotion == null ? null : emotionLabel(emotion.getEmotion()));
            row.put("last_emotion_at", emotion == null ? null : iso(emotion.getCreatedAt()));
            row.put("care_open_count", careOpen.getOrDefault(student.getId(), 0));
            rows.add(row);
        }

        rows.sort(Comparator
                .comparingInt((Map<String, Object> r) -> LEVEL_ORDER.getOrDefault(String.valueOf(r.get("risk_level")), 9))
                .thenComparingDouble(r -> -((Number) r.get("risk_score")).doubleValue())
                .thenComparingInt(r -> STAGE_ORDER.getOrDefault(String.valueOf(r.get("process_stage")), 9))
                .thenComparing(r -> String.valueOf(r.get("name"))));
        return rows;
    }

    // ==================== 总览 ====================

    public Map<String, Object> overview(String level, String keyword) {
        List<Map<String, Object>> rows = overviewRows();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", rows.size());
        summary.put("severe", countLevel(rows, "risk_level", "severe"));
        summary.put("moderate", countLevel(rows, "risk_level", "moderate"));
        summary.put("mild", countLevel(rows, "risk_level", "mild"));
        summary.put("normal", countLevel(rows, "risk_level", "normal"));
        summary.put("unassessed", countLevel(rows, "risk_level", "unassessed"));
        summary.put("pending_intervention", countLevel(rows, "process_stage", "pending_intervention"));
        summary.put("following", countLevel(rows, "process_stage", "following"));
        summary.put("follow_up_due", countLevel(rows, "process_stage", "follow_up_due"));
        summary.put("closed", countLevel(rows, "process_stage", "closed"));
        summary.put("watch", countLevel(rows, "process_stage", "watch"));

        List<Map<String, Object>> filtered = rows;
        if (level != null && LEVEL_ORDER.containsKey(level)) {
            List<Map<String, Object>> matched = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                if (level.equals(row.get("risk_level"))) {
                    matched.add(row);
                }
            }
            filtered = matched;
        }
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (!kw.isEmpty()) {
            List<Map<String, Object>> matched = new ArrayList<>();
            for (Map<String, Object> row : filtered) {
                if (text(row.get("name")).contains(kw)
                        || text(row.get("username")).contains(kw)
                        || text(row.get("class_name")).contains(kw)) {
                    matched.add(row);
                }
            }
            filtered = matched;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("summary", summary);
        out.put("students", filtered);
        out.put("total", filtered.size());
        return out;
    }

    private static int countLevel(List<Map<String, Object>> rows, String key, String value) {
        int count = 0;
        for (Map<String, Object> row : rows) {
            if (value.equals(row.get(key))) {
                count++;
            }
        }
        return count;
    }

    // ==================== 单个学生详情 ====================

    public Map<String, Object> studentDetail(int studentId, String month) {
        User student = userMapper.selectById(studentId);
        if (student == null || !"STUDENT".equalsIgnoreCase(student.getRole())) {
            throw BizException.notFound("学生不存在");
        }
        MonthRange range = monthRange(month);

        List<StudentProfileSnapshot> snapshots = snapshotMapper.selectList(
                new LambdaQueryWrapper<StudentProfileSnapshot>()
                        .eq(StudentProfileSnapshot::getStudentId, studentId)
                        .orderByAsc(StudentProfileSnapshot::getSnapshotDate)
                        .orderByAsc(StudentProfileSnapshot::getId)
                        .last("LIMIT 90"));
        StudentProfileSnapshot latestSnapshot = snapshots.isEmpty() ? null : snapshots.get(snapshots.size() - 1);

        List<AIDialogSummary> alerts = alertMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getStudentId, studentId)
                .orderByDesc(AIDialogSummary::getCreatedAt)
                .last("LIMIT 20"));
        List<Integer> alertIds = new ArrayList<>();
        for (AIDialogSummary alert : alerts) {
            alertIds.add(alert.getId());
        }
        Map<Integer, List<CrisisIntervention>> interventionMap = new LinkedHashMap<>();
        if (!alertIds.isEmpty()) {
            for (CrisisIntervention row : interventionMapper.selectList(
                    new LambdaQueryWrapper<CrisisIntervention>()
                            .in(CrisisIntervention::getAlertId, alertIds)
                            .orderByDesc(CrisisIntervention::getCreatedAt))) {
                interventionMap.computeIfAbsent(row.getAlertId(), key -> new ArrayList<>()).add(row);
            }
        }

        String unresolvedLevel = "normal";
        for (AIDialogSummary alert : alerts) {
            if (!Boolean.TRUE.equals(alert.getResolved())) {
                unresolvedLevel = maxLevel(unresolvedLevel, alertLevel(alert));
            }
        }
        String profileLevel = latestSnapshot == null ? "unassessed" : levelFromRisk(latestSnapshot.getOverallRisk());
        String riskLevel = maxLevel(profileLevel, unresolvedLevel);
        double riskScore = Math.max(
                latestSnapshot == null || latestSnapshot.getOverallRisk() == null
                        ? 0 : latestSnapshot.getOverallRisk().doubleValue(),
                LEVEL_SCORE.getOrDefault(unresolvedLevel, 0));

        List<PlanCheckin> checkins = checkinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, studentId)
                .ge(PlanCheckin::getCheckDate, range.start())
                .le(PlanCheckin::getCheckDate, range.end())
                .orderByAsc(PlanCheckin::getCheckDate));
        Set<Integer> planIds = new LinkedHashSet<>();
        for (PlanCheckin checkin : checkins) {
            if (checkin.getPlanId() != null) {
                planIds.add(checkin.getPlanId());
            }
        }
        Map<Integer, String> planTitles = new HashMap<>();
        if (!planIds.isEmpty()) {
            for (StudyPlan plan : planMapper.selectBatchIds(planIds)) {
                planTitles.put(plan.getId(), plan.getTitle());
            }
        }

        LocalDateTime monthStart = range.start().atStartOfDay();
        LocalDateTime monthEnd = range.end().plusDays(1).atStartOfDay();
        List<EmotionRecord> emotions = emotionMapper.selectList(new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getUserId, studentId)
                .ge(EmotionRecord::getCreatedAt, monthStart)
                .lt(EmotionRecord::getCreatedAt, monthEnd)
                .orderByAsc(EmotionRecord::getCreatedAt));

        List<CareEvent> careEvents = careEventMapper.selectList(new LambdaQueryWrapper<CareEvent>()
                .eq(CareEvent::getStudentId, studentId)
                .orderByDesc(CareEvent::getEventDate)
                .orderByDesc(CareEvent::getId)
                .last("LIMIT 30"));

        Map<String, Object> process = processSteps(snapshots, alerts, interventionMap, riskLevel);

        Map<String, Object> studentOut = new LinkedHashMap<>();
        studentOut.put("id", student.getId());
        studentOut.put("name", student.getName());
        studentOut.put("username", student.getUsername());
        studentOut.put("class_name", student.getClassName() == null ? "" : student.getClassName());
        studentOut.put("grade", student.getGrade() == null ? "" : student.getGrade());
        studentOut.put("college", student.getCollege() == null ? "" : student.getCollege());

        Map<String, Object> risk = new LinkedHashMap<>();
        risk.put("level", riskLevel);
        risk.put("label", LEVEL_LABEL.getOrDefault(riskLevel, riskLevel));
        risk.put("score", round1(riskScore));
        risk.put("profile_level", profileLevel);
        risk.put("overall_risk", latestSnapshot == null || latestSnapshot.getOverallRisk() == null
                ? 0.0 : round1(latestSnapshot.getOverallRisk().doubleValue()));
        risk.put("psychological_risk", latestSnapshot == null || latestSnapshot.getPsychologicalRisk() == null
                ? 0.0 : round1(latestSnapshot.getPsychologicalRisk().doubleValue()));
        risk.put("snapshot_date", latestSnapshot == null || latestSnapshot.getSnapshotDate() == null
                ? null : latestSnapshot.getSnapshotDate().toString());

        List<Map<String, Object>> snapshotOut = new ArrayList<>();
        for (StudentProfileSnapshot item : snapshots) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", item.getSnapshotDate() == null ? null : item.getSnapshotDate().toString());
            row.put("overall_risk", item.getOverallRisk() == null ? 0.0 : round1(item.getOverallRisk().doubleValue()));
            row.put("psychological_risk", item.getPsychologicalRisk() == null
                    ? 0.0 : round1(item.getPsychologicalRisk().doubleValue()));
            row.put("academic_score", item.getAcademicScore() == null
                    ? 0.0 : round1(item.getAcademicScore().doubleValue()));
            row.put("engagement_score", item.getEngagementScore() == null
                    ? 0.0 : round1(item.getEngagementScore().doubleValue()));
            row.put("growth_score", item.getGrowthScore() == null
                    ? 0.0 : round1(item.getGrowthScore().doubleValue()));
            row.put("insights", jsonArray(item.getKeyInsights()));
            snapshotOut.add(row);
        }

        List<Map<String, Object>> alertOut = new ArrayList<>();
        for (AIDialogSummary alert : alerts) {
            String level = alertLevel(alert);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", alert.getId());
            row.put("level", level);
            row.put("level_label", LEVEL_LABEL.getOrDefault(level, level));
            row.put("summary", alert.getSummary());
            row.put("keywords", alert.getKeywordsMatched());
            row.put("created_at", iso(alert.getCreatedAt()));
            row.put("resolved", Boolean.TRUE.equals(alert.getResolved()));
            row.put("resolved_at", iso(alert.getResolvedAt()));
            row.put("intervention_type", alert.getInterventionType() == null
                    ? null : interventionLabel(alert.getInterventionType()));
            row.put("intervention_note", alert.getInterventionNote());
            row.put("follow_up_date", alert.getFollowUpDate() == null ? null : alert.getFollowUpDate().toString());
            List<Map<String, Object>> items = new ArrayList<>();
            for (CrisisIntervention item : interventionMap.getOrDefault(alert.getId(), List.of())) {
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("id", item.getId());
                one.put("intervention_type", item.getInterventionType() == null
                        ? "" : interventionLabel(item.getInterventionType()));
                one.put("note", item.getNote() == null ? "" : item.getNote());
                one.put("follow_up_date", item.getFollowUpDate() == null ? null : item.getFollowUpDate().toString());
                one.put("created_at", iso(item.getCreatedAt()));
                items.add(one);
            }
            row.put("interventions", items);
            alertOut.add(row);
        }

        List<Map<String, Object>> checkinOut = new ArrayList<>();
        for (PlanCheckin checkin : checkins) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", checkin.getCheckDate() == null ? null : checkin.getCheckDate().toString());
            row.put("weekday", checkin.getCheckDate() == null ? null : weekdayZh(checkin.getCheckDate()));
            row.put("minutes", checkin.getMinutes() == null ? 0 : checkin.getMinutes());
            row.put("note", checkin.getNote() == null ? "" : checkin.getNote());
            row.put("plan_title", planTitles.getOrDefault(checkin.getPlanId(), ""));
            checkinOut.add(row);
        }

        List<Map<String, Object>> emotionOut = new ArrayList<>();
        for (EmotionRecord emotion : emotions) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("created_at", iso(emotion.getCreatedAt()));
            row.put("date", emotion.getCreatedAt() == null ? null : emotion.getCreatedAt().toLocalDate().toString());
            row.put("emotion", emotion.getEmotion());
            row.put("label", emotionLabel(emotion.getEmotion()));
            row.put("source", emotion.getSource() == null ? "" : emotion.getSource());
            row.put("note", emotion.getNote() == null ? "" : emotion.getNote());
            emotionOut.add(row);
        }

        List<Map<String, Object>> careOut = new ArrayList<>();
        for (CareEvent event : careEvents) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", event.getId());
            row.put("event_date", event.getEventDate() == null ? null : event.getEventDate().toString());
            row.put("event_type", lower(event.getEventType()));
            row.put("title", event.getTitle());
            row.put("note", event.getNote() == null ? "" : event.getNote());
            row.put("status", lower(event.getStatus()));
            row.put("created_at", iso(event.getCreatedAt()));
            careOut.add(row);
        }

        List<Map<String, Object>> aiCareOut = new ArrayList<>();
        for (Map<String, Object> event : careOut) {
            if (String.valueOf(event.get("title")).startsWith("AI 关怀指令")) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", event.get("id"));
                row.put("event_date", event.get("event_date"));
                row.put("title", event.get("title"));
                row.put("note", event.get("note"));
                row.put("created_at", event.get("created_at"));
                aiCareOut.add(row);
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("student", studentOut);
        out.put("month", range.month());
        out.put("risk", risk);
        out.put("process", process);
        out.put("snapshots", snapshotOut);
        out.put("alerts", alertOut);
        out.put("checkins", checkinOut);
        out.put("emotions", emotionOut);
        out.put("care_events", careOut);
        out.put("ai_care_history", aiCareOut);
        return out;
    }

    private static List<Object> jsonArray(String raw) {
        List<Object> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode node = mapper.readTree(raw);
            if (node != null && node.isArray()) {
                for (com.fasterxml.jackson.databind.JsonNode item : node) {
                    out.add(mapper.convertValue(item, Object.class));
                }
            }
        } catch (Exception ignored) {
            // 解析失败按空数组处理（与 Python 的 or [] 兜底一致）
        }
        return out;
    }

    private Map<String, Object> processSteps(List<StudentProfileSnapshot> snapshots,
                                             List<AIDialogSummary> alerts,
                                             Map<Integer, List<CrisisIntervention>> interventions,
                                             String riskLevel) {
        AIDialogSummary latestAlert = alerts.isEmpty() ? null : alerts.get(0);
        AIDialogSummary firstUnresolved = null;
        for (AIDialogSummary alert : alerts) {
            if (!Boolean.TRUE.equals(alert.getResolved())) {
                firstUnresolved = alert;
                break;
            }
        }
        AIDialogSummary alert = firstUnresolved == null ? latestAlert : firstUnresolved;
        StudentProfileSnapshot latestSnapshot = snapshots.isEmpty() ? null : snapshots.get(snapshots.size() - 1);
        List<CrisisIntervention> items = alert == null ? List.of()
                : interventions.getOrDefault(alert.getId(), List.of());
        CrisisIntervention latestIntervention = items.isEmpty() ? null : items.get(0);
        boolean hasIntervention = latestIntervention != null
                || (alert != null && alert.getInterventionType() != null);

        boolean detectDone = alert != null || latestSnapshot != null;
        boolean assessDone = latestSnapshot != null;
        boolean followDone = alert != null && Boolean.TRUE.equals(alert.getResolved())
                && alert.getFollowUpDate() != null;
        boolean closeDone = alert != null && Boolean.TRUE.equals(alert.getResolved());
        LocalDate today = LocalDate.now();

        List<Map<String, Object>> steps = new ArrayList<>();
        Map<String, Object> detect = new LinkedHashMap<>();
        detect.put("key", "detect");
        detect.put("label", "发现");
        detect.put("done", detectDone);
        detect.put("at", alert != null ? iso(alert.getCreatedAt())
                : latestSnapshot != null ? String.valueOf(latestSnapshot.getSnapshotDate()) : null);
        detect.put("note", alert != null ? alert.getSummary() : "暂无心理预警，按画像常规关注");
        steps.add(detect);

        Map<String, Object> assess = new LinkedHashMap<>();
        assess.put("key", "assess");
        assess.put("label", "评估");
        assess.put("done", assessDone);
        assess.put("at", latestSnapshot == null ? null : String.valueOf(latestSnapshot.getSnapshotDate()));
        assess.put("note", latestSnapshot == null ? "尚未生成画像"
                : "综合风险 " + round1(latestSnapshot.getOverallRisk() == null
                        ? 0 : latestSnapshot.getOverallRisk().doubleValue()));
        steps.add(assess);

        Map<String, Object> intervene = new LinkedHashMap<>();
        intervene.put("key", "intervene");
        intervene.put("label", "干预");
        intervene.put("done", hasIntervention);
        intervene.put("at", latestIntervention != null ? iso(latestIntervention.getCreatedAt())
                : alert != null ? iso(alert.getCreatedAt()) : null);
        String interveneNote;
        if (latestIntervention != null) {
            interveneNote = (latestIntervention.getInterventionType() == null
                    ? "" : interventionLabel(latestIntervention.getInterventionType()))
                    + "：" + (latestIntervention.getNote() == null ? "已登记" : latestIntervention.getNote());
        } else if (alert != null && alert.getInterventionNote() != null) {
            interveneNote = alert.getInterventionNote();
        } else {
            interveneNote = "尚未登记干预";
        }
        intervene.put("note", interveneNote);
        steps.add(intervene);

        Map<String, Object> follow = new LinkedHashMap<>();
        follow.put("key", "follow");
        follow.put("label", "随访");
        follow.put("done", followDone);
        follow.put("at", alert == null || alert.getFollowUpDate() == null
                ? null : alert.getFollowUpDate().toString());
        String followNote;
        if (alert != null && alert.getFollowUpDate() != null && !alert.getFollowUpDate().isAfter(today)
                && !Boolean.TRUE.equals(alert.getResolved())) {
            followNote = "随访日期已到";
        } else if (followDone) {
            followNote = "已随访";
        } else {
            followNote = "待安排随访";
        }
        follow.put("note", followNote);
        steps.add(follow);

        Map<String, Object> close = new LinkedHashMap<>();
        close.put("key", "close");
        close.put("label", "闭环");
        close.put("done", closeDone);
        close.put("at", alert == null ? null : iso(alert.getResolvedAt()));
        close.put("note", closeDone ? "已办结" : "未闭环");
        steps.add(close);

        Map<String, Object> current = null;
        for (Map<String, Object> step : steps) {
            if (!Boolean.TRUE.equals(step.get("done"))) {
                current = step;
                break;
            }
        }
        String stage = processStage(alert, hasIntervention, riskLevel, today);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stage", stage);
        out.put("label", PROCESS_LABEL.getOrDefault(stage, stage));
        out.put("current_key", current == null ? "close" : current.get("key"));
        out.put("steps", steps);
        out.put("alert_id", alert == null ? null : alert.getId());
        out.put("alert_level", alert == null ? null : alertLevel(alert));
        out.put("alert_summary", alert == null ? null : alert.getSummary());
        return out;
    }

    // ==================== AI 关怀指令 ====================

    @Transactional
    public Map<String, Object> sendAiCare(User admin, int studentId, AiCarePayload payload) {
        String instruction = payload == null || payload.instruction() == null ? null : payload.instruction();
        if (instruction == null || instruction.length() < 2 || instruction.length() > 500) {
            throw BizException.unprocessable("instruction 长度必须在 2..500 之间");
        }
        User student = userMapper.selectById(studentId);
        if (student == null || !"STUDENT".equalsIgnoreCase(student.getRole())) {
            throw BizException.notFound("学生不存在");
        }
        String tone = payload.tone() == null ? "warm" : payload.tone();
        String prefix = switch (tone) {
            case "encourage" -> "想给你一点鼓励";
            case "remind" -> "想轻轻提醒你一下";
            default -> "想关心一下你";
        };
        String trimmed = instruction.strip();
        String content = "AI 成长导师" + prefix + "：" + trimmed
                + "\n\n如果愿意，可以打开 AI 成长导师继续聊聊，我会一直在这里。";

        CareEvent event = new CareEvent();
        event.setTeacherId(admin.getId());
        event.setStudentId(student.getId());
        event.setEventType("OTHER");
        event.setCareMethod("AI 关怀");
        event.setEventDate(LocalDate.now());
        event.setTitle("AI 关怀指令 · " + student.getName());
        event.setNote(trimmed);
        event.setAutoGenerated(false);
        event.setStatus("DONE");
        event.setDoneAt(LocalDateTime.now(ZoneOffset.UTC));
        careEventMapper.insert(event);

        Notification notification = notificationService.sendNotification(student.getId(),
                "AI 成长导师想对你说", content, NotificationService.TYPE_SYSTEM,
                "/student", event.getId(), admin.getId(), null);

        ProactiveAction action = new ProactiveAction();
        action.setStudentId(student.getId());
        action.setRuleCode("admin_ai_care");
        action.setTitle("AI 成长导师想对你说");
        action.setContent(content);
        action.setNotificationId(notification.getId());
        proactiveActionMapper.insert(action);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("event_id", event.getId());
        out.put("notification_id", notification.getId());
        out.put("proactive_id", action.getId());
        out.put("content", content);
        return out;
    }
}
