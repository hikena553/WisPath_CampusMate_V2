package com.mian02.campus.module.care.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.care.service.CareRealtimeHub;
import com.mian02.campus.module.care.service.CareRealtimeService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/**
 * 管理员实时关怀：信号快照 + SSE 推送（阶段二）。
 *
 * 路由前缀 /api/care-center 已归 Java（见 contract/strangler-routes.json），
 * 前端 EventSource 走 /api/care-center/realtime/stream?token=...（JWT 过滤器支持 GET query token）。
 * 仅 ADMIN / TEACHER 可访问；学生访问 403。
 */
@RestController
@RequestMapping("/api/care-center/realtime")
@RequiredArgsConstructor
public class CareRealtimeController {

    private final CareRealtimeService realtimeService;
    private final CareRealtimeHub hub;
    private final UserMapper userMapper;

    @GetMapping("/signals")
    public Map<String, Object> signals(Authentication authentication) {
        requireStaff(authentication);
        return realtimeService.signals();
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(Authentication authentication) {
        User user = requireStaff(authentication);
        SseEmitter emitter = hub.subscribe(user.getId());
        // 建连后立刻补发一次当前快照，前端无需再单独请求
        hub.send(emitter, "signals", realtimeService.signals());
        return emitter;
    }

    private User requireStaff(Authentication authentication) {
        int userId = (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        String role = user.getRole() == null ? "" : user.getRole().toUpperCase();
        if (!"ADMIN".equals(role) && !"TEACHER".equals(role)) {
            throw BizException.forbidden("无权访问实时关怀");
        }
        return user;
    }
}
