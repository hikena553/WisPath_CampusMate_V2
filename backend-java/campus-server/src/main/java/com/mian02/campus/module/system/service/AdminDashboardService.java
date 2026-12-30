package com.mian02.campus.module.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.mian02.campus.module.academic.entity.College;
import com.mian02.campus.module.academic.mapper.CollegeMapper;
import com.mian02.campus.module.ai.entity.AgentToolCall;
import com.mian02.campus.module.ai.mapper.AgentToolCallMapper;
import com.mian02.campus.module.auth.entity.PasswordResetRequest;
import com.mian02.campus.module.auth.mapper.PasswordResetRequestMapper;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.content.entity.Feedback;
import com.mian02.campus.module.content.mapper.FeedbackMapper;
import com.mian02.campus.module.knowledge.entity.Document;
import com.mian02.campus.module.knowledge.entity.KnowledgeItem;
import com.mian02.campus.module.knowledge.mapper.DocumentMapper;
import com.mian02.campus.module.knowledge.mapper.KnowledgeItemMapper;
import com.mian02.campus.module.message.entity.Conversation;
import com.mian02.campus.module.message.entity.ConversationMessage;
import com.mian02.campus.module.message.mapper.ConversationMapper;
import com.mian02.campus.module.message.mapper.ConversationMessageMapper;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.resource.entity.ResourceView;
import com.mian02.campus.module.resource.entity.StudyResource;
import com.mian02.campus.module.resource.mapper.ResourceViewMapper;
import com.mian02.campus.module.resource.mapper.StudyResourceMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 管理端仪表盘 + 顶栏消息中心（对应 Python app/api/admin/dashboard.py、messages.py）。
 */
@Service
@RequiredArgsConstructor
public class AdminDashboardService {

    private static final int RESPONSE_WINDOW_DAYS = 7;
    private static final int RESPONSE_SAMPLE_LIMIT = 4000;
    private static final int RESPONSE_MAX_INTERVAL_SECONDS = 300;
    private static final int MAX_ITEMS_PER_KIND = 20;

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final UserMapper userMapper;
    private final CollegeMapper collegeMapper;
    private final KnowledgeItemMapper knowledgeItemMapper;
    private final DocumentMapper documentMapper;
    private final ConversationMapper conversationMapper;
    private final ConversationMessageMapper messageMapper;
    private final AIDialogSummaryMapper summaryMapper;
    private final AgentToolCallMapper toolCallMapper;
    private final ResourceViewMapper resourceViewMapper;
    private final StudyResourceMapper studyResourceMapper;
    private final PlanCheckinMapper checkinMapper;
    private final FeedbackMapper feedbackMapper;
    private final PasswordResetRequestMapper passwordResetMapper;

    private static String iso(LocalDateTime value) {
        return value == null ? null : value.format(ISO);
    }

