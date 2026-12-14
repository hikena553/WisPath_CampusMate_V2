package com.mian02.campus.module.content.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.content.service.LostFoundService;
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

/** 失物招领（/api/lost-found 7 个端点：列表 / 检索 / 详情 / 发布 / 状态流转 / 删除 / 留言） */
@RestController
@RequestMapping("/api/lost-found")
@RequiredArgsConstructor
public class LostFoundController {

    private final LostFoundService lostFoundService;

    public record ItemCreateRequest(String type, String title, String description, String location,
                                    String contact, String image_url) {
    }

    public record StatusUpdateRequest(String status, String claimant_name, String claimant_contact,
                                      String claim_note) {
    }

    public record CommentCreateRequest(String content) {
    }

    @GetMapping("/items")
    public List<Map<String, Object>> list(@RequestParam(value = "type", required = false) String type,
                                          @RequestParam(value = "status", required = false) String status,
                                          @RequestParam(value = "sort", defaultValue = "new") String sort) {
        return lostFoundService.list(type, status, sort);
    }

    @GetMapping("/search")
    public Map<String, Object> search(@RequestParam("q") String q,
                                      @RequestParam(value = "type", defaultValue = "all") String type,
                                      @RequestParam(value = "limit", defaultValue = "5") int limit) {
        return lostFoundService.search(q, type, limit);
    }

    @GetMapping("/items/{item_id}")
    public Map<String, Object> detail(@PathVariable("item_id") int itemId) {
        return lostFoundService.detail(itemId);
    }

    @PostMapping("/items")
    public Map<String, Object> create(@RequestBody ItemCreateRequest request, Authentication authentication) {
        return lostFoundService.create(userId(authentication), request.type(), request.title(),
                request.description(), request.location(), request.contact(), request.image_url());
    }

    @PutMapping("/items/{item_id}/status")
    public Map<String, Object> updateStatus(@PathVariable("item_id") int itemId,
                                            @RequestBody StatusUpdateRequest request,
                                            Authentication authentication) {
        return lostFoundService.updateStatus(userId(authentication), itemId, request.status(),
                request.claimant_name(), request.claimant_contact(), request.claim_note());
    }

    @DeleteMapping("/items/{item_id}")
    public Map<String, Object> delete(@PathVariable("item_id") int itemId, Authentication authentication) {
        return lostFoundService.delete(userId(authentication), itemId);
    }

    @PostMapping("/items/{item_id}/comments")
    public Map<String, Object> createComment(@PathVariable("item_id") int itemId,
                                             @RequestBody CommentCreateRequest request,
                                             Authentication authentication) {
        return lostFoundService.createComment(userId(authentication), itemId, request.content());
    }

    private static long userId(Authentication authentication) {
        return ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
