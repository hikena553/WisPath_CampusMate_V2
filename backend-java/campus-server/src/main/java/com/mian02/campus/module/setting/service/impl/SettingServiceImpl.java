package com.mian02.campus.module.setting.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.crypto.CryptoService;
import com.mian02.campus.infra.storage.FileStorageService;
import com.mian02.campus.module.setting.dto.SettingOut;
import com.mian02.campus.module.setting.dto.SettingUpdate;
import com.mian02.campus.module.setting.service.SettingService;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 系统设置（1:1 复刻 Python app/api/setting.py 的核心读写与加密脱敏）：
 * - 敏感 key 落库前 Fernet 加密（enc:v1:），出参首尾各 4 位脱敏；掩码（含 ****）不覆盖
 * - 公开展示白名单：site_name/site_logo/site_mascot/site_announcement/agent_name/site_domain/icp_number/police_number
 * - 语音链路信息（/api/settings/voice/info）返回音色目录与当前生效音色
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettingServiceImpl implements SettingService {

    public static final String[] PUBLIC_SETTING_KEYS = {
            "site_name", "site_logo", "site_mascot", "site_announcement",
            "agent_name", "site_domain", "icp_number", "police_number"
    };

    private static final Set<String> BRANDING_KEYS = Set.of("site_logo", "site_mascot");
    private static final String BRANDING_URL_PREFIX = "/api/files/branding/";
    private static final String BRANDING_URL_PREFIX_LEGACY = "/uploads/branding/";

    private static final String VOICE_STT_MODEL = "qwen-audio-3.0-asr-flash";
    private static final String VOICE_TTS_MODEL_DEFAULT = "qwen-audio-3.0-tts-plus";
    private static final String EDGE_TTS_DEFAULT_VOICE = "zh-CN-XiaoxiaoNeural";

    private static final String[][] TOKENPLAN_VOICES = {
            {"longanlingxin", "龙安灵心", "女", "社交陪伴·知心温暖音"},
            {"longanlufeng", "龙安鲁风", "男", "社交陪伴·明亮开朗音"},
    };

    private static final String[][] EDGE_VOICES = {
            {"zh-CN-XiaoxiaoNeural", "晓晓", "女", "普通话·温暖亲切"},
            {"zh-CN-XiaoyiNeural", "晓伊", "女", "普通话·活泼友善"},
            {"zh-CN-YunjianNeural", "云健", "男", "普通话·沉稳有力"},
            {"zh-CN-YunxiNeural", "云希", "男", "普通话·阳光少年"},
            {"zh-CN-YunxiaNeural", "云夏", "男", "普通话·明朗大方"},
            {"zh-CN-YunyangNeural", "云扬", "男", "普通话·专业新闻"},
            {"zh-CN-liaoning-XiaobeiNeural", "晓贝", "女", "东北话·爽朗有趣"},
            {"zh-CN-shaanxi-XiaoniNeural", "晓妮", "女", "陕西话·质朴幽默"},
            {"zh-HK-HiuGaaiNeural", "曉佳", "女", "粤语·亲切"},
            {"zh-HK-HiuMaanNeural", "曉曼", "女", "粤语·温柔"},
            {"zh-HK-WanLungNeural", "雲龍", "男", "粤语·沉稳"},
            {"zh-TW-HsiaoChenNeural", "曉臻", "女", "台湾国语·自然"},
            {"zh-TW-HsiaoYuNeural", "曉雨", "女", "台湾国语·活泼"},
            {"zh-TW-YunJheNeural", "雲哲", "男", "台湾国语·沉稳"},
    };

    private final SystemSettingMapper settingMapper;
    private final CryptoService cryptoService;
    private final FileStorageService fileStorageService;

    @Value("${campus.ai.voice-base-url:}")
    private String voiceBaseUrl;
    @Value("${campus.ai.llm-base-url:}")
    private String llmBaseUrl;
    @Value("${campus.ai.llm-tts-voice:}")
    private String envTtsVoice;
    @Value("${campus.ai.llm-tts-prompt:}")
    private String envTtsPrompt;

    // ==================== 查询 ====================

    @Override
    public List<SettingOut> listAll() {
        List<SettingOut> result = new ArrayList<>();
        for (SystemSetting s : settingMapper.selectList(new LambdaQueryWrapper<SystemSetting>().orderByAsc(SystemSetting::getId))) {
            result.add(toOut(s.getId(), s.getKey(), maskForDisplay(s.getKey(), s.getValue()), s.getDescription()));
        }
        return result;
    }

    @Override
    public SettingOut getOne(String key) {
        SystemSetting setting = findByKey(key);
        if (setting == null) {
            throw BizException.notFound("设置不存在");
        }
        return toOut(setting.getId(), setting.getKey(), maskForDisplay(key, setting.getValue()), setting.getDescription());
    }

    @Override
    public Map<String, String> publicSettings() {
        Map<String, String> stored = new LinkedHashMap<>();
        settingMapper.selectList(new LambdaQueryWrapper<SystemSetting>().in(SystemSetting::getKey, List.of(PUBLIC_SETTING_KEYS)))
                .forEach(s -> stored.put(s.getKey(), s.getValue() == null ? "" : s.getValue()));
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : PUBLIC_SETTING_KEYS) {
            out.put(key, stored.getOrDefault(key, ""));
        }
        return out;
    }

    // ==================== 更新 ====================

    @Override
    public SettingOut updateOne(String key, SettingUpdate req) {
        SystemSetting setting = findByKey(key);
        String value = req.getValue();

        if (cryptoService.isSensitiveKey(key)) {
            if (cryptoService.isMaskedValue(value)) {
                // 管理员没有修改：原样返回现有值
                if (setting != null) {
                    return toOut(setting.getId(), setting.getKey(), value, setting.getDescription());
                }
                return toOut(0, key, value, null);
            }
            if (value != null && !value.isEmpty()) {
                value = cryptoService.encryptValue(value);
            }
        }

        if (setting == null) {
            setting = new SystemSetting();
            setting.setKey(key);
            setting.setValue(value);
            settingMapper.insert(setting);
        } else {
            cleanupBrandingOldFile(key, value);
            setting.setValue(value);
            settingMapper.updateById(setting);
        }
        SystemSetting saved = settingMapper.selectById(setting.getId());
        return toOut(saved.getId(), saved.getKey(), maskForDisplay(key, saved.getValue()), saved.getDescription());
    }

    @Override
    public Map<String, Object> batchUpdate(Map<String, Object> settings) {
        List<String> updated = new ArrayList<>();
        if (settings != null) {
            for (Map.Entry<String, Object> e : settings.entrySet()) {
                String key = e.getKey();
                String value = e.getValue() == null ? "" : String.valueOf(e.getValue());
                if (cryptoService.isSensitiveKey(key) && cryptoService.isMaskedValue(value)) {
                    continue;
                }
                SystemSetting setting = findByKey(key);
                if (cryptoService.isSensitiveKey(key) && !value.isEmpty()) {
                    value = cryptoService.encryptValue(value);
                }
                if (setting == null) {
                    setting = new SystemSetting();
                    setting.setKey(key);
                    setting.setValue(value);
                    settingMapper.insert(setting);
                } else {
                    cleanupBrandingOldFile(key, value);
                    setting.setValue(value);
                    settingMapper.updateById(setting);
                }
                updated.add(key);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已更新 " + updated.size() + " 项设置");
        out.put("updated", updated);
        return out;
    }

    // ==================== 语音链路信息 ====================

    @Override
    public Map<String, Object> voicePipelineInfo() {
        String llmModel = readSetting("llm_agent_model");
        if (llmModel.isEmpty()) {
            llmModel = readSetting("llm_model");
        }

        List<Map<String, Object>> groups = buildVoiceGroups();
        List<Map<String, Object>> flat = new ArrayList<>();
        for (Map<String, Object> g : groups) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> vs = (List<Map<String, Object>>) g.get("voices");
            flat.addAll(vs);
        }

        String currentVoice = currentTtsVoice();
        String currentModel = voiceToModel(currentVoice);
        String nativeBase = nativeBase();

        Map<String, Object> stt = new LinkedHashMap<>();
        stt.put("model", VOICE_STT_MODEL);
        stt.put("url", nativeBase + "/api/v1/services/aigc/multimodal-generation/generation");
        Map<String, Object> tts = new LinkedHashMap<>();
        tts.put("model", VOICE_TTS_MODEL_DEFAULT);
        tts.put("url", nativeBase + "/api/v1/services/audio/tts/SpeechSynthesizer");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stt", stt);
        out.put("tts", tts);
        out.put("voice", currentVoice);
        out.put("voice_model", currentModel);
        out.put("voice_prompt", ttsPrompt());
        out.put("llm_model", llmModel);
        out.put("voices", flat);
        out.put("voice_groups", groups);
        out.put("providers", List.of("tokenplan"));
        return out;
    }

    private List<Map<String, Object>> buildVoiceGroups() {
        List<Map<String, Object>> groups = new ArrayList<>();

        // 阿里云百炼（实测可用音色）
        List<Map<String, Object>> tpv = new ArrayList<>();
        for (String[] v : TOKENPLAN_VOICES) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("voice", v[0]);
            item.put("label", v[1]);
            item.put("gender", v[2]);
            item.put("tag", v[3]);
            item.put("verified", true);
            item.put("model", "qwen-audio-3.0-tts-plus");
            item.put("provider", "tokenplan");
            tpv.add(item);
        }
        Map<String, Object> tpGroup = new LinkedHashMap<>();
        tpGroup.put("provider", "tokenplan");
        tpGroup.put("model", "qwen-audio-3.0-tts-plus");
        tpGroup.put("label", "阿里云百炼 · 旗舰社交陪伴");
        tpGroup.put("voices", tpv);
        groups.add(tpGroup);

        // Edge TTS 中文音色，按 locale 分标签
        Map<String, List<Map<String, Object>>> edgeGroups = new LinkedHashMap<>();
        for (String[] v : EDGE_VOICES) {
            String voiceId = v[0];
            String key;
            if (voiceId.contains("liaoning") || voiceId.contains("shaanxi")) {
                key = "普通话·方言";
            } else if (voiceId.startsWith("zh-HK")) {
                key = "粤语";
            } else if (voiceId.startsWith("zh-TW")) {
                key = "台湾国语";
            } else {
                key = "普通话";
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("voice", v[0]);
            item.put("label", v[1]);
            item.put("gender", v[2]);
            item.put("tag", v[3]);
            item.put("provider", "edge");
            item.put("model", "edge-tts");
            item.put("verified", true);
            edgeGroups.computeIfAbsent(key, k -> new ArrayList<>()).add(item);
        }
        for (Map.Entry<String, List<Map<String, Object>>> e : edgeGroups.entrySet()) {
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("provider", "edge");
            g.put("model", "edge-tts");
            g.put("label", "Edge TTS · " + e.getKey());
            g.put("voices", e.getValue());
            groups.add(g);
        }
        return groups;
    }

    private String currentTtsVoice() {
        String configured = readSetting("llm_tts_voice");
        for (String voice : new String[]{configured, envTtsVoice == null ? "" : envTtsVoice.trim(), EDGE_TTS_DEFAULT_VOICE}) {
            if (isUsableVoice(voice)) {
                return voice;
            }
        }
        return EDGE_TTS_DEFAULT_VOICE;
    }

    private String ttsPrompt() {
        String configured = readSetting("llm_tts_prompt");
        return configured.isEmpty() ? (envTtsPrompt == null ? "" : envTtsPrompt.trim()) : configured;
    }

    private String voiceToModel(String voice) {
        String v = voice == null ? "" : voice.trim();
        for (String[] item : TOKENPLAN_VOICES) {
            if (item[0].equals(v)) {
                return "qwen-audio-3.0-tts-plus";
            }
        }
        return VOICE_TTS_MODEL_DEFAULT;
    }

    private boolean isUsableVoice(String voice) {
        if (voice == null || voice.isBlank()) {
            return false;
        }
        String v = voice.trim();
        if (v.toLowerCase().endsWith("neural")) {
            return true;
        }
        for (String[] item : TOKENPLAN_VOICES) {
            if (item[0].equals(v)) {
                return true;
            }
        }
        return false;
    }

    private String nativeBase() {
        String base = voiceBaseUrl == null ? "" : voiceBaseUrl.trim();
        if (!base.isEmpty()) {
            return trimSlash(base);
        }
        base = llmBaseUrl == null ? "" : llmBaseUrl.trim();
        String suffix = "/compatible-mode/v1";
        if (base.endsWith(suffix)) {
            base = base.substring(0, base.length() - suffix.length());
        }
        base = trimSlash(base);
        return base.isEmpty() ? "https://token-plan.cn-beijing.maas.aliyuncs.com" : base;
    }

    private static String trimSlash(String s) {
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    // ==================== 内部工具 ====================

    private SystemSetting findByKey(String key) {
        return settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>().eq(SystemSetting::getKey, key));
    }

    private String readSetting(String key) {
        SystemSetting row = findByKey(key);
        if (row == null || row.getValue() == null || row.getValue().isEmpty()) {
            return "";
        }
        if (cryptoService.isSensitiveKey(key)) {
            return "已配置";
        }
        return row.getValue().trim();
    }

    private String maskForDisplay(String key, String rawValue) {
        if (!cryptoService.isSensitiveKey(key) || rawValue == null || rawValue.isEmpty()
                || cryptoService.isMaskedValue(rawValue)) {
            return rawValue;
        }
        String decrypted = cryptoService.isEncrypted(rawValue) ? cryptoService.decryptValue(rawValue) : rawValue;
        if (decrypted.length() > 8) {
            return decrypted.substring(0, 4) + "****" + decrypted.substring(decrypted.length() - 4);
        }
        return "****";
    }

    private void cleanupBrandingOldFile(String key, String newValue) {
        if (!BRANDING_KEYS.contains(key)) {
            return;
        }
        SystemSetting existing = findByKey(key);
        String old = existing == null ? null : existing.getValue();
        if (old == null || old.isEmpty() || old.equals(newValue)
                || !(old.startsWith(BRANDING_URL_PREFIX) || old.startsWith(BRANDING_URL_PREFIX_LEGACY))) {
            return;
        }
        try {
            String fileName = Path.of(old).getFileName().toString();
            Path target = fileStorageService.brandingDir().resolve(fileName);
            Files.deleteIfExists(target);
        } catch (Exception e) {
            log.debug("清理旧品牌图片失败: {}", e.getMessage());
        }
    }

    private SettingOut toOut(int id, String key, String value, String description) {
        return new SettingOut(id, key, value, description);
    }
}
