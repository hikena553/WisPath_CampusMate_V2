package com.mian02.campus.module.academic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.plan.service.LearningEventService;
import com.mian02.campus.module.service.entity.TeacherTask;
import com.mian02.campus.module.service.mapper.TeacherTaskMapper;
import com.mian02.campus.module.service.service.TeacherTaskService;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 学情预警 pipeline（复刻 Python app/services/alert_pipeline_service.py 的 scan）：
 * 扫描近 90 天有学情事件的学生 → 命中规则 → 按「规则 + 学生 + 自然日」幂等生成教师待办。
 * 每日一次（system_settings.learning_alert_last_run），供 @Scheduled 与手动触发复用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LearningAlertService {

    private static final String RULES_KEY = "learning_alert_rules";
    private static final String LAST_RUN_KEY = "learning_alert_last_run";
    private static final int CANDIDATE_WINDOW_DAYS = 90;

    private final SystemSettingMapper settingMapper;
    private final UserMapper userMapper;
    private final TeacherTaskMapper teacherTaskMapper;
    private final TeacherTaskService teacherTaskService;
    private final LearningEventService learningEventService;
    private final ObjectMapper objectMapper;

    /** 内置默认规则（与 Python DEFAULT_RULES 逐字一致）。 */
    private static List<Map<String, Object>> defaultRules() {
        List<Map<String, Object>> rules = new ArrayList<>();
        Map<String, Object> r1 = new LinkedHashMap<>();
        r1.put("code", "leave_frequent");
        r1.put("name", "频繁请假");
        r1.put("verb", "leave.apply");
        r1.put("threshold", 3);
        r1.put("window_days", 30);
        r1.put("baseline_days", null);
        r1.put("metric_label", "近 30 天请假次数");
        r1.put("due_in_days", 1);
        rules.add(r1);
        Map<String, Object> r2 = new LinkedHashMap<>();
        r2.put("code", "low_activity");
        r2.put("name", "近期学情沉默");
        r2.put("verb", null);
        r2.put("metric", "total_events");
        r2.put("threshold", 0);
        r2.put("window_days", 14);
        r2.put("baseline_days", 90);
        r2.put("metric_label", "近 14 天学情事件数");
        r2.put("due_in_days", 3);
        rules.add(r2);
        return rules;
    }

    private String getSetting(String key) {
        SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, key).last("LIMIT 1"));
        return row == null ? null : row.getValue();
    }

    private void setSetting(String key, String value, String description) {
        SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, key).last("LIMIT 1"));
        if (row != null) {
            row.setValue(value);
            settingMapper.updateById(row);
        } else {
            SystemSetting fresh = new SystemSetting();
            fresh.setKey(key);
            fresh.setValue(value);
            fresh.setDescription(description);
            settingMapper.insert(fresh);
        }
    }

    /** 读取规则：优先 system_settings 配置，缺省/解析失败回退内置默认。 */
    public List<Map<String, Object>> loadRules() {
        String raw = getSetting(RULES_KEY);
        if (raw == null || raw.isBlank()) {
            return defaultRules();
        }
        JsonNode data;
        try {
            data = objectMapper.readTree(raw);
        } catch (Exception ex) {
            log.warn("预警规则配置解析失败，回退默认规则");
            return defaultRules();
        }
        if (data == null || !data.isArray() || data.isEmpty()) {
            return defaultRules();
        }
        List<Map<String, Object>> rules = new ArrayList<>();
        for (JsonNode item : data) {
            if (!item.isObject() || item.path("code").asText("").isEmpty()) {
                continue;
            }
            Map<String, Object> rule = new LinkedHashMap<>();
            rule.put("code", item.path("code").asText());
            rule.put("name", item.path("name").asText(item.path("code").asText()));
            rule.put("verb", item.hasNonNull("verb") ? item.get("verb").asText() : null);
            rule.put("metric", item.hasNonNull("metric") ? item.get("metric").asText() : null);
            rule.put("threshold", item.path("threshold").asInt(1));
            rule.put("window_days", item.path("window_days").asInt(30));
            rule.put("baseline_days", item.hasNonNull("baseline_days") ? item.get("baseline_days").asInt() : null);
            rule.put("metric_label", item.path("metric_label").asText(""));
            rule.put("due_in_days", item.path("due_in_days").asInt(1));
            rules.add(rule);
        }
        return rules.isEmpty() ? defaultRules() : rules;
    }

    private static int intOf(Object v, int def) {
        return v instanceof Number n ? n.intValue() : def;
    }

    /** 返回 [指标值, 是否命中]。 */
    private Object[] evaluate(Map<String, Object> rule, int studentId) {
        int window = intOf(rule.get("window_days"), 30);
        Object verb = rule.get("verb");
        if (verb != null && !String.valueOf(verb).isEmpty()) {
            long value = learningEventService.countByVerb(studentId, String.valueOf(verb), window);
            return new Object[]{(double) value, value >= intOf(rule.get("threshold"), 1)};
        }
        if ("total_events".equals(String.valueOf(rule.get("metric")))) {
            long total = learningEventService.countTotal(studentId, window);
            boolean matched = total <= intOf(rule.get("threshold"), 0);
            Object baseline = rule.get("baseline_days");
            if (matched && baseline instanceof Number bn && bn.intValue() > 0) {
                matched = learningEventService.countTotal(studentId, bn.intValue()) > 0;
            }
            return new Object[]{(double) total, matched};
        }
        return new Object[]{0.0d, false};
    }

    private boolean alreadyCreatedToday(int teacherId, int studentId, String ruleCode, LocalDate day) {
        LocalDateTime dayStart = day.atStartOfDay();
        Long n = teacherTaskMapper.selectCount(new LambdaQueryWrapper<TeacherTask>()
                .eq(TeacherTask::getTeacherId, teacherId)
                .eq(TeacherTask::getSourceType, "ALERT")
                .eq(TeacherTask::getStudentId, studentId)
                .eq(TeacherTask::getRuleCode, ruleCode)
                .ge(TeacherTask::getCreatedAt, dayStart));
        return n != null && n > 0;
    }

    /** 数字格式化，等价 Python f"{value:g}"。 */
    private static String fmt(double value) {
        if (value == Math.rint(value) && !Double.isInfinite(value)) {
            return String.valueOf((long) value);
        }
        return String.valueOf(value);
    }

    /** 执行一次扫描；force=true 时忽略「每日一次」限制。 */
    public Map<String, Object> scan(boolean force) {
        LocalDate day = LocalDate.now();
        String dayIso = day.toString();
        if (!force && dayIso.equals(getSetting(LAST_RUN_KEY))) {
            log.info("[ALERT-PIPELINE] date={} 今日已执行，跳过", dayIso);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("date", dayIso);
            out.put("skipped", true);
            out.put("reason", "今日已执行");
            out.put("created", 0);
            out.put("scanned", 0);
            return out;
        }

        List<Map<String, Object>> rules = loadRules();
        List<Integer> candidateIds = learningEventService.distinctActors(CANDIDATE_WINDOW_DAYS);
        int created = 0;
        List<Map<String, Object>> matched = new ArrayList<>();

        for (Integer studentId : candidateIds) {
            User student = userMapper.selectOne(new LambdaQueryWrapper<User>()
                    .eq(User::getId, studentId)
                    .eq(User::getRole, "STUDENT")
                    .last("LIMIT 1"));
            if (student == null || student.getTutorId() == null) {
                continue;
            }
            for (Map<String, Object> rule : rules) {
                Object[] result = evaluate(rule, studentId);
                if (!(Boolean) result[1]) {
                    continue;
                }
                String code = String.valueOf(rule.get("code"));
                if (alreadyCreatedToday(student.getTutorId(), studentId, code, day)) {
                    continue;
                }
                double value = (Double) result[0];
                String label = rule.get("metric_label") == null || String.valueOf(rule.get("metric_label")).isEmpty()
                        ? "指标" : String.valueOf(rule.get("metric_label"));
                int dueInDays = intOf(rule.get("due_in_days"), 1);
                teacherTaskService.createTask(
                        student.getTutorId(),
                        String.valueOf(rule.get("name")) + "：" + student.getName(),
                        label + "为 " + fmt(value) + "，命中规则 " + code + "，请及时跟进",
                        studentId,
                        day.plusDays(dueInDays),
                        "ALERT",
                        null,
                        code,
                        "MID",
                        null);
                created++;
                Map<String, Object> hit = new LinkedHashMap<>();
                hit.put("student_id", studentId);
                hit.put("rule", code);
                hit.put("value", value);
                matched.add(hit);
            }
        }

        setSetting(LAST_RUN_KEY, dayIso, "预警 pipeline 上次执行日期（每日一次）");
        log.info("[ALERT-PIPELINE] date={} scanned={} created={}", dayIso, candidateIds.size(), created);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", dayIso);
        out.put("skipped", false);
        out.put("scanned", candidateIds.size());
        out.put("created", created);
        out.put("matched", matched);
        return out;
    }

    /**
     * 教师范围的智能评估（复刻 Python alert_pipeline_service.scan_for_teacher）：
     * 只扫描该教师名下学生，命中规则即建任务（同日「规则 + 学生」幂等）；
     * 不写「每日一次」标记、不做全库扫描，供任务清单页「智能生成」即时评估。
     */
    public Map<String, Object> scanForTeacher(int teacherId, LocalDate day) {
        LocalDate effectiveDay = day == null ? LocalDate.now() : day;
        List<Map<String, Object>> rules = loadRules();
        List<User> students = userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT")
                .eq(User::getTutorId, teacherId)
                .orderByAsc(User::getId));

        int created = 0;
        List<Map<String, Object>> matched = new ArrayList<>();
        for (User student : students) {
            for (Map<String, Object> rule : rules) {
                Object[] result = evaluate(rule, student.getId());
                if (!(Boolean) result[1]) {
                    continue;
                }
                String code = String.valueOf(rule.get("code"));
                if (alreadyCreatedToday(teacherId, student.getId(), code, effectiveDay)) {
                    continue;
                }
                double value = (Double) result[0];
                String label = rule.get("metric_label") == null || String.valueOf(rule.get("metric_label")).isEmpty()
                        ? "指标" : String.valueOf(rule.get("metric_label"));
                int dueInDays = intOf(rule.get("due_in_days"), 1);
                LocalDate due = effectiveDay.plusDays(dueInDays);
                teacherTaskService.createTask(
                        teacherId,
                        String.valueOf(rule.get("name")) + "：" + student.getName(),
                        label + "为 " + fmt(value) + "，命中规则 " + code + "，请及时跟进",
                        student.getId(),
                        due,
                        "ALERT",
                        null,
                        code,
                        "HIGH",
                        due);
                created++;
                Map<String, Object> hit = new LinkedHashMap<>();
                hit.put("student_id", student.getId());
                hit.put("student_name", student.getName());
                hit.put("rule", code);
                hit.put("value", value);
                matched.add(hit);
            }
        }
        log.info("[ALERT-PIPELINE] teacher={} scanned={} created={}", teacherId, students.size(), created);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", effectiveDay.toString());
        out.put("scanned", students.size());
        out.put("created", created);
        out.put("matched", matched);
        return out;
    }
}
