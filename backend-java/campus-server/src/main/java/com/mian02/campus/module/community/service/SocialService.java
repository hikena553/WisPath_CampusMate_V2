package com.mian02.campus.module.community.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.community.entity.CommunityPost;
import com.mian02.campus.module.community.entity.Follow;
import com.mian02.campus.module.community.entity.ForumMessage;
import com.mian02.campus.module.community.entity.FriendSetting;
import com.mian02.campus.module.community.mapper.CommunityPostMapper;
import com.mian02.campus.module.community.mapper.FollowMapper;
import com.mian02.campus.module.community.mapper.ForumMessageMapper;
import com.mian02.campus.module.community.mapper.FriendSettingMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 社交关系与论坛互动消息的统一服务层（对应 Python app/services/social_service.py）。
 *
 * - 关注口径唯一实现：通讯录、推荐关注、个人主页关系都走这里，避免同一个人在不同页面显示不同关系；
 * - 论坛互动消息写入口只有 pushForumMessage 一处，自己触发自己的互动不打扰；
 * - 好友设置一张表两个方向（我设的 mine / 对方设的 peer），动态权限单向生效。
 */
@Service
@RequiredArgsConstructor
public class SocialService {

    /** 亲密关系可用标识：空串表示未设置，不在表内的一律拒绝。 */
    private static final Set<String> INTIMACIES = Set.of("bestie", "buddy", "partner", "deskmate");
    private static final List<String> SETTING_FIELDS = List.of(
            "remark", "care", "mute", "blocked", "hide_peer_posts", "hide_my_posts", "intimacy");
    private static final Set<String> MESSAGE_KINDS = Set.of("like", "favorite", "comment", "follow");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final FollowMapper followMapper;
    private final ForumMessageMapper forumMessageMapper;
    private final FriendSettingMapper friendSettingMapper;
    private final CommunityPostMapper postMapper;
    private final UserMapper userMapper;

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static String roleValue(User user) {
        if (user == null || user.getRole() == null) {
            return "";
        }
        return user.getRole().toLowerCase(Locale.ROOT);
    }

    // ==================== 关注关系 ====================

    public boolean isFollowing(int followerId, int targetId) {
        return followMapper.selectCount(new LambdaQueryWrapper<Follow>()
                .eq(Follow::getFollowerId, followerId)
                .eq(Follow::getFollowingId, targetId)) > 0;
    }

    public Set<Integer> friendIds(int userId) {
        Set<Integer> following = new LinkedHashSet<>();
        for (Follow row : followMapper.selectList(new LambdaQueryWrapper<Follow>()
                .eq(Follow::getFollowerId, userId))) {
            if (row.getFollowingId() != null) {
                following.add(row.getFollowingId());
            }
        }
        Set<Integer> followers = new HashSet<>();
        for (Follow row : followMapper.selectList(new LambdaQueryWrapper<Follow>()
                .eq(Follow::getFollowingId, userId))) {
            if (row.getFollowerId() != null) {
                followers.add(row.getFollowerId());
            }
        }
        following.retainAll(followers);
        return following;
    }

    public Map<String, Object> counts(int userId) {
        int following = Math.toIntExact(followMapper.selectCount(new LambdaQueryWrapper<Follow>()
                .eq(Follow::getFollowerId, userId)));
        int followers = Math.toIntExact(followMapper.selectCount(new LambdaQueryWrapper<Follow>()
                .eq(Follow::getFollowingId, userId)));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("following", following);
        out.put("followers", followers);
        out.put("friends", friendIds(userId).size());
        return out;
    }

