package com.mian02.campus.module.care.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.care.entity.EmotionRecord;
import com.mian02.campus.module.care.mapper.EmotionRecordMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 情绪垃圾桶（对应 Python app/api/emotions.py）：识别结果写入、历史回看、统计与清理。
 *
 * 时间口径：`created_at` / `resolved_at` 是 naive UTC（Python 用
 * `datetime.now(timezone.utc).replace(tzinfo=None)`），Java 侧必须同样用 UTC 的 LocalDateTime。
 */
@Service
@RequiredArgsConstructor
public class EmotionService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    /** 与 Python EMOTION_LABELS 的插入顺序一致（breakdown 顺序依赖它）。 */
    private static final Map<String, String> EMOTION_LABELS = new LinkedHashMap<>();
    private static final Map<String, String> WEEK_LABELS = new LinkedHashMap<>();

    static {
        EMOTION_LABELS.put("neutral", "平静");
        EMOTION_LABELS.put("happy", "开心");
        EMOTION_LABELS.put("sad", "难过");
        EMOTION_LABELS.put("angry", "生气");
        EMOTION_LABELS.put("fearful", "害怕");
        EMOTION_LABELS.put("disgusted", "厌恶");
        EMOTION_LABELS.put("surprised", "惊讶");
        EMOTION_LABELS.put("negative", "低落");
        WEEK_LABELS.put("neutral", "平静");
        WEEK_LABELS.put("happy", "开心");
        WEEK_LABELS.put("sad", "难过");
        WEEK_LABELS.put("angry", "生气");
        WEEK_LABELS.put("fearful", "害怕");
        WEEK_LABELS.put("disgusted", "厌恶");
        WEEK_LABELS.put("surprised", "惊讶");
        WEEK_LABELS.put("negative", "低落");
    }

    private final EmotionRecordMapper emotionMapper;
    private final com.mian02.campus.module.user.mapper.UserMapper userMapper;

    public com.mian02.campus.module.user.entity.User requireCurrentUser(int id) {
        com.mian02.campus.module.user.entity.User user = userMapper.selectById(id);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static double round(double value, int scale) {
        return new BigDecimal(value).setScale(scale, RoundingMode.HALF_EVEN).doubleValue();
    }

    private static double clampConfidence(double value) {
        return round(Math.max(0.0, Math.min(1.0, value)), 4);
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static double number(Object value) {
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        if (value == null) {
            return 0;
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException e) {
            throw BizException.unprocessable("参数不合法");
        }
    }

    private static String iso(LocalDateTime value) {
        return value == null ? null : value.format(ISO);
    }

    // ==================== 写入 ====================

    @Transactional
    public Map<String, Object> record(int userId, String emotion, String rawConfidence, String source,
                                      Integer conversationId, String note) {
        if (emotion == null) {
            throw BizException.unprocessable("emotion 不能为空");
        }
        if (note != null && note.length() > 200) {
            throw BizException.unprocessable("note 长度不能超过 200");
        }
        double confidence = rawConfidence == null ? 0 : number(rawConfidence);

        EmotionRecord record = new EmotionRecord();
        record.setUserId(userId);
        record.setEmotion(EMOTION_LABELS.containsKey(emotion) ? emotion : "neutral");
        record.setConfidence((float) clampConfidence(confidence));
        record.setSource(source == null ? "voice_call" : source);
        record.setConversationId(conversationId);
        String trimmed = note == null ? "" : note.strip();
        record.setNote(trimmed.isEmpty() ? null : (trimmed.length() > 200 ? trimmed.substring(0, 200) : trimmed));
        record.setCreatedAt(LocalDateTime.now());
        emotionMapper.insert(record);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("id", record.getId());
        return out;
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> recordBatch(int userId, Map<String, Object> body) {
        Object raw = body == null ? null : body.get("records");
        List<Object> items = new ArrayList<>();
        if (raw instanceof List<?> list) {
            items.addAll(list);
        } else if (raw != null) {
            return invalidBatch();
        }
        if (items.size() > 500) {
            return invalidBatch();
        }
        for (Object item : items) {
            Map<String, Object> row = item instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
            String emotion = text(row.getOrDefault("emotion", "neutral"));
            EmotionRecord record = new EmotionRecord();
            record.setUserId(userId);
            record.setEmotion(EMOTION_LABELS.containsKey(emotion) ? emotion : "neutral");
            record.setConfidence((float) clampConfidence(number(row.getOrDefault("confidence", 0))));
            String source = text(row.get("source"));
            record.setSource(source.isEmpty() ? "voice_call" : source);
            Object conversationId = row.get("conversation_id");
            record.setConversationId(conversationId instanceof Number n ? n.intValue() : null);
            record.setCreatedAt(LocalDateTime.now());
            emotionMapper.insert(record);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("count", items.size());
        return out;
    }

    private static Map<String, Object> invalidBatch() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("msg", "参数不合法");
        return out;
    }

    // ==================== 查询 ====================

    public List<Map<String, Object>> history(int userId, int days, int limit, String status) {
        LocalDateTime since = utcNow().minusDays(days);
        LambdaQueryWrapper<EmotionRecord> wrapper = new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getUserId, userId)
                .ge(EmotionRecord::getCreatedAt, since);
        if ("pending".equals(status)) {
            wrapper.isNull(EmotionRecord::getResolvedAt);
        } else if ("resolved".equals(status)) {
            wrapper.isNotNull(EmotionRecord::getResolvedAt);
        }
        wrapper.orderByDesc(EmotionRecord::getCreatedAt).last("LIMIT " + limit);

        List<Map<String, Object>> out = new ArrayList<>();
        for (EmotionRecord record : emotionMapper.selectList(wrapper)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", record.getId());
            item.put("emotion", record.getEmotion());
            item.put("label", EMOTION_LABELS.getOrDefault(record.getEmotion(), record.getEmotion()));
            item.put("confidence", record.getConfidence());
            item.put("source", record.getSource());
            item.put("note", record.getNote());
            item.put("resolved_at", iso(record.getResolvedAt()));
            item.put("conversation_id", record.getConversationId());
            item.put("created_at", iso(record.getCreatedAt()));
            out.add(item);
        }
        return out;
    }

    public Map<String, Object> stats(int userId, int days) {
        LocalDateTime since = utcNow().minusDays(days);
        List<EmotionRecord> rows = emotionMapper.selectList(new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getUserId, userId)
                .ge(EmotionRecord::getCreatedAt, since));

        Map<String, Integer> statMap = new LinkedHashMap<>();
        for (String key : EMOTION_LABELS.keySet()) {
            statMap.put(key, 0);
        }
        for (EmotionRecord row : rows) {
            if (row.getEmotion() != null && statMap.containsKey(row.getEmotion())) {
                statMap.merge(row.getEmotion(), 1, Integer::sum);
            }
        }
        int total = 0;
        for (Integer value : statMap.values()) {
            total += value;
        }
        List<Map<String, Object>> breakdown = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : statMap.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("emotion", entry.getKey());
            item.put("label", EMOTION_LABELS.get(entry.getKey()));
            item.put("count", entry.getValue());
            item.put("percent", total == 0 ? (Object) Integer.valueOf(0)
                    : (Object) round(entry.getValue() * 100.0 / total, 1));
            breakdown.add(item);
        }

        List<Map<String, Object>> trending = new ArrayList<>();
        for (int i = 0; i < days; i += 7) {
            LocalDateTime d0 = since.plusDays(i);
            LocalDateTime d1 = d0.plusDays(6);
            Map<String, Integer> best = new LinkedHashMap<>();
            for (EmotionRecord row : rows) {
                LocalDateTime at = row.getCreatedAt();
                if (at == null || at.isBefore(d0) || at.isAfter(d1)) {
                    continue;
                }
                best.merge(row.getEmotion(), 1, Integer::sum);
            }
            if (best.isEmpty()) {
                continue;
            }
            String top = null;
            int max = -1;
            for (Map.Entry<String, Integer> entry : best.entrySet()) {
                if (entry.getValue() > max) {
                    max = entry.getValue();
                    top = entry.getKey();
                }
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("week", String.format(Locale.ROOT, "%02d-%02d", d0.getMonthValue(), d0.getDayOfMonth()));
            item.put("emotion", top);
            item.put("label", WEEK_LABELS.getOrDefault(top, top));
            trending.add(item);
        }

        int resolved = 0;
        for (EmotionRecord row : rows) {
            if (row.getResolvedAt() != null) {
                resolved++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("pending", rows.size() - resolved);
        out.put("resolved", resolved);
        out.put("breakdown", breakdown);
        out.put("trending", trending);
        return out;
    }

    // ==================== 标记 / 清理 ====================

    @Transactional
    public Map<String, Object> resolve(int userId, int recordId, Map<String, Object> body) {
        EmotionRecord record = emotionMapper.selectOne(new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getId, recordId)
                .eq(EmotionRecord::getUserId, userId)
                .last("LIMIT 1"));
        if (record == null) {
            throw BizException.notFound("情绪记录不存在");
        }
        Object raw = body == null ? null : body.get("resolved");
        boolean resolved = raw == null ? true : truthy(raw);
        record.setResolvedAt(resolved ? utcNow() : null);
        emotionMapper.updateById(record);
        // 取消消化时必须显式写 NULL（updateById 会忽略 null 字段）
        if (!resolved) {
            emotionMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<EmotionRecord>()
                    .eq(EmotionRecord::getId, recordId)
                    .set(EmotionRecord::getResolvedAt, null));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("resolved_at", iso(record.getResolvedAt()));
        return out;
    }

    private static boolean truthy(Object value) {
        if (value instanceof Boolean flag) {
            return flag;
        }
        if (value instanceof Number n) {
            return n.doubleValue() != 0;
        }
        return !String.valueOf(value).isEmpty();
    }

    @Transactional
    public Map<String, Object> clear(int userId, int days) {
        LocalDateTime since = utcNow().minusDays(days);
        Long deleted = emotionMapper.selectCount(new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getUserId, userId)
                .ge(EmotionRecord::getCreatedAt, since));
        emotionMapper.delete(new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getUserId, userId)
                .ge(EmotionRecord::getCreatedAt, since));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("deleted", deleted);
        return out;
    }
}
