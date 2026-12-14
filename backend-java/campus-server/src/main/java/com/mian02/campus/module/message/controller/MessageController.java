package com.mian02.campus.module.message.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.message.service.MessageService;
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
 * 单聊消息（对应 Python app/api/messages.py，WebSocket 见 ChatWebSocketHandler）。
 * 会话列表 / 置顶 / 删除 / 未读汇总 / 文件页 / 历史消息 / 已读 / 发送。
 */
@RestController
@RequestMapping("/api/messages")
@RequiredArgsConstructor
public class MessageController {

    private final MessageService messageService;

    public record SessionPinRequest(String session_key, Boolean pinned) {
    }

    public record SendRequest(Integer receiver_id, String content) {
    }

    @GetMapping("/conversations")
    public List<Map<String, Object>> conversations(Authentication authentication) {
        return messageService.conversations(userId(authentication));
    }

    // ==================== 会话置顶 ====================

    @GetMapping("/pins")
    public Map<String, Object> listPins(Authentication authentication) {
        return messageService.listPins(userId(authentication));
    }

    @PutMapping("/pins")
    public Map<String, Object> setPin(@RequestBody(required = false) SessionPinRequest request,
                                      Authentication authentication) {
        if (request == null || request.session_key() == null || request.pinned() == null) {
            throw BizException.unprocessable("请求体格式错误");
        }
        return messageService.setPin(userId(authentication), request.session_key(), request.pinned());
    }

    // ==================== 会话删除（用户级隐藏） ====================

    @DeleteMapping("/sessions/{session_key}")
    public Map<String, Object> deleteSession(@PathVariable("session_key") String sessionKey,
                                             Authentication authentication) {
        return messageService.deleteSession(userId(authentication), sessionKey);
    }

    // ==================== 未读汇总 / 一键清除 ====================

    @GetMapping("/unread-summary")
    public Map<String, Object> unreadSummary(Authentication authentication) {
        return messageService.unreadSummary(userId(authentication));
    }

    @PutMapping("/read-all")
    public Map<String, Object> markAllRead(Authentication authentication) {
        return messageService.markAllRead(userId(authentication));
    }

    // ==================== 跨会话文件汇总 ====================

    @GetMapping("/files")
    public Map<String, Object> listSharedFiles(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "file_type", required = false) String fileType,
            @RequestParam(value = "limit", defaultValue = "200") int limit,
            Authentication authentication) {
        return messageService.listSharedFiles(userId(authentication), keyword, fileType, limit);
    }

    // ==================== 历史消息 / 已读 / 发送 ====================

    @PutMapping("/read/{user_id}")
    public Map<String, Object> markRead(@PathVariable("user_id") int targetId, Authentication authentication) {
        return messageService.markRead(userId(authentication), targetId);
    }

    @PostMapping("/send")
    public Map<String, Object> send(@RequestBody(required = false) SendRequest request,
                                    Authentication authentication) {
        if (request == null || request.content() == null) {
            throw BizException.unprocessable("消息内容必填");
        }
        return messageService.send(userId(authentication), request.receiver_id(), request.content());
    }

    @GetMapping("/{user_id}")
    public List<Map<String, Object>> history(@PathVariable("user_id") int targetId,
                                             Authentication authentication) {
        return messageService.history(userId(authentication), targetId);
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
