package com.mian02.campus.module.auth.dto;

import lombok.Data;

@Data
public class RegisterSmsRequest {

    private String phone;
    private String captchaId;
    private String captchaCode;
}
