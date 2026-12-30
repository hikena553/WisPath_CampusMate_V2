package com.mian02.campus.module.enterprise.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.enterprise.service.EnterpriseService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 企业端工作台（阶段三）：仅企业角色可访问，学生 / 管理员由接口层与安全规则双重拦截 */
@RestController
@RequestMapping("/api/enterprise")
@RequiredArgsConstructor
public class EnterpriseController {

    private final EnterpriseService enterpriseService;

    @GetMapping("/overview")
    public Map<String, Object> overview(Authentication authentication) {
        return enterpriseService.overview(userId(authentication));
    }

    @PutMapping("/profile")
    public Map<String, Object> updateProfile(@RequestBody Map<String, Object> body, Authentication authentication) {
        return enterpriseService.updateProfile(userId(authentication), body);
    }

    private static long userId(Authentication authentication) {
        return ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
