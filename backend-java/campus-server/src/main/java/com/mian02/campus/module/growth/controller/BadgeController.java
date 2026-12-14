package com.mian02.campus.module.growth.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.growth.service.BadgeService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 勋章与个人主页（/api/badges 6 个端点） */
@RestController
@RequestMapping("/api/badges")
@RequiredArgsConstructor
public class BadgeController {

    private final BadgeService badgeService;

    @GetMapping("/me")
    public Map<String, Object> myWall(Authentication authentication) {
        return badgeService.wallFor(principal(authentication).id());
    }

    @PostMapping("/sync")
    public Map<String, Object> sync(Authentication authentication) {
        return badgeService.syncFor(principal(authentication).id());
    }

    @PostMapping("/seen")
    public Map<String, Object> markSeen(Authentication authentication) {
        int count = badgeService.markSeenFor(principal(authentication).id());
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("message", "已读");
        out.put("count", count);
        return out;
    }

    @PutMapping("/signature")
    public Map<String, Object> updateSignature(@RequestBody Map<String, Object> body, Authentication authentication) {
        String signature = body.get("signature") == null ? "" : String.valueOf(body.get("signature"));
        String value = badgeService.updateSignature(principal(authentication).id(), signature);
        return Map.of("signature", value);
    }

    @GetMapping("/user/{user_id}")
    public Map<String, Object> userWall(@PathVariable("user_id") int userId) {
        return badgeService.wallFor(userId);
    }

    @GetMapping("/user/{user_id}/homepage")
    public Map<String, Object> userHomepage(@PathVariable("user_id") int userId, Authentication authentication) {
        return badgeService.homepageFor(principal(authentication).id(), userId);
    }

    private static AuthenticatedUser principal(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }
}
