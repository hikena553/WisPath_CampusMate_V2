package com.mian02.campus.module.resource.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.resource.service.StudyResourceService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 学习资源（/api/resources/study + /api/admin/study-resources 5 个端点） */
@RestController
@RequiredArgsConstructor
public class StudyResourceController {

    private final StudyResourceService service;

    @GetMapping("/api/resources/study")
    public List<Map<String, Object>> listStudyResources(
            @RequestParam(name = "category", required = false) String category,
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "limit", defaultValue = "50") int limit,
            Authentication authentication) {
        if (q != null && q.length() > 50) {
            throw com.mian02.campus.common.exception.BizException.unprocessable("q 最多 50 个字符");
        }
        return service.listPublished(category, q, limit);
    }

    @GetMapping("/api/admin/study-resources")
    public List<Map<String, Object>> adminList(@RequestParam(name = "category", required = false) String category) {
        return service.adminList(category);
    }

    @PostMapping("/api/admin/study-resources")
    public Map<String, Object> create(@RequestBody Map<String, Object> body, Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return service.create(body, (int) adminId);
    }

    @PutMapping("/api/admin/study-resources/{resource_id}")
    public Map<String, Object> update(@PathVariable("resource_id") int resourceId,
                                      @RequestBody Map<String, Object> body) {
        return service.update(resourceId, body);
    }

    @DeleteMapping("/api/admin/study-resources/{resource_id}")
    public Map<String, Object> delete(@PathVariable("resource_id") int resourceId) {
        return service.delete(resourceId);
    }
}
