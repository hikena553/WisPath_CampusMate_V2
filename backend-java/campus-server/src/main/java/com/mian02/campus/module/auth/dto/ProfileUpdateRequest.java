package com.mian02.campus.module.auth.dto;

import lombok.Data;

/** PUT /api/auth/profile 请求体（对应 Python schemas/user.py::ProfileUpdate） */
@Data
public class ProfileUpdateRequest {

    private String avatar;
    private String gender;
    private String politicalStatus;
    private String title;
    private String hometown;
    private String phone;
    private String qq;
    private String department;
    private Integer majorId;
    private String grade;
    private String education;
    private String className;
    private Integer age;
    private String signature;
}
