package com.mian02.campus.module.service.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.entity.CareEvent;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.care.mapper.CareEventMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.service.entity.HelpRequest;
import com.mian02.campus.module.service.mapper.HelpRequestMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 学生求助（对应 Python app/api/help_request.py + services/help_request_service.py + care_ai 的分诊部分）。
 *
 * 口径：
 * - `help_requests.created_at / replied_at` 是**本地时间**（Python default=datetime.now）；
 * - `status` 列存枚举名（PENDING/PROCESSING/RESOLVED），出入参小写；
 * - `is_deleted` 列 NOT NULL 且无数据库默认值，插入必须显式写 false；
 * - 时间对外格式是 `%Y-%m-%d %H:%M:%S`（**空格分隔**，与其他模块的 ISO T 不同）。
 */
@Service
@RequiredArgsConstructor
public class HelpRequestService {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Map<String, String> CATEGORY_LABELS = new LinkedHashMap<>();
    private static final List<String> SEVERE_KEYWORDS = List.of(
            "自杀", "自残", "轻生", "想死", "不想活", "活着没意思", "结束生命",
            "撑不下去", "绝望", "割腕", "跳楼", "伤害自己", "吃了药");
    private static final List<String> MODERATE_KEYWORDS = List.of(
            "焦虑", "抑郁", "失眠", "崩溃", "压力很大", "害怕", "孤独",
            "霸凌", "被欺负", "不想上学", "厌学");
    private static final List<String> STATUSES = List.of("pending", "processing", "resolved");
    private static final List<String> REPLY_TARGETS = List.of("processing", "resolved");

    static {
        CATEGORY_LABELS.put("academic", "学业困扰");
        CATEGORY_LABELS.put("life", "生活困难");
        CATEGORY_LABELS.put("mental", "心理情绪");
        CATEGORY_LABELS.put("relation", "人际关系");
        CATEGORY_LABELS.put("other", "其他");
    }

    private final HelpRequestMapper helpRequestMapper;
    private final UserMapper userMapper;
    private final NotificationService notificationService;
    private final CareEventMapper careEventMapper;
    private final AIDialogSummaryMapper aiDialogSummaryMapper;

    public record CreatePayload(String category, String content, Boolean anonymous) {
    }

    public record ReplyPayload(String reply, String status) {
    }

    public User requireCurrentUser(int id) {
        User user = userMapper.selectById(id);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }

    // ==================== 学生端 ====================

    @Transactional
    public Map<String, Object> create(User user, CreatePayload payload) {
        if (payload == null || payload.content() == null || payload.content().isEmpty()
                || payload.content().length() > 1000) {
            throw BizException.unprocessable("content 长度必须在 1..1000 之间");
        }
        HelpRequest record = new HelpRequest();
        record.setStudentId(user.getId());
        record.setCategory(normalizeCategory(payload.category()));
        record.setContent(payload.content());
        record.setAnonymous(Boolean.TRUE.equals(payload.anonymous()));
        record.setStatus("PENDING");
        record.setAiHandled(false);
        record.setIsDeleted(false);
        record.setCreatedAt(LocalDateTime.now());
        helpRequestMapper.insert(record);

        if (user.getTutorId() != null) {
            String label = CATEGORY_LABELS.getOrDefault(record.getCategory(), "其他");
            String prefix = Boolean.TRUE.equals(record.getAnonymous())
                    ? "匿名求助：" : (user.getName() == null ? "" : user.getName()) + "：";
            notificationService.sendNotification(user.getTutorId(), "新的学生求助（" + label + "）",
                    prefix + truncate(payload.content(), 100), NotificationService.TYPE_SYSTEM,
                    "/teacher/care-center?tab=help", record.getId(), null,
                    NotificationService.LEVEL_IMPORTANT);
        }
        HelpRequest fresh = helpRequestMapper.selectById(record.getId());
        return serialize(fresh, user.getName());
    }

    public List<Map<String, Object>> listMine(int studentId) {
        List<HelpRequest> rows = helpRequestMapper.selectList(new LambdaQueryWrapper<HelpRequest>()
                .eq(HelpRequest::getStudentId, studentId)
                .eq(HelpRequest::getIsDeleted, false)
                .orderByDesc(HelpRequest::getCreatedAt)
                .orderByDesc(HelpRequest::getId)
                .last("LIMIT 100"));
        List<Map<String, Object>> out = new ArrayList<>();
        for (HelpRequest r : rows) {
            out.add(serialize(r, nameOf(r.getStudentId())));
        }
        return out;
    }

    // ==================== 辅导员端 ====================

