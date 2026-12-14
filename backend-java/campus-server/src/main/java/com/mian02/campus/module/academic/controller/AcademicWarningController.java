package com.mian02.campus.module.academic.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.academic.service.AcademicWarningService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** 学业预警接口：学生查看/确认 + 管理端台账/处置/扫描（复刻 Python app/api/academic_warning.py） */
@RestController
@RequiredArgsConstructor
public class AcademicWarningController {

    private static final Set<String> STUDENT_STATUS = Set.of("active", "all", "pending", "following", "closed", "dismissed");
    private static final Set<String> ADMIN_STATUS = Set.of("pending", "following", "closed", "dismissed");
    private static final Set<String> ADMIN_SEVERITY = Set.of("mild", "moderate", "severe");

    private final AcademicWarningService warningService;

    // ==================== 学生端 ====================

    @GetMapping("/api/student/academic-warnings")
    public List<Map<String, Object>> studentWarnings(
            @RequestParam(name = "status", defaultValue = "active") String status,
            Authentication authentication) {
        if (!STUDENT_STATUS.contains(status)) {
            throw BizException.unprocessable("status 参数不合法");
        }
        return warningService.studentWarnings((int) principal(authentication).id(), status);
    }

    @PostMapping("/api/student/academic-warnings/{warning_id}/ack")
    public Map<String, Object> ack(@PathVariable("warning_id") int warningId, Authentication authentication) {
        return warningService.ackWarning(warningId, principal(authentication).id());
    }

    // ==================== 管理端 ====================

    @GetMapping("/api/admin/academic-warnings")
    public Map<String, Object> adminList(
            @RequestParam(name = "student_id", required = false) Integer studentId,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "severity", required = false) String severity,
            @RequestParam(name = "semester", required = false) String semester,
            @RequestParam(name = "class_id", required = false) Integer classId,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "page_size", defaultValue = "20") int pageSize) {
        if (status != null && !status.isEmpty() && !ADMIN_STATUS.contains(status)) {
            throw BizException.unprocessable("status 参数不合法");
        }
        if (severity != null && !severity.isEmpty() && !ADMIN_SEVERITY.contains(severity)) {
            throw BizException.unprocessable("severity 参数不合法");
        }
        int p = Math.max(1, page);
        int ps = Math.min(200, Math.max(1, pageSize));
        Map<String, Object> res = warningService.listWarnings(studentId, status, severity, semester, classId, keyword, p, ps);
        res.put("page", p);
        res.put("page_size", ps);
        return res;
    }

    @GetMapping("/api/admin/academic-warnings/summary")
    public Map<String, Object> summary() {
        return warningService.summary();
    }

    @GetMapping("/api/admin/academic-warnings/rules")
    public Map<String, Object> getRules() {
        return warningService.loadRules();
    }

    @PutMapping("/api/admin/academic-warnings/rules")
    public Map<String, Object> saveRules(@RequestBody Map<String, Object> payload) {
        validateRules(payload);
        return warningService.saveRules(payload);
    }

    @PostMapping("/api/admin/academic-warnings/scan")
    public Map<String, Object> scan(@RequestBody Map<String, Object> payload) {
        List<Integer> studentIds = null;
        if (payload.get("student_ids") instanceof List<?> list) {
            studentIds = list.stream().filter(x -> x instanceof Number).map(x -> ((Number) x).intValue()).toList();
        }
        Integer classId = payload.get("class_id") instanceof Number n ? n.intValue() : null;
        String semester = payload.get("semester") == null ? null : String.valueOf(payload.get("semester"));
        if (semester != null && semester.length() > 20) {
            throw BizException.unprocessable("semester 最多 20 个字符");
        }
        return warningService.scan(studentIds, classId, semester);
    }

    @PatchMapping("/api/admin/academic-warnings/{warning_id}")
    public Map<String, Object> patch(@PathVariable("warning_id") int warningId,
                                     @RequestBody Map<String, Object> payload,
                                     Authentication authentication) {
        String status = payload.get("status") == null ? null : String.valueOf(payload.get("status"));
        String severity = payload.get("severity") == null ? null : String.valueOf(payload.get("severity"));
        String note = payload.get("resolution_note") == null ? null : String.valueOf(payload.get("resolution_note"));
        long adminId = principal(authentication).id();
        return warningService.patchWarning(warningId, status, severity, note, (int) adminId);
    }

    @PostMapping("/api/admin/academic-warnings/{warning_id}/notify")
    public Map<String, Object> notifyWarning(@PathVariable("warning_id") int warningId) {
        return warningService.resendNotify(warningId);
    }

    @PostMapping("/api/admin/academic-warnings/{warning_id}/task")
    public Map<String, Object> createTask(@PathVariable("warning_id") int warningId, Authentication authentication) {
        long adminId = principal(authentication).id();
        return warningService.createTaskForWarning(warningId, (int) adminId);
    }

    private static void validateRules(Map<String, Object> payload) {
        checkRange(payload, "fail_score", 0, 100);
        checkRange(payload, "severe_fail_score", 0, 100);
        checkRange(payload, "gpa_low", 0, 5);
        checkRange(payload, "gpa_drop", 0, 5);
        checkRange(payload, "severe_gpa_low", 0, 5);
        checkRange(payload, "severe_gpa_drop", 0, 5);
        if (payload.containsKey("fail_count") && payload.get("fail_count") != null) {
            double v = toNum(payload.get("fail_count"));
            if (v < 1 || v > 20) {
                throw BizException.unprocessable("fail_count 需在 1-20 之间");
            }
        }
    }

    private static void checkRange(Map<String, Object> payload, String key, double min, double max) {
        if (payload.containsKey(key) && payload.get(key) != null) {
            double v = toNum(payload.get(key));
            if (v < min || v > max) {
                throw BizException.unprocessable(key + " 需在 " + (int) min + "-" + (int) max + " 之间");
            }
        }
    }

    private static double toNum(Object o) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(o));
        } catch (Exception e) {
            return -1;
        }
    }

    private static AuthenticatedUser principal(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }
}
