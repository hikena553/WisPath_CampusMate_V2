package com.mian02.campus.module.academic.service;

import com.mian02.campus.module.academic.entity.Course;
import com.mian02.campus.module.academic.entity.Grade;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 学生-课程维度成绩状态判定（复刻 Python app/services/grade_status.py）：
 * 有成绩=已出分；学期已结束仍无成绩=未录入；否则=未结束。成绩按课程名与课程表匹配。
 */
@Service
public class GradeStatusService {

    public Map<String, Object> courseRow(Course course, Grade grade, boolean ended) {
        String status;
        String label;
        if (grade != null) {
            status = "graded";
            label = "已出分";
        } else if (ended) {
            status = "missing";
            label = "未录入";
        } else {
            status = "ongoing";
            label = "未结束";
        }
        String name = course != null ? course.getName() : (grade != null && grade.getCourseName() != null ? grade.getCourseName() : "");
        Object credit = grade != null ? grade.getCredit() : (course != null ? course.getCredit() : null);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("course_name", name);
        row.put("credit", credit);
        row.put("score", grade != null ? grade.getScore() : null);
        row.put("gpa", grade != null ? grade.getGpa() : null);
        row.put("status", status);
        row.put("status_label", label);
        row.put("grade_id", grade != null ? grade.getId() : null);
        return row;
    }

    public List<Map<String, Object>> studentCourseRows(List<Course> courses, List<Grade> grades, boolean ended) {
        Map<String, Grade> gradeMap = new HashMap<>();
        for (Grade g : grades) {
            if (g.getCourseName() != null) {
                gradeMap.put(g.getCourseName(), g);
            }
        }
        Set<String> courseNames = new HashSet<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Course c : courses) {
            courseNames.add(c.getName());
            rows.add(courseRow(c, gradeMap.get(c.getName()), ended));
        }
        for (Grade g : grades) {
            if (g.getCourseName() != null && !courseNames.contains(g.getCourseName())) {
                rows.add(courseRow(null, g, ended));
            }
        }
        return rows;
    }

    public Map<String, Object> studentSummary(List<Map<String, Object>> rows) {
        int graded = 0;
        int ongoing = 0;
        int missing = 0;
        double sum = 0;
        for (Map<String, Object> row : rows) {
            String status = String.valueOf(row.get("status"));
            if ("graded".equals(status)) {
                graded++;
                Object score = row.get("score");
                if (score instanceof Number n) {
                    sum += n.doubleValue();
                }
            } else if ("ongoing".equals(status)) {
                ongoing++;
            } else if ("missing".equals(status)) {
                missing++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("graded_count", graded);
        out.put("ongoing_count", ongoing);
        out.put("missing_count", missing);
        out.put("average_score", graded > 0 ? Math.round(sum / graded * 100.0) / 100.0 : null);
        return out;
    }
}
