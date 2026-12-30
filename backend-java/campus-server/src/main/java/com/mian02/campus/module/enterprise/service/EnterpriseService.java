package com.mian02.campus.module.enterprise.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.career.entity.JobApplication;
import com.mian02.campus.module.career.entity.JobPlatform;
import com.mian02.campus.module.career.mapper.JobApplicationMapper;
import com.mian02.campus.module.career.mapper.JobPlatformMapper;
import com.mian02.campus.module.school.entity.School;
import com.mian02.campus.module.school.mapper.SchoolMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 企业端工作台（阶段三）：企业账号查看自身资料、收到的学生投递与转化数据。
 * 外派任务发布（模块二）尚未开放，接口返回 dispatch_enabled=false 的占位信息。
 */
@Service
@RequiredArgsConstructor
public class EnterpriseService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final List<String> STATUS_ORDER = List.of(
            "todo", "applied", "viewed", "interview", "offer", "rejected", "archived");
    private static final Map<String, String> STATUS_LABELS = Map.of(
            "todo", "待投递", "applied", "已投递", "viewed", "已查看", "interview", "面试中",
            "offer", "已录用", "rejected", "未通过", "archived", "已归档");

    private final UserMapper userMapper;
    private final SchoolMapper schoolMapper;
    private final JobApplicationMapper applicationMapper;
    private final JobPlatformMapper platformMapper;

    public Map<String, Object> overview(long userId) {
        User user = requireEnterprise(userId);
        String company = user.getCompanyName() == null ? "" : user.getCompanyName().trim();
        List<JobApplication> applications = company.isEmpty() ? List.of()
                : applicationMapper.selectList(new LambdaQueryWrapper<JobApplication>()
                        .eq(JobApplication::getCompany, company)
                        .orderByDesc(JobApplication::getUpdatedAt)
                        .orderByDesc(JobApplication::getId));

        Map<String, Integer> byStatus = new LinkedHashMap<>();
        for (String s : STATUS_ORDER) {
            byStatus.put(s, 0);
        }
        Map<String, Integer> byPlatform = new LinkedHashMap<>();
        for (JobApplication a : applications) {
            String st = a.getStatus() == null ? "todo" : a.getStatus();
            byStatus.merge(st, 1, Integer::sum);
            byPlatform.merge(a.getPlatformName() == null ? "未知平台" : a.getPlatformName(), 1, Integer::sum);
        }
        int total = applications.size();
        int submitted = byStatus.get("applied") + byStatus.get("viewed") + byStatus.get("interview")
                + byStatus.get("offer") + byStatus.get("rejected");
        int replied = byStatus.get("viewed") + byStatus.get("interview") + byStatus.get("offer")
                + byStatus.get("rejected");
        int interviewed = byStatus.get("interview") + byStatus.get("offer");

        List<Map<String, Object>> statusDist = new ArrayList<>();
        for (String s : STATUS_ORDER) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", s);
            m.put("label", STATUS_LABELS.getOrDefault(s, s));
            m.put("count", byStatus.getOrDefault(s, 0));
            statusDist.add(m);
        }
        List<Map<String, Object>> platformDist = new ArrayList<>();
        byPlatform.entrySet().stream()
                .sorted((x, y) -> Integer.compare(y.getValue(), x.getValue()))
                .forEach(e -> {
                    Map<String, Object> p = new LinkedHashMap<>();
                    p.put("platform_name", e.getKey());
                    p.put("count", e.getValue());
                    platformDist.add(p);
                });

        List<Map<String, Object>> recent = new ArrayList<>();
        for (JobApplication a : applications) {
            if (recent.size() >= 30) {
                break;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("job_title", a.getJobTitle());
            m.put("company", a.getCompany());
            m.put("city", a.getCity());
            m.put("status", a.getStatus());
            m.put("status_label", STATUS_LABELS.getOrDefault(a.getStatus() == null ? "todo" : a.getStatus(), ""));
            m.put("platform_name", a.getPlatformName());
            m.put("resume_filename", a.getResumeFilename());
            m.put("applied_at", a.getAppliedAt() == null ? null : a.getAppliedAt().format(ISO));
            m.put("updated_at", a.getUpdatedAt() == null ? null : a.getUpdatedAt().format(ISO));
            User student = a.getUserId() == null ? null : userMapper.selectById(a.getUserId());
            if (student != null) {
                m.put("student_name", student.getName());
                m.put("student_no", student.getUsername());
                m.put("college", student.getCollege());
                m.put("major", student.getDepartment());
                m.put("education", student.getEducation());
            }
            recent.add(m);
        }

        List<JobPlatform> platforms = platformMapper.selectList(new LambdaQueryWrapper<JobPlatform>()
                .eq(JobPlatform::getEnabled, true).orderByAsc(JobPlatform::getSortOrder));
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total", total);
        stats.put("submitted", submitted);
        stats.put("pending", byStatus.get("todo"));
        stats.put("interview", byStatus.get("interview"));
        stats.put("offer", byStatus.get("offer"));
        stats.put("reply_rate", rate(replied, submitted));
        stats.put("interview_rate", rate(interviewed, submitted));
        stats.put("offer_rate", rate(byStatus.get("offer"), submitted));
        stats.put("platform_enabled", platforms.size());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("profile", profileOut(user));
        out.put("stats", stats);
        out.put("status_dist", statusDist);
        out.put("by_platform", platformDist);
        out.put("by_status", byStatus);
        out.put("applications", recent);
        out.put("dispatch_enabled", false);
        out.put("dispatch_tasks", List.of());
        out.put("notice", "企业外派任务发布将在后续版本开放，当前可查看本校学生投递至本企业的意向记录。");
        return out;
    }

    @Transactional
    public Map<String, Object> updateProfile(long userId, Map<String, Object> body) {
        User user = requireEnterprise(userId);
        if (body.containsKey("company_name")) {
            String company = body.get("company_name") == null ? "" : String.valueOf(body.get("company_name")).trim();
            if (company.length() < 2 || company.length() > 60) {
                throw BizException.unprocessable("请填写 2-60 个字的企业名称");
            }
            user.setCompanyName(company);
        }
        if (body.containsKey("name")) {
            String name = body.get("name") == null ? "" : String.valueOf(body.get("name")).trim();
            if (name.length() < 2 || name.length() > 20) {
                throw BizException.unprocessable("请填写 2-20 个字的联系人姓名");
            }
            user.setName(name);
        }
        if (body.containsKey("website_url")) {
            String website = body.get("website_url") == null ? "" : String.valueOf(body.get("website_url")).trim();
            if (!website.isEmpty() && website.length() > 500) {
                throw BizException.unprocessable("官网地址长度不能超过 500 字");
            }
            user.setWebsiteUrl(website.isEmpty() ? null : website);
        }
        userMapper.updateById(user);
        return profileOut(userMapper.selectById(userId));
    }

    private User requireEnterprise(long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        if (!"ENTERPRISE".equalsIgnoreCase(user.getRole())) {
            throw BizException.forbidden("仅企业账号可访问企业工作台");
        }
        return user;
    }

    private Map<String, Object> profileOut(User user) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", user.getId());
        m.put("username", user.getUsername());
        m.put("name", user.getName());
        m.put("role", "enterprise");
        m.put("identity", "enterprise");
        m.put("phone", user.getPhone());
        m.put("avatar", user.getAvatar());
        m.put("company_name", user.getCompanyName());
        m.put("website_url", user.getWebsiteUrl());
        m.put("school_id", user.getSchoolId());
        String schoolName = null;
        if (user.getSchoolId() != null) {
            School school = schoolMapper.selectById(user.getSchoolId());
            schoolName = school == null ? null : school.getName();
        }
        m.put("school_name", schoolName);
        return m;
    }

    private static double rate(int numerator, int denominator) {
        if (denominator <= 0) {
            return 0.0;
        }
        return Math.round(numerator * 1000.0 / denominator) / 10.0;
    }
}
