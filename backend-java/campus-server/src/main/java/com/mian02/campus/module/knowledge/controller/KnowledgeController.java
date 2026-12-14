package com.mian02.campus.module.knowledge.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.knowledge.service.KnowledgeService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 知识库公共检索（GET /api/knowledge/search，RAG 混合检索） */
@RestController
@RequestMapping("/api/knowledge")
@RequiredArgsConstructor
public class KnowledgeController {

    private final KnowledgeService knowledgeService;

    @GetMapping("/search")
    public Map<String, Object> search(@RequestParam("q") String q,
                                      @RequestParam(name = "limit", defaultValue = "5") int limit,
                                      Authentication authentication) {
        String query = q == null ? "" : q.trim();
        if (query.isEmpty() || query.length() > 100) {
            throw BizException.unprocessable("q 长度需在 1-100 之间");
        }
        int lim = Math.max(1, Math.min(20, limit));
        Long userId = null;
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser au) {
            userId = au.id();
        }
        KnowledgeService.SearchResult result = knowledgeService.searchForUser(userId, query, lim);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("results", result.hits());
        out.put("count", result.hits().size());
        out.put("trace_id", "kb-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        out.put("meta", result.meta());
        return out;
    }
}
