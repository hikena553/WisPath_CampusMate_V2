package com.mian02.campus.module.portfolio.service;

import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.growth.entity.Certificate;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.entity.StudentProject;
import com.mian02.campus.module.user.entity.User;

import java.util.List;

/** 简历档案快照：一次查完各表后收成扁平结构，后续纯内存计算（对应 Python collect_profile 的返回）。 */
public record ResumeProfile(
        User user,
        String name,
        String studentNo,
        String gender,
        String phone,
        String political,
        String hometown,
        String college,
        String major,
        String className,
        String signature,
        Integer gradeYear,
        List<StudentProject> projects,
        List<Certificate> certs,
        List<GrowthRecord> records,
        List<String> skills,
        int gradeCount,
        double avgScore,
        double gpa,
        double credits,
        double passRate,
        List<Course> topCourses) {

    /** 高分课程：课程名 + 成绩 + 学分 */
    public record Course(String name, double score, double credit) {
    }

    public static List<Course> courses(List<Grade> grades) {
        return grades.stream()
                .map(g -> new Course(g.getCourseName() == null ? "" : g.getCourseName(),
                        g.getScore() == null ? 0d : g.getScore().doubleValue(),
                        g.getCredit() == null ? 0d : g.getCredit().doubleValue()))
                .toList();
    }
}
