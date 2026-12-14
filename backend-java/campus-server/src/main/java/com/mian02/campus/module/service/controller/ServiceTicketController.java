package com.mian02.campus.module.service.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.service.service.ServiceTicketService;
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
 * 办事工单（对应 Python app/api/service.py）。
 * 受理/审批的角色限制在 controller 内按 username 角色判定（与 Python 一致，返回 403 而非路由拦截）。
 */
@RestController
@RequestMapping("/api/service")
@RequiredArgsConstructor
public class ServiceTicketController {

    private final ServiceTicketService ticketService;

    @PostMapping("/tickets")
    public Map<String, Object> create(@RequestBody(required = false) ServiceTicketService.CreatePayload payload,
                                      Authentication authentication) {
        if (payload == null) {
            throw BizException.unprocessable("请求体不能为空");
        }
        return ticketService.create(currentUser(authentication), payload);
    }

    @GetMapping("/tickets")
    public List<Map<String, Object>> list(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "scope", defaultValue = "queue") String scope,
            @RequestParam(value = "student_id", required = false) Integer studentId,
            Authentication authentication) {
        return ticketService.list(status, scope, studentId, currentUser(authentication));
    }

    @PutMapping("/tickets/{ticket_id}/claim")
    public Map<String, Object> claim(@PathVariable("ticket_id") int ticketId,
                                     Authentication authentication) {
        return ticketService.claim(ticketId, currentUser(authentication));
    }

    @PutMapping("/tickets/{ticket_id}/approve")
    public Map<String, Object> approve(@PathVariable("ticket_id") int ticketId,
                                       @RequestBody(required = false) ServiceTicketService.ApprovePayload payload,
                                       Authentication authentication) {
        return ticketService.approve(ticketId, payload, currentUser(authentication));
    }

    @PutMapping("/tickets/{ticket_id}/cancel")
    public Map<String, Object> cancel(@PathVariable("ticket_id") int ticketId,
                                      Authentication authentication) {
        return ticketService.cancel(ticketId, currentUser(authentication));
    }

    private User currentUser(Authentication authentication) {
        return ticketService.requireCurrentUser(
                (int) ((AuthenticatedUser) authentication.getPrincipal()).id());
    }
}
