package com.mian02.campus.module.content.controller;

import com.mian02.campus.module.content.service.FeedService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 管理端 · 外部资讯统一管理（/api/admin/feeds 共 9 个端点，其中 POST /refresh 仍留 Python 侧）。
 * 本控制器覆盖：资讯源增删改查、资讯条目分页/审核/删除。
 */
@RestController
@RequestMapping("/api/admin/feeds")
@RequiredArgsConstructor
public class AdminFeedController {

    private final FeedService feedService;

    public record FeedItemUpdateRequest(Boolean is_highlight, String review_status, String review_note) {
    }

    @GetMapping("/sources")
    public List<Map<String, Object>> sources(@RequestParam(value = "source_type", defaultValue = "all") String sourceType,
                                             Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return feedService.adminSources(sourceType);
    }

    @PostMapping("/sources")
    public Map<String, Object> createSource(@RequestBody Map<String, Object> body, Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return feedService.createSource(body, true);
    }

    @PatchMapping("/sources/{source_id}")
    public Map<String, Object> updateSource(@PathVariable("source_id") int sourceId,
                                            @RequestBody Map<String, Object> body,
                                            Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return feedService.updateSource(sourceId, body, true);
    }

    @DeleteMapping("/sources/{source_id}")
    public Map<String, Object> deleteSource(@PathVariable("source_id") int sourceId, Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return feedService.deleteSource(sourceId, true);
    }

    @GetMapping("/items")
    public Map<String, Object> items(@RequestParam(value = "source_type", defaultValue = "all") String sourceType,
                                     @RequestParam(value = "q", defaultValue = "") String q,
                                     @RequestParam(value = "feed_key", required = false) String feedKey,
                                     @RequestParam(value = "review_status", required = false) String reviewStatus,
                                     @RequestParam(value = "page", defaultValue = "1") int page,
                                     @RequestParam(value = "page_size", defaultValue = "20") int pageSize,
                                     Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return feedService.adminItems(sourceType, q, feedKey, reviewStatus, page, pageSize);
    }

    @PatchMapping("/items/{item_id}")
    public Map<String, Object> updateItem(@PathVariable("item_id") int itemId,
                                          @RequestBody FeedItemUpdateRequest request,
                                          Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return feedService.updateItem(itemId, request.is_highlight(), request.review_status(), request.review_note());
    }

    @DeleteMapping("/items/{item_id}")
    public Map<String, Object> deleteItem(@PathVariable("item_id") int itemId, Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return feedService.deleteItem(itemId);
    }
}
