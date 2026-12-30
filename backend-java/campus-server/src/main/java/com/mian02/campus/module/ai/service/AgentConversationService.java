package com.mian02.campus.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.ai.entity.MessageCitation;
import com.mian02.campus.module.ai.mapper.MessageCitationMapper;
import com.mian02.campus.module.message.entity.Conversation;
import com.mian02.campus.module.message.entity.ConversationMessage;
import com.mian02.campus.module.message.mapper.ConversationMapper;
import com.mian02.campus.module.message.mapper.ConversationMessageMapper;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * AI 对话（会话）服务（对应 Python app/api/conversations.py）。
 *
 * 口径说明：
 * - conversations.type 在库里存枚举名（NORMAL/PROJECT），出入参都是小写枚举值；
 * - 列表默认过滤软删除与归档，`archived=true` 只看归档；15 天保留策略在每次列表时惰性清理；
 * - 置顶/归档/删除都只改时间戳，`updated_at` 随任何一次更新一起前进（对齐 SQLAlchemy onupdate）；
 * - 项目会话创建时自动插入一条助手欢迎语（agent_name 取 system_settings，缺省「绵小城」）。
 */
@Service
@RequiredArgsConstructor
public class AgentConversationService {

    private static final int RETENTION_DAYS = 15;
    private static final int DEFAULT_PAGE_SIZE = 30;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int TITLE_MAX_LEN = 200;
    private static final int AUTO_TITLE_LEN = 20;
    private static final String DEFAULT_AGENT_NAME = "绵小城";

    private static final Set<String> CONVERSATION_TYPES = Set.of("normal", "project");
    private static final Set<String> PROJECT_TEMPLATES = Set.of(
            "competition", "thesis", "practice", "certificate", "student_work", "custom");
    private static final Set<String> BATCH_ACTIONS = Set.of(
            "delete", "restore", "pin", "unpin", "archive", "unarchive");

    private static final Map<String, List<String>> PROJECT_STAGES = new LinkedHashMap<>();
    private static final Map<String, String> PROJECT_TITLES = new LinkedHashMap<>();
    private static final Map<String, String> PROJECT_GREETINGS = new LinkedHashMap<>();

    static {
        PROJECT_STAGES.put("competition", List.of("赛前准备", "方案设计", "实施优化", "答辩展示"));
        PROJECT_STAGES.put("thesis", List.of("选题开题", "文献综述", "实验/调研", "撰写修改", "答辩"));
        PROJECT_STAGES.put("practice", List.of("方案申报", "前期准备", "实施执行", "总结评优"));
        PROJECT_STAGES.put("certificate", List.of("考情分析", "学习规划", "备考刷题", "考前冲刺"));
        PROJECT_STAGES.put("student_work", List.of("活动策划", "审批协调", "执行落地", "复盘总结"));
        PROJECT_STAGES.put("custom", List.of());

        PROJECT_TITLES.put("competition", "学科竞赛");
        PROJECT_TITLES.put("thesis", "毕业论文");
        PROJECT_TITLES.put("practice", "社会实践");
        PROJECT_TITLES.put("certificate", "证书考取");
        PROJECT_TITLES.put("student_work", "学生工作");
        PROJECT_TITLES.put("custom", "自定义项目");

        PROJECT_GREETINGS.put("competition",
                "你好！欢迎开始「{title}」学科竞赛项目 🏆\n\n我是{agent_name}，会全程协助你从赛前准备到答辩展示。"
                        + "请告诉我你现在处于哪个阶段，或者需要我帮你做些什么？");
        PROJECT_GREETINGS.put("thesis",
                "你好！欢迎开始「{title}」毕业论文项目 📖\n\n我会协助你从选题开题到答辩的全流程。"
                        + "目前你有什么初步想法吗？");
        PROJECT_GREETINGS.put("practice",
                "你好！欢迎开始「{title}」社会实践项目 🌟\n\n我会协助你完成方案申报到总结评优的全过程。"
                        + "请告诉我你的计划？");
        PROJECT_GREETINGS.put("certificate",
                "你好！欢迎开始「{title}」证书考取项目 📚\n\n我会陪你一起备考，从考情分析到考前冲刺。"
                        + "你打算报考哪个考试？");
        PROJECT_GREETINGS.put("student_work",
                "你好！欢迎开始「{title}」学生工作项目 ✨\n\n我会协助你完成活动策划到复盘总结。"
                        + "目前有什么想法吗？");
        PROJECT_GREETINGS.put("custom",
                "你好！欢迎开始「{title}」项目 🚀\n\n我会全程协助你推进这个项目。请告诉我你的目标和计划？");
    }

