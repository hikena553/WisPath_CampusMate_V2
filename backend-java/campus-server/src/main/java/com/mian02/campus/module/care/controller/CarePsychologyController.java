package com.mian02.campus.module.care.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.care.service.CareCenterService;
import com.mian02.campus.module.care.service.CarePsychologyService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 心理关怀台账（对应 Python app/api/care_psychology.py）：
 * 总览 / 学生个人状态线 / AI 关怀指令。
 */
@RestController
@RequestMapping("/api/care-center/psychology")
@RequiredArgsConstructor
public class CarePsychologyController {

    private final CarePsychologyService psychologyService;
    private final CareCenterService careCenterService;

    @GetMapping("/overview")
    public Map<String, Object> overview(@RequestParam(value = "level", required = false) String level,
                                        @RequestParam(value = "keyword", required = false) String keyword) {
        return psychologyService.overview(level, keyword);
    }

    @GetMapping("/students/{student_id}")
    public Map<String, Object> studentDetail(@PathVariable("student_id") int studentId,
                                             @RequestParam(value = "month", required = false) String month) {
        return psychologyService.studentDetail(studentId, month);
    }

    @PostMapping("/students/{student_id}/ai-care")
    public Map<String, Object> sendAiCare(@PathVariable("student_id") int studentId,
                                          @RequestBody(required = false) CarePsychologyService.AiCarePayload payload,
                                          Authentication authentication) {
        User admin = careCenterService.requireCurrentUser(currentUserId(authentication));
        if (payload == null) {
            throw BizException.unprocessable("请求体不能为空");
        }
        return psychologyService.sendAiCare(admin, studentId, payload);
    }

    private int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
