package com.mian02.campus.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.academic.entity.Course;
import com.mian02.campus.module.academic.entity.Exam;
import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.academic.mapper.CourseMapper;
import com.mian02.campus.module.academic.mapper.ExamMapper;
import com.mian02.campus.module.academic.mapper.GradeMapper;
import com.mian02.campus.module.academic.service.AcademicCalendar;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.entity.EmotionRecord;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.care.mapper.EmotionRecordMapper;
import com.mian02.campus.module.career.entity.JobApplication;
import com.mian02.campus.module.career.mapper.JobApplicationMapper;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.mapper.GrowthRecordMapper;
import com.mian02.campus.module.message.entity.Conversation;
import com.mian02.campus.module.message.mapper.ConversationMapper;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import com.mian02.campus.module.service.entity.LeaveRequest;
import com.mian02.campus.module.service.mapper.LeaveRequestMapper;
import com.mian02.campus.module.user.entity.StudentProfileSnapshot;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.StudentProfileSnapshotMapper;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * AI 主动触达（对齐 Python app/services/proactive_signals.py + proactive_engine.py + proactive_insight.py）：
 * 规则触发（11 个触发器）、学生/教师视角评估、48h 幂等所需的动作结构、洞察缓存与 LLM 一句洞察。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentProactiveService {

    private static final Map<Integer, String> PERIOD_TIMES = Map.ofEntries(
            Map.entry(1, "08:30"), Map.entry(2, "09:20"), Map.entry(3, "10:25"), Map.entry(4, "11:15"),
            Map.entry(5, "14:10"), Map.entry(6, "15:00"), Map.entry(7, "16:05"), Map.entry(8, "16:55"),
            Map.entry(9, "18:30"), Map.entry(10, "19:20"), Map.entry(11, "20:10"), Map.entry(12, "21:00"));

    private static final int EXAM_WINDOW_DAYS = 7;
    private static final int RECENT_LEAVE_DAYS = 7;
    private static final int MILESTONE_STEP = 25;
    private static final int MAX_PER_STUDENT = 3;
    private static final long INSIGHT_TTL_MS = 30 * 60 * 1000L;
    private static final int MAX_ACTIONS_IN_PROMPT = 3;
    private static final int MAX_INSIGHT_CHARS = 60;
    private static final int EMOTION_NEGATIVE_WINDOW_DAYS = 3;
    private static final int PLAN_STALL_DAYS = 5;
    private static final int APPLICATION_STALL_DAYS = 5;

    private static final Map<String, String> CTA_LABELS = Map.ofEntries(
            Map.entry("todo_overdue", "帮我排进今天"),
            Map.entry("plan_stall", "排一个启动任务"),
            Map.entry("exam_soon", "安排复习任务"),
            Map.entry("emotion_negative", "写下来放下"),
            Map.entry("application_stalled", "查看投递"),
            Map.entry("growth_record_gap", "去记一条"),
            Map.entry("grade_risk", "让 AI 分析"),
            Map.entry("leave_pending", "查看请假"),
            Map.entry("class_soon", "看课表"),
            Map.entry("milestone_reached", "看成长档案"),
            Map.entry("streak_break", "重新打卡"));

    private final StudentProfileSnapshotMapper snapshotMapper;
    private final GradeMapper gradeMapper;
    private final ExamMapper examMapper;
    private final CourseMapper courseMapper;
    private final PlanTaskMapper planTaskMapper;
    private final StudyPlanMapper studyPlanMapper;
    private final PlanCheckinMapper planCheckinMapper;
    private final LeaveRequestMapper leaveRequestMapper;
    private final GrowthRecordMapper growthRecordMapper;
    private final ConversationMapper conversationMapper;
    private final AIDialogSummaryMapper aiDialogSummaryMapper;
    private final EmotionRecordMapper emotionRecordMapper;
    private final JobApplicationMapper jobApplicationMapper;
    private final UserMapper userMapper;
    private final AgentLlmService llmService;

    private final Map<String, InsightEntry> insightCache = new ConcurrentHashMap<>();
    private final Map<String, Future<String>> inflight = new ConcurrentHashMap<>();
    private final ExecutorService insightExecutor = Executors.newCachedThreadPool();

    private record InsightEntry(long ts, String text) {
    }

    public static final class StudentSignals {
        public boolean hasSnapshot;
        public Double riskScore;
        public Double academicScore;
        public Double engagementScore;
        public Double growthScore;
        public Double prevGrowthScore;
        public Double overallRisk;
        public String gradeTrajectory;
        public Double latestGpa;
        public Double prevGpa;
        public final List<Map<String, Object>> failingCourses = new ArrayList<>();
        public final List<Map<String, Object>> upcomingExams = new ArrayList<>();
        public CourseInfo nextCourse;
        public Integer nextCourseMinutesLeft;
        public final List<CourseInfo> todayCourses = new ArrayList<>();
        public int nowMinutes;
        public final List<Map<String, Object>> overdueTasks = new ArrayList<>();
        public int pendingLeaves;
        public final List<Map<String, Object>> recentLeaveResults = new ArrayList<>();
        public int recordCount;
        public Integer daysSinceRecord;
        public Integer inactiveDays;
        public Object snapshotInactive;
        public Object snapshotTrajectory;
        // 阶段五：情绪 / 计划停滞 / 投递无进展
        public int negativeEmotionDays;
        public String latestNegativeEmotion = "";
        public Integer planStalledDays;
        public final List<Map<String, Object>> stalledApplications = new ArrayList<>();
    }

    public record CourseInfo(String name, String location, int startPeriod, int endPeriod,
                             String startTime, int startMinutes) {
    }

    // ==================== 信号采集 ====================

    public StudentSignals gatherSignals(User student, boolean full) {
        StudentSignals sig = new StudentSignals();
        try {
            loadProfile(student, sig);
        } catch (Exception e) {
            log.warn("主动信号-画像 取数失败 student={}", student.getId(), e);
        }
        try {
            loadGrades(student, sig);
        } catch (Exception e) {
            log.warn("主动信号-成绩 取数失败 student={}", student.getId(), e);
        }
        if (sig.gradeTrajectory == null && sig.snapshotTrajectory != null) {
            sig.gradeTrajectory = String.valueOf(sig.snapshotTrajectory);
        }
        if (!full) {
            return sig;
        }
        try { loadExams(student, sig); } catch (Exception e) { log.warn("主动信号-考试 取数失败 student={}", student.getId(), e); }
        try { loadCourses(student, sig); } catch (Exception e) { log.warn("主动信号-课表 取数失败 student={}", student.getId(), e); }
        try { loadTodos(student, sig); } catch (Exception e) { log.warn("主动信号-待办 取数失败 student={}", student.getId(), e); }
        try { loadLeaves(student, sig); } catch (Exception e) { log.warn("主动信号-请假 取数失败 student={}", student.getId(), e); }
        try { loadGrowth(student, sig); } catch (Exception e) { log.warn("主动信号-成长档案 取数失败 student={}", student.getId(), e); }
        try { loadActivity(student, sig); } catch (Exception e) { log.warn("主动信号-活跃度 取数失败 student={}", student.getId(), e); }
        try { loadEmotions(student, sig); } catch (Exception e) { log.warn("主动信号-情绪 取数失败 student={}", student.getId(), e); }
        try { loadPlanProgress(student, sig); } catch (Exception e) { log.warn("主动信号-计划进度 取数失败 student={}", student.getId(), e); }
        try { loadApplications(student, sig); } catch (Exception e) { log.warn("主动信号-投递进展 取数失败 student={}", student.getId(), e); }
        return sig;
    }

    @SuppressWarnings("unchecked")
    private void loadProfile(User student, StudentSignals sig) throws Exception {
        List<StudentProfileSnapshot> snaps = snapshotMapper.selectList(
                new LambdaQueryWrapper<StudentProfileSnapshot>()
                        .eq(StudentProfileSnapshot::getStudentId, student.getId())
                        .orderByDesc(StudentProfileSnapshot::getSnapshotDate)
                        .orderByDesc(StudentProfileSnapshot::getId)
                        .last("LIMIT 2"));
        if (snaps.isEmpty()) {
            return;
        }
        StudentProfileSnapshot latest = snaps.get(0);
        sig.hasSnapshot = true;
        sig.riskScore = latest.getPsychologicalRisk() == null ? null : latest.getPsychologicalRisk().doubleValue();
        sig.academicScore = latest.getAcademicScore() == null ? null : latest.getAcademicScore().doubleValue();
        sig.engagementScore = latest.getEngagementScore() == null ? null : latest.getEngagementScore().doubleValue();
        sig.growthScore = latest.getGrowthScore() == null ? null : latest.getGrowthScore().doubleValue();
        sig.overallRisk = latest.getOverallRisk() == null ? null : latest.getOverallRisk().doubleValue();
        if (snaps.size() > 1) {
            sig.prevGrowthScore = snaps.get(1).getGrowthScore() == null ? null
                    : snaps.get(1).getGrowthScore().doubleValue();
        }
        if (latest.getBehavioralPatterns() != null && !latest.getBehavioralPatterns().isBlank()) {
            try {
                Object parsed = AgentTextUtil.mapper().readValue(latest.getBehavioralPatterns(), Object.class);
                if (parsed instanceof Map<?, ?> bp) {
                    sig.snapshotInactive = bp.get("inactive_days");
                    sig.snapshotTrajectory = bp.get("grade_trajectory");
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static double avg(List<Double> values) {
        double sum = 0;
        for (Double v : values) {
            sum += v;
        }
        return AgentTextUtil.round2(sum / values.size());
    }

    private void loadGrades(User student, StudentSignals sig) {
        List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>()
                .eq(Grade::getStudentId, student.getId()));
        if (grades.isEmpty()) {
            return;
        }
        Map<String, List<Grade>> bySemester = new LinkedHashMap<>();
        for (Grade g : grades) {
            bySemester.computeIfAbsent(g.getSemester() == null ? "" : g.getSemester(), k -> new ArrayList<>()).add(g);
        }
        List<String> semesters = new ArrayList<>(bySemester.keySet());
        semesters.sort(Comparator.reverseOrder());
        String latestSem = semesters.get(0);
        List<Double> latestGpas = new ArrayList<>();
        for (Grade g : bySemester.get(latestSem)) {
            if (g.getGpa() != null) {
                latestGpas.add(g.getGpa().doubleValue());
            }
        }
        sig.latestGpa = latestGpas.isEmpty() ? null : avg(latestGpas);
        if (semesters.size() > 1) {
            String prevSem = semesters.get(1);
            List<Double> prevGpas = new ArrayList<>();
            for (Grade g : bySemester.get(prevSem)) {
                if (g.getGpa() != null) {
                    prevGpas.add(g.getGpa().doubleValue());
                }
            }
            sig.prevGpa = prevGpas.isEmpty() ? null : avg(prevGpas);
            if (sig.latestGpa != null && sig.prevGpa != null) {
                if (sig.latestGpa < sig.prevGpa - 0.3) {
                    sig.gradeTrajectory = "declining";
                } else if (sig.latestGpa > sig.prevGpa + 0.3) {
                    sig.gradeTrajectory = "improving";
                } else {
                    sig.gradeTrajectory = "stable";
                }
            }
        }
        for (Grade g : bySemester.get(latestSem)) {
            if (g.getScore() != null && g.getScore() < 60) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("course_name", g.getCourseName());
                item.put("score", g.getScore());
                sig.failingCourses.add(item);
            }
        }
    }

    private void loadExams(User student, StudentSignals sig) {
        LocalDate today = LocalDate.now();
        List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getStudentId, student.getId())
                .ge(Exam::getExamDate, today)
                .le(Exam::getExamDate, today.plusDays(EXAM_WINDOW_DAYS))
                .orderByAsc(Exam::getExamDate)
                .orderByAsc(Exam::getStartTime));
        for (Exam e : exams) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("course_name", e.getCourseName());
            item.put("exam_date", e.getExamDate());
            item.put("days_left", ChronoUnit.DAYS.between(today, e.getExamDate()));
            LocalTime st = e.getStartTime();
            item.put("start_time", st == null ? "" : String.format("%02d:%02d", st.getHour(), st.getMinute()));
            item.put("location", e.getLocation() == null ? "" : e.getLocation());
            sig.upcomingExams.add(item);
        }
    }

    private static Set<Integer> parseSkipWeeks(String value) {
        Set<Integer> out = new HashSet<>();
        if (value == null || value.isEmpty()) {
            return out;
        }
        for (String part : value.split(",")) {
            String p = part.strip();
            if (!p.isEmpty() && p.chars().allMatch(Character::isDigit)) {
                out.add(Integer.parseInt(p));
            }
        }
        return out;
    }

    private static int periodStartMinutes(int period) {
        String hhmm = PERIOD_TIMES.getOrDefault(period, PERIOD_TIMES.get(1));
        String[] parts = hhmm.split(":");
        return Integer.parseInt(parts[0]) * 60 + Integer.parseInt(parts[1]);
    }

    private void loadCourses(User student, StudentSignals sig) {
        LocalDateTime now = LocalDateTime.now();
        sig.nowMinutes = now.getHour() * 60 + now.getMinute();
        if (student.getClassGroupId() == null) {
            return;
        }
        LocalDate today = LocalDate.now();
        String semester = AcademicCalendar.currentSemesterValue(today);
        LocalDate start = AcademicCalendar.semesterStart(semester);
        if (start == null) {
            return;
        }
        int week = Math.max(1, (int) (ChronoUnit.DAYS.between(start, today) / 7) + 1);
        if (week > AcademicCalendar.MAX_WEEKS) {
            return;
        }
        List<Course> courses = courseMapper.selectList(new LambdaQueryWrapper<Course>()
                .eq(Course::getClassGroupId, student.getClassGroupId())
                .eq(Course::getSemester, semester)
                .eq(Course::getDayOfWeek, today.getDayOfWeek().getValue())
                .orderByAsc(Course::getStartPeriod));
        for (Course c : courses) {
            int weekStart = c.getWeekStart() == null ? 1 : c.getWeekStart();
            int weekEnd = c.getWeekEnd() == null ? AcademicCalendar.MAX_WEEKS : c.getWeekEnd();
            if (week < weekStart || week > weekEnd) {
                continue;
            }
            if (parseSkipWeeks(c.getSkipWeeks()).contains(week)) {
                continue;
            }
            int sp = c.getStartPeriod() == null ? 1 : c.getStartPeriod();
            int ep = c.getEndPeriod() == null ? sp : c.getEndPeriod();
            sig.todayCourses.add(new CourseInfo(
                    c.getName(),
                    c.getLocation() == null ? "" : c.getLocation(),
                    sp, ep,
                    PERIOD_TIMES.getOrDefault(sp, ""),
                    periodStartMinutes(sp)));
        }
        for (CourseInfo info : sig.todayCourses) {
            if (info.startMinutes() > sig.nowMinutes) {
                sig.nextCourse = info;
                sig.nextCourseMinutesLeft = info.startMinutes() - sig.nowMinutes;
                break;
            }
        }
    }

    private void loadTodos(User student, StudentSignals sig) {
        LocalDate today = LocalDate.now();
        List<StudyPlan> plans = studyPlanMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, student.getId()));
        if (plans.isEmpty()) {
            return;
        }
        List<Integer> planIds = plans.stream().map(StudyPlan::getId).toList();
        List<PlanTask> rows = planTaskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                .in(PlanTask::getPlanId, planIds)
                .ne(PlanTask::getStatus, "DONE")
                .isNotNull(PlanTask::getDueDate)
                .lt(PlanTask::getDueDate, today)
                .orderByAsc(PlanTask::getDueDate));
        for (PlanTask t : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("title", t.getTitle());
            item.put("due_date", t.getDueDate());
            item.put("days_overdue", t.getDueDate() == null ? 0 : ChronoUnit.DAYS.between(t.getDueDate(), today));
            sig.overdueTasks.add(item);
        }
    }

    private void loadLeaves(User student, StudentSignals sig) {
        Long pending = leaveRequestMapper.selectCount(new LambdaQueryWrapper<LeaveRequest>()
                .eq(LeaveRequest::getStudentId, student.getId())
                .eq(LeaveRequest::getStatus, "PENDING"));
        sig.pendingLeaves = pending == null ? 0 : pending.intValue();
        LocalDateTime cutoff = LocalDateTime.now().minusDays(RECENT_LEAVE_DAYS);
        List<LeaveRequest> results = leaveRequestMapper.selectList(new LambdaQueryWrapper<LeaveRequest>()
                .eq(LeaveRequest::getStudentId, student.getId())
                .in(LeaveRequest::getStatus, List.of("APPROVED", "REJECTED"))
                .ge(LeaveRequest::getUpdatedAt, cutoff)
                .orderByDesc(LeaveRequest::getUpdatedAt));
        for (LeaveRequest lv : results) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("start_date", lv.getStartDate() == null ? null : lv.getStartDate().toString());
            item.put("end_date", lv.getEndDate() == null ? null : lv.getEndDate().toString());
            item.put("status", AgentTextUtil.lower(lv.getStatus()));
            item.put("reject_reason", lv.getRejectReason() == null ? "" : lv.getRejectReason());
            sig.recentLeaveResults.add(item);
        }
    }

    private void loadGrowth(User student, StudentSignals sig) {
        List<GrowthRecord> records = growthRecordMapper.selectList(new LambdaQueryWrapper<GrowthRecord>()
                .eq(GrowthRecord::getStudentId, student.getId()));
        sig.recordCount = records.size();
        LocalDate latest = null;
        for (GrowthRecord r : records) {
            if (r.getDate() != null && (latest == null || r.getDate().isAfter(latest))) {
                latest = r.getDate();
            }
        }
        if (latest != null) {
            sig.daysSinceRecord = (int) ChronoUnit.DAYS.between(latest, LocalDate.now());
        }
    }

    private void loadActivity(User student, StudentSignals sig) {
        List<Conversation> convs = conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getUserId, student.getId())
                .orderByDesc(Conversation::getUpdatedAt)
                .last("LIMIT 1"));
        if (!convs.isEmpty() && convs.get(0).getUpdatedAt() != null) {
            LocalDateTime last = convs.get(0).getUpdatedAt();
            long days = ChronoUnit.DAYS.between(last, LocalDateTime.now());
            sig.inactiveDays = (int) Math.max(0, days);
            return;
        }
        if (sig.snapshotInactive != null) {
            try {
                if (sig.snapshotInactive instanceof Number n) {
                    sig.inactiveDays = n.intValue();
                } else {
                    sig.inactiveDays = Integer.parseInt(String.valueOf(sig.snapshotInactive));
                }
            } catch (Exception e) {
                log.warn("画像 inactive_days 非法，已忽略: {}", sig.snapshotInactive);
            }
        }
    }

    private static final Set<String> NEGATIVE_EMOTIONS = Set.of("sad", "angry", "fearful", "disgusted");

    private void loadEmotions(User student, StudentSignals sig) {
        LocalDateTime since = LocalDate.now().minusDays(EMOTION_NEGATIVE_WINDOW_DAYS - 1).atStartOfDay();
        List<EmotionRecord> rows = emotionRecordMapper.selectList(new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getUserId, student.getId())
                .ge(EmotionRecord::getCreatedAt, since)
                .in(EmotionRecord::getEmotion, NEGATIVE_EMOTIONS)
                .orderByDesc(EmotionRecord::getCreatedAt));
        if (rows.isEmpty()) {
            return;
        }
        Set<LocalDate> days = new HashSet<>();
        for (EmotionRecord r : rows) {
            if (r.getCreatedAt() != null) {
                days.add(r.getCreatedAt().toLocalDate());
            }
        }
        sig.negativeEmotionDays = days.size();
        sig.latestNegativeEmotion = rows.get(0).getEmotion() == null ? "" : rows.get(0).getEmotion();
    }

    private void loadPlanProgress(User student, StudentSignals sig) {
        List<StudyPlan> plans = studyPlanMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, student.getId())
                .eq(StudyPlan::getStatus, "ACTIVE")
                .orderByDesc(StudyPlan::getId)
                .last("LIMIT 1"));
        if (plans.isEmpty()) {
            return;
        }
        StudyPlan plan = plans.get(0);
        Long openTasks = planTaskMapper.selectCount(new LambdaQueryWrapper<PlanTask>()
                .eq(PlanTask::getPlanId, plan.getId())
                .ne(PlanTask::getStatus, "DONE"));
        if (openTasks == null || openTasks == 0) {
            return;
        }
        List<PlanCheckin> checkins = planCheckinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getPlanId, plan.getId())
                .orderByDesc(PlanCheckin::getCheckDate)
                .last("LIMIT 1"));
        LocalDate anchor;
        if (!checkins.isEmpty() && checkins.get(0).getCheckDate() != null) {
            anchor = checkins.get(0).getCheckDate();
        } else if (plan.getStartDate() != null) {
            anchor = plan.getStartDate();
        } else if (plan.getCreatedAt() != null) {
            anchor = plan.getCreatedAt().toLocalDate();
        } else {
            return;
        }
        int days = (int) ChronoUnit.DAYS.between(anchor, LocalDate.now());
        if (days >= PLAN_STALL_DAYS) {
            sig.planStalledDays = days;
        }
    }

    private void loadApplications(User student, StudentSignals sig) {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(APPLICATION_STALL_DAYS);
        List<JobApplication> rows = jobApplicationMapper.selectList(new LambdaQueryWrapper<JobApplication>()
                .eq(JobApplication::getUserId, student.getId())
                .eq(JobApplication::getStatus, "todo")
                .le(JobApplication::getCreatedAt, cutoff)
                .orderByAsc(JobApplication::getCreatedAt)
                .last("LIMIT 5"));
        for (JobApplication a : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("job_title", a.getJobTitle());
            item.put("platform_name", a.getPlatformName());
            item.put("company", a.getCompany() == null ? "" : a.getCompany());
            item.put("days", a.getCreatedAt() == null ? 0 : (int) Math.max(0, ChronoUnit.DAYS.between(a.getCreatedAt(), LocalDateTime.now())));
            sig.stalledApplications.add(item);
        }
    }

    // ==================== 触发器 ====================

    private record Action(String trigger, int studentId, int priority, String actionType,
                          String title, String content, String targetRole) {
        Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("trigger", trigger);
            out.put("student_id", studentId);
            out.put("priority", priority);
            out.put("action_type", actionType);
            out.put("title", title);
            out.put("content", content);
            out.put("target_role", targetRole);
            out.put("rule_code", trigger);
            boolean actionable = "student".equals(targetRole) && "system_message".equals(actionType);
            out.put("actionable", actionable);
            out.put("cta_label", actionable ? CTA_LABELS.getOrDefault(trigger, "一键代办") : "");
            return out;
        }
    }

    private static Action action(String trigger, User student, int priority, String actionType,
                                 String title, String content, String targetRole) {
        return new Action(trigger, student.getId(), priority, actionType, title, content, targetRole);
    }

    public List<Map<String, Object>> evaluateStudent(User student, String targetRole) {
        StudentSignals signals = gatherSignals(student, !"teacher".equals(targetRole));
        List<Action> actions = new ArrayList<>();
        for (int i = 0; i < 14; i++) {
            try {
                Action a = evaluateTrigger(i, student, signals);
                if (a != null && (targetRole == null || targetRole.equals(a.targetRole()))) {
                    actions.add(a);
                }
            } catch (Exception e) {
                log.warn("触发器 {} 评估失败 (student={})", i, student.getId(), e);
            }
        }
        actions.sort(Comparator.comparingInt(Action::priority).reversed());
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < Math.min(MAX_PER_STUDENT, actions.size()); i++) {
            out.add(actions.get(i).toMap());
        }
        return out;
    }

    private Action evaluateTrigger(int idx, User student, StudentSignals sig) {
        return switch (idx) {
            case 0 -> crisisEscalation(student, sig);
            case 1 -> examSoon(student, sig);
            case 2 -> gradeRisk(student, sig);
            case 3 -> upcomingCourse(student, sig);
            case 4 -> todoOverdue(student, sig);
            case 5 -> gradeDrop(student, sig);
            case 6 -> leaveStatus(student, sig);
            case 7 -> inactivity(student, sig);
            case 8 -> milestone(student, sig);
            case 9 -> streakBreak(student);
            case 10 -> growthGap(student, sig);
            case 11 -> emotionNegative(student, sig);
            case 12 -> planStall(student, sig);
            case 13 -> applicationStalled(student, sig);
            default -> null;
        };
    }

    private Action emotionNegative(User student, StudentSignals sig) {
        if (sig.negativeEmotionDays < 2) {
            return null;
        }
        String label = switch (sig.latestNegativeEmotion == null ? "" : sig.latestNegativeEmotion) {
            case "sad" -> "难过";
            case "angry" -> "烦躁";
            case "fearful" -> "焦虑";
            case "disgusted" -> "抵触";
            default -> "低落";
        };
        return action("emotion_negative", student, 64, "system_message", "最近心情有点沉",
                "近 3 天里有 " + sig.negativeEmotionDays + " 天记录了" + label + "的情绪。要不要写下来放下它？", "student");
    }

    private Action planStall(User student, StudentSignals sig) {
        if (sig.planStalledDays == null || sig.planStalledDays < PLAN_STALL_DAYS) {
            return null;
        }
        return action("plan_stall", student, 58, "system_message", "学习计划停下来了",
                "进行中的计划已经 " + sig.planStalledDays + " 天没有打卡，今天先安排一件 15 分钟的小事重新启动吧。", "student");
    }

    private Action applicationStalled(User student, StudentSignals sig) {
        if (sig.stalledApplications.isEmpty()) {
            return null;
        }
        Map<String, Object> top = sig.stalledApplications.get(0);
        String more = sig.stalledApplications.size() > 1 ? "等 " + sig.stalledApplications.size() + " 条" : "";
        return action("application_stalled", student, 61, "system_message", "投递停在待投递",
                "「" + top.get("job_title") + "」（" + top.get("platform_name") + "）" + more
                        + "已停在待投递 " + top.get("days") + " 天，今天推进一条吧。", "student");
    }

    private Action crisisEscalation(User student, StudentSignals sig) {
        List<AIDialogSummary> rows = aiDialogSummaryMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getStudentId, student.getId())
                .orderByDesc(AIDialogSummary::getCreatedAt)
                .last("LIMIT 1"));
        AIDialogSummary latest = rows.isEmpty() ? null : rows.get(0);
        Double risk = sig.riskScore;
        if (risk == null) {
            if (latest == null || Boolean.TRUE.equals(latest.getResolved())) {
                return null;
            }
            String lvl = AgentTextUtil.lower(latest.getLevel());
            risk = switch (lvl == null ? "" : lvl) {
                case "severe" -> 85.0;
                case "moderate" -> 65.0;
                case "mild" -> 40.0;
                default -> 0.0;
            };
        } else if (latest != null && Boolean.TRUE.equals(latest.getResolved())) {
            return null;
        }
        if (risk > 75) {
            return action("crisis_escalation", student, 90, "escalation",
                    "高危预警：" + student.getName(),
                    "心理风险评分 " + (int) (double) risk + "，建议立即联系辅导员并跟进干预", "teacher");
        }
        if (risk > 50) {
            return action("crisis_escalation", student, 70, "notification",
                    "注意：" + student.getName() + " 的心理状态变化",
                    "心理风险评分 " + (int) (double) risk + "，请关注学生状态", "teacher");
        }
        return null;
    }

    private Action examSoon(User student, StudentSignals sig) {
        if (sig.upcomingExams.isEmpty()) {
            return null;
        }
        Map<String, Object> nearest = sig.upcomingExams.get(0);
        long days = ((Number) nearest.get("days_left")).longValue();
        String when = days == 0 ? "今天" : days == 1 ? "明天" : days + " 天后";
        String location = AgentTextUtil.str(nearest.get("location"));
        String where = location.isEmpty() ? "" : "，地点 " + location;
        int priority = days <= 3 ? 78 : 62;
        String more = sig.upcomingExams.size() > 1 ? "（共 " + sig.upcomingExams.size() + " 场考试在 7 天内）" : "";
        return action("exam_soon", student, priority, "system_message", "临近考试提醒",
                when + "考《" + nearest.get("course_name") + "》" + nearest.get("start_time")
                        + where + "，记得提前复习" + more, "student");
    }

    private Action gradeRisk(User student, StudentSignals sig) {
        if (!sig.failingCourses.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < Math.min(2, sig.failingCourses.size()); i++) {
                names.add("《" + sig.failingCourses.get(i).get("course_name") + "》");
            }
            String extra = sig.failingCourses.size() > 1 ? "等 " + sig.failingCourses.size() + " 门" : "";
            return action("grade_risk", student, 68, "system_message", "成绩需要关注",
                    String.join("、", names) + extra + "未及格，建议尽快联系老师了解补考/重修安排", "student");
        }
        if ("declining".equals(sig.gradeTrajectory) && sig.latestGpa != null) {
            String prev = sig.prevGpa != null ? "（上一学期 " + pyFloat(sig.prevGpa) + "）" : "";
            return action("grade_risk", student, 55, "system_message", "绩点有所下滑",
                    "最新学期均绩 " + pyFloat(sig.latestGpa) + prev + "，可以找我做一次学情分析", "student");
        }
        return null;
    }

    private static String pyFloat(Double v) {
        return v == null ? "None" : String.valueOf(v);
    }

    private Action upcomingCourse(User student, StudentSignals sig) {
        CourseInfo course = sig.nextCourse;
        if (course == null) {
            return null;
        }
        int minutes = sig.nextCourseMinutesLeft == null ? 0 : sig.nextCourseMinutesLeft;
        String place = course.location() == null || course.location().isEmpty() ? ""
                : "，地点 " + course.location();
        if (minutes <= 90) {
            return action("class_soon", student, 70, "system_message", "下一节课快开始了",
                    "还有 " + minutes + " 分钟上课：" + course.startTime() + "《" + course.name() + "》" + place,
                    "student");
        }
        int remaining = 0;
        for (CourseInfo c : sig.todayCourses) {
            if (c.startMinutes() >= sig.nowMinutes) {
                remaining++;
            }
        }
        return action("class_today", student, 32, "system_message", "今日课程安排",
                "今天还有 " + remaining + " 节课，下一节 " + course.startTime() + "《" + course.name() + "》" + place,
                "student");
    }

    private Action todoOverdue(User student, StudentSignals sig) {
        if (sig.overdueTasks.isEmpty()) {
            return null;
        }
        Map<String, Object> top = sig.overdueTasks.get(0);
        String title = sig.overdueTasks.size() > 1
                ? "有 " + sig.overdueTasks.size() + " 项待办已逾期" : "有一项待办已逾期";
        LocalDate dueDate = (LocalDate) top.get("due_date");
        String due = dueDate == null ? "" : String.format("%02d-%02d", dueDate.getMonthValue(), dueDate.getDayOfMonth());
        return action("todo_overdue", student, 62, "system_message", title,
                "《" + top.get("title") + "》已逾期 " + top.get("days_overdue") + " 天（截止 " + due + "），建议今天先处理",
                "student");
    }

    private Action gradeDrop(User student, StudentSignals sig) {
        if (!"declining".equals(sig.gradeTrajectory)) {
            return null;
        }
        boolean lowAcademic = sig.academicScore != null && sig.academicScore < 50;
        boolean lowGpa = sig.latestGpa != null && sig.latestGpa < 2.0;
        if (!(lowAcademic || lowGpa)) {
            return null;
        }
        String detail = lowAcademic ? "学业评分 " + AgentTextUtil.roundInt(sig.academicScore)
                : "最新学期均绩 " + pyFloat(sig.latestGpa);
        return action("grade_drop", student, 60, "notification", "学业关注：" + student.getName(),
                detail + "，成绩呈下降趋势，建议提供学业支持", "teacher");
    }

    private Action leaveStatus(User student, StudentSignals sig) {
        if (sig.pendingLeaves > 0) {
            return action("leave_pending", student, 45, "system_message", "请假申请审批中",
                    "你有 " + sig.pendingLeaves + " 条请假申请等待导师审批，结果出来我会第一时间告诉你", "student");
        }
        if (!sig.recentLeaveResults.isEmpty()) {
            Map<String, Object> latest = sig.recentLeaveResults.get(0);
            String period = latest.get("start_date") + "~" + latest.get("end_date");
            if ("approved".equals(latest.get("status"))) {
                return action("leave_result", student, 55, "system_message", "请假已通过",
                        "你 " + period + " 的请假申请已通过，记得课后补齐学习进度", "student");
            }
            String reason = AgentTextUtil.str(latest.get("reject_reason"));
            String reasonText = reason.isEmpty() ? "" : "：" + reason;
            return action("leave_result", student, 55, "system_message", "请假未通过",
                    "你 " + period + " 的请假申请未通过" + reasonText + "，可以找我一起看看怎么调整", "student");
        }
        return null;
    }

    private Action inactivity(User student, StudentSignals sig) {
        Integer days = sig.inactiveDays;
        if (days == null || days <= 14) {
            return null;
        }
        return action("prolonged_inactivity", student, 50, "system_message", "好久不见",
                "同学你好，你已经 " + days + " 天没有来找我聊天了。最近过得怎么样？有什么需要帮忙的吗？", "student");
    }

    private Action growthGap(User student, StudentSignals sig) {
        if (sig.recordCount == 0) {
            return action("growth_record_gap", student, 26, "system_message", "完善你的成长档案",
                    "还没有成长记录，记录一条荣誉/竞赛/实践，AI 画像和成长指数会更准", "student");
        }
        Integer days = sig.daysSinceRecord;
        if (days != null && days > 30) {
            return action("growth_record_gap", student, 30, "system_message", "好久没更新成长档案了",
                    "上次记录已经是 " + days + " 天前，把最近的收获记下来吧", "student");
        }
        return null;
    }

    private Action milestone(User student, StudentSignals sig) {
        Double growth = sig.growthScore;
        if (growth == null || growth <= 0) {
            return null;
        }
        int currentStep = (int) (growth / MILESTONE_STEP);
        boolean reached;
        if (sig.prevGrowthScore != null) {
            int prevStep = (int) (sig.prevGrowthScore / MILESTONE_STEP);
            reached = currentStep > prevStep && currentStep > 0;
        } else {
            reached = currentStep > 0 && Math.abs(growth - currentStep * MILESTONE_STEP) < 1.5;
        }
        if (!reached) {
            return null;
        }
        return action("milestone_reached", student, 40, "system_message", "成长里程碑",
                "恭喜！你的成长评分已经达到 " + ((int) (double) growth) + " 分！继续保持，未来可期！", "student");
    }

    private static Set<LocalDate> checkinDays(User student) {
        // 与 Python plan_streak.checkin_days 一致：仅 plan_checkins 表的打卡日期
        return new HashSet<>();
    }

    private Action streakBreak(User student) {
        LocalDate today = LocalDate.now();
        Set<LocalDate> days = new HashSet<>();
        List<PlanCheckin> rows = planCheckinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, student.getId()));
        for (PlanCheckin r : rows) {
            if (r.getCheckDate() != null) {
                days.add(r.getCheckDate());
            }
        }
        if (days.contains(today) || days.contains(today.minusDays(1))) {
            return null;
        }
        int broken = 0;
        LocalDate cursor = today.minusDays(2);
        while (days.contains(cursor)) {
            broken++;
            cursor = cursor.minusDays(1);
        }
        if (broken < 3) {
            return null;
        }
        return action("streak_break", student, 45, "system_message", "连续打卡中断",
                "你的连续打卡已中断，中断前保持了 " + broken + " 天。今天挑一个小任务重新打卡，把连击接回来。",
                "student");
    }

    // ==================== 洞察缓存 / 生成 ====================

    private static String fingerprint(List<Map<String, Object>> actions) {
        List<String> parts = new ArrayList<>();
        for (Map<String, Object> a : actions) {
            parts.add(a.get("trigger") + ":" + a.get("title"));
        }
        parts.sort(Comparator.naturalOrder());
        return String.join("|", parts);
    }

    private String getCachedInsight(User user, List<Map<String, Object>> actions) {
        if (actions == null || actions.isEmpty()) {
            return null;
        }
        String key = user.getId() + "::" + fingerprint(actions);
        InsightEntry entry = insightCache.get(key);
        if (entry == null) {
            return null;
        }
        if (System.currentTimeMillis() - entry.ts() > INSIGHT_TTL_MS) {
            insightCache.remove(key);
            return null;
        }
        return entry.text();
    }

    private String buildInsightPrompt(User user, List<Map<String, Object>> actions) {
        List<Map<String, Object>> picked = new ArrayList<>(actions);
        picked.sort(Comparator.comparingInt((Map<String, Object> m) -> ((Number) m.get("priority")).intValue())
                .reversed());
        if (picked.size() > MAX_ACTIONS_IN_PROMPT) {
            picked = picked.subList(0, MAX_ACTIONS_IN_PROMPT);
        }
        List<String> lines = new ArrayList<>();
        for (Map<String, Object> a : picked) {
            lines.add("- " + a.get("title") + "：" + a.get("content"));
        }
        String name = user.getName() == null || user.getName().isEmpty() ? "同学" : user.getName();
        return AgentPromptService.buildProactiveInsightPrompt(name, String.join("\n", lines), MAX_INSIGHT_CHARS);
    }

    private String produceInsight(User user, List<Map<String, Object>> actions, String key) {
        try {
            String text = llmService.complete(buildInsightPrompt(user, actions), 0.6, 120);
            text = text == null ? "" : text.strip();
            text = text.replaceAll("^\"+|\"+$", "").strip();
            if (text.isEmpty()) {
                return null;
            }
            if (text.length() > MAX_INSIGHT_CHARS * 2) {
                text = text.substring(0, MAX_INSIGHT_CHARS * 2);
            }
            insightCache.put(key, new InsightEntry(System.currentTimeMillis(), text));
            if (insightCache.size() > 2000) {
                List<String> keys = new ArrayList<>(insightCache.keySet());
                for (int i = 0; i < Math.min(500, keys.size()); i++) {
                    insightCache.remove(keys.get(i));
                }
            }
            return text;
        } catch (Exception e) {
            log.info("[AI 洞察] 生成失败，降级为规则文案: {}", e.getMessage());
            return null;
        } finally {
            inflight.remove(key);
        }
    }

    private String generateInsight(User user, List<Map<String, Object>> actions) {
        if (actions == null || actions.isEmpty()) {
            return null;
        }
        String key = user.getId() + "::" + fingerprint(actions);
        String cached = getCachedInsight(user, actions);
        if (cached != null) {
            return cached;
        }
        Future<String> task = inflight.get(key);
        if (task == null) {
            task = insightExecutor.submit(() -> produceInsight(user, actions, key));
            inflight.put(key, task);
        }
        try {
            return task.get(8, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.info("[AI 洞察] 生成超时/异常，降级为规则文案: {}", e.getMessage());
            return null;
        }
    }

    // ==================== 对外接口 ====================

    public Map<String, Object> proactive(User user, Integer studentId) {
        List<Map<String, Object>> actions = new ArrayList<>();
        String role = AgentTextUtil.lower(user.getRole());
        if ("student".equals(role)) {
            actions = evaluateStudent(user, "student");
        } else if ("admin".equals(role)) {
            LambdaQueryWrapper<User> query = new LambdaQueryWrapper<User>().eq(User::getRole, "STUDENT");
            if (studentId != null) {
                query.eq(User::getId, studentId);
            }
            List<User> students = userMapper.selectList(query);
            for (User student : students) {
                actions.addAll(evaluateStudent(student, "teacher"));
            }
            actions.sort(Comparator.comparingInt((Map<String, Object> m) -> ((Number) m.get("priority")).intValue())
                    .reversed());
        }
        String insight = ("student".equals(role) && !actions.isEmpty()) ? getCachedInsight(user, actions) : null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("actions", actions.size() > 10 ? new ArrayList<>(actions.subList(0, 10)) : actions);
        out.put("count", actions.size());
        out.put("insight", insight);
        out.put("evaluated_at", AgentTextUtil.isoUtcNow());
        out.put("trace_id", "prc-" + user.getId() + "-" + System.currentTimeMillis());
        return out;
    }

    public Map<String, Object> proactiveInsight(User user) {
        Map<String, Object> out = new LinkedHashMap<>();
        String role = AgentTextUtil.lower(user.getRole());
        if (!"student".equals(role)) {
            out.put("insight", null);
            out.put("cached", false);
            return out;
        }
        List<Map<String, Object>> actions = evaluateStudent(user, "student");
        if (actions.isEmpty()) {
            out.put("insight", null);
            out.put("cached", false);
            return out;
        }
        String cached = getCachedInsight(user, actions);
        if (cached != null) {
            out.put("insight", cached);
            out.put("cached", true);
            return out;
        }
        String insight = generateInsight(user, actions);
        out.put("insight", insight);
        out.put("cached", false);
        return out;
    }
}
