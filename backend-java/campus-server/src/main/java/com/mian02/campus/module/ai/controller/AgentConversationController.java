package com.mian02.campus.module.ai.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.ai.service.AgentConversationService;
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
 * AI 对话（会话）管理（对应 Python app/api/conversations.py）。
 * 会话列表 / 新建 / 更新 / 软删除 / 恢复 / 批量操作 / 消息读写。
 */
@RestController
@RequestMapping("/api/agent/conversations")
@RequiredArgsConstructor
public class AgentConversationController {

    private final AgentConversationService conversationService;

    @GetMapping
    public Map<String, Object> list(@RequestParam(value = "offset", defaultValue = "0") int offset,
                                    @RequestParam(value = "limit", defaultValue = "30") int limit,
                                    @RequestParam(value = "q", defaultValue = "") String q,
                                    @RequestParam(value = "archived", defaultValue = "false") boolean archived,
                                    Authentication authentication) {
        return conversationService.list(userId(authentication), offset, limit, q, archived);
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body,
                                      Authentication authentication) {
        if (body == null) {
            throw BizException.unprocessable("请求体格式错误");
        }
        return conversationService.create(userId(authentication), body);
    }

    @PostMapping("/batch")
    public Map<String, Object> batch(@RequestBody(required = false) Map<String, Object> body,
                                     Authentication authentication) {
        if (body == null) {
            throw BizException.unprocessable("请求体格式错误");
        }
        return conversationService.batch(userId(authentication), body);
    }

    @PutMapping("/{conv_id}")
    public Map<String, Object> update(@PathVariable("conv_id") int convId,
                                      @RequestBody(required = false) Map<String, Object> body,
                                      Authentication authentication) {
        if (body == null) {
            throw BizException.unprocessable("请求体格式错误");
        }
        return conversationService.update(userId(authentication), convId, body);
    }

    @DeleteMapping("/{conv_id}")
    public Map<String, Object> delete(@PathVariable("conv_id") int convId, Authentication authentication) {
        return conversationService.delete(userId(authentication), convId);
    }

    @PostMapping("/{conv_id}/restore")
    public Map<String, Object> restore(@PathVariable("conv_id") int convId, Authentication authentication) {
        return conversationService.restore(userId(authentication), convId);
    }

    @GetMapping("/{conv_id}/messages")
    public List<Map<String, Object>> messages(@PathVariable("conv_id") int convId, Authentication authentication) {
        return conversationService.messages(userId(authentication), convId);
    }

    @PostMapping("/{conv_id}/messages")
    public Map<String, Object> addMessage(@PathVariable("conv_id") int convId,
                                          @RequestBody(required = false) Map<String, Object> body,
                                          Authentication authentication) {
        if (body == null) {
            throw BizException.unprocessable("请求体格式错误");
        }
        return conversationService.addMessage(userId(authentication), convId, body);
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
