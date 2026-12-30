package com.mian02.campus.module.auth.dto;

import lombok.Data;

/** PUT /api/auth/profile 请求体（对应 Python schemas/user.py::ProfileUpdate） */
@Data
public class ProfileUpdateRequest {

    /** 姓名：个人资料编辑弹窗可改，此前 DTO 未声明导致前端「资料已更新」但姓名被丢弃 */
    private String name;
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
    private Integer tutorId;

    /**
     * 请求体是否显式携带 tutor_id（含 null）。
     * 学生端「管理员」选择清空时会传 tutor_id: null，需与「未传该字段」区分，避免误清空。
     */
    private boolean tutorIdPresent;

    public void setTutorId(Integer tutorId) {
        this.tutorId = tutorId;
        this.tutorIdPresent = true;
    }
}
