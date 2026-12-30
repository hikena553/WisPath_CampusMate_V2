package com.mian02.campus.module.system.controller;

import com.mian02.campus.module.system.service.AdminDashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端仪表盘与顶栏消息中心（对应 Python app/api/admin/dashboard.py、messages.py）：
 * 路由鉴权由 route-rules.json 限定为管理员。
 */
@RestController
@RequiredArgsConstructor
public class AdminDashboardController {

    private final AdminDashboardService adminDashboardService;

    @GetMapping("/api/admin/dashboard")
    public Map<String, Object> dashboard() {
        return adminDashboardService.dashboardStats();
    }

    @GetMapping("/api/admin/dashboard/trends")
    public Map<String, Object> trends(@RequestParam(value = "days", defaultValue = "30") int days) {
        return adminDashboardService.dashboardTrends(days);
    }

    @GetMapping("/api/admin/messages")
    public Map<String, Object> messages() {
        return adminDashboardService.adminMessages();
    }
}
