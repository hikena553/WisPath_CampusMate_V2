package com.mian02.campus.module.growth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.growth.entity.Certificate;
import com.mian02.campus.module.growth.mapper.CertificateMapper;
import com.mian02.campus.module.care.entity.PraiseRecord;
import com.mian02.campus.module.care.mapper.PraiseRecordMapper;
import com.mian02.campus.module.community.entity.CommunityPost;
import com.mian02.campus.module.community.entity.Follow;
import com.mian02.campus.module.community.mapper.CommunityPostMapper;
import com.mian02.campus.module.community.mapper.FollowMapper;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.entity.StudentProject;
import com.mian02.campus.module.growth.entity.UserBadge;
import com.mian02.campus.module.growth.mapper.GrowthRecordMapper;
import com.mian02.campus.module.growth.mapper.StudentProjectMapper;
import com.mian02.campus.module.growth.mapper.UserBadgeMapper;
import com.mian02.campus.module.message.entity.GroupMember;
import com.mian02.campus.module.message.entity.GroupMessage;
import com.mian02.campus.module.message.entity.Message;
import com.mian02.campus.module.message.mapper.GroupMemberMapper;
import com.mian02.campus.module.message.mapper.GroupMessageMapper;
import com.mian02.campus.module.message.mapper.MessageMapper;
import com.mian02.campus.module.plan.entity.DailyAchievement;
import com.mian02.campus.module.plan.entity.LearningEvent;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.mapper.DailyAchievementMapper;
import com.mian02.campus.module.plan.mapper.LearningEventMapper;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.plan.service.PlanStreakService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 勋章与等级体系（复刻 Python app/services/badge_service.py）：
 * - 勋章目录代码常量；数据库只持久化「谁获得哪枚勋章」（user_badges）
 * - 成长值来自真实使用数据（消息/群聊/学情事件/成长记录/打卡等），实时换算等级
 * - 默认徽章 bronze_base 注册即得（不落库、不播放动画）
 * 教师端已下线：教师专属勋章保留在目录中但不会发给当前角色（admin 仅 common）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BadgeService {

    public record BadgeDef(String code, String name, String desc, String icon, String tier, String category,
                           String audience, String metric, int threshold, String targetLabel, boolean defaultBadge) {
    }

    private static final List<BadgeDef> CATALOG = List.of(
            def("bronze_base", "青铜徽章", "基础徽章，注册即得，见证你的校园智能之旅", "🥉", "bronze", "基础", "common", "activity", 0, "注册即得", true),
            def("hello", "初来报到", "完成首次使用，开启校园智能之旅", "🖐", "bronze", "陪伴", "common", "activity", 1, "使用 1 次功能", false),
            def("chatter", "小有名气", "累计发送 50 条消息", "💬", "bronze", "互动", "common", "messages", 50, "发送 50 条消息", false),
            def("orator", "妙语连珠", "累计发送 300 条消息", "🗣", "gold", "互动", "common", "messages", 300, "发送 300 条消息", false),
            def("connector", "广结善缘", "与 10 位不同的人聊过天", "🤝", "silver", "互动", "common", "contacts", 10, "聊过 10 位联系人", false),
            def("team", "群英荟萃", "加入至少 3 个群聊", "👥", "bronze", "互动", "common", "groups", 3, "加入 3 个群聊", false),
            def("explorer", "功能探索者", "在 20 次功能使用中留下足迹", "🧭", "silver", "探索", "common", "activity", 20, "使用功能 20 次", false),
            def("loyal", "长情陪伴", "与平台相伴 30 天", "📅", "gold", "陪伴", "common", "active_days", 30, "相伴 30 天", false),
            def("sprout", "成长新芽", "写下第一条成长记录", "🌱", "bronze", "成长", "student", "growth_records", 1, "1 条成长记录", false),
            def("skill", "技能收藏家", "点亮 5 个技能标签", "🧩", "silver", "成长", "student", "skills", 5, "5 个技能标签", false),
            def("maker", "项目达人", "沉淀 3 段项目经历", "🚀", "silver", "成长", "student", "projects", 3, "3 段项目经历", false),
            def("planner", "计划执行者", "完成 10 次计划打卡", "✅", "silver", "学习", "student", "plan_checkins", 10, "10 次计划打卡", false),
            def("daily_achiever", "今日达标", "首次在今日工作台达成当日目标（综合得分≥60）", "🏆", "bronze", "学习", "student", "achievement_days", 1, "达标 1 天", false),
            def("daily_achiever7", "日日达标", "累计 7 天达成当日目标", "👑", "gold", "学习", "student", "achievement_days", 7, "达标 7 天", false),
            def("streak7", "七日不辍", "连续打卡 7 天", "🔥", "silver", "学习", "student", "streak_best", 7, "连续 7 天", false),
            def("streak30", "月度恒心", "连续打卡 30 天", "🗓️", "diamond", "学习", "student", "streak_best", 30, "连续 30 天", false),
            def("scholar", "荣誉之星", "收获 1 项证书或荣誉", "🏅", "gold", "荣誉", "student", "certificates", 1, "1 项证书/荣誉", false),
            def("voice", "社区发声", "在社区发布 3 条动态", "📣", "bronze", "互动", "student", "posts", 3, "发布 3 条动态", false),
            def("appreciated", "备受认可", "获得老师 3 次表扬", "👏", "gold", "荣誉", "student", "praises_received", 3, "获得 3 次表扬", false),
            def("first_care", "初见关怀", "完成第一条关怀记录", "🫶", "bronze", "育人", "teacher", "care_records", 1, "1 条关怀记录", false),
            def("home_visit", "走进家门", "完成 3 次家访", "🏠", "silver", "育人", "teacher", "home_visits", 3, "3 次家访", false),
            def("praiser", "及时表扬", "送出 5 次正向激励", "🌻", "silver", "育人", "teacher", "praises_given", 5, "5 次表扬", false),
            def("bridge", "家校连心", "完成 10 条家校沟通留痕", "📞", "gold", "育人", "teacher", "guardian_logs", 10, "10 条家校留痕", false),
            def("executor", "雷厉风行", "办结 20 条待办任务", "⚡", "gold", "工作", "teacher", "tasks_done", 20, "办结 20 条任务", false),
            def("showcase", "育人沉淀", "在育人档案积累 5 条成果", "📚", "silver", "工作", "teacher", "portfolio_items", 5, "5 条档案成果", false),
            def("mentor", "桃李满园", "名下关注 10 位学生", "🎓", "diamond", "育人", "teacher", "students", 10, "名下 10 位学生", false),
            def("class_present", "课堂常客", "完成 20 次课堂点名", "📋", "bronze", "教学", "teacher", "attendance_sessions", 20, "20 次点名", false),
            def("homework_flow", "全程跟进", "布置并批改 10 份作业", "📝", "silver", "教学", "teacher", "homework_graded", 10, "批改 10 份作业", false),
            def("grade_insight", "学情洞察", "完成 5 门课的成绩分析", "📊", "gold", "教学", "teacher", "grade_courses", 5, "5 门课成绩分析", false)
    );

    private static final int[][] STUDENT_LEVELS = {{0, 0}, {60, 0}, {180, 0}, {400, 0}, {800, 0}, {1500, 0}};
    private static final String[][] STUDENT_LEVEL_META = {
            {"新芽", "刚刚开启校园智能之旅"}, {"幼苗", "已熟悉基础功能"}, {"青苗", "稳定的日常使用者"},
            {"繁花", "高频使用者，活跃于多个模块"}, {"硕果", "深度使用者，校园达人"}, {"领航", "资深领航者，平台典范用户"}
    };

    private static final Map<String, Integer> POINT_WEIGHTS = Map.ofEntries(
            Map.entry("messages", 1), Map.entry("group_messages", 1), Map.entry("contacts", 6),
            Map.entry("groups", 6), Map.entry("events", 4), Map.entry("active_days", 2),
            Map.entry("growth_records", 10), Map.entry("projects", 15), Map.entry("skills", 6),
            Map.entry("posts", 8), Map.entry("plan_checkins", 6), Map.entry("certificates", 20), Map.entry("achievement_days", 8),
            Map.entry("praises_received", 12), Map.entry("care_records", 12), Map.entry("home_visits", 15),
            Map.entry("praises_given", 6), Map.entry("guardian_logs", 6), Map.entry("tasks_done", 4),
            Map.entry("portfolio_items", 12), Map.entry("students", 5), Map.entry("attendance_sessions", 2),
            Map.entry("homework_graded", 3), Map.entry("grade_courses", 8));

    private final UserBadgeMapper badgeMapper;
    private final UserMapper userMapper;
    private final MessageMapper messageMapper;
    private final GroupMessageMapper groupMessageMapper;
    private final GroupMemberMapper groupMemberMapper;
    private final LearningEventMapper learningEventMapper;
    private final GrowthRecordMapper growthRecordMapper;
    private final StudentProjectMapper projectMapper;
    private final CommunityPostMapper postMapper;
    private final PlanCheckinMapper planCheckinMapper;
    private final DailyAchievementMapper achievementMapper;
    private final CertificateMapper certificateMapper;
    private final PraiseRecordMapper praiseMapper;
    private final FollowMapper followMapper;
    private final PlanStreakService streakService;
    private final ObjectMapper objectMapper;

    private static BadgeDef def(String code, String name, String desc, String icon, String tier, String category,
                                String audience, String metric, int threshold, String targetLabel, boolean defaultBadge) {
        return new BadgeDef(code, name, desc, icon, tier, category, audience, metric, threshold, targetLabel, defaultBadge);
    }

    // ==================== 度量 / 等级 ====================

    public Map<String, Integer> collectMetrics(User user) {
        int uid = user.getId();
        Map<String, Integer> m = new LinkedHashMap<>();
        int messages = count(messageMapper, new LambdaQueryWrapper<Message>().eq(Message::getSenderId, uid));
        int groupMessages = count(groupMessageMapper, new LambdaQueryWrapper<GroupMessage>().eq(GroupMessage::getSenderId, uid));
        int groups = count(groupMemberMapper, new LambdaQueryWrapper<GroupMember>().eq(GroupMember::getUserId, uid));
        int events = count(learningEventMapper, new LambdaQueryWrapper<LearningEvent>().eq(LearningEvent::getActorId, uid));
        m.put("messages", messages);
        m.put("group_messages", groupMessages);
        m.put("groups", groups);
        m.put("events", events);
        // 联系人：单向聊过的人（发+收）去重
        Set<Integer> peers = new HashSet<>();
        for (Message msg : messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .select(Message::getReceiverId).eq(Message::getSenderId, uid))) {
            if (msg.getReceiverId() != null) {
                peers.add(msg.getReceiverId());
            }
        }
        for (Message msg : messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .select(Message::getSenderId).eq(Message::getReceiverId, uid))) {
            if (msg.getSenderId() != null) {
                peers.add(msg.getSenderId());
            }
        }
        m.put("contacts", peers.size());
        m.put("activity", messages + groupMessages + events);

        LocalDateTime firstEvent = minTime(learningEventMapper, "occurred_at", "actor_id", uid);
        LocalDateTime firstMessage = minTime(messageMapper, "created_at", "sender_id", uid);
        LocalDateTime earliest = null;
        if (firstEvent != null) {
            earliest = firstEvent;
        }
        if (firstMessage != null && (earliest == null || firstMessage.isBefore(earliest))) {
            earliest = firstMessage;
        }
        if (earliest != null) {
            m.put("active_days", Math.max((int) java.time.Duration.between(earliest, LocalDateTime.now()).toDays() + 1, 1));
        } else {
            m.put("active_days", 0);
        }

        if ("STUDENT".equalsIgnoreCase(user.getRole())) {
            m.put("growth_records", count(growthRecordMapper, new LambdaQueryWrapper<GrowthRecord>().eq(GrowthRecord::getStudentId, uid)));
            m.put("projects", count(projectMapper, new LambdaQueryWrapper<StudentProject>().eq(StudentProject::getStudentId, uid)));
            m.put("skills", skillsCount(user));
            m.put("posts", count(postMapper, new LambdaQueryWrapper<CommunityPost>().eq(CommunityPost::getStudentId, uid)));
            m.put("plan_checkins", count(planCheckinMapper, new LambdaQueryWrapper<PlanCheckin>().eq(PlanCheckin::getStudentId, uid)));
            m.put("achievement_days", count(achievementMapper, new LambdaQueryWrapper<DailyAchievement>()
                    .eq(DailyAchievement::getUserId, uid).eq(DailyAchievement::getStatus, "achieved")));
            Object longest = streakService.computeStreak(uid).get("longest");
            m.put("streak_best", longest instanceof Number n ? n.intValue() : 0);
            m.put("certificates", count(certificateMapper, new LambdaQueryWrapper<Certificate>().eq(Certificate::getStudentId, uid)));
            m.put("praises_received", count(praiseMapper, new LambdaQueryWrapper<PraiseRecord>()
                    .eq(PraiseRecord::getStudentId, uid).eq(PraiseRecord::getIsDeleted, false)));
        }
        return m;
    }

    private <T> int count(com.baomidou.mybatisplus.core.mapper.BaseMapper<T> mapper, LambdaQueryWrapper<T> q) {
        Long c = mapper.selectCount(q);
        return c == null ? 0 : c.intValue();
    }

    private LocalDateTime minTime(com.baomidou.mybatisplus.core.mapper.BaseMapper<?> mapper, String column, String whereCol, int uid) {
        QueryWrapper<Object> qw = new QueryWrapper<>();
        qw.select("MIN(" + column + ") AS m").eq(whereCol, uid);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = ((com.baomidou.mybatisplus.core.mapper.BaseMapper<Object>) mapper).selectMaps(qw);
        if (rows.isEmpty() || rows.get(0) == null) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        Object v = row.containsKey("m") ? row.get("m") : row.values().stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
        return toDateTime(v);
    }

    private static LocalDateTime toDateTime(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof LocalDateTime dt) {
            return dt;
        }
        if (v instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime();
        }
        try {
            return LocalDateTime.parse(String.valueOf(v).replace(' ', 'T'));
        } catch (Exception e) {
            return null;
        }
    }

    private int skillsCount(User user) {
        if (user.getSkillsJson() == null || user.getSkillsJson().isBlank()) {
            return 0;
        }
        try {
            Map<?, ?> raw = objectMapper.readValue(user.getSkillsJson(), Map.class);
            Object skills = raw.get("skills");
            return skills instanceof List<?> list ? list.size() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public int computePoints(Map<String, Integer> metrics) {
        int total = 0;
        for (Map.Entry<String, Integer> e : metrics.entrySet()) {
            total += POINT_WEIGHTS.getOrDefault(e.getKey(), 0) * e.getValue();
        }
        return total;
    }

    public Map<String, Object> buildLevel(int points) {
        int idx = 0;
        for (int i = 0; i < STUDENT_LEVELS.length; i++) {
            if (points >= STUDENT_LEVELS[i][0]) {
                idx = i;
            }
        }
        int floor = STUDENT_LEVELS[idx][0];
        Integer next = idx + 1 < STUDENT_LEVELS.length ? STUDENT_LEVELS[idx + 1][0] : null;
        int progress;
        if (next == null) {
            progress = 100;
        } else {
            int span = next - floor;
            progress = span > 0 ? (int) (Math.min(Math.max((points - floor) / (double) span, 0), 1) * 100) : 100;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("level", idx + 1);
        m.put("name", STUDENT_LEVEL_META[idx][0]);
        m.put("desc", STUDENT_LEVEL_META[idx][1]);
        m.put("points", points);
        m.put("next_points", next);
        m.put("progress", progress);
        return m;
    }

    // ==================== 勋章墙 / 结算 ====================

    private List<BadgeDef> catalogFor(User user) {
        String audience = "STUDENT".equalsIgnoreCase(user.getRole()) ? "student" : null;
        List<BadgeDef> out = new ArrayList<>();
        for (BadgeDef d : CATALOG) {
            if ("common".equals(d.audience()) || (audience != null && d.audience().equals(audience))) {
                out.add(d);
            }
        }
        return out;
    }

    private Map<String, UserBadge> earnedMap(int userId) {
        Map<String, UserBadge> out = new HashMap<>();
        for (UserBadge b : badgeMapper.selectList(new LambdaQueryWrapper<UserBadge>().eq(UserBadge::getUserId, userId))) {
            out.put(b.getBadgeCode(), b);
        }
        return out;
    }

    private Map<String, Object> badgeItem(BadgeDef d, boolean earned, LocalDateTime awardedAt, int progress) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", d.code());
        m.put("name", d.name());
        m.put("desc", d.desc());
        m.put("icon", d.icon());
        m.put("tier", d.tier());
        m.put("category", d.category());
        m.put("earned", earned);
        m.put("awarded_at", awardedAt);
        m.put("progress", progress);
        m.put("target_label", d.targetLabel());
        return m;
    }

    public Map<String, Object> buildWall(User user) {
        Map<String, Integer> metrics = collectMetrics(user);
        Map<String, UserBadge> owned = earnedMap(user.getId());
        List<Map<String, Object>> earned = new ArrayList<>();
        List<Map<String, Object>> locked = new ArrayList<>();
        for (BadgeDef d : catalogFor(user)) {
            UserBadge row = owned.get(d.code());
            if (row != null || d.defaultBadge()) {
                earned.add(badgeItem(d, true, row == null ? null : row.getAwardedAt(), 100));
                continue;
            }
            int current = metrics.getOrDefault(d.metric(), 0);
            int threshold = d.threshold() == 0 ? 1 : d.threshold();
            int pct = (int) (Math.min(current / (double) threshold, 1) * 100);
            locked.add(badgeItem(d, false, null, pct));
        }
        earned.sort((a, b) -> {
            String sa = a.get("awarded_at") == null ? "" : a.get("awarded_at").toString();
            String sb = b.get("awarded_at") == null ? "" : b.get("awarded_at").toString();
            if (sa.length() > 19) sa = sa.substring(0, 19);
            if (sb.length() > 19) sb = sb.substring(0, 19);
            return sa.compareTo(sb);
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("level", buildLevel(computePoints(metrics)));
        out.put("earned", earned);
        out.put("locked", locked);
        out.put("earned_count", earned.size());
        out.put("total_count", earned.size() + locked.size());
        return out;
    }

    public List<Map<String, Object>> evaluateAndAward(User user) {
        Map<String, Integer> metrics = collectMetrics(user);
        Map<String, UserBadge> owned = earnedMap(user.getId());
        List<Map<String, Object>> newItems = new ArrayList<>();
        for (BadgeDef d : catalogFor(user)) {
            if (d.defaultBadge() || owned.containsKey(d.code())) {
                continue;
            }
            if (metrics.getOrDefault(d.metric(), 0) >= d.threshold()) {
                UserBadge row = new UserBadge();
                row.setUserId(user.getId());
                row.setBadgeCode(d.code());
                row.setAwardedAt(LocalDateTime.now(ZoneOffset.UTC));
                row.setSeen(false);
                try {
                    badgeMapper.insert(row);
                    newItems.add(badgeItem(d, true, row.getAwardedAt(), 0));
                } catch (DuplicateKeyException ignored) {
                    // 并发结算：另一路已发放，按已获得处理
                }
            }
        }
        return newItems;
    }

    public List<Map<String, Object>> pendingBadges(User user) {
        Map<String, BadgeDef> defs = new HashMap<>();
        for (BadgeDef d : catalogFor(user)) {
            defs.put(d.code(), d);
        }
        List<UserBadge> rows = badgeMapper.selectList(new LambdaQueryWrapper<UserBadge>()
                .eq(UserBadge::getUserId, user.getId()).eq(UserBadge::getSeen, false)
                .orderByAsc(UserBadge::getAwardedAt));
        List<Map<String, Object>> out = new ArrayList<>();
        for (UserBadge r : rows) {
            BadgeDef d = defs.get(r.getBadgeCode());
            if (d != null) {
                out.add(badgeItem(d, true, r.getAwardedAt(), 100));
            }
        }
        return out;
    }

    public int markAllSeen(User user) {
        return badgeMapper.update(null, new LambdaUpdateWrapper<UserBadge>()
                .eq(UserBadge::getUserId, user.getId()).eq(UserBadge::getSeen, false)
                .set(UserBadge::getSeen, true));
    }

    public String updateSignature(long userId, String signature) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        String value = signature == null ? "" : signature.trim();
        if (value.length() > 60) {
            value = value.substring(0, 60);
        }
        user.setSignature(value.isEmpty() ? null : value);
        userMapper.updateById(user);
        return user.getSignature() == null ? "" : user.getSignature();
    }

    // ==================== 个人主页聚合 ====================

    public Map<String, Object> buildHomepage(User viewer, User target) {
        Map<String, Integer> metrics = collectMetrics(target);
        Map<String, Object> wall = buildWall(target);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> earned = (List<Map<String, Object>>) wall.get("earned");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> locked = (List<Map<String, Object>>) wall.get("locked");
        List<Map<String, Object>> badges = new ArrayList<>(earned);
        badges.addAll(locked);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", target.getId());
        out.put("name", target.getName());
        out.put("role", target.getRole() == null ? null : target.getRole().toLowerCase(Locale.ROOT));
        out.put("username", target.getUsername());
        out.put("avatar", target.getAvatar());
        out.put("signature", target.getSignature());
        out.put("college", target.getCollege());
        out.put("class_name", target.getClassName());
        out.put("title", target.getTitle());
        out.put("department", target.getDepartment());
        out.put("level", wall.get("level"));
        out.put("badges", badges);
        out.put("earned_count", wall.get("earned_count"));
        out.put("total_count", wall.get("total_count"));
        out.put("stats", statsFor(target, metrics));
        out.put("highlights", highlights(target));
        out.put("mutual", mutual(viewer, target));
        return out;
    }

    private List<Map<String, Object>> statsFor(User user, Map<String, Integer> metrics) {
        List<Map<String, Object>> base = new ArrayList<>();
        base.add(stat("messages", "消息", metrics.getOrDefault("messages", 0), "💬"));
        base.add(stat("contacts", "好友", metrics.getOrDefault("contacts", 0), "🤝"));
        base.add(stat("groups", "群聊", metrics.getOrDefault("groups", 0), "👥"));
        if ("STUDENT".equalsIgnoreCase(user.getRole())) {
            List<Map<String, Object>> out = new ArrayList<>();
            out.add(stat("growth_records", "成长记录", metrics.getOrDefault("growth_records", 0), "🌱"));
            out.add(stat("projects", "项目经历", metrics.getOrDefault("projects", 0), "🚀"));
            out.add(stat("plan_checkins", "计划打卡", metrics.getOrDefault("plan_checkins", 0), "✅"));
            out.add(stat("streak_best", "最长连续", metrics.getOrDefault("streak_best", 0), "🔥"));
            out.addAll(base);
            return out;
        }
        return base;
    }

    private static Map<String, Object> stat(String key, String label, int value, String icon) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("value", value);
        m.put("icon", icon);
        return m;
    }

    private List<Map<String, Object>> highlights(User user) {
        List<Map<String, Object>> items = new ArrayList<>();
        if ("STUDENT".equalsIgnoreCase(user.getRole())) {
            for (GrowthRecord r : growthRecordMapper.selectList(new LambdaQueryWrapper<GrowthRecord>()
                    .eq(GrowthRecord::getStudentId, user.getId()).orderByDesc(GrowthRecord::getDate).last("LIMIT 3"))) {
                items.add(highlight(r.getTitle(), "成长记录", String.valueOf(r.getDate()), "🌱"));
            }
            for (StudentProject r : projectMapper.selectList(new LambdaQueryWrapper<StudentProject>()
                    .eq(StudentProject::getStudentId, user.getId()).orderByDesc(StudentProject::getStartDate).last("LIMIT 2"))) {
                String subtitle = r.getMyRole() == null || r.getMyRole().isEmpty() ? "项目经历" : r.getMyRole();
                items.add(highlight(r.getProjectName(), subtitle, String.valueOf(r.getStartDate()), "🚀"));
            }
            for (PraiseRecord r : praiseMapper.selectList(new LambdaQueryWrapper<PraiseRecord>()
                    .eq(PraiseRecord::getStudentId, user.getId()).eq(PraiseRecord::getIsDeleted, false)
                    .orderByDesc(PraiseRecord::getCreatedAt).last("LIMIT 2"))) {
                String badgeName = r.getBadgeName() == null || r.getBadgeName().isEmpty() ? "表扬" : r.getBadgeName();
                LocalDate date = r.getOccurredOn() != null ? r.getOccurredOn()
                        : (r.getCreatedAt() == null ? null : r.getCreatedAt().toLocalDate());
                items.add(highlight(r.getReason(), "老师给予的" + badgeName, String.valueOf(date), "👏"));
            }
        }
        items.sort((a, b) -> String.valueOf(b.get("date")).compareTo(String.valueOf(a.get("date"))));
        return items.size() > 5 ? items.subList(0, 5) : items;
    }

    private static Map<String, Object> highlight(String title, String subtitle, String date, String icon) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", title);
        m.put("subtitle", subtitle);
        m.put("date", date);
        m.put("icon", icon);
        return m;
    }

    private Map<String, Object> mutual(User viewer, User target) {
        int commonGroups = 0;
        boolean hasConversation = false;
        boolean following = false;
        boolean follower = false;
        if (viewer.getId().intValue() != target.getId().intValue()) {
            Set<Integer> mine = new HashSet<>();
            for (GroupMember gm : groupMemberMapper.selectList(new LambdaQueryWrapper<GroupMember>()
                    .select(GroupMember::getGroupId).eq(GroupMember::getUserId, viewer.getId()))) {
                if (gm.getGroupId() != null) mine.add(gm.getGroupId());
            }
            Set<Integer> theirs = new HashSet<>();
            for (GroupMember gm : groupMemberMapper.selectList(new LambdaQueryWrapper<GroupMember>()
                    .select(GroupMember::getGroupId).eq(GroupMember::getUserId, target.getId()))) {
                if (gm.getGroupId() != null) theirs.add(gm.getGroupId());
            }
            mine.retainAll(theirs);
            commonGroups = mine.size();
            hasConversation = messageMapper.selectCount(new LambdaQueryWrapper<Message>()
                    .and(w -> w.and(x -> x.eq(Message::getSenderId, viewer.getId()).eq(Message::getReceiverId, target.getId()))
                            .or(x -> x.eq(Message::getSenderId, target.getId()).eq(Message::getReceiverId, viewer.getId())))) > 0;
            following = isFollowing(viewer.getId(), target.getId());
            follower = isFollowing(target.getId(), viewer.getId());
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("same_college", viewer.getCollege() != null && !viewer.getCollege().isEmpty()
                && viewer.getCollege().equals(target.getCollege()));
        m.put("common_groups", commonGroups);
        m.put("is_my_tutor", target.getId().equals(viewer.getTutorId()));
        m.put("is_my_student", viewer.getId().equals(target.getTutorId()));
        m.put("has_conversation", hasConversation);
        m.put("is_following", following);
        m.put("is_follower", follower);
        return m;
    }

    private boolean isFollowing(int followerId, int targetId) {
        return followMapper.selectCount(new LambdaQueryWrapper<Follow>()
                .eq(Follow::getFollowerId, followerId).eq(Follow::getFollowingId, targetId)) > 0;
    }

    // ==================== 控制器层入口（避免 controller 直接依赖 mapper） ====================

    public User requireUser(long userId) {
        User u = userMapper.selectById(userId);
        if (u == null) {
            throw BizException.notFound("用户不存在");
        }
        return u;
    }

    public Map<String, Object> wallFor(long userId) {
        return buildWall(requireUser(userId));
    }

    public Map<String, Object> syncFor(long userId) {
        User user = requireUser(userId);
        List<Map<String, Object>> newItems = evaluateAndAward(user);
        List<Map<String, Object>> pending = pendingBadges(user);
        java.util.Set<String> seen = new HashSet<>();
        for (Map<String, Object> item : newItems) {
            seen.add(String.valueOf(item.get("code")));
        }
        List<Map<String, Object>> merged = new ArrayList<>(newItems);
        for (Map<String, Object> item : pending) {
            if (!seen.contains(String.valueOf(item.get("code")))) {
                merged.add(item);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("new", merged);
        return out;
    }

    public int markSeenFor(long userId) {
        return markAllSeen(requireUser(userId));
    }

    public Map<String, Object> homepageFor(long viewerId, long targetId) {
        return buildHomepage(requireUser(viewerId), requireUser(targetId));
    }
}
