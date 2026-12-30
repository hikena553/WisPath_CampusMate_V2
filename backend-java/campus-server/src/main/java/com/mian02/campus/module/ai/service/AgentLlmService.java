package com.mian02.campus.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.infra.crypto.CryptoService;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Agent 模块 LLM 客户端（对齐 Python app/services/llm_service.py）：
 * - 配置读取优先级：system_settings（llm_* 键，llm_api_key 走 Fernet 解密）→ .env；
 * - complete：非流式补全，模型优先 agent_model，显式关闭思考（thinking: disabled）；
 * - analyzeStream：/api/agent/analyze 的流式纯文本生成，使用 llm_model；
 * - buildSystemPrompt 参数读取 agent_name / system_prompt 等配置。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentLlmService {

    private final SystemSettingMapper settingMapper;
    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;

    @Value("${campus.ai.llm-base-url:}")
    private String envBaseUrl;
    @Value("${campus.ai.llm-api-key:}")
    private String envApiKey;
    @Value("${LLM_MODEL:}")
    private String envModel;
    @Value("${LLM_AGENT_MODEL:}")
    private String envAgentModel;
    @Value("${LLM_VISION_MODEL:}")
    private String envVisionModel;
    @Value("${LLM_MAX_INPUT_CHARS:8000}")
    private long maxInputChars;
    @Value("${AGENT_NAME:绵小城}")
    private String defaultAgentName;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public long maxInputChars() {
        return maxInputChars;
    }

    // ==================== 配置读取 ====================

    private Map<String, String> loadDbSettings() {
        Map<String, String> out = new LinkedHashMap<>();
        List<SystemSetting> rows = settingMapper.selectList(new LambdaQueryWrapper<SystemSetting>()
                .in(SystemSetting::getKey, List.of(
                        "llm_api_key", "llm_base_url", "llm_model", "llm_agent_model", "llm_vision_model",
                        "llm_agent_temperature", "llm_agent_max_tokens",
                        "agent_name", "system_prompt")));
        for (SystemSetting row : rows) {
            if (row.getKey() != null && row.getValue() != null) {
                out.put(row.getKey(), row.getValue());
            }
        }
        return out;
    }

    /** 对应 Python _get_llm_config()。 */
    public Map<String, Object> config() {
        Map<String, String> db = loadDbSettings();
        String dbKey = decrypt(db.get("llm_api_key"));
        String apiKey = !dbKey.isEmpty() ? dbKey : (envApiKey == null ? "" : envApiKey);
        String baseUrl = val(db, "llm_base_url", envBaseUrl, "");
        String model = val(db, "llm_model", envModel, "qwen3.7-flash-2026-07-15");
        String agentModel = val(db, "llm_agent_model", envAgentModel, "");
        String visionModel = val(db, "llm_vision_model", envVisionModel, "qwen3.8-max");
        double temperature;
        try {
            temperature = Double.parseDouble(val(db, "llm_agent_temperature", "0.7", "0.7"));
        } catch (NumberFormatException e) {
            temperature = 0.7;
        }
        int maxTokens;
        try {
            maxTokens = Integer.parseInt(val(db, "llm_agent_max_tokens", "10000", "10000"));
        } catch (NumberFormatException e) {
            maxTokens = 10000;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("api_key", apiKey);
        out.put("base_url", baseUrl);
        out.put("model", model);
        out.put("agent_model", agentModel);
        out.put("vision_model", visionModel);
        out.put("temperature", temperature);
        out.put("max_tokens", maxTokens);
        return out;
    }

    private String val(Map<String, String> db, String key, String envFallback, String def) {
        String v = db.get(key);
        if (v != null && !v.isEmpty()) {
            return v;
        }
        if (envFallback != null && !envFallback.isEmpty()) {
            return envFallback;
        }
        return def;
    }

    private String decrypt(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        try {
            String v = cryptoService.decryptValue(raw);
            return v == null ? "" : v.trim();
        } catch (Exception e) {
            return "";
        }
    }

    public String agentName() {
        String db = loadDbSettings().get("agent_name");
        if (db != null && !db.strip().isEmpty()) {
            return db.strip();
        }
        return defaultAgentName == null || defaultAgentName.isBlank() ? "绵小城" : defaultAgentName;
    }

    /** 供 buildSystemPrompt 使用的参数集合。 */
    public Map<String, Object> systemPromptParams(com.mian02.campus.module.user.entity.User user) {
        Map<String, String> db = loadDbSettings();
        String agentName = db.getOrDefault("agent_name", "");
        if (agentName == null || agentName.strip().isEmpty()) {
            agentName = agentName();
        }
        String role = user != null && user.getRole() != null ? user.getRole().toLowerCase() : "student";
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("agent_name", agentName.strip());
        params.put("role", role);
        params.put("college", user == null || user.getCollege() == null ? "" : user.getCollege());
        params.put("system_prompt", db.getOrDefault("system_prompt", ""));
        return params;
    }

    public String buildSystemPrompt(com.mian02.campus.module.user.entity.User user) {
        return AgentPromptService.buildSystemPrompt(systemPromptParams(user));
    }

    // ==================== 非流式 complete ====================

    public String complete(String prompt, double temperature, int maxTokens) throws Exception {
        Map<String, Object> config = config();
        String apiKey = String.valueOf(config.get("api_key"));
        if (apiKey.isEmpty()) {
            throw new IllegalStateException("LLM 未配置 API Key，请在系统设置中配置");
        }
        String model = String.valueOf(config.get("agent_model"));
        if (model.isEmpty()) {
            model = String.valueOf(config.get("model"));
        }
        String baseUrl = String.valueOf(config.get("base_url")).replaceAll("/+$", "");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(Map.of("role", "user", "content", prompt)));
        body.put("temperature", temperature);
        body.put("max_tokens", maxTokens);
        body.put("extra_body", Map.of("thinking", Map.of("type", "disabled")));
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = sendWithRetry(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + resp.statusCode());
        }
        String content = extractContent(objectMapper.readValue(resp.body(), Map.class));
        return AgentTextUtil.stripControlTags(content).strip();
    }

    // ==================== 重试（对齐 Python 侧 OpenAI SDK 默认策略） ====================

    /** 与 openai-python 默认 max_retries=2 一致：最多 3 次请求。 */
    private static final int LLM_MAX_RETRIES = 2;
    /** 退避 0.5s → 1s（SDK 默认 initial=0.5s、指数退避）。 */
    private static final long[] LLM_RETRY_BACKOFF_MS = {500L, 1000L};

    /**
     * 发送 LLM 请求；408 / 409 / 429 / 5xx 或 IO 异常时自动重试。
     * Python 端通过 OpenAI SDK 获得同样的重试，若 Java 不重试，上游瞬时抖动时
     * Java 会比 Python 更早退回规则文案（双端行为差异已在 P12b 验收中发现）。
     */
    private <T> HttpResponse<T> sendWithRetry(HttpRequest request, HttpResponse.BodyHandler<T> handler) throws Exception {
        java.io.IOException lastIo = null;
        for (int attempt = 0; attempt <= LLM_MAX_RETRIES; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(LLM_RETRY_BACKOFF_MS[Math.min(attempt - 1, LLM_RETRY_BACKOFF_MS.length - 1)]);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("LLM 请求被中断", e);
                }
            }
            try {
                HttpResponse<T> resp = http.send(request, handler);
                int sc = resp.statusCode();
                boolean retryable = sc == 408 || sc == 409 || sc == 429 || sc >= 500;
                if (retryable && attempt < LLM_MAX_RETRIES) {
                    log.warn("[LLM] upstream {}，第 {} 次重试", sc, attempt + 1);
                    if (resp.body() instanceof InputStream in) {
                        try {
                            in.close();
                        } catch (java.io.IOException ignored) {
                            // 关闭上一个响应体失败不影响重试
                        }
                    }
                    continue;
                }
                return resp;
            } catch (java.io.IOException e) {
                lastIo = e;
                if (attempt == LLM_MAX_RETRIES) {
                    throw e;
                }
                log.warn("[LLM] IO 异常，第 {} 次重试: {}", attempt + 1, e.toString());
            }
        }
        throw lastIo != null ? lastIo : new IllegalStateException("LLM 请求失败");
    }

    @SuppressWarnings("unchecked")
    private static String extractContent(Map<String, Object> payload) {
        Object choices = payload.get("choices");
        if (!(choices instanceof List<?> list) || list.isEmpty()) {
            return "";
        }
        Object first = list.get(0);
        if (!(first instanceof Map<?, ?> choice)) {
            return "";
        }
        Object message = choice.get("message");
        if (!(message instanceof Map<?, ?> msg)) {
            return "";
        }
        Object content = msg.get("content");
        return content == null ? "" : String.valueOf(content);
    }

    // ==================== 流式 analyze ====================

    /**
     * 对应 Python llm_service.generate_reply 的流式生成：
     * 失败（未配置 / HTTP 非 2xx / 网络异常）时输出兜底文案「抱歉，分析暂时不可用，请稍后再试。」。
     */
    public void analyzeStream(String prompt, com.mian02.campus.module.user.entity.User user, Consumer<String> sink) {
        try {
            Map<String, Object> config = config();
            String apiKey = String.valueOf(config.get("api_key"));
            if (apiKey.isEmpty()) {
                throw new IllegalStateException("LLM 未配置 API Key");
            }
            String baseUrl = String.valueOf(config.get("base_url")).replaceAll("/+$", "");
            String model = String.valueOf(config.get("model"));
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("messages", List.of(
                    Map.of("role", "system", "content", buildSystemPrompt(user)),
                    Map.of("role", "user", "content", prompt)));
            body.put("temperature", 0.5);
            body.put("max_tokens", 2048);
            body.put("stream", true);
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                    .timeout(Duration.ofSeconds(60))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<InputStream> resp = sendWithRetry(request, HttpResponse.BodyHandlers.ofInputStream());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("HTTP " + resp.statusCode());
            }
            SafetyTagFilter guard = new SafetyTagFilter();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String data = line.substring(5).strip();
                    if (data.isEmpty() || "[DONE]".equals(data)) {
                        continue;
                    }
                    Map<String, Object> chunk = AgentTextUtil.parseJsonMap(data);
                    if (chunk == null) {
                        continue;
                    }
                    String piece = deltaContent(chunk);
                    if (piece != null && !piece.isEmpty()) {
                        String out = guard.feed(piece);
                        if (!out.isEmpty()) {
                            sink.accept(out);
                        }
                    }
                }
            }
            String tail = guard.flush();
            if (!tail.isEmpty()) {
                sink.accept(tail);
            }
        } catch (Exception e) {
            log.warn("analyze stream failed: {}", e.getMessage());
            sink.accept("抱歉，分析暂时不可用，请稍后再试。");
        }
    }

    @SuppressWarnings("unchecked")
    private static String deltaContent(Map<String, Object> chunk) {
        Object choices = chunk.get("choices");
        if (!(choices instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        Object first = list.get(0);
        if (!(first instanceof Map<?, ?> choice)) {
            return null;
        }
        Object delta = choice.get("delta");
        if (!(delta instanceof Map<?, ?> d)) {
            return null;
        }
        Object content = d.get("content");
        return content == null ? null : String.valueOf(content);
    }

    // ==================== 语音转文字（STT） ====================

    /**
     * 对应 Python llm_service.speech_to_text：
     * 上传音频 -> ffmpeg 统一转 16kHz 单声道 WAV -> 调多模态生成端点识别。
     * 上游异常 / 未配置 / 未识别到语音统一抛 RuntimeException，由控制器转 502。
     */
    public String speechToText(byte[] audioBytes, String filename) {
        Map<String, Object> config = config();
        String apiKey = String.valueOf(config.get("api_key"));
        if (apiKey.isEmpty()) {
            throw new IllegalStateException("LLM 未配置 API Key");
        }
        byte[] wavBytes = transcodeToWav(audioBytes, filename);
        String dataUri = "data:audio/wav;base64," + java.util.Base64.getEncoder().encodeToString(wavBytes);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", "qwen-audio-3.0-asr-flash");
        payload.put("input", Map.of("messages", List.of(Map.of(
                "role", "user",
                "content", List.of(Map.of("type", "input_audio",
                        "input_audio", Map.of("data", dataUri)))))));
        payload.put("parameters", Map.of("format", "wav", "sample_rate", 16000));
        String baseUrl = String.valueOf(config.get("base_url"));
        String url = nativeBase(baseUrl) + "/api/v1/services/aigc/multimodal-generation/generation";
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(120))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() == 400) {
                log.warn("[STT] upstream 400: {}", truncate(resp.body(), 300));
                throw new IllegalStateException("没有识别到语音内容，请靠近麦克风完整说一句再试");
            }
            if (resp.statusCode() >= 400) {
                log.warn("[STT] upstream {}: {}", resp.statusCode(), truncate(resp.body(), 300));
                throw new IllegalStateException("语音识别服务暂时不可用（" + resp.statusCode() + "）");
            }
            Map<String, Object> body = objectMapper.readValue(resp.body(), Map.class);
            Object output = body.get("output");
            Map<?, ?> out = output instanceof Map<?, ?> m ? m : body;
            Object text = out.get("text");
            if (text == null) {
                Object sentence = out.get("sentence");
                if (sentence instanceof Map<?, ?> sm) {
                    text = sm.get("text");
                }
            }
            return text == null ? "" : String.valueOf(text).strip();
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("语音识别请求失败: " + e.getMessage());
        }
    }

    private static String nativeBase(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.strip().replaceAll("/+$", "");
        String suffix = "/compatible-mode/v1";
        if (base.endsWith(suffix)) {
            return base.substring(0, base.length() - suffix.length());
        }
        return base;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    private byte[] transcodeToWav(byte[] audioBytes, String filename) {
        String suffix = ".bin";
        if (filename != null) {
            int dot = filename.lastIndexOf('.');
            if (dot >= 0) {
                suffix = filename.substring(dot).toLowerCase();
            }
        }
        java.nio.file.Path tmpDir = null;
        try {
            tmpDir = java.nio.file.Files.createTempDirectory("stt-");
            java.nio.file.Path src = tmpDir.resolve("in" + suffix);
            java.nio.file.Path dst = tmpDir.resolve("out.wav");
            java.nio.file.Files.write(src, audioBytes);
            Process proc = new ProcessBuilder(
                    "ffmpeg", "-y", "-loglevel", "error", "-i", src.toString(),
                    "-ar", "16000", "-ac", "1", "-f", "wav", dst.toString())
                    .redirectErrorStream(true)
                    .start();
            boolean finished = proc.waitFor(40, java.util.concurrent.TimeUnit.SECONDS);
            String stderr = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!finished) {
                proc.destroyForcibly();
                throw new IllegalStateException("音频转码失败：ffmpeg 处理超时");
            }
            if (proc.exitValue() != 0 || !java.nio.file.Files.exists(dst)) {
                String detail = stderr.length() > 200 ? stderr.substring(stderr.length() - 200) : stderr;
                throw new IllegalStateException("音频转码失败：" + (detail.isBlank() ? "ffmpeg 处理失败" : detail));
            }
            return java.nio.file.Files.readAllBytes(dst);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("音频转码失败：" + e.getMessage());
        } finally {
            if (tmpDir != null) {
                try {
                    java.nio.file.Files.walk(tmpDir)
                            .sorted(java.util.Comparator.reverseOrder())
                            .forEach(p -> {
                                try {
                                    java.nio.file.Files.deleteIfExists(p);
                                } catch (Exception ignored) {
                                }
                            });
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * 流式剥离 &lt;ds_safety&gt;...&lt;/ds_safety&gt; 标签（简化自 Python July SafetyTagFilter）：
     * 缓冲可能被 token 切开的半个标签；未闭合标签内容一律丢弃。
     */
    static final class SafetyTagFilter {
        private static final String OPEN = "<ds_safety>";
        private static final String CLOSE = "</ds_safety>";
        private String pending = "";
        private boolean inside = false;
        private boolean afterClose = false;

        String feed(String text) {
            String buf = pending + (text == null ? "" : text);
            pending = "";
            if (buf.isEmpty()) {
                return "";
            }
            StringBuilder out = new StringBuilder();
            int i = 0;
            int n = buf.length();
            while (i < n) {
                if (inside) {
                    int j = buf.indexOf(CLOSE, i);
                    if (j < 0) {
                        int keep = partialTail(buf, i, CLOSE);
                        pending = keep > 0 ? buf.substring(n - keep) : "";
                        return out.toString();
                    }
                    i = j + CLOSE.length();
                    inside = false;
                    afterClose = true;
                    continue;
                }
                int openJ = buf.indexOf(OPEN, i);
                int closeJ = buf.indexOf(CLOSE, i);
                if (closeJ >= 0 && (openJ < 0 || closeJ < openJ)) {
                    out.append(consumeMark(buf.substring(i, closeJ)));
                    i = closeJ + CLOSE.length();
                    afterClose = true;
                    continue;
                }
                if (openJ < 0) {
                    int keep = Math.max(partialTail(buf, i, OPEN), partialTail(buf, i, CLOSE));
                    String visible = keep > 0 ? buf.substring(i, n - keep) : buf.substring(i);
                    pending = keep > 0 ? buf.substring(n - keep) : "";
                    out.append(consumeMark(visible));
                    return out.toString();
                }
                out.append(consumeMark(buf.substring(i, openJ)));
                i = openJ + OPEN.length();
                inside = true;
            }
            return out.toString();
        }

        private String consumeMark(String text) {
            if (!afterClose || text == null || text.isEmpty()) {
                return text;
            }
            String stripped = text.stripLeading();
            if (stripped.isEmpty()) {
                pending = text;
                return "";
            }
            if (stripped.length() < 4 && "safe".startsWith(stripped.toLowerCase(java.util.Locale.ROOT))) {
                pending = text;
                return "";
            }
            afterClose = false;
            return text.replaceFirst("(?i)^\\s*Safe(?![A-Za-z])", "");
        }

        String flush() {
            String rest = pending;
            pending = "";
            if (inside) {
                inside = false;
                afterClose = false;
                return "";
            }
            if (afterClose) {
                afterClose = false;
                String stripped = rest.stripLeading();
                if (stripped.isEmpty()) {
                    return "";
                }
                if (stripped.length() < 4 && "safe".startsWith(stripped.toLowerCase(java.util.Locale.ROOT))) {
                    return "";
                }
                return rest.replaceFirst("(?i)^\\s*Safe(?![A-Za-z])", "");
            }
            return rest;
        }

        private static int partialTail(String buf, int start, String tag) {
            String tail = buf.substring(start);
            for (int k = Math.min(tag.length() - 1, tail.length()); k > 0; k--) {
                if (tag.startsWith(tail.substring(tail.length() - k))) {
                    return k;
                }
            }
            return 0;
        }
    }
}
