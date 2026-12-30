package com.mian02.campus.module.service.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.service.service.TaskAutogenService;
import com.mian02.campus.module.service.service.TeacherTaskService;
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

/**
 * 教师待办任务接口（对应 Python app/api/teacher_task.py）：
 * 路由鉴权由 route-rules.json 限定为管理员；数据按当前登录教师隔离。
 */
@RestController
@RequestMapping("/api/teacher-tasks")
@RequiredArgsConstructor
public class TeacherTaskController {

    private final TeacherTaskService teacherTaskService;
    private final TaskAutogenService taskAutogenService;

    private static int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }

    @GetMapping("/summary")
    public Map<String, Object> summary(Authentication authentication) {
        return teacherTaskService.summary(currentUserId(authentication));
    }

    @PostMapping("/auto-generate")
    public Map<String, Object> autoGenerate(Authentication authentication) {
        return taskAutogenService.autoGenerateForTeacher(currentUserId(authentication));
    }

    @GetMapping("")
    public List<Map<String, Object>> list(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "source_type", required = false) String sourceType,
            @RequestParam(value = "priority", required = false) String priority,
            @RequestParam(value = "due", required = false) String due,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset,
            Authentication authentication) {
        if (limit < 1 || limit > 200 || offset < 0) {
            throw BizException.unprocessable("请求参数校验失败");
        }
        return teacherTaskService.listTasks(currentUserId(authentication),
                status, sourceType, priority, due, limit, offset);
    }

    @PostMapping("")
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body,
                                      Authentication authentication) {
        return teacherTaskService.createFromApi(currentUserId(authentication), body);
    }

    @PatchMapping("/{task_id}")
    public Map<String, Object> update(@PathVariable("task_id") int taskId,
                                      @RequestBody(required = false) Map<String, Object> body,
                                      Authentication authentication) {
        return teacherTaskService.updateFromApi(currentUserId(authentication), taskId, body);
    }

    @DeleteMapping("/{task_id}")
    public Map<String, Object> delete(@PathVariable("task_id") int taskId, Authentication authentication) {
        return teacherTaskService.deleteFromApi(currentUserId(authentication), taskId);
    }
}
