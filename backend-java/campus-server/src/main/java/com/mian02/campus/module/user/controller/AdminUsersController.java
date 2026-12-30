package com.mian02.campus.module.user.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.user.dto.StudentUpdateRequest;
import com.mian02.campus.module.user.dto.UserStatusRequest;
import com.mian02.campus.module.user.service.AdminUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 管理端学生管理（/api/admin/students、users、reset-password、import、export） */
@RestController
@RequiredArgsConstructor
public class AdminUsersController {

    private final AdminUserService adminUserService;

    @GetMapping("/api/admin/students")
    public Map<String, Object> listStudents(
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "college", required = false) String college,
            @RequestParam(name = "class_name", required = false) String className,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "page_size", defaultValue = "50") int pageSize) {
        int p = Math.max(1, page);
        int ps = Math.min(200, Math.max(1, pageSize));
        return adminUserService.listStudents(search, college, className, p, ps);
    }

    @GetMapping("/api/admin/students/stats")
    public Map<String, Object> studentStats() {
        return adminUserService.studentStats();
    }

    @GetMapping("/api/admin/students/{student_id}")
    public Map<String, Object> studentDetail(@PathVariable("student_id") int studentId) {
        return adminUserService.getStudentDetail(studentId);
    }

    @PutMapping("/api/admin/students/{student_id}")
    public Map<String, Object> updateStudent(@PathVariable("student_id") int studentId,
                                             @RequestBody StudentUpdateRequest req) {
        return adminUserService.updateStudent(studentId, req);
    }

    @GetMapping("/api/admin/enterprises")
    public Map<String, Object> listEnterprises(@RequestParam(name = "search", required = false) String search) {
        return adminUserService.listEnterprises(search);
    }

    @PutMapping("/api/admin/enterprises/{user_id}")
    public Map<String, Object> updateEnterprise(@PathVariable("user_id") int userId,
                                                 @RequestBody Map<String, Object> body) {
        String companyName = body.get("company_name") == null ? null : String.valueOf(body.get("company_name"));
        String websiteUrl = body.get("website_url") == null ? null : String.valueOf(body.get("website_url"));
        return adminUserService.updateEnterprise(userId, companyName, websiteUrl);
    }

    @PutMapping("/api/admin/users/{user_id}/status")
    public Map<String, Object> setStatus(@PathVariable("user_id") int userId,
                                         @RequestBody UserStatusRequest body,
                                         Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return adminUserService.setUserStatus(userId, body.getIsActive(), (int) adminId);
    }

    @PostMapping("/api/admin/reset-password/{user_id}")
    public Map<String, Object> resetPassword(@PathVariable("user_id") int userId, Authentication authentication) {
        long adminId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return adminUserService.resetPassword(userId, (int) adminId);
    }

    @GetMapping("/api/admin/export")
    public ResponseEntity<byte[]> exportData(@RequestParam(name = "role", defaultValue = "student") String role) {
        if (!"student".equals(role)) {
            throw BizException.badRequest("教师端已下线，仅支持导出学生数据");
        }
        byte[] data = adminUserService.exportStudents();
        String encoded = URLEncoder.encode("学生数据.xlsx", StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .body(data);
    }

    @PostMapping("/api/admin/import")
    public Map<String, Object> importData(@RequestParam(name = "role", defaultValue = "student") String role,
                                          @RequestParam("file") MultipartFile file) throws Exception {
        if (!"student".equals(role)) {
            throw BizException.badRequest("教师端已下线，仅支持导入学生数据");
        }
        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        if (!filename.endsWith(".xlsx") && !filename.endsWith(".xls")) {
            throw BizException.badRequest("仅支持 Excel 文件");
        }
        return adminUserService.importStudents(file.getBytes());
    }
}
