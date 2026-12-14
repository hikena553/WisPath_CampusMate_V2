package com.mian02.campus.module.auth.dto;

import lombok.Data;

@Data
public class RegisterPhoneVerifyRequest {

    private String phone;
    private String code;
}
