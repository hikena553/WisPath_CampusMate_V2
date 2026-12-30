package com.mian02.campus.module.ai.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.ai.service.MentorService;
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

/**
 * AI 成长导师场景配置（对应 Python app/api/mentor.py）：
 * - GET /api/mentor/scenes：登录用户读取启用场景；
 * - /api/admin/mentor/scenes*：管理员维护场景与提示词版本（路由鉴权由 route-rules.json 限定）。
 */
@RestController
@RequiredArgsConstructor
public class MentorController {

    private final MentorService mentorService;

    @GetMapping("/api/mentor/scenes")
    public List<Map<String, Object>> listEnabledScenes() {
        return mentorService.listEnabled();
    }

    @GetMapping("/api/admin/mentor/scenes")
    public List<Map<String, Object>> adminListScenes() {
        return mentorService.adminList();
    }

    @PostMapping("/api/admin/mentor/scenes")
    public Map<String, Object> adminCreateScene(@RequestBody(required = false) Map<String, Object> body,
                                                Authentication authentication) {
        return mentorService.create(currentUserId(authentication), body);
    }

    @PutMapping("/api/admin/mentor/scenes/{scene_id}")
    public Map<String, Object> adminUpdateScene(@PathVariable("scene_id") int sceneId,
                                                @RequestBody(required = false) Map<String, Object> body,
                                                Authentication authentication) {
        return mentorService.update(currentUserId(authentication), sceneId, body);
    }

    @DeleteMapping("/api/admin/mentor/scenes/{scene_id}")
    public Map<String, Object> adminDeleteScene(@PathVariable("scene_id") int sceneId) {
        return mentorService.delete(sceneId);
    }

    @GetMapping("/api/admin/mentor/scenes/{scene_id}/versions")
    public List<Map<String, Object>> adminSceneVersions(@PathVariable("scene_id") int sceneId) {
        return mentorService.versions(sceneId);
    }

    private static int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
