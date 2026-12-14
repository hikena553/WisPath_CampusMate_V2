package com.mian02.campus.module.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.mian02.campus.module.plan.entity.DailyPresence;
import com.mian02.campus.module.plan.entity.ExternalPlatform;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.entity.StudySession;
import com.mian02.campus.module.plan.mapper.DailyPresenceMapper;
import com.mian02.campus.module.plan.mapper.ExternalPlatformMapper;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import com.mian02.campus.module.plan.mapper.StudySessionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 学习统计统一口径（复刻 Python app/services/study_stats.py）：
 * 打卡分钟与专注分钟分开统计，learning_minutes 按天取 max(checkin, focus)。
 */
@Service
@RequiredArgsConstructor
public class StudyStatsService {

    public static final int FOCUS_MIN_MINUTES = 5;

    private final StudySessionMapper sessionMapper;
    private final PlanCheckinMapper checkinMapper;
    private final DailyPresenceMapper presenceMapper;
    private final PlanTaskMapper taskMapper;
    private final StudyPlanMapper planMapper;
    private final ExternalPlatformMapper platformMapper;

    public static List<LocalDate> dayRange(LocalDate start, LocalDate end) {
        List<LocalDate> days = new ArrayList<>();
        LocalDate cursor = start;
        while (!cursor.isAfter(end)) {
            days.add(cursor);
            cursor = cursor.plusDays(1);
        }
        return days;
    }

    private static int pyRound(double value) {
        return (int) Math.rint(value);
    }

