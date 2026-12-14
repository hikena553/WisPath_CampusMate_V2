package com.mian02.campus.module.community.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.community.service.CommunityService;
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

/**
 * 交流社区（对应 Python app/api/community.py 的帖子 / 圈子 / 互动部分）。
 * 划词翻译与整页翻译仍留在 Python（依赖翻译服务与进程内缓存）。
 */
@RestController
@RequestMapping("/api/community")
@RequiredArgsConstructor
public class CommunityController {

    private final CommunityService communityService;

    public record CircleCreateRequest(String name, String description, String category) {
    }

    public record PostCreateRequest(String category, String title, String content,
                                    String cover_text, Integer circle_id, List<String> images) {
    }

    public record CommentCreateRequest(String content) {
    }

    // ==================== 圈子 ====================

    @GetMapping("/circles")
    public List<Map<String, Object>> listCircles(Authentication authentication) {
        return communityService.listCircles(userId(authentication));
    }

    @PostMapping("/circles")
    public Map<String, Object> createCircle(@RequestBody CircleCreateRequest request,
                                            Authentication authentication) {
        return communityService.createCircle(userId(authentication), request.name(),
                request.description(), request.category());
    }

    @PostMapping("/circles/{circle_id}/join")
    public Map<String, Object> joinCircle(@PathVariable("circle_id") int circleId,
                                          Authentication authentication) {
        return communityService.joinCircle(userId(authentication), circleId);
    }

    @DeleteMapping("/circles/{circle_id}/join")
    public Map<String, Object> leaveCircle(@PathVariable("circle_id") int circleId,
                                           Authentication authentication) {
        return communityService.leaveCircle(userId(authentication), circleId);
    }

    // ==================== 帖子 ====================

    @GetMapping("/posts")
    public List<Map<String, Object>> listPosts(@RequestParam(value = "category", required = false) String category,
                                               @RequestParam(value = "circle_id", required = false) Integer circleId,
                                               @RequestParam(value = "q", required = false) String q,
                                               @RequestParam(value = "page", defaultValue = "1") int page,
                                               @RequestParam(value = "page_size", defaultValue = "10") int pageSize,
                                               @RequestParam(value = "sort", defaultValue = "new") String sort,
                                               Authentication authentication) {
        return communityService.listPosts(userId(authentication), category, circleId, q, page, pageSize, sort);
    }

    @GetMapping("/following")
    public List<Map<String, Object>> listFollowing(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "page_size", defaultValue = "10") int pageSize,
            Authentication authentication) {
        return communityService.listFollowingPosts(userId(authentication), page, pageSize);
    }

    @PostMapping("/posts")
    public Map<String, Object> createPost(@RequestBody PostCreateRequest request,
                                          Authentication authentication) {
        return communityService.createPost(userId(authentication), request.category(), request.title(),
                request.content(), request.cover_text(), request.circle_id(), request.images());
    }

    @GetMapping("/posts/mine")
    public List<Map<String, Object>> listMyPosts(
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            Authentication authentication) {
        return communityService.listMyPosts(userId(authentication), limit);
    }

    @GetMapping("/users/{user_id}/posts")
    public List<Map<String, Object>> listUserPosts(
            @PathVariable("user_id") int targetId,
            @RequestParam(value = "limit", defaultValue = "20") int limit,
            @RequestParam(value = "before_id", required = false) Integer beforeId,
            Authentication authentication) {
        return communityService.listUserPosts(userId(authentication), targetId, limit, beforeId);
    }

    @GetMapping("/posts/{post_id}")
    public Map<String, Object> getPost(@PathVariable("post_id") int postId, Authentication authentication) {
        return communityService.getPost(userId(authentication), postId);
    }

    @GetMapping("/posts/{post_id}/summary")
    public Map<String, Object> getPostSummary(@PathVariable("post_id") int postId,
                                              Authentication authentication) {
        return communityService.postSummary(userId(authentication), postId);
    }

    @PutMapping("/posts/{post_id}")
    public Map<String, Object> updatePost(@PathVariable("post_id") int postId,
                                          @RequestBody Map<String, Object> body,
                                          Authentication authentication) {
        return communityService.updatePost(userId(authentication), postId, body);
    }

    @DeleteMapping("/posts/{post_id}")
    public Map<String, Object> deletePost(@PathVariable("post_id") int postId,
                                          Authentication authentication) {
        return communityService.deletePost(userId(authentication), postId);
    }

    @PostMapping("/posts/{post_id}/like")
    public Map<String, Object> toggleLike(@PathVariable("post_id") int postId,
                                          Authentication authentication) {
        return communityService.toggleLike(userId(authentication), postId);
    }

    // ==================== 评论 ====================

    @GetMapping("/posts/{post_id}/comments")
    public List<Map<String, Object>> listComments(@PathVariable("post_id") int postId,
                                                  Authentication authentication) {
        return communityService.listComments(userId(authentication), postId);
    }

    @PostMapping("/posts/{post_id}/comments")
    public Map<String, Object> createComment(@PathVariable("post_id") int postId,
                                             @RequestBody CommentCreateRequest request,
                                             Authentication authentication) {
        return communityService.createComment(userId(authentication), postId, request.content());
    }

    @DeleteMapping("/comments/{comment_id}")
    public Map<String, Object> deleteComment(@PathVariable("comment_id") int commentId,
                                             Authentication authentication) {
        return communityService.deleteComment(userId(authentication), commentId);
    }

    // ==================== 推荐 / 热帖 ====================

    @GetMapping("/recommend")
    public List<Map<String, Object>> recommend(
            @RequestParam(value = "limit", defaultValue = "12") int limit,
            @RequestParam(value = "days", defaultValue = "30") int days,
            Authentication authentication) {
        return communityService.recommendPosts(userId(authentication), limit, days);
    }

    @GetMapping("/hot")
    public List<Map<String, Object>> hot(
            @RequestParam(value = "limit", defaultValue = "5") int limit,
            Authentication authentication) {
        return communityService.hotPosts(userId(authentication), limit);
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