    private final ConversationMapper conversationMapper;
    private final ConversationMessageMapper conversationMessageMapper;
    private final MessageCitationMapper messageCitationMapper;
    private final SystemSettingMapper systemSettingMapper;

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static final java.time.format.DateTimeFormatter ISO_SECONDS =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private static String iso(LocalDateTime value) {
        // 固定补全秒位：LocalDateTime.toString() 在秒为 0 时会省略 ":00"，与 Python isoformat 不一致
        return value == null ? null : value.format(ISO_SECONDS);
    }

    // ==================== 会话列表 ====================

    public Map<String, Object> list(int userId, int offset, int limit, String q, boolean archived) {
        if (offset < 0) {
            throw BizException.unprocessable("offset 需大于等于 0");
        }
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw BizException.unprocessable("limit 需在 1 到 100 之间");
        }
        purgeExpired(userId);

        LambdaQueryWrapper<Conversation> wrapper = new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getUserId, userId)
                .isNull(Conversation::getDeletedAt);
        if (archived) {
            wrapper.isNotNull(Conversation::getArchivedAt);
        } else {
            wrapper.isNull(Conversation::getArchivedAt);
        }

        String keyword = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (!keyword.isEmpty()) {
            String pattern = likePattern(keyword);
            List<String> matchedTemplates = new ArrayList<>();
            for (Map.Entry<String, String> entry : PROJECT_TITLES.entrySet()) {
                // 中文项目类型名（如「学科竞赛」）与英文 key（如 competition）同样可命中
                if (entry.getValue().toLowerCase(Locale.ROOT).contains(keyword)
                        || entry.getKey().toLowerCase(Locale.ROOT).contains(keyword)) {
                    matchedTemplates.add(entry.getKey());
                }
            }
            wrapper.and(w -> {
                w.apply("LOWER(title) LIKE {0}", pattern)
                        .or().apply("LOWER(COALESCE(project_stage, '')) LIKE {0}", pattern);
                if (!matchedTemplates.isEmpty()) {
                    w.or().in(Conversation::getProjectTemplate, matchedTemplates);
                }
            });
        }

        long total = conversationMapper.selectCount(wrapper);
        List<Conversation> rows = conversationMapper.selectList(wrapper.last(
                "ORDER BY pinned_at IS NULL, pinned_at DESC, updated_at DESC, id DESC "
                        + "LIMIT " + limit + " OFFSET " + offset));

        List<Map<String, Object>> items = new ArrayList<>();
        for (Conversation c : rows) {
            items.add(serialize(c));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        out.put("offset", offset);
        out.put("limit", limit);
        out.put("has_more", offset + items.size() < total);
        out.put("archived", archived);
        return out;
    }

    /** 清理 15 天前的旧会话（含消息），与 Python 的保留策略一致。 */
    private void purgeExpired(int userId) {
        LocalDateTime cutoff = utcNow().minusDays(RETENTION_DAYS);
        List<Conversation> old = conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getUserId, userId)
                .lt(Conversation::getUpdatedAt, cutoff));
        if (old.isEmpty()) {
            return;
        }
        List<Integer> ids = new ArrayList<>();
        for (Conversation c : old) {
            ids.add(c.getId());
        }
        // message_citations 外键引用 conversation_messages，必须先删引用再删消息，
        // 否则存在引用记录的旧会话会让整个列表接口 500。
        List<ConversationMessage> expiredMessages = conversationMessageMapper.selectList(
                new LambdaQueryWrapper<ConversationMessage>()
                        .select(ConversationMessage::getId)
                        .in(ConversationMessage::getConversationId, ids));
        if (!expiredMessages.isEmpty()) {
            List<Integer> messageIds = new ArrayList<>();
            for (ConversationMessage m : expiredMessages) {
                messageIds.add(m.getId());
            }
            messageCitationMapper.delete(new LambdaQueryWrapper<MessageCitation>()
                    .in(MessageCitation::getMessageId, messageIds));
        }
        conversationMessageMapper.delete(new LambdaQueryWrapper<ConversationMessage>()
                .in(ConversationMessage::getConversationId, ids));
        conversationMapper.deleteByIds(ids);
    }

    private static String likePattern(String keyword) {
        String escaped = keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    // ==================== 创建 ====================

    @Transactional
    public Map<String, Object> create(int userId, Map<String, Object> body) {
        Object rawType = body.get("type");
        String ctype = rawType == null ? "normal" : String.valueOf(rawType);
        if (!CONVERSATION_TYPES.contains(ctype)) {
            throw BizException.badRequest("对话类型无效：" + ctype);
        }
        Object rawTemplate = body.get("project_template");
        String template = rawTemplate == null ? null : String.valueOf(rawTemplate);
        if (template != null && !template.isEmpty() && !PROJECT_TEMPLATES.contains(template)) {
            throw BizException.badRequest("项目类型无效：" + template);
        }

        Object rawTitle = body.get("title");
        String title = rawTitle == null ? "" : String.valueOf(rawTitle).trim();
        if (!title.isEmpty()) {
            title = cleanTitle(title);
        } else {
            title = PROJECT_TITLES.getOrDefault(template, "新对话");
        }

        List<String> stages = template == null ? List.of()
                : PROJECT_STAGES.getOrDefault(template, List.of());
        Conversation conv = new Conversation();
        conv.setUserId(userId);
        conv.setTitle(title);
        conv.setType(ctype.toUpperCase(Locale.ROOT));
        conv.setProjectTemplate(template);
        conv.setProjectStage(stages.isEmpty() ? null : stages.get(0));
        conv.setIsActive(true);
        conv.setCreatedAt(utcNow());
        conv.setUpdatedAt(utcNow());
        conversationMapper.insert(conv);

        // 为项目对话自动添加欢迎语
        if ("project".equals(ctype) && template != null && !template.isEmpty()) {
            String greeting = PROJECT_GREETINGS.getOrDefault(template, PROJECT_GREETINGS.get("custom"))
                    .replace("{title}", title)
                    .replace("{agent_name}", agentName());
            ConversationMessage msg = new ConversationMessage();
            msg.setConversationId(conv.getId());
            msg.setRole("assistant");
            msg.setContent(greeting);
            msg.setTimestamp(utcNow());
            conversationMessageMapper.insert(msg);
        }
        // 回读：created_at/updated_at 无小数秒，保证与 Python 的 isoformat 完全一致
        return serialize(conversationMapper.selectById(conv.getId()));
    }

    private String agentName() {
        SystemSetting setting = systemSettingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, "agent_name")
                .last("LIMIT 1"));
        String value = setting == null ? "" : setting.getValue();
        return value == null || value.isEmpty() ? DEFAULT_AGENT_NAME : value;
    }

    private static String cleanTitle(String raw) {
        String title = raw == null ? "" : raw.trim();
        if (title.isEmpty()) {
            throw BizException.badRequest("标题不能为空");
        }
        if (title.length() > TITLE_MAX_LEN) {
            throw BizException.badRequest("标题不能超过 " + TITLE_MAX_LEN + " 个字符");
        }
        return title;
    }

    // ==================== 更新 / 删除 / 恢复 / 批量 ====================

    @Transactional
    public Map<String, Object> update(int userId, int convId, Map<String, Object> body) {
        Conversation conv = requireOwned(userId, convId, false);

        boolean changed = false;
        String title = null;
        String stage = null;
        boolean pinned = false;
        boolean archived = false;
        if (body.containsKey("title")) {
            title = cleanTitle(body.get("title") == null ? null : String.valueOf(body.get("title")));
            changed = true;
        }
        if (body.containsKey("project_stage")) {
            Object rawStage = body.get("project_stage");
            stage = rawStage == null ? null : String.valueOf(rawStage);
            validateStage(conv, stage);
            changed = true;
        }
        if (body.containsKey("pinned")) {
            pinned = truthy(body.get("pinned"));
            changed = true;
        }
        if (body.containsKey("archived")) {
            archived = truthy(body.get("archived"));
            changed = true;
        }
        if (!changed) {
            throw BizException.badRequest("没有需要更新的字段");
        }

        LocalDateTime now = utcNow();
        LambdaUpdateWrapper<Conversation> wrapper = new LambdaUpdateWrapper<Conversation>()
                .eq(Conversation::getId, convId)
                .set(Conversation::getUpdatedAt, now);
        if (body.containsKey("title")) {
            wrapper.set(Conversation::getTitle, title);
        }
        if (body.containsKey("project_stage")) {
            wrapper.set(Conversation::getProjectStage, stage);
        }
        if (body.containsKey("pinned")) {
            wrapper.set(Conversation::getPinnedAt, pinned ? now : null);
        }
        if (body.containsKey("archived")) {
            wrapper.set(Conversation::getArchivedAt, archived ? now : null);
        }
        conversationMapper.update(null, wrapper);
        return serialize(conversationMapper.selectById(convId));
    }

    private static void validateStage(Conversation conv, String stage) {
        List<String> allowed = PROJECT_STAGES.getOrDefault(
                conv.getProjectTemplate() == null ? "" : conv.getProjectTemplate(), List.of());
        if (allowed.isEmpty()) {
            throw BizException.badRequest("该对话不是阶段性项目，无法设置阶段");
        }
        if (stage == null || !allowed.contains(stage)) {
            throw BizException.badRequest("阶段无效，可选：" + String.join("、", allowed));
        }
    }

    /** 软删除：置 deleted_at，用户可撤销；物理清理交给 15 天保留策略。 */
    @Transactional
    public Map<String, Object> delete(int userId, int convId) {
        Conversation conv = requireOwned(userId, convId, false);
        conversationMapper.update(null, new LambdaUpdateWrapper<Conversation>()
                .eq(Conversation::getId, conv.getId())
                .set(Conversation::getDeletedAt, utcNow())
                .set(Conversation::getUpdatedAt, utcNow()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "deleted");
        out.put("id", conv.getId());
        out.put("soft", true);
        return out;
    }

    @Transactional
    public Map<String, Object> restore(int userId, int convId) {
        Conversation conv = requireOwned(userId, convId, true);
        Map<String, Object> out = new LinkedHashMap<>();
        if (conv.getDeletedAt() == null) {
            out.put("message", "not_deleted");
            out.put("conversation", serialize(conv));
            return out;
        }
        conversationMapper.update(null, new LambdaUpdateWrapper<Conversation>()
                .eq(Conversation::getId, conv.getId())
                .set(Conversation::getDeletedAt, null)
                .set(Conversation::getUpdatedAt, utcNow()));
        out.put("message", "restored");
        out.put("conversation", serialize(conversationMapper.selectById(conv.getId())));
        return out;
    }

    @Transactional
    public Map<String, Object> batch(int userId, Map<String, Object> body) {
        Object rawAction = body.get("action");
        String action = rawAction == null ? "" : String.valueOf(rawAction).trim();
        if (!BATCH_ACTIONS.contains(action)) {
            throw BizException.badRequest("批量操作无效：" + (action.isEmpty() ? "(空)" : action));
        }

        Object rawIds = body.get("ids");
        if (!(rawIds instanceof List<?> rawList) || rawList.isEmpty()) {
            throw BizException.badRequest("请选择要操作的对话");
        }
        List<Integer> ids = new ArrayList<>();
        for (Object item : rawList) {
            ids.add(toIntId(item));
        }

        List<Conversation> convs = conversationMapper.selectList(new LambdaQueryWrapper<Conversation>()
                .in(Conversation::getId, ids)
                .eq(Conversation::getUserId, userId));
        LocalDateTime now = utcNow();
        for (Conversation c : convs) {
            LambdaUpdateWrapper<Conversation> wrapper = new LambdaUpdateWrapper<Conversation>()
                    .eq(Conversation::getId, c.getId())
                    .set(Conversation::getUpdatedAt, now);
            switch (action) {
                case "delete" -> wrapper.set(Conversation::getDeletedAt, now);
                case "restore" -> wrapper.set(Conversation::getDeletedAt, null);
                case "pin" -> wrapper.set(Conversation::getPinnedAt, now);
                case "unpin" -> wrapper.set(Conversation::getPinnedAt, null);
                case "archive" -> wrapper.set(Conversation::getArchivedAt, now);
                default -> wrapper.set(Conversation::getArchivedAt, null);
            }
            conversationMapper.update(null, wrapper);
        }

        List<Integer> touched = new ArrayList<>();
        for (Conversation c : convs) {
            touched.add(c.getId());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", action);
        out.put("updated", convs.size());
        out.put("ids", touched);
        out.put("requested", ids.size());
        return out;
    }

    private static int toIntId(Object raw) {
        if (raw instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            throw BizException.badRequest("对话 ID 必须是整数");
        }
    }

    // ==================== 消息 ====================

    public List<Map<String, Object>> messages(int userId, int convId) {
        Conversation conv = requireOwned(userId, convId, true);
        List<ConversationMessage> rows = conversationMessageMapper.selectList(
                new LambdaQueryWrapper<ConversationMessage>()
                        .eq(ConversationMessage::getConversationId, conv.getId())
                        .orderByAsc(ConversationMessage::getTimestamp));

        Map<Integer, List<Map<String, Object>>> citationsByMessage = new HashMap<>();
        if (!rows.isEmpty()) {
            List<Integer> messageIds = new ArrayList<>();
            for (ConversationMessage m : rows) {
                messageIds.add(m.getId());
            }
            for (MessageCitation c : messageCitationMapper.selectList(
                    new LambdaQueryWrapper<MessageCitation>()
                            .in(MessageCitation::getMessageId, messageIds)
                            .orderByAsc(MessageCitation::getId))) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", c.getId());
                item.put("source_type", c.getSourceType());
                item.put("source_id", c.getSourceId());
                item.put("title", c.getTitle());
                item.put("score", c.getScore());
                item.put("url", c.getUrl());
                citationsByMessage.computeIfAbsent(c.getMessageId(), k -> new ArrayList<>()).add(item);
            }
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (ConversationMessage m : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", m.getId());
            item.put("role", m.getRole());
            item.put("content", m.getContent());
            item.put("timestamp", iso(m.getTimestamp()));
            item.put("citations", citationsByMessage.getOrDefault(m.getId(), List.of()));
            result.add(item);
        }
        return result;
    }

    @Transactional
    public Map<String, Object> addMessage(int userId, int convId, Map<String, Object> body) {
        Conversation conv = requireOwned(userId, convId, false);
        Object rawRole = body.get("role");
        String role = rawRole == null ? null : String.valueOf(rawRole);
        if (!"user".equals(role) && !"assistant".equals(role)) {
            throw BizException.badRequest("role 只能是 user 或 assistant");
        }
        Object rawContent = body.get("content");
        if (!(rawContent instanceof String content) || content.trim().isEmpty()) {
            throw BizException.badRequest("消息内容不能为空");
        }

        ConversationMessage msg = new ConversationMessage();
        msg.setConversationId(conv.getId());
        msg.setRole(role);
        msg.setContent(content);
        msg.setTimestamp(utcNow());
        conversationMessageMapper.insert(msg);

        if ("新对话".equals(conv.getTitle()) && truthy(body.get("user_message"))) {
            String clean = String.valueOf(body.get("user_message"))
                    .replace("\n", " ").replace("\r", "").trim();
            if (!clean.isEmpty()) {
                // 用第一条用户消息自动生成标题
                conv.setTitle(clean.length() > AUTO_TITLE_LEN
                        ? clean.substring(0, AUTO_TITLE_LEN) + "…" : clean);
            }
        }
        conversationMapper.update(null, new LambdaUpdateWrapper<Conversation>()
                .eq(Conversation::getId, conv.getId())
                .set(Conversation::getTitle, conv.getTitle())
                .set(Conversation::getUpdatedAt, utcNow()));

        // 回读：timestamp 无小数秒，保证与 Python 的 isoformat 完全一致
        ConversationMessage saved = conversationMessageMapper.selectById(msg.getId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", msg.getId());
        out.put("role", role);
        out.put("content", content);
        out.put("timestamp", iso(saved == null ? msg.getTimestamp() : saved.getTimestamp()));
        out.put("title", conv.getTitle());
        return out;
    }

    // ==================== 内部工具 ====================

    private Conversation requireOwned(int userId, int convId, boolean allowDeleted) {
        LambdaQueryWrapper<Conversation> wrapper = new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getId, convId)
                .eq(Conversation::getUserId, userId);
        if (!allowDeleted) {
            wrapper.isNull(Conversation::getDeletedAt);
        }
        Conversation conv = conversationMapper.selectOne(wrapper.last("LIMIT 1"));
        if (conv == null) {
            throw BizException.notFound("对话不存在");
        }
        return conv;
    }

    private static boolean truthy(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.doubleValue() != 0;
        }
        if (value instanceof String s) {
            return !s.isEmpty();
        }
        if (value instanceof List<?> list) {
            return !list.isEmpty();
        }
        if (value instanceof Map<?, ?> map) {
            return !map.isEmpty();
        }
        return true;
    }

    private static Map<String, Object> serialize(Conversation c) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", c.getId());
        out.put("title", c.getTitle());
        // 库里存枚举名（NORMAL/PROJECT），对外是枚举值（normal/project）
        out.put("type", c.getType() == null ? null : c.getType().toLowerCase(Locale.ROOT));
        out.put("project_template", c.getProjectTemplate());
        out.put("project_stage", c.getProjectStage());
        out.put("is_active", Boolean.TRUE.equals(c.getIsActive()));
        out.put("pinned", c.getPinnedAt() != null);
        out.put("archived", c.getArchivedAt() != null);
        out.put("created_at", iso(c.getCreatedAt()));
        out.put("updated_at", iso(c.getUpdatedAt()));
        return out;
    }
}
