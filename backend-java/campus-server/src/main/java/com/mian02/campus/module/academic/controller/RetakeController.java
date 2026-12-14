package com.mian02.campus.module.academic.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.academic.service.RetakeService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** 重修意向：学生登记/撤销 + 管理端列表/审核（复刻 Python app/api/retake.py 的 5 个端点） */
@RestController
@RequiredArgsConstructor
public class RetakeController {

    private static final Set<String> VALID_STATUS = Set.of("pending", "accepted", "rejected");

    private final RetakeService retakeService;

    @GetMapping("/api/academic/retake-intents")
    public List<Map<String, Object>> myIntents(Authentication authentication) {
        return retakeService.myIntents(principal(authentication).id());
    }

    @PostMapping("/api/academic/retake-intents")
    public Map<String, Object> create(@RequestBody Map<String, Object> body, Authentication authentication) {
        String course = body.get("course_name") == null ? null : String.valueOf(body.get("course_name"));
        String semester = body.get("semester") == null ? null : String.valueOf(body.get("semester"));
        String reason = body.get("reason") == null ? null : String.valueOf(body.get("reason"));
        return retakeService.create(principal(authentication).id(), course, semester, reason);
    }

    @DeleteMapping("/api/academic/retake-intents/{intent_id}")
    public Map<String, Object> cancel(@PathVariable("intent_id") int intentId, Authentication authentication) {
        return retakeService.cancel(intentId, principal(authentication).id());
    }

    @GetMapping("/api/admin/retake-intents")
    public Map<String, Object> adminList(
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "semester", required = false) String semester,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "page_size", defaultValue = "20") int pageSize) {
        if (status != null && !status.isEmpty() && !VALID_STATUS.contains(status)) {
            throw BizException.unprocessable("status 参数不合法");
        }
        return retakeService.adminList(status, semester, keyword, Math.max(1, page),
                Math.min(200, Math.max(1, pageSize)));
    }

    @PutMapping("/api/admin/retake-intents/{intent_id}")
    public Map<String, Object> review(@PathVariable("intent_id") int intentId,
                                      @RequestBody Map<String, Object> body,
                                      Authentication authentication) {
        String action = body.get("action") == null ? "" : String.valueOf(body.get("action"));
        String note = body.get("review_note") == null ? null : String.valueOf(body.get("review_note"));
        if (note != null && note.length() > 500) {
            throw BizException.unprocessable("review_note 最多 500 个字符");
        }
        long adminId = principal(authentication).id();
        return retakeService.review(intentId, action, note, (int) adminId);
    }

    private static AuthenticatedUser principal(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }
}
