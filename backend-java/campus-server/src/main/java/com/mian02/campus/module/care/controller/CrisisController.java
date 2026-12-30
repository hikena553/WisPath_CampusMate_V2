package com.mian02.campus.module.care.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.care.service.CrisisService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 心理危机预警工作台（对应 Python app/api/crisis.py）：
 * 配置 / 预警列表 / 聚合分析 / 智能研判 / 处置建议 / 干预登记 / 闭环 / 档案导出 / 月报。
 */
@RestController
@RequestMapping("/api/crisis")
@RequiredArgsConstructor
public class CrisisController {

    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final CrisisService crisisService;

    // ==================== 配置 ====================

    @GetMapping("/config")
    public Map<String, Object> getConfig(Authentication authentication) {
        User user = crisisService.requireCurrentUser(currentUserId(authentication));
        return crisisService.config(user);
    }

    @PutMapping("/config")
    public Map<String, Object> updateConfig(@RequestBody(required = false) Map<String, Object> body,
                                            Authentication authentication) {
        User user = crisisService.requireCurrentUser(currentUserId(authentication));
        if (body == null || !body.containsKey("keywords") || body.get("keywords") == null) {
            throw BizException.unprocessable("keywords 不能为空");
        }
        if (!body.containsKey("notify_counselor") || body.get("notify_counselor") == null) {
            throw BizException.unprocessable("notify_counselor 不能为空");
        }
        Object rawKeywords = body.get("keywords");
        if (!(rawKeywords instanceof List<?> list)) {
            throw BizException.unprocessable("keywords 必须是数组");
        }
        List<String> keywords = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String text)) {
                throw BizException.unprocessable("keywords 元素必须是字符串");
            }
            keywords.add(text);
        }
        boolean notify = parseBool(body.get("notify_counselor"));
        return crisisService.saveConfig(user, keywords, notify);
    }

    // ==================== 聚合分析 / 列表 ====================

    @GetMapping("/analytics")
    public Map<String, Object> analytics(
            @RequestParam(value = "days", defaultValue = "30") Integer days,
            @RequestParam(value = "top_n", defaultValue = "40") Integer topN,
            Authentication authentication) {
        crisisService.requireCurrentUser(currentUserId(authentication));
        return crisisService.analytics(days, topN);
    }

    @GetMapping("/analytics/insight")
    public Map<String, Object> insight(
            @RequestParam(value = "days", defaultValue = "30") Integer days,
            Authentication authentication) {
        crisisService.requireCurrentUser(currentUserId(authentication));
        return crisisService.insight(days);
    }

    @GetMapping("/follow-up-due")
    public List<Map<String, Object>> followUpDue(Authentication authentication) {
        User user = crisisService.requireCurrentUser(currentUserId(authentication));
        return crisisService.followUpDue(user);
    }

    @GetMapping("/alerts")
    public List<Map<String, Object>> alerts(
            @RequestParam(value = "resolved", required = false) Boolean resolved,
            Authentication authentication) {
        User user = crisisService.requireCurrentUser(currentUserId(authentication));
        return crisisService.alerts(user, resolved);
    }

    @GetMapping("/students/{student_id}/alerts")
    public List<Map<String, Object>> studentAlerts(@PathVariable("student_id") int studentId,
                                                   Authentication authentication) {
        User user = crisisService.requireCurrentUser(currentUserId(authentication));
        return crisisService.studentAlerts(user, studentId);
    }

    @GetMapping("/monthly-report")
    public Map<String, Object> monthlyReport(
            @RequestParam(value = "month", required = false) String month,
            @RequestParam(value = "class_group_id", required = false) Integer classGroupId,
            @RequestParam(value = "days", defaultValue = "30") Integer days,
            Authentication authentication) {
        User user = crisisService.requireCurrentUser(currentUserId(authentication));
        return crisisService.monthlyReport(user, month, classGroupId, days);
    }

    // ==================== 智能研判 / 处置建议 ====================

    @GetMapping("/{alert_id}/advice")
    public Map<String, Object> advice(@PathVariable("alert_id") int alertId,
                                      Authentication authentication) {
        User user = crisisService.requireCurrentUser(currentUserId(authentication));
        return crisisService.advice(user, alertId);
    }

    // ==================== 干预 / 闭环 ====================

    @GetMapping("/{alert_id}/interventions")
    public List<Map<String, Object>> interventions(@PathVariable("alert_id") int alertId,
                                                   Authentication authentication) {
        User user = crisisService.requireCurrentUser(currentUserId(authentication));
        return crisisService.interventions(user, alertId);
    }

    @PostMapping("/{alert_id}/resolve")
    public Map<String, Object> resolve(@PathVariable("alert_id") int alertId,
                                       @RequestBody(required = false) Map<String, Object> body,
                                       Authentication authentication) {
        User user = crisisService.requireCurrentUser(currentUserId(authentication));
        if (body == null) {
            throw BizException.unprocessable("请求体不能为空");
        }
        boolean resolved = true;
        if (body.containsKey("resolved")) {
            Object raw = body.get("resolved");
            if (raw == null) {
                throw BizException.unprocessable("resolved 不能为空");
            }
            resolved = parseBool(raw);
        }
        return crisisService.resolve(user, alertId, resolved);
    }

    @PostMapping("/{alert_id}/intervene")
    public Map<String, Object> intervene(@PathVariable("alert_id") int alertId,
                                         @RequestBody(required = false) Map<String, Object> body,
                                         Authentication authentication) {
        User user = crisisService.requireCurrentUser(currentUserId(authentication));
        if (body == null || !body.containsKey("intervention_type") || body.get("intervention_type") == null) {
            throw BizException.unprocessable("intervention_type 不能为空");
        }
        if (body.containsKey("resolved") && body.get("resolved") == null) {
            throw BizException.unprocessable("resolved 不能为空");
        }
        return crisisService.intervene(user, alertId, body);
    }

    // ==================== 干预档案导出 ====================

    @GetMapping("/students/{student_id}/export")
    public ResponseEntity<byte[]> exportArchive(
            @PathVariable("student_id") int studentId,
            @RequestParam(value = "start", required = false) String start,
            @RequestParam(value = "end", required = false) String end,
            @RequestParam(value = "level", required = false) String level,
            @RequestParam(value = "intervention_type", required = false) String interventionType,
            @RequestParam(value = "resolved", required = false) Boolean resolved,
            Authentication authentication) {
        User user = crisisService.requireCurrentUser(currentUserId(authentication));
        CrisisService.ExportFile file = crisisService.exportArchive(user, studentId,
                start, end, level, interventionType, resolved);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX);
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename*=UTF-8''" + CrisisService.urlQuote(file.filename));
        return new ResponseEntity<>(file.content, headers, HttpStatus.OK);
    }

    private static boolean parseBool(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.intValue() != 0;
        }
        if (value instanceof String s) {
            String v = s.strip().toLowerCase(java.util.Locale.ROOT);
            if (List.of("true", "1", "yes", "y", "on", "t").contains(v)) {
                return true;
            }
            if (List.of("false", "0", "no", "n", "off", "f", "").contains(v)) {
                return false;
            }
        }
        throw BizException.unprocessable("布尔字段格式错误");
    }

    private int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
