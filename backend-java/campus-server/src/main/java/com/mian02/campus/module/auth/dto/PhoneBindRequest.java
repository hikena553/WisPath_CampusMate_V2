package com.mian02.campus.module.auth.dto;

import lombok.Data;

@Data
public class PhoneBindRequest {

    private String phone;
    private String code;
}