    private static String txt(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static Object mapVal(Map<String, Object> row, String key) {
        if (row == null) {
            return null;
        }
        if (row.containsKey(key)) {
            return row.get(key);
        }
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static int intVal(Object value) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        if (value == null) {
            return 0;
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String dayKey(Object value) {
        if (value == null) {
            return "";
        }
        String text = String.valueOf(value);
        return text.length() > 10 ? text.substring(0, 10) : text;
    }

    // ==================== 仪表盘统计 ====================

    private double avgResponseTime(int days) {
        LocalDateTime since = LocalDateTime.now(ZoneOffset.UTC).minusDays(days).withNano(0);
        List<ConversationMessage> rows = messageMapper.selectList(new LambdaQueryWrapper<ConversationMessage>()
                .select(ConversationMessage::getConversationId, ConversationMessage::getRole,
                        ConversationMessage::getTimestamp, ConversationMessage::getId)
                .ge(ConversationMessage::getTimestamp, since)
                .orderByDesc(ConversationMessage::getTimestamp)
                .orderByDesc(ConversationMessage::getId)
                .last("LIMIT " + RESPONSE_SAMPLE_LIMIT));
        rows.sort(Comparator
                .comparing((ConversationMessage m) -> m.getConversationId() == null ? 0 : m.getConversationId())
                .thenComparing(m -> m.getTimestamp() == null ? LocalDateTime.MIN : m.getTimestamp())
                .thenComparing(m -> m.getId() == null ? 0 : m.getId()));

        List<Double> deltas = new ArrayList<>();
        Integer prevConv = null;
        String prevRole = null;
        LocalDateTime prevTs = null;
        for (ConversationMessage msg : rows) {
            Integer conv = msg.getConversationId();
            String role = msg.getRole();
            LocalDateTime ts = msg.getTimestamp();
            if (conv != null && conv.equals(prevConv) && "user".equals(prevRole)
                    && "assistant".equals(role) && ts != null && prevTs != null) {
                double delta = java.time.Duration.between(prevTs, ts).toMillis() / 1000.0;
                if (delta > 0 && delta <= RESPONSE_MAX_INTERVAL_SECONDS) {
                    deltas.add(delta);
                }
            }
            prevConv = conv;
            prevRole = role;
            prevTs = ts;
        }
        if (deltas.isEmpty()) {
            return 0.0;
        }
        double sum = 0;
        for (Double d : deltas) {
            sum += d;
        }
        return Math.round(sum / deltas.size() * 100.0) / 100.0;
    }

    public Map<String, Object> dashboardStats() {
        long adminCount = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getRole, "ADMIN"));
        long studentCount = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getRole, "STUDENT"));
        long collegeCount = collegeMapper.selectCount(new LambdaQueryWrapper<College>());
        long knowledgeCount = knowledgeItemMapper.selectCount(new LambdaQueryWrapper<KnowledgeItem>());
        long documentCount = documentMapper.selectCount(new LambdaQueryWrapper<Document>());

        // 学生性别分布（原始文本分组，null 归「未知」）
        Map<String, Long> genderStats = new LinkedHashMap<>();
        QueryWrapper<User> genderQuery = new QueryWrapper<User>()
                .select("gender", "COUNT(*) AS cnt")
                .eq("role", "STUDENT")
                .isNotNull("gender")
                .groupBy("gender");
        for (Map<String, Object> row : userMapper.selectMaps(genderQuery)) {
            String gender = txt(mapVal(row, "gender"));
            genderStats.put(gender.isEmpty() ? "未知" : gender, (long) intVal(mapVal(row, "cnt")));
        }

        long conversationCount = conversationMapper.selectCount(new LambdaQueryWrapper<Conversation>());
        long messageCount = messageMapper.selectCount(new LambdaQueryWrapper<ConversationMessage>());

        List<Map<String, Object>> collegeStats = new ArrayList<>();
        QueryWrapper<User> collegeQuery = new QueryWrapper<User>()
                .select("college", "COUNT(*) AS cnt")
                .eq("role", "STUDENT")
                .isNotNull("college")
                .groupBy("college");
        for (Map<String, Object> row : userMapper.selectMaps(collegeQuery)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("college", mapVal(row, "college"));
            item.put("count", intVal(mapVal(row, "cnt")));
            collegeStats.add(item);
        }

