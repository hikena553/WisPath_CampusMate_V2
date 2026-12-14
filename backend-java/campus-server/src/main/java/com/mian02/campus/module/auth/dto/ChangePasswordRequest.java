package com.mian02.campus.module.auth.dto;

import lombok.Data;

@Data
public class ChangePasswordRequest {

    private String oldPassword;
    private String newPassword;
    private String captchaId;
    private String captchaCode;
}
