package com.mian02.campus.module.service.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.resource.entity.MaterialArchive;
import com.mian02.campus.module.resource.mapper.MaterialArchiveMapper;
import com.mian02.campus.module.service.entity.ApprovalFlow;
import com.mian02.campus.module.service.entity.ApprovalFlowNode;
import com.mian02.campus.module.service.entity.ApprovalInstance;
import com.mian02.campus.module.service.entity.LeaveRequest;
import com.mian02.campus.module.service.entity.ServiceTicket;
import com.mian02.campus.module.service.mapper.ApprovalFlowMapper;
import com.mian02.campus.module.service.mapper.ApprovalFlowNodeMapper;
import com.mian02.campus.module.service.mapper.ApprovalInstanceMapper;
import com.mian02.campus.module.service.mapper.LeaveRequestMapper;
import com.mian02.campus.module.service.mapper.ServiceTicketMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 统一审批门面（对应 Python app/api/approval.py + services/approval_service.py）。
 *
 * 口径：
 * - 教师端已下线，`require_role(ADMIN)` 只放行管理员（鉴权在 route-rules 中完成）；
 * - 三类申请（leave/ticket/material）统一状态 pending/approved/rejected，
 *   但库内存的是枚举名（大写），出入参一律小写；
 * - 工单待审队列全教师共享，统计里工单不做导师收敛（与 Python 注释一致）；
 * - 「近 N 天」以 UTC 的 now-days 为界（Python 同样用 UTC，即便业务时间是本地）。
 */
@Service
@RequiredArgsConstructor
public class ApprovalFacadeService {

    private static final Set<String> APPROVAL_KINDS = Set.of("leave", "ticket", "material");
    private static final List<String> STATUS_ACTIVE = List.of("pending", "approved", "rejected");
    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("MM-dd");
    private static final DateTimeFormatter ISO_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final String TYPE_LEAVE = "LEAVE";
    private static final String TYPE_APPROVAL = "APPROVAL";

    private final LeaveRequestMapper leaveMapper;
    private final ServiceTicketMapper ticketMapper;
    private final MaterialArchiveMapper materialMapper;
    private final ApprovalFlowMapper flowMapper;
    private final ApprovalFlowNodeMapper nodeMapper;
    private final ApprovalInstanceMapper instanceMapper;
    private final UserMapper userMapper;
    private final ApprovalEngineService engine;
    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    // ==================== 流程配置 ====================

