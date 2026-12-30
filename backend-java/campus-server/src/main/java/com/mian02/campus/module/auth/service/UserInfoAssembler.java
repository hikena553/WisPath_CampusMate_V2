package com.mian02.campus.module.auth.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.auth.dto.MeResponse;
import com.mian02.campus.module.auth.dto.UserInfo;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.school.entity.School;
import com.mian02.campus.module.school.mapper.SchoolMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Component;

import java.util.Locale;

/** User 实体 → UserInfo DTO（复刻 Pydantic from_attributes 的字段与计算属性） */
@Component
@RequiredArgsConstructor
public class UserInfoAssembler {

    private final ObjectMapper objectMapper;
    private final SchoolMapper schoolMapper;

    public UserInfo toUserInfo(User user) {
        UserInfo info = new UserInfo();
        fill(info, user);
        return info;
    }

    public MeResponse toMe(User user) {
        MeResponse me = new MeResponse();
        fill(me, user);
        // Python: info["password_needs_change"] = not user.password_changed
        me.setPasswordNeedsChange(!Boolean.TRUE.equals(user.getPasswordChanged()));
        return me;
    }

    private void fill(UserInfo info, User user) {
        BeanUtils.copyProperties(user, info);
        // MySQL ENUM 列存枚举名（STUDENT/ADMIN/MEDIA），API 对外统一小写值（student/admin/media）
        if (info.getRole() != null) {
            info.setRole(info.getRole().toLowerCase(java.util.Locale.ROOT));
        }
        info.setQqBound(user.getQqOpenid() != null && !user.getQqOpenid().isEmpty());
        info.setSkillsJson(parseJson(user.getSkillsJson()));
        if (info.getIsActive() == null) {
            info.setIsActive(true);
        }
        if (info.getPasswordChanged() == null) {
            info.setPasswordChanged(false);
        }
        if (info.getQqBound() == null) {
            info.setQqBound(false);
        }
        // 阶段三：学校名称与身份标签
        if (user.getSchoolId() != null) {
            School school = schoolMapper.selectById(user.getSchoolId());
            info.setSchoolName(school == null ? null : school.getName());
        }
        info.setIdentity(resolveIdentity(user));
    }

    private static String resolveIdentity(User user) {
        String role = user.getRole() == null ? "" : user.getRole().toLowerCase(Locale.ROOT);
        if ("enterprise".equals(role)) {
            return "enterprise";
        }
        if ("student".equals(role)) {
            return user.getSchoolId() == null ? "external" : "student";
        }
        return role;
    }

    private Object parseJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(raw, Object.class);
        } catch (Exception e) {
            return null;
        }
    }
}
