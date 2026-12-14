package com.mian02.campus.module.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容协议的对话补全（对应 Python app/services/llm_service.complete）。
 *
 * 只做「把提示词发给当前生效的 CHAT 服务商并取回文本」这一件事：
 * 未配置 / 网络异常 / 非 2xx / 非 JSON 一律抛异常，由调用方决定本地兜底文案。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmChatService {

    private final AiProviderService aiProviderService;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public String complete(String prompt, double temperature, int maxTokens) throws Exception {
        AiProviderService.ResolvedProvider provider = aiProviderService.resolveChat();
        if (!provider.hasKey() || provider.baseUrl() == null || provider.baseUrl().isBlank()) {
            throw new IllegalStateException("未配置对话模型服务商");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", provider.model());
        body.put("messages", List.of(Map.of("role", "user", "content", prompt)));
        body.put("temperature", temperature);
        body.put("max_tokens", maxTokens);
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(provider.baseUrl().replaceAll("/+$", "") + "/chat/completions"))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + provider.apiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body),
                        StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + response.statusCode());
        }
        return extractContent(objectMapper.readValue(response.body(), Map.class));
    }

    /** 从可能带代码块或前后缀文字的模型回复中提取第一个 JSON 对象。 */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseJsonLoose(String text) {
        if (text == null || text.strip().isEmpty()) {
            return null;
        }
        String cleaned = text.strip();
        if (cleaned.startsWith("```")) {
            cleaned = cleaned.replaceFirst("^```[a-zA-Z]*\\s*", "");
            cleaned = cleaned.replaceFirst("\\s*```$", "");
        }
        Object direct = tryParse(cleaned);
        if (direct instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        Object loose = tryParse(cleaned.substring(start, end + 1));
        return loose instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }

    private static Object tryParse(String text) {
        try {
            return new ObjectMapper().readValue(text, Object.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static String extractContent(Map<?, ?> payload) {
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
}
