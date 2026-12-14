package com.mian02.campus.module.service.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.service.service.ApprovalFacadeService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 统一审批门面（对应 Python app/api/approval.py）。
 * 路由鉴权（仅管理员）由 route-rules.json 的 roles 规则完成。
 */
@RestController
@RequestMapping("/api/approval")
@RequiredArgsConstructor
public class ApprovalController {

    private final ApprovalFacadeService facade;

    @GetMapping("/flows")
    public List<Map<String, Object>> listFlows() {
        return facade.listFlows();
    }

    @PutMapping("/flows/{business_type}")
    public Map<String, Object> upsertFlow(@PathVariable("business_type") String businessType,
                                          @RequestBody(required = false) ApprovalFacadeService.FlowPayload payload) {
        return facade.upsertFlow(businessType, payload);
    }

    @GetMapping("/pending")
    public List<Map<String, Object>> pending(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "kind", required = false) String kind,
            @RequestParam(value = "student_id", required = false) Integer studentId,
            Authentication authentication) {
        return facade.pending(status, kind, studentId, currentUser(authentication));
    }

    @PostMapping("/{kind}/{item_id}/review")
    public Map<String, Object> review(@PathVariable("kind") String kind,
                                      @PathVariable("item_id") int itemId,
                                      @RequestBody(required = false) ApprovalFacadeService.ReviewPayload request,
                                      Authentication authentication) {
        if (request == null) {
            throw BizException.unprocessable("请求体不能为空");
        }
        return facade.review(kind, itemId, request.action(), request.reject_reason(),
                currentUser(authentication));
    }

    @GetMapping("/stats")
    public Map<String, Object> stats(@RequestParam(value = "days", defaultValue = "30") int days,
                                     @RequestParam(value = "student_id", required = false) Integer studentId,
                                     Authentication authentication) {
        return facade.stats(currentUser(authentication), days, studentId);
    }

    private User currentUser(Authentication authentication) {
        return facade.requireCurrentUser((int) ((AuthenticatedUser) authentication.getPrincipal()).id());
    }
}