    public Map<String, Object> overview() {
        List<HelpRequest> rows = helpRequestMapper.selectList(new LambdaQueryWrapper<HelpRequest>()
                .select(HelpRequest::getStatus)
                .eq(HelpRequest::getIsDeleted, false));
        int pending = 0;
        int processing = 0;
        int resolved = 0;
        for (HelpRequest r : rows) {
            String key = r.getStatus() == null ? "pending" : r.getStatus().toLowerCase(Locale.ROOT);
            if ("processing".equals(key)) {
                processing++;
            } else if ("resolved".equals(key)) {
                resolved++;
            } else {
                pending++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pending", pending);
        out.put("processing", processing);
        out.put("resolved", resolved);
        out.put("total", rows.size());
        return out;
    }

    public List<Map<String, Object>> listForTeacher(String status) {
        QueryWrapper<HelpRequest> wrapper = new QueryWrapper<HelpRequest>().eq("is_deleted", false);
        if (status != null && STATUSES.contains(status)) {
            wrapper.eq("status", status.toUpperCase(Locale.ROOT));
        }
        // 分诊优先级：severe > moderate > mild > 未分诊，同级按提交时间倒序
        wrapper.last("ORDER BY CASE WHEN ai_level = 'severe' THEN 0 WHEN ai_level = 'moderate' THEN 1 "
                + "WHEN ai_level = 'mild' THEN 2 ELSE 3 END, created_at DESC, id DESC LIMIT 200");
        List<Map<String, Object>> out = new ArrayList<>();
        for (HelpRequest r : helpRequestMapper.selectList(wrapper)) {
            out.add(serialize(r, Boolean.TRUE.equals(r.getAnonymous()) ? "" : nameOf(r.getStudentId())));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> reply(int requestId, ReplyPayload payload, User user) {
        if (payload == null || payload.reply() == null || payload.reply().isEmpty()
                || payload.reply().length() > 1000) {
            throw BizException.unprocessable("reply 长度必须在 1..1000 之间");
        }
        HelpRequest record = helpRequestMapper.selectById(requestId);
        if (record == null || Boolean.TRUE.equals(record.getIsDeleted())) {
            throw BizException.notFound("求助不存在");
        }
        String target = payload.status() == null ? "resolved" : payload.status();
        record.setReply(payload.reply());
        record.setStatus(REPLY_TARGETS.contains(target) ? target.toUpperCase(Locale.ROOT) : "RESOLVED");
        record.setTeacherId(user.getId());
        record.setRepliedAt(LocalDateTime.now());
        helpRequestMapper.updateById(record);

        notificationService.sendNotification(record.getStudentId(), "辅导员回复了你的求助",
                truncate(payload.reply().isEmpty() ? "你的求助已被受理，请查看回复" : payload.reply(), 120),
                NotificationService.TYPE_SYSTEM, "/student/emotion", record.getId(), null, null);

        HelpRequest fresh = helpRequestMapper.selectById(requestId);
        return serialize(fresh, Boolean.TRUE.equals(fresh.getAnonymous()) ? "" : nameOf(fresh.getStudentId()));
    }

    /**
     * AI 分诊：轻度自动回复办结；中/重度转人工并留痕（高危同时落危机预警 + 关怀台账）。
     * 纯本地关键词规则，不依赖外部模型（与 Python care_ai 一致）。
     */
    @Transactional
    public Map<String, Object> aiHandle(int requestId, User user) {
        HelpRequest record = helpRequestMapper.selectById(requestId);
        if (record == null || Boolean.TRUE.equals(record.getIsDeleted())) {
            throw BizException.notFound("求助不存在");
        }
        if ("RESOLVED".equals(record.getStatus())) {
            throw BizException.badRequest("该求助已处理");
        }
        boolean alreadyTriaged = record.getAiLevel() != null && "PROCESSING".equals(record.getStatus());

        Map<String, Object> out = new LinkedHashMap<>();
        if (alreadyTriaged) {
            out.put("ai_level", record.getAiLevel());
            out.put("ai_reason", record.getAiReason());
            out.put("required_human", "moderate".equals(record.getAiLevel()) || "severe".equals(record.getAiLevel()));
            out.put("reply", record.getReply());
            HelpRequest fresh = helpRequestMapper.selectById(requestId);
            out.put("request", serialize(fresh, Boolean.TRUE.equals(fresh.getAnonymous()) ? "" : nameOf(fresh.getStudentId())));
            return out;
        }

        String category = record.getCategory() == null ? "other" : record.getCategory();
        String content = record.getContent() == null ? "" : record.getContent();
        String[] triage = triage(category, content);
        String level = triage[0];
        String reason = triage[1];
        String replyText = replyText(level, category, content);

        record.setAiLevel(level);
        record.setAiReason(reason);
        record.setAiHandled("mild".equals(level));
        record.setTeacherId(user.getId());
        record.setRepliedAt(LocalDateTime.now());
        record.setReply(replyText);
        record.setStatus("mild".equals(level) ? "RESOLVED" : "PROCESSING");
        helpRequestMapper.updateById(record);

        if ("severe".equals(level)) {
            AIDialogSummary summary = new AIDialogSummary();
            summary.setStudentId(record.getStudentId());
            summary.setSummary("学生求助升级：" + truncate(content, 120));
            summary.setLevel("SEVERE");
            String matched = String.join(",", SEVERE_KEYWORDS.stream().filter(content::contains).toList());
            summary.setKeywordsMatched(matched.isEmpty() ? null : matched);
            summary.setTriageStatus("alert");
            summary.setJudgeReason("help_request_ai");
            summary.setResolved(false);
            aiDialogSummaryMapper.insert(summary);

            CareEvent event = new CareEvent();
            event.setTeacherId(user.getId());
            event.setStudentId(record.getStudentId());
            event.setEventType("OTHER");
            event.setCareMethod("危机转介");
            event.setEventDate(LocalDate.now());
            event.setTitle("AI 求助分诊：高危转人工 · " + reason);
            event.setNote(truncate(content, 300));
            event.setStatus("PENDING");
            event.setAutoGenerated(false);
            event.setCreatedAt(LocalDateTime.now());
            careEventMapper.insert(event);
        }

        String title = "mild".equals(level) ? "AI 关怀助手回复了你的求助" : "你的求助已转人工处理";
        notificationService.sendNotification(record.getStudentId(), title, truncate(replyText, 160),
                NotificationService.TYPE_SYSTEM, "/student/emotion", record.getId(), null, null);

        HelpRequest fresh = helpRequestMapper.selectById(requestId);
        out.put("ai_level", level);
        out.put("ai_reason", reason);
        out.put("required_human", "moderate".equals(level) || "severe".equals(level));
        out.put("reply", replyText);
        out.put("request", serialize(fresh, Boolean.TRUE.equals(fresh.getAnonymous()) ? "" : nameOf(fresh.getStudentId())));
        return out;
    }

    // ==================== 分诊规则 ====================

    private static String[] triage(String category, String content) {
        List<String> severeHits = SEVERE_KEYWORDS.stream().filter(content::contains).toList();
        if (!severeHits.isEmpty()) {
            return new String[]{"severe", "命中高危关键词：" + String.join("、", severeHits.subList(0, Math.min(3, severeHits.size())))};
        }
        if ("mental".equals(category)) {
            return new String[]{"moderate", "心理情绪类求助，需要人工关注"};
        }
        List<String> moderateHits = MODERATE_KEYWORDS.stream().filter(content::contains).toList();
        if (!moderateHits.isEmpty()) {
            return new String[]{"moderate", "命中关注关键词：" + String.join("、", moderateHits.subList(0, Math.min(3, moderateHits.size())))};
        }
        return new String[]{"mild", "一般学业/生活/关系类求助，可由 AI 先回复"};
    }

    private static String replyText(String level, String category, String content) {
        if ("severe".equals(level)) {
            return "已收到你的求助。请先确保自己处在安全环境，尽量联系身边信任的人陪伴你；"
                    + "管理员会立即介入。如果你有伤害自己的念头，请马上拨打 120 / 110 或当地心理援助热线。";
        }
        if ("moderate".equals(level)) {
            return "已收到你的求助，AI 已标记为需要人工关注，管理员会尽快联系你。"
                    + "在等待期间，可以先把最困扰你的一件事写下来，或先做一次深呼吸让自己缓一缓。";
        }
        String tip;
        if ("academic".equals(category)) {
            tip = "可以先梳理具体卡点，把任务拆成更小的步骤，先完成最容易开始的一步。";
        } else if ("life".equals(category)) {
            tip = "可以先整理具体困难与需要的支持，管理员会协助对接学校帮扶渠道。";
        } else if ("relation".equals(category)) {
            tip = "先照顾好自己的感受，必要时和信任的同学、老师聊聊，不必一个人扛着。";
        } else {
            tip = "可以把具体情况再补充一些，方便管理员更准确地帮助你。";
        }
        return "你好，我是 AI 关怀助手。已收到你的求助。" + tip + "如果情况持续或加重，可以继续在这里留言。";
    }

    // ==================== 序列化与工具 ====================

    private Map<String, Object> serialize(HelpRequest r, String studentName) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", r.getId());
        out.put("student_id", r.getStudentId());
        out.put("student_name", studentName == null ? "" : studentName);
        out.put("anonymous", Boolean.TRUE.equals(r.getAnonymous()));
        out.put("category", r.getCategory() == null ? "other" : r.getCategory());
        out.put("content", r.getContent());
        out.put("status", r.getStatus() == null ? "pending" : r.getStatus().toLowerCase(Locale.ROOT));
        out.put("teacher_id", r.getTeacherId());
        out.put("teacher_name", nameOf(r.getTeacherId()));
        out.put("reply", r.getReply());
        out.put("replied_at", fmt(r.getRepliedAt()));
        out.put("ai_level", r.getAiLevel());
        out.put("ai_reason", r.getAiReason());
        out.put("ai_handled", Boolean.TRUE.equals(r.getAiHandled()));
        out.put("created_at", fmt(r.getCreatedAt()));
        return out;
    }

    private String nameOf(Integer userId) {
        if (userId == null) {
            return "";
        }
        User user = userMapper.selectById(userId);
        return user == null || user.getName() == null ? "" : user.getName();
    }

    private static String fmt(LocalDateTime value) {
        return value == null ? "" : value.format(DT);
    }

    private static String normalizeCategory(String category) {
        return category != null && CATEGORY_LABELS.containsKey(category) ? category : "other";
    }

    private static String truncate(String text, int limit) {
        return text.length() <= limit ? text : text.substring(0, limit);
    }
}
