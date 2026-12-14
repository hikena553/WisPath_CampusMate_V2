package com.mian02.campus.module.message.ws;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.handler.SimpleUrlHandlerMapping;
import org.springframework.web.socket.server.support.WebSocketHttpRequestHandler;

import java.util.Map;

/**
 * 聊天 WebSocket 注册（对应 Python FastAPI 的 /api/messages/ws）。
 *
 * 必须排在 RequestMappingHandlerMapping（order=0）之前：
 * 否则握手请求 GET /api/messages/ws 会先被 /api/messages/{user_id} 匹配走，
 * 把 "ws" 当 path 参数转 int 失败 → 422，WebSocket 永远连不上。
 * 鉴权在 ChatWebSocketHandler 内按 token 校验（Query / Cookie），故不限制 Origin。
 */
@Configuration
@RequiredArgsConstructor
public class ChatWebSocketConfig {

    /** 与 Spring 内置 WebSocket 映射同级，但提前到 MVC 之前 */
    private static final int ORDER_BEFORE_MVC = -1;

    @Bean
    public HandlerMapping chatWebSocketHandlerMapping(ChatWebSocketHandler chatWebSocketHandler) {
        SimpleUrlHandlerMapping mapping = new SimpleUrlHandlerMapping();
        mapping.setOrder(ORDER_BEFORE_MVC);
        mapping.setUrlMap(Map.of("/api/messages/ws", new WebSocketHttpRequestHandler(chatWebSocketHandler)));
        return mapping;
    }
}
