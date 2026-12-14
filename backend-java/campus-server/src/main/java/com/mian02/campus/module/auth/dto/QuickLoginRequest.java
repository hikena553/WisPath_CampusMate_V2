package com.mian02.campus.module.auth.dto;

import lombok.Data;

@Data
public class QuickLoginRequest {

    private String quickToken;
    private String channel;
}
