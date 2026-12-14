package com.mian02.campus.module.growth.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.growth.service.GrowthService;
import com.mian02.campus.module.user.entity.User;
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

/** 成长档案 / 作品集 / 技能标签 / 成长规划总览（/api/growth 12 个端点） */
@RestController
@RequestMapping("/api/growth")
@RequiredArgsConstructor
public class GrowthController {

    private final GrowthService growthService;

    @GetMapping("/profile")
    public Map<String, Object> profile(Authentication authentication) {
        return growthService.getProfile(requireUser(authentication));
    }

    @GetMapping("/records")
    public List<Map<String, Object>> listRecords(
            @RequestParam(name = "student_id", required = false) Integer studentId,
            Authentication authentication) {
        return growthService.listRecords(requireUser(authentication), studentId);
    }

    @PostMapping("/records")
    public Map<String, Object> createRecord(@RequestBody Map<String, Object> body, Authentication authentication) {
        return growthService.createRecord(requireUser(authentication), body);
    }

    @PutMapping("/records/{record_id}")
    public Map<String, Object> updateRecord(@PathVariable("record_id") int recordId,
                                            @RequestBody Map<String, Object> body,
                                            Authentication authentication) {
        return growthService.updateRecord(requireUser(authentication), recordId, body);
    }

    @DeleteMapping("/records/{record_id}")
    public Map<String, Object> deleteRecord(@PathVariable("record_id") int recordId, Authentication authentication) {
        return growthService.deleteRecord(requireUser(authentication), recordId);
    }

    @GetMapping("/projects")
    public List<Map<String, Object>> listProjects(Authentication authentication) {
        return growthService.listProjects(requireUser(authentication));
    }

    @GetMapping("/users/{user_id}/projects")
    public List<Map<String, Object>> listUserProjects(@PathVariable("user_id") int userId) {
        return growthService.listUserProjects(userId);
    }

    @PostMapping("/projects")
    public Map<String, Object> createProject(@RequestBody Map<String, Object> body, Authentication authentication) {
        return growthService.createProject(requireUser(authentication), body);
    }

    @PutMapping("/projects/{project_id}")
    public Map<String, Object> updateProject(@PathVariable("project_id") int projectId,
                                             @RequestBody Map<String, Object> body,
                                             Authentication authentication) {
        return growthService.updateProject(requireUser(authentication), projectId, body);
    }

    @DeleteMapping("/projects/{project_id}")
    public Map<String, Object> deleteProject(@PathVariable("project_id") int projectId, Authentication authentication) {
        return growthService.deleteProject(requireUser(authentication), projectId);
    }

    @PutMapping("/skills")
    public Object updateSkills(@RequestBody Map<String, Object> body, Authentication authentication) {
        return growthService.updateSkills(requireUser(authentication), body);
    }

    @GetMapping("/plan-overview")
    public Map<String, Object> planOverview(Authentication authentication) {
        return growthService.planOverview(requireUser(authentication));
    }

    private User requireUser(Authentication authentication) {
        return growthService.requireUser(((AuthenticatedUser) authentication.getPrincipal()).id());
    }
}
