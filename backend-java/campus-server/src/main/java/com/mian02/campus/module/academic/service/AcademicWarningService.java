package com.mian02.campus.module.academic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.academic.entity.AcademicWarning;
import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.academic.mapper.AcademicWarningMapper;
import com.mian02.campus.module.academic.mapper.GradeMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.service.entity.TeacherTask;
import com.mian02.campus.module.service.service.TeacherTaskService;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import com.mian02.campus.module.user.entity.User;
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
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 成绩驱动学业预警（复刻 Python app/services/academic_warning_service.py）：
 * 规则评估 → 台账 upsert/恢复自动忽略 → 站内通知（学生 + 导师管理员）→ 转跟进任务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AcademicWarningService {

    public static final String SETTING_KEY = "academic_warning_rules";
    private static final String STUDENT_LINK = "/student/schedule?tab=grades";
    private static final String ADMIN_LINK = "/admin/care?tab=academic";

    public static final Map<String, Object> DEFAULT_RULES = defaultRules();
    static final Map<String, String> RULE_LABELS = Map.of(
            "fail_course", "单科不及格", "fail_count", "不及格门数",
            "gpa_low", "学期绩点偏低", "gpa_drop", "绩点下滑");
    static final Map<String, String> SEVERITY_LABELS = Map.of("mild", "轻度", "moderate", "中度", "severe", "严重");
    static final Map<String, Integer> SEVERITY_RANK = Map.of("mild", 1, "moderate", 2, "severe", 3);
    static final Map<String, String> STATUS_LABELS = Map.of(
            "pending", "待处置", "following", "跟进中", "closed", "已闭环", "dismissed", "已忽略");

    private final GradeMapper gradeMapper;
    private final AcademicWarningMapper warningMapper;
    private final SystemSettingMapper settingMapper;
    private final UserMapper userMapper;
    private final NotificationService notificationService;
    private final TeacherTaskService teacherTaskService;
    private final ObjectMapper objectMapper;

    private static Map<String, Object> defaultRules() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", true);
        m.put("fail_score", 60.0);
        m.put("fail_count", 3);
        m.put("gpa_low", 2.0);
        m.put("gpa_drop", 0.3);
        m.put("severe_fail_score", 50.0);
        m.put("severe_gpa_low", 1.5);
        m.put("severe_gpa_drop", 0.6);
        return m;
    }

    public record WarningCandidate(String ruleCode, String severity, String semester, String courseName,
                                   String title, String detail, Map<String, Object> metric) {
    }

    // ==================== 规则读写 ====================

    public Map<String, Object> loadRules() {
        Map<String, Object> rules = new LinkedHashMap<>(DEFAULT_RULES);
        SystemSetting row = setting(SETTING_KEY);
        if (row != null && row.getValue() != null && !row.getValue().isBlank()) {
            try {
                Map<?, ?> parsed = objectMapper.readValue(row.getValue(), Map.class);
                for (Map.Entry<?, ?> e : parsed.entrySet()) {
                    String k = String.valueOf(e.getKey());
                    if (DEFAULT_RULES.containsKey(k)) {
                        rules.put(k, coerceLikeDefault(k, e.getValue()));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return rules;
    }

    private static Object coerceLikeDefault(String key, Object value) {
        Object dft = DEFAULT_RULES.get(key);
        if (dft instanceof Boolean) {
            return value instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(value));
        }
        if (dft instanceof Integer) {
            if (value instanceof Number n) {
                return n.intValue();
            }
            try {
                return (int) Double.parseDouble(String.valueOf(value));
            } catch (Exception e) {
                return dft;
            }
        }
        if (dft instanceof Double) {
            if (value instanceof Number n) {
                return n.doubleValue();
            }
            try {
                return Double.parseDouble(String.valueOf(value));
            } catch (Exception e) {
                return dft;
            }
        }
        return value;
    }

    public Map<String, Object> saveRules(Map<String, Object> incoming) {
        Map<String, Object> merged = new LinkedHashMap<>(DEFAULT_RULES);
        if (incoming != null) {
            for (Map.Entry<String, Object> e : incoming.entrySet()) {
                if (DEFAULT_RULES.containsKey(e.getKey()) && e.getValue() != null) {
                    merged.put(e.getKey(), coerceLikeDefault(e.getKey(), e.getValue()));
                }
            }
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(merged);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        SystemSetting row = setting(SETTING_KEY);
        if (row != null) {
            row.setValue(json);
            settingMapper.updateById(row);
        } else {
            SystemSetting s = new SystemSetting();
            s.setKey(SETTING_KEY);
            s.setValue(json);
            settingMapper.insert(s);
        }
        return merged;
    }

    // ==================== 规则评估 ====================

    public List<WarningCandidate> evaluateStudent(int studentId, String semester) {
        Map<String, Object> rules = loadRules();
        if (!Boolean.TRUE.equals(rules.get("enabled"))) {
            return List.of();
        }
        List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>().eq(Grade::getStudentId, studentId));
        if (grades.isEmpty()) {
            return List.of();
        }
        Map<String, List<Grade>> bySemester = new HashMap<>();
        for (Grade g : grades) {
            if (g.getSemester() != null && !g.getSemester().isEmpty()) {
                bySemester.computeIfAbsent(g.getSemester(), k -> new ArrayList<>()).add(g);
            }
        }
        if (bySemester.isEmpty()) {
            return List.of();
        }
        List<String> sortedSems = new ArrayList<>(new TreeSet<>(bySemester.keySet()));
        sortedSems.sort((a, b) -> b.compareTo(a));
        String latestSem = (semester != null && bySemester.containsKey(semester)) ? semester : sortedSems.get(0);
        List<Grade> latest = bySemester.get(latestSem);
        String previousSem = null;
        for (String s : sortedSems) {
            if (s.compareTo(latestSem) < 0) {
                previousSem = s;
                break;
            }
        }
        List<Grade> previous = previousSem == null ? List.of() : bySemester.getOrDefault(previousSem, List.of());

        Double latestGpa = avgGpa(latest);
        Double prevGpa = previous.isEmpty() ? null : avgGpa(previous);
        double failScore = num(rules.get("fail_score"), 60);
        List<Grade> fails = new ArrayList<>();
        for (Grade g : latest) {
            if (g.getScore() != null && g.getScore() < failScore) {
                fails.add(g);
            }
        }
        int failCount = fails.size();

        List<WarningCandidate> candidates = new ArrayList<>();
        Map<String, Object> metricBase = new LinkedHashMap<>();
        metricBase.put("semester", latestSem);
        metricBase.put("gpa", latestGpa);
        metricBase.put("prev_semester", previousSem);
        metricBase.put("prev_gpa", prevGpa);
        metricBase.put("fail_count", failCount);
        Map<String, Object> thresholds = new LinkedHashMap<>();
        thresholds.put("fail_score", failScore);
        thresholds.put("fail_count", rules.get("fail_count"));
        thresholds.put("gpa_low", rules.get("gpa_low"));
        thresholds.put("gpa_drop", rules.get("gpa_drop"));
        metricBase.put("thresholds", thresholds);

        for (Grade g : fails) {
            boolean severe = g.getScore() != null && g.getScore() < num(rules.get("severe_fail_score"), 50);
            Map<String, Object> metric = new LinkedHashMap<>(metricBase);
            metric.put("course_name", g.getCourseName());
            metric.put("score", g.getScore());
            candidates.add(new WarningCandidate("fail_course", severe ? "severe" : "moderate", latestSem,
                    g.getCourseName(), "《" + g.getCourseName() + "》不及格",
                    latestSem + "《" + g.getCourseName() + "》得分 " + fmtNum(g.getScore() == null ? null : g.getScore().doubleValue()) + "，低于 "
                            + fmtNum(failScore) + " 分预警线。", metric));
        }

        int failCountLine = (int) num(rules.get("fail_count"), 3);
        if (failCountLine > 0 && failCount >= failCountLine) {
            List<String> names = new ArrayList<>();
            int lim = Math.min(fails.size(), 6);
            for (int i = 0; i < lim; i++) {
                names.add(fails.get(i).getCourseName());
            }
            String more = fails.size() > 6 ? "等" : "";
            Map<String, Object> metric = new LinkedHashMap<>(metricBase);
            List<String> allNames = fails.stream().map(Grade::getCourseName).toList();
            metric.put("courses", allNames);
            candidates.add(new WarningCandidate("fail_count", "severe", latestSem, "",
                    "本学期 " + failCount + " 门课程不及格",
                    latestSem + " 有 " + failCount + " 门课程未及格：" + String.join("、", names) + more + "。", metric));
        }

        double gpaLow = num(rules.get("gpa_low"), 2.0);
        if (latestGpa != null && latestGpa < gpaLow) {
            boolean severe = latestGpa < num(rules.get("severe_gpa_low"), 1.5);
            candidates.add(new WarningCandidate("gpa_low", severe ? "severe" : "moderate", latestSem, "",
                    "学期绩点偏低",
                    latestSem + " 平均绩点 " + fmtNum(latestGpa) + "，低于 " + fmtNum(gpaLow) + " 的预警线。",
                    new LinkedHashMap<>(metricBase)));
        }
        double gpaDrop = num(rules.get("gpa_drop"), 0.3);
        if (latestGpa != null && prevGpa != null && latestGpa < prevGpa - gpaDrop) {
            double delta = round2(prevGpa - latestGpa);
            boolean severe = delta >= num(rules.get("severe_gpa_drop"), 0.6);
            Map<String, Object> metric = new LinkedHashMap<>(metricBase);
            metric.put("delta", delta);
            candidates.add(new WarningCandidate("gpa_drop", severe ? "severe" : "moderate", latestSem, "",
                    "绩点较上学期下滑",
                    previousSem + " → " + latestSem + "：平均绩点 " + fmtNum(prevGpa) + " → " + fmtNum(latestGpa)
                            + "，下降 " + fmtNum(delta) + "。", metric));
        }
        return candidates;
    }

    private static Double avgGpa(List<Grade> grades) {
        List<Float> vals = new ArrayList<>();
        for (Grade g : grades) {
            if (g.getGpa() != null) {
                vals.add(g.getGpa());
            }
        }
        if (vals.isEmpty()) {
            return null;
        }
        double sum = vals.stream().mapToDouble(Float::doubleValue).sum();
        return round2(sum / vals.size());
    }

    public String latestSemesterForStudent(int studentId, String semester) {
        List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>()
                .select(Grade::getSemester).eq(Grade::getStudentId, studentId));
        TreeSet<String> sems = new TreeSet<>();
        for (Grade g : grades) {
            if (g.getSemester() != null && !g.getSemester().isEmpty()) {
                sems.add(g.getSemester());
            }
        }
        if (sems.isEmpty()) {
            return null;
        }
        if (semester != null && sems.contains(semester)) {
            return semester;
        }
        return sems.last();
    }

    public int[] upsertCandidates(int studentId, List<WarningCandidate> candidates, String semester,
                                  LocalDateTime now) {
        if (now == null) {
            now = LocalDateTime.now();
        }
        int created = 0;
        int updated = 0;
        int dismissed = 0;
        Set<String> keys = new HashSet<>();
        String targetSemester = semester != null ? semester
                : (candidates.isEmpty() ? null : candidates.get(0).semester());
        for (WarningCandidate c : candidates) {
            keys.add(c.ruleCode() + "|" + c.semester() + "|" + c.courseName());
            AcademicWarning w = warningMapper.selectOne(new LambdaQueryWrapper<AcademicWarning>()
                    .eq(AcademicWarning::getStudentId, studentId)
                    .eq(AcademicWarning::getRuleCode, c.ruleCode())
                    .eq(AcademicWarning::getSemester, c.semester())
                    .eq(AcademicWarning::getCourseName, c.courseName() == null ? "" : c.courseName())
                    .last("LIMIT 1"));
            String metricJson;
            try {
                metricJson = objectMapper.writeValueAsString(c.metric());
            } catch (Exception e) {
                metricJson = "{}";
            }
            if (w != null) {
                boolean escalated = ("pending".equals(w.getStatus()) || "following".equals(w.getStatus()))
                        && SEVERITY_RANK.getOrDefault(c.severity(), 0) > SEVERITY_RANK.getOrDefault(w.getSeverity(), 0);
                w.setTitle(c.title());
                w.setDetail(c.detail());
                w.setMetricJson(metricJson);
                w.setLastEvaluatedAt(now);
                if (escalated) {
                    w.setSeverity(c.severity());
                    w.setNotifiedAt(null);
                }
                warningMapper.updateById(w);
                updated++;
            } else {
                AcademicWarning nw = new AcademicWarning();
                nw.setStudentId(studentId);
                nw.setRuleCode(c.ruleCode());
                nw.setSeverity(c.severity());
                nw.setStatus("pending");
                nw.setSemester(c.semester());
                nw.setCourseName(c.courseName());
                nw.setFirstDetectedAt(now);
                nw.setTitle(c.title());
                nw.setDetail(c.detail());
                nw.setMetricJson(metricJson);
                nw.setLastEvaluatedAt(now);
                warningMapper.insert(nw);
                created++;
            }
        }
        if (targetSemester != null) {
            List<AcademicWarning> stale = warningMapper.selectList(new LambdaQueryWrapper<AcademicWarning>()
                    .eq(AcademicWarning::getStudentId, studentId)
                    .eq(AcademicWarning::getStatus, "pending")
                    .eq(AcademicWarning::getSemester, targetSemester));
            for (AcademicWarning w : stale) {
                String key = w.getRuleCode() + "|" + w.getSemester() + "|" + (w.getCourseName() == null ? "" : w.getCourseName());
                if (!keys.contains(key)) {
                    w.setStatus("dismissed");
                    w.setClosedAt(now);
                    w.setResolutionNote("指标已恢复，系统自动关闭");
                    warningMapper.updateById(w);
                    dismissed++;
                }
            }
        }
        return new int[]{created, updated, dismissed};
    }

    public Map<String, Object> scan(List<Integer> studentIds, Integer classId, String semester) {
        LambdaQueryWrapper<User> q = new LambdaQueryWrapper<User>().eq(User::getRole, "STUDENT");
        if (studentIds != null && !studentIds.isEmpty()) {
            q.in(User::getId, studentIds);
        } else if (classId != null && classId != 0) {
            q.eq(User::getClassGroupId, classId);
        } else {
            // 没有指定范围：扫描所有有成绩的学生
            Set<Integer> gradeStudentIds = new HashSet<>();
            for (Grade g : gradeMapper.selectList(new LambdaQueryWrapper<Grade>().select(Grade::getStudentId))) {
                if (g.getStudentId() != null) {
                    gradeStudentIds.add(g.getStudentId());
                }
            }
            if (gradeStudentIds.isEmpty()) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("students", 0);
                out.put("created", 0);
                out.put("updated", 0);
                out.put("dismissed", 0);
                out.put("notified", 0);
                return out;
            }
            q.in(User::getId, gradeStudentIds);
        }
        List<User> students = userMapper.selectList(q);
        int created = 0;
        int updated = 0;
        int dismissed = 0;
        int notified = 0;
        List<AcademicWarning> touched = new ArrayList<>();
        Set<Integer> touchedIds = new HashSet<>();
        for (User student : students) {
            String sem = semester != null && !semester.isBlank() ? semester : latestSemesterForStudent(student.getId(), null);
            List<WarningCandidate> candidates = evaluateStudent(student.getId(), semester);
            int[] stat = upsertCandidates(student.getId(), candidates, sem, null);
            created += stat[0];
            updated += stat[1];
            dismissed += stat[2];
            if (stat[0] > 0 || stat[1] > 0) {
                for (AcademicWarning w : warningMapper.selectList(new LambdaQueryWrapper<AcademicWarning>()
                        .eq(AcademicWarning::getStudentId, student.getId())
                        .in(AcademicWarning::getStatus, List.of("pending", "following"))
                        .isNull(AcademicWarning::getNotifiedAt))) {
                    if (touchedIds.add(w.getId())) {
                        touched.add(w);
                    }
                }
            }
        }
        for (AcademicWarning w : touched) {
            if (notifyWarning(w, null)) {
                notified++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("students", students.size());
        out.put("created", created);
        out.put("updated", updated);
        out.put("dismissed", dismissed);
        out.put("notified", notified);
        return out;
    }

    public boolean notifyWarning(AcademicWarning warning, User studentOrNull) {
        User student = studentOrNull != null ? studentOrNull : userMapper.selectById(warning.getStudentId());
        if (student == null) {
            return false;
        }
        String severity = SEVERITY_LABELS.getOrDefault(warning.getSeverity(), warning.getSeverity());
        String content = (warning.getDetail() != null && !warning.getDetail().isEmpty() ? warning.getDetail() : warning.getTitle())
                + "（" + severity + "）请到成绩分析查看并制定提升计划。";
        notificationService.sendNotification(student.getId(), "学业预警：" + warning.getTitle(), content,
                NotificationService.TYPE_SYSTEM, STUDENT_LINK, warning.getId(), null, NotificationService.LEVEL_NORMAL);
        if (student.getTutorId() != null) {
            User tutor = userMapper.selectById(student.getTutorId());
            if (tutor != null && "ADMIN".equalsIgnoreCase(tutor.getRole())) {
                notificationService.sendNotification(tutor.getId(),
                        "学业预警：" + student.getName() + " · " + warning.getTitle(),
                        student.getName() + "（" + student.getUsername() + "）触发" + severity + "学业预警："
                                + (warning.getDetail() != null && !warning.getDetail().isEmpty() ? warning.getDetail() : warning.getTitle()),
                        NotificationService.TYPE_SYSTEM, ADMIN_LINK, warning.getId(), null, NotificationService.LEVEL_NORMAL);
            }
        }
        warning.setNotifiedAt(LocalDateTime.now());
        warningMapper.updateById(warning);
        return true;
    }

    public int createFollowUpTask(AcademicWarning warning, int adminId) {
        User student = userMapper.selectById(warning.getStudentId());
        TeacherTask task = teacherTaskService.createTask(adminId,
                "学业帮扶：" + (student != null ? student.getName() : warning.getStudentId()) + " · " + warning.getTitle(),
                warning.getDetail(), warning.getStudentId(), LocalDate.now().plusDays(3),
                "alert", warning.getId(), "academic_" + warning.getRuleCode(),
                "severe".equals(warning.getSeverity()) ? "high" : "mid", null);
        warning.setTeacherTaskId(task.getId());
        warningMapper.updateById(warning);
        return task.getId();
    }

    public Map<String, Object> serializeWarning(AcademicWarning w, User student) {
        Object metric = new LinkedHashMap<>();
        if (w.getMetricJson() != null && !w.getMetricJson().isBlank()) {
            try {
                metric = objectMapper.readValue(w.getMetricJson(), Object.class);
            } catch (Exception e) {
                metric = new LinkedHashMap<>();
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", w.getId());
        m.put("student_id", w.getStudentId());
        m.put("student_name", student != null && student.getName() != null ? student.getName() : "");
        m.put("student_no", student != null && student.getUsername() != null ? student.getUsername() : "");
        m.put("class_name", student != null && student.getClassName() != null ? student.getClassName() : "");
        m.put("rule_code", w.getRuleCode());
        m.put("rule_label", RULE_LABELS.getOrDefault(w.getRuleCode(), w.getRuleCode()));
        m.put("severity", w.getSeverity());
        m.put("severity_label", SEVERITY_LABELS.getOrDefault(w.getSeverity(), w.getSeverity()));
        m.put("status", w.getStatus());
        m.put("status_label", STATUS_LABELS.getOrDefault(w.getStatus(), w.getStatus()));
        m.put("semester", w.getSemester());
        m.put("course_name", w.getCourseName());
        m.put("title", w.getTitle());
        m.put("detail", w.getDetail());
        m.put("metric", metric);
        m.put("first_detected_at", w.getFirstDetectedAt() == null ? "" : w.getFirstDetectedAt().toString());
        m.put("last_evaluated_at", w.getLastEvaluatedAt() == null ? "" : w.getLastEvaluatedAt().toString());
        m.put("notified_at", w.getNotifiedAt() == null ? null : w.getNotifiedAt().toString());
        m.put("student_ack_at", w.getStudentAckAt() == null ? null : w.getStudentAckAt().toString());
        m.put("closed_at", w.getClosedAt() == null ? null : w.getClosedAt().toString());
        m.put("closed_by", w.getClosedBy());
        m.put("teacher_task_id", w.getTeacherTaskId());
        m.put("care_event_id", w.getCareEventId());
        m.put("resolution_note", w.getResolutionNote());
        return m;
    }

    public Map<String, Object> listWarnings(Integer studentId, String status, String severity, String semester,
                                            Integer classId, String keyword, int page, int pageSize) {
        // 先按条件取预警，再在内存里与学生表关联（与 Python join 语义一致；数据量可控）
        LambdaQueryWrapper<AcademicWarning> q = new LambdaQueryWrapper<>();
        if (studentId != null) {
            q.eq(AcademicWarning::getStudentId, studentId);
        }
        if (status != null && !status.isBlank()) {
            q.eq(AcademicWarning::getStatus, status);
        }
        if (severity != null && !severity.isBlank()) {
            q.eq(AcademicWarning::getSeverity, severity);
        }
        if (semester != null && !semester.isBlank()) {
            q.eq(AcademicWarning::getSemester, semester);
        }
        if (classId != null && classId != 0) {
            List<Integer> ids = userMapper.selectList(new LambdaQueryWrapper<User>()
                    .eq(User::getClassGroupId, classId)).stream().map(User::getId).toList();
            if (ids.isEmpty()) {
                Map<String, Object> empty = new LinkedHashMap<>();
                empty.put("items", List.of());
                empty.put("total", 0);
                return empty;
            }
            q.in(AcademicWarning::getStudentId, ids);
        }
        List<AcademicWarning> all = warningMapper.selectList(q.orderByDesc(AcademicWarning::getFirstDetectedAt)
                .orderByDesc(AcademicWarning::getId));
        Map<Integer, User> userMap = new HashMap<>();
        List<Integer> userIds = all.stream().map(AcademicWarning::getStudentId).distinct().toList();
        if (!userIds.isEmpty()) {
            for (User u : userMapper.selectBatchIds(userIds)) {
                userMap.put(u.getId(), u);
            }
        }
        List<AcademicWarning> filtered = new ArrayList<>();
        String kw = keyword == null ? "" : keyword.trim();
        for (AcademicWarning w : all) {
            User stu = userMap.get(w.getStudentId());
            if (!kw.isEmpty()) {
                String name = stu == null || stu.getName() == null ? "" : stu.getName();
                String uname = stu == null || stu.getUsername() == null ? "" : stu.getUsername();
                String course = w.getCourseName() == null ? "" : w.getCourseName();
                String title = w.getTitle() == null ? "" : w.getTitle();
                if (!name.contains(kw) && !uname.contains(kw) && !course.contains(kw) && !title.contains(kw)) {
                    continue;
                }
            }
            filtered.add(w);
        }
        int total = filtered.size();
        int from = Math.min((page - 1) * pageSize, total);
        int to = Math.min(from + pageSize, total);
        List<Map<String, Object>> items = new ArrayList<>();
        for (AcademicWarning w : filtered.subList(from, to)) {
            items.add(serializeWarning(w, userMap.get(w.getStudentId())));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        return out;
    }

    public Map<String, Object> summary() {
        QueryWrapperHolder holder = groupCounts();
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        for (String k : new String[]{"pending", "following", "closed", "dismissed"}) {
            byStatus.put(k, 0);
        }
        Map<String, Integer> bySeverity = new LinkedHashMap<>();
        for (String k : new String[]{"mild", "moderate", "severe"}) {
            bySeverity.put(k, 0);
        }
        for (Map<String, Object> row : holder.rows) {
            String status = String.valueOf(row.get("status"));
            String severity = String.valueOf(row.get("severity"));
            int cnt = ((Number) row.get("cnt")).intValue();
            byStatus.put(status, byStatus.getOrDefault(status, 0) + cnt);
            bySeverity.put(severity, bySeverity.getOrDefault(severity, 0) + cnt);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", byStatus.values().stream().mapToInt(Integer::intValue).sum());
        out.put("pending", byStatus.getOrDefault("pending", 0));
        out.put("following", byStatus.getOrDefault("following", 0));
        out.put("closed", byStatus.getOrDefault("closed", 0));
        out.put("dismissed", byStatus.getOrDefault("dismissed", 0));
        out.put("severe", bySeverity.getOrDefault("severe", 0));
        out.put("moderate", bySeverity.getOrDefault("moderate", 0));
        out.put("mild", bySeverity.getOrDefault("mild", 0));
        out.put("by_status", byStatus);
        out.put("by_severity", bySeverity);
        return out;
    }

    private record QueryWrapperHolder(List<Map<String, Object>> rows) {
    }

    private QueryWrapperHolder groupCounts() {
        com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AcademicWarning> qw =
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<>();
        qw.select("status", "severity", "COUNT(id) AS cnt").groupBy("status", "severity");
        return new QueryWrapperHolder(warningMapper.selectMaps(qw));
    }

    // ==================== 接口层所需的写操作 ====================

    public java.util.List<Map<String, Object>> studentWarnings(int studentId, String status) {
        Map<String, Object> res = listWarnings(studentId, null, null, null, null, null, 1, 200);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) res.get("items");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            String st = String.valueOf(row.get("status"));
            if ("active".equals(status)) {
                if ("pending".equals(st) || "following".equals(st)) {
                    out.add(row);
                }
            } else if ("all".equals(status) || st.equals(status)) {
                out.add(row);
            }
        }
        return out;
    }

    public Map<String, Object> ackWarning(int warningId, long studentId) {
        AcademicWarning w = warningMapper.selectById(warningId);
        if (w == null || w.getStudentId() == null || w.getStudentId().longValue() != studentId) {
            throw com.mian02.campus.common.exception.BizException.notFound("预警不存在");
        }
        w.setStudentAckAt(LocalDateTime.now());
        warningMapper.updateById(w);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("student_ack_at", w.getStudentAckAt().toString());
        return out;
    }

    public Map<String, Object> patchWarning(int warningId, String status, String severity, String note, int adminId) {
        AcademicWarning w = warningMapper.selectById(warningId);
        if (w == null) {
            throw com.mian02.campus.common.exception.BizException.notFound("预警不存在");
        }
        if (status != null) {
            if (!Set.of("pending", "following", "closed", "dismissed").contains(status)) {
                throw com.mian02.campus.common.exception.BizException.badRequest("状态不合法");
            }
            w.setStatus(status);
            if ("closed".equals(status)) {
                w.setClosedAt(LocalDateTime.now());
                w.setClosedBy(adminId);
            } else if ("pending".equals(status) || "following".equals(status)) {
                w.setClosedAt(null);
                w.setClosedBy(null);
            }
        }
        if (severity != null) {
            if (!Set.of("mild", "moderate", "severe").contains(severity)) {
                throw com.mian02.campus.common.exception.BizException.badRequest("等级不合法");
            }
            w.setSeverity(severity);
        }
        if (note != null) {
            w.setResolutionNote(note);
        }
        warningMapper.updateById(w);
        return serializeWarning(warningMapper.selectById(warningId), userMapper.selectById(w.getStudentId()));
    }

    public Map<String, Object> resendNotify(int warningId) {
        AcademicWarning w = warningMapper.selectById(warningId);
        if (w == null) {
            throw com.mian02.campus.common.exception.BizException.notFound("预警不存在");
        }
        w.setNotifiedAt(null);
        warningMapper.updateById(w);
        notifyWarning(warningMapper.selectById(warningId), null);
        return Map.of("ok", true);
    }

    public Map<String, Object> createTaskForWarning(int warningId, int adminId) {
        AcademicWarning w = warningMapper.selectById(warningId);
        if (w == null) {
            throw com.mian02.campus.common.exception.BizException.notFound("预警不存在");
        }
        int taskId = createFollowUpTask(w, adminId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("task_id", taskId);
        return out;
    }

    // ==================== 公共小工具 ====================

    private SystemSetting setting(String key) {
        return settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, key).last("LIMIT 1"));
    }

    private static double num(Object o, double dft) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(o));
        } catch (Exception e) {
            return dft;
        }
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static String fmtNum(Double v) {
        if (v == null) {
            return "null";
        }
        if (v == Math.rint(v)) {
            return String.valueOf(v.longValue());
        }
        return String.valueOf(v);
    }
}
