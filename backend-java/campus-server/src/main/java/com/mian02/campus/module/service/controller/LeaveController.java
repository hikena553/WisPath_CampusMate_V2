package com.mian02.campus.module.service.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.service.service.LeaveService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 请假（对应 Python app/api/leave.py）。
 * 学生端（my/create/delete/return）任意登录用户；审批端由 route-rules.json 限定管理员。
 */
@RestController
@RequestMapping("/api/leave")
@RequiredArgsConstructor
public class LeaveController {

    private final LeaveService leaveService;

    @GetMapping("/my")
    public List<Map<String, Object>> listMine(Authentication authentication) {
        return leaveService.listMine(currentUser(authentication));
    }

    @PostMapping("/create")
    public Map<String, Object> create(@RequestBody(required = false) LeaveService.CreatePayload payload,
                                      Authentication authentication) {
        if (payload == null) {
            throw BizException.unprocessable("请求体不能为空");
        }
        return leaveService.create(currentUser(authentication), payload);
    }

    @DeleteMapping("/{leave_id}")
    public Map<String, Object> delete(@PathVariable("leave_id") int leaveId, Authentication authentication) {
        return leaveService.delete(leaveId, currentUser(authentication));
    }

    @GetMapping("/pending")
    public List<Map<String, Object>> pending(
            @RequestParam(value = "student_id", required = false) Integer studentId) {
        return leaveService.pending(studentId);
    }

    @PostMapping("/{leave_id}/review")
    public Map<String, Object> review(@PathVariable("leave_id") int leaveId,
                                      @RequestBody(required = false) LeaveService.ReviewPayload request,
                                      Authentication authentication) {
        if (request == null) {
            throw BizException.unprocessable("请求体不能为空");
        }
        return leaveService.review(leaveId, request.action(), request.reject_reason(),
                currentUser(authentication));
    }

    @PostMapping("/{leave_id}/return")
    public Map<String, Object> confirmReturn(@PathVariable("leave_id") int leaveId,
                                             Authentication authentication) {
        return leaveService.confirmReturn(leaveId, currentUser(authentication));
    }

    @GetMapping("/all")
    public List<Map<String, Object>> listAll(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "student_id", required = false) Integer studentId) {
        return leaveService.listAll(status, studentId);
    }

    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return leaveService.stats();
    }

    @GetMapping("/{leave_id}/suggest")
    public Map<String, Object> suggest(@PathVariable("leave_id") int leaveId) {
        return leaveService.suggest(leaveId);
    }

    @GetMapping("/{id}/analyze")
    public Map<String, Object> analyze(@PathVariable("id") int id) {
        return leaveService.analyze(id);
    }

    private User currentUser(Authentication authentication) {
        return leaveService.requireCurrentUser((int) ((AuthenticatedUser) authentication.getPrincipal()).id());
    }
}