    /** 双方关系 + 目标用户的三项计数（主页数字区与关注按钮共用这一份结果）。 */
    public Map<String, Object> relation(int viewerId, int targetId) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("is_following", false);
        state.put("is_follower", false);
        state.put("is_friend", false);
        state.put("following", 0);
        state.put("followers", 0);
        state.put("friends", 0);
        if (viewerId <= 0 || targetId <= 0) {
            return state;
        }
        state.putAll(counts(targetId));
        if (viewerId == targetId) {
            return state;
        }
        boolean forward = isFollowing(viewerId, targetId);
        boolean backward = isFollowing(targetId, viewerId);
        state.put("is_following", forward);
        state.put("is_follower", backward);
        state.put("is_friend", forward && backward);
        return state;
    }

    public Map<String, Object> relationFor(int viewerId, int targetId) {
        requireUser(targetId);
        return relation(viewerId, targetId);
    }

    /** 关注（幂等）：已关注不重复写，重复调用只返回最新关系。 */
    @Transactional
    public Map<String, Object> follow(User follower, int targetId) {
        boolean exists = isFollowing(follower.getId(), targetId);
        if (!exists) {
            Follow follow = new Follow();
            follow.setFollowerId(follower.getId());
            follow.setFollowingId(targetId);
            follow.setCreatedAt(utcNow());
            followMapper.insert(follow);
            pushForumMessage(targetId, follower, "FOLLOW", null, null,
                    String.valueOf(follower.getName()) + " 关注了你");
        }
        return relation(follower.getId(), targetId);
    }

    public Map<String, Object> followBy(int followerId, int targetId) {
        if (followerId == targetId) {
            throw BizException.badRequest("不能关注自己");
        }
        return follow(requireUser(followerId), requireUser(targetId).getId());
    }

    /** 取消关注：同时撤回还没读的「新粉丝」消息（对方已反悔，作者不该再看到）。 */
    @Transactional
    public Map<String, Object> unfollow(User follower, int targetId) {
        int deleted = followMapper.delete(new LambdaQueryWrapper<Follow>()
                .eq(Follow::getFollowerId, follower.getId())
                .eq(Follow::getFollowingId, targetId));
        if (deleted > 0) {
            forumMessageMapper.delete(new LambdaQueryWrapper<ForumMessage>()
                    .eq(ForumMessage::getUserId, targetId)
                    .eq(ForumMessage::getActorId, follower.getId())
                    .eq(ForumMessage::getKind, "FOLLOW")
                    .eq(ForumMessage::getIsRead, false));
        }
        return relation(follower.getId(), targetId);
    }

    public Map<String, Object> unfollowBy(int followerId, int targetId) {
        if (followerId == targetId) {
            throw BizException.badRequest("不能取关自己");
        }
        requireUser(targetId);
        return unfollow(requireUser(followerId), targetId);
    }

    // ==================== 论坛互动消息 ====================

    /**
     * 写入一条论坛互动消息。自己触发自己的互动不打扰（返回 null）。
     * 不单独提交事务：调用方（点赞/评论）本来就在同一事务里统一提交。
     */
    public ForumMessage pushForumMessage(int userId, User actor, String kind, Integer postId,
                                         String postTitle, String content) {
        if (userId <= 0 || actor == null || actor.getId() == null || actor.getId() == userId) {
            return null;
        }
        ForumMessage msg = new ForumMessage();
        msg.setUserId(userId);
        msg.setActorId(actor.getId());
        msg.setKind(kind);
        msg.setPostId(postId);
        msg.setPostTitle(postTitle == null || postTitle.isEmpty() ? null : truncate(postTitle, 200));
        msg.setContent(content == null || content.isEmpty() ? null : truncate(content, 500));
        msg.setIsRead(false);
        forumMessageMapper.insert(msg);
        return msg;
    }

    public List<Map<String, Object>> forumMessages(int userId, String kind, boolean unreadOnly,
                                                   int limit, int offset) {
        if (limit < 1 || limit > 100) {
            throw BizException.unprocessable("limit 需在 1-100 之间");
        }
        if (offset < 0) {
            throw BizException.unprocessable("offset 需大于等于 0");
        }
        LambdaQueryWrapper<ForumMessage> query = new LambdaQueryWrapper<ForumMessage>()
                .eq(ForumMessage::getUserId, userId);
        if (kind != null && !kind.isEmpty()) {
            if (!MESSAGE_KINDS.contains(kind)) {
                throw BizException.badRequest("无法识别的互动类型");
            }
            query.eq(ForumMessage::getKind, kind.toUpperCase(Locale.ROOT));
        }
        if (unreadOnly) {
            query.eq(ForumMessage::getIsRead, false);
        }
        query.orderByDesc(ForumMessage::getCreatedAt)
                .last("LIMIT " + limit + " OFFSET " + offset);
        List<ForumMessage> rows = forumMessageMapper.selectList(query);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Integer, User> actors = new LinkedHashMap<>();
        Set<Integer> actorIds = new LinkedHashSet<>();
        for (ForumMessage row : rows) {
            if (row.getActorId() != null) {
                actorIds.add(row.getActorId());
            }
        }
        if (!actorIds.isEmpty()) {
            for (User user : userMapper.selectBatchIds(actorIds)) {
                actors.put(user.getId(), user);
            }
        }
        Map<Integer, String> covers = postCovers(rows);
        List<Map<String, Object>> result = new ArrayList<>();
        for (ForumMessage row : rows) {
            User actor = actors.get(row.getActorId());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", row.getId());
            out.put("kind", row.getKind() == null ? null : row.getKind().toLowerCase(Locale.ROOT));
            out.put("actor_id", row.getActorId());
            out.put("post_id", row.getPostId());
            out.put("post_title", row.getPostTitle());
            out.put("post_cover", row.getPostId() == null ? null : covers.get(row.getPostId()));
            out.put("content", row.getContent());
            out.put("is_read", Boolean.TRUE.equals(row.getIsRead()));
            out.put("created_at", row.getCreatedAt());
            out.put("actor_name", actor == null ? "已注销用户" : actor.getName());
            out.put("actor_avatar", actor == null ? null : actor.getAvatar());
            result.add(out);
        }
        return result;
    }

    /** 帖子的首图（互动消息行右侧缩略图），一次查完这一页涉及的所有帖子。 */
    private Map<Integer, String> postCovers(List<ForumMessage> messages) {
        Set<Integer> postIds = new LinkedHashSet<>();
        for (ForumMessage msg : messages) {
            if (msg.getPostId() != null) {
                postIds.add(msg.getPostId());
            }
        }
        Map<Integer, String> covers = new LinkedHashMap<>();
        if (postIds.isEmpty()) {
            return covers;
        }
        for (CommunityPost post : postMapper.selectBatchIds(postIds)) {
            String url = "";
            String images = post.getImages();
            if (images != null && !images.isEmpty()) {
                String raw = images.strip();
                if (raw.startsWith("[")) {
                    try {
                        JsonNode node = JSON.readTree(raw);
                        if (node != null && node.isArray() && !node.isEmpty()) {
                            JsonNode first = node.get(0);
                            url = first.isNull() || (first.isBoolean() && !first.asBoolean()) ? "" : first.asText("");
                        }
                    } catch (Exception ignored) {
                        url = "";
                    }
                } else if (raw.startsWith("http://") || raw.startsWith("https://") || raw.startsWith("/")) {
                    url = raw;
                }
            }
            if (!url.isEmpty()) {
                covers.put(post.getId(), url);
            }
        }
        return covers;
    }

    /** 标记已读；ids 为空表示全部已读。 */
    @Transactional
    public int markForumRead(int userId, List<Integer> ids) {
        LambdaUpdateWrapper<ForumMessage> update = new LambdaUpdateWrapper<ForumMessage>()
                .eq(ForumMessage::getUserId, userId)
                .eq(ForumMessage::getIsRead, false)
                .set(ForumMessage::getIsRead, true);
        if (ids != null && !ids.isEmpty()) {
            update.in(ForumMessage::getId, ids);
        }
        return forumMessageMapper.update(null, update);
    }

    public int unreadCount(int userId) {
        return Math.toIntExact(forumMessageMapper.selectCount(new LambdaQueryWrapper<ForumMessage>()
                .eq(ForumMessage::getUserId, userId)
                .eq(ForumMessage::getIsRead, false)));
    }

    // ==================== 通讯录 / 推荐关注 ====================

    public List<Map<String, Object>> contactList(int viewerId, String tab, String keyword, int limit) {
        User viewer = requireUser(viewerId);
        if (limit < 1 || limit > 500) {
            throw BizException.unprocessable("limit 需在 1-500 之间");
        }
        Set<Integer> ids = new LinkedHashSet<>();
        if ("following".equals(tab)) {
            for (Follow row : followMapper.selectList(new LambdaQueryWrapper<Follow>()
                    .eq(Follow::getFollowerId, viewer.getId()))) {
                if (row.getFollowingId() != null) {
                    ids.add(row.getFollowingId());
                }
            }
        } else if ("followers".equals(tab)) {
            for (Follow row : followMapper.selectList(new LambdaQueryWrapper<Follow>()
                    .eq(Follow::getFollowingId, viewer.getId()))) {
                if (row.getFollowerId() != null) {
                    ids.add(row.getFollowerId());
                }
            }
        } else if ("friends".equals(tab)) {
            ids.addAll(friendIds(viewer.getId()));
        } else {
            throw BizException.badRequest("无法识别的通讯录页签");
        }
        if (ids.isEmpty()) {
            return List.of();
        }
        LambdaQueryWrapper<User> query = new LambdaQueryWrapper<User>().in(User::getId, ids);
        String kw = keyword == null ? "" : keyword.strip();
        if (!kw.isEmpty()) {
            query.and(w -> w.like(User::getName, kw).or().like(User::getUsername, kw)
                    .or().like(User::getClassName, kw));
        }
        query.last("LIMIT " + limit);
        List<User> users = userMapper.selectList(query);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (User user : users) {
            Map<String, Object> relation = relation(viewer.getId(), user.getId());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", user.getId());
            out.put("name", user.getName());
            out.put("username", user.getUsername());
            out.put("avatar", user.getAvatar());
            out.put("role", roleValue(user));
            out.put("college", user.getCollege());
            out.put("class_name", user.getClassName());
            out.put("signature", user.getSignature());
            out.put("is_following", relation.get("is_following"));
            out.put("is_follower", relation.get("is_follower"));
            out.put("is_friend", relation.get("is_friend"));
            rows.add(out);
        }
        return rows;
    }

    /** 推荐关注：同学院优先，排除自己与已关注的人。 */
    public List<Map<String, Object>> suggestions(int viewerId, int limit) {
        User viewer = requireUser(viewerId);
        if (limit < 1 || limit > 30) {
            throw BizException.unprocessable("limit 需在 1-30 之间");
        }
        Set<Integer> followed = new LinkedHashSet<>();
        for (Follow row : followMapper.selectList(new LambdaQueryWrapper<Follow>()
                .eq(Follow::getFollowerId, viewer.getId()))) {
            if (row.getFollowingId() != null) {
                followed.add(row.getFollowingId());
            }
        }
        List<User> users;
        if (viewer.getCollege() != null && !viewer.getCollege().isEmpty()) {
            List<User> same = selectSuggestions(viewer, followed, limit, true);
            if (same.size() >= limit) {
                users = same;
            } else {
                users = new ArrayList<>(same);
                users.addAll(selectSuggestions(viewer, followed, limit - same.size(), false));
            }
        } else {
            users = selectSuggestions(viewer, followed, limit, null);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (User user : users) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", user.getId());
            out.put("name", user.getName());
            out.put("username", user.getUsername());
            out.put("avatar", user.getAvatar());
            out.put("role", roleValue(user));
            out.put("college", user.getCollege());
            out.put("class_name", user.getClassName());
            out.put("signature", user.getSignature());
            rows.add(out);
        }
        return rows;
    }

    private List<User> selectSuggestions(User viewer, Set<Integer> followed, int limit, Boolean sameCollege) {
        LambdaQueryWrapper<User> query = new LambdaQueryWrapper<User>().ne(User::getId, viewer.getId());
        if (!followed.isEmpty()) {
            query.notIn(User::getId, followed);
        }
        if (sameCollege != null) {
            if (sameCollege) {
                query.eq(User::getCollege, viewer.getCollege());
            } else {
                query.ne(User::getCollege, viewer.getCollege());
            }
        }
        query.last("LIMIT " + Math.max(1, limit));
        return userMapper.selectList(query);
    }

    // ==================== 好友设置 ====================

    /** 我设的 + 对方设的，一次给全。 */
    public Map<String, Object> friendSettingState(int viewerId, int peerId) {
        checkPeer(viewerId, peerId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mine", settingOut(getRow(viewerId, peerId), peerId));
        out.put("peer", settingOut(getRow(peerId, viewerId), viewerId));
        return out;
    }

    public List<Map<String, Object>> friendSettingsAll(int userId) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (FriendSetting row : friendSettingMapper.selectList(new LambdaQueryWrapper<FriendSetting>()
                .eq(FriendSetting::getUserId, userId))) {
            rows.add(settingOut(row, row.getPeerId()));
        }
        return rows;
    }

    /** 局部更新好友设置；没有任何改动时不写库（避免每次进主页都留一行时间戳）。 */
    @Transactional
    public Map<String, Object> saveFriendSetting(int userId, int peerId, Map<String, Object> patch) {
        checkPeer(userId, peerId);
        if (patch == null) {
            patch = new LinkedHashMap<>();
        }
        // 与 Python 的 FriendSettingIn 对齐：只认白名单字段，未知字段直接丢弃
        patch.keySet().retainAll(SETTING_FIELDS);
        if (patch.get("intimacy") != null) {
            String code = String.valueOf(patch.get("intimacy")).strip();
            if (!code.isEmpty() && !INTIMACIES.contains(code)) {
                throw BizException.badRequest("不支持的亲密关系标识");
            }
            patch.put("intimacy", code);
        }
        if (patch.get("remark") != null) {
            patch.put("remark", String.valueOf(patch.get("remark")).strip());
        }
        FriendSetting row = getRow(userId, peerId);
        boolean changed = false;
        if (row == null) {
            if (!hasMeaningfulValue(patch)) {
                return settingOut(null, peerId);
            }
            row = new FriendSetting();
            row.setUserId(userId);
            row.setPeerId(peerId);
            changed = true;
        }
        for (String field : SETTING_FIELDS) {
            if (!patch.containsKey(field) || patch.get(field) == null) {
                continue;
            }
            if (applyField(row, field, patch.get(field))) {
                changed = true;
            }
        }
        if (changed) {
            row.setUpdatedAt(utcNow());
            if (row.getId() == null) {
                friendSettingMapper.insert(row);
            } else {
                friendSettingMapper.updateById(row);
            }
        }
        return settingOut(row, peerId);
    }

    private static boolean hasMeaningfulValue(Map<String, Object> patch) {
        for (Object value : patch.values()) {
            if (value == null) {
                continue;
            }
            if (value instanceof Boolean bool) {
                if (bool) {
                    return true;
                }
                continue;
            }
            if (value instanceof Number number) {
                if (number.doubleValue() != 0) {
                    return true;
                }
                continue;
            }
            if (!String.valueOf(value).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean applyField(FriendSetting row, String field, Object value) {
        switch (field) {
            case "remark" -> {
                String text = String.valueOf(value);
                if (!Objects.equals(row.getRemark(), text)) {
                    row.setRemark(text);
                    return true;
                }
            }
            case "care" -> {
                boolean flag = asBool(value);
                if (!Objects.equals(row.getCare(), flag)) {
                    row.setCare(flag);
                    return true;
                }
            }
            case "mute" -> {
                boolean flag = asBool(value);
                if (!Objects.equals(row.getMute(), flag)) {
                    row.setMute(flag);
                    return true;
                }
            }
            case "blocked" -> {
                boolean flag = asBool(value);
                if (!Objects.equals(row.getBlocked(), flag)) {
                    row.setBlocked(flag);
                    return true;
                }
            }
            case "hide_peer_posts" -> {
                boolean flag = asBool(value);
                if (!Objects.equals(row.getHidePeerPosts(), flag)) {
                    row.setHidePeerPosts(flag);
                    return true;
                }
            }
            case "hide_my_posts" -> {
                boolean flag = asBool(value);
                if (!Objects.equals(row.getHideMyPosts(), flag)) {
                    row.setHideMyPosts(flag);
                    return true;
                }
            }
            case "intimacy" -> {
                String text = String.valueOf(value);
                if (!Objects.equals(row.getIntimacy(), text)) {
                    row.setIntimacy(text);
                    return true;
                }
            }
            default -> {
                return false;
            }
        }
        return false;
    }

    private static boolean asBool(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    private FriendSetting getRow(int userId, int peerId) {
        return friendSettingMapper.selectOne(new LambdaQueryWrapper<FriendSetting>()
                .eq(FriendSetting::getUserId, userId)
                .eq(FriendSetting::getPeerId, peerId)
                .last("LIMIT 1"));
    }

    /** 把 ORM 行拍平成接口结构；没有行时给一份全默认（等价于「什么都没设」）。 */
    private static Map<String, Object> settingOut(FriendSetting row, Integer peerId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("peer_id", peerId);
        for (String field : SETTING_FIELDS) {
            Object value;
            if (row == null) {
                value = "remark".equals(field) || "intimacy".equals(field) ? "" : false;
            } else {
                value = readField(row, field);
            }
            out.put(field, value);
        }
        return out;
    }

    private static Object readField(FriendSetting row, String field) {
        return switch (field) {
            case "remark" -> row.getRemark() == null ? "" : row.getRemark();
            case "care" -> Boolean.TRUE.equals(row.getCare());
            case "mute" -> Boolean.TRUE.equals(row.getMute());
            case "blocked" -> Boolean.TRUE.equals(row.getBlocked());
            case "hide_peer_posts" -> Boolean.TRUE.equals(row.getHidePeerPosts());
            case "hide_my_posts" -> Boolean.TRUE.equals(row.getHideMyPosts());
            case "intimacy" -> row.getIntimacy() == null ? "" : row.getIntimacy();
            default -> null;
        };
    }

    // ==================== 动态可见性 ====================

    /**
     * 信息流里该对 viewer 隐藏的作者集合：① viewer 自己「不看 TA 的动态」；
     * ② 对方「不让 viewer 看我的动态」（单向，由作者本人设置）。
     */
    public Set<Integer> hiddenAuthorIds(int viewerId) {
        Set<Integer> hidden = new HashSet<>();
        List<FriendSetting> muted = friendSettingMapper.selectList(new LambdaQueryWrapper<FriendSetting>()
                .eq(FriendSetting::getUserId, viewerId)
                .eq(FriendSetting::getHidePeerPosts, true));
        for (FriendSetting row : muted) {
            if (row.getPeerId() != null) {
                hidden.add(row.getPeerId());
            }
        }
        List<FriendSetting> hiddenByPeer = friendSettingMapper.selectList(new LambdaQueryWrapper<FriendSetting>()
                .eq(FriendSetting::getPeerId, viewerId)
                .eq(FriendSetting::getHideMyPosts, true));
        for (FriendSetting row : hiddenByPeer) {
            if (row.getUserId() != null) {
                hidden.add(row.getUserId());
            }
        }
        hidden.remove(viewerId);
        return hidden;
    }

    /** author 是否对 viewer 隐藏了自己的动态（只有这一条判定，不做集合计算）。 */
    public boolean hiddenForViewer(int authorId, int viewerId) {
        if (authorId == viewerId) {
            return false;
        }
        return friendSettingMapper.selectCount(new LambdaQueryWrapper<FriendSetting>()
                .eq(FriendSetting::getUserId, authorId)
                .eq(FriendSetting::getPeerId, viewerId)
                .eq(FriendSetting::getHideMyPosts, true)) > 0;
    }

    static String truncate(String text, int limit) {
        if (text == null || text.length() <= limit) {
            return text;
        }
        return text.substring(0, limit);
    }

    private void checkPeer(int me, int peerId) {
        if (peerId == me) {
            throw BizException.badRequest("不能对自己设置好友项");
        }
        requireUser(peerId);
    }

    public User requireUser(int userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }
}
