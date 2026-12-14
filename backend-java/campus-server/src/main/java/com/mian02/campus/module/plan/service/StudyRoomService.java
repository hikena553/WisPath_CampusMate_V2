package com.mian02.campus.module.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.plan.entity.ExternalPlatform;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.entity.StudySession;
import com.mian02.campus.module.plan.mapper.ExternalPlatformMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import com.mian02.campus.module.plan.mapper.StudySessionMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 自习室（番茄钟）：专注记录写入与今日/历史统计（复刻 Python app/api/study_room.py 的 2 个端点）。
 */
@Service
@RequiredArgsConstructor
public class StudyRoomService {

    private static final Set<String> ALLOWED_MODES = Set.of("focus", "short_break", "long_break");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");

    private final StudySessionMapper sessionMapper;
    private final PlanTaskMapper taskMapper;
    private final StudyPlanMapper planMapper;
    private final ExternalPlatformMapper platformMapper;
    private final PlanStreakService streakService;
    private final PlanProgressService progressService;
    private final LearningEventService learningEventService;
    private final UserMapper userMapper;

    public User requireUser(long userId) {
        User u = userMapper.selectById(userId);
        if (u == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return u;
    }

    // ==================== 写入 ====================

    public Map<String, Object> createSession(User user, Map<String, Object> body) {
        String mode = strOr(body.get("mode"), "focus");
        int plannedMinutes = intOr(body.get("planned_minutes"), 25);
        int actualMinutes = intOr(body.get("actual_minutes"), 0);
        boolean completed = boolOr(body.get("completed"), true);
        boolean strict = boolOr(body.get("strict"), false);
        boolean interrupted = boolOr(body.get("interrupted"), false);

        if (!ALLOWED_MODES.contains(mode)) {
            throw BizException.badRequest("未知的计时模式");
        }
        if (!"focus".equals(mode)) {
            throw BizException.badRequest("休息时段不记录专注时长");
        }
        if (actualMinutes < 0 || actualMinutes > 24 * 60) {
            throw BizException.badRequest("专注时长不合法");
        }
        if (plannedMinutes < 1 || plannedMinutes > 24 * 60) {
            throw BizException.badRequest("计划时长不合法");
        }
        if (actualMinutes > plannedMinutes) {
            throw BizException.badRequest("实际时长不能超过计划时长");
        }
        String source = (body.get("source") == null ? "timer" : String.valueOf(body.get("source"))).trim();
        if (!Set.of("timer", "manual", "external").contains(source)) {
            throw BizException.badRequest("来源不合法");
        }
        String clientSessionId = body.get("client_session_id") == null ? null : String.valueOf(body.get("client_session_id"));
        if (clientSessionId != null && !clientSessionId.isBlank()) {
            StudySession existing = sessionMapper.selectOne(new LambdaQueryWrapper<StudySession>()
                    .eq(StudySession::getStudentId, user.getId())
                    .eq(StudySession::getClientSessionId, clientSessionId).last("LIMIT 1"));
            if (existing != null) {
                return serialize(existing);
            }
        }
        Integer platformId = intOrNull(body.get("platform_id"));
        if (platformId != null) {
            ExternalPlatform platform = platformMapper.selectById(platformId);
            if (platform == null || !Boolean.TRUE.equals(platform.getEnabled())
                    || (platform.getOwnerId() != null && !platform.getOwnerId().equals(user.getId()))) {
                throw BizException.notFound("学习平台不存在或已停用");
            }
        }
        PlanTask task = null;
        Integer taskId = intOrNull(body.get("task_id"));
        if (taskId != null) {
            task = taskMapper.selectById(taskId);
            if (task != null) {
                StudyPlan plan = task.getPlanId() == null ? null : planMapper.selectById(task.getPlanId());
                if (plan == null || plan.getStudentId() == null || !plan.getStudentId().equals(user.getId())) {
                    task = null;
                }
            }
            if (task == null) {
                throw BizException.notFound("任务不存在");
            }
        }
        Integer planId = intOrNull(body.get("plan_id"));
        if (planId != null) {
            StudyPlan plan = planMapper.selectById(planId);
            if (plan == null || plan.getStudentId() == null || !plan.getStudentId().equals(user.getId())) {
                throw BizException.notFound("计划不存在");
            }
        }

        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime startedAt = parseUtcDateTime(body.get("started_at"));
        if (startedAt == null) {
            startedAt = nowUtc;
        }
        LocalDateTime endedAt = parseUtcDateTime(body.get("ended_at"));
        if (endedAt == null) {
            endedAt = nowUtc;
        }
        String rawTitle = body.get("task_title") == null ? "" : String.valueOf(body.get("task_title"));
        if (rawTitle.trim().isEmpty() && task != null && task.getTitle() != null) {
            rawTitle = task.getTitle();
        }
        String title = rawTitle.trim();
        if (title.length() > 200) {
            title = title.substring(0, 200);
        }
        LocalDate studyDate = parseDate(body.get("study_date"));
        if (studyDate == null) {
            studyDate = streakService.localToday();
        }
        String tag = body.get("tag") == null ? "" : String.valueOf(body.get("tag")).trim();
        if (tag.length() > 50) {
            tag = tag.substring(0, 50);
        }

        StudySession session = new StudySession();
        session.setStudentId(user.getId());
        session.setMode(mode);
        session.setTaskTitle(title.isEmpty() ? null : title);
        session.setPlannedMinutes(plannedMinutes);
        session.setActualMinutes(actualMinutes);
        session.setCompleted(completed);
        session.setStudyDate(studyDate);
        session.setStartedAt(startedAt);
        session.setEndedAt(endedAt);
        session.setPlanId(planId != null ? planId : (task != null ? task.getPlanId() : null));
        session.setTaskId(task != null ? task.getId() : null);
        session.setTag(tag.isEmpty() ? null : tag);
        session.setSource(source);
        session.setPlatformId(platformId);
        session.setStrict(strict);
        session.setInterrupted(interrupted);
        session.setClientSessionId(clientSessionId);
        sessionMapper.insert(session);

        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("minutes", session.getActualMinutes());
        ctx.put("source", source);
        ctx.put("task_id", session.getTaskId());
        ctx.put("platform_id", platformId);
        learningEventService.emit(user.getId(),
                "external".equals(source) ? "study.external_import" : "study.focus_completed",
                "study_session", session.getId(), null, ctx);
        if (task != null) {
            progressService.completeTaskIfReached(task, user);
        }
        return serialize(sessionMapper.selectById(session.getId()));
    }

    // ==================== 概览 ====================

    public Map<String, Object> overview(User user, int days) {
        if (days < 1 || days > 90) {
            throw BizException.unprocessable("days 需在 1-90 之间");
        }
        LocalDate today = streakService.localToday();
        LocalDate start = today.minusDays(days - 1);
        List<StudySession> rows = sessionMapper.selectList(new LambdaQueryWrapper<StudySession>()
                .eq(StudySession::getStudentId, user.getId())
                .eq(StudySession::getMode, "focus")
                .ge(StudySession::getStudyDate, start)
                .le(StudySession::getStudyDate, today)
                .orderByDesc(StudySession::getStartedAt).orderByDesc(StudySession::getId));

        Map<LocalDate, List<StudySession>> buckets = new HashMap<>();
        for (StudySession r : rows) {
            buckets.computeIfAbsent(r.getStudyDate(), k -> new ArrayList<>()).add(r);
        }
        List<Map<String, Object>> dayList = new ArrayList<>();
        for (int i = 0; i < days; i++) {
            LocalDate d = start.plusDays(i);
            List<StudySession> items = buckets.getOrDefault(d, List.of());
            int focusMinutes = items.stream().mapToInt(s -> s.getActualMinutes() == null ? 0 : s.getActualMinutes()).sum();
            Map<String, Object> day = new LinkedHashMap<>();
            day.put("date", d);
            day.put("focus_minutes", focusMinutes);
            day.put("session_count", items.size());
            dayList.add(day);
        }
        List<StudySession> todayItems = buckets.getOrDefault(today, List.of());
        int todayMinutes = todayItems.stream().mapToInt(s -> s.getActualMinutes() == null ? 0 : s.getActualMinutes()).sum();
        LocalDate weekStart = today.minusDays(6);
        List<StudySession> weekItems = rows.stream()
                .filter(s -> s.getStudyDate() != null && !s.getStudyDate().isBefore(weekStart)).toList();

        Map<String, Object> todayMap = new LinkedHashMap<>();
        todayMap.put("date", today);
        todayMap.put("focus_minutes", todayMinutes);
        todayMap.put("session_count", todayItems.size());
        Map<String, Object> weekMap = new LinkedHashMap<>();
        weekMap.put("focus_minutes", weekItems.stream().mapToInt(s -> s.getActualMinutes() == null ? 0 : s.getActualMinutes()).sum());
        weekMap.put("session_count", weekItems.size());
        weekMap.put("completed_count", (int) weekItems.stream().filter(s -> Boolean.TRUE.equals(s.getCompleted())).count());
        weekMap.put("external_minutes", weekItems.stream().filter(s -> "external".equals(s.getSource()))
                .mapToInt(s -> s.getActualMinutes() == null ? 0 : s.getActualMinutes()).sum());

        List<Map<String, Object>> sessions = new ArrayList<>();
        for (int i = 0; i < Math.min(60, rows.size()); i++) {
            sessions.add(serialize(rows.get(i)));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("today", todayMap);
        out.put("week", weekMap);
        out.put("days", dayList);
        out.put("sessions", sessions);
        return out;
    }

    // ==================== 序列化 / 解析 ====================

    private Map<String, Object> serialize(StudySession s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("mode", s.getMode());
        m.put("task_title", s.getTaskTitle());
        m.put("planned_minutes", s.getPlannedMinutes());
        m.put("actual_minutes", s.getActualMinutes());
        m.put("completed", s.getCompleted());
        m.put("study_date", s.getStudyDate());
        m.put("start_time", localHhmm(s.getStartedAt()));
        m.put("end_time", localHhmm(s.getEndedAt()));
        m.put("created_at", s.getCreatedAt());
        m.put("plan_id", s.getPlanId());
        m.put("task_id", s.getTaskId());
        m.put("tag", s.getTag());
        m.put("source", s.getSource());
        m.put("platform_id", s.getPlatformId());
        m.put("strict", s.getStrict());
        m.put("interrupted", s.getInterrupted());
        return m;
    }

    private static String localHhmm(LocalDateTime utcNaive) {
        if (utcNaive == null) {
            return null;
        }
        return utcNaive.atOffset(ZoneOffset.UTC).atZoneSameInstant(PlanStreakService.LOCAL_TZ).format(HHMM);
    }

    private static String strOr(Object o, String dft) {
        return o == null ? dft : String.valueOf(o);
    }

    private static boolean boolOr(Object o, boolean dft) {
        if (o == null) {
            return dft;
        }
        if (o instanceof Boolean b) {
            return b;
        }
        return Boolean.parseBoolean(String.valueOf(o));
    }

    private static int intOr(Object o, int dft) {
        Integer v = intOrNull(o);
        return v == null ? dft : v;
    }

    private static Integer intOrNull(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return (int) Double.parseDouble(String.valueOf(o).trim());
        } catch (Exception e) {
            return null;
        }
    }

    public static LocalDate parseDate(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof LocalDate d) {
            return d;
        }
        String s = String.valueOf(o).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
        } catch (Exception e) {
            return null;
        }
    }

    /** 解析 ISO 时间为 UTC naive（带时区则换算到 UTC，无时区按字面值） */
    private static LocalDateTime parseUtcDateTime(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof LocalDateTime dt) {
            return dt;
        }
        String s = String.valueOf(o).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(s).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (Exception ignored) {
        }
        try {
            return Instant.parse(s).atOffset(ZoneOffset.UTC).toLocalDateTime();
        } catch (Exception ignored) {
        }
        try {
            return LocalDateTime.parse(s.replace(' ', 'T'));
        } catch (Exception ignored) {
        }
        return null;
    }
}
