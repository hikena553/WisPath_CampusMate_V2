package com.mian02.campus.module.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.content.entity.Feedback;
import com.mian02.campus.module.content.mapper.FeedbackMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 反馈业务（对应 Python app/services/feedback_service.py）。
 *
 * 口径要点：
 * - 库内 type/status 是 MySQL 枚举，存**大写枚举名**（BUG/PENDING），对外输出小写；
 * - created_at 由数据库 now() 产生（本地时区），这里显式写入本地当前时间以对齐；replied_at 用 UTC；
 * - 时间字段输出固定 "yyyy-MM-dd HH:mm:ss" 字符串（Python 侧 _fmt），不是 ISO。
 * 词云接口依赖 jieba 分词，仍留在 Python 侧（见 docs/java/P5进度.md）。
 */
@Service
@RequiredArgsConstructor
public class FeedbackService {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Set<String> TYPES = Set.of("bug", "feature", "complaint", "other");
    private static final Set<String> STATUSES = Set.of("pending", "processing", "resolved", "rejected");
    private static final Set<String> TERMINAL = Set.of("resolved", "rejected");

    private final FeedbackMapper feedbackMapper;
    private final UserMapper userMapper;
    private final NotificationService notificationService;

    /** 提交反馈。type 非法按 other 落库（与 Python 一致）。 */
    @Transactional
    public Map<String, Object> create(long userId, String type, String title, String content, String contact) {
        User user = requireUser(userId);
        if (title == null || content == null) {
            throw BizException.unprocessable("title/content 不能为空");
        }
        Feedback f = new Feedback();
        f.setUserId((int) userId);
        f.setType(TYPES.contains(lower(type)) ? lower(type).toUpperCase(Locale.ROOT) : "OTHER");
        f.setTitle(title);
        f.setContent(content);
        f.setContact(contact);
        f.setStatus("PENDING");
        f.setCreatedAt(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
        feedbackMapper.insert(f);
        return toOut(f, user.getName(), null);
    }

    public List<Map<String, Object>> list(long userId, String status, String type, int page, int pageSize) {
        User user = requireUser(userId);
        checkPage(page, pageSize);
        String statusU = enumFilter(status, STATUSES);
        String typeU = enumFilter(type, TYPES);
        if (statusU == null && status != null && !status.isBlank()) {
            return List.of();
        }
        if (typeU == null && type != null && !type.isBlank()) {
            return List.of();
        }
        QueryWrapper<Feedback> qw = buildQuery(userId, isAdmin(user), statusU, typeU, null);
        qw.orderByDesc("created_at").last("LIMIT " + pageSize + " OFFSET " + ((page - 1) * pageSize));
        return toOutList(feedbackMapper.selectList(qw));
    }

    public Map<String, Object> page(long userId, String status, String type, String q, int page, int pageSize) {
        User user = requireUser(userId);
        checkPage(page, pageSize);
        String statusU = enumFilter(status, STATUSES);
        String typeU = enumFilter(type, TYPES);
        boolean badStatus = statusU == null && status != null && !status.isBlank();
        boolean badType = typeU == null && type != null && !type.isBlank();

        List<Map<String, Object>> items = new ArrayList<>();
        long total = 0;
        if (!badStatus && !badType) {
            QueryWrapper<Feedback> qw = buildQuery(userId, isAdmin(user), statusU, typeU, q);
            total = feedbackMapper.selectCount(qw);
            qw.orderByDesc("created_at").last("LIMIT " + pageSize + " OFFSET " + ((page - 1) * pageSize));
            items = toOutList(feedbackMapper.selectList(qw));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("stats", stats(userId));
        return out;
    }

    public Map<String, Object> stats(long userId) {
        User user = requireUser(userId);
        QueryWrapper<Feedback> qw = new QueryWrapper<>();
        qw.select("status", "COUNT(*) AS cnt");
        if (!isAdmin(user)) {
            qw.eq("user_id", userId);
        }
        qw.groupBy("status");
        Map<String, Object> counts = new LinkedHashMap<>();
        for (String s : List.of("pending", "processing", "resolved", "rejected")) {
            counts.put(s, 0);
        }
        int total = 0;
        for (Map<String, Object> row : feedbackMapper.selectMaps(qw)) {
            Object status = row.get("status");
            Object cnt = row.get("cnt");
            int n = cnt instanceof Number ? ((Number) cnt).intValue() : 0;
            counts.put(lower(String.valueOf(status)), n);
            total += n;
        }
        counts.put("total", total);
        return counts;
    }

    public Map<String, Object> detail(long userId, int feedbackId) {
        User user = requireUser(userId);
        Feedback f = feedbackMapper.selectById(feedbackId);
        if (f == null) {
            throw BizException.notFound("反馈不存在");
        }
        if (!isAdmin(user) && !Integer.valueOf((int) userId).equals(f.getUserId())) {
            throw BizException.forbidden("无权访问");
        }
        return toOut(f);
    }

    /** 待处理 → 处理中（仅管理员）；终态不可再流转。 */
    @Transactional
    public Map<String, Object> markProcessing(long userId, int feedbackId) {
        User admin = requireUser(userId);
        if (!isAdmin(admin)) {
            throw BizException.forbidden("仅管理员可处理");
        }
        Feedback f = feedbackMapper.selectById(feedbackId);
        if (f == null) {
            throw BizException.notFound("反馈不存在");
        }
        String status = lower(f.getStatus());
        if (TERMINAL.contains(status)) {
            throw BizException.badRequest("反馈已办结，不可重复处理");
        }
        if ("pending".equals(status)) {
            f.setStatus("PROCESSING");
            feedbackMapper.updateById(f);
            notificationService.sendNotification(f.getUserId(), "你的反馈已受理",
                    "你提交的反馈「" + f.getTitle() + "」正在处理中，请耐心等待。",
                    "FEEDBACK", "/student/feedback", f.getId(), (int) userId, "NORMAL");
        }
        return toOut(f);
    }

    /** 回复反馈（仅管理员），状态收敛到 resolved/rejected。 */
    @Transactional
    public Map<String, Object> reply(long userId, int feedbackId, String reply, String status) {
        User admin = requireUser(userId);
        if (!isAdmin(admin)) {
            throw BizException.forbidden("仅管理员可回复");
        }
        Feedback f = feedbackMapper.selectById(feedbackId);
        if (f == null) {
            throw BizException.notFound("反馈不存在");
        }
        if (TERMINAL.contains(lower(f.getStatus()))) {
            throw BizException.badRequest("反馈已办结，不可再回复");
        }
        f.setReply(reply);
        f.setStatus(TERMINAL.contains(lower(status)) ? lower(status).toUpperCase(Locale.ROOT) : "RESOLVED");
        f.setRepliedBy((int) userId);
        f.setRepliedAt(LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS));
        feedbackMapper.updateById(f);

        String action = "RESOLVED".equals(f.getStatus()) ? "已回复" : "已处理";
        notificationService.sendNotification(f.getUserId(), "你的反馈" + action,
                "你提交的反馈「" + f.getTitle() + "」已有处理结果，点击查看详情。",
                "FEEDBACK", "/student/feedback", f.getId(), (int) userId, "NORMAL");
        return toOut(f, nameOf(f.getUserId()), admin.getName());
    }

    // ==================== 内部 ====================

    private QueryWrapper<Feedback> buildQuery(long userId, boolean admin, String statusU, String typeU, String q) {
        QueryWrapper<Feedback> qw = new QueryWrapper<>();
        if (!admin) {
            qw.eq("user_id", userId);
        }
        if (statusU != null) {
            qw.eq("status", statusU);
        }
        if (typeU != null) {
            qw.eq("type", typeU);
        }
        String kw = q == null ? "" : q.strip();
        if (!kw.isEmpty()) {
            List<Integer> matchedUsers = userMapper
                    .selectList(new LambdaQueryWrapper<User>().like(User::getName, kw))
                    .stream().map(User::getId).toList();
            qw.and(w -> {
                w.like("title", kw).or().like("content", kw);
                if (!matchedUsers.isEmpty()) {
                    w.or().in("user_id", matchedUsers);
                }
            });
        }
        return qw;
    }

    private List<Map<String, Object>> toOutList(List<Feedback> rows) {
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Feedback f : rows) {
            out.add(toOut(f));
        }
        return out;
    }

