package com.mian02.campus.module.care.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.care.entity.CareRecord;
import com.mian02.campus.module.care.mapper.CareRecordMapper;
import com.mian02.campus.module.plan.service.LearningEventService;
import com.mian02.campus.module.service.entity.TeacherTask;
import com.mian02.campus.module.service.mapper.TeacherTaskMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 教师侧写记录（对应 Python api/care_record.py + services/care_record_service.py）：
 * 关怀记录 / 谈心谈话 / 评语，同时作为「我的工作量」唯一数据源。
 */
@Service
@RequiredArgsConstructor
public class CareRecordService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final Set<String> RECORD_TYPES = Set.of("CARE", "TALK", "COMMENT");

    private final CareRecordMapper recordMapper;
    private final UserMapper userMapper;
    private final TeacherTaskMapper teacherTaskMapper;
    private final LearningEventService learningEventService;

    public record CareRecordPayload(Integer studentId, String recordType, String content,
                                    Boolean isPrivate, Integer taskId) {
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static String recordTypeName(String value) {
        if (value == null || value.isBlank()) {
            return "CARE";
        }
        String name = value.trim().toUpperCase(Locale.ROOT);
        return RECORD_TYPES.contains(name) ? name : "CARE";
    }

    public User requireCurrentUser(int id) {
        User user = userMapper.selectById(id);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }

    /** 教师只能操作本人名下学生；管理员不受限（与 Python _assert_student_visible 一致）。 */
    public void assertStudentVisible(User user, Integer studentId) {
        if (studentId == null || "ADMIN".equalsIgnoreCase(user.getRole())) {
            return;
        }
        User student = userMapper.selectById(studentId);
        if (student == null) {
            throw BizException.notFound("学生不存在");
        }
        if (student.getTutorId() == null || !student.getTutorId().equals(user.getId())) {
            throw BizException.forbidden("无权访问该学生档案");
        }
    }

    private record NamePair(Map<Integer, String> students, Map<Integer, String> teachers) {
    }

    private NamePair names(List<CareRecord> records) {
        Set<Integer> ids = new LinkedHashSet<>();
        for (CareRecord record : records) {
            ids.add(record.getStudentId());
            ids.add(record.getTeacherId());
        }
        Map<Integer, String> mapping = new HashMap<>();
        if (!ids.isEmpty()) {
            for (User user : userMapper.selectBatchIds(ids)) {
                mapping.put(user.getId(), user.getName());
            }
        }
        return new NamePair(mapping, mapping);
    }

    private Map<String, Object> serialize(CareRecord record, String studentName, String teacherName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", record.getId());
        out.put("student_id", record.getStudentId());
        out.put("student_name", studentName == null ? "" : studentName);
        out.put("teacher_id", record.getTeacherId());
        out.put("teacher_name", teacherName == null ? "" : teacherName);
        String type = lower(record.getRecordType());
        out.put("record_type", type == null ? "care" : type);
        out.put("content", record.getContent());
        out.put("is_private", record.getIsPrivate());
        out.put("task_id", record.getTaskId());
        out.put("created_at", record.getCreatedAt() == null ? "" : record.getCreatedAt().format(ISO));
        return out;
    }

    public Map<String, Object> serializeFull(CareRecord record) {
        NamePair names = names(List.of(record));
        return serialize(record, names.students().getOrDefault(record.getStudentId(), ""),
                names.teachers().getOrDefault(record.getTeacherId(), ""));
    }

    // ==================== 工作量 ====================

    public Map<String, Object> workloadStats(int teacherId) {
        List<CareRecord> rows = recordMapper.selectList(new LambdaQueryWrapper<CareRecord>()
                .eq(CareRecord::getTeacherId, teacherId)
                .eq(CareRecord::getIsDeleted, false));
        int care = 0;
        int talk = 0;
        int comment = 0;
        for (CareRecord row : rows) {
            String type = lower(row.getRecordType());
            if ("care".equals(type)) {
                care++;
            } else if ("talk".equals(type)) {
                talk++;
            } else if ("comment".equals(type)) {
                comment++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("care", care);
        out.put("talk", talk);
        out.put("comment", comment);
        out.put("total", care + talk + comment);
        return out;
    }

    // ==================== 列表 / 增删改 ====================

    public List<Map<String, Object>> listRecords(Integer studentId, Integer teacherId, String recordType,
                                                 int limit, int offset) {
        LambdaQueryWrapper<CareRecord> wrapper = new LambdaQueryWrapper<CareRecord>()
                .eq(CareRecord::getIsDeleted, false)
                .eq(studentId != null, CareRecord::getStudentId, studentId)
                .eq(teacherId != null, CareRecord::getTeacherId, teacherId)
                .eq(recordType != null && !recordType.isBlank(), CareRecord::getRecordType,
                        recordTypeName(recordType))
                .orderByDesc(CareRecord::getCreatedAt)
                .orderByDesc(CareRecord::getId)
                .last("LIMIT " + limit + " OFFSET " + offset);
        List<CareRecord> records = recordMapper.selectList(wrapper);
        NamePair names = names(records);
        List<Map<String, Object>> out = new ArrayList<>();
        for (CareRecord record : records) {
            out.add(serialize(record, names.students().getOrDefault(record.getStudentId(), ""),
                    names.teachers().getOrDefault(record.getTeacherId(), "")));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> createRecord(User user, CareRecordPayload payload) {
        if (payload == null || payload.studentId() == null) {
            throw BizException.unprocessable("student_id 不能为空");
        }
        if (payload.content() == null || payload.content().isEmpty()) {
            throw BizException.unprocessable("content 不能为空");
        }
        assertStudentVisible(user, payload.studentId());

        CareRecord record = new CareRecord();
        record.setStudentId(payload.studentId());
        record.setTeacherId(user.getId());
        record.setRecordType(recordTypeName(payload.recordType()));
        record.setContent(payload.content());
        record.setIsPrivate(payload.isPrivate() == null ? Boolean.TRUE : payload.isPrivate());
        record.setTaskId(payload.taskId());
        record.setIsDeleted(false);
        recordMapper.insert(record);

        if (payload.taskId() != null) {
            closeTask(user.getId(), payload.taskId());
        }
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("record_type", payload.recordType());
        context.put("student_id", payload.studentId());
        learningEventService.emit(user.getId(), "care.record", "care_record", record.getId(), null, context);
        return serializeFull(recordMapper.selectById(record.getId()));
    }

    /** 由任务触发的记录：pending / contacted 推进到 cared（状态机非法流转时静默跳过）。 */
    private void closeTask(int teacherId, int taskId) {
        TeacherTask task = teacherTaskMapper.selectOne(new LambdaQueryWrapper<TeacherTask>()
                .eq(TeacherTask::getId, taskId)
                .eq(TeacherTask::getTeacherId, teacherId)
                .last("LIMIT 1"));
        if (task == null) {
            return;
        }
        String status = task.getStatus() == null ? "" : task.getStatus().toUpperCase(Locale.ROOT);
        if (!"PENDING".equals(status) && !"CONTACTED".equals(status)) {
            return;
        }
        task.setStatus("CARED");
        task.setUpdatedAt(LocalDateTime.now());
        teacherTaskMapper.updateById(task);
    }

    @Transactional
    public Map<String, Object> updateRecord(User user, int recordId, Map<String, Object> payload) {
        CareRecord record = getRecord(recordId);
        if (record == null) {
            throw BizException.notFound("记录不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(user.getRole())
                && (record.getTeacherId() == null || !record.getTeacherId().equals(user.getId()))) {
            throw BizException.forbidden("只能修改本人撰写的记录");
        }
        if (payload != null) {
            Object content = payload.get("content");
            if (content instanceof String text && text.isEmpty()) {
                throw BizException.unprocessable("content 不能为空");
            }
            if (content != null) {
                record.setContent(String.valueOf(content));
            }
            Object isPrivate = payload.get("is_private");
            if (isPrivate instanceof Boolean flag) {
                record.setIsPrivate(flag);
            }
        }
        record.setUpdatedAt(LocalDateTime.now());
        recordMapper.updateById(record);
        return serializeFull(recordMapper.selectById(recordId));
    }

    @Transactional
    public Map<String, Object> deleteRecord(User user, int recordId) {
        CareRecord record = getRecord(recordId);
        if (record == null) {
            throw BizException.notFound("记录不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(user.getRole())
                && (record.getTeacherId() == null || !record.getTeacherId().equals(user.getId()))) {
            throw BizException.forbidden("只能删除本人撰写的记录");
        }
        record.setIsDeleted(true);
        record.setUpdatedAt(LocalDateTime.now());
        recordMapper.updateById(record);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已删除");
        return out;
    }

    private CareRecord getRecord(int recordId) {
        return recordMapper.selectOne(new LambdaQueryWrapper<CareRecord>()
                .eq(CareRecord::getId, recordId)
                .eq(CareRecord::getIsDeleted, false)
                .last("LIMIT 1"));
    }
}
