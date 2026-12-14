package com.mian02.campus.module.auth.dto;

import lombok.Data;

@Data
public class SmsCodeRequest {

    private String phone;
    private String purpose = "login";
}
