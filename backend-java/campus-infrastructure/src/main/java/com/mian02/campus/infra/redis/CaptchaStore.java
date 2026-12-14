package com.mian02.campus.infra.redis;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 图形验证码存储（一次性消费，失效 5 分钟） */
@Component
@RequiredArgsConstructor
public class CaptchaStore {

    private final StringRedisTemplate redis;

    public void put(String captchaId, String code, Duration ttl) {
        redis.opsForValue().set(RedisKeys.captcha(captchaId), code, ttl);
    }

    /** 取出并删除；不存在返回 null */
    public String consume(String captchaId) {
        return redis.opsForValue().getAndDelete(RedisKeys.captcha(captchaId));
    }
}
