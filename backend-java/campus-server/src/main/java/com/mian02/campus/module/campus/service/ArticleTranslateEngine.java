package com.mian02.campus.module.campus.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.ai.service.AiProviderService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 资讯全文段落翻译引擎：LLM 批量优先，公共翻译源多路降级（Google gtx 长块 → MyMemory 小块）。
 *
 * <p>与 Python {@code translate_service.py} 口径一致：按段落边界翻译、分块不打乱顺序、
 * 单条所有上游失败时保留原文不返空白，结果按「目标语言 + 原文」做进程内 LRU 缓存。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleTranslateEngine {

    private static final int LLM_BATCH = 12;
    private static final int CACHE_MAX = 3000;
    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[.!?。！？；;\\n])");

    private static final String EN_PROMPT = "You are a translation engine for a Chinese campus web app. "
            + "Translate every Chinese string in the JSON array below into natural, concise English. "
            + "Keep numbers, names and terms accurate. "
            + "Return ONLY a JSON array of strings with exactly the same length and order; "
            + "no markdown, no explanation.\n";
    private static final String ZH_PROMPT = "You are a translation engine for a Chinese campus web app. "
            + "Translate every English string in the JSON array below into natural Simplified Chinese. "
            + "Keep numbers, names and terms accurate. "
            + "Return ONLY a JSON array of strings with exactly the same length and order; "
            + "no markdown, no explanation.\n";

    private final AiProviderService providerService;
    private final ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /** 外部公共翻译源客户端：优先使用 HTTPS_PROXY/https_proxy 环境变量代理（Java HttpClient 默认不读 env 代理）。 */
    private final HttpClient externalHttp = buildExternalHttp();

    private volatile long llmDownUntil = 0L;

    private static HttpClient buildExternalHttp() {
        String proxy = firstNonBlank(
                System.getenv("HTTPS_PROXY"), System.getenv("https_proxy"),
                System.getenv("HTTP_PROXY"), System.getenv("http_proxy"));
        HttpClient.Builder b = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(6))
                .followRedirects(HttpClient.Redirect.NORMAL);
        if (proxy != null) {
            try {
                URI u = URI.create(proxy);
                if (u.getHost() != null) {
                    b.proxy(java.net.ProxySelector.of(new java.net.InetSocketAddress(
                            u.getHost(), u.getPort() > 0 ? u.getPort() : 80)));
                }
            } catch (Exception ignored) {
                // 代理配置异常时退化为直连
            }
        }
        return b.build();
    }

    private static String firstNonBlank(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isBlank()) {
                return v.strip();
            }
        }
        return null;
    }

    /** 外部公共源并发控制在 6 线程以内（守护线程，不阻塞 JVM 退出）。 */
    private final ExecutorService externalPool = Executors.newFixedThreadPool(6, r -> {
        Thread t = new Thread(r, "article-translate-worker");
        t.setDaemon(true);
        return t;
    });

    private final Map<String, String> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > CACHE_MAX;
                }
            });

    public record Result(List<String> translations, String provider, boolean aiGenerated) {
    }

    @PreDestroy
    public void shutdown() {
        externalPool.shutdownNow();
    }

    /**
     * 批量翻译。target 传 "zh" / "zh-CN" 表示译成中文，其余按英文目标处理。
     */
    public Result translate(List<String> texts, String targetLang) {
        boolean toZh = targetLang != null && targetLang.startsWith("zh");
        String target = toZh ? "zh-CN" : "en";
        String src = toZh ? "en" : "zh-CN";
        List<String> cleaned = new ArrayList<>(texts.size());
        for (String t : texts) {
            cleaned.add(t == null ? "" : t.strip());
        }
        List<String> out = new ArrayList<>(Collections.nCopies(cleaned.size(), ""));
        List<Integer> missing = new ArrayList<>();
        for (int i = 0; i < cleaned.size(); i++) {
            String s = cleaned.get(i);
            if (s.isEmpty()) {
                out.set(i, "");
                continue;
            }
            String hit = cache.get(target + "\n" + s);
            if (hit != null) {
                out.set(i, hit);
            } else {
                missing.add(i);
            }
        }

        Set<String> providers = new LinkedHashSet<>();
        for (int start = 0; start < missing.size(); start += LLM_BATCH) {
            List<Integer> idxs = missing.subList(start, Math.min(missing.size(), start + LLM_BATCH));
            List<String> payload = new ArrayList<>();
            for (int idx : idxs) {
                payload.add(cleaned.get(idx));
            }
            List<String> llmOut = llmTranslateBatch(payload, toZh ? ZH_PROMPT : EN_PROMPT);
            List<int[]> fallbackIdx = new ArrayList<>();
            for (int j = 0; j < payload.size(); j++) {
                int outIdx = idxs.get(j);
                String lv = (llmOut != null && j < llmOut.size()) ? llmOut.get(j).strip() : "";
                if (!lv.isEmpty()) {
                    out.set(outIdx, lv);
                    providers.add("绵小城 AI");
                } else {
                    fallbackIdx.add(new int[]{j, outIdx});
                }
            }
            if (!fallbackIdx.isEmpty()) {
                List<Future<String>> futures = new ArrayList<>();
                for (int[] pair : fallbackIdx) {
                    String orig = payload.get(pair[0]);
                    futures.add(externalPool.submit(() -> externalTranslate(orig, src, target)));
                }
                for (int k = 0; k < futures.size(); k++) {
                    String orig = payload.get(fallbackIdx.get(k)[0]);
                    int outIdx = fallbackIdx.get(k)[1];
                    try {
                        String val = futures.get(k).get(25, TimeUnit.SECONDS);
                        if (val != null && !val.isBlank() && !val.equals(orig)) {
                            out.set(outIdx, val.strip());
                            providers.add("公共翻译源");
                        } else {
                            out.set(outIdx, orig);
                        }
                    } catch (Exception e) {
                        log.warn("[资讯翻译] 降级源超时/失败，保留原文：{}", e.getMessage());
                        out.set(outIdx, orig);
                    }
                }
            }
        }

        for (int i = 0; i < cleaned.size(); i++) {
            String orig = cleaned.get(i);
            String val = out.get(i);
            if (!val.isEmpty() && !val.equals(orig)) {
                cache.put(target + "\n" + orig, val);
            }
        }
        String label = providers.isEmpty() ? "缓存" : String.join(" + ", providers);
        return new Result(out, label, providers.equals(Set.of("绵小城 AI")));
    }

    // ==================== LLM ====================

    private List<String> llmTranslateBatch(List<String> payload, String promptPrefix) {
        try {
            AiProviderService.ResolvedProvider cfg = providerService.resolveChat();
            if (!cfg.hasKey() || cfg.baseUrl() == null || cfg.baseUrl().isBlank()) {
                return null;
            }
            String userPrompt = promptPrefix + objectMapper.writeValueAsString(payload);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", cfg.model());
            body.put("messages", List.of(Map.of("role", "user", "content", userPrompt)));
            body.put("temperature", 0.1);
            body.put("max_tokens", Math.min(4000, Math.max(400, userPrompt.length() * 3)));
            HttpRequest req = HttpRequest.newBuilder(
                            URI.create(cfg.baseUrl().replaceAll("/+$", "") + "/chat/completions"))
                    .timeout(Duration.ofSeconds(22))
                    .header("Authorization", "Bearer " + cfg.apiKey().trim())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() >= 400) {
                log.info("[资讯翻译] LLM HTTP {}，60 秒内跳过 LLM 直走公共翻译源", resp.statusCode());
                llmDownUntil = System.currentTimeMillis() + 60_000L;
                return null;
            }
            String content = objectMapper.readTree(resp.body())
                    .path("choices").path(0).path("message").path("content").asText("");
            List<String> parsed = parseJsonArray(content, payload.size());
            if (parsed == null) {
                llmDownUntil = System.currentTimeMillis() + 60_000L;
            }
            return parsed;
        } catch (Exception e) {
            log.info("[资讯翻译] LLM 不可用，降级公共翻译源：{}", e.getMessage());
            llmDownUntil = System.currentTimeMillis() + 60_000L;
            return null;
        }
    }

    private List<String> parseJsonArray(String raw, int expected) {
        if (raw == null) {
            return null;
        }
        String s = raw.strip();
        int start = s.indexOf('[');
        int end = s.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode arr = objectMapper.readTree(s.substring(start, end + 1));
            if (!arr.isArray() || arr.size() != expected) {
                return null;
            }
            List<String> out = new ArrayList<>();
            for (JsonNode n : arr) {
                out.add(n.asText(""));
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== 公共翻译源 ====================

    private String externalTranslate(String text, String src, String dst) throws Exception {
        String g = tryGoogle(text, src, dst);
        if (g != null && !g.isBlank()) {
            return g;
        }
        // 长段按 900 字给 Google 分块（当前线程内顺序执行，不向同一池嵌套提交避免饥饿）
        if (text.length() > 1000) {
            StringBuilder sb = new StringBuilder();
            boolean allOk = true;
            for (String c : chunks(text, 900)) {
                try {
                    String p = googleChunk(c, src, dst);
                    if (p == null || p.isBlank()) {
                        allOk = false;
                        break;
                    }
                    sb.append(p.strip());
                } catch (Exception e) {
                    allOk = false;
                    break;
                }
            }
            if (allOk && !sb.isEmpty()) {
                return sb.toString().strip();
            }
        }
        // 最终兜底：MyMemory 320 字小块（按句边界分块）
        List<String> small = chunks(text, 320);
        StringBuilder sb = new StringBuilder();
        String langpair = src + "|" + dst;
        for (String c : small) {
            sb.append(myMemoryChunk(c, langpair));
        }
        String joined = sb.toString().strip();
        if (joined.isEmpty()) {
            throw new IllegalStateException("公共翻译源均返回空");
        }
        return joined;
    }

    private String tryGoogle(String text, String src, String dst) {
        if (text.length() > 1000) {
            return null;
        }
        try {
            return googleChunk(text, src, dst);
        } catch (Exception e) {
            return null;
        }
    }

    private String googleChunk(String text, String src, String dst) throws Exception {
        String encoded = URLEncoder.encode(text, StandardCharsets.UTF_8);
        String query = "client=gtx&sl=" + src + "&tl=" + dst + "&dt=t&q=" + encoded;
        String[] hosts = {
                "https://translate.google.com/translate_a/single",
                "https://translate.google.com.hk/translate_a/single",
        };
        Exception last = null;
        for (String host : hosts) {
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(host + "?" + query))
                        .timeout(Duration.ofSeconds(10))
                        .header("User-Agent", "Mozilla/5.0")
                        .GET()
                        .build();
                HttpResponse<String> resp = sendExternal(req);
                if (resp.statusCode() != 200) {
                    throw new IllegalStateException("HTTP " + resp.statusCode());
                }
                JsonNode root = objectMapper.readTree(resp.body());
                JsonNode segs = root.path(0);
                StringBuilder sb = new StringBuilder();
                if (segs.isArray()) {
                    for (JsonNode seg : segs) {
                        if (seg.isArray() && !seg.get(0).isNull()) {
                            sb.append(seg.get(0).asText());
                        }
                    }
                }
                String val = sb.toString().strip();
                if (!val.isEmpty()) {
                    return val;
                }
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IllegalStateException("Google 无返回");
    }

    private String myMemoryChunk(String text, String langpair) throws Exception {
        String q = URLEncoder.encode(text, StandardCharsets.UTF_8);
        String lp = URLEncoder.encode(langpair, StandardCharsets.UTF_8);
        String url = "https://api.mymemory.translated.net/get?q=" + q + "&langpair=" + lp;
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("User-Agent", "Mozilla/5.0")
                .GET()
                .build();
        HttpResponse<String> resp = sendExternal(req);
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("MyMemory HTTP " + resp.statusCode());
        }
        String val = objectMapper.readTree(resp.body())
                .path("responseData").path("translatedText").asText("").strip();
        if (val.isEmpty() || val.toUpperCase().contains("MYMEMORY WARNING")) {
            throw new IllegalStateException("MyMemory 配额/返回异常");
        }
        return val;
    }

    /** 优先 externalHttp（HTTP/1.1 + env 代理）；仅当代理连接异常时退回直连，避免非 200 二次慢重试。 */
    private HttpResponse<String> sendExternal(HttpRequest req) throws Exception {
        try {
            return externalHttp.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (java.io.IOException proxyErr) {
            return http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
    }

    static List<String> chunks(String text, int size) {
        String t = text.strip();
        if (t.length() <= size) {
            return t.isEmpty() ? List.of() : List.of(t);
        }
        List<String> pieces = new ArrayList<>();
        for (String piece : SENTENCE_SPLIT.split(t)) {
            String p = piece.strip();
            if (p.isEmpty()) {
                continue;
            }
            for (int i = 0; i < p.length(); i += size) {
                pieces.add(p.substring(i, Math.min(p.length(), i + size)));
            }
        }
        List<String> out = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        for (String piece : pieces) {
            if (!buf.isEmpty() && buf.length() + piece.length() > size) {
                out.add(buf.toString().strip());
                buf.setLength(0);
            }
            if (buf.isEmpty()) {
                buf.append(piece);
            } else {
                buf.append(' ').append(piece);
            }
        }
        if (!buf.toString().strip().isEmpty()) {
            out.add(buf.toString().strip());
        }
        return out;
    }
}
