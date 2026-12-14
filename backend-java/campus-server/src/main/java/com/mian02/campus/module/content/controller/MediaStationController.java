package com.mian02.campus.module.content.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.content.service.MediaAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 管理端 · 绵小城 AI 资讯站图谱（资讯站 → 资讯账号 → 资讯源连接线）。 */
@RestController
@RequestMapping("/api/admin/media")
@RequiredArgsConstructor
public class MediaStationController {

    private final MediaAdminService mediaAdminService;

    @GetMapping("/station")
    public Map<String, Object> station(Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return mediaAdminService.getStation();
    }

    @PatchMapping("/station")
    public Map<String, Object> updateStation(@RequestBody Map<String, Object> body,
                                             Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return mediaAdminService.updateStation(body);
    }

    @GetMapping("/graph")
    public Map<String, Object> graph(Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return mediaAdminService.graph();
    }

    @PatchMapping("/accounts/{account_id}/station-link")
    public Map<String, Object> toggleStationLink(@PathVariable("account_id") int accountId,
                                                 @RequestBody Map<String, Object> body,
                                                 Authentication authentication) {
        FeedController.requireAdmin(authentication);
        if (!(body.get("connected") instanceof Boolean connected)) {
            throw BizException.unprocessable("connected 必填");
        }
        return mediaAdminService.setStationConnected(accountId, connected);
    }

    @PostMapping("/accounts/{account_id}/source-links")
    public Map<String, Object> createSourceLink(@PathVariable("account_id") int accountId,
                                                @RequestBody Map<String, Object> body,
                                                Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return mediaAdminService.createSourceLink(accountId, body);
    }

    @PatchMapping("/source-links/{link_id}")
    public Map<String, Object> updateSourceLink(@PathVariable("link_id") int linkId,
                                                @RequestBody Map<String, Object> body,
                                                Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return mediaAdminService.updateSourceLink(linkId, body);
    }

    @DeleteMapping("/source-links/{link_id}")
    public Map<String, Object> deleteSourceLink(@PathVariable("link_id") int linkId,
                                                Authentication authentication) {
        FeedController.requireAdmin(authentication);
        mediaAdminService.deleteSourceLink(linkId);
        return Map.of("message", "deleted");
    }
}
