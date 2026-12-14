package com.mian02.campus.module.care.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.entity.CareEvent;
import com.mian02.campus.module.care.entity.CareRecord;
import com.mian02.campus.module.care.entity.GuardianContactLog;
import com.mian02.campus.module.care.entity.HomeVisitRecord;
import com.mian02.campus.module.care.entity.PraiseRecord;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.care.mapper.CareEventMapper;
import com.mian02.campus.module.care.mapper.CareRecordMapper;
import com.mian02.campus.module.care.mapper.GuardianContactLogMapper;
import com.mian02.campus.module.care.mapper.HomeVisitRecordMapper;
import com.mian02.campus.module.care.mapper.PraiseRecordMapper;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.mapper.GrowthRecordMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.service.entity.LeaveRequest;
import com.mian02.campus.module.service.mapper.LeaveRequestMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 人文关怀中心：关怀日历 / 家访记录 / 正向激励（对应 Python app/services/care_center_service.py
 * 与 api/care_center.py）。
 *
 * 口径约定：
 * - 枚举列库里存枚举名（BIRTHDAY / PENDING / PHONE 等），出入参小写；
 * - created_at / done_at 对外是 ISO `yyyy-MM-dd'T'HH:mm:ss`，为空时事件与家访分别给 null / 空串；
 * - 家访登记旁路写 guardian_contact_logs（scene=care / channel=note / status=DRAFT）与
 *   growth_records（type=CARE，同学生同标题幂等）。
 */
