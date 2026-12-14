package com.mian02.campus.module.academic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.academic.mapper.GradeMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 成绩分析（复刻 Python app/api/grade_analysis.py 的 2 个端点） */
@Service
@RequiredArgsConstructor
public class GradeAnalysisService {

    private final GradeMapper gradeMapper;
    private final UserMapper userMapper;

    public Map<String, Object> analyzeStudent(int studentId, AuthenticatedUser user) {
        if ("student".equalsIgnoreCase(user.role()) && user.id() != studentId) {
            throw BizException.forbidden("无权访问他人成绩");
        }
        List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>().eq(Grade::getStudentId, studentId));
        if (grades.isEmpty()) {
            Map<String, Object> stats = new LinkedHashMap<>();
            stats.put("total_courses", 0);
            stats.put("total_credits", 0.0);
            stats.put("avg_score", 0.0);
            stats.put("avg_gpa", 0.0);
            stats.put("highest_gpa", 0.0);
            stats.put("lowest_gpa", 0.0);
            stats.put("pass_rate", 0.0);
            stats.put("gpa_rank", 0);
            stats.put("total_students", 0);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("stats", stats);
            out.put("semester_gpa", List.of());
            out.put("course_type_stats", List.of());
            out.put("score_distribution", List.of());
            out.put("top_courses", List.of());
            out.put("weak_courses", List.of());
            return out;
        }
        int totalCourses = grades.size();
        double totalCredits = 0;
        List<Float> scores = new ArrayList<>();
        List<Float> gpas = new ArrayList<>();
        for (Grade g : grades) {
            totalCredits += g.getCredit() == null ? 0 : g.getCredit();
            if (g.getScore() != null) {
                scores.add(g.getScore());
            }
            if (g.getGpa() != null) {
                gpas.add(g.getGpa());
            }
        }
        double avgScore = scores.isEmpty() ? 0 : scores.stream().mapToDouble(Float::doubleValue).sum() / scores.size();
        double avgGpa = gpas.isEmpty() ? 0 : gpas.stream().mapToDouble(Float::doubleValue).sum() / gpas.size();
        double highestGpa = gpas.isEmpty() ? 0 : gpas.stream().mapToDouble(Float::doubleValue).max().orElse(0);
        double lowestGpa = gpas.isEmpty() ? 0 : gpas.stream().mapToDouble(Float::doubleValue).min().orElse(0);
        long passCount = scores.stream().filter(s -> s >= 60).count();
        double passRate = scores.isEmpty() ? 0 : passCount * 100.0 / scores.size();

