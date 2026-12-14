package com.mian02.campus.module.message.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.storage.FileStorageService;
import com.mian02.campus.module.message.entity.Group;
import com.mian02.campus.module.message.entity.GroupMember;
import com.mian02.campus.module.message.entity.GroupMessage;
import com.mian02.campus.module.message.entity.Message;
import com.mian02.campus.module.message.entity.MessageSessionPin;
import com.mian02.campus.module.message.entity.Notification;
import com.mian02.campus.module.message.mapper.GroupMapper;
import com.mian02.campus.module.message.mapper.GroupMemberMapper;
import com.mian02.campus.module.message.mapper.GroupMessageMapper;
import com.mian02.campus.module.message.mapper.MessageMapper;
import com.mian02.campus.module.message.mapper.MessageSessionPinMapper;
import com.mian02.campus.module.message.mapper.NotificationMapper;
import com.mian02.campus.module.message.util.MessageAttach;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 单聊消息服务（对应 Python app/api/messages.py）。
 *
 * 口径说明：
 * - 会话列表 / 文件页 / 未读汇总共用同一套「隐藏水位」判定（见 SessionHiddenService）；
 * - 附件消息的展示口径统一走 MessageAttach（preview_of / parse_attachment）；
 * - 在线状态来自本进程的 WebSocket 连接池（ChatPresenceService）；
 * - 对方离线时落一条站内通知，避免消息只躺在列表里。
 */
@Service
@RequiredArgsConstructor
public class MessageService {

    /** 与 Python Query(200, ge=1, le=500) 对齐 */
    private static final int FILES_LIMIT_MAX = 500;
    private static final int NOTIFICATION_CONTENT_MAX = 120;
    private static final int SESSION_KEY_MAX = 64;
    private static final LocalDateTime EPOCH = LocalDateTime.of(1970, 1, 1, 0, 0);

    private final MessageMapper messageMapper;
    private final MessageSessionPinMapper pinMapper;
    private final GroupMapper groupMapper;
    private final GroupMemberMapper groupMemberMapper;
    private final GroupMessageMapper groupMessageMapper;
    private final NotificationMapper notificationMapper;
    private final UserMapper userMapper;
    private final ChatPresenceService presence;
    private final SessionHiddenService sessionHiddenService;
    private final FileStorageService storage;

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static String iso(LocalDateTime value) {
        return value == null ? "" : value.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
    }

    // ==================== 会话列表 ====================

    public List<Map<String, Object>> conversations(int userId) {
        User me = requireUser(userId);
        // 与 Python 一致：会话对象来自「我发出的接收人 ∪ 我收到的发送人」。
        // 必须保留这层派生表：MySQL 对 `id IN (派生表)` 的返回顺序就和 Python 完全相同，
        // 去掉派生表会变成按主键顺序返回，前端列表次序就和迁移前不一致了。
        String participantIds = "SELECT all_ids.receiver_id FROM ("
                + "SELECT receiver_id AS receiver_id FROM messages WHERE sender_id = " + userId
                + " UNION SELECT sender_id AS receiver_id FROM messages WHERE receiver_id = " + userId
                + ") AS all_ids";
        List<User> others = userMapper.selectList(new LambdaQueryWrapper<User>()
                .inSql(User::getId, participantIds));

        List<Map<String, Object>> result = new ArrayList<>();
        Map<String, Integer> watermarks = sessionHiddenService.watermarks(userId);
        Map<String, Object> tutorConv = null;
        Integer tutorId = me.getTutorId();
        for (User other : others) {
            Message lastMsg = lastMessageBetween(userId, other.getId());
            if (sessionHiddenService.isHidden(watermarks, "s-" + other.getId(),
                    lastMsg == null ? 0 : lastMsg.getId())) {
                continue;
            }
            int unread = Math.toIntExact(messageMapper.selectCount(new LambdaQueryWrapper<Message>()
                    .eq(Message::getSenderId, other.getId())
                    .eq(Message::getReceiverId, userId)
                    .eq(Message::getRead, false)));
            Map<String, Object> conv = conversation(other.getId(), other.getName(), other.getAvatar(),
                    lastMsg == null ? "" : MessageAttach.previewOf(lastMsg.getContent()),
                    lastMsg == null ? null : lastMsg.getCreatedAt(), unread, presence.isOnline(other.getId()));
            // 学生有辅导员时，辅导员会话始终置顶
            if (tutorId != null && tutorId.equals(other.getId())) {
                tutorConv = conv;
            } else {
                result.add(conv);
            }
        }
        if (tutorId != null) {
            if (tutorConv != null) {
                result.add(0, tutorConv);
            } else if (!watermarks.containsKey("s-" + tutorId)) {
                User tutor = userMapper.selectById(tutorId);
                if (tutor != null) {
                    result.add(0, conversation(tutor.getId(), tutor.getName(), tutor.getAvatar(),
                            "", null, 0, presence.isOnline(tutor.getId())));
                }
            }
        }
        return result;
    }

