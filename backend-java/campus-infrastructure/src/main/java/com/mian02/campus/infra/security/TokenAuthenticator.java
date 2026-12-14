package com.mian02.campus.infra.security;

/**
 * 由业务模块实现的令牌校验入口（infra 不依赖业务实体/ mapper）。
 * 职责：解析 JWT → 校验黑名单 → 加载用户 → 校验启用状态/密码前缀 → 记录活跃时间与每日打卡。
 */
public interface TokenAuthenticator {

    /**
     * @throws com.mian02.campus.common.exception.BizException 401/403，detail 与 Python 文案一致
     */
    AuthenticatedUser authenticate(String token);
}
