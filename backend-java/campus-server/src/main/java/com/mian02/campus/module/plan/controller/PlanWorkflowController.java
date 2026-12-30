package com.mian02.campus.module.plan.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.plan.service.PlanWorkflowService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 个人计划工作流画布：节点坐标、依赖边、总体进度调整（复用 /api/plan 前缀，Java 承接） */
@RestController
@RequestMapping("/api/plan/workflow")
@RequiredArgsConstructor
public class PlanWorkflowController {

    private final PlanWorkflowService workflowService;

    @GetMapping
    public Map<String, Object> getGraph(@RequestParam("plan_id") int planId, Authentication authentication) {
        return workflowService.getGraph(userId(authentication), planId);
    }

    @PostMapping("/nodes")
    public Map<String, Object> saveNodes(@RequestBody Map<String, Object> body, Authentication authentication) {
        return workflowService.saveNodes(userId(authentication), body);
    }

    @PostMapping("/edges")
    public Map<String, Object> saveEdges(@RequestBody Map<String, Object> body, Authentication authentication) {
        return workflowService.saveEdges(userId(authentication), body);
    }

    @PostMapping("/progress")
    public Map<String, Object> adjustProgress(@RequestBody Map<String, Object> body, Authentication authentication) {
        int planId = body.get("plan_id") instanceof Number n ? n.intValue() : 0;
        return workflowService.adjustProgress(userId(authentication), planId, body);
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
