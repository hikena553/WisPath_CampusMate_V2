package com.mian02.campus.module.academic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.academic.entity.ClassGroup;
import com.mian02.campus.module.academic.entity.College;
import com.mian02.campus.module.academic.entity.Course;
import com.mian02.campus.module.academic.entity.Exam;
import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.academic.entity.Major;
import com.mian02.campus.module.academic.entity.Semester;
import com.mian02.campus.module.academic.mapper.ClassGroupMapper;
import com.mian02.campus.module.academic.mapper.CollegeMapper;
import com.mian02.campus.module.academic.mapper.CourseMapper;
import com.mian02.campus.module.academic.mapper.ExamMapper;
import com.mian02.campus.module.academic.mapper.GradeMapper;
import com.mian02.campus.module.academic.mapper.MajorMapper;
import com.mian02.campus.module.academic.mapper.SemesterMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 管理端成绩与考试管理（复刻 Python app/api/admin/grades.py 的 11 个端点）：
 * 班级教学详情、成绩通知/列表/纠错/删除/导入（xlsx/xls/csv）、考试 CRUD/导入。
 * 成绩变更后联动学业预警 scan。
 */
@Service
@RequiredArgsConstructor
public class AdminGradesService {

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final ClassGroupMapper classGroupMapper;
    private final MajorMapper majorMapper;
    private final CollegeMapper collegeMapper;
    private final CourseMapper courseMapper;
    private final GradeMapper gradeMapper;
    private final ExamMapper examMapper;
    private final SemesterMapper semesterMapper;
    private final UserMapper userMapper;
    private final GradeStatusService gradeStatusService;
    private final AcademicWarningService warningService;
    private final NotificationService notificationService;

    // ==================== 班级教学详情 ====================

    public Map<String, Object> classTeaching(int classGroupId, String semester) {
        ClassGroup cg = classGroupMapper.selectById(classGroupId);
        if (cg == null) {
            throw BizException.notFound("班级不存在");
        }
        Major major = cg.getMajorId() == null ? null : majorMapper.selectById(cg.getMajorId());
        College college = major == null ? null : collegeMapper.selectById(major.getCollegeId());
        List<Course> courses = courseMapper.selectList(new LambdaQueryWrapper<Course>()
                .eq(Course::getClassGroupId, classGroupId).eq(Course::getSemester, semester)
                .orderByAsc(Course::getDayOfWeek).orderByAsc(Course::getStartPeriod));
        List<User> students = userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT").eq(User::getClassGroupId, classGroupId)
                .orderByAsc(User::getUsername));
        List<Integer> studentIds = students.stream().map(User::getId).toList();
        List<Grade> grades = studentIds.isEmpty() ? List.of()
                : gradeMapper.selectList(new LambdaQueryWrapper<Grade>()
                .in(Grade::getStudentId, studentIds).eq(Grade::getSemester, semester));
        Map<Integer, List<Grade>> gradesByStudent = new HashMap<>();
        for (Grade g : grades) {
            gradesByStudent.computeIfAbsent(g.getStudentId(), k -> new ArrayList<>()).add(g);
        }
        LocalDate endDate = AcademicCalendar.semesterEnd(semester);
        boolean ended = endDate != null && LocalDate.now().isAfter(endDate);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (User student : students) {
            List<Map<String, Object>> courseRows = gradeStatusService.studentCourseRows(
                    courses, gradesByStudent.getOrDefault(student.getId(), List.of()), ended);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("student_id", student.getId());
            row.put("name", student.getName());
            row.put("username", student.getUsername());
            row.put("class_name", student.getClassName() == null || student.getClassName().isEmpty()
                    ? cg.getName() : student.getClassName());
            row.put("courses", courseRows);
            row.putAll(gradeStatusService.studentSummary(courseRows));
            rows.add(row);
        }

