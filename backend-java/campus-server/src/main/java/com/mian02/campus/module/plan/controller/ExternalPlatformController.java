package com.mian02.campus.module.plan.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.plan.service.ExternalPlatformService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 外部学习平台（/api/platforms + /api/admin/platforms 9 个端点） */
@RestController
@RequiredArgsConstructor
public class ExternalPlatformController {

    private final ExternalPlatformService platformService;

    @GetMapping("/api/platforms/catalog")
    public Map<String, Object> catalog() {
        return platformService.catalog();
    }

    @PostMapping("/api/platforms/validate")
    public Map<String, Object> validateUrl(@RequestBody Map<String, Object> body, Authentication authentication) {
        return platformService.validateUrl(userId(authentication), body);
    }

    @GetMapping("/api/platforms")
    public List<Map<String, Object>> listPlatforms(Authentication authentication) {
        return platformService.listPlatforms(userId(authentication));
    }

    @PostMapping("/api/platforms")
    public Map<String, Object> addMyPlatform(@RequestBody Map<String, Object> body, Authentication authentication) {
        return platformService.addMyPlatform(userId(authentication), body);
    }

    @DeleteMapping("/api/platforms/{platform_id}")
    public Map<String, Object> deleteMyPlatform(@PathVariable("platform_id") int platformId,
                                                Authentication authentication) {
        return platformService.deleteMyPlatform(userId(authentication), platformId);
    }

    @GetMapping("/api/admin/platforms")
    public List<Map<String, Object>> adminList() {
        return platformService.adminList();
    }

    @PostMapping("/api/admin/platforms")
    public Map<String, Object> adminCreate(@RequestBody Map<String, Object> body) {
        return platformService.adminCreate(body);
    }

    @PutMapping("/api/admin/platforms/{platform_id}")
    public Map<String, Object> adminUpdate(@PathVariable("platform_id") int platformId,
                                           @RequestBody Map<String, Object> body) {
        return platformService.adminUpdate(platformId, body);
    }

    @DeleteMapping("/api/admin/platforms/{platform_id}")
    public Map<String, Object> adminDelete(@PathVariable("platform_id") int platformId) {
        return platformService.adminDelete(platformId);
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
