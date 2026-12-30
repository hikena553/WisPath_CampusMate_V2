package com.mian02.campus.common.model;

import java.util.Locale;

/**
 * 系统角色（与 Python backend/app/models/user.py::UserRole 一一对应）。
 * 数据库与 JWT 里存小写值（student/admin/media），Spring Security 权限前缀为 ROLE_。
 */
public enum UserRole {
    STUDENT("student"),
    ADMIN("admin"),
    MEDIA("media"),
    /** 企业账号（阶段三）：查看投递 / 发布外派任务的用人单位 */
    ENTERPRISE("enterprise");

    private final String value;

    UserRole(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    /** Spring Security 的 authority 名，如 ROLE_ADMIN */
    public String authority() {
        return "ROLE_" + name();
    }

    public static UserRole fromValue(String value) {
        if (value == null) {
            return null;
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        for (UserRole r : values()) {
            if (r.value.equals(v)) {
                return r;
            }
        }
        return null;
    }

    public static String authorityOf(String value) {
        UserRole r = fromValue(value);
        return r == null ? null : r.authority();
    }
}
