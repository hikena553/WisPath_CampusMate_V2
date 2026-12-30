package com.mian02.campus.module.ai.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.ai.service.ButlerService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 小绵管家接口（对应 Python app/api/butler.py）：
 * 登录用户可用（服务/教师/管理员均可），路由鉴权由 route-rules.json 控制。
 * 入参用手工 Map 校验而非 record 绑定，避免 Jackson 把数字/布尔隐式转成字符串，
 * 以对齐 Python Pydantic 的严格类型校验（如 message=123 返回 422）。
 */
@RestController
@RequestMapping("/api/butler")
@RequiredArgsConstructor
public class ButlerController {

    private final ButlerService butlerService;

    private static int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }

    private static String requireMessage(Map<String, Object> body) {
        if (body == null) {
            throw BizException.unprocessable("请求体格式错误");
        }
        Object value = body.get("message");
        if (!(value instanceof String message)) {
            throw BizException.unprocessable("请求参数校验失败: message");
        }
        if (message.isEmpty() || message.length() > 2000) {
            throw BizException.unprocessable("请求参数校验失败: message");
        }
        return message;
    }

    private static List<Map<String, Object>> parseMessageList(Object raw, String field) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof List<?> list)) {
            throw BizException.unprocessable("请求参数校验失败: " + field);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw BizException.unprocessable("请求参数校验失败: " + field);
            }
            Map<String, Object> row = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                row.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            out.add(row);
        }
        return out;
    }

    @GetMapping("/briefing")
    public Map<String, Object> briefing(
            @RequestParam(value = "limit", defaultValue = "6") int limit,
            @RequestParam(value = "source_type", defaultValue = "all") String sourceType,
            Authentication authentication) {
        if (limit < 1 || limit > 20) {
            throw BizException.unprocessable("请求参数校验失败");
        }
        return butlerService.briefing(limit, sourceType, currentUserId(authentication));
    }

    @PostMapping("/summarize")
    public Map<String, Object> summarize(@RequestBody(required = false) Map<String, Object> body) {
        if (body == null) {
            throw BizException.unprocessable("请求体格式错误");
        }
        List<Map<String, Object>> messages = new ArrayList<>();
        if (body.containsKey("messages")) {
            Object raw = body.get("messages");
            if (raw == null) {
                throw BizException.unprocessable("请求参数校验失败: messages");
            }
            messages = parseMessageList(raw, "messages");
        }
        return butlerService.summarize(messages);
    }

    @PostMapping("/chat")
    public Map<String, Object> chat(@RequestBody(required = false) Map<String, Object> body) {
        String message = requireMessage(body);
        Object historyRaw = body != null && body.containsKey("history") ? body.get("history") : null;
        List<Map<String, Object>> history = parseMessageList(historyRaw, "history");
        return butlerService.chat(message, history);
    }
}
