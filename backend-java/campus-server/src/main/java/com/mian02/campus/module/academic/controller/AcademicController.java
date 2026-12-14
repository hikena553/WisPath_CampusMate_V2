package com.mian02.campus.module.academic.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.academic.service.AcademicStudentService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 学业中心（学生/管理端共用）：/api/academic/* 7 个端点 */
@RestController
@RequestMapping("/api/academic")
@RequiredArgsConstructor
public class AcademicController {

    private final AcademicStudentService academicService;

    public record SemesterGoalBody(Double targetGpa) {
    }

    @GetMapping("/semester-goals")
    public List<Map<String, Object>> listSemesterGoals(Authentication authentication) {
        return academicService.listSemesterGoals(principal(authentication).id());
    }

    @PutMapping("/semester-goals/{semester}")
    public Map<String, Object> saveSemesterGoal(@PathVariable("semester") String semester,
                                                @RequestBody SemesterGoalBody body,
                                                Authentication authentication) {
        return academicService.saveSemesterGoal(principal(authentication).id(), semester, body.targetGpa());
    }

    @GetMapping("/courses")
    public List<Map<String, Object>> listCourses(
            @RequestParam(name = "semester", required = false) String semester,
            Authentication authentication) {
        return academicService.listCourses(principal(authentication), semester);
    }

    @GetMapping("/semesters")
    public List<Map<String, Object>> listSemesters(Authentication authentication) {
        return academicService.listSemesters(principal(authentication));
    }

    @GetMapping("/grades")
    public List<Map<String, Object>> listGrades(
            @RequestParam(name = "student_id", required = false) Integer studentId,
            Authentication authentication) {
        return academicService.listGrades(principal(authentication), studentId);
    }

    @GetMapping("/course-progress")
    public Map<String, Object> courseProgress(
            @RequestParam(name = "semester", required = false) String semester,
            @RequestParam(name = "student_id", required = false) Integer studentId,
            Authentication authentication) {
        return academicService.courseProgress(principal(authentication), semester, studentId);
    }

    @GetMapping("/exams")
    public List<Map<String, Object>> listExams(
            @RequestParam(name = "student_id", required = false) Integer studentId,
            Authentication authentication) {
        return academicService.listExams(principal(authentication), studentId);
    }

    private static AuthenticatedUser principal(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }
}
