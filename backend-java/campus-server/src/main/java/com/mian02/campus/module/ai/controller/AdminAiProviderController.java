package com.mian02.campus.module.ai.controller;

import com.mian02.campus.module.ai.dto.ActivateRequest;
import com.mian02.campus.module.ai.dto.ProviderProfileOut;
import com.mian02.campus.module.ai.dto.ProviderProfileRequest;
import com.mian02.campus.module.ai.dto.RoutesUpdateRequest;
import com.mian02.campus.module.ai.service.AiProviderService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 管理端 AI 服务商配置（类 ccswitch：配置档 + 连通性测试 + 按能力一键切换） */
@RestController
@RequestMapping("/api/admin/ai")
@RequiredArgsConstructor
public class AdminAiProviderController {

    private final AiProviderService providerService;

    @GetMapping("/providers")
    public List<ProviderProfileOut> listProviders() {
        return providerService.listProfiles();
    }

    @PostMapping("/providers")
    public ProviderProfileOut createProvider(@RequestBody ProviderProfileRequest req) {
        return providerService.create(req);
    }

    @PutMapping("/providers/{provider_id}")
    public ProviderProfileOut updateProvider(@PathVariable("provider_id") long id,
                                             @RequestBody ProviderProfileRequest req) {
        return providerService.update(id, req);
    }

    @DeleteMapping("/providers/{provider_id}")
    public Map<String, Object> deleteProvider(@PathVariable("provider_id") long id) {
        providerService.delete(id);
        return Map.of("ok", true);
    }

    @PostMapping("/providers/{provider_id}/test")
    public Map<String, Object> testProvider(@PathVariable("provider_id") long id) {
        return providerService.testConnection(id);
    }

    @PostMapping("/providers/{provider_id}/activate")
    public Map<String, Object> activate(@PathVariable("provider_id") long id,
                                        @RequestBody(required = false) ActivateRequest req) {
        return providerService.activate(id, req == null ? null : req.getCapability());
    }

    @GetMapping("/routes")
    public Map<String, Object> getRoutes() {
        return providerService.listRoutes();
    }

    @PutMapping("/routes")
    public Map<String, Object> updateRoutes(@RequestBody RoutesUpdateRequest req) {
        return providerService.updateRoutes(req.getRoutes());
    }
}
