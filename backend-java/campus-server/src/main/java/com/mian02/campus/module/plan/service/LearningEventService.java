package com.mian02.campus.module.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.plan.entity.LearningEvent;
import com.mian02.campus.module.plan.mapper.LearningEventMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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

    /** 复刻 Python learning_event_service.query：按人/谓语/对象/天数过滤，occurred_at 倒序。 */
    public List<Map<String, Object>> query(Integer actorId, String verb, String objectType,
                                           Integer days, int limit, int offset) {
        LambdaQueryWrapper<LearningEvent> qw = new LambdaQueryWrapper<>();
        if (actorId != null) {
            qw.eq(LearningEvent::getActorId, actorId);
        }
        if (verb != null && !verb.isEmpty()) {
            qw.eq(LearningEvent::getVerb, verb);
        }
        if (objectType != null && !objectType.isEmpty()) {
            qw.eq(LearningEvent::getObjectType, objectType);
        }
        if (days != null && days > 0) {
            qw.ge(LearningEvent::getOccurredAt, LocalDateTime.now().minusDays(days));
        }
        qw.orderByDesc(LearningEvent::getOccurredAt).orderByDesc(LearningEvent::getId);
        qw.last("LIMIT " + limit + " OFFSET " + offset);
        List<Map<String, Object>> out = new ArrayList<>();
        for (LearningEvent e : eventMapper.selectList(qw)) {
            out.add(serialize(e));
        }
        return out;
    }

    private Map<String, Object> serialize(LearningEvent e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("actor_id", e.getActorId());
        m.put("verb", e.getVerb());
        m.put("object_type", e.getObjectType());
        m.put("object_id", e.getObjectId());
        m.put("result", loadJson(e.getResultJson()));
        m.put("context", loadJson(e.getContextJson()));
        m.put("occurred_at", e.getOccurredAt() == null ? "" : e.getOccurredAt().toString());
        return m;
    }

    private Map<String, Object> loadJson(String raw) {
        if (raw == null || raw.isEmpty()) {
            return new LinkedHashMap<>();
        }
        try {
            Object data = objectMapper.readValue(raw, Object.class);
            if (data instanceof Map<?, ?> map) {
                Map<String, Object> out = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    out.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                return out;
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("value", data);
            return out;
        } catch (Exception ex) {
            return new LinkedHashMap<>();
        }
    }
}
