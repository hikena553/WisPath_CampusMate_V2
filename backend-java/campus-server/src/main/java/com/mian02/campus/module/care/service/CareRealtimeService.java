package com.mian02.campus.module.care.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.entity.CrisisIntervention;
import com.mian02.campus.module.care.entity.EmotionRecord;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.care.mapper.CrisisInterventionMapper;
import com.mian02.campus.module.care.mapper.EmotionRecordMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 管理员实时关怀信号（阶段二）：
 * 1) 最新中/高危预警（近 7 天未闭环）；
 * 2) 情绪连续负向波动（近 3 天负面记录 ≥3 条，或连续 ≥2 天低落）；
 * 3) 长期未活跃学生（7~30 天未上线）；
 * 4) 关怀闭环时效健康度（待处置超 24/48 小时、平均响应/闭环时长、7 天响应率）。
 *
 * 时间口径：emotion_records.created_at / ai_dialog_summaries.created_at / users.last_active_at
 * 均为 naive UTC，展示归日按 Asia/Shanghai。
 */
@Service
@RequiredArgsConstructor
public class CareRealtimeService {

    private static final ZoneId LOCAL = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final Map<String, String> LEVEL_LABELS = Map.of("SEVERE", "高危", "MODERATE", "中危", "MILD", "轻度");
    private static final Map<String, String> EMOTION_LABELS = Map.of(
            "neutral", "平静", "happy", "开心", "sad", "难过", "angry", "生气",
            "fearful", "害怕", "disgusted", "厌恶", "surprised", "惊讶", "negative", "低落");
    private static final Set<String> NEGATIVE = Set.of("sad", "angry", "fearful", "disgusted", "negative");
    private static final long OVERDUE_HOURS_24 = 24;
    private static final long OVERDUE_HOURS_48 = 48;

    private final AIDialogSummaryMapper alertMapper;
    private final EmotionRecordMapper emotionMapper;
    private final UserMapper userMapper;
    private final CrisisInterventionMapper interventionMapper;

    private static String iso(LocalDateTime value) {
        return value == null ? null : value.format(ISO);
    }

