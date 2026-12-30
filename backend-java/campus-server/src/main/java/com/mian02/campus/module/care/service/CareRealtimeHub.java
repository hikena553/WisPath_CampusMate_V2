package com.mian02.campus.module.care.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 即时关怀雷达（SSE）连接池。
 *
 * 与既有 /api/realtime/stream（Python 侧「某业务域变了」的轻量通知）不同，
 * 这里直接推送实时关怀信号快照（中高危预警 / 情绪波动 / 长期未活跃 / 闭环时效），
 * 管理端订阅后无需轮询即可看到新卡片；断线由浏览器 EventSource 自动重连，
 * 重连成功时 Controller 会立即补发一次当前快照。
 */
@Component
@RequiredArgsConstructor
public class CareRealtimeHub {

    private final ObjectMapper objectMapper;

    private final Map<Integer, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public SseEmitter subscribe(int userId) {
        SseEmitter emitter = new SseEmitter(0L);
        emitters.computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet()).add(emitter);
        Runnable cleanup = () -> remove(userId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(e -> cleanup.run());
        return emitter;
    }

    private void remove(int userId, SseEmitter emitter) {
        Set<SseEmitter> set = emitters.get(userId);
        if (set == null) {
            return;
        }
        set.remove(emitter);
        if (set.isEmpty()) {
            emitters.remove(userId, set);
        }
    }

    public boolean send(SseEmitter emitter, String event, Object payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            emitter.send(SseEmitter.event().name(event).data(json, MediaType.TEXT_PLAIN));
            return true;
        } catch (IOException | IllegalStateException e) {
            return false;
        }
    }

    /** 向所有在线订阅者广播；发送失败的连接立即摘除，避免僵尸连接堆积。 */
    public void broadcast(String event, Object payload) {
        for (Map.Entry<Integer, Set<SseEmitter>> entry : emitters.entrySet()) {
            for (SseEmitter emitter : Set.copyOf(entry.getValue())) {
                if (!send(emitter, event, payload)) {
                    remove(entry.getKey(), emitter);
                }
            }
        }
    }

    public int subscriberCount() {
        int n = 0;
        for (Set<SseEmitter> set : emitters.values()) {
            n += set.size();
        }
        return n;
    }
}
