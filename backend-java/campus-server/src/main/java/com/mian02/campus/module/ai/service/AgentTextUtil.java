package com.mian02.campus.module.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Agent 模块通用工具：时间口径、Python round、JSON 解析与纯文本标签清洗（对齐 utils/llm_guard.py）。 */
public final class AgentTextUtil {

    public static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    public static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter PY_ISO_UTC =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSxxx");
    private static final DateTimeFormatter PY_ISO_LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private AgentTextUtil() {
    }

    public static LocalDate localToday() {
        return LocalDate.now(SHANGHAI);
    }

    public static LocalDateTime nowLocal() {
        return LocalDateTime.now(SHANGHAI);
    }

    /** Python datetime.now(timezone.utc).isoformat() */
    public static String isoUtcNow() {
        return OffsetDateTime.now(UTC).format(PY_ISO_UTC);
    }

    public static String isoLocal(LocalDateTime dt) {
        return dt == null ? null : dt.format(PY_ISO_LOCAL);
    }

    /** DB 中 naive UTC 时间转 Asia/Shanghai 本地时间（Python daily_report._local）。 */
    public static LocalDateTime utcNaiveToLocal(LocalDateTime dt) {
        if (dt == null) {
            return null;
        }
        return dt.atOffset(UTC).atZoneSameInstant(SHANGHAI).toLocalDateTime();
    }

    /** Python round(x, 2)（银行家舍入，基于十进制最短表示）。 */
    public static double round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_EVEN).doubleValue();
    }

    /** Python round(x) 整数（银行家舍入）。 */
    public static int roundInt(double v) {
        return (int) Math.rint(v);
    }

    public static String stripControlTags(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String cleaned = text.replaceAll("(?is)<ds_safety>.*?</ds_safety>(?:\\s*Safe(?![A-Za-z]))?", "");
        cleaned = cleaned.replace("<ds_safety>", "").replace("</ds_safety>", "");
        return cleaned.trim();
    }

    public static Map<String, Object> parseJsonObject(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String cleaned = text.strip();
        if (cleaned.startsWith("```")) {
            cleaned = cleaned.replaceFirst("^```[a-zA-Z]*\\s*", "");
            cleaned = cleaned.replaceFirst("\\s*```$", "");
        }
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            Object obj = MAPPER.readValue(cleaned.substring(start, end + 1), Object.class);
            if (obj instanceof Map<?, ?> map) {
                Map<String, Object> out = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : map.entrySet()) {
                    out.put(String.valueOf(e.getKey()), e.getValue());
                }
                return out;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseJsonMap(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            Object obj = MAPPER.readValue(text, Object.class);
            return obj instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
        } catch (Exception e) {
            return null;
        }
    }

    public static Map<String, Object> map(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            out.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return out;
    }

    public static List<Object> list(Object... values) {
        List<Object> out = new ArrayList<>();
        for (Object v : values) {
            out.add(v);
        }
        return out;
    }

    public static String lower(String s) {
        return s == null ? null : s.toLowerCase(java.util.Locale.ROOT);
    }

    public static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    public static Integer intVal(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (Exception e) {
            return null;
        }
    }

    public static Double doubleVal(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(v));
        } catch (Exception e) {
            return null;
        }
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }
}
