package com.mian02.campus.module.academic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.academic.entity.ClassGroup;
import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.academic.mapper.ClassGroupMapper;
import com.mian02.campus.module.academic.mapper.GradeMapper;
import com.mian02.campus.module.academic.entity.CurriculumPlan;
import com.mian02.campus.module.academic.entity.CurriculumPlanItem;
import com.mian02.campus.module.academic.mapper.CurriculumPlanItemMapper;
import com.mian02.campus.module.academic.mapper.CurriculumPlanMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 培养方案与学分审计（复刻 Python app/services/credit_audit.py）：
 * 只读成绩，按规范化课程名匹配方案条目；及格才计学分，同一课程取最高分。
 */
@Service
@RequiredArgsConstructor
public class CreditAuditService {

    public static final Map<String, String> COURSE_TYPE_LABELS = Map.of(
            "required", "必修", "elective", "选修", "practice", "实践", "general", "通识", "other", "其他");
    public static final Map<String, String> STATUS_LABELS = Map.of(
            "completed", "已完成", "failed", "未通过", "not_started", "未修读");
    private static final Pattern YEAR_RE = Pattern.compile("(\\d{4})");

    private final CurriculumPlanMapper planMapper;
    private final CurriculumPlanItemMapper itemMapper;
    private final GradeMapper gradeMapper;
    private final ClassGroupMapper classGroupMapper;
    private final UserMapper userMapper;

    public static String normalizeCourseName(String name) {
        String text = (name == null ? "" : name).trim().toLowerCase();
        text = text.replace("（", "(").replace("）", ")").replace("　", "");
        return text.replaceAll("\\s+", "");
    }

