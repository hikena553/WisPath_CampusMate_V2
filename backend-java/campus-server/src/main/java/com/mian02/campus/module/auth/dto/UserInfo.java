package com.mian02.campus.module.auth.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户对外信息（与 Python schemas/user.py::UserInfo 字段一一对应）。
 * Jackson 全局 snake_case 输出，如 qq_bound / skills_json / last_active_at。
 */
@Data
public class UserInfo {

    private Integer id;
    private String username;
    private String name;
    private String role;
    private String college;
    private String avatar;
    /** 数据库 JSON 列，序列化为对象/数组（不是字符串） */
    private Object skillsJson;
    private String gender;
    private String politicalStatus;
    private String title;
    private String hometown;
    private String phone;
    private String qq;
    /** QQ 互联授权绑定状态（qq_openid 是否存在），openid 本身不对外暴露 */
    private Boolean qqBound;
    private String qqNickname;
    private String department;
    private Integer majorId;
    private String grade;
    private String education;
    private String className;
    private Integer age;
    private Integer tutorId;
    private Boolean passwordChanged;
    private String signature;
    private Boolean isActive;
    private LocalDateTime lastActiveAt;
    /** 所属学校（阶段三）：空 = 校外人员 / 企业 */
    private Integer schoolId;
    private String schoolName;
    /** 企业名称（企业账号） */
    private String companyName;
    /** 企业官网（企业账号，后台维护） */
    private String websiteUrl;
    /** 身份标签：student（在校学生）/ external（校外人员）/ enterprise（企业）/ admin / media */
    private String identity;
}
