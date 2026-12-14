package com.mian02.campus.module.academic.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.academic.service.AdminGradesService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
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

/** 管理端成绩与考试（/api/admin/grades*、/api/admin/exams*、/api/admin/class-groups/{id}/teaching） */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminGradesController {

    private final AdminGradesService service;

    @GetMapping("/class-groups/{class_group_id}/teaching")
    public Map<String, Object> classTeaching(@PathVariable("class_group_id") int classGroupId,
                                             @RequestParam("semester") String semester) {
        if (semester == null || semester.isEmpty() || semester.length() > 20) {
            throw com.mian02.campus.common.exception.BizException.unprocessable("semester 长度需在 1-20 之间");
        }
        return service.classTeaching(classGroupId, semester);
    }

    @PostMapping("/grades/notify")
    public Map<String, Object> notifyGrades(@RequestBody Map<String, Object> body, Authentication authentication) {
        List<Integer> ids = body.get("student_ids") instanceof List<?> list
                ? list.stream().filter(x -> x instanceof Number).map(x -> ((Number) x).intValue()).toList()
                : List.of();
        String semester = body.get("semester") == null ? "" : String.valueOf(body.get("semester"));
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return service.notifyGrades(ids, semester, (int) adminId);
    }

    @GetMapping("/grades")
    public List<Map<String, Object>> listGrades(
            @RequestParam(name = "student_id", required = false) Integer studentId,
            @RequestParam(name = "semester", required = false) String semester,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "limit", defaultValue = "200") int limit) {
        return service.listGrades(studentId, semester, keyword, limit);
    }

    @PutMapping("/grades/{grade_id}")
    public Map<String, Object> updateGrade(@PathVariable("grade_id") int gradeId, @RequestBody Map<String, Object> body) {
        return service.updateGrade(gradeId, body);
    }

    @DeleteMapping("/grades/{grade_id}")
    public Map<String, Object> deleteGrade(@PathVariable("grade_id") int gradeId) {
        return service.deleteGrade(gradeId);
    }

    @PostMapping("/grades/import")
    public Map<String, Object> importGrades(@RequestParam("file") MultipartFile file,
                                            @RequestParam(name = "semester", required = false) String semester) {
        return service.importGrades(file, semester);
    }

    @GetMapping("/exams")
    public List<Map<String, Object>> listExams(
            @RequestParam(name = "student_id", required = false) Integer studentId,
            @RequestParam(name = "class_group_id", required = false) Integer classGroupId,
            @RequestParam(name = "limit", defaultValue = "500") int limit) {
        return service.listExams(studentId, classGroupId, limit);
    }

    @PostMapping("/exams")
    public Map<String, Object> createExam(@RequestBody Map<String, Object> body, Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return service.createExam(body, (int) adminId);
    }

    @PutMapping("/exams/{exam_id}")
    public Map<String, Object> updateExam(@PathVariable("exam_id") int examId,
                                          @RequestBody Map<String, Object> body,
                                          Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return service.updateExam(examId, body, (int) adminId);
    }

    @DeleteMapping("/exams/{exam_id}")
    public Map<String, Object> deleteExam(@PathVariable("exam_id") int examId, Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return service.deleteExam(examId, (int) adminId);
    }

    @PostMapping("/exams/import")
    public Map<String, Object> importExams(@RequestParam("file") MultipartFile file) {
        return service.importExams(file);
    }
}
