package com.mian02.campus.module.profile.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.profile.service.StudentInsightService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 学情诊断：GET /api/teacher/students/{student_id}/insight
 * 教师端已下线后，该接口路径保留给管理端学生详情页调用（安全规则 roles=admin）。
 */
@RestController
@RequestMapping("/api/teacher")
@RequiredArgsConstructor
public class TeacherInsightController {

    private final StudentInsightService insightService;

    @GetMapping("/students/{student_id}/insight")
    public Map<String, Object> studentInsight(@PathVariable("student_id") int studentId,
                                              @RequestParam(name = "days", defaultValue = "30") int days,
                                              Authentication authentication) {
        AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
        int d = Math.max(1, Math.min(180, days));
        return insightService.getInsight(user.id(), user.role(), studentId, d);
    }
}
