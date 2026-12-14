package com.mian02.campus.module.academic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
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
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 管理端课程表与学期管理（复刻 Python app/api/admin/courses.py 的 12 个端点）。
 */
@Service
@RequiredArgsConstructor
public class AdminCourseService {

    private static final Pattern YEAR_RE = Pattern.compile("\\d{4}-\\d{4}");
    private static final Pattern SEM_RE = Pattern.compile("(\\d{4})-(\\d{4})-(\\d)");
    private static final int[] SLOTS = {1, 3, 5, 7, 9};

    private final CourseMapper courseMapper;
    private final ClassGroupMapper classGroupMapper;
    private final MajorMapper majorMapper;
    private final CollegeMapper collegeMapper;
    private final SemesterMapper semesterMapper;
    private final GradeMapper gradeMapper;
    private final ExamMapper examMapper;
    private final UserMapper userMapper;
    private final NotificationService notificationService;
    private final AcademicStudentService academicStudentService;

    // ==================== 课程列表 ====================

    public List<Map<String, Object>> listCourses(Integer classGroupId, String semester, Integer collegeId, Integer majorId) {
        LambdaQueryWrapper<Course> q = new LambdaQueryWrapper<>();
        if (classGroupId != null && classGroupId != 0) {
            q.eq(Course::getClassGroupId, classGroupId);
        } else if (majorId != null && majorId != 0) {
            List<Integer> cgIds = classGroupMapper.selectList(new LambdaQueryWrapper<ClassGroup>()
                    .eq(ClassGroup::getMajorId, majorId)).stream().map(ClassGroup::getId).toList();
            if (cgIds.isEmpty()) {
                return List.of();
            }
            q.in(Course::getClassGroupId, cgIds);
        } else if (collegeId != null && collegeId != 0) {
            List<Integer> majorIds = majorMapper.selectList(new LambdaQueryWrapper<Major>()
                    .eq(Major::getCollegeId, collegeId)).stream().map(Major::getId).toList();
            if (majorIds.isEmpty()) {
                return List.of();
            }
            List<Integer> cgIds = classGroupMapper.selectList(new LambdaQueryWrapper<ClassGroup>()
                    .in(ClassGroup::getMajorId, majorIds)).stream().map(ClassGroup::getId).toList();
            if (cgIds.isEmpty()) {
                return List.of();
            }
            q.in(Course::getClassGroupId, cgIds);
        }
        if (semester != null && !semester.isBlank()) {
            q.eq(Course::getSemester, semester);
        }
        q.orderByAsc(Course::getDayOfWeek).orderByAsc(Course::getStartPeriod);
        return courseMapper.selectList(q).stream().map(academicStudentService::courseOut).toList();
    }

    // ==================== 课程表总览 ====================

