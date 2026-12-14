package com.mian02.campus.infra.crypto;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;

/**
 * 与 Python cryptography.fernet.Fernet 完全兼容的实现：
 *   key = base64url(sha256(SECRET_KEY)) → 前 16 字节签名 key、后 16 字节 AES-128 key
 *   token = 0x80 | timestamp(8B BE) | IV(16B) | AES-128-CBC-PKCS7 密文 | HMAC-SHA256(前四段)
 * 这样迁移后无需让管理员重新录入数据库里的 LLM/短信/微信密钥（enc:v1: 前缀）。
 */
public class FernetCipher {

    private static final byte VERSION = (byte) 0x80;
    private static final int IV_LENGTH = 16;
    private static final int HMAC_LENGTH = 32;

    private final byte[] signingKey;
    private final byte[] encryptionKey;
    private final SecureRandom random = new SecureRandom();

    public FernetCipher(String secretKey) {
        if (secretKey == null || secretKey.isEmpty()) {
            throw new IllegalStateException("SECRET_KEY 未配置，无法初始化 Fernet 加解密");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(secretKey.getBytes(StandardCharsets.UTF_8));
            this.signingKey = Arrays.copyOfRange(digest, 0, 16);
            this.encryptionKey = Arrays.copyOfRange(digest, 16, 32);
        } catch (Exception e) {
            throw new IllegalStateException("初始化 Fernet 密钥失败", e);
        }
    }

    public String encrypt(String plaintext) {
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            long timestamp = Instant.now().getEpochSecond();
            byte[] ciphertext = aes(Cipher.ENCRYPT_MODE, iv, plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] header = ByteBuffer.allocate(1 + 8).put(VERSION).putLong(timestamp).array();
            byte[] signed = concat(header, iv, ciphertext);
            byte[] hmac = hmac(signed);
            return Base64.getUrlEncoder().encodeToString(concat(signed, hmac));
        } catch (Exception e) {
            throw new IllegalStateException("Fernet 加密失败", e);
        }
    }

    public String decrypt(String token) {
        try {
            byte[] data = Base64.getUrlDecoder().decode(padBase64(token));
            if (data.length < 1 + 8 + IV_LENGTH + 16 + HMAC_LENGTH) {
                throw new IllegalArgumentException("Fernet token 长度不足");
            }
            if (data[0] != VERSION) {
                throw new IllegalArgumentException("不支持的 Fernet 版本: " + data[0]);
            }
            byte[] signed = Arrays.copyOfRange(data, 0, data.length - HMAC_LENGTH);
            byte[] hmac = Arrays.copyOfRange(data, data.length - HMAC_LENGTH, data.length);
            if (!MessageDigest.isEqual(hmac(signed), hmac)) {
                throw new IllegalArgumentException("Fernet HMAC 校验失败");
            }
            byte[] iv = Arrays.copyOfRange(signed, 9, 9 + IV_LENGTH);
            byte[] ciphertext = Arrays.copyOfRange(signed, 9 + IV_LENGTH, signed.length);
            return new String(aes(Cipher.DECRYPT_MODE, iv, ciphertext), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Fernet 解密失败（请检查 SECRET_KEY 是否与 Python 一致）", e);
        }
    }

    private byte[] aes(int mode, byte[] iv, byte[] input) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(mode, new SecretKeySpec(encryptionKey, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(input);
    }

    private byte[] hmac(byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(signingKey, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] p : parts) {
            total += p.length;
        }
        byte[] out = new byte[total];
        int offset = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, offset, p.length);
            offset += p.length;
        }
        return out;
    }

    private static String padBase64(String s) {
        int mod = s.length() % 4;
        return mod == 0 ? s : s + "=".repeat(4 - mod);
    }
}
