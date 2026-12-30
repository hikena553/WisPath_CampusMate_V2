package com.mian02.campus.module.service.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.academic.service.LearningAlertService;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.service.entity.TeacherTask;
import com.mian02.campus.module.service.mapper.TeacherTaskMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 智能任务生成（复刻 Python app/services/task_autogen_service.py）：
 * 把「评估后的待干预信号」聚合成教师待办，并落到对应日期：
 * 1. 学情规则预警（LearningAlertService.scanForTeacher）；
 * 2. 未闭环心理预警（中/重度 AIDialogSummary → 教师待办）；
 * 3. AI 推荐联系名单（本端点不传 suggestions，与 Python API 一致）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskAutogenService {

    /** 未被闭环的中/重度预警才生成任务，避免轻度信号刷屏。 */
    private static final List<String> WATCH_LEVELS = List.of("MODERATE", "SEVERE");

    private final LearningAlertService learningAlertService;
    private final TeacherTaskService teacherTaskService;
    private final TeacherTaskMapper teacherTaskMapper;
    private final UserMapper userMapper;
    private final AIDialogSummaryMapper summaryMapper;

    public Map<String, Object> autoGenerateForTeacher(int teacherId) {
        LocalDate day = LocalDate.now();

        Map<String, Object> ruleResult = learningAlertService.scanForTeacher(teacherId, day);
        int ruleCreated = ((Number) ruleResult.getOrDefault("created", 0)).intValue();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> ruleItems =
                (List<Map<String, Object>>) ruleResult.getOrDefault("matched", new ArrayList<>());

        List<Integer> studentIds = userMapper.selectList(new LambdaQueryWrapper<User>()
                        .select(User::getId)
                        .eq(User::getRole, "STUDENT")
                        .eq(User::getTutorId, teacherId))
                .stream().map(User::getId).collect(Collectors.toList());
        List<Map<String, Object>> crisisItems = new ArrayList<>();
        int crisisCreated = 0;
        if (!studentIds.isEmpty()) {
            List<AIDialogSummary> alerts = summaryMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                    .in(AIDialogSummary::getStudentId, studentIds)
                    .eq(AIDialogSummary::getResolved, false)
                    .in(AIDialogSummary::getLevel, WATCH_LEVELS)
                    .orderByAsc(AIDialogSummary::getId));
            if (!alerts.isEmpty()) {
                Set<Integer> ids = alerts.stream().map(AIDialogSummary::getStudentId).collect(Collectors.toSet());
                Map<Integer, String> names = new HashMap<>();
                if (!ids.isEmpty()) {
                    for (User u : userMapper.selectBatchIds(ids)) {
                        names.put(u.getId(), u.getName());
                    }
                }
                LocalDate due = day.plusDays(1);
                for (AIDialogSummary alert : alerts) {
                    Long existing = teacherTaskMapper.selectCount(new LambdaQueryWrapper<TeacherTask>()
                            .eq(TeacherTask::getTeacherId, teacherId)
                            .eq(TeacherTask::getSourceType, "ALERT")
                            .and(w -> w.eq(TeacherTask::getSourceId, alert.getId())
                                    .or(x -> x.eq(TeacherTask::getRuleCode, "crisis_open")
                                            .eq(TeacherTask::getStudentId, alert.getStudentId()))));
                    if (existing != null && existing > 0) {
                        continue;
                    }
                    String name = names.getOrDefault(alert.getStudentId(), "该学生");
                    String summary = alert.getSummary();
                    String detail = (summary == null || summary.isEmpty()
                            ? "存在未闭环的心理预警，请及时跟进并记录处置" : summary);
                    if (detail.length() > 200) {
                        detail = detail.substring(0, 200);
                    }
                    boolean severe = "SEVERE".equals(alert.getLevel());
                    teacherTaskService.createTask(
                            teacherId,
                            "心理预警跟进：" + name,
                            detail,
                            alert.getStudentId(),
                            due,
                            "ALERT",
                            alert.getId(),
                            "crisis_open",
                            severe ? "HIGH" : "MID",
                            due);
                    crisisCreated++;
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("student_id", alert.getStudentId());
                    item.put("student_name", name);
                    item.put("rule", "crisis_open");
                    crisisItems.add(item);
                }
            }
        }

        int total = ruleCreated + crisisCreated;
        log.info("[TASK-AUTOGEN] teacher={} rule={} crisis={} suggest={} total={}",
                teacherId, ruleCreated, crisisCreated, 0, total);
        Map<String, Object> breakdown = new LinkedHashMap<>();
        breakdown.put("rule", ruleCreated);
        breakdown.put("crisis", crisisCreated);
        breakdown.put("suggest", 0);

        List<Map<String, Object>> items = new ArrayList<>(ruleItems);
        items.addAll(crisisItems);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("created", total);
        out.put("date", day.toString());
        out.put("breakdown", breakdown);
        out.put("items", items);
        return out;
    }
}
