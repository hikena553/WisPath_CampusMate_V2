package com.mian02.campus.module.service.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.service.entity.TeacherTask;
import com.mian02.campus.module.service.mapper.TeacherTaskMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;

/**
 * 跟进任务服务（P3 只迁出学业预警/关怀等所需的 createTask 幂等建任务逻辑，
 * 完整的任务中心在 P8/P10 扩展；对应 Python app/services/teacher_task_service.py）。
 */
@Service
@RequiredArgsConstructor
public class TeacherTaskService {

    private static final Set<String> OPEN_STATUSES = Set.of("PENDING", "CONTACTED", "CARED");

    private final TeacherTaskMapper taskMapper;

    public TeacherTask createTask(int teacherId, String title, String detail, Integer studentId,
                                  LocalDate dueAt, String sourceType, Integer sourceId,
                                  String ruleCode, String priority, LocalDate remindAt) {
        String stype = normalize(sourceType, "MANUAL");
        String prio = normalize(priority, "MID");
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

    private static String normalize(String value, String dft) {
        if (value == null || value.isBlank()) {
            return dft;
        }
        return value.trim().toUpperCase(Locale.ROOT);
    }
}
