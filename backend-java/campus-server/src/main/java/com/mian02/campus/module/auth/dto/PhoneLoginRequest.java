package com.mian02.campus.module.auth.dto;

import lombok.Data;

@Data
public class PhoneLoginRequest {

    private String phone;
    private String code;
}
