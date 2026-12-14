package com.mian02.campus.module.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.content.entity.TeacherSchedule;
import com.mian02.campus.module.content.mapper.TeacherScheduleMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 教师日程（复刻 Python app/api/announcement.py 的 5 个日程端点）。
 *
 * <p>排序规则与完成状态解耦：紧急任务恒置顶，同一优先级内按日期升序，
 * 这样勾选完成前后卡片位置稳定；逾期提醒同理。</p>
 */
@Service
@RequiredArgsConstructor
public class TeacherScheduleService {

    private static final Set<String> URGENCIES = Set.of("normal", "important", "urgent");
    private static final Comparator<TeacherSchedule> SORT = Comparator
            .comparingInt((TeacherSchedule s) -> "urgent".equalsIgnoreCase(s.getUrgency()) ? 0 : 1)
            .thenComparing(TeacherSchedule::getDate);

    private final TeacherScheduleMapper scheduleMapper;
    private final UserMapper userMapper;

    public User requireUser(long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return user;
    }

    private static void requireAdmin(User user) {
        if (user == null || !"ADMIN".equalsIgnoreCase(user.getRole())) {
            throw BizException.forbidden("仅管理员可操作");
        }
    }

    /** 逾期未完成：所有已过期且未完成的任务，紧急优先、按日期升序。 */
    public List<Map<String, Object>> overdue(long userId) {
        User user = requireUser(userId);
        requireAdmin(user);
        List<TeacherSchedule> items = scheduleMapper.selectList(new LambdaQueryWrapper<TeacherSchedule>()
                .eq(TeacherSchedule::getTeacherId, user.getId())
                .lt(TeacherSchedule::getDate, LocalDate.now())
                .eq(TeacherSchedule::getCompleted, false));
        items.sort(SORT);
        return toOutList(items);
    }

    public List<Map<String, Object>> list(long userId, int year, int month) {
        User user = requireUser(userId);
        requireAdmin(user);
        if (month < 1 || month > 12) {
            return List.of();
        }
        LocalDate first = LocalDate.of(year, month, 1);
        List<TeacherSchedule> items = scheduleMapper.selectList(new LambdaQueryWrapper<TeacherSchedule>()
                .eq(TeacherSchedule::getTeacherId, user.getId())
                .ge(TeacherSchedule::getDate, first)
                .lt(TeacherSchedule::getDate, first.plusMonths(1)));
        items.sort(SORT);
        return toOutList(items);
    }

    public Map<String, Object> create(long userId, String date, String content, String urgency) {
        User user = requireUser(userId);
        requireAdmin(user);
        LocalDate parsed;
        try {
            parsed = LocalDate.parse(date == null ? "" : date.strip());
        } catch (DateTimeParseException e) {
            throw BizException.badRequest("日期格式错误");
        }
        String urg = urgency != null && URGENCIES.contains(urgency) ? urgency : "normal";
        TeacherSchedule item = new TeacherSchedule();
        item.setTeacherId(user.getId());
        item.setDate(parsed);
        item.setContent(content);
        item.setUrgency(urg.toUpperCase(Locale.ROOT));
        item.setCompleted(false);
        scheduleMapper.insert(item);
        return toOut(scheduleMapper.selectById(item.getId()));
    }

    /** 标记完成/取消完成：完成时记录 completed_at，取消完成时清空（显式置 NULL）。 */
    public Map<String, Object> updateStatus(long userId, int scheduleId, Boolean completed) {
        User user = requireUser(userId);
        requireAdmin(user);
        TeacherSchedule item = scheduleMapper.selectOne(new LambdaQueryWrapper<TeacherSchedule>()
                .eq(TeacherSchedule::getId, scheduleId)
                .eq(TeacherSchedule::getTeacherId, user.getId()));
        if (item == null) {
            throw BizException.notFound("日程不存在");
        }
        boolean done = Boolean.TRUE.equals(completed);
        scheduleMapper.update(null, new LambdaUpdateWrapper<TeacherSchedule>()
                .eq(TeacherSchedule::getId, scheduleId)
                .set(TeacherSchedule::getCompleted, done)
                .set(TeacherSchedule::getCompletedAt, done ? LocalDateTime.now(ZoneOffset.UTC) : null));
        return toOut(scheduleMapper.selectById(scheduleId));
    }

    public Map<String, Object> delete(long userId, int scheduleId) {
        User user = requireUser(userId);
        requireAdmin(user);
        TeacherSchedule item = scheduleMapper.selectOne(new LambdaQueryWrapper<TeacherSchedule>()
                .eq(TeacherSchedule::getId, scheduleId)
                .eq(TeacherSchedule::getTeacherId, user.getId()));
        if (item == null) {
            throw BizException.notFound("日程不存在");
        }
        scheduleMapper.deleteById(scheduleId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    private List<Map<String, Object>> toOutList(List<TeacherSchedule> items) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (TeacherSchedule item : items) {
            out.add(toOut(item));
        }
        return out;
    }

    private Map<String, Object> toOut(TeacherSchedule item) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", item.getId());
        m.put("date", item.getDate() == null ? "" : item.getDate().toString());
        m.put("content", item.getContent());
        m.put("urgency", item.getUrgency() == null ? "normal" : item.getUrgency().toLowerCase(Locale.ROOT));
        m.put("completed", Boolean.TRUE.equals(item.getCompleted()));
        m.put("completed_at", item.getCompletedAt());
        return m;
    }
}
