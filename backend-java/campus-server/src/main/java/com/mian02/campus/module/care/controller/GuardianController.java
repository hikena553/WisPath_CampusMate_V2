package com.mian02.campus.module.care.controller;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.care.service.GuardianService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 家校沟通接口（对应 Python app/api/guardian.py）：
 * 联系人 / 沟通台账 / 只读分享链接（家长无账号，凭 token 只读）。
 * 除 /share/{token} 外，路由鉴权由 route-rules.json 限定为管理员。
 */
@RestController
@RequestMapping("/api/guardians")
@RequiredArgsConstructor
public class GuardianController {

    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final GuardianService guardianService;

    // ==================== 公开：家长只读页 ====================

    @GetMapping("/share/{token}")
    public Map<String, Object> viewSharedLog(@PathVariable("token") String token) {
        return guardianService.resolveSharedLog(token);
    }

    // ==================== 联系人 ====================

    @GetMapping("")
    public List<Map<String, Object>> listGuardians(@RequestParam("student_id") int studentId,
                                                   Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        guardianService.assertStudentVisible(user, studentId);
        return guardianService.listGuardians(studentId);
    }

    @PostMapping("")
    public Map<String, Object> createGuardian(
            @RequestBody(required = false) GuardianService.GuardianCreatePayload payload,
            Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        return guardianService.createGuardian(user, payload);
    }

    @PatchMapping("/{guardian_id}")
    public Map<String, Object> updateGuardian(@PathVariable("guardian_id") int guardianId,
                                              @RequestBody(required = false) Map<String, Object> payload,
                                              Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        return guardianService.updateGuardian(user, guardianId, payload == null ? Map.of() : payload);
    }

    @DeleteMapping("/{guardian_id}")
    public Map<String, Object> deleteGuardian(@PathVariable("guardian_id") int guardianId,
                                              Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        return guardianService.deleteGuardian(user, guardianId);
    }

    // ==================== 沟通台账 ====================

    @GetMapping("/logs")
    public List<Map<String, Object>> listLogs(
            @RequestParam(value = "student_id", required = false) Integer studentId,
            Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        return guardianService.listLogs(user, studentId);
    }

    @GetMapping("/logs/page")
    public Map<String, Object> listLogsPage(
            @RequestParam(value = "student_id", required = false) Integer studentId,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "scene", required = false) String scene,
            @RequestParam(value = "channel", required = false) String channel,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "start", required = false) String start,
            @RequestParam(value = "end", required = false) String end,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "page_size", defaultValue = "20") int pageSize,
            Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        return guardianService.listLogsPaged(user, studentId, keyword, scene, channel, status,
                parseDateParam(start, "start"), parseDateParam(end, "end"), page, pageSize);
    }

    @GetMapping("/overview")
    public Map<String, Object> overview(
            @RequestParam(value = "days", defaultValue = "30") int days,
            @RequestParam(value = "student_id", required = false) Integer studentId,
            Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        return guardianService.overview(user, days, studentId);
    }

    @PostMapping("/logs")
    public Map<String, Object> createLog(
            @RequestBody(required = false) GuardianService.ContactLogCreatePayload payload,
            Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        return guardianService.createLog(user, payload);
    }

    @DeleteMapping("/logs/{log_id}")
    public Map<String, Object> deleteLog(@PathVariable("log_id") int logId,
                                         Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        return guardianService.deleteLog(user, logId);
    }

    // ==================== 导入 / 导出 ====================

    @GetMapping("/logs/export")
    public ResponseEntity<byte[]> exportLogs(
            @RequestParam(value = "student_id", required = false) Integer studentId,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "scene", required = false) String scene,
            @RequestParam(value = "channel", required = false) String channel,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "start", required = false) String start,
            @RequestParam(value = "end", required = false) String end,
            Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        GuardianService.ExportFile file = guardianService.exportLogs(user, studentId, keyword, scene,
                channel, status, parseDateParam(start, "start"), parseDateParam(end, "end"));
        return xlsx(file);
    }

    @GetMapping("/logs/import-template")
    public ResponseEntity<byte[]> importTemplate(Authentication authentication) {
        guardianService.requireCurrentUser(currentUserId(authentication));
        return xlsx(guardianService.importTemplate());
    }

    @RequestMapping(value = "/logs/import", method = RequestMethod.POST,
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> importLogs(
            @RequestParam(value = "file", required = false) MultipartFile file,
            Authentication authentication) {
        if (file == null) {
            throw BizException.unprocessable("file 不能为空");
        }
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        return guardianService.importLogs(user, file);
    }

    private ResponseEntity<byte[]> xlsx(GuardianService.ExportFile file) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX);
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename*=UTF-8''" + GuardianService.quoteFilename(file.filename()));
        return new ResponseEntity<>(file.content(), headers, HttpStatus.OK);
    }

    // ==================== 分享链接 ====================

    @PostMapping("/logs/{log_id}/share-link")
    public Map<String, Object> createShareLink(@PathVariable("log_id") int logId,
                                               Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        return guardianService.createShareLink(user, logId);
    }

    @PostMapping("/share-links/{link_id}/revoke")
    public Map<String, Object> revokeShareLink(@PathVariable("link_id") int linkId,
                                               Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        return guardianService.revokeShareLink(user, linkId);
    }

    @GetMapping("/logs/{log_id}/share-link")
    public Object getLogShareLink(@PathVariable("log_id") int logId,
                                  Authentication authentication) {
        User user = guardianService.requireCurrentUser(currentUserId(authentication));
        Map<String, Object> link = guardianService.getLogShareLink(user, logId);
        return link == null ? JsonNodeFactory.instance.nullNode() : link;
    }

    /** 严格 YYYY-MM-DD（与 FastAPI/Pydantic date 校验一致，不接受斜杠分隔）。 */
    private static LocalDate parseDateParam(String text, String name) {
        if (text == null) {
            return null;
        }
        try {
            return LocalDate.parse(text, java.time.format.DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (java.time.format.DateTimeParseException ex) {
            throw BizException.unprocessable("参数类型错误: " + name);
        }
    }

    private int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
