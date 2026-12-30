package com.mian02.campus.infra.security;

import com.mian02.campus.common.constant.AuthConstants;
import com.mian02.campus.common.exception.BizException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;
import java.util.Locale;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        // Python 用 bcrypt 生成 $2b$ 前缀散列，显式指定 2B 版本以兼容校验
        return new BCryptPasswordEncoder(BCryptPasswordEncoder.BCryptVersion.$2B);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   TokenAuthenticator authenticator,
                                                   RouteSecurityRules rules,
                                                   SecurityErrorWriter writer,
                                                   SecurityProperties props) throws Exception {
        JwtAuthenticationFilter jwtFilter = new JwtAuthenticationFilter(authenticator, props);
        CsrfHeaderFilter csrfFilter = new CsrfHeaderFilter(props, writer);

        http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .cors(c -> c.configurationSource(corsConfigurationSource(props)))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((request, response, ex) -> {
                            Object err = request.getAttribute(AuthConstants.AUTH_ERROR_ATTR);
                            if (err instanceof BizException biz) {
                                writer.write(response, biz.getStatus(), biz.getMessage());
                            } else {
                                writer.write(response, 401, AuthConstants.MSG_NOT_LOGGED_IN);
                            }
                        })
                        .accessDeniedHandler((request, response, ex) ->
                                writer.write(response, 403, AuthConstants.MSG_FORBIDDEN)))
                .addFilterBefore(csrfFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(reg -> {
                    // 流式响应（StreamingResponseBody）会在 ASYNC 分派时再次经过 Security 过滤器；
                    // 原始 REQUEST 分派已完成鉴权，这里放行 ASYNC/ERROR，避免异步分派被误判 403。
                    reg.dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC,
                            jakarta.servlet.DispatcherType.ERROR).permitAll();
                    reg.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll();
                    reg.requestMatchers("/error").permitAll();
                    reg.requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html",
                            "/actuator/health").permitAll();
                    for (RouteSecurityRules.Rule rule : rules.rules()) {
                        HttpMethod method = HttpMethod.valueOf(rule.method());
                        if ("none".equals(rule.auth()) || "optional".equals(rule.auth())) {
                            reg.requestMatchers(method, rule.path()).permitAll();
                        } else if (rule.roles() != null && !rule.roles().isEmpty()) {
                            String[] authorities = rule.roles().stream()
                                    .map(r -> "ROLE_" + r.toUpperCase(Locale.ROOT))
                                    .toArray(String[]::new);
                            reg.requestMatchers(method, rule.path()).hasAnyAuthority(authorities);
                        } else {
                            reg.requestMatchers(method, rule.path()).authenticated();
                        }
                    }
                    reg.anyRequest().authenticated();
                });
        return http.build();
    }

    private CorsConfigurationSource corsConfigurationSource(SecurityProperties props) {
        CorsConfiguration config = new CorsConfiguration();
        // 与 FastAPI CORSMiddleware 行为对齐：不因 Origin 不在白名单而拒绝请求
        // （开发代理 changeOrigin 改写 Host、生产反代/自定义域名都会让 Origin 与后端自身 Host 不一致）。
        // 安全性由 SameSite=Lax Cookie + X-Requested-With 校验 + Bearer 令牌不自动携带共同保证。
        config.setAllowedOriginPatterns(List.of("*"));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
