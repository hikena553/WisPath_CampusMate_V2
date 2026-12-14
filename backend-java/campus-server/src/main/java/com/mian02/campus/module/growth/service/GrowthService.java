package com.mian02.campus.module.growth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.academic.mapper.GradeMapper;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.entity.StudentProject;
import com.mian02.campus.module.growth.mapper.GrowthRecordMapper;
import com.mian02.campus.module.growth.mapper.StudentProjectMapper;
import com.mian02.campus.module.plan.entity.GrowthGoal;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.mapper.GrowthGoalMapper;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import com.mian02.campus.module.profile.service.ScoringService;
import com.mian02.campus.module.profile.service.StudentProfileService;
import com.mian02.campus.module.user.entity.StudentProfileSnapshot;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 成长档案与作品集（复刻 Python app/api/growth.py 的 12 个端点）。
 */
@Service
@RequiredArgsConstructor
public class GrowthService {

    private static final Set<String> RECORD_TYPES = Set.of("HONOR", "COMPETITION", "PRACTICE", "PAPER", "ACHIEVEMENT");
    private static final DateTimeFormatter YM = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final int MAX_PROJECT_IMAGES = 6;

    private final GrowthRecordMapper recordMapper;
    private final StudentProjectMapper projectMapper;
    private final GradeMapper gradeMapper;
    private final UserMapper userMapper;
    private final GrowthGoalMapper goalMapper;
    private final StudyPlanMapper studyPlanMapper;
    private final PlanTaskMapper planTaskMapper;
    private final PlanCheckinMapper planCheckinMapper;
    private final ScoringService scoringService;
    private final StudentProfileService profileService;
    private final GrowthTagService growthTagService;
    private final ObjectMapper objectMapper;

