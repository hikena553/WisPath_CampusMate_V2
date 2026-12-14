package com.mian02.campus.module.care.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.care.service.ProactiveActionService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 学生端主动触达动作（对应 Python app/api/proactive.py）：
 * 查看 / 已读 / 忽略 / 已标记处理。
 */
@RestController
@RequestMapping("/api/proactive")
@RequiredArgsConstructor
public class ProactiveController {

    private final ProactiveActionService proactiveActionService;

    @GetMapping("/actions")
    public List<Map<String, Object>> listActions(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            Authentication authentication) {
        if (limit < 1 || limit > 200) {
            throw BizException.unprocessable("limit 需在 1 到 200 之间");
        }
        User user = proactiveActionService.requireCurrentUser(currentUserId(authentication));
        return proactiveActionService.listActions(user.getId(), status, limit);
    }

    @GetMapping("/actions/count")
    public Map<String, Object> actionCount(Authentication authentication) {
        User user = proactiveActionService.requireCurrentUser(currentUserId(authentication));
        return proactiveActionService.actionCount(user.getId());
    }

    @PostMapping("/actions/{action_id}/read")
    public Map<String, Object> markRead(@PathVariable("action_id") int actionId,
                                        Authentication authentication) {
        User user = proactiveActionService.requireCurrentUser(currentUserId(authentication));
        return proactiveActionService.markRead(user.getId(), actionId);
    }

    @PostMapping("/actions/{action_id}/dismiss")
    public Map<String, Object> dismiss(@PathVariable("action_id") int actionId,
                                       Authentication authentication) {
        User user = proactiveActionService.requireCurrentUser(currentUserId(authentication));
        return proactiveActionService.dismiss(user.getId(), actionId);
    }

    @PostMapping("/actions/{action_id}/acted")
    public Map<String, Object> markActed(@PathVariable("action_id") int actionId,
                                         Authentication authentication) {
        User user = proactiveActionService.requireCurrentUser(currentUserId(authentication));
        return proactiveActionService.markActed(user.getId(), actionId);
    }

    private int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
