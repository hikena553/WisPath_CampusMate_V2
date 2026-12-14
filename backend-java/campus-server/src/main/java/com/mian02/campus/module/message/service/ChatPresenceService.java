package com.mian02.campus.module.message.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 用户级 WebSocket 连接池（对应 Python app/services/ws_manager.py）。
 *
 * 同一用户可能同时有多个连接（布局层全局未读提醒 + 消息页实时推送），
 * 因此按 user_id 维护连接集合，推送时逐个下发。
 */
@Service
@RequiredArgsConstructor
public class ChatPresenceService {

    private final ObjectMapper objectMapper;

    private final Map<Integer, Set<WebSocketSession>> active = new ConcurrentHashMap<>();

    /** 登记一条连接，返回该用户是否由「离线」转为「在线」（首条连接）。 */
    public boolean connect(int userId, WebSocketSession session) {
        AtomicBoolean first = new AtomicBoolean(false);
        active.compute(userId, (key, sessions) -> {
            Set<WebSocketSession> current = sessions == null ? ConcurrentHashMap.newKeySet() : sessions;
            first.set(current.isEmpty());
            current.add(session);
            return current;
        });
        return first.get();
    }

    /** 摘除一条连接，返回该用户是否由「在线」转为「离线」（最后一条连接）。 */
    public boolean disconnect(int userId, WebSocketSession session) {
        AtomicBoolean last = new AtomicBoolean(false);
        active.compute(userId, (key, sessions) -> {
            if (sessions == null) {
                return null;
            }
            sessions.remove(session);
            if (sessions.isEmpty()) {
                last.set(true);
                return null;
            }
            return sessions;
        });
        return last.get();
    }

    public boolean isOnline(int userId) {
        Set<WebSocketSession> sessions = active.get(userId);
        return sessions != null && !sessions.isEmpty();
    }

    public Set<Integer> onlineIds() {
        return Set.copyOf(active.keySet());
    }

    public void sendJson(int userId, Object payload) {
        Set<WebSocketSession> sessions = active.get(userId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            return;
        }
        for (WebSocketSession session : sessions) {
            sendText(userId, session, json);
        }
    }

    /** 向所有在线用户下发同一条消息（用于在线状态变更广播）。 */
    public void broadcast(Object payload) {
        for (Integer userId : Set.copyOf(active.keySet())) {
            sendJson(userId, payload);
        }
    }

    private void sendText(int userId, WebSocketSession session, String json) {
        if (!session.isOpen()) {
            disconnect(userId, session);
            return;
        }
        try {
            // 同一连接的并发发送会抛异常，按连接串行化
            synchronized (session) {
                session.sendMessage(new TextMessage(json));
            }
        } catch (Exception e) {
            disconnect(userId, session);
        }
    }
}
