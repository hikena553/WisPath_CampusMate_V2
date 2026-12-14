package com.mian02.campus.module.academic.controller;

import com.mian02.campus.module.academic.service.AdminCourseService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/** 管理端课程表与学期管理（/api/admin/courses*、/api/admin/semesters*） */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminCoursesController {

    private final AdminCourseService courseService;

    // ==================== 课程 ====================

    @GetMapping("/courses")
    public List<Map<String, Object>> listCourses(
            @RequestParam(name = "class_group_id", required = false) Integer classGroupId,
            @RequestParam(name = "semester", required = false) String semester,
            @RequestParam(name = "college_id", required = false) Integer collegeId,
            @RequestParam(name = "major_id", required = false) Integer majorId) {
        return courseService.listCourses(classGroupId, semester, collegeId, majorId);
    }

    @GetMapping("/courses/summary")
    public Map<String, Object> coursesSummary(
            @RequestParam(name = "semester", required = false) String semester,
            @RequestParam(name = "college_id", required = false) Integer collegeId,
            @RequestParam(name = "major_id", required = false) Integer majorId) {
        return courseService.coursesSummary(semester, collegeId, majorId);
    }

    @PostMapping("/courses")
    public Map<String, Object> createCourse(@RequestBody Map<String, Object> body) {
        return courseService.createCourse(body);
    }

    @PutMapping("/courses/{course_id}")
    public Map<String, Object> updateCourse(@PathVariable("course_id") int courseId,
                                            @RequestBody Map<String, Object> body) {
        return courseService.updateCourse(courseId, body);
    }

    @DeleteMapping("/courses/batch")
    public Map<String, Object> batchDelete(@RequestBody Map<String, Object> body) {
        return courseService.batchDeleteCourses(body);
    }

    @DeleteMapping("/courses/{course_id}")
    public Map<String, Object> deleteCourse(@PathVariable("course_id") int courseId) {
        return courseService.deleteCourse(courseId);
    }

    @PostMapping("/courses/import")
    public Map<String, Object> importCourses(@RequestParam("file") MultipartFile file,
                                             @RequestParam("college_id") int collegeId,
                                             @RequestParam("semester") String semester) {
        return courseService.importCourses(file, collegeId, semester);
    }

    // ==================== 学期 ====================

    @GetMapping("/semesters")
    public List<Map<String, Object>> listSemesters() {
        return courseService.listSemesters();
    }

    @GetMapping("/semesters/managed")
    public List<Map<String, Object>> listManagedSemesters() {
        return courseService.listManagedSemesters();
    }

    @PostMapping("/semesters")
    public Map<String, Object> createSemester(@RequestBody Map<String, Object> body) {
        return courseService.createSemester(body);
    }

    @PutMapping("/semesters/{semester_id}")
    public Map<String, Object> updateSemester(@PathVariable("semester_id") int semesterId,
                                              @RequestBody Map<String, Object> body) {
        return courseService.updateSemester(semesterId, body);
    }

    @DeleteMapping("/semesters/{semester_id}")
    public Map<String, Object> deleteSemester(@PathVariable("semester_id") int semesterId) {
        return courseService.deleteSemester(semesterId);
    }
}
