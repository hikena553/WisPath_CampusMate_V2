package com.mian02.campus.module.auth.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 学生自助注册请求（对应 Python schemas/user.py::RegisterRequest） */
@Data
public class RegisterRequest {

    private String role = "student";
    /** 阶段三：学校（学生必填，空则默认绵阳城市学院） */
    private Integer schoolId;
    /** 阶段三：企业名称（企业身份必填） */
    private String companyName;
    private String studentNo;
    private String password;
    private String name;
    private Integer collegeId = 0;
    private Integer majorId = 0;
    private Integer classGroupId = 0;
    private Integer tutorId = 0;
    private String grade;
    private String education = "本科";
    private List<String> interests = new ArrayList<>();
    private String shortTermGoal;
    private String longTermGoal;
    private String phone;
    private String qq;
    private String phoneTicket;
    private String qqTicket;
    private String captchaId = "";
    private String captchaCode = "";
}
