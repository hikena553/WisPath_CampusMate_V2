package com.mian02.campus.infra.crypto;

import com.mian02.campus.infra.security.SecurityProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 敏感配置加解密（与 Python app/core/crypto.py 对齐）：
 * - 敏感 key 集合一致
 * - 密文格式 enc:v1: + Fernet token
 * - 解密失败时记录告警并原样返回，不让服务崩溃
 */
@Slf4j
@Component
public class CryptoService {

    public static final String PREFIX = "enc:v1:";

    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "llm_api_key",
            "dashscope_api_key",
            "embedding_api_key",
            "xqe_password",
            "wechat_mp_appsecret",
            "wechat_mp_upload_key"
    );

    private final FernetCipher cipher;

    public CryptoService(SecurityProperties props) {
        this.cipher = new FernetCipher(props.getSecretKey());
    }

    public boolean isSensitiveKey(String key) {
        return key != null && SENSITIVE_KEYS.contains(key);
    }

    public boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    public boolean isMaskedValue(String value) {
        return value != null && value.contains("****");
    }

    public String encryptValue(String value) {
        if (value == null || isEncrypted(value)) {
            return value;
        }
        return PREFIX + cipher.encrypt(value);
    }

    public String decryptValue(String value) {
        if (!isEncrypted(value)) {
            return value;
        }
        try {
            return cipher.decrypt(value.substring(PREFIX.length()));
        } catch (Exception e) {
            log.warn("敏感值解密失败，请检查 SECRET_KEY 是否变更: {}", e.getMessage());
            return value;
        }
    }
}
