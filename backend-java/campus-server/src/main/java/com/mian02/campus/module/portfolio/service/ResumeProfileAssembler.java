package com.mian02.campus.module.portfolio.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.academic.entity.ClassGroup;
import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.academic.entity.Major;
import com.mian02.campus.module.academic.mapper.ClassGroupMapper;
import com.mian02.campus.module.academic.mapper.GradeMapper;
import com.mian02.campus.module.academic.mapper.MajorMapper;
import com.mian02.campus.module.growth.entity.Certificate;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.entity.StudentProject;
import com.mian02.campus.module.growth.mapper.CertificateMapper;
import com.mian02.campus.module.growth.mapper.GrowthRecordMapper;
import com.mian02.campus.module.growth.mapper.StudentProjectMapper;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 简历档案快照装配（复刻 Python resume_export.collect_profile）：
 * 把散落在各表的档案收成一份扁平快照，后续匹配/排版全部基于它。
 */
@Service
@RequiredArgsConstructor
public class ResumeProfileAssembler {

    private static final int RECORD_LIMIT = 12;
    private static final int TOP_COURSE_LIMIT = 8;
    private static final int SKILL_LIMIT = 24;

    private final StudentProjectMapper projectMapper;
    private final CertificateMapper certificateMapper;
    private final GrowthRecordMapper recordMapper;
    private final GradeMapper gradeMapper;
    private final ClassGroupMapper classGroupMapper;
    private final MajorMapper majorMapper;
    private final ObjectMapper objectMapper;

    public ResumeProfile collect(User user) {
        int sid = user.getId();
        List<StudentProject> projects = projectMapper.selectList(new LambdaQueryWrapper<StudentProject>()
                .eq(StudentProject::getStudentId, sid)
                .orderByDesc(StudentProject::getStartDate));
        List<Certificate> certs = certificateMapper.selectList(new LambdaQueryWrapper<Certificate>()
                .eq(Certificate::getStudentId, sid)
                .orderByDesc(Certificate::getDate));
        List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>()
                .eq(Grade::getStudentId, sid));
        List<GrowthRecord> records = recordMapper.selectList(new LambdaQueryWrapper<GrowthRecord>()
                .eq(GrowthRecord::getStudentId, sid)
                .orderByDesc(GrowthRecord::getDate)
                .last("LIMIT " + RECORD_LIMIT));

        String majorName = null;
        Integer gradeYear = null;
        if (user.getClassGroupId() != null) {
            ClassGroup grp = classGroupMapper.selectById(user.getClassGroupId());
            if (grp != null) {
                gradeYear = grp.getGrade();
                Major major = grp.getMajorId() == null ? null : majorMapper.selectById(grp.getMajorId());
                majorName = major == null ? null : major.getName();
            }
        }

        int gradeCount = grades.size();
        double sumScore = 0;
        double sumCredit = 0;
        double sumGpaCredit = 0;
        int passCount = 0;
        for (Grade g : grades) {
            double score = g.getScore() == null ? 0 : g.getScore().doubleValue();
            double credit = g.getCredit() == null ? 0 : g.getCredit().doubleValue();
            double gpa = g.getGpa() == null ? 0 : g.getGpa().doubleValue();
            sumScore += score;
            sumCredit += credit;
            sumGpaCredit += gpa * credit;
            if (score >= 60) {
                passCount++;
            }
        }
        double avgScore = gradeCount == 0 ? 0.0 : ResumeNumbers.round(sumScore / gradeCount, 1);
        double credits = gradeCount == 0 ? 0.0 : ResumeNumbers.round(sumCredit, 1);
        double gpa = gradeCount == 0 ? 0.0
                : ResumeNumbers.round(sumGpaCredit / Math.max(credits, 0.01), 2);
        double passRate = gradeCount == 0 ? 0.0
                : ResumeNumbers.round(passCount * 1.0 / gradeCount * 100, 1);

        List<Grade> sortedGrades = new ArrayList<>(grades);
        sortedGrades.sort(Comparator.comparing((Grade g) -> g.getScore() == null ? 0f : g.getScore()).reversed());
        List<ResumeProfile.Course> topCourses = new ArrayList<>();
        for (Grade g : sortedGrades) {
            if (topCourses.size() >= TOP_COURSE_LIMIT) {
                break;
            }
            topCourses.add(new ResumeProfile.Course(
                    g.getCourseName() == null ? "" : g.getCourseName(),
                    g.getScore() == null ? 0 : g.getScore().doubleValue(),
                    g.getCredit() == null ? 0 : g.getCredit().doubleValue()));
        }

        // 技能：学生手填技能 + 技术栈分词 + 高分课程名（课程名也能证明技能面）
        List<String> skills = new ArrayList<>();
        for (String label : manualSkills(user.getSkillsJson())) {
            if (!label.isEmpty()) {
                skills.add(label);
            }
        }
        for (StudentProject p : projects) {
            skills.addAll(ResumeCatalog.splitTokens(p.getTechStack()));
        }
        for (int i = 0; i < Math.min(4, topCourses.size()); i++) {
            String cname = topCourses.get(i).name().strip();
            if (cname.length() <= 12) {
                skills.add(cname);
            }
        }
        Set<String> seen = new LinkedHashSet<>();
        List<String> uniqSkills = new ArrayList<>();
        for (String s : skills) {
            if (seen.add(s.toLowerCase(Locale.ROOT))) {
                uniqSkills.add(s);
            }
        }
        if (uniqSkills.size() > SKILL_LIMIT) {
            uniqSkills = new ArrayList<>(uniqSkills.subList(0, SKILL_LIMIT));
        }

        String name = firstNonEmpty(user.getName(), user.getUsername(), "");
        return new ResumeProfile(
                user,
                name,
                nullToEmpty(user.getUsername()),
                nullToEmpty(user.getGender()),
                nullToEmpty(user.getPhone()),
                nullToEmpty(user.getPoliticalStatus()),
                nullToEmpty(user.getHometown()),
                nullToEmpty(user.getCollege()),
                nullToEmpty(majorName),
                nullToEmpty(user.getClassName()),
                nullToEmpty(user.getSignature()),
                gradeYear,
                projects,
                certs,
                records,
                uniqSkills,
                gradeCount,
                avgScore,
                gpa,
                credits,
                passRate,
                topCourses);
    }

    /** skills_json 的元素可能是 {"name": "python", "level": 3}，必须先取 name，避免脏文本。 */
    private List<String> manualSkills(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode arr = root == null ? null : root.get("skills");
            if (arr == null || !arr.isArray()) {
                return out;
            }
            for (JsonNode item : arr) {
                String label;
                if (item.isObject()) {
                    JsonNode name = item.get("name");
                    if (name == null || name.isNull()) {
                        name = item.get("label");
                    }
                    label = name == null || name.isNull() ? "" : name.asText("");
                } else {
                    label = item.asText("");
                }
                label = label.strip();
                if (!label.isEmpty()) {
                    out.add(label);
                }
            }
        } catch (Exception ignored) {
            // 脏 JSON 按「没有手填技能」处理，不影响导出
        }
        return out;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.isEmpty()) {
                return v;
            }
        }
        return "";
    }
}
