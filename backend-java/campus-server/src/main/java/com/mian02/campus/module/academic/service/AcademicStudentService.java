package com.mian02.campus.module.academic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.academic.entity.Course;
import com.mian02.campus.module.academic.entity.Exam;
import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.academic.entity.Semester;
import com.mian02.campus.module.academic.entity.StudentSemesterGoal;
import com.mian02.campus.module.academic.mapper.CourseMapper;
import com.mian02.campus.module.academic.mapper.ExamMapper;
import com.mian02.campus.module.academic.mapper.GradeMapper;
import com.mian02.campus.module.academic.mapper.SemesterMapper;
import com.mian02.campus.module.academic.mapper.StudentSemesterGoalMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 学业中心（学生/管理端共用读取）：复刻 Python app/api/academic.py 的 7 个端点。
 * 返回 LinkedHashMap 保持与 FastAPI 响应字段/后处理一致。
 */
@Service
@RequiredArgsConstructor
public class AcademicStudentService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final CourseMapper courseMapper;
    private final ExamMapper examMapper;
    private final GradeMapper gradeMapper;
    private final SemesterMapper semesterMapper;
    private final StudentSemesterGoalMapper goalMapper;
    private final UserMapper userMapper;
    private final GradeStatusService gradeStatusService;

    // ==================== 学期目标 ====================

    public List<Map<String, Object>> listSemesterGoals(long userId) {
        List<StudentSemesterGoal> rows = goalMapper.selectList(new LambdaQueryWrapper<StudentSemesterGoal>()
                .eq(StudentSemesterGoal::getStudentId, userId)
                .orderByDesc(StudentSemesterGoal::getSemester));
        List<Map<String, Object>> out = new ArrayList<>();
        for (StudentSemesterGoal row : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("semester", row.getSemester());
            m.put("target_gpa", row.getTargetGpa());
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> saveSemesterGoal(long userId, String semester, Double targetGpa) {
        String sem = semester == null ? "" : semester.trim();
        if (sem.isEmpty() || sem.length() > 20) {
            throw BizException.badRequest("学期值不合法");
        }
        if (targetGpa == null || targetGpa < 0 || targetGpa > 5) {
            throw BizException.unprocessable("target_gpa 需在 0-5 之间");
        }
        StudentSemesterGoal row = goalMapper.selectOne(new LambdaQueryWrapper<StudentSemesterGoal>()
                .eq(StudentSemesterGoal::getStudentId, userId)
                .eq(StudentSemesterGoal::getSemester, sem).last("LIMIT 1"));
        if (row != null) {
            row.setTargetGpa(targetGpa.floatValue());
            goalMapper.updateById(row);
        } else {
            StudentSemesterGoal g = new StudentSemesterGoal();
            g.setStudentId((int) userId);
            g.setSemester(sem);
            g.setTargetGpa(targetGpa.floatValue());
            goalMapper.insert(g);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("semester", sem);
        out.put("target_gpa", targetGpa);
        return out;
    }

    // ==================== 课程 / 学期 ====================

    public List<Map<String, Object>> listCourses(AuthenticatedUser user, String semester) {
        LambdaQueryWrapper<Course> q = new LambdaQueryWrapper<>();
        if ("admin".equalsIgnoreCase(user.role())) {
            if (semester != null && !semester.isBlank()) {
                q.eq(Course::getSemester, semester);
            }
        } else {
            User dbUser = userMapper.selectById(user.id());
            if (dbUser == null || dbUser.getClassGroupId() == null) {
                return List.of();
            }
            q.eq(Course::getClassGroupId, dbUser.getClassGroupId());
            if (semester != null && !semester.isBlank()) {
                q.eq(Course::getSemester, semester);
            }
        }
        q.orderByAsc(Course::getDayOfWeek).orderByAsc(Course::getStartPeriod);
        return courseMapper.selectList(q).stream().map(this::courseOut).toList();
    }

    public List<Map<String, Object>> listSemesters(AuthenticatedUser user) {
        Map<String, String> managed = new LinkedHashMap<>();
        for (Semester s : semesterMapper.selectList(null)) {
            managed.put(s.getValue(), s.getLabel());
        }
        Set<String> values = new TreeSet<>();
        boolean isAdmin = "admin".equalsIgnoreCase(user.role());
        if (isAdmin || (userMapper.selectById(user.id()) != null && userMapper.selectById(user.id()).getClassGroupId() != null)) {
            LambdaQueryWrapper<Course> cq = new LambdaQueryWrapper<Course>().select(Course::getSemester);
            if (!isAdmin) {
                User u = userMapper.selectById(user.id());
                cq.eq(Course::getClassGroupId, u.getClassGroupId());
            }
            for (Course c : courseMapper.selectList(cq)) {
                if (c.getSemester() != null && !c.getSemester().isEmpty()) {
                    values.add(c.getSemester());
                }
            }
        }
        values.addAll(managed.keySet());
        String current = AcademicCalendar.currentSemesterValue();
        values.add(current);

        List<String> sorted = new ArrayList<>(values);
        sorted.sort((a, b) -> b.compareTo(a));
        List<Map<String, Object>> out = new ArrayList<>();
        for (String v : sorted) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("value", v);
            String label = managed.get(v);
            m.put("label", label != null && !label.isEmpty() ? label : AcademicCalendar.semesterLabel(v));
            m.put("current", v.equals(current));
            out.add(m);
        }
        return out;
    }

    // ==================== 成绩 / 考试 ====================

    public List<Map<String, Object>> listGrades(AuthenticatedUser user, Integer studentId) {
        boolean isAdmin = "admin".equalsIgnoreCase(user.role());
        LambdaQueryWrapper<Grade> q = new LambdaQueryWrapper<>();
        if (!isAdmin) {
            q.eq(Grade::getStudentId, user.id());
        }
        if (studentId != null && studentId != 0) {
            if (!isAdmin && studentId.longValue() != user.id()) {
                throw BizException.forbidden("无权访问其他学生的数据");
            }
            q.eq(Grade::getStudentId, studentId);
        }
        q.orderByDesc(Grade::getSemester);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Grade g : gradeMapper.selectList(q)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", g.getId());
            m.put("course_name", g.getCourseName());
            m.put("score", g.getScore());
            m.put("credit", g.getCredit());
            m.put("gpa", g.getGpa());
            m.put("semester", g.getSemester());
            out.add(m);
        }
        return out;
    }

    public List<Map<String, Object>> listExams(AuthenticatedUser user, Integer studentId) {
        boolean isAdmin = "admin".equalsIgnoreCase(user.role());
        LambdaQueryWrapper<Exam> q = new LambdaQueryWrapper<>();
        if (!isAdmin) {
            q.eq(Exam::getStudentId, user.id());
        }
        if (studentId != null && studentId != 0) {
            if (!isAdmin && studentId.longValue() != user.id()) {
                throw BizException.forbidden("无权访问其他学生的数据");
            }
            q.eq(Exam::getStudentId, studentId);
        }
        q.orderByAsc(Exam::getExamDate).orderByAsc(Exam::getStartTime);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Exam e : examMapper.selectList(q)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.getId());
            m.put("course_name", e.getCourseName());
            m.put("exam_date", e.getExamDate() == null ? null : e.getExamDate().toString());
            m.put("start_time", e.getStartTime() == null ? null : e.getStartTime().format(TIME_FMT));
            m.put("end_time", e.getEndTime() == null ? null : e.getEndTime().format(TIME_FMT));
            m.put("location", e.getLocation());
            out.add(m);
        }
        return out;
    }

    // ==================== 修读进度 ====================

    public Map<String, Object> courseProgress(AuthenticatedUser user, String semester, Integer studentId) {
        boolean isAdmin = "admin".equalsIgnoreCase(user.role());
        long targetId = user.id();
        if (studentId != null && studentId.longValue() != user.id()) {
            if (!isAdmin) {
                throw BizException.forbidden("无权访问其他学生的数据");
            }
            targetId = studentId;
        }
        User student = userMapper.selectById(targetId);
        if (student == null) {
            throw BizException.notFound("学生不存在");
        }
        String sem = (semester == null || semester.isBlank()) ? AcademicCalendar.currentSemesterValue() : semester;
        List<Course> courses = new ArrayList<>();
        if (student.getClassGroupId() != null) {
            courses = courseMapper.selectList(new LambdaQueryWrapper<Course>()
                    .eq(Course::getClassGroupId, student.getClassGroupId())
                    .eq(Course::getSemester, sem)
                    .orderByAsc(Course::getDayOfWeek).orderByAsc(Course::getStartPeriod));
        }
        List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>()
                .eq(Grade::getStudentId, targetId).eq(Grade::getSemester, sem));
        LocalDate endDate = AcademicCalendar.semesterEnd(sem);
        boolean ended = endDate != null && LocalDate.now().isAfter(endDate);
        List<Map<String, Object>> rows = gradeStatusService.studentCourseRows(courses, grades, ended);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("semester", sem);
        out.put("semester_label", AcademicCalendar.semesterLabel(sem));
        out.put("semester_ended", ended);
        out.put("semester_end_date", endDate == null ? null : endDate.toString());
        out.put("rows", rows);
        out.put("summary", gradeStatusService.studentSummary(rows));
        return out;
    }

    // ==================== 映射 ====================

    public Map<String, Object> courseOut(Course c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("name", c.getName());
        m.put("teacher", c.getTeacher());
        m.put("teacher_id", c.getTeacherId());
        m.put("location", c.getLocation());
        m.put("day_of_week", c.getDayOfWeek());
        m.put("start_period", c.getStartPeriod());
        m.put("end_period", c.getEndPeriod());
        m.put("week_start", c.getWeekStart());
        m.put("week_end", c.getWeekEnd());
        m.put("semester", c.getSemester());
        m.put("credit", c.getCredit());
        m.put("class_group_id", c.getClassGroupId());
        m.put("skip_weeks", parseSkipWeeks(c.getSkipWeeks()));
        m.put("source_change_id", c.getSourceChangeId());
        return m;
    }

    public static List<Integer> parseSkipWeeks(String raw) {
        List<Integer> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        for (String part : raw.split(",")) {
            String t = part.trim();
            if (!t.isEmpty() && t.chars().allMatch(Character::isDigit)) {
                try {
                    out.add(Integer.parseInt(t));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return out;
    }
}
