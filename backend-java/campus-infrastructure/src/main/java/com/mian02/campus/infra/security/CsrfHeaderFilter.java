package com.mian02.campus.infra.security;

import com.mian02.campus.common.constant.AuthConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * CSRF 纵深防护（对应 Python CsrfProtectionMiddleware）：
 * 非安全方法若携带认证 Cookie，必须同时带 X-Requested-With 头，否则 403 {"detail":"请求头校验失败"}。
 * 非 Spring Bean，由 SecurityConfig 手动 new。
 */
public class CsrfHeaderFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final SecurityProperties props;
    private final SecurityErrorWriter writer;

    public CsrfHeaderFilter(SecurityProperties props, SecurityErrorWriter writer) {
        this.props = props;
        this.writer = writer;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!SAFE_METHODS.contains(request.getMethod())) {
            String xrw = request.getHeader(AuthConstants.REQUESTED_WITH_HEADER);
            boolean hasAuthCookie = false;
            if (request.getCookies() != null) {
                for (Cookie c : request.getCookies()) {
                    if (props.getCookieName().equals(c.getName()) && c.getValue() != null && !c.getValue().isEmpty()) {
                        hasAuthCookie = true;
                        break;
                    }
                }
            }
            if (hasAuthCookie && (xrw == null || xrw.isBlank())) {
                writer.write(response, 403, AuthConstants.MSG_CSRF_REQUIRED);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
