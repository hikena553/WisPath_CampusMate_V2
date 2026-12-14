package com.mian02.campus.module.message.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.auth.entity.SmsLog;
import com.mian02.campus.module.auth.mapper.SmsLogMapper;
import com.mian02.campus.module.message.entity.Notification;
import com.mian02.campus.module.message.mapper.NotificationMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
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
 * 统一站内通知设施（对应 Python app/services/notification_service.py）。
 * 枚举列在 MySQL 中存大写枚举名（SYSTEM / IMPORTANT 等）。
 * 实时 SSE 推送（Python hub.publish）在 P7 实时模块接入前先跳过，前端下次轮询即可看到。
 */
@Service
@RequiredArgsConstructor
public class NotificationService {

    private static final DateTimeFormatter CREATED_AT_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static final String TYPE_SYSTEM = "SYSTEM";
    public static final String LEVEL_NORMAL = "NORMAL";
    public static final String LEVEL_IMPORTANT = "IMPORTANT";
    public static final String LEVEL_URGENT = "URGENT";

    private final NotificationMapper notificationMapper;
    private final UserMapper userMapper;
    private final SmsLogMapper smsLogMapper;

    @Transactional
    public Notification sendNotification(int userId, String title, String content, String type,
                                         String link, Integer relatedId, Integer senderId, String level) {
        User user = userMapper.selectById(userId);
        Notification n = new Notification();
        n.setUserId(userId);
        n.setTitle(title);
        n.setContent(content);
        n.setType(type == null ? TYPE_SYSTEM : type);
        n.setLevel(level == null ? LEVEL_NORMAL : level);
        n.setIsRead(false);
        n.setLink(link);
        n.setRelatedId(relatedId);
        n.setSenderId(senderId);
        // notifications.created_at 在 Python 侧是 server_default=func.now()（数据库本地时间），
        // 与 messages 等模型显式写 UTC 不同；写错会在列表里显示成「8 小时前」。
        n.setCreatedAt(LocalDateTime.now());
        notificationMapper.insert(n);

        // 短信通道为预留桩：只落一条 not_configured 日志（与 Python send_sms 一致）
        SmsLog log = new SmsLog();
        log.setUserId(userId);
        log.setReceiverPhone(user == null ? null : user.getPhone());
        log.setProvider("");
        log.setTemplate(null);
        log.setContent(content);
        log.setStatus("not_configured");
        log.setError("短信通道为预留桩，尚未接入服务商");
        log.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        smsLogMapper.insert(log);
        return n;
    }

    @Transactional
    public void sendBatchNotifications(List<Integer> userIds, String title, String content, String type,
                                       String link, Integer relatedId, Integer senderId, String level) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (User u : userMapper.selectBatchIds(userIds)) {
            Notification n = new Notification();
            n.setUserId(u.getId());
            n.setTitle(title);
            n.setContent(content);
            n.setType(type == null ? TYPE_SYSTEM : type);
            n.setLevel(level == null ? LEVEL_NORMAL : level);
            n.setIsRead(false);
            n.setLink(link);
            n.setRelatedId(relatedId);
            n.setSenderId(senderId);
            n.setCreatedAt(now);
            notificationMapper.insert(n);
        }
    }

    // ==================== 当前用户的通知列表 / 已读 / 删除 ====================

    public List<Map<String, Object>> listNotifications(int userId, Boolean isRead, String type,
                                                       int page, int pageSize) {
        if (page < 1) {
            throw BizException.unprocessable("page 需大于等于 1");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw BizException.unprocessable("page_size 需在 1 到 100 之间");
        }
        LambdaQueryWrapper<Notification> wrapper = new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId);
        if (isRead != null) {
            wrapper.eq(Notification::getIsRead, isRead);
        }
        // 库内枚举存大写名，入参是前端使用的枚举值（小写）
        if (type != null && !type.isEmpty()) {
            wrapper.eq(Notification::getType, type.toUpperCase(Locale.ROOT));
        }
        wrapper.orderByDesc(Notification::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + ((long) (page - 1) * pageSize));

        List<Map<String, Object>> result = new ArrayList<>();
        for (Notification n : notificationMapper.selectList(wrapper)) {
            String senderName = null;
            if (n.getSenderId() != null) {
                User sender = userMapper.selectById(n.getSenderId());
                senderName = sender == null ? null : sender.getName();
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", n.getId());
            item.put("title", n.getTitle());
            item.put("content", n.getContent());
            item.put("type", n.getType() == null ? "system" : n.getType().toLowerCase(Locale.ROOT));
            item.put("is_read", Boolean.TRUE.equals(n.getIsRead()));
            item.put("level", n.getLevel() == null ? "normal" : n.getLevel().toLowerCase(Locale.ROOT));
            item.put("link", n.getLink());
            item.put("related_id", n.getRelatedId());
            item.put("sender_name", senderName);
            item.put("created_at", n.getCreatedAt() == null ? "" : n.getCreatedAt().format(CREATED_AT_FORMAT));
            result.add(item);
        }
        return result;
    }

    public Map<String, Object> notificationCount(int userId) {
        int total = Math.toIntExact(notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId)));
        int unread = Math.toIntExact(notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId)
                .eq(Notification::getIsRead, false)));
        int urgentUnread = Math.toIntExact(notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId)
                .eq(Notification::getIsRead, false)
                .eq(Notification::getLevel, LEVEL_URGENT)));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("unread", unread);
        out.put("urgent_unread", urgentUnread);
        return out;
    }

    /** 标记已读；ids 为空表示当前用户全部未读。返回实际更新条数。 */
    @Transactional
    public int markRead(int userId, List<Integer> ids) {
        List<Notification> rows = notificationMapper.selectList(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId)
                .eq(Notification::getIsRead, false)
                .in(ids != null && !ids.isEmpty(), Notification::getId, ids));
        for (Notification row : rows) {
            row.setIsRead(true);
            notificationMapper.updateById(row);
        }
        return rows.size();
    }

    @Transactional
    public int markAllRead(int userId) {
        return notificationMapper.update(null, new LambdaUpdateWrapper<Notification>()
                .set(Notification::getIsRead, true)
                .eq(Notification::getUserId, userId)
                .eq(Notification::getIsRead, false));
    }

    @Transactional
    public void deleteNotification(int userId, int notificationId) {
        Notification notification = notificationMapper.selectOne(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getId, notificationId)
                .eq(Notification::getUserId, userId)
                .last("LIMIT 1"));
        if (notification == null) {
            throw BizException.notFound("通知不存在");
        }
        notificationMapper.deleteById(notificationId);
    }
}
