package com.mian02.campus.module.plan.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.plan.service.PlanService;
import com.mian02.campus.module.plan.service.TodayAchievementService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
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

/** 学习计划（/api/plan 32 个端点：目标 / 计划 / 任务 / 打卡 / 今日 / 闯关 / 建议 / 洞察） */
@RestController
@RequestMapping("/api/plan")
@RequiredArgsConstructor
public class PlanController {

    private final PlanService planService;
    private final TodayAchievementService todayAchievementService;

    // ==================== 长期目标 ====================

    @GetMapping("/goals")
    public List<Map<String, Object>> listGoals(Authentication authentication) {
        return planService.listGoals(userId(authentication));
    }

    @PostMapping("/goals")
    public Map<String, Object> createGoal(@RequestBody Map<String, Object> body, Authentication authentication) {
        return planService.createGoal(userId(authentication), body);
    }

    @PutMapping("/goals/{goal_id}")
    public Map<String, Object> updateGoal(@PathVariable("goal_id") int goalId,
                                          @RequestBody Map<String, Object> body,
                                          Authentication authentication) {
        return planService.updateGoal(userId(authentication), goalId, body);
    }

    @DeleteMapping("/goals/{goal_id}")
    public Map<String, Object> deleteGoal(@PathVariable("goal_id") int goalId, Authentication authentication) {
        return planService.deleteGoal(userId(authentication), goalId);
    }

    // ==================== 学习计划 ====================

    @GetMapping("/plans")
    public List<Map<String, Object>> listPlans(@RequestParam(value = "status", required = false) String status,
                                               Authentication authentication) {
        return planService.listPlans(userId(authentication), status);
    }

    @PostMapping("/plans")
    public Map<String, Object> createPlan(@RequestBody Map<String, Object> body, Authentication authentication) {
        return planService.createPlan(userId(authentication), body);
    }

    @PostMapping("/generate")
    public Map<String, Object> generatePlan(@RequestBody Map<String, Object> body, Authentication authentication) {
        return planService.generatePlan(userId(authentication), body);
    }

    @PutMapping("/plans/{plan_id}")
    public Map<String, Object> updatePlan(@PathVariable("plan_id") int planId,
                                          @RequestBody Map<String, Object> body,
                                          Authentication authentication) {
        return planService.updatePlan(userId(authentication), planId, body);
    }

    @DeleteMapping("/plans/{plan_id}")
    public Map<String, Object> deletePlan(@PathVariable("plan_id") int planId, Authentication authentication) {
        return planService.deletePlan(userId(authentication), planId);
    }

    // ==================== 计划任务 ====================

    @GetMapping("/tasks")
    public List<Map<String, Object>> listTasks(@RequestParam(value = "plan_id", required = false) Integer planId,
                                               @RequestParam(value = "status", required = false) String status,
                                               Authentication authentication) {
        return planService.listTasks(userId(authentication), planId, status);
    }

    @PostMapping("/tasks")
    public Map<String, Object> createTask(@RequestBody Map<String, Object> body, Authentication authentication) {
        return planService.createTask(userId(authentication), body);
    }

    @PostMapping("/quick-task")
    public Map<String, Object> createQuickTask(@RequestBody Map<String, Object> body, Authentication authentication) {
        return planService.createQuickTask(userId(authentication), body);
    }

    @PutMapping("/tasks/{task_id}")
    public Map<String, Object> updateTask(@PathVariable("task_id") int taskId,
                                          @RequestBody Map<String, Object> body,
                                          Authentication authentication) {
        return planService.updateTask(userId(authentication), taskId, body);
    }

    @PostMapping("/tasks/{task_id}/records")
    public Map<String, Object> createTaskRecord(@PathVariable("task_id") int taskId,
                                                @RequestBody Map<String, Object> body,
                                                Authentication authentication) {
        return planService.createTaskRecord(userId(authentication), taskId, body);
    }

    @DeleteMapping("/tasks/{task_id}")
    public Map<String, Object> deleteTask(@PathVariable("task_id") int taskId, Authentication authentication) {
        return planService.deleteTask(userId(authentication), taskId);
    }

    // ==================== 打卡闭环 ====================