    private Message lastMessageBetween(int userId, int otherId) {
        return messageMapper.selectOne(new LambdaQueryWrapper<Message>()
                .and(w -> w.eq(Message::getSenderId, userId).eq(Message::getReceiverId, otherId))
                .or(w -> w.eq(Message::getSenderId, otherId).eq(Message::getReceiverId, userId))
                .orderByDesc(Message::getCreatedAt)
                .last("LIMIT 1"));
    }

    private static Map<String, Object> conversation(int userId, String userName, String userAvatar,
                                                    String lastMessage, LocalDateTime lastMessageTime,
                                                    int unreadCount, boolean online) {
        Map<String, Object> conv = new LinkedHashMap<>();
        conv.put("user_id", userId);
        conv.put("user_name", userName);
        conv.put("user_avatar", userAvatar);
        conv.put("last_message", lastMessage);
        conv.put("last_message_time", lastMessageTime);
        conv.put("unread_count", unreadCount);
        conv.put("online", online);
        return conv;
    }

    // ==================== 会话置顶 ====================

    public Map<String, Object> listPins(int userId) {
        List<String> keys = new ArrayList<>();
        for (MessageSessionPin row : pinMapper.selectList(new LambdaQueryWrapper<MessageSessionPin>()
                .eq(MessageSessionPin::getUserId, userId)
                .orderByDesc(MessageSessionPin::getPinnedAt))) {
            keys.add(row.getSessionKey());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keys", keys);
        return out;
    }

    @Transactional
    public Map<String, Object> setPin(int userId, String sessionKey, boolean pinned) {
        String key = sessionKey == null ? "" : sessionKey.trim();
        if (key.isEmpty()) {
            throw BizException.badRequest("session_key 不能为空");
        }
        if (key.length() > SESSION_KEY_MAX) {
            throw BizException.badRequest("session_key 过长");
        }
        MessageSessionPin existing = pinMapper.selectOne(new LambdaQueryWrapper<MessageSessionPin>()
                .eq(MessageSessionPin::getUserId, userId)
                .eq(MessageSessionPin::getSessionKey, key)
                .last("LIMIT 1"));
        if (pinned && existing == null) {
            MessageSessionPin row = new MessageSessionPin();
            row.setUserId(userId);
            row.setSessionKey(key);
            row.setPinnedAt(utcNow());
            pinMapper.insert(row);
        } else if (!pinned && existing != null) {
            pinMapper.deleteById(existing.getId());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("key", key);
        out.put("pinned", pinned);
        return out;
    }

    // ==================== 会话删除（用户级隐藏） ====================

    @Transactional
    public Map<String, Object> deleteSession(int userId, String sessionKey) {
        String key = sessionKey == null ? "" : sessionKey.trim();
        int dash = key.indexOf('-');
        String prefix = dash < 0 ? "" : key.substring(0, dash);
        String rawId = dash < 0 ? "" : key.substring(dash + 1);
        if (!("s".equals(prefix) || "g".equals(prefix)) || !rawId.matches("\\d+")) {
            throw BizException.badRequest("session_key 格式不正确");
        }
        int targetId = Integer.parseInt(rawId);
        int latestId;
        if ("s".equals(prefix)) {
            Message lastMsg = messageMapper.selectOne(new LambdaQueryWrapper<Message>()
                    .and(w -> w.eq(Message::getSenderId, userId).eq(Message::getReceiverId, targetId))
                    .or(w -> w.eq(Message::getSenderId, targetId).eq(Message::getReceiverId, userId))
                    .orderByDesc(Message::getId)
                    .last("LIMIT 1"));
            // 同时把该会话置为已读，避免「列表里看不到条目、导航却一直挂着红点」
            messageMapper.update(null, new LambdaUpdateWrapper<Message>()
                    .set(Message::getRead, true)
                    .eq(Message::getSenderId, targetId)
                    .eq(Message::getReceiverId, userId)
                    .eq(Message::getRead, false));
            latestId = lastMsg == null ? 0 : lastMsg.getId();
        } else {
            GroupMember member = groupMemberMapper.selectOne(new LambdaQueryWrapper<GroupMember>()
                    .eq(GroupMember::getGroupId, targetId)
                    .eq(GroupMember::getUserId, userId)
                    .last("LIMIT 1"));
            if (member == null) {
                throw BizException.notFound("群聊不存在或您不是群成员");
            }
            GroupMessage lastMsg = groupMessageMapper.selectOne(new LambdaQueryWrapper<GroupMessage>()
                    .eq(GroupMessage::getGroupId, targetId)
                    .orderByDesc(GroupMessage::getId)
                    .last("LIMIT 1"));
            member.setLastReadAt(utcNow());
            groupMemberMapper.updateById(member);
            latestId = lastMsg == null ? 0 : lastMsg.getId();
        }
        sessionHiddenService.hide(userId, key, latestId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_key", key);
        out.put("hidden_upto_id", latestId);
        return out;
    }

    // ==================== 未读汇总 / 一键清除 ====================

    public Map<String, Object> unreadSummary(int userId) {
        int chat = Math.toIntExact(messageMapper.selectCount(new LambdaQueryWrapper<Message>()
                .eq(Message::getReceiverId, userId)
                .eq(Message::getRead, false)));
        int group = groupUnreadCount(userId);
        int notification = Math.toIntExact(notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId)
                .eq(Notification::getIsRead, false)));
        // 紧急未读（通知 level=urgent）：导航徽标据此切换为强提醒
        int urgentUnread = Math.toIntExact(notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId)
                .eq(Notification::getIsRead, false)
                .eq(Notification::getLevel, "URGENT")));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("chat", chat);
        out.put("group", group);
        out.put("notification", notification);
        out.put("urgent_unread", urgentUnread);
        out.put("total", chat + group + notification);
        return out;
    }

    /** 本人所有群的未读合计：免打扰群不计、只算他人发的、晚于 last_read_at。 */
    private int groupUnreadCount(int userId) {
        int total = 0;
        for (GroupMember member : groupMemberMapper.selectList(new LambdaQueryWrapper<GroupMember>()
                .eq(GroupMember::getUserId, userId)
                .eq(GroupMember::getIsMuted, false))) {
            LocalDateTime last = member.getLastReadAt() == null ? EPOCH : member.getLastReadAt();
            total += Math.toIntExact(groupMessageMapper.selectCount(new LambdaQueryWrapper<GroupMessage>()
                    .eq(GroupMessage::getGroupId, member.getGroupId())
                    .ne(GroupMessage::getSenderId, userId)
                    .gt(GroupMessage::getCreatedAt, last)));
        }
        return total;
    }

    @Transactional
    public Map<String, Object> markAllRead(int userId) {
        int chat = messageMapper.update(null, new LambdaUpdateWrapper<Message>()
                .set(Message::getRead, true)
                .eq(Message::getReceiverId, userId)
                .eq(Message::getRead, false));
        int group = groupMemberMapper.update(null, new LambdaUpdateWrapper<GroupMember>()
                .set(GroupMember::getLastReadAt, utcNow())
                .eq(GroupMember::getUserId, userId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已清除未读");
        out.put("chat", chat);
        out.put("group", group);
        return out;
    }

    // ==================== 跨会话文件汇总 ====================

    public Map<String, Object> listSharedFiles(int userId, String keyword, String fileType, int limit) {
        if (limit < 1 || limit > FILES_LIMIT_MAX) {
            throw BizException.unprocessable("limit 需在 1 到 500 之间");
        }
        Map<String, Integer> watermarks = sessionHiddenService.watermarks(userId);
        List<Map<String, Object>> items = new ArrayList<>();

        // ---- 单聊 ----
        List<Message> singleRows = messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .and(w -> w.eq(Message::getSenderId, userId).or().eq(Message::getReceiverId, userId))
                .likeRight(Message::getContent, "{")
                .orderByDesc(Message::getCreatedAt)
                .last("LIMIT " + limit));
        Set<Integer> peerIds = new LinkedHashSet<>();
        for (Message m : singleRows) {
            peerIds.add(m.getSenderId().equals(userId) ? m.getReceiverId() : m.getSenderId());
        }
        Map<Integer, String> peerNames = namesOf(peerIds);
        for (Message m : singleRows) {
            MessageAttach.Attachment meta = MessageAttach.parse(m.getContent());
            if (meta == null) {
                continue;
            }
            Integer peerId = m.getSenderId().equals(userId) ? m.getReceiverId() : m.getSenderId();
            String sessionKey = "s-" + peerId;
            if (sessionHiddenService.isHidden(watermarks, sessionKey, m.getId())) {
                continue;
            }
            boolean mine = m.getSenderId().equals(userId);
            String peerName = peerNames.getOrDefault(peerId, "");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", "s-" + m.getId());
            item.put("message_id", m.getId());
            item.put("file_type", meta.type());
            item.put("name", meta.text());
            item.put("url", meta.url());
            item.put("size", attachmentSize(meta.url()));
            item.put("duration", meta.duration());
            item.put("session_key", sessionKey);
            item.put("session_name", peerName);
            item.put("is_group", false);
            item.put("sender_name", mine ? "我" : peerName);
            item.put("created_at", m.getCreatedAt());
            items.add(item);
        }

        // ---- 群聊 ----
        List<Integer> groupIds = new ArrayList<>();
        for (GroupMember member : groupMemberMapper.selectList(new LambdaQueryWrapper<GroupMember>()
                .eq(GroupMember::getUserId, userId))) {
            groupIds.add(member.getGroupId());
        }
        if (!groupIds.isEmpty()) {
            List<GroupMessage> groupRows = groupMessageMapper.selectList(new LambdaQueryWrapper<GroupMessage>()
                    .in(GroupMessage::getGroupId, groupIds)
                    .likeRight(GroupMessage::getContent, "{")
                    .orderByDesc(GroupMessage::getCreatedAt)
                    .last("LIMIT " + limit));
            Map<Integer, String> groupNames = new HashMap<>();
            for (Group g : groupMapper.selectBatchIds(groupIds)) {
                groupNames.put(g.getId(), g.getName());
            }
            Set<Integer> senderIds = new LinkedHashSet<>();
            for (GroupMessage m : groupRows) {
                senderIds.add(m.getSenderId());
            }
            Map<Integer, String> senderNames = namesOf(senderIds);
            for (GroupMessage m : groupRows) {
                MessageAttach.Attachment meta = MessageAttach.parse(m.getContent());
                if (meta == null) {
                    continue;
                }
                String sessionKey = "g-" + m.getGroupId();
                if (sessionHiddenService.isHidden(watermarks, sessionKey, m.getId())) {
                    continue;
                }
                boolean mine = m.getSenderId().equals(userId);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", "g-" + m.getId());
                item.put("message_id", m.getId());
                item.put("file_type", meta.type());
                item.put("name", meta.text());
                item.put("url", meta.url());
                item.put("size", attachmentSize(meta.url()));
                item.put("duration", meta.duration());
                item.put("session_key", sessionKey);
                item.put("session_name", groupNames.getOrDefault(m.getGroupId(), ""));
                item.put("is_group", true);
                item.put("sender_name", mine ? "我" : senderNames.getOrDefault(m.getSenderId(), ""));
                item.put("created_at", m.getCreatedAt());
                items.add(item);
            }
        }

        // ---- 过滤 + 排序（最新在前） ----
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (!kw.isEmpty()) {
            items.removeIf(i -> !String.valueOf(i.get("name")).toLowerCase(Locale.ROOT).contains(kw));
        }
        if (fileType != null && MessageAttach.ATTACHMENT_TYPES.contains(fileType)) {
            items.removeIf(i -> !fileType.equals(i.get("file_type")));
        }
        // 与 Python 的稳定倒序一致：先按来源拼接，再按时间倒序（相同时间保持原顺序）
        items.sort((a, b) -> ((LocalDateTime) b.get("created_at")).compareTo((LocalDateTime) a.get("created_at")));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items.size() > limit ? new ArrayList<>(items.subList(0, limit)) : items);
        out.put("total", items.size());
        return out;
    }

    /** 附件在磁盘上的字节数；聊天文件只保留 7 天，过期条目统一返回 0。 */
    private int attachmentSize(String url) {
        String prefix = "/api/files/";
        if (url == null || !url.startsWith(prefix)) {
            return 0;
        }
        String rest = url.substring(prefix.length());
        int slash = rest.indexOf('/');
        if (slash <= 0) {
            return 0;
        }
        String category = rest.substring(0, slash);
        String name = rest.substring(slash + 1);
        String subDir = FileStorageService.CATEGORY_DIRS.get(category);
        if (name.isEmpty() || subDir == null) {
            return 0;
        }
        Path path = storage.resolveSafe(name, subDir);
        if (path == null) {
            return 0;
        }
        try {
            return (int) Files.size(path);
        } catch (IOException e) {
            return 0;
        }
    }

    // ==================== 历史消息 / 已读 ====================

    public List<Map<String, Object>> history(int userId, int targetId) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Message m : messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .and(w -> w.eq(Message::getSenderId, userId).eq(Message::getReceiverId, targetId))
                .or(w -> w.eq(Message::getSenderId, targetId).eq(Message::getReceiverId, userId))
                .orderByAsc(Message::getCreatedAt))) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", m.getId());
            item.put("sender_id", m.getSenderId());
            item.put("receiver_id", m.getReceiverId());
            item.put("content", m.getContent());
            item.put("read", Boolean.TRUE.equals(m.getRead()));
            item.put("created_at", m.getCreatedAt());
            result.add(item);
        }
        return result;
    }

    @Transactional
    public Map<String, Object> markRead(int userId, int fromUserId) {
        int count = Math.toIntExact(messageMapper.selectCount(new LambdaQueryWrapper<Message>()
                .eq(Message::getSenderId, fromUserId)
                .eq(Message::getReceiverId, userId)
                .eq(Message::getRead, false)));
        messageMapper.update(null, new LambdaUpdateWrapper<Message>()
                .set(Message::getRead, true)
                .eq(Message::getSenderId, fromUserId)
                .eq(Message::getReceiverId, userId)
                .eq(Message::getRead, false));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "marked read");
        out.put("count", count);
        return out;
    }

    // ==================== 发送消息 ====================

    @Transactional
    public Map<String, Object> send(int userId, Integer receiverId, String content) {
        if (receiverId == null) {
            throw BizException.unprocessable("接收用户必填");
        }
        if (content == null) {
            throw BizException.unprocessable("消息内容必填");
        }
        User receiver = userMapper.selectById(receiverId);
        if (receiver == null) {
            throw BizException.notFound("接收用户不存在");
        }
        User sender = requireUser(userId);
        Message msg = new Message();
        msg.setSenderId(userId);
        msg.setReceiverId(receiverId);
        msg.setContent(content);
        msg.setRead(false);
        msg.setCreatedAt(utcNow());
        messageMapper.insert(msg);

        // 回读一次：数据库 DATETIME 无小数秒，保证与 Python 返回的 isoformat 完全一致
        Message saved = messageMapper.selectById(msg.getId());
        String createdAt = iso(saved == null ? msg.getCreatedAt() : saved.getCreatedAt());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "new_message");
        payload.put("id", msg.getId());
        payload.put("sender_id", userId);
        payload.put("sender_name", sender.getName());
        payload.put("content", content);
        payload.put("created_at", createdAt);
        presence.sendJson(receiverId, payload);

        // 离线兜底：对方没有 WebSocket 连接时写站内通知，避免消息只躺在列表里
        if (!presence.isOnline(receiverId)) {
            Notification notification = new Notification();
            notification.setUserId(receiverId);
            notification.setTitle(sender.getName() + " 发来消息");
            notification.setContent(content.length() > NOTIFICATION_CONTENT_MAX
                    ? content.substring(0, NOTIFICATION_CONTENT_MAX) : content);
            notification.setType("MESSAGE");
            notification.setLevel("NORMAL");
            notification.setIsRead(false);
            notification.setLink("/student/messages");
            notification.setRelatedId(msg.getId());
            notification.setSenderId(userId);
            // notifications.created_at 与 Python 一致用数据库本地时间（server_default=func.now()）
            notification.setCreatedAt(LocalDateTime.now());
            notificationMapper.insert(notification);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", msg.getId());
        out.put("created_at", createdAt);
        return out;
    }

    // ==================== 内部工具 ====================

    private User requireUser(int userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }

    private Map<Integer, String> namesOf(Set<Integer> ids) {
        Map<Integer, String> names = new HashMap<>();
        if (ids.isEmpty()) {
            return names;
        }
        for (User user : userMapper.selectBatchIds(ids)) {
            names.put(user.getId(), user.getName());
        }
        return names;
    }
}
