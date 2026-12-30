package com.mian02.campus.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.mapper.GrowthRecordMapper;
import com.mian02.campus.module.service.entity.LeaveRequest;
import com.mian02.campus.module.service.entity.TeacherTask;
import com.mian02.campus.module.service.mapper.LeaveRequestMapper;
import com.mian02.campus.module.service.mapper.TeacherTaskMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 教师端 AI 日报（对齐 Python app/services/teacher_daily_report.py）：
 * 事实全部由服务端按教师名下学生/任务/预警/请假/成长记录计算，LLM 仅改写措辞；
 * 报告按「教师 + 日期 + 事实指纹」缓存 10 分钟。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeacherDailyReportService {

    private static final long REPORT_TTL_MS = 10 * 60 * 1000L;
    private static final List<String> SECTION_KEYS = List.of("review", "today", "student", "plan");
    private static final Map<String, String> SECTION_TITLES = Map.of(
            "review", "昨日复盘", "today", "今日梳理", "student", "学生成长关注", "plan", "明日规划");
    private static final Map<String, Integer> ITEM_LIMITS = Map.of("review", 3, "today", 3, "student", 3, "plan", 2);

    private static final Map<String, String[]> ALERT_LEVELS = Map.of(
            "severe", new String[]{"高危", "3"},
            "moderate", new String[]{"中度", "2"},
            "mild", new String[]{"轻度", "1"});
    private static final Map<String, String> GROWTH_LABELS = Map.of(
            "honor", "荣誉", "competition", "竞赛", "practice", "实践", "paper", "论文", "achievement", "成果");
    private static final Map<String, String> SOURCE_LABELS = Map.of(
            "AI_SUGGEST", "AI 建议", "FOLLOW_UP", "随访提醒", "APPROVAL", "审批待办",
            "CARE_PLAN", "关怀计划", "ALERT", "预警", "MANUAL", "手动", "ADMIN", "管理员下发");
    private static final Map<String, String> LEAVE_TYPE_LABELS = Map.of(
            "competition", "竞赛", "sick", "病假", "personal", "事假", "other", "其他");
    private static final List<String> LUCKY_COLORS = List.of("雾霾蓝", "奶油黄", "薄荷绿", "藕荷紫", "珊瑚橙", "象牙白");
    private static final List<String> LUCKY_TIMES = List.of(
            "上午 9:00-11:00", "午后 14:00-16:00", "傍晚 19:00-21:00", "睡前 22:00-23:00");
    private static final List<String> LUCKY_WORDS = List.of("稳", "静", "进", "定", "轻", "韧");

    private final TeacherTaskMapper teacherTaskMapper;
    private final UserMapper userMapper;
    private final AIDialogSummaryMapper aiDialogSummaryMapper;
    private final LeaveRequestMapper leaveRequestMapper;
    private final GrowthRecordMapper growthRecordMapper;
    private final AgentLlmService llmService;
    private final AgentDailyReportService dailyReportService;

    private final Map<String, ReportEntry> reportCache = new ConcurrentHashMap<>();

    private record ReportEntry(long ts, Map<String, Object> report) {
    }

    // ==================== 工具 ====================

    private static LocalDateTime localDayStartUtc(LocalDate day) {
        return day.atStartOfDay(AgentTextUtil.SHANGHAI).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private static String md(LocalDate day) {
        return day.getMonthValue() + "月" + day.getDayOfMonth() + "日";
    }

    private static String weekday(LocalDate day) {
        return switch (day.getDayOfWeek()) {
            case MONDAY -> "周一";
            case TUESDAY -> "周二";
            case WEDNESDAY -> "周三";
            case THURSDAY -> "周四";
            case FRIDAY -> "周五";
            case SATURDAY -> "周六";
            case SUNDAY -> "周日";
        };
    }

    private static int priorityRank(String priority) {
        if ("HIGH".equalsIgnoreCase(priority)) {
            return 0;
        }
        if ("MID".equalsIgnoreCase(priority)) {
            return 1;
        }
        return 2;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asList(Object o) {
        return o instanceof List<?> l ? (List<Map<String, Object>>) l : new ArrayList<>();
    }

    private static String fmtTime(LocalDateTime local) {
        return String.format("%02d-%02d %02d:%02d", local.getMonthValue(), local.getDayOfMonth(),
                local.getHour(), local.getMinute());
    }

    // ==================== 事实采集 ====================

    @SuppressWarnings("unchecked")
    public Map<String, Object> collectFacts(User teacher) {
        LocalDate today = AgentTextUtil.localToday();
        LocalDate yesterday = today.minusDays(1);
        LocalDate weekAgo = today.minusDays(6);
        LocalDateTime yesterdayStart = localDayStartUtc(yesterday);
        LocalDateTime yesterdayEnd = yesterdayStart.plusDays(1);
        LocalDateTime todayStart = localDayStartUtc(today);
        LocalDateTime todayEnd = todayStart.plusDays(1);
        int tid = teacher.getId();

        // 名下学生
        List<User> studentRows = userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT")
                .eq(User::getTutorId, tid));
        List<Integer> studentIds = new ArrayList<>();
        for (User s : studentRows) {
            studentIds.add(s.getId());
        }

        // 任务：未办结（按 due_at 空值沉底、due 升序、priority 枚举序）
        List<TeacherTask> allOpen = teacherTaskMapper.selectList(new LambdaQueryWrapper<TeacherTask>()
                .eq(TeacherTask::getTeacherId, tid)
                .notIn(TeacherTask::getStatus, List.of("DONE", "EXPIRED")));
        allOpen.sort((a, b) -> {
            int c = Boolean.compare(a.getDueAt() == null, b.getDueAt() == null);
            if (c != 0) {
                return c;
            }
            if (a.getDueAt() != null && b.getDueAt() != null) {
                c = a.getDueAt().compareTo(b.getDueAt());
                if (c != 0) {
                    return c;
                }
            }
            return Integer.compare(priorityRank(a.getPriority()), priorityRank(b.getPriority()));
        });
        List<TeacherTask> openTasks = allOpen.size() > 120 ? new ArrayList<>(allOpen.subList(0, 120)) : allOpen;
        List<TeacherTask> dueToday = new ArrayList<>();
        List<TeacherTask> overdue = new ArrayList<>();
        List<TeacherTask> remindToday = new ArrayList<>();
        List<TeacherTask> highOpen = new ArrayList<>();
        List<TeacherTask> leftFromYesterday = new ArrayList<>();
        for (TeacherTask t : openTasks) {
            if (today.equals(t.getDueAt())) {
                dueToday.add(t);
            }
            if (t.getDueAt() != null && t.getDueAt().isBefore(today)) {
                overdue.add(t);
            }
            if (today.equals(t.getRemindAt())) {
                remindToday.add(t);
            }
            if ("HIGH".equalsIgnoreCase(t.getPriority())) {
                highOpen.add(t);
            }
            if (yesterday.equals(t.getDueAt())) {
                leftFromYesterday.add(t);
            }
        }

        // 昨天办结
        List<TeacherTask> doneYesterday = teacherTaskMapper.selectList(new LambdaQueryWrapper<TeacherTask>()
                .eq(TeacherTask::getTeacherId, tid)
                .eq(TeacherTask::getStatus, "DONE")
                .isNotNull(TeacherTask::getDoneAt)
                .ge(TeacherTask::getDoneAt, yesterdayStart)
                .lt(TeacherTask::getDoneAt, yesterdayEnd));
        doneYesterday.sort(Comparator.comparing(TeacherTask::getDoneAt).reversed());

        Long createdTodayCnt = teacherTaskMapper.selectCount(new LambdaQueryWrapper<TeacherTask>()
                .eq(TeacherTask::getTeacherId, tid)
                .ge(TeacherTask::getCreatedAt, todayStart)
                .lt(TeacherTask::getCreatedAt, todayEnd));
        int createdToday = createdTodayCnt == null ? 0 : createdTodayCnt.intValue();

        // 预警（未闭环）
        List<AIDialogSummary> alertsRaw = new ArrayList<>();
        if (!studentIds.isEmpty()) {
            alertsRaw = aiDialogSummaryMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                    .in(AIDialogSummary::getStudentId, studentIds)
                    .eq(AIDialogSummary::getResolved, false)
                    .orderByDesc(AIDialogSummary::getCreatedAt));
        }
        Map<Integer, String> nameMap = new LinkedHashMap<>();
        if (!studentIds.isEmpty()) {
            List<User> users = userMapper.selectList(new LambdaQueryWrapper<User>()
                    .in(User::getId, studentIds));
            for (User u : users) {
                nameMap.put(u.getId(), u.getName());
            }
        }
        Set<Integer> extraIds = new LinkedHashSet<>();
        for (TeacherTask t : openTasks) {
            if (t.getStudentId() != null && !nameMap.containsKey(t.getStudentId())) {
                extraIds.add(t.getStudentId());
            }
        }
        if (!extraIds.isEmpty()) {
            List<User> users = userMapper.selectList(new LambdaQueryWrapper<User>()
                    .in(User::getId, extraIds));
            for (User u : users) {
                nameMap.put(u.getId(), u.getName());
            }
        }
        List<Map<String, Object>> alertItems = new ArrayList<>();
        for (AIDialogSummary a : alertsRaw) {
            String lvl = AgentTextUtil.lower(a.getLevel());
            String[] meta = ALERT_LEVELS.get(lvl);
            if (meta == null) {
                continue;
            }
            LocalDateTime created = a.getCreatedAt() == null ? null : AgentTextUtil.utcNaiveToLocal(a.getCreatedAt());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("alert_id", a.getId());
            item.put("student_id", a.getStudentId());
            item.put("student_name", nameMap.getOrDefault(a.getStudentId(), "该学生"));
            item.put("level", lvl);
            item.put("level_label", meta[0]);
            item.put("weight", Integer.parseInt(meta[1]));
            item.put("summary", a.getSummary() == null ? "" : a.getSummary());
            item.put("created_at", created == null ? "" : fmtTime(created));
            alertItems.add(item);
        }
        alertItems.sort(Comparator.comparingInt((Map<String, Object> m) -> ((Number) m.get("weight")).intValue())
                .reversed());
        int severeTotal = 0;
        for (Map<String, Object> item : alertItems) {
            if ("severe".equals(item.get("level"))) {
                severeTotal++;
            }
        }

        // 待审批请假
        List<LeaveRequest> pendingLeaves = new ArrayList<>();
        if (!studentIds.isEmpty()) {
            pendingLeaves = leaveRequestMapper.selectList(new LambdaQueryWrapper<LeaveRequest>()
                    .in(LeaveRequest::getStudentId, studentIds)
                    .eq(LeaveRequest::getStatus, "PENDING")
                    .orderByDesc(LeaveRequest::getCreatedAt));
        }

        // 近 7 天成长记录
        List<GrowthRecord> growthRecent = new ArrayList<>();
        if (!studentIds.isEmpty()) {
            growthRecent = growthRecordMapper.selectList(new LambdaQueryWrapper<GrowthRecord>()
                    .in(GrowthRecord::getStudentId, studentIds)
                    .ge(GrowthRecord::getDate, weekAgo)
                    .orderByDesc(GrowthRecord::getDate)
                    .last("LIMIT 20"));
        }

        // 学情沉默：近 14 天无成长记录且无已办结/已联系/已关怀任务
        LocalDate activityCut = today.minusDays(14);
        Set<Integer> activeIds = new LinkedHashSet<>();
        if (!studentIds.isEmpty()) {
            for (GrowthRecord r : growthRecordMapper.selectList(new LambdaQueryWrapper<GrowthRecord>()
                    .in(GrowthRecord::getStudentId, studentIds)
                    .ge(GrowthRecord::getDate, activityCut))) {
                activeIds.add(r.getStudentId());
            }
            for (TeacherTask t : teacherTaskMapper.selectList(new LambdaQueryWrapper<TeacherTask>()
                    .eq(TeacherTask::getTeacherId, tid)
                    .in(TeacherTask::getStudentId, studentIds)
                    .in(TeacherTask::getStatus, List.of("DONE", "CONTACTED", "CARED")))) {
                activeIds.add(t.getStudentId());
            }
        }
        List<Map<String, Object>> quietStudents = new ArrayList<>();
        for (Integer sid : studentIds) {
            if (!activeIds.contains(sid)) {
                Map<String, Object> q = new LinkedHashMap<>();
                q.put("student_id", sid);
                q.put("name", nameMap.getOrDefault(sid, "该学生"));
                quietStudents.add(q);
                if (quietStudents.size() >= 3) {
                    break;
                }
            }
        }

        // 昨天审批请假数
        long leavesApprovedYesterday = 0;
        if (!studentIds.isEmpty()) {
            Long cnt = leaveRequestMapper.selectCount(new LambdaQueryWrapper<LeaveRequest>()
                    .in(LeaveRequest::getStudentId, studentIds)
                    .eq(LeaveRequest::getStatus, "APPROVED")
                    .ge(LeaveRequest::getUpdatedAt, yesterdayStart)
                    .lt(LeaveRequest::getUpdatedAt, yesterdayEnd));
            leavesApprovedYesterday = cnt == null ? 0 : cnt;
        }

        List<String> doneTitles = new ArrayList<>();
        for (int i = 0; i < Math.min(4, doneYesterday.size()); i++) {
            doneTitles.add(doneYesterday.get(i).getTitle());
        }
        List<String> leftTitles = new ArrayList<>();
        for (int i = 0; i < Math.min(3, leftFromYesterday.size()); i++) {
            leftTitles.add(leftFromYesterday.get(i).getTitle());
        }
        Map<String, Object> tasks = new LinkedHashMap<>();
        tasks.put("open", openTasks.size());
        tasks.put("due_today", dueToday.size());
        tasks.put("overdue", overdue.size());
        tasks.put("remind_today", remindToday.size());
        tasks.put("high", highOpen.size());
        tasks.put("created_today", createdToday);
        tasks.put("done_yesterday", doneYesterday.size());
        tasks.put("done_yesterday_titles", doneTitles);
        tasks.put("left_from_yesterday", leftTitles);

        List<Map<String, Object>> pendingOut = new ArrayList<>();
        for (int i = 0; i < Math.min(3, pendingLeaves.size()); i++) {
            LeaveRequest l = pendingLeaves.get(i);
            String lt = AgentTextUtil.lower(l.getLeaveType());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("leave_id", l.getId());
            item.put("student_id", l.getStudentId());
            item.put("student_name", nameMap.getOrDefault(l.getStudentId(), "该学生"));
            item.put("leave_type", lt);
            item.put("leave_type_label", LEAVE_TYPE_LABELS.getOrDefault(lt == null ? "" : lt, "请假"));
            item.put("start_date", l.getStartDate() == null ? null : l.getStartDate().toString());
            pendingOut.add(item);
        }

        List<Map<String, Object>> growthOut = new ArrayList<>();
        for (int i = 0; i < Math.min(3, growthRecent.size()); i++) {
            GrowthRecord g = growthRecent.get(i);
            String gt = AgentTextUtil.lower(g.getType());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("student_id", g.getStudentId());
            item.put("student_name", nameMap.getOrDefault(g.getStudentId(), "该学生"));
            item.put("type", gt);
            item.put("type_label", GROWTH_LABELS.getOrDefault(gt == null ? "" : gt, "成长"));
            item.put("title", g.getTitle());
            item.put("date", g.getDate() == null ? null : g.getDate().toString());
            growthOut.add(item);
        }

        List<Map<String, Object>> alertsTop = alertItems.size() > 4
                ? new ArrayList<>(alertItems.subList(0, 4)) : alertItems;
        List<TeacherTask> dueTop = dueToday.size() > 5 ? new ArrayList<>(dueToday.subList(0, 5)) : dueToday;
        List<TeacherTask> overdueTop = overdue.size() > 5 ? new ArrayList<>(overdue.subList(0, 5)) : overdue;
        List<TeacherTask> remindTop = remindToday.size() > 5
                ? new ArrayList<>(remindToday.subList(0, 5)) : remindToday;

        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("date", today.toString());
        facts.put("yesterday", yesterday.toString());
        facts.put("weekday", weekday(today));
        facts.put("teacher_name", teacher.getName() == null || teacher.getName().isEmpty() ? "老师" : teacher.getName());
        facts.put("student_total", studentIds.size());
        facts.put("tasks", tasks);
        facts.put("alerts", alertsTop);
        facts.put("alert_total", alertItems.size());
        facts.put("severe_total", severeTotal);
        facts.put("pending_leaves", pendingOut);
        facts.put("leave_total", pendingLeaves.size());
        facts.put("leaves_approved_yesterday", leavesApprovedYesterday);
        facts.put("growth_recent", growthOut);
        facts.put("quiet_students", quietStudents);
        facts.put("_due_today", dueTop);
        facts.put("_overdue", overdueTop);
        facts.put("_remind", remindTop);
        facts.put("_name_map", nameMap);
        return facts;
    }

    // ==================== 指纹 / 运势 ====================

    private static String fingerprint(Map<String, Object> facts, Map<String, Object> weather) {
        Map<String, Object> t = asMap(facts.get("tasks"));
        List<Map<String, Object>> growth = asList(facts.get("growth_recent"));
        return facts.get("date") + "|" + t.get("open") + "|" + t.get("due_today") + "|" + t.get("overdue")
                + "|" + t.get("done_yesterday") + "|" + facts.get("alert_total") + "|" + facts.get("severe_total")
                + "|" + facts.get("leave_total") + "|" + growth.size()
                + "|" + (weather == null ? null : weather.get("temp"))
                + "|" + (weather == null ? null : weather.get("desc"));
    }

    private Map<String, Object> fortune(Map<String, Object> facts, Map<String, Object> weather, User teacher) {
        String today = String.valueOf(facts.get("date"));
        Map<String, Object> t = asMap(facts.get("tasks"));
        int done = ((Number) t.get("done_yesterday")).intValue();
        int overdue = ((Number) t.get("overdue")).intValue();
        int severe = ((Number) facts.get("severe_total")).intValue();
        int dueToday = ((Number) t.get("due_today")).intValue();
        int score = 72;
        score += Math.min(10, done * 2);
        score -= Math.min(14, overdue * 3);
        score -= Math.min(12, severe * 6);
        score += dueToday <= 3 ? 4 : -4;
        if (weather != null) {
            int rain = ((Number) weather.get("rain")).intValue();
            score += rain < 40 ? 2 : -2;
        }
        score = Math.max(55, Math.min(96, score));
        String level;
        if (score >= 90) {
            level = "上上签";
        } else if (score >= 80) {
            level = "上签";
        } else if (score >= 70) {
            level = "中签";
        } else if (score >= 62) {
            level = "平签";
        } else {
            level = "缓行签";
        }
        Map<String, String> summaries = Map.of(
                "上上签", "今天节奏很顺，把最费神的那件事放到上午先做。",
                "上签", "手里的事排得动，先清掉一件逾期，后面会越来越轻。",
                "中签", "按重要顺序一件件推，不用同时抓太多线。",
                "平签", "今天适合收口不适合铺开，把悬着的跟进做个了结。",
                "缓行签", "今天事偏多，优先保高危学生的跟进，其余可以放宽。");
        PyRandom rng = new PyRandom(teacher.getId() + "-" + today);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("level", level);
        out.put("score", score);
        out.put("keyword", rng.choice(LUCKY_WORDS));
        out.put("summary", summaries.getOrDefault(level, ""));
        out.put("lucky_color", rng.choice(LUCKY_COLORS));
        out.put("lucky_time", rng.choice(LUCKY_TIMES));
        return out;
    }

    // ==================== 规则文案 ====================

    private static Map<String, Object> section(String key, String title, List<String> items) {
        Map<String, Object> sec = new LinkedHashMap<>();
        sec.put("key", key);
        sec.put("title", title);
        sec.put("items", items);
        return sec;
    }

    private static List<String> limit(List<String> items, int n) {
        return items.size() > n ? new ArrayList<>(items.subList(0, n)) : items;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> ruleSections(Map<String, Object> facts) {
        Map<String, Object> t = asMap(facts.get("tasks"));
        LocalDate yesterday = LocalDate.parse(String.valueOf(facts.get("yesterday")));
        List<Map<String, Object>> out = new ArrayList<>();

        // 昨日复盘
        List<String> review = new ArrayList<>();
        int doneYesterday = ((Number) t.get("done_yesterday")).intValue();
        List<String> doneTitles = (List<String>) t.get("done_yesterday_titles");
        List<String> leftTitles = (List<String>) t.get("left_from_yesterday");
        if (doneYesterday > 0) {
            List<String> head = new ArrayList<>();
            for (int i = 0; i < Math.min(2, doneTitles.size()); i++) {
                head.add(doneTitles.get(i));
            }
            review.add("昨天办结了 ==" + doneYesterday + " 项== 跟进任务，包括" + String.join("、", head) + "。");
        } else {
            review.add("昨天没有办结记录，__今天先补一次完整闭环__，让跟进链条接上。");
        }
        if (!leftTitles.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < Math.min(2, leftTitles.size()); i++) {
                names.add(leftTitles.get(i));
            }
            review.add("昨天到期但没做完的还有 " + leftTitles.size() + " 项：__" + String.join("、", names)
                    + "__，已滚到今天。");
        }
        long leavesApproved = ((Number) facts.get("leaves_approved_yesterday")).longValue();
        if (leavesApproved > 0) {
            review.add("昨天审批了 " + leavesApproved + " 条请假，流程已发出。");
        }
        out.add(section("review", SECTION_TITLES.get("review"), limit(review, ITEM_LIMITS.get("review"))));

        // 今日梳理
        List<String> todayItems = new ArrayList<>();
        int severeTotal = ((Number) facts.get("severe_total")).intValue();
        List<Map<String, Object>> alerts = asList(facts.get("alerts"));
        if (severeTotal > 0 && !alerts.isEmpty()) {
            Map<String, Object> s = alerts.get(0);
            String summary = s.get("summary") == null ? "" : String.valueOf(s.get("summary"));
            if (summary.length() > 26) {
                summary = summary.substring(0, 26);
            }
            todayItems.add("先处理 ==" + s.get("level_label") + "预警==" + "：" + summary + "，建议上午就安排谈话。");
        }
        int overdue = ((Number) t.get("overdue")).intValue();
        if (overdue > 0) {
            todayItems.add("有 ==" + overdue + " 项任务已逾期==，挑最久的先清，别让它们一直挂在列表顶部。");
        }
        int dueToday = ((Number) t.get("due_today")).intValue();
        if (dueToday > 0) {
            todayItems.add("今天到期 " + dueToday + " 项，其中高优先级 " + t.get("high") + " 项，按顺序推即可。");
        }
        long leaveTotal = ((Number) facts.get("leave_total")).longValue();
        if (leaveTotal > 0) {
            todayItems.add("待你审批的请假有 ==" + leaveTotal + " 条==，__学生在等结果__。");
        }
        if (todayItems.isEmpty()) {
            todayItems.add("今天没有到期任务和待批事项，__适合做一次学生档案梳理__。");
        }
        out.add(section("today", SECTION_TITLES.get("today"), limit(todayItems, ITEM_LIMITS.get("today"))));

        // 学生成长关注
        List<String> stu = new ArrayList<>();
        List<String> mildNames = new ArrayList<>();
        for (Map<String, Object> a : alerts) {
            if (!"severe".equals(a.get("level"))) {
                String name = a.get("student_name") == null ? "同学" : String.valueOf(a.get("student_name"));
                if (name.isEmpty()) {
                    name = "同学";
                }
                mildNames.add(name);
                if (mildNames.size() >= 2) {
                    break;
                }
            }
        }
        if (!mildNames.isEmpty()) {
            stu.add(String.join("、", mildNames) + " 存在未闭环的心理预警，__建议本周内完成一次面谈跟进__。");
        }
        List<Map<String, Object>> growth = asList(facts.get("growth_recent"));
        if (!growth.isEmpty()) {
            Map<String, Object> g = growth.get(0);
            stu.add("亮点：" + g.get("student_name") + " 新增" + g.get("type_label") + "「" + g.get("title")
                    + "」，可以在班会上提一句。");
        }
        List<Map<String, Object>> quiet = asList(facts.get("quiet_students"));
        if (!quiet.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < Math.min(2, quiet.size()); i++) {
                names.add(String.valueOf(quiet.get(i).get("name")));
            }
            stu.add(String.join("、", names) + " 近两周没有新的记录，__属于沉默风险__，顺手关心一下。");
        }
        if (stu.isEmpty()) {
            stu.add("名下学生近期状态平稳，没有需要立刻介入的信号。");
        }
        out.add(section("student", SECTION_TITLES.get("student"), limit(stu, ITEM_LIMITS.get("student"))));

        // 明日规划
        List<String> plan = new ArrayList<>();
        if (overdue > 0) {
            plan.add("明天第一件事把 ==" + overdue + " 项逾期== 处理掉，能关的关，关不掉的改期重排。");
        }
        int alertTotal = ((Number) facts.get("alert_total")).intValue();
        if (alertTotal > 0) {
            plan.add("留 30 分钟给 " + alertTotal + " 条预警的跟进记录，避免只跟进不留痕。");
        }
        if (plan.isEmpty()) {
            plan.add("明天按今天的节奏走即可，__,别忘了给两位学生各留一条成长记录__。");
        }
        out.add(section("plan", SECTION_TITLES.get("plan"), limit(plan, ITEM_LIMITS.get("plan"))));
        return out;
    }

    @SuppressWarnings("unchecked")
    public static String factsText(Map<String, Object> facts, Map<String, Object> weather) {
        Map<String, Object> t = asMap(facts.get("tasks"));
        List<String> doneTitles = (List<String>) t.get("done_yesterday_titles");
        List<String> leftTitles = (List<String>) t.get("left_from_yesterday");
        List<Map<String, Object>> alerts = asList(facts.get("alerts"));
        List<Map<String, Object>> leaves = asList(facts.get("pending_leaves"));
        List<Map<String, Object>> growth = asList(facts.get("growth_recent"));
        List<Map<String, Object>> quiet = asList(facts.get("quiet_students"));

        List<String> alertParts = new ArrayList<>();
        for (Map<String, Object> a : alerts) {
            String summary = a.get("summary") == null ? "" : String.valueOf(a.get("summary"));
            if (summary.length() > 40) {
                summary = summary.substring(0, 40);
            }
            alertParts.add(a.get("level_label") + "·" + summary);
        }
        List<String> leaveParts = new ArrayList<>();
        for (Map<String, Object> l : leaves) {
            leaveParts.add(l.get("student_name") + "·" + l.get("leave_type_label") + "·" + l.get("start_date"));
        }
        List<String> growthParts = new ArrayList<>();
        for (Map<String, Object> g : growth) {
            growthParts.add(g.get("student_name") + "·" + g.get("type_label") + "·" + g.get("title"));
        }
        List<String> quietNames = new ArrayList<>();
        for (Map<String, Object> q : quiet) {
            quietNames.add(String.valueOf(q.get("name")));
        }
        List<String> lines = new ArrayList<>();
        lines.add("今天：" + facts.get("date") + "（" + facts.get("weekday") + "），辅导员：" + facts.get("teacher_name")
                + "，名下学生 " + facts.get("student_total") + " 人");
        lines.add("昨天（" + facts.get("yesterday") + "）办结任务 " + t.get("done_yesterday") + " 项："
                + (doneTitles.isEmpty() ? "无" : String.join("、", doneTitles)));
        lines.add("昨天到期未完成：" + leftTitles.size() + " 项："
                + (leftTitles.isEmpty() ? "无" : String.join("、", leftTitles)));
        lines.add("昨天审批请假：" + facts.get("leaves_approved_yesterday") + " 条");
        lines.add("今天到期任务 " + t.get("due_today") + " 项，逾期 " + t.get("overdue") + " 项，高优先级未办结 "
                + t.get("high") + " 项，今日提醒 " + t.get("remind_today") + " 项，未办结合计 " + t.get("open") + " 项");
        lines.add("未闭环心理预警 " + facts.get("alert_total") + " 条（其中高危 " + facts.get("severe_total")
                + " 条）：" + (alertParts.isEmpty() ? "无" : String.join("；", alertParts)));
        lines.add("待审批请假 " + facts.get("leave_total") + " 条："
                + (leaveParts.isEmpty() ? "无" : String.join("；", leaveParts)));
        lines.add("近 7 天成长记录 " + growth.size() + " 条："
                + (growthParts.isEmpty() ? "无" : String.join("；", growthParts)));
        lines.add("近两周无任何记录的学生：" + (quietNames.isEmpty() ? "无" : String.join("、", quietNames)));
        if (weather != null) {
            lines.add("天气：" + weather.get("city") + " " + weather.get("temp") + "℃ " + weather.get("desc")
                    + "，降水概率 " + weather.get("rain") + "%");
        }
        return String.join("\n", lines);
    }

    // ==================== LLM 改写 ====================

    private Map<String, Object> llmSections(Map<String, Object> facts, Map<String, Object> weather,
                                            User teacher) {
        try {
            String prompt = AgentPromptService.buildTeacherDailyReportPrompt(
                    String.valueOf(facts.get("teacher_name")), factsText(facts, weather));
            String text = llmService.complete(prompt, 0.7, 800);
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
                    String title = sec.get("title") == null ? "" : String.valueOf(sec.get("title")).strip();
                    if (title.isEmpty()) {
                        title = SECTION_TITLES.get(key);
                    }
                    sections.add(section(key, title, limit(items, ITEM_LIMITS.get(key))));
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
            log.info("[教师日报] LLM 生成失败，降级为规则文案: {}", e.getMessage());
            return null;
        }
    }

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

    // ==================== 可操作数据 ====================

    private Map<String, Object> taskAction(TeacherTask task, String group, String kindLabel,
                                           Map<Integer, String> nameMap) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", "task-" + task.getId());
        item.put("task_id", task.getId());
        item.put("kind", "task");
        item.put("group", group);
        item.put("label", kindLabel);
        item.put("title", task.getTitle());
        item.put("student_id", task.getStudentId());
        item.put("student_name", task.getStudentId() == null ? "" : nameMap.getOrDefault(task.getStudentId(), ""));
        item.put("priority", AgentTextUtil.lower(task.getPriority()));
        item.put("source", AgentTextUtil.lower(task.getSourceType()));
        item.put("source_label", SOURCE_LABELS.getOrDefault(task.getSourceType() == null ? "" : task.getSourceType(), "任务"));
        item.put("can_complete", canComplete(task));
        item.put("link", "/teacher/tasks?open-task=" + task.getId());
        return item;
    }

    private static boolean canComplete(TeacherTask task) {
        if ("HIGH".equalsIgnoreCase(task.getPriority())) {
            return false;
        }
        LocalDate today = AgentTextUtil.localToday();
        if (task.getDueAt() != null && task.getDueAt().isBefore(today)) {
            return false;
        }
        String source = task.getSourceType() == null ? "" : task.getSourceType();
        return !("ALERT".equalsIgnoreCase(source) || "APPROVAL".equalsIgnoreCase(source));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> buildActions(Map<String, Object> facts) {
        List<Map<String, Object>> actions = new ArrayList<>();
        List<Map<String, Object>> alerts = asList(facts.get("alerts"));
        for (int i = 0; i < Math.min(2, alerts.size()); i++) {
            Map<String, Object> a = alerts.get(i);
            String summary = a.get("summary") == null ? "" : String.valueOf(a.get("summary"));
            if (summary.length() > 40) {
                summary = summary.substring(0, 40);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", "alert-" + a.get("alert_id"));
            item.put("kind", "alert");
            item.put("group", "alert");
            item.put("label", a.get("level_label") + "预警");
            item.put("title", summary.isEmpty() ? "有未闭环的心理预警" : summary);
            item.put("student_id", a.get("student_id"));
            item.put("student_name", a.get("student_name"));
            item.put("priority", "high");
            item.put("source_label", "心理预警");
            item.put("can_complete", false);
            item.put("link", "/teacher/crisis?student_id=" + a.get("student_id") + "&alert_id=" + a.get("alert_id"));
            item.put("action_text", "去跟进");
            actions.add(item);
        }
        List<Map<String, Object>> leaves = asList(facts.get("pending_leaves"));
        for (int i = 0; i < Math.min(2, leaves.size()); i++) {
            Map<String, Object> l = leaves.get(i);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", "leave-" + l.get("leave_id"));
            item.put("kind", "leave");
            item.put("group", "leave");
            item.put("label", "请假审批");
            item.put("title", l.get("student_name") + " 的" + l.get("leave_type_label") + "申请待批");
            item.put("student_id", l.get("student_id"));
            item.put("student_name", l.get("student_name"));
            item.put("priority", "mid");
            item.put("source_label", "请假");
            item.put("can_complete", false);
            item.put("link", "/teacher/approval");
            item.put("action_text", "去审批");
            actions.add(item);
        }
        Map<Integer, String> nameMap = (Map<Integer, String>) facts.get("_name_map");
        List<TeacherTask> overdue = (List<TeacherTask>) facts.get("_overdue");
        for (int i = 0; i < Math.min(2, overdue.size()); i++) {
            Map<String, Object> item = taskAction(overdue.get(i), "overdue", "逾期", nameMap);
            item.put("action_text", "去处理");
            actions.add(item);
        }
        List<TeacherTask> dueToday = (List<TeacherTask>) facts.get("_due_today");
        for (int i = 0; i < Math.min(2, dueToday.size()); i++) {
            Map<String, Object> item = taskAction(dueToday.get(i), "due", "今日到期", nameMap);
            item.put("action_text", Boolean.TRUE.equals(item.get("can_complete")) ? "一键完成" : "去处理");
            actions.add(item);
        }
        return actions;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> buildSuggestions(Map<String, Object> facts) {
        List<Map<String, Object>> out = new ArrayList<>();
        List<Map<String, Object>> quiet = asList(facts.get("quiet_students"));
        if (!quiet.isEmpty()) {
            Map<String, Object> s = quiet.get(0);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("priority", "mid");
            item.put("when", "今天");
            item.put("title", "关心一下 " + s.get("name"));
            item.put("content", "__近两周没有新的记录__，先发一条关心消息，看看是否需要约谈。");
            item.put("student_id", s.get("student_id"));
            item.put("student_name", s.get("name"));
            item.put("task_title", "跟进 " + s.get("name") + " 近期状态");
            out.add(item);
        }
        if (((Number) facts.get("severe_total")).intValue() > 0) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("priority", "high");
            item.put("when", "今天上午");
            item.put("title", "把高危预警的跟进记录补全");
            item.put("content", "==高危预警不过夜==，谈话后记得在预警里填写干预方式，否则下一条日报还会提醒。");
            item.put("task_title", "补全高危预警跟进记录");
            out.add(item);
        }
        Map<String, Object> t = asMap(facts.get("tasks"));
        List<String> left = (List<String>) t.get("left_from_yesterday");
        if (!left.isEmpty()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("priority", "mid");
            item.put("when", "今天");
            item.put("title", "给昨日遗留任务重新定一个截止时间");
            item.put("content", "一直挂着会稀释优先级，__,能明天做的就改期，做不了的关掉__。");
            item.put("task_title", "重排昨日遗留任务的截止时间");
            out.add(item);
        }
        return out.size() > 3 ? new ArrayList<>(out.subList(0, 3)) : out;
    }

    // ==================== 主流程 ====================

    @SuppressWarnings("unchecked")
    public Map<String, Object> buildTeacherDailyReport(User teacher) {
        Map<String, Object> facts = collectFacts(teacher);
        Map<String, Object> weather = dailyReportService.getWeather();
        String cacheKey = teacher.getId() + "-" + fingerprint(facts, weather);
        ReportEntry hit = reportCache.get(cacheKey);
        if (hit != null && System.currentTimeMillis() - hit.ts() < REPORT_TTL_MS) {
            return hit.report();
        }
        Map<String, Object> fortune = fortune(facts, weather, teacher);
        List<Map<String, Object>> sections = ruleSections(facts);
        Map<String, Object> llm = llmSections(facts, weather, teacher);
        if (llm != null) {
            sections = mergeSections(sections, (List<Map<String, Object>>) llm.get("sections"));
            fortune.putAll((Map<String, Object>) llm.get("fortune"));
        }
        int hour = LocalDateTime.now(AgentTextUtil.SHANGHAI).getHour();
        String greeting = hour < 11 ? "早上好" : hour < 14 ? "中午好" : hour < 18 ? "下午好" : "晚上好";
        LocalDate day = LocalDate.parse(String.valueOf(facts.get("date")));
        Map<String, Object> tasks = asMap(facts.get("tasks"));
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("open", tasks.get("open"));
        summary.put("due_today", tasks.get("due_today"));
        summary.put("overdue", tasks.get("overdue"));
        summary.put("high", tasks.get("high"));
        summary.put("done_yesterday", tasks.get("done_yesterday"));
        summary.put("alert_total", facts.get("alert_total"));
        summary.put("severe_total", facts.get("severe_total"));
        summary.put("leave_total", facts.get("leave_total"));
        summary.put("student_total", facts.get("student_total"));
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("date", facts.get("date"));
        report.put("weekday", facts.get("weekday"));
        report.put("date_text", md(day) + " " + facts.get("weekday"));
        report.put("greeting", greeting + "，" + facts.get("teacher_name"));
        report.put("weather", weather);
        report.put("fortune", fortune);
        report.put("sections", sections);
        report.put("actions", buildActions(facts));
        report.put("suggestions", buildSuggestions(facts));
        report.put("summary", summary);
        report.put("generated_at", AgentTextUtil.isoUtcNow());
        reportCache.put(cacheKey, new ReportEntry(System.currentTimeMillis(), report));
        return report;
    }
}
