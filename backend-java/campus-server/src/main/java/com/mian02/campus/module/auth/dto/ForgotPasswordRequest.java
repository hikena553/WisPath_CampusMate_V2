package com.mian02.campus.module.auth.dto;

import lombok.Data;

@Data
public class ForgotPasswordRequest {

    private String username;
    private String name;
    private String contact;
    private String reason;
    private String captchaId;
    private String captcha;
}
