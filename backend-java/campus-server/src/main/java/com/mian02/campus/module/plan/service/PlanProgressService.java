package com.mian02.campus.module.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.mian02.campus.module.growth.service.BadgeService;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.PlanTaskRecord;
import com.mian02.campus.module.plan.entity.StudySession;
import com.mian02.campus.module.plan.entity.ExternalPlatform;
import com.mian02.campus.module.plan.mapper.ExternalPlatformMapper;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskRecordMapper;
import com.mian02.campus.module.plan.mapper.StudySessionMapper;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 学习计划任务的外部数据进度（复刻 Python app/services/plan_progress.py）：
 * - minutes 从 StudySession.task_id 汇总（番茄钟、平台补录都算）；
 * - count/score/times 从 PlanTaskRecord 汇总（score 取最高分）；
 * - 达到 target_value 时自动完成任务并补当天打卡（自测/配对游戏 0 分钟）。
 */
@Service
@RequiredArgsConstructor
public class PlanProgressService {

    private final PlanTaskMapper taskMapper;
    private final PlanTaskRecordMapper recordMapper;
    private final StudySessionMapper sessionMapper;
    private final PlanCheckinMapper checkinMapper;
    private final ExternalPlatformMapper platformMapper;
    private final PlanStreakService streakService;
    private final LearningEventService learningEventService;
    private final BadgeService badgeService;

    /** Python round() 的银行家舍入（.5 向偶数），用在完成率百分比上。 */
    private static int pyRound(double value) {
        return (int) Math.rint(value);
    }

    public int[] taskProgress(PlanTask task) {
        long value = 0;
        String metric = task.getMetric() == null ? "count" : task.getMetric();
        if ("minutes".equals(metric)) {
            QueryWrapper<StudySession> qw = new QueryWrapper<>();
            qw.select("COALESCE(SUM(actual_minutes),0) AS minutes").eq("task_id", task.getId()).eq("mode", "focus");
            List<Map<String, Object>> rows = sessionMapper.selectMaps(qw);
            if (!rows.isEmpty() && rows.get(0).get("minutes") instanceof Number n) {
                value = n.longValue();
            }
        } else {
            List<PlanTaskRecord> records = recordMapper.selectList(new LambdaQueryWrapper<PlanTaskRecord>()
                    .eq(PlanTaskRecord::getTaskId, task.getId()));
            for (PlanTaskRecord r : records) {
                if (!metric.equals(r.getMetric())) {
                    continue;
                }
                long v = r.getValue() == null ? 0 : r.getValue();
                if ("score".equals(metric)) {
                    value = Math.max(value, v);
                } else {
                    value += v;
                }
            }
        }
        int pct;
        if (task.getTargetValue() != null && task.getTargetValue() > 0) {
            pct = Math.min(100, pyRound(value * 100.0 / task.getTargetValue()));
        } else {
            pct = "DONE".equalsIgnoreCase(task.getStatus()) ? 100 : 0;
        }
        return new int[]{(int) value, pct};
    }

