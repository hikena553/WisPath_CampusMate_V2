package com.mian02.campus.module.message.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.message.service.GroupService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 群聊（对应 Python app/api/groups.py，实时推送见 ChatPresenceService）。
 * 群列表 / 详情 / 成员 / 消息 / 群管理 / 邀请码 / 免打扰。
 */
@RestController
@RequestMapping("/api/groups")
@RequiredArgsConstructor
public class GroupController {

    private final GroupService groupService;

    public record CreateRequest(String name, List<Integer> member_ids) {
    }

    public record MemberAddRequest(List<Integer> user_ids) {
    }

    public record MessageSendRequest(String content) {
    }

    public record AnnouncementRequest(String announcement) {
    }

    public record AvatarRequest(String avatar_url) {
    }

    public record NameRequest(String name) {
    }

    public record MuteRequest(Boolean muted) {
    }

    public record JoinRequest(String code) {
    }

    @GetMapping("/search/users")
    public List<Map<String, Object>> searchUsers(@RequestParam(value = "keyword", required = false) String keyword,
                                                 Authentication authentication) {
        return groupService.searchUsers(userId(authentication), keyword);
    }

    @PostMapping("/create")
    public Map<String, Object> create(@RequestBody(required = false) CreateRequest request,
                                      Authentication authentication) {
        if (request == null) {
            throw BizException.unprocessable("请求体格式错误");
        }
        return groupService.create(userId(authentication), request.name(), request.member_ids());
    }

    @GetMapping
    public List<Map<String, Object>> listGroups(Authentication authentication) {
        return groupService.listGroups(userId(authentication));
    }

    @PostMapping("/join")
    public Map<String, Object> join(@RequestBody(required = false) JoinRequest request,
                                    Authentication authentication) {
        if (request == null || request.code() == null) {
            throw BizException.unprocessable("邀请码必填");
        }
        return groupService.join(userId(authentication), request.code());
    }

    @GetMapping("/{group_id}")
    public Map<String, Object> getGroup(@PathVariable("group_id") int groupId, Authentication authentication) {
        return groupService.getGroup(userId(authentication), groupId);
    }

    @DeleteMapping("/{group_id}")
    public Map<String, Object> disband(@PathVariable("group_id") int groupId, Authentication authentication) {
        return groupService.disband(userId(authentication), groupId);
    }

    // ==================== 成员 ====================

    @GetMapping("/{group_id}/members")
    public List<Map<String, Object>> members(@PathVariable("group_id") int groupId, Authentication authentication) {
        return groupService.members(userId(authentication), groupId);
    }

    @PostMapping("/{group_id}/members")
    public Map<String, Object> addMembers(@PathVariable("group_id") int groupId,
                                          @RequestBody(required = false) MemberAddRequest request,
                                          Authentication authentication) {
        if (request == null || request.user_ids() == null) {
            throw BizException.unprocessable("user_ids 必填");
        }
        return groupService.addMembers(userId(authentication), groupId, request.user_ids());
    }

    @DeleteMapping("/{group_id}/members/{target_user_id}")
    public Map<String, Object> removeMember(@PathVariable("group_id") int groupId,
                                            @PathVariable("target_user_id") int targetUserId,
                                            Authentication authentication) {
        return groupService.removeMember(userId(authentication), groupId, targetUserId);
    }

    @PostMapping("/{group_id}/leave")
    public Map<String, Object> leave(@PathVariable("group_id") int groupId, Authentication authentication) {
        return groupService.leave(userId(authentication), groupId);
    }

    // ==================== 消息 ====================

    @PostMapping("/{group_id}/send")
    public Map<String, Object> send(@PathVariable("group_id") int groupId,
                                    @RequestBody(required = false) MessageSendRequest request,
                                    Authentication authentication) {
        if (request == null || request.content() == null) {
            throw BizException.unprocessable("消息内容必填");
        }
        return groupService.send(userId(authentication), groupId, request.content());
    }

    @GetMapping("/{group_id}/messages")
    public List<Map<String, Object>> messages(@PathVariable("group_id") int groupId, Authentication authentication) {
        return groupService.messages(userId(authentication), groupId);
    }

    @PostMapping("/{group_id}/read")
    public Map<String, Object> markRead(@PathVariable("group_id") int groupId, Authentication authentication) {
        return groupService.markRead(userId(authentication), groupId);
    }

    // ==================== 群设置 ====================

    @PutMapping("/{group_id}/announcement")
    public Map<String, Object> updateAnnouncement(@PathVariable("group_id") int groupId,
                                                  @RequestBody(required = false) AnnouncementRequest request,
                                                  Authentication authentication) {
        if (request == null || request.announcement() == null) {
            throw BizException.unprocessable("群公告必填");
        }
        return groupService.updateAnnouncement(userId(authentication), groupId, request.announcement());
    }

    @PatchMapping("/{group_id}/avatar")
    public Map<String, Object> updateAvatar(@PathVariable("group_id") int groupId,
                                            @RequestBody(required = false) AvatarRequest request,
                                            Authentication authentication) {
        if (request == null || request.avatar_url() == null) {
            throw BizException.unprocessable("群头像地址必填");
        }
        return groupService.updateAvatar(userId(authentication), groupId, request.avatar_url());
    }

    @PatchMapping("/{group_id}/name")
    public Map<String, Object> updateName(@PathVariable("group_id") int groupId,
                                          @RequestBody(required = false) NameRequest request,
                                          Authentication authentication) {
        if (request == null || request.name() == null) {
            throw BizException.unprocessable("群名称必填");
        }
        return groupService.updateName(userId(authentication), groupId, request.name());
    }

    @PatchMapping("/{group_id}/mute")
    public Map<String, Object> setMute(@PathVariable("group_id") int groupId,
                                       @RequestBody(required = false) MuteRequest request,
                                       Authentication authentication) {
        if (request == null || request.muted() == null) {
            throw BizException.unprocessable("muted 必填");
        }
        return groupService.setMute(userId(authentication), groupId, request.muted());
    }

    // ==================== 群邀请 ====================

    @GetMapping("/{group_id}/invite")
    public Map<String, Object> invite(@PathVariable("group_id") int groupId, Authentication authentication) {
        return groupService.invite(userId(authentication), groupId);
    }

    @PostMapping("/{group_id}/invite/reset")
    public Map<String, Object> resetInvite(@PathVariable("group_id") int groupId, Authentication authentication) {
        return groupService.resetInvite(userId(authentication), groupId);
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
