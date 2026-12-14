package com.mian02.campus.module.resource.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.resource.service.MaterialService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 材料档案（/api/materials，4 个端点） */
@RestController
@RequestMapping("/api/materials")
@RequiredArgsConstructor
public class MaterialController {

    private final MaterialService materialService;

    @PostMapping
    public Map<String, Object> create(@RequestBody Map<String, Object> body, Authentication authentication) {
        return materialService.create(principal(authentication).id(), body);
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(name = "status", required = false) String status,
                                          Authentication authentication) {
        AuthenticatedUser user = principal(authentication);
        return materialService.list(user.id(), user.role(), status);
    }

    @GetMapping("/{material_id}")
    public Map<String, Object> get(@PathVariable("material_id") int materialId, Authentication authentication) {
        AuthenticatedUser user = principal(authentication);
        return materialService.get(user.id(), user.role(), materialId);
    }

    @DeleteMapping("/{material_id}")
    public Map<String, Object> delete(@PathVariable("material_id") int materialId, Authentication authentication) {
        return materialService.delete(principal(authentication).id(), materialId);
    }

    private static AuthenticatedUser principal(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }
}
