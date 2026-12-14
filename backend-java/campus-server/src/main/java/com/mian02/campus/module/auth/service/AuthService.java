package com.mian02.campus.module.auth.service;

import com.mian02.campus.module.auth.dto.CaptchaResponse;
import com.mian02.campus.module.auth.dto.LoginRequest;
import com.mian02.campus.module.auth.dto.LoginResponse;
import com.mian02.campus.module.auth.dto.MeResponse;
import com.mian02.campus.module.auth.dto.QuickCredentialResponse;
import com.mian02.campus.module.auth.dto.QuickLoginRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Map;

public interface AuthService {

    LoginResponse login(LoginRequest req, String clientIp, HttpServletResponse response);

    LoginResponse quickLogin(QuickLoginRequest req, String clientIp, HttpServletResponse response);

    QuickCredentialResponse quickCredential(long userId);

    Map<String, Object> logout(HttpServletRequest request, HttpServletResponse response);

    MeResponse me(long userId);

    CaptchaResponse captcha();
}
