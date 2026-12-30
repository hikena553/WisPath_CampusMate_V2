package com.mian02.campus.module.portfolio.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.growth.entity.Certificate;
import com.mian02.campus.module.growth.entity.StudentResume;
import com.mian02.campus.module.growth.mapper.CertificateMapper;
import com.mian02.campus.module.growth.mapper.StudentResumeMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 我的作品集业务：证书荣誉 CRUD + 管理端审核 + 简历 CRUD/设当前。
 * 对应 Python app/services/portfolio_service.py 与 api/portfolio.py 的证书/简历部分。
 */
@Service
@RequiredArgsConstructor
public class PortfolioService {

    private static final Set<String> AWARD_LEVELS =
            Set.of("school", "city", "province", "national", "international");
    private static final Set<String> CERT_STATUSES = Set.of("pending", "approved", "rejected");
    private static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter YMD_SLASH = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final CertificateMapper certificateMapper;
    private final StudentResumeMapper resumeMapper;
    private final NotificationService notificationService;
    private final UserMapper userMapper;

    // ==================== 证书荣誉 ====================

    public List<Map<String, Object>> listCertificates(int userId) {
        List<Certificate> certs = certificateMapper.selectList(new LambdaQueryWrapper<Certificate>()
                .eq(Certificate::getStudentId, userId)
                .orderByDesc(Certificate::getDate)
                .orderByDesc(Certificate::getId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Certificate c : certs) {
            out.add(certOut(c));
        }
        return out;
    }

    public Map<String, Object> createCertificate(int userId, Map<String, Object> body) {
        if (body.get("title") == null) {
            throw BizException.unprocessable("title 不能为空");
        }
        String title = str(body.get("title"));
        if (title.strip().isEmpty()) {
            throw BizException.badRequest("证书名称不能为空");
        }
        Certificate cert = new Certificate();
        cert.setStudentId(userId);
        cert.setTitle(title.strip());
        cert.setCompetitionName(strOrNull(body, "competition_name"));
        cert.setAwardLevel(parseAwardLevel(strOrNull(body, "award_level")));
        cert.setDate(parseDate(strOrNull(body, "date")));
        cert.setDescription(strOrNull(body, "description"));
        cert.setImageUrl(strOrNull(body, "image_url"));
        cert.setStatus("PENDING");  // 学生提交后由管理员审核
        certificateMapper.insert(cert);
        return certOut(certificateMapper.selectById(cert.getId()));
    }

    /** 只更新请求里出现的字段（对应 Pydantic exclude_unset），出现 null 就是显式清空。 */
    public Map<String, Object> updateCertificate(int userId, int certId, Map<String, Object> body) {
        Certificate cert = certificateMapper.selectOne(new LambdaQueryWrapper<Certificate>()
                .eq(Certificate::getId, certId)
                .eq(Certificate::getStudentId, userId));
        if (cert == null) {
            throw BizException.notFound("证书不存在");
        }
        if (body.containsKey("title") && str(body.get("title")).strip().isEmpty()) {
            throw BizException.badRequest("证书名称不能为空");
        }
        LambdaUpdateWrapper<Certificate> update = new LambdaUpdateWrapper<Certificate>()
                .eq(Certificate::getId, certId);
        boolean applied = false;
        if (body.containsKey("title")) {
            update.set(Certificate::getTitle, str(body.get("title")));
            applied = true;
        }
        if (body.containsKey("competition_name")) {
            update.set(Certificate::getCompetitionName, strOrNull(body, "competition_name"));
            applied = true;
        }
        if (body.containsKey("award_level")) {
            update.set(Certificate::getAwardLevel, parseAwardLevel(strOrNull(body, "award_level")));
            applied = true;
        }
        if (body.containsKey("date")) {
            update.set(Certificate::getDate, parseDate(strOrNull(body, "date")));
            applied = true;
        }
        if (body.containsKey("description")) {
            update.set(Certificate::getDescription, strOrNull(body, "description"));
            applied = true;
        }
        if (body.containsKey("image_url")) {
            update.set(Certificate::getImageUrl, strOrNull(body, "image_url"));
            applied = true;
        }
        if (applied) {
            certificateMapper.update(null, update);
        }
        return certOut(certificateMapper.selectById(certId));
    }

    public Map<String, Object> deleteCertificate(int userId, int certId) {
        Certificate cert = certificateMapper.selectOne(new LambdaQueryWrapper<Certificate>()
                .eq(Certificate::getId, certId)
                .eq(Certificate::getStudentId, userId));
        if (cert == null) {
            throw BizException.notFound("证书不存在");
        }
        certificateMapper.deleteById(certId);
        return Map.of("message", "deleted");
    }

    /** 管理端证书审核列表：默认全部，可按 pending/approved/rejected 过滤。 */
    public List<Map<String, Object>> listCertificatesForAdmin(String status, String keyword) {
        LambdaQueryWrapper<Certificate> query = new LambdaQueryWrapper<>();
        if (status != null && CERT_STATUSES.contains(status)) {
            query.eq(Certificate::getStatus, status.toUpperCase(Locale.ROOT));
        }
        String kw = keyword == null ? "" : keyword.strip();
        if (!kw.isEmpty()) {
            List<User> matched = userMapper.selectList(new LambdaQueryWrapper<User>()
                    .like(User::getName, kw).or().like(User::getUsername, kw));
            List<Integer> ids = new ArrayList<>();
            for (User u : matched) {
                ids.add(u.getId());
            }
            query.and(w -> {
                w.like(Certificate::getTitle, kw);
                if (!ids.isEmpty()) {
                    w.or().in(Certificate::getStudentId, ids);
                }
            });
        }
        query.orderByDesc(Certificate::getCreatedAt).orderByDesc(Certificate::getId).last("LIMIT 500");
        List<Certificate> rows = certificateMapper.selectList(query);
        List<Integer> studentIds = new ArrayList<>();
        for (Certificate cert : rows) {
            if (cert.getStudentId() != null && !studentIds.contains(cert.getStudentId())) {
                studentIds.add(cert.getStudentId());
            }
        }
        Map<Integer, User> students = new LinkedHashMap<>();
        if (!studentIds.isEmpty()) {
            for (User u : userMapper.selectBatchIds(studentIds)) {
                students.put(u.getId(), u);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Certificate cert : rows) {
            // Python 侧是 inner join users，学生已删除的证书不会出现在管理端列表里
            User student = cert.getStudentId() == null ? null : students.get(cert.getStudentId());
            if (student == null) {
                continue;
            }
            Map<String, Object> item = certOut(cert);
            item.put("student_name", student.getName());
            item.put("student_username", student.getUsername());
            item.put("college", student.getCollege());
            item.put("class_name", student.getClassName());
            item.put("ai_review", parseAiReview(cert.getAiReview()));
            out.add(item);
        }
        return out;
    }

    /** 管理员审核学生证书：approve 通过，reject 驳回；结果回推学生消息中心。 */
    public Map<String, Object> reviewCertificate(int adminId, int certId, Map<String, Object> body) {
        Certificate cert = certificateMapper.selectById(certId);
        if (cert == null) {
            throw BizException.notFound("证书不存在");
        }
        String action = str(body.get("action"));
        if (!"approve".equals(action) && !"reject".equals(action)) {
            throw BizException.badRequest("action 必须为 approve 或 reject");
        }
        boolean approved = "approve".equals(action);
        cert.setStatus(approved ? "APPROVED" : "REJECTED");
        certificateMapper.updateById(cert);

        // 审核结果回推学生：消息中心可见，点进去是作品集；通知失败不影响审核结果
        try {
            String note = str(body.get("note")).strip();
            String title = approved ? "证书审核通过" : "证书被驳回";
            String content = approved
                    ? "「" + cert.getTitle() + "」已通过审核。"
                    : "「" + cert.getTitle() + "」未通过审核。" + (note.isEmpty() ? "" : "原因：" + note);
            notificationService.sendNotification(cert.getStudentId(), title, content,
                    NotificationService.TYPE_SYSTEM, "/student/portfolio", cert.getId(), adminId,
                    NotificationService.LEVEL_NORMAL);
        } catch (Exception ignored) {
            // 通知失败不影响审核结果
        }
        return certOut(certificateMapper.selectById(certId));
    }

    // ==================== 个人简历 ====================

    public List<Map<String, Object>> listResumes(int userId) {
        List<StudentResume> rows = resumeMapper.selectList(new LambdaQueryWrapper<StudentResume>()
                .eq(StudentResume::getStudentId, userId)
                .orderByDesc(StudentResume::getCreatedAt));
        List<Map<String, Object>> out = new ArrayList<>();
        for (StudentResume r : rows) {
            out.add(resumeOut(r));
        }
        return out;
    }

    public Map<String, Object> createResume(int userId, Map<String, Object> body) {
        if (body.get("filename") == null) {
            throw BizException.unprocessable("filename 不能为空");
        }
        if (body.get("url") == null) {
            throw BizException.unprocessable("url 不能为空");
        }
        String filename = str(body.get("filename"));
        String url = str(body.get("url"));
        if (filename.strip().isEmpty() || url.strip().isEmpty()) {
            throw BizException.badRequest("简历文件名与地址不能为空");
        }
        Integer fileSize = body.get("file_size") instanceof Number n ? n.intValue() : null;
        Long existing = resumeMapper.selectCount(new LambdaQueryWrapper<StudentResume>()
                .eq(StudentResume::getStudentId, userId)
                .eq(StudentResume::getIsCurrent, 1));
        StudentResume resume = new StudentResume();
        resume.setStudentId(userId);
        resume.setFilename(filename.strip());
        resume.setUrl(url.strip());
        resume.setFileSize(fileSize);
        resume.setIsCurrent(existing != null && existing > 0 ? 0 : 1);
        resumeMapper.insert(resume);
        return resumeOut(resumeMapper.selectById(resume.getId()));
    }

    public Map<String, Object> setCurrentResume(int userId, int resumeId) {
        StudentResume resume = resumeMapper.selectOne(new LambdaQueryWrapper<StudentResume>()
                .eq(StudentResume::getId, resumeId)
                .eq(StudentResume::getStudentId, userId));
        if (resume == null) {
            throw BizException.notFound("简历不存在");
        }
        resumeMapper.update(null, new LambdaUpdateWrapper<StudentResume>()
                .eq(StudentResume::getStudentId, userId)
                .set(StudentResume::getIsCurrent, 0));
        resume.setIsCurrent(1);
        resumeMapper.updateById(resume);
        return resumeOut(resumeMapper.selectById(resumeId));
    }

    public Map<String, Object> deleteResume(int userId, int resumeId) {
        StudentResume resume = resumeMapper.selectOne(new LambdaQueryWrapper<StudentResume>()
                .eq(StudentResume::getId, resumeId)
                .eq(StudentResume::getStudentId, userId));
        if (resume == null) {
            throw BizException.notFound("简历不存在");
        }
        boolean wasCurrent = Integer.valueOf(1).equals(resume.getIsCurrent());
        resumeMapper.deleteById(resumeId);
        if (wasCurrent) {
            StudentResume newest = resumeMapper.selectOne(new LambdaQueryWrapper<StudentResume>()
                    .eq(StudentResume::getStudentId, userId)
                    .orderByDesc(StudentResume::getCreatedAt)
                    .last("LIMIT 1"));
            if (newest != null) {
                newest.setIsCurrent(1);
                resumeMapper.updateById(newest);
            }
        }
        return Map.of("message", "deleted");
    }

    // ==================== 序列化 ====================

    public Map<String, Object> certOut(Certificate c) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", c.getId());
        out.put("student_id", c.getStudentId());
        out.put("title", c.getTitle());
        out.put("competition_name", c.getCompetitionName());
        out.put("award_level", c.getAwardLevel() == null ? null : lower(c.getAwardLevel()));
        out.put("date", c.getDate() == null ? null : c.getDate().toString());
        out.put("description", c.getDescription());
        out.put("image_url", c.getImageUrl());
        out.put("status", lower(c.getStatus()));
        out.put("created_at", c.getCreatedAt());
        return out;
    }

    private Map<String, Object> resumeOut(StudentResume r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", r.getId());
        out.put("filename", r.getFilename());
        out.put("url", r.getUrl());
        out.put("file_size", r.getFileSize());
        out.put("is_current", r.getIsCurrent());
        out.put("created_at", r.getCreatedAt());
        return out;
    }

    // ==================== 解析 ====================

    /** 对应 Python _parse_ai_review：空串返回 null，JSON 解析失败也返回 null。 */
    private static Object parseAiReview(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            return new ObjectMapper().readValue(raw, Object.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static String parseAwardLevel(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String v = raw.strip().toLowerCase(Locale.ROOT);
        return AWARD_LEVELS.contains(v) ? v.toUpperCase(Locale.ROOT) : null;
    }

    private static LocalDate parseDate(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(raw, YMD);
        } catch (Exception ignored) {
            // 再试 yyyy/MM/dd
        }
        try {
            return LocalDate.parse(raw, YMD_SLASH);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    /** 显式 null 与字段缺失在 Python 里语义不同：这里保留 null。 */
    private static String strOrNull(Map<String, Object> body, String key) {
        Object v = body.get(key);
        return v == null ? null : String.valueOf(v);
    }

    private static String lower(String v) {
        return v == null ? "" : v.strip().toLowerCase(Locale.ROOT);
    }
}
