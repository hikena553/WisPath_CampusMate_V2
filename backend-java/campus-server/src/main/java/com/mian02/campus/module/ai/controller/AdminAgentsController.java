package com.mian02.campus.module.ai.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.ai.dto.AgentCreateRequest;
import com.mian02.campus.module.ai.dto.AgentUpdateRequest;
import com.mian02.campus.module.ai.service.AdminAgentsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

/** 管理端 Agent 配置与调用记录（/api/admin/agents*、/api/admin/agent-runs*） */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminAgentsController {

    private final AdminAgentsService service;

    @GetMapping("/agents")
    public List<Map<String, Object>> listAgents() {
        return service.listAgents();
    }

    @PostMapping("/agents")
    public ResponseEntity<Map<String, Object>> createAgent(@RequestBody AgentCreateRequest body,
                                                           Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createAgent(body, (int) adminId));
    }

    @PutMapping("/agents/{code}")
    public Map<String, Object> updateAgent(@PathVariable("code") String code,
                                           @RequestBody AgentUpdateRequest body,
                                           Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return service.updateAgent(code, body, (int) adminId);
    }

    @DeleteMapping("/agents/{code}")
    public Map<String, Object> deleteAgent(@PathVariable("code") String code) {
        service.deleteAgent(code);
        return Map.of("ok", true);
    }

    @GetMapping("/agents/{code}/versions")
    public List<Map<String, Object>> listVersions(@PathVariable("code") String code) {
        return service.listVersions(code);
    }

    @PostMapping("/agents/{code}/rollback/{version}")
    public Map<String, Object> rollback(@PathVariable("code") String code,
                                        @PathVariable("version") int version,
                                        Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return service.rollback(code, version, (int) adminId);
    }

    @GetMapping("/agent-runs")
    public List<Map<String, Object>> listRuns(
            @RequestParam(name = "agent_code", required = false) String agentCode,
            @RequestParam(name = "days", defaultValue = "7") int days,
            @RequestParam(name = "limit", defaultValue = "100") int limit) {
        return service.listRuns(agentCode, days, limit);
    }

    @GetMapping("/agent-runs/page")
    public Map<String, Object> listRunsPage(
            @RequestParam(name = "agent_code", required = false) String agentCode,
            @RequestParam(name = "days", defaultValue = "7") int days,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "page_size", defaultValue = "10") int pageSize) {
        return service.listRunsPage(agentCode, days, page, pageSize);
    }
}
