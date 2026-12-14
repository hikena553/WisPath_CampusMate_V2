package com.mian02.campus.module.plan.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.plan.entity.LearningEvent;
import com.mian02.campus.module.plan.mapper.LearningEventMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 学情事件底座（复刻 Python app/services/learning_event_service.py 的 emit）：
 * 旁路写入，绝不抛出异常影响主流程。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LearningEventService {

    private final LearningEventMapper eventMapper;
    private final ObjectMapper objectMapper;

    public void emit(int actorId, String verb, String objectType, Integer objectId,
                     Map<String, Object> result, Map<String, Object> context) {
        try {
            LearningEvent e = new LearningEvent();
            e.setActorId(actorId);
            e.setVerb(verb);
            e.setObjectType(objectType == null ? "" : objectType);
            e.setObjectId(objectId);
            e.setResultJson(result == null ? null : objectMapper.writeValueAsString(result));
            e.setContextJson(context == null ? null : objectMapper.writeValueAsString(context));
            e.setOccurredAt(LocalDateTime.now());
            eventMapper.insert(e);
        } catch (Exception ex) {
            log.warn("学情事件写入失败 verb={} actor={}: {}", verb, actorId, ex.getMessage());
        }
    }
}
