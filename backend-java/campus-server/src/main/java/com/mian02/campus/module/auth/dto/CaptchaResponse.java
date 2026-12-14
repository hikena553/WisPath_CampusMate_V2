package com.mian02.campus.module.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class CaptchaResponse {

    private String captchaId;
    private String image;
    private Integer expiresIn;
}
