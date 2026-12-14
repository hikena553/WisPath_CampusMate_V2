package com.mian02.campus.module.auth.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.auth.service.AdminPasswordResetService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 管理端 · 密码重置申请审核（controller → service，逻辑在 AdminPasswordResetService） */
@RestController
@RequestMapping("/api/admin/password-reset-requests")
@RequiredArgsConstructor
public class AdminPasswordResetController {

    private final AdminPasswordResetService service;

    @GetMapping
    public Map<String, Object> list(
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "page_size", defaultValue = "50") int pageSize) {
        return service.list(status, page, pageSize);
    }

    @PostMapping("/{request_id}/approve")
    public Map<String, Object> approve(@PathVariable("request_id") int requestId, Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return service.approve(requestId, adminId);
    }

    @PostMapping("/{request_id}/reject")
    public Map<String, Object> reject(@PathVariable("request_id") int requestId,
                                      @RequestParam(name = "note", required = false) String note,
                                      Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return service.reject(requestId, note, adminId);
    }
}