        // 每个学生取最新一条未闭环预警的等级统计（分组顺序与 MySQL GROUP BY 返回序一致）
        List<Map<String, Object>> crisisRows = summaryMapper.selectUnresolvedCrisisLevelCounts();
        List<Map<String, Object>> crisisStats = new ArrayList<>();
        long withCrisis = 0;
        for (Map<String, Object> row : crisisRows) {
            String level = txt(mapVal(row, "level")).toLowerCase(Locale.ROOT);
            long n = ((Number) mapVal(row, "cnt")).longValue();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("level", level);
            item.put("count", n);
            crisisStats.add(item);
            withCrisis += n;
        }
        long noCrisis = studentCount - withCrisis;
        if (noCrisis > 0) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("level", "none");
            item.put("count", noCrisis);
            crisisStats.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("teacher_count", 0);
        out.put("admin_count", adminCount);
        out.put("student_count", studentCount);
        out.put("college_count", collegeCount);
        out.put("knowledge_count", knowledgeCount);
        out.put("document_count", documentCount);
        out.put("student_gender_stats", genderStats);
        out.put("teacher_gender_stats", new LinkedHashMap<>());
        out.put("conversation_count", conversationCount);
        out.put("message_count", messageCount);
        out.put("college_stats", collegeStats);
        out.put("teacher_college_stats", new ArrayList<>());
        out.put("crisis_stats", crisisStats);
        out.put("avg_response_time", avgResponseTime(RESPONSE_WINDOW_DAYS));
        return out;
    }

    // ==================== 运营趋势 ====================

    public Map<String, Object> dashboardTrends(int days) {
        int span = Math.max(7, Math.min(days == 0 ? 30 : days, 90));
        LocalDate startDate = LocalDate.now(ZoneOffset.UTC).minusDays(span - 1L);
        LocalDateTime startDt = startDate.atStartOfDay();
        List<String> dates = new ArrayList<>();
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < span; i++) {
            String d = startDate.plusDays(i).toString();
            dates.add(d);
            index.put(d, i);
        }

        List<Integer> dau = new ArrayList<>();
        List<Integer> messages = new ArrayList<>();
        List<Integer> toolCalls = new ArrayList<>();
        List<Integer> resourceViews = new ArrayList<>();
        List<Integer> checkins = new ArrayList<>();
        for (int i = 0; i < span; i++) {
            dau.add(0);
            messages.add(0);
            toolCalls.add(0);
            resourceViews.add(0);
            checkins.add(0);
        }

        QueryWrapper<User> dauQuery = new QueryWrapper<User>()
                .select("DATE_FORMAT(last_active_at, '%Y-%m-%d') AS d", "COUNT(DISTINCT id) AS c")
                .isNotNull("last_active_at")
                .ge("last_active_at", startDt)
                .groupBy("DATE_FORMAT(last_active_at, '%Y-%m-%d')");
        fillSeries(dau, index, userMapper.selectMaps(dauQuery));

        QueryWrapper<ConversationMessage> msgQuery = new QueryWrapper<ConversationMessage>()
                .select("DATE_FORMAT(timestamp, '%Y-%m-%d') AS d", "COUNT(*) AS c")
                .ge("timestamp", startDt)
                .groupBy("DATE_FORMAT(timestamp, '%Y-%m-%d')");
        fillSeries(messages, index, messageMapper.selectMaps(msgQuery));

        QueryWrapper<AgentToolCall> toolQuery = new QueryWrapper<AgentToolCall>()
                .select("DATE_FORMAT(created_at, '%Y-%m-%d') AS d", "COUNT(*) AS c")
                .ge("created_at", startDt)
                .groupBy("DATE_FORMAT(created_at, '%Y-%m-%d')");
        fillSeries(toolCalls, index, toolCallMapper.selectMaps(toolQuery));

        QueryWrapper<ResourceView> viewQuery = new QueryWrapper<ResourceView>()
                .select("DATE_FORMAT(created_at, '%Y-%m-%d') AS d", "COUNT(*) AS c")
                .ge("created_at", startDt)
                .groupBy("DATE_FORMAT(created_at, '%Y-%m-%d')");
        fillSeries(resourceViews, index, resourceViewMapper.selectMaps(viewQuery));

        QueryWrapper<PlanCheckin> checkinQuery = new QueryWrapper<PlanCheckin>()
                .select("DATE_FORMAT(check_date, '%Y-%m-%d') AS d", "COUNT(*) AS c")
                .ge("check_date", startDate)
                .groupBy("DATE_FORMAT(check_date, '%Y-%m-%d')");
        fillSeries(checkins, index, checkinMapper.selectMaps(checkinQuery));

        List<Map<String, Object>> topResources = new ArrayList<>();
        List<StudyResource> resources = studyResourceMapper.selectList(new LambdaQueryWrapper<StudyResource>()
                .eq(StudyResource::getStatus, "published")
                .orderByDesc(StudyResource::getViewCount)
                .orderByDesc(StudyResource::getId)
                .last("LIMIT 10"));
        for (StudyResource r : resources) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", r.getId());
            item.put("title", r.getTitle());
            item.put("category", r.getCategory());
            item.put("view_count", r.getViewCount() == null ? 0 : r.getViewCount());
            item.put("download_count", r.getDownloadCount() == null ? 0 : r.getDownloadCount());
            topResources.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", dates);
        out.put("dau", dau);
        out.put("messages", messages);
        out.put("tool_calls", toolCalls);
        out.put("resource_views", resourceViews);
        out.put("checkins", checkins);
        out.put("top_resources", topResources);
        return out;
    }

    private static void fillSeries(List<Integer> out, Map<String, Integer> index,
                                   List<Map<String, Object>> rows) {
        if (rows == null) {
            return;
        }
        for (Map<String, Object> row : rows) {
            String key = dayKey(mapVal(row, "d"));
            Integer i = index.get(key);
            if (i != null) {
                out.set(i, intVal(mapVal(row, "c")));
            }
        }
    }

    // ==================== 顶栏消息中心 ====================

    private static String feedbackPreview(String content) {
        String text = String.join(" ", (content == null ? "" : content).trim().split("\\s+"));
        return text.length() <= 80 ? text : text.substring(0, 80) + "…";
    }

    public Map<String, Object> adminMessages() {
        List<PasswordResetRequest> resets = passwordResetMapper.selectList(
                new LambdaQueryWrapper<PasswordResetRequest>()
                        .eq(PasswordResetRequest::getStatus, "PENDING")
                        .orderByDesc(PasswordResetRequest::getCreatedAt)
                        .last("LIMIT " + MAX_ITEMS_PER_KIND));
        long resetTotal = passwordResetMapper.selectCount(new LambdaQueryWrapper<PasswordResetRequest>()
                .eq(PasswordResetRequest::getStatus, "PENDING"));
        Map<Integer, User> applicants = new HashMap<>();
        if (!resets.isEmpty()) {
            Set<Integer> ids = new HashSet<>();
            for (PasswordResetRequest r : resets) {
                ids.add(r.getUserId());
            }
            for (User u : userMapper.selectBatchIds(ids)) {
                applicants.put(u.getId(), u);
            }
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (PasswordResetRequest r : resets) {
            User applicant = applicants.get(r.getUserId());
            boolean isStudent = applicant == null || "STUDENT".equals(applicant.getRole());
            String page = isStudent ? "/admin/students" : "/admin/teachers";
            String pageName = isStudent ? "学生管理" : "教师管理";
            String reason = r.getReason() == null ? "" : r.getReason().trim();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", "password-reset-" + r.getId());
            item.put("kind", "password_reset");
            item.put("level", "important");
            item.put("title", r.getName() + "（" + r.getUsername() + "）申请重置密码");
            item.put("content", (reason.isEmpty() ? "" : reason + " · ")
                    + "联系方式 " + r.getContact() + "，请前往" + pageName + "重置");
            item.put("link", page + "?focus=" + r.getUsername());
            item.put("created_at", iso(r.getCreatedAt()));
            items.add(item);
        }

        List<Feedback> feedbacks = feedbackMapper.selectList(new LambdaQueryWrapper<Feedback>()
                .eq(Feedback::getStatus, "PENDING")
                .orderByDesc(Feedback::getCreatedAt)
                .last("LIMIT " + MAX_ITEMS_PER_KIND));
        long feedbackTotal = feedbackMapper.selectCount(new LambdaQueryWrapper<Feedback>()
                .eq(Feedback::getStatus, "PENDING"));
        Map<Integer, User> submitters = new HashMap<>();
        if (!feedbacks.isEmpty()) {
            Set<Integer> ids = new HashSet<>();
            for (Feedback f : feedbacks) {
                ids.add(f.getUserId());
            }
            for (User u : userMapper.selectBatchIds(ids)) {
                submitters.put(u.getId(), u);
            }
        }
        for (Feedback f : feedbacks) {
            User submitter = submitters.get(f.getUserId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", "feedback-" + f.getId());
            item.put("kind", "feedback");
            item.put("level", "normal");
            item.put("title", "用户反馈：" + f.getTitle());
            item.put("content", (submitter == null ? "匿名用户" : submitter.getName())
                    + "：" + feedbackPreview(f.getContent()));
            item.put("link", "/admin/feedbacks?focus=" + f.getId());
            item.put("created_at", iso(f.getCreatedAt()));
            items.add(item);
        }

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("password_reset", resetTotal);
        counts.put("feedback", feedbackTotal);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("unread", resetTotal + feedbackTotal);
        out.put("counts", counts);
        return out;
    }
}
