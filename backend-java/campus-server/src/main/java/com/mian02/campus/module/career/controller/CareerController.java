package com.mian02.campus.module.career.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.career.service.CareerHotRankService;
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
 * 学生端 · 就业投递（阶段一）：就业平台目录、招考/兼职资讯、我的投递与统计。
 * 路由前缀 /api/career 为 Java 新增业务域，鉴权默认要求登录（见 SecurityConfig fail-closed）。
 */
@RestController
@RequestMapping("/api/career")
@RequiredArgsConstructor
public class CareerController {

    private final CareerService careerService;
    private final CareerHotRankService hotRankService;

    @GetMapping("/platforms")
    public List<Map<String, Object>> platforms(
            @RequestParam(value = "category", required = false) String category) {
        return careerService.listPlatforms(category, false);
    }

    @GetMapping("/notices")
    public List<Map<String, Object>> notices(
            @RequestParam(value = "notice_type", defaultValue = "all") String noticeType,
            @RequestParam(value = "q", defaultValue = "") String q,
            @RequestParam(value = "limit", defaultValue = "30") int limit) {
        return careerService.listNotices(noticeType, q, limit);
    }

    @GetMapping("/hot-rank")
    public Map<String, Object> hotRank(
            @RequestParam(value = "type", defaultValue = "all") String type,
            @RequestParam(value = "q", defaultValue = "") String q,
            @RequestParam(value = "platform_id", required = false) Integer platformId,
            @RequestParam(value = "limit", defaultValue = "30") int limit) {
        return hotRankService.listHotRank(type, q, platformId, limit);
    }

    @GetMapping("/applications")
    public List<Map<String, Object>> applications(Authentication authentication) {
        return careerService.listApplications(userId(authentication));
    }

    @PostMapping("/applications")
    public Map<String, Object> createApplication(@RequestBody Map<String, Object> body,
                                                 Authentication authentication) {
        return careerService.createApplication(userId(authentication), body);
    }

    @PatchMapping("/applications/{application_id}")
    public Map<String, Object> updateApplication(@PathVariable("application_id") int applicationId,
                                                 @RequestBody Map<String, Object> body,
                                                 Authentication authentication) {
        return careerService.updateApplication(userId(authentication), applicationId, body);
    }

    @DeleteMapping("/applications/{application_id}")
    public Map<String, Object> deleteApplication(@PathVariable("application_id") int applicationId,
                                                 Authentication authentication) {
        return careerService.deleteApplication(userId(authentication), applicationId);
    }

    @GetMapping("/applications/stats")
    public Map<String, Object> applicationStats(Authentication authentication) {
        return careerService.applicationStats(userId(authentication));
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
