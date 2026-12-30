package com.mian02.campus.module.system.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.system.service.AdminSystemService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 管理端 · 系统监控与运维（对应 Python app/api/admin/system.py，7 个接口）：
 * 总览 / 维护动作 / 运行日志 / 备份新增 / 备份列表 / 备份下载 / 备份删除。
 * 路由鉴权由 route-rules.json 限定为管理员。
 */
@RestController
@RequestMapping("/api/admin/system")
@RequiredArgsConstructor
public class AdminSystemController {

    private final AdminSystemService adminSystemService;

    public record MaintenanceBody(String action) {
    }

    private static int currentUserId(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw BizException.unauthorized("未登录或登录已失效");
        }
        return (int) user.id();
    }

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return adminSystemService.overview();
    }

    @PostMapping("/maintenance")
    public Map<String, Object> maintenance(@RequestBody(required = false) MaintenanceBody body) {
        if (body == null) {
            throw BizException.unprocessable("请求参数校验失败");
        }
        return adminSystemService.maintenance(body.action());
    }

    @GetMapping("/logs")
    public Map<String, Object> logs(
            @RequestParam(value = "lines", defaultValue = "200") Integer lines,
            @RequestParam(value = "level", required = false) String level,
            @RequestParam(value = "q", required = false) String q) {
        return adminSystemService.readLogs(lines, level, q);
    }

    @PostMapping("/backup")
    public Map<String, Object> createBackup(Authentication authentication) {
        return adminSystemService.createBackup(currentUserId(authentication));
    }

    @GetMapping("/backups")
    public List<Map<String, Object>> listBackups() {
        return adminSystemService.listBackups();
    }

    @GetMapping("/backups/{name}")
    public ResponseEntity<Resource> downloadBackup(@PathVariable("name") String name) {
        Path path = adminSystemService.downloadBackup(name);
        Resource resource = adminSystemService.backupResource(path);
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/sql"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"");
        try {
            builder.contentLength(Files.size(path));
        } catch (Exception ignored) {
            // 长度获取失败由消息转换器自行处理
        }
        return builder.body(resource);
    }

    @DeleteMapping("/backups/{name}")
    public Map<String, Object> deleteBackup(@PathVariable("name") String name, Authentication authentication) {
        return adminSystemService.deleteBackup(name, currentUserId(authentication));
    }
}
