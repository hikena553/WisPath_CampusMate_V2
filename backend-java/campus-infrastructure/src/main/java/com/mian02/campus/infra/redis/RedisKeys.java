package com.mian02.campus.infra.redis;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Redis 键命名集中管理（见方案第五节） */
public final class RedisKeys {

    private RedisKeys() {
    }

    public static String tokenBlacklist(String token) {
        return "auth:blacklist:" + sha256Hex(token);
    }

    public static String captcha(String captchaId) {
        return "auth:captcha:" + captchaId;
    }

    public static String loginRateLimit(String ip) {
        return "ratelimit:login:ip:" + ip;
    }

    public static String recommendation(long userId) {
        return "cache:reco:" + userId;
    }

    public static String jobLock(String jobName) {
        return "lock:job:" + jobName;
    }

    public static String providerCache(String capability) {
        return "cache:provider:" + capability;
    }

    public static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
