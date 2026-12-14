package com.mian02.campus.module.care.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.care.entity.ProactiveAction;
import com.mian02.campus.module.care.mapper.ProactiveActionMapper;
import com.mian02.campus.module.message.entity.Notification;
import com.mian02.campus.module.message.mapper.NotificationMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 学生端主动触达动作（对应 Python app/api/proactive.py）：
 * 查看 / 已读 / 忽略 / 已标记处理。
 *
 * 时间口径：`acted_at` 是 naive UTC（Python 用 `datetime.now(timezone.utc)`，
 * 落库后被 PyMySQL 存为 naive UTC）。
 */
@Service
@RequiredArgsConstructor
public class ProactiveActionService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final ProactiveActionMapper actionMapper;
    private final NotificationMapper notificationMapper;
    private final com.mian02.campus.module.user.mapper.UserMapper userMapper;

    public com.mian02.campus.module.user.entity.User requireCurrentUser(int id) {
        com.mian02.campus.module.user.entity.User user = userMapper.selectById(id);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static String iso(LocalDateTime value) {
        return value == null ? null : value.format(ISO);
    }

    /**
     * 状态入参归一：既接受小写值（pending）也接受大写枚举名（PENDING）；
     * 未知字符串按原样过滤（自然返回空结果，与 SQLAlchemy Enum 行为一致）。
     */
    private static String statusName(String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.trim().toUpperCase(Locale.ROOT);
        return switch (name) {
            case "PENDING", "READ", "DISMISSED", "ACTED" -> name;
            default -> raw;
        };
    }

    private Map<String, Object> serialize(ProactiveAction row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.getId());
        out.put("rule_code", row.getRuleCode());
        out.put("title", row.getTitle());
        out.put("content", row.getContent() == null ? "" : row.getContent());
        String status = row.getStatus();
        out.put("status", status == null ? null : status.toLowerCase(Locale.ROOT));
        out.put("notification_id", row.getNotificationId());
        out.put("created_at", row.getCreatedAt() == null ? "" : row.getCreatedAt().format(ISO));
        out.put("acted_at", iso(row.getActedAt()));
        return out;
    }

    public List<Map<String, Object>> listActions(int studentId, String status, int limit) {
        LambdaQueryWrapper<ProactiveAction> wrapper = new LambdaQueryWrapper<ProactiveAction>()
                .eq(ProactiveAction::getStudentId, studentId);
        String normalized = statusName(status);
        if (normalized != null) {
            wrapper.eq(ProactiveAction::getStatus, normalized);
        }
        wrapper.orderByDesc(ProactiveAction::getCreatedAt).last("LIMIT " + limit);
        List<Map<String, Object>> out = new ArrayList<>();
        for (ProactiveAction row : actionMapper.selectList(wrapper)) {
            out.add(serialize(row));
        }
        return out;
    }

    public Map<String, Object> actionCount(int studentId) {
        Long pending = actionMapper.selectCount(new LambdaQueryWrapper<ProactiveAction>()
                .eq(ProactiveAction::getStudentId, studentId)
                .eq(ProactiveAction::getStatus, "PENDING"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pending", pending == null ? 0 : pending);
        return out;
    }

    private ProactiveAction getOwn(int actionId, int studentId) {
        ProactiveAction row = actionMapper.selectOne(new LambdaQueryWrapper<ProactiveAction>()
                .eq(ProactiveAction::getId, actionId)
                .last("LIMIT 1"));
        if (row == null || row.getStudentId() == null || row.getStudentId() != studentId) {
            throw BizException.notFound("提醒不存在");
        }
        return row;
    }

    /** 关联通知同步置已读（已读时不重复写）。 */
    private void markNotificationRead(ProactiveAction row) {
        if (row.getNotificationId() == null) {
            return;
        }
        Notification notif = notificationMapper.selectById(row.getNotificationId());
        if (notif == null || Boolean.TRUE.equals(notif.getIsRead())) {
            return;
        }
        notif.setIsRead(true);
        notificationMapper.updateById(notif);
    }

    @Transactional
    public Map<String, Object> markRead(int studentId, int actionId) {
        ProactiveAction row = getOwn(actionId, studentId);
        if ("PENDING".equalsIgnoreCase(row.getStatus())) {
            row.setStatus("READ");
        }
        actionMapper.updateById(row);
        markNotificationRead(row);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已读");
        return out;
    }

    @Transactional
    public Map<String, Object> dismiss(int studentId, int actionId) {
        ProactiveAction row = getOwn(actionId, studentId);
        row.setStatus("DISMISSED");
        row.setActedAt(utcNow());
        actionMapper.updateById(row);
        markNotificationRead(row);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已忽略");
        return out;
    }

    @Transactional
    public Map<String, Object> markActed(int studentId, int actionId) {
        ProactiveAction row = getOwn(actionId, studentId);
        row.setStatus("ACTED");
        row.setActedAt(utcNow());
        actionMapper.updateById(row);
        markNotificationRead(row);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已标记处理");
        return out;
    }
}
