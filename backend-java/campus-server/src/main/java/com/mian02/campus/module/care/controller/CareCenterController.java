package com.mian02.campus.module.care.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.care.service.CareCenterService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 人文关怀中心：概览 / 关怀日历 / 家访记录 / 正向激励（对应 Python app/api/care_center.py）。
 * 角色由 route-rules.json 限定为管理员。
 */
@RestController
@RequestMapping("/api/care-center")
@RequiredArgsConstructor
public class CareCenterController {

    private final CareCenterService careCenterService;

    @GetMapping("/overview")
    public Map<String, Object> overview(@RequestParam(value = "month", required = false) String month,
                                        Authentication authentication) {
        careCenterService.requireCurrentUser(currentUserId(authentication));
        return careCenterService.overview(month);
    }

    // ── 关怀日历 ──────────────────────────────────────────────

    @GetMapping("/events")
    public List<Map<String, Object>> listEvents(
            @RequestParam(value = "month", required = false) String month,
            @RequestParam(value = "student_id", required = false) Integer studentId,
            Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        careCenterService.assertStudentVisible(user, studentId);
        return careCenterService.listEvents("ADMIN".equalsIgnoreCase(user.getRole()) ? null : user.getId(),
                month, studentId);
    }

    @PostMapping("/events")
    public Map<String, Object> createEvent(
            @RequestBody(required = false) CareCenterService.CareEventPayload payload,
            Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        return careCenterService.createEvent(user, payload);
    }

    @PatchMapping("/events/{event_id}")
    public Map<String, Object> updateEvent(@PathVariable("event_id") int eventId,
                                           @RequestBody(required = false) Map<String, Object> payload,
                                           Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        if (payload == null) {
            throw BizException.unprocessable("请求体不能为空");
        }
        Object raw = payload.get("status");
        String status = raw == null || "".equals(raw) || Boolean.FALSE.equals(raw) ? "done" : String.valueOf(raw);
        return careCenterService.updateEventStatus(user, eventId, status);
    }

    @PostMapping("/events/generate")
    public Map<String, Object> generateEvents(
            @RequestParam(value = "month", required = false) String month,
            Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        int created = careCenterService.generateEvents(user.getId(), month);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("created", created);
        out.put("message", "已生成 " + created + " 条关怀事项");
        return out;
    }

    @DeleteMapping("/events/{event_id}")
    public Map<String, Object> deleteEvent(@PathVariable("event_id") int eventId,
                                           Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        return careCenterService.deleteEvent(user, eventId);
    }

    // ── 家访记录 ──────────────────────────────────────────────

    @GetMapping("/visits")
    public List<Map<String, Object>> listVisits(
            @RequestParam(value = "student_id", required = false) Integer studentId,
            Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        careCenterService.assertStudentVisible(user, studentId);
        return careCenterService.listVisits("ADMIN".equalsIgnoreCase(user.getRole()) ? null : user.getId(),
                studentId);
    }

    @PostMapping("/visits")
    public Map<String, Object> createVisit(
            @RequestBody(required = false) CareCenterService.HomeVisitPayload payload,
            Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        return careCenterService.createVisit(user, payload);
    }

    @PatchMapping("/visits/{visit_id}")
    public Map<String, Object> updateVisit(@PathVariable("visit_id") int visitId,
                                           @RequestBody(required = false) Map<String, Object> payload,
                                           Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        return careCenterService.updateVisit(user, visitId, payload);
    }

    @DeleteMapping("/visits/{visit_id}")
    public Map<String, Object> deleteVisit(@PathVariable("visit_id") int visitId,
                                           Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        return careCenterService.deleteVisit(user, visitId);
    }

    // ── 正向激励 ──────────────────────────────────────────────

    @GetMapping("/praises")
    public List<Map<String, Object>> listPraises(
            @RequestParam(value = "student_id", required = false) Integer studentId,
            Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        careCenterService.assertStudentVisible(user, studentId);
        return careCenterService.listPraises("ADMIN".equalsIgnoreCase(user.getRole()) ? null : user.getId(),
                studentId);
    }

    @PostMapping("/praises")
    public Map<String, Object> createPraise(
            @RequestBody(required = false) CareCenterService.PraisePayload payload,
            Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        return careCenterService.createPraise(user, payload);
    }

    @DeleteMapping("/praises/{praise_id}")
    public Map<String, Object> deletePraise(@PathVariable("praise_id") int praiseId,
                                            Authentication authentication) {
        User user = careCenterService.requireCurrentUser(currentUserId(authentication));
        return careCenterService.deletePraise(user, praiseId);
    }

    private int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