@Service
@RequiredArgsConstructor
public class CareCenterService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter MONTH_OUT = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter MONTH_IN = DateTimeFormatter.ofPattern("yyyy-M");

    private static final Set<String> EVENT_TYPES = Set.of("BIRTHDAY", "DIFFICULTY", "ACADEMIC", "OTHER");
    private static final Set<String> VISIT_METHODS = Set.of("HOME", "PHONE", "VIDEO", "SCHOOL", "OTHER");
    private static final Set<String> PRAISE_TYPES = Set.of("PRAISE", "BADGE");

    private static final int FREQUENT_LEAVE_THRESHOLD = 3;
    private static final int FREQUENT_LEAVE_WINDOW_DAYS = 30;

    private final CareEventMapper careEventMapper;
    private final CareRecordMapper careRecordMapper;
    private final HomeVisitRecordMapper visitMapper;
    private final PraiseRecordMapper praiseMapper;
    private final AIDialogSummaryMapper alertMapper;
    private final LeaveRequestMapper leaveRequestMapper;
    private final GuardianContactLogMapper guardianContactLogMapper;
    private final GrowthRecordMapper growthRecordMapper;
    private final UserMapper userMapper;
    private final NotificationService notificationService;

    public record CareEventPayload(String eventType, String careMethod, LocalDate eventDate,
                                   String title, String note, Integer studentId) {
    }

    public record HomeVisitPayload(Integer studentId, LocalDate visitDate, String method,
                                   String content, String followUp, Boolean syncToGuardian) {
    }

    public record PraisePayload(Integer studentId, String praiseType, String badgeName,
                                String reason, LocalDate occurredOn) {
    }

    public User requireCurrentUser(int id) {
        User user = userMapper.selectById(id);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }

    private static boolean isAdmin(User user) {
        return "ADMIN".equalsIgnoreCase(user.getRole());
    }

    // ==================== 月份区间 ====================

    private record MonthRange(String month, LocalDate start, LocalDate end) {
    }

    private MonthRange monthRange(String month) {
        LocalDate first = null;
        String key = month;
        if (month != null && !month.isBlank()) {
            try {
                YearMonth ym = YearMonth.parse(month.trim(), MONTH_IN);
                first = ym.atDay(1);
            } catch (DateTimeParseException ignored) {
                first = null;
            }
        }
        if (first == null) {
            first = LocalDate.now().withDayOfMonth(1);
            key = first.format(MONTH_OUT);
        }
        return new MonthRange(key, first, first.withDayOfMonth(first.lengthOfMonth()));
    }

    // ==================== 学生可见性 ====================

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

    private Map<Integer, String> studentNames(Set<Integer> ids) {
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
        for (User row : userMapper.selectBatchIds(clean)) {
            out.put(row.getId(), row.getName());
        }
        return out;
    }

    private String nameOf(Integer studentId) {
        if (studentId == null) {
            return "";
        }
        User user = userMapper.selectById(studentId);
        return user == null || user.getName() == null ? "" : user.getName();
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static String eventTypeName(String value) {
        if (value == null || value.isBlank()) {
            return "OTHER";
        }
        String name = value.trim().toUpperCase(Locale.ROOT);
        return EVENT_TYPES.contains(name) ? name : "OTHER";
    }

    private static String visitMethodName(String value) {
        if (value == null || value.isBlank()) {
            return "PHONE";
        }
        String name = value.trim().toUpperCase(Locale.ROOT);
        return VISIT_METHODS.contains(name) ? name : "PHONE";
    }

    private static String praiseTypeName(String value) {
        if (value == null || value.isBlank()) {
            return "PRAISE";
        }
        String name = value.trim().toUpperCase(Locale.ROOT);
        return PRAISE_TYPES.contains(name) ? name : "PRAISE";
    }

    // ==================== 关怀日历事件 ====================

    private String defaultCareMethod(CareEvent event) {
        String title = event.getTitle() == null ? "" : event.getTitle();
        if (title.startsWith("AI ")) {
            return "AI 关怀";
        }
        String type = lower(event.getEventType());
        if ("birthday".equals(type)) {
            return "生日关怀";
        }
        if ("academic".equals(type)) {
            return "学业帮扶";
        }
        if ("difficulty".equals(type)) {
            return "心理疏导";
        }
        return "谈心谈话";
    }

    public Map<String, Object> serializeEvent(CareEvent event) {
        return serializeEvent(event, nameOf(event.getStudentId()));
    }

    private Map<String, Object> serializeEvent(CareEvent event, String studentName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", event.getId());
        out.put("teacher_id", event.getTeacherId());
        out.put("student_id", event.getStudentId());
        out.put("student_name", studentName == null ? "" : studentName);
        String type = lower(event.getEventType());
        out.put("event_type", type == null ? "other" : type);
        String method = event.getCareMethod();
        out.put("care_method", method == null || method.isBlank() ? defaultCareMethod(event) : method);
        out.put("event_date", event.getEventDate() == null ? null : event.getEventDate().toString());
        out.put("title", event.getTitle());
        out.put("note", event.getNote());
        out.put("auto_generated", Boolean.TRUE.equals(event.getAutoGenerated()));
        String status = lower(event.getStatus());
        out.put("status", status == null ? "pending" : status);
        out.put("done_at", event.getDoneAt() == null ? null : event.getDoneAt().format(ISO));
        out.put("created_at", event.getCreatedAt() == null ? "" : event.getCreatedAt().format(ISO));
        return out;
    }

    public List<Map<String, Object>> listEvents(Integer teacherId, String month, Integer studentId) {
        MonthRange range = monthRange(month);
        LambdaQueryWrapper<CareEvent> wrapper = new LambdaQueryWrapper<CareEvent>()
                .ge(CareEvent::getEventDate, range.start())
                .le(CareEvent::getEventDate, range.end())
                .eq(teacherId != null, CareEvent::getTeacherId, teacherId)
                .eq(studentId != null, CareEvent::getStudentId, studentId)
                .orderByAsc(CareEvent::getEventDate)
                .orderByAsc(CareEvent::getId);
        List<CareEvent> events = careEventMapper.selectList(wrapper);
        Set<Integer> ids = new LinkedHashSet<>();
        for (CareEvent event : events) {
            ids.add(event.getStudentId());
        }
        Map<Integer, String> names = studentNames(ids);
        List<Map<String, Object>> out = new ArrayList<>();
        for (CareEvent event : events) {
            out.add(serializeEvent(event, names.getOrDefault(event.getStudentId(), "")));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> createEvent(User user, CareEventPayload payload) {
        if (payload == null) {
            throw BizException.unprocessable("请求体不能为空");
        }
        if (payload.eventDate() == null) {
            throw BizException.unprocessable("event_date 不能为空");
        }
        String title = payload.title();
        if (title == null || title.isEmpty() || title.length() > 200) {
            throw BizException.unprocessable("title 长度必须在 1..200 之间");
        }
        String careMethod = payload.careMethod() == null ? null : payload.careMethod().trim();
        if (careMethod != null && careMethod.length() > 30) {
            throw BizException.unprocessable("care_method 长度不能超过 30");
        }
        assertStudentVisible(user, payload.studentId());

        CareEvent event = new CareEvent();
        event.setTeacherId(user.getId());
        event.setStudentId(payload.studentId());
        event.setEventType(eventTypeName(payload.eventType()));
        event.setCareMethod(careMethod == null || careMethod.isEmpty() ? null : careMethod);
        event.setEventDate(payload.eventDate());
        event.setTitle(title);
        event.setNote(payload.note());
        event.setAutoGenerated(false);
        event.setStatus("PENDING");
        careEventMapper.insert(event);

        if (payload.studentId() != null) {
            notifyStudent(payload.studentId(), "老师为你记录了一条关怀事项",
                    "「" + title + "」已记录，可在「我的关怀」查看。", event.getId());
        }
        return serializeEvent(careEventMapper.selectById(event.getId()));
    }

    @Transactional
    public Map<String, Object> updateEventStatus(User user, int eventId, String status) {
        CareEvent event = careEventMapper.selectOne(new LambdaQueryWrapper<CareEvent>()
                .eq(CareEvent::getId, eventId)
                .eq(CareEvent::getTeacherId, user.getId())
                .last("LIMIT 1"));
        if (event == null) {
            throw BizException.notFound("关怀事项不存在");
        }
        String target = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        if (!"DONE".equals(target) && !"PENDING".equals(target)) {
            target = "DONE";
        }
        // 恢复 pending 时必须显式把 done_at 置空（updateById 会忽略 null 字段）
        careEventMapper.update(null, new LambdaUpdateWrapper<CareEvent>()
                .eq(CareEvent::getId, eventId)
                .set(CareEvent::getStatus, target)
                .set(CareEvent::getDoneAt, "DONE".equals(target) ? LocalDateTime.now() : null));
        return serializeEvent(careEventMapper.selectById(eventId));
    }

    @Transactional
    public Map<String, Object> deleteEvent(User user, int eventId) {
        CareEvent event = careEventMapper.selectOne(new LambdaQueryWrapper<CareEvent>()
                .eq(CareEvent::getId, eventId)
                .eq(CareEvent::getTeacherId, user.getId())
                .last("LIMIT 1"));
        if (event == null) {
            throw BizException.notFound("关怀事项不存在");
        }
        careEventMapper.deleteById(eventId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已删除");
        return out;
    }

    private List<Integer> myStudentIds(int teacherId) {
        List<Integer> ids = new ArrayList<>();
        for (User user : userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT")
                .eq(User::getTutorId, teacherId))) {
            ids.add(user.getId());
        }
        return ids;
    }

    @Transactional
    public int generateEvents(int teacherId, String month) {
        MonthRange range = monthRange(month);
        List<Integer> studentIds = myStudentIds(teacherId);
        if (studentIds.isEmpty()) {
            return 0;
        }
        LocalDate today = LocalDate.now();
        LocalDate eventDay = (!today.isBefore(range.start()) && !today.isAfter(range.end())) ? today : range.start();
        int created = 0;

        List<AIDialogSummary> alerts = alertMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .in(AIDialogSummary::getStudentId, studentIds)
                .eq(AIDialogSummary::getResolved, false));
        Set<Integer> seenAcademic = new LinkedHashSet<>();
        for (AIDialogSummary alert : alerts) {
            String level = lower(alert.getLevel());
            if (!"moderate".equals(level) && !"severe".equals(level)) {
                continue;
            }
            if (!seenAcademic.add(alert.getStudentId())) {
                continue;
            }
            if (autoEventExists(teacherId, alert.getStudentId(), "ACADEMIC", eventDay)) {
                continue;
            }
            User student = userMapper.selectById(alert.getStudentId());
            String name = student == null || student.getName() == null ? "学生" : student.getName();
            insertAutoEvent(teacherId, alert.getStudentId(), "ACADEMIC",
                    "学业/心理预警跟进：" + name, "存在未处理的危机预警，建议本周内安排谈心", eventDay);
            created++;
        }

        LocalDateTime windowStart = LocalDateTime.now().minusDays(FREQUENT_LEAVE_WINDOW_DAYS);
        List<LeaveRequest> leaves = leaveRequestMapper.selectList(new LambdaQueryWrapper<LeaveRequest>()
                .in(LeaveRequest::getStudentId, studentIds)
                .ge(LeaveRequest::getCreatedAt, windowStart)
                .ne(LeaveRequest::getStatus, "REJECTED"));
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        for (LeaveRequest leave : leaves) {
            counts.merge(leave.getStudentId(), 1, Integer::sum);
        }
        for (Map.Entry<Integer, Integer> entry : counts.entrySet()) {
            if (entry.getValue() < FREQUENT_LEAVE_THRESHOLD) {
                continue;
            }
            Integer sid = entry.getKey();
            if (autoEventExists(teacherId, sid, "DIFFICULTY", eventDay)) {
                continue;
            }
            User student = userMapper.selectById(sid);
            String name = student == null || student.getName() == null ? "学生" : student.getName();
            insertAutoEvent(teacherId, sid, "DIFFICULTY", "困难学生关注：" + name,
                    "近" + FREQUENT_LEAVE_WINDOW_DAYS + "天请假 " + entry.getValue() + " 次，建议了解家庭与学业状况",
                    eventDay);
            created++;
        }
        return created;
    }

    private boolean autoEventExists(int teacherId, int studentId, String eventType, LocalDate day) {
        return careEventMapper.selectCount(new LambdaQueryWrapper<CareEvent>()
                .eq(CareEvent::getTeacherId, teacherId)
                .eq(CareEvent::getStudentId, studentId)
                .eq(CareEvent::getEventType, eventType)
                .eq(CareEvent::getEventDate, day)
                .eq(CareEvent::getAutoGenerated, true)) > 0;
    }

    private void insertAutoEvent(int teacherId, int studentId, String eventType, String title,
                                 String note, LocalDate eventDay) {
        CareEvent event = new CareEvent();
        event.setTeacherId(teacherId);
        event.setStudentId(studentId);
        event.setEventType(eventType);
        event.setEventDate(eventDay);
        event.setTitle(title);
        event.setNote(note);
        event.setAutoGenerated(true);
        event.setStatus("PENDING");
        careEventMapper.insert(event);
    }

    // ==================== 家访记录 ====================

    public Map<String, Object> serializeVisit(HomeVisitRecord record) {
        return serializeVisit(record, nameOf(record.getStudentId()));
    }

    private Map<String, Object> serializeVisit(HomeVisitRecord record, String studentName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", record.getId());
        out.put("student_id", record.getStudentId());
        out.put("student_name", studentName == null ? "" : studentName);
        out.put("teacher_id", record.getTeacherId());
        out.put("visit_date", record.getVisitDate() == null ? null : record.getVisitDate().toString());
        String method = lower(record.getMethod());
        out.put("method", method == null ? "phone" : method);
        out.put("content", record.getContent());
        out.put("follow_up", record.getFollowUp());
        String status = lower(record.getFollowUpStatus());
        out.put("follow_up_status", status == null ? "pending" : status);
        out.put("follow_up_done_at",
                record.getFollowUpDoneAt() == null ? "" : record.getFollowUpDoneAt().format(ISO));
        out.put("created_at", record.getCreatedAt() == null ? "" : record.getCreatedAt().format(ISO));
        return out;
    }

    public List<Map<String, Object>> listVisits(Integer teacherId, Integer studentId) {
        LambdaQueryWrapper<HomeVisitRecord> wrapper = new LambdaQueryWrapper<HomeVisitRecord>()
                .eq(HomeVisitRecord::getIsDeleted, false)
                .eq(teacherId != null, HomeVisitRecord::getTeacherId, teacherId)
                .eq(studentId != null, HomeVisitRecord::getStudentId, studentId)
                .orderByDesc(HomeVisitRecord::getVisitDate)
                .orderByDesc(HomeVisitRecord::getId)
                .last("LIMIT 100");
        List<HomeVisitRecord> records = visitMapper.selectList(wrapper);
        Set<Integer> ids = new LinkedHashSet<>();
        for (HomeVisitRecord record : records) {
            ids.add(record.getStudentId());
        }
        Map<Integer, String> names = studentNames(ids);
        List<Map<String, Object>> out = new ArrayList<>();
        for (HomeVisitRecord record : records) {
            out.add(serializeVisit(record, names.getOrDefault(record.getStudentId(), "")));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> createVisit(User user, HomeVisitPayload payload) {
        if (payload == null || payload.studentId() == null) {
            throw BizException.unprocessable("student_id 不能为空");
        }
        if (payload.visitDate() == null) {
            throw BizException.unprocessable("visit_date 不能为空");
        }
        if (payload.content() == null || payload.content().isEmpty()) {
            throw BizException.unprocessable("content 不能为空");
        }
        assertStudentVisible(user, payload.studentId());

        HomeVisitRecord record = new HomeVisitRecord();
        record.setStudentId(payload.studentId());
        record.setTeacherId(user.getId());
        record.setVisitDate(payload.visitDate());
        record.setMethod(visitMethodName(payload.method()));
        record.setContent(payload.content());
        record.setFollowUp(payload.followUp());
        record.setFollowUpStatus("PENDING");
        record.setIsDeleted(false);
        visitMapper.insert(record);

        if (Boolean.TRUE.equals(payload.syncToGuardian())) {
            syncVisitToGuardian(record);
        }
        notifyStudent(payload.studentId(), "老师记录了对你的关怀",
                payload.visitDate() + " 的家访已记录，记得查看老师的关心与后续安排。", record.getId());
        syncHomeVisit(record);
        return serializeVisit(visitMapper.selectById(record.getId()));
    }

    /** 家访同步进家校沟通台账（scene=care / channel=note / status=DRAFT）。 */
    private void syncVisitToGuardian(HomeVisitRecord record) {
        GuardianContactLog log = new GuardianContactLog();
        log.setStudentId(record.getStudentId());
        log.setGuardianId(null);
        log.setTeacherId(record.getTeacherId());
        log.setScene("CARE");
        log.setChannel("NOTE");
        log.setStatus("DRAFT");
        log.setContentSummary("家访（" + record.getVisitDate() + "）：" + record.getContent());
        log.setIsDeleted(false);
        guardianContactLogMapper.insert(log);
    }

    /** 家访登记 → care 成长记录（同学生同标题幂等）。 */
    private void syncHomeVisit(HomeVisitRecord record) {
        if (record.getStudentId() == null) {
            return;
        }
        String title = "家访记录（" + record.getVisitDate() + "）";
        if (growthRecordMapper.selectCount(new LambdaQueryWrapper<GrowthRecord>()
                .eq(GrowthRecord::getStudentId, record.getStudentId())
                .eq(GrowthRecord::getType, "CARE")
                .eq(GrowthRecord::getTitle, title)) > 0) {
            return;
        }
        GrowthRecord growth = new GrowthRecord();
        growth.setStudentId(record.getStudentId());
        growth.setType("CARE");
        growth.setTitle(title.length() > 200 ? title.substring(0, 200) : title);
        growth.setDescription(record.getContent());
        growth.setDate(record.getVisitDate());
        growthRecordMapper.insert(growth);
    }

    @Transactional
    public Map<String, Object> updateVisit(User user, int visitId, Map<String, Object> payload) {
        LambdaQueryWrapper<HomeVisitRecord> wrapper = new LambdaQueryWrapper<HomeVisitRecord>()
                .eq(HomeVisitRecord::getId, visitId)
                .eq(HomeVisitRecord::getIsDeleted, false)
                .eq(!isAdmin(user), HomeVisitRecord::getTeacherId, user.getId());
        HomeVisitRecord record = visitMapper.selectOne(wrapper.last("LIMIT 1"));
        if (record == null) {
            throw BizException.notFound("家访记录不存在");
        }
        boolean changedToDone = false;
        LambdaUpdateWrapper<HomeVisitRecord> update = new LambdaUpdateWrapper<HomeVisitRecord>()
                .eq(HomeVisitRecord::getId, visitId);
        if (payload != null) {
            Object content = payload.get("content");
            if (content instanceof String text && text.isEmpty()) {
                throw BizException.unprocessable("content 不能为空");
            }
            if (content != null) {
                update.set(HomeVisitRecord::getContent, String.valueOf(content));
            }
            if (payload.containsKey("follow_up")) {
                Object followUp = payload.get("follow_up");
                update.set(HomeVisitRecord::getFollowUp, followUp == null ? null : String.valueOf(followUp));
            }
            Object rawStatus = payload.get("follow_up_status");
            String status = rawStatus == null ? null : String.valueOf(rawStatus).trim().toUpperCase(Locale.ROOT);
            if (status != null && ("DONE".equals(status) || "PENDING".equals(status))) {
                changedToDone = "DONE".equals(status) && !"DONE".equals(record.getFollowUpStatus());
                update.set(HomeVisitRecord::getFollowUpStatus, status)
                        .set(HomeVisitRecord::getFollowUpDoneAt,
                                "DONE".equals(status) ? LocalDateTime.now() : null);
            }
        }
        visitMapper.update(null, update);
        if (changedToDone) {
            notifyStudent(record.getStudentId(), "老师的回访已完成",
                    "老师已完成本次家访回访，后续安排可在关怀中心查看。", record.getId());
        }
        return serializeVisit(visitMapper.selectById(visitId));
    }

    @Transactional
    public Map<String, Object> deleteVisit(User user, int visitId) {
        HomeVisitRecord record = visitMapper.selectOne(new LambdaQueryWrapper<HomeVisitRecord>()
                .eq(HomeVisitRecord::getId, visitId)
                .eq(HomeVisitRecord::getTeacherId, user.getId())
                .eq(HomeVisitRecord::getIsDeleted, false)
                .last("LIMIT 1"));
        if (record == null) {
            throw BizException.notFound("家访记录不存在");
        }
        record.setIsDeleted(true);
        visitMapper.updateById(record);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已删除");
        return out;
    }

    // ==================== 正向激励 ====================

    public Map<String, Object> serializePraise(PraiseRecord record) {
        return serializePraise(record, nameOf(record.getStudentId()));
    }

    private Map<String, Object> serializePraise(PraiseRecord record, String studentName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", record.getId());
        out.put("student_id", record.getStudentId());
        out.put("student_name", studentName == null ? "" : studentName);
        out.put("teacher_id", record.getTeacherId());
        String type = lower(record.getPraiseType());
        out.put("praise_type", type == null ? "praise" : type);
        out.put("badge_name", record.getBadgeName());
        out.put("reason", record.getReason());
        out.put("occurred_on", record.getOccurredOn() == null ? null : record.getOccurredOn().toString());
        out.put("created_at", record.getCreatedAt() == null ? "" : record.getCreatedAt().format(ISO));
        return out;
    }

    public List<Map<String, Object>> listPraises(Integer teacherId, Integer studentId) {
        LambdaQueryWrapper<PraiseRecord> wrapper = new LambdaQueryWrapper<PraiseRecord>()
                .eq(PraiseRecord::getIsDeleted, false)
                .eq(teacherId != null, PraiseRecord::getTeacherId, teacherId)
                .eq(studentId != null, PraiseRecord::getStudentId, studentId)
                .orderByDesc(PraiseRecord::getOccurredOn)
                .orderByDesc(PraiseRecord::getId)
                .last("LIMIT 100");
        List<PraiseRecord> records = praiseMapper.selectList(wrapper);
        Set<Integer> ids = new LinkedHashSet<>();
        for (PraiseRecord record : records) {
            ids.add(record.getStudentId());
        }
        Map<Integer, String> names = studentNames(ids);
        List<Map<String, Object>> out = new ArrayList<>();
        for (PraiseRecord record : records) {
            out.add(serializePraise(record, names.getOrDefault(record.getStudentId(), "")));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> createPraise(User user, PraisePayload payload) {
        if (payload == null || payload.studentId() == null) {
            throw BizException.unprocessable("student_id 不能为空");
        }
        if (payload.reason() == null || payload.reason().isEmpty()) {
            throw BizException.unprocessable("reason 不能为空");
        }
        if (payload.badgeName() != null && payload.badgeName().length() > 50) {
            throw BizException.unprocessable("badge_name 长度不能超过 50");
        }
        assertStudentVisible(user, payload.studentId());

        PraiseRecord record = new PraiseRecord();
        record.setStudentId(payload.studentId());
        record.setTeacherId(user.getId());
        record.setPraiseType(praiseTypeName(payload.praiseType()));
        record.setBadgeName(payload.badgeName());
        record.setReason(payload.reason());
        record.setOccurredOn(payload.occurredOn() == null ? LocalDate.now() : payload.occurredOn());
        record.setIsDeleted(false);
        praiseMapper.insert(record);

        String label = record.getBadgeName() == null || record.getBadgeName().isEmpty()
                ? "正向激励" : record.getBadgeName();
        notifyStudent(payload.studentId(), "你收到了一条正向激励",
                "老师为你送上「" + label + "」：" + payload.reason(), record.getId());
        return serializePraise(praiseMapper.selectById(record.getId()));
    }

    @Transactional
    public Map<String, Object> deletePraise(User user, int praiseId) {
        PraiseRecord record = praiseMapper.selectOne(new LambdaQueryWrapper<PraiseRecord>()
                .eq(PraiseRecord::getId, praiseId)
                .eq(PraiseRecord::getTeacherId, user.getId())
                .eq(PraiseRecord::getIsDeleted, false)
                .last("LIMIT 1"));
        if (record == null) {
            throw BizException.notFound("激励记录不存在");
        }
        record.setIsDeleted(true);
        praiseMapper.updateById(record);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已删除");
        return out;
    }

    // ==================== 概览 ====================

    public Map<String, Object> overview(String month) {
        MonthRange range = monthRange(month);
        LocalDate today = LocalDate.now();

        long eventCount = careEventMapper.selectCount(new LambdaQueryWrapper<CareEvent>()
                .ge(CareEvent::getEventDate, range.start())
                .le(CareEvent::getEventDate, range.end()));
        long visitCount = visitMapper.selectCount(new LambdaQueryWrapper<HomeVisitRecord>()
                .eq(HomeVisitRecord::getIsDeleted, false)
                .ge(HomeVisitRecord::getVisitDate, range.start())
                .le(HomeVisitRecord::getVisitDate, range.end()));
        long praiseCount = praiseMapper.selectCount(new LambdaQueryWrapper<PraiseRecord>()
                .eq(PraiseRecord::getIsDeleted, false)
                .ge(PraiseRecord::getOccurredOn, range.start())
                .le(PraiseRecord::getOccurredOn, range.end()));
        long pendingVisits = visitMapper.selectCount(new LambdaQueryWrapper<HomeVisitRecord>()
                .eq(HomeVisitRecord::getIsDeleted, false)
                .ge(HomeVisitRecord::getVisitDate, range.start())
                .le(HomeVisitRecord::getVisitDate, range.end())
                .eq(HomeVisitRecord::getFollowUpStatus, "PENDING"));
        long closedVisits = visitMapper.selectCount(new LambdaQueryWrapper<HomeVisitRecord>()
                .eq(HomeVisitRecord::getIsDeleted, false)
                .ge(HomeVisitRecord::getVisitDate, range.start())
                .le(HomeVisitRecord::getVisitDate, range.end())
                .eq(HomeVisitRecord::getFollowUpStatus, "DONE"));
        long upcomingEvents = careEventMapper.selectCount(new LambdaQueryWrapper<CareEvent>()
                .ge(CareEvent::getEventDate, today));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("month", range.month());
        out.put("event_count", eventCount);
        out.put("visit_count", visitCount);
        out.put("praise_count", praiseCount);
        out.put("pending_events", pendingVisits);
        out.put("upcoming_events", upcomingEvents);
        out.put("closed_visit_count", closedVisits);
        return out;
    }

    // ==================== 学生端「我的关怀」 ====================

    /** 学生端只读数据：激励 + 非私密关怀记录 + 家访 + 教师可见事件（对应 list_student_care）。 */
    public Map<String, Object> studentCare(int studentId) {
        List<PraiseRecord> praiseRows = praiseMapper.selectList(new LambdaQueryWrapper<PraiseRecord>()
                .eq(PraiseRecord::getStudentId, studentId)
                .eq(PraiseRecord::getIsDeleted, false)
                .orderByDesc(PraiseRecord::getOccurredOn)
                .orderByDesc(PraiseRecord::getId));
        List<CareRecord> recordRows = careRecordMapper.selectList(new LambdaQueryWrapper<CareRecord>()
                .eq(CareRecord::getStudentId, studentId)
                .eq(CareRecord::getIsDeleted, false)
                .eq(CareRecord::getIsPrivate, false)
                .orderByDesc(CareRecord::getCreatedAt)
                .orderByDesc(CareRecord::getId));
        List<HomeVisitRecord> visitRows = visitMapper.selectList(new LambdaQueryWrapper<HomeVisitRecord>()
                .eq(HomeVisitRecord::getStudentId, studentId)
                .eq(HomeVisitRecord::getIsDeleted, false)
                .orderByDesc(HomeVisitRecord::getVisitDate)
                .orderByDesc(HomeVisitRecord::getId));
        List<CareEvent> eventRows = careEventMapper.selectList(new LambdaQueryWrapper<CareEvent>()
                .eq(CareEvent::getStudentId, studentId)
                .eq(CareEvent::getAutoGenerated, false)
                .orderByDesc(CareEvent::getEventDate)
                .orderByDesc(CareEvent::getId));

        Set<Integer> teacherIds = new LinkedHashSet<>();
        for (PraiseRecord row : praiseRows) {
            teacherIds.add(row.getTeacherId());
        }
        for (CareRecord row : recordRows) {
            teacherIds.add(row.getTeacherId());
        }
        for (HomeVisitRecord row : visitRows) {
            teacherIds.add(row.getTeacherId());
        }
        for (CareEvent row : eventRows) {
            teacherIds.add(row.getTeacherId());
        }
        Map<Integer, String> names = studentNames(teacherIds);

        List<Map<String, Object>> praises = new ArrayList<>();
        for (PraiseRecord row : praiseRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.getId());
            String type = lower(row.getPraiseType());
            item.put("praise_type", type == null ? "praise" : type);
            item.put("badge_name", row.getBadgeName());
            item.put("reason", row.getReason());
            item.put("occurred_on", row.getOccurredOn() == null ? null : row.getOccurredOn().toString());
            item.put("acknowledged_at",
                    row.getAcknowledgedAt() == null ? null : row.getAcknowledgedAt().format(ISO));
            item.put("teacher_name", names.getOrDefault(row.getTeacherId(), ""));
            praises.add(item);
        }

        List<Map<String, Object>> records = new ArrayList<>();
        for (CareRecord row : recordRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.getId());
            String type = lower(row.getRecordType());
            item.put("record_type", type == null ? "care" : type);
            item.put("content", row.getContent());
            item.put("created_at", row.getCreatedAt() == null ? "" : row.getCreatedAt().format(ISO));
            item.put("teacher_name", names.getOrDefault(row.getTeacherId(), ""));
            records.add(item);
        }

        List<Map<String, Object>> visits = new ArrayList<>();
        for (HomeVisitRecord row : visitRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.getId());
            item.put("visit_date", row.getVisitDate() == null ? null : row.getVisitDate().toString());
            String method = lower(row.getMethod());
            item.put("method", method == null ? "phone" : method);
            item.put("content", row.getContent());
            item.put("follow_up", row.getFollowUp());
            String status = lower(row.getFollowUpStatus());
            item.put("follow_up_status", status == null ? "pending" : status);
            item.put("teacher_name", names.getOrDefault(row.getTeacherId(), ""));
            visits.add(item);
        }

        List<Map<String, Object>> events = new ArrayList<>();
        for (CareEvent row : eventRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.getId());
            String type = lower(row.getEventType());
            item.put("event_type", type == null ? "other" : type);
            String method = row.getCareMethod();
            item.put("care_method", method == null || method.isBlank() ? defaultCareMethod(row) : method);
            item.put("event_date", row.getEventDate() == null ? null : row.getEventDate().toString());
            item.put("title", row.getTitle());
            item.put("note", row.getNote());
            String status = lower(row.getStatus());
            item.put("status", status == null ? "pending" : status);
            item.put("done_at", row.getDoneAt() == null ? null : row.getDoneAt().format(ISO));
            item.put("teacher_name", names.getOrDefault(row.getTeacherId(), ""));
            events.add(item);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("praises", praises.size());
        summary.put("visits", visits.size());
        summary.put("records", records.size());
        summary.put("events", events.size());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("praises", praises);
        out.put("records", records);
        out.put("visits", visits);
        out.put("events", events);
        out.put("summary", summary);
        return out;
    }

    /** 学生确认收到激励：只能确认自己的记录，重复确认幂等（对应 acknowledge_praise）。 */
    @Transactional
    public boolean acknowledgePraise(int studentId, int praiseId) {
        PraiseRecord row = praiseMapper.selectOne(new LambdaQueryWrapper<PraiseRecord>()
                .eq(PraiseRecord::getId, praiseId)
                .eq(PraiseRecord::getStudentId, studentId)
                .eq(PraiseRecord::getIsDeleted, false)
                .last("LIMIT 1"));
        if (row == null) {
            return false;
        }
        if (row.getAcknowledgedAt() == null) {
            row.setAcknowledgedAt(LocalDateTime.now());
            praiseMapper.updateById(row);
        }
        return true;
    }

    // ==================== 通知旁路 ====================

    private void notifyStudent(Integer studentId, String title, String content, Integer relatedId) {
        if (studentId == null) {
            return;
        }
        notificationService.sendNotification(studentId, title, content,
                NotificationService.TYPE_SYSTEM, "/student/care", relatedId, null, null);
    }
}
