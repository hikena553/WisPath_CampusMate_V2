package com.mian02.campus.module.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.constant.AuthConstants;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.redis.CaptchaStore;
import com.mian02.campus.infra.redis.LoginRateLimiter;
import com.mian02.campus.infra.security.AuthCookieService;
import com.mian02.campus.infra.security.ExternalProperties;
import com.mian02.campus.infra.security.JwtTokenProvider;
import com.mian02.campus.module.academic.entity.ClassGroup;
import com.mian02.campus.module.academic.entity.College;
import com.mian02.campus.module.academic.entity.Major;
import com.mian02.campus.module.academic.mapper.ClassGroupMapper;
import com.mian02.campus.module.academic.mapper.CollegeMapper;
import com.mian02.campus.module.academic.mapper.MajorMapper;
import com.mian02.campus.module.auth.dto.ChangePasswordRequest;
import com.mian02.campus.module.auth.dto.ForgotPasswordRequest;
import com.mian02.campus.module.auth.dto.LoginResponse;
import com.mian02.campus.module.auth.dto.PhoneBindRequest;
import com.mian02.campus.module.auth.dto.PhoneLoginRequest;
import com.mian02.campus.module.auth.dto.ProfileUpdateRequest;
import com.mian02.campus.module.auth.dto.QuickCredentialResponse;
import com.mian02.campus.module.auth.dto.RegisterPhoneVerifyRequest;
import com.mian02.campus.module.auth.dto.RegisterRequest;
import com.mian02.campus.module.auth.dto.RegisterSmsRequest;
import com.mian02.campus.module.auth.dto.SmsCodeRequest;
import com.mian02.campus.module.auth.dto.UserInfo;
import com.mian02.campus.module.auth.entity.PasswordResetRequest;
import com.mian02.campus.module.auth.entity.SmsLog;
import com.mian02.campus.module.auth.mapper.PasswordResetRequestMapper;
import com.mian02.campus.module.auth.mapper.SmsLogMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.plan.entity.GrowthGoal;
import com.mian02.campus.module.plan.mapper.GrowthGoalMapper;
import com.mian02.campus.module.profile.service.StudentProfileService;
import com.mian02.campus.module.school.entity.School;
import com.mian02.campus.module.school.mapper.SchoolMapper;
import com.mian02.campus.module.school.service.SchoolService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 认证扩展流程（1:1 复刻 Python app/api/auth.py 的其余端点）：
 * 资料更新 / 改密 / 短信验证码登录与绑定 / QQ 互联 / 自助注册 / 忘记密码 / teachers。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthFlowService {

    private static final Pattern PHONE_RE = Pattern.compile("1[3-9]\\d{9}");
    private static final Pattern STUDENT_NO_RE = Pattern.compile("[0-9]{5,15}");
    private static final Pattern PASSWORD_RE = Pattern.compile("^(?=.*[A-Za-z])(?=.*[0-9])[\\x21-\\x7e]{8,20}$");
    private static final Pattern QQ_RE = Pattern.compile("[0-9]{5,12}");
    /** 阶段三：学历枚举（兼容历史自由文本，注册时强校验） */
    private static final List<String> ALLOWED_EDUCATIONS = List.of("研究生", "本科", "专科");
    private static final int PASSWORD_RESET_ETA_HOURS = 2;
    private static final String PASSWORD_RESET_INITIAL_PASSWORD = "123456";

    private final UserMapper userMapper;
    private final SchoolMapper schoolMapper;
    private final CollegeMapper collegeMapper;
    private final MajorMapper majorMapper;
    private final ClassGroupMapper classGroupMapper;
    private final PasswordResetRequestMapper resetMapper;
    private final SmsLogMapper smsLogMapper;
    private final GrowthGoalMapper growthGoalMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;
    private final AuthCookieService cookieService;
    private final LoginRateLimiter loginRateLimiter;
    private final CaptchaStore captchaStore;
    private final SmsService smsService;
    private final QqOAuthService qqOAuthService;
    private final UserInfoAssembler assembler;
    private final ExternalProperties external;
    private final NotificationService notificationService;
    private final StudentProfileService profileService;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    // ==================== 资料 / 改密 ====================

    public UserInfo updateProfile(long userId, ProfileUpdateRequest data) {
        User user = requireUser(userId);
        if (data.getQq() != null && !data.getQq().isBlank()
                && !QQ_RE.matcher(data.getQq().trim()).matches()) {
            throw BizException.badRequest("QQ 号格式不正确");
        }
        if (data.getName() != null) {
            String name = data.getName().trim();
            if (name.isEmpty() || name.length() > 30) {
                throw BizException.badRequest("姓名不能为空且不超过 30 个字符");
            }
            user.setName(name);
        }
        if (data.isTutorIdPresent() && data.getTutorId() != null) {
            User tutor = userMapper.selectById(data.getTutorId());
            if (tutor == null || !"ADMIN".equals(tutor.getRole())) {
                throw BizException.badRequest("所选管理员不存在");
            }
            user.setTutorId(tutor.getId());
        }
        if (data.getMajorId() != null) {
            Major major = majorMapper.selectById(data.getMajorId());
            if (major == null) {
                throw BizException.badRequest("所选专业不存在");
            }
            user.setMajorId(major.getId());
            user.setDepartment(major.getName());
        }
        if (data.getAvatar() != null) user.setAvatar(data.getAvatar());
        if (data.getGender() != null) user.setGender(data.getGender());
        if (data.getPoliticalStatus() != null) user.setPoliticalStatus(data.getPoliticalStatus());
        if (data.getTitle() != null) user.setTitle(data.getTitle());
        if (data.getHometown() != null) user.setHometown(data.getHometown());
        if (data.getPhone() != null) user.setPhone(data.getPhone());
        if (data.getQq() != null) user.setQq(data.getQq().trim());
        if (data.getDepartment() != null) user.setDepartment(data.getDepartment());
        if (data.getGrade() != null) user.setGrade(data.getGrade());
        if (data.getEducation() != null) user.setEducation(data.getEducation());
        if (data.getClassName() != null) user.setClassName(data.getClassName());
        if (data.getAge() != null) user.setAge(data.getAge());
        if (data.getSignature() != null) user.setSignature(data.getSignature());
        userMapper.updateById(user);
        if (data.isTutorIdPresent() && data.getTutorId() == null) {
            // updateById 默认忽略 null 字段，清空「管理员」需显式 set null
            userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getId, userId)
                    .set(User::getTutorId, null));
        }
        return assembler.toUserInfo(userMapper.selectById(userId));
    }

    public Map<String, Object> changePassword(long userId, ChangePasswordRequest data) {
        verifyCaptcha(data.getCaptchaId(), data.getCaptchaCode());
        User user = requireUser(userId);
        if (!passwordEncoder.matches(data.getOldPassword() == null ? "" : data.getOldPassword(), user.getPasswordHash())) {
            throw BizException.badRequest("旧密码错误");
        }
        String newPassword = data.getNewPassword() == null ? "" : data.getNewPassword();
        if (newPassword.length() < 8) {
            throw BizException.badRequest("新密码至少 8 位");
        }
        if (!newPassword.matches(".*[A-Za-z].*") || !newPassword.matches(".*\\d.*")) {
            throw BizException.badRequest("新密码必须同时包含字母和数字");
        }
        if (newPassword.equals(data.getOldPassword())) {
            throw BizException.badRequest("新密码不能与旧密码相同");
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setPasswordChanged(true);
        userMapper.updateById(user);
        return Map.of("message", "密码修改成功");
    }

    // ==================== 短信验证码登录 / 绑定 ====================

    public Map<String, Object> sendSms(SmsCodeRequest req, Long currentUserId, String clientIp) {
        loginRateLimiter.checkLogin(clientIp);
        String phone = requirePhone(req.getPhone());
        String purpose = ("login".equals(req.getPurpose()) || "bind".equals(req.getPurpose())) ? req.getPurpose() : "login";

        if ("login".equals(purpose)) {
            User target = phoneUser(phone);
            assertLoginAllowed(target);
        } else {
            if (currentUserId == null) {
                throw BizException.unauthorized("请先登录后再绑定手机号");
            }
            User other = userMapper.selectOne(new LambdaQueryWrapper<User>()
                    .eq(User::getPhone, phone).ne(User::getId, currentUserId).last("LIMIT 1"));
            if (other != null) {
                throw BizException.conflict("该手机号已被其他账号绑定");
            }
        }

        SmsService.IssuedCode issued;
        try {
            issued = smsService.issueCode(phone, purpose);
        } catch (BizException e) {
            if (e.getStatus() == 502) {
                recordSmsLog(currentUserId == null ? null : currentUserId.intValue(), phone,
                        smsService.providerName(), "failed");
            }
            throw e;
        }
        recordSmsLog(currentUserId == null ? null : currentUserId.intValue(), phone, issued.provider(),
                issued.debugCode() != null ? "skipped" : "sent");
        return smsIssuedMap(issued);
    }

    public LoginResponse phoneLogin(PhoneLoginRequest req, String clientIp, HttpServletResponse response) {
        loginRateLimiter.checkLogin(clientIp);
        String phone = requirePhone(req.getPhone());
        smsService.verifyCode(phone, "login", req.getCode());
        User user = phoneUser(phone);
        assertLoginAllowed(user);
        return issueLoginResponse(user, response);
    }

    public UserInfo bindPhone(long userId, PhoneBindRequest req) {
        User user = requireUser(userId);
        String phone = requirePhone(req.getPhone());
        smsService.verifyCode(phone, "bind", req.getCode());
        User other = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getPhone, phone).ne(User::getId, user.getId()).last("LIMIT 1"));
        if (other != null) {
            throw BizException.conflict("该手机号已被其他账号绑定");
        }
        user.setPhone(phone);
        userMapper.updateById(user);
        return assembler.toUserInfo(userMapper.selectById(userId));
    }

    // ==================== QQ 互联 ====================

    public Map<String, Object> qqAuthorize(String mode, Long userId, HttpServletRequest request) {
        if (!qqOAuthService.isConfigured()) {
            throw new BizException(503, "QQ 互联未配置：请在 .env 填写 QQ_APP_ID / QQ_APP_KEY / QQ_REDIRECT_URI");
        }
        String m = mode == null ? "login" : mode;
        if (!m.equals("login") && !m.equals("bind") && !m.equals("register")) {
            throw BizException.badRequest("不支持的授权类型");
        }
        if (m.equals("bind") && userId == null) {
            throw BizException.unauthorized("请先登录后再绑定 QQ");
        }
        return Map.of("url", qqOAuthService.buildAuthorizeUrl(m, qqRedirectUri(request), userId));
    }

    public String qqCallback(String code, String state, String error, HttpServletRequest request) {
        String base = frontendBase();
        if (error != null && !error.isEmpty()) {
            return base + "/qq-callback?error=" + error;
        }
        if (!qqOAuthService.isConfigured()) {
            return base + "/qq-callback?error=not_configured";
        }
        Claims payload = qqOAuthService.decodeState(state);
        if (payload == null || code == null || code.isBlank()) {
            return base + "/qq-callback?error=state_invalid";
        }
        String mode = payload.get("mode", String.class);
        String accessToken;
        String openid;
        try {
            String[] exchanged = qqOAuthService.exchangeCode(code, qqRedirectUri(request));
            accessToken = exchanged[0];
            openid = exchanged[1];
        } catch (Exception e) {
            log.warn("[QQ] code 换 token 失败: {}", e.getMessage());
            return base + "/qq-callback?error=exchange_failed";
        }

        if ("register".equals(mode)) {
            if (userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getQqOpenid, openid)) > 0) {
                return base + "/register?error=qq_occupied";
            }
            String nickname = qqOAuthService.fetchNickname(accessToken, openid);
            String ticket = qqOAuthService.createRegisterTicket(openid, nickname);
            return base + "/register?qq_ticket=" + ticket + "&qq_nickname="
                    + URLEncoder.encode(nickname == null ? "" : nickname, StandardCharsets.UTF_8);
        }

        if ("bind".equals(mode)) {
            Object uidObj = payload.get("uid");
            User user = null;
            if (uidObj != null) {
                try {
                    user = userMapper.selectById(Long.parseLong(String.valueOf(uidObj)));
                } catch (Exception ignored) {
                }
            }
            if (user == null) {
                return base + "/qq-callback?error=state_invalid";
            }
            User occupied = userMapper.selectOne(new LambdaQueryWrapper<User>()
                    .eq(User::getQqOpenid, openid).ne(User::getId, user.getId()).last("LIMIT 1"));
            if (occupied != null) {
                return base + "/qq-callback?error=qq_occupied";
            }
            user.setQqOpenid(openid);
            String nickname = qqOAuthService.fetchNickname(accessToken, openid);
            if (nickname != null) {
                user.setQqNickname(nickname);
            }
            userMapper.updateById(user);
            return base + "/qq-callback?bind=ok";
        }

        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getQqOpenid, openid).last("LIMIT 1"));
        if (user == null) {
            return base + "/qq-callback?error=unbound";
        }
        String role = lower(user.getRole());
        if ("media".equals(role) || "admin".equals(role)) {
            return base + "/qq-callback?error=forbidden";
        }
        String ticket = qqOAuthService.createLoginTicket(user.getId(), user.getPasswordHash());
        return base + "/qq-callback?ticket=" + ticket;
    }

    public LoginResponse qqExchange(String ticket, HttpServletResponse response) {
        Claims payload = qqOAuthService.decodeLoginTicket(ticket);
        if (payload == null) {
            throw BizException.unauthorized("QQ 登录信息已失效，请重新登录");
        }
        User user = null;
        try {
            user = userMapper.selectById(Long.parseLong(payload.getSubject()));
        } catch (Exception ignored) {
        }
        if (user == null || !Objects.equals(payload.get("ph", String.class), prefix8(user.getPasswordHash()))) {
            throw BizException.unauthorized("QQ 登录信息已失效，请重新登录");
        }
        if (user.getQqOpenid() == null || user.getQqOpenid().isEmpty()) {
            throw BizException.unauthorized("该 QQ 尚未绑定校园账号");
        }
        assertLoginAllowed(user);
        return issueLoginResponse(user, response);
    }

    public UserInfo unbindQq(long userId) {
        User user = requireUser(userId);
        user.setQqOpenid(null);
        user.setQqNickname(null);
        userMapper.updateById(user);
        return assembler.toUserInfo(userMapper.selectById(userId));
    }

    // ==================== 自助注册 ====================

    public Map<String, Object> registerOptions() {
        List<Map<String, Object>> colleges = new ArrayList<>();
        for (College c : collegeMapper.selectList(new LambdaQueryWrapper<College>().orderByAsc(College::getName))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("name", c.getName());
            colleges.add(m);
        }
        List<Map<String, Object>> majors = new ArrayList<>();
        for (Major major : majorMapper.selectList(new LambdaQueryWrapper<Major>().orderByAsc(Major::getName))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", major.getId());
            m.put("college_id", major.getCollegeId());
            m.put("name", major.getName());
            majors.add(m);
        }
        List<Map<String, Object>> classes = new ArrayList<>();
        for (ClassGroup cg : classGroupMapper.selectList(new LambdaQueryWrapper<ClassGroup>().orderByAsc(ClassGroup::getName))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", cg.getId());
            m.put("major_id", cg.getMajorId());
            m.put("name", cg.getName());
            m.put("grade", cg.getGrade());
            classes.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("colleges", colleges);
        out.put("majors", majors);
        out.put("classes", classes);
        out.put("tutors", List.of());
        // 阶段三：学校选择、学历枚举与注册身份
        List<Map<String, Object>> schools = new ArrayList<>();
        for (School s : schoolMapper.selectList(new LambdaQueryWrapper<School>()
                .eq(School::getStatus, "active")
                .orderByAsc(School::getSortOrder).orderByAsc(School::getId))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", s.getId());
            m.put("name", s.getName());
            m.put("code", s.getCode());
            m.put("province", s.getProvince());
            m.put("city", s.getCity());
            m.put("has_org", SchoolService.ORG_SCHOOL_CODE.equalsIgnoreCase(s.getCode()));
            schools.add(m);
        }
        out.put("schools", schools);
        out.put("educations", ALLOWED_EDUCATIONS);
        out.put("roles", List.of(
                Map.of("value", "student", "label", "学生"),
                Map.of("value", "external", "label", "校外人员"),
                Map.of("value", "enterprise", "label", "企业")));
        return out;
    }

    public Map<String, Object> sendRegisterSms(RegisterSmsRequest req, String clientIp) {
        loginRateLimiter.checkLogin(clientIp);
        String phone = requirePhone(req.getPhone());
        verifyCaptcha(req.getCaptchaId(), req.getCaptchaCode());
        if (userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getPhone, phone)) > 0) {
            throw BizException.conflict("该手机号已绑定校园账号，请直接登录");
        }
        SmsService.IssuedCode issued;
        try {
            issued = smsService.issueCode(phone, "register");
        } catch (BizException e) {
            if (e.getStatus() == 502) {
                recordSmsLog(null, phone, smsService.providerName(), "failed");
            }
            throw e;
        }
        recordSmsLog(null, phone, issued.provider(), issued.debugCode() != null ? "skipped" : "sent");
        return smsIssuedMap(issued);
    }

    public Map<String, Object> verifyRegisterPhone(RegisterPhoneVerifyRequest req) {
        String phone = requirePhone(req.getPhone());
        smsService.verifyCode(phone, "register", req.getCode());
        if (userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getPhone, phone)) > 0) {
            throw BizException.conflict("该手机号已绑定校园账号，请直接登录");
        }
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("purpose", "reg_phone_ticket");
        claims.put("phone", phone);
        String ticket = tokenProvider.createCustomToken(claims, 15 * 60);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("phone", phone);
        out.put("phone_ticket", ticket);
        return out;
    }

    public LoginResponse register(RegisterRequest req, String clientIp, HttpServletResponse response) {
        loginRateLimiter.checkLogin(clientIp);
        String roleKey = (req.getRole() == null ? "student" : req.getRole().trim().toLowerCase(Locale.ROOT));
        if (!"student".equals(roleKey) && !"external".equals(roleKey) && !"enterprise".equals(roleKey)) {
            throw BizException.badRequest("仅支持学生、校外人员或企业注册");
        }
        boolean inCampus = "student".equals(roleKey);
        boolean external = "external".equals(roleKey);
        boolean enterprise = "enterprise".equals(roleKey);
        String studentNo = req.getStudentNo() == null ? "" : req.getStudentNo().trim();
        if (inCampus) {
            if (!STUDENT_NO_RE.matcher(studentNo).matches()) {
                throw BizException.badRequest("学号必须为 5-15 位数字");
            }
            if (userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getUsername, studentNo)) > 0) {
                throw BizException.conflict("该学号已存在，请直接登录");
            }
        }
        if (!PASSWORD_RE.matcher(req.getPassword() == null ? "" : req.getPassword()).matches()) {
            throw BizException.badRequest("密码需为 8-20 位，且同时包含字母和数字");
        }
        String name = req.getName() == null ? "" : req.getName().trim();
        if (name.length() < 2 || name.length() > 20) {
            throw BizException.badRequest("请填写 2-20 个字的真实姓名");
        }

        // ---------- 阶段三：学校维度 / 学历枚举 / 企业名称 ----------
        School school = null;
        if (inCampus) {
            Integer schoolId = req.getSchoolId();
            if (schoolId == null || schoolId <= 0) {
                school = schoolMapper.selectOne(new LambdaQueryWrapper<School>()
                        .eq(School::getCode, SchoolService.ORG_SCHOOL_CODE).last("LIMIT 1"));
            } else {
                school = schoolMapper.selectById(schoolId);
            }
            if (school == null) {
                throw BizException.badRequest("所选学校不存在");
            }
            if (!"active".equalsIgnoreCase(school.getStatus())) {
                throw BizException.badRequest("所选学校已停用");
            }
        }
        String edu = req.getEducation() == null ? "" : req.getEducation().trim();
        if (!enterprise) {
            if (edu.isEmpty()) {
                edu = "本科";
            }
            if (!ALLOWED_EDUCATIONS.contains(edu)) {
                throw BizException.badRequest("学历仅支持 专科 / 本科 / 研究生");
            }
        } else {
            edu = null;
        }
        String companyName = req.getCompanyName() == null ? "" : req.getCompanyName().trim();
        if (enterprise && (companyName.length() < 2 || companyName.length() > 60)) {
            throw BizException.badRequest("请填写 2-60 个字的企业名称");
        }

        boolean needOrg = inCampus && school != null
                && SchoolService.ORG_SCHOOL_CODE.equalsIgnoreCase(school.getCode());
        College college = null;
        Major major = null;
        ClassGroup classGroup = null;
        if (needOrg) {
            college = req.getCollegeId() == null ? null : collegeMapper.selectById(req.getCollegeId());
            if (college == null) {
                throw BizException.badRequest("所选学院不存在");
            }
            major = req.getMajorId() == null ? null : majorMapper.selectById(req.getMajorId());
            if (major == null || !Objects.equals(major.getCollegeId(), college.getId())) {
                throw BizException.badRequest("所选专业不属于该学院");
            }
            if (req.getClassGroupId() != null && req.getClassGroupId() != 0) {
                classGroup = classGroupMapper.selectById(req.getClassGroupId());
                if (classGroup == null || !Objects.equals(classGroup.getMajorId(), major.getId())) {
                    throw BizException.badRequest("所选班级不属于该专业");
                }
            } else {
                Matcher m = Pattern.compile("(\\d{4})").matcher(req.getGrade() == null ? "" : req.getGrade());
                if (m.find()) {
                    List<ClassGroup> candidates = classGroupMapper.selectList(new LambdaQueryWrapper<ClassGroup>()
                            .eq(ClassGroup::getMajorId, major.getId())
                            .eq(ClassGroup::getGrade, Integer.parseInt(m.group(1))).last("LIMIT 2"));
                    if (candidates.size() == 1) {
                        classGroup = candidates.get(0);
                    }
                }
            }
        } else if (inCampus && req.getCollegeId() != null && req.getCollegeId() > 0
                && req.getMajorId() != null && req.getMajorId() > 0) {
            // 非本校但有院系信息的学校：填写了就校验，不填不强制
            college = collegeMapper.selectById(req.getCollegeId());
            major = majorMapper.selectById(req.getMajorId());
            if (college == null || major == null || !Objects.equals(major.getCollegeId(), college.getId())) {
                throw BizException.badRequest("所选学院或专业不存在");
            }
        }

        String verifiedPhone;
        if (req.getPhoneTicket() != null && !req.getPhoneTicket().isBlank()) {
            Claims ticketPayload = tokenProvider.parseWithPurpose(req.getPhoneTicket(), "reg_phone_ticket");
            if (ticketPayload == null) {
                throw BizException.badRequest("手机号验证已失效，请重新验证");
            }
            String ticketPhone = ticketPayload.get("phone", String.class);
            if (req.getPhone() != null && !req.getPhone().isBlank()
                    && !normalizePhone(req.getPhone()).equals(ticketPhone)) {
                throw BizException.badRequest("手机号与验证凭证不一致");
            }
            verifiedPhone = ticketPhone;
        } else {
            verifiedPhone = requirePhone(req.getPhone());
        }

        String qqOpenid = null;
        String qqNickname = null;
        if (req.getQqTicket() != null && !req.getQqTicket().isBlank()) {
            Claims qqPayload = qqOAuthService.decodeRegisterTicket(req.getQqTicket());
            if (qqPayload == null) {
                throw BizException.badRequest("QQ 授权已失效，请重新授权");
            }
            qqOpenid = qqPayload.get("openid", String.class);
            qqNickname = qqPayload.get("nickname", String.class);
            if (qqOpenid != null && userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getQqOpenid, qqOpenid)) > 0) {
                throw BizException.conflict("该 QQ 已绑定其他账号");
            }
        }

        if (userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getPhone, verifiedPhone)) > 0) {
            throw BizException.conflict("该手机号已绑定校园账号，请直接登录");
        }
        // 校外人员 / 企业以手机号作为登录账号
        String username = inCampus ? studentNo : verifiedPhone;
        if (!inCampus && userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getUsername, username)) > 0) {
            throw BizException.conflict("该手机号已注册，请直接登录");
        }
        String manualQq = req.getQq() == null || req.getQq().trim().isEmpty() ? null : req.getQq().trim();
        if (manualQq != null && !QQ_RE.matcher(manualQq).matches()) {
            throw BizException.badRequest("QQ 号格式不正确");
        }
        if ((req.getPhoneTicket() == null || req.getPhoneTicket().isBlank())
                && (req.getQqTicket() == null || req.getQqTicket().isBlank())) {
            verifyCaptcha(req.getCaptchaId(), req.getCaptchaCode());
        }

        User admin = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "ADMIN").orderByAsc(User::getId).last("LIMIT 1"));
        List<String> interests = new ArrayList<>();
        if (req.getInterests() != null) {
            for (String x : req.getInterests()) {
                if (x != null && !x.trim().isEmpty() && interests.size() < 20) {
                    interests.add(x.trim());
                }
            }
        }
        User user = new User();
        user.setUsername(username);
        user.setName(name);
        user.setRole(enterprise ? "ENTERPRISE" : "STUDENT");
        user.setPasswordHash(passwordEncoder.encode(req.getPassword()));
        user.setSchoolId(inCampus && school != null ? school.getId() : null);
        if (enterprise) {
            user.setCompanyName(companyName);
            user.setCollege(null);
            user.setTutorId(null);
        } else {
            user.setTutorId(admin == null ? null : admin.getId());
            if (college != null) {
                user.setCollege(college.getName());
            }
            if (major != null) {
                user.setDepartment(major.getName());
                user.setMajorId(major.getId());
            }
            if (classGroup != null) {
                user.setClassGroupId(classGroup.getId());
                user.setClassName(classGroup.getName());
            }
            String grade = req.getGrade() == null ? "" : req.getGrade().trim();
            if (grade.isEmpty() && classGroup != null) {
                grade = String.valueOf(classGroup.getGrade());
            }
            user.setGrade(grade.isEmpty() ? null : grade);
            user.setEducation(edu);
        }
        if (!interests.isEmpty()) {
            Map<String, Object> skills = new LinkedHashMap<>();
            skills.put("skills", List.of());
            skills.put("interests", interests);
            try {
                user.setSkillsJson(objectMapper.writeValueAsString(skills));
            } catch (Exception ignored) {
            }
        }
        user.setPhone(verifiedPhone);
        user.setQq(manualQq);
        user.setQqOpenid(qqOpenid);
        user.setQqNickname(qqNickname);
        user.setPasswordChanged(true);
        user.setIsActive(true);
        userMapper.insert(user);

        if (!enterprise) {
            try {
                LocalDate today = LocalDate.now();
                if (req.getShortTermGoal() != null && !req.getShortTermGoal().trim().isEmpty()) {
                    user.setId(user.getId());
                    insertGoal(user.getId(), "short", req.getShortTermGoal().trim(), today.plusDays(90));
                }
                if (req.getLongTermGoal() != null && !req.getLongTermGoal().trim().isEmpty()) {
                    insertGoal(user.getId(), "long", req.getLongTermGoal().trim(), null);
                }
            } catch (Exception e) {
                log.warn("注册后写入成长目标失败: {}", e.getMessage());
            }
        }
        if (inCampus) {
            try {
                profileService.ensureInitialProfile(user.getId());
            } catch (Exception e) {
                log.warn("注册后建立初始画像失败 user_id={}: {}", user.getId(), e.getMessage());
            }
        }
        return issueLoginResponse(userMapper.selectById(user.getId()), response);
    }

    private void insertGoal(int studentId, String horizon, String title, LocalDate targetDate) {
        GrowthGoal goal = new GrowthGoal();
        goal.setStudentId(studentId);
        goal.setGoalType("其他");
        goal.setHorizon(horizon);
        goal.setTitle(title.length() > 200 ? title.substring(0, 200) : title);
        goal.setTargetDate(targetDate);
        goal.setStatus("ACTIVE");
        goal.setProgress(0);
        goal.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        growthGoalMapper.insert(goal);
    }

    // ==================== 忘记密码 ====================

    public Map<String, Object> forgotPassword(ForgotPasswordRequest req, String clientIp) {
        loginRateLimiter.checkLogin(clientIp);
        verifyCaptcha(req.getCaptchaId(), req.getCaptcha());
        String username = req.getUsername() == null ? "" : req.getUsername().trim();
        String name = req.getName() == null ? "" : req.getName().trim();
        String contactDigits = normalizePhone(req.getContact());
        if (username.isEmpty() || name.isEmpty() || contactDigits.length() < 5) {
            throw BizException.badRequest("请完整填写学号/工号、姓名与已绑定的手机号或 QQ");
        }
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, username).last("LIMIT 1"));
        if (user == null) {
            throw BizException.badRequest("该学号/工号不存在，请核对后重试");
        }
        if ("admin".equalsIgnoreCase(user.getRole())) {
            throw BizException.badRequest("管理员账号不支持自助找回，请联系系统维护人员");
        }
        if (user.getName() == null || !user.getName().trim().equals(name)) {
            throw BizException.badRequest("姓名与学号/工号不匹配，请核对后重试");
        }
        String phoneDigits = normalizePhone(user.getPhone());
        String qqDigits = normalizePhone(user.getQq());
        if (phoneDigits.isEmpty() && qqDigits.isEmpty()) {
            throw BizException.badRequest("该账号未绑定手机号或 QQ，无法在线核验身份，请联系辅导员或管理员");
        }
        if (!contactDigits.equals(phoneDigits) && !contactDigits.equals(qqDigits)) {
            throw BizException.badRequest("手机号/QQ 与账号绑定的信息不一致");
        }

        PasswordResetRequest pending = resetMapper.selectOne(new LambdaQueryWrapper<PasswordResetRequest>()
                .eq(PasswordResetRequest::getUserId, user.getId())
                .eq(PasswordResetRequest::getStatus, "PENDING")
                .orderByDesc(PasswordResetRequest::getCreatedAt).last("LIMIT 1"));
        if (pending != null) {
            return resetStatusOut(pending);
        }

        PasswordResetRequest item = new PasswordResetRequest();
        item.setUserId(user.getId());
        item.setUsername(user.getUsername());
        item.setName(user.getName());
        item.setContact(maskContact(contactDigits));
        String reason = req.getReason() == null ? "" : req.getReason().trim();
        item.setReason(reason.isEmpty() ? null : (reason.length() > 200 ? reason.substring(0, 200) : reason));
        item.setStatus("PENDING");
        item.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        resetMapper.insert(item);

        List<Integer> adminIds = userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "ADMIN")).stream().map(User::getId).toList();
        if (!adminIds.isEmpty()) {
            boolean isStudent = "student".equalsIgnoreCase(user.getRole());
            String managePage = isStudent ? "学生管理" : "教师管理";
            String manageLink = isStudent ? "/admin/students" : "/admin/teachers";
            notificationService.sendBatchNotifications(adminIds,
                    "收到密码重置申请",
                    user.getName() + "（" + user.getUsername() + "）申请重置密码，联系方式 "
                            + maskContact(contactDigits) + "。请在「" + managePage + "」中搜索该账号并重置密码，重置后将恢复为初始密码 "
                            + PASSWORD_RESET_INITIAL_PASSWORD + "。",
                    NotificationService.TYPE_SYSTEM,
                    manageLink + "?focus=" + user.getUsername(),
                    item.getId(), user.getId(), NotificationService.LEVEL_IMPORTANT);
        }
        return resetStatusOut(resetMapper.selectById(item.getId()));
    }

    public Map<String, Object> forgotPasswordStatus(int requestId, String username) {
        String uname = username == null ? "" : username.trim();
        PasswordResetRequest item = resetMapper.selectOne(new LambdaQueryWrapper<PasswordResetRequest>()
                .eq(PasswordResetRequest::getId, requestId)
                .eq(PasswordResetRequest::getUsername, uname).last("LIMIT 1"));
        if (item == null) {
            throw BizException.notFound("申请不存在");
        }
        return resetStatusOut(item);
    }

    private Map<String, Object> resetStatusOut(PasswordResetRequest item) {
        String statusLower = lower(item.getStatus());
        String message;
        if ("reset".equals(statusLower)) {
            message = "密码已重置为初始密码 " + PASSWORD_RESET_INITIAL_PASSWORD + "，请立即登录并修改";
        } else if ("rejected".equals(statusLower)) {
            String note = item.getAdminNote() == null || item.getAdminNote().isEmpty() ? "请联系管理员处理" : item.getAdminNote();
            message = "申请未通过：" + note;
        } else {
            message = "已通知管理员，预计 " + PASSWORD_RESET_ETA_HOURS + " 小时内完成重置，请稍后尝试重新登录";
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", item.getId());
        out.put("status", statusLower);
        out.put("submitted_at", item.getCreatedAt());
        out.put("eta_hours", PASSWORD_RESET_ETA_HOURS);
        out.put("message", message);
        return out;
    }

    private static String maskContact(String value) {
        String digits = normalizePhone(value);
        if (digits.length() >= 8) {
            return digits.substring(0, 3) + "****" + digits.substring(digits.length() - 4);
        }
        if (digits.length() >= 5) {
            return digits.substring(0, 2) + "****" + digits.substring(digits.length() - 2);
        }
        return "****";
    }

    // ==================== teachers ====================

    public List<UserInfo> listTeachers() {
        return userMapper.selectList(new LambdaQueryWrapper<User>()
                        .eq(User::getRole, "ADMIN").orderByAsc(User::getId))
                .stream().map(assembler::toUserInfo).toList();
    }

    // ==================== 内部工具 ====================

    private LoginResponse issueLoginResponse(User user, HttpServletResponse response) {
        String token = tokenProvider.createAccessToken(user.getId().longValue(), lower(user.getRole()),
                prefix8(user.getPasswordHash()));
        LoginResponse result = new LoginResponse();
        result.setAccessToken(token);
        result.setUser(assembler.toUserInfo(user));
        List<String> channels = quickChannels(user);
        result.setQuickChannels(channels);
        result.setQuickToken(channels.isEmpty() ? null
                : tokenProvider.createQuickToken(user.getId().longValue(), user.getPasswordHash()));
        cookieService.setAuthCookie(response, token);
        return result;
    }

    private List<String> quickChannels(User user) {
        if ("admin".equalsIgnoreCase(user.getRole())) {
            return List.of();
        }
        List<String> channels = new ArrayList<>();
        if (user.getPhone() != null && !user.getPhone().isBlank()) {
            channels.add("phone");
        }
        if ((user.getQq() != null && !user.getQq().isBlank())
                || (user.getQqOpenid() != null && !user.getQqOpenid().isBlank())) {
            channels.add("qq");
        }
        return channels;
    }

    private void assertLoginAllowed(User user) {
        if (!Boolean.TRUE.equals(user.getIsActive())) {
            throw BizException.forbidden(AuthConstants.MSG_USER_DISABLED);
        }
        String role = lower(user.getRole());
        if ("media".equals(role)) {
            throw BizException.forbidden("该账号为系统资讯账号，不支持登录");
        }
        if ("teacher".equals(role)) {
            throw BizException.forbidden("教师端已下线，请联系管理员使用管理端");
        }
        if ("admin".equals(role)) {
            throw BizException.forbidden("管理员账号请使用账号密码登录");
        }
    }

    private User phoneUser(String phone) {
        List<User> users = userMapper.selectList(new LambdaQueryWrapper<User>().eq(User::getPhone, phone));
        if (users.isEmpty()) {
            throw BizException.notFound("该手机号尚未绑定校园账号");
        }
        if (users.size() > 1) {
            throw BizException.conflict("该手机号绑定了多个账号，请联系管理员处理");
        }
        return users.get(0);
    }

    private User requireUser(long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized(AuthConstants.MSG_USER_NOT_FOUND);
        }
        return user;
    }

    private String requirePhone(String value) {
        String digits = normalizePhone(value);
        if (!PHONE_RE.matcher(digits).matches()) {
            throw BizException.badRequest("请输入正确的 11 位手机号");
        }
        return digits;
    }

    private static String normalizePhone(String value) {
        return value == null ? "" : value.replaceAll("\\D", "");
    }

    private void verifyCaptcha(String captchaId, String captcha) {
        String stored = captchaId == null || captchaId.isEmpty() ? null : captchaStore.consume(captchaId);
        if (stored == null) {
            throw BizException.badRequest("验证码已过期，请刷新后重试");
        }
        String entered = captcha == null ? "" : captcha.trim().toUpperCase(Locale.ROOT);
        if (!stored.equals(entered)) {
            throw BizException.badRequest("验证码不正确，请重新输入");
        }
    }

    private Map<String, Object> smsIssuedMap(SmsService.IssuedCode issued) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("provider", issued.provider());
        out.put("configured", issued.configured());
        out.put("expires_in", issued.expiresIn());
        out.put("cooldown", issued.cooldown());
        out.put("debug_code", issued.debugCode());
        return out;
    }

    private void recordSmsLog(Integer userId, String phone, String provider, String status) {
        try {
            SmsLog smsLog = new SmsLog();
            smsLog.setUserId(userId);
            smsLog.setReceiverPhone(phone);
            smsLog.setProvider(provider);
            smsLog.setTemplate("登录验证码");
            smsLog.setContent("校园账号快捷登录验证码短信");
            smsLog.setStatus(status);
            smsLog.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
            smsLogMapper.insert(smsLog);
        } catch (Exception e) {
            log.warn("写短信日志失败: {}", e.getMessage());
        }
    }

    private String qqRedirectUri(HttpServletRequest request) {
        String configured = external.getQqRedirectUri() == null ? "" : external.getQqRedirectUri().trim();
        if (!configured.isEmpty()) {
            return configured;
        }
        String proto = request.getHeader("x-forwarded-proto");
        if (proto == null || proto.isBlank()) {
            proto = request.getScheme();
        }
        String host = request.getHeader("x-forwarded-host");
        if (host == null || host.isBlank()) {
            host = request.getHeader("host");
        }
        if (host == null || host.isBlank()) {
            host = request.getServerName() + ":" + request.getServerPort();
        }
        return proto + "://" + host + "/api/auth/qq/callback";
    }

    private String frontendBase() {
        String base = external.getFrontendBaseUrl() == null ? "" : external.getFrontendBaseUrl().trim();
        if (base.isEmpty()) {
            base = "http://localhost:5173";
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }

    private static String lower(String v) {
        return v == null ? null : v.toLowerCase(Locale.ROOT);
    }

    private static String prefix8(String passwordHash) {
        if (passwordHash == null) {
            return null;
        }
        return passwordHash.substring(0, Math.min(8, passwordHash.length()));
    }
}