    @PostMapping("/checkin")
    public Map<String, Object> createCheckin(@RequestBody Map<String, Object> body, Authentication authentication) {
        return planService.createCheckin(userId(authentication), body);
    }

    @GetMapping("/checkins")
    public List<Map<String, Object>> listCheckins(Authentication authentication) {
        return planService.listCheckins(userId(authentication));
    }

    @DeleteMapping("/checkins/{checkin_id}")
    public Map<String, Object> deleteCheckin(@PathVariable("checkin_id") int checkinId,
                                             Authentication authentication) {
        return planService.deleteCheckin(userId(authentication), checkinId);
    }

    @PostMapping("/checkins/{checkin_id}/share")
    public Map<String, Object> shareCheckin(@PathVariable("checkin_id") int checkinId,
                                            @RequestBody Map<String, Object> body,
                                            Authentication authentication) {
        return planService.shareCheckin(userId(authentication), checkinId, body);
    }

    @GetMapping("/streak")
    public Map<String, Object> streak(Authentication authentication) {
        return planService.streak(userId(authentication));
    }

    @GetMapping("/today")
    public List<Map<String, Object>> today(Authentication authentication) {
        return planService.today(userId(authentication));
    }

    /** 今日达标聚合：综合评分 / 五项完成度 / 工作流步骤 / 连续达标天数 */
    @GetMapping("/achievement")
    public Map<String, Object> achievement(Authentication authentication) {
        return todayAchievementService.achievement(userId(authentication));
    }

    // ==================== 阶段闯关 ====================

    @GetMapping("/plans/{plan_id}/stages")
    public List<Map<String, Object>> listStages(@PathVariable("plan_id") int planId, Authentication authentication) {
        return planService.listStages(userId(authentication), planId);
    }

    @PostMapping("/plans/{plan_id}/stages/ai-generate")
    public Map<String, Object> aiGenerateStages(@PathVariable("plan_id") int planId,
                                                @RequestParam(value = "force", required = false, defaultValue = "false")
                                                boolean force,
                                                Authentication authentication) {
        return planService.aiGenerateStages(userId(authentication), planId, force);
    }

    @PostMapping("/plans/{plan_id}/stages")
    public Map<String, Object> createStage(@RequestBody Map<String, Object> body, Authentication authentication) {
        return planService.createStage(userId(authentication), body);
    }

    @PutMapping("/stages/{stage_id}")
    public Map<String, Object> updateStage(@PathVariable("stage_id") int stageId,
                                           @RequestBody Map<String, Object> body,
                                           Authentication authentication) {
        return planService.updateStage(userId(authentication), stageId, body);
    }

    @DeleteMapping("/stages/{stage_id}")
    public Map<String, Object> deleteStage(@PathVariable("stage_id") int stageId, Authentication authentication) {
        return planService.deleteStage(userId(authentication), stageId);
    }

    @PostMapping("/stages/{stage_id}/submit")
    public Map<String, Object> submitStage(@PathVariable("stage_id") int stageId,
                                           @RequestBody Map<String, Object> body,
                                           Authentication authentication) {
        return planService.submitStage(userId(authentication), stageId, body);
    }

    // ==================== 建议 / 提醒 / 洞察 / 周报 / 调整 ====================

    @PostMapping("/ai-suggest")
    public Map<String, Object> aiSuggest(@RequestParam(value = "plan_id", required = false) Integer planId,
                                         Authentication authentication) {
        return planService.aiSuggest(userId(authentication), planId);
    }

    @GetMapping("/reminders")
    public Map<String, Object> reminders(Authentication authentication) {
        return planService.reminders(userId(authentication));
    }

    @GetMapping("/insights")
    public Map<String, Object> insights(Authentication authentication) {
        return planService.insights(userId(authentication));
    }

    @GetMapping("/weekly-report")
    public Map<String, Object> weeklyReport(Authentication authentication) {
        return planService.weeklyReport(userId(authentication));
    }

    @PostMapping("/plans/{plan_id}/rebalance")
    public Map<String, Object> rebalance(@PathVariable("plan_id") int planId,
                                         @RequestBody Map<String, Object> body,
                                         Authentication authentication) {
        return planService.rebalance(userId(authentication), planId, body);
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
