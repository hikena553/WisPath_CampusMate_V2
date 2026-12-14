package com.mian02.campus.infra.redis;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** JWT 登出黑名单（替代 Python 的内存 dict，多实例共享） */
@Component
@RequiredArgsConstructor
public class TokenBlacklist {

    private final StringRedisTemplate redis;

    public void revoke(String token, long expEpochSeconds) {
        long ttl = expEpochSeconds - Instant.now().getEpochSecond();
        if (ttl <= 0) {
            return;
        }
        redis.opsForValue().set(RedisKeys.tokenBlacklist(token), "1", Duration.ofSeconds(ttl));
    }

    public boolean isRevoked(String token) {
        return Boolean.TRUE.equals(redis.hasKey(RedisKeys.tokenBlacklist(token)));
    }
}
