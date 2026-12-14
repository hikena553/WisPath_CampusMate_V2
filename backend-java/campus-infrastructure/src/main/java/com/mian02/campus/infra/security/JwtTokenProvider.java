package com.mian02.campus.infra.security;

import com.mian02.campus.common.constant.AuthConstants;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JWT 签发/解析：算法 HS256、claim 结构（sub/jti/exp/role/ph/purpose）与 Python
 * app/core/security.py 完全一致，两个后端可互相验签（绞杀过渡期必需）。
 */
@Component
public class JwtTokenProvider {

    private final SecretKey key;
    private final SecurityProperties props;
    private final SecureRandom random = new SecureRandom();

    public JwtTokenProvider(SecurityProperties props) {
        this.props = props;
        String secret = props.getSecretKey();
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "campus.security.secret-key 未配置或不足 32 字节；需与 backend/.env 的 SECRET_KEY 保持一致");
        }
        // 显式指定 HmacSHA256：secret 超过 64 字节时 jjwt 自动选择的算法可能与 Python HS256 不一致
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    public int accessTokenExpireMinutes() {
        return props.getAccessTokenExpireMinutes();
    }

    public String createAccessToken(long userId, String role, String passwordHashPrefix) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", String.valueOf(userId));
        claims.put(AuthConstants.CLAIM_ROLE, role);
        if (passwordHashPrefix != null && !passwordHashPrefix.isEmpty()) {
            claims.put(AuthConstants.CLAIM_PH, passwordHashPrefix);
        }
        return createToken(claims, Instant.now().plusSeconds(props.getAccessTokenExpireMinutes() * 60L));
    }

    public String createQuickToken(long userId, String passwordHash) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", String.valueOf(userId));
        claims.put(AuthConstants.CLAIM_PURPOSE, AuthConstants.PURPOSE_QUICK_LOGIN);
        String prefix = passwordHash == null ? "" : passwordHash.substring(0, Math.min(8, passwordHash.length()));
        claims.put(AuthConstants.CLAIM_PH, prefix);
        return createToken(claims, Instant.now().plusSeconds(AuthConstants.QUICK_LOGIN_EXPIRE_DAYS * 86400L));
    }

    /** 通用自定义载荷令牌（QQ state / 票据、注册手机号凭证等，与 Python jose 签发互通） */
    public String createCustomToken(Map<String, Object> claims, long ttlSeconds) {
        return createToken(new LinkedHashMap<>(claims), Instant.now().plusSeconds(ttlSeconds));
    }

    /** 按 purpose 校验并解析自定义令牌；失败返回 null */
    public Claims parseWithPurpose(String token, String purpose) {
        Claims claims = parseOrNull(token);
        if (claims == null) {
            return null;
        }
        if (!purpose.equals(claims.get(AuthConstants.CLAIM_PURPOSE, String.class))) {
            return null;
        }
        return claims;
    }

    private String createToken(Map<String, Object> claims, Instant expiresAt) {
        return Jwts.builder()
                .claims(claims)
                .id(randomHex(16))
                .expiration(Date.from(expiresAt))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /** 解析并校验签名/过期；失败返回 null（与 Python decode_access_token 一致，不抛异常） */
    public Claims parseOrNull(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }

    /** 只接受 purpose=quick_login 的凭证 */
    public Claims parseQuickOrNull(String token) {
        Claims claims = parseOrNull(token);
        if (claims == null) {
            return null;
        }
        if (!AuthConstants.PURPOSE_QUICK_LOGIN.equals(claims.get(AuthConstants.CLAIM_PURPOSE, String.class))) {
            return null;
        }
        return claims;
    }

    public String randomHex(int byteLength) {
        byte[] buf = new byte[byteLength];
        random.nextBytes(buf);
        StringBuilder sb = new StringBuilder(byteLength * 2);
        for (byte b : buf) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
