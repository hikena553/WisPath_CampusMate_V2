package com.mian02.campus.module.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.academic.entity.ClassGroup;
import com.mian02.campus.module.academic.entity.College;
import com.mian02.campus.module.academic.entity.Major;
import com.mian02.campus.module.academic.mapper.ClassGroupMapper;
import com.mian02.campus.module.academic.mapper.CollegeMapper;
import com.mian02.campus.module.academic.mapper.MajorMapper;
import com.mian02.campus.module.auth.entity.PasswordResetRequest;
import com.mian02.campus.module.auth.mapper.PasswordResetRequestMapper;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.care.mapper.CrisisSummaryMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.profile.service.ScoringService;
import com.mian02.campus.module.profile.service.StudentProfileService;
import com.mian02.campus.module.user.dto.StudentUpdateRequest;
import com.mian02.campus.module.user.entity.StudentProfileSnapshot;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 管理端学生管理（复刻 Python app/api/admin/users.py + import_export_service.py）。
 */
@Service
@RequiredArgsConstructor
public class AdminUserService {

    public static final String DEFAULT_PASSWORD = "123456";
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9]{4,20}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");
    private static final Pattern QQ_PATTERN = Pattern.compile("^[0-9]{5,12}$");

    private final UserMapper userMapper;
    private final ClassGroupMapper classGroupMapper;
    private final MajorMapper majorMapper;
    private final CollegeMapper collegeMapper;
    private final PasswordResetRequestMapper passwordResetMapper;
    private final AIDialogSummaryMapper crisisMapper;
    private final CrisisSummaryMapper crisisSummaryMapper;
    private final ScoringService scoringService;
    private final StudentProfileService profileService;
    private final NotificationService notificationService;
    private final PasswordEncoder passwordEncoder;

    // ==================== 学生列表 ====================

    public Map<String, Object> listStudents(String search, String college, String className, int page, int pageSize) {
        LambdaQueryWrapper<User> q = new LambdaQueryWrapper<User>().eq(User::getRole, "STUDENT");
        if (search != null && !search.isBlank()) {
            String s = search.trim();
            q.and(w -> w.like(User::getName, s).or().like(User::getUsername, s));
        }
        if (college != null && !college.isBlank()) {
            q.like(User::getCollege, college.trim());
        }
        if (className != null && !className.isBlank()) {
            q.eq(User::getClassName, className);
        }
        long total = userMapper.selectCount(q);
        q.orderByAsc(User::getId);
        int offset = (page - 1) * pageSize;
        List<User> rows = userMapper.selectList(q.last("LIMIT " + pageSize + " OFFSET " + offset));

        List<Map<String, Object>> items = new ArrayList<>();
        for (User s : rows) {
            items.add(toBrief(s, false));
        }
        return pageResult(items, total, page, pageSize);
    }

    public Map<String, Object> studentStats() {
        long total = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getRole, "STUDENT"));

        List<Map<String, Object>> collegeStats = new ArrayList<>();
        com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<User> cw =
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<>();
        cw.select("college", "COUNT(id) AS cnt").eq("role", "STUDENT").isNotNull("college").groupBy("college");
        for (Map<String, Object> row : userMapper.selectMaps(cw)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("college", row.get("college"));
            item.put("count", ((Number) row.get("cnt")).intValue());
            collegeStats.add(item);
        }

        List<Map<String, Object>> crisisStats = new ArrayList<>();
        int crisisTotal = 0;
        for (Map<String, Object> row : crisisSummaryMapper.countLatestByLevel()) {
            int cnt = ((Number) row.get("cnt")).intValue();
            crisisTotal += cnt;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("level", ScoringService.lower(String.valueOf(row.get("level"))));
            item.put("count", cnt);
            crisisStats.add(item);
        }
        int noCrisis = (int) total - crisisTotal;
        if (noCrisis > 0) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("level", "none");
            item.put("count", noCrisis);
            crisisStats.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("college_stats", collegeStats);
        out.put("crisis_stats", crisisStats);
        return out;
    }

    public Map<String, Object> getStudentDetail(int studentId) {
        User student = findStudent(studentId);
        if (student == null) {
            throw BizException.notFound("学生不存在");
        }
        StudentProfileSnapshot profile = profileService.getLatestProfile(studentId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", student.getId());
        out.put("username", student.getUsername());
        out.put("name", student.getName());
        out.put("college", student.getCollege());
        out.put("department", student.getDepartment());
        out.put("class_name", student.getClassName());
        out.put("class_group_id", student.getClassGroupId());
        out.put("gender", student.getGender());
        out.put("age", student.getAge());
        out.put("phone", student.getPhone());
        out.put("qq", student.getQq());
        out.put("hometown", student.getHometown());
        out.put("political_status", student.getPoliticalStatus());
        out.put("avatar", student.getAvatar());
        out.put("tutor_id", student.getTutorId());
        out.put("skills_json", profileService.parseJson(student.getSkillsJson(), null));
        out.put("score", scoringService.calcRadarScore(studentId, student));
        if (profile == null) {
            out.put("profile", null);
        } else {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("snapshot_date", String.valueOf(profile.getSnapshotDate()));
            p.put("academic_score", profile.getAcademicScore());
            p.put("psychological_risk", profile.getPsychologicalRisk());
            p.put("engagement_score", profile.getEngagementScore());
            p.put("growth_score", profile.getGrowthScore());
            p.put("overall_risk", profile.getOverallRisk());
            p.put("behavioral_patterns", profileService.parseJson(profile.getBehavioralPatterns(), Map.of()));
            p.put("key_insights", profileService.parseJson(profile.getKeyInsights(), List.of()));
            out.put("profile", p);
        }
        return out;
    }

    public Map<String, Object> setUserStatus(int userId, Boolean isActive, int adminId) {
        User target = userMapper.selectById(userId);
        if (target == null) {
            throw BizException.notFound("用户不存在");
        }
        if (target.getId() == adminId) {
            throw BizException.badRequest("不能禁用当前登录的管理员账号");
        }
        boolean active = Boolean.TRUE.equals(isActive);
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId).set(User::getIsActive, active));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", userId);
        out.put("is_active", active);
        return out;
    }

    @Transactional
    public Map<String, Object> updateStudent(int studentId, StudentUpdateRequest req) {
        User student = findStudent(studentId);
        if (student == null) {
            throw BizException.notFound("学生不存在");
        }
        boolean hasClassGroup = req.getClassGroupId() != null;
        if (hasClassGroup) {
            ClassGroup cg = classGroupMapper.selectById(req.getClassGroupId());
            if (cg == null) {
                throw BizException.notFound("班级不存在");
            }
            Major major = majorMapper.selectById(cg.getMajorId());
            College college = major == null ? null : collegeMapper.selectById(major.getCollegeId());
            student.setClassGroupId(cg.getId());
            student.setClassName(cg.getName());
            student.setMajorId(cg.getMajorId());
            student.setGrade(String.valueOf(cg.getGrade()));
            if (major != null) {
                student.setDepartment(major.getName());
            }
            if (college != null) {
                student.setCollege(college.getName());
            }
        }
        if (!hasClassGroup) {
            if (req.getCollege() != null) student.setCollege(req.getCollege());
            if (req.getDepartment() != null) student.setDepartment(req.getDepartment());
            if (req.getMajorId() != null) student.setMajorId(req.getMajorId());
            if (req.getGrade() != null) student.setGrade(req.getGrade());
            if (req.getEducation() != null) student.setEducation(req.getEducation());
            if (req.getClassName() != null) student.setClassName(req.getClassName());
        }
        if (req.getAvatar() != null) student.setAvatar(req.getAvatar());
        if (req.getGender() != null) student.setGender(req.getGender());
        if (req.getAge() != null) student.setAge(req.getAge());
        if (req.getPhone() != null) student.setPhone(req.getPhone());
        if (req.getHometown() != null) student.setHometown(req.getHometown());
        if (req.getTutorId() != null) student.setTutorId(req.getTutorId());
        userMapper.updateById(student);

        User fresh = userMapper.selectById(studentId);
        return toBrief(fresh, true);
    }

    // ==================== 企业账号（管理员维护企业官网） ====================

    /** 列出全部企业账号，供管理员维护企业名称与官网地址。 */
    public Map<String, Object> listEnterprises(String search) {
        LambdaQueryWrapper<User> q = new LambdaQueryWrapper<User>().eq(User::getRole, "ENTERPRISE");
        if (search != null && !search.isBlank()) {
            String s = search.trim();
            q.and(w -> w.like(User::getCompanyName, s).or().like(User::getName, s).or().like(User::getUsername, s));
        }
        q.orderByAsc(User::getId);
        List<User> rows = userMapper.selectList(q);
        List<Map<String, Object>> items = new ArrayList<>();
        for (User u : rows) {
            items.add(enterpriseBrief(u));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        return out;
    }

    /** 管理员更新企业名称 / 官网地址；仅允许操作企业账号。 */
    public Map<String, Object> updateEnterprise(int enterpriseId, String companyName, String websiteUrl) {
        User ent = userMapper.selectById(enterpriseId);
        if (ent == null || !"ENTERPRISE".equals(ent.getRole())) {
            throw BizException.notFound("企业账号不存在");
        }
        if (companyName != null) {
            String c = companyName.trim();
            if (c.length() < 2 || c.length() > 60) {
                throw BizException.unprocessable("企业名称长度需 2-60 字");
            }
            ent.setCompanyName(c);
        }
        if (websiteUrl != null) {
            String w = websiteUrl.trim();
            if (!w.isEmpty() && w.length() > 500) {
                throw BizException.unprocessable("官网地址长度不能超过 500 字");
            }
            ent.setWebsiteUrl(w.isEmpty() ? null : w);
        }
        userMapper.updateById(ent);
        return enterpriseBrief(userMapper.selectById(enterpriseId));
    }

    private Map<String, Object> enterpriseBrief(User u) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", u.getId());
        item.put("username", u.getUsername());
        item.put("name", u.getName());
        item.put("company_name", u.getCompanyName());
        item.put("website_url", u.getWebsiteUrl());
        item.put("phone", u.getPhone());
        item.put("is_active", !Boolean.FALSE.equals(u.getIsActive()));
        return item;
    }

    // ==================== 密码重置 ====================

    @Transactional
    public Map<String, Object> resetPassword(int userId, int adminId) {
        User target = userMapper.selectById(userId);
        if (target == null) {
            throw BizException.notFound("用户不存在");
        }
        List<PasswordResetRequest> pendingRequests = passwordResetMapper.selectList(
                new LambdaQueryWrapper<PasswordResetRequest>()
                        .eq(PasswordResetRequest::getUserId, userId)
                        .eq(PasswordResetRequest::getStatus, "PENDING")
                        .orderByDesc(PasswordResetRequest::getCreatedAt));
        PasswordResetRequest pending = pendingRequests.isEmpty() ? null : pendingRequests.get(0);
        String newPassword = pending != null ? DEFAULT_PASSWORD : generateRandomPassword(10);

        target.setPasswordHash(passwordEncoder.encode(newPassword));
        target.setPasswordChanged(false);
        userMapper.updateById(target);

        if (pending != null) {
            LocalDateTime handledAt = LocalDateTime.now(ZoneOffset.UTC);
            for (PasswordResetRequest item : pendingRequests) {
                item.setStatus("RESET");
                item.setHandledBy(adminId);
                item.setHandledAt(handledAt);
                passwordResetMapper.updateById(item);
            }
            notificationService.sendNotification(
                    target.getId(), "密码已重置",
                    "管理员已通过你的密码重置申请，账号密码已恢复为初始密码 " + newPassword + "，请登录后立即修改。",
                    NotificationService.TYPE_SYSTEM, "/login", pending.getId(), adminId,
                    NotificationService.LEVEL_IMPORTANT);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已重置 " + target.getName() + " 的密码");
        out.put("initial_password", newPassword);
        out.put("hint", "初始密码仅在本次响应中返回，请管理员线下转交，用户首次登录后强制修改");
        return out;
    }

    static String generateRandomPassword(int length) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        java.security.SecureRandom random = new java.security.SecureRandom();
        int len = Math.max(8, length);
        while (true) {
            StringBuilder sb = new StringBuilder();
            boolean hasAlpha = false;
            boolean hasDigit = false;
            for (int i = 0; i < len; i++) {
                char c = alphabet.charAt(random.nextInt(alphabet.length()));
                sb.append(c);
                if (Character.isLetter(c)) hasAlpha = true;
                if (Character.isDigit(c)) hasDigit = true;
            }
            if (hasAlpha && hasDigit) {
                return sb.toString();
            }
        }
    }

    // ==================== Excel 导入导出 ====================

    public byte[] exportStudents() {
        List<User> users = userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT").orderByAsc(User::getId));
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet ws = wb.createSheet("用户数据");
            String[] headers = {"学号", "姓名", "学院", "班级", "性别", "年龄", "联系电话", "籍贯", "QQ"};
            Row hr = ws.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                hr.createCell(i).setCellValue(headers[i]);
            }
            int rowIdx = 1;
            for (User u : users) {
                Row row = ws.createRow(rowIdx++);
                row.createCell(0).setCellValue(nullToEmpty(u.getUsername()));
                row.createCell(1).setCellValue(nullToEmpty(u.getName()));
                row.createCell(2).setCellValue(nullToEmpty(u.getCollege()));
                row.createCell(3).setCellValue(nullToEmpty(u.getClassName()));
                row.createCell(4).setCellValue(nullToEmpty(u.getGender()));
                if (u.getAge() != null) {
                    row.createCell(5).setCellValue(u.getAge());
                } else {
                    row.createCell(5).setCellValue("");
                }
                row.createCell(6).setCellValue(nullToEmpty(u.getPhone()));
                row.createCell(7).setCellValue(nullToEmpty(u.getHometown()));
                row.createCell(8).setCellValue(nullToEmpty(u.getQq()));
            }
            wb.write(bos);
            return bos.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("导出学生数据失败", e);
        }
    }

    @Transactional
    public Map<String, Object> importStudents(byte[] content) {
        List<String> errors = new ArrayList<>();
        int created = 0;
        int skipped = 0;
        int total = 0;
        Set<String> existingUsernames = new HashSet<>();
        for (User u : userMapper.selectList(new LambdaQueryWrapper<User>()
                .select(User::getUsername).eq(User::getRole, "STUDENT"))) {
            existingUsernames.add(u.getUsername());
        }
        Set<String> fileSeen = new HashSet<>();
        Map<String, ClassGroup> classByName = new HashMap<>();
        Map<String, ClassGroup> classByCollegeName = new HashMap<>();
        for (ClassGroup cg : classGroupMapper.selectList(null)) {
            Major major = majorMapper.selectById(cg.getMajorId());
            College college = major == null ? null : collegeMapperSelectId(major.getCollegeId());
            if (major == null || college == null) {
                continue;
            }
            classByCollegeName.put(college.getName() + "||" + cg.getName(), cg);
            classByName.putIfAbsent(cg.getName(), cg);
        }

        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(content))) {
            Sheet ws = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();
            int lastRow = ws.getLastRowNum();
            total = Math.max(0, lastRow); // 除表头外的行数
            for (int r = 1; r <= lastRow; r++) {
                Row row = ws.getRow(r);
                if (row == null) {
                    continue;
                }
                int rowNum = r + 1;
                try {
                    String username = cellText(row.getCell(0), fmt);
                    String name = cellText(row.getCell(1), fmt);
                    String college = cellText(row.getCell(2), fmt);
                    String className = cellText(row.getCell(3), fmt);
                    String gender = cellText(row.getCell(4), fmt);
                    String ageRaw = cellText(row.getCell(5), fmt);
                    String phone = cellText(row.getCell(6), fmt);
                    String hometown = cellText(row.getCell(7), fmt);
                    String qq = cellText(row.getCell(8), fmt);
                    String initialPassword = cellText(row.getCell(9), fmt);

                    if (username == null && name == null) {
                        errors.add("第" + rowNum + "行: 数据不完整（至少需要学号和姓名）");
                        continue;
                    }
                    if (username == null || username.isEmpty()) {
                        errors.add("第" + rowNum + "行: 学号/工号不能为空");
                        continue;
                    }
                    if (!USERNAME_PATTERN.matcher(username).matches()) {
                        errors.add("第" + rowNum + "行: 学号/工号格式无效: '" + username + "'（应为4-20位字母或数字）");
                        continue;
                    }
                    if (name == null || name.isEmpty()) {
                        errors.add("第" + rowNum + "行: 姓名不能为空");
                        continue;
                    }
                    if (name.length() > 50) {
                        errors.add("第" + rowNum + "行: 姓名过长: '" + name + "'（最多50个字符）");
                        continue;
                    }
                    if (phone != null && !PHONE_PATTERN.matcher(phone).matches()) {
                        errors.add("第" + rowNum + "行: 手机号格式无效: '" + phone + "'（应为11位有效手机号）");
                        continue;
                    }
                    if (qq != null && !QQ_PATTERN.matcher(qq).matches()) {
                        errors.add("第" + rowNum + "行: QQ 号格式无效: '" + qq + "'（应为5-12位数字）");
                        continue;
                    }
                    if (initialPassword != null && initialPassword.length() < 6) {
                        errors.add("第" + rowNum + "行: 初始密码至少 6 位");
                        continue;
                    }
                    Integer age = null;
                    if (ageRaw != null && !ageRaw.isEmpty()) {
                        try {
                            age = (int) Double.parseDouble(ageRaw);
                        } catch (NumberFormatException ex) {
                            errors.add("第" + rowNum + "行: 年龄格式无效: '" + ageRaw + "'");
                            continue;
                        }
                        if (age < 1 || age > 150) {
                            errors.add("第" + rowNum + "行: 年龄超出合理范围: " + age + "（应为1-150）");
                            continue;
                        }
                    }
                    if (existingUsernames.contains(username)) {
                        skipped++;
                        continue;
                    }
                    if (fileSeen.contains(username)) {
                        errors.add("第" + rowNum + "行: 文件内重复学号/工号 '" + username + "'，已跳过");
                        continue;
                    }
                    name = name.replaceAll("\\s+", "");
                    if (gender != null && !gender.isEmpty() && !"男".equals(gender) && !"女".equals(gender)) {
                        errors.add("第" + rowNum + "行: 性别值无效: '" + gender + "'（应为'男'或'女'）");
                        continue;
                    }
                    fileSeen.add(username);

                    User user = new User();
                    user.setUsername(username);
                    user.setPasswordHash(passwordEncoder.encode(
                            (initialPassword == null || initialPassword.isEmpty()) ? DEFAULT_PASSWORD : initialPassword));
                    user.setName(name);
                    user.setRole("STUDENT");
                    user.setCollege(college);
                    user.setGender(gender);
                    user.setAge(age);
                    user.setPhone(phone);
                    user.setQq(qq);
                    user.setHometown(hometown);
                    user.setClassName(className);
                    user.setIsActive(true);
                    user.setPasswordChanged(false);
                    if (className != null && !className.isEmpty()) {
                        ClassGroup matched = classByCollegeName.getOrDefault(
                                (college == null ? "" : college) + "||" + className, classByName.get(className));
                        if (matched != null) {
                            Major major = majorMapper.selectById(matched.getMajorId());
                            College col = major == null ? null : collegeMapperSelectId(major.getCollegeId());
                            user.setClassGroupId(matched.getId());
                            user.setMajorId(matched.getMajorId());
                            if (major != null) {
                                user.setDepartment(major.getName());
                            }
                            user.setGrade(String.valueOf(matched.getGrade()));
                            if (col != null) {
                                user.setCollege(col.getName());
                            }
                        } else {
                            errors.add("第" + rowNum + "行: 班级「" + className + "」未匹配到组织架构，已保留班级名，请后续手动关联");
                        }
                    }
                    userMapper.insert(user);
                    existingUsernames.add(username);
                    created++;
                } catch (Exception ex) {
                    errors.add("第" + rowNum + "行: 处理异常 - " + ex.getMessage());
                }
            }
        } catch (Exception e) {
            throw BizException.badRequest("Excel 文件解析失败: " + e.getMessage());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("created", created);
        out.put("skipped", skipped);
        out.put("errors", errors);
        return out;
    }

    // ==================== 内部工具 ====================

    private College collegeMapperSelectId(Integer id) {
        return id == null ? null : collegeMapper.selectById(id);
    }

    private User findStudent(int studentId) {
        return userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getId, studentId).eq(User::getRole, "STUDENT"));
    }

    private Map<String, Object> toBrief(User s, boolean includeClassGroup) {
        double score = scoringService.calcRadarScore(s.getId(), s);
        AIDialogSummary latestCrisis = crisisMapper.selectOne(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getStudentId, s.getId())
                .orderByDesc(AIDialogSummary::getCreatedAt).last("LIMIT 1"));
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", s.getId());
        item.put("username", s.getUsername());
        item.put("name", s.getName());
        item.put("college", s.getCollege());
        item.put("department", s.getDepartment());
        item.put("major_id", s.getMajorId());
        item.put("grade", s.getGrade());
        item.put("education", s.getEducation());
        item.put("class_name", s.getClassName());
        // StudentBriefOut 始终带 class_group_id：列表接口恒为 null，更新接口返回真实值
        item.put("class_group_id", includeClassGroup ? s.getClassGroupId() : null);
        item.put("avatar", s.getAvatar());
        item.put("score", score);
        item.put("crisis_level", latestCrisis == null ? null : ScoringService.lower(latestCrisis.getLevel()));
        item.put("is_active", !Boolean.FALSE.equals(s.getIsActive()));
        item.put("last_active_at", s.getLastActiveAt());
        return item;
    }

    private static Map<String, Object> pageResult(List<Map<String, Object>> items, long total, int page, int pageSize) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("total_pages", (total + pageSize - 1) / pageSize);
        return out;
    }

    private static String cellText(Cell cell, DataFormatter fmt) {
        if (cell == null) {
            return null;
        }
        if (cell.getCellType() == CellType.NUMERIC) {
            double v = cell.getNumericCellValue();
            if (v == Math.rint(v)) {
                return String.valueOf((long) v);
            }
        }
        String text = fmt.formatCellValue(cell).trim();
        return text.isEmpty() ? null : text;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
