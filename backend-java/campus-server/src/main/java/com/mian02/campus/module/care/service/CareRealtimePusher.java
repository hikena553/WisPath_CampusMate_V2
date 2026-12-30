package com.mian02.campus.module.care.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 实时关怀信号定时刷新：仅当有管理端订阅者在线时才查库并广播，
 * 避免无人打开关怀中心时空转。前端收到 "signals" 事件后按 id 差集判断新风险并触发声光提醒。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CareRealtimePusher {

    private final CareRealtimeHub hub;
    private final CareRealtimeService realtimeService;

    @Scheduled(initialDelay = 12_000, fixedDelay = 15_000)
    public void push() {
        if (hub.subscriberCount() == 0) {
            return;
        }
        try {
            Map<String, Object> data = realtimeService.signals();
            hub.broadcast("signals", data);
        } catch (Exception ex) {
            log.warn("实时关怀信号推送失败: {}", ex.getMessage());
        }
    }
}
