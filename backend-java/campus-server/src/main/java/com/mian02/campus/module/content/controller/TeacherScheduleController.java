package com.mian02.campus.module.content.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.content.service.TeacherScheduleService;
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

import java.util.List;
import java.util.Map;

/** 教师日程（/api/teacher/schedules 5 个端点：列表 / 逾期 / 新建 / 完成状态 / 删除） */
@RestController
@RequestMapping("/api/teacher/schedules")
@RequiredArgsConstructor
public class TeacherScheduleController {

    private final TeacherScheduleService scheduleService;

    public record ScheduleCreateRequest(String date, String content, String urgency) {
    }

    public record ScheduleUpdateRequest(Boolean completed) {
    }

    @GetMapping("/overdue")
    public List<Map<String, Object>> overdue(Authentication authentication) {
        return scheduleService.overdue(userId(authentication));
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam("year") int year,
                                          @RequestParam("month") int month,
                                          Authentication authentication) {
        return scheduleService.list(userId(authentication), year, month);
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody ScheduleCreateRequest request, Authentication authentication) {
        return scheduleService.create(userId(authentication), request.date(), request.content(),
                request.urgency());
    }

    @PatchMapping("/{schedule_id}")
    public Map<String, Object> updateStatus(@PathVariable("schedule_id") int scheduleId,
                                            @RequestBody ScheduleUpdateRequest request,
                                            Authentication authentication) {
        return scheduleService.updateStatus(userId(authentication), scheduleId, request.completed());
    }

    @DeleteMapping("/{schedule_id}")
    public Map<String, Object> delete(@PathVariable("schedule_id") int scheduleId,
                                      Authentication authentication) {
        return scheduleService.delete(userId(authentication), scheduleId);
    }

    private static long userId(Authentication authentication) {
        return ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
