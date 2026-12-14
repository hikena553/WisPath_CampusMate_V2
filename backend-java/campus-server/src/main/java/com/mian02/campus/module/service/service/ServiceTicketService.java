package com.mian02.campus.module.service.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.service.entity.ServiceTicket;
import com.mian02.campus.module.service.mapper.ServiceTicketMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 办事工单（对应 Python app/api/service.py）。
 *
 * 口径：
 * - `service_tickets.created_at / updated_at` 是 **UTC**（Python 默认 timezone.utc）；
 * - `type` / `status` 列存枚举名（LEAVE/CERTIFICATE/PROJECT、PENDING/PROCESSING/APPROVED/REJECTED），出入参小写；
 * - `form_data` / `attachments` 是 JSON 列，Java 实体里是字符串，出口需反序列化。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ServiceTicketService {

    private static final DateTimeFormatter ISO_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final List<String> TICKET_STATUSES = List.of("PENDING", "PROCESSING", "APPROVED", "REJECTED");
    private static final List<String> APPROVABLE_STATUSES = List.of("PENDING", "PROCESSING");
    private static final List<String> TERMINAL_STATUSES = List.of("APPROVED", "REJECTED");

    private final ServiceTicketMapper ticketMapper;
    private final UserMapper userMapper;
    private final NotificationService notificationService;
    private final ApprovalEngineService engine;
    private final ObjectMapper objectMapper;

    public record CreatePayload(String type, String title, String content, String applicant_name,
                                String applicant_no, String applicant_college,
                                Map<String, Object> form_data, List<String> attachments) {
    }

    public record ApprovePayload(String action, String comment) {
    }

    public User requireCurrentUser(int id) {
        User user = userMapper.selectById(id);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }

    @Transactional
    public Map<String, Object> create(User user, CreatePayload payload) {
        if (payload == null || payload.type() == null || payload.title() == null) {
            throw BizException.unprocessable("type/title 均为必填");
        }
        ServiceTicket ticket = new ServiceTicket();
        ticket.setApplicantId(user.getId());
        ticket.setApplicantName(isBlank(payload.applicant_name()) ? user.getName() : payload.applicant_name());
        ticket.setApplicantNo(isBlank(payload.applicant_no()) ? user.getUsername() : payload.applicant_no());
        ticket.setApplicantCollege(isBlank(payload.applicant_college())
                ? (user.getCollege() == null ? "" : user.getCollege()) : payload.applicant_college());
        ticket.setType(payload.type().toUpperCase(Locale.ROOT));
        ticket.setTitle(payload.title());
        ticket.setContent(payload.content() == null ? "" : payload.content());
        ticket.setFormData(toJson(payload.form_data()));
        ticket.setAttachments(toJson(payload.attachments()));
        ticket.setStatus("PENDING");
        ticketMapper.insert(ticket);
        // 回读：DATETIME 无小数秒，内存对象带纳秒会与 Python 的 ISO 输出不一致
        return toOut(ticketMapper.selectById(ticket.getId()));
    }

    public List<Map<String, Object>> list(String status, String scope, Integer studentId, User user) {
        QueryWrapper<ServiceTicket> wrapper = new QueryWrapper<>();
        if (isAdmin(user)) {
            if (status != null && !status.isEmpty()) {
                String normalized = status.toUpperCase(Locale.ROOT);
                if (!TICKET_STATUSES.contains(normalized)) {
                    throw BizException.badRequest("status 取值不合法");
                }
                wrapper.eq("status", normalized);
            } else {
                // 不带状态时是共享待办队列（含中间态 PROCESSING），先到先审
                wrapper.in("status", APPROVABLE_STATUSES);
            }
            if ("mine".equals(scope)) {
                wrapper.eq("approver_id", user.getId());
            } else if (!"queue".equals(scope)) {
                throw BizException.badRequest("scope 仅支持 queue / mine");
            }
            if (studentId != null) {
                wrapper.eq("applicant_id", studentId);
            }
            // 待办先到先审（升序）；终态倒序，最近处理的排前面
            if (status == null) {
                wrapper.orderByAsc("created_at");
            } else {
                wrapper.orderByDesc("created_at");
            }
        } else {
            wrapper.eq("applicant_id", user.getId());
            if (status != null && !status.isEmpty()) {
                wrapper.eq("status", status.toUpperCase(Locale.ROOT));
            }
            wrapper.orderByDesc("created_at");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (ServiceTicket ticket : ticketMapper.selectList(wrapper)) {
            out.add(toOut(ticket));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> claim(int ticketId, User user) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅教师/管理员可受理工单");
        }
        ServiceTicket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            throw BizException.notFound("工单不存在");
        }
        if (TERMINAL_STATUSES.contains(ticket.getStatus())) {
            throw BizException.badRequest("工单已办结，终态不可再受理");
        }
        if (!APPROVABLE_STATUSES.contains(ticket.getStatus())) {
            throw BizException.badRequest("当前工单状态不可受理");
        }
        if (ticket.getApproverId() != null && !ticket.getApproverId().equals(user.getId())) {
            String who = isBlank(ticket.getApproverName()) ? "他人" : ticket.getApproverName();
            throw BizException.badRequest("工单已由 " + who + " 受理");
        }
        ticket.setStatus("PROCESSING");
        ticket.setApproverId(user.getId());
        ticket.setApproverName(user.getName());
        ticketMapper.updateById(ticket);
        return toOut(ticketMapper.selectById(ticketId));
    }

    @Transactional
    public Map<String, Object> approve(int ticketId, ApprovePayload payload, User user) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅教师/管理员可审批工单");
        }
        String action = payload == null ? null : payload.action();
        if (!"approve".equals(action) && !"reject".equals(action)) {
            throw BizException.badRequest("action 必须为 approve 或 reject");
        }
        String comment = payload.comment() == null ? "" : payload.comment();
        ServiceTicket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            throw BizException.notFound("工单不存在");
        }
        if (TERMINAL_STATUSES.contains(ticket.getStatus())) {
            throw BizException.badRequest("工单已审批，终态不可再变更");
        }
        if (!APPROVABLE_STATUSES.contains(ticket.getStatus())) {
            throw BizException.badRequest("当前工单状态不可审批");
        }

        Map<String, Object> result = engine.act("ticket", ticket.getId(), ticket.getApplicantId(),
                user, action, comment);
        if (!Boolean.TRUE.equals(result.get("final"))) {
            Map<String, Object> pending = new LinkedHashMap<>();
            pending.put("message", String.valueOf(result.get("message")));
            return pending;
        }
        boolean approved = "approved".equals(result.get("status"));
        ticket.setStatus(approved ? "APPROVED" : "REJECTED");
        ticket.setApproverId(user.getId());
        ticket.setApproverName(user.getName());
        if (!comment.isEmpty()) {
            ticket.setReviewComment(comment.trim());
        }
        ticketMapper.updateById(ticket);

        notificationService.sendNotification(ticket.getApplicantId(), "工单审批结果",
                "你的工单「" + ticket.getTitle() + "」审批结果：" + (approved ? "已通过" : "未通过"),
                "APPROVAL", "/student/schedule?tab=service", ticket.getId(), user.getId(), null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "ticket " + action + "d");
        return out;
    }

    @Transactional
    public Map<String, Object> cancel(int ticketId, User user) {
        ServiceTicket ticket = ticketMapper.selectOne(new QueryWrapper<ServiceTicket>()
                .eq("id", ticketId)
                .eq("applicant_id", user.getId()));
        if (ticket == null) {
            throw BizException.notFound("工单不存在");
        }
        if (!"PENDING".equals(ticket.getStatus())) {
            throw BizException.badRequest("只能撤销待审批的申请");
        }
        ticketMapper.deleteById(ticketId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "申请已撤销");
        return out;
    }

    // ==================== 序列化与工具 ====================

    private Map<String, Object> toOut(ServiceTicket t) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", t.getId());
        out.put("applicant_id", t.getApplicantId());
        out.put("applicant_name", t.getApplicantName());
        out.put("applicant_no", t.getApplicantNo());
        out.put("applicant_college", t.getApplicantCollege());
        out.put("type", lower(t.getType()));
        out.put("title", t.getTitle());
        out.put("content", t.getContent());
        out.put("form_data", fromJsonObject(t.getFormData()));
        out.put("attachments", fromJsonList(t.getAttachments()));
        out.put("status", lower(t.getStatus()));
        out.put("review_comment", t.getReviewComment());
        out.put("approver_name", t.getApproverName());
        out.put("created_at", t.getCreatedAt() == null ? null : t.getCreatedAt().format(ISO_SECONDS));
        out.put("updated_at", t.getUpdatedAt() == null ? null : t.getUpdatedAt().format(ISO_SECONDS));
        return out;
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw BizException.badRequest("form_data/attachments 不是合法 JSON");
        }
    }

    private Object fromJsonObject(String text) {
        if (isBlank(text)) {
            return null;
        }
        try {
            return objectMapper.readValue(text, Map.class);
        } catch (Exception e) {
            log.warn("工单 form_data 解析失败: {}", text);
            return null;
        }
    }

    private Object fromJsonList(String text) {
        if (isBlank(text)) {
            return null;
        }
        try {
            return objectMapper.readValue(text, List.class);
        } catch (Exception e) {
            log.warn("工单 attachments 解析失败: {}", text);
            return null;
        }
    }

    private static boolean isAdmin(User user) {
        return "ADMIN".equalsIgnoreCase(user.getRole());
    }

    private static boolean isBlank(String text) {
        return text == null || text.isEmpty();
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }
}
