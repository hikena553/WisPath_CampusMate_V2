package com.mian02.campus.module.community.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.community.entity.ForumMessage;
import com.mian02.campus.module.community.entity.FriendSetting;
import com.mian02.campus.module.community.mapper.ForumMessageMapper;
import com.mian02.campus.module.community.mapper.FriendSettingMapper;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 社交关系与论坛互动消息的统一服务层（对应 Python app/services/social_service.py 中
 * 社区模块用到的部分）：
 * - 动态可见性口径唯一实现：信息流、关注流、他人主页都走这里；
 * - 论坛互动消息写入口只有 pushForumMessage 一处，自己触发自己的互动不打扰。
 */
@Service
@RequiredArgsConstructor
public class SocialService {

    private final ForumMessageMapper forumMessageMapper;
    private final FriendSettingMapper friendSettingMapper;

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
}
