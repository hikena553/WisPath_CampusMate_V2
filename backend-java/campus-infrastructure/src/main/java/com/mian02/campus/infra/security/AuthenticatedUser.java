package com.mian02.campus.infra.security;

/**
 * 放入 SecurityContext 的当前登录用户（只放鉴权必需字段，完整用户由业务层按需查询）。
 */
public record AuthenticatedUser(long id, String username, String role) {

    public String authority() {
        return "ROLE_" + role.toUpperCase(java.util.Locale.ROOT);
    }
}
