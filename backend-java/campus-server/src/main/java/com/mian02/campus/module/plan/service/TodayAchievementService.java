package com.mian02.campus.module.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.academic.entity.Course;
import com.mian02.campus.module.academic.mapper.CourseMapper;
import com.mian02.campus.module.academic.service.AcademicCalendar;
import com.mian02.campus.module.academic.service.AcademicStudentService;
import com.mian02.campus.module.care.entity.EmotionRecord;
import com.mian02.campus.module.care.mapper.EmotionRecordMapper;
import com.mian02.campus.module.plan.entity.DailyAchievement;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.entity.StudySession;
import com.mian02.campus.module.plan.mapper.DailyAchievementMapper;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import com.mian02.campus.module.plan.mapper.StudySessionMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 今日达标聚合（今日工作台「今日达标卡片 + 工作流步骤条」数据源）。
 *
 * 规则（满分 100）：
 * - 今日课程 15：无课不扣分；有课按「已到开课时间」的课程占比计分（无点名考勤数据，以课程时间进度为口径）；
 * - 今日待办 25：今日待办勾选完成率；今日无待办但有打卡时按完成计；
 * - 专注投入 25：今日专注分钟数 / 30 分钟，封顶 25；
 * - 情绪签到 15：今日有心情记录即得；
 * - 计划推进 20：进行中计划的阶段任务完成率。
 * 状态：>=60 达标，>=30 进行中，其余未达标。
 *
 * 连续达标天数：今天用实际综合分判定；历史日期无历史待办快照，采用统一代理口径
 * （打卡 25 + 专注 30 + 情绪 20 + 课程/出勤 25，阈值 60），最多回溯 60 天。
 * 每次查询会把今天的结果 upsert 到 daily_achievements，供勋章「达标」统计使用。
 */
@Service
@RequiredArgsConstructor
public class TodayAchievementService {

    public static final int TARGET_SCORE = 60;
    private static final int COURSE_MAX = 15;
    private static final int TASK_MAX = 25;
    private static final int FOCUS_MAX = 25;
    private static final int MOOD_MAX = 15;
    private static final int PLAN_MAX = 20;
    private static final int FOCUS_TARGET_MINUTES = 30;
    private static final int LOOKBACK_DAYS = 60;

    /** 与前端课表时间保持一致的每节开始时间（第 1-12 节）。 */
    private static final LocalTime[] PERIOD_START = {
            LocalTime.of(8, 30), LocalTime.of(9, 20), LocalTime.of(10, 25), LocalTime.of(11, 15),
            LocalTime.of(14, 10), LocalTime.of(15, 0), LocalTime.of(16, 5), LocalTime.of(16, 55),
            LocalTime.of(18, 30), LocalTime.of(19, 20), LocalTime.of(20, 10), LocalTime.of(21, 0)
    };

    private final PlanService planService;
    private final PlanStreakService streakService;
    private final PlanCheckinMapper checkinMapper;
    private final StudySessionMapper sessionMapper;
    private final StudyPlanMapper planMapper;
    private final PlanTaskMapper taskMapper;
    private final CourseMapper courseMapper;
    private final UserMapper userMapper;
    private final EmotionRecordMapper emotionMapper;
    private final DailyAchievementMapper achievementMapper;

