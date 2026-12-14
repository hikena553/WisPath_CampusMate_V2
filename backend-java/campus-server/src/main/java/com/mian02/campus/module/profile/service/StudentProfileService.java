package com.mian02.campus.module.profile.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.academic.mapper.GradeMapper;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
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
import com.mian02.campus.module.resource.entity.ResourceView;
import com.mian02.campus.module.resource.mapper.ResourceViewMapper;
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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * 学生画像引擎（复刻 Python app/services/student_profile_engine.py 的规则部分）：
 * - 五维评分（学业/心理风险/参与度/成长/综合风险）
 * - 行为特征（请假频率、危机趋势、成绩轨迹、参与度、未活跃天数、计划完成率等）
 * - 每日快照幂等建立（同一天已有则复用）
 * 说明：AI 洞察文案（LLM）在 P2 AI 模块接入后补齐；当前按规则生成洞察，保证画像可读。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StudentProfileService {

    private final UserMapper userMapper;
    private final StudentProfileSnapshotMapper snapshotMapper;
    private final GrowthRecordMapper growthRecordMapper;
    private final GradeMapper gradeMapper;
    private final AIDialogSummaryMapper crisisMapper;
    private final LeaveRequestMapper leaveRequestMapper;
    private final ConversationMapper conversationMapper;
    private final StudyPlanMapper studyPlanMapper;
    private final PlanTaskMapper planTaskMapper;
    private final PlanCheckinMapper planCheckinMapper;
    private final ResourceViewMapper resourceViewMapper;
    private final ScoringService scoringService;
    private final ObjectMapper objectMapper;

    private static final Map<String, Integer> RISK_VALUES = Map.of(
            "normal", 0, "mild", 25, "moderate", 60, "severe", 90);

    public StudentProfileSnapshot getLatestProfile(int studentId) {
        return snapshotMapper.selectOne(new LambdaQueryWrapper<StudentProfileSnapshot>()
                .eq(StudentProfileSnapshot::getStudentId, studentId)
                .orderByDesc(StudentProfileSnapshot::getSnapshotDate)
                .last("LIMIT 1"));
    }

    /** 画像数据归属校验：管理员可查全部；学生仅本人；其他角色仅名下学生（对应 Python _assert_student_visible） */
    public void assertStudentVisible(long currentUserId, String currentRole, int studentId) {
        if ("admin".equalsIgnoreCase(currentRole)) {
            return;
        }
        if ("student".equalsIgnoreCase(currentRole)) {
            if (currentUserId != studentId) {
                throw com.mian02.campus.common.exception.BizException.forbidden("无权查看");
            }
            return;
        }
        Long count = userMapper.selectCount(new LambdaQueryWrapper<User>()
                .eq(User::getId, studentId)
                .eq(User::getTutorId, (int) currentUserId));
        if (count == null || count == 0) {
            throw com.mian02.campus.common.exception.BizException.forbidden("无权查看该学生画像");
        }
    }

    public List<StudentProfileSnapshot> getProfileHistory(int studentId, int limit) {
        return snapshotMapper.selectList(new LambdaQueryWrapper<StudentProfileSnapshot>()
                .eq(StudentProfileSnapshot::getStudentId, studentId)
                .orderByDesc(StudentProfileSnapshot::getSnapshotDate)
                .last("LIMIT " + Math.max(1, limit)));
    }

    /** 同步建立/刷新当天画像（同一天存在则直接复用） */
    public StudentProfileSnapshot ensureInitialProfile(int studentId) {
        User user = userMapper.selectById(studentId);
        if (user == null) {
            return null;
        }
        LocalDate today = LocalDate.now();
        StudentProfileSnapshot existing = snapshotMapper.selectOne(new LambdaQueryWrapper<StudentProfileSnapshot>()
                .eq(StudentProfileSnapshot::getStudentId, studentId)
                .eq(StudentProfileSnapshot::getSnapshotDate, today)
                .orderByDesc(StudentProfileSnapshot::getId)
                .last("LIMIT 1"));
        if (existing != null) {
            return existing;
        }
        Map<String, Object> scores = computeDimensionScores(studentId, user);
        Map<String, Object> patterns = detectBehavioralPatterns(studentId);

        List<String> insights = new ArrayList<>();
        double overallRisk = ((Number) scores.get("overall_risk")).doubleValue();
        if (overallRisk >= 60) {
            insights.add("当前综合风险偏高，建议优先关注心理状态与学业压力。");
        } else if (overallRisk >= 30) {
            insights.add("存在一定风险信号，建议保持规律作息并主动记录学习进展。");
        }
        if (((Number) patterns.get("inactive_days")).intValue() >= 14) {
            insights.add("最近两周活跃度偏低，可以从一个小目标开始恢复学习节奏。");
        }
        if ("high".equals(patterns.get("leave_frequency"))) {
            insights.add("近 90 天请假较频繁，建议与管理员沟通是否存在持续性困难。");
        }
        if (insights.isEmpty()) {
            insights.add("画像已建立，后续会随学习计划、打卡与资源使用持续更新。");
        }

        StudentProfileSnapshot snapshot = new StudentProfileSnapshot();
        snapshot.setStudentId(studentId);
        snapshot.setSnapshotDate(today);
        snapshot.setAcademicScore(((Number) scores.get("academic")).floatValue());
        snapshot.setPsychologicalRisk(((Number) scores.get("psychological_risk")).floatValue());
        snapshot.setEngagementScore(((Number) scores.get("engagement")).floatValue());
        snapshot.setGrowthScore(((Number) scores.get("growth")).floatValue());
        snapshot.setOverallRisk(((Number) scores.get("overall_risk")).floatValue());
        snapshot.setBehavioralPatterns(toJson(patterns));
        snapshot.setKeyInsights(toJson(insights));
        snapshot.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        snapshotMapper.insert(snapshot);
        return snapshot;
    }

    /** 强制刷新单个学生当天快照（覆盖更新） */
    public StudentProfileSnapshot refreshSingleProfile(int studentId) {
        User user = userMapper.selectById(studentId);
        if (user == null) {
            return null;
        }
        Map<String, Object> scores = computeDimensionScores(studentId, user);
        Map<String, Object> patterns = detectBehavioralPatterns(studentId);
        LocalDate today = LocalDate.now();
        StudentProfileSnapshot snapshot = snapshotMapper.selectOne(new LambdaQueryWrapper<StudentProfileSnapshot>()
                .eq(StudentProfileSnapshot::getStudentId, studentId)
                .eq(StudentProfileSnapshot::getSnapshotDate, today)
                .orderByDesc(StudentProfileSnapshot::getId)
                .last("LIMIT 1"));
        boolean isNew = snapshot == null;
        if (isNew) {
            snapshot = new StudentProfileSnapshot();
            snapshot.setStudentId(studentId);
            snapshot.setSnapshotDate(today);
            snapshot.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        }
        snapshot.setAcademicScore(((Number) scores.get("academic")).floatValue());
        snapshot.setPsychologicalRisk(((Number) scores.get("psychological_risk")).floatValue());
        snapshot.setEngagementScore(((Number) scores.get("engagement")).floatValue());
        snapshot.setGrowthScore(((Number) scores.get("growth")).floatValue());
        snapshot.setOverallRisk(((Number) scores.get("overall_risk")).floatValue());
        snapshot.setBehavioralPatterns(toJson(patterns));
        snapshot.setKeyInsights(toJson(ruleInsights(scores, patterns)));
        if (isNew) {
            snapshotMapper.insert(snapshot);
        } else {
            snapshotMapper.updateById(snapshot);
        }
        return snapshot;
    }

    private List<String> ruleInsights(Map<String, Object> scores, Map<String, Object> patterns) {
        List<String> insights = new ArrayList<>();
        double overallRisk = ((Number) scores.get("overall_risk")).doubleValue();
        if (overallRisk >= 60) {
            insights.add("当前综合风险偏高，建议优先关注心理状态与学业压力。");
        } else if (overallRisk >= 30) {
            insights.add("存在一定风险信号，建议保持规律作息并主动记录学习进展。");
        }
        if (((Number) patterns.get("inactive_days")).intValue() >= 14) {
            insights.add("最近两周活跃度偏低，可以从一个小目标开始恢复学习节奏。");
        }
        return insights;
    }

    public void refreshAllProfilesAsync() {
        CompletableFuture.runAsync(() -> {
            try {
                List<User> students = userMapper.selectList(
                        new LambdaQueryWrapper<User>().eq(User::getRole, "STUDENT"));
                for (User s : students) {
                    try {
                        refreshSingleProfile(s.getId());
                    } catch (Exception e) {
                        log.warn("刷新学生画像失败 student_id={}: {}", s.getId(), e.getMessage());
                    }
                }
                log.info("学生画像批量刷新完成，共 {} 人", students.size());
            } catch (Exception e) {
                log.error("学生画像批量刷新异常", e);
            }
        });
    }

    // ==================== 行为特征 ====================

    public Map<String, Object> detectBehavioralPatterns(int studentId) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDate today = LocalDate.now();

        Long leaveCount = leaveRequestMapper.selectCount(new LambdaQueryWrapper<LeaveRequest>()
                .eq(LeaveRequest::getStudentId, studentId)
                .ge(LeaveRequest::getCreatedAt, now.minusDays(90)));
        long leaveN = leaveCount == null ? 0 : leaveCount;
        String leaveFrequency = leaveN >= 5 ? "high" : (leaveN >= 2 ? "medium" : "low");

        List<AIDialogSummary> crises = crisisMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getStudentId, studentId)
                .orderByDesc(AIDialogSummary::getCreatedAt).last("LIMIT 5"));
        String crisisTrend = "stable";
        if (crises.size() >= 2) {
            Map<String, Integer> risk = Map.of("normal", 0, "mild", 1, "moderate", 2, "severe", 3);
            List<Integer> levels = new ArrayList<>();
            for (int i = 0; i < Math.min(3, crises.size()); i++) {
                levels.add(risk.getOrDefault(ScoringService.lower(crises.get(i).getLevel()), 0));
            }
            List<Integer> sortedDesc = new ArrayList<>(levels);
            sortedDesc.sort((a, b) -> b - a);
            List<Integer> sortedAsc = new ArrayList<>(levels);
            sortedAsc.sort(Integer::compareTo);
            if (levels.equals(sortedDesc) && !levels.equals(sortedAsc)) {
                crisisTrend = "worsening";
            } else if (levels.equals(sortedAsc) && !levels.equals(sortedDesc)) {
                crisisTrend = "improving";
            }
        }

        List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>().eq(Grade::getStudentId, studentId));
        Map<String, List<Float>> semesters = new HashMap<>();
        for (Grade g : grades) {
            if (g.getSemester() != null && g.getGpa() != null) {
                semesters.computeIfAbsent(g.getSemester(), k -> new ArrayList<>()).add(g.getGpa());
            }
        }
        List<String> semKeys = new ArrayList<>(semesters.keySet());
        semKeys.sort(String::compareTo);
        String gradeTrajectory = "stable";
        if (semKeys.size() >= 2) {
            double lastAvg = semesters.get(semKeys.get(semKeys.size() - 1)).stream().mapToDouble(Float::doubleValue).average().orElse(0);
            double prevAvg = semesters.get(semKeys.get(semKeys.size() - 2)).stream().mapToDouble(Float::doubleValue).average().orElse(0);
            double diff = lastAvg - prevAvg;
            gradeTrajectory = diff < -0.2 ? "declining" : (diff > 0.2 ? "improving" : "stable");
        }

        Long convs90 = conversationMapper.selectCount(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getUserId, studentId)
                .ge(Conversation::getCreatedAt, now.minusDays(90)));
        long convN = convs90 == null ? 0 : convs90;
        String engagementLevel = convN > 20 ? "high" : (convN > 5 ? "medium" : "low");

        Conversation lastConv = conversationMapper.selectOne(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getUserId, studentId)
                .orderByDesc(Conversation::getUpdatedAt).last("LIMIT 1"));
        int inactiveDays = 999;
        if (lastConv != null && lastConv.getUpdatedAt() != null) {
            inactiveDays = (int) Math.max(0, java.time.Duration.between(lastConv.getUpdatedAt(), now).toDays());
        }

        List<Integer> planIds = studyPlanMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, studentId)).stream().map(StudyPlan::getId).toList();
        int taskTotal = 0;
        int taskDone = 0;
        int taskOverdue = 0;
        if (!planIds.isEmpty()) {
            List<PlanTask> tasks = planTaskMapper.selectList(new LambdaQueryWrapper<PlanTask>().in(PlanTask::getPlanId, planIds));
            taskTotal = tasks.size();
            for (PlanTask t : tasks) {
                String st = ScoringService.lower(t.getStatus());
                if ("done".equals(st)) {
                    taskDone++;
                } else if (t.getDueDate() != null && t.getDueDate().isBefore(today)) {
                    taskOverdue++;
                }
            }
        }
        LocalDate since30 = today.minusDays(30);
        List<PlanCheckin> checkins = planCheckinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, studentId)
                .ge(PlanCheckin::getCheckDate, since30));
        Set<LocalDate> checkinDays = new HashSet<>();
        for (PlanCheckin c : checkins) {
            if (c.getCheckDate() != null) {
                checkinDays.add(c.getCheckDate());
            }
        }
        Long resourceViews30 = resourceViewMapper.selectCount(new LambdaQueryWrapper<ResourceView>()
                .eq(ResourceView::getUserId, studentId)
                .ge(ResourceView::getCreatedAt, since30.atStartOfDay()));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("leave_frequency", leaveFrequency);
        out.put("crisis_trend", crisisTrend);
        out.put("grade_trajectory", gradeTrajectory);
        out.put("engagement_level", engagementLevel);
        out.put("inactive_days", inactiveDays);
        out.put("plan_done_rate", taskTotal > 0 ? Math.round((taskDone * 1.0 / taskTotal) * 100.0) / 100.0 : 0);
        out.put("plan_overdue", taskOverdue);
        out.put("checkin_days_30", checkinDays.size());
        out.put("resource_views_30", resourceViews30 == null ? 0 : resourceViews30.intValue());
        return out;
    }

    // ==================== 五维评分 ====================

    public Map<String, Object> computeDimensionScores(int studentId, User userOrNull) {
        User user = userOrNull != null ? userOrNull : userMapper.selectById(studentId);
        Map<String, Object> out = new LinkedHashMap<>();
        if (user == null) {
            out.put("academic", 0);
            out.put("psychological_risk", 0);
            out.put("engagement", 0);
            out.put("growth", 0);
            out.put("overall_risk", 0);
            return out;
        }
        List<GrowthRecord> records = growthRecordMapper.selectList(
                new LambdaQueryWrapper<GrowthRecord>().eq(GrowthRecord::getStudentId, studentId));
        ScoringService.SkillsInfo info = scoringService.parseSkills(user);
        Map<String, Integer> typeCounts = new HashMap<>();
        for (GrowthRecord r : records) {
            typeCounts.merge(ScoringService.lower(r.getType()) == null ? "" : ScoringService.lower(r.getType()), 1, Integer::sum);
        }
        int nRecords = records.size();
        int nSkills = info.skills().size();
        int nInterests = info.interests().size();

        double academic = Math.min(100, typeCounts.getOrDefault("honor", 0) * 15 + typeCounts.getOrDefault("paper", 0) * 30 + nRecords * 3);
        double growth = Math.min(100, nRecords * 10 + nSkills * 8 + typeCounts.getOrDefault("practice", 0) * 10);
        double engagement = Math.min(100, nInterests * 15 + typeCounts.getOrDefault("practice", 0) * 15);

        List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>().eq(Grade::getStudentId, studentId));
        if (!grades.isEmpty()) {
            List<Float> gpas = grades.stream().map(Grade::getGpa).filter(v -> v != null && v != 0f).toList();
            if (!gpas.isEmpty()) {
                double avg = gpas.stream().mapToDouble(Float::doubleValue).average().orElse(0);
                academic = Math.min(100, academic + avg * 15);
            }
        }

        List<Integer> planIds = studyPlanMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, studentId)).stream().map(StudyPlan::getId).toList();
        int taskTotal = 0;
        int taskDone = 0;
        if (!planIds.isEmpty()) {
            List<PlanTask> tasks = planTaskMapper.selectList(new LambdaQueryWrapper<PlanTask>().in(PlanTask::getPlanId, planIds));
            taskTotal = tasks.size();
            taskDone = (int) tasks.stream().filter(t -> "done".equals(ScoringService.lower(t.getStatus()))).count();
        }
        double doneRate = taskTotal > 0 ? (taskDone * 1.0 / taskTotal) : 0.0;
        LocalDate since30 = LocalDate.now().minusDays(30);
        Set<LocalDate> checkinDays30 = new HashSet<>();
        for (PlanCheckin c : planCheckinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, studentId).ge(PlanCheckin::getCheckDate, since30))) {
            if (c.getCheckDate() != null) {
                checkinDays30.add(c.getCheckDate());
            }
        }
        Long resourceViews30 = resourceViewMapper.selectCount(new LambdaQueryWrapper<ResourceView>()
                .eq(ResourceView::getUserId, studentId)
                .ge(ResourceView::getCreatedAt, since30.atStartOfDay()));
        int views30 = resourceViews30 == null ? 0 : resourceViews30.intValue();

        engagement = Math.min(100, engagement + doneRate * 40 + checkinDays30.size() * 2 + Math.min(views30, 20));
        growth = Math.min(100, growth + doneRate * 20 + Math.min(checkinDays30.size(), 30) * 1.5);

        List<AIDialogSummary> recentCrises = crisisMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getStudentId, studentId)
                .orderByDesc(AIDialogSummary::getCreatedAt).last("LIMIT 3"));
        double psychRisk = 0;
        for (AIDialogSummary c : recentCrises) {
            String level = ScoringService.lower(c.getLevel());
            psychRisk = Math.max(psychRisk, RISK_VALUES.getOrDefault(level == null ? "normal" : level, 0));
        }
        if (!recentCrises.isEmpty() && !Boolean.TRUE.equals(recentCrises.get(0).getResolved())) {
            psychRisk = Math.min(100, psychRisk + 15);
        }
        double overallRisk = Math.min(100, (100 - academic) * 0.3 + psychRisk * 0.4 + (100 - engagement) * 0.2 + (100 - growth) * 0.1);

        out.put("academic", ScoringService.round1(academic));
        out.put("psychological_risk", ScoringService.round1(psychRisk));
        out.put("engagement", ScoringService.round1(engagement));
        out.put("growth", ScoringService.round1(growth));
        out.put("overall_risk", ScoringService.round1(overallRisk));
        return out;
    }

    public String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }

    public Object parseJson(String raw, Object defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            return objectMapper.readValue(raw, new TypeReference<Object>() {
            });
        } catch (Exception e) {
            return defaultValue;
        }
    }
}