        int gpaRank = 0;
        int totalStudents = 0;
        if (!gpas.isEmpty()) {
            QueryWrapper<Grade> qw = new QueryWrapper<>();
            qw.select("student_id", "AVG(gpa) AS avg_gpa").groupBy("student_id");
            List<Map<String, Object>> rows = gradeMapper.selectMaps(qw);
            List<Map.Entry<Integer, Double>> ranked = new ArrayList<>();
            for (Map<String, Object> r : rows) {
                Object sid = r.get("student_id");
                Object avg = r.get("avg_gpa");
                if (sid != null) {
                    ranked.add(Map.entry(((Number) sid).intValue(), avg instanceof Number n ? n.doubleValue() : 0.0));
                }
            }
            ranked.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
            totalStudents = ranked.size();
            for (int i = 0; i < ranked.size(); i++) {
                if (ranked.get(i).getKey() == studentId) {
                    gpaRank = i + 1;
                    break;
                }
            }
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total_courses", totalCourses);
        stats.put("total_credits", Math.round(totalCredits * 10.0) / 10.0);
        stats.put("avg_score", Math.round(avgScore * 10.0) / 10.0);
        stats.put("avg_gpa", Math.round(avgGpa * 100.0) / 100.0);
        stats.put("highest_gpa", Math.round(highestGpa * 100.0) / 100.0);
        stats.put("lowest_gpa", Math.round(lowestGpa * 100.0) / 100.0);
        stats.put("pass_rate", Math.round(passRate * 10.0) / 10.0);
        stats.put("gpa_rank", gpaRank);
        stats.put("total_students", totalStudents);

        // 按学期 GPA
        Map<String, double[]> semStats = new LinkedHashMap<>();
        Map<String, Integer> semCount = new LinkedHashMap<>();
        for (Grade g : grades) {
            String sem = g.getSemester() == null || g.getSemester().isEmpty() ? "未知学期" : g.getSemester();
            double[] arr = semStats.computeIfAbsent(sem, k -> new double[]{0, 0}); // sumGpa, sumCredits
            arr[0] += g.getGpa() == null ? 0 : g.getGpa();
            arr[1] += g.getCredit() == null ? 0 : g.getCredit();
            semCount.merge(sem, 1, Integer::sum);
        }
        List<String> semKeys = new ArrayList<>(semStats.keySet());
        semKeys.sort(Comparator.reverseOrder());
        List<Map<String, Object>> semesterGpa = new ArrayList<>();
        for (String sem : semKeys) {
            int cnt = semCount.get(sem);
            double[] arr = semStats.get(sem);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("semester", sem);
            m.put("gpa", Math.round((cnt > 0 ? arr[0] / cnt : 0) * 100.0) / 100.0);
            m.put("credits", Math.round(arr[1] * 10.0) / 10.0);
            m.put("course_count", cnt);
            semesterGpa.add(m);
        }

        // 按课程类型
        Map<String, double[]> typeStats = new LinkedHashMap<>();
        Map<String, Integer> typeCount = new LinkedHashMap<>();
        for (Grade g : grades) {
            String t = "其他";
            String name = g.getCourseName() == null ? "" : g.getCourseName();
            if (name.contains("必修")) t = "必修";
            else if (name.contains("选修")) t = "选修";
            else if (name.contains("实践")) t = "实践";
            double[] arr = typeStats.computeIfAbsent(t, k -> new double[]{0, 0});
            arr[0] += g.getScore() == null ? 0 : g.getScore();
            arr[1] += g.getGpa() == null ? 0 : g.getGpa();
            typeCount.merge(t, 1, Integer::sum);
        }
        List<Map<String, Object>> courseTypeStats = new ArrayList<>();
        for (Map.Entry<String, double[]> e : typeStats.entrySet()) {
            int cnt = typeCount.get(e.getKey());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", e.getKey());
            m.put("count", cnt);
            m.put("avg_score", Math.round((cnt > 0 ? e.getValue()[0] / cnt : 0) * 10.0) / 10.0);
            m.put("avg_gpa", Math.round((cnt > 0 ? e.getValue()[1] / cnt : 0) * 100.0) / 100.0);
            courseTypeStats.add(m);
        }

        // 成绩分布
        Map<String, Integer> dist = new LinkedHashMap<>();
        for (String k : new String[]{"90-100", "80-89", "70-79", "60-69", "0-59"}) {
            dist.put(k, 0);
        }
        for (Float s : scores) {
            if (s >= 90) dist.merge("90-100", 1, Integer::sum);
            else if (s >= 80) dist.merge("80-89", 1, Integer::sum);
            else if (s >= 70) dist.merge("70-79", 1, Integer::sum);
            else if (s >= 60) dist.merge("60-69", 1, Integer::sum);
            else dist.merge("0-59", 1, Integer::sum);
        }
        List<Map<String, Object>> scoreDistribution = new ArrayList<>();
        for (Map.Entry<String, Integer> e : dist.entrySet()) {
            double pct = scores.isEmpty() ? 0 : e.getValue() * 100.0 / scores.size();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("range", e.getKey());
            m.put("count", e.getValue());
            m.put("percentage", Math.round(pct * 10.0) / 10.0);
            scoreDistribution.add(m);
        }

        // 优秀 / 薄弱课程
        List<Map<String, Object>> top = new ArrayList<>();
        List<Map<String, Object>> weak = new ArrayList<>();
        for (Grade g : grades) {
            // Python: if g.gpa and g.gpa >= 3.5 —— gpa 为 None 或 0.0 都视为假值，排除
            if (g.getGpa() == null || g.getGpa() == 0f) {
                continue;
            }
            if (g.getGpa() >= 3.5) {
                top.add(courseRow(g));
            }
            if (g.getGpa() < 2.5) {
                weak.add(courseRow(g));
            }
        }
        top.sort((a, b) -> Double.compare(((Number) b.get("gpa")).doubleValue(), ((Number) a.get("gpa")).doubleValue()));
        weak.sort((a, b) -> Double.compare(((Number) a.get("gpa")).doubleValue(), ((Number) b.get("gpa")).doubleValue()));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stats", stats);
        out.put("semester_gpa", semesterGpa);
        out.put("course_type_stats", courseTypeStats);
        out.put("score_distribution", scoreDistribution);
        out.put("top_courses", top.size() > 10 ? top.subList(0, 10) : top);
        out.put("weak_courses", weak.size() > 10 ? weak.subList(0, 10) : weak);
        return out;
    }

