package com.mian02.campus.module.academic.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.academic.service.CurriculumService;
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
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/** 管理端培养方案（复刻 Python app/api/admin/curriculum.py 的 11 个端点） */
@RestController
@RequestMapping("/api/admin/curriculum")
@RequiredArgsConstructor
public class AdminCurriculumController {

    private final CurriculumService curriculumService;

    @GetMapping("/plans")
    public List<Map<String, Object>> listPlans(
            @RequestParam(name = "major_id", required = false) Integer majorId,
            @RequestParam(name = "enroll_year", required = false) Integer enrollYear,
            @RequestParam(name = "status", required = false) String status) {
        return curriculumService.listPlans(majorId, enrollYear, status);
    }

    @GetMapping("/plans/{plan_id}")
    public Map<String, Object> getPlan(@PathVariable("plan_id") int planId) {
        return curriculumService.getPlan(planId);
    }

    @PostMapping("/plans")
    public Map<String, Object> createPlan(@RequestBody Map<String, Object> body, Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return curriculumService.createPlan(body, (int) adminId);
    }

    @PutMapping("/plans/{plan_id}")
    public Map<String, Object> updatePlan(@PathVariable("plan_id") int planId, @RequestBody Map<String, Object> body) {
        return curriculumService.updatePlan(planId, body);
    }

    @DeleteMapping("/plans/{plan_id}")
    public Map<String, Object> deletePlan(@PathVariable("plan_id") int planId) {
        return curriculumService.deletePlan(planId);
    }

    @PostMapping("/plans/{plan_id}/publish")
    public Map<String, Object> publishPlan(@PathVariable("plan_id") int planId) {
        return curriculumService.publishPlan(planId);
    }

    @PostMapping("/plans/{plan_id}/items")
    public Map<String, Object> createItem(@PathVariable("plan_id") int planId, @RequestBody Map<String, Object> body) {
        return curriculumService.createItem(planId, body);
    }

    @PutMapping("/items/{item_id}")
    public Map<String, Object> updateItem(@PathVariable("item_id") int itemId, @RequestBody Map<String, Object> body) {
        return curriculumService.updateItem(itemId, body);
    }

    @DeleteMapping("/items/{item_id}")
    public Map<String, Object> deleteItem(@PathVariable("item_id") int itemId) {
        return curriculumService.deleteItem(itemId);
    }

    @PostMapping("/plans/{plan_id}/items/import")
    public Map<String, Object> importItems(@PathVariable("plan_id") int planId,
                                           @RequestParam("file") MultipartFile file) {
        return curriculumService.importItems(planId, file);
    }

    @GetMapping("/audit")
    public Map<String, Object> audit(
            @RequestParam(name = "student_id", required = false) Integer studentId,
            @RequestParam(name = "plan_id", required = false) Integer planId,
            @RequestParam(name = "major_id", required = false) Integer majorId,
            @RequestParam(name = "enroll_year", required = false) Integer enrollYear) {
        return curriculumService.audit(studentId, planId, majorId, enrollYear);
    }
}
