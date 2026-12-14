package com.mian02.campus.module.care.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.care.service.CareAiService;
import com.mian02.campus.module.care.service.CareCenterService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 关怀助手（对应 Python app/api/care_ai.py）：表扬建议 / 家访建议 / 关怀事项建议。
 */
@RestController
@RequestMapping("/api/care-center/ai")
@RequiredArgsConstructor
public class CareAiController {

    private final CareAiService careAiService;
    private final CareCenterService careCenterService;

    @GetMapping("/praise-suggestion/{student_id}")
    public Map<String, Object> praiseSuggestion(@PathVariable("student_id") int studentId) {
        return careAiService.praiseSuggestion(studentId);
    }

    @GetMapping("/visit-suggestion/{student_id}")
    public Map<String, Object> visitSuggestion(@PathVariable("student_id") int studentId) {
        return careAiService.visitSuggestion(studentId);
    }

    @PostMapping("/care-events")
    public Map<String, Object> suggestCareEvents(
            @RequestParam(value = "limit", required = false) String rawLimit,
            Authentication authentication) {
        User admin = careCenterService.requireCurrentUser(currentUserId(authentication));
        int limit = 5;
        if (rawLimit != null && !rawLimit.isBlank()) {
            try {
                limit = Integer.parseInt(rawLimit.trim());
            } catch (NumberFormatException e) {
                throw BizException.unprocessable("limit 必须是整数");
            }
        }
        limit = Math.max(1, Math.min(limit, 20));
        List<Map<String, Object>> items = careAiService.suggestCareEvents(admin, limit);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("created", items.size());
        out.put("items", items);
        return out;
    }

    private int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