        Map<String, Object> classInfo = new LinkedHashMap<>();
        classInfo.put("id", cg.getId());
        classInfo.put("name", cg.getName());
        classInfo.put("grade", cg.getGrade());
        classInfo.put("college_name", college == null ? "" : college.getName());
        classInfo.put("major_name", major == null ? "" : major.getName());
        int stuCount = !students.isEmpty() ? students.size()
                : (cg.getStudentCount() == null ? 0 : cg.getStudentCount());
        classInfo.put("student_count", stuCount);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("class", classInfo);
        out.put("semester", semester);
        out.put("semester_label", managedSemesterLabel(semester));
        out.put("semester_ended", ended);
        out.put("semester_end_date", endDate == null ? null : endDate.toString());
        out.put("course_count", courses.size());
        out.put("students", rows);
        return out;
    }

    // ==================== 成绩通知 ====================

    public Map<String, Object> notifyGrades(List<Integer> studentIds, String semester, int adminId) {
        if (studentIds == null || studentIds.isEmpty()) {
            throw BizException.unprocessable("student_ids 不能为空");
        }
        if (studentIds.size() > 500) {
            throw BizException.unprocessable("student_ids 最多 500 个");
        }
        if (semester == null || semester.isBlank() || semester.length() > 20) {
            throw BizException.unprocessable("semester 长度需在 1-20 之间");
        }
        Map<Integer, User> found = new HashMap<>();
        for (User u : userMapper.selectList(new LambdaQueryWrapper<User>()
                .in(User::getId, studentIds).eq(User::getRole, "STUDENT"))) {
            found.put(u.getId(), u);
        }
        LocalDate endDate = AcademicCalendar.semesterEnd(semester);
        boolean ended = endDate != null && LocalDate.now().isAfter(endDate);
        String label = managedSemesterLabel(semester);
        int sent = 0;
        int skipped = 0;
        for (Integer sid : studentIds) {
            User student = found.get(sid);
            if (student == null) {
                skipped++;
                continue;
            }
            List<Course> courses = student.getClassGroupId() == null ? List.of()
                    : courseMapper.selectList(new LambdaQueryWrapper<Course>()
                    .eq(Course::getClassGroupId, student.getClassGroupId()).eq(Course::getSemester, semester)
                    .orderByAsc(Course::getDayOfWeek).orderByAsc(Course::getStartPeriod));
            List<Grade> grades = gradeMapper.selectList(new LambdaQueryWrapper<Grade>()
                    .eq(Grade::getStudentId, student.getId()).eq(Grade::getSemester, semester));
            List<Map<String, Object>> rows = gradeStatusService.studentCourseRows(courses, grades, ended);
            List<Map<String, Object>> graded = rows.stream()
                    .filter(r -> "graded".equals(r.get("status"))).toList();
            String title;
            String content;
            if (!graded.isEmpty()) {
                StringBuilder details = new StringBuilder();
                int lim = Math.min(graded.size(), 8);
                for (int i = 0; i < lim; i++) {
                    if (i > 0) {
                        details.append("；");
                    }
                    Map<String, Object> r = graded.get(i);
                    details.append(r.get("course_name")).append(' ').append(r.get("score")).append(" 分");
                }
                String more = graded.size() > 8 ? "更多课程请登录查看。" : "";
                title = label + "成绩通知";
                content = label + "成绩：" + details + "。" + more;
            } else if (ended) {
                title = label + "成绩待录入";
                content = label + "成绩尚未录入，请联系教务确认。";
            } else {
                title = label + "课程进行中";
                content = label + "课程尚未结束，成绩发布后会在这里更新。";
            }
            notificationService.sendNotification(student.getId(), title, content,
                    NotificationService.TYPE_SYSTEM, "/student/schedule?tab=grades", null,
                    adminId, NotificationService.LEVEL_NORMAL);
            sent++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sent", sent);
        out.put("skipped", skipped);
        return out;
    }

    // ==================== 成绩列表 / 纠错 / 删除 ====================

    public List<Map<String, Object>> listGrades(Integer studentId, String semester, String keyword, int limit) {
        int lim = Math.max(1, Math.min(1000, limit));
        LambdaQueryWrapper<Grade> q = new LambdaQueryWrapper<>();
        if (studentId != null && studentId != 0) {
            q.eq(Grade::getStudentId, studentId);
        }
        if (semester != null && !semester.isBlank()) {
            q.eq(Grade::getSemester, semester);
        }
        q.orderByDesc(Grade::getSemester).orderByAsc(Grade::getStudentId).orderByAsc(Grade::getCourseName)
                .last("LIMIT " + lim);
        List<Grade> rows = gradeMapper.selectList(q);
        Map<Integer, User> users = new HashMap<>();
        if (!rows.isEmpty()) {
            List<Integer> ids = rows.stream().map(Grade::getStudentId).distinct().toList();
            for (User u : userMapper.selectBatchIds(ids)) {
                users.put(u.getId(), u);
            }
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Grade r : rows) {
            User stu = users.get(r.getStudentId());
            if (keyword != null && !keyword.isEmpty()) {
                String course = r.getCourseName() == null ? "" : r.getCourseName();
                String name = stu == null || stu.getName() == null ? "" : stu.getName();
                String uname = stu == null || stu.getUsername() == null ? "" : stu.getUsername();
                if (!course.contains(keyword) && !name.contains(keyword) && !uname.contains(keyword)) {
                    continue;
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("student_id", r.getStudentId());
            m.put("student_name", stu == null ? "" : stu.getName());
            m.put("student_no", stu == null ? "" : stu.getUsername());
            m.put("course_name", r.getCourseName());
            m.put("score", r.getScore());
            m.put("credit", r.getCredit());
            m.put("gpa", r.getGpa());
            m.put("semester", r.getSemester());
            result.add(m);
        }
        return result;
    }

    public Map<String, Object> updateGrade(int gradeId, Map<String, Object> payload) {
        Grade row = gradeMapper.selectById(gradeId);
        if (row == null) {
            throw BizException.notFound("成绩记录不存在");
        }
        Double score = toDouble(payload.get("score"));
        if (score == null || score < 0 || score > 100) {
            throw BizException.unprocessable("score 需在 0-100 之间");
        }
        Double credit = payload.containsKey("credit") ? toDouble(payload.get("credit")) : null;
        if (credit != null && (credit < 0 || credit > 30)) {
            throw BizException.unprocessable("credit 需在 0-30 之间");
        }
        Double gpaInput = payload.containsKey("gpa") ? toDouble(payload.get("gpa")) : null;
        if (gpaInput != null && (gpaInput < 0 || gpaInput > 5)) {
            throw BizException.unprocessable("gpa 需在 0-5 之间");
        }
        row.setScore(score.floatValue());
        if (credit != null) {
            row.setCredit(credit.floatValue());
        }
        row.setGpa(gpaInput != null ? gpaInput.floatValue() : (float) gpaFallback(score));
        gradeMapper.updateById(row);
        Map<String, Object> stats = warningService.scan(List.of(row.getStudentId()), null, row.getSemester());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.getId());
        out.put("student_id", row.getStudentId());
        out.put("course_name", row.getCourseName());
        out.put("score", row.getScore());
        out.put("credit", row.getCredit());
        out.put("gpa", row.getGpa());
        out.put("semester", row.getSemester());
        out.put("warnings_created", stats.get("created"));
        out.put("warnings_dismissed", stats.get("dismissed"));
        return out;
    }

    public Map<String, Object> deleteGrade(int gradeId) {
        Grade row = gradeMapper.selectById(gradeId);
        if (row == null) {
            throw BizException.notFound("成绩记录不存在");
        }
        int studentId = row.getStudentId();
        String semester = row.getSemester();
        gradeMapper.deleteById(gradeId);
        warningService.scan(List.of(studentId), null, semester);
        return Map.of("ok", true);
    }

    // ==================== 成绩导入 ====================

    public Map<String, Object> importGrades(MultipartFile file, String semesterParam) {
        List<String> errors = new ArrayList<>();
        List<String> unmatchedStudents = new ArrayList<>();
        List<Map<String, Object>> errorRows = new ArrayList<>();
        int total = 0;
        int created = 0;
        int updated = 0;
        int skipped = 0;
        int warningsCreated = 0;
        int warningsUpdated = 0;
        int warningsDismissed = 0;

        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        SheetData data;
        try {
            data = readRows(file.getBytes(), filename);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("解析文件失败：" + e.getMessage());
        }
        List<String> headers = data.headers;
        int idxNo = findCol(headers, "学号", "student_no", "username", "student_id");
        int idxCourse = findCol(headers, "课程名称", "课程", "course_name", "course", "name");
        int idxScore = findCol(headers, "成绩", "分数", "score");
        int idxCredit = findCol(headers, "学分", "credit");
        int idxGpa = findCol(headers, "绩点", "gpa");
        int idxSemester = findCol(headers, "学期", "semester");
        if (idxNo < 0 || idxCourse < 0 || idxScore < 0) {
            throw BizException.badRequest("Excel 缺少必要列：学号、课程名称、成绩");
        }
        Map<String, Set<Integer>> affected = new LinkedHashMap<>();
        int rowIdx = 2;
        for (List<Object> row : data.rows) {
            String studentNo = norm(cell(row, idxNo));
            String courseName = norm(cell(row, idxCourse));
            if (studentNo.isEmpty() || courseName.isEmpty()) {
                errorRows.add(rowError(rowIdx, "学号或课程名称为空"));
                rowIdx++;
                continue;
            }
            User student = userMapper.selectOne(new LambdaQueryWrapper<User>()
                    .eq(User::getUsername, studentNo).eq(User::getRole, "STUDENT").last("LIMIT 1"));
            if (student == null) {
                if (!unmatchedStudents.contains(studentNo)) {
                    unmatchedStudents.add(studentNo);
                }
                errorRows.add(rowError(rowIdx, "未找到学号「" + studentNo + "」"));
                rowIdx++;
                continue;
            }
            Double score = toFloatObj(cell(row, idxScore));
            if (score == null) {
                errorRows.add(rowError(rowIdx, "成绩不是有效数字"));
                rowIdx++;
                continue;
            }
            if (score < 0 || score > 100) {
                errorRows.add(rowError(rowIdx, "成绩需在 0-100 之间"));
                rowIdx++;
                continue;
            }
            Double credit = toFloatObj(cell(row, idxCredit));
            if (credit == null || credit < 0) {
                errorRows.add(rowError(rowIdx, "学分不是有效数字"));
                rowIdx++;
                continue;
            }
            Double gpa = toFloatObj(cell(row, idxGpa));
            String sem = norm(cell(row, idxSemester));
            if (sem.isEmpty()) {
                sem = (semesterParam == null || semesterParam.isEmpty()) ? "未设置" : semesterParam;
            }
            affected.computeIfAbsent(sem, k -> new LinkedHashSet<>()).add(student.getId());
            total++;
            Grade existing = gradeMapper.selectOne(new LambdaQueryWrapper<Grade>()
                    .eq(Grade::getStudentId, student.getId())
                    .eq(Grade::getCourseName, courseName)
                    .eq(Grade::getSemester, sem).last("LIMIT 1"));
            float gpaVal = gpa != null ? gpa.floatValue() : (float) gpaFallback(score);
            if (existing != null) {
                existing.setScore(score.floatValue());
                existing.setCredit(credit.floatValue());
                existing.setGpa(gpaVal);
                gradeMapper.updateById(existing);
                updated++;
            } else {
                Grade g = new Grade();
                g.setStudentId(student.getId());
                g.setCourseName(courseName);
                g.setScore(score.floatValue());
                g.setCredit(credit.floatValue());
                g.setGpa(gpaVal);
                g.setSemester(sem);
                gradeMapper.insert(g);
                created++;
            }
            rowIdx++;
        }
        for (Map.Entry<String, Set<Integer>> e : affected.entrySet()) {
            List<Integer> ids = new ArrayList<>(e.getValue());
            ids.sort(Integer::compareTo);
            Map<String, Object> stats = warningService.scan(ids, null, e.getKey());
            warningsCreated += ((Number) stats.get("created")).intValue();
            warningsUpdated += ((Number) stats.get("updated")).intValue();
            warningsDismissed += ((Number) stats.get("dismissed")).intValue();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("created", created);
        out.put("updated", updated);
        out.put("skipped", skipped);
        out.put("errors", errorRows);
        out.put("unmatched_students", unmatchedStudents);
        out.put("warnings_created", warningsCreated);
        out.put("warnings_updated", warningsUpdated);
        out.put("warnings_dismissed", warningsDismissed);
        return out;
    }

    // ==================== 考试管理 ====================

    public List<Map<String, Object>> listExams(Integer studentId, Integer classGroupId, int limit) {
        int lim = Math.max(1, Math.min(2000, limit));
        LambdaQueryWrapper<Exam> q = new LambdaQueryWrapper<>();
        if (studentId != null && studentId != 0) {
            q.eq(Exam::getStudentId, studentId);
        }
        if (classGroupId != null && classGroupId != 0) {
            List<Integer> ids = userMapper.selectList(new LambdaQueryWrapper<User>()
                    .eq(User::getClassGroupId, classGroupId).eq(User::getRole, "STUDENT"))
                    .stream().map(User::getId).toList();
            if (ids.isEmpty()) {
                return List.of();
            }
            q.in(Exam::getStudentId, ids);
        }
        q.orderByAsc(Exam::getExamDate).orderByAsc(Exam::getStartTime).last("LIMIT " + lim);
        List<Exam> rows = examMapper.selectList(q);
        Map<Integer, User> users = new HashMap<>();
        if (!rows.isEmpty()) {
            List<Integer> ids = rows.stream().map(Exam::getStudentId).distinct().toList();
            for (User u : userMapper.selectBatchIds(ids)) {
                users.put(u.getId(), u);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Exam r : rows) {
            User stu = users.get(r.getStudentId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("student_id", r.getStudentId());
            m.put("student_name", stu == null ? "" : stu.getName());
            m.put("student_no", stu == null ? "" : stu.getUsername());
            m.put("course_name", r.getCourseName());
            m.put("exam_date", r.getExamDate() == null ? null : r.getExamDate().toString());
            m.put("start_time", r.getStartTime() == null ? null : r.getStartTime().format(HHMM));
            m.put("end_time", r.getEndTime() == null ? null : r.getEndTime().format(HHMM));
            m.put("location", r.getLocation());
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> createExam(Map<String, Object> body, int adminId) {
        Integer studentId = toInt(body.get("student_id"));
        String courseName = body.get("course_name") == null ? "" : String.valueOf(body.get("course_name"));
        if (courseName.length() < 1 || courseName.length() > 100) {
            throw BizException.unprocessable("course_name 长度需在 1-100 之间");
        }
        LocalDate examDate = parseDate(body.get("exam_date"));
        LocalTime start = parseTime(body.get("start_time"));
        LocalTime end = parseTime(body.get("end_time"));
        if (examDate == null || start == null || end == null) {
            throw BizException.unprocessable("日期或时间格式无效");
        }
        String location = body.get("location") == null ? "待定" : String.valueOf(body.get("location"));
        if (location.isEmpty()) {
            location = "待定";
        }
        if (location.length() > 100) {
            throw BizException.unprocessable("location 最多 100 个字符");
        }
        if (studentId == null || userMapper.selectById(studentId) == null) {
            throw BizException.notFound("学生不存在");
        }
        if (!end.isAfter(start)) {
            throw BizException.badRequest("结束时间必须晚于开始时间");
        }
        Exam exam = new Exam();
        exam.setStudentId(studentId);
        exam.setCourseName(courseName);
        exam.setExamDate(examDate);
        exam.setStartTime(start);
        exam.setEndTime(end);
        exam.setLocation(location);
        examMapper.insert(exam);
        Exam saved = examMapper.selectById(exam.getId());
        notifyExam(saved, "新增考试安排", adminId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", saved.getId());
        return out;
    }

    public Map<String, Object> updateExam(int examId, Map<String, Object> body, int adminId) {
        Exam exam = examMapper.selectById(examId);
        if (exam == null) {
            throw BizException.notFound("考试不存在");
        }
        Integer studentId = toInt(body.get("student_id"));
        String courseName = body.get("course_name") == null ? "" : String.valueOf(body.get("course_name"));
        LocalDate examDate = parseDate(body.get("exam_date"));
        LocalTime start = parseTime(body.get("start_time"));
        LocalTime end = parseTime(body.get("end_time"));
        if (examDate == null || start == null || end == null) {
            throw BizException.unprocessable("日期或时间格式无效");
        }
        String location = body.get("location") == null ? "待定" : String.valueOf(body.get("location"));
        if (location.isEmpty()) {
            location = "待定";
        }
        if (!end.isAfter(start)) {
            throw BizException.badRequest("结束时间必须晚于开始时间");
        }
        exam.setStudentId(studentId == null ? exam.getStudentId() : studentId);
        exam.setCourseName(courseName.isEmpty() ? exam.getCourseName() : courseName);
        exam.setExamDate(examDate);
        exam.setStartTime(start);
        exam.setEndTime(end);
        exam.setLocation(location);
        examMapper.updateById(exam);
        notifyExam(examMapper.selectById(examId), "考试安排变更", adminId);
        return Map.of("ok", true);
    }

    public Map<String, Object> deleteExam(int examId, int adminId) {
        Exam exam = examMapper.selectById(examId);
        if (exam == null) {
            throw BizException.notFound("考试不存在");
        }
        examMapper.deleteById(examId);
        notifyExam(exam, "考试安排取消", adminId);
        return Map.of("ok", true);
    }

    public Map<String, Object> importExams(MultipartFile file) {
        List<Map<String, Object>> errorRows = new ArrayList<>();
        List<String> unmatchedStudents = new ArrayList<>();
        int total = 0;
        int created = 0;
        int updated = 0;
        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        SheetData data;
        try {
            data = readRows(file.getBytes(), filename);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("解析文件失败：" + e.getMessage());
        }
        List<String> headers = data.headers;
        int idxNo = findCol(headers, "学号", "student_no", "username", "student_id");
        int idxCourse = findCol(headers, "课程名称", "课程", "course_name", "course");
        int idxDate = findCol(headers, "考试日期", "日期", "exam_date", "date");
        int idxStart = findCol(headers, "开始时间", "开始", "start_time", "start");
        int idxEnd = findCol(headers, "结束时间", "结束", "end_time", "end");
        int idxLoc = findCol(headers, "地点", "考场", "location");
        if (idxNo < 0 || idxCourse < 0 || idxDate < 0 || idxStart < 0 || idxEnd < 0) {
            throw BizException.badRequest("Excel 缺少必要列：学号、课程名称、考试日期、开始时间、结束时间");
        }
        int rowIdx = 2;
        for (List<Object> row : data.rows) {
            String studentNo = norm(cell(row, idxNo));
            String courseName = norm(cell(row, idxCourse));
            if (studentNo.isEmpty() || courseName.isEmpty()) {
                errorRows.add(rowError(rowIdx, "学号或课程名称为空"));
                rowIdx++;
                continue;
            }
            User student = userMapper.selectOne(new LambdaQueryWrapper<User>()
                    .eq(User::getUsername, studentNo).eq(User::getRole, "STUDENT").last("LIMIT 1"));
            if (student == null) {
                if (!unmatchedStudents.contains(studentNo)) {
                    unmatchedStudents.add(studentNo);
                }
                errorRows.add(rowError(rowIdx, "未找到学号「" + studentNo + "」"));
                rowIdx++;
                continue;
            }
            LocalDate examDate = parseDate(cell(row, idxDate));
            LocalTime start = parseTime(cell(row, idxStart));
            LocalTime end = parseTime(cell(row, idxEnd));
            if (examDate == null || start == null || end == null) {
                errorRows.add(rowError(rowIdx, "日期或时间格式无效"));
                rowIdx++;
                continue;
            }
            if (!end.isAfter(start)) {
                errorRows.add(rowError(rowIdx, "结束时间必须晚于开始时间"));
                rowIdx++;
                continue;
            }
            String loc = norm(cell(row, idxLoc));
            String location = loc.isEmpty() ? "待定" : loc;
            total++;
            Exam existing = examMapper.selectOne(new LambdaQueryWrapper<Exam>()
                    .eq(Exam::getStudentId, student.getId())
                    .eq(Exam::getCourseName, courseName)
                    .eq(Exam::getExamDate, examDate).last("LIMIT 1"));
            if (existing != null) {
                existing.setStartTime(start);
                existing.setEndTime(end);
                existing.setLocation(location);
                examMapper.updateById(existing);
                updated++;
            } else {
                Exam e = new Exam();
                e.setStudentId(student.getId());
                e.setCourseName(courseName);
                e.setExamDate(examDate);
                e.setStartTime(start);
                e.setEndTime(end);
                e.setLocation(location);
                examMapper.insert(e);
                created++;
            }
            rowIdx++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("created", created);
        out.put("updated", updated);
        out.put("skipped", 0);
        out.put("errors", errorRows);
        out.put("unmatched_students", unmatchedStudents);
        out.put("warnings_created", 0);
        out.put("warnings_updated", 0);
        out.put("warnings_dismissed", 0);
        return out;
    }

    // ==================== 内部工具 ====================

    private String managedSemesterLabel(String semester) {
        Semester row = semesterMapper.selectOne(new LambdaQueryWrapper<Semester>()
                .eq(Semester::getValue, semester).last("LIMIT 1"));
        return row != null ? row.getLabel() : AcademicCalendar.semesterLabel(semester);
    }

    private void notifyExam(Exam exam, String title, int senderId) {
        String text = exam.getCourseName() + "：" + (exam.getExamDate() == null ? "" : exam.getExamDate().toString())
                + " " + (exam.getStartTime() == null ? "" : exam.getStartTime().format(HHMM))
                + "-" + (exam.getEndTime() == null ? "" : exam.getEndTime().format(HHMM))
                + "，" + exam.getLocation();
        notificationService.sendNotification(exam.getStudentId(), title, text,
                NotificationService.TYPE_SYSTEM, "/student/schedule?tab=grades", exam.getId(), senderId,
                NotificationService.LEVEL_NORMAL);
    }

    private record SheetData(List<String> headers, List<List<Object>> rows) {
    }

    private SheetData readRows(byte[] contents, String filename) {
        String name = filename == null ? "" : filename.toLowerCase();
        if (name.endsWith(".csv")) {
            String text = new String(contents, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            List<List<String>> parsed = parseCsv(text);
            if (parsed.isEmpty()) {
                return new SheetData(List.of(), List.of());
            }
            List<String> headers = new ArrayList<>();
            for (String c : parsed.get(0)) {
                headers.add(c == null ? "" : c.trim());
            }
            List<List<Object>> rows = new ArrayList<>();
            for (int i = 1; i < parsed.size(); i++) {
                rows.add(new ArrayList<>(parsed.get(i)));
            }
            return new SheetData(headers, rows);
        }
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(contents))) {
            Sheet ws = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();
            int last = ws.getLastRowNum();
            if (last < 0) {
                return new SheetData(List.of(), List.of());
            }
            List<String> headers = new ArrayList<>();
            Row hr = ws.getRow(0);
            if (hr != null) {
                for (int i = 0; i < hr.getLastCellNum(); i++) {
                    headers.add(norm(cellValue(hr.getCell(i), fmt)));
                }
            }
            List<List<Object>> rows = new ArrayList<>();
            for (int r = 1; r <= last; r++) {
                Row row = ws.getRow(r);
                List<Object> vals = new ArrayList<>();
                if (row != null) {
                    for (int i = 0; i < Math.max(headers.size(), row.getLastCellNum()); i++) {
                        vals.add(cellValue(row.getCell(i), fmt));
                    }
                }
                rows.add(vals);
            }
            return new SheetData(headers, rows);
        } catch (Exception e) {
            throw BizException.badRequest("解析文件失败：" + e.getMessage());
        }
    }

    private static Object cellValue(Cell cell, DataFormatter fmt) {
        if (cell == null) {
            return null;
        }
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            type = cell.getCachedFormulaResultType();
        }
        if (type == CellType.NUMERIC) {
            if (DateUtil.isCellDateFormatted(cell)) {
                LocalDateTime dt = cell.getLocalDateTimeCellValue();
                if (dt.getYear() < 1970) {
                    return dt.toLocalTime();
                }
                return dt;
            }
            return cell.getNumericCellValue();
        }
        if (type == CellType.BOOLEAN) {
            return cell.getBooleanCellValue();
        }
        if (type == CellType.STRING) {
            return cell.getStringCellValue();
        }
        return null;
    }

    private static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> cur = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                cur.add(field.toString());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                cur.add(field.toString());
                field.setLength(0);
                rows.add(cur);
                cur = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        if (!field.isEmpty() || !cur.isEmpty()) {
            cur.add(field.toString());
            rows.add(cur);
        }
        return rows;
    }

    private static String norm(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static Object cell(List<Object> row, int idx) {
        return (idx >= 0 && idx < row.size()) ? row.get(idx) : null;
    }

    private static int findCol(List<String> headers, String... keys) {
        List<String> normalized = new ArrayList<>();
        for (String h : headers) {
            normalized.add(h == null ? "" : h.toLowerCase().replace(" ", "").replace("_", ""));
        }
        for (String key : keys) {
            String target = key.toLowerCase().replace(" ", "").replace("_", "");
            int idx = normalized.indexOf(target);
            if (idx >= 0) {
                return idx;
            }
        }
        return -1;
    }

    private static Double toFloatObj(Object v) {
        if (v == null || "".equals(v)) {
            return null;
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(v).trim());
        } catch (Exception e) {
            return null;
        }
    }

    public static LocalDate parseDate(Object v) {
        if (v instanceof LocalDate d) {
            return d;
        }
        if (v instanceof LocalDateTime dt) {
            return dt.toLocalDate();
        }
        String text = norm(v);
        if (text.isEmpty()) {
            return null;
        }
        for (String fmt : new String[]{"yyyy-MM-dd", "yyyy/MM/dd", "yyyy.MM.dd"}) {
            try {
                return LocalDate.parse(text, DateTimeFormatter.ofPattern(fmt));
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    public static LocalTime parseTime(Object v) {
        if (v instanceof LocalTime t) {
            return t.withNano(0);
        }
        if (v instanceof LocalDateTime dt) {
            return dt.toLocalTime().withNano(0);
        }
        String text = norm(v);
        if (text.isEmpty()) {
            return null;
        }
        for (String fmt : new String[]{"HH:mm", "HH:mm:ss", "HH点mm"}) {
            try {
                return LocalTime.parse(text, DateTimeFormatter.ofPattern(fmt)).withNano(0);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    public static double gpaFallback(double score) {
        double v = Math.max(0.0, Math.min(4.0, (score - 50) / 10));
        return Math.round(v * 100.0) / 100.0;
    }

    private static Map<String, Object> rowError(int row, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("row", row);
        m.put("msg", msg);
        return m;
    }

    private static Double toDouble(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(o).trim());
        } catch (Exception e) {
            return null;
        }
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
