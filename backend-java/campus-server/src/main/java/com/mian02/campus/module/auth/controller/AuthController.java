package com.mian02.campus.module.auth.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.auth.dto.CaptchaResponse;
import com.mian02.campus.module.auth.dto.ChangePasswordRequest;
import com.mian02.campus.module.auth.dto.ForgotPasswordRequest;
import com.mian02.campus.module.auth.dto.LoginRequest;
import com.mian02.campus.module.auth.dto.LoginResponse;
import com.mian02.campus.module.auth.dto.MeResponse;
import com.mian02.campus.module.auth.dto.PhoneBindRequest;
import com.mian02.campus.module.auth.dto.PhoneLoginRequest;
import com.mian02.campus.module.auth.dto.ProfileUpdateRequest;
import com.mian02.campus.module.auth.dto.QqExchangeRequest;
import com.mian02.campus.module.auth.dto.QuickCredentialResponse;
import com.mian02.campus.module.auth.dto.QuickLoginRequest;
import com.mian02.campus.module.auth.dto.RegisterPhoneVerifyRequest;
import com.mian02.campus.module.auth.dto.RegisterRequest;
import com.mian02.campus.module.auth.dto.RegisterSmsRequest;
import com.mian02.campus.module.auth.dto.SmsCodeRequest;
import com.mian02.campus.module.auth.dto.UserInfo;
import com.mian02.campus.module.auth.service.AuthFlowService;
import com.mian02.campus.module.auth.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 认证接口（/api/auth，P1 全量 22 个端点） */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final AuthFlowService flowService;

    // ==================== 基础登录态 ====================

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

    @GetMapping("/teachers")
    public List<UserInfo> teachers() {
        return flowService.listTeachers();
    }

    // ==================== 个人资料 / 改密 ====================

    @PutMapping("/profile")
    public UserInfo updateProfile(@RequestBody ProfileUpdateRequest req, Authentication authentication) {
        return flowService.updateProfile(principal(authentication).id(), req);
    }

    @PutMapping("/change-password")
    public Map<String, Object> changePassword(@RequestBody ChangePasswordRequest req, Authentication authentication) {
        return flowService.changePassword(principal(authentication).id(), req);
    }

    // ==================== 短信验证码 ====================

    @PostMapping("/sms/send")
    public Map<String, Object> sendSms(@RequestBody SmsCodeRequest req,
                                       Authentication authentication,
                                       HttpServletRequest request) {
        return flowService.sendSms(req, currentUserIdOrNull(authentication), clientIp(request));
    }

    @PostMapping("/phone-login")
    public LoginResponse phoneLogin(@RequestBody PhoneLoginRequest req,
                                    HttpServletRequest request,
                                    HttpServletResponse response) {
        return flowService.phoneLogin(req, clientIp(request), response);
    }

    @PostMapping("/phone/bind")
    public UserInfo bindPhone(@RequestBody PhoneBindRequest req, Authentication authentication) {
        return flowService.bindPhone(principal(authentication).id(), req);
    }

    // ==================== QQ 互联 ====================

    @GetMapping("/qq/authorize")
    public Map<String, Object> qqAuthorize(@RequestParam(name = "mode", defaultValue = "login") String mode,
                                           Authentication authentication,
                                           HttpServletRequest request) {
        return flowService.qqAuthorize(mode, currentUserIdOrNull(authentication), request);
    }

    @GetMapping("/qq/callback")
    public ResponseEntity<Void> qqCallback(@RequestParam(name = "code", required = false) String code,
                                           @RequestParam(name = "state", required = false) String state,
                                           @RequestParam(name = "error", required = false) String error,
                                           HttpServletRequest request) {
        String location = flowService.qqCallback(code, state, error, request);
        return ResponseEntity.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, location).build();
    }

    @PostMapping("/qq/exchange")
    public LoginResponse qqExchange(@RequestBody QqExchangeRequest req, HttpServletResponse response) {
        return flowService.qqExchange(req.getTicket(), response);
    }

    @PostMapping("/qq/unbind")
    public UserInfo unbindQq(Authentication authentication) {
        return flowService.unbindQq(principal(authentication).id());
    }

    // ==================== 自助注册 ====================

    @GetMapping("/register/options")
    public Map<String, Object> registerOptions() {
        return flowService.registerOptions();
    }

    @PostMapping("/register/sms/send")
    public Map<String, Object> sendRegisterSms(@RequestBody RegisterSmsRequest req, HttpServletRequest request) {
        return flowService.sendRegisterSms(req, clientIp(request));
    }

    @PostMapping("/register/phone/verify")
    public Map<String, Object> verifyRegisterPhone(@RequestBody RegisterPhoneVerifyRequest req) {
        return flowService.verifyRegisterPhone(req);
    }

    @PostMapping("/register")
    public LoginResponse register(@RequestBody RegisterRequest req,
                                  HttpServletRequest request,
                                  HttpServletResponse response) {
        return flowService.register(req, clientIp(request), response);
    }

    // ==================== 忘记密码 ====================

    @PostMapping("/forgot-password")
    public Map<String, Object> forgotPassword(@RequestBody ForgotPasswordRequest req, HttpServletRequest request) {
        return flowService.forgotPassword(req, clientIp(request));
    }

    @GetMapping("/forgot-password/{request_id}")
    public Map<String, Object> forgotPasswordStatus(@PathVariable("request_id") int requestId,
                                                    @RequestParam(name = "username", required = false) String username) {
        return flowService.forgotPasswordStatus(requestId, username);
    }

    // ==================== 内部工具 ====================

    private static AuthenticatedUser principal(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }

    private static Long currentUserIdOrNull(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken
                || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            return null;
        }
        return user.id();
    }

    private static String clientIp(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        return ip == null ? "unknown" : ip;
    }
}
