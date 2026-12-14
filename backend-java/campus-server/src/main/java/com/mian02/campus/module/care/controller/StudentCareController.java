package com.mian02.campus.module.care.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.care.service.CareCenterService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 学生端「我的关怀」只读接口（对应 Python app/api/care_student.py）：
 * 仅返回当前登录学生自己的数据。角色由 route-rules.json 限定为学生。
 */
@RestController
@RequestMapping("/api/student/care")
@RequiredArgsConstructor
public class StudentCareController {

    private final CareCenterService careCenterService;

    @GetMapping("/summary")
    @SuppressWarnings("unchecked")
    public Map<String, Object> summary(Authentication authentication) {
        return (Map<String, Object>) care(authentication).get("summary");
    }

    @GetMapping("/praises")
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> praises(Authentication authentication) {
        return (List<Map<String, Object>>) care(authentication).get("praises");
    }

    @PostMapping("/praises/{praise_id}/ack")
    public Map<String, Object> acknowledgePraise(@PathVariable("praise_id") int praiseId,
                                                 Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        if (!careCenterService.acknowledgePraise(user.getId(), praiseId)) {
            throw BizException.notFound("激励记录不存在");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已确认");
        return out;
    }

    @GetMapping("/records")
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> records(Authentication authentication) {
        return (List<Map<String, Object>>) care(authentication).get("records");
    }

    @GetMapping("/visits")
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> visits(Authentication authentication) {
        return (List<Map<String, Object>>) care(authentication).get("visits");
    }

    @GetMapping("/events")
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> events(Authentication authentication) {
        return (List<Map<String, Object>>) care(authentication).get("events");
    }

    private Map<String, Object> care(Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        return careCenterService.studentCare(user.getId());
    }

    private int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
