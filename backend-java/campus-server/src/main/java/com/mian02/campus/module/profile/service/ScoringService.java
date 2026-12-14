package com.mian02.campus.module.profile.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.academic.mapper.GradeMapper;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.mapper.GrowthRecordMapper;
import com.mian02.campus.module.message.entity.Conversation;
import com.mian02.campus.module.message.mapper.ConversationMapper;
import com.mian02.campus.module.user.entity.StudentProfileSnapshot;
import com.mian02.campus.module.user.mapper.StudentProfileSnapshotMapper;
import com.mian02.campus.module.service.entity.LeaveRequest;
import com.mian02.campus.module.service.mapper.LeaveRequestMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 学生成长雷达 / 画像评分计算（1:1 复刻 Python app/services/scoring.py）。
 * 注意：MySQL ENUM 列存大写枚举名（HONOR/COMPETITION/...），比较前统一转小写。
 */
@Service
@RequiredArgsConstructor
public class ScoringService {

    private final GrowthRecordMapper growthRecordMapper;
    private final GradeMapper gradeMapper;
    private final UserMapper userMapper;
    private final StudentProfileSnapshotMapper snapshotMapper;
    private final LeaveRequestMapper leaveRequestMapper;
    private final AIDialogSummaryMapper crisisMapper;
    private final ConversationMapper conversationMapper;
    private final ObjectMapper objectMapper;

    // ==================== 雷达分 ====================

    public double calcRadarScore(int studentId, User userOrNull) {
        User user = userOrNull != null ? userOrNull : userMapper.selectById(studentId);
        List<GrowthRecord> records = growthRecordMapper.selectList(
                new LambdaQueryWrapper<GrowthRecord>().eq(GrowthRecord::getStudentId, studentId));
        SkillsInfo info = parseSkills(user);
        Map<String, Integer> counts = typeCounts(records);
        Map<String, Integer> scores = dimensionScores(records.size(), info, counts);
        double total = scores.values().stream().mapToInt(Integer::intValue).sum() / 5.0;
        return round1(total);
    }

    public List<Map<String, Object>> getRadarDimensions(int studentId, User userOrNull) {
        User user = userOrNull != null ? userOrNull : userMapper.selectById(studentId);
        List<GrowthRecord> records = growthRecordMapper.selectList(
                new LambdaQueryWrapper<GrowthRecord>().eq(GrowthRecord::getStudentId, studentId));
        SkillsInfo info = parseSkills(user);
        Map<String, Integer> counts = typeCounts(records);
        Map<String, Integer> scores = dimensionScores(records.size(), info, counts);
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(dim("学术素养", scores.get("score_academic")));
        out.add(dim("创新能力", scores.get("score_innovation")));
        out.add(dim("实践能力", scores.get("score_practice")));
        out.add(dim("社交素养", scores.get("score_social")));
        out.add(dim("综合素质", scores.get("score_character")));
        return out;
    }

    private static Map<String, Object> dim(String name, int value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("value", value);
        return m;
    }

