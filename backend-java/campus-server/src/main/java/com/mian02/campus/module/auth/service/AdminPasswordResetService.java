package com.mian02.campus.module.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.auth.entity.PasswordResetRequest;
import com.mian02.campus.module.auth.mapper.PasswordResetRequestMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import com.mian02.campus.module.user.service.AdminUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 管理端 · 密码重置申请审核（复刻 Python app/api/admin/password_reset.py） */
@Service
@RequiredArgsConstructor
public class AdminPasswordResetService {

    private final PasswordResetRequestMapper resetMapper;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final NotificationService notificationService;

    public Map<String, Object> list(String status, int page, int pageSize) {
        int p = Math.max(1, page);
        int ps = Math.min(200, Math.max(1, pageSize));
        LambdaQueryWrapper<PasswordResetRequest> q = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) {
            String st = status.trim().toUpperCase(Locale.ROOT);
            if (!st.equals("PENDING") && !st.equals("RESET") && !st.equals("REJECTED")) {
                throw BizException.badRequest("状态参数不正确");
            }
            q.eq(PasswordResetRequest::getStatus, st);
        }
        long total = resetMapper.selectCount(q);
        q.orderByDesc(PasswordResetRequest::getCreatedAt).last("LIMIT " + ps + " OFFSET " + ((p - 1) * ps));
        List<PasswordResetRequest> rows = resetMapper.selectList(q);
        List<Map<String, Object>> items = new ArrayList<>();
        for (PasswordResetRequest r : rows) {
            items.add(serialize(r));
        }
        long pending = resetMapper.selectCount(new LambdaQueryWrapper<PasswordResetRequest>()
                .eq(PasswordResetRequest::getStatus, "PENDING"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        out.put("pending", pending);
        out.put("page", p);
        out.put("page_size", ps);
        out.put("total_pages", (total + ps - 1) / ps);
        return out;
    }

    @Transactional
    public Map<String, Object> approve(int requestId, long adminId) {
        PasswordResetRequest item = resetMapper.selectById(requestId);
        if (item == null) {
            throw BizException.notFound("申请不存在");
        }
        if (!"PENDING".equals(item.getStatus())) {
            throw BizException.badRequest("该申请已处理");
        }
        User target = userMapper.selectById(item.getUserId());
        if (target == null) {
            throw BizException.notFound("申请人账号不存在");
        }
        target.setPasswordHash(passwordEncoder.encode(AdminUserService.DEFAULT_PASSWORD));
        target.setPasswordChanged(false);
        userMapper.updateById(target);

        item.setStatus("RESET");
        item.setHandledBy((int) adminId);
        item.setHandledAt(LocalDateTime.now(ZoneOffset.UTC));
        resetMapper.updateById(item);

        notificationService.sendNotification(
                target.getId(), "密码已重置",
                "管理员已通过你的密码重置申请，账号密码已恢复为初始密码 " + AdminUserService.DEFAULT_PASSWORD + "，请登录后立即修改。",
                NotificationService.TYPE_SYSTEM, "/login", item.getId(), (int) adminId,
                NotificationService.LEVEL_IMPORTANT);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已将 " + target.getName() + " 的密码重置为初始密码");
        out.put("initial_password", AdminUserService.DEFAULT_PASSWORD);
        return out;
    }

    @Transactional
    public Map<String, Object> reject(int requestId, String note, long adminId) {
        PasswordResetRequest item = resetMapper.selectById(requestId);
        if (item == null) {
            throw BizException.notFound("申请不存在");
        }
        if (!"PENDING".equals(item.getStatus())) {
            throw BizException.badRequest("该申请已处理");
        }
        String adminNote = (note == null || note.trim().isEmpty() ? "身份信息核验未通过" : note.trim());
        if (adminNote.length() > 200) {
            adminNote = adminNote.substring(0, 200);
        }
        item.setStatus("REJECTED");
        item.setAdminNote(adminNote);
        item.setHandledBy((int) adminId);
        item.setHandledAt(LocalDateTime.now(ZoneOffset.UTC));
        resetMapper.updateById(item);

        User target = userMapper.selectById(item.getUserId());
        if (target != null) {
            notificationService.sendNotification(
                    target.getId(), "密码重置申请未通过",
                    "你的密码重置申请未通过：" + item.getAdminNote() + "。如有疑问请联系辅导员或管理员。",
                    NotificationService.TYPE_SYSTEM, "/login", item.getId(), (int) adminId,
                    NotificationService.LEVEL_IMPORTANT);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已驳回该申请");
        return out;
    }

    private Map<String, Object> serialize(PasswordResetRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("user_id", r.getUserId());
        m.put("username", r.getUsername());
        m.put("name", r.getName());
        m.put("contact", r.getContact());
        m.put("reason", r.getReason());
        m.put("status", r.getStatus() == null ? null : r.getStatus().toLowerCase(Locale.ROOT));
        m.put("admin_note", r.getAdminNote());
        m.put("created_at", r.getCreatedAt());
        m.put("handled_at", r.getHandledAt());
        return m;
    }
}
