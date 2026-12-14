package com.mian02.campus.module.message.service;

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
import java.util.List;

/**
 * 统一站内通知设施（对应 Python app/services/notification_service.py）。
 * 枚举列在 MySQL 中存大写枚举名（SYSTEM / IMPORTANT 等）。
 * 实时 SSE 推送（Python hub.publish）在 P7 实时模块接入前先跳过，前端下次轮询即可看到。
 */
@Service
@RequiredArgsConstructor
public class NotificationService {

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
        n.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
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
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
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
}
