package com.mian02.campus.module.service.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.ai.service.AiProviderService;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.plan.service.LearningEventService;
import com.mian02.campus.module.service.entity.LeaveRequest;
import com.mian02.campus.module.service.mapper.LeaveRequestMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 请假业务（对应 Python app/api/leave.py + services/leave_suggestion.py）。
 *
 * 口径：
 * - `leave_requests.created_at/updated_at` 是**本地时间**（Python default=datetime.now），
 *   与审批实例的 UTC 时间不同，插入/更新时必须显式写 LocalDateTime.now()；
 * - `leave_type` / `status` 列在库里存**枚举名（大写）**，出入参一律小写；
 * - 实时推送（realtime hub）与家长台账（guardian_service，P9 迁移）在 Java 侧暂不复制。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LeaveService {

    private static final Map<String, String> TYPE_LABELS = Map.of(
            "competition", "竞赛",
            "sick", "病假",
            "personal", "事假",
            "other", "其他");
    private static final int FREQUENT_LEAVE_THRESHOLD = 3;
    private static final int FREQUENT_LEAVE_WINDOW_DAYS = 30;
    private static final String TYPE_LEAVE = "LEAVE";
    private static final DateTimeFormatter ISO_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final LeaveRequestMapper leaveMapper;
    private final UserMapper userMapper;
    private final ApprovalEngineService engine;
    private final NotificationService notificationService;
    private final TeacherTaskService teacherTaskService;
    private final LearningEventService learningEventService;
    private final AiProviderService aiProviderService;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    // ==================== 学生端 ====================

    public List<Map<String, Object>> listMine(User user) {
        List<LeaveRequest> rows = leaveMapper.selectList(new LambdaQueryWrapper<LeaveRequest>()
                .eq(LeaveRequest::getStudentId, user.getId())
                .orderByDesc(LeaveRequest::getCreatedAt));
        List<Map<String, Object>> out = new ArrayList<>();
        for (LeaveRequest r : rows) {
            out.add(toOut(r, user.getName()));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> create(User user, CreatePayload req) {
        if (req == null || req.start_date() == null || req.end_date() == null
                || req.reason() == null || req.leave_type() == null) {
            throw BizException.unprocessable("start_date/end_date/reason/leave_type 均为必填");
        }
        LocalDate today = LocalDate.now();
        if (req.start_date().isBefore(today)) {
            throw BizException.badRequest("开始日期不能早于今天");
        }
        if (req.end_date().isBefore(req.start_date())) {
            throw BizException.badRequest("结束日期不能早于开始日期");
        }
        long span = ChronoUnit.DAYS.between(req.start_date(), req.end_date());
        if (span > 14) {
            throw BizException.badRequest("请假时长不能超过15天");
        }

        LeaveRequest leave = new LeaveRequest();
        leave.setStudentId(user.getId());
        leave.setStartDate(req.start_date());
        leave.setEndDate(req.end_date());
        leave.setReason(req.reason());
        leave.setLeaveType(req.leave_type().toUpperCase(Locale.ROOT));
        leave.setStatus("PENDING");
        leave.setReturnConfirmed(false);
        // Python 侧 created_at/updated_at 为本地时间（default=datetime.now），必须显式覆盖自动填充
        leave.setCreatedAt(LocalDateTime.now());
        leave.setUpdatedAt(LocalDateTime.now());
        leaveMapper.insert(leave);

        Map<String, Object> context = new LinkedHashMap<>();
        context.put("leave_type", lower(leave.getLeaveType()));
        context.put("start_date", leave.getStartDate().toString());
        context.put("end_date", leave.getEndDate().toString());
        context.put("days", span + 1);
        learningEventService.emit(user.getId(), "leave.apply", "leave", leave.getId(), null, context);

        // 回读：DATETIME 无小数秒，内存对象带纳秒会与 Python 的 ISO 输出不一致
        return toOut(leaveMapper.selectById(leave.getId()), user.getName());
    }

    @Transactional
    public Map<String, Object> delete(int leaveId, User user) {
        LeaveRequest leave = leaveMapper.selectOne(new LambdaQueryWrapper<LeaveRequest>()
                .eq(LeaveRequest::getId, leaveId)
                .eq(LeaveRequest::getStudentId, user.getId())
                .last("LIMIT 1"));
        if (leave == null) {
            throw BizException.notFound("请假申请不存在");
        }
        if (!"PENDING".equals(leave.getStatus())) {
            throw BizException.badRequest("只能撤销待审批的请假申请");
        }
        leaveMapper.deleteById(leaveId);
        return message("已撤销");
    }

    @Transactional
    public Map<String, Object> confirmReturn(int leaveId, User user) {
        LeaveRequest leave = leaveMapper.selectOne(new LambdaQueryWrapper<LeaveRequest>()
                .eq(LeaveRequest::getId, leaveId)
                .eq(LeaveRequest::getStudentId, user.getId())
                .last("LIMIT 1"));
        if (leave == null) {
            throw BizException.notFound("请假申请不存在");
        }
        if (!"APPROVED".equals(leave.getStatus())) {
            throw BizException.badRequest("仅审批通过的请假可以销假");
        }
        if (!Boolean.TRUE.equals(leave.getReturnConfirmed())) {
            leave.setReturnConfirmed(true);
            leave.setReturnConfirmedAt(LocalDateTime.now());
            leave.setUpdatedAt(LocalDateTime.now());
            leaveMapper.updateById(leave);
            if (leave.getTutorId() != null) {
                notificationService.sendNotification(leave.getTutorId(), "学生已销假",
                        user.getName() + " 已确认返校（" + leave.getStartDate() + "~" + leave.getEndDate() + "）。",
                        TYPE_LEAVE, "/teacher/approval", leaveId, user.getId(), null);
            }
        }
        Map<String, Object> out = message("已销假");
        out.put("return_confirmed", true);
        return out;
    }

    // ==================== 审批端 ====================

    public List<Map<String, Object>> pending(Integer studentId) {
        LambdaQueryWrapper<LeaveRequest> wrapper = new LambdaQueryWrapper<LeaveRequest>()
                .eq(LeaveRequest::getStatus, "PENDING")
                .orderByDesc(LeaveRequest::getCreatedAt);
        if (studentId != null) {
            wrapper.eq(LeaveRequest::getStudentId, studentId);
        }
        return withStudentNames(leaveMapper.selectList(wrapper));
    }

    @Transactional
    public Map<String, Object> review(int leaveId, String action, String rejectReason, User user) {
        LeaveRequest leave = leaveMapper.selectById(leaveId);
        if (leave == null) {
            throw BizException.notFound("请假申请不存在");
        }
        if (!"approve".equals(action) && !"reject".equals(action)) {
            throw BizException.badRequest("无效操作");
        }
        String reason = rejectReason == null ? "" : rejectReason;
        Map<String, Object> result = engine.act("leave", leaveId, leave.getStudentId(), user, action, reason);
        if (!Boolean.TRUE.equals(result.get("final"))) {
            return message(String.valueOf(result.get("message")));
        }
        boolean approved = "approved".equals(result.get("status"));
        leave.setTutorId(user.getId());
        leave.setStatus(approved ? "APPROVED" : "REJECTED");
        if ("reject".equals(action)) {
            leave.setRejectReason(reason);
        }
        leave.setUpdatedAt(LocalDateTime.now());
        leaveMapper.updateById(leave);

        User student = userMapper.selectById(leave.getStudentId());
        if (student != null) {
            String content = "你的请假申请（" + lower(leave.getLeaveType()) + "，"
                    + leave.getStartDate() + "~" + leave.getEndDate() + "）已"
                    + (approved ? "通过" : "未通过")
                    + ("REJECTED".equals(leave.getStatus()) ? "，原因：" + leave.getRejectReason() : "");
            notificationService.sendNotification(student.getId(), "请假审批结果", content, TYPE_LEAVE,
                    "/student/schedule?tab=service", leaveId, user.getId(), null);
            if (approved) {
                Integer teacherId = student.getTutorId() != null ? student.getTutorId() : user.getId();
                maybeAlertFrequentLeave(teacherId, student);
            }
        }
        return message("已" + action);
    }

    /** 同生频繁请假 → 生成 alert 待办任务（幂等键：alert + student_id + teacher_id）。 */
    private void maybeAlertFrequentLeave(Integer teacherId, User student) {
        try {
            LocalDateTime windowStart = LocalDateTime.now().minusDays(FREQUENT_LEAVE_WINDOW_DAYS);
            Long count = leaveMapper.selectCount(new LambdaQueryWrapper<LeaveRequest>()
                    .eq(LeaveRequest::getStudentId, student.getId())
                    .ge(LeaveRequest::getCreatedAt, windowStart)
                    .ne(LeaveRequest::getStatus, "REJECTED"));
            int recent = count == null ? 0 : count.intValue();
            if (recent < FREQUENT_LEAVE_THRESHOLD) {
                return;
            }
            teacherTaskService.createTask(teacherId, "频繁请假跟进：" + student.getName(),
                    "近" + FREQUENT_LEAVE_WINDOW_DAYS + "天内已有" + recent
                            + "次请假，建议了解原因并跟踪学业与心理状态",
                    student.getId(), LocalDate.now().plusDays(1), "ALERT", student.getId(),
                    null, null, null);
        } catch (Exception e) {
            // 提醒失败不得影响审批主流程
            log.warn("频繁请假提醒任务创建失败 student={}", student.getId(), e);
        }
    }

    public List<Map<String, Object>> listAll(String status, Integer studentId) {
        LambdaQueryWrapper<LeaveRequest> wrapper = new LambdaQueryWrapper<LeaveRequest>()
                .orderByDesc(LeaveRequest::getCreatedAt);
        if (status != null && !status.isEmpty()) {
            wrapper.eq(LeaveRequest::getStatus, status.toUpperCase(Locale.ROOT));
        }
        if (studentId != null) {
            wrapper.eq(LeaveRequest::getStudentId, studentId);
        }
        return withStudentNames(leaveMapper.selectList(wrapper));
    }

    public Map<String, Object> stats() {
        List<LeaveRequest> requests = leaveMapper.selectList(null);
        Map<Integer, User> students = new HashMap<>();
        for (User u : userMapper.selectList(null)) {
            students.put(u.getId(), u);
        }
        Map<String, Map<String, Object>> byType = new LinkedHashMap<>();
        Map<String, Map<String, Object>> byClass = new LinkedHashMap<>();
        int total = 0;
        int approved = 0;
        int rejected = 0;
        int pending = 0;
        for (LeaveRequest r : requests) {
            String status = lower(r.getStatus());
            total++;
            if ("approved".equals(status)) {
                approved++;
            } else if ("rejected".equals(status)) {
                rejected++;
            } else {
                pending++;
            }
            String type = lower(r.getLeaveType());
            String typeKey = type == null || type.isEmpty() ? "other" : type;
            bump(item(byType, typeKey, TYPE_LABELS.getOrDefault(typeKey, "其他")), status);

            User student = students.get(r.getStudentId());
            String classKey = student != null && student.getClassName() != null && !student.getClassName().isEmpty()
                    ? student.getClassName() : "未分班";
            bump(item(byClass, classKey, classKey), status);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("approved", approved);
        out.put("rejected", rejected);
        out.put("pending", pending);
        out.put("by_type", sortByTotalDesc(byType));
        out.put("by_class", sortByTotalDesc(byClass));
        return out;
    }

    // ==================== 审批建议（本地规则引擎） ====================

    public Map<String, Object> suggest(int leaveId) {
        LeaveRequest leave = leaveMapper.selectById(leaveId);
        if (leave == null) {
            throw BizException.notFound("请假申请不存在");
        }
        User student = userMapper.selectById(leave.getStudentId());
        return buildSuggestion(leave, student);
    }

    private Map<String, Object> buildSuggestion(LeaveRequest leave, User student) {
        LocalDate start = leave.getStartDate();
        LocalDate end = leave.getEndDate();
        int days = (int) Math.max(ChronoUnit.DAYS.between(start, end) + 1, 1);
        String leaveType = lower(leave.getLeaveType());
        if (leaveType == null || leaveType.isEmpty()) {
            leaveType = "other";
        }
        String typeLabel = TYPE_LABELS.getOrDefault(leaveType, "其他");
        String reason = leave.getReason() == null ? "" : leave.getReason().trim();
        int reasonLen = reason.length();

        LocalDateTime now = LocalDateTime.now();
        Integer studentId = leave.getStudentId();
        long recentCount = count(leaveMapper.selectCount(new LambdaQueryWrapper<LeaveRequest>()
                .eq(LeaveRequest::getStudentId, studentId)
                .ne(LeaveRequest::getId, leave.getId())
                .ge(LeaveRequest::getCreatedAt, now.minusDays(30))
                .ne(LeaveRequest::getStatus, "REJECTED")));
        long priorRejected = count(leaveMapper.selectCount(new LambdaQueryWrapper<LeaveRequest>()
                .eq(LeaveRequest::getStudentId, studentId)
                .ne(LeaveRequest::getId, leave.getId())
                .ge(LeaveRequest::getCreatedAt, now.minusDays(90))
                .eq(LeaveRequest::getStatus, "REJECTED")));
        long overlapCount = count(leaveMapper.selectCount(new LambdaQueryWrapper<LeaveRequest>()
                .eq(LeaveRequest::getStudentId, studentId)
                .ne(LeaveRequest::getId, leave.getId())
                .in(LeaveRequest::getStatus, List.of("PENDING", "APPROVED"))
                .le(LeaveRequest::getStartDate, end)
                .ge(LeaveRequest::getEndDate, start)));

        int score = 68;
        List<String> positives = new ArrayList<>();
        List<String> risks = new ArrayList<>();

        if ("sick".equals(leaveType)) {
            score += 8;
            positives.add("病假属于常规请假事由");
        } else if ("competition".equals(leaveType)) {
            score += 6;
            positives.add("竞赛类请假事由明确");
        } else if ("other".equals(leaveType)) {
            score -= 4;
            risks.add("请假类型为其他，需要核实具体事由");
        }

        if (days <= 3) {
            score += 8;
            positives.add("请假时长较短（" + days + " 天）");
        } else if (days > 7) {
            score -= 20;
            risks.add("请假 " + days + " 天，超过一周");
        }

        if (reasonLen >= 20) {
            score += 8;
            positives.add("请假事由描述完整");
        } else if (reasonLen >= 10) {
            score += 4;
            positives.add("请假事由描述较完整");
        } else if (reasonLen >= 6) {
            score += 2;
            positives.add("请假事由已填写");
        } else {
            score -= 10;
            risks.add("请假事由过于简单");
        }

        if (recentCount >= 3) {
            score -= 15;
            risks.add("近 30 天已有 " + (recentCount + 1) + " 次请假");
        } else if (recentCount == 2) {
            score -= 6;
            risks.add("近 30 天已有 2 次请假");
        } else if (recentCount == 0) {
            score += 4;
            positives.add("近 30 天无频繁请假");
        }

        if (overlapCount > 0) {
            score -= 12;
            risks.add("与已有请假时间重叠");
        }
        if (priorRejected >= 2) {
            score -= 8;
            risks.add("近 90 天有 " + priorRejected + " 次请假被驳回");
        } else if (priorRejected == 1) {
            score -= 3;
            risks.add("近 90 天有 1 次请假被驳回");
        }

        if ("sick".equals(leaveType) && containsAny(reason, "医院", "就诊", "发烧", "住院", "门诊")) {
            score += 4;
            positives.add("事由包含就医相关信息");
        }
        if ("competition".equals(leaveType) && containsAny(reason, "比赛", "竞赛", "决赛", "省赛", "国赛")) {
            score += 4;
            positives.add("事由包含明确赛事信息");
        }
        if ("sick".equals(leaveType) && containsAny(reason, "面试", "实习", "婚礼", "旅游", "聚会")) {
            score -= 8;
            risks.add("请假类型为病假，但事由更像个人事务");
        }
        if ("competition".equals(leaveType) && containsAny(reason, "面试", "实习", "婚礼", "旅游", "聚会")) {
            score -= 6;
            risks.add("请假类型为竞赛，但事由未体现赛事信息");
        }

        score = Math.max(0, Math.min(100, score));
        boolean typeMismatch = risks.stream().anyMatch(r -> r.contains("类型") || r.contains("未体现"));

        String suggestion;
        String summary;
        String suggestedRejectReason;
        if (score >= 80 && !typeMismatch) {
            suggestion = "approve";
            summary = "建议通过：" + typeLabel + " " + days + " 天，"
                    + (positives.isEmpty() ? "材料完整" : positives.get(0)) + "。";
            suggestedRejectReason = null;
        } else if (score >= 50) {
            suggestion = "review";
            summary = "建议人工复核：" + (risks.isEmpty() ? "现有信息不足以自动判断" : risks.get(0)) + "。";
            suggestedRejectReason = null;
        } else {
            suggestion = "reject";
            summary = "建议驳回：" + (risks.isEmpty() ? "风险项较多" : String.join("；", risks.subList(0, Math.min(2, risks.size())))) + "。";
            suggestedRejectReason = risks.isEmpty()
                    ? "请假事由与时长风险较高，请补充相关证明材料后重新提交。"
                    : String.join("；", risks.subList(0, Math.min(2, risks.size()))) + "，请补充相关证明材料后重新提交。";
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("suggestion", suggestion);
        out.put("score", score);
        out.put("confidence", score);
        out.put("days", days);
        out.put("leave_type", leaveType);
        out.put("leave_type_label", typeLabel);
        out.put("reason_length", reasonLen);
        out.put("recent_count", recentCount);
        out.put("prior_rejected", priorRejected);
        out.put("overlap_count", overlapCount);
        out.put("reasons", positives);
        out.put("risks", risks);
        out.put("summary", summary);
        out.put("suggested_reject_reason", suggestedRejectReason);
        out.put("student_name", student == null || student.getName() == null ? "" : student.getName());
        out.put("student_class", student == null ? null : student.getClassName());
        return out;
    }

    // ==================== AI 分析（LLM） ====================

    public Map<String, Object> analyze(int leaveId) {
        LeaveRequest leave = leaveMapper.selectById(leaveId);
        if (leave == null) {
            throw BizException.notFound("请假申请不存在");
        }
        User student = userMapper.selectById(leave.getStudentId());
        String prompt = "你是校园审批助手。\n\n"
                + "目标：分析请假申请，给出审批建议与理由。\n\n"
                + "学生：" + (student == null ? "未知" : student.getName()) + "\n"
                + "类型：" + lower(leave.getLeaveType()) + "\n"
                + "时间：" + leave.getStartDate() + " 至 " + leave.getEndDate() + "\n"
                + "原因：" + (leave.getReason() == null ? "" : leave.getReason()) + "\n\n"
                + "约束：\n- suggestion 必须是 \"approve\" 或 \"reject\"\n"
                + "- reason 必须用中文给出具体的分析理由（至少20字）\n\n"
                + "只返回 JSON，不要其他内容：\n{\"suggestion\": \"approve\", \"reason\": \"具体分析理由...\"}";
        try {
            AiProviderService.ResolvedProvider provider = aiProviderService.resolveChat();
            if (!provider.hasKey() || provider.baseUrl() == null || provider.baseUrl().isBlank()) {
                throw new IllegalStateException("未配置对话模型服务商");
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", provider.model());
            body.put("messages", List.of(Map.of("role", "user", "content", prompt)));
            body.put("temperature", 0.3);
            body.put("max_tokens", 300);
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(provider.baseUrl().replaceAll("/+$", "") + "/chat/completions"))
                    .timeout(Duration.ofSeconds(60))
                    .header("Authorization", "Bearer " + provider.apiKey())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body),
                            StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("HTTP " + response.statusCode());
            }
            Map<?, ?> payload = objectMapper.readValue(response.body(), Map.class);
            String content = extractContent(payload);
            log.info("[AI分析原始返回] leave_id={}, content={}", leaveId,
                    content.length() > 300 ? content.substring(0, 300) : content);
            String cleaned = content.replaceAll("```(?:json)?\\s*", "").trim();
            while (cleaned.endsWith("`")) {
                cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
            }
            try {
                Map<String, Object> result = new LinkedHashMap<>();
                Map<?, ?> parsed = objectMapper.readValue(cleaned, Map.class);
                for (Map.Entry<?, ?> e : parsed.entrySet()) {
                    result.put(String.valueOf(e.getKey()), e.getValue());
                }
                if (result.get("reason") == null || String.valueOf(result.get("reason")).isEmpty()) {
                    result.put("reason", content.isEmpty() ? "AI 已给出审批建议" : truncate(content, 200));
                }
                return result;
            } catch (Exception parseError) {
                log.warn("[AI分析JSON解析失败] leave_id={}, cleaned={}", leaveId, truncate(cleaned, 200));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("suggestion", "approve");
                out.put("reason", content.isEmpty() ? "AI 分析暂时不可用" : truncate(content, 200));
                return out;
            }
        } catch (Exception e) {
            log.warn("AI 请假分析失败 leave_id={}: {}", leaveId, e.getMessage());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("suggestion", "approve");
            out.put("reason", "AI分析暂时不可用，请自行判断");
            return out;
        }
    }

    private static String extractContent(Map<?, ?> payload) {
        Object choices = payload.get("choices");
        if (!(choices instanceof List<?> list) || list.isEmpty()) {
            return "";
        }
        Object first = list.get(0);
        if (!(first instanceof Map<?, ?> choice)) {
            return "";
        }
        Object message = choice.get("message");
        if (!(message instanceof Map<?, ?> msg)) {
            return "";
        }
        Object content = msg.get("content");
        return content == null ? "" : String.valueOf(content);
    }

    // ==================== 序列化与工具 ====================

    private List<Map<String, Object>> withStudentNames(List<LeaveRequest> rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (LeaveRequest r : rows) {
            User student = userMapper.selectById(r.getStudentId());
            out.add(toOut(r, student == null ? "" : student.getName()));
        }
        return out;
    }

    private static Map<String, Object> toOut(LeaveRequest r, String studentName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", r.getId());
        out.put("student_id", r.getStudentId());
        out.put("student_name", studentName == null ? "" : studentName);
        out.put("start_date", r.getStartDate() == null ? null : r.getStartDate().toString());
        out.put("end_date", r.getEndDate() == null ? null : r.getEndDate().toString());
        out.put("reason", r.getReason());
        out.put("leave_type", lower(r.getLeaveType()));
        out.put("status", lower(r.getStatus()));
        out.put("reject_reason", r.getRejectReason());
        out.put("return_confirmed", Boolean.TRUE.equals(r.getReturnConfirmed()));
        out.put("return_confirmed_at", r.getReturnConfirmedAt() == null
                ? null : iso(r.getReturnConfirmedAt()));
        out.put("created_at", r.getCreatedAt() == null ? "" : iso(r.getCreatedAt()));
        out.put("updated_at", r.getUpdatedAt() == null ? "" : iso(r.getUpdatedAt()));
        return out;
    }

    /** Python isoformat 固定到秒（库里 datetime 无小数秒；toString 会省略 ":00"）。 */
    private static String iso(LocalDateTime value) {
        return value.format(ISO_SECONDS);
    }

    private static Map<String, Object> item(Map<String, Map<String, Object>> groups, String key, String label) {
        return groups.computeIfAbsent(key, k -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", k);
            row.put("label", label);
            row.put("total", 0);
            row.put("approved", 0);
            row.put("rejected", 0);
            row.put("pending", 0);
            return row;
        });
    }

    private static void bump(Map<String, Object> row, String status) {
        row.merge("total", 1, (a, b) -> (Integer) a + (Integer) b);
        if ("approved".equals(status)) {
            row.merge("approved", 1, (a, b) -> (Integer) a + (Integer) b);
        } else if ("rejected".equals(status)) {
            row.merge("rejected", 1, (a, b) -> (Integer) a + (Integer) b);
        } else {
            row.merge("pending", 1, (a, b) -> (Integer) a + (Integer) b);
        }
    }

    private static List<Map<String, Object>> sortByTotalDesc(Map<String, Map<String, Object>> groups) {
        List<Map<String, Object>> rows = new ArrayList<>(groups.values());
        rows.sort(Comparator.comparingInt((Map<String, Object> m) -> (Integer) m.get("total")).reversed());
        return rows;
    }

    private static long count(Long value) {
        return value == null ? 0 : value;
    }

    private static boolean containsAny(String text, String... keywords) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (String k : keywords) {
            if (text.contains(k)) {
                return true;
            }
        }
        return false;
    }

    private static String truncate(String text, int limit) {
        return text.length() <= limit ? text : text.substring(0, limit);
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static Map<String, Object> message(String text) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", text);
        return out;
    }

    /** POST /api/leave/create 的请求体 */
    public record CreatePayload(LocalDate start_date, LocalDate end_date, String reason, String leave_type) {
    }

    /** POST /api/leave/{leave_id}/review 的请求体 */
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
