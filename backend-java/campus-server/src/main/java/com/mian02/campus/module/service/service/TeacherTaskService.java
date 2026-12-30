package com.mian02.campus.module.service.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.mapper.GrowthRecordMapper;
import com.mian02.campus.module.service.entity.TeacherTask;
import com.mian02.campus.module.service.mapper.TeacherTaskMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 教师待办任务服务（对应 Python app/services/teacher_task_service.py）：
 * - createTask 幂等建任务（P3 起被学业预警/请假/关怀/危机等模块复用）；
 * - P10 补齐接口层：列表/概览/更新（状态机）/删除/序列化；
 * - 办结（done）→ 旁路写「跟进办结 · {title}」成长档案（对应 growth_sync.sync_task_done）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeacherTaskService {

    private static final Set<String> OPEN_STATUSES = Set.of("PENDING", "CONTACTED", "CARED");
    private static final Set<String> STATUSES = Set.of("PENDING", "CONTACTED", "CARED", "DONE", "EXPIRED");
    private static final Set<String> PRIORITIES = Set.of("HIGH", "MID", "LOW");
    private static final Set<String> SOURCE_TYPES = Set.of(
            "AI_SUGGEST", "FOLLOW_UP", "APPROVAL", "CARE_PLAN", "ALERT", "MANUAL", "ADMIN");

    /** 允许的状态流转：防止接口把任务改成非法状态（键值均为枚举名大写）。 */
    private static final Map<String, Set<String>> ALLOWED_TRANSITIONS = Map.of(
            "PENDING", Set.of("CONTACTED", "CARED", "DONE", "EXPIRED"),
            "CONTACTED", Set.of("CARED", "DONE", "PENDING"),
            "CARED", Set.of("DONE", "PENDING"),
            "DONE", Set.of("PENDING"),
            "EXPIRED", Set.of("PENDING", "DONE"));

    private static final DateTimeFormatter ISO_DT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final TeacherTaskMapper taskMapper;
    private final UserMapper userMapper;
    private final GrowthRecordMapper growthRecordMapper;

    // ==================== 枚举归一（Python _status/_priority/_source_type） ====================

    private static String normalize(String value, String dft, Set<String> allowed) {
        if (value == null) {
            return dft;
        }
        String name = value.trim().toUpperCase(Locale.ROOT);
        return allowed.contains(name) ? name : dft;
    }

    // ==================== 建任务（幂等） ====================

    public TeacherTask createTask(int teacherId, String title, String detail, Integer studentId,
                                  LocalDate dueAt, String sourceType, Integer sourceId,
                                  String ruleCode, String priority, LocalDate remindAt) {
        String stype = normalize(sourceType, "MANUAL", SOURCE_TYPES);
        String prio = normalize(priority, "MID", PRIORITIES);
        String rc = ruleCode == null || ruleCode.trim().isEmpty() ? null : ruleCode.trim();

        TeacherTask existing = null;
        if (sourceId != null) {
            existing = taskMapper.selectOne(new LambdaQueryWrapper<TeacherTask>()
                    .eq(TeacherTask::getTeacherId, teacherId)
                    .eq(TeacherTask::getSourceType, stype)
                    .eq(TeacherTask::getSourceId, sourceId)
                    .last("LIMIT 1"));
        }
        if (existing == null && rc != null) {
            LambdaQueryWrapper<TeacherTask> q = new LambdaQueryWrapper<TeacherTask>()
                    .eq(TeacherTask::getTeacherId, teacherId)
                    .eq(TeacherTask::getRuleCode, rc);
            if (studentId != null) {
                q.eq(TeacherTask::getStudentId, studentId);
            } else {
                q.isNull(TeacherTask::getStudentId);
            }
            existing = taskMapper.selectOne(q.last("LIMIT 1"));
        }
        if (existing != null) {
            if (existing.getStatus() != null && OPEN_STATUSES.contains(existing.getStatus())) {
                existing.setTitle(title);
                existing.setDetail(detail);
                if (rc != null) {
                    existing.setRuleCode(rc);
                }
                if (dueAt != null) {
                    existing.setDueAt(dueAt);
                }
                taskMapper.updateById(existing);
            }
            return existing;
        }

        TeacherTask task = new TeacherTask();
        task.setTeacherId(teacherId);
        task.setTitle(title);
        task.setDetail(detail);
        task.setStudentId(studentId);
        task.setPriority(prio);
        task.setRemindAt(remindAt);
        task.setDueAt(dueAt);
        task.setSourceType(stype);
        task.setSourceId(sourceId);
        task.setRuleCode(rc);
        task.setStatus("PENDING");
        taskMapper.insert(task);
        return taskMapper.selectById(task.getId());
    }

    // ==================== 查询与序列化 ====================

    public TeacherTask getTask(int taskId, int teacherId) {
        return taskMapper.selectOne(new LambdaQueryWrapper<TeacherTask>()
                .eq(TeacherTask::getId, taskId)
                .eq(TeacherTask::getTeacherId, teacherId)
                .last("LIMIT 1"));
    }

    private Map<Integer, String> studentNames(Set<Integer> ids) {
        Map<Integer, String> names = new HashMap<>();
        if (ids.isEmpty()) {
            return names;
        }
        for (User u : userMapper.selectBatchIds(ids)) {
            names.put(u.getId(), u.getName());
        }
        return names;
    }

    private static String isoDateTime(LocalDateTime value) {
        if (value == null) {
            return null;
        }
        String base = value.format(ISO_DT);
        int micros = value.getNano() / 1000;
        if (micros != 0) {
            base += "." + String.format(Locale.ROOT, "%06d", micros);
        }
        return base;
    }

    private Map<String, Object> serialize(TeacherTask task, String studentName) {
        LocalDate today = LocalDate.now();
        String status = task.getStatus();
        boolean overdue = task.getDueAt() != null && task.getDueAt().isBefore(today)
                && status != null && OPEN_STATUSES.contains(status);
        boolean remindDue = status != null && OPEN_STATUSES.contains(status)
                && ((task.getRemindAt() != null && !task.getRemindAt().isAfter(today))
                || (task.getRemindAt() == null && today.equals(task.getDueAt())));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", task.getId());
        out.put("teacher_id", task.getTeacherId());
        out.put("source_type", task.getSourceType() == null ? "manual" : task.getSourceType().toLowerCase(Locale.ROOT));
        out.put("source_id", task.getSourceId());
        out.put("student_id", task.getStudentId());
        out.put("student_name", studentName == null ? "" : studentName);
        out.put("title", task.getTitle());
        out.put("detail", task.getDetail());
        out.put("rule_code", task.getRuleCode());
        out.put("status", status == null ? "pending" : status.toLowerCase(Locale.ROOT));
        out.put("priority", task.getPriority() == null ? "mid" : task.getPriority().toLowerCase(Locale.ROOT));
        out.put("remind_at", task.getRemindAt() == null ? null : task.getRemindAt().toString());
        out.put("remind_due", remindDue);
        out.put("due_at", task.getDueAt() == null ? null : task.getDueAt().toString());
        out.put("overdue", overdue);
        out.put("done_at", isoDateTime(task.getDoneAt()));
        out.put("created_at", task.getCreatedAt() == null ? "" : isoDateTime(task.getCreatedAt()));
        return out;
    }

    public Map<String, Object> serializeOne(TeacherTask task) {
        Set<Integer> ids = new HashSet<>();
        if (task.getStudentId() != null) {
            ids.add(task.getStudentId());
        }
        Map<Integer, String> names = studentNames(ids);
        return serialize(task, names.get(task.getStudentId()));
    }

    public List<Map<String, Object>> listTasks(int teacherId, String status, String sourceType,
                                               String priority, String due, int limit, int offset) {
        LambdaQueryWrapper<TeacherTask> query = new LambdaQueryWrapper<TeacherTask>()
                .eq(TeacherTask::getTeacherId, teacherId);
        if (status != null && !status.isEmpty()) {
            query.eq(TeacherTask::getStatus, normalize(status, "PENDING", STATUSES));
        }
        if (sourceType != null && !sourceType.isEmpty()) {
            query.eq(TeacherTask::getSourceType, normalize(sourceType, "MANUAL", SOURCE_TYPES));
        }
        if (priority != null && !priority.isEmpty()) {
            query.eq(TeacherTask::getPriority, normalize(priority, "MID", PRIORITIES));
        }
        LocalDate today = LocalDate.now();
        if ("overdue".equals(due)) {
            query.lt(TeacherTask::getDueAt, today).in(TeacherTask::getStatus, OPEN_STATUSES);
        } else if ("today".equals(due)) {
            query.eq(TeacherTask::getDueAt, today).in(TeacherTask::getStatus, OPEN_STATUSES);
        } else if ("remind".equals(due)) {
            query.in(TeacherTask::getStatus, OPEN_STATUSES)
                    .and(w -> w.and(a -> a.isNotNull(TeacherTask::getRemindAt)
                                    .le(TeacherTask::getRemindAt, today))
                            .or(b -> b.isNull(TeacherTask::getRemindAt)
                                    .eq(TeacherTask::getDueAt, today)));
        }
        // 排序：未办结优先（ENUM 定义顺序）→ 优先级高在前 → 逾期/未设截止 → 截止日临近 → 新建在前
        query.last("ORDER BY status ASC, CASE priority WHEN 'HIGH' THEN 0 WHEN 'MID' THEN 1 ELSE 2 END, "
                + "due_at IS NULL, due_at ASC, id DESC LIMIT " + limit + " OFFSET " + offset);
        List<TeacherTask> tasks = taskMapper.selectList(query);
        Set<Integer> ids = new HashSet<>();
        for (TeacherTask t : tasks) {
            if (t.getStudentId() != null) {
                ids.add(t.getStudentId());
            }
        }
        Map<Integer, String> names = studentNames(ids);
        List<Map<String, Object>> out = new ArrayList<>();
        for (TeacherTask t : tasks) {
            out.add(serialize(t, names.get(t.getStudentId())));
        }
        return out;
    }

    public Map<String, Object> summary(int teacherId) {
        LocalDate today = LocalDate.now();
        LocalDate weekStart = today.minusDays(today.getDayOfWeek().getValue() - 1L);

        long pending = count(teacherId, w -> w.eq(TeacherTask::getStatus, "PENDING"));
        long overdue = count(teacherId, w -> w.lt(TeacherTask::getDueAt, today)
                .in(TeacherTask::getStatus, OPEN_STATUSES));
        long todayCount = count(teacherId, w -> w.eq(TeacherTask::getDueAt, today)
                .in(TeacherTask::getStatus, OPEN_STATUSES));
        long doneThisWeek = count(teacherId, w -> w.eq(TeacherTask::getStatus, "DONE")
                .ge(TeacherTask::getDoneAt, weekStart.atStartOfDay()));
        long total = count(teacherId, w -> {
        });
        long high = count(teacherId, w -> w.eq(TeacherTask::getPriority, "HIGH")
                .in(TeacherTask::getStatus, OPEN_STATUSES));
        long remindToday = count(teacherId, w -> w.in(TeacherTask::getStatus, OPEN_STATUSES)
                .and(a -> a.and(b -> b.isNotNull(TeacherTask::getRemindAt).le(TeacherTask::getRemindAt, today))
                        .or(c -> c.isNull(TeacherTask::getRemindAt).eq(TeacherTask::getDueAt, today))));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pending", pending);
        out.put("overdue", overdue);
        out.put("today", todayCount);
        out.put("done_this_week", doneThisWeek);
        out.put("total", total);
        out.put("high", high);
        out.put("remind_today", remindToday);
        return out;
    }

    private long count(int teacherId, java.util.function.Consumer<LambdaQueryWrapper<TeacherTask>> customizer) {
        LambdaQueryWrapper<TeacherTask> q = new LambdaQueryWrapper<TeacherTask>()
                .eq(TeacherTask::getTeacherId, teacherId);
        customizer.accept(q);
        Long n = taskMapper.selectCount(q);
        return n == null ? 0 : n;
    }

    // ==================== 接口层入参校验 ====================

    private static String requireString(Object value, String field) {
        if (!(value instanceof String text)) {
            throw BizException.unprocessable("参数类型错误: " + field);
        }
        return text;
    }

    private static String optionalString(Map<String, Object> body, String field) {
        if (!body.containsKey(field) || body.get(field) == null) {
            return null;
        }
        return requireString(body.get(field), field);
    }

    private static Integer optionalInt(Map<String, Object> body, String field) {
        if (!body.containsKey(field) || body.get(field) == null) {
            return null;
        }
        Object value = body.get(field);
        if (value instanceof Number number && number.doubleValue() == Math.rint(number.doubleValue())) {
            return number.intValue();
        }
        throw BizException.unprocessable("参数类型错误: " + field);
    }

    private static LocalDate optionalDate(Map<String, Object> body, String field) {
        if (!body.containsKey(field) || body.get(field) == null) {
            return null;
        }
        Object value = body.get(field);
        if (!(value instanceof String text)) {
            throw BizException.unprocessable("参数类型错误: " + field);
        }
        try {
            return LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException e) {
            throw BizException.unprocessable("参数类型错误: " + field);
        }
    }

    // ==================== 接口层：创建/更新/删除 ====================

    public Map<String, Object> createFromApi(int teacherId, Map<String, Object> body) {
        if (body == null) {
            throw BizException.unprocessable("请求体格式错误");
        }
        Object titleObj = body.get("title");
        if (!(titleObj instanceof String title) || title.isEmpty() || title.length() > 200) {
            throw BizException.unprocessable("请求参数校验失败: title");
        }
        String detail = optionalString(body, "detail");
        Integer studentId = optionalInt(body, "student_id");
        String priority = "mid";
        if (body.containsKey("priority")) {
            String p = requireString(body.get("priority"), "priority");
            priority = p;
        }
        LocalDate remindAt = optionalDate(body, "remind_at");
        LocalDate dueAt = optionalDate(body, "due_at");
        String sourceType = "manual";
        if (body.containsKey("source_type")) {
            sourceType = requireString(body.get("source_type"), "source_type");
        }
        Integer sourceId = optionalInt(body, "source_id");

        TeacherTask task = createTask(teacherId, title, detail, studentId, dueAt,
                sourceType, sourceId, null, priority, remindAt);
        return serializeOne(task);
    }

    public Map<String, Object> updateFromApi(int teacherId, int taskId, Map<String, Object> body) {
        TeacherTask task = getTask(taskId, teacherId);
        if (task == null) {
            throw BizException.notFound("任务不存在");
        }
        if (body == null) {
            throw BizException.unprocessable("请求体格式错误");
        }
        LambdaUpdateWrapper<TeacherTask> update = new LambdaUpdateWrapper<>();
        boolean changed = false;

        LocalDate newDueAt = null;
        LocalDate newRemindAt = null;
        boolean hasStatus = body.containsKey("status") && body.get("status") != null;
        String targetStatus = null;
        if (hasStatus) {
            String raw = requireString(body.get("status"), "status");
            targetStatus = normalize(raw, "PENDING", STATUSES);
            if (!targetStatus.equals(task.getStatus())
                    && !ALLOWED_TRANSITIONS.getOrDefault(task.getStatus(), Set.of()).contains(targetStatus)) {
                throw BizException.badRequest("不允许的状态流转："
                        + task.getStatus().toLowerCase(Locale.ROOT) + " → "
                        + targetStatus.toLowerCase(Locale.ROOT));
            }
            update.set(TeacherTask::getStatus, targetStatus);
            update.set(TeacherTask::getDoneAt, "DONE".equals(targetStatus)
                    ? LocalDateTime.now().withNano(0) : null);
            changed = true;
        }
        if (body.containsKey("title") && body.get("title") != null) {
            String title = requireString(body.get("title"), "title");
            if (title.length() > 200) {
                throw BizException.unprocessable("请求参数校验失败: title");
            }
            update.set(TeacherTask::getTitle, title);
            changed = true;
        }
        if (body.containsKey("detail")) {
            update.set(TeacherTask::getDetail, optionalString(body, "detail"));
            changed = true;
        }
        if (body.containsKey("student_id")) {
            update.set(TeacherTask::getStudentId, optionalInt(body, "student_id"));
            changed = true;
        }
        if (body.containsKey("priority") && body.get("priority") != null) {
            String p = requireString(body.get("priority"), "priority");
            update.set(TeacherTask::getPriority, normalize(p, "MID", PRIORITIES));
            changed = true;
        }
        if (body.containsKey("remind_at")) {
            newRemindAt = optionalDate(body, "remind_at");
            update.set(TeacherTask::getRemindAt, newRemindAt);
            changed = true;
        }
        if (body.containsKey("due_at")) {
            newDueAt = optionalDate(body, "due_at");
            update.set(TeacherTask::getDueAt, newDueAt);
            changed = true;
        }

        if (changed) {
            update.eq(TeacherTask::getId, taskId);
            update.set(TeacherTask::getUpdatedAt, LocalDateTime.now().withNano(0));
            taskMapper.update(null, update);
            task = taskMapper.selectById(taskId);
        }
        if ("DONE".equals(task.getStatus())) {
            syncTaskDone(task);
        }
        return serializeOne(task);
    }

    public Map<String, Object> deleteFromApi(int teacherId, int taskId) {
        TeacherTask task = getTask(taskId, teacherId);
        if (task == null) {
            throw BizException.notFound("任务不存在");
        }
        taskMapper.deleteById(taskId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已删除");
        return out;
    }

    // ==================== 办结 → 成长档案留痕 ====================

    /** 跟进任务办结 → care 成长记录（同学生 + 同类型 + 同标题幂等；失败不影响主流程）。 */
    private void syncTaskDone(TeacherTask task) {
        if (task.getStudentId() == null) {
            return;
        }
        LocalDate when = LocalDate.now();
        String title = "跟进办结 · " + task.getTitle();
        if (title.length() > 200) {
            title = title.substring(0, 200);
        }
        try {
            if (growthRecordMapper.selectCount(new LambdaQueryWrapper<GrowthRecord>()
                    .eq(GrowthRecord::getStudentId, task.getStudentId())
                    .eq(GrowthRecord::getType, "CARE")
                    .eq(GrowthRecord::getTitle, title)) > 0) {
                return;
            }
            GrowthRecord record = new GrowthRecord();
            record.setStudentId(task.getStudentId());
            record.setType("CARE");
            record.setTitle(title);
            record.setDescription(task.getDetail());
            record.setDate(when);
            growthRecordMapper.insert(record);
        } catch (Exception ex) {
            log.warn("成长档案同步失败 student={} title={}: {}", task.getStudentId(), title, ex.getMessage());
        }
    }
}