    public Map<Integer, Map<String, Object>> attachProgress(List<PlanTask> tasks) {
        Map<Integer, Map<String, Object>> out = new LinkedHashMap<>();
        if (tasks == null) {
            return out;
        }
        Map<Integer, long[]> minutesMap = new HashMap<>();
        List<Integer> ids = tasks.stream().map(PlanTask::getId).filter(java.util.Objects::nonNull).toList();
        if (!ids.isEmpty()) {
            QueryWrapper<StudySession> qw = new QueryWrapper<>();
            qw.select("task_id", "SUM(actual_minutes) AS minutes", "COUNT(id) AS cnt")
                    .in("task_id", ids).eq("mode", "focus").groupBy("task_id");
            for (Map<String, Object> row : sessionMapper.selectMaps(qw)) {
                if (row.get("task_id") instanceof Number tid) {
                    minutesMap.put(tid.intValue(), new long[]{
                            row.get("minutes") instanceof Number m ? m.longValue() : 0,
                            row.get("cnt") instanceof Number c ? c.longValue() : 0});
                }
            }
        }
        Map<Integer, List<PlanTaskRecord>> recordsMap = new HashMap<>();
        if (!ids.isEmpty()) {
            for (PlanTaskRecord r : recordMapper.selectList(new LambdaQueryWrapper<PlanTaskRecord>()
                    .in(PlanTaskRecord::getTaskId, ids))) {
                recordsMap.computeIfAbsent(r.getTaskId(), k -> new java.util.ArrayList<>()).add(r);
            }
        }
        List<Integer> platformIds = tasks.stream().map(PlanTask::getPlatformId)
                .filter(java.util.Objects::nonNull).distinct().toList();
        Map<Integer, String> platformNames = new HashMap<>();
        if (!platformIds.isEmpty()) {
            for (ExternalPlatform p : platformMapper.selectBatchIds(platformIds)) {
                platformNames.put(p.getId(), p.getName());
            }
        }
        for (PlanTask t : tasks) {
            long value = 0;
            long count;
            String metric = t.getMetric() == null ? "count" : t.getMetric();
            if ("minutes".equals(metric)) {
                long[] m = minutesMap.getOrDefault(t.getId(), new long[]{0, 0});
                value = m[0];
                count = m[1];
            } else {
                List<PlanTaskRecord> rows = recordsMap.getOrDefault(t.getId(), List.of()).stream()
                        .filter(r -> metric.equals(r.getMetric())).toList();
                count = rows.size();
                if ("score".equals(metric)) {
                    value = rows.stream().mapToLong(r -> r.getValue() == null ? 0 : r.getValue()).max().orElse(0);
                } else {
                    value = rows.stream().mapToLong(r -> r.getValue() == null ? 0 : r.getValue()).sum();
                }
            }
            int pct;
            if (t.getTargetValue() != null && t.getTargetValue() > 0) {
                pct = Math.min(100, pyRound(value * 100.0 / t.getTargetValue()));
            } else {
                pct = "DONE".equalsIgnoreCase(t.getStatus()) ? 100 : 0;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("current_value", (int) value);
            m.put("record_count", (int) count);
            m.put("progress_pct", pct);
            m.put("platform_name", t.getPlatformId() == null ? null : platformNames.get(t.getPlatformId()));
            out.put(t.getId(), m);
        }
        return out;
    }

    public boolean completeTaskIfReached(PlanTask task, User user) {
        if ("DONE".equalsIgnoreCase(task.getStatus())
                || task.getTargetValue() == null || task.getTargetValue() <= 0) {
            return false;
        }
        int current = taskProgress(task)[0];
        if (current < task.getTargetValue()) {
            return false;
        }
        task.setStatus("DONE");
        taskMapper.updateById(task);
        LocalDate today = streakService.localToday();
        Long exists = checkinMapper.selectCount(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getTaskId, task.getId()).eq(PlanCheckin::getCheckDate, today));
        if (exists == null || exists == 0) {
            boolean isQuiz = "quiz".equalsIgnoreCase(task.getKind()) || "game".equalsIgnoreCase(task.getKind());
            int estimated = task.getEstimatedMinutes() == null ? 30 : task.getEstimatedMinutes();
            int minutes = isQuiz ? 0 : Math.min(600, Math.max(5, estimated));
            PlanCheckin c = new PlanCheckin();
            c.setStudentId(user.getId());
            c.setPlanId(task.getPlanId());
            c.setTaskId(task.getId());
            c.setCheckDate(today);
            c.setMinutes(minutes);
            c.setNote(isQuiz ? "自测达标自动打卡" : "任务达标自动打卡");
            c.setSource("task_done");
            checkinMapper.insert(c);
        }
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("plan_id", task.getPlanId());
        ctx.put("auto", true);
        ctx.put("metric", task.getMetric());
        ctx.put("value", current);
        ctx.put("target", task.getTargetValue());
        learningEventService.emit(user.getId(), "plan.task_done", "plan_task", task.getId(), null, ctx);
        badgeService.evaluateAndAward(user);
        return true;
    }
}