    public SkillsInfo parseSkills(User user) {
        List<Object> skills = new ArrayList<>();
        List<Object> interests = new ArrayList<>();
        if (user != null && user.getSkillsJson() != null && !user.getSkillsJson().isBlank()) {
            try {
                Map<String, Object> map = objectMapper.readValue(user.getSkillsJson(),
                        new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                        });
                Object s = map.get("skills");
                if (s instanceof List<?> list) {
                    for (Object item : list) {
                        if (item instanceof Map<?, ?> m && m.get("name") != null) {
                            skills.add(String.valueOf(m.get("name")));
                        } else if (item != null) {
                            skills.add(item);
                        }
                    }
                }
                Object i = map.get("interests");
                if (i instanceof List<?> list) {
                    interests.addAll(list);
                }
            } catch (Exception ignored) {
                // 非法 JSON 按空处理（与 Python skills_data 解析失败保护一致）
            }
        }
        return new SkillsInfo(skills, interests);
    }

    public record SkillsInfo(List<Object> skills, List<Object> interests) {
    }

    private Map<String, Integer> typeCounts(List<GrowthRecord> records) {
        Map<String, Integer> counts = new HashMap<>();
        for (GrowthRecord r : records) {
            String t = r.getType() == null ? "" : r.getType().toLowerCase(Locale.ROOT);
            counts.merge(t, 1, Integer::sum);
        }
        return counts;
    }

    private Map<String, Integer> dimensionScores(int nRecords, SkillsInfo info, Map<String, Integer> counts) {
        int nSkills = info.skills().size();
        int nInterests = info.interests().size();
        Map<String, Integer> scores = new LinkedHashMap<>();
        scores.put("score_practice", Math.min(100, nRecords * 10 + nSkills * 8 + counts.getOrDefault("practice", 0) * 10));
        scores.put("score_innovation", Math.min(100, counts.getOrDefault("competition", 0) * 25 + counts.getOrDefault("achievement", 0) * 30));
        scores.put("score_academic", Math.min(100, counts.getOrDefault("honor", 0) * 15 + counts.getOrDefault("paper", 0) * 30 + nRecords * 3));
        scores.put("score_social", Math.min(100, nInterests * 15 + counts.getOrDefault("practice", 0) * 15));
        scores.put("score_character", Math.min(100, (nRecords + nSkills) * 8));
        return scores;
    }

    // ==================== 同辈对比 / 轨迹 / 风险指标 ====================

    public Map<String, Object> getCohortPercentile(int studentId, String college) {
        Map<String, Object> result = new LinkedHashMap<>();
        User student = userMapper.selectById(studentId);
        if (student == null) {
            return result;
        }
        String targetCollege = (college == null || college.isBlank()) ? student.getCollege() : college;
        LambdaQueryWrapper<User> q = new LambdaQueryWrapper<User>().eq(User::getRole, "STUDENT");
        if (targetCollege != null && !targetCollege.isBlank()) {
            q.eq(User::getCollege, targetCollege);
        }
        List<Integer> cohortIds = userMapper.selectList(q).stream().map(User::getId).toList();
        if (cohortIds.isEmpty() || !cohortIds.contains(studentId)) {
            return result;
        }
        StudentProfileSnapshot latest = snapshotMapper.selectOne(new LambdaQueryWrapper<StudentProfileSnapshot>()
                .eq(StudentProfileSnapshot::getStudentId, studentId)
                .orderByDesc(StudentProfileSnapshot::getSnapshotDate)
                .last("LIMIT 1"));
        if (latest == null) {
            result.put("overall", 50);
            result.put("academic", 50);
            result.put("practice", 50);
            return result;
        }
        applyPercentile(result, "academic", latest.getAcademicScore(), cohortIds, latest.getSnapshotDate(), "academic_score");
        applyPercentile(result, "psychological_risk", latest.getPsychologicalRisk(), cohortIds, latest.getSnapshotDate(), "psychological_risk");
        applyPercentile(result, "engagement", latest.getEngagementScore(), cohortIds, latest.getSnapshotDate(), "engagement_score");
        applyPercentile(result, "growth", latest.getGrowthScore(), cohortIds, latest.getSnapshotDate(), "growth_score");
        applyPercentile(result, "overall_risk", latest.getOverallRisk(), cohortIds, latest.getSnapshotDate(), "overall_risk");
        return result;
    }

    private void applyPercentile(Map<String, Object> result, String key, Float studentVal,
                                 List<Integer> cohortIds, LocalDate date, String column) {
        // 使用 QueryWrapper 指定列做同日期同辈对比
        com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<StudentProfileSnapshot> qw =
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<>();
        qw.select(column).in("student_id", cohortIds).eq("snapshot_date", date);
        List<Map<String, Object>> rows = snapshotMapper.selectMaps(qw);
        List<Double> values = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object v = row.get(column);
            if (v instanceof Number num) {
                values.add(num.doubleValue());
            }
        }
        if (values.isEmpty() || studentVal == null) {
            return;
        }
        long below = values.stream().filter(v -> v <= studentVal.doubleValue()).count();
        double pct = round1(below * 100.0 / values.size());
        result.put(key, pct);
    }

    public Map<String, Object> getTrajectory(int studentId) {
        LocalDate cutoff = LocalDate.now().minusWeeks(12);
        List<StudentProfileSnapshot> snapshots = snapshotMapper.selectList(new LambdaQueryWrapper<StudentProfileSnapshot>()
                .eq(StudentProfileSnapshot::getStudentId, studentId)
                .ge(StudentProfileSnapshot::getSnapshotDate, cutoff)
                .orderByAsc(StudentProfileSnapshot::getSnapshotDate));
        Map<String, Object> out = new LinkedHashMap<>();
        if (snapshots.size() < 2) {
            out.put("academic", 0);
            out.put("psychological_risk", 0);
            out.put("engagement", 0);
            out.put("growth", 0);
            out.put("overall_risk", 0);
            return out;
        }
        StudentProfileSnapshot first = snapshots.get(0);
        StudentProfileSnapshot last = snapshots.get(snapshots.size() - 1);
        out.put("academic", round1(last.getAcademicScore() - first.getAcademicScore()));
        out.put("psychological_risk", round1(last.getPsychologicalRisk() - first.getPsychologicalRisk()));
        out.put("engagement", round1(last.getEngagementScore() - first.getEngagementScore()));
        out.put("growth", round1(last.getGrowthScore() - first.getGrowthScore()));
        out.put("overall_risk", round1(last.getOverallRisk() - first.getOverallRisk()));
        return out;
    }

    public List<Map<String, Object>> getRiskIndicators(int studentId) {
        List<Map<String, Object>> indicators = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDate today = LocalDate.now();

        List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>()
                .eq(Grade::getStudentId, studentId).orderByDesc(Grade::getSemester));
        if (!grades.isEmpty()) {
            Map<String, List<Float>> semesters = new LinkedHashMap<>();
            for (Grade g : grades) {
                if (g.getSemester() != null && g.getGpa() != null) {
                    semesters.computeIfAbsent(g.getSemester(), k -> new ArrayList<>()).add(g.getGpa());
                }
            }
            if (semesters.size() >= 2) {
                List<Float> avgs = new ArrayList<>();
                for (List<Float> gpas : semesters.values()) {
                    avgs.add((float) (gpas.stream().mapToDouble(Float::doubleValue).average().orElse(0)));
                }
                float latestAvg = avgs.get(0);
                float prevAvg = avgs.get(1);
                if (latestAvg < prevAvg - 0.3f) {
                    indicators.add(indicator("academic", "high",
                            String.format(Locale.ROOT, "GPA 从 %.2f 降至 %.2f", prevAvg, latestAvg)));
                }
            }
        }

        Long leaves90 = leaveRequestMapper.selectCount(new LambdaQueryWrapper<LeaveRequest>()
                .eq(LeaveRequest::getStudentId, studentId)
                .ge(LeaveRequest::getCreatedAt, now.minusDays(90)));
        if (leaves90 != null && leaves90 >= 5) {
            indicators.add(indicator("behavior", "medium", "近 90 天请假 " + leaves90 + " 次，频率偏高"));
        }

        AIDialogSummary latestCrisis = crisisMapper.selectOne(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getStudentId, studentId)
                .orderByDesc(AIDialogSummary::getCreatedAt).last("LIMIT 1"));
        if (latestCrisis != null && !Boolean.TRUE.equals(latestCrisis.getResolved())) {
            String level = lower(latestCrisis.getLevel());
            if ("severe".equals(level) || "moderate".equals(level)) {
                indicators.add(indicator("psychology", "high", "未解决的 " + level + " 级危机预警"));
            }
        }

        Conversation lastConv = conversationMapper.selectOne(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getUserId, studentId)
                .orderByDesc(Conversation::getUpdatedAt).last("LIMIT 1"));
        if (lastConv != null && lastConv.getUpdatedAt() != null) {
            long inactive = Duration.between(lastConv.getUpdatedAt(), now).toDays();
            if (inactive > 14) {
                indicators.add(indicator("engagement", "medium", "已 " + inactive + " 天无对话交互"));
            }
        }

        Long growth90 = growthRecordMapper.selectCount(new LambdaQueryWrapper<GrowthRecord>()
                .eq(GrowthRecord::getStudentId, studentId)
                .ge(GrowthRecord::getDate, today.minusDays(90)));
        if (growth90 == null || growth90 == 0) {
            indicators.add(indicator("growth", "low", "近 90 天无新增成长记录"));
        }
        return indicators;
    }

    private static Map<String, Object> indicator(String dimension, String severity, String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dimension", dimension);
        m.put("severity", severity);
        m.put("detail", detail);
        return m;
    }

    public static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    public static String lower(String enumName) {
        return enumName == null ? null : enumName.toLowerCase(Locale.ROOT);
    }
}