    private static double round(double value, int scale) {
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP).doubleValue();
    }

    private static LocalDate localDate(LocalDateTime utcNaive) {
        if (utcNaive == null) {
            return null;
        }
        return utcNaive.atOffset(ZoneOffset.UTC).atZoneSameInstant(LOCAL).toLocalDate();
    }

    private static String trim(String text, int max) {
        if (text == null) {
            return "";
        }
        String s = text.strip();
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private Map<Integer, User> loadUsers(Set<Integer> ids) {
        Map<Integer, User> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        for (User u : userMapper.selectBatchIds(ids)) {
            out.put(u.getId(), u);
        }
        return out;
    }

    private static String userName(Map<Integer, User> users, Integer id) {
        User u = users.get(id);
        return u == null || u.getName() == null || u.getName().isBlank() ? ("学生#" + id) : u.getName();
    }

    public Map<String, Object> signals() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<Map<String, Object>> alerts = buildAlerts(now);
        List<Map<String, Object>> moodWaves = buildMoodWaves(now);
        List<Map<String, Object>> inactive = buildInactive(now);
        Map<String, Object> timeliness = buildTimeliness(now);

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("alerts", alerts.size());
        counts.put("mood_waves", moodWaves.size());
        counts.put("inactive", inactive.size());
        counts.put("inactive_total", inactiveTotal(now));
        counts.put("total_signals", alerts.size() + moodWaves.size() + inactive.size());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generated_at", iso(now));
        out.put("alerts", alerts);
        out.put("mood_waves", moodWaves);
        out.put("inactive", inactive);
        out.put("timeliness", timeliness);
        out.put("counts", counts);
        return out;
    }

    // ==================== 中高危预警 ====================

    private List<Map<String, Object>> buildAlerts(LocalDateTime now) {
        List<AIDialogSummary> rows = alertMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getResolved, false)
                .in(AIDialogSummary::getLevel, List.of("MODERATE", "SEVERE"))
                .and(w -> w.eq(AIDialogSummary::getTriageStatus, "alert")
                        .or().isNull(AIDialogSummary::getTriageStatus))
                .ge(AIDialogSummary::getCreatedAt, now.minusDays(7))
                .orderByDesc(AIDialogSummary::getCreatedAt)
                .last("LIMIT 15"));
        Set<Integer> ids = new HashSet<>();
        for (AIDialogSummary a : rows) {
            if (a.getStudentId() != null) {
                ids.add(a.getStudentId());
            }
        }
        Map<Integer, User> users = loadUsers(ids);

        List<Map<String, Object>> out = new ArrayList<>();
        for (AIDialogSummary a : rows) {
            String level = a.getLevel() == null ? "" : a.getLevel().toUpperCase(Locale.ROOT);
            long waiting = a.getCreatedAt() == null ? 0 : Math.max(0,
                    Duration.between(a.getCreatedAt(), now).toMinutes());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", a.getId());
            item.put("student_id", a.getStudentId());
            item.put("student_name", userName(users, a.getStudentId()));
            item.put("level", level.toLowerCase(Locale.ROOT));
            item.put("level_label", LEVEL_LABELS.getOrDefault(level, level));
            item.put("summary", trim(a.getSummary(), 80));
            item.put("created_at", iso(a.getCreatedAt()));
            item.put("waiting_minutes", waiting);
            item.put("overdue", waiting >= OVERDUE_HOURS_24 * 60);
            out.add(item);
        }
        return out;
    }

    // ==================== 情绪连续负向波动 ====================

    private List<Map<String, Object>> buildMoodWaves(LocalDateTime now) {
        List<EmotionRecord> rows = emotionMapper.selectList(new LambdaQueryWrapper<EmotionRecord>()
                .in(EmotionRecord::getEmotion, NEGATIVE)
                .ge(EmotionRecord::getCreatedAt, now.minusDays(7))
                .orderByDesc(EmotionRecord::getCreatedAt));
        Map<Integer, List<EmotionRecord>> byUser = new LinkedHashMap<>();
        for (EmotionRecord r : rows) {
            byUser.computeIfAbsent(r.getUserId(), k -> new ArrayList<>()).add(r);
        }
        LocalDate today = LocalDate.now(LOCAL);
        LocalDateTime threeDaysAgo = now.minusDays(3);

        record Candidate(Map<String, Object> item, boolean high, int consecutive, int count3d) {
        }
        List<Candidate> candidates = new ArrayList<>();
        Set<Integer> userIds = new HashSet<>();
        for (Map.Entry<Integer, List<EmotionRecord>> en : byUser.entrySet()) {
            List<EmotionRecord> list = en.getValue();
            Set<LocalDate> days = new HashSet<>();
            int count3d = 0;
            for (EmotionRecord r : list) {
                LocalDate d = localDate(r.getCreatedAt());
                if (d != null) {
                    days.add(d);
                }
                if (r.getCreatedAt() != null && !r.getCreatedAt().isBefore(threeDaysAgo)) {
                    count3d++;
                }
            }
            int consecutive = 0;
            LocalDate cursor = days.contains(today) ? today : today.minusDays(1);
            while (days.contains(cursor)) {
                consecutive++;
                cursor = cursor.minusDays(1);
            }
            if (consecutive < 2 && count3d < 3) {
                continue;
            }
            EmotionRecord latest = list.get(0);
            long daysSince = latest.getCreatedAt() == null ? 0
                    : Duration.between(latest.getCreatedAt(), now).toDays();
            if (daysSince > 3) {
                continue;
            }
            boolean high = consecutive >= 3 || count3d >= 5;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("student_id", en.getKey());
            item.put("consecutive_days", consecutive);
            item.put("negative_count_3d", count3d);
            item.put("negative_count_7d", list.size());
            item.put("last_emotion", latest.getEmotion());
            item.put("last_emotion_label", EMOTION_LABELS.getOrDefault(latest.getEmotion(), latest.getEmotion()));
            item.put("last_at", iso(latest.getCreatedAt()));
            item.put("level", high ? "high" : "medium");
            item.put("level_label", high ? "重点留意" : "持续关注");
            candidates.add(new Candidate(item, high, consecutive, count3d));
            userIds.add(en.getKey());
        }
        Map<Integer, User> users = loadUsers(userIds);
        candidates.sort(Comparator
                .comparing((Candidate c) -> !c.high())
                .thenComparing(c -> -c.consecutive())
                .thenComparing(c -> -c.count3d()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Candidate c : candidates) {
            Map<String, Object> item = c.item();
            Integer sid = (Integer) item.get("student_id");
            item.put("student_name", userName(users, sid));
            User u = users.get(sid);
            item.put("class_name", u == null ? null : u.getClassName());
            out.add(item);
            if (out.size() >= 15) {
                break;
            }
        }
        return out;
    }

    // ==================== 长期未活跃 ====================

    private List<Map<String, Object>> buildInactive(LocalDateTime now) {
        LocalDateTime until = now.minusDays(7);
        LocalDateTime from = now.minusDays(30);
        List<User> rows = userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT")
                .lt(User::getLastActiveAt, until)
                .ge(User::getLastActiveAt, from)
                .orderByAsc(User::getLastActiveAt)
                .last("LIMIT 15"));
        List<Map<String, Object>> out = new ArrayList<>();
        for (User u : rows) {
            long days = u.getLastActiveAt() == null ? 0 : Math.max(0, Duration.between(u.getLastActiveAt(), now).toDays());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("student_id", u.getId());
            item.put("student_name", u.getName());
            item.put("class_name", u.getClassName());
            item.put("last_active_at", iso(u.getLastActiveAt()));
            item.put("days_inactive", days);
            item.put("level", days >= 21 ? "high" : "medium");
            item.put("reason", "已 " + days + " 天未上线，建议主动联系了解近况");
            out.add(item);
        }
        return out;
    }

    /** 长期未活跃总数（不受列表 LIMIT 限制）。 */
    public long inactiveTotal(LocalDateTime now) {
        return userMapper.selectCount(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT")
                .lt(User::getLastActiveAt, now.minusDays(7))
                .ge(User::getLastActiveAt, now.minusDays(30)));
    }

    // ==================== 关怀闭环时效 ====================

    private Map<String, Object> buildTimeliness(LocalDateTime now) {
        List<AIDialogSummary> recent = alertMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .in(AIDialogSummary::getLevel, List.of("MODERATE", "SEVERE"))
                .and(w -> w.eq(AIDialogSummary::getTriageStatus, "alert")
                        .or().isNull(AIDialogSummary::getTriageStatus))
                .ge(AIDialogSummary::getCreatedAt, now.minusDays(30)));
        int openTotal = 0;
        int overdue24 = 0;
        int overdue48 = 0;
        int resolved7 = 0;
        long resolveMinutes7 = 0;
        int resolveBase7 = 0;
        int created7 = 0;
        int responded7 = 0;
        Set<Integer> ids = new HashSet<>();
        for (AIDialogSummary a : recent) {
            ids.add(a.getId());
            boolean resolved = Boolean.TRUE.equals(a.getResolved());
            LocalDateTime created = a.getCreatedAt();
            if (!resolved) {
                openTotal++;
                if (created != null) {
                    long hours = Duration.between(created, now).toHours();
                    if (hours >= OVERDUE_HOURS_24) {
                        overdue24++;
                    }
                    if (hours >= OVERDUE_HOURS_48) {
                        overdue48++;
                    }
                }
            }
            if (created != null && !created.isBefore(now.minusDays(7))) {
                created7++;
                if (resolved) {
                    responded7++;
                }
            }
            if (resolved && a.getResolvedAt() != null && !a.getResolvedAt().isBefore(now.minusDays(7))) {
                resolved7++;
                if (created != null) {
                    resolveMinutes7 += Math.max(0, Duration.between(created, a.getResolvedAt()).toMinutes());
                    resolveBase7++;
                }
            }
        }
        // 首次干预时间（crisis_interventions 最早一条）
        Map<Integer, LocalDateTime> firstContact = new HashMap<>();
        if (!ids.isEmpty()) {
            List<CrisisIntervention> interventions = interventionMapper.selectList(
                    new LambdaQueryWrapper<CrisisIntervention>().in(CrisisIntervention::getAlertId, ids));
            for (CrisisIntervention ci : interventions) {
                if (ci.getAlertId() == null || ci.getCreatedAt() == null) {
                    continue;
                }
                firstContact.merge(ci.getAlertId(), ci.getCreatedAt(),
                        (a, b) -> a.isBefore(b) ? a : b);
            }
        }
        for (AIDialogSummary a : recent) {
            if (a.getCreatedAt() == null || a.getCreatedAt().isBefore(now.minusDays(7))) {
                continue;
            }
            LocalDateTime contact = firstContact.get(a.getId());
            if (contact == null && Boolean.TRUE.equals(a.getResolved())) {
                contact = a.getResolvedAt();
            }
            if (contact != null) {
                responded7++;
            }
        }
        responded7 = Math.min(responded7, created7);

        long contactMinutes7 = 0;
        int contactBase7 = 0;
        for (AIDialogSummary a : recent) {
            if (a.getCreatedAt() == null || a.getCreatedAt().isBefore(now.minusDays(7))) {
                continue;
            }
            LocalDateTime contact = firstContact.get(a.getId());
            if (contact == null && Boolean.TRUE.equals(a.getResolved())) {
                contact = a.getResolvedAt();
            }
            if (contact != null) {
                contactMinutes7 += Math.max(0, Duration.between(a.getCreatedAt(), contact).toMinutes());
                contactBase7++;
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("open_total", openTotal);
        out.put("overdue_24h", overdue24);
        out.put("overdue_48h", overdue48);
        out.put("resolved_7d", resolved7);
        out.put("avg_resolve_hours_7d", resolveBase7 == 0 ? null
                : round(resolveMinutes7 / 60.0 / resolveBase7, 1));
        out.put("avg_first_contact_hours_7d", contactBase7 == 0 ? null
                : round(contactMinutes7 / 60.0 / contactBase7, 1));
        out.put("response_rate_7d", created7 == 0 ? null
                : round(responded7 * 100.0 / created7, 1));
        out.put("created_7d", created7);
        out.put("responded_7d", responded7);
        return out;
    }
}