    public User requireUser(long userId) {
        User u = userMapper.selectById(userId);
        if (u == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return u;
    }

    // ==================== 成长档案 ====================

    public Map<String, Object> getProfile(User user) {
        int sid = user.getId();
        List<GrowthRecord> records = recordMapper.selectList(new LambdaQueryWrapper<GrowthRecord>()
                .eq(GrowthRecord::getStudentId, sid));
        List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>().eq(Grade::getStudentId, sid));

        Map<String, List<Map<String, Object>>> tags = growthTagService.derive(user, records, grades);
        List<Map<String, Object>> skillItems = tags.get("skills");
        List<Map<String, Object>> interestItems = tags.get("interests");
        List<String> skills = skillItems.stream().map(t -> String.valueOf(t.get("name"))).toList();
        List<String> interests = interestItems.stream().map(t -> String.valueOf(t.get("name"))).toList();

        Map<String, Integer> typeCounts = new LinkedHashMap<>();
        for (GrowthRecord r : records) {
            String key = r.getType() == null ? "" : r.getType().toLowerCase(Locale.ROOT);
            typeCounts.merge(key, 1, Integer::sum);
        }
        List<Map<String, Object>> statsByType = new ArrayList<>();
        for (Map.Entry<String, Integer> e : typeCounts.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", GrowthTagService.TYPE_LABELS.getOrDefault(e.getKey(), e.getKey()));
            m.put("value", e.getValue());
            statsByType.add(m);
        }

        Map<String, Map<String, Integer>> monthly = new LinkedHashMap<>();
        for (GrowthRecord r : records) {
            String key = r.getDate() == null ? null : r.getDate().format(YM);
            if (key == null) {
                continue;
            }
            String t = r.getType() == null ? "" : r.getType().toLowerCase(Locale.ROOT);
            monthly.computeIfAbsent(key, k -> new LinkedHashMap<>()).merge(t, 1, Integer::sum);
        }
        List<String> months = new ArrayList<>(monthly.keySet());
        months.sort(String::compareTo);
        if (months.size() > 12) {
            months = months.subList(months.size() - 12, months.size());
        }
        List<Map<String, Object>> monthlyTrend = new ArrayList<>();
        for (String m : months) {
            for (Map.Entry<String, Integer> e : monthly.get(m).entrySet()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("month", m);
                item.put("count", e.getValue());
                item.put("type", e.getKey());
                monthlyTrend.add(item);
            }
        }

        List<Map<String, Object>> radar = new ArrayList<>();
        for (Map<String, Object> d : scoringService.getRadarDimensions(sid, user)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", d.get("name"));
            Object v = d.get("value");
            item.put("value", v instanceof Number n ? n.doubleValue() : 0.0);
            radar.add(item);
        }
        double totalScore = scoringService.calcRadarScore(sid, user);

        Map<String, List<Float>> semGpa = new LinkedHashMap<>();
        for (Grade g : grades) {
            if (g.getSemester() != null) {
                semGpa.computeIfAbsent(g.getSemester(), k -> new ArrayList<>()).add(g.getGpa() == null ? 0f : g.getGpa());
            }
        }
        List<String> semKeys = new ArrayList<>(semGpa.keySet());
        semKeys.sort(String::compareTo);
        List<Map<String, Object>> gpaTrend = new ArrayList<>();
        for (String sem : semKeys) {
            List<Float> list = semGpa.get(sem);
            double avg = list.isEmpty() ? 0 : list.stream().mapToDouble(Float::doubleValue).average().orElse(0);
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("semester", sem);
            point.put("gpa", Math.round(avg * 100.0) / 100.0);
            gpaTrend.add(point);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total_score", totalScore);
        out.put("radar", radar);
        out.put("stats_by_type", statsByType);
        out.put("monthly_trend", monthlyTrend);
        out.put("skills", skills);
        out.put("interests", interests);
        out.put("skill_items", skillItems);
        out.put("interest_items", interestItems);
        out.put("total_records", records.size());
        out.put("total_skills", skills.size());
        out.put("gpa_trend", gpaTrend);
        return out;
    }

    // ==================== 成长记录 CRUD ====================

    public List<Map<String, Object>> listRecords(User user, Integer studentId) {
        boolean isAdmin = "ADMIN".equalsIgnoreCase(user.getRole());
        LambdaQueryWrapper<GrowthRecord> q = new LambdaQueryWrapper<>();
        if (!isAdmin) {
            q.eq(GrowthRecord::getStudentId, user.getId());
        }
        if (studentId != null && studentId != 0) {
            if (!isAdmin && studentId.intValue() != user.getId().intValue()) {
                throw BizException.forbidden("无权访问其他学生的数据");
            }
            q.eq(GrowthRecord::getStudentId, studentId);
        }
        q.orderByDesc(GrowthRecord::getDate);
        List<Map<String, Object>> out = new ArrayList<>();
        for (GrowthRecord r : recordMapper.selectList(q)) {
            out.add(recordOut(r));
        }
        return out;
    }

    public Map<String, Object> createRecord(User user, Map<String, Object> body) {
        int studentId;
        if ("STUDENT".equalsIgnoreCase(user.getRole())) {
            studentId = user.getId();
        } else {
            Integer reqSid = toInt(body.get("student_id"));
            if (reqSid == null) {
                throw BizException.badRequest("管理员必须提供 student_id");
            }
            studentId = reqSid;
        }
        String type = normalizeType(body.get("type"));
        String title = body.get("title") == null ? null : String.valueOf(body.get("title"));
        if (title == null) {
            throw BizException.unprocessable("title 不能为空");
        }
        LocalDate date = parseStrictDate(body.get("date"));
        if (date == null) {
            throw BizException.unprocessable("date 格式需为 YYYY-MM-DD");
        }
        GrowthRecord r = new GrowthRecord();
        r.setStudentId(studentId);
        r.setType(type);
        r.setTitle(title);
        r.setDescription(strOrNull(body.get("description")));
        r.setDate(date);
        r.setAttachmentUrl(strOrNull(body.get("attachment_url")));
        r.setHonorLevel(strOrNull(body.get("honor_level")));
        r.setOrganizer(strOrNull(body.get("organizer")));
        r.setCompetitionLevel(strOrNull(body.get("competition_level")));
        r.setPracticeType(strOrNull(body.get("practice_type")));
        r.setPracticeCertificate(strOrNull(body.get("practice_certificate")));
        r.setPaperType(strOrNull(body.get("paper_type")));
        r.setPaperName(strOrNull(body.get("paper_name")));
        r.setFirstAuthor(strOrNull(body.get("first_author")));
        r.setSecondAuthor(strOrNull(body.get("second_author")));
        r.setThirdAuthor(strOrNull(body.get("third_author")));
        r.setAchievementType(strOrNull(body.get("achievement_type")));
        r.setAchievementName(strOrNull(body.get("achievement_name")));
        recordMapper.insert(r);
        return recordOut(recordMapper.selectById(r.getId()));
    }

    public Map<String, Object> updateRecord(User user, int recordId, Map<String, Object> body) {
        GrowthRecord r = recordMapper.selectById(recordId);
        if (r == null) {
            throw BizException.notFound("记录不存在");
        }
        boolean isAdmin = "ADMIN".equalsIgnoreCase(user.getRole());
        if (!isAdmin && (r.getStudentId() == null || !r.getStudentId().equals(user.getId()))) {
            throw BizException.forbidden("无权编辑其他学生的记录");
        }
        if (body.containsKey("type") && body.get("type") != null) {
            String newType = normalizeType(body.get("type"));
            String oldKey = r.getType() == null ? "" : r.getType().toLowerCase(Locale.ROOT);
            String newKey = newType.toLowerCase(Locale.ROOT);
            if (!newKey.equals(oldKey)) {
                r.setHonorLevel(null);
                r.setOrganizer(null);
                r.setCompetitionLevel(null);
                r.setPracticeType(null);
                r.setPracticeCertificate(null);
                r.setPaperType(null);
                r.setPaperName(null);
                r.setFirstAuthor(null);
                r.setSecondAuthor(null);
                r.setThirdAuthor(null);
                r.setAchievementType(null);
                r.setAchievementName(null);
            }
            r.setType(newType);
        }
        if (body.containsKey("title") && body.get("title") != null) r.setTitle(String.valueOf(body.get("title")));
        if (body.containsKey("description")) r.setDescription(strOrNull(body.get("description")));
        if (body.containsKey("date") && body.get("date") != null) {
            LocalDate d = parseStrictDate(body.get("date"));
            if (d == null) {
                throw BizException.unprocessable("date 格式需为 YYYY-MM-DD");
            }
            r.setDate(d);
        }
        if (body.containsKey("attachment_url")) r.setAttachmentUrl(strOrNull(body.get("attachment_url")));
        if (body.containsKey("honor_level")) r.setHonorLevel(strOrNull(body.get("honor_level")));
        if (body.containsKey("organizer")) r.setOrganizer(strOrNull(body.get("organizer")));
        if (body.containsKey("competition_level")) r.setCompetitionLevel(strOrNull(body.get("competition_level")));
        if (body.containsKey("practice_type")) r.setPracticeType(strOrNull(body.get("practice_type")));
        if (body.containsKey("practice_certificate")) r.setPracticeCertificate(strOrNull(body.get("practice_certificate")));
        if (body.containsKey("paper_type")) r.setPaperType(strOrNull(body.get("paper_type")));
        if (body.containsKey("paper_name")) r.setPaperName(strOrNull(body.get("paper_name")));
        if (body.containsKey("first_author")) r.setFirstAuthor(strOrNull(body.get("first_author")));
        if (body.containsKey("second_author")) r.setSecondAuthor(strOrNull(body.get("second_author")));
        if (body.containsKey("third_author")) r.setThirdAuthor(strOrNull(body.get("third_author")));
        if (body.containsKey("achievement_type")) r.setAchievementType(strOrNull(body.get("achievement_type")));
        if (body.containsKey("achievement_name")) r.setAchievementName(strOrNull(body.get("achievement_name")));
        recordMapper.update(null, new LambdaUpdateWrapper<GrowthRecord>()
                .eq(GrowthRecord::getId, recordId)
                .set(GrowthRecord::getType, r.getType())
                .set(GrowthRecord::getTitle, r.getTitle())
                .set(GrowthRecord::getDescription, r.getDescription())
                .set(GrowthRecord::getDate, r.getDate())
                .set(GrowthRecord::getAttachmentUrl, r.getAttachmentUrl())
                .set(GrowthRecord::getHonorLevel, r.getHonorLevel())
                .set(GrowthRecord::getOrganizer, r.getOrganizer())
                .set(GrowthRecord::getCompetitionLevel, r.getCompetitionLevel())
                .set(GrowthRecord::getPracticeType, r.getPracticeType())
                .set(GrowthRecord::getPracticeCertificate, r.getPracticeCertificate())
                .set(GrowthRecord::getPaperType, r.getPaperType())
                .set(GrowthRecord::getPaperName, r.getPaperName())
                .set(GrowthRecord::getFirstAuthor, r.getFirstAuthor())
                .set(GrowthRecord::getSecondAuthor, r.getSecondAuthor())
                .set(GrowthRecord::getThirdAuthor, r.getThirdAuthor())
                .set(GrowthRecord::getAchievementType, r.getAchievementType())
                .set(GrowthRecord::getAchievementName, r.getAchievementName()));
        return recordOut(recordMapper.selectById(recordId));
    }

    public Map<String, Object> deleteRecord(User user, int recordId) {
        GrowthRecord r = recordMapper.selectById(recordId);
        if (r == null) {
            throw BizException.notFound("记录不存在");
        }
        if ("STUDENT".equalsIgnoreCase(user.getRole())
                && (r.getStudentId() == null || !r.getStudentId().equals(user.getId()))) {
            throw BizException.forbidden("无权删除其他学生的记录");
        }
        recordMapper.deleteById(recordId);
        return Map.of("message", "deleted");
    }

    // ==================== 作品集项目 ====================

    public List<Map<String, Object>> listProjects(User user) {
        return projectsOf(user.getId());
    }

    public List<Map<String, Object>> listUserProjects(int userId) {
        if (userMapper.selectById(userId) == null) {
            throw BizException.notFound("用户不存在");
        }
        return projectsOf(userId);
    }

    private List<Map<String, Object>> projectsOf(int userId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (StudentProject p : projectMapper.selectList(new LambdaQueryWrapper<StudentProject>()
                .eq(StudentProject::getStudentId, userId).orderByDesc(StudentProject::getStartDate))) {
            out.add(projectOut(p));
        }
        return out;
    }

    public Map<String, Object> createProject(User user, Map<String, Object> body) {
        Map<String, Object> data = packProject(body);
        StudentProject p = new StudentProject();
        p.setStudentId(user.getId());
        applyProject(p, data);
        projectMapper.insert(p);
        return projectOut(projectMapper.selectById(p.getId()));
    }

    public Map<String, Object> updateProject(User user, int projectId, Map<String, Object> body) {
        StudentProject p = projectMapper.selectOne(new LambdaQueryWrapper<StudentProject>()
                .eq(StudentProject::getId, projectId).eq(StudentProject::getStudentId, user.getId()).last("LIMIT 1"));
        if (p == null) {
            throw BizException.notFound("项目不存在");
        }
        Map<String, Object> data = packProject(body);
        applyProject(p, data);
        projectMapper.update(null, new LambdaUpdateWrapper<StudentProject>()
                .eq(StudentProject::getId, projectId)
                .set(StudentProject::getProjectName, p.getProjectName())
                .set(StudentProject::getStartDate, p.getStartDate())
                .set(StudentProject::getEndDate, p.getEndDate())
                .set(StudentProject::getIsTeam, p.getIsTeam())
                .set(StudentProject::getTeamMembers, p.getTeamMembers())
                .set(StudentProject::getAttachmentUrl, p.getAttachmentUrl())
                .set(StudentProject::getTechStack, p.getTechStack())
                .set(StudentProject::getMyRole, p.getMyRole())
                .set(StudentProject::getProjectLink, p.getProjectLink())
                .set(StudentProject::getDescription, p.getDescription())
                .set(StudentProject::getImages, p.getImages()));
        return projectOut(projectMapper.selectById(projectId));
    }

    public Map<String, Object> deleteProject(User user, int projectId) {
        StudentProject p = projectMapper.selectOne(new LambdaQueryWrapper<StudentProject>()
                .eq(StudentProject::getId, projectId).eq(StudentProject::getStudentId, user.getId()).last("LIMIT 1"));
        if (p == null) {
            throw BizException.notFound("项目不存在");
        }
        projectMapper.deleteById(projectId);
        return Map.of("message", "deleted");
    }

    // ==================== 技能标签 ====================

    public Object updateSkills(User user, Map<String, Object> body) {
        List<String> skills = stringList(body.get("skills"));
        List<String> interests = stringList(body.get("interests"));
        Map<String, Object> current;
        try {
            if (user.getSkillsJson() != null && !user.getSkillsJson().isBlank()) {
                current = objectMapper.readValue(user.getSkillsJson(), Map.class);
            } else {
                current = new LinkedHashMap<>();
            }
        } catch (Exception e) {
            current = new LinkedHashMap<>();
        }
        List<Map<String, Object>> skillItems = new ArrayList<>();
        for (String s : skills) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", s);
            item.put("context", "");
            skillItems.add(item);
        }
        current.put("skills", skillItems);
        current.put("interests", interests);
        try {
            user.setSkillsJson(objectMapper.writeValueAsString(current));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        userMapper.updateById(user);
        return current;
    }

    private static List<String> stringList(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        if (!(raw instanceof List<?> list)) {
            throw BizException.unprocessable("需为字符串数组");
        }
        for (Object x : list) {
            out.add(String.valueOf(x));
        }
        return out;
    }

    // ==================== 成长规划总览 ====================

    public Map<String, Object> planOverview(User user) {
        if (!"STUDENT".equalsIgnoreCase(user.getRole())) {
            throw BizException.forbidden("仅学生可查看成长规划总览");
        }
        List<GrowthGoal> goals = goalMapper.selectList(new LambdaQueryWrapper<GrowthGoal>()
                .eq(GrowthGoal::getStudentId, user.getId()));
        List<StudyPlan> plans = studyPlanMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, user.getId()));
        List<Integer> planIds = plans.stream().map(StudyPlan::getId).toList();
        List<PlanTask> tasks = planIds.isEmpty() ? List.of()
                : planTaskMapper.selectList(new LambdaQueryWrapper<PlanTask>().in(PlanTask::getPlanId, planIds));
        List<PlanCheckin> checkins = planCheckinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, user.getId()));
        LocalDate today = LocalDate.now();
        int taskDone = 0;
        int taskOverdue = 0;
        for (PlanTask t : tasks) {
            String st = t.getStatus() == null ? "" : t.getStatus().toLowerCase(Locale.ROOT);
            if ("done".equals(st)) {
                taskDone++;
            } else if (t.getDueDate() != null && t.getDueDate().isBefore(today)) {
                taskOverdue++;
            }
        }
        StudentProfileSnapshot profile = profileService.getLatestProfile(user.getId());
        if (profile == null) {
            profile = profileService.ensureInitialProfile(user.getId());
        }
        Map<String, Object> skillsData = parseSkillsMap(user);
        List<Map<String, Object>> skillRaw = skillsData.get("skills") instanceof List<?> l
                ? new ArrayList<>((List<Map<String, Object>>) l) : List.of();
        List<String> skills = new ArrayList<>();
        for (Object s : (List<?>) skillsData.getOrDefault("skills", List.of())) {
            skills.add(s instanceof Map<?, ?> m ? String.valueOf(m.get("name")) : String.valueOf(s));
        }
        Object interests = skillsData.getOrDefault("interests", List.of());
        List<Map<String, Object>> recent = new ArrayList<>();
        for (GrowthRecord r : recordMapper.selectList(new LambdaQueryWrapper<GrowthRecord>()
                .eq(GrowthRecord::getStudentId, user.getId()).orderByDesc(GrowthRecord::getDate).last("LIMIT 5"))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("title", r.getTitle());
            m.put("type", r.getType() == null ? null : r.getType().toLowerCase(Locale.ROOT));
            m.put("date", String.valueOf(r.getDate()));
            recent.add(m);
        }

        Map<String, Object> basic = new LinkedHashMap<>();
        basic.put("name", user.getName());
        basic.put("username", user.getUsername());
        basic.put("college", user.getCollege());
        basic.put("department", user.getDepartment());
        basic.put("major_id", user.getMajorId());
        basic.put("grade", user.getGrade());
        basic.put("education", user.getEducation());
        basic.put("class_name", user.getClassName());

        List<Map<String, Object>> goalList = new ArrayList<>();
        for (GrowthGoal g : goals) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", g.getId());
            m.put("title", g.getTitle());
            m.put("goal_type", g.getGoalType());
            m.put("horizon", g.getHorizon() == null ? "long" : g.getHorizon());
            m.put("progress", g.getProgress());
            m.put("status", g.getStatus() == null ? null : g.getStatus().toLowerCase(Locale.ROOT));
            m.put("target_date", g.getTargetDate() == null ? null : g.getTargetDate().toString());
            goalList.add(m);
        }
        Map<String, Object> plansMap = new LinkedHashMap<>();
        plansMap.put("total", plans.size());
        plansMap.put("active", (int) plans.stream().filter(p -> "active".equalsIgnoreCase(p.getStatus())).count());
        plansMap.put("completed", (int) plans.stream().filter(p -> "completed".equalsIgnoreCase(p.getStatus())).count());
        List<Map<String, Object>> planItems = new ArrayList<>();
        for (int i = 0; i < Math.min(6, plans.size()); i++) {
            StudyPlan p = plans.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.getId());
            m.put("title", p.getTitle());
            m.put("stage", p.getStage());
            m.put("status", p.getStatus() == null ? null : p.getStatus().toLowerCase(Locale.ROOT));
            planItems.add(m);
        }
        plansMap.put("items", planItems);

        Map<String, Object> tasksMap = new LinkedHashMap<>();
        tasksMap.put("total", tasks.size());
        tasksMap.put("done", taskDone);
        tasksMap.put("overdue", taskOverdue);
        tasksMap.put("done_rate", tasks.isEmpty() ? 0 : Math.round(taskDone * 1000.0 / tasks.size()) / 10.0);

        Set<LocalDate> days = new LinkedHashSet<>();
        int minutes = 0;
        for (PlanCheckin c : checkins) {
            if (c.getCheckDate() != null) {
                days.add(c.getCheckDate());
            }
            minutes += c.getMinutes() == null ? 0 : c.getMinutes();
        }
        Map<String, Object> checkinsMap = new LinkedHashMap<>();
        checkinsMap.put("days", days.size());
        checkinsMap.put("minutes", minutes);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("basic", basic);
        out.put("goals", goalList);
        out.put("plans", plansMap);
        out.put("tasks", tasksMap);
        out.put("checkins", checkinsMap);
        out.put("radar", scoringService.getRadarDimensions(user.getId(), user));
        out.put("skills", skills);
        out.put("interests", interests);
        if (profile == null) {
            out.put("profile", null);
        } else {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("snapshot_date", String.valueOf(profile.getSnapshotDate()));
            p.put("academic_score", profile.getAcademicScore());
            p.put("psychological_risk", profile.getPsychologicalRisk());
            p.put("engagement_score", profile.getEngagementScore());
            p.put("growth_score", profile.getGrowthScore());
            p.put("overall_risk", profile.getOverallRisk());
            p.put("key_insights", profileService.parseJson(profile.getKeyInsights(), List.of()));
            out.put("profile", p);
        }
        out.put("recent_records", recent);
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseSkillsMap(User user) {
        if (user.getSkillsJson() == null || user.getSkillsJson().isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(user.getSkillsJson(), Map.class);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    // ==================== 序列化 / 工具 ====================

    private Map<String, Object> recordOut(GrowthRecord r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("student_id", r.getStudentId());
        m.put("type", r.getType() == null ? null : r.getType().toLowerCase(Locale.ROOT));
        m.put("title", r.getTitle());
        m.put("description", r.getDescription());
        m.put("date", r.getDate());
        m.put("attachment_url", r.getAttachmentUrl());
        m.put("honor_level", r.getHonorLevel());
        m.put("organizer", r.getOrganizer());
        m.put("competition_level", r.getCompetitionLevel());
        m.put("practice_type", r.getPracticeType());
        m.put("practice_certificate", r.getPracticeCertificate());
        m.put("paper_type", r.getPaperType());
        m.put("paper_name", r.getPaperName());
        m.put("first_author", r.getFirstAuthor());
        m.put("second_author", r.getSecondAuthor());
        m.put("third_author", r.getThirdAuthor());
        m.put("achievement_type", r.getAchievementType());
        m.put("achievement_name", r.getAchievementName());
        return m;
    }

    private Map<String, Object> projectOut(StudentProject p) {
        List<String> images = parseImages(p.getImages());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("student_id", p.getStudentId());
        m.put("project_name", p.getProjectName());
        m.put("start_date", p.getStartDate());
        m.put("end_date", p.getEndDate());
        m.put("is_team", Boolean.TRUE.equals(p.getIsTeam()));
        m.put("team_members", p.getTeamMembers());
        m.put("attachment_url", p.getAttachmentUrl());
        m.put("tech_stack", p.getTechStack());
        m.put("my_role", p.getMyRole());
        m.put("project_link", p.getProjectLink());
        m.put("description", p.getDescription());
        m.put("images", images);
        m.put("cover_url", images.isEmpty() ? null : images.get(0));
        return m;
    }

    private List<String> parseImages(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        try {
            Object parsed = objectMapper.readValue(raw, Object.class);
            if (parsed instanceof List<?> list) {
                for (Object x : list) {
                    if (x != null && !String.valueOf(x).isEmpty()) {
                        out.add(String.valueOf(x));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private Map<String, Object> packProject(Map<String, Object> body) {
        if (body.get("project_name") == null) {
            throw BizException.unprocessable("project_name 不能为空");
        }
        LocalDate start = parseStrictDate(body.get("start_date"));
        if (start == null) {
            throw BizException.unprocessable("start_date 格式需为 YYYY-MM-DD");
        }
        LocalDate end = null;
        if (body.get("end_date") != null && !String.valueOf(body.get("end_date")).isEmpty()) {
            end = parseStrictDate(body.get("end_date"));
            if (end == null) {
                throw BizException.unprocessable("end_date 格式需为 YYYY-MM-DD");
            }
        }
        String imagesJson = null;
        if (body.get("images") != null) {
            if (!(body.get("images") instanceof List<?> rawList)) {
                throw BizException.unprocessable("images 需为字符串数组");
            }
            List<String> imgs = new ArrayList<>();
            for (Object x : rawList) {
                if (x != null && !String.valueOf(x).isEmpty()) {
                    imgs.add(String.valueOf(x));
                }
            }
            if (!rawList.isEmpty()) {
                if (imgs.size() > MAX_PROJECT_IMAGES) {
                    imgs = imgs.subList(0, MAX_PROJECT_IMAGES);
                }
                try {
                    imagesJson = objectMapper.writeValueAsString(imgs);
                } catch (Exception e) {
                    imagesJson = null;
                }
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("project_name", String.valueOf(body.get("project_name")));
        data.put("start_date", start);
        data.put("end_date", end);
        data.put("is_team", Boolean.TRUE.equals(body.get("is_team")));
        data.put("team_members", strOrNull(body.get("team_members")));
        data.put("attachment_url", strOrNull(body.get("attachment_url")));
        data.put("tech_stack", strOrNull(body.get("tech_stack")));
        data.put("my_role", strOrNull(body.get("my_role")));
        data.put("project_link", strOrNull(body.get("project_link")));
        data.put("description", strOrNull(body.get("description")));
        data.put("images", imagesJson);
        return data;
    }

    private void applyProject(StudentProject p, Map<String, Object> data) {
        p.setProjectName(String.valueOf(data.get("project_name")));
        p.setStartDate((LocalDate) data.get("start_date"));
        p.setEndDate((LocalDate) data.get("end_date"));
        p.setIsTeam(Boolean.TRUE.equals(data.get("is_team")));
        p.setTeamMembers((String) data.get("team_members"));
        p.setAttachmentUrl((String) data.get("attachment_url"));
        p.setTechStack((String) data.get("tech_stack"));
        p.setMyRole((String) data.get("my_role"));
        p.setProjectLink((String) data.get("project_link"));
        p.setDescription((String) data.get("description"));
        p.setImages((String) data.get("images"));
    }

    private static String normalizeType(Object raw) {
        if (raw == null) {
            throw BizException.unprocessable("type 不能为空");
        }
        String value = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        String name = value.toUpperCase(Locale.ROOT);
        if (!RECORD_TYPES.contains(name)) {
            throw BizException.unprocessable("type 不合法");
        }
        return name;
    }

    private static LocalDate parseStrictDate(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof LocalDate d) {
            return d;
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static String strOrNull(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Integer toInt(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return (int) Double.parseDouble(String.valueOf(o).trim());
        } catch (Exception e) {
            return null;
        }
    }
}
