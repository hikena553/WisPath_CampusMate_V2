package com.mian02.campus.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.care.entity.EmotionRecord;
import com.mian02.campus.module.care.mapper.EmotionRecordMapper;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.entity.StudentProject;
import com.mian02.campus.module.growth.mapper.GrowthRecordMapper;
import com.mian02.campus.module.growth.mapper.StudentProjectMapper;
import com.mian02.campus.module.plan.entity.DailyPresence;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.entity.StudySession;
import com.mian02.campus.module.plan.mapper.DailyPresenceMapper;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import com.mian02.campus.module.plan.mapper.StudySessionMapper;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI 今日报告（学生端，对齐 Python app/services/daily_report.py）：
 * 事实由服务端计算（心情/昨日回顾/任务/积累/天气），LLM 只重写文案；
 * 天气缓存 30 分钟，报告按「学生 + 日期 + 事实指纹」缓存 10 分钟。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentDailyReportService {

    private static final String CITY = "绵阳";
    private static final double LAT = 31.4677;
    private static final double LON = 104.6796;
    private static final long WEATHER_TTL_MS = 30 * 60 * 1000L;
    private static final long REPORT_TTL_MS = 10 * 60 * 1000L;

    private static final List<String> LUCKY_COLORS = List.of("雾霾蓝", "奶油黄", "薄荷绿", "藕荷紫", "珊瑚橙", "象牙白");
    private static final List<String> LUCKY_TIMES = List.of(
            "上午 9:00-11:00", "午后 14:00-16:00", "傍晚 19:00-21:00", "睡前 22:00-23:00");
    private static final List<String> LUCKY_WORDS = List.of("稳", "静", "进", "定", "轻", "韧");
    private static final String DEFAULT_MOOD_COLOR = "#9db4c8";

    private static final Map<String, String[]> MOOD_META = Map.of(
            "happy", new String[]{"开心", "😄", "5", "#f0a04b"},
            "surprised", new String[]{"惊喜", "🤩", "4", "#e8845b"},
            "neutral", new String[]{"平静", "😌", "3", "#6f9fc4"},
            "sad", new String[]{"难过", "😔", "2", "#7c8db5"},
            "fearful", new String[]{"担忧", "😟", "2", "#8b7fb0"},
            "angry", new String[]{"生气", "😠", "1", "#d96557"},
            "disgusted", new String[]{"烦躁", "😖", "1", "#b98a6b"});

    private static final Map<Integer, String[]> WEATHER_CODES = Map.ofEntries(
            Map.entry(0, new String[]{"晴", "☀️"}), Map.entry(1, new String[]{"大部晴朗", "🌤️"}),
            Map.entry(2, new String[]{"多云", "⛅"}), Map.entry(3, new String[]{"阴", "☁️"}),
            Map.entry(45, new String[]{"有雾", "🌫️"}), Map.entry(48, new String[]{"雾凇", "🌫️"}),
            Map.entry(51, new String[]{"小毛毛雨", "🌦️"}), Map.entry(53, new String[]{"毛毛雨", "🌦️"}),
            Map.entry(55, new String[]{"浓毛毛雨", "🌧️"}), Map.entry(61, new String[]{"小雨", "🌧️"}),
            Map.entry(63, new String[]{"中雨", "🌧️"}), Map.entry(65, new String[]{"大雨", "🌧️"}),
            Map.entry(66, new String[]{"冻雨", "🌧️"}), Map.entry(67, new String[]{"强冻雨", "🌧️"}),
            Map.entry(71, new String[]{"小雪", "🌨️"}), Map.entry(73, new String[]{"中雪", "🌨️"}),
            Map.entry(75, new String[]{"大雪", "🌨️"}), Map.entry(77, new String[]{"雪粒", "🌨️"}),
            Map.entry(80, new String[]{"阵雨", "🌦️"}), Map.entry(81, new String[]{"强阵雨", "🌧️"}),
            Map.entry(82, new String[]{"暴雨", "⛈️"}), Map.entry(85, new String[]{"阵雪", "🌨️"}),
            Map.entry(86, new String[]{"强阵雪", "🌨️"}), Map.entry(95, new String[]{"雷阵雨", "⛈️"}),
            Map.entry(96, new String[]{"雷雨伴冰雹", "⛈️"}), Map.entry(99, new String[]{"强雷雨冰雹", "⛈️"}));

    private static final Set<String> NOTICE_TRIGGERS = Set.of(
            "leave_pending", "leave_result", "class_soon", "class_today",
            "notification", "escalation", "crisis_escalation",
            "milestone_reached", "prolonged_inactivity", "growth_record_gap");

    private static final List<String> SECTION_KEYS = List.of("review", "today", "task", "mood", "weather", "achievement");
    private static final Map<String, Integer> ITEM_LIMITS = Map.of("review", 2, "today", 3);

    private final EmotionRecordMapper emotionRecordMapper;
    private final PlanCheckinMapper planCheckinMapper;
    private final PlanTaskMapper planTaskMapper;
    private final StudyPlanMapper studyPlanMapper;
    private final GrowthRecordMapper growthRecordMapper;
    private final StudentProjectMapper studentProjectMapper;
    private final DailyPresenceMapper dailyPresenceMapper;
    private final StudySessionMapper studySessionMapper;
    private final AgentLlmService llmService;
    private final AgentProactiveService proactiveService;

    private final ObjectMapper mapper = AgentTextUtil.mapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final Map<String, WeatherEntry> weatherCache = new ConcurrentHashMap<>();
    private final Map<String, ReportEntry> reportCache = new ConcurrentHashMap<>();

    private record WeatherEntry(long ts, Map<String, Object> report) {
    }

    private record ReportEntry(long ts, Map<String, Object> report) {
    }

    // ==================== 天气 ====================

    public Map<String, Object> getWeather() {
        long now = System.currentTimeMillis();
        WeatherEntry hit = weatherCache.get(CITY);
        if (hit != null && now - hit.ts() < WEATHER_TTL_MS) {
            return hit.report();
        }
        try {
            String url = "https://api.open-meteo.com/v1/forecast?latitude=" + LAT
                    + "&longitude=" + LON
                    + "&current=" + enc("temperature_2m,weather_code,apparent_temperature")
                    + "&daily=" + enc("temperature_2m_max,temperature_2m_min,precipitation_probability_max")
                    + "&timezone=" + enc("Asia/Shanghai") + "&forecast_days=1";
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(4))
                    .GET().build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("HTTP " + resp.statusCode());
            }
            Map<String, Object> data = mapper.readValue(resp.body(), Map.class);
            Map<String, Object> cur = asMap(data.get("current"));
            Map<String, Object> daily = asMap(data.get("daily"));
            int code = (int) doubleOf(cur.getOrDefault("weather_code", -1), -1);
            String[] meta = WEATHER_CODES.getOrDefault(code, new String[]{"天气多变", "🌡️"});
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("city", CITY);
            report.put("temp", AgentTextUtil.roundInt(doubleOf(cur.get("temperature_2m"), 0)));
            report.put("feels", AgentTextUtil.roundInt(doubleOf(cur.get("apparent_temperature"), 0)));
            report.put("desc", meta[0]);
            report.put("emoji", meta[1]);
            report.put("high", AgentTextUtil.roundInt(firstListNumber(daily.get("temperature_2m_max"))));
            report.put("low", AgentTextUtil.roundInt(firstListNumber(daily.get("temperature_2m_min"))));
            report.put("rain", (int) firstListNumber(daily.get("precipitation_probability_max")));
            weatherCache.put(CITY, new WeatherEntry(now, report));
            return report;
        } catch (Exception e) {
            log.info("[今日报告] 天气获取失败，降级跳过: {}", e.getMessage());
            return null;
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : new LinkedHashMap<>();
    }

    private static double firstListNumber(Object raw) {
        if (raw instanceof List<?> list && !list.isEmpty()) {
            Object first = list.get(0);
            if (first instanceof Number n) {
                return n.doubleValue();
            }
        }
        return 0;
    }

    private static double doubleOf(Object o, double def) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        if (o != null) {
            try {
                return Double.parseDouble(String.valueOf(o));
            } catch (Exception ignored) {
            }
        }
        return def;
    }

    // ==================== 心情 / 昨日回顾 / 事实 ====================

    private static String[] moodMeta(String emotion) {
        String[] meta = MOOD_META.get(emotion == null ? "" : emotion);
        if (meta == null) {
            return new String[]{emotion == null ? "" : emotion, "🙂", "3", DEFAULT_MOOD_COLOR};
        }
        return meta;
    }

    private Map<String, Object> recentMood(User user) {
        LocalDate today = AgentTextUtil.localToday();
        List<EmotionRecord> rows = emotionRecordMapper.selectList(new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getUserId, user.getId())
                .orderByDesc(EmotionRecord::getCreatedAt)
                .last("LIMIT 30"));
        EmotionRecord todayRow = null;
        LocalDateTime todayLocal = null;
        EmotionRecord nightRow = null;
        LocalDateTime nightLocal = null;
        for (EmotionRecord r : rows) {
            LocalDateTime local = AgentTextUtil.utcNaiveToLocal(r.getCreatedAt());
            if (local == null) {
                continue;
            }
            if (local.toLocalDate().equals(today)) {
                todayRow = r;
                todayLocal = local;
                break;
            }
            if (local.toLocalDate().equals(today.minusDays(1)) && local.getHour() >= 18 && nightRow == null) {
                nightRow = r;
                nightLocal = local;
            }
            if (local.toLocalDate().isBefore(today.minusDays(1))) {
                break;
            }
        }
        if (todayRow == null && nightRow == null) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("from", "none");
            out.put("label", "");
            out.put("emoji", "🫧");
            out.put("score", 3);
            out.put("at", "");
            out.put("color", DEFAULT_MOOD_COLOR);
            return out;
        }
        EmotionRecord row = todayRow != null ? todayRow : nightRow;
        LocalDateTime local = todayRow != null ? todayLocal : nightLocal;
        String source = todayRow != null ? "today" : "last_night";
        String[] meta = moodMeta(row.getEmotion());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", source);
        out.put("emotion", row.getEmotion());
        out.put("label", meta[0]);
        out.put("emoji", meta[1]);
        out.put("score", Integer.parseInt(meta[2]));
        out.put("at", "last_night".equals(source)
                ? String.format("%02d-%02d %02d:%02d", local.getMonthValue(), local.getDayOfMonth(),
                local.getHour(), local.getMinute())
                : String.format("%02d:%02d", local.getHour(), local.getMinute()));
        out.put("color", meta[3]);
        return out;
    }

    private Map<String, Object> yesterdayReview(User user, LocalDate today, List<PlanTask> pending) {
        LocalDate yesterday = today.minusDays(1);
        List<PlanCheckin> checkins = planCheckinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, user.getId())
                .eq(PlanCheckin::getCheckDate, yesterday));
        List<Integer> taskIds = new ArrayList<>();
        for (PlanCheckin c : checkins) {
            if (c.getTaskId() != null) {
                taskIds.add(c.getTaskId());
            }
        }
        List<String> titles = new ArrayList<>();
        if (!taskIds.isEmpty()) {
            List<PlanTask> tasks = planTaskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                    .in(PlanTask::getId, taskIds));
            for (PlanTask t : tasks) {
                if (t.getTitle() != null && !t.getTitle().isEmpty() && !titles.contains(t.getTitle())) {
                    titles.add(t.getTitle());
                }
            }
        }
        Map<String, Object> mood = null;
        List<EmotionRecord> rows = emotionRecordMapper.selectList(new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getUserId, user.getId())
                .orderByDesc(EmotionRecord::getCreatedAt)
                .last("LIMIT 20"));
        for (EmotionRecord r : rows) {
            LocalDateTime local = AgentTextUtil.utcNaiveToLocal(r.getCreatedAt());
            if (local == null) {
                continue;
            }
            if (local.toLocalDate().equals(yesterday)) {
                String[] meta = moodMeta(r.getEmotion());
                mood = new LinkedHashMap<>();
                mood.put("label", meta[0]);
                mood.put("emoji", meta[1]);
                mood.put("at", String.format("%02d:%02d", local.getHour(), local.getMinute()));
                break;
            }
            if (local.toLocalDate().isBefore(yesterday)) {
                break;
            }
        }
        List<PlanTask> unfinished = new ArrayList<>();
        for (PlanTask t : pending) {
            if (yesterday.equals(t.getDueDate())) {
                unfinished.add(t);
            }
        }
        int minutes = 0;
        for (PlanCheckin c : checkins) {
            minutes += c.getMinutes() == null ? 0 : c.getMinutes();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("checkin_count", checkins.size());
        out.put("minutes", minutes);
        out.put("task_titles", titles.size() > 3 ? new ArrayList<>(titles.subList(0, 3)) : titles);
        out.put("mood", mood);
        out.put("unfinished_count", unfinished.size());
        List<String> unfinishedTitles = new ArrayList<>();
        for (int i = 0; i < Math.min(2, unfinished.size()); i++) {
            unfinishedTitles.add(unfinished.get(i).getTitle());
        }
        out.put("unfinished_titles", unfinishedTitles);
        return out;
    }

    private Map<String, Object> computeStreak(int studentId, LocalDate today) {
        Set<LocalDate> days = new HashSet<>();
        for (PlanCheckin c : planCheckinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, studentId))) {
            if (c.getCheckDate() != null) {
                days.add(c.getCheckDate());
            }
        }
        for (DailyPresence p : dailyPresenceMapper.selectList(new LambdaQueryWrapper<DailyPresence>()
                .eq(DailyPresence::getStudentId, studentId))) {
            if (p.getCheckDate() != null) {
                days.add(p.getCheckDate());
            }
        }
        for (StudySession s : studySessionMapper.selectList(new LambdaQueryWrapper<StudySession>()
                .eq(StudySession::getStudentId, studentId)
                .eq(StudySession::getMode, "focus")
                .ge(StudySession::getActualMinutes, 5))) {
            if (s.getStudyDate() != null) {
                days.add(s.getStudyDate());
            }
        }
        int current = 0;
        LocalDate cursor = days.contains(today) ? today : today.minusDays(1);
        while (days.contains(cursor)) {
            current++;
            cursor = cursor.minusDays(1);
        }
        int longest = 0;
        int run = 0;
        LocalDate prev = null;
        List<LocalDate> sorted = new ArrayList<>(days);
        sorted.sort(Comparator.naturalOrder());
        for (LocalDate d : sorted) {
            run = prev != null && java.time.temporal.ChronoUnit.DAYS.between(prev, d) == 1 ? run + 1 : 1;
            longest = Math.max(longest, run);
            prev = d;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("current", current);
        out.put("longest", longest);
        return out;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> collectFacts(User user) {
        LocalDate today = AgentTextUtil.localToday();
        List<StudyPlan> plans = studyPlanMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, user.getId()));
        List<Integer> planIds = plans.stream().map(StudyPlan::getId).toList();
        List<PlanTask> pending = new ArrayList<>();
        long doneTotal = 0;
        if (!planIds.isEmpty()) {
            pending = planTaskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                    .in(PlanTask::getPlanId, planIds)
                    .ne(PlanTask::getStatus, "DONE"));
            Long cnt = planTaskMapper.selectCount(new LambdaQueryWrapper<PlanTask>()
                    .in(PlanTask::getPlanId, planIds)
                    .eq(PlanTask::getStatus, "DONE"));
            doneTotal = cnt == null ? 0 : cnt;
        }
        List<PlanTask> dueToday = new ArrayList<>();
        List<PlanTask> overdue = new ArrayList<>();
        for (PlanTask t : pending) {
            if (today.equals(t.getDueDate())) {
                dueToday.add(t);
            }
            if (t.getDueDate() != null && t.getDueDate().isBefore(today)) {
                overdue.add(t);
            }
        }
        overdue.sort(Comparator.comparing(PlanTask::getDueDate));
        List<PlanCheckin> checkinsToday = planCheckinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, user.getId())
                .eq(PlanCheckin::getCheckDate, today));
        Map<String, Object> streak = computeStreak(user.getId(), today);
        List<GrowthRecord> records = growthRecordMapper.selectList(new LambdaQueryWrapper<GrowthRecord>()
                .eq(GrowthRecord::getStudentId, user.getId()));
        Long projects = studentProjectMapper.selectCount(new LambdaQueryWrapper<StudentProject>()
                .eq(StudentProject::getStudentId, user.getId()));
        GrowthRecord latestRecord = null;
        for (GrowthRecord r : records) {
            if (r.getDate() != null && (latestRecord == null || r.getDate().isAfter(latestRecord.getDate()))) {
                latestRecord = r;
            }
        }
        int minutesToday = 0;
        for (PlanCheckin c : checkinsToday) {
            minutesToday += c.getMinutes() == null ? 0 : c.getMinutes();
        }
        Map<String, Object> mood = recentMood(user);
        Map<String, Object> yesterday = yesterdayReview(user, today, pending);

        List<String> dueTitles = new ArrayList<>();
        for (int i = 0; i < Math.min(3, dueToday.size()); i++) {
            dueTitles.add(dueToday.get(i).getTitle());
        }
        List<String> overdueTitles = new ArrayList<>();
        for (int i = 0; i < Math.min(3, overdue.size()); i++) {
            overdueTitles.add(overdue.get(i).getTitle());
        }
        Map<String, Object> tasks = new LinkedHashMap<>();
        tasks.put("due_today_count", dueToday.size());
        tasks.put("due_today_titles", dueTitles);
        tasks.put("overdue_count", overdue.size());
        tasks.put("overdue_titles", overdueTitles);
        tasks.put("overdue_days", overdue.isEmpty() ? 0
                : java.time.temporal.ChronoUnit.DAYS.between(overdue.get(0).getDueDate(), today));

        Map<String, Object> progress = new LinkedHashMap<>();
        progress.put("checkin_today", checkinsToday.size());
        progress.put("minutes_today", minutesToday);
        progress.put("streak", streak.get("current"));
        progress.put("streak_best", streak.get("longest"));
        progress.put("done_total", doneTotal);
        progress.put("records", records.size());
        progress.put("projects", projects == null ? 0 : projects);
        progress.put("latest_record", latestRecord == null ? null : latestRecord.getTitle());
        progress.put("latest_record_date", latestRecord == null ? null : latestRecord.getDate().toString());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", today.toString());
        out.put("mood", mood);
        out.put("yesterday", yesterday);
        out.put("tasks", tasks);
        out.put("progress", progress);
        return out;
    }

    // ==================== 运势 / 规则文案 ====================

    public static String fingerprint(Map<String, Object> facts, Map<String, Object> weather) {
        Map<String, Object> t = asMap(facts.get("tasks"));
        Map<String, Object> p = asMap(facts.get("progress"));
        Map<String, Object> y = asMap(facts.get("yesterday"));
        Map<String, Object> mood = asMap(facts.get("mood"));
        return facts.get("date") + "|" + mood.get("emotion") + "|" + mood.get("from")
                + "|" + t.get("due_today_count") + "|" + t.get("overdue_count")
                + "|" + p.get("checkin_today") + "|" + p.get("records")
                + "|" + y.get("checkin_count") + "|" + y.get("unfinished_count")
                + "|" + (weather == null ? null : weather.get("temp"))
                + "|" + (weather == null ? null : weather.get("desc"));
    }

    private Map<String, Object> fortune(Map<String, Object> facts, Map<String, Object> weather, User user) {
        String today = String.valueOf(facts.get("date"));
        Map<String, Object> p = asMap(facts.get("progress"));
        Map<String, Object> t = asMap(facts.get("tasks"));
        Map<String, Object> mood = asMap(facts.get("mood"));
        int moodScore = mood.get("score") instanceof Number n ? n.intValue() : 3;
        int add = switch (moodScore) {
            case 5 -> 14;
            case 4 -> 10;
            case 3 -> 6;
            case 2 -> 2;
            case 1 -> 0;
            default -> 4;
        };
        int score = 62 + add;
        score += ((Number) p.get("checkin_today")).intValue() > 0 ? 6 : 0;
        int overdueCount = ((Number) t.get("overdue_count")).intValue();
        score += overdueCount > 0 ? -Math.min(12, overdueCount * 4) : 4;
        if (weather != null) {
            int rain = ((Number) weather.get("rain")).intValue();
            score += rain < 40 ? 3 : -3;
        }
        score = Math.max(52, Math.min(96, score));
        String level;
        if (score >= 90) {
            level = "上上签";
        } else if (score >= 80) {
            level = "上签";
        } else if (score >= 70) {
            level = "中签";
        } else if (score >= 60) {
            level = "平签";
        } else {
            level = "缓行签";
        }
        Map<String, String> summaries = Map.of(
                "上上签", "顺得很，把最难的那件事放到状态最好的时段。",
                "上签", "节奏不错，先做一件小事把状态推起来。",
                "中签", "稳着来，专注一小段就会顺，不用赶。",
                "平签", "别急着铺开，先清掉一件一直拖着的事。",
                "缓行签", "今天适合减量，完成一件算一件。");
        PyRandom rng = new PyRandom(user.getId() + "-" + today);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("level", level);
        out.put("score", score);
        out.put("keyword", rng.choice(LUCKY_WORDS));
        out.put("summary", summaries.getOrDefault(level, ""));
        out.put("lucky_color", rng.choice(LUCKY_COLORS));
        out.put("lucky_time", rng.choice(LUCKY_TIMES));
        return out;
    }

    private List<String> reviewItems(Map<String, Object> facts) {
        Map<String, Object> y = asMap(facts.get("yesterday"));
        int checkin = ((Number) y.get("checkin_count")).intValue();
        @SuppressWarnings("unchecked")
        List<String> taskTitles = (List<String>) y.get("task_titles");
        Map<String, Object> mood = y.get("mood") instanceof Map<?, ?> m ? asMap(m) : null;
        List<String> items = new ArrayList<>();
        if (checkin > 0) {
            String text = "昨天完成 ==" + checkin + " 个任务==、投入 " + y.get("minutes") + " 分钟";
            if (!taskTitles.isEmpty()) {
                text += "，其中做了「" + taskTitles.get(0) + "」";
            }
            if (mood != null) {
                text += "；心情是「" + mood.get("label") + "」" + mood.get("emoji");
            }
            text += "，这个节奏今天可以接着用。";
            items.add(text);
        } else if (mood != null) {
            items.add("昨天没有打卡记录，心情是「" + mood.get("label") + "」" + mood.get("emoji")
                    + "，__今天先补一个最小目标__ 把节奏接回来。");
        } else {
            items.add("昨天没有打卡也没有心情记录，__今天从一件 25 分钟的小事开始__，先把连续性接上。");
        }
        int unfinished = ((Number) y.get("unfinished_count")).intValue();
        if (unfinished > 0) {
            @SuppressWarnings("unchecked")
            List<String> unfinishedTitles = (List<String>) y.get("unfinished_titles");
            items.add("昨天还有 __" + unfinished + " 项没做完__（如「" + unfinishedTitles.get(0)
                    + "」），今天优先补 1 项，==不要一次全部重开==。");
        } else {
            items.add("昨天到期的任务没有堆积，==今天可以顺着计划往前走==，不用回头补课。");
        }
        return items;
    }

    private List<String> todaySchedule(Map<String, Object> facts, Map<String, Object> weather,
                                       Map<String, Object> fortune) {
        Map<String, Object> t = asMap(facts.get("tasks"));
        Map<String, Object> y = asMap(facts.get("yesterday"));
        int overdueCount = ((Number) t.get("overdue_count")).intValue();
        int dueTodayCount = ((Number) t.get("due_today_count")).intValue();
        int unfinished = ((Number) y.get("unfinished_count")).intValue();
        List<String> items = new ArrayList<>();
        if (overdueCount > 0) {
            @SuppressWarnings("unchecked")
            List<String> overdueTitles = (List<String>) t.get("overdue_titles");
            items.add("09:00-10:00 先清 1 项遗留任务「" + overdueTitles.get(0)
                    + "」，用 2 个 25 分钟专注块收口");
        } else if (dueTodayCount > 0) {
            @SuppressWarnings("unchecked")
            List<String> dueTitles = (List<String>) t.get("due_today_titles");
            items.add("09:30-10:30 先推进今天到期的「" + dueTitles.get(0)
                    + "」，==完成前不开新任务==");
        } else if (unfinished > 0) {
            @SuppressWarnings("unchecked")
            List<String> unfinishedTitles = (List<String>) y.get("unfinished_titles");
            items.add("09:30-10:30 把昨天没做完的「" + unfinishedTitles.get(0)
                    + "」补上，避免越积越多");
        } else {
            items.add("10:00-10:30 提前推进明天最重的一项，==把节奏往前挪半天==");
        }
        String slot = fortune.get("lucky_time") == null ? "午后" : String.valueOf(fortune.get("lucky_time"));
        items.add("==" + slot + " 安排 1 个 50 分钟深度块==，只做今天最需要专注的一件事，中途不看消息");
        int rain = weather == null ? 0 : ((Number) weather.get("rain")).intValue();
        if (weather != null && rain >= 40) {
            items.add("降水概率 " + rain + "%，出门带伞、户外安排换到室内；"
                    + "20:30-20:45 花 15 分钟复盘并记一条成长记录");
        } else {
            items.add("午间留 20 分钟到户外走一走；20:30-20:45 花 15 分钟复盘，记一条成长记录");
        }
        return items;
    }

    private List<Map<String, Object>> ruleSections(Map<String, Object> facts, Map<String, Object> weather,
                                                   Map<String, Object> fortune) {
        Map<String, Object> mood = asMap(facts.get("mood"));
        Map<String, Object> t = asMap(facts.get("tasks"));
        Map<String, Object> p = asMap(facts.get("progress"));
        List<String> moodItems = new ArrayList<>();
        if ("today".equals(mood.get("from"))) {
            moodItems.add("今天 " + mood.get("at") + " 记录的心情是「" + mood.get("label") + "」" + mood.get("emoji")
                    + "，==就按这个节奏来==，别硬逼自己超频。");
        } else if ("last_night".equals(mood.get("from"))) {
            moodItems.add("今天还没记录心情，沿用昨晚（" + mood.get("at") + "）的「" + mood.get("label") + "」"
                    + mood.get("emoji") + "；__如果今天感觉变了，记得重新点一下心情__，建议会跟着变。");
        } else {
            moodItems.add("还没有心情记录，__点一下「此刻的心情」__，AI 才能按你的状态给建议。");
        }

        List<String> taskItems = new ArrayList<>();
        int overdueCount = ((Number) t.get("overdue_count")).intValue();
        int dueTodayCount = ((Number) t.get("due_today_count")).intValue();
        if (overdueCount > 0) {
            @SuppressWarnings("unchecked")
            List<String> overdueTitles = (List<String>) t.get("overdue_titles");
            taskItems.add("有 __" + overdueCount + " 项遗留任务__ 还没清，最久的一项是「" + overdueTitles.get(0)
                    + "」，已经拖了 " + t.get("overdue_days") + " 天，==今天先清 1 项就够==。");
        }
        if (dueTodayCount > 0) {
            @SuppressWarnings("unchecked")
            List<String> dueTitles = (List<String>) t.get("due_today_titles");
            taskItems.add("今天到期 ==" + dueTodayCount + " 项==，先啃「" + dueTitles.get(0)
                    + "」，做完再开新的，避免同时开太多线程。");
        }
        if (taskItems.isEmpty()) {
            taskItems.add("今天没有到期任务，==适合提前推进明天的 1 项==，把节奏往前挪半天。");
        }

        List<String> progressItems = new ArrayList<>();
        int checkinToday = ((Number) p.get("checkin_today")).intValue();
        int streak = ((Number) p.get("streak")).intValue();
        if (checkinToday > 0) {
            progressItems.add("今天已打卡 ==" + checkinToday + " 次==、投入 " + p.get("minutes_today")
                    + " 分钟；连续打卡 " + streak + " 天，__最长纪录 " + p.get("streak_best") + " 天__。");
        } else if (streak > 0) {
            progressItems.add("连续打卡已经到 __" + streak + " 天__，==今天补一次就能接上==，别让纪录断在今天。");
        } else {
            progressItems.add("今天还没有打卡，==从最小的一项任务开始==，先让连击从 0 变成 1。");
        }
        int records = ((Number) p.get("records")).intValue();
        int projects = ((Number) p.get("projects")).intValue();
        if (records > 0 || projects > 0) {
            progressItems.add("成长档案里已经沉淀 " + records + " 条记录、" + projects + " 段项目"
                    + (p.get("latest_record") != null ? "，最近一条是「" + p.get("latest_record") + "」" : "")
                    + "，这些都是你自己的底牌。");
        }

        List<String> weatherItems = new ArrayList<>();
        if (weather != null) {
            int rain = ((Number) weather.get("rain")).intValue();
            String advice = rain < 40 ? "适合安排 20 分钟户外走动" : "==记得带伞==，通勤多留 10 分钟";
            weatherItems.add(weather.get("city") + " " + weather.get("temp") + "℃ " + weather.get("desc")
                    + weather.get("emoji") + "，" + weather.get("low") + "~" + weather.get("high") + "℃，降水概率 "
                    + rain + "%，" + advice + "。");
        } else {
            weatherItems.add("__天气数据暂时取不到__，出门前看一眼窗外或天气 App 再定行程。");
        }

        List<Map<String, Object>> out = new ArrayList<>();
        out.add(section("review", "昨日回顾", limit(reviewItems(facts), 2)));
        out.add(section("today", "今日学习安排", limit(todaySchedule(facts, weather, fortune), 3)));
        out.add(section("task", "任务焦点", limit(taskItems, 2)));
        out.add(section("mood", "心情状态", limit(moodItems, 2)));
        out.add(section("weather", "天气与安排", limit(weatherItems, 2)));
        out.add(section("achievement", "已实现", limit(progressItems, 2)));
        return out;
    }

    private static List<String> limit(List<String> items, int n) {
        return items.size() > n ? new ArrayList<>(items.subList(0, n)) : items;
    }

    private static Map<String, Object> section(String key, String title, List<String> items) {
        Map<String, Object> sec = new LinkedHashMap<>();
        sec.put("key", key);
        sec.put("title", title);
        sec.put("items", items);
        return sec;
    }

    public static String factsText(Map<String, Object> facts, Map<String, Object> weather, Map<String, Object> fortune) {
        Map<String, Object> mood = asMap(facts.get("mood"));
        Map<String, Object> t = asMap(facts.get("tasks"));
        Map<String, Object> p = asMap(facts.get("progress"));
        Map<String, Object> y = asMap(facts.get("yesterday"));
        String moodLine;
        if ("today".equals(mood.get("from"))) {
            moodLine = "今日心情：" + mood.get("label") + "（来源：今日记录 " + mood.get("at") + "）";
        } else if ("last_night".equals(mood.get("from"))) {
            moodLine = "今日心情：沿用昨晚 " + mood.get("at") + " 的「" + mood.get("label") + "」";
        } else {
            moodLine = "今日心情：无记录";
        }
        @SuppressWarnings("unchecked")
        List<String> yTitles = (List<String>) y.get("task_titles");
        @SuppressWarnings("unchecked")
        List<String> yUnfinished = (List<String>) y.get("unfinished_titles");
        @SuppressWarnings("unchecked")
        List<String> dueTitles = (List<String>) t.get("due_today_titles");
        @SuppressWarnings("unchecked")
        List<String> overdueTitles = (List<String>) t.get("overdue_titles");
        Map<String, Object> yMood = y.get("mood") instanceof Map<?, ?> m ? asMap(m) : null;
        String yesterdayLine = "昨日完成：打卡 " + y.get("checkin_count") + " 次、投入 " + y.get("minutes") + " 分钟"
                + (!yTitles.isEmpty() ? "，做过「" + String.join("、", yTitles) + "」" : "")
                + (yMood != null ? "；昨日心情「" + yMood.get("label") + "」" : "；昨日无心情记录")
                + (((Number) y.get("unfinished_count")).intValue() > 0
                ? "；昨日到期未完成 " + y.get("unfinished_count") + " 项（" + String.join("、", yUnfinished) + "）"
                : "；昨日到期任务没有堆积");
        String weatherLine = weather != null
                ? "天气：" + weather.get("city") + " " + weather.get("temp") + "℃ " + weather.get("desc")
                + "，" + weather.get("low") + "~" + weather.get("high") + "℃，降水概率 " + weather.get("rain") + "%"
                : "天气：数据不可用";
        String dueLine = "今日到期任务：" + t.get("due_today_count") + " 项（"
                + (dueTitles.isEmpty() ? "无" : String.join("、", dueTitles)) + "）";
        String overdueLine = "遗留逾期任务：" + t.get("overdue_count") + " 项（"
                + (overdueTitles.isEmpty() ? "无" : String.join("、", overdueTitles)) + "）";
        String achieve = "已实现：完成任务 " + p.get("done_total") + " 项，成长记录 " + p.get("records")
                + " 条，项目 " + p.get("projects") + " 段"
                + (p.get("latest_record") != null ? "，最近一条成长记录：" + p.get("latest_record") : "");
        return String.join("\n",
                "日期：" + facts.get("date"),
                moodLine,
                yesterdayLine,
                dueLine,
                overdueLine,
                weatherLine,
                "今日打卡：" + p.get("checkin_today") + " 次，" + p.get("minutes_today")
                        + " 分钟；连续 " + p.get("streak") + " 天，最长 " + p.get("streak_best") + " 天",
                achieve,
                "系统给出的运势基调：" + fortune.get("level") + "（" + fortune.get("score") + " 分），"
                        + "关键词「" + fortune.get("keyword") + "」，黄金时段 " + fortune.get("lucky_time"));
    }

    private Map<String, Object> llmSections(Map<String, Object> facts, Map<String, Object> weather,
                                            Map<String, Object> fortune, User user) {
        try {
            String studentName = user.getName() == null || user.getName().isEmpty() ? "同学" : user.getName();
            String prompt = AgentPromptService.buildDailyReportPrompt(studentName,
                    factsText(facts, weather, fortune));
            String text = llmService.complete(prompt, 0.7, 900);
            Map<String, Object> data = AgentTextUtil.parseJsonObject(text);
            if (data == null) {
                return null;
            }
            List<Map<String, Object>> sections = new ArrayList<>();
            Object rawSections = data.get("sections");
            if (rawSections instanceof List<?> list) {
                for (Object raw : list) {
                    if (!(raw instanceof Map<?, ?> sec)) {
                        continue;
                    }
                    Object keyObj = sec.get("key");
                    if (keyObj == null || !SECTION_KEYS.contains(String.valueOf(keyObj))) {
                        continue;
                    }
                    String key = String.valueOf(keyObj);
                    List<String> items = new ArrayList<>();
                    Object rawItems = sec.get("items");
                    if (rawItems instanceof List<?> itemList) {
                        for (Object item : itemList) {
                            if (item == null) {
                                continue;
                            }
                            String s = String.valueOf(item).strip();
                            if (!s.isEmpty()) {
                                items.add(s);
                            }
                        }
                    }
                    if (items.isEmpty()) {
                        continue;
                    }
                    int lim = ITEM_LIMITS.getOrDefault(key, 2);
                    String title = sec.get("title") == null ? "" : String.valueOf(sec.get("title")).strip();
                    if (title.isEmpty()) {
                        title = key;
                    }
                    sections.add(section(key, title, limit(items, lim)));
                }
            }
            if (sections.size() < 2) {
                return null;
            }
            Map<String, Object> fortunePatch = new LinkedHashMap<>();
            Object rawFortune = data.get("fortune");
            if (rawFortune instanceof Map<?, ?> f) {
                Object kw = f.get("keyword");
                Object sm = f.get("summary");
                String keyword = kw == null ? "" : String.valueOf(kw).strip();
                String summary = sm == null ? "" : String.valueOf(sm).strip();
                if (keyword.length() > 6) {
                    keyword = keyword.substring(0, 6);
                }
                if (summary.length() > 60) {
                    summary = summary.substring(0, 60);
                }
                if (!keyword.isEmpty()) {
                    fortunePatch.put("keyword", keyword);
                }
                if (!summary.isEmpty()) {
                    fortunePatch.put("summary", summary);
                }
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("sections", sections);
            out.put("fortune", fortunePatch);
            return out;
        } catch (Exception e) {
            log.info("[今日报告] LLM 生成失败，降级为规则文案: {}", e.getMessage());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> mergeSections(List<Map<String, Object>> ruleSections,
                                                    List<Map<String, Object>> llmSections) {
        Map<String, Map<String, Object>> merged = new LinkedHashMap<>();
        for (Map<String, Object> s : ruleSections) {
            merged.put(String.valueOf(s.get("key")), s);
        }
        for (Map<String, Object> s : llmSections) {
            merged.put(String.valueOf(s.get("key")), s);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (String key : SECTION_KEYS) {
            if (merged.containsKey(key)) {
                out.add(merged.get(key));
            }
        }
        return out;
    }

    private List<Map<String, Object>> suggestions(User user, Map<String, Object> facts,
                                                  Map<String, Object> fortune) {
        String luckyTime = fortune.get("lucky_time") == null ? "" : String.valueOf(fortune.get("lucky_time"));
        List<String> slots = List.of("上午 09:00-10:00", ("黄金时段 " + luckyTime).strip(), "晚上 20:30-21:00");
        List<Map<String, Object>> raw = new ArrayList<>();

        List<Map<String, Object>> actions = proactiveService.evaluateStudent(user, "student");
        List<Map<String, Object>> learnActions = new ArrayList<>();
        for (Map<String, Object> a : actions) {
            if (!NOTICE_TRIGGERS.contains(String.valueOf(a.get("trigger")))) {
                learnActions.add(a);
            }
        }
        if (!learnActions.isEmpty()) {
            List<Map<String, Object>> picked = new ArrayList<>(learnActions);
            picked.sort(Comparator.comparingInt((Map<String, Object> m) -> ((Number) m.get("priority")).intValue())
                    .reversed());
            if (picked.size() > 3) {
                picked = picked.subList(0, 3);
            }
            for (Map<String, Object> a : picked) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("trigger", a.get("trigger"));
                item.put("kind", "plan");
                item.put("priority", a.get("priority"));
                item.put("title", a.get("title"));
                item.put("content", a.get("content"));
                raw.add(item);
            }
        } else {
            Map<String, Object> t = asMap(facts.get("tasks"));
            Map<String, Object> p = asMap(facts.get("progress"));
            int overdueCount = ((Number) t.get("overdue_count")).intValue();
            if (overdueCount > 0) {
                List<String> overdueTitles = (List<String>) t.get("overdue_titles");
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("trigger", "daily_overdue");
                item.put("priority", 3);
                item.put("title", "清理逾期任务：" + overdueTitles.get(0));
                item.put("content", "有 " + overdueCount + " 项遗留任务，先拆成 3 个 25 分钟的小块集中清理。");
                raw.add(item);
            }
            if (((Number) p.get("checkin_today")).intValue() == 0) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("trigger", "daily_checkin");
                item.put("priority", 2);
                item.put("title", "今天先打卡一次，把连击接上");
                item.put("content", "挑一个 25 分钟能完成的小任务，完成后在今日任务里勾选打卡。");
                raw.add(item);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < Math.min(3, raw.size()); i++) {
            Map<String, Object> item = raw.get(i);
            item.put("when", slots.get(Math.min(i, slots.size() - 1)));
            out.add(item);
        }
        return out;
    }

    public Map<String, Object> buildDailyReport(User user) {
        Map<String, Object> facts = collectFacts(user);
        Map<String, Object> weather = getWeather();
        String cacheKey = user.getId() + "-" + fingerprint(facts, weather);
        ReportEntry hit = reportCache.get(cacheKey);
        if (hit != null && System.currentTimeMillis() - hit.ts() < REPORT_TTL_MS) {
            return hit.report();
        }
        Map<String, Object> fortune = fortune(facts, weather, user);
        List<Map<String, Object>> sections = ruleSections(facts, weather, fortune);
        Map<String, Object> llm = llmSections(facts, weather, fortune, user);
        if (llm != null) {
            sections = mergeSections(sections, (List<Map<String, Object>>) llm.get("sections"));
            fortune.putAll((Map<String, Object>) llm.get("fortune"));
        }
        int hour = LocalDateTime.now(AgentTextUtil.SHANGHAI).getHour();
        String greeting = hour < 11 ? "早上好" : hour < 14 ? "中午好" : hour < 18 ? "下午好" : "晚上好";
        String name = user.getName() == null || user.getName().isEmpty() ? "同学" : user.getName();
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("date", facts.get("date"));
        report.put("greeting", greeting + "，" + name);
        report.put("weather", weather);
        report.put("mood", facts.get("mood"));
        report.put("fortune", fortune);
        report.put("sections", sections);
        report.put("suggestions", suggestions(user, facts, fortune));
        report.put("generated_at", AgentTextUtil.isoUtcNow());
        reportCache.put(cacheKey, new ReportEntry(System.currentTimeMillis(), report));
        return report;
    }

    public void clearCache() {
        weatherCache.clear();
        reportCache.clear();
    }
}
