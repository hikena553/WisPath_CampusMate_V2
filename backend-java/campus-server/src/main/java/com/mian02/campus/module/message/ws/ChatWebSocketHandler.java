package com.mian02.campus.module.message.ws;

import com.mian02.campus.infra.redis.TokenBlacklist;
import com.mian02.campus.infra.security.JwtTokenProvider;
import com.mian02.campus.infra.security.SecurityProperties;
import com.mian02.campus.module.message.service.ChatPresenceService;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 聊天 WebSocket（对应 Python app/api/messages.py 的 /ws）。
 *
 * 认证：Query 参数优先，其次 httpOnly Cookie（刷新后内存 token 为空时靠 Cookie 保持会话）。
 * 认证失败直接以 4001 关闭（前端据此不重连）。
 * 首次连接广播上线、最后一条连接断开广播下线（presence 事件驱动前端在线状态）。
 */
@Component
@RequiredArgsConstructor
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private static final int CLOSE_UNAUTHORIZED = 4001;
    private static final String ATTR_USER_ID = "chat_user_id";

    private final ChatPresenceService presence;
    private final JwtTokenProvider jwtTokenProvider;
    private final TokenBlacklist tokenBlacklist;
    private final SecurityProperties securityProperties;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String token = resolveToken(session);
        Claims claims = token == null ? null : jwtTokenProvider.parseOrNull(token);
        if (claims == null || tokenBlacklist.isRevoked(token)) {
            session.close(new CloseStatus(CLOSE_UNAUTHORIZED, "unauthorized"));
            return;
        }
        int userId = parseUserId(claims.getSubject());
        if (userId <= 0) {
            session.close(new CloseStatus(CLOSE_UNAUTHORIZED, "unauthorized"));
            return;
        }
        session.getAttributes().put(ATTR_USER_ID, userId);
        if (presence.connect(userId, session)) {
            // 首次连接（离线 → 在线）：广播上线状态
            presence.broadcast(presencePayload(userId, true));
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        // 客户端只发心跳 / 空帧，服务端不需要处理
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Object value = session.getAttributes().get(ATTR_USER_ID);
        if (!(value instanceof Integer userId)) {
            return;
        }
        if (presence.disconnect(userId, session)) {
            // 最后一条连接断开（在线 → 离线）：广播下线状态
            presence.broadcast(presencePayload(userId, false));
        }
    }

    private static Map<String, Object> presencePayload(int userId, boolean online) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "presence");
        payload.put("user_id", userId);
        payload.put("online", online);
        return payload;
    }

    private static int parseUserId(String subject) {
        if (subject == null) {
            return 0;
        }
        try {
            return Integer.parseInt(subject.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private String resolveToken(WebSocketSession session) {
        if (session.getUri() != null) {
            String query = session.getUri().getQuery();
            if (query != null) {
                for (String part : query.split("&")) {
                    int eq = part.indexOf('=');
                    if (eq > 0 && "token".equals(part.substring(0, eq))) {
                        String raw = part.substring(eq + 1);
                        String decoded = URLDecoder.decode(raw, StandardCharsets.UTF_8);
                        if (!decoded.isBlank()) {
                            return decoded;
                        }
                    }
                }
            }
        }
        List<String> cookies = session.getHandshakeHeaders().get("cookie");
        if (cookies == null) {
            return null;
        }
        String prefix = securityProperties.getCookieName() + "=";
        for (String header : cookies) {
            for (String part : header.split(";")) {
                String item = part.trim();
                if (item.startsWith(prefix)) {
                    String value = item.substring(prefix.length());
                    if (!value.isBlank()) {
                        return URLDecoder.decode(value, StandardCharsets.UTF_8);
                    }
                }
            }
        }
        return null;
    }
}
