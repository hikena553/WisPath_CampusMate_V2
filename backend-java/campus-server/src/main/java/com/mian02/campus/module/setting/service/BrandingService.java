package com.mian02.campus.module.setting.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.crypto.CryptoService;
import com.mian02.campus.infra.storage.FileStorageService;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 品牌设计（复刻 Python app/api/branding.py）：
 * AI 生成 Logo / 吉祥物候选图（先 OpenAI 兼容 /images/generations，失败回退 DashScope 原生异步任务），
 * 以及自定义图片上传。生成的远程图片/DataURL 落盘到 uploads/branding 并返回本地 URL。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrandingService {

    private static final String DEFAULT_IMAGE_MODEL = "wanx2.1-t2i-turbo";
    private static final String DASHSCOPE_NATIVE_URL = "https://dashscope.aliyuncs.com/api/v1/services/aigc/text2image/image-synthesis";
    private static final String DASHSCOPE_TASK_URL = "https://dashscope.aliyuncs.com/api/v1/tasks";
    private static final long MAX_UPLOAD_BYTES = 15L * 1024 * 1024;
    private static final Set<String> ALLOWED_IMAGE_EXTS = Set.of(".png", ".jpg", ".jpeg", ".webp", ".gif");
    private static final String BRANDING_URL_PREFIX = "/api/files/branding/";

    private final SystemSettingMapper settingMapper;
    private final CryptoService cryptoService;
    private final FileStorageService storage;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    @Value("${campus.ai.llm-api-key:}")
    private String envLlmApiKey;
    @Value("${campus.ai.dashscope-api-key:}")
    private String envDashscopeApiKey;
    @Value("${campus.ai.llm-base-url:}")
    private String envLlmBaseUrl;

    public Map<String, Object> generate(String prompt, Integer count, String size) {
        if (prompt == null || prompt.trim().length() < 2 || prompt.length() > 800) {
            throw BizException.unprocessable("prompt 长度需在 2-800 之间");
        }
        int n = count == null ? 4 : Math.max(1, Math.min(4, count));
        String imageSize = (size == null || size.isBlank()) ? "1024*1024" : size;

        String apiKey = resolveApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw BizException.badRequest("未配置图像生成 API Key：请先在「AI助手设置」中填写 API Key");
        }
        String baseUrl = resolveBaseUrl();
        String model = readSetting("llm_image_model");
        if (model == null || model.isBlank()) {
            model = DEFAULT_IMAGE_MODEL;
        }
        model = model.trim();

        List<String> images = null;
        try {
            images = generateOpenAiCompatible(baseUrl, apiKey, model, prompt.trim(), n, imageSize);
        } catch (Exception e) {
            log.warn("兼容模式图片生成调用异常: {}", e.getMessage());
        }
        if (images == null || images.isEmpty()) {
            try {
                images = generateDashScopeNative(apiKey, model, prompt.trim(), n, imageSize);
            } catch (Exception e) {
                log.warn("原生模式图片生成调用异常: {}", e.getMessage());
            }
        }
        if (images == null || images.isEmpty()) {
            throw new BizException(502, "图片生成失败：请检查 API Key 是否有通义万相(wanx)图像生成权限，"
                    + "或模型在当前服务不可用（可在设置中通过 llm_image_model 更换模型，如 wanx2.1-t2i-turbo / wanx-v1）");
        }

        List<String> localUrls = new ArrayList<>();
        for (String url : images) {
            localUrls.add(downloadToLocal(url));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("images", localUrls);
        out.put("model", model);
        return out;
    }

    public Map<String, Object> upload(MultipartFile file) throws Exception {
        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        String ext = FileStorageService.extensionOf(filename);
        if (!ALLOWED_IMAGE_EXTS.contains(ext)) {
            throw BizException.badRequest("仅支持图片文件: .gif, .jpeg, .jpg, .png, .webp");
        }
        byte[] content = file.getBytes();
        if (content.length == 0) {
            throw BizException.badRequest("文件内容为空");
        }
        if (content.length > MAX_UPLOAD_BYTES) {
            throw BizException.badRequest("图片过大，最大允许 15MB");
        }
        String url = storage.storeBranding(content, ext);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", url);
        out.put("filename", filename);
        return out;
    }

    // ==================== 图像生成 ====================

    private List<String> generateOpenAiCompatible(String baseUrl, String apiKey, String model,
                                                  String prompt, int count, String size) throws Exception {
        if (baseUrl == null || baseUrl.isBlank()) {
            return null;
        }
        String url = baseUrl.replaceAll("/+$", "") + "/images/generations";
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("prompt", prompt);
        payload.put("n", count);
        payload.put("size", size);
        payload.put("response_format", "url");
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(120))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            log.warn("兼容模式图片生成失败 {} {}", resp.statusCode(), truncate(resp.body()));
            return null;
        }
        JsonNode data = objectMapper.readTree(resp.body()).path("data");
        List<String> urls = new ArrayList<>();
        if (data.isArray()) {
            for (JsonNode item : data) {
                String u = item.path("url").asText("");
                if (u.isEmpty()) {
                    u = item.path("b64_json").asText("");
                    if (!u.isEmpty()) {
                        u = "data:image/png;base64," + u;
                    }
                }
                if (!u.isEmpty()) {
                    urls.add(u);
                }
            }
        }
        return urls.isEmpty() ? null : urls;
    }

    private List<String> generateDashScopeNative(String apiKey, String model, String prompt,
                                                 int count, String size) throws Exception {
        Map<String, Object> input = Map.of("prompt", prompt);
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("size", size);
        parameters.put("n", count);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("input", input);
        body.put("parameters", parameters);

        HttpRequest req = HttpRequest.newBuilder(URI.create(DASHSCOPE_NATIVE_URL))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("X-DashScope-Async", "enable")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            log.warn("原生模式提交失败 {} {}", resp.statusCode(), truncate(resp.body()));
            return null;
        }
        String taskId = objectMapper.readTree(resp.body()).path("output").path("task_id").asText("");
        if (taskId.isEmpty()) {
            return null;
        }
        for (int i = 0; i < 30; i++) {
            Thread.sleep(3000);
            HttpRequest poll = HttpRequest.newBuilder(URI.create(DASHSCOPE_TASK_URL + "/" + taskId))
                    .timeout(Duration.ofSeconds(30))
                    .header("Authorization", "Bearer " + apiKey)
                    .GET().build();
            HttpResponse<String> taskResp = http.send(poll, HttpResponse.BodyHandlers.ofString());
            if (taskResp.statusCode() >= 400) {
                return null;
            }
            JsonNode output = objectMapper.readTree(taskResp.body()).path("output");
            String status = output.path("task_status").asText("");
            if ("SUCCEEDED".equals(status)) {
                List<String> urls = new ArrayList<>();
                for (JsonNode r : output.path("results")) {
                    String u = r.path("url").asText("");
                    if (!u.isEmpty()) {
                        urls.add(u);
                    }
                }
                return urls.isEmpty() ? null : urls;
            }
            if ("FAILED".equals(status) || "CANCELED".equals(status)) {
                log.warn("原生模式任务失败: {}", truncate(taskResp.body()));
                return null;
            }
        }
        return null;
    }

    private String downloadToLocal(String url) {
        try {
            if (url.startsWith("data:")) {
                int comma = url.indexOf(',');
                String header = comma > 0 ? url.substring(0, comma) : "";
                String b64 = comma > 0 ? url.substring(comma + 1) : "";
                String ext = ".png";
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("image/(\\w+)").matcher(header);
                if (m.find()) {
                    ext = "." + m.group(1).toLowerCase();
                }
                if (ext.equals(".jpeg")) {
                    ext = ".jpg";
                }
                return storage.storeBranding(Base64.getDecoder().decode(b64), ext);
            }
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60)).GET().build();
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() >= 400) {
                throw new RuntimeException("HTTP " + resp.statusCode());
            }
            String contentType = resp.headers().firstValue("content-type").orElse("");
            String ext = ".png";
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("image/(\\w+)").matcher(contentType);
            if (m.find()) {
                ext = "." + m.group(1).toLowerCase();
            }
            if (ext.equals(".jpeg")) {
                ext = ".jpg";
            }
            return storage.storeBranding(resp.body(), ext);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("下载 AI 图片失败 {}: {}", url, e.getMessage());
            throw new BizException(502, "无法下载 AI 生成的图片（临时链接可能已过期），请重试");
        }
    }

    // ==================== 内部工具 ====================

    private String resolveApiKey() {
        for (String key : new String[]{"dashscope_api_key", "llm_api_key"}) {
            SystemSetting row = settingMapper.selectOne(
                    new LambdaQueryWrapper<SystemSetting>().eq(SystemSetting::getKey, key));
            if (row != null && row.getValue() != null && !row.getValue().isEmpty()) {
                String decrypted = cryptoService.decryptValue(row.getValue());
                if (decrypted != null && !decrypted.isBlank()) {
                    return decrypted;
                }
            }
        }
        if (envDashscopeApiKey != null && !envDashscopeApiKey.isBlank()) {
            return envDashscopeApiKey;
        }
        return envLlmApiKey;
    }

    private String resolveBaseUrl() {
        String fromDb = readSetting("llm_base_url");
        if (fromDb != null && !fromDb.isBlank()) {
            return fromDb.trim();
        }
        return envLlmBaseUrl;
    }

    private String readSetting(String key) {
        SystemSetting row = settingMapper.selectOne(
                new LambdaQueryWrapper<SystemSetting>().eq(SystemSetting::getKey, key));
        return row == null ? null : row.getValue();
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 300 ? s.substring(0, 300) : s;
    }
}
