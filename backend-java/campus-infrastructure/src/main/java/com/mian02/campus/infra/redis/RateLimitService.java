package com.mian02.campus.infra.redis;

import com.mian02.campus.common.exception.BizException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * 通用滑动窗口限流（Redis ZSET + Lua），替代 Python rate_limit_hits 表。
 * 语义与 Python utils/rate_limiter.py::check_rate_limit 一致：窗口内计数达到上限即 429，否则记一次命中。
 */
@Component
public class RateLimitService {

    private static final DefaultRedisScript<Long> SCRIPT = new DefaultRedisScript<>("""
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

    public RateLimitService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** @throws BizException 429 with message when limit exceeded */
    public void check(String key, int maxAttempts, int windowSeconds, String message) {
        long now = System.currentTimeMillis();
        Long allowed = redis.execute(
                SCRIPT,
                List.of(key),
                String.valueOf(now),
                String.valueOf(windowSeconds * 1000L),
                String.valueOf(maxAttempts),
                UUID.randomUUID().toString());
        if (allowed == null || allowed == 0L) {
            throw BizException.tooManyRequests(message);
        }
    }
}
