package com.mian02.campus.module.service.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.service.service.HelpRequestService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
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
 * 学生求助（对应 Python app/api/help_request.py）。
 * 学生端（提交 / 我的）与学生、辅导员端（概览 / 列表 / 分诊 / 回复）的角色由 route-rules.json 限定。
 */
@RestController
@RequestMapping("/api/help-requests")
@RequiredArgsConstructor
public class HelpRequestController {

    private final HelpRequestService helpRequestService;

    @PostMapping("")
    public Map<String, Object> create(@RequestBody(required = false) HelpRequestService.CreatePayload payload,
                                      Authentication authentication) {
        if (payload == null) {
            throw BizException.unprocessable("请求体不能为空");
        }
        return helpRequestService.create(currentUser(authentication), payload);
    }

    @GetMapping("/mine")
    public List<Map<String, Object>> listMine(Authentication authentication) {
        return helpRequestService.listMine(currentUser(authentication).getId());
    }

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return helpRequestService.overview();
    }

    @GetMapping("")
    public List<Map<String, Object>> listForTeacher(
            @RequestParam(value = "status", required = false) String status) {
        return helpRequestService.listForTeacher(status);
    }

    @PostMapping("/{request_id}/ai-handle")
    public Map<String, Object> aiHandle(@PathVariable("request_id") int requestId,
                                        Authentication authentication) {
        return helpRequestService.aiHandle(requestId, currentUser(authentication));
    }

    @PutMapping("/{request_id}/reply")
    public Map<String, Object> reply(@PathVariable("request_id") int requestId,
                                     @RequestBody(required = false) HelpRequestService.ReplyPayload payload,
                                     Authentication authentication) {
        if (payload == null) {
            throw BizException.unprocessable("请求体不能为空");
        }
        return helpRequestService.reply(requestId, payload, currentUser(authentication));
    }

    private User currentUser(Authentication authentication) {
        return helpRequestService.requireCurrentUser(
                (int) ((AuthenticatedUser) authentication.getPrincipal()).id());
    }
}