    private static Map<String, Object> courseRow(Grade g) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("course_name", g.getCourseName() == null || g.getCourseName().isEmpty() ? "未知课程" : g.getCourseName());
        m.put("score", g.getScore());
        m.put("gpa", g.getGpa());
        m.put("semester", g.getSemester());
        return m;
    }

    public Map<String, Object> analyzeClass(int classId, AuthenticatedUser user) {
        if ("student".equalsIgnoreCase(user.role())) {
            throw BizException.forbidden("无权访问");
        }
        List<User> students = userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT").eq(User::getClassGroupId, classId));
        List<Integer> studentIds = students.stream().map(User::getId).toList();
        List<Grade> grades = studentIds.isEmpty() ? List.of()
                : gradeMapper.selectList(new LambdaQueryWrapper<Grade>().in(Grade::getStudentId, studentIds));
        Map<String, Object> out = new LinkedHashMap<>();
        if (grades.isEmpty()) {
            out.put("students", List.of());
            out.put("stats", Map.of());
            return out;
        }
        Map<Integer, List<Grade>> byStudent = new LinkedHashMap<>();
        for (Grade g : grades) {
            byStudent.computeIfAbsent(g.getStudentId(), k -> new ArrayList<>()).add(g);
        }
        Map<Integer, User> userMap = new HashMap<>();
        for (User u : userMapper.selectBatchIds(byStudent.keySet())) {
            userMap.put(u.getId(), u);
        }
        List<Map<String, Object>> studentStats = new ArrayList<>();
        for (Map.Entry<Integer, List<Grade>> e : byStudent.entrySet()) {
            List<Grade> gs = e.getValue();
            double gpaSum = 0;
            int gpaCnt = 0;
            double creditSum = 0;
            for (Grade g : gs) {
                if (g.getGpa() != null) {
                    gpaSum += g.getGpa();
                    gpaCnt++;
                }
                creditSum += g.getCredit() == null ? 0 : g.getCredit();
            }
            User stu = userMap.get(e.getKey());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("student_id", e.getKey());
            m.put("student_name", stu == null ? "未知" : stu.getName());
            m.put("avg_gpa", Math.round((gpaCnt > 0 ? gpaSum / gpaCnt : 0) * 100.0) / 100.0);
            m.put("total_credits", Math.round(creditSum * 10.0) / 10.0);
            m.put("course_count", gs.size());
            studentStats.add(m);
        }
        studentStats.sort((a, b) -> Double.compare(((Number) b.get("avg_gpa")).doubleValue(), ((Number) a.get("avg_gpa")).doubleValue()));
        List<Double> positive = new ArrayList<>();
        for (Map<String, Object> s : studentStats) {
            double v = ((Number) s.get("avg_gpa")).doubleValue();
            if (v > 0) {
                positive.add(v);
            }
        }
        double classAvg = positive.isEmpty() ? 0 : positive.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total_students", studentStats.size());
        stats.put("class_avg_gpa", Math.round(classAvg * 100.0) / 100.0);
        stats.put("highest_gpa", positive.isEmpty() ? 0 : positive.stream().mapToDouble(Double::doubleValue).max().orElse(0));
        stats.put("lowest_gpa", positive.isEmpty() ? 0 : positive.stream().mapToDouble(Double::doubleValue).min().orElse(0));
        out.put("students", studentStats);
        out.put("stats", stats);
        return out;
    }
}
