package com.mian02.campus.module.auth.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.constant.AuthConstants;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.redis.CaptchaStore;
import com.mian02.campus.infra.redis.LoginRateLimiter;
import com.mian02.campus.infra.redis.TokenBlacklist;
import com.mian02.campus.infra.security.AuthCookieService;
import com.mian02.campus.infra.security.JwtTokenProvider;
import com.mian02.campus.infra.security.SecurityProperties;
import com.mian02.campus.module.auth.dto.CaptchaResponse;
import com.mian02.campus.module.auth.dto.LoginRequest;
import com.mian02.campus.module.auth.dto.LoginResponse;
import com.mian02.campus.module.auth.dto.MeResponse;
import com.mian02.campus.module.auth.dto.QuickCredentialResponse;
import com.mian02.campus.module.auth.dto.QuickLoginRequest;
import com.mian02.campus.module.auth.service.AuthService;
import com.mian02.campus.module.auth.service.UserInfoAssembler;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 认证服务：1:1 复刻 Python app/api/auth.py 的登录/一键登录/登出/身份/验证码逻辑 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private static final int CAPTCHA_TTL_SECONDS = 300;
    private static final String CAPTCHA_CHARS = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;
    private final AuthCookieService cookieService;
    private final LoginRateLimiter loginRateLimiter;
    private final TokenBlacklist tokenBlacklist;
    private final CaptchaStore captchaStore;
    private final UserInfoAssembler assembler;
    private final SecurityProperties props;

    @Override
    public LoginResponse login(LoginRequest req, String clientIp, HttpServletResponse response) {
        loginRateLimiter.checkLogin(clientIp);

        User user = findByUsername(req.getUsername());
        if (user != null && !Boolean.TRUE.equals(user.getIsActive())) {
            throw BizException.forbidden(AuthConstants.MSG_USER_DISABLED);
        }
        if (user == null || user.getPasswordHash() == null
                || !passwordEncoder.matches(req.getPassword(), user.getPasswordHash())
                || !Boolean.TRUE.equals(user.getIsActive())) {
            throw BizException.unauthorized("用户名或密码错误");
        }
        assertRoleLoginAllowed(user);
        // 资讯账号是系统运营身份，只用于自动发帖，不开放任何登录通道
        if ("media".equalsIgnoreCase(user.getRole())) {
            throw BizException.forbidden("该账号为系统资讯账号，不支持登录");
        }

        String token = tokenProvider.createAccessToken(
                user.getId().longValue(), user.getRole(), passwordPrefix(user.getPasswordHash()));
        LoginResponse result = new LoginResponse();
        result.setAccessToken(token);
        result.setUser(assembler.toUserInfo(user));
        attachQuick(user, result);
        cookieService.setAuthCookie(response, token);
        return result;
    }

    @Override
    public LoginResponse quickLogin(QuickLoginRequest req, String clientIp, HttpServletResponse response) {
        loginRateLimiter.checkLogin(clientIp);
        Claims payload = tokenProvider.parseQuickOrNull(req.getQuickToken());
        if (payload == null) {
            throw BizException.unauthorized("一键登录信息已失效，请使用账号密码登录");
        }
        User user = null;
        try {
            user = userMapper.selectById(Long.parseLong(payload.getSubject()));
        } catch (Exception ignored) {
            // 非法 sub 视为凭证失效
        }
        if (user == null || !Objects.equals(payload.get(AuthConstants.CLAIM_PH, String.class),
                passwordPrefix(user.getPasswordHash()))) {
            throw BizException.unauthorized("一键登录信息已失效，请使用账号密码登录");
        }
        if (!Boolean.TRUE.equals(user.getIsActive())) {
            throw BizException.forbidden(AuthConstants.MSG_USER_DISABLED);
        }
        assertRoleLoginAllowed(user);
        if ("media".equalsIgnoreCase(user.getRole())) {
            throw BizException.forbidden("该账号为系统资讯账号，不支持登录");
        }
        if (quickChannels(user).isEmpty()) {
            throw BizException.unauthorized("暂无信息，请使用账号密码登录");
        }
        if ("phone".equals(req.getChannel()) && isBlank(user.getPhone())) {
            throw BizException.unauthorized("该手机号尚未绑定校园账号，请使用账号密码登录");
        }
        if ("qq".equals(req.getChannel()) && isBlank(user.getQq())) {
            throw BizException.unauthorized("该 QQ 尚未绑定校园账号，请使用账号密码登录");
        }

        String token = tokenProvider.createAccessToken(
                user.getId().longValue(), user.getRole(), passwordPrefix(user.getPasswordHash()));
        LoginResponse result = new LoginResponse();
        result.setAccessToken(token);
        result.setUser(assembler.toUserInfo(user));
        attachQuick(user, result);
        cookieService.setAuthCookie(response, token);
        return result;
    }

    @Override
    public QuickCredentialResponse quickCredential(long userId) {
        User user = requireUser(userId);
        List<String> channels = quickChannels(user);
        String token = channels.isEmpty()
                ? null
                : tokenProvider.createQuickToken(user.getId().longValue(), user.getPasswordHash());
        return new QuickCredentialResponse(token, channels);
    }

    @Override
    public Map<String, Object> logout(HttpServletRequest request, HttpServletResponse response) {
        String token = extractToken(request);
        if (token != null && !token.isBlank()) {
            Claims claims = tokenProvider.parseOrNull(token);
            if (claims != null && claims.getExpiration() != null) {
                tokenBlacklist.revoke(token, claims.getExpiration().toInstant().getEpochSecond());
            }
        }
        cookieService.clearAuthCookie(response);
        return Map.of("message", "已退出登录");
    }

    @Override
    public MeResponse me(long userId) {
        return assembler.toMe(requireUser(userId));
    }

    @Override
    public CaptchaResponse captcha() {
        StringBuilder code = new StringBuilder(4);
        for (int i = 0; i < 4; i++) {
            code.append(CAPTCHA_CHARS.charAt(RANDOM.nextInt(CAPTCHA_CHARS.length())));
        }
        byte[] idBytes = new byte[18];
        RANDOM.nextBytes(idBytes);
        String captchaId = Base64.getUrlEncoder().withoutPadding().encodeToString(idBytes);
        captchaStore.put(captchaId, code.toString(), Duration.ofSeconds(CAPTCHA_TTL_SECONDS));
        String image = Base64.getEncoder().encodeToString(
                captchaSvg(code.toString()).getBytes(StandardCharsets.UTF_8));
        return new CaptchaResponse(captchaId, "data:image/svg+xml;base64," + image, CAPTCHA_TTL_SECONDS);
    }

    // ==================== 内部工具 ====================

    private User findByUsername(String username) {
        return userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, username));
    }

    private User requireUser(long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized(AuthConstants.MSG_USER_NOT_FOUND);
        }
        return user;
    }

    /** 教师端已下线：历史 teacher 角色不再开放登录 */
    private void assertRoleLoginAllowed(User user) {
        if ("teacher".equalsIgnoreCase(user.getRole())) {
            throw BizException.forbidden("教师端已下线，请联系管理员使用管理端");
        }
    }

    private void attachQuick(User user, LoginResponse resp) {
        List<String> channels = quickChannels(user);
        resp.setQuickChannels(channels);
        resp.setQuickToken(channels.isEmpty()
                ? null
                : tokenProvider.createQuickToken(user.getId().longValue(), user.getPasswordHash()));
    }

    private List<String> quickChannels(User user) {
        if ("admin".equalsIgnoreCase(user.getRole())) {
            return List.of();
        }
        List<String> channels = new ArrayList<>();
        if (!isBlank(user.getPhone())) {
            channels.add("phone");
        }
        if (!isBlank(user.getQq()) || !isBlank(user.getQqOpenid())) {
            channels.add("qq");
        }
        return channels;
    }

    private String extractToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring("Bearer ".length());
        }
        if (request.getCookies() != null) {
            for (Cookie c : request.getCookies()) {
                if (props.getCookieName().equals(c.getName()) && c.getValue() != null) {
                    return c.getValue();
                }
            }
        }
        return null;
    }

    private static String passwordPrefix(String passwordHash) {
        if (passwordHash == null) {
            return null;
        }
        return passwordHash.substring(0, Math.min(8, passwordHash.length()));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** 轻量 SVG 验证码：字符旋转 + 干扰线（与 Python _captcha_svg 结构一致） */
    private static String captchaSvg(String code) {
        int width = 108;
        int height = 44;
        StringBuilder parts = new StringBuilder();
        parts.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(width)
                .append("\" height=\"").append(height).append("\" viewBox=\"0 0 ")
                .append(width).append(' ').append(height).append("\">");
        parts.append("<rect width=\"100%\" height=\"100%\" fill=\"#f6f6f7\"/>");
        for (int i = 0; i < 5; i++) {
            parts.append("<path d=\"M").append(RANDOM.nextInt(width + 1)).append(' ')
                    .append(RANDOM.nextInt(height + 1)).append(" L").append(RANDOM.nextInt(width + 1))
                    .append(' ').append(RANDOM.nextInt(height + 1))
                    .append("\" stroke=\"#d8d8dd\" stroke-width=\"1\"/>");
        }
        String[] colors = {"#111111", "#3d3d43", "#5c5c63"};
        for (int index = 0; index < code.length(); index++) {
            char ch = code.charAt(index);
            int x = 18 + index * 23 + RANDOM.nextInt(5) - 2;
            int y = 29 + RANDOM.nextInt(7) - 3;
            int rotate = RANDOM.nextInt(33) - 16;
            String color = colors[RANDOM.nextInt(colors.length)];
            parts.append("<text x=\"").append(x).append("\" y=\"").append(y)
                    .append("\" fill=\"").append(color).append("\" font-size=\"22\" font-weight=\"700\" ")
                    .append("font-family=\"Helvetica,Arial,sans-serif\" text-anchor=\"middle\" ")
                    .append("transform=\"rotate(").append(rotate).append(' ').append(x).append(' ')
                    .append(y).append(")\">").append(ch).append("</text>");
        }
        parts.append("</svg>");
        return parts.toString();
    }
}
