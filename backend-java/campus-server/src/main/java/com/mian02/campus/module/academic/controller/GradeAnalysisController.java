package com.mian02.campus.module.academic.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.academic.service.GradeAnalysisService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 成绩分析：/api/academic/analysis/{student_id} 与 /api/academic/analysis/class/{class_id} */
@RestController
@RequestMapping("/api/academic/analysis")
@RequiredArgsConstructor
public class GradeAnalysisController {

    private final GradeAnalysisService analysisService;

    @GetMapping("/class/{class_id}")
    public Map<String, Object> classAnalysis(@PathVariable("class_id") int classId, Authentication authentication) {
        return analysisService.analyzeClass(classId, (AuthenticatedUser) authentication.getPrincipal());
    }

    @GetMapping("/{student_id}")
    public Map<String, Object> studentAnalysis(@PathVariable("student_id") int studentId, Authentication authentication) {
        return analysisService.analyzeStudent(studentId, (AuthenticatedUser) authentication.getPrincipal());
    }
}
