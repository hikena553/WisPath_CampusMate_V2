package com.mian02.campus.module.care.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.care.entity.EmotionRecord;
import com.mian02.campus.module.care.mapper.EmotionRecordMapper;
import com.mian02.campus.module.message.entity.Message;
import com.mian02.campus.module.message.mapper.MessageMapper;
import com.mian02.campus.module.plan.entity.LearningEvent;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.entity.StudySession;
import com.mian02.campus.module.plan.mapper.LearningEventMapper;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import com.mian02.campus.module.plan.mapper.StudySessionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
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
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 生活习性画像 + 情绪节律报告（阶段二）。
 *
 * 数据来源全部复用既有表，不新增快照表：
 * - 情绪：emotion_records（naive UTC，展示按 Asia/Shanghai 归日/归小时）；
 * - 打卡：plan_checkins（check_date 为本地日）；
 * - 专注：study_sessions（study_date 为本地日，actual_minutes）；
 * - 学习行为：learning_events.occurred_at（UTC）；
 * - 社交：messages.created_at（UTC，收发双向）；
 * - 任务：study_plans + plan_tasks（完成率）。
 *
 * 情绪分值映射：开心 +2 / 惊讶 +1 / 平静 0 / 厌恶 -1 / 难过·生气·害怕·低落 -2。
 */
@Service
@RequiredArgsConstructor
public class HabitProfileService {

    private static final ZoneId LOCAL = ZoneId.of("Asia/Shanghai");
    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("MM-dd");
    private static final String[] WEEK_CN = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private static final Map<String, Integer> MOOD_SCORE = new HashMap<>();
    private static final Set<String> NEGATIVE = Set.of("sad", "angry", "fearful", "disgusted", "negative");
    private static final Map<String, String> EMOTION_LABELS = Map.of(
            "neutral", "平静", "happy", "开心", "sad", "难过", "angry", "生气",
            "fearful", "害怕", "disgusted", "厌恶", "surprised", "惊讶", "negative", "低落");

    static {
        MOOD_SCORE.put("happy", 2);
        MOOD_SCORE.put("surprised", 1);
        MOOD_SCORE.put("neutral", 0);
        MOOD_SCORE.put("disgusted", -1);
        MOOD_SCORE.put("sad", -2);
        MOOD_SCORE.put("angry", -2);
        MOOD_SCORE.put("fearful", -2);
        MOOD_SCORE.put("negative", -2);
    }

    private final EmotionRecordMapper emotionMapper;
    private final PlanCheckinMapper planCheckinMapper;
    private final StudySessionMapper studySessionMapper;
    private final LearningEventMapper learningEventMapper;
    private final MessageMapper messageMapper;
    private final StudyPlanMapper studyPlanMapper;
    private final PlanTaskMapper planTaskMapper;

    private static LocalDate localDate(LocalDateTime utcNaive) {
        if (utcNaive == null) {
            return null;
        }
        return utcNaive.atOffset(UTC).atZoneSameInstant(LOCAL).toLocalDate();
    }

    private static int localHour(LocalDateTime utcNaive) {
        return utcNaive.atOffset(UTC).atZoneSameInstant(LOCAL).getHour();
    }

    private static LocalDateTime startOfLocalDayUtc(LocalDate day) {
        return day.atStartOfDay(LOCAL).withZoneSameInstant(UTC).toLocalDateTime();
    }

