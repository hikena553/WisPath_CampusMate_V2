package com.mian02.campus.common.constant;

/** 认证相关常量（与 Python app/core/deps.py、security.py、middleware.py 对齐） */
public final class AuthConstants {

    private AuthConstants() {
    }

    public static final String AUTH_COOKIE_NAME = "campus_token";
    public static final String REQUESTED_WITH_HEADER = "X-Requested-With";
    public static final String AUTH_TOKEN_ATTR = "campus.auth.token";
    public static final String AUTH_ERROR_ATTR = "campus.auth.error";

    public static final String CLAIM_ROLE = "role";
    public static final String CLAIM_PH = "ph";
    public static final String CLAIM_PURPOSE = "purpose";
    public static final String PURPOSE_QUICK_LOGIN = "quick_login";
    public static final int QUICK_LOGIN_EXPIRE_DAYS = 90;

    /** 与 Python 完全一致的中文提示 */
    public static final String MSG_NOT_LOGGED_IN = "未登录或登录已失效";
    public static final String MSG_INVALID_TOKEN = "无效 token";
    public static final String MSG_TOKEN_REVOKED = "登录已失效，请重新登录";
    public static final String MSG_USER_NOT_FOUND = "用户不存在";
    public static final String MSG_USER_DISABLED = "账号已被禁用，请联系管理员";
    public static final String MSG_PASSWORD_CHANGED = "密码已修改，请重新登录";
    public static final String MSG_FORBIDDEN = "权限不足";
    public static final String MSG_CSRF_REQUIRED = "请求头校验失败";
}