    public Map<String, Object> coursesSummary(String semester, Integer collegeId, Integer majorId) {
        Map<Integer, Major> majorMap = new HashMap<>();
        for (Major m : majorMapper.selectList(null)) {
            majorMap.put(m.getId(), m);
        }
        Map<Integer, String> collegeNames = new HashMap<>();
        for (College c : collegeMapper.selectList(null)) {
            collegeNames.put(c.getId(), c.getName());
        }

        Set<Integer> scopeMajorIds = null;
        if (collegeId != null && collegeId != 0) {
            scopeMajorIds = new HashSet<>();
            for (Major m : majorMap.values()) {
                if (m.getCollegeId() != null && m.getCollegeId().equals(collegeId)) {
                    scopeMajorIds.add(m.getId());
                }
            }
        }

        LambdaQueryWrapper<ClassGroup> cgq = new LambdaQueryWrapper<>();
        if (majorId != null && majorId != 0) {
            cgq.eq(ClassGroup::getMajorId, majorId);
        }
        cgq.orderByDesc(ClassGroup::getGrade).orderByAsc(ClassGroup::getName);
        List<ClassGroup> allCg = classGroupMapper.selectList(cgq);
        List<Map<String, Object>> schedules = new ArrayList<>();
        for (ClassGroup cg : allCg) {
            if (scopeMajorIds != null && !scopeMajorIds.contains(cg.getMajorId())) {
                continue;
            }
            Major major = majorMap.get(cg.getMajorId());
            Long studentCount = userMapper.selectCount(new LambdaQueryWrapper<User>()
                    .eq(User::getClassGroupId, cg.getId()).eq(User::getRole, "STUDENT"));
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("class_group_id", cg.getId());
            s.put("class_name", cg.getName());
            s.put("grade", cg.getGrade());
            s.put("student_count", studentCount == null ? 0 : studentCount.intValue());
            s.put("major_name", major == null || major.getName() == null ? "" : major.getName());
            s.put("college_name", major == null ? "" : collegeNames.getOrDefault(major.getCollegeId(), ""));
            s.put("course_count", 0);
            s.put("filled_slots", 0);
            s.put("total_slots", 35);
            schedules.add(s);
        }
        List<Integer> scopeCgIds = schedules.stream().map(s -> (Integer) s.get("class_group_id")).toList();

        // 学期维度统计
        List<Map<String, Object>> semesters = new ArrayList<>();
        if (!scopeCgIds.isEmpty()) {
            List<Course> scopeCourses = courseMapper.selectList(new LambdaQueryWrapper<Course>()
                    .in(Course::getClassGroupId, scopeCgIds));
            Map<String, int[]> stats = new LinkedHashMap<>(); // value -> [courseCount, distinctCgCount]
            Map<String, Set<Integer>> distinctCg = new HashMap<>();
            for (Course c : scopeCourses) {
                if (c.getSemester() == null || c.getSemester().isEmpty()) {
                    continue;
                }
                int[] st = stats.computeIfAbsent(c.getSemester(), k -> new int[]{0, 0});
                st[0]++;
                distinctCg.computeIfAbsent(c.getSemester(), k -> new HashSet<>()).add(c.getClassGroupId());
            }
            for (Map.Entry<String, int[]> e : stats.entrySet()) {
                String value = e.getKey();
                String label = value;
                String[] parts = value.split("-");
                if (parts.length == 3) {
                    label = parts[0] + "-" + parts[1] + " 第" + ("1".equals(parts[2]) ? "一" : "二") + "学期";
                }
                Map<String, Object> sem = new LinkedHashMap<>();
                sem.put("value", value);
                sem.put("label", label);
                sem.put("schedule_count", distinctCg.get(value).size());
                sem.put("course_count", e.getValue()[0]);
                semesters.add(sem);
            }
            // 合并手工配置的学期（自定义名称优先）
            Map<String, Map<String, Object>> byValue = new LinkedHashMap<>();
            for (Map<String, Object> sem : semesters) {
                byValue.put((String) sem.get("value"), sem);
            }
            for (Semester sem : semesterMapper.selectList(null)) {
                if (byValue.containsKey(sem.getValue())) {
                    byValue.get(sem.getValue()).put("label", sem.getLabel());
                } else {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("value", sem.getValue());
                    m.put("label", sem.getLabel());
                    m.put("schedule_count", 0);
                    m.put("course_count", 0);
                    byValue.put(sem.getValue(), m);
                }
            }
            semesters = new ArrayList<>(byValue.values());
            semesters.sort((a, b) -> compareSemester((String) a.get("value"), (String) b.get("value")));
        }

        // 班级维度编排情况
        int totalCourses;
        if (semester != null && !semester.isBlank() && !scopeCgIds.isEmpty()) {
            Map<Integer, Map<String, Object>> cgMap = new HashMap<>();
            for (Map<String, Object> s : schedules) {
                cgMap.put((Integer) s.get("class_group_id"), s);
            }
            Map<Integer, Set<String>> occupied = new HashMap<>();
            totalCourses = 0;
            for (Course c : courseMapper.selectList(new LambdaQueryWrapper<Course>()
                    .in(Course::getClassGroupId, scopeCgIds).eq(Course::getSemester, semester))) {
                Map<String, Object> cg = cgMap.get(c.getClassGroupId());
                if (cg == null) {
                    continue;
                }
                cg.put("course_count", ((Integer) cg.get("course_count")) + 1);
                totalCourses++;
                for (int p : SLOTS) {
                    if (c.getStartPeriod() != null && c.getEndPeriod() != null
                            && c.getStartPeriod() <= p && p <= c.getEndPeriod()) {
                        occupied.computeIfAbsent(c.getClassGroupId(), k -> new HashSet<>())
                                .add(c.getDayOfWeek() + ":" + p);
                    }
                }
            }
            for (Map.Entry<Integer, Set<String>> e : occupied.entrySet()) {
                cgMap.get(e.getKey()).put("filled_slots", e.getValue().size());
            }
        } else {
            totalCourses = 0;
            for (Map<String, Object> s : semesters) {
                totalCourses += (Integer) s.get("course_count");
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("semesters", semesters);
        out.put("schedules", schedules);
        out.put("total_courses", totalCourses);
        return out;
    }

    private static int compareSemester(String a, String b) {
        try {
            String[] pa = a.split("-");
            String[] pb = b.split("-");
            int c1 = Integer.compare(Integer.parseInt(pb[0]), Integer.parseInt(pa[0]));
            if (c1 != 0) {
                return c1;
            }
            return Integer.compare(Integer.parseInt(pb[2]), Integer.parseInt(pa[2]));
        } catch (Exception e) {
            return 0;
        }
    }

    // ==================== 课程增删改 ====================

    public Map<String, Object> createCourse(Map<String, Object> body) {
        Integer classGroupId = intVal(body.get("class_group_id"));
        String name = strVal(body.get("name"));
        String teacher = strVal(body.get("teacher"));
        String location = strVal(body.get("location"));
        Integer dayOfWeek = intVal(body.get("day_of_week"));
        Integer startPeriod = intVal(body.get("start_period"));
        Integer endPeriod = intVal(body.get("end_period"));
        Integer weekStart = intVal(body.get("week_start"));
        Integer weekEnd = intVal(body.get("week_end"));
        String semester = strVal(body.get("semester"));
        Float credit = floatVal(body.get("credit"));
        Integer teacherId = intVal(body.get("teacher_id"));

        if (classGroupId == null || classGroupMapper.selectById(classGroupId) == null) {
            throw BizException.badRequest("班级不存在");
        }
        Course conflict = findConflict(null, classGroupId, semester, dayOfWeek, startPeriod, endPeriod);
        if (conflict != null) {
            throw BizException.badRequest(conflictMessage(conflict));
        }
        Course obj = new Course();
        obj.setClassGroupId(classGroupId);
        obj.setName(name);
        obj.setTeacher(teacher);
        obj.setLocation(location);
        obj.setDayOfWeek(dayOfWeek);
        obj.setStartPeriod(startPeriod);
        obj.setEndPeriod(endPeriod);
        obj.setWeekStart(weekStart);
        obj.setWeekEnd(weekEnd);
        obj.setSemester(semester);
        obj.setCredit(credit);
        obj.setTeacherId(teacherId != null && teacherId != 0 ? teacherId : null);
        courseMapper.insert(obj);
        Course saved = courseMapper.selectById(obj.getId());
        notifyClassCourse(saved.getClassGroupId(), "新增课程安排", scheduleText(saved), saved.getId());
        return academicStudentService.courseOut(saved);
    }

    public Map<String, Object> updateCourse(int courseId, Map<String, Object> payload) {
        Course obj = courseMapper.selectById(courseId);
        if (obj == null) {
            throw BizException.notFound("课程不存在");
        }
        if (payload.containsKey("teacher") && !payload.containsKey("teacher_id")) {
            obj.setTeacherId(null); // resolve_teacher_id 在教师端下线后恒为 None
        }
        int newClassId = payload.containsKey("class_group_id")
                ? (intVal(payload.get("class_group_id")) == null ? obj.getClassGroupId() : intVal(payload.get("class_group_id")))
                : obj.getClassGroupId();
        String newSemester = payload.containsKey("semester")
                ? (strVal(payload.get("semester")) == null ? obj.getSemester() : strVal(payload.get("semester")))
                : obj.getSemester();
        int newDay = payload.containsKey("day_of_week")
                ? (intVal(payload.get("day_of_week")) == null ? obj.getDayOfWeek() : intVal(payload.get("day_of_week")))
                : obj.getDayOfWeek();
        int newStart = payload.containsKey("start_period")
                ? (intVal(payload.get("start_period")) == null ? obj.getStartPeriod() : intVal(payload.get("start_period")))
                : obj.getStartPeriod();
        int newEnd = payload.containsKey("end_period")
                ? (intVal(payload.get("end_period")) == null ? obj.getEndPeriod() : intVal(payload.get("end_period")))
                : obj.getEndPeriod();
        Course conflict = findConflict(courseId, newClassId, newSemester, newDay, newStart, newEnd);
        if (conflict != null) {
            throw BizException.badRequest(conflictMessage(conflict));
        }

        String oldName = obj.getName();
        int oldClassId = obj.getClassGroupId();
        String oldSemester = obj.getSemester();
        boolean scheduleChanged = false;
        for (String key : new String[]{"name", "teacher", "location", "day_of_week", "start_period", "end_period", "week_start", "week_end"}) {
            if (!payload.containsKey(key)) {
                continue;
            }
            Object newVal = payload.get(key);
            Object curVal = switch (key) {
                case "name" -> obj.getName();
                case "teacher" -> obj.getTeacher();
                case "location" -> obj.getLocation();
                case "day_of_week" -> obj.getDayOfWeek();
                case "start_period" -> obj.getStartPeriod();
                case "end_period" -> obj.getEndPeriod();
                case "week_start" -> obj.getWeekStart();
                default -> obj.getWeekEnd();
            };
            if (!valueEquals(curVal, newVal)) {
                scheduleChanged = true;
            }
        }
        // 应用字段
        if (payload.containsKey("class_group_id") && intVal(payload.get("class_group_id")) != null) {
            obj.setClassGroupId(intVal(payload.get("class_group_id")));
        }
        if (payload.containsKey("name") && strVal(payload.get("name")) != null) {
            obj.setName(strVal(payload.get("name")));
        }
        if (payload.containsKey("teacher") && strVal(payload.get("teacher")) != null) {
            obj.setTeacher(strVal(payload.get("teacher")));
        }
        if (payload.containsKey("teacher_id")) {
            obj.setTeacherId(intVal(payload.get("teacher_id")));
        }
        if (payload.containsKey("location") && strVal(payload.get("location")) != null) {
            obj.setLocation(strVal(payload.get("location")));
        }
        if (payload.containsKey("day_of_week") && intVal(payload.get("day_of_week")) != null) {
            obj.setDayOfWeek(intVal(payload.get("day_of_week")));
        }
        if (payload.containsKey("start_period") && intVal(payload.get("start_period")) != null) {
            obj.setStartPeriod(intVal(payload.get("start_period")));
        }
        if (payload.containsKey("end_period") && intVal(payload.get("end_period")) != null) {
            obj.setEndPeriod(intVal(payload.get("end_period")));
        }
        if (payload.containsKey("week_start") && intVal(payload.get("week_start")) != null) {
            obj.setWeekStart(intVal(payload.get("week_start")));
        }
        if (payload.containsKey("week_end") && intVal(payload.get("week_end")) != null) {
            obj.setWeekEnd(intVal(payload.get("week_end")));
        }
        if (payload.containsKey("semester") && strVal(payload.get("semester")) != null) {
            obj.setSemester(strVal(payload.get("semester")));
        }
        if (payload.containsKey("credit")) {
            obj.setCredit(floatVal(payload.get("credit")));
        }
        courseMapper.updateById(obj);

        if (obj.getName() != null && !obj.getName().equals(oldName)) {
            List<Integer> studentIds = userMapper.selectList(new LambdaQueryWrapper<User>()
                            .eq(User::getClassGroupId, oldClassId).eq(User::getRole, "STUDENT"))
                    .stream().map(User::getId).toList();
            if (!studentIds.isEmpty()) {
                gradeMapper.update(null, new LambdaUpdateWrapper<Grade>()
                        .in(Grade::getStudentId, studentIds)
                        .eq(Grade::getSemester, oldSemester)
                        .eq(Grade::getCourseName, oldName)
                        .set(Grade::getCourseName, obj.getName()));
                examMapper.update(null, new LambdaUpdateWrapper<Exam>()
                        .in(Exam::getStudentId, studentIds)
                        .eq(Exam::getCourseName, oldName)
                        .set(Exam::getCourseName, obj.getName()));
            }
        }
        Course saved = courseMapper.selectById(courseId);
        if (scheduleChanged) {
            notifyClassCourse(saved.getClassGroupId(), "课程安排变更", scheduleText(saved), saved.getId());
        }
        return academicStudentService.courseOut(saved);
    }

    public Map<String, Object> batchDeleteCourses(Map<String, Object> body) {
        List<Integer> ids = parseIntList(body.get("ids"));
        List<Map<String, Object>> snapshot = new ArrayList<>();
        int deleted = 0;
        if (!ids.isEmpty()) {
            List<Course> rows = courseMapper.selectList(new LambdaQueryWrapper<Course>().in(Course::getId, ids));
            for (Course row : rows) {
                Map<String, Object> snap = new LinkedHashMap<>();
                snap.put("id", row.getId());
                snap.put("class_group_id", row.getClassGroupId());
                snap.put("text", scheduleText(row));
                snapshot.add(snap);
            }
            deleted = courseMapper.delete(new LambdaQueryWrapper<Course>().in(Course::getId, ids));
        }
        for (Map<String, Object> snap : snapshot) {
            notifyClassCourse((Integer) snap.get("class_group_id"), "课程安排取消",
                    (String) snap.get("text"), (Integer) snap.get("id"));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("deleted", deleted);
        return out;
    }

    public Map<String, Object> deleteCourse(int courseId) {
        Course obj = courseMapper.selectById(courseId);
        if (obj == null) {
            throw BizException.notFound("课程不存在");
        }
        int cgId = obj.getClassGroupId();
        String text = scheduleText(obj);
        courseMapper.deleteById(courseId);
        notifyClassCourse(cgId, "课程安排取消", text, obj.getId());
        return Map.of("ok", true);
    }

    // ==================== 学期列表 / 管理 ====================

    public List<Map<String, Object>> listSemesters() {
        LocalDate today = LocalDate.now();
        int year = today.getYear();
        int month = today.getMonthValue();
        int[] current = (month >= 3 && month <= 8)
                ? new int[]{year - 1, year, 2}
                : new int[]{year, year + 1, 1};
        List<Map<String, Object>> semesters = new ArrayList<>();
        int yStart = current[0];
        int yEnd = current[1];
        int term = current[2];
        for (int i = 0; i < 12; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("value", yStart + "-" + yEnd + "-" + term);
            m.put("label", yStart + "-" + yEnd + " 第" + (term == 1 ? "一" : "二") + "学期");
            semesters.add(m);
            if (term == 1) {
                yStart--;
                yEnd--;
                term = 2;
            } else {
                term = 1;
            }
        }
        Set<String> existing = new HashSet<>();
        for (Map<String, Object> s : semesters) {
            existing.add((String) s.get("value"));
        }
        QueryWrapper<Course> qw = new QueryWrapper<>();
        qw.select("DISTINCT semester").orderByDesc("semester");
        for (Map<String, Object> row : courseMapper.selectMaps(qw)) {
            Object v = row.get("semester");
            if (v != null && !String.valueOf(v).isEmpty() && !existing.contains(String.valueOf(v))) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("value", String.valueOf(v));
                m.put("label", String.valueOf(v));
                semesters.add(m);
                existing.add(String.valueOf(v));
            }
        }
        semesters.sort((a, b) -> compareSemester((String) a.get("value"), (String) b.get("value")));
        for (Map<String, Object> s : semesters) {
            String label = (String) s.get("label");
            if (label != null && !label.contains("第")) {
                String[] parts = ((String) s.get("value")).split("-");
                if (parts.length == 3) {
                    s.put("label", parts[0] + "-" + parts[1] + " 第" + ("1".equals(parts[2]) ? "一" : "二") + "学期");
                }
            }
        }
        return semesters;
    }

    public List<Map<String, Object>> listManagedSemesters() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Semester sem : semesterMapper.selectList(new LambdaQueryWrapper<Semester>().orderByAsc(Semester::getId))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", sem.getId());
            m.put("value", sem.getValue());
            m.put("label", sem.getLabel());
            m.put("managed", true);
            rows.add(m);
        }
        Set<String> existing = new HashSet<>();
        for (Map<String, Object> r : rows) {
            existing.add((String) r.get("value"));
        }
        QueryWrapper<Course> qw = new QueryWrapper<>();
        qw.select("DISTINCT semester");
        for (Map<String, Object> row : courseMapper.selectMaps(qw)) {
            Object vObj = row.get("semester");
            if (vObj == null) {
                continue;
            }
            String v = String.valueOf(vObj);
            if (v.isEmpty() || existing.contains(v)) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", null);
            m.put("value", v);
            m.put("label", fmtSemesterLabel(v));
            m.put("managed", false);
            rows.add(m);
            existing.add(v);
        }
        QueryWrapper<Course> cq = new QueryWrapper<>();
        cq.select("semester", "COUNT(id) AS cnt").groupBy("semester");
        Map<String, Integer> counts = new HashMap<>();
        for (Map<String, Object> row : courseMapper.selectMaps(cq)) {
            Object v = row.get("semester");
            if (v != null) {
                counts.put(String.valueOf(v), ((Number) row.get("cnt")).intValue());
            }
        }
        for (Map<String, Object> r : rows) {
            r.put("course_count", counts.getOrDefault((String) r.get("value"), 0));
        }
        rows.sort((a, b) -> compareManaged((String) a.get("value"), (String) b.get("value")));
        return rows;
    }

