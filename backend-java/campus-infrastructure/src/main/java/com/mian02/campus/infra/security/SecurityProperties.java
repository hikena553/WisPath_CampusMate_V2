package com.mian02.campus.infra.security;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** campus.security.* 配置（密钥与 Python 的 SECRET_KEY 保持一致，JWT/Fernet 才能互通） */
@Data
@Component
@ConfigurationProperties(prefix = "campus.security")
public class SecurityProperties {

    /** 必须与 backend/.env 的 SECRET_KEY 完全一致 */
    private String secretKey;

    /** 访问令牌有效期（分钟），Python 默认 480 */
    private int accessTokenExpireMinutes = 480;

    /** httpOnly Cookie 名，Python 为 campus_token */
    private String cookieName = "campus_token";

    /** 生产环境置 true（HTTPS 下才下发 Secure Cookie） */
    private boolean cookieSecure = false;

    private String env = "development";

    private List<String> corsAllowedOrigins = new ArrayList<>(List.of("http://localhost:5173"));
}
