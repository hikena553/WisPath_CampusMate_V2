package com.mian02.campus.module.auth.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 与 Python schemas/user.py::LoginResponse 一致 */
@Data
public class LoginResponse {

    private String accessToken;
    private String tokenType = "bearer";
    private UserInfo user;
    private String quickToken;
    private List<String> quickChannels = new ArrayList<>();
}
