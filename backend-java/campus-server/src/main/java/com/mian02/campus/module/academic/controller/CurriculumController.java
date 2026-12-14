package com.mian02.campus.module.academic.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.academic.service.CurriculumService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 学生端培养方案与学分审计（复刻 Python app/api/curriculum.py 的 2 个端点） */
@RestController
@RequestMapping("/api/academic")
@RequiredArgsConstructor
public class CurriculumController {

    private final CurriculumService curriculumService;

    @GetMapping("/curriculum")
    public Map<String, Object> myCurriculum(Authentication authentication) {
        return curriculumService.myCurriculum(((AuthenticatedUser) authentication.getPrincipal()).id());
    }

    @GetMapping("/credit-audit")
    public Map<String, Object> myCreditAudit(Authentication authentication) {
        return curriculumService.myCurriculum(((AuthenticatedUser) authentication.getPrincipal()).id());
    }
}
