package com.mian02.campus.module.content.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.content.service.FeedbackService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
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
 * 反馈（/api/feedbacks 共 8 个端点，其中词云依赖 jieba 分词仍留在 Python 侧）。
 * 本控制器覆盖：提交 / 列表 / 服务端分页 / 状态统计 / 详情 / 标记处理中 / 回复。
 */
@RestController
@RequestMapping("/api/feedbacks")
@RequiredArgsConstructor
public class FeedbackController {

    private final FeedbackService feedbackService;

    public record FeedbackCreateRequest(String type, String title, String content, String contact) {
    }

    public record FeedbackReplyRequest(String reply, String status) {
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody FeedbackCreateRequest request, Authentication authentication) {
        return feedbackService.create(userId(authentication), request.type(), request.title(),
                request.content(), request.contact());
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(value = "status", required = false) String status,
                                         @RequestParam(value = "type", required = false) String type,
                                         @RequestParam(value = "page", defaultValue = "1") int page,
                                         @RequestParam(value = "page_size", defaultValue = "20") int pageSize,
                                         Authentication authentication) {
        return feedbackService.list(userId(authentication), status, type, page, pageSize);
    }

    @GetMapping("/page")
    public Map<String, Object> page(@RequestParam(value = "status", required = false) String status,
                                    @RequestParam(value = "type", required = false) String type,
                                    @RequestParam(value = "q", required = false) String q,
                                    @RequestParam(value = "page", defaultValue = "1") int page,
                                    @RequestParam(value = "page_size", defaultValue = "20") int pageSize,
                                    Authentication authentication) {
        return feedbackService.page(userId(authentication), status, type, q, page, pageSize);
    }

    @GetMapping("/stats")
    public Map<String, Object> stats(Authentication authentication) {
        return feedbackService.stats(userId(authentication));
    }

    @GetMapping("/{feedback_id}")
    public Map<String, Object> detail(@PathVariable("feedback_id") int feedbackId, Authentication authentication) {
        return feedbackService.detail(userId(authentication), feedbackId);
    }

    @PutMapping("/{feedback_id}/processing")
    public Map<String, Object> markProcessing(@PathVariable("feedback_id") int feedbackId,
                                              Authentication authentication) {
        return feedbackService.markProcessing(userId(authentication), feedbackId);
    }

    @PutMapping("/{feedback_id}/reply")
    public Map<String, Object> reply(@PathVariable("feedback_id") int feedbackId,
                                     @RequestBody FeedbackReplyRequest request,
                                     Authentication authentication) {
        return feedbackService.reply(userId(authentication), feedbackId, request.reply(), request.status());
    }

    private static long userId(Authentication authentication) {
        return ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