    public CurriculumPlan resolveStudentPlan(User student) {
        Integer majorId = student.getMajorId();
        Integer enrollYear = null;
        if (student.getClassGroupId() != null) {
            ClassGroup cg = classGroupMapper.selectById(student.getClassGroupId());
            if (cg != null) {
                majorId = majorId != null ? majorId : cg.getMajorId();
                enrollYear = cg.getGrade();
            }
        }
        if (student.getGrade() != null) {
            Matcher m = YEAR_RE.matcher(student.getGrade());
            if (m.find()) {
                try {
                    enrollYear = Integer.parseInt(m.group(1));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (majorId == null) {
            return null;
        }
        LambdaQueryWrapper<CurriculumPlan> base = new LambdaQueryWrapper<CurriculumPlan>()
                .eq(CurriculumPlan::getMajorId, majorId).eq(CurriculumPlan::getStatus, "published");
        if (enrollYear != null) {
            CurriculumPlan p = planMapper.selectOne(new LambdaQueryWrapper<CurriculumPlan>()
                    .eq(CurriculumPlan::getMajorId, majorId).eq(CurriculumPlan::getStatus, "published")
                    .eq(CurriculumPlan::getEnrollYear, enrollYear)
                    .orderByDesc(CurriculumPlan::getPublishedAt).orderByDesc(CurriculumPlan::getId).last("LIMIT 1"));
            if (p != null) {
                return p;
            }
        }
        return planMapper.selectOne(base.orderByDesc(CurriculumPlan::getPublishedAt)
                .orderByDesc(CurriculumPlan::getId).last("LIMIT 1"));
    }

    public Map<String, Object> buildAudit(User student) {
        CurriculumPlan plan = resolveStudentPlan(student);
        if (plan == null) {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("earned_credits", 0);
            summary.put("required_credits", 0);
            summary.put("missing_credits", 0);
            summary.put("completion_rate", 0);
            summary.put("weighted_gpa", null);
            summary.put("completed_count", 0);
            summary.put("total_count", 0);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("plan", null);
            out.put("items", List.of());
            out.put("missing_items", List.of());
            out.put("extra_courses", List.of());
            out.put("summary", summary);
            out.put("by_type", List.of());
            out.put("by_group", List.of());
            return out;
        }
        List<CurriculumPlanItem> items = itemMapper.selectList(new LambdaQueryWrapper<CurriculumPlanItem>()
                .eq(CurriculumPlanItem::getPlanId, plan.getId())
                .orderByAsc(CurriculumPlanItem::getSortOrder).orderByAsc(CurriculumPlanItem::getId));
        List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>()
                .eq(Grade::getStudentId, student.getId()));
        Map<String, Grade> best = bestGrades(grades);
        Set<String> completedKeys = new LinkedHashSet<>();
        for (Map.Entry<String, Grade> e : best.entrySet()) {
            float score = e.getValue().getScore() == null ? 0 : e.getValue().getScore();
            if (score >= 60) {
                completedKeys.add(e.getKey());
            }
        }
        Set<String> planKeys = new LinkedHashSet<>();
        for (CurriculumPlanItem item : items) {
            planKeys.add(normalizeCourseName(item.getCourseName()));
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        double earnedCredits = 0;
        for (CurriculumPlanItem item : items) {
            String key = normalizeCourseName(item.getCourseName());
            Grade grade = best.get(key);
            boolean passed = completedKeys.contains(key);
            if (passed) {
                earnedCredits += item.getCredit() == null ? 0 : item.getCredit();
            }
            String status = passed ? "completed" : (grade != null ? "failed" : "not_started");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", item.getId());
            row.put("course_code", item.getCourseCode());
            row.put("course_name", item.getCourseName());
            row.put("course_type", item.getCourseType());
            row.put("course_type_label", COURSE_TYPE_LABELS.getOrDefault(item.getCourseType(), item.getCourseType()));
            row.put("requirement_group", item.getRequirementGroup());
            row.put("credit", item.getCredit());
            row.put("suggested_term", item.getSuggestedTerm());
            row.put("is_practice", item.getIsPractice());
            row.put("note", item.getNote());
            row.put("status", status);
            row.put("status_label", STATUS_LABELS.get(status));
            row.put("score", grade != null ? grade.getScore() : null);
            row.put("gpa", grade != null ? grade.getGpa() : null);
            row.put("grade_semester", grade != null ? grade.getSemester() : null);
            rows.add(row);
        }

        List<Map<String, Object>> extra = new ArrayList<>();
        double extraCredits = 0;
        boolean hasPassedExtra = false;
        for (Map.Entry<String, Grade> e : best.entrySet()) {
            if (planKeys.contains(e.getKey())) {
                continue;
            }
            Grade g = e.getValue();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("course_name", g.getCourseName());
            m.put("score", g.getScore());
            m.put("credit", g.getCredit());
            m.put("gpa", g.getGpa());
            m.put("semester", g.getSemester());
            extra.add(m);
            if ((g.getScore() == null ? 0 : g.getScore()) >= 60) {
                extraCredits += g.getCredit() == null ? 0 : g.getCredit();
                hasPassedExtra = true;
            }
        }

        float requiredCredits;
        if (plan.getTotalCredits() != null && plan.getTotalCredits() != 0f) {
            requiredCredits = plan.getTotalCredits();
        } else {
            float sum = 0;
            for (CurriculumPlanItem item : items) {
                sum += item.getCredit() == null ? 0 : item.getCredit();
            }
            requiredCredits = sum;
        }
        double earnedR = round2(earnedCredits);
        double missing = Math.max(0.0, round2(requiredCredits - earnedR));

        Map<String, Object> planMap = new LinkedHashMap<>();
        planMap.put("id", plan.getId());
        planMap.put("major_id", plan.getMajorId());
        planMap.put("enroll_year", plan.getEnrollYear());
        planMap.put("name", plan.getName());
        planMap.put("version", plan.getVersion());
        planMap.put("total_credits", plan.getTotalCredits());
        planMap.put("required_credits", plan.getRequiredCredits());
        planMap.put("elective_credits", plan.getElectiveCredits());
        planMap.put("practice_credits", plan.getPracticeCredits());
        planMap.put("status", plan.getStatus());
        planMap.put("published_at", plan.getPublishedAt() == null ? null : plan.getPublishedAt().toString());

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("earned_credits", earnedR);
        summary.put("required_credits", round2(requiredCredits));
        summary.put("missing_credits", missing);
        summary.put("completion_rate", requiredCredits != 0 ? round1(earnedR / requiredCredits * 100) : 0);
        summary.put("extra_credits", hasPassedExtra ? (Object) round2(extraCredits) : (Object) 0);
        summary.put("weighted_gpa", weightedGpa(best));
        summary.put("completed_count", (int) rows.stream().filter(r -> "completed".equals(r.get("status"))).count());
        summary.put("total_count", rows.size());

        List<Map<String, Object>> missingItems = rows.stream()
                .filter(r -> !"completed".equals(r.get("status"))).toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plan", planMap);
        out.put("items", rows);
        out.put("missing_items", missingItems);
        out.put("extra_courses", extra);
        out.put("summary", summary);
        out.put("by_type", groupProgress(items, completedKeys, "course_type"));
        out.put("by_group", groupProgress(items, completedKeys, "requirement_group"));
        return out;
    }

    private Map<String, Grade> bestGrades(List<Grade> grades) {
        Map<String, Grade> best = new LinkedHashMap<>();
        for (Grade g : grades) {
            String key = normalizeCourseName(g.getCourseName());
            if (key.isEmpty()) {
                continue;
            }
            Grade cur = best.get(key);
            float gs = g.getScore() == null ? 0 : g.getScore();
            float cs = cur == null || cur.getScore() == null ? 0 : cur.getScore();
            if (cur == null || gs > cs) {
                best.put(key, g);
            }
        }
        return best;
    }

    private Double weightedGpa(Map<String, Grade> best) {
        double sum = 0;
        double totalCredit = 0;
        for (Grade g : best.values()) {
            if (g.getGpa() != null && g.getCredit() != null && g.getCredit() > 0) {
                sum += g.getGpa() * g.getCredit();
                totalCredit += g.getCredit();
            }
        }
        if (totalCredit <= 0) {
            return null;
        }
        return round2(sum / totalCredit);
    }

    private List<Map<String, Object>> groupProgress(List<CurriculumPlanItem> items, Set<String> completedKeys, String field) {
        Map<String, Map<String, Object>> groups = new LinkedHashMap<>();
        for (CurriculumPlanItem item : items) {
            String raw = "course_type".equals(field) ? item.getCourseType() : item.getRequirementGroup();
            String label = (raw == null || raw.isEmpty())
                    ? ("requirement_group".equals(field) ? "其他" : "other") : raw;
            Map<String, Object> bucket = groups.computeIfAbsent(label, k -> {
                Map<String, Object> b = new LinkedHashMap<>();
                b.put("key", label);
                b.put("label", label);
                b.put("required_credits", 0.0);
                b.put("earned_credits", 0.0);
                b.put("item_count", 0);
                b.put("completed_count", 0);
                return b;
            });
            double credit = item.getCredit() == null ? 0 : item.getCredit();
            bucket.put("required_credits", ((Double) bucket.get("required_credits")) + credit);
            bucket.put("item_count", ((Integer) bucket.get("item_count")) + 1);
            if (completedKeys.contains(normalizeCourseName(item.getCourseName()))) {
                bucket.put("earned_credits", ((Double) bucket.get("earned_credits")) + credit);
                bucket.put("completed_count", ((Integer) bucket.get("completed_count")) + 1);
            }
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map<String, Object> bucket : groups.values()) {
            double req = round2((Double) bucket.get("required_credits"));
            double earned = round2((Double) bucket.get("earned_credits"));
            bucket.put("required_credits", req);
            bucket.put("earned_credits", earned);
            bucket.put("completion_rate", req != 0 ? round1(earned / req * 100) : 0);
            if ("course_type".equals(field)) {
                bucket.put("label", COURSE_TYPE_LABELS.getOrDefault((String) bucket.get("key"), (String) bucket.get("key")));
            }
            list.add(bucket);
        }
        list.sort((a, b) -> {
            int c = Double.compare((Double) b.get("required_credits"), (Double) a.get("required_credits"));
            if (c != 0) {
                return c;
            }
            return String.valueOf(a.get("label")).compareTo(String.valueOf(b.get("label")));
        });
        return list;
    }

    public List<Map<String, Object>> auditStudents(CurriculumPlan plan) {
        List<ClassGroup> cgs = classGroupMapper.selectList(new LambdaQueryWrapper<ClassGroup>()
                .eq(ClassGroup::getMajorId, plan.getMajorId()).eq(ClassGroup::getGrade, plan.getEnrollYear()));
        List<Integer> cgIds = cgs.stream().map(ClassGroup::getId).toList();
        List<User> students = new ArrayList<>();
        if (!cgIds.isEmpty()) {
            students.addAll(userMapper.selectList(new LambdaQueryWrapper<User>()
                    .eq(User::getRole, "STUDENT").in(User::getClassGroupId, cgIds).orderByAsc(User::getUsername)));
        }
        List<User> extra = userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT").eq(User::getMajorId, plan.getMajorId())
                .like(User::getGrade, String.valueOf(plan.getEnrollYear())).isNull(User::getClassGroupId));
        Set<Integer> seen = new LinkedHashSet<>();
        for (User u : students) {
            seen.add(u.getId());
        }
        for (User u : extra) {
            if (seen.add(u.getId())) {
                students.add(u);
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (User student : students) {
            Map<String, Object> audit = buildAudit(student);
            @SuppressWarnings("unchecked")
            Map<String, Object> auditPlan = (Map<String, Object>) audit.get("plan");
            if (auditPlan == null || !plan.getId().equals(auditPlan.get("id"))) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> summary = (Map<String, Object>) audit.get("summary");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> missingItems = (List<Map<String, Object>>) audit.get("missing_items");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("student_id", student.getId());
            row.put("name", student.getName());
            row.put("username", student.getUsername());
            row.put("class_name", student.getClassName());
            row.putAll(summary);
            row.put("missing_count", missingItems.size());
            rows.add(row);
        }
        return rows;
    }

    public static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    public static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