    private static double round(double value, int scale) {
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP).doubleValue();
    }

    private static double moodScore(String emotion) {
        return MOOD_SCORE.getOrDefault(emotion == null ? "neutral" : emotion, 0);
    }

    private static boolean isNight(int hour) {
        return hour >= 22 || hour < 6;
    }

    private static boolean isEarly(int hour) {
        return hour >= 5 && hour < 8;
    }

    public Map<String, Object> rhythm(int userId, int days) {
        int window = Math.max(7, Math.min(30, days <= 0 ? 14 : days));
        LocalDate today = LocalDate.now(LOCAL);
        LocalDate start = today.minusDays(window - 1L);
        LocalDateTime sinceUtc = startOfLocalDayUtc(start);

        // ── 原始数据 ─────────────────────────────────────────────
        List<EmotionRecord> emotions = emotionMapper.selectList(new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getUserId, userId)
                .ge(EmotionRecord::getCreatedAt, sinceUtc)
                .orderByAsc(EmotionRecord::getCreatedAt));
        List<PlanCheckin> checkins = planCheckinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, userId)
                .ge(PlanCheckin::getCheckDate, start)
                .le(PlanCheckin::getCheckDate, today));
        List<StudySession> sessions = studySessionMapper.selectList(new LambdaQueryWrapper<StudySession>()
                .eq(StudySession::getStudentId, userId)
                .ge(StudySession::getStudyDate, start)
                .le(StudySession::getStudyDate, today));
        List<LearningEvent> events = learningEventMapper.selectList(new LambdaQueryWrapper<LearningEvent>()
                .eq(LearningEvent::getActorId, userId)
                .ge(LearningEvent::getOccurredAt, sinceUtc));
        List<Message> messages = messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .ge(Message::getCreatedAt, sinceUtc)
                .and(w -> w.eq(Message::getSenderId, userId).or().eq(Message::getReceiverId, userId)));
        List<StudyPlan> plans = studyPlanMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, userId));
        List<Integer> planIds = plans.stream().map(StudyPlan::getId).toList();
        List<PlanTask> tasks = planIds.isEmpty() ? List.of()
                : planTaskMapper.selectList(new LambdaQueryWrapper<PlanTask>().in(PlanTask::getPlanId, planIds));

        // ── 按天聚合 ─────────────────────────────────────────────
        Map<LocalDate, List<EmotionRecord>> byDayEmotion = new TreeMap<>();
        Map<LocalDate, double[]> moodAgg = new HashMap<>(); // [sum, count]
        Map<LocalDate, Integer> focusByDate = new HashMap<>();
        Map<LocalDate, Integer> checkinMinutes = new HashMap<>();
        Set<LocalDate> checkinDays = new HashSet<>();
        Map<LocalDate, Integer> messagesByDate = new HashMap<>();
        Map<LocalDate, Integer> nightEvents7d = new HashMap<>();
        int nightCount7d = 0;
        int earlyCount7d = 0;
        LocalDate weekStart = today.minusDays(6);

        for (EmotionRecord r : emotions) {
            LocalDate d = localDate(r.getCreatedAt());
            if (d == null) {
                continue;
            }
            byDayEmotion.computeIfAbsent(d, k -> new ArrayList<>()).add(r);
            double[] agg = moodAgg.computeIfAbsent(d, k -> new double[2]);
            agg[0] += moodScore(r.getEmotion());
            agg[1] += 1;
            if (!d.isBefore(weekStart)) {
                int h = localHour(r.getCreatedAt());
                if (isNight(h)) {
                    nightCount7d++;
                } else if (isEarly(h)) {
                    earlyCount7d++;
                }
            }
        }
        for (PlanCheckin c : checkins) {
            if (c.getCheckDate() == null) {
                continue;
            }
            checkinDays.add(c.getCheckDate());
            checkinMinutes.merge(c.getCheckDate(), c.getMinutes() == null ? 0 : c.getMinutes(), Integer::sum);
        }
        for (StudySession s : sessions) {
            if (s.getStudyDate() == null) {
                continue;
            }
            if (s.getMode() != null && !"focus".equalsIgnoreCase(s.getMode())) {
                continue;
            }
            int minutes = s.getActualMinutes() == null ? 0 : Math.max(0, s.getActualMinutes());
            focusByDate.merge(s.getStudyDate(), minutes, Integer::sum);
            if (!s.getStudyDate().isBefore(weekStart) && s.getStartedAt() != null) {
                int h = localHour(s.getStartedAt());
                if (isNight(h)) {
                    nightCount7d++;
                } else if (isEarly(h)) {
                    earlyCount7d++;
                }
            }
        }
        for (LearningEvent e : events) {
            if (e.getOccurredAt() == null) {
                continue;
            }
            LocalDate d = localDate(e.getOccurredAt());
            if (d == null) {
                continue;
            }
            if (!d.isBefore(weekStart)) {
                int h = localHour(e.getOccurredAt());
                if (isNight(h)) {
                    nightCount7d++;
                } else if (isEarly(h)) {
                    earlyCount7d++;
                }
            }
        }
        for (Message m : messages) {
            if (m.getCreatedAt() == null) {
                continue;
            }
            LocalDate d = localDate(m.getCreatedAt());
            if (d == null) {
                continue;
            }
            messagesByDate.merge(d, 1, Integer::sum);
            if (!d.isBefore(weekStart)) {
                int h = localHour(m.getCreatedAt());
                if (isNight(h)) {
                    nightCount7d++;
                } else if (isEarly(h)) {
                    earlyCount7d++;
                }
            }
        }

        // ── 曲线 ─────────────────────────────────────────────
        List<Map<String, Object>> curve = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(today); d = d.plusDays(1)) {
            double[] agg = moodAgg.get(d);
            List<EmotionRecord> list = byDayEmotion.getOrDefault(d, List.of());
            String topEmotion = null;
            Map<String, Integer> cnt = new LinkedHashMap<>();
            for (EmotionRecord r : list) {
                cnt.merge(r.getEmotion(), 1, Integer::sum);
            }
            int max = -1;
            for (Map.Entry<String, Integer> en : cnt.entrySet()) {
                if (en.getValue() > max) {
                    max = en.getValue();
                    topEmotion = en.getKey();
                }
            }
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("date", d.format(MD));
            point.put("iso_date", d.toString());
            point.put("weekday", WEEK_CN[d.getDayOfWeek().getValue() - 1]);
            point.put("score", agg == null || agg[1] == 0 ? null : round(agg[0] / agg[1], 2));
            point.put("count", agg == null ? 0 : (int) agg[1]);
            point.put("emotion", topEmotion);
            point.put("emotion_label", topEmotion == null ? null : EMOTION_LABELS.getOrDefault(topEmotion, topEmotion));
            point.put("focus_minutes", focusByDate.getOrDefault(d, 0));
            point.put("checkin", checkinDays.contains(d));
            point.put("messages", messagesByDate.getOrDefault(d, 0));
            curve.add(point);
        }

        // ── 近 7 天 / 前 7 天对比 ─────────────────────────────
        LocalDate prevStart = today.minusDays(13);
        LocalDate prevEnd = today.minusDays(7);
        double[] mood7 = moodRange(start, today, moodAgg);
        double[] moodPrev = moodRange(prevStart, prevEnd, moodAgg);
        Double moodAvg7 = mood7[1] == 0 ? null : round(mood7[0] / mood7[1], 2);
        Double moodAvgPrev = moodPrev[1] == 0 ? null : round(moodPrev[0] / moodPrev[1], 2);
        Double moodDelta = moodAvg7 != null && moodAvgPrev != null ? round(moodAvg7 - moodAvgPrev, 2) : null;

        int focus7 = sumRange(focusByDate, weekStart, today);
        int focusPrev = sumRange(focusByDate, prevStart, prevEnd);
        int checkinDays7 = (int) checkinDays.stream().filter(d -> !d.isBefore(weekStart)).count();
        int checkinMinutes7 = sumRange(checkinMinutes, weekStart, today);
        int messages7 = sumRange(messagesByDate, weekStart, today);

        int checkinStreak = 0;
        LocalDate cursor = checkinDays.contains(today) ? today : today.minusDays(1);
        while (checkinDays.contains(cursor)) {
            checkinStreak++;
            cursor = cursor.minusDays(1);
        }

        int taskTotal = tasks.size();
        int taskDone = (int) tasks.stream().filter(t -> "done".equalsIgnoreCase(t.getStatus())).count();
        double taskCompletion = taskTotal == 0 ? 0 : round(taskDone * 100.0 / taskTotal, 1);

        // 作息类型
        String chronotype;
        String chronotypeLabel;
        int activityTotal = nightCount7d + earlyCount7d;
        if (activityTotal == 0 && mood7[1] == 0 && focus7 == 0) {
            chronotype = "unknown";
            chronotypeLabel = "数据积累中";
        } else if (nightCount7d >= 3 && nightCount7d >= earlyCount7d) {
            chronotype = "night_owl";
            chronotypeLabel = "夜猫型";
        } else if (earlyCount7d >= 3 && earlyCount7d > nightCount7d) {
            chronotype = "early_bird";
            chronotypeLabel = "早起型";
        } else {
            chronotype = "regular";
            chronotypeLabel = "规律型";
        }

        Map<String, Object> habits = new LinkedHashMap<>();
        habits.put("chronotype", chronotype);
        habits.put("chronotype_label", chronotypeLabel);
        habits.put("night_events_7d", nightCount7d);
        habits.put("early_events_7d", earlyCount7d);
        habits.put("focus_minutes_7d", focus7);
        habits.put("focus_minutes_prev7d", focusPrev);
        habits.put("checkin_days_7d", checkinDays7);
        habits.put("checkin_minutes_7d", checkinMinutes7);
        habits.put("checkin_streak", checkinStreak);
        habits.put("task_total", taskTotal);
        habits.put("task_done", taskDone);
        habits.put("task_completion_rate", taskCompletion);
        habits.put("messages_7d", messages7);
        habits.put("mood_avg_7d", moodAvg7);
        habits.put("mood_avg_prev7d", moodAvgPrev);
        habits.put("mood_delta", moodDelta);
        habits.put("mood_records_7d", (int) mood7[1]);

        // ── 触发事件统计 ─────────────────────────────────────
        Map<String, Integer> triggerCount = new LinkedHashMap<>();
        for (EmotionRecord r : emotions) {
            if (r.getTriggerTag() != null) {
                triggerCount.merge(r.getTriggerTag(), 1, Integer::sum);
            }
        }
        List<Map<String, Object>> triggers = new ArrayList<>();
        for (Map.Entry<String, Integer> en : triggerCount.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("tag", en.getKey());
            item.put("label", EmotionService.TRIGGER_LABELS.getOrDefault(en.getKey(), en.getKey()));
            item.put("count", en.getValue());
            triggers.add(item);
        }
        triggers.sort((a, b) -> Integer.compare((Integer) b.get("count"), (Integer) a.get("count")));

        // ── 高危急时段 / 风险窗口 ────────────────────────────
        List<Map<String, Object>> windows = new ArrayList<>();
        List<LocalDate> negativeDays = new ArrayList<>();
        for (LocalDate d = weekStart; !d.isAfter(today); d = d.plusDays(1)) {
            List<EmotionRecord> list = byDayEmotion.get(d);
            if (list == null || list.isEmpty()) {
                continue;
            }
            double[] agg = moodAgg.get(d);
            boolean hasNight = false;
            boolean hasNegative = false;
            int nightRecords = 0;
            for (EmotionRecord r : list) {
                hasNight = hasNight || isNight(localHour(r.getCreatedAt()));
                hasNegative = hasNegative || NEGATIVE.contains(r.getEmotion());
                if (isNight(localHour(r.getCreatedAt()))) {
                    nightRecords++;
                }
            }
            double avg = agg[1] == 0 ? 0 : agg[0] / agg[1];
            if (hasNight && hasNegative) {
                Map<String, Object> w = new LinkedHashMap<>();
                w.put("date", d.toString());
                w.put("type", "late_night_negative");
                w.put("level", avg <= -1.5 || nightRecords >= 2 ? "high" : "medium");
                w.put("title", "深夜 + 负面情绪");
                w.put("detail", "当天 " + nightRecords + " 条深夜情绪记录，情绪均值 " + round(avg, 1) + "；熬夜会放大低落感");
                windows.add(w);
            }
            if (avg <= -0.8) {
                negativeDays.add(d);
            }
        }
        // 连续低落日
        int runStart = 0;
        for (int i = 0; i < negativeDays.size(); i++) {
            boolean breakRun = i > 0 && negativeDays.get(i).minusDays(1).isAfter(negativeDays.get(i - 1));
            if (breakRun) {
                if (i - runStart >= 2) {
                    windows.add(negativeStreakWindow(negativeDays.subList(runStart, i)));
                }
                runStart = i;
            }
        }
        if (negativeDays.size() - runStart >= 2) {
            windows.add(negativeStreakWindow(negativeDays.subList(runStart, negativeDays.size())));
        }
        // 专注骤降
        if (focusPrev > 0 && focus7 * 2 <= focusPrev) {
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("date", today.toString());
            w.put("type", "focus_drop");
            w.put("level", "medium");
            w.put("title", "专注时长明显下降");
            w.put("detail", "近 7 天专注 " + focus7 + " 分钟，较上周（" + focusPrev + " 分钟）下降超过一半");
            windows.add(w);
        }
        // 近 3 天无任何记录 / 打卡 / 专注
        boolean anyHistory = !emotions.isEmpty() || !checkins.isEmpty() || !sessions.isEmpty();
        boolean recentActive = false;
        for (LocalDate d = today.minusDays(2); !d.isAfter(today); d = d.plusDays(1)) {
            if (!byDayEmotion.getOrDefault(d, List.of()).isEmpty() || checkinDays.contains(d)
                    || focusByDate.getOrDefault(d, 0) > 0) {
                recentActive = true;
                break;
            }
        }
        if (anyHistory && !recentActive) {
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("date", today.toString());
            w.put("type", "low_activity");
            w.put("level", "medium");
            w.put("title", "近 3 天缺少记录与打卡");
            w.put("detail", "情绪、打卡、专注均无新记录，可能处于低落或脱离节奏的状态");
            windows.add(w);
        }
        windows.sort(Comparator.comparing((Map<String, Object> m) -> "high".equals(m.get("level")) ? 0 : 1)
                .thenComparing(m -> String.valueOf(m.get("date")), Comparator.reverseOrder()));
        if (windows.size() > 5) {
            windows = new ArrayList<>(windows.subList(0, 5));
        }

        // ── 规则小结 ─────────────────────────────────────────
        StringBuilder summary = new StringBuilder();
        if (emotions.isEmpty() && checkins.isEmpty() && sessions.isEmpty()) {
            summary.append("最近 ").append(window).append(" 天还没有足够的情绪与学习记录。去情绪树洞写一条、或完成一次打卡，节律报告会越来越懂你。");
        } else {
            summary.append("最近 7 天记录了 ").append((int) mood7[1]).append(" 条情绪");
            if (moodAvg7 != null) {
                summary.append("，情绪均值 ").append(moodAvg7);
                if (moodDelta != null) {
                    summary.append(moodDelta >= 0 ? "，较上周回升 " : "，较上周下降 ")
                            .append(Math.abs(moodDelta));
                }
            }
            summary.append("；作息偏「").append(chronotypeLabel).append("」，专注 ").append(focus7)
                    .append(" 分钟、打卡 ").append(checkinDays7).append(" 天、任务完成率 ").append(taskCompletion).append("%。");
            if (!triggers.isEmpty()) {
                Map<String, Object> top = triggers.get(0);
                summary.append("最常见的触发因素是「").append(top.get("label")).append("」（")
                        .append(top.get("count")).append(" 次）。");
            }
            Map<String, Object> high = windows.stream().filter(m -> "high".equals(m.get("level"))).findFirst().orElse(null);
            if (high != null) {
                summary.append("需要留意：").append(high.get("title")).append("（").append(high.get("date")).append("）。");
            } else if (!windows.isEmpty()) {
                summary.append("需要留意：").append(windows.get(0).get("title")).append("。");
            }
        }

        List<Map<String, Object>> suggestions = new ArrayList<>();
        if (highOrStreak(windows)) {
            suggestions.add(suggestion("🤝", "找信任的人聊聊", "如果低落持续，可以发起求助或联系辅导员，不必一个人扛", "help"));
        }
        suggestions.add(suggestion("💬", "和智能体聊一聊", "把最近的情绪说给懂得倾听的它，顺便记下触发原因", "chat"));
        if ("night_owl".equals(chronotype)) {
            suggestions.add(suggestion("🌙", "把睡前 30 分钟留给放松", "夜猫型作息更容易放大低落情绪，试着把复盘提前到白天", "plan"));
        } else if (focus7 < 100) {
            suggestions.add(suggestion("🍅", "安排 1 个番茄钟", "近 7 天专注 " + focus7 + " 分钟，先从一个 25 分钟开始", "study"));
        } else {
            suggestions.add(suggestion("🎯", "推进一个小任务", "保持节奏，去学习计划里完成今天最想推进的一步", "plan"));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", window);
        out.put("range", Map.of("start", start.toString(), "end", today.toString()));
        out.put("curve", curve);
        out.put("habits", habits);
        out.put("triggers", triggers);
        out.put("high_risk_windows", windows);
        out.put("summary", summary.toString());
        out.put("suggestions", suggestions);
        return out;
    }

    private static Map<String, Object> negativeStreakWindow(List<LocalDate> days) {
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("date", days.get(days.size() - 1).toString());
        w.put("type", "negative_streak");
        w.put("level", days.size() >= 3 ? "high" : "medium");
        w.put("title", "情绪连续低落 " + days.size() + " 天");
        w.put("detail", days.get(0).toString() + " 至 " + days.get(days.size() - 1) + " 连续处于低落状态");
        return w;
    }

    private static boolean highOrStreak(List<Map<String, Object>> windows) {
        return windows.stream().anyMatch(m -> "high".equals(m.get("level"))
                || "negative_streak".equals(m.get("type")));
    }

    private static Map<String, Object> suggestion(String icon, String title, String text, String action) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("icon", icon);
        s.put("title", title);
        s.put("text", text);
        s.put("action", action);
        return s;
    }

    private static double[] moodRange(LocalDate from, LocalDate to, Map<LocalDate, double[]> agg) {
        double[] sum = new double[2];
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            double[] a = agg.get(d);
            if (a != null) {
                sum[0] += a[0];
                sum[1] += a[1];
            }
        }
        return sum;
    }

    private static int sumRange(Map<LocalDate, Integer> map, LocalDate from, LocalDate to) {
        int total = 0;
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            total += map.getOrDefault(d, 0);
        }
        return total;
    }
}
