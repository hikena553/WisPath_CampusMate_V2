package com.mian02.campus.module.community.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.community.service.SocialService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 社交模块（对应 Python app/api/social.py）：关注关系 / 通讯录 / 论坛互动消息 / 好友设置。
 *
 * 共性口径全部落在 SocialService，这里只做参数校验与响应组装，
 * 避免消息页、个人主页、勋章各自算一套关注关系。
 */
@RestController
@RequestMapping("/api/social")
@RequiredArgsConstructor
public class SocialController {

    private static final Set<String> CONTACT_TABS = Set.of("following", "followers", "friends");

    private final SocialService socialService;

    // ==================== 关注关系 ====================

    @GetMapping("/relation/{user_id}")
    public Map<String, Object> getRelation(@PathVariable("user_id") int userId, Authentication authentication) {
        return socialService.relationFor(userId(authentication), userId);
    }

    @PostMapping("/follow/{user_id}")
    public Map<String, Object> follow(@PathVariable("user_id") int userId, Authentication authentication) {
        return socialService.followBy(userId(authentication), userId);
    }

    @DeleteMapping("/follow/{user_id}")
    public Map<String, Object> unfollow(@PathVariable("user_id") int userId, Authentication authentication) {
        return socialService.unfollowBy(userId(authentication), userId);
    }

    // ==================== 通讯录 / 推荐 ====================

    @GetMapping("/contacts")
    public List<Map<String, Object>> listContacts(
            @RequestParam(value = "tab", defaultValue = "friends") String tab,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "limit", defaultValue = "200") int limit,
            Authentication authentication) {
        if (!CONTACT_TABS.contains(tab)) {
            throw BizException.badRequest("无法识别的通讯录页签");
        }
        return socialService.contactList(userId(authentication), tab, keyword, limit);
    }

    @GetMapping("/suggestions")
    public List<Map<String, Object>> listSuggestions(
            @RequestParam(value = "limit", defaultValue = "10") int limit,
            Authentication authentication) {
        return socialService.suggestions(userId(authentication), limit);
    }

    // ==================== 论坛互动消息 ====================

    @GetMapping("/forum-messages")
    public List<Map<String, Object>> listForumMessages(
            @RequestParam(value = "kind", required = false) String kind,
            @RequestParam(value = "unread_only", defaultValue = "false") boolean unreadOnly,
            @RequestParam(value = "limit", defaultValue = "50") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset,
            Authentication authentication) {
        return socialService.forumMessages(userId(authentication), kind, unreadOnly, limit, offset);
    }

    @PutMapping("/forum-messages/read")
    public Map<String, Object> markForumRead(
            @RequestBody(required = false) Map<String, Object> body,
            Authentication authentication) {
        List<Integer> ids = null;
        if (body != null && body.get("ids") != null && body.get("ids") instanceof List<?> list) {
            ids = new ArrayList<>();
            for (Object item : list) {
                if (item instanceof Number number) {
                    ids.add(number.intValue());
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("updated", socialService.markForumRead(userId(authentication), ids));
        return out;
    }

    @GetMapping("/forum-messages/unread-count")
    public Map<String, Object> forumUnreadCount(Authentication authentication) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", socialService.unreadCount(userId(authentication)));
        return out;
    }

    // ==================== 好友设置 ====================

    @GetMapping("/friend-settings")
    public List<Map<String, Object>> listFriendSettings(Authentication authentication) {
        return socialService.friendSettingsAll(userId(authentication));
    }

    @GetMapping("/friend-settings/{peer_id}")
    public Map<String, Object> getFriendSetting(@PathVariable("peer_id") int peerId,
                                                Authentication authentication) {
        return socialService.friendSettingState(userId(authentication), peerId);
    }

    @PutMapping("/friend-settings/{peer_id}")
    public Map<String, Object> updateFriendSetting(@PathVariable("peer_id") int peerId,
                                                   @RequestBody(required = false) Map<String, Object> body,
                                                   Authentication authentication) {
        Map<String, Object> patch = body == null ? Map.of() : body;
        Object remark = patch.get("remark");
        if (remark != null && String.valueOf(remark).length() > 32) {
            throw BizException.unprocessable("remark 长度不能超过 32");
        }
        Object intimacy = patch.get("intimacy");
        if (intimacy != null && String.valueOf(intimacy).length() > 16) {
            throw BizException.unprocessable("intimacy 长度不能超过 16");
        }
        int viewerId = userId(authentication);
        socialService.saveFriendSetting(viewerId, peerId, new LinkedHashMap<>(patch));
        return socialService.friendSettingState(viewerId, peerId);
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
