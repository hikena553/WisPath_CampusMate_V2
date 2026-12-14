package com.mian02.campus.module.user.dto;

import lombok.Data;

/** 管理端更新学生资料（对应 Python schemas/admin.py::StudentUpdate） */
@Data
public class StudentUpdateRequest {

    private String college;
    private String department;
    private Integer majorId;
    private String grade;
    private String education;
    private String className;
    private Integer classGroupId;
    private String avatar;
    private String gender;
    private Integer age;
    private String phone;
    private String hometown;
    private Integer tutorId;
}
