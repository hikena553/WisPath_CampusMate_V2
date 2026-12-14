package com.mian02.campus.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.crypto.CryptoService;
import com.mian02.campus.infra.security.ExternalProperties;
import com.mian02.campus.module.ai.dto.ProviderProfileOut;
import com.mian02.campus.module.ai.dto.ProviderProfileRequest;
import com.mian02.campus.module.ai.entity.AiCapabilityRoute;
import com.mian02.campus.module.ai.entity.AiProviderProfile;
import com.mian02.campus.module.ai.mapper.AiCapabilityRouteMapper;
import com.mian02.campus.module.ai.mapper.AiProviderProfileMapper;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * AI 服务商管理（类 ccswitch）：
 * - 配置档 CRUD（API Key 走 Fernet 密文存储、出参只回掩码）
 * - 能力路由：CHAT / EMBEDDING / VISION / ASR / TTS / IMAGE → 配置档
 * - 连通性测试；解析当前生效服务商（无配置时回退旧 system_settings / .env）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiProviderService {

    public static final List<String> CAPABILITIES = List.of("CHAT", "EMBEDDING", "VISION", "ASR", "TTS", "IMAGE");
    private static final Set<String> PROTOCOLS = Set.of("OPENAI_COMPATIBLE", "DASHSCOPE", "ANTHROPIC");
    private static final String MASK = "****";

    private final AiProviderProfileMapper profileMapper;
    private final AiCapabilityRouteMapper routeMapper;
    private final SystemSettingMapper settingMapper;
    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Value("${campus.ai.llm-base-url:}")
    private String envLlmBaseUrl;
    @Value("${campus.ai.llm-api-key:}")
    private String envLlmApiKey;
    @Value("${LLM_MODEL:}")
    private String envLlmModel;
    @Value("${LLM_AGENT_MODEL:}")
    private String envLlmAgentModel;
    @Value("${LLM_VISION_MODEL:}")
    private String envLlmVisionModel;
    @Value("${LLM_TTS_VOICE:}")
    private String envTtsVoice;
    @Value("${campus.ai.dashscope-api-key:}")
    private String envDashscopeApiKey;

    public record ResolvedProvider(long profileId, String profileName, String protocol, String baseUrl,
                                   String apiKey, String model, String agentModel) {
        public boolean hasKey() {
            return apiKey != null && !apiKey.isBlank();
        }
    }

    // ==================== 配置档 CRUD ====================

    public List<ProviderProfileOut> listProfiles() {
        List<AiProviderProfile> profiles = profileMapper.selectList(
                new LambdaQueryWrapper<AiProviderProfile>().orderByAsc(AiProviderProfile::getSortOrder)
                        .orderByAsc(AiProviderProfile::getId));
        Map<Long, List<String>> capMap = capabilityMap();
        List<ProviderProfileOut> out = new ArrayList<>();
        for (AiProviderProfile p : profiles) {
            out.add(toOut(p, capMap.getOrDefault(p.getId(), List.of())));
        }
        return out;
    }

    @Transactional
    public ProviderProfileOut create(ProviderProfileRequest req) {
        String name = req.getName() == null ? "" : req.getName().trim();
        if (name.isEmpty()) {
            throw BizException.badRequest("配置档名称不能为空");
        }
        if (profileMapper.selectCount(new LambdaQueryWrapper<AiProviderProfile>().eq(AiProviderProfile::getName, name)) > 0) {
            throw BizException.badRequest("配置档名称已存在");
        }
        String protocol = normalizeProtocol(req.getProtocol());
        String baseUrl = req.getBaseUrl() == null ? "" : req.getBaseUrl().trim();
        if (!protocol.equals("DASHSCOPE") && baseUrl.isEmpty()) {
            throw BizException.badRequest("请填写 Base URL");
        }
        AiProviderProfile p = new AiProviderProfile();
        p.setName(name);
        p.setProtocol(protocol);
        p.setBaseUrl(baseUrl);
        p.setChatModel(trimOrNull(req.getChatModel()));
        p.setEmbeddingModel(trimOrNull(req.getEmbeddingModel()));
        p.setVisionModel(trimOrNull(req.getVisionModel()));
        p.setAsrModel(trimOrNull(req.getAsrModel()));
        p.setTtsModel(trimOrNull(req.getTtsModel()));
        p.setImageModel(trimOrNull(req.getImageModel()));
        p.setExtraJson(trimOrNull(req.getExtraJson()));
        p.setEnabled(req.getEnabled() != null ? req.getEnabled() : false);
        p.setSortOrder(req.getSortOrder() != null ? req.getSortOrder() : 0);
        if (req.getApiKey() != null && !req.getApiKey().isBlank()) {
            p.setApiKeyEnc(cryptoService.encryptValue(req.getApiKey().trim()));
        }
        profileMapper.insert(p);
        return toOut(profileMapper.selectById(p.getId()), List.of());
    }

    @Transactional
    public ProviderProfileOut update(long id, ProviderProfileRequest req) {
        AiProviderProfile p = profileMapper.selectById(id);
        if (p == null) {
            throw BizException.notFound("配置档不存在");
        }
        if (req.getName() != null && !req.getName().trim().isEmpty() && !req.getName().trim().equals(p.getName())) {
            String name = req.getName().trim();
            if (profileMapper.selectCount(new LambdaQueryWrapper<AiProviderProfile>()
                    .eq(AiProviderProfile::getName, name).ne(AiProviderProfile::getId, id)) > 0) {
                throw BizException.badRequest("配置档名称已存在");
            }
            p.setName(name);
        }
        if (req.getProtocol() != null) {
            p.setProtocol(normalizeProtocol(req.getProtocol()));
        }
        if (req.getBaseUrl() != null) {
            p.setBaseUrl(req.getBaseUrl().trim());
        }
        if (req.getApiKey() != null && !req.getApiKey().isBlank() && !req.getApiKey().contains(MASK)) {
            p.setApiKeyEnc(cryptoService.encryptValue(req.getApiKey().trim()));
        }
        if (req.getChatModel() != null) p.setChatModel(trimOrNull(req.getChatModel()));
        if (req.getEmbeddingModel() != null) p.setEmbeddingModel(trimOrNull(req.getEmbeddingModel()));
        if (req.getVisionModel() != null) p.setVisionModel(trimOrNull(req.getVisionModel()));
        if (req.getAsrModel() != null) p.setAsrModel(trimOrNull(req.getAsrModel()));
        if (req.getTtsModel() != null) p.setTtsModel(trimOrNull(req.getTtsModel()));
        if (req.getImageModel() != null) p.setImageModel(trimOrNull(req.getImageModel()));
        if (req.getExtraJson() != null) p.setExtraJson(trimOrNull(req.getExtraJson()));
        if (req.getEnabled() != null) p.setEnabled(req.getEnabled());
        if (req.getSortOrder() != null) p.setSortOrder(req.getSortOrder());
        profileMapper.updateById(p);
        return toOut(profileMapper.selectById(id), capabilityMap().getOrDefault(id, List.of()));
    }

    @Transactional
    public void delete(long id) {
        AiProviderProfile p = profileMapper.selectById(id);
        if (p == null) {
            throw BizException.notFound("配置档不存在");
        }
        routeMapper.delete(new LambdaQueryWrapper<AiCapabilityRoute>().eq(AiCapabilityRoute::getProfileId, id));
        profileMapper.deleteById(id);
    }

    // ==================== 连通性测试 ====================

    public Map<String, Object> testConnection(long id) {
        AiProviderProfile p = profileMapper.selectById(id);
        if (p == null) {
            throw BizException.notFound("配置档不存在");
        }
        String apiKey = cryptoService.decryptValue(p.getApiKeyEnc() == null ? "" : p.getApiKeyEnc());
        Map<String, Object> out = new LinkedHashMap<>();
        if (apiKey == null || apiKey.isBlank()) {
            out.put("ok", false);
            out.put("detail", "未配置 API Key");
            out.put("latency_ms", 0);
            return out;
        }
        String baseUrl = (p.getBaseUrl() == null ? "" : p.getBaseUrl()).trim();
        if ("DASHSCOPE".equalsIgnoreCase(p.getProtocol()) && baseUrl.isEmpty()) {
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1";
        }
        if (baseUrl.isEmpty()) {
            out.put("ok", false);
            out.put("detail", "未配置 Base URL");
            out.put("latency_ms", 0);
            return out;
        }
        long start = System.currentTimeMillis();
        // 优先 GET /models 轻量探测；不支持时再退化到 min chat/completions
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl.replaceAll("/+$", "") + "/models"))
                    .timeout(Duration.ofSeconds(12))
                    .header("Authorization", "Bearer " + apiKey)
                    .GET().build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            long ms = System.currentTimeMillis() - start;
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                out.put("ok", true);
                out.put("latency_ms", ms);
                out.put("detail", "连接成功（/models 可访问）");
                return out;
            }
            if (resp.statusCode() == 401 || resp.statusCode() == 403) {
                out.put("ok", false);
                out.put("latency_ms", ms);
                out.put("detail", "鉴权失败（HTTP " + resp.statusCode() + "），请检查 API Key");
                return out;
            }
        } catch (Exception e) {
            log.debug("provider /models probe failed: {}", e.getMessage());
        }
        // 退化：一次极小的 chat/completions 调用
        String model = p.getChatModel() != null && !p.getChatModel().isBlank() ? p.getChatModel() : null;
        if (model == null) {
            out.put("ok", false);
            out.put("latency_ms", System.currentTimeMillis() - start);
            out.put("detail", "接口未响应 /models，且未配置对话模型无法进一步测试");
            return out;
        }
        try {
            long s2 = System.currentTimeMillis();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("messages", List.of(Map.of("role", "user", "content", "ping")));
            body.put("max_tokens", 1);
            body.put("stream", false);
            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl.replaceAll("/+$", "") + "/chat/completions"))
                    .timeout(Duration.ofSeconds(20))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            long ms = System.currentTimeMillis() - s2;
            boolean ok = resp.statusCode() >= 200 && resp.statusCode() < 300;
            out.put("ok", ok);
            out.put("latency_ms", ms);
            out.put("detail", ok ? "连接成功（对话模型 " + model + " 可调用）"
                    : "调用失败 HTTP " + resp.statusCode() + "：" + truncate(resp.body(), 160));
            return out;
        } catch (Exception e) {
            out.put("ok", false);
            out.put("latency_ms", System.currentTimeMillis() - start);
            out.put("detail", "连接失败：" + e.getMessage());
            return out;
        }
    }

    // ==================== 能力路由 ====================

    public Map<String, Object> listRoutes() {
        Map<String, Object> out = new LinkedHashMap<>();
        List<AiCapabilityRoute> routes = routeMapper.selectList(
                new LambdaQueryWrapper<AiCapabilityRoute>().orderByDesc(AiCapabilityRoute::getPriority));
        Map<Long, AiProviderProfile> profiles = new LinkedHashMap<>();
        for (AiProviderProfile p : profileMapper.selectList(null)) {
            profiles.put(p.getId(), p);
        }
        for (String cap : CAPABILITIES) {
            Map<String, Object> hit = null;
            for (AiCapabilityRoute r : routes) {
                if (!cap.equals(r.getCapability())) {
                    continue;
                }
                AiProviderProfile p = profiles.get(r.getProfileId());
                if (p == null || !Boolean.TRUE.equals(p.getEnabled())) {
                    continue;
                }
                hit = new LinkedHashMap<>();
                hit.put("profile_id", p.getId());
                hit.put("profile_name", p.getName());
                hit.put("model", modelOf(p, cap));
                hit.put("source", "profile");
                break;
            }
            if (hit == null) {
                ResolvedProvider legacy = resolve(cap);
                hit = new LinkedHashMap<>();
                hit.put("profile_id", null);
                hit.put("profile_name", "系统默认（" + legacy.profileName() + "）");
                hit.put("model", legacy.model());
                hit.put("source", "legacy");
            }
            out.put(cap, hit);
        }
        return out;
    }

    @Transactional
    public Map<String, Object> activate(long id, String capability) {
        AiProviderProfile p = profileMapper.selectById(id);
        if (p == null) {
            throw BizException.notFound("配置档不存在");
        }
        p.setEnabled(true);
        profileMapper.updateById(p);
        if (capability != null && !capability.isBlank()) {
            String cap = normalizeCapability(capability);
            // 同一能力只保留当前配置档这一条路由，语义清晰、与前端“一键切换”一致
            routeMapper.delete(new LambdaQueryWrapper<AiCapabilityRoute>().eq(AiCapabilityRoute::getCapability, cap));
            AiCapabilityRoute route = new AiCapabilityRoute();
            route.setCapability(cap);
            route.setProfileId(id);
            route.setPriority(100);
            routeMapper.insert(route);
        }
        return listRoutes();
    }

    @Transactional
    public Map<String, Object> updateRoutes(Map<String, Long> requested) {
        if (requested == null) {
            requested = Map.of();
        }
        for (String cap : CAPABILITIES) {
            if (!requested.containsKey(cap)) {
                continue;
            }
            routeMapper.delete(new LambdaQueryWrapper<AiCapabilityRoute>().eq(AiCapabilityRoute::getCapability, cap));
            Long profileId = requested.get(cap);
            if (profileId == null || profileId == 0) {
                continue;
            }
            if (profileMapper.selectById(profileId) == null) {
                throw BizException.badRequest("能力 " + cap + " 指定的配置档不存在");
            }
            AiCapabilityRoute route = new AiCapabilityRoute();
            route.setCapability(cap);
            route.setProfileId(profileId);
            route.setPriority(100);
            routeMapper.insert(route);
        }
        return listRoutes();
    }

    // ==================== 解析当前生效服务商 ====================

    public ResolvedProvider resolve(String capability) {
        String cap = normalizeCapability(capability);
        List<AiCapabilityRoute> routes = routeMapper.selectList(new LambdaQueryWrapper<AiCapabilityRoute>()
                .eq(AiCapabilityRoute::getCapability, cap).orderByDesc(AiCapabilityRoute::getPriority));
        for (AiCapabilityRoute r : routes) {
            AiProviderProfile p = profileMapper.selectById(r.getProfileId());
            if (p == null || !Boolean.TRUE.equals(p.getEnabled())) {
                continue;
            }
            String model = modelOf(p, cap);
            if (model == null || model.isBlank()) {
                model = legacyModel(cap);
            }
            return new ResolvedProvider(p.getId(), p.getName(), p.getProtocol(),
                    p.getBaseUrl() == null ? "" : p.getBaseUrl().trim(),
                    cryptoService.decryptValue(p.getApiKeyEnc() == null ? "" : p.getApiKeyEnc()),
                    model, legacyAgentModel());
        }
        // 回退旧配置（system_settings 优先，其次 .env；EMBEDDING 沿用 Python 的 embedding_* 键与 DashScope 优先顺序）
        if ("EMBEDDING".equals(cap)) {
            return new ResolvedProvider(0, "系统默认(旧配置)", "OPENAI_COMPATIBLE",
                    firstNonBlank(setting("embedding_base_url"), setting("llm_base_url"), envLlmBaseUrl),
                    firstNonBlank(decryptSetting("embedding_api_key"), envDashscopeApiKey, envLlmApiKey),
                    firstNonBlank(setting("embedding_model"), "qwen3.7-text-embedding"), legacyAgentModel());
        }
        return new ResolvedProvider(0, "系统默认(旧配置)", "OPENAI_COMPATIBLE",
                firstNonBlank(setting("llm_base_url"), envLlmBaseUrl),
                firstNonBlank(decryptSetting("llm_api_key"), envLlmApiKey),
                legacyModel(cap), legacyAgentModel());
    }

    public ResolvedProvider resolveEmbedding() {
        return resolve("EMBEDDING");
    }

    public ResolvedProvider resolveChat() {
        return resolve("CHAT");
    }

    private String legacyModel(String capability) {
        return switch (capability) {
            case "EMBEDDING" -> firstNonBlank(setting("embedding_model"), "qwen3.7-text-embedding");
            case "VISION" -> firstNonBlank(setting("llm_vision_model"), envLlmVisionModel, setting("llm_model"), envLlmModel);
            case "IMAGE" -> firstNonBlank(setting("llm_image_model"), "wanx2.1-t2i-turbo");
            case "CHAT" -> firstNonBlank(setting("llm_model"), envLlmModel, "qwen3.8-27b");
            default -> firstNonBlank(setting("llm_model"), envLlmModel);
        };
    }

    private String legacyAgentModel() {
        return firstNonBlank(setting("llm_agent_model"), envLlmAgentModel, setting("llm_model"), envLlmModel);
    }

    public String legacyEmbeddingBaseUrl() {
        ResolvedProvider legacy = resolveEmbedding();
        if (legacy.profileId() > 0 && legacy.baseUrl() != null && !legacy.baseUrl().isBlank()) {
            return legacy.baseUrl();
        }
        return firstNonBlank(setting("embedding_base_url"), legacy.baseUrl(), envLlmBaseUrl);
    }

    public String legacyEmbeddingApiKey() {
        ResolvedProvider r = resolveEmbedding();
        if (r.profileId() > 0 && r.hasKey()) {
            return r.apiKey();
        }
        return firstNonBlank(decryptSetting("embedding_api_key"), r.apiKey(), envLlmApiKey);
    }

    // ==================== 内部映射与工具 ====================

    private Map<Long, List<String>> capabilityMap() {
        Map<Long, List<String>> map = new LinkedHashMap<>();
        Map<String, Long> topByCap = new LinkedHashMap<>();
        for (AiCapabilityRoute r : routeMapper.selectList(
                new LambdaQueryWrapper<AiCapabilityRoute>().orderByDesc(AiCapabilityRoute::getPriority))) {
            if (!topByCap.containsKey(r.getCapability())) {
                topByCap.put(r.getCapability(), r.getProfileId());
            }
        }
        for (Map.Entry<String, Long> e : topByCap.entrySet()) {
            map.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey());
        }
        return map;
    }

    private ProviderProfileOut toOut(AiProviderProfile p, List<String> capabilities) {
        ProviderProfileOut out = new ProviderProfileOut();
        out.setId(p.getId());
        out.setName(p.getName());
        out.setProtocol(p.getProtocol());
        out.setBaseUrl(p.getBaseUrl());
        boolean hasKey = p.getApiKeyEnc() != null && !p.getApiKeyEnc().isBlank();
        out.setHasApiKey(hasKey);
        out.setApiKeyMasked(hasKey ? maskKey(cryptoService.decryptValue(p.getApiKeyEnc())) : "");
        out.setChatModel(p.getChatModel());
        out.setEmbeddingModel(p.getEmbeddingModel());
        out.setVisionModel(p.getVisionModel());
        out.setAsrModel(p.getAsrModel());
        out.setTtsModel(p.getTtsModel());
        out.setImageModel(p.getImageModel());
        out.setExtraJson(p.getExtraJson());
        out.setEnabled(Boolean.TRUE.equals(p.getEnabled()));
        out.setSortOrder(p.getSortOrder());
        out.setCapabilities(new ArrayList<>(capabilities));
        out.setCreatedAt(p.getCreatedAt());
        out.setUpdatedAt(p.getUpdatedAt());
        return out;
    }

    private static String maskKey(String key) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        if (key.length() <= 8) {
            return MASK;
        }
        return key.substring(0, 4) + MASK + key.substring(key.length() - 4);
    }

    private String modelOf(AiProviderProfile p, String cap) {
        return switch (cap) {
            case "CHAT" -> p.getChatModel();
            case "EMBEDDING" -> p.getEmbeddingModel();
            case "VISION" -> p.getVisionModel();
            case "ASR" -> p.getAsrModel();
            case "TTS" -> p.getTtsModel();
            case "IMAGE" -> p.getImageModel();
            default -> null;
        };
    }

    private String normalizeProtocol(String protocol) {
        String p = (protocol == null || protocol.isBlank() ? "OPENAI_COMPATIBLE" : protocol.trim().toUpperCase(Locale.ROOT));
        if (!PROTOCOLS.contains(p)) {
            throw BizException.badRequest("不支持的协议类型: " + p);
        }
        return p;
    }

    private String normalizeCapability(String capability) {
        String cap = capability == null ? "" : capability.trim().toUpperCase(Locale.ROOT);
        if (!CAPABILITIES.contains(cap)) {
            throw BizException.badRequest("不支持的能力: " + capability);
        }
        return cap;
    }

    private String setting(String key) {
        SystemSetting row = settingMapper.selectOne(stateWrapper(key));
        return row == null ? null : row.getValue();
    }

    private String decryptSetting(String key) {
        String v = setting(key);
        return v == null || v.isBlank() ? null : cryptoService.decryptValue(v);
    }

    private LambdaQueryWrapper<SystemSetting> stateWrapper(String key) {
        return new LambdaQueryWrapper<SystemSetting>().eq(SystemSetting::getKey, key).last("LIMIT 1");
    }

    private static String trimOrNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() > max ? s.substring(0, max) : s;
    }
}