    public Map<String, Object> achievement(int userId) {
        LocalDate today = streakService.localToday();
        LocalDateTime nowLocal = LocalDateTime.now(PlanStreakService.LOCAL_TZ);
        LocalDate rangeStart = today.minusDays(LOOKBACK_DAYS);

        User user = userMapper.selectById(userId);
        List<Course> weekCourses = loadCurrentCourses(user, today);
        int dow = today.getDayOfWeek().getValue();
        List<Course> todayCourses = new ArrayList<>();
        for (Course c : weekCourses) {
            if (c.getDayOfWeek() != null && c.getDayOfWeek() == dow) {
                todayCourses.add(c);
            }
        }
        int startedCourses = 0;
        LocalTime nowTime = nowLocal.toLocalTime();
        for (Course c : todayCourses) {
            LocalTime start = periodStart(c.getStartPeriod());
            if (start != null && !nowTime.isBefore(start)) {
                startedCourses++;
            }
        }

        // ===== 今日待办（与 /api/plan/today 同口径） =====
        List<Map<String, Object>> todayList = planService.today(userId);
        List<PlanCheckin> checkins = checkinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, userId)
                .ge(PlanCheckin::getCheckDate, rangeStart));
        Set<LocalDate> checkinDays = new HashSet<>();
        int checkinsToday = 0;
        for (PlanCheckin c : checkins) {
            if (c.getCheckDate() != null) {
                checkinDays.add(c.getCheckDate());
                if (c.getCheckDate().equals(today)) {
                    checkinsToday++;
                }
            }
        }
        int tasksTotal = todayList.size();
        int tasksDone = 0;
        for (Map<String, Object> t : todayList) {
            if (Boolean.TRUE.equals(t.get("checked_today")) || "done".equalsIgnoreCase(String.valueOf(t.get("status")))) {
                tasksDone++;
            }
        }
        if (tasksTotal == 0 && checkinsToday > 0) {
            tasksTotal = checkinsToday;
            tasksDone = checkinsToday;
        }

        // ===== 今日专注 =====
        List<StudySession> sessions = sessionMapper.selectList(new LambdaQueryWrapper<StudySession>()
                .eq(StudySession::getStudentId, userId)
                .eq(StudySession::getMode, "focus")
                .ge(StudySession::getStudyDate, rangeStart)
                .le(StudySession::getStudyDate, today));
        Map<LocalDate, Integer> focusByDate = new HashMap<>();
        int focusMinutes = 0;
        for (StudySession s : sessions) {
            if (s.getStudyDate() == null || s.getActualMinutes() == null) {
                continue;
            }
            focusByDate.merge(s.getStudyDate(), s.getActualMinutes(), Integer::sum);
            if (s.getStudyDate().equals(today)) {
                focusMinutes += s.getActualMinutes();
            }
        }

        // ===== 今日情绪（created_at 为 naive UTC，换算为本地日） =====
        LocalDateTime utcStart = localDateStartUtc(rangeStart);
        LocalDateTime utcEnd = localDateStartUtc(today.plusDays(1));
        List<EmotionRecord> emotions = emotionMapper.selectList(new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getUserId, userId)
                .ge(EmotionRecord::getCreatedAt, utcStart)
                .lt(EmotionRecord::getCreatedAt, utcEnd));
        Set<LocalDate> moodDates = new HashSet<>();
        for (EmotionRecord e : emotions) {
            if (e.getCreatedAt() != null) {
                LocalDate d = e.getCreatedAt().atOffset(ZoneOffset.UTC)
                        .atZoneSameInstant(PlanStreakService.LOCAL_TZ).toLocalDate();
                moodDates.add(d);
            }
        }
        boolean moodRecorded = moodDates.contains(today);

        // ===== 进行中计划的任务完成率 =====
        int planTotal = 0;
        int planDone = 0;
        List<StudyPlan> plans = planMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, userId));
        List<Integer> activePlanIds = new ArrayList<>();
        for (StudyPlan p : plans) {
            String st = p.getStatus() == null ? "" : p.getStatus().toUpperCase();
            if (!Set.of("COMPLETED", "ARCHIVED", "CANCELLED", "DELETED").contains(st)) {
                activePlanIds.add(p.getId());
            }
        }
        if (!activePlanIds.isEmpty()) {
            List<PlanTask> planTasks = taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                    .in(PlanTask::getPlanId, activePlanIds));
            planTotal = planTasks.size();
            for (PlanTask t : planTasks) {
                if ("DONE".equalsIgnoreCase(t.getStatus())) {
                    planDone++;
                }
            }
        }

        // ===== 五项评分 =====
        List<Map<String, Object>> items = new ArrayList<>();
        int courseScore = todayCourses.isEmpty() ? COURSE_MAX
                : (int) Math.round(COURSE_MAX * (startedCourses / (double) todayCourses.size()));
        items.add(item("course", "今日课程", courseScore, COURSE_MAX,
                todayCourses.isEmpty() ? "今日无课" : "已开始 " + startedCourses + "/" + todayCourses.size() + " 节",
                todayCourses.isEmpty() ? "无课日不扣分" : "按课程时间进度计分",
                startedCourses >= todayCourses.size(), "/student/schedule"));

        int taskScore = tasksTotal == 0 ? 0 : (int) Math.round(TASK_MAX * (tasksDone / (double) tasksTotal));
        items.add(item("tasks", "待办完成", taskScore, TASK_MAX,
                tasksTotal == 0 ? "今日暂无待办" : "已完成 " + tasksDone + "/" + tasksTotal + " 项",
                tasksTotal == 0 ? "去学习计划安排今日任务" : "今日待办的勾选完成率",
                tasksTotal > 0 && tasksDone >= tasksTotal, "/student/plan"));

        int focusScore = (int) Math.min(FOCUS_MAX, Math.round(FOCUS_MAX * (focusMinutes / (double) FOCUS_TARGET_MINUTES)));
        items.add(item("focus", "专注投入", focusScore, FOCUS_MAX,
                focusMinutes + " 分钟", "目标 " + FOCUS_TARGET_MINUTES + " 分钟",
                focusMinutes >= FOCUS_TARGET_MINUTES, "/student/schedule?tab=plan&study=1"));

        items.add(item("mood", "情绪签到", moodRecorded ? MOOD_MAX : 0, MOOD_MAX,
                moodRecorded ? "今日已记录" : "今日未记录",
                "记录今天的心情", moodRecorded, "mood"));

        int planScore = planTotal == 0 ? 0 : (int) Math.round(PLAN_MAX * (planDone / (double) planTotal));
        items.add(item("plan", "计划推进", planScore, PLAN_MAX,
                planTotal == 0 ? "还没有学习计划" : "已完成 " + planDone + "/" + planTotal + " 项",
                planTotal == 0 ? "新建计划或添加任务" : "进行中计划的任务完成率",
                planTotal > 0 && planDone >= planTotal, "/student/schedule?tab=plan"));

        int score = courseScore + taskScore + focusScore + (moodRecorded ? MOOD_MAX : 0) + planScore;
        String status = statusOf(score);

        // ===== 工作流步骤 =====
        List<Map<String, Object>> workflow = new ArrayList<>();
        workflow.add(step("morning_plan", "晨间规划", tasksTotal > 0 || checkinsToday > 0,
                tasksTotal > 0 ? "今日已安排 " + tasksTotal + " 项待办" : "去学习计划添加今日待办", "/student/plan"));
        workflow.add(step("study", "学习 / 上课", focusMinutes > 0 || checkinsToday > 0 || startedCourses > 0,
                focusMinutes > 0 ? "已专注 " + focusMinutes + " 分钟"
                        : startedCourses > 0 ? "今日课程已开始" : "开始一次专注或完成上课", "/student/schedule?tab=plan&study=1"));
        boolean wrapDone = tasksTotal > 0 && tasksDone >= tasksTotal;
        workflow.add(step("wrap_up", "任务收尾", wrapDone,
                wrapDone ? "今日待办已全部完成" : "完成今天剩余的待办任务", "/student/plan"));
        workflow.add(step("review", "晚间复盘", moodRecorded,
                moodRecorded ? "今天的心情已记录" : "记录今天的心情并回看节奏", "mood"));
        workflow.add(step("report", "生成今日报告", score >= TARGET_SCORE,
                score >= TARGET_SCORE ? "今日已达标，可以查看今日报告" : "综合得分达到 60 后生成今日报告", "report"));

        // ===== 连续达标 =====
        int streakDays = 0;
        boolean todayAchieved = score >= TARGET_SCORE;
        if (todayAchieved) {
            streakDays = 1;
        }
        // 今日未达标时给 1 天宽限：从昨天开始算连续，今天达标后自动接上
        LocalDate cursor = today.minusDays(1);
        while (!cursor.isBefore(rangeStart)) {
            if (proxyAchieved(cursor, checkinDays, focusByDate, moodDates)) {
                streakDays++;
                cursor = cursor.minusDays(1);
            } else {
                break;
            }
        }

        persist(userId, today, score, status, focusMinutes, tasksTotal, tasksDone, moodRecorded, todayCourses.size());

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("tasks_total", tasksTotal);
        metrics.put("tasks_done", tasksDone);
        metrics.put("focus_minutes", focusMinutes);
        metrics.put("mood_recorded", moodRecorded);
        metrics.put("course_count", todayCourses.size());
        metrics.put("courses_started", startedCourses);
        metrics.put("plan_tasks_total", planTotal);
        metrics.put("plan_tasks_done", planDone);
        metrics.put("checkins_today", checkinsToday);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", today.toString());
        out.put("score", score);
        out.put("target_score", TARGET_SCORE);
        out.put("status", status);
        out.put("status_label", statusLabel(status));
        out.put("streak_days", streakDays);
        out.put("items", items);
        out.put("workflow", workflow);
        out.put("metrics", metrics);
        out.put("generated_at", nowLocal.withNano(0).toString());
        return out;
    }

    /** 历史日期的达标代理口径（无历史待办快照）：打卡 25 + 专注 30 + 情绪 20 + 出勤 25。 */
    private boolean proxyAchieved(LocalDate d, Set<LocalDate> checkinDays, Map<LocalDate, Integer> focusByDate,
                                  Set<LocalDate> moodDates) {
        int score = 0;
        if (checkinDays.contains(d)) {
            score += 25;
        }
        int minutes = focusByDate.getOrDefault(d, 0);
        score += (int) Math.min(30, Math.round(30 * (minutes / (double) FOCUS_TARGET_MINUTES)));
        if (moodDates.contains(d)) {
            score += 20;
        }
        // 历史日期无法还原当时课表，有课 / 无课日均不扣分（无课日视为不苛求）
        score += 25;
        return score >= TARGET_SCORE;
    }

    private List<Course> loadCurrentCourses(User user, LocalDate today) {
        if (user == null || user.getClassGroupId() == null) {
            return List.of();
        }
        String semester = AcademicCalendar.currentSemesterValue(today);
        LocalDate semStart = AcademicCalendar.semesterStart(semester);
        int week = 1;
        if (semStart != null) {
            long days = java.time.temporal.ChronoUnit.DAYS.between(semStart, today);
            week = (int) Math.max(1, Math.floorDiv(days, 7) + 1);
        }
        List<Course> all = courseMapper.selectList(new LambdaQueryWrapper<Course>()
                .eq(Course::getClassGroupId, user.getClassGroupId())
                .eq(Course::getSemester, semester));
        List<Course> out = new ArrayList<>();
        for (Course c : all) {
            if (c.getWeekStart() != null && week < c.getWeekStart()) {
                continue;
            }
            if (c.getWeekEnd() != null && week > c.getWeekEnd()) {
                continue;
            }
            List<Integer> skip = AcademicStudentService.parseSkipWeeks(c.getSkipWeeks());
            if (skip.contains(week)) {
                continue;
            }
            out.add(c);
        }
        return out;
    }

    private void persist(int userId, LocalDate date, int score, String status, int focusMinutes,
                         int tasksTotal, int tasksDone, boolean moodRecorded, int courseCount) {
        DailyAchievement row = achievementMapper.selectOne(new LambdaQueryWrapper<DailyAchievement>()
                .eq(DailyAchievement::getUserId, userId)
                .eq(DailyAchievement::getStatDate, date)
                .last("LIMIT 1"));
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (row == null) {
            row = new DailyAchievement();
            row.setUserId(userId);
            row.setStatDate(date);
            row.setScore(score);
            row.setStatus(status);
            row.setFocusMinutes(focusMinutes);
            row.setTasksTotal(tasksTotal);
            row.setTasksDone(tasksDone);
            row.setMoodRecorded(moodRecorded);
            row.setCourseCount(courseCount);
            row.setCreatedAt(now);
            row.setUpdatedAt(now);
            achievementMapper.insert(row);
        } else {
            row.setScore(score);
            row.setStatus(status);
            row.setFocusMinutes(focusMinutes);
            row.setTasksTotal(tasksTotal);
            row.setTasksDone(tasksDone);
            row.setMoodRecorded(moodRecorded);
            row.setCourseCount(courseCount);
            row.setUpdatedAt(now);
            achievementMapper.updateById(row);
        }
    }

    private static Map<String, Object> item(String key, String label, int score, int max, String text,
                                            String hint, boolean done, String action) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("score", score);
        m.put("max", max);
        m.put("text", text);
        m.put("hint", hint);
        m.put("done", done);
        m.put("action", action);
        return m;
    }

    private static Map<String, Object> step(String key, String label, boolean done, String hint, String action) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("done", done);
        m.put("hint", hint);
        m.put("action", action);
        return m;
    }

    private static String statusOf(int score) {
        if (score >= TARGET_SCORE) {
            return "achieved";
        }
        return score >= 30 ? "ongoing" : "pending";
    }

    private static String statusLabel(String status) {
        return switch (status) {
            case "achieved" -> "达标";
            case "ongoing" -> "进行中";
            default -> "未达标";
        };
    }

    private static LocalTime periodStart(Integer period) {
        if (period == null || period < 1 || period > PERIOD_START.length) {
            return null;
        }
        return PERIOD_START[period - 1];
    }

    private static int nvl(Integer v) {
        return v == null ? 0 : v;
    }

    /** 本地日 00:00 对应的 naive UTC 时间。 */
    private static LocalDateTime localDateStartUtc(LocalDate date) {
        return date.atStartOfDay(PlanStreakService.LOCAL_TZ)
                .withZoneSameInstant(ZoneOffset.UTC)
                .toLocalDateTime();
    }
}
