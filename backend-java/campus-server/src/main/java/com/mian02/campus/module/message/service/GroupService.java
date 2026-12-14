package com.mian02.campus.module.message.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.message.entity.Group;
import com.mian02.campus.module.message.entity.GroupMember;
import com.mian02.campus.module.message.entity.GroupMessage;
import com.mian02.campus.module.message.mapper.GroupMapper;
import com.mian02.campus.module.message.mapper.GroupMemberMapper;
import com.mian02.campus.module.message.mapper.GroupMessageMapper;
import com.mian02.campus.module.message.util.MessageAttach;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 群聊服务（对应 Python app/api/groups.py）。
 *
 * 口径说明：
 * - 群列表 / 群详情复用与单聊同一套「隐藏水位」（session_key = g-&lt;groupId&gt;）；
 * - 在线人数来自本进程 WebSocket 连接池，跨进程无法对拍；
 * - 免打扰成员不计未读、也收不到实时推送（消息仍落库）；
 * - 成员入群的 joined_at 是 NOT NULL 且无数据库默认值，必须显式写 UTC。
 */
@Service
@RequiredArgsConstructor
public class GroupService {

    /** 与 Python Query(..., min_length=1) + limit(20) 对齐 */
    private static final int SEARCH_LIMIT = 20;
    private static final int GROUP_NAME_MAX = 50;
    private static final int INVITE_CODE_BYTES = 9;
    private static final LocalDateTime EPOCH = LocalDateTime.of(1970, 1, 1, 0, 0);

    private static final SecureRandom RANDOM = new SecureRandom();

    private final GroupMapper groupMapper;
    private final GroupMemberMapper groupMemberMapper;
    private final GroupMessageMapper groupMessageMapper;
    private final UserMapper userMapper;
    private final ChatPresenceService presence;
    private final SessionHiddenService sessionHiddenService;

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    // ==================== 用户搜索 ====================

    public List<Map<String, Object>> searchUsers(int userId, String keyword) {
        String kw = keyword == null ? "" : keyword;
        if (kw.isEmpty()) {
            throw BizException.unprocessable("keyword 至少 1 个字符");
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (User u : userMapper.selectList(new LambdaQueryWrapper<User>()
                .and(w -> w.like(User::getName, kw).or().like(User::getUsername, kw))
                .ne(User::getId, userId)
                .last("LIMIT " + SEARCH_LIMIT))) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", u.getId());
            item.put("name", u.getName());
            item.put("username", u.getUsername());
            item.put("avatar", u.getAvatar());
            // users.role 存枚举名（STUDENT/ADMIN），Python 侧按 SAEnum 取值输出小写
            item.put("role", u.getRole() == null ? "student" : u.getRole().toLowerCase(Locale.ROOT));
            result.add(item);
        }
        return result;
    }

    // ==================== 建群 / 群列表 / 群详情 ====================

