package com.mian02.campus.module.care.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.care.service.EmotionService;
import com.mian02.campus.module.care.service.HabitProfileService;
import com.mian02.campus.module.user.entity.User;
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

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 情绪垃圾桶（对应 Python app/api/emotions.py）：识别结果写入、历史回看、统计与清理。
 * 全部为当前登录用户自己的数据，无需额外角色判定。
 */
@RestController
@RequestMapping("/api/emotions")
@RequiredArgsConstructor
public class EmotionController {

    private static final Set<String> HISTORY_STATUS = Set.of("all", "pending", "resolved");

    private final EmotionService emotionService;
    private final HabitProfileService habitProfileService;

    @PostMapping("/record")
    public Map<String, Object> record(
            @RequestParam(value = "emotion", required = false) String emotion,
            @RequestParam(value = "confidence", defaultValue = "0") String confidence,
            @RequestParam(value = "source", required = false) String source,
            @RequestParam(value = "conversation_id", required = false) Integer conversationId,
            @RequestParam(value = "note", required = false) String note,
            @RequestParam(value = "trigger_tag", required = false) String triggerTag,
            Authentication authentication) {
        User user = emotionService.requireCurrentUser(currentUserId(authentication));
        return emotionService.record(user.getId(), emotion, confidence, source, conversationId, note, triggerTag);
    }

    @PostMapping("/record/batch")
    @SuppressWarnings("unchecked")
    public Map<String, Object> recordBatch(@RequestBody(required = false) Object body,
                                           Authentication authentication) {
        User user = emotionService.requireCurrentUser(currentUserId(authentication));
        if (!(body instanceof Map<?, ?> map)) {
            throw BizException.unprocessable("参数不合法");
        }
        return emotionService.recordBatch(user.getId(), (Map<String, Object>) map);
    }

    @GetMapping("/history")
    public List<Map<String, Object>> history(
            @RequestParam(value = "days", defaultValue = "30") int days,
            @RequestParam(value = "limit", defaultValue = "200") int limit,
            @RequestParam(value = "status", defaultValue = "all") String status,
            Authentication authentication) {
        if (days < 1 || days > 3650) {
            throw BizException.unprocessable("days 需在 1 到 3650 之间");
        }
        if (limit < 1 || limit > 1000) {
            throw BizException.unprocessable("limit 需在 1 到 1000 之间");
        }
        if (!HISTORY_STATUS.contains(status)) {
            throw BizException.unprocessable("status 需为 all / pending / resolved 之一");
        }
        User user = emotionService.requireCurrentUser(currentUserId(authentication));
        return emotionService.history(user.getId(), days, limit, status);
    }

    @GetMapping("/stats")
    public Map<String, Object> stats(@RequestParam(value = "days", defaultValue = "30") int days,
                                     Authentication authentication) {
        if (days < 1 || days > 3650) {
            throw BizException.unprocessable("days 需在 1 到 3650 之间");
        }
        User user = emotionService.requireCurrentUser(currentUserId(authentication));
        return emotionService.stats(user.getId(), days);
    }

    /** 情绪节律报告：近 N 天情绪曲线 × 生活习性画像 × 高危时段 × 周环比（阶段二）。 */
    @GetMapping("/rhythm")
    public Map<String, Object> rhythm(@RequestParam(value = "days", defaultValue = "14") int days,
                                      Authentication authentication) {
        if (days < 7 || days > 30) {
            throw BizException.unprocessable("days 需在 7 到 30 之间");
        }
        User user = emotionService.requireCurrentUser(currentUserId(authentication));
        return habitProfileService.rhythm(user.getId(), days);
    }

    @PutMapping("/{record_id}/resolve")
    @SuppressWarnings("unchecked")
    public Map<String, Object> resolve(@PathVariable("record_id") int recordId,
                                       @RequestBody(required = false) Object body,
                                       Authentication authentication) {
        User user = emotionService.requireCurrentUser(currentUserId(authentication));
        if (!(body instanceof Map<?, ?> map)) {
            throw BizException.unprocessable("请求体不能为空");
        }
        return emotionService.resolve(user.getId(), recordId, (Map<String, Object>) map);
    }

    @DeleteMapping("/clear")
    public Map<String, Object> clear(@RequestParam(value = "days", defaultValue = "3650") int days,
                                     Authentication authentication) {
        if (days < 1 || days > 3650) {
            throw BizException.unprocessable("days 需在 1 到 3650 之间");
        }
        User user = emotionService.requireCurrentUser(currentUserId(authentication));
        return emotionService.clear(user.getId(), days);
    }

    private int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
