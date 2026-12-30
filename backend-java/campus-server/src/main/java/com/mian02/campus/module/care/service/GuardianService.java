package com.mian02.campus.module.care.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.auth.entity.SmsLog;
import com.mian02.campus.module.auth.mapper.SmsLogMapper;
import com.mian02.campus.module.care.entity.Guardian;
import com.mian02.campus.module.care.entity.GuardianContactLog;
import com.mian02.campus.module.care.entity.GuardianShareLink;
import com.mian02.campus.module.care.mapper.GuardianContactLogMapper;
import com.mian02.campus.module.care.mapper.GuardianMapper;
import com.mian02.campus.module.care.mapper.GuardianShareLinkMapper;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.mapper.GrowthRecordMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 家校沟通服务：联系人档案 / 沟通台账 / 只读分享链接（对应 Python
 * app/api/guardian.py + app/services/guardian_service.py）。
 *
 * 安全约定（与 Python 一致）：
 * - 手机号只以脱敏形式输出（138****1111）；
 * - 危机类（scene=crisis）禁止生成分享链接；
 * - 联系人 / 台账 / 分享链接的枚举列库里存大写枚举名，出入参小写。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GuardianService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter MINUTE_SPACE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE_OUT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("MM-dd");

    private static final int SHARE_LINK_TTL_DAYS = 7;
    private static final int LIST_LIMIT = 100;
    private static final int EXPORT_LIMIT = 5000;
    private static final int PAGE_MAX = 100;

    /** 场景枚举值（小写）→ 中文标签，顺序即 overview.by_scene 的输出顺序。 */
    private static final Map<String, String> SCENE_LABELS = new LinkedHashMap<>();
    private static final Map<String, String> SCENE_FROM_LABEL = new HashMap<>();
    private static final Map<String, String> CHANNEL_FROM_LABEL = new HashMap<>();
    private static final Map<String, String> CHANNEL_LABELS = new LinkedHashMap<>();

    static {
        SCENE_LABELS.put("leave", "请假告知");
        SCENE_LABELS.put("crisis", "危机干预");
        SCENE_LABELS.put("academic", "学业预警");
        SCENE_LABELS.put("care", "日常关怀");
        SCENE_LABELS.put("other", "其他");
        for (Map.Entry<String, String> entry : SCENE_LABELS.entrySet()) {
            SCENE_FROM_LABEL.put(entry.getValue(), entry.getKey());
        }
        CHANNEL_LABELS.put("sms", "短信");
        CHANNEL_LABELS.put("report", "报告");
        CHANNEL_LABELS.put("link", "链接");
        CHANNEL_LABELS.put("note", "留痕");
        CHANNEL_FROM_LABEL.put("短信", "sms");
        CHANNEL_FROM_LABEL.put("报告", "report");
        CHANNEL_FROM_LABEL.put("链接", "link");
        CHANNEL_FROM_LABEL.put("留痕", "note");
        CHANNEL_FROM_LABEL.put("备注", "note");
    }

    private static final Set<String> SCENES = Set.of("leave", "crisis", "academic", "care", "other");
    private static final Set<String> CHANNELS = Set.of("sms", "report", "link", "note");
    private static final Set<String> STATUSES = Set.of("draft", "sent", "pending", "failed");

    private static final Map<String, String> EXPORT_HEADERS = new LinkedHashMap<>();

    static {
        // 导出列：学号列在 Python 侧固定空串，保持逐列一致
        EXPORT_HEADERS.put("username", "学号");
        EXPORT_HEADERS.put("name", "姓名");
        EXPORT_HEADERS.put("scene", "场景");
        EXPORT_HEADERS.put("channel", "渠道");
        EXPORT_HEADERS.put("status", "状态");
        EXPORT_HEADERS.put("summary", "内容摘要");
        EXPORT_HEADERS.put("created_at", "记录时间");
    }

    private final GuardianMapper guardianMapper;
    private final GuardianContactLogMapper logMapper;
    private final GuardianShareLinkMapper shareLinkMapper;
    private final SmsLogMapper smsLogMapper;
    private final UserMapper userMapper;
    private final GrowthRecordMapper growthRecordMapper;
    private final NotificationService notificationService;

    private final SecureRandom secureRandom = new SecureRandom();

    // ==================== 请求载荷 ====================

    public record GuardianCreatePayload(Integer studentId, String name, String relation, String phone,
                                        Boolean isPrimary, String remark) {
    }

    public record ContactLogCreatePayload(Integer studentId, Integer guardianId, String scene,
                                          String channel, String contentSummary, Boolean sendSms) {
    }

    public record ExportFile(String filename, byte[] content) {
    }

    // ==================== 基础工具 ====================

    public User requireCurrentUser(int id) {
        User user = userMapper.selectById(id);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }

    private static boolean isAdmin(User user) {
        return user != null && "ADMIN".equalsIgnoreCase(user.getRole());
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static String iso(LocalDateTime value) {
        return value == null ? null : value.format(ISO);
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /** Python `_scene(values)`：合法小写值映射枚举名，非法/空回落 OTHER。 */
    private static String sceneName(String value) {
        if (value == null) {
            return "OTHER";
        }
        return SCENES.contains(value) ? value.toUpperCase(Locale.ROOT) : "OTHER";
    }

    /** Python `_channel(values)`：合法小写值映射枚举名，非法/空回落 NOTE。 */
    private static String channelName(String value) {
        if (value == null) {
            return "NOTE";
        }
        return CHANNELS.contains(value) ? value.toUpperCase(Locale.ROOT) : "NOTE";
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.isEmpty()) {
            return "";
        }
        String digits = phone.strip();
        if (digits.length() >= 7) {
            return digits.substring(0, 3) + "****" + digits.substring(digits.length() - 4);
        }
        return "***";
    }

    /** 教师只能操作名下学生；管理员不受限（与 Python _assert_student_visible 一致）。 */
    public void assertStudentVisible(User user, Integer studentId) {
        if (studentId == null || isAdmin(user)) {
            return;
        }
        User student = userMapper.selectById(studentId);
        if (student == null) {
            throw BizException.notFound("学生不存在");
        }
        if (student.getTutorId() == null || !student.getTutorId().equals(user.getId())) {
            throw BizException.forbidden("无权操作该学生");
        }
    }

    private String nameOf(Integer userId) {
        if (userId == null) {
            return "";
        }
        User user = userMapper.selectById(userId);
        return user == null || user.getName() == null ? "" : user.getName();
    }

    private Map<Integer, String> namesOf(Set<Integer> ids) {
        List<Integer> clean = new ArrayList<>();
        for (Integer id : ids) {
            if (id != null) {
                clean.add(id);
            }
        }
        Map<Integer, String> out = new HashMap<>();
        if (clean.isEmpty()) {
            return out;
        }
        for (User user : userMapper.selectBatchIds(clean)) {
            out.put(user.getId(), user.getName() == null ? "" : user.getName());
        }
        return out;
    }

    private Map<Integer, String> guardianNamesOf(Set<Integer> ids) {
        List<Integer> clean = new ArrayList<>();
        for (Integer id : ids) {
            if (id != null) {
                clean.add(id);
            }
        }
        Map<Integer, String> out = new HashMap<>();
        if (clean.isEmpty()) {
            return out;
        }
        for (Guardian guardian : guardianMapper.selectBatchIds(clean)) {
            out.put(guardian.getId(), guardian.getName() == null ? "" : guardian.getName());
        }
        return out;
    }

    // ==================== 序列化 ====================

    private Map<String, Object> serializeGuardian(Guardian item, String studentName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", item.getId());
        out.put("student_id", item.getStudentId());
        out.put("student_name", studentName == null ? "" : studentName);
        out.put("name", item.getName());
        out.put("relation", item.getRelation());
        out.put("phone_masked", maskPhone(item.getPhone()));
        out.put("is_primary", Boolean.TRUE.equals(item.getIsPrimary()));
        out.put("remark", item.getRemark());
        out.put("created_at", item.getCreatedAt() == null ? "" : item.getCreatedAt().format(ISO));
        return out;
    }

    private Map<String, Object> serializeLog(GuardianContactLog log, String studentName, String guardianName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", log.getId());
        out.put("student_id", log.getStudentId());
        out.put("student_name", studentName == null ? "" : studentName);
        out.put("guardian_id", log.getGuardianId());
        out.put("guardian_name", guardianName == null ? "" : guardianName);
        out.put("teacher_id", log.getTeacherId());
        out.put("scene", log.getScene() == null ? "other" : log.getScene().toLowerCase(Locale.ROOT));
        out.put("channel", log.getChannel() == null ? "note" : log.getChannel().toLowerCase(Locale.ROOT));
        out.put("status", log.getStatus() == null ? "draft" : log.getStatus().toLowerCase(Locale.ROOT));
        out.put("content_summary", log.getContentSummary());
        out.put("created_at", log.getCreatedAt() == null ? "" : log.getCreatedAt().format(ISO));
        return out;
    }

    private Map<String, Object> serializeLink(GuardianShareLink link) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", link.getId());
        out.put("log_id", link.getLogId());
        out.put("token", link.getToken());
        out.put("path", "/share/guardian/" + link.getToken());
        out.put("expires_at", link.getExpiresAt() == null ? "" : link.getExpiresAt().format(ISO));
        out.put("revoked", Boolean.TRUE.equals(link.getRevoked()));
        out.put("view_count", link.getViewCount() == null ? 0 : link.getViewCount());
        out.put("last_viewed_at", link.getLastViewedAt() == null ? null : link.getLastViewedAt().format(ISO));
        return out;
    }

    // ==================== 联系人 ====================

    public List<Map<String, Object>> listGuardians(int studentId) {
        List<Guardian> items = guardianMapper.selectList(new LambdaQueryWrapper<Guardian>()
                .eq(Guardian::getStudentId, studentId)
                .eq(Guardian::getIsDeleted, false)
                .orderByDesc(Guardian::getIsPrimary)
                .orderByAsc(Guardian::getId));
        String studentName = nameOf(studentId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Guardian g : items) {
            out.add(serializeGuardian(g, studentName));
        }
        return out;
    }

    public Guardian getGuardian(int guardianId) {
        return guardianMapper.selectOne(new LambdaQueryWrapper<Guardian>()
                .eq(Guardian::getId, guardianId)
                .eq(Guardian::getIsDeleted, false)
                .last("LIMIT 1"));
    }

    private static int length(Object value) {
        return value == null ? 0 : String.valueOf(value).length();
    }

    private static boolean tooLong(String value, int max) {
        return value != null && value.length() > max;
    }

    @Transactional
    public Map<String, Object> createGuardian(User user, GuardianCreatePayload payload) {
        if (payload == null || payload.studentId() == null) {
            throw BizException.unprocessable("student_id 不能为空");
        }
        if (payload.name() == null || payload.name().isEmpty() || tooLong(payload.name(), 50)) {
            throw BizException.unprocessable("name 长度需在 1 到 50 之间");
        }
        String relation = payload.relation() == null ? "家长" : payload.relation();
        if (tooLong(relation, 20)) {
            throw BizException.unprocessable("relation 长度不能超过 20");
        }
        if (tooLong(payload.phone(), 20)) {
            throw BizException.unprocessable("phone 长度不能超过 20");
        }
        if (tooLong(payload.remark(), 200)) {
            throw BizException.unprocessable("remark 长度不能超过 200");
        }
        assertStudentVisible(user, payload.studentId());

        Guardian item = new Guardian();
        item.setStudentId(payload.studentId());
        item.setName(payload.name());
        item.setRelation(relation);
        item.setPhone(payload.phone());
        item.setIsPrimary(Boolean.TRUE.equals(payload.isPrimary()));
        item.setRemark(payload.remark());
        item.setIsDeleted(false);
        item.setCreatedAt(LocalDateTime.now().withNano(0));
        guardianMapper.insert(item);
        log.info("[AUDIT][guardian] create_guardian actor={} student={} guardian={}",
                user.getId(), payload.studentId(), item.getId());
        return serializeGuardian(item, nameOf(payload.studentId()));
    }

    private static boolean parseBool(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.intValue() != 0;
        }
        if (value instanceof String s) {
            String v = s.strip().toLowerCase(Locale.ROOT);
            return List.of("true", "1", "yes", "y", "on", "t").contains(v);
        }
        throw BizException.unprocessable("布尔字段格式错误");
    }

    @Transactional
    public Map<String, Object> updateGuardian(User user, int guardianId, Map<String, Object> payload) {
        Guardian item = getGuardian(guardianId);
        if (item == null) {
            throw BizException.notFound("联系人不存在");
        }
        assertStudentVisible(user, item.getStudentId());
        Map<String, Object> body = payload == null ? Map.of() : payload;
        for (String field : List.of("name", "relation", "phone", "remark")) {
            if (!body.containsKey(field)) {
                continue;
            }
            Object raw = body.get(field);
            if (raw == null) {
                continue;
            }
            String value = String.valueOf(raw);
            int max = "name".equals(field) ? 50 : ("relation".equals(field) ? 20
                    : ("phone".equals(field) ? 20 : 200));
            if ("name".equals(field) && value.isEmpty()) {
                throw BizException.unprocessable("name 长度需在 1 到 50 之间");
            }
            if (value.length() > max) {
                throw BizException.unprocessable(field + " 长度不能超过 " + max);
            }
        }
        LambdaUpdateWrapper<Guardian> update = new LambdaUpdateWrapper<Guardian>()
                .eq(Guardian::getId, guardianId)
                .eq(Guardian::getIsDeleted, false);
        if (body.containsKey("name") && body.get("name") != null) {
            update.set(Guardian::getName, String.valueOf(body.get("name")));
            item.setName(String.valueOf(body.get("name")));
        }
        if (body.containsKey("relation") && body.get("relation") != null) {
            String value = String.valueOf(body.get("relation"));
            update.set(Guardian::getRelation, value);
            item.setRelation(value);
        }
        if (body.containsKey("phone") && body.get("phone") != null) {
            String value = String.valueOf(body.get("phone"));
            update.set(Guardian::getPhone, value);
            item.setPhone(value);
        }
        if (body.containsKey("remark") && body.get("remark") != null) {
            String value = String.valueOf(body.get("remark"));
            update.set(Guardian::getRemark, value);
            item.setRemark(value);
        }
        if (body.containsKey("is_primary") && body.get("is_primary") != null) {
            boolean value = parseBool(body.get("is_primary"));
            update.set(Guardian::getIsPrimary, value);
            item.setIsPrimary(value);
        }
        if (body.keySet().stream().anyMatch(k -> List.of("name", "relation", "phone", "remark", "is_primary").contains(k)
                && body.get(k) != null)) {
            guardianMapper.update(null, update);
        }
        log.info("[AUDIT][guardian] update_guardian actor={} guardian={}", user.getId(), guardianId);
        return serializeGuardian(item, nameOf(item.getStudentId()));
    }

    @Transactional
    public Map<String, Object> deleteGuardian(User user, int guardianId) {
        Guardian item = getGuardian(guardianId);
        if (item == null) {
            throw BizException.notFound("联系人不存在");
        }
        assertStudentVisible(user, item.getStudentId());
        guardianMapper.update(null, new LambdaUpdateWrapper<Guardian>()
                .eq(Guardian::getId, guardianId)
                .set(Guardian::getIsDeleted, true));
        log.info("[AUDIT][guardian] delete_guardian actor={} guardian={}", user.getId(), guardianId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已删除");
        return out;
    }

    // ==================== 沟通台账 ====================

    public GuardianContactLog getLog(int logId) {
        return logMapper.selectOne(new LambdaQueryWrapper<GuardianContactLog>()
                .eq(GuardianContactLog::getId, logId)
                .eq(GuardianContactLog::getIsDeleted, false)
                .last("LIMIT 1"));
    }

    public GuardianContactLog createLog(int teacherId, int studentId, String contentSummary,
                                        Integer guardianId, String scene, String channel, boolean sendSmsFlag) {
        String channelEnum = channelName(channel);
        String sceneEnum = sceneName(scene);
        String status;
        if ("SMS".equals(channelEnum)) {
            if (sendSmsFlag) {
                Guardian guardian = guardianId == null ? null : guardianMapper.selectById(guardianId);
                String phone = guardian == null ? null : guardian.getPhone();
                String smsContent = contentSummary == null ? "" : contentSummary;
                if (smsContent.length() > 200) {
                    smsContent = smsContent.substring(0, 200);
                }
                SmsLog sms = sendSms(phone, "家校沟通提示", smsContent);
                status = sms != null && "sent".equals(sms.getStatus()) ? "SENT" : "PENDING";
            } else {
                status = "PENDING";
            }
        } else if ("LINK".equals(channelEnum)) {
            status = "SENT";
        } else {
            status = "REPORT".equals(channelEnum) ? "SENT" : "DRAFT";
        }

        GuardianContactLog item = new GuardianContactLog();
        item.setStudentId(studentId);
        item.setGuardianId(guardianId);
        item.setTeacherId(teacherId);
        item.setScene(sceneEnum);
        item.setChannel(channelEnum);
        item.setStatus(status);
        item.setContentSummary(contentSummary);
        item.setIsDeleted(false);
        item.setCreatedAt(LocalDateTime.now().withNano(0));
        logMapper.insert(item);
        return item;
    }

    /** 短信通道为预留桩：只落一条 not_configured 日志（与 Python send_sms 一致）。 */
    private SmsLog sendSms(String phone, String template, String content) {
        SmsLog row = new SmsLog();
        row.setUserId(null);
        row.setReceiverPhone(phone);
        row.setProvider("reserved");
        row.setTemplate(template);
        row.setContent(content);
        row.setStatus("not_configured");
        row.setError("短信通道为预留桩，尚未接入服务商");
        row.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC).withNano(0));
        smsLogMapper.insert(row);
        return row;
    }

    @Transactional
    public Map<String, Object> createLog(User user, ContactLogCreatePayload payload) {
        if (payload == null || payload.studentId() == null) {
            throw BizException.unprocessable("student_id 不能为空");
        }
        if (payload.contentSummary() == null || payload.contentSummary().isEmpty()) {
            throw BizException.unprocessable("content_summary 不能为空");
        }
        assertStudentVisible(user, payload.studentId());
        if (payload.guardianId() != null) {
            Guardian guardian = guardianMapper.selectById(payload.guardianId());
            if (guardian == null || !payload.studentId().equals(guardian.getStudentId())) {
                throw BizException.badRequest("联系人与学生不匹配");
            }
            // 与 Python get_guardian 口径：已软删的联系人也视为不匹配
            if (Boolean.TRUE.equals(guardian.getIsDeleted())) {
                throw BizException.badRequest("联系人与学生不匹配");
            }
        }
        GuardianContactLog row = createLog(user.getId(), payload.studentId(), payload.contentSummary(),
                payload.guardianId(),
                payload.scene() == null ? "other" : payload.scene(),
                payload.channel() == null ? "note" : payload.channel(),
                Boolean.TRUE.equals(payload.sendSms()));
        log.info("[AUDIT][guardian] create_contact_log actor={} student={} scene={} channel={}",
                user.getId(), payload.studentId(), row.getScene(), row.getChannel());
        syncContactLog(row);
        // Python 侧此处只传学生姓名，guardian_name 回落空串
        return serializeLog(row, nameOf(payload.studentId()), "");
    }

    /** 沟通台账新增 → care 成长记录（同学生 + 同类型 + 同标题幂等，对应 Python growth_sync.sync_contact_log）。 */
    private void syncContactLog(GuardianContactLog row) {
        if (row.getStudentId() == null) {
            return;
        }
        LocalDate when = row.getCreatedAt() != null ? row.getCreatedAt().toLocalDate() : LocalDate.now();
        String title = "家校沟通（" + when + "）";
        if (growthRecordMapper.selectCount(new LambdaQueryWrapper<GrowthRecord>()
                .eq(GrowthRecord::getStudentId, row.getStudentId())
                .eq(GrowthRecord::getType, "CARE")
                .eq(GrowthRecord::getTitle, title)) > 0) {
            return;
        }
        try {
            GrowthRecord growth = new GrowthRecord();
            growth.setStudentId(row.getStudentId());
            growth.setType("CARE");
            growth.setTitle(title.length() > 200 ? title.substring(0, 200) : title);
            growth.setDescription(row.getContentSummary());
            growth.setDate(when);
            growthRecordMapper.insert(growth);
        } catch (Exception ex) {
            // 旁路：成长档案失败不影响台账登记
            log.warn("成长档案同步失败 student={} title={}: {}", row.getStudentId(), title, ex.getMessage());
        }
    }

    public List<Map<String, Object>> listLogs(User user, Integer studentId) {
        if (studentId != null) {
            assertStudentVisible(user, studentId);
        }
        LambdaQueryWrapper<GuardianContactLog> wrapper = baseLogFilter(user.getId(), studentId, null, null, null, null, null, null);
        wrapper.orderByDesc(GuardianContactLog::getCreatedAt)
                .orderByDesc(GuardianContactLog::getId)
                .last("LIMIT " + LIST_LIMIT);
        return serializeLogs(logMapper.selectList(wrapper));
    }

    private LambdaQueryWrapper<GuardianContactLog> baseLogFilter(
            int teacherId, Integer studentId, String keyword, String scene, String channel,
            String status, LocalDate start, LocalDate end) {
        LambdaQueryWrapper<GuardianContactLog> wrapper = new LambdaQueryWrapper<GuardianContactLog>()
                .eq(GuardianContactLog::getTeacherId, teacherId)
                .eq(GuardianContactLog::getIsDeleted, false);
        if (studentId != null) {
            wrapper.eq(GuardianContactLog::getStudentId, studentId);
        }
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.like(GuardianContactLog::getContentSummary, keyword.strip());
        }
        if (scene != null && !scene.isEmpty()) {
            wrapper.eq(GuardianContactLog::getScene, sceneName(scene));
        }
        if (channel != null && !channel.isEmpty()) {
            wrapper.eq(GuardianContactLog::getChannel, channelName(channel));
        }
        if (status != null && !status.isEmpty() && STATUSES.contains(status)) {
            wrapper.eq(GuardianContactLog::getStatus, status.toUpperCase(Locale.ROOT));
        }
        if (start != null) {
            wrapper.ge(GuardianContactLog::getCreatedAt, start.atStartOfDay());
        }
        if (end != null) {
            wrapper.lt(GuardianContactLog::getCreatedAt, end.plusDays(1).atStartOfDay());
        }
        return wrapper;
    }

    private List<Map<String, Object>> serializeLogs(List<GuardianContactLog> logs) {
        Set<Integer> studentIds = new HashSet<>();
        Set<Integer> guardianIds = new HashSet<>();
        for (GuardianContactLog row : logs) {
            studentIds.add(row.getStudentId());
            if (row.getGuardianId() != null) {
                guardianIds.add(row.getGuardianId());
            }
        }
        Map<Integer, String> studentNames = namesOf(studentIds);
        Map<Integer, String> guardianNames = guardianNamesOf(guardianIds);
        List<Map<String, Object>> out = new ArrayList<>();
        for (GuardianContactLog row : logs) {
            out.add(serializeLog(row, studentNames.getOrDefault(row.getStudentId(), ""),
                    row.getGuardianId() == null ? "" : guardianNames.getOrDefault(row.getGuardianId(), "")));
        }
        return out;
    }

    public Map<String, Object> listLogsPaged(User user, Integer studentId, String keyword, String scene,
                                             String channel, String status, LocalDate start, LocalDate end,
                                             int page, int pageSize) {
        if (page < 1) {
            throw BizException.unprocessable("page 需大于等于 1");
        }
        if (pageSize < 1 || pageSize > PAGE_MAX) {
            throw BizException.unprocessable("page_size 需在 1 到 100 之间");
        }
        if (studentId != null) {
            assertStudentVisible(user, studentId);
        }
        LambdaQueryWrapper<GuardianContactLog> wrapper = baseLogFilter(user.getId(), studentId,
                keyword, scene, channel, status, start, end);
        long total = logMapper.selectCount(wrapper);
        wrapper.orderByDesc(GuardianContactLog::getCreatedAt)
                .orderByDesc(GuardianContactLog::getId)
                .last("LIMIT " + pageSize + " OFFSET " + ((long) (page - 1) * pageSize));
        List<Map<String, Object>> items = serializeLogs(logMapper.selectList(wrapper));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        return out;
    }

    @Transactional
    public Map<String, Object> deleteLog(User user, int logId) {
        GuardianContactLog row = getLog(logId);
        if (row == null) {
            throw BizException.notFound("沟通记录不存在");
        }
        if (!isAdmin(user) && !user.getId().equals(row.getTeacherId())) {
            throw BizException.forbidden("只能删除本人的沟通记录");
        }
        logMapper.update(null, new LambdaUpdateWrapper<GuardianContactLog>()
                .eq(GuardianContactLog::getId, logId)
                .set(GuardianContactLog::getIsDeleted, true));
        log.info("[AUDIT][guardian] delete_contact_log actor={} log={}", user.getId(), logId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已删除");
        return out;
    }

    // ==================== 聚合概览 ====================

    public Map<String, Object> overview(User user, int days, Integer studentId) {
        if (days < 1 || days > 365) {
            throw BizException.unprocessable("days 需在 1 到 365 之间");
        }
        if (studentId != null) {
            assertStudentVisible(user, studentId);
        }
        LocalDate today = LocalDate.now();
        LocalDate since = today.minusDays(days - 1L);
        LocalDateTime sinceDt = since.atStartOfDay();

        // 与 _filtered_query 同源：teacher_id + is_deleted=false（可选学生）
        LambdaQueryWrapper<GuardianContactLog> scoped = new LambdaQueryWrapper<GuardianContactLog>()
                .eq(GuardianContactLog::getTeacherId, user.getId())
                .eq(GuardianContactLog::getIsDeleted, false)
                .eq(studentId != null, GuardianContactLog::getStudentId, studentId);
        List<GuardianContactLog> logs = new ArrayList<>();
        for (GuardianContactLog row : logMapper.selectList(scoped)) {
            if (row.getCreatedAt() != null && !row.getCreatedAt().isBefore(sinceDt)) {
                logs.add(row);
            }
        }

        long contacts = guardianMapper.selectCount(new LambdaQueryWrapper<Guardian>()
                .eq(Guardian::getIsDeleted, false)
                .eq(studentId != null, Guardian::getStudentId, studentId));

        Set<Integer> studentIds = new HashSet<>();
        Map<String, Integer> byScene = new LinkedHashMap<>();
        for (String key : SCENE_LABELS.keySet()) {
            byScene.put(key, 0);
        }
        Map<String, Integer> byChannel = new LinkedHashMap<>();
        byChannel.put("sms", 0);
        byChannel.put("report", 0);
        byChannel.put("link", 0);
        byChannel.put("note", 0);
        Map<String, Integer> trendMap = new HashMap<>();
        Map<Integer, Integer> perStudent = new LinkedHashMap<>();
        for (GuardianContactLog row : logs) {
            studentIds.add(row.getStudentId());
            String sceneKey = row.getScene() == null ? "other" : row.getScene().toLowerCase(Locale.ROOT);
            byScene.merge(sceneKey, 1, Integer::sum);
            String channelKey = row.getChannel() == null ? "note" : row.getChannel().toLowerCase(Locale.ROOT);
            byChannel.merge(channelKey, 1, Integer::sum);
            if (row.getCreatedAt() != null && !row.getCreatedAt().toLocalDate().isBefore(since)) {
                trendMap.merge(row.getCreatedAt().format(MONTH_DAY), 1, Integer::sum);
            }
            perStudent.merge(row.getStudentId(), 1, Integer::sum);
        }

        List<Map<String, Object>> trend = new ArrayList<>();
        for (int i = 0; i < days; i++) {
            LocalDate d = since.plusDays(i);
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("day", d.format(MONTH_DAY));
            point.put("count", trendMap.getOrDefault(d.format(MONTH_DAY), 0));
            trend.add(point);
        }

        // Python sorted(dict.items(), key=count, reverse=True) 稳定排序：同频保持首次出现顺序
        List<Map.Entry<Integer, Integer>> entries = new ArrayList<>(perStudent.entrySet());
        entries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        List<Map.Entry<Integer, Integer>> top = entries.subList(0, Math.min(5, entries.size()));
        Set<Integer> topIds = new HashSet<>();
        for (Map.Entry<Integer, Integer> entry : top) {
            topIds.add(entry.getKey());
        }
        Map<Integer, String> names = namesOf(topIds);
        List<Map<String, Object>> topStudents = new ArrayList<>();
        for (Map.Entry<Integer, Integer> entry : top) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("student_id", entry.getKey());
            item.put("student_name", names.getOrDefault(entry.getKey(), ""));
            item.put("count", entry.getValue());
            topStudents.add(item);
        }

        long smsLogs = logMapper.selectCount(new LambdaQueryWrapper<GuardianContactLog>()
                .eq(GuardianContactLog::getTeacherId, user.getId())
                .eq(GuardianContactLog::getIsDeleted, false)
                .eq(GuardianContactLog::getChannel, "SMS")
                .ge(GuardianContactLog::getCreatedAt, sinceDt)
                .eq(studentId != null, GuardianContactLog::getStudentId, studentId));

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("students", studentIds.size());
        totals.put("contacts", contacts);
        totals.put("logs", logs.size());
        totals.put("sms", smsLogs);

        List<Map<String, Object>> bySceneOut = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : byScene.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", entry.getKey());
            item.put("label", SCENE_LABELS.getOrDefault(entry.getKey(), entry.getKey()));
            item.put("count", entry.getValue());
            bySceneOut.add(item);
        }
        List<Map<String, Object>> byChannelOut = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : byChannel.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", entry.getKey());
            item.put("label", CHANNEL_LABELS.getOrDefault(entry.getKey(), entry.getKey()));
            item.put("count", entry.getValue());
            byChannelOut.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totals", totals);
        out.put("by_scene", bySceneOut);
        out.put("by_channel", byChannelOut);
        out.put("trend", trend);
        out.put("top_students", topStudents);
        return out;
    }

    // ==================== 导出 / 导入 ====================

    private List<GuardianContactLog> exportRows(User user, Integer studentId, String keyword, String scene,
                                                String channel, String status, LocalDate start, LocalDate end) {
        if (studentId != null) {
            assertStudentVisible(user, studentId);
        }
        LambdaQueryWrapper<GuardianContactLog> wrapper = baseLogFilter(user.getId(), studentId,
                keyword, scene, channel, status, start, end);
        wrapper.orderByDesc(GuardianContactLog::getCreatedAt)
                .orderByDesc(GuardianContactLog::getId)
                .last("LIMIT " + EXPORT_LIMIT);
        return logMapper.selectList(wrapper);
    }

    public ExportFile exportLogs(User user, Integer studentId, String keyword, String scene,
                                 String channel, String status, LocalDate start, LocalDate end) {
        List<GuardianContactLog> rows = exportRows(user, studentId, keyword, scene, channel, status, start, end);
        Set<Integer> studentIds = new HashSet<>();
        for (GuardianContactLog row : rows) {
            studentIds.add(row.getStudentId());
        }
        Map<Integer, String> names = namesOf(studentIds);

        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("家校沟通台账");
            Row header = sheet.createRow(0);
            int col = 0;
            for (String label : EXPORT_HEADERS.values()) {
                header.createCell(col++).setCellValue(label);
            }
            int rowIndex = 1;
            for (GuardianContactLog row : rows) {
                Row line = sheet.createRow(rowIndex++);
                // Python 导出首列（学号）固定空串；openpyxl 读回为 None，这里留空单元格保持一致
                line.createCell(1).setCellValue(names.getOrDefault(row.getStudentId(), ""));
                line.createCell(2).setCellValue(row.getScene() == null ? "other" : row.getScene().toLowerCase(Locale.ROOT));
                line.createCell(3).setCellValue(row.getChannel() == null ? "note" : row.getChannel().toLowerCase(Locale.ROOT));
                line.createCell(4).setCellValue(row.getStatus() == null ? "draft" : row.getStatus().toLowerCase(Locale.ROOT));
                line.createCell(5).setCellValue(row.getContentSummary() == null ? "" : row.getContentSummary());
                String createdAt = row.getCreatedAt() == null ? "" : row.getCreatedAt().format(MINUTE_SPACE);
                line.createCell(6).setCellValue(createdAt.length() > 19 ? createdAt.substring(0, 19) : createdAt);
            }
            workbook.write(out);
            return new ExportFile("家校沟通台账.xlsx", out.toByteArray());
        } catch (Exception ex) {
            throw new IllegalStateException("导出 Excel 失败: " + ex.getMessage(), ex);
        }
    }

    public ExportFile importTemplate() {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("导入模板");
            Row header = sheet.createRow(0);
            String[] labels = {"学号", "姓名", "场景", "渠道", "内容摘要", "记录时间"};
            for (int i = 0; i < labels.length; i++) {
                header.createCell(i).setCellValue(labels[i]);
            }
            Row sample = sheet.createRow(1);
            String[] values = {"20230001", "张三", "日常关怀", "留痕",
                    "电话沟通：本次月考成绩下滑，已与家长沟通学习计划。", "2026-10-01 10:00:00"};
            for (int i = 0; i < values.length; i++) {
                sample.createCell(i).setCellValue(values[i]);
            }
            workbook.write(out);
            return new ExportFile("家校沟通导入模板.xlsx", out.toByteArray());
        } catch (Exception ex) {
            throw new IllegalStateException("生成导入模板失败: " + ex.getMessage(), ex);
        }
    }

    private static final Map<String, String> IMPORT_FIELD_MAP = new LinkedHashMap<>();

    static {
        IMPORT_FIELD_MAP.put("学号", "username");
        IMPORT_FIELD_MAP.put("姓名", "name");
        IMPORT_FIELD_MAP.put("场景", "scene");
        IMPORT_FIELD_MAP.put("渠道", "channel");
        IMPORT_FIELD_MAP.put("内容摘要", "content_summary");
        IMPORT_FIELD_MAP.put("记录时间", "created_at");
        IMPORT_FIELD_MAP.put("时间", "created_at");
    }

    /** 把 Excel 单元格按 openpyxl 取值 + Python str() 的语义转成字符串（null 表示空白）。 */
    private static String cellText(Cell cell) {
        if (cell == null) {
            return null;
        }
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            type = cell.getCachedFormulaResultType();
        }
        switch (type) {
            case STRING:
                return cell.getStringCellValue();
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    LocalDateTime dt = cell.getLocalDateTimeCellValue();
                    return dt == null ? null : dt.format(MINUTE_SPACE);
                }
                double v = cell.getNumericCellValue();
                if (!Double.isInfinite(v) && !Double.isNaN(v) && v == Math.rint(v) && Math.abs(v) < 1e15) {
                    return String.valueOf((long) v);
                }
                return String.valueOf(v);
            case BOOLEAN:
                return cell.getBooleanCellValue() ? "True" : "False";
            case BLANK:
            case _NONE:
                return null;
            default:
                return cell.toString();
        }
    }

    private static String pyStr(Object value) {
        if (value == null) {
            return "";
        }
        String s = String.valueOf(value);
        // Python `value or ""`
        return s.isEmpty() ? "" : s;
    }

    private static String pyStrip(Object value) {
        return pyStr(value).strip();
    }

    @Transactional
    public Map<String, Object> importLogs(User user, MultipartFile file) {
        if (file == null || file.getOriginalFilename() == null) {
            throw BizException.badRequest("仅支持 Excel 文件（.xlsx/.xls）");
        }
        String filename = file.getOriginalFilename().toLowerCase(Locale.ROOT);
        if (!filename.endsWith(".xlsx") && !filename.endsWith(".xls")) {
            throw BizException.badRequest("仅支持 Excel 文件（.xlsx/.xls）");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        try {
            byte[] content = file.getBytes();
            try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
                Sheet sheet = workbook.getSheetAt(0);
                Row headerRow = sheet.getRow(0);
                List<String> header = new ArrayList<>();
                int headerCols = headerRow == null ? 0 : Math.max(headerRow.getLastCellNum(), 0);
                for (int i = 0; i < headerCols; i++) {
                    String text = cellText(headerRow.getCell(i));
                    header.add(text == null ? "" : text.strip());
                }
                Map<String, Integer> indexMap = new HashMap<>();
                for (int i = 0; i < header.size(); i++) {
                    indexMap.put(header.get(i), i);
                }
                if (!indexMap.containsKey("姓名")) {
                    throw BizException.badRequest("表头缺少「姓名」列，请使用导入模板");
                }
                for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) {
                        continue;
                    }
                    int width = Math.max(row.getLastCellNum(), 0);
                    List<String> values = new ArrayList<>();
                    boolean allEmpty = true;
                    for (int c = 0; c < width; c++) {
                        String text = cellText(row.getCell(c));
                        values.add(text);
                        if (text != null && !text.strip().isEmpty()) {
                            allEmpty = false;
                        }
                    }
                    if (allEmpty) {
                        continue;
                    }
                    Map<String, Object> item = new LinkedHashMap<>();
                    for (Map.Entry<String, String> entry : IMPORT_FIELD_MAP.entrySet()) {
                        Integer idx = indexMap.get(entry.getKey());
                        if (idx == null || idx >= values.size()) {
                            continue;
                        }
                        item.put(entry.getValue(), values.get(idx));
                    }
                    rows.add(item);
                }
            }
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            throw BizException.badRequest("文件解析失败，请使用模板格式");
        }
        return importLogRows(user.getId(), rows);
    }

    private static LocalDateTime parseImportTime(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty()) {
            return null;
        }
        String[] patterns = {"uuuu-M-d H:m:s", "uuuu-M-d H:m", "uuuu-M-d", "uuuu/M/d"};
        for (String pattern : patterns) {
            try {
                DateTimeFormatter fmt = DateTimeFormatter.ofPattern(pattern);
                if (pattern.contains("H")) {
                    return LocalDateTime.parse(value, fmt);
                }
                return LocalDate.parse(value, fmt).atStartOfDay();
            } catch (DateTimeParseException ignored) {
                // try next
            }
        }
        return null;
    }

    private User findStudent(int teacherId, String username, String name) {
        if (username != null && !username.isEmpty()) {
            User found = userMapper.selectOne(new LambdaQueryWrapper<User>()
                    .eq(User::getRole, "STUDENT")
                    .eq(User::getTutorId, teacherId)
                    .eq(User::getUsername, username)
                    .last("LIMIT 1"));
            if (found != null) {
                return found;
            }
        }
        if (name != null && !name.isEmpty()) {
            return userMapper.selectOne(new LambdaQueryWrapper<User>()
                    .eq(User::getRole, "STUDENT")
                    .eq(User::getTutorId, teacherId)
                    .eq(User::getName, name)
                    .last("LIMIT 1"));
        }
        return null;
    }

    private Map<String, Object> importLogRows(int teacherId, List<Map<String, Object>> rows) {
        int created = 0;
        List<String> skipped = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int idx = 2;
        for (Map<String, Object> row : rows) {
            String username = pyStrip(row.get("username"));
            String name = pyStrip(row.get("name"));
            String summary = pyStrip(row.get("content_summary"));
            String sceneLabel = pyStrip(row.get("scene"));
            String channelLabel = pyStrip(row.get("channel"));
            String createdAtRaw = pyStrip(row.get("created_at"));

            if (summary.isEmpty()) {
                errors.add("第 " + idx + " 行：内容摘要为空，已跳过");
                idx++;
                continue;
            }
            if (username.isEmpty() && name.isEmpty()) {
                errors.add("第 " + idx + " 行：缺少学号/姓名，无法匹配学生");
                idx++;
                continue;
            }
            User student = findStudent(teacherId, username, name);
            if (student == null) {
                errors.add("第 " + idx + " 行：未匹配到名下学生（" + (username.isEmpty() ? name : username) + "）");
                idx++;
                continue;
            }
            Long duplicate = logMapper.selectCount(new LambdaQueryWrapper<GuardianContactLog>()
                    .eq(GuardianContactLog::getTeacherId, teacherId)
                    .eq(GuardianContactLog::getStudentId, student.getId())
                    .eq(GuardianContactLog::getContentSummary, summary)
                    .eq(GuardianContactLog::getIsDeleted, false));
            if (duplicate != null && duplicate > 0) {
                skipped.add("第 " + idx + " 行：内容重复，已跳过");
                idx++;
                continue;
            }
            String scene = SCENE_FROM_LABEL.getOrDefault(sceneLabel, "other");
            String channel = CHANNEL_FROM_LABEL.getOrDefault(channelLabel, "note");
            GuardianContactLog logRow = new GuardianContactLog();
            logRow.setStudentId(student.getId());
            logRow.setTeacherId(teacherId);
            logRow.setScene(sceneName(scene));
            logRow.setChannel(channelName(channel));
            logRow.setStatus("SENT");
            logRow.setContentSummary(summary);
            logRow.setGuardianId(null);
            logRow.setIsDeleted(false);
            LocalDateTime parsed = parseImportTime(createdAtRaw);
            logRow.setCreatedAt(parsed != null ? parsed.withNano(0) : LocalDateTime.now().withNano(0));
            logMapper.insert(logRow);
            created++;
            idx++;
        }
        log.info("[AUDIT][guardian] import_contact_logs actor={} created={} skipped={} errors={}",
                teacherId, created, skipped.size(), errors.size());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("created", created);
        out.put("skipped", skipped);
        out.put("errors", errors);
        return out;
    }

    // ==================== 只读分享链接 ====================

    public GuardianShareLink getShareLink(int linkId) {
        return shareLinkMapper.selectById(linkId);
    }

    @Transactional
    public Map<String, Object> createShareLink(User user, int logId) {
        GuardianContactLog row = getLog(logId);
        if (row == null) {
            throw BizException.notFound("沟通记录不存在");
        }
        if (!isAdmin(user) && !user.getId().equals(row.getTeacherId())) {
            throw BizException.forbidden("只能为本人创建的记录生成链接");
        }
        if ("CRISIS".equals(row.getScene())) {
            throw BizException.badRequest("危机类记录涉及隐私，禁止生成分享链接");
        }
        LocalDateTime now = LocalDateTime.now().withNano(0);
        byte[] bytes = new byte[24];
        secureRandom.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        GuardianShareLink link = new GuardianShareLink();
        link.setLogId(logId);
        link.setToken(token);
        link.setExpiresAt(now.plusDays(SHARE_LINK_TTL_DAYS));
        link.setRevoked(false);
        link.setViewCount(0);
        link.setLastViewedAt(null);
        link.setCreatedAt(now);
        shareLinkMapper.insert(link);
        log.info("[AUDIT][guardian] create_share_link actor={} log={} link={}", user.getId(), logId, link.getId());
        return serializeLink(link);
    }

    @Transactional
    public Map<String, Object> revokeShareLink(User user, int linkId) {
        GuardianShareLink link = shareLinkMapper.selectById(linkId);
        if (link == null) {
            throw BizException.notFound("链接不存在");
        }
        GuardianContactLog row = getLog(link.getLogId());
        if (row != null && !isAdmin(user) && !user.getId().equals(row.getTeacherId())) {
            throw BizException.forbidden("无权撤销该链接");
        }
        shareLinkMapper.update(null, new LambdaUpdateWrapper<GuardianShareLink>()
                .eq(GuardianShareLink::getId, linkId)
                .set(GuardianShareLink::getRevoked, true));
        link.setRevoked(true);
        log.info("[AUDIT][guardian] revoke_share_link actor={} link={}", user.getId(), linkId);
        return serializeLink(link);
    }

    public Map<String, Object> getLogShareLink(User user, int logId) {
        GuardianContactLog row = getLog(logId);
        if (row == null) {
            throw BizException.notFound("沟通记录不存在");
        }
        if (!isAdmin(user) && !user.getId().equals(row.getTeacherId())) {
            throw BizException.forbidden("无权查看该记录的分享链接");
        }
        GuardianShareLink link = shareLinkMapper.selectOne(new LambdaQueryWrapper<GuardianShareLink>()
                .eq(GuardianShareLink::getLogId, logId)
                .orderByDesc(GuardianShareLink::getId)
                .last("LIMIT 1"));
        return link == null ? null : serializeLink(link);
    }

    public Map<String, Object> resolveSharedLog(String token) {
        GuardianShareLink link = shareLinkMapper.selectOne(new LambdaQueryWrapper<GuardianShareLink>()
                .eq(GuardianShareLink::getToken, token)
                .last("LIMIT 1"));
        if (link == null) {
            throw BizException.notFound("链接不存在或已失效");
        }
        if (Boolean.TRUE.equals(link.getRevoked())) {
            throw new BizException(410, "链接已被撤销");
        }
        LocalDateTime now = LocalDateTime.now();
        if (link.getExpiresAt() != null && link.getExpiresAt().isBefore(now)) {
            throw new BizException(410, "链接已过期");
        }
        GuardianContactLog row = getLog(link.getLogId());
        if (row == null) {
            throw BizException.notFound("链接不存在或已失效");
        }
        boolean firstView = link.getViewCount() == null || link.getViewCount() == 0;
        int nextCount = (link.getViewCount() == null ? 0 : link.getViewCount()) + 1;
        LocalDateTime nowSec = now.withNano(0);
        shareLinkMapper.update(null, new LambdaUpdateWrapper<GuardianShareLink>()
                .eq(GuardianShareLink::getId, link.getId())
                .set(GuardianShareLink::getViewCount, nextCount)
                .set(GuardianShareLink::getLastViewedAt, nowSec));

        if (firstView) {
            try {
                String summary = row.getContentSummary() == null ? "" : row.getContentSummary();
                if (summary.length() > 100) {
                    summary = summary.substring(0, 100);
                }
                notificationService.sendNotification(row.getTeacherId(), "家长已查看沟通记录", summary,
                        NotificationService.TYPE_SYSTEM, "/teacher/care-center?tab=guardian",
                        row.getId(), null, NotificationService.LEVEL_NORMAL);
            } catch (Exception ex) {
                log.warn("家长查看通知失败 log={}: {}", row.getId(), ex.getMessage());
            }
        }

        User teacher = userMapper.selectById(row.getTeacherId());
        String scene = row.getScene() == null ? "other" : row.getScene().toLowerCase(Locale.ROOT);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scene", scene);
        out.put("scene_label", SCENE_LABELS.getOrDefault(scene, "其他"));
        out.put("content_summary", row.getContentSummary());
        out.put("teacher_name", teacher == null || teacher.getName() == null ? "" : teacher.getName());
        out.put("created_at", row.getCreatedAt() == null ? "" : row.getCreatedAt().format(ISO));
        out.put("expires_at", link.getExpiresAt() == null ? "" : link.getExpiresAt().format(ISO));
        return out;
    }

    public static String quoteFilename(String filename) {
        return CrisisService.urlQuote(filename);
    }

    public static DateTimeFormatter dateOut() {
        return DATE_OUT;
    }
}
