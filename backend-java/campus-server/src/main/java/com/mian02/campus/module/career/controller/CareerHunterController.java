package com.mian02.campus.module.career.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.career.service.CareerHunterService;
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
 * 学生端 · 智能投递（BossHunter 式安全投递工作台）。
 * 所有接口均要求登录（SecurityConfig fail-closed），数据按当前登录用户隔离。
 */
@RestController
@RequestMapping("/api/career/hunter")
@RequiredArgsConstructor
public class CareerHunterController {

    private final CareerHunterService hunterService;

    @GetMapping("/config")
    public Map<String, Object> config(Authentication authentication) {
        return hunterService.config(userId(authentication));
    }

    @GetMapping("/pool")
    public Map<String, Object> pool(@RequestParam(value = "status", required = false) String status,
                                    Authentication authentication) {
        return hunterService.listPool(userId(authentication), status);
    }

    @PostMapping("/pool")
    public Map<String, Object> addPool(@RequestBody Map<String, Object> body, Authentication authentication) {
        return hunterService.addPoolItem(userId(authentication), body);
    }

    @PostMapping("/pool/collect")
    public Map<String, Object> collectPool(@RequestBody(required = false) Map<String, Object> body,
                                           Authentication authentication) {
        return hunterService.collectPool(userId(authentication), body == null ? Map.of() : body);
    }

    @DeleteMapping("/pool/{pool_id}")
    public Map<String, Object> deletePool(@PathVariable("pool_id") long poolId, Authentication authentication) {
        return hunterService.deletePoolItem(userId(authentication), poolId);
    }

    @PostMapping("/plan/preview")
    public Map<String, Object> preview(@RequestBody Map<String, Object> body, Authentication authentication) {
        return hunterService.planPreview(userId(authentication), body);
    }

    @PostMapping("/tasks")
    public Map<String, Object> createTask(@RequestBody Map<String, Object> body, Authentication authentication) {
        return hunterService.createTask(userId(authentication), body);
    }

    @GetMapping("/tasks")
    public List<Map<String, Object>> tasks(Authentication authentication) {
        return hunterService.listTasks(userId(authentication));
    }

    @GetMapping("/tasks/current")
    public Map<String, Object> currentTask(Authentication authentication) {
        // 统一包一层 { task: ... }，避免未创建过任务时返回空响应体
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("task", hunterService.currentTask(userId(authentication)));
        return out;
    }

    @GetMapping("/tasks/{task_id}")
    public Map<String, Object> taskDetail(@PathVariable("task_id") long taskId, Authentication authentication) {
        return hunterService.taskDetail(userId(authentication), taskId);
    }

    @PatchMapping("/tasks/{task_id}/pace")
    public Map<String, Object> patchPace(@PathVariable("task_id") long taskId,
                                         @RequestBody Map<String, Object> body,
                                         Authentication authentication) {
        return hunterService.patchPace(userId(authentication), taskId, body);
    }

    @PostMapping("/tasks/{task_id}/pause")
    public Map<String, Object> pause(@PathVariable("task_id") long taskId,
                                     @RequestBody(required = false) Map<String, Object> body,
                                     Authentication authentication) {
        String reason = body == null ? null : (body.get("reason") == null ? null : String.valueOf(body.get("reason")));
        return hunterService.pauseTask(userId(authentication), taskId, reason);
    }

    @PostMapping("/tasks/{task_id}/resume")
    public Map<String, Object> resume(@PathVariable("task_id") long taskId, Authentication authentication) {
        return hunterService.resumeTask(userId(authentication), taskId);
    }

    @PostMapping("/tasks/{task_id}/stop")
    public Map<String, Object> stop(@PathVariable("task_id") long taskId, Authentication authentication) {
        return hunterService.stopTask(userId(authentication), taskId);
    }

    @PostMapping("/tasks/{task_id}/report-risk")
    public Map<String, Object> reportRisk(@PathVariable("task_id") long taskId,
                                          @RequestBody(required = false) Map<String, Object> body,
                                          Authentication authentication) {
        String reason = body == null ? null : (body.get("reason") == null ? null : String.valueOf(body.get("reason")));
        return hunterService.reportRisk(userId(authentication), taskId, reason);
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