    private static String fmtSemesterLabel(String v) {
        if (v != null && v.matches("\\d{4}-\\d{4}-\\d")) {
            String[] parts = v.split("-");
            return parts[0] + "-" + parts[1] + " 第" + ("1".equals(parts[2]) ? "一" : "二") + "学期";
        }
        return v;
    }

    private static int compareManaged(String a, String b) {
        Matcher ma = SEM_RE.matcher(a == null ? "" : a);
        Matcher mb = SEM_RE.matcher(b == null ? "" : b);
        if (ma.matches() && mb.matches()) {
            int c = Integer.compare(Integer.parseInt(mb.group(1)), Integer.parseInt(ma.group(1)));
            if (c != 0) {
                return c;
            }
            return Integer.compare(Integer.parseInt(mb.group(3)), Integer.parseInt(ma.group(3)));
        }
        if (ma.matches()) return -1;
        if (mb.matches()) return 1;
        return 0;
    }

    public Map<String, Object> createSemester(Map<String, Object> body) {
        String year = strVal(body.get("year"));
        if (year == null) {
            year = "";
        }
        year = year.trim();
        if (!YEAR_RE.matcher(year).matches()) {
            throw BizException.badRequest("学年格式不正确，示例：2026-2027");
        }
        Integer term = intVal(body.get("term"));
        if (term == null || (term != 1 && term != 2)) {
            throw BizException.badRequest("学期只能选择第一学期或第二学期");
        }
        String value = year + "-" + term;
        if (semesterMapper.selectCount(new LambdaQueryWrapper<Semester>().eq(Semester::getValue, value)) > 0) {
            throw BizException.badRequest("学期 " + value + " 已存在");
        }
        QueryWrapper<Course> qw = new QueryWrapper<>();
        qw.select("DISTINCT semester");
        for (Map<String, Object> row : courseMapper.selectMaps(qw)) {
            if (value.equals(row.get("semester"))) {
                throw BizException.badRequest("学期 " + value + " 已存在于课程数据中");
            }
        }
        String label = strVal(body.get("label"));
        label = label == null ? "" : label.trim();
        if (label.isEmpty()) {
            label = year + " 第" + (term == 1 ? "一" : "二") + "学期";
        }
        Semester sem = new Semester();
        sem.setValue(value);
        sem.setLabel(label);
        semesterMapper.insert(sem);
        Semester saved = semesterMapper.selectById(sem.getId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", saved.getId());
        out.put("value", saved.getValue());
        out.put("label", saved.getLabel());
        out.put("course_count", 0);
        return out;
    }

    public Map<String, Object> updateSemester(int semesterId, Map<String, Object> body) {
        Semester sem = semesterMapper.selectById(semesterId);
        if (sem == null) {
            throw BizException.notFound("学期配置不存在");
        }
        String label = strVal(body.get("label"));
        label = label == null ? "" : label.trim();
        if (label.isEmpty()) {
            throw BizException.badRequest("显示名称不能为空");
        }
        sem.setLabel(label);
        semesterMapper.updateById(sem);
        Semester saved = semesterMapper.selectById(semesterId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", saved.getId());
        out.put("value", saved.getValue());
        out.put("label", saved.getLabel());
        return out;
    }

    public Map<String, Object> deleteSemester(int semesterId) {
        Semester sem = semesterMapper.selectById(semesterId);
        if (sem == null) {
            throw BizException.notFound("学期配置不存在");
        }
        Long count = courseMapper.selectCount(new LambdaQueryWrapper<Course>().eq(Course::getSemester, sem.getValue()));
        if (count != null && count > 0) {
            throw BizException.badRequest("该学期已有 " + count + " 门课程，请先删除课程后再删除学期");
        }
        semesterMapper.deleteById(semesterId);
        return Map.of("ok", true);
    }

    // ==================== 课程表 Excel 导入 ====================

    public Map<String, Object> importCourses(MultipartFile file, int collegeId, String semester) {
        College college = collegeMapper.selectById(collegeId);
        if (college == null) {
            throw BizException.badRequest("学院不存在");
        }
        List<Integer> majorIds = majorMapper.selectList(new LambdaQueryWrapper<Major>()
                .eq(Major::getCollegeId, collegeId)).stream().map(Major::getId).toList();
        List<ClassGroup> classGroups = majorIds.isEmpty() ? List.of()
                : classGroupMapper.selectList(new LambdaQueryWrapper<ClassGroup>().in(ClassGroup::getMajorId, majorIds));
        Map<String, Integer> cgMap = new LinkedHashMap<>();
        Map<Integer, Major> majorMap = new HashMap<>();
        for (Major m : majorMapper.selectList(null)) {
            majorMap.put(m.getId(), m);
        }
        for (ClassGroup cg : classGroups) {
            cgMap.put(cg.getName(), cg.getId());
            String shortName = cg.getName();
            Major major = majorMap.get(cg.getMajorId());
            if (major != null && major.getName() != null) {
                shortName = shortName.replace(major.getName(), "").trim();
            }
            if (!shortName.isEmpty() && !shortName.equals(cg.getName())) {
                cgMap.put(shortName, cg.getId());
            }
        }

        List<String> matchedClasses = new ArrayList<>(cgMap.keySet());
        List<String> unmatchedClasses = new ArrayList<>();
        List<Map<String, Object>> errors = new ArrayList<>();
        int total = 0;
        int created = 0;
        int skipped = 0;

        try {
            byte[] contents = file.getBytes();
            try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(contents))) {
                Sheet ws = wb.getSheetAt(0);
                if (ws.getLastRowNum() < 1) {
                    throw BizException.badRequest("Excel 文件为空（至少需要表头行和一行数据）");
                }
                DataFormatter fmt = new DataFormatter();
                Row headerRow = ws.getRow(0);
                List<String> headers = new ArrayList<>();
                int headerCells = headerRow == null ? 0 : headerRow.getLastCellNum();
                for (int i = 0; i < headerCells; i++) {
                    headers.add(headerRow.getCell(i) == null ? "" : fmt.formatCellValue(headerRow.getCell(i)).trim());
                }
                int idxClass = findCol(headers, "班级名称", "班级", "className", "class_name", "classname");
                int idxName = findCol(headers, "课程名称", "课程", "courseName", "course_name", "coursename", "name");
                int idxTeacher = findCol(headers, "授课教师", "教师", "teacher");
                int idxLocation = findCol(headers, "上课地点", "教室", "地点", "location", "classroom");
                int idxDay = findCol(headers, "星期", "day_of_week", "day");
                int idxStart = findCol(headers, "开始节次", "start_period", "start");
                int idxEnd = findCol(headers, "结束节次", "end_period", "end");
                int idxWs = findCol(headers, "开始周", "week_start", "weekstart");
                int idxWe = findCol(headers, "结束周", "week_end", "weekend");
                int idxCredit = findCol(headers, "学分", "credit");
                if (idxClass < 0 || idxName < 0) {
                    throw BizException.badRequest("Excel 缺少必要列：班级名称、课程名称");
                }

                for (int r = 1; r <= ws.getLastRowNum(); r++) {
                    Row row = ws.getRow(r);
                    if (row == null) {
                        continue;
                    }
                    int rowIdx = r + 1;
                    try {
                        String className = cellStr(row, idxClass, fmt);
                        String courseName = cellStr(row, idxName, fmt);
                        if (className == null || className.isEmpty() || courseName == null || courseName.isEmpty()) {
                            errors.add(rowError(rowIdx, "班级名称或课程名称为空"));
                            continue;
                        }
                        Integer cgId = cgMap.get(className);
                        if (cgId == null) {
                            for (Map.Entry<String, Integer> e : cgMap.entrySet()) {
                                if (e.getKey().contains(className) || className.contains(e.getKey())) {
                                    cgId = e.getValue();
                                    break;
                                }
                            }
                        }
                        if (cgId == null) {
                            if (!unmatchedClasses.contains(className)) {
                                unmatchedClasses.add(className);
                            }
                            errors.add(rowError(rowIdx, "未匹配到班级「" + className + "」"));
                            continue;
                        }
                        String teacher = idxTeacher >= 0 ? plainText(row, idxTeacher, fmt) : null;
                        if (teacher == null || teacher.isEmpty()) {
                            teacher = "未知";
                        }
                        String location = idxLocation >= 0 ? plainText(row, idxLocation, fmt) : null;
                        if (location == null || location.isEmpty()) {
                            location = "待定";
                        }

                        Cell dayCell = idxDay >= 0 ? row.getCell(idxDay) : null;
                        int dayOfWeek = 1;
                        if (dayCell != null) {
                            if (dayCell.getCellType() == CellType.STRING) {
                                String raw = dayCell.getStringCellValue().trim().replace("星期", "").replace("周", "");
                                Map<String, Integer> dayMap = Map.ofEntries(
                                        Map.entry("一", 1), Map.entry("二", 2), Map.entry("三", 3),
                                        Map.entry("四", 4), Map.entry("五", 5), Map.entry("六", 6),
                                        Map.entry("日", 7), Map.entry("天", 7),
                                        Map.entry("1", 1), Map.entry("2", 2), Map.entry("3", 3), Map.entry("4", 4),
                                        Map.entry("5", 5), Map.entry("6", 6), Map.entry("7", 7));
                                dayOfWeek = dayMap.getOrDefault(raw, 1);
                            } else if (dayCell.getCellType() == CellType.NUMERIC) {
                                dayOfWeek = (int) dayCell.getNumericCellValue();
                            }
                        }
                        if (dayOfWeek < 1 || dayOfWeek > 7) {
                            errors.add(rowError(rowIdx, "无效的星期值「" + fmt.formatCellValue(dayCell) + "」"));
                            continue;
                        }

                        int startPeriod = numOr(row, idxStart, 1);
                        int endPeriod = numOr(row, idxEnd, 2);
                        int weekStart = numOr(row, idxWs, 1);
                        int weekEnd = numOr(row, idxWe, 16);
                        Float credit = idxCredit >= 0 && row.getCell(idxCredit) != null
                                ? (float) numDouble(row, idxCredit) : null;

                        total++;

                        Long dup = courseMapper.selectCount(new LambdaQueryWrapper<Course>()
                                .eq(Course::getClassGroupId, cgId)
                                .eq(Course::getSemester, semester)
                                .eq(Course::getName, courseName)
                                .eq(Course::getDayOfWeek, dayOfWeek)
                                .eq(Course::getStartPeriod, startPeriod));
                        if (dup != null && dup > 0) {
                            skipped++;
                            errors.add(rowError(rowIdx, "已存在相同课程「" + courseName + "」，跳过"));
                            continue;
                        }
                        Course obj = new Course();
                        obj.setClassGroupId(cgId);
                        obj.setSemester(semester);
                        obj.setName(courseName);
                        obj.setTeacher(teacher);
                        obj.setTeacherId(null);
                        obj.setLocation(location);
                        obj.setDayOfWeek(dayOfWeek);
                        obj.setStartPeriod(startPeriod);
                        obj.setEndPeriod(endPeriod);
                        obj.setWeekStart(weekStart);
                        obj.setWeekEnd(weekEnd);
                        obj.setCredit(credit);
                        courseMapper.insert(obj);
                        created++;
                    } catch (Exception e) {
                        errors.add(rowError(rowIdx, e.getMessage() == null ? String.valueOf(e) : e.getMessage()));
                    }
                }
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("解析 Excel 失败：" + e.getMessage());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("created", created);
        out.put("skipped", skipped);
        out.put("errors", errors);
        out.put("matched_classes", matchedClasses);
        out.put("unmatched_classes", unmatchedClasses);
        return out;
    }

    // ==================== 内部工具 ====================

    private Course findConflict(Integer excludeId, int classGroupId, String semester, int dayOfWeek, int startPeriod, int endPeriod) {
        LambdaQueryWrapper<Course> q = new LambdaQueryWrapper<Course>()
                .eq(Course::getClassGroupId, classGroupId)
                .eq(Course::getSemester, semester)
                .eq(Course::getDayOfWeek, dayOfWeek)
                .le(Course::getStartPeriod, endPeriod)
                .ge(Course::getEndPeriod, startPeriod);
        if (excludeId != null) {
            q.ne(Course::getId, excludeId);
        }
        q.last("LIMIT 1");
        return courseMapper.selectOne(q);
    }

    private static String conflictMessage(Course conflict) {
        return "时间冲突：与课程「" + conflict.getName() + "」(第" + conflict.getStartPeriod()
                + "-" + conflict.getEndPeriod() + "节)重叠";
    }

    private static String scheduleText(Course c) {
        return c.getName() + "：周" + c.getDayOfWeek() + " 第" + c.getStartPeriod() + "-" + c.getEndPeriod()
                + "节，" + c.getLocation() + "，第" + c.getWeekStart() + "-" + c.getWeekEnd() + "周";
    }

    private void notifyClassCourse(int classGroupId, String title, String content, Integer relatedId) {
        List<Integer> studentIds = userMapper.selectList(new LambdaQueryWrapper<User>()
                        .eq(User::getRole, "STUDENT").eq(User::getClassGroupId, classGroupId))
                .stream().map(User::getId).toList();
        if (!studentIds.isEmpty()) {
            notificationService.sendBatchNotifications(studentIds, title, content,
                    NotificationService.TYPE_SYSTEM, "/student/schedule?tab=schedule",
                    relatedId, null, NotificationService.LEVEL_NORMAL);
        }
    }

    private static int findCol(List<String> headers, String... keys) {
        for (int i = 0; i < headers.size(); i++) {
            String h = headers.get(i) == null ? "" : headers.get(i).toLowerCase().replace(" ", "").replace("_", "");
            for (String k : keys) {
                if (k.toLowerCase().replace(" ", "").replace("_", "").equals(h)) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static Map<String, Object> rowError(int row, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("row", row);
        m.put("msg", msg);
        return m;
    }

    private static String cellStr(Row row, int idx, DataFormatter fmt) {
        if (idx < 0) {
            return null;
        }
        Cell cell = row.getCell(idx);
        if (cell == null) {
            return null;
        }
        String v = fmt.formatCellValue(cell);
        return v == null ? null : v.trim();
    }

    private static String plainText(Row row, int idx, DataFormatter fmt) {
        String v = cellStr(row, idx, fmt);
        return v == null ? "" : v;
    }

    private static int numOr(Row row, int idx, int dft) {
        if (idx < 0) {
            return dft;
        }
        Cell cell = row.getCell(idx);
        if (cell == null) {
            return dft;
        }
        if (cell.getCellType() == CellType.NUMERIC) {
            return (int) cell.getNumericCellValue();
        }
        String s = new DataFormatter().formatCellValue(cell).trim();
        if (s.isEmpty()) {
            return dft;
        }
        try {
            return (int) Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return dft;
        }
    }

    private static double numDouble(Row row, int idx) {
        Cell cell = row.getCell(idx);
        if (cell == null) {
            return 0;
        }
        if (cell.getCellType() == CellType.NUMERIC) {
            return cell.getNumericCellValue();
        }
        try {
            return Double.parseDouble(new DataFormatter().formatCellValue(cell).trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static Integer intVal(Object o) {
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

    private static Float floatVal(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.floatValue();
        }
        try {
            return Float.parseFloat(String.valueOf(o).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static String strVal(Object o) {
        if (o == null) {
            return null;
        }
        return String.valueOf(o);
    }

    private static boolean valueEquals(Object cur, Object neu) {
        if (cur == null && neu == null) {
            return true;
        }
        if (cur == null || neu == null) {
            return false;
        }
        if (cur instanceof Number && neu instanceof Number) {
            return ((Number) cur).doubleValue() == ((Number) neu).doubleValue();
        }
        return Objects.equals(String.valueOf(cur), String.valueOf(neu));
    }

    @SuppressWarnings("unchecked")
    private static List<Integer> parseIntList(Object o) {
        List<Integer> out = new ArrayList<>();
        if (o instanceof List<?> list) {
            for (Object x : list) {
                Integer v = intVal(x);
                if (v != null) {
                    out.add(v);
                }
            }
        }
        return out;
    }
}
