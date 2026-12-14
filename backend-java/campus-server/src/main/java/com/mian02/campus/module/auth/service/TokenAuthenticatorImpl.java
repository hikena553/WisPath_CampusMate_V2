package com.mian02.campus.module.auth.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.constant.AuthConstants;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.redis.TokenBlacklist;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.infra.security.JwtTokenProvider;
import com.mian02.campus.infra.security.TokenAuthenticator;
import com.mian02.campus.module.plan.service.DailyPresenceService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 复刻 Python app/core/deps.py::get_current_user：
 * 解析 JWT → 黑名单（Redis）→ 加载用户 → 启用状态 → 活跃时间节流 + 每日上线打卡 → 密码前缀校验。
 * 任何一步失败抛 BizException，状态码与中文 detail 与 Python 一致。
 */
@Service
@RequiredArgsConstructor
public class TokenAuthenticatorImpl implements TokenAuthenticator {

    private final JwtTokenProvider tokenProvider;
    private final TokenBlacklist tokenBlacklist;
    private final UserMapper userMapper;
    private final DailyPresenceService dailyPresenceService;

    @Override
    public AuthenticatedUser authenticate(String token) {
        Claims claims = tokenProvider.parseOrNull(token);
        if (claims == null) {
            throw BizException.unauthorized(AuthConstants.MSG_INVALID_TOKEN);
        }
        if (tokenBlacklist.isRevoked(token)) {
            throw BizException.unauthorized(AuthConstants.MSG_TOKEN_REVOKED);
        }
        String sub = claims.getSubject();
        if (sub == null || sub.isBlank()) {
            throw BizException.unauthorized(AuthConstants.MSG_INVALID_TOKEN);
        }
        long userId;
        try {
            userId = Long.parseLong(sub);
        } catch (NumberFormatException e) {
            throw BizException.unauthorized(AuthConstants.MSG_INVALID_TOKEN);
        }
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized(AuthConstants.MSG_USER_NOT_FOUND);
        }
        if (!Boolean.TRUE.equals(user.getIsActive())) {
            throw BizException.forbidden(AuthConstants.MSG_USER_DISABLED);
        }
        touchActive(user);
        String ph = claims.get(AuthConstants.CLAIM_PH, String.class);
        if (ph != null && !ph.isEmpty()
                && (user.getPasswordHash() == null || !user.getPasswordHash().startsWith(ph))) {
            throw BizException.unauthorized(AuthConstants.MSG_PASSWORD_CHANGED);
        }
        return new AuthenticatedUser(user.getId().longValue(), user.getUsername(),
                user.getRole() == null ? null : user.getRole().toLowerCase(java.util.Locale.ROOT));
    }

    /** 活跃时间 5 分钟节流写库；跨天首个请求无条件触发「上线即打卡」 */
    private void touchActive(User user) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime last = user.getLastActiveAt();
        boolean stale = last == null || Duration.between(last, now).toMinutes() > 5;
        LocalDate todayLocal = now.plusHours(8).toLocalDate();
        LocalDate lastLocal = last == null ? null : last.plusHours(8).toLocalDate();
        if (stale || (lastLocal != null && !lastLocal.equals(todayLocal))) {
            dailyPresenceService.ensureDailyPresence(user.getId().longValue(), user.getRole());
            user.setLastActiveAt(now);
            userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getId, user.getId())
                    .set(User::getLastActiveAt, now));
        }
    }
}