    private Map<String, Object> toOut(Feedback f) {
        return toOut(f, nameOf(f.getUserId()), f.getRepliedBy() == null ? null : nameOf(f.getRepliedBy()));
    }

    private Map<String, Object> toOut(Feedback f, String userName, String replierName) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", f.getId());
        m.put("user_id", f.getUserId());
        m.put("user_name", userName);
        m.put("type", lower(f.getType()) == null || lower(f.getType()).isEmpty() ? "other" : lower(f.getType()));
        m.put("title", f.getTitle());
        m.put("content", f.getContent());
        m.put("contact", f.getContact());
        m.put("status", lower(f.getStatus()) == null || lower(f.getStatus()).isEmpty()
                ? "pending" : lower(f.getStatus()));
        m.put("reply", f.getReply());
        m.put("replied_by", f.getRepliedBy());
        m.put("replier_name", replierName);
        m.put("replied_at", f.getRepliedAt() == null ? "" : f.getRepliedAt().format(DT));
        m.put("created_at", f.getCreatedAt() == null ? "" : f.getCreatedAt().format(DT));
        return m;
    }

    private String nameOf(Integer userId) {
        if (userId == null) {
            return null;
        }
        User u = userMapper.selectById(userId);
        return u == null ? null : u.getName();
    }

    private User requireUser(long userId) {
        User user = userMapper.selectById((int) userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return user;
    }

    private static boolean isAdmin(User user) {
        return user.getRole() != null && "ADMIN".equalsIgnoreCase(user.getRole());
    }

    private static void checkPage(int page, int pageSize) {
        if (page < 1 || pageSize < 1 || pageSize > 100) {
            throw BizException.unprocessable("page/page_size 超出范围");
        }
    }

    /** 已知枚举值（大小写不敏感）→ 大写枚举名；未知返回 null。 */
    private static String enumFilter(String value, Set<String> allowed) {
        String low = lower(value);
        if (low == null || low.isEmpty()) {
            return null;
        }
        return allowed.contains(low) ? low.toUpperCase(Locale.ROOT) : null;
    }

    private static String lower(String value) {
        return value == null ? null : value.strip().toLowerCase(Locale.ROOT);
    }
}
