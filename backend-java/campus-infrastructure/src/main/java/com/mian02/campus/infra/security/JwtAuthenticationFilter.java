package com.mian02.campus.infra.security;

import com.mian02.campus.common.constant.AuthConstants;
import com.mian02.campus.common.exception.BizException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * 双通道取令牌：Authorization: Bearer 优先，其次 httpOnly Cookie campus_token。
 * 令牌无效/被禁用时不在这里直接中断（公开接口带旧 token 也应正常返回），
 * 而是把 BizException 存进 request 属性，等真的访问到受保护接口时由
 * RestAuthenticationEntryPoint 输出与 Python 一致的文案与状态码。
 *
 * 注意：本类不是 Spring Bean，由 SecurityConfig 手动 new，避免被 Servlet 容器重复注册。
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final TokenAuthenticator authenticator;
    private final SecurityProperties props;

    public JwtAuthenticationFilter(TokenAuthenticator authenticator, SecurityProperties props) {
        this.authenticator = authenticator;
        this.props = props;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = extractToken(request);
        if (token != null && SecurityContextHolder.getContext().getAuthentication() == null) {
            try {
                AuthenticatedUser user = authenticator.authenticate(token);
                UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                        user, null, List.of(new SimpleGrantedAuthority(user.authority())));
                auth.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(auth);
                request.setAttribute(AuthConstants.AUTH_TOKEN_ATTR, token);
            } catch (BizException e) {
                SecurityContextHolder.clearContext();
                request.setAttribute(AuthConstants.AUTH_ERROR_ATTR, e);
            }
        }
        chain.doFilter(request, response);
    }

    private String extractToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring("Bearer ".length());
        }
        if (request.getCookies() != null) {
            for (Cookie c : request.getCookies()) {
                if (props.getCookieName().equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                    return c.getValue();
                }
            }
        }
        // SSE（EventSource 无法自定义请求头）：与 Python /api/realtime/stream 一致，
        // 仅对 GET 请求允许 ?token= 查询参数作为最后兜底；写操作仍只认 Bearer / Cookie。
        if ("GET".equalsIgnoreCase(request.getMethod())) {
            String queryToken = request.getParameter("token");
            if (queryToken != null && !queryToken.isBlank()) {
                return queryToken;
            }
        }
        return null;
    }
}
