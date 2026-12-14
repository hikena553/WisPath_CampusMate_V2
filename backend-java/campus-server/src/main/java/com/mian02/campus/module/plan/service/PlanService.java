package com.mian02.campus.module.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.community.entity.CommunityPost;
import com.mian02.campus.module.community.mapper.CommunityPostMapper;
import com.mian02.campus.module.growth.service.BadgeService;
import com.mian02.campus.module.plan.entity.ExternalPlatform;
import com.mian02.campus.module.plan.entity.GrowthGoal;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.entity.PlanStage;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.PlanTaskRecord;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.entity.StudySession;
import com.mian02.campus.module.plan.mapper.ExternalPlatformMapper;
import com.mian02.campus.module.plan.mapper.GrowthGoalMapper;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.plan.mapper.PlanStageMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskRecordMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import com.mian02.campus.module.plan.mapper.StudySessionMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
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
 * 学习计划主服务（复刻 Python app/api/plan.py 的 32 个端点）：
 * 长期目标 / 学习计划 / 任务 / 进度回填 / 打卡闭环 / 今日视图 / 阶段闯关 / AI 建议 / 洞察 / 周报 / 动态调整。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlanService {

    private static final Set<String> ALLOWED_KINDS = Set.of("study", "practice", "quiz", "game");
    private static final Set<String> ALLOWED_METRICS = Set.of("minutes", "count", "score", "times");

    private final GrowthGoalMapper goalMapper;
    private final StudyPlanMapper planMapper;
    private final PlanTaskMapper taskMapper;
    private final PlanStageMapper stageMapper;
    private final PlanCheckinMapper checkinMapper;
    private final PlanTaskRecordMapper recordMapper;
    private final StudySessionMapper sessionMapper;
    private final ExternalPlatformMapper platformMapper;
    private final CommunityPostMapper communityPostMapper;
    private final UserMapper userMapper;

    private final PlanProgressService progressService;
    private final PlanStreakService streakService;
    private final PlanStageAiService stageAiService;
    private final StudyStatsService studyStatsService;
    private final PlanReminderService reminderService;
    private final LearningEventService learningEventService;
    private final BadgeService badgeService;

    // ==================== 基础工具 ====================

    private static String lc(String v) {
        return v == null ? null : v.toLowerCase(Locale.ROOT);
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static String strOr(Object v, String def) {
        String s = v == null ? null : String.valueOf(v);
        return s == null || s.isEmpty() ? def : s;
    }

    private static String trimTo(String v, int max) {
        if (v == null) {
            return null;
        }
        return v.length() <= max ? v : v.substring(0, max);
    }

    private static int intOr(Object v, int def) {
        if (v == null) {
            return def;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        String s = String.valueOf(v).strip();
        if (s.isEmpty()) {
            return def;
        }
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw BizException.unprocessable("字段类型不正确：" + s);
        }
    }

    private static Integer nullableInt(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        String s = String.valueOf(v).strip();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw BizException.unprocessable("字段类型不正确：" + s);
        }
    }

    private static boolean boolOr(Object v, boolean def) {
        if (v == null) {
            return def;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(String.valueOf(v));
    }

    private static String requiredString(Map<String, Object> body, String key) {
        Object v = body == null ? null : body.get(key);
        if (v == null) {
            throw BizException.unprocessable(key + " 不能为空");
        }
        return String.valueOf(v);
    }

    private static String requiredNonBlank(Map<String, Object> body, String key) {
        String v = requiredString(body, key);
        if (v.strip().isEmpty()) {
            throw BizException.unprocessable(key + " 不能为空");
        }
        return v;
    }

    private static int requiredInt(Map<String, Object> body, String key) {
        Object v = body == null ? null : body.get(key);
        if (v == null) {
            throw BizException.unprocessable(key + " 不能为空");
        }
        return intOr(v, 0);
    }

    private static LocalDate parseDate(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).strip();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) {
            return null;
        }
        try {
            return LocalDate.parse(s);
        } catch (Exception e) {
            throw BizException.badRequest("日期格式需为 YYYY-MM-DD");
        }
    }

    private static final DateTimeFormatter DT_SEC = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter DT_MICRO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS");

    private static String iso(LocalDateTime dt) {
        if (dt == null) {
            return null;
        }
        return dt.getNano() == 0 ? dt.format(DT_SEC) : dt.format(DT_MICRO);
    }

    private static String isoDate(LocalDate d) {
        return d == null ? null : d.toString();
    }

    private static LocalDateTime toLocalDateTime(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof LocalDateTime dt) {
            return dt;
        }
        if (v instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime();
        }
        if (v instanceof java.util.Date d) {
            return LocalDateTime.ofInstant(d.toInstant(), ZoneOffset.UTC);
        }
        return null;
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private User requireUser(int userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return user;
    }

    // ==================== 任务绑定校验 ====================

    private void validateTaskBinding(int userId, Integer platformId, String metric) {
        if (!ALLOWED_METRICS.contains(metric)) {
            throw BizException.badRequest("统计指标不合法");
        }
        if (platformId == null) {
            return;
        }
        ExternalPlatform platform = platformMapper.selectById(platformId);
        if (platform == null
                || !Boolean.TRUE.equals(platform.getEnabled())
                || (platform.getOwnerId() != null && platform.getOwnerId() != userId)) {
            throw BizException.notFound("学习平台不存在或已停用");
        }
        if (!PlatformCatalog.parseMetrics(platform.getMetrics()).contains(metric)) {
            throw BizException.badRequest("该平台不支持按「"
                    + PlatformCatalog.METRIC_LABELS.getOrDefault(metric, metric) + "」记录");
        }
    }

    private static String[] normalizeTaskBinding(Object kindRaw, Object metricRaw) {
        String kind = kindRaw == null ? "study" : String.valueOf(kindRaw).strip();
        String metric = metricRaw == null ? "minutes" : String.valueOf(metricRaw).strip();
        if (!ALLOWED_KINDS.contains(kind)) {
            throw BizException.badRequest("任务类型不合法");
        }
        if (!ALLOWED_METRICS.contains(metric)) {
            throw BizException.badRequest("统计指标不合法");
        }
        return new String[]{kind, metric};
    }

    // ==================== 长期目标 ====================

    public List<Map<String, Object>> listGoals(int userId) {
        List<GrowthGoal> goals = goalMapper.selectList(new LambdaQueryWrapper<GrowthGoal>()
                .eq(GrowthGoal::getStudentId, userId)
                .ne(GrowthGoal::getStatus, "PAUSED")
                .orderByDesc(GrowthGoal::getCreatedAt));
        List<Map<String, Object>> out = new ArrayList<>();
        for (GrowthGoal g : goals) {
            Long planCount = planMapper.selectCount(new LambdaQueryWrapper<StudyPlan>()
                    .eq(StudyPlan::getGoalId, g.getId())
                    .eq(StudyPlan::getStudentId, userId));
            out.add(goalOut(g, planCount == null ? 0 : planCount.intValue()));
        }
        return out;
    }

    private Map<String, Object> goalOut(GrowthGoal g, int planCount) {
        return map(
                "id", g.getId(),
                "student_id", g.getStudentId(),
                "goal_type", g.getGoalType(),
                "title", g.getTitle(),
                "target_date", isoDate(g.getTargetDate()),
                "status", lc(g.getStatus()),
                "progress", g.getProgress() == null ? 0 : g.getProgress(),
                "note", g.getNote(),
                "created_at", iso(g.getCreatedAt()),
                "plan_count", planCount);
    }

    public Map<String, Object> createGoal(int userId, Map<String, Object> body) {
        String title = requiredString(body, "title");
        GrowthGoal goal = new GrowthGoal();
        goal.setStudentId(userId);
        goal.setGoalType(strOr(body.get("goal_type"), "就业"));
        goal.setHorizon("long");
        goal.setTitle(title.strip());
        goal.setTargetDate(parseDate(body.get("target_date")));
        goal.setStatus("ACTIVE");
        goal.setProgress(0);
        goal.setNote(str(body.get("note")));
        goal.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        goalMapper.insert(goal);
        return goalOut(goal, 0);
    }

    public Map<String, Object> updateGoal(int userId, int goalId, Map<String, Object> body) {
        GrowthGoal goal = goalMapper.selectOne(new LambdaQueryWrapper<GrowthGoal>()
                .eq(GrowthGoal::getId, goalId).eq(GrowthGoal::getStudentId, userId));
        if (goal == null) {
            throw BizException.notFound("目标不存在");
        }
        if (body.containsKey("goal_type") && body.get("goal_type") != null) {
            goal.setGoalType(String.valueOf(body.get("goal_type")));
        }
        if (body.containsKey("title") && body.get("title") != null) {
            goal.setTitle(String.valueOf(body.get("title")));
        }
        if (body.containsKey("target_date")) {
            goal.setTargetDate(parseDate(body.get("target_date")));
        }
        if (body.containsKey("status") && body.get("status") != null) {
            goal.setStatus(String.valueOf(body.get("status")).toUpperCase(Locale.ROOT));
        }
        if (body.containsKey("progress") && body.get("progress") != null) {
            goal.setProgress(intOr(body.get("progress"), 0));
        }
        if (body.containsKey("note") && body.get("note") != null) {
            goal.setNote(String.valueOf(body.get("note")));
        }
        goalMapper.updateById(goal);
        Long planCount = planMapper.selectCount(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getGoalId, goal.getId()).eq(StudyPlan::getStudentId, userId));
        return goalOut(goal, planCount == null ? 0 : planCount.intValue());
    }

    public Map<String, Object> deleteGoal(int userId, int goalId) {
        GrowthGoal goal = goalMapper.selectOne(new LambdaQueryWrapper<GrowthGoal>()
                .eq(GrowthGoal::getId, goalId).eq(GrowthGoal::getStudentId, userId));
        if (goal == null) {
            throw BizException.notFound("目标不存在");
        }
        planMapper.update(null, new LambdaUpdateWrapper<StudyPlan>()
                .eq(StudyPlan::getGoalId, goalId).set(StudyPlan::getGoalId, null));
        goalMapper.deleteById(goalId);
        return map("message", "deleted");
    }

    // ==================== 学习计划 ====================

    public List<Map<String, Object>> listPlans(int userId, String status) {
        LocalDate today = streakService.localToday();
        List<StudyPlan> plans = planMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, userId)
                .orderByDesc(StudyPlan::getCreatedAt));
        List<Map<String, Object>> out = new ArrayList<>();
        for (StudyPlan p : plans) {
            if (!planVisible(p, status, today)) {
                continue;
            }
            out.add(serializePlan(p, today));
        }
        return out;
    }

    private static boolean planVisible(StudyPlan p, String status, LocalDate today) {
        String st = lc(p.getStatus());
        if ("completed".equals(st)) {
            return "completed".equals(status);
        }
        boolean expired = p.getEndDate() != null && p.getEndDate().isBefore(today);
        if ("expired".equals(status)) {
            return expired;
        }
        if ("active".equals(status)) {
            return !expired;
        }
        return true;
    }

    private Map<String, Object> serializePlan(StudyPlan p, LocalDate todayOrNull) {
        LocalDate today = todayOrNull == null ? streakService.localToday() : todayOrNull;
        List<PlanTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                .eq(PlanTask::getPlanId, p.getId()));
        int total = tasks.size();
        int done = 0;
        int overdue = 0;
        for (PlanTask t : tasks) {
            boolean isDone = "DONE".equalsIgnoreCase(t.getStatus());
            if (isDone) {
                done++;
            }
            if (!isDone && t.getDueDate() != null && t.getDueDate().isBefore(today)) {
                overdue++;
            }
        }
        int rate = total > 0 ? (int) Math.rint(done * 100.0 / total) : 0;
        String goalTitle = null;
        if (p.getGoalId() != null) {
            GrowthGoal goal = goalMapper.selectById(p.getGoalId());
            goalTitle = goal == null ? null : goal.getTitle();
        }
        Long checkinDays = checkinMapper.selectCount(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getPlanId, p.getId())
                .eq(PlanCheckin::getStudentId, p.getStudentId()));
        return map(
                "id", p.getId(),
                "student_id", p.getStudentId(),
                "goal_id", p.getGoalId(),
                "title", p.getTitle(),
                "objective", p.getObjective(),
                "stage", p.getStage(),
                "start_date", isoDate(p.getStartDate()),
                "end_date", isoDate(p.getEndDate()),
                "status", lc(p.getStatus()),
                "created_at", iso(p.getCreatedAt()),
                "task_total", total,
                "task_done", done,
                "done_rate", rate,
                "overdue", overdue,
                "goal_title", goalTitle,
                "checkin_days", checkinDays == null ? 0 : checkinDays.intValue());
    }

    public Map<String, Object> createPlan(int userId, Map<String, Object> body) {
        String title = requiredString(body, "title");
        String startRaw = requiredString(body, "start_date");
        LocalDate start = parseDate(startRaw);
        if (start == null) {
            start = streakService.localToday();
        }
        StudyPlan plan = new StudyPlan();
        plan.setStudentId(userId);
        plan.setGoalId(nullableInt(body.get("goal_id")));
        plan.setTitle(title.strip());
        plan.setObjective(str(body.get("objective")));
        plan.setStage(str(body.get("stage")));
        plan.setStartDate(start);
        plan.setEndDate(parseDate(body.get("end_date")));
        plan.setStatus("ACTIVE");
        plan.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        planMapper.insert(plan);
        return serializePlan(plan, null);
    }

    public Map<String, Object> generatePlan(int userId, Map<String, Object> body) {
        User user = requireUser(userId);
        if (!"student".equalsIgnoreCase(user.getRole())) {
            throw BizException.forbidden("仅学生可生成个人学习计划");
        }
        String planTitle = requiredNonBlank(body, "plan_title");
        if (planTitle.length() > 200) {
            throw BizException.unprocessable("plan_title 长度不能超过 200");
        }
        int weeks = intOr(body.get("weeks"), 8);
        if (weeks < 2 || weeks > 52) {
            throw BizException.unprocessable("weeks 需在 2-52 之间");
        }
        int hoursPerWeek = intOr(body.get("hours_per_week"), 6);
        if (hoursPerWeek < 1 || hoursPerWeek > 80) {
            throw BizException.unprocessable("hours_per_week 需在 1-80 之间");
        }
        String objectiveRaw = str(body.get("objective"));
        if (objectiveRaw != null && objectiveRaw.length() > 1000) {
            throw BizException.unprocessable("objective 长度不能超过 1000");
        }
        String goalTitle = str(body.get("goal_title"));
        if (goalTitle != null && goalTitle.length() > 200) {
            throw BizException.unprocessable("goal_title 长度不能超过 200");
        }
        LocalDate start = parseDate(body.get("start_date"));
        if (start == null) {
            start = streakService.localToday();
        }
        LocalDate end = start.plusWeeks(weeks);

        Integer goalId = null;
        if (goalTitle != null && !goalTitle.strip().isEmpty()) {
            GrowthGoal goal = new GrowthGoal();
            goal.setStudentId(userId);
            goal.setGoalType(strOr(body.get("goal_type"), "其他"));
            goal.setHorizon("long");
            goal.setTitle(trimTo(goalTitle.strip(), 200));
            goal.setTargetDate(end);
            goal.setStatus("ACTIVE");
            goal.setProgress(0);
            goal.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
            goalMapper.insert(goal);
            goalId = goal.getId();
        }

        StudyPlan plan = new StudyPlan();
        plan.setStudentId(userId);
        plan.setGoalId(goalId);
        plan.setTitle(trimTo(planTitle.strip(), 200));
        String objective = objectiveRaw == null || objectiveRaw.strip().isEmpty()
                ? "每周投入约 " + hoursPerWeek + " 小时，持续 " + weeks + " 周"
                : objectiveRaw.strip();
        plan.setObjective(objective);
        plan.setStage(weeks + " 周成长计划");
        plan.setStartDate(start);
        plan.setEndDate(end);
        plan.setStatus("ACTIVE");
        plan.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        planMapper.insert(plan);

        PlanStageAiService.StagePlan stagePlan = stageAiService.aiGenerateStages(plan);
        List<PlanStage> created = stageAiService.persistGeneratedStages(plan, stagePlan.stages());
        learningEventService.emit(userId, "plan.generated", "plan", plan.getId(), null,
                map("stages", created.size(), "weeks", weeks));

        List<Map<String, Object>> stages = new ArrayList<>();
        for (PlanStage s : created) {
            stages.add(serializeStage(s));
        }
        return map(
                "plan", serializePlan(plan, null),
                "goal_id", goalId,
                "summary", stagePlan.summary(),
                "stages", stages);
    }

    public Map<String, Object> updatePlan(int userId, int planId, Map<String, Object> body) {
        StudyPlan plan = planMapper.selectOne(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getId, planId).eq(StudyPlan::getStudentId, userId));
        if (plan == null) {
            throw BizException.notFound("计划不存在");
        }
        if (body.containsKey("title") && body.get("title") != null) {
            plan.setTitle(String.valueOf(body.get("title")));
        }
        if (body.containsKey("objective") && body.get("objective") != null) {
            plan.setObjective(String.valueOf(body.get("objective")));
        }
        if (body.containsKey("stage") && body.get("stage") != null) {
            plan.setStage(String.valueOf(body.get("stage")));
        }
        if (body.containsKey("start_date")) {
            plan.setStartDate(parseDate(body.get("start_date")));
        }
        if (body.containsKey("end_date")) {
            plan.setEndDate(parseDate(body.get("end_date")));
        }
        if (body.containsKey("goal_id") && body.get("goal_id") != null) {
            plan.setGoalId(nullableInt(body.get("goal_id")));
        }
        if (body.containsKey("status") && body.get("status") != null) {
            plan.setStatus(String.valueOf(body.get("status")).toUpperCase(Locale.ROOT));
        }
        if (!"COMPLETED".equalsIgnoreCase(plan.getStatus())) {
            List<PlanTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                    .eq(PlanTask::getPlanId, plan.getId()));
            if (!tasks.isEmpty() && tasks.stream().allMatch(t -> "DONE".equalsIgnoreCase(t.getStatus()))) {
                plan.setStatus("COMPLETED");
            }
        }
        planMapper.updateById(plan);
        return serializePlan(plan, null);
    }

    public Map<String, Object> deletePlan(int userId, int planId) {
        StudyPlan plan = planMapper.selectOne(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getId, planId).eq(StudyPlan::getStudentId, userId));
        if (plan == null) {
            throw BizException.notFound("计划不存在");
        }
        checkinMapper.delete(new LambdaQueryWrapper<PlanCheckin>().eq(PlanCheckin::getPlanId, planId));
        List<PlanTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                .eq(PlanTask::getPlanId, planId));
        List<Integer> taskIds = new ArrayList<>();
        for (PlanTask t : tasks) {
            taskIds.add(t.getId());
        }
        if (!taskIds.isEmpty()) {
            recordMapper.delete(new LambdaQueryWrapper<PlanTaskRecord>()
                    .in(PlanTaskRecord::getTaskId, taskIds));
        }
        taskMapper.delete(new LambdaQueryWrapper<PlanTask>().eq(PlanTask::getPlanId, planId));
        stageMapper.delete(new LambdaQueryWrapper<PlanStage>().eq(PlanStage::getPlanId, planId));
        planMapper.deleteById(planId);
        return map("message", "deleted");
    }

    // ==================== 计划任务 ====================

    public List<Map<String, Object>> listTasks(int userId, Integer planId, String status) {
        List<PlanTask> tasks = taskMapper.selectStudentTasks(
                userId,
                planId != null && planId > 0 ? planId : null,
                status != null && !status.isEmpty() ? status : null);
        if (tasks.isEmpty()) {
            return new ArrayList<>();
        }
        List<StudyPlan> plans = planMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, userId));
        Map<Integer, String> planTitles = new HashMap<>();
        for (StudyPlan p : plans) {
            planTitles.put(p.getId(), p.getTitle());
        }

        LocalDate today = streakService.localToday();
        Set<Integer> checkedTaskIds = new HashSet<>();
        for (PlanCheckin c : checkinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, userId).eq(PlanCheckin::getCheckDate, today))) {
            if (c.getTaskId() != null) {
                checkedTaskIds.add(c.getTaskId());
            }
        }
        Map<Integer, Map<String, Integer>> focusMap = focusToday(userId, today, null);
        Map<Integer, Map<String, Object>> progress = progressService.attachProgress(tasks);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PlanTask t : tasks) {
            Map<String, Integer> focus = focusMap.getOrDefault(t.getId(), Map.of());
            out.add(taskOut(t, planTitles.getOrDefault(t.getPlanId(), ""), progress.get(t.getId()),
                    checkedTaskIds.contains(t.getId()),
                    focus.getOrDefault("minutes", 0), focus.getOrDefault("sessions", 0)));
        }
        return out;
    }

    /** 今日专注聚合：task_id -> {minutes, sessions}；ids 为 null 表示不限任务。 */
    private Map<Integer, Map<String, Integer>> focusToday(int userId, LocalDate today, List<Integer> ids) {
        Map<Integer, Map<String, Integer>> out = new HashMap<>();
        if (ids != null && ids.isEmpty()) {
            return out;
        }
        QueryWrapper<StudySession> qw = new QueryWrapper<>();
        qw.select("task_id", "SUM(actual_minutes) AS minutes", "COUNT(id) AS cnt")
                .eq("student_id", userId)
                .eq("mode", "focus")
                .eq("study_date", today)
                .isNotNull("task_id");
        if (ids != null) {
            qw.in("task_id", ids);
        }
        qw.groupBy("task_id");
        for (Map<String, Object> row : sessionMapper.selectMaps(qw)) {
            Object tid = row.get("task_id");
            if (!(tid instanceof Number n)) {
                continue;
            }
            Map<String, Integer> m = new HashMap<>();
            m.put("minutes", row.get("minutes") instanceof Number mm ? mm.intValue() : 0);
            m.put("sessions", row.get("cnt") instanceof Number cc ? cc.intValue() : 0);
            out.put(n.intValue(), m);
        }
        return out;
    }

    private Map<String, Object> taskOut(PlanTask t, String planTitle, Map<String, Object> prog,
                                        boolean checkedToday, int focusMinutes, int focusSessions) {
        Map<String, Object> p = prog == null ? Map.of() : prog;
        return map(
                "id", t.getId(),
                "plan_id", t.getPlanId(),
                "stage_id", t.getStageId(),
                "title", t.getTitle(),
                "description", t.getDescription(),
                "due_date", isoDate(t.getDueDate()),
                "priority", lc(t.getPriority()),
                "status", lc(t.getStatus()),
                "order_index", t.getOrderIndex() == null ? 0 : t.getOrderIndex(),
                "created_at", iso(t.getCreatedAt()),
                "plan_title", planTitle,
                "checked_today", checkedToday,
                "estimated_minutes", t.getEstimatedMinutes() == null ? 0 : t.getEstimatedMinutes(),
                "estimated_pomodoros", t.getEstimatedPomodoros() == null ? 0 : t.getEstimatedPomodoros(),
                "tags", t.getTags(),
                "focus_minutes_today", focusMinutes,
                "focus_sessions_today", focusSessions,
                "kind", strOr(t.getKind(), "study"),
                "platform_id", t.getPlatformId(),
                "platform_name", p.get("platform_name"),
                "metric", strOr(t.getMetric(), "minutes"),
                "target_value", t.getTargetValue(),
                "current_value", p.get("current_value") == null ? 0 : p.get("current_value"),
                "progress_pct", p.get("progress_pct") == null ? 0 : p.get("progress_pct"),
                "record_count", p.get("record_count") == null ? 0 : p.get("record_count"));
    }

    public Map<String, Object> createTask(int userId, Map<String, Object> body) {
        int planId = requiredInt(body, "plan_id");
        String title = requiredString(body, "title");
        StudyPlan plan = planMapper.selectOne(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getId, planId).eq(StudyPlan::getStudentId, userId));
        if (plan == null) {
            throw BizException.notFound("计划不存在");
        }
        Integer stageId = nullableInt(body.get("stage_id"));
        if (stageId != null) {
            PlanStage stage = stageMapper.selectOne(new LambdaQueryWrapper<PlanStage>()
                    .eq(PlanStage::getId, stageId).eq(PlanStage::getPlanId, planId));
            if (stage == null) {
                throw BizException.notFound("阶段不存在");
            }
        }
        String[] km = normalizeTaskBinding(body.get("kind"), body.get("metric"));
        Integer platformId = nullableInt(body.get("platform_id"));
        validateTaskBinding(userId, platformId, km[1]);
        Integer target = nullableInt(body.get("target_value"));
        if (target == null || target <= 0) {
            target = null;
        }
        PlanTask task = new PlanTask();
        task.setPlanId(planId);
        task.setStageId(stageId);
        task.setTitle(title.strip());
        task.setDescription(str(body.get("description")));
        task.setDueDate(parseDate(body.get("due_date")));
        task.setPriority(strOr(body.get("priority"), "medium").toUpperCase(Locale.ROOT));
        task.setStatus("TODO");
        task.setOrderIndex(intOr(body.get("order_index"), 0));
        task.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        task.setEstimatedMinutes(Math.max(0, intOr(body.get("estimated_minutes"), 0)));
        task.setEstimatedPomodoros(Math.max(0, intOr(body.get("estimated_pomodoros"), 0)));
        task.setTags(str(body.get("tags")));
        task.setKind(km[0]);
        task.setPlatformId(platformId);
        task.setMetric(km[1]);
        task.setTargetValue(target);
        taskMapper.insert(task);
        Map<Integer, Map<String, Object>> progress = progressService.attachProgress(List.of(task));
        return taskOut(task, plan.getTitle(), progress.get(task.getId()), false, 0, 0);
    }

    public Map<String, Object> createQuickTask(int userId, Map<String, Object> body) {
        String title = requiredString(body, "title");
        StudyPlan plan = planMapper.selectOne(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, userId)
                .eq(StudyPlan::getStatus, "ACTIVE")
                .orderByDesc(StudyPlan::getCreatedAt)
                .last("LIMIT 1"));
        if (plan == null) {
            throw BizException.badRequest("还没有进行中的学习计划，先立一个目标吧");
        }
        PlanStage stage = stageMapper.selectOne(new LambdaQueryWrapper<PlanStage>()
                .eq(PlanStage::getPlanId, plan.getId())
                .eq(PlanStage::getStatus, "ACTIVE")
                .orderByAsc(PlanStage::getOrderIndex)
                .last("LIMIT 1"));
        LocalDate due = parseDate(body.get("due_date"));
        if (due == null) {
            due = streakService.localToday();
        }
        PlanTask task = new PlanTask();
        task.setPlanId(plan.getId());
        task.setStageId(stage == null ? null : stage.getId());
        task.setTitle(trimTo(title.strip(), 200));
        task.setDescription(str(body.get("note")));
        task.setDueDate(due);
        task.setPriority("MEDIUM");
        task.setStatus("TODO");
        task.setOrderIndex(99);
        task.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        task.setEstimatedMinutes(0);
        task.setEstimatedPomodoros(0);
        task.setKind("study");
        task.setMetric("minutes");
        taskMapper.insert(task);
        return taskOut(task, plan.getTitle(), null, false, 0, 0);
    }

    public Map<String, Object> updateTask(int userId, int taskId, Map<String, Object> body) {
        PlanTask task = requireUserTask(userId, taskId);
        LocalDate today = streakService.localToday();
        if (body.containsKey("title") && body.get("title") != null) {
            task.setTitle(String.valueOf(body.get("title")));
        }
        if (body.containsKey("description") && body.get("description") != null) {
            task.setDescription(String.valueOf(body.get("description")));
        }
        if (body.containsKey("due_date")) {
            task.setDueDate(parseDate(body.get("due_date")));
        }
        if (body.containsKey("priority") && body.get("priority") != null) {
            task.setPriority(String.valueOf(body.get("priority")).toUpperCase(Locale.ROOT));
        }
        if (body.containsKey("status") && body.get("status") != null) {
            task.setStatus(String.valueOf(body.get("status")).toUpperCase(Locale.ROOT));
        }
        if (body.containsKey("order_index") && body.get("order_index") != null) {
            task.setOrderIndex(intOr(body.get("order_index"), 0));
        }
        if (body.containsKey("stage_id") && body.get("stage_id") != null) {
            Integer stageId = nullableInt(body.get("stage_id"));
            PlanStage stage = stageMapper.selectOne(new LambdaQueryWrapper<PlanStage>()
                    .eq(PlanStage::getId, stageId).eq(PlanStage::getPlanId, task.getPlanId()));
            if (stage == null) {
                throw BizException.notFound("阶段不存在");
            }
            task.setStageId(stageId);
        }
        if (body.containsKey("estimated_minutes") && body.get("estimated_minutes") != null) {
            task.setEstimatedMinutes(intOr(body.get("estimated_minutes"), 0));
        }
        if (body.containsKey("estimated_pomodoros") && body.get("estimated_pomodoros") != null) {
            task.setEstimatedPomodoros(intOr(body.get("estimated_pomodoros"), 0));
        }
        if (body.containsKey("tags") && body.get("tags") != null) {
            task.setTags(String.valueOf(body.get("tags")));
        }
        Object kindRaw = body.containsKey("kind") ? body.get("kind") : task.getKind();
        Object metricRaw = body.containsKey("metric") ? body.get("metric") : task.getMetric();
        String[] km = normalizeTaskBinding(kindRaw, metricRaw);
        Integer platformId = body.containsKey("platform_id")
                ? nullableInt(body.get("platform_id")) : task.getPlatformId();
        validateTaskBinding(userId, platformId, km[1]);
        String oldStatus = task.getStatus();
        task.setKind(km[0]);
        task.setMetric(km[1]);
        task.setPlatformId(platformId);
        if (body.containsKey("target_value")) {
            Integer target = nullableInt(body.get("target_value"));
            task.setTargetValue(target == null || target <= 0 ? null : target);
        }
        boolean becameDone = "DONE".equalsIgnoreCase(task.getStatus())
                && !"DONE".equalsIgnoreCase(oldStatus);
        if (becameDone) {
            Long exists = checkinMapper.selectCount(new LambdaQueryWrapper<PlanCheckin>()
                    .eq(PlanCheckin::getTaskId, task.getId())
                    .eq(PlanCheckin::getCheckDate, today));
            if (exists == null || exists == 0) {
                PlanCheckin c = new PlanCheckin();
                c.setStudentId(userId);
                c.setPlanId(task.getPlanId());
                c.setTaskId(task.getId());
                c.setCheckDate(today);
                c.setMinutes(30);
                c.setNote("完成任务自动打卡");
                c.setSource("task_done");
                checkinMapper.insert(c);
            }
            learningEventService.emit(userId, "plan.task_done", "plan_task", task.getId(), null,
                    map("plan_id", task.getPlanId()));
            badgeService.evaluateAndAward(requireUser(userId));
        }
        taskMapper.updateById(task);
        Map<Integer, Map<String, Object>> progress = progressService.attachProgress(List.of(task));
        StudyPlan plan = planMapper.selectById(task.getPlanId());
        return taskOut(task, plan == null ? "" : plan.getTitle(), progress.get(task.getId()), false, 0, 0);
    }

    private PlanTask requireUserTask(int userId, int taskId) {
        PlanTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw BizException.notFound("任务不存在");
        }
        StudyPlan plan = planMapper.selectById(task.getPlanId());
        if (plan == null || plan.getStudentId() == null || plan.getStudentId() != userId) {
            throw BizException.notFound("任务不存在");
        }
        return task;
    }

    public Map<String, Object> createTaskRecord(int userId, int taskId, Map<String, Object> body) {
        PlanTask task = requireUserTask(userId, taskId);
        String metric = strOr(body.get("metric"), strOr(task.getMetric(), "minutes")).strip();
        String taskMetric = strOr(task.getMetric(), "minutes");
        if (!metric.equals(taskMetric)) {
            throw BizException.badRequest("该任务按「"
                    + PlatformCatalog.METRIC_LABELS.getOrDefault(taskMetric, taskMetric)
                    + "」计量，不能按其他指标记录");
        }
        Integer platformId = body.get("platform_id") != null
                ? nullableInt(body.get("platform_id")) : task.getPlatformId();
        validateTaskBinding(userId, platformId, metric);
        int value = intOr(body.get("value"), 0);
        if (value < 0) {
            throw BizException.badRequest("记录值不能为负数");
        }
        LocalDate studyDate = parseDate(body.get("study_date"));
        if (studyDate == null) {
            studyDate = streakService.localToday();
        }
        String note = str(body.get("note"));
        note = note == null ? null : note.strip();
        if (note != null && note.isEmpty()) {
            note = null;
        }
        note = trimTo(note, 300);
        User user = requireUser(userId);

        if ("minutes".equals(metric)) {
            if (value < 1 || value > 1440) {
                throw BizException.badRequest("分钟数需在 1-1440 之间");
            }
            LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
            StudySession session = new StudySession();
            session.setStudentId(userId);
            session.setMode("focus");
            session.setTaskTitle(trimTo(task.getTitle(), 200));
            session.setPlannedMinutes(value);
            session.setActualMinutes(value);
            session.setCompleted(true);
            session.setStudyDate(studyDate);
            session.setStartedAt(nowUtc);
            session.setEndedAt(nowUtc);
            session.setPlanId(task.getPlanId());
            session.setTaskId(task.getId());
            String tags = task.getTags();
            String tag = null;
            if (tags != null && !tags.isEmpty()) {
                String first = tags.split(",")[0].strip();
                tag = trimTo(first, 50);
                if (tag != null && tag.isEmpty()) {
                    tag = null;
                }
            }
            session.setTag(tag);
            session.setSource("external");
            session.setPlatformId(platformId);
            sessionMapper.insert(session);

            Map<String, Object> ctx = new LinkedHashMap<>();
            ctx.put("minutes", value);
            ctx.put("source", "external");
            ctx.put("task_id", task.getId());
            ctx.put("platform_id", platformId);
            ctx.put("note", note);
            learningEventService.emit(userId, "study.external_import", "study_session",
                    session.getId(), null, ctx);
            boolean done = progressService.completeTaskIfReached(task, user);
            int[] current = progressService.taskProgress(task);
            boolean passed = done
                    || (task.getTargetValue() != null && current[0] >= task.getTargetValue());
            return map(
                    "id", session.getId(),
                    "task_id", task.getId(),
                    "metric", metric,
                    "value", value,
                    "passed", passed,
                    "note", note,
                    "study_date", isoDate(studyDate),
                    "current_value", current[0],
                    "target_value", task.getTargetValue(),
                    "progress_pct", current[1],
                    "task_done", "DONE".equalsIgnoreCase(task.getStatus()));
        }

        if ("score".equals(metric)) {
            value = Math.min(100, value);
        }
        boolean passed = boolOr(body.get("passed"), false)
                || ("score".equals(metric) && task.getTargetValue() != null
                && value >= task.getTargetValue());
        PlanTaskRecord record = new PlanTaskRecord();
        record.setStudentId(userId);
        record.setTaskId(task.getId());
        record.setPlatformId(platformId);
        record.setKind(strOr(task.getKind(), "study"));
        record.setMetric(metric);
        record.setValue(value);
        record.setPassed(passed);
        record.setNote(note);
        record.setStudyDate(studyDate);
        record.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        recordMapper.insert(record);

        boolean quizKind = "quiz".equalsIgnoreCase(task.getKind()) || "game".equalsIgnoreCase(task.getKind());
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("plan_id", task.getPlanId());
        ctx.put("metric", metric);
        ctx.put("value", value);
        ctx.put("passed", passed);
        ctx.put("platform_id", platformId);
        learningEventService.emit(userId, quizKind ? "plan.quiz_attempt" : "plan.task_record",
                "plan_task", task.getId(), null, ctx);
        boolean done = progressService.completeTaskIfReached(task, user);
        int[] current = progressService.taskProgress(task);
        return map(
                "id", record.getId(),
                "task_id", task.getId(),
                "metric", metric,
                "value", value,
                "passed", passed,
                "note", note,
                "study_date", isoDate(studyDate),
                "current_value", current[0],
                "target_value", task.getTargetValue(),
                "progress_pct", current[1],
                "task_done", "DONE".equalsIgnoreCase(task.getStatus()));
    }

    public Map<String, Object> deleteTask(int userId, int taskId) {
        PlanTask task = requireUserTask(userId, taskId);
        checkinMapper.delete(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getTaskId, task.getId()));
        recordMapper.delete(new LambdaQueryWrapper<PlanTaskRecord>()
                .eq(PlanTaskRecord::getTaskId, task.getId()));
        taskMapper.deleteById(task.getId());
        return map("message", "deleted");
    }

    // ==================== 打卡闭环 ====================

    public Map<String, Object> createCheckin(int userId, Map<String, Object> body) {
        int planId = requiredInt(body, "plan_id");
        StudyPlan plan = planMapper.selectOne(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getId, planId).eq(StudyPlan::getStudentId, userId));
        if (plan == null) {
            throw BizException.notFound("计划不存在");
        }
        LocalDate today = streakService.localToday();
        int minutes = Math.max(1, Math.min(intOr(body.get("minutes"), 30), 600));
        Integer taskId = nullableInt(body.get("task_id"));
        String note = str(body.get("note"));
        PlanCheckin cin = null;
        if (taskId != null) {
            cin = checkinMapper.selectOne(new LambdaQueryWrapper<PlanCheckin>()
                    .eq(PlanCheckin::getStudentId, userId)
                    .eq(PlanCheckin::getTaskId, taskId)
                    .eq(PlanCheckin::getCheckDate, today)
                    .last("LIMIT 1"));
        }
        if (cin != null) {
            cin.setMinutes(minutes);
            if (note != null && !note.isEmpty()) {
                cin.setNote(note);
            }
            checkinMapper.updateById(cin);
        } else {
            cin = new PlanCheckin();
            cin.setStudentId(userId);
            cin.setPlanId(planId);
            cin.setTaskId(taskId);
            cin.setCheckDate(today);
            cin.setMinutes(minutes);
            cin.setNote(note);
            cin.setSource("manual");
            cin.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
            checkinMapper.insert(cin);
        }
        if (taskId != null) {
            PlanTask task = taskMapper.selectOne(new LambdaQueryWrapper<PlanTask>()
                    .eq(PlanTask::getId, taskId).eq(PlanTask::getPlanId, planId));
            if (task != null && !"DONE".equalsIgnoreCase(task.getStatus())) {
                task.setStatus("DONE");
                taskMapper.updateById(task);
            }
        }
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("plan_id", planId);
        ctx.put("task_id", taskId);
        ctx.put("minutes", minutes);
        learningEventService.emit(userId, "plan.checkin", "plan_checkin", cin.getId(), null, ctx);
        badgeService.evaluateAndAward(requireUser(userId));
        return map(
                "id", cin.getId(),
                "plan_id", cin.getPlanId(),
                "task_id", cin.getTaskId(),
                "check_date", isoDate(cin.getCheckDate()),
                "minutes", cin.getMinutes(),
                "note", cin.getNote(),
                "plan_title", plan.getTitle());
    }

    public List<Map<String, Object>> listCheckins(int userId) {
        List<PlanCheckin> items = checkinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, userId)
                .orderByDesc(PlanCheckin::getCheckDate)
                .last("LIMIT 90"));
        Map<Integer, String> titles = new HashMap<>();
        for (StudyPlan p : planMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, userId))) {
            titles.put(p.getId(), p.getTitle());
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (PlanCheckin c : items) {
            out.add(map(
                    "id", c.getId(),
                    "plan_id", c.getPlanId(),
                    "task_id", c.getTaskId(),
                    "check_date", isoDate(c.getCheckDate()),
                    "minutes", c.getMinutes(),
                    "note", c.getNote(),
                    "plan_title", titles.getOrDefault(c.getPlanId(), "")));
        }
        return out;
    }

    public Map<String, Object> deleteCheckin(int userId, int checkinId) {
        PlanCheckin cin = checkinMapper.selectOne(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getId, checkinId).eq(PlanCheckin::getStudentId, userId));
        if (cin == null) {
            throw BizException.notFound("打卡记录不存在");
        }
        Integer taskId = cin.getTaskId();
        LocalDate checkDate = cin.getCheckDate();
        checkinMapper.deleteById(checkinId);
        if (taskId != null) {
            Long left = checkinMapper.selectCount(new LambdaQueryWrapper<PlanCheckin>()
                    .eq(PlanCheckin::getTaskId, taskId)
                    .eq(PlanCheckin::getCheckDate, checkDate));
            if (left == null || left == 0) {
                PlanTask task = taskMapper.selectById(taskId);
                if (task != null && "DONE".equalsIgnoreCase(task.getStatus())) {
                    task.setStatus("DOING");
                    taskMapper.updateById(task);
                }
            }
        }
        return map("message", "deleted");
    }

    public Map<String, Object> shareCheckin(int userId, int checkinId, Map<String, Object> body) {
        PlanCheckin cin = checkinMapper.selectOne(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getId, checkinId).eq(PlanCheckin::getStudentId, userId));
        if (cin == null) {
            throw BizException.notFound("打卡记录不存在");
        }
        StudyPlan plan = cin.getPlanId() == null ? null : planMapper.selectById(cin.getPlanId());
        PlanTask task = cin.getTaskId() == null ? null : taskMapper.selectById(cin.getTaskId());
        String title = body.get("title") == null ? "" : String.valueOf(body.get("title")).strip();
        if (title.isEmpty()) {
            title = "学习打卡 · " + (plan == null ? "今日学习" : plan.getTitle());
        }
        String content = body.get("content") == null ? "" : String.valueOf(body.get("content")).strip();
        if (content.isEmpty()) {
            String subject = task != null ? task.getTitle() : (plan == null ? "学习任务" : plan.getTitle());
            content = "今天完成了「" + subject + "」，投入 " + (cin.getMinutes() == null ? 0 : cin.getMinutes()) + " 分钟。";
        }
        CommunityPost post = new CommunityPost();
        post.setStudentId(userId);
        post.setCategory("打卡");
        post.setTitle(trimTo(title, 200));
        post.setContent(trimTo(content, 1000));
        post.setViewCount(0);
        post.setLikeCount(0);
        post.setCommentCount(0);
        post.setFavoriteCount(0);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        post.setCreatedAt(now);
        post.setUpdatedAt(now);
        post.setSharedFromType("checkin");
        post.setSharedFromId(cin.getId());
        communityPostMapper.insert(post);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("from", "checkin");
        result.put("checkin_id", cin.getId());
        learningEventService.emit(userId, "community.share", "community_post", post.getId(), result, null);
        return map("post_id", post.getId(), "title", post.getTitle());
    }

    // ==================== 连击 / 今日视图 ====================

    public Map<String, Object> streak(int userId) {
        Map<String, Object> s = streakService.computeStreak(userId);
        List<String> days = new ArrayList<>();
        Object raw = s.get("days");
        if (raw instanceof Iterable<?> it) {
            for (Object d : it) {
                days.add(d instanceof LocalDate ld ? ld.toString() : String.valueOf(d));
            }
        }
        return map(
                "current", s.get("current"),
                "longest", s.get("longest"),
                "today_checked", s.get("today_checked"),
                "days", days);
    }

    public List<Map<String, Object>> today(int userId) {
        LocalDate today = streakService.localToday();
        Map<Integer, StudyPlan> plans = new HashMap<>();
        for (StudyPlan p : planMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, userId))) {
            plans.put(p.getId(), p);
        }
        Map<Integer, Integer> checkedMap = new HashMap<>();
        for (PlanCheckin c : checkinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, userId).eq(PlanCheckin::getCheckDate, today))) {
            if (c.getTaskId() != null) {
                checkedMap.put(c.getTaskId(), c.getId());
            }
        }
        List<Integer> planIds = new ArrayList<>(plans.keySet());
        if (planIds.isEmpty()) {
            return new ArrayList<>();
        }
        List<PlanTask> openTasks = taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                .in(PlanTask::getPlanId, planIds)
                .ne(PlanTask::getStatus, "DONE")
                .orderByAsc(PlanTask::getId));

        Set<Integer> activeStageIds = new HashSet<>();
        for (PlanStage s : stageMapper.selectList(new LambdaQueryWrapper<PlanStage>()
                .in(PlanStage::getPlanId, planIds)
                .eq(PlanStage::getStatus, "ACTIVE"))) {
            activeStageIds.add(s.getId());
        }
        Map<Integer, PlanTask> merged = new LinkedHashMap<>();
        for (PlanTask t : openTasks) {
            if (t.getDueDate() != null && !t.getDueDate().isAfter(today)) {
                merged.put(t.getId(), t);
            }
        }
        for (PlanTask t : openTasks) {
            if (t.getDueDate() == null && "HIGH".equalsIgnoreCase(t.getPriority())) {
                merged.put(t.getId(), t);
            }
        }
        for (PlanTask t : openTasks) {
            if (t.getStageId() != null && activeStageIds.contains(t.getStageId())) {
                merged.put(t.getId(), t);
            }
        }
        if (!checkedMap.isEmpty()) {
            for (PlanTask t : taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                    .in(PlanTask::getPlanId, planIds)
                    .in(PlanTask::getId, new ArrayList<>(checkedMap.keySet())))) {
                merged.put(t.getId(), t);
            }
        }
        List<Integer> ids = new ArrayList<>(merged.keySet());
        Map<Integer, Map<String, Integer>> focusMap = focusToday(userId, today, ids);
        List<PlanTask> ordered = new ArrayList<>(merged.values());
        ordered.sort(Comparator.comparing((PlanTask t) -> t.getDueDate() == null)
                .thenComparing(PlanTask::getDueDate, Comparator.nullsLast(Comparator.naturalOrder())));
        Map<Integer, Map<String, Object>> progress = progressService.attachProgress(ordered);

        List<Map<String, Object>> out = new ArrayList<>();
        for (PlanTask t : ordered) {
            StudyPlan p = plans.get(t.getPlanId());
            Map<String, Integer> focus = focusMap.getOrDefault(t.getId(), Map.of());
            Map<String, Object> prog = progress.getOrDefault(t.getId(), Map.of());
            out.add(map(
                    "task_id", t.getId(),
                    "title", t.getTitle(),
                    "due_date", isoDate(t.getDueDate()),
                    "priority", strOr(lc(t.getPriority()), "medium"),
                    "status", strOr(lc(t.getStatus()), "todo"),
                    "plan_id", t.getPlanId(),
                    "plan_title", p == null ? "" : p.getTitle(),
                    "checked_today", checkedMap.containsKey(t.getId()),
                    "checkin_id", checkedMap.get(t.getId()),
                    "estimated_minutes", t.getEstimatedMinutes() == null ? 0 : t.getEstimatedMinutes(),
                    "estimated_pomodoros", t.getEstimatedPomodoros() == null ? 0 : t.getEstimatedPomodoros(),
                    "tags", t.getTags(),
                    "focus_minutes_today", focus.getOrDefault("minutes", 0),
                    "focus_sessions_today", focus.getOrDefault("sessions", 0),
                    "kind", strOr(t.getKind(), "study"),
                    "platform_id", t.getPlatformId(),
                    "platform_name", prog.get("platform_name"),
                    "metric", strOr(t.getMetric(), "minutes"),
                    "target_value", t.getTargetValue(),
                    "current_value", prog.get("current_value") == null ? 0 : prog.get("current_value"),
                    "progress_pct", prog.get("progress_pct") == null ? 0 : prog.get("progress_pct"),
                    "record_count", prog.get("record_count") == null ? 0 : prog.get("record_count")));
        }
        return out;
    }

    // ==================== 阶段闯关 ====================

    private Map<String, Object> serializeStage(PlanStage s) {
        List<PlanTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                .eq(PlanTask::getStageId, s.getId()));
        int total = tasks.size();
        int done = 0;
        for (PlanTask t : tasks) {
            if ("DONE".equalsIgnoreCase(t.getStatus())) {
                done++;
            }
        }
        int rate = total > 0 ? (int) Math.rint(done * 100.0 / total) : 0;
        return map(
                "id", s.getId(),
                "plan_id", s.getPlanId(),
                "title", s.getTitle(),
                "goal", s.getGoal(),
                "order_index", s.getOrderIndex() == null ? 0 : s.getOrderIndex(),
                "status", lc(s.getStatus()),
                "ai_generated", Boolean.TRUE.equals(s.getAiGenerated()),
                "score", s.getScore(),
                "evaluation", s.getEvaluation(),
                "weaknesses", s.getWeaknesses(),
                "suggestions", s.getSuggestions(),
                "submitted_result", s.getSubmittedResult(),
                "submitted_at", iso(s.getSubmittedAt()),
                "created_at", iso(s.getCreatedAt()),
                "task_total", total,
                "task_done", done,
                "done_rate", rate);
    }

    private StudyPlan requirePlan(int userId, int planId) {
        StudyPlan plan = planMapper.selectOne(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getId, planId).eq(StudyPlan::getStudentId, userId));
        if (plan == null) {
            throw BizException.notFound("计划不存在");
        }
        return plan;
    }

    public List<Map<String, Object>> listStages(int userId, int planId) {
        requirePlan(userId, planId);
        List<PlanStage> stages = stageMapper.selectList(new LambdaQueryWrapper<PlanStage>()
                .eq(PlanStage::getPlanId, planId)
                .orderByAsc(PlanStage::getOrderIndex));
        List<Map<String, Object>> out = new ArrayList<>();
        for (PlanStage s : stages) {
            out.add(serializeStage(s));
        }
        return out;
    }

    public Map<String, Object> aiGenerateStages(int userId, int planId, boolean force) {
        StudyPlan plan = requirePlan(userId, planId);
        List<PlanStage> existing = stageMapper.selectList(new LambdaQueryWrapper<PlanStage>()
                .eq(PlanStage::getPlanId, planId));
        if (!existing.isEmpty()) {
            if (!force) {
                throw BizException.conflict("该计划已有阶段，可继续手动添加或直接闯关");
            }
            for (PlanStage s : existing) {
                if (!Boolean.TRUE.equals(s.getAiGenerated())) {
                    throw BizException.conflict("计划里有手动添加的关卡，不能自动重拆");
                }
            }
            List<Integer> stageIds = new ArrayList<>();
            for (PlanStage s : existing) {
                stageIds.add(s.getId());
            }
            List<PlanTask> stageTasks = taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                    .in(PlanTask::getStageId, stageIds));
            List<Integer> taskIds = new ArrayList<>();
            for (PlanTask t : stageTasks) {
                taskIds.add(t.getId());
            }
            if (!taskIds.isEmpty()) {
                checkinMapper.update(null, new LambdaUpdateWrapper<PlanCheckin>()
                        .in(PlanCheckin::getTaskId, taskIds)
                        .set(PlanCheckin::getTaskId, null));
                recordMapper.delete(new LambdaQueryWrapper<PlanTaskRecord>()
                        .in(PlanTaskRecord::getTaskId, taskIds));
            }
            taskMapper.delete(new LambdaQueryWrapper<PlanTask>()
                    .in(PlanTask::getStageId, stageIds));
            stageMapper.delete(new LambdaQueryWrapper<PlanStage>()
                    .in(PlanStage::getId, stageIds));
        }
        PlanStageAiService.StagePlan stagePlan = stageAiService.aiGenerateStages(plan);
        List<PlanStage> created = stageAiService.persistGeneratedStages(plan, stagePlan.stages());
        List<Map<String, Object>> stages = new ArrayList<>();
        for (PlanStage s : created) {
            stages.add(serializeStage(s));
        }
        return map("summary", stagePlan.summary(), "stages", stages);
    }

    public Map<String, Object> createStage(int userId, Map<String, Object> body) {
        int planId = requiredInt(body, "plan_id");
        String title = requiredString(body, "title");
        StudyPlan plan = requirePlan(userId, planId);
        PlanStage maxOrder = stageMapper.selectOne(new LambdaQueryWrapper<PlanStage>()
                .eq(PlanStage::getPlanId, plan.getId())
                .orderByDesc(PlanStage::getOrderIndex)
                .last("LIMIT 1"));
        int order = maxOrder == null || maxOrder.getOrderIndex() == null ? 0 : maxOrder.getOrderIndex() + 1;
        Long hasProgress = stageMapper.selectCount(new LambdaQueryWrapper<PlanStage>()
                .eq(PlanStage::getPlanId, plan.getId())
                .in(PlanStage::getStatus, List.of("ACTIVE", "SUBMITTED", "DONE")));
        PlanStage st = new PlanStage();
        st.setPlanId(plan.getId());
        st.setTitle(title.strip());
        st.setGoal(str(body.get("goal")));
        st.setOrderIndex(order);
        st.setStatus(hasProgress != null && hasProgress > 0 ? "LOCKED" : "ACTIVE");
        st.setAiGenerated(false);
        st.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        stageMapper.insert(st);
        return serializeStage(st);
    }

    public Map<String, Object> updateStage(int userId, int stageId, Map<String, Object> body) {
        PlanStage stage = requireUserStage(userId, stageId);
        String oldStatus = stage.getStatus();
        if (body.containsKey("title") && body.get("title") != null) {
            stage.setTitle(String.valueOf(body.get("title")));
        }
        if (body.containsKey("goal") && body.get("goal") != null) {
            stage.setGoal(String.valueOf(body.get("goal")));
        }
        if (body.containsKey("order_index") && body.get("order_index") != null) {
            stage.setOrderIndex(intOr(body.get("order_index"), 0));
        }
        if (body.containsKey("status") && body.get("status") != null) {
            stage.setStatus(String.valueOf(body.get("status")).toUpperCase(Locale.ROOT));
        }
        if ("DONE".equalsIgnoreCase(stage.getStatus()) && !"DONE".equalsIgnoreCase(oldStatus)) {
            unlockNextStage(stage.getPlanId(), stage.getOrderIndex());
            StudyPlan plan = planMapper.selectById(stage.getPlanId());
            if (plan != null) {
                autoCompletePlan(plan);
            }
        }
        stageMapper.updateById(stage);
        return serializeStage(stage);
    }

    private PlanStage requireUserStage(int userId, int stageId) {
        PlanStage stage = stageMapper.selectById(stageId);
        if (stage == null) {
            throw BizException.notFound("阶段不存在");
        }
        StudyPlan plan = planMapper.selectById(stage.getPlanId());
        if (plan == null || plan.getStudentId() == null || plan.getStudentId() != userId) {
            throw BizException.notFound("阶段不存在");
        }
        return stage;
    }

    private void unlockNextStage(int planId, int currentOrder) {
        PlanStage nxt = stageMapper.selectOne(new LambdaQueryWrapper<PlanStage>()
                .eq(PlanStage::getPlanId, planId)
                .gt(PlanStage::getOrderIndex, currentOrder)
                .in(PlanStage::getStatus, List.of("LOCKED", "ACTIVE"))
                .orderByAsc(PlanStage::getOrderIndex)
                .last("LIMIT 1"));
        if (nxt != null && "LOCKED".equalsIgnoreCase(nxt.getStatus())) {
            nxt.setStatus("ACTIVE");
            stageMapper.updateById(nxt);
        }
    }

    private void autoCompletePlan(StudyPlan plan) {
        List<PlanStage> stages = stageMapper.selectList(new LambdaQueryWrapper<PlanStage>()
                .eq(PlanStage::getPlanId, plan.getId()));
        if (!stages.isEmpty() && stages.stream().allMatch(s -> "DONE".equalsIgnoreCase(s.getStatus()))) {
            plan.setStatus("COMPLETED");
            planMapper.updateById(plan);
        }
    }

    public Map<String, Object> deleteStage(int userId, int stageId) {
        PlanStage stage = requireUserStage(userId, stageId);
        List<PlanTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                .eq(PlanTask::getStageId, stage.getId()));
        List<Integer> taskIds = new ArrayList<>();
        for (PlanTask t : tasks) {
            taskIds.add(t.getId());
        }
        if (!taskIds.isEmpty()) {
            checkinMapper.update(null, new LambdaUpdateWrapper<PlanCheckin>()
                    .in(PlanCheckin::getTaskId, taskIds)
                    .set(PlanCheckin::getTaskId, null));
            recordMapper.delete(new LambdaQueryWrapper<PlanTaskRecord>()
                    .in(PlanTaskRecord::getTaskId, taskIds));
        }
        taskMapper.delete(new LambdaQueryWrapper<PlanTask>().eq(PlanTask::getStageId, stage.getId()));
        stageMapper.deleteById(stage.getId());
        return map("message", "deleted");
    }

    public Map<String, Object> submitStage(int userId, int stageId, Map<String, Object> body) {
        String result = requiredString(body, "result");
        if (result.strip().isEmpty()) {
            throw BizException.badRequest("请填写阶段成果说明");
        }
        PlanStage stage = requireUserStage(userId, stageId);
        if ("DONE".equalsIgnoreCase(stage.getStatus())) {
            throw BizException.badRequest("该阶段已完成，无需重复提交");
        }
        stage.setSubmittedResult(trimTo(result.strip(), 3000));
        stage.setSubmittedAt(LocalDateTime.now(ZoneOffset.UTC));
        if ("LOCKED".equalsIgnoreCase(stage.getStatus())) {
            stage.setStatus("ACTIVE");
        }
        PlanStageAiService.StageEvaluation ev = stageAiService.aiEvaluateStage(stage);
        stage.setScore(ev.score());
        stage.setEvaluation(ev.evaluation());
        stage.setWeaknesses(ev.weaknesses());
        stage.setSuggestions(ev.suggestions());
        stage.setStatus("SUBMITTED");
        stageMapper.updateById(stage);
        learningEventService.emit(userId, "plan.stage_submitted", "plan_stage", stage.getId(),
                map("score", stage.getScore()), map("plan_id", stage.getPlanId()));
        badgeService.evaluateAndAward(requireUser(userId));
        return map(
                "id", stage.getId(),
                "status", lc(stage.getStatus()),
                "score", stage.getScore(),
                "evaluation", stage.getEvaluation(),
                "weaknesses", stage.getWeaknesses(),
                "suggestions", stage.getSuggestions());
    }

    // ==================== AI 顺延/重排建议 ====================

    public Map<String, Object> aiSuggest(int userId, Integer planId) {
        LambdaQueryWrapper<StudyPlan> pq = new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, userId);
        if (planId != null && planId > 0) {
            pq.eq(StudyPlan::getId, planId);
        }
        List<StudyPlan> plans = planMapper.selectList(pq.orderByAsc(StudyPlan::getId));
        List<Integer> planIds = new ArrayList<>();
        for (StudyPlan p : plans) {
            planIds.add(p.getId());
        }
        List<PlanTask> tasks = planIds.isEmpty() ? new ArrayList<>()
                : taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                .in(PlanTask::getPlanId, planIds)
                .orderByAsc(PlanTask::getId));
        if (tasks.isEmpty()) {
            return map("summary", "当前没有待处理任务，先去创建学习计划吧", "items", new ArrayList<>());
        }
        LocalDate today = streakService.localToday();
        try {
            StringBuilder planLines = new StringBuilder();
            for (StudyPlan p : plans) {
                if (planLines.length() > 0) {
                    planLines.append("\n");
                }
                String remain = p.getEndDate() == null ? "—"
                        : String.valueOf(Math.max(0, java.time.temporal.ChronoUnit.DAYS.between(today, p.getEndDate())));
                planLines.append("- 计划[").append(p.getId()).append("] ").append(p.getTitle())
                        .append("（").append(p.getStartDate()).append(" ~ ")
                        .append(p.getEndDate() == null ? "至今" : p.getEndDate())
                        .append("，预算剩余 ").append(remain).append(" 天）");
            }
            StringBuilder taskLines = new StringBuilder();
            for (PlanTask t : tasks) {
                if (taskLines.length() > 0) {
                    taskLines.append("\n");
                }
                taskLines.append("- 任务[").append(t.getId()).append("] 「").append(t.getTitle())
                        .append("」截止 ").append(t.getDueDate() == null ? "未定" : t.getDueDate())
                        .append(" 状态=").append(lc(t.getStatus()))
                        .append(" 优先级=").append(lc(t.getPriority()));
            }
            String prompt = PlanStageAiService.buildPlanReschedulePrompt(
                    today.toString(), planLines.toString(), taskLines.toString());
            JsonNode data = stageAiService.llmJson(prompt, 0.5, 1000);
            if (data == null || !data.path("items").isArray()) {
                throw new IllegalStateException("no json");
            }
            Map<Integer, PlanTask> byId = new HashMap<>();
            for (PlanTask t : tasks) {
                byId.put(t.getId(), t);
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (JsonNode it : data.path("items")) {
                Integer tid = it.path("task_id").isNumber() ? it.path("task_id").asInt() : nullableInt(it.path("task_id").asText(null));
                if (tid == null) {
                    throw new IllegalStateException("no task id");
                }
                PlanTask t = byId.get(tid);
                if (t == null) {
                    throw new IllegalStateException("unknown task id");
                }
                items.add(map(
                        "task_id", t.getId(),
                        "title", t.getTitle(),
                        "due_date", isoDate(t.getDueDate()),
                        "status", lc(t.getStatus()),
                        "suggest", it.path("suggest").asText("")));
            }
            return map("summary", data.path("summary").asText(""), "items", items);
        } catch (Exception ex) {
            log.warn("AI 顺延建议回退规则版: {}", ex.toString());
            return ruleSuggest(tasks, today);
        }
    }

    private Map<String, Object> ruleSuggest(List<PlanTask> tasks, LocalDate today) {
        String summary = "根据当前进度，建议优先处理临近截止的高优先级任务；逾期任务顺延至最近空闲日，避免堆积。";
        List<PlanTask> sorted = new ArrayList<>(tasks);
        sorted.sort(Comparator.comparing(PlanTask::getDueDate, Comparator.nullsLast(Comparator.naturalOrder())));
        List<Map<String, Object>> items = new ArrayList<>();
        for (PlanTask t : sorted) {
            if ("DONE".equalsIgnoreCase(t.getStatus())) {
                continue;
            }
            String suggest = null;
            if (t.getDueDate() != null && t.getDueDate().isBefore(today)) {
                long days = java.time.temporal.ChronoUnit.DAYS.between(t.getDueDate(), today);
                suggest = "已逾期 " + Math.abs(days) + " 天，建议顺延至 " + today.plusDays(2) + " 并拆分小步完成";
            } else if (t.getDueDate() != null && !t.getDueDate().isAfter(today.plusDays(3))) {
                suggest = "3 天内到期，建议今天起每天推进 25 分钟，按番茄钟拆解";
            } else if ("HIGH".equalsIgnoreCase(t.getPriority())) {
                suggest = "高优先级任务，建议排在每日清单首位，先完成再处理其他";
            }
            if (suggest != null) {
                items.add(map(
                        "task_id", t.getId(),
                        "title", t.getTitle(),
                        "due_date", isoDate(t.getDueDate()),
                        "status", lc(t.getStatus()),
                        "suggest", suggest));
            }
        }
        return map("summary", summary, "items", items);
    }

    // ==================== 提醒 / 洞察 / 周报 ====================

    public Map<String, Object> reminders(int userId) {
        List<String> triggered = reminderService.runForStudent(userId);
        return map("triggered", triggered, "count", triggered.size());
    }

    public Map<String, Object> insights(int userId) {
        List<StudyPlan> plans = planMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, userId));
        LocalDate today = streakService.localToday();
        int totalPlans = plans.size();
        int completedPlans = 0;
        int activePlans = 0;
        int expiredPlans = 0;
        int taskTotal = 0;
        int taskDone = 0;
        for (StudyPlan p : plans) {
            String st = lc(p.getStatus());
            if ("completed".equals(st)) {
                completedPlans++;
            }
            if ("active".equals(st)) {
                activePlans++;
                if (p.getEndDate() != null && p.getEndDate().isBefore(today)) {
                    expiredPlans++;
                }
            }
            List<PlanTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                    .eq(PlanTask::getPlanId, p.getId()));
            taskTotal += tasks.size();
            for (PlanTask t : tasks) {
                if ("DONE".equalsIgnoreCase(t.getStatus())) {
                    taskDone++;
                }
            }
        }
        Long checkinTotal = checkinMapper.selectCount(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, userId));
        int checkinMinutesTotal = scalarInt(checkinMapper.selectMaps(new QueryWrapper<PlanCheckin>()
                .select("COALESCE(SUM(minutes),0) AS v")
                .eq("student_id", userId)));
        int focusMinutesTotal = scalarInt(sessionMapper.selectMaps(new QueryWrapper<StudySession>()
                .select("COALESCE(SUM(actual_minutes),0) AS v")
                .eq("student_id", userId).eq("mode", "focus")));
        Long focusSessionsTotal = sessionMapper.selectCount(new LambdaQueryWrapper<StudySession>()
                .eq(StudySession::getStudentId, userId).eq(StudySession::getMode, "focus"));
        int focusDays = scalarInt(sessionMapper.selectMaps(new QueryWrapper<StudySession>()
                .select("COUNT(DISTINCT study_date) AS v")
                .eq("student_id", userId).eq("mode", "focus")
                .ge("actual_minutes", StudyStatsService.FOCUS_MIN_MINUTES)));
        QueryWrapper<StudySession> lq = new QueryWrapper<>();
        lq.select("MAX(created_at) AS v").eq("student_id", userId).eq("mode", "focus");
        List<Map<String, Object>> lRows = sessionMapper.selectMaps(lq);
        Object lastRaw = lRows.isEmpty() || lRows.get(0) == null ? null : lRows.get(0).get("v");
        String lastFocusAt = iso(toLocalDateTime(lastRaw));

        List<String> risk = new ArrayList<>();
        if (expiredPlans > 0) {
            risk.add("有 " + expiredPlans + " 个计划已逾期，建议尽快收尾或调用 AI 顺延");
        }
        if (activePlans > 0 && taskTotal > 0 && taskDone * 1.0 / taskTotal < 0.3) {
            risk.add("整体任务完成率低于 30%，注意节奏，避免计划堆积");
        }
        if (activePlans == 0 && completedPlans == 0) {
            risk.add("还没有进行中的学习计划，建议从一个小目标开始");
        }
        int doneRate = taskTotal > 0 ? (int) Math.rint(taskDone * 100.0 / taskTotal) : 0;
        return map(
                "total_plans", totalPlans,
                "completed_plans", completedPlans,
                "active_plans", activePlans,
                "expired_plans", expiredPlans,
                "task_total", taskTotal,
                "task_done", taskDone,
                "done_rate", doneRate,
                "checkin_total", checkinTotal == null ? 0 : checkinTotal.intValue(),
                "minutes_total", checkinMinutesTotal,
                "focus_minutes_total", focusMinutesTotal,
                "focus_sessions_total", focusSessionsTotal == null ? 0 : focusSessionsTotal.intValue(),
                "focus_days", focusDays,
                "last_focus_at", lastFocusAt,
                "risk", risk);
    }

    private static int scalarInt(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty() || rows.get(0) == null) {
            return 0;
        }
        Object v = rows.get(0).get("v");
        return v instanceof Number n ? n.intValue() : 0;
    }

    public Map<String, Object> weeklyReport(int userId) {
        LocalDate today = streakService.localToday();
        LocalDate start = today.minusDays(6);
        Map<String, Object> data = studyStatsService.summarizeWeek(userId, start, today);
        data.put("streak", streakService.computeStreak(userId));
        List<Map<String, Object>> events = learningEventService.query(userId, null, null, 7, 200, 0);
        List<Map<String, Object>> planEvents = new ArrayList<>();
        for (Map<String, Object> e : events) {
            Object verb = e.get("verb");
            if (verb != null && String.valueOf(verb).startsWith("plan.")) {
                planEvents.add(e);
            }
        }
        data.put("plan_events", planEvents);
        return data;
    }

    // ==================== 动态调整 ====================

    public Map<String, Object> rebalance(int userId, int planId, Map<String, Object> body) {
        StudyPlan plan = requirePlan(userId, planId);
        boolean apply = boolOr(body.get("apply"), false);
        LocalDate today = streakService.localToday();
        QueryWrapper<PlanTask> qw = new QueryWrapper<>();
        qw.eq("plan_id", plan.getId()).orderByAsc("due_date").orderByAsc("id");
        List<PlanTask> tasks = taskMapper.selectList(qw);
        List<Map<String, Object>> changes = new ArrayList<>();
        int idx = 0;
        for (PlanTask t : tasks) {
            if ("DONE".equalsIgnoreCase(t.getStatus())) {
                continue;
            }
            if (t.getDueDate() != null && !t.getDueDate().isBefore(today)) {
                continue;
            }
            LocalDate newDue = today.plusDays(Math.min(idx + 1, 7));
            idx++;
            LocalDate oldDue = t.getDueDate();
            String reason = oldDue == null ? "补充截止日期" : "逾期任务顺延";
            changes.add(map(
                    "task_id", t.getId(),
                    "title", t.getTitle(),
                    "old_due", isoDate(oldDue),
                    "new_due", isoDate(newDue),
                    "old_priority", lc(t.getPriority()),
                    "new_priority", "high",
                    "reason", reason));
            if (apply) {
                t.setDueDate(newDue);
                t.setPriority("HIGH");
                taskMapper.updateById(t);
            }
        }
        if (apply && !changes.isEmpty()) {
            learningEventService.emit(userId, "plan.rebalanced", "plan", plan.getId(),
                    map("changed", changes.size()), null);
        }
        String summary;
        if (changes.isEmpty()) {
            summary = "当前计划节奏正常，没有需要顺延的逾期任务。";
        } else if (apply) {
            summary = "已调整 " + changes.size() + " 个任务：逾期任务顺延到未来 7 天内，并提升为高优先级。";
        } else {
            summary = "建议调整 " + changes.size() + " 个任务，确认后才会写入计划。";
        }
        return map(
                "plan_id", plan.getId(),
                "applied", apply,
                "summary", summary,
                "changes", changes);
    }
}