    public List<Map<String, Object>> listFlows() {
        List<ApprovalFlow> flows = flowMapper.selectList(new LambdaQueryWrapper<ApprovalFlow>()
                .orderByDesc(ApprovalFlow::getId));
        Map<String, Boolean> seen = new HashMap<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (ApprovalFlow f : flows) {
            if (seen.containsKey(f.getBusinessType())) {
                continue;
            }
            seen.put(f.getBusinessType(), true);
            List<ApprovalFlowNode> nodes = nodeMapper.selectList(new LambdaQueryWrapper<ApprovalFlowNode>()
                    .eq(ApprovalFlowNode::getFlowId, f.getId())
                    .orderByAsc(ApprovalFlowNode::getSeq));
            List<Map<String, Object>> nodeViews = new ArrayList<>();
            for (ApprovalFlowNode n : nodes) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", n.getId());
                item.put("seq", n.getSeq());
                item.put("name", n.getName());
                item.put("approver_type", n.getApproverType());
                item.put("approver_id", n.getApproverId());
                item.put("approver_role", n.getApproverRole());
                item.put("mode", n.getMode());
                item.put("pos_x", n.getPosX());
                item.put("pos_y", n.getPosY());
                nodeViews.add(item);
            }
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", f.getId());
            view.put("business_type", f.getBusinessType());
            view.put("name", f.getName());
            view.put("enabled", Boolean.TRUE.equals(f.getEnabled()));
            view.put("nodes", nodeViews);
            out.add(view);
        }
        return out;
    }

    @Transactional
    public Map<String, Object> upsertFlow(String businessType, FlowPayload payload) {
        if (!APPROVAL_KINDS.contains(businessType)) {
            throw BizException.badRequest("不支持的审批业务类型");
        }
        if (payload == null || payload.nodes() == null) {
            throw BizException.unprocessable("nodes 必填");
        }
        if (payload.nodes().isEmpty()) {
            throw BizException.badRequest("至少需要一个审批节点");
        }
        List<Integer> seqs = new ArrayList<>();
        Integer min = null;
        for (FlowNodePayload node : payload.nodes()) {
            if (node == null || node.seq() == null) {
                throw BizException.unprocessable("节点顺序必填");
            }
            seqs.add(node.seq());
            min = min == null ? node.seq() : Math.min(min, node.seq());
        }
        if (new LinkedHashSet<>(seqs).size() != seqs.size() || min == null || min < 1) {
            throw BizException.badRequest("节点顺序必须从 1 开始且不重复");
        }

        ApprovalFlow current = flowMapper.selectOne(new LambdaQueryWrapper<ApprovalFlow>()
                .eq(ApprovalFlow::getBusinessType, businessType)
                .orderByDesc(ApprovalFlow::getId)
                .last("LIMIT 1"));
        boolean hasInstances = current != null && instanceMapper.selectCount(
                new LambdaQueryWrapper<ApprovalInstance>()
                        .eq(ApprovalInstance::getFlowId, current.getId())) > 0;

        ApprovalFlow flow;
        if (current != null && !hasInstances) {
            // 还没有任何审批实例：原地更新，避免产生无意义的历史版本
            flow = current;
            flow.setName(payload.name() == null ? "默认流程" : payload.name());
            flow.setEnabled(payload.enabled() == null ? true : payload.enabled());
            flowMapper.updateById(flow);
            nodeMapper.delete(new LambdaQueryWrapper<ApprovalFlowNode>()
                    .eq(ApprovalFlowNode::getFlowId, flow.getId()));
        } else {
            // 已有在途/历史实例：新版本生效，旧版本停用（旧实例继续按旧节点审批）
            flowMapper.update(null, new LambdaUpdateWrapper<ApprovalFlow>()
                    .eq(ApprovalFlow::getBusinessType, businessType)
                    .set(ApprovalFlow::getEnabled, false));
            flow = new ApprovalFlow();
            flow.setBusinessType(businessType);
            flow.setName(payload.name() == null ? "默认流程" : payload.name());
            flow.setEnabled(payload.enabled() == null ? true : payload.enabled());
            flow.setCreatedAt(utcNow());
            flowMapper.insert(flow);
        }

        List<FlowNodePayload> sorted = new ArrayList<>(payload.nodes());
        sorted.sort(Comparator.comparing(FlowNodePayload::seq));
        for (FlowNodePayload n : sorted) {
            ApprovalFlowNode row = new ApprovalFlowNode();
            row.setFlowId(flow.getId());
            row.setSeq(n.seq());
            row.setName(n.name() == null ? "审批" : n.name());
            row.setApproverType(n.approver_type() == null ? "tutor" : n.approver_type());
            row.setApproverId(n.approver_id());
            row.setApproverRole(n.approver_role());
            row.setMode("all".equals(n.mode()) ? "all" : "any");
            row.setPosX(n.pos_x());
            row.setPosY(n.pos_y());
            nodeMapper.insert(row);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "流程已保存");
        out.put("business_type", businessType);
        out.put("flow_id", flow.getId());
        out.put("versioned", hasInstances);
        return out;
    }

    // ==================== 待审 / 统一审核 / 统计 ====================

    public List<Map<String, Object>> pending(String status, String kind, Integer studentId, User user) {
        if (kind != null && !APPROVAL_KINDS.contains(kind)) {
            throw BizException.badRequest("不支持的申请类型: " + kind);
        }
        String effectiveStatus = status;
        if (status != null && !STATUS_ACTIVE.contains(status)) {
            effectiveStatus = null;
        }
        List<Map<String, Object>> result = new ArrayList<>();
        if (kind == null || "leave".equals(kind)) {
            result.addAll(leaveItems(user, effectiveStatus, studentId));
        }
        if (kind == null || "ticket".equals(kind)) {
            result.addAll(ticketItems(user, effectiveStatus, studentId));
        }
        if (kind == null || "material".equals(kind)) {
            result.addAll(materialItems(user, effectiveStatus, studentId));
        }
        // Python: sorted(key=created_at, reverse=True)，缺时间按 "" 处理（排最后）
        result.sort(Comparator.comparing((Map<String, Object> m) -> (String) m.get("created_at")).reversed());
        return result;
    }

    private List<Integer> scopedStudentIds(User user) {
        if (isAdmin(user)) {
            return null;
        }
        List<Integer> ids = new ArrayList<>();
        for (User s : userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getTutorId, user.getId()))) {
            ids.add(s.getId());
        }
        return ids;
    }

    private static boolean isAdmin(User user) {
        return user.getRole() != null && "ADMIN".equals(user.getRole());
    }

    private List<Map<String, Object>> leaveItems(User user, String status, Integer studentId) {
        List<Integer> ids = scopedStudentIds(user);
        if (!isAdmin(user) && (ids == null || ids.isEmpty())) {
            return List.of();
        }
        LambdaQueryWrapper<LeaveRequest> wrapper = new LambdaQueryWrapper<LeaveRequest>()
                .orderByDesc(LeaveRequest::getCreatedAt);
        if (!isAdmin(user)) {
            wrapper.in(LeaveRequest::getStudentId, ids);
        }
        if (status != null) {
            wrapper.eq(LeaveRequest::getStatus, status.toUpperCase(Locale.ROOT));
        }
        if (studentId != null) {
            wrapper.eq(LeaveRequest::getStudentId, studentId);
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (LeaveRequest r : leaveMapper.selectList(wrapper)) {
            User student = userMapper.selectById(r.getStudentId());
            String leaveType = r.getLeaveType() == null ? null : r.getLeaveType().toLowerCase(Locale.ROOT);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("kind", "leave");
            item.put("id", r.getId());
            item.put("title", leaveType == null ? "请假申请" : "请假申请（" + leaveType + "）");
            item.put("applicant_id", r.getStudentId());
            item.put("applicant_name", student == null ? "" : student.getName());
            item.put("status", lower(r.getStatus()));
            item.put("created_at", r.getCreatedAt() == null ? "" : r.getCreatedAt().format(ISO_SECONDS));
            item.put("detail", r.getReason() == null ? "" : r.getReason());
            items.add(item);
        }
        return items;
    }

    private List<Map<String, Object>> ticketItems(User user, String status, Integer studentId) {
        List<Integer> ids = scopedStudentIds(user);
        if (!isAdmin(user) && (ids == null || ids.isEmpty())) {
            return List.of();
        }
        LambdaQueryWrapper<ServiceTicket> wrapper = new LambdaQueryWrapper<ServiceTicket>()
                .orderByDesc(ServiceTicket::getCreatedAt);
        if (!isAdmin(user)) {
            wrapper.in(ServiceTicket::getApplicantId, ids);
        }
        if (status != null) {
            wrapper.eq(ServiceTicket::getStatus, status.toUpperCase(Locale.ROOT));
        }
        if (studentId != null) {
            wrapper.eq(ServiceTicket::getApplicantId, studentId);
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (ServiceTicket t : ticketMapper.selectList(wrapper)) {
            User applicant = userMapper.selectById(t.getApplicantId());
            List<Object> attachments = readJsonList(t.getAttachments());
            if (attachments.isEmpty() && t.getAttachment() != null && !t.getAttachment().isEmpty()) {
                attachments = new ArrayList<>(List.of(t.getAttachment()));
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("kind", "ticket");
            item.put("id", t.getId());
            item.put("title", t.getTitle());
            item.put("applicant_id", t.getApplicantId());
            item.put("applicant_name", applicant == null
                    ? (t.getApplicantName() == null ? "" : t.getApplicantName())
                    : applicant.getName());
            item.put("status", lower(t.getStatus()));
            item.put("created_at", t.getCreatedAt() == null ? "" : t.getCreatedAt().format(ISO_SECONDS));
            item.put("detail", t.getContent() == null ? "" : t.getContent());
            item.put("attachments", attachments);
            item.put("form_data", readJsonMap(t.getFormData()));
            item.put("approver_name", t.getApproverName() == null ? "" : t.getApproverName());
            item.put("review_comment", t.getReviewComment() == null ? "" : t.getReviewComment());
            item.put("updated_at", t.getUpdatedAt() == null ? "" : t.getUpdatedAt().format(ISO_SECONDS));
            items.add(item);
        }
        return items;
    }

    private List<Map<String, Object>> materialItems(User user, String status, Integer studentId) {
        List<Integer> ids = scopedStudentIds(user);
        if (!isAdmin(user) && (ids == null || ids.isEmpty())) {
            return List.of();
        }
        LambdaQueryWrapper<MaterialArchive> wrapper = new LambdaQueryWrapper<MaterialArchive>()
                .orderByDesc(MaterialArchive::getCreatedAt);
        if (!isAdmin(user)) {
            wrapper.in(MaterialArchive::getStudentId, ids);
        }
        if (status != null) {
            wrapper.eq(MaterialArchive::getStatus, status.toUpperCase(Locale.ROOT));
        }
        if (studentId != null) {
            wrapper.eq(MaterialArchive::getStudentId, studentId);
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (MaterialArchive m : materialMapper.selectList(wrapper)) {
            User student = userMapper.selectById(m.getStudentId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("kind", "material");
            item.put("id", m.getId());
            item.put("title", "材料档案：" + m.getTitle());
            item.put("applicant_id", m.getStudentId());
            item.put("applicant_name", student == null ? "" : student.getName());
            item.put("status", lower(m.getStatus()));
            item.put("created_at", m.getCreatedAt() == null ? "" : m.getCreatedAt().format(ISO_SECONDS));
            item.put("detail", m.getRemark() == null ? "" : m.getRemark());
            item.put("attachments", m.getFileUrl() == null || m.getFileUrl().isEmpty()
                    ? List.of() : List.of(m.getFileUrl()));
            item.put("file_name", m.getFileName() == null ? "" : m.getFileName());
            item.put("reject_reason", m.getRejectReason() == null ? "" : m.getRejectReason());
            item.put("updated_at", m.getUpdatedAt() == null ? "" : m.getUpdatedAt().format(ISO_SECONDS));
            items.add(item);
        }
        return items;
    }

    @Transactional
    public Map<String, Object> review(String kind, int itemId, String action, String rejectReason, User user) {
        if (!APPROVAL_KINDS.contains(kind)) {
            throw BizException.badRequest("不支持的申请类型");
        }
        if (!"approve".equals(action) && !"reject".equals(action)) {
            throw BizException.badRequest("action 必须为 approve 或 reject");
        }
        String reason = rejectReason == null ? "" : rejectReason;
        String link = "material".equals(kind) ? "/student/materials" : "/student/schedule?tab=service";
        int applicantId;
        String title;
        String content;
        String notificationType;
        Integer userId = user.getId();

        if ("leave".equals(kind)) {
            LeaveRequest rec = leaveMapper.selectById(itemId);
            if (rec == null) {
                throw BizException.notFound("请假申请不存在");
            }
            Map<String, Object> result = engine.act(kind, itemId, rec.getStudentId(), user, action, reason);
            if (!Boolean.TRUE.equals(result.get("final"))) {
                return message(String.valueOf(result.get("message")));
            }
            rec.setStatus("approved".equals(result.get("status")) ? "APPROVED" : "REJECTED");
            rec.setTutorId(userId);
            if ("reject".equals(action)) {
                rec.setRejectReason(reason);
            }
            rec.setUpdatedAt(LocalDateTime.now());
            leaveMapper.updateById(rec);
            applicantId = rec.getStudentId();
            title = "请假审批结果";
            content = "你的请假申请已" + ("approved".equals(result.get("status")) ? "通过" : "未通过")
                    + ("reject".equals(action) ? "，原因：" + reason : "");
            notificationType = TYPE_LEAVE;
        } else if ("ticket".equals(kind)) {
            ServiceTicket rec = ticketMapper.selectById(itemId);
            if (rec == null) {
                throw BizException.notFound("工单不存在");
            }
            Map<String, Object> result = engine.act(kind, itemId, rec.getApplicantId(), user, action, reason);
            if (!Boolean.TRUE.equals(result.get("final"))) {
                return message(String.valueOf(result.get("message")));
            }
            rec.setStatus("approved".equals(result.get("status")) ? "APPROVED" : "REJECTED");
            rec.setApproverId(userId);
            rec.setUpdatedAt(LocalDateTime.now());
            ticketMapper.updateById(rec);
            applicantId = rec.getApplicantId();
            title = "工单审批结果";
            content = "你的工单「" + rec.getTitle() + "」审批结果："
                    + ("approved".equals(result.get("status")) ? "已通过" : "未通过");
            notificationType = TYPE_APPROVAL;
        } else {
            MaterialArchive rec = materialMapper.selectById(itemId);
            if (rec == null) {
                throw BizException.notFound("材料档案不存在");
            }
            Map<String, Object> result = engine.act(kind, itemId, rec.getStudentId(), user, action, reason);
            if (!Boolean.TRUE.equals(result.get("final"))) {
                return message(String.valueOf(result.get("message")));
            }
            rec.setStatus("approved".equals(result.get("status")) ? "APPROVED" : "REJECTED");
            rec.setRejectReason("reject".equals(action) ? reason : null);
            rec.setReviewerId(userId);
            rec.setUpdatedAt(LocalDateTime.now());
            materialMapper.updateById(rec);
            applicantId = rec.getStudentId();
            title = "材料档案归档结果";
            content = "你的材料「" + rec.getTitle() + "」"
                    + ("approved".equals(result.get("status")) ? "已通过审核归档" : "未通过审核")
                    + ("reject".equals(action) ? "，原因：" + reason : "");
            notificationType = TYPE_APPROVAL;
        }

        notificationService.sendNotification(applicantId, title, content, notificationType,
                link, itemId, userId, null);
        return message("已" + action);
    }

    public Map<String, Object> stats(User user, int days, Integer studentId) {
        if (days < 1 || days > 3650) {
            throw BizException.unprocessable("days 需在 1 到 3650 之间");
        }
        LocalDateTime since = utcNow().minusDays(days);
        List<Integer> ids = scopedStudentIds(user);
        if (studentId != null) {
            ids = ids == null || ids.contains(studentId) ? List.of(studentId) : List.of();
        }
        // 工单待审队列全教师共享，统计口径与队列保持一致
        List<Integer> ticketIds = (studentId == null && ids != null) ? null : ids;

        List<LeaveRequest> leaves = rows(leaveMapper, LeaveRequest::getStudentId, ids);
        List<ServiceTicket> tickets = rows(ticketMapper, ServiceTicket::getApplicantId, ticketIds);
        List<MaterialArchive> materials = rows(materialMapper, MaterialArchive::getStudentId, ids);

        Map<String, Map<String, Integer>> counts = new LinkedHashMap<>();
        for (String k : List.of("leave", "ticket", "material")) {
            Map<String, Integer> bucket = new LinkedHashMap<>();
            for (String s : STATUS_ACTIVE) {
                bucket.put(s, 0);
            }
            counts.put(k, bucket);
        }
        for (LeaveRequest r : leaves) {
            bump(counts.get("leave"), lower(r.getStatus()));
        }
        for (ServiceTicket t : tickets) {
            bump(counts.get("ticket"), lower(t.getStatus()));
        }
        for (MaterialArchive m : materials) {
            bump(counts.get("material"), lower(m.getStatus()));
        }

        int leaveTotal = totalOf(counts.get("leave"));
        int ticketTotal = totalOf(counts.get("ticket"));
        int materialTotal = totalOf(counts.get("material"));
        int total = leaveTotal + ticketTotal + materialTotal;
        int pending = counts.get("leave").get("pending") + counts.get("ticket").get("pending")
                + counts.get("material").get("pending");
        int approved = counts.get("leave").get("approved") + counts.get("ticket").get("approved")
                + counts.get("material").get("approved");
        int rejected = counts.get("leave").get("rejected") + counts.get("ticket").get("rejected")
                + counts.get("material").get("rejected");

        List<LocalDateTime> createdAts = new ArrayList<>();
        List<String> statuses = new ArrayList<>();
        for (LeaveRequest r : leaves) {
            createdAts.add(r.getCreatedAt());
            statuses.add(lower(r.getStatus()));
        }
        for (ServiceTicket t : tickets) {
            createdAts.add(t.getCreatedAt());
            statuses.add(lower(t.getStatus()));
        }
        for (MaterialArchive m : materials) {
            createdAts.add(m.getCreatedAt());
            statuses.add(lower(m.getStatus()));
        }
        int submitted = 0;
        int approvedWindow = 0;
        int rejectedWindow = 0;
        Map<String, Integer> trend = new HashMap<>();
        for (int i = 0; i < createdAts.size(); i++) {
            LocalDateTime created = createdAts.get(i);
            boolean inWindow = created == null || !created.isBefore(since);
            if (inWindow) {
                submitted++;
                if ("approved".equals(statuses.get(i))) {
                    approvedWindow++;
                }
                if ("rejected".equals(statuses.get(i))) {
                    rejectedWindow++;
                }
            }
            if (created != null && !created.isBefore(since)) {
                trend.merge(created.toLocalDate().format(DAY_FORMAT), 1, Integer::sum);
            }
        }
        int accepted = 0;
        for (ServiceTicket t : tickets) {
            if ("PROCESSING".equals(t.getStatus())) {
                accepted++;
            }
        }

        List<Map<String, Object>> trendList = new ArrayList<>();
        LocalDate startDay = since.toLocalDate();
        for (int i = 0; i < days; i++) {
            String day = startDay.plusDays(i).format(DAY_FORMAT);
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("day", day);
            point.put("count", trend.getOrDefault(day, 0));
            trendList.add(point);
        }

        Map<String, Object> byKind = new LinkedHashMap<>();
        byKind.put("leave", kindView("请假申请", leaveTotal, counts.get("leave").get("pending")));
        byKind.put("ticket", kindView("办事工单", ticketTotal, counts.get("ticket").get("pending")));
        byKind.put("material", kindView("材料档案", materialTotal, counts.get("material").get("pending")));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("pending", pending);
        out.put("approved", approved);
        out.put("rejected", rejected);
        out.put("submitted", submitted);
        out.put("accepted", accepted);
        out.put("approved_window", approvedWindow);
        out.put("rejected_window", rejectedWindow);
        out.put("by_kind", byKind);
        out.put("trend", trendList);
        return out;
    }

    private static Map<String, Object> kindView(String label, int count, int pending) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("label", label);
        view.put("count", count);
        view.put("pending", pending);
        return view;
    }

    private static void bump(Map<String, Integer> bucket, String status) {
        String key = STATUS_ACTIVE.contains(status) ? status : "pending";
        bucket.merge(key, 1, Integer::sum);
    }

    private static int totalOf(Map<String, Integer> bucket) {
        int sum = 0;
        for (Integer value : bucket.values()) {
            sum += value;
        }
        return sum;
    }

    private static <T> List<T> rows(com.baomidou.mybatisplus.core.mapper.BaseMapper<T> mapper,
                                    com.baomidou.mybatisplus.core.toolkit.support.SFunction<T, Integer> column,
                                    List<Integer> ids) {
        LambdaQueryWrapper<T> wrapper = new LambdaQueryWrapper<>();
        if (ids != null) {
            if (ids.isEmpty()) {
                return List.of();
            }
            wrapper.in(column, ids);
        }
        return mapper.selectList(wrapper);
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    @SuppressWarnings("unchecked")
    private List<Object> readJsonList(String raw) {
        if (raw == null || raw.isBlank()) {
            return new ArrayList<>();
        }
        try {
            return objectMapper.readValue(raw, List.class);
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readJsonMap(String raw) {
        if (raw == null || raw.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(raw, Map.class);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private static Map<String, Object> message(String text) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", text);
        return out;
    }

    /** PUT /api/approval/flows/{business_type} 的请求体 */
    public record FlowPayload(String name, Boolean enabled, List<FlowNodePayload> nodes) {
    }

    /** 单个流程节点入参 */
    public record FlowNodePayload(Integer seq, String name, String approver_type, Integer approver_id,
                                  String approver_role, String mode, Integer pos_x, Integer pos_y) {
    }

    /** POST /api/approval/{kind}/{item_id}/review 的请求体 */
    public record ReviewPayload(String action, String reject_reason) {
    }

    /** 取当前登录用户（controller 不直连 mapper，统一经由 service）。 */
    public User requireCurrentUser(int id) {
        User user = userMapper.selectById(id);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }
}
