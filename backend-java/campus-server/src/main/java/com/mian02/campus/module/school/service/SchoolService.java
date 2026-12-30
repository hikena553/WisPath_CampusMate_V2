package com.mian02.campus.module.school.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.school.entity.School;
import com.mian02.campus.module.school.mapper.SchoolMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 学校维度（阶段三）：学校目录与管理员维护。
 * 内置学校（绵阳城市学院）承载组织架构（学院 / 专业 / 班级），其余学校注册时不要求院系信息。
 */
@Service
@RequiredArgsConstructor
public class SchoolService {

    /** 唯一拥有院系专业数据的学校代码（与组织架构表数据归属一致） */
    public static final String ORG_SCHOOL_CODE = "mycc";
    private static final List<String> STATUSES = List.of("active", "disabled");

    private final SchoolMapper schoolMapper;
    private final UserMapper userMapper;

    /** 注册页 / 公开目录：仅启用的学校 */
    public List<Map<String, Object>> listActive() {
        return toList(schoolMapper.selectList(new LambdaQueryWrapper<School>()
                .eq(School::getStatus, "active")
                .orderByAsc(School::getSortOrder)
                .orderByAsc(School::getId)), false);
    }

    /** 管理端：全部学校（含停用）并带学生数 */
    public List<Map<String, Object>> adminList() {
        return toList(schoolMapper.selectList(new LambdaQueryWrapper<School>()
                .orderByAsc(School::getSortOrder)
                .orderByAsc(School::getId)), true);
    }

    private List<Map<String, Object>> toList(List<School> rows, boolean withCount) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (School s : rows) {
            out.add(schoolOut(s, withCount));
        }
        return out;
    }

    private Map<String, Object> schoolOut(School s, boolean withCount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("name", s.getName());
        m.put("code", s.getCode());
        m.put("province", s.getProvince());
        m.put("city", s.getCity());
        m.put("status", s.getStatus());
        m.put("is_builtin", Boolean.TRUE.equals(s.getIsBuiltin()));
        m.put("sort_order", s.getSortOrder() == null ? 0 : s.getSortOrder());
        m.put("website_url", s.getWebsiteUrl());
        m.put("news_url", s.getNewsUrl());
        m.put("has_org", ORG_SCHOOL_CODE.equalsIgnoreCase(s.getCode()));
        if (withCount) {
            long count = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getSchoolId, s.getId()));
            m.put("student_count", count);
        }
        return m;
    }

    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        String name = trim(body.get("name"));
        String code = trim(body.get("code")).toLowerCase(Locale.ROOT);
        if (name.length() < 2 || name.length() > 50) {
            throw BizException.unprocessable("学校名称长度需在 2-50 字之间");
        }
        if (!code.matches("[a-z0-9_-]{2,30}")) {
            throw BizException.unprocessable("学校代码需为 2-30 位小写字母、数字、下划线或短横线");
        }
        if (schoolMapper.selectCount(new LambdaQueryWrapper<School>().eq(School::getName, name)) > 0) {
            throw BizException.conflict("学校名称已存在");
        }
        if (schoolMapper.selectCount(new LambdaQueryWrapper<School>().eq(School::getCode, code)) > 0) {
            throw BizException.conflict("学校代码已存在");
        }
        School s = new School();
        s.setName(name);
        s.setCode(code);
        s.setProvince(cut(trim(body.get("province")), 40));
        s.setCity(cut(trim(body.get("city")), 40));
        String status = normalizeStatus(body.get("status"));
        s.setStatus(status == null ? "active" : status);
        s.setIsBuiltin(false);
        s.setSortOrder(intOf(body.get("sort_order"), 100));
        s.setWebsiteUrl(cut(trim(body.get("website_url")), 500));
        s.setNewsUrl(cut(trim(body.get("news_url")), 500));
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        s.setCreatedAt(now);
        s.setUpdatedAt(now);
        schoolMapper.insert(s);
        return schoolOut(schoolMapper.selectById(s.getId()), true);
    }

    @Transactional
    public Map<String, Object> update(int id, Map<String, Object> body) {
        School s = schoolMapper.selectById(id);
        if (s == null) {
            throw BizException.notFound("学校不存在");
        }
        boolean builtin = Boolean.TRUE.equals(s.getIsBuiltin());
        if (body.containsKey("name")) {
            String name = trim(body.get("name"));
            if (name.length() < 2 || name.length() > 50) {
                throw BizException.unprocessable("学校名称长度需在 2-50 字之间");
            }
            if (schoolMapper.selectCount(new LambdaQueryWrapper<School>()
                    .eq(School::getName, name).ne(School::getId, id)) > 0) {
                throw BizException.conflict("学校名称已存在");
            }
            s.setName(name);
        }
        if (body.containsKey("code")) {
            String code = trim(body.get("code")).toLowerCase(Locale.ROOT);
            if (!code.matches("[a-z0-9_-]{2,30}")) {
                throw BizException.unprocessable("学校代码需为 2-30 位小写字母、数字、下划线或短横线");
            }
            if (builtin && !code.equals(s.getCode())) {
                throw BizException.badRequest("内置学校不可修改代码");
            }
            if (schoolMapper.selectCount(new LambdaQueryWrapper<School>()
                    .eq(School::getCode, code).ne(School::getId, id)) > 0) {
                throw BizException.conflict("学校代码已存在");
            }
            s.setCode(code);
        }
        if (body.containsKey("province")) {
            s.setProvince(cut(trim(body.get("province")), 40));
        }
        if (body.containsKey("city")) {
            s.setCity(cut(trim(body.get("city")), 40));
        }
        if (body.containsKey("status")) {
            String status = normalizeStatus(body.get("status"));
            if (status == null) {
                throw BizException.unprocessable("状态仅支持 active / disabled");
            }
            if (builtin && "disabled".equals(status)) {
                throw BizException.badRequest("内置学校不可停用");
            }
            s.setStatus(status);
        }
        if (body.containsKey("sort_order")) {
            s.setSortOrder(intOf(body.get("sort_order"), 0));
        }
        if (body.containsKey("website_url")) {
            s.setWebsiteUrl(cut(trim(body.get("website_url")), 500));
        }
        if (body.containsKey("news_url")) {
            s.setNewsUrl(cut(trim(body.get("news_url")), 500));
        }
        schoolMapper.updateById(s);
        return schoolOut(schoolMapper.selectById(id), true);
    }

    @Transactional
    public Map<String, Object> delete(int id) {
        School s = schoolMapper.selectById(id);
        if (s == null) {
            throw BizException.notFound("学校不存在");
        }
        if (Boolean.TRUE.equals(s.getIsBuiltin())) {
            throw BizException.forbidden("内置学校不可删除，可停用");
        }
        long users = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getSchoolId, id));
        if (users > 0) {
            throw BizException.conflict("该学校下仍有 " + users + " 名用户，无法删除，可改为停用");
        }
        schoolMapper.deleteById(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("message", "已删除学校「" + s.getName() + "」");
        return out;
    }

    private static String normalizeStatus(Object raw) {
        if (raw == null) {
            return null;
        }
        String v = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        return STATUSES.contains(v) ? v : null;
    }

    private static String trim(Object raw) {
        return raw == null ? "" : String.valueOf(raw).trim();
    }

    private static String cut(String value, int max) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static int intOf(Object raw, int fallback) {
        if (raw instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(raw).trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