    @Transactional
    public Map<String, Object> create(int userId, String name, List<Integer> memberIds) {
        if (name == null) {
            throw BizException.unprocessable("群名称必填");
        }
        Group group = new Group();
        group.setName(name);
        group.setCreatorId(userId);
        group.setIsDismissed(false);
        group.setCreatedAt(utcNow());
        groupMapper.insert(group);

        addMember(group.getId(), userId, "owner");
        if (memberIds != null) {
            for (Integer uid : memberIds) {
                if (uid != null && uid != userId) {
                    addMember(group.getId(), uid, "member");
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", group.getId());
        out.put("name", group.getName());
        return out;
    }

    public List<Map<String, Object>> listGroups(int userId) {
        String memberGroupIds = "SELECT group_id FROM group_members WHERE user_id = " + userId;
        List<Group> groups = groupMapper.selectList(new LambdaQueryWrapper<Group>()
                .inSql(Group::getId, memberGroupIds)
                .eq(Group::getIsDismissed, false));
        Map<String, Integer> watermarks = sessionHiddenService.watermarks(userId);
        Set<Integer> onlineIds = presence.onlineIds();

        List<Map<String, Object>> result = new ArrayList<>();
        for (Group g : groups) {
            List<GroupMember> members = membersOf(g.getId());
            int onlineCount = 0;
            GroupMember mine = null;
            for (GroupMember m : members) {
                if (onlineIds.contains(m.getUserId())) {
                    onlineCount++;
                }
                if (m.getUserId() == userId) {
                    mine = m;
                }
            }
            GroupMessage lastMsg = lastMessage(g.getId());
            // 已删除的会话：与单聊共用一套隐藏水位（来了新消息自动恢复展示）
            if (sessionHiddenService.isHidden(watermarks, "g-" + g.getId(),
                    lastMsg == null ? 0 : lastMsg.getId())) {
                continue;
            }
            LocalDateTime lastRead = mine == null || mine.getLastReadAt() == null ? EPOCH : mine.getLastReadAt();
            int unread = unreadCount(g.getId(), userId, lastRead);
            boolean muted = mine != null && Boolean.TRUE.equals(mine.getIsMuted());
            if (muted) {
                unread = 0;
            }
            result.add(groupView(g, members.size(), onlineCount, lastMsg, unread, muted));
        }
        return result;
    }

    public Map<String, Object> getGroup(int userId, int groupId) {
        GroupMember member = findMember(groupId, userId);
        if (member == null) {
            throw BizException.forbidden("您不是该群成员");
        }
        Group group = groupMapper.selectById(groupId);
        if (group == null) {
            throw BizException.notFound("群组不存在");
        }
        List<GroupMember> members = membersOf(groupId);
        Set<Integer> onlineIds = presence.onlineIds();
        int onlineCount = 0;
        for (GroupMember m : members) {
            if (onlineIds.contains(m.getUserId())) {
                onlineCount++;
            }
        }
        GroupMessage lastMsg = lastMessage(groupId);
        LocalDateTime lastRead = member.getLastReadAt() == null ? EPOCH : member.getLastReadAt();
        int unread = unreadCount(groupId, userId, lastRead);
        boolean muted = Boolean.TRUE.equals(member.getIsMuted());
        if (muted) {
            unread = 0;
        }
        return groupView(group, members.size(), onlineCount, lastMsg, unread, muted);
    }

    private static Map<String, Object> groupView(Group g, int memberCount, int onlineCount,
                                                 GroupMessage lastMsg, int unread, boolean muted) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", g.getId());
        out.put("name", g.getName());
        out.put("avatar", g.getAvatar());
        out.put("creator_id", g.getCreatorId());
        out.put("announcement", g.getAnnouncement());
        out.put("is_dismissed", Boolean.TRUE.equals(g.getIsDismissed()));
        out.put("member_count", memberCount);
        out.put("online_count", onlineCount);
        out.put("last_message", lastMsg == null ? "" : MessageAttach.previewOf(lastMsg.getContent()));
        out.put("last_message_time", lastMsg == null ? null : lastMsg.getCreatedAt());
        out.put("unread_count", unread);
        out.put("is_muted", muted);
        return out;
    }

    // ==================== 成员管理 ====================

    public List<Map<String, Object>> members(int userId, int groupId) {
        if (findMember(groupId, userId) == null) {
            throw BizException.forbidden("您不是该群成员");
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (GroupMember m : membersOf(groupId)) {
            User u = userMapper.selectById(m.getUserId());
            if (u == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("user_id", u.getId());
            item.put("user_name", u.getName());
            item.put("user_avatar", u.getAvatar());
            item.put("role", m.getRole());
            item.put("is_muted", Boolean.TRUE.equals(m.getIsMuted()));
            item.put("joined_at", m.getJoinedAt());
            result.add(item);
        }
        return result;
    }

    @Transactional
    public Map<String, Object> addMembers(int userId, int groupId, List<Integer> userIds) {
        if (findMember(groupId, userId) == null) {
            throw BizException.forbidden("您不是该群成员");
        }
        int added = 0;
        if (userIds != null) {
            for (Integer uid : userIds) {
                if (uid == null || findMember(groupId, uid) != null) {
                    continue;
                }
                addMember(groupId, uid, "member");
                added++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("added", added);
        return out;
    }

    @Transactional
    public Map<String, Object> removeMember(int userId, int groupId, int targetUserId) {
        GroupMember member = findMember(groupId, userId);
        if (member == null || !isAdmin(member)) {
            throw BizException.forbidden("无权移除成员");
        }
        if (targetUserId == userId && "owner".equals(member.getRole())) {
            throw BizException.badRequest("群主不能移除自己");
        }
        GroupMember target = findMember(groupId, targetUserId);
        if (target == null) {
            return message("成员不在群内");
        }
        // 群主不可被移除（含管理员移除群主的场景），需先转让群主或解散群聊
        if ("owner".equals(target.getRole())) {
            throw BizException.badRequest("群主不可被移除，请先转让群主或解散群聊");
        }
        groupMemberMapper.deleteById(target.getId());
        return message("已移除");
    }

    @Transactional
    public Map<String, Object> leave(int userId, int groupId) {
        GroupMember member = findMember(groupId, userId);
        if (member == null) {
            throw BizException.forbidden("您不是该群成员");
        }
        if ("owner".equals(member.getRole())) {
            throw BizException.badRequest("群主不能退群，请先转让群主或解散群聊");
        }
        groupMemberMapper.deleteById(member.getId());
        return message("已退出群聊");
    }

    // ==================== 群消息 ====================

    @Transactional
    public Map<String, Object> send(int userId, int groupId, String content) {
        if (content == null) {
            throw BizException.unprocessable("消息内容必填");
        }
        if (findMember(groupId, userId) == null) {
            throw BizException.forbidden("您不是该群成员");
        }
        User sender = userMapper.selectById(userId);
        GroupMessage msg = new GroupMessage();
        msg.setGroupId(groupId);
        msg.setSenderId(userId);
        msg.setContent(content);
        msg.setCreatedAt(utcNow());
        groupMessageMapper.insert(msg);
        // 回读：DATETIME 无小数秒，保证与 Python 返回的 isoformat 完全一致
        GroupMessage saved = groupMessageMapper.selectById(msg.getId());
        String createdAt = iso(saved == null ? msg.getCreatedAt() : saved.getCreatedAt());

        for (GroupMember m : membersOf(groupId)) {
            // 免打扰成员不接收实时推送（仍会落库，打开群时可见）
            if (m.getUserId() == userId || Boolean.TRUE.equals(m.getIsMuted())) {
                continue;
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("type", "new_group_message");
            payload.put("group_id", groupId);
            payload.put("id", msg.getId());
            payload.put("sender_id", userId);
            payload.put("sender_name", sender == null ? "未知" : sender.getName());
            payload.put("content", content);
            payload.put("created_at", createdAt);
            presence.sendJson(m.getUserId(), payload);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", msg.getId());
        out.put("created_at", createdAt);
        return out;
    }

    public List<Map<String, Object>> messages(int userId, int groupId) {
        if (findMember(groupId, userId) == null) {
            throw BizException.forbidden("您不是该群成员");
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (GroupMessage m : groupMessageMapper.selectList(new LambdaQueryWrapper<GroupMessage>()
                .eq(GroupMessage::getGroupId, groupId)
                .orderByAsc(GroupMessage::getCreatedAt))) {
            User u = userMapper.selectById(m.getSenderId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", m.getId());
            item.put("group_id", m.getGroupId());
            item.put("sender_id", m.getSenderId());
            item.put("sender_name", u == null ? "未知" : u.getName());
            item.put("sender_avatar", u == null ? null : u.getAvatar());
            item.put("content", m.getContent());
            item.put("created_at", m.getCreatedAt());
            result.add(item);
        }
        return result;
    }

    @Transactional
    public Map<String, Object> markRead(int userId, int groupId) {
        GroupMember member = findMember(groupId, userId);
        if (member == null) {
            throw BizException.forbidden("您不是该群成员");
        }
        member.setLastReadAt(utcNow());
        groupMemberMapper.updateById(member);
        return message("已标记为已读");
    }

    // ==================== 群设置（群主/管理员） ====================

    @Transactional
    public Map<String, Object> updateAnnouncement(int userId, int groupId, String announcement) {
        if (announcement == null) {
            throw BizException.unprocessable("群公告必填");
        }
        GroupMember member = findMember(groupId, userId);
        if (member == null) {
            throw BizException.forbidden("您不是该群成员");
        }
        // 群公告属群管理能力：仅群主/管理员可修改（与前端入口守卫一致）
        if (!isAdmin(member)) {
            throw BizException.forbidden("仅群主或管理员可修改群公告");
        }
        Group group = groupMapper.selectById(groupId);
        if (group == null) {
            throw BizException.notFound("群组不存在");
        }
        group.setAnnouncement(announcement.isEmpty() ? null : announcement);
        groupMapper.updateById(group);

        Map<String, Object> out = message("群公告已更新");
        out.put("announcement", group.getAnnouncement());
        return out;
    }

    @Transactional
    public Map<String, Object> updateAvatar(int userId, int groupId, String avatarUrl) {
        if (avatarUrl == null) {
            throw BizException.unprocessable("群头像地址必填");
        }
        GroupMember member = findMember(groupId, userId);
        if (member == null || !isAdmin(member)) {
            throw BizException.forbidden("仅群主或管理员可设置群头像");
        }
        Group group = groupMapper.selectById(groupId);
        if (group == null) {
            throw BizException.notFound("群组不存在");
        }
        group.setAvatar(avatarUrl.isEmpty() ? null : avatarUrl);
        groupMapper.updateById(group);

        Map<String, Object> out = message("群头像已更新");
        out.put("avatar", group.getAvatar());
        return out;
    }

    @Transactional
    public Map<String, Object> updateName(int userId, int groupId, String name) {
        if (name == null) {
            throw BizException.unprocessable("群名称必填");
        }
        String newName = name.trim();
        if (newName.isEmpty()) {
            throw BizException.badRequest("群名称不能为空");
        }
        if (newName.length() > GROUP_NAME_MAX) {
            throw BizException.badRequest("群名称最长 50 个字符");
        }
        GroupMember member = findMember(groupId, userId);
        if (member == null || !isAdmin(member)) {
            throw BizException.forbidden("仅群主或管理员可修改群名称");
        }
        Group group = groupMapper.selectById(groupId);
        if (group == null) {
            throw BizException.notFound("群组不存在");
        }
        group.setName(newName);
        groupMapper.updateById(group);

        Map<String, Object> out = message("群名称已更新");
        out.put("name", group.getName());
        return out;
    }

    @Transactional
    public Map<String, Object> disband(int userId, int groupId) {
        GroupMember member = findMember(groupId, userId);
        if (member == null || !"owner".equals(member.getRole())) {
            throw BizException.forbidden("仅群主可以解散群聊");
        }
        Group group = groupMapper.selectById(groupId);
        if (group == null) {
            throw BizException.notFound("群组不存在");
        }
        group.setIsDismissed(true);
        groupMapper.updateById(group);
        return message("群聊已解散");
    }

    // ==================== 群邀请（群二维码）与免打扰 ====================

    public Map<String, Object> invite(int userId, int groupId) {
        return inviteView(requireGroupAdmin(groupId, userId), false);
    }

    @Transactional
    public Map<String, Object> resetInvite(int userId, int groupId) {
        return inviteView(requireGroupAdmin(groupId, userId), true);
    }

    private Map<String, Object> inviteView(Group group, boolean forceReset) {
        if (forceReset || group.getInviteCode() == null) {
            group.setInviteCode(newInviteCode());
            groupMapper.updateById(group);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("group_id", group.getId());
        out.put("group_name", group.getName());
        out.put("code", group.getInviteCode());
        return out;
    }

    @Transactional
    public Map<String, Object> join(int userId, String code) {
        String inviteCode = code == null ? "" : code.trim();
        if (inviteCode.isEmpty()) {
            throw BizException.badRequest("邀请码不能为空");
        }
        Group group = groupMapper.selectOne(new LambdaQueryWrapper<Group>()
                .eq(Group::getInviteCode, inviteCode)
                .last("LIMIT 1"));
        if (group == null) {
            throw BizException.notFound("邀请链接无效或已失效");
        }
        if (Boolean.TRUE.equals(group.getIsDismissed())) {
            throw BizException.badRequest("该群聊已解散");
        }
        GroupMember existing = findMember(group.getId(), userId);
        if (existing != null) {
            return joinView(group, true, existing.getRole());
        }
        addMember(group.getId(), userId, "member");

        User me = userMapper.selectById(userId);
        // 实时告知群内其他成员有新成员加入（免打扰成员跳过）
        for (GroupMember m : membersOf(group.getId())) {
            if (m.getUserId() == userId || Boolean.TRUE.equals(m.getIsMuted())) {
                continue;
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("type", "group_member_joined");
            payload.put("group_id", group.getId());
            payload.put("user_id", userId);
            payload.put("user_name", me == null ? "未知" : me.getName());
            presence.sendJson(m.getUserId(), payload);
        }
        return joinView(group, false, "member");
    }

    @Transactional
    public Map<String, Object> setMute(int userId, int groupId, boolean muted) {
        GroupMember member = findMember(groupId, userId);
        if (member == null) {
            throw BizException.forbidden("您不是该群成员");
        }
        member.setIsMuted(muted);
        groupMemberMapper.updateById(member);

        Map<String, Object> out = message("已更新");
        out.put("muted", Boolean.TRUE.equals(member.getIsMuted()));
        return out;
    }

    // ==================== 内部工具 ====================

    private GroupMember findMember(int groupId, int userId) {
        return groupMemberMapper.selectOne(new LambdaQueryWrapper<GroupMember>()
                .eq(GroupMember::getGroupId, groupId)
                .eq(GroupMember::getUserId, userId)
                .last("LIMIT 1"));
    }

    private List<GroupMember> membersOf(int groupId) {
        return groupMemberMapper.selectList(new LambdaQueryWrapper<GroupMember>()
                .eq(GroupMember::getGroupId, groupId));
    }

    private GroupMessage lastMessage(int groupId) {
        return groupMessageMapper.selectOne(new LambdaQueryWrapper<GroupMessage>()
                .eq(GroupMessage::getGroupId, groupId)
                .orderByDesc(GroupMessage::getCreatedAt)
                .last("LIMIT 1"));
    }

    private int unreadCount(int groupId, int userId, LocalDateTime lastRead) {
        return Math.toIntExact(groupMessageMapper.selectCount(new LambdaQueryWrapper<GroupMessage>()
                .eq(GroupMessage::getGroupId, groupId)
                .ne(GroupMessage::getSenderId, userId)
                .gt(GroupMessage::getCreatedAt, lastRead)));
    }

    private void addMember(int groupId, int userId, String role) {
        GroupMember member = new GroupMember();
        member.setGroupId(groupId);
        member.setUserId(userId);
        member.setRole(role);
        member.setIsMuted(false);
        // joined_at NOT NULL 且无数据库默认值（Python 侧 default=utcnow）
        member.setJoinedAt(utcNow());
        groupMemberMapper.insert(member);
    }

    /** 校验调用者为群主/管理员，并返回可用（未解散）的群。 */
    private Group requireGroupAdmin(int groupId, int userId) {
        GroupMember member = findMember(groupId, userId);
        if (member == null) {
            throw BizException.forbidden("您不是该群成员");
        }
        if (!isAdmin(member)) {
            throw BizException.forbidden("仅群主或管理员可获取群邀请");
        }
        Group group = groupMapper.selectById(groupId);
        if (group == null) {
            throw BizException.notFound("群组不存在");
        }
        if (Boolean.TRUE.equals(group.getIsDismissed())) {
            throw BizException.badRequest("群聊已解散");
        }
        return group;
    }

    private static boolean isAdmin(GroupMember member) {
        return "owner".equals(member.getRole()) || "admin".equals(member.getRole());
    }

    private static Map<String, Object> joinView(Group group, boolean alreadyMember, String role) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("group_id", group.getId());
        out.put("group_name", group.getName());
        out.put("already_member", alreadyMember);
        out.put("role", role);
        return out;
    }

    private static Map<String, Object> message(String text) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", text);
        return out;
    }

    /** 与 Python secrets.token_urlsafe(9) 一致：9 字节随机数 → 12 位 URL-safe Base64（无填充） */
    private static String newInviteCode() {
        byte[] bytes = new byte[INVITE_CODE_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String iso(LocalDateTime value) {
        return value == null ? "" : value.toString();
    }
}
