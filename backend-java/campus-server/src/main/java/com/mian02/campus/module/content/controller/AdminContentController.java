package com.mian02.campus.module.content.controller;

import com.mian02.campus.module.content.service.AdminContentService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 管理端 · 统一内容列表（学习资源 + 外部资讯）与资讯摘要补全。 */
@RestController
@RequestMapping("/api/admin/contents")
@RequiredArgsConstructor
public class AdminContentController {

    private final AdminContentService adminContentService;

    @GetMapping
    public Map<String, Object> list(@RequestParam(value = "content_type", defaultValue = "all") String contentType,
                                    @RequestParam(value = "q", defaultValue = "") String q,
                                    @RequestParam(value = "category", required = false) String category,
                                    @RequestParam(value = "page", defaultValue = "1") int page,
                                    @RequestParam(value = "page_size", defaultValue = "20") int pageSize,
                                    Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return adminContentService.list(contentType, q, category, page, pageSize);
    }

    @PostMapping("/{content_type}/{item_id}/summary")
    public Map<String, Object> summary(@PathVariable("content_type") String contentType,
                                       @PathVariable("item_id") int itemId,
                                       Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return adminContentService.generateSummary(contentType, itemId);
    }
}