    public Map<LocalDate, Map<String, Object>> focusByDay(int studentId, LocalDate start, LocalDate end) {
        List<StudySession> rows = sessionMapper.selectList(new LambdaQueryWrapper<StudySession>()
                .eq(StudySession::getStudentId, studentId)
                .eq(StudySession::getMode, "focus")
                .between(StudySession::getStudyDate, start, end));
        Map<LocalDate, Map<String, Object>> result = new LinkedHashMap<>();
        for (StudySession row : rows) {
            if (row.getStudyDate() == null) {
                continue;
            }
            Map<String, Object> bucket = result.computeIfAbsent(row.getStudyDate(), k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("minutes", 0);
                m.put("sessions", 0);
                m.put("completed_sessions", 0);
                m.put("external_minutes", 0);
                m.put("by_platform", new LinkedHashMap<Integer, Integer>());
                return m;
            });
            int minutes = row.getActualMinutes() == null ? 0 : row.getActualMinutes();
            bucket.put("minutes", (int) bucket.get("minutes") + minutes);
            bucket.put("sessions", (int) bucket.get("sessions") + 1);
            if (Boolean.TRUE.equals(row.getCompleted())) {
                bucket.put("completed_sessions", (int) bucket.get("completed_sessions") + 1);
            }
            if ("external".equals(row.getSource())) {
                bucket.put("external_minutes", (int) bucket.get("external_minutes") + minutes);
            }
            if (row.getPlatformId() != null) {
                @SuppressWarnings("unchecked")
                Map<Integer, Integer> byPlatform = (Map<Integer, Integer>) bucket.get("by_platform");
                byPlatform.merge(row.getPlatformId(), minutes, Integer::sum);
            }
        }
        return result;
    }

    public Map<LocalDate, Map<String, Object>> checkinByDay(int studentId, LocalDate start, LocalDate end) {
        List<PlanCheckin> rows = checkinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, studentId)
                .between(PlanCheckin::getCheckDate, start, end));
        Map<LocalDate, Map<String, Object>> result = new LinkedHashMap<>();
        for (PlanCheckin row : rows) {
            if (row.getCheckDate() == null) {
                continue;
            }
            Map<String, Object> bucket = result.computeIfAbsent(row.getCheckDate(), k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("minutes", 0);
                m.put("rows", 0);
                m.put("task_ids", new HashSet<Integer>());
                return m;
            });
            bucket.put("minutes", (int) bucket.get("minutes") + (row.getMinutes() == null ? 0 : row.getMinutes()));
            bucket.put("rows", (int) bucket.get("rows") + 1);
            if (row.getTaskId() != null) {
                @SuppressWarnings("unchecked")
                Set<Integer> ids = (Set<Integer>) bucket.get("task_ids");
                ids.add(row.getTaskId());
            }
        }
        return result;
    }

    public Set<LocalDate> presenceDays(int studentId, LocalDate start, LocalDate end) {
        Set<LocalDate> out = new LinkedHashSet<>();
        for (DailyPresence p : presenceMapper.selectList(new LambdaQueryWrapper<DailyPresence>()
                .select(DailyPresence::getCheckDate)
                .eq(DailyPresence::getStudentId, studentId)
                .between(DailyPresence::getCheckDate, start, end))) {
            if (p.getCheckDate() != null) {
                out.add(p.getCheckDate());
            }
        }
        return out;
    }

    public Set<LocalDate> focusDays(int studentId, LocalDate start, LocalDate end) {
        Set<LocalDate> out = new LinkedHashSet<>();
        for (StudySession s : sessionMapper.selectList(new LambdaQueryWrapper<StudySession>()
                .select(StudySession::getStudyDate)
                .eq(StudySession::getStudentId, studentId)
                .eq(StudySession::getMode, "focus")
                .ge(StudySession::getActualMinutes, FOCUS_MIN_MINUTES)
                .between(StudySession::getStudyDate, start, end))) {
            if (s.getStudyDate() != null) {
                out.add(s.getStudyDate());
            }
        }
        return out;
    }

    public Set<LocalDate> learningDays(int studentId, LocalDate start, LocalDate end) {
        Set<LocalDate> out = new LinkedHashSet<>(checkinByDay(studentId, start, end).keySet());
        out.addAll(presenceDays(studentId, start, end));
        out.addAll(focusDays(studentId, start, end));
        return out;
    }

    private Map<Integer, String> platformNames(Set<Integer> ids) {
        Map<Integer, String> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        for (ExternalPlatform p : platformMapper.selectBatchIds(ids)) {
            out.put(p.getId(), p.getName());
        }
        return out;
    }

    public Map<String, Object> taskStats(int studentId) {
        List<StudyPlan> plans = planMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, studentId));
        Map<Integer, StudyPlan> planMap = new HashMap<>();
        for (StudyPlan p : plans) {
            planMap.put(p.getId(), p);
        }
        List<PlanTask> tasks = plans.isEmpty() ? List.of()
                : taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                .in(PlanTask::getPlanId, planMap.keySet()));

        int total = tasks.size();
        int done = 0;
        int overdue = 0;
        LocalDate today = LocalDate.now();
        Map<Integer, Map<String, Object>> buckets = new LinkedHashMap<>();
        for (PlanTask task : tasks) {
            boolean isDone = "DONE".equalsIgnoreCase(task.getStatus());
            if (isDone) {
                done++;
            }
            if (!isDone && task.getDueDate() != null && task.getDueDate().isBefore(today)) {
                overdue++;
            }
            StudyPlan plan = planMap.get(task.getPlanId());
            if (plan == null) {
                continue;
            }
            Map<String, Object> bucket = buckets.computeIfAbsent(plan.getId(), k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("plan_id", plan.getId());
                m.put("title", plan.getTitle());
                m.put("total", 0);
                m.put("done", 0);
                return m;
            });
            bucket.put("total", (int) bucket.get("total") + 1);
            if (isDone) {
                bucket.put("done", (int) bucket.get("done") + 1);
            }
        }
        List<Map<String, Object>> planRows = new ArrayList<>();
        for (Map<String, Object> bucket : buckets.values()) {
            int t = (int) bucket.get("total");
            int d = (int) bucket.get("done");
            bucket.put("done_rate", t > 0 ? pyRound(d * 1.0 / t * 100) : 0);
            planRows.add(bucket);
        }
        planRows.sort(Comparator.comparingInt((Map<String, Object> r) -> -(int) r.get("total"))
                .thenComparingInt(r -> (int) r.get("plan_id")));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("done", done);
        out.put("overdue", overdue);
        out.put("done_rate", total > 0 ? pyRound(done * 1.0 / total * 100) : 0);
        out.put("plans", new ArrayList<>(planRows.subList(0, Math.min(8, planRows.size()))));
        return out;
    }

    public List<Map<String, Object>> tagStats(int studentId, LocalDate start, LocalDate end) {
        QueryWrapper<StudySession> qw = new QueryWrapper<>();
        qw.select("tag AS tag", "SUM(actual_minutes) AS minutes")
                .eq("student_id", studentId)
                .eq("mode", "focus")
                .isNotNull("tag")
                .ne("tag", "")
                .between("study_date", start, end)
                .groupBy("tag");
        List<Map<String, Object>> rows = sessionMapper.selectMaps(qw);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("tag", row.get("tag"));
            m.put("minutes", intOf(row.get("minutes")));
            out.add(m);
        }
        out.sort(Comparator.comparingInt((Map<String, Object> r) -> -(int) r.get("minutes")));
        return out;
    }

    public List<Map<String, Object>> platformStats(int studentId, LocalDate start, LocalDate end) {
        QueryWrapper<StudySession> qw = new QueryWrapper<>();
        qw.select("platform_id AS platform_id", "SUM(actual_minutes) AS minutes")
                .eq("student_id", studentId)
                .eq("mode", "focus")
                .isNotNull("platform_id")
                .between("study_date", start, end)
                .groupBy("platform_id");
        List<Map<String, Object>> rows = sessionMapper.selectMaps(qw);
        Set<Integer> ids = new HashSet<>();
        for (Map<String, Object> row : rows) {
            if (row.get("platform_id") != null) {
                ids.add(intOf(row.get("platform_id")));
            }
        }
        Map<Integer, String> names = platformNames(ids);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            int platformId = intOf(row.get("platform_id"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("platform_id", platformId);
            m.put("name", names.getOrDefault(platformId, "平台 #" + platformId));
            m.put("minutes", intOf(row.get("minutes")));
            out.add(m);
        }
        out.sort(Comparator.comparingInt((Map<String, Object> r) -> -(int) r.get("minutes")));
        return out;
    }

    private static int intOf(Object value) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public Map<String, Object> summarizeWeek(int studentId, LocalDate start, LocalDate end) {
        Map<LocalDate, Map<String, Object>> checkins = checkinByDay(studentId, start, end);
        Map<LocalDate, Map<String, Object>> focus = focusByDay(studentId, start, end);
        Set<LocalDate> presence = presenceDays(studentId, start, end);

        List<Map<String, Object>> byDay = new ArrayList<>();
        int checkinMinutes = 0;
        int focusMinutes = 0;
        int learningMinutes = 0;
        int focusSessions = 0;
        int focusCompleted = 0;
        int externalMinutes = 0;
        for (LocalDate day : dayRange(start, end)) {
            Map<String, Object> c = checkins.getOrDefault(day, Map.of());
            Map<String, Object> f = focus.getOrDefault(day, Map.of());
            int cMinutes = c.get("minutes") == null ? 0 : (int) c.get("minutes");
            int fMinutes = f.get("minutes") == null ? 0 : (int) f.get("minutes");
            int dayLearning = Math.max(cMinutes, fMinutes);
            checkinMinutes += cMinutes;
            focusMinutes += fMinutes;
            learningMinutes += dayLearning;
            focusSessions += f.get("sessions") == null ? 0 : (int) f.get("sessions");
            focusCompleted += f.get("completed_sessions") == null ? 0 : (int) f.get("completed_sessions");
            externalMinutes += f.get("external_minutes") == null ? 0 : (int) f.get("external_minutes");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("date", day.toString());
            item.put("minutes", cMinutes);
            item.put("count", c.get("rows") == null ? 0 : (int) c.get("rows"));
            item.put("focus_minutes", fMinutes);
            item.put("focus_sessions", f.get("sessions") == null ? 0 : (int) f.get("sessions"));
            item.put("learning_minutes", dayLearning);
            byDay.add(item);
        }

        int activeDays = 0;
        int checkinActiveDays = 0;
        for (Map<String, Object> item : byDay) {
            if ((int) item.get("learning_minutes") > 0) {
                activeDays++;
            }
            if ((int) item.get("minutes") > 0) {
                checkinActiveDays++;
            }
        }

        LocalDate prevStart = start.minusDays(7);
        LocalDate prevEnd = start.minusDays(1);
        Map<LocalDate, Map<String, Object>> prevCheckins = checkinByDay(studentId, prevStart, prevEnd);
        Map<LocalDate, Map<String, Object>> prevFocus = focusByDay(studentId, prevStart, prevEnd);
        int prevLearning = 0;
        for (LocalDate day : dayRange(prevStart, prevEnd)) {
            Map<String, Object> c = prevCheckins.getOrDefault(day, Map.of());
            Map<String, Object> f = prevFocus.getOrDefault(day, Map.of());
            prevLearning += Math.max(c.get("minutes") == null ? 0 : (int) c.get("minutes"),
                    f.get("minutes") == null ? 0 : (int) f.get("minutes"));
        }

        int checkinCount = 0;
        for (Map<String, Object> item : checkins.values()) {
            checkinCount += item.get("rows") == null ? 0 : (int) item.get("rows");
        }

        Map<String, Object> comparison = new LinkedHashMap<>();
        comparison.put("learning_minutes_delta", learningMinutes - prevLearning);
        comparison.put("prev_learning_minutes", prevLearning);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("start", start.toString());
        out.put("end", end.toString());
        out.put("checkin_count", checkinCount);
        out.put("checkin_days", checkinActiveDays);
        out.put("minutes", checkinMinutes);
        out.put("checkin_minutes", checkinMinutes);
        out.put("focus_minutes", focusMinutes);
        out.put("focus_sessions", focusSessions);
        out.put("focus_completed_sessions", focusCompleted);
        out.put("external_minutes", externalMinutes);
        out.put("learning_minutes", learningMinutes);
        out.put("active_days", activeDays);
        out.put("by_day", byDay);
        out.put("task", taskStats(studentId));
        out.put("tags", tagStats(studentId, start, end));
        out.put("platforms", platformStats(studentId, start, end));
        out.put("comparison", comparison);
        out.put("presence_days", presence.size());
        return out;
    }
}
