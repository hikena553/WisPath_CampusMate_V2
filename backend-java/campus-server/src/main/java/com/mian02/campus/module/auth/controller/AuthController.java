package com.mian02.campus.module.auth.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.auth.dto.CaptchaResponse;
import com.mian02.campus.module.auth.dto.LoginRequest;
import com.mian02.campus.module.auth.dto.LoginResponse;
import com.mian02.campus.module.auth.dto.MeResponse;
import com.mian02.campus.module.auth.dto.QuickCredentialResponse;
import com.mian02.campus.module.auth.dto.QuickLoginRequest;
import com.mian02.campus.module.auth.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 认证接口（P0/P1：登录、一键登录、登出、身份、验证码） */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest req,
                               HttpServletRequest request,
                               HttpServletResponse response) {
        return authService.login(req, clientIp(request), response);
    }

    @PostMapping("/quick-login")
    public LoginResponse quickLogin(@RequestBody QuickLoginRequest req,
                                    HttpServletRequest request,
                                    HttpServletResponse response) {
        return authService.quickLogin(req, clientIp(request), response);
    }

    @PostMapping("/quick-credential")
    public QuickCredentialResponse quickCredential(Authentication authentication) {
        return authService.quickCredential(principal(authentication).id());
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest request, HttpServletResponse response) {
        return authService.logout(request, response);
    }

    @GetMapping("/me")
    public MeResponse me(Authentication authentication) {
        return authService.me(principal(authentication).id());
    }

    @GetMapping("/captcha")
    public CaptchaResponse captcha() {
        return authService.captcha();
    }

    private static AuthenticatedUser principal(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }

    private static String clientIp(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        return ip == null ? "unknown" : ip;
    }
}
