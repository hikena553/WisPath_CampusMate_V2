package com.mian02.campus.module.message.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.message.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 站内通知（对应 Python app/api/notification.py）。
 * 写通知由 NotificationService.sendNotification 统一负责，这里只管当前用户自己的渲染与已读。
 */
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;

    public record MarkReadRequest(List<Integer> notification_ids) {
    }

    @GetMapping
    public List<Map<String, Object>> list(
            @RequestParam(value = "is_read", required = false) Boolean isRead,
            @RequestParam(value = "type", required = false) String type,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "page_size", defaultValue = "20") int pageSize,
            Authentication authentication) {
        return notificationService.listNotifications(userId(authentication), isRead, type, page, pageSize);
    }

    @GetMapping("/count")
    public Map<String, Object> count(Authentication authentication) {
        return notificationService.notificationCount(userId(authentication));
    }

    @PutMapping("/read")
    public Map<String, Object> markRead(@RequestBody(required = false) MarkReadRequest request,
                                        Authentication authentication) {
        List<Integer> ids = request == null || request.notification_ids() == null
                ? List.of() : request.notification_ids();
        int updated = notificationService.markRead(userId(authentication), ids);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已标记 " + updated + " 条通知为已读");
        return out;
    }

    @PutMapping("/read-all")
    public Map<String, Object> markAllRead(Authentication authentication) {
        int updated = notificationService.markAllRead(userId(authentication));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已标记 " + updated + " 条通知为已读");
        return out;
    }

    @DeleteMapping("/{notification_id}")
    public Map<String, Object> delete(@PathVariable("notification_id") int notificationId,
                                      Authentication authentication) {
        notificationService.deleteNotification(userId(authentication), notificationId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "通知已删除");
        return out;
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
