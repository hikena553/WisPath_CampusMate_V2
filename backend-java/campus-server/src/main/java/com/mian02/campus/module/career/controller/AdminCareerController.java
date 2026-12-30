package com.mian02.campus.module.career.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.career.service.CareerService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 管理端 · 就业平台管控（/api/admin/career）：平台启停 / 排序 / 入口模板 CRUD 与投递看板。
 * 路由鉴权在 route-rules.json 中登记为仅 admin，Controller 内再做一次角色兜底校验。
 */
@RestController
@RequestMapping("/api/admin/career")
@RequiredArgsConstructor
public class AdminCareerController {

    private final CareerService careerService;

    @GetMapping("/platforms")
    public List<Map<String, Object>> platforms(
            @RequestParam(value = "category", required = false) String category,
            Authentication authentication) {
        requireAdmin(authentication);
        return careerService.listPlatforms(category, true);
    }

    @PostMapping("/platforms")
    public Map<String, Object> createPlatform(@RequestBody Map<String, Object> body,
                                              Authentication authentication) {
        requireAdmin(authentication);
        return careerService.createPlatform(body);
    }

    @PatchMapping("/platforms/{platform_id}")
    public Map<String, Object> updatePlatform(@PathVariable("platform_id") int platformId,
                                              @RequestBody Map<String, Object> body,
                                              Authentication authentication) {
        requireAdmin(authentication);
        return careerService.updatePlatform(platformId, body);
    }

    @DeleteMapping("/platforms/{platform_id}")
    public Map<String, Object> deletePlatform(@PathVariable("platform_id") int platformId,
                                              Authentication authentication) {
        requireAdmin(authentication);
        return careerService.deletePlatform(platformId);
    }

    @GetMapping("/stats")
    public Map<String, Object> stats(Authentication authentication) {
        requireAdmin(authentication);
        return careerService.adminStats();
    }

    private static void requireAdmin(Authentication authentication) {
        Object principal = authentication == null ? null : authentication.getPrincipal();
        if (!(principal instanceof AuthenticatedUser user) || user.role() == null
                || !"ADMIN".equalsIgnoreCase(user.role())) {
            throw com.mian02.campus.common.exception.BizException.forbidden("仅管理员可操作");
        }
    }
}
