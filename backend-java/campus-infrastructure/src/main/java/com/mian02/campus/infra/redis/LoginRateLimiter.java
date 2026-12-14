package com.mian02.campus.infra.redis;

import com.mian02.campus.common.exception.BizException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * 登录限流：按客户端 IP 滑动窗口，60 秒内最多 5 次（与 Python utils/rate_limiter.py 一致）。
 * 用 Redis ZSET + Lua 保证原子性；替代原来的 MySQL rate_limit_hits 表。
 */
@Component
public class LoginRateLimiter {

    public static final int MAX_ATTEMPTS = 5;
    public static final int WINDOW_SECONDS = 60;

    private static final DefaultRedisScript<Long> SLIDING_WINDOW = new DefaultRedisScript<>("""
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])
            redis.call('ZREMRANGEBYSCORE', key, '-inf', now - window)
            local count = redis.call('ZCARD', key)
            if count >= limit then
                return 0
            end
            redis.call('ZADD', key, now, ARGV[4])
            redis.call('PEXPIRE', key, window)
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    public LoginRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void checkLogin(String ip) {
        long now = System.currentTimeMillis();
        Long allowed = redis.execute(
                SLIDING_WINDOW,
                List.of(RedisKeys.loginRateLimit(ip)),
                String.valueOf(now),
                String.valueOf(WINDOW_SECONDS * 1000L),
                String.valueOf(MAX_ATTEMPTS),
                UUID.randomUUID().toString());
        if (allowed == null || allowed == 0L) {
            throw BizException.tooManyRequests("登录尝试过于频繁，请" + WINDOW_SECONDS + "秒后再试");
        }
    }
}
