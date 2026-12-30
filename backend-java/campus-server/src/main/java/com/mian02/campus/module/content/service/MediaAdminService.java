package com.mian02.campus.module.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.ai.service.AiProviderService;
import com.mian02.campus.module.community.entity.CommunityCircle;
import com.mian02.campus.module.community.entity.CommunityComment;
import com.mian02.campus.module.community.entity.CommunityLike;
import com.mian02.campus.module.community.entity.CommunityPost;
import com.mian02.campus.module.community.entity.Follow;
import com.mian02.campus.module.community.entity.ForumMessage;
import com.mian02.campus.module.community.mapper.CommunityCircleMapper;
import com.mian02.campus.module.community.mapper.CommunityCommentMapper;
import com.mian02.campus.module.community.mapper.CommunityLikeMapper;
import com.mian02.campus.module.community.mapper.CommunityPostMapper;
import com.mian02.campus.module.community.mapper.FollowMapper;
import com.mian02.campus.module.community.mapper.ForumMessageMapper;
import com.mian02.campus.module.content.entity.ExternalFeedItem;
import com.mian02.campus.module.content.entity.FeedSource;
import com.mian02.campus.module.content.entity.MediaAccount;
import com.mian02.campus.module.content.entity.MediaPost;
import com.mian02.campus.module.content.entity.MediaSourceLink;
import com.mian02.campus.module.content.entity.MediaStationConfig;
import com.mian02.campus.module.content.mapper.ExternalFeedItemMapper;
import com.mian02.campus.module.content.mapper.FeedSourceMapper;
import com.mian02.campus.module.content.mapper.MediaAccountMapper;
import com.mian02.campus.module.content.mapper.MediaPostMapper;
import com.mian02.campus.module.content.mapper.MediaSourceLinkMapper;
import com.mian02.campus.module.content.mapper.MediaStationConfigMapper;
import com.mian02.campus.module.message.entity.Notification;
import com.mian02.campus.module.message.mapper.NotificationMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 管理端资讯站：资讯账号 CRUD / 手动发布汇总帖 / 画布图谱与连接线。
 * 语义对齐 Python `app/api/admin/{media_accounts,media_station}.py` 与
 * `app/services/media_account_service.py`。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaAdminService {

    private static final int STATION_ID = 1;
    private static final String STATION_DEFAULT_NAME = "绵小城 AI 资讯站";
    private static final String MEDIA_CATEGORY = "资讯";
    private static final Set<String> PUBLISH_MODES = Set.of("auto", "digest", "manual");
    private static final Set<String> FEED_SOURCE_TYPES = Set.of(
            "papers", "agents", "opensource", "news", "ai_news", "rankings", "cn_ai", "career", "gig");
    private static final Set<Integer> RELAY_INTERVAL_OPTIONS =
            Set.of(0, 30, 60, 180, 360, 720, 1440);
    private static final int DEFAULT_RELAY_INTERVAL = 30;
    private static final int DIGEST_ITEM_LIMIT = 8;

    private static final Map<String, String> FEED_TYPE_LABELS = Map.of(
            "papers", "AI 论文",
            "opensource", "开源项目榜",
            "agents", "智能体榜",
            "news", "时政要闻",
            "ai_news", "AI 行业",
            "rankings", "权威排行榜",
            "cn_ai", "国产模型",
            "career", "招考公告",
            "gig", "兼职接单");

    /** content_scope 首个分类 → 圈子分类 / 简介频道名 */
    private static final Map<String, String[]> SCOPE_LABEL = Map.of(
            "news", new String[]{"时政", "时政资讯"},
            "ai_news", new String[]{"AI", "AI 前沿"},
            "papers", new String[]{"论文", "论文速递"},
            "opensource", new String[]{"开源", "开源项目"},
            "agents", new String[]{"智能体", "智能体观察"},
            "rankings", new String[]{"榜单", "权威榜单"},
            "cn_ai", new String[]{"国产模型", "国产模型"},
            "career", new String[]{"招考", "招考公告"},
            "gig", new String[]{"兼职", "兼职接单"});

    /** 内置预设资讯源（与 Python feed_ingest._BUILTIN_SOURCES 一致） */
    private record BuiltinSource(String name, String kind, String sourceType, String url,
                                 String query, String baseUrl, String filterKw,
                                 boolean dateOnly, int perPage) {
    }

    private static final List<BuiltinSource> BUILTIN_SOURCES = List.of(
            new BuiltinSource("arXiv AI 论文", "arxiv", "papers",
                    "https://export.arxiv.org/api/query",
                    "cat:cs.AI OR cat:cs.LG OR cat:cs.CL", null, null, false, 20),
            new BuiltinSource("OpenAI 官方", "rss", "ai_news",
                    "https://openai.com/news/rss.xml", null, null, null, false, 12),
            new BuiltinSource("Google AI Blog", "rss", "ai_news",
                    "https://blog.google/technology/ai/rss/", null, null, null, false, 12),
            new BuiltinSource("DeepMind 官方", "rss", "ai_news",
                    "https://deepmind.google/blog/rss.xml", null, null, null, false, 12),
            new BuiltinSource("MIT Technology Review", "rss", "ai_news",
                    "https://www.technologyreview.com/topic/artificial-intelligence/feed/",
                    null, null, null, false, 12),
            new BuiltinSource("DeepSeek 官方", "html", "cn_ai",
                    "https://www.deepseek.com/news", null, "https://www.deepseek.com/",
                    null, false, 10),
            new BuiltinSource("豆包(火山引擎)", "html", "cn_ai",
                    "https://www.volcengine.com/", null, "https://www.volcengine.com/",
                    "[\"豆包\",\"Doubao\",\"大模型\",\"AI\",\"智能\",\"Agent\"]", false, 10),
            new BuiltinSource("通义(阿里)", "html", "cn_ai",
                    "https://tongyi.aliyun.com/", null, "https://tongyi.aliyun.com/",
                    "[\"Qwen\",\"Wan\",\"通义\",\"上架百炼\",\"发布\",\"模型\"]", false, 10),
            new BuiltinSource("Kimi(月之暗面)", "html", "cn_ai",
                    "https://www.moonshot.cn/", null, "https://www.moonshot.cn/",
                    null, true, 10),
            new BuiltinSource("MiniMax", "html", "cn_ai",
                    "https://www.minimaxi.com/", null, "https://www.minimaxi.com/",
                    "[\"MiniMax\",\"模型\",\"M3\",\"M2\",\"Speech\",\"Music\",\"Code\",\"Design\",\"H3\"]",
                    false, 10),
            new BuiltinSource("GitHub 智能体榜", "github", "agents",
                    "https://api.github.com/search/repositories",
                    "topic:ai-agent sort:stars", null, null, false, 20),
            new BuiltinSource("GitHub 最热", "github", "opensource",
                    "https://api.github.com/search/repositories",
                    "AI topic:ai sort:stars", null, null, false, 20),
            new BuiltinSource("GitHub 最活跃", "github", "opensource",
                    "https://api.github.com/search/repositories",
                    "AI topic:machine-learning sort:updated", null, null, false, 20),
            new BuiltinSource("Gitee 智能体榜", "gitee", "agents",
                    "https://gitee.com/api/v5/search/repositories",
                    "AI agent", null, null, false, 20),
            new BuiltinSource("新华网 · 时政", "html", "news",
                    "https://www.news.cn/politics/index.htm", null, null, null, false, 18),
            new BuiltinSource("中国政府网 · 要闻", "html", "news",
                    "https://www.gov.cn/yaowen/liebiao/", null, null, null, false, 18),
            new BuiltinSource("央视网 · 要闻", "html", "news",
                    "https://news.cctv.com/", null, null, null, false, 18),
            new BuiltinSource("LMArena Chatbot Arena", "lmarena", "rankings",
                    "https://storage.googleapis.com/chatbot-arena-leaderboard/leaderboard.json",
                    null, null, null, false, 30));

    private final MediaAccountMapper accountMapper;
    private final MediaPostMapper mediaPostMapper;
    private final MediaSourceLinkMapper linkMapper;
    private final MediaStationConfigMapper stationMapper;
    private final FeedSourceMapper feedSourceMapper;
    private final ExternalFeedItemMapper feedItemMapper;
    private final UserMapper userMapper;
    private final CommunityCircleMapper circleMapper;
    private final CommunityPostMapper postMapper;
    private final CommunityCommentMapper commentMapper;
    private final CommunityLikeMapper likeMapper;
    private final FollowMapper followMapper;
    private final ForumMessageMapper forumMessageMapper;
    private final NotificationMapper notificationMapper;
    private final PasswordEncoder passwordEncoder;
    private final AiProviderService providerService;
    private final ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8)).build();

    // ==================== 资讯账号 CRUD ====================

    public List<Map<String, Object>> listAccounts() {
        List<MediaAccount> accounts = accountMapper.selectList(
                new LambdaQueryWrapper<MediaAccount>().orderByAsc(MediaAccount::getId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (MediaAccount account : accounts) {
            User user = userMapper.selectById(account.getUserId());
            if (user == null) {
                continue;
            }
            out.add(accountOut(account, user));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> createAccount(Map<String, Object> body) {
        String name = str(body.get("name"));
        if (name == null || name.isEmpty() || name.length() > 50) {
            throw BizException.unprocessable("name 长度需在 1-50 之间");
        }
        String avatar = str(body.get("avatar"));
        if (avatar != null && avatar.length() > 255) {
            throw BizException.unprocessable("avatar 不能超过 255 字");
        }
        String signature = str(body.get("signature"));
        if (signature != null && signature.length() > 60) {
            throw BizException.unprocessable("signature 不能超过 60 字");
        }

        String username = nextMediaUsername();
        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(UUID.randomUUID().toString()));
        user.setName(name.strip());
        user.setRole("MEDIA");
        user.setAvatar(blankToNull(avatar));
        user.setSignature(blankToNull(signature));
        user.setPasswordChanged(true);
        user.setIsActive(true);
        userMapper.insert(user);

        MediaAccount account = new MediaAccount();
        account.setUserId(user.getId());
        account.setIsEnabled(!Boolean.FALSE.equals(body.get("is_enabled")));
        account.setContentScope(writeJson(cleanScope(body.get("content_scope"))));
        account.setRelayIntervalMinutes(cleanRelayInterval(body.get("relay_interval_minutes")));
        account.setStationConnected(true);
        accountMapper.insert(account);
        return accountOut(account, user);
    }

    @Transactional
    public Map<String, Object> updateAccount(int accountId, Map<String, Object> body) {
        MediaAccount account = accountMapper.selectById(accountId);
        User user = account == null ? null : userMapper.selectById(account.getUserId());
        if (account == null || user == null) {
            throw BizException.notFound("资讯账号不存在");
        }
        if (body.containsKey("name") && str(body.get("name")) != null) {
            String name = str(body.get("name"));
            if (name.isEmpty() || name.length() > 50) {
                throw BizException.unprocessable("name 长度需在 1-50 之间");
            }
            user.setName(name.strip());
        }
        if (body.containsKey("avatar")) {
            String avatar = str(body.get("avatar"));
            if (avatar != null && avatar.length() > 255) {
                throw BizException.unprocessable("avatar 不能超过 255 字");
            }
            user.setAvatar(blankToNull(avatar));
        }
        if (body.containsKey("signature")) {
            String signature = str(body.get("signature"));
            if (signature != null && signature.length() > 60) {
                throw BizException.unprocessable("signature 不能超过 60 字");
            }
            user.setSignature(blankToNull(signature));
        }
        Object enabled = body.get("is_enabled");
        if (enabled instanceof Boolean b) {
            account.setIsEnabled(b);
        }
        if (body.containsKey("content_scope")) {
            account.setContentScope(writeJson(cleanScope(body.get("content_scope"))));
        }
        if (body.containsKey("relay_interval_minutes")) {
            account.setRelayIntervalMinutes(cleanRelayInterval(body.get("relay_interval_minutes")));
        }
        userMapper.updateById(user);
        accountMapper.updateById(account);
        return accountOut(account, user);
    }

    @Transactional
    public void deleteAccount(int accountId) {
        MediaAccount account = accountMapper.selectById(accountId);
        User user = account == null ? null : userMapper.selectById(account.getUserId());
        if (account == null || user == null) {
            throw BizException.notFound("资讯账号不存在");
        }
        linkMapper.delete(new LambdaQueryWrapper<MediaSourceLink>()
                .eq(MediaSourceLink::getAccountId, account.getId()));
        mediaPostMapper.delete(new LambdaQueryWrapper<MediaPost>()
                .eq(MediaPost::getAccountUserId, user.getId()));
        deleteAuthorFootprints(user.getId());
        accountMapper.deleteById(account.getId());
        userMapper.deleteById(user.getId());
    }

    private void deleteAuthorFootprints(int userId) {
        List<CommunityPost> ownPosts = postMapper.selectList(new LambdaQueryWrapper<CommunityPost>()
                .eq(CommunityPost::getStudentId, userId));
        for (CommunityPost post : ownPosts) {
            commentMapper.delete(new LambdaQueryWrapper<CommunityComment>()
                    .eq(CommunityComment::getPostId, post.getId()));
            likeMapper.delete(new LambdaQueryWrapper<CommunityLike>()
                    .eq(CommunityLike::getPostId, post.getId()));
        }
        postMapper.delete(new LambdaQueryWrapper<CommunityPost>().eq(CommunityPost::getStudentId, userId));

        for (CommunityComment comment : commentMapper.selectList(new LambdaQueryWrapper<CommunityComment>()
                .eq(CommunityComment::getStudentId, userId))) {
            CommunityPost post = postMapper.selectById(comment.getPostId());
            if (post != null) {
                post.setCommentCount(Math.max(0, nvl(post.getCommentCount()) - 1));
                postMapper.updateById(post);
            }
            commentMapper.deleteById(comment.getId());
        }
        for (CommunityLike like : likeMapper.selectList(new LambdaQueryWrapper<CommunityLike>()
                .eq(CommunityLike::getStudentId, userId))) {
            CommunityPost post = postMapper.selectById(like.getPostId());
            if (post != null) {
                post.setLikeCount(Math.max(0, nvl(post.getLikeCount()) - 1));
                postMapper.updateById(post);
            }
            likeMapper.deleteById(like.getId());
        }
        followMapper.delete(new LambdaQueryWrapper<Follow>()
                .eq(Follow::getFollowerId, userId).or().eq(Follow::getFollowingId, userId));
        forumMessageMapper.delete(new LambdaQueryWrapper<ForumMessage>()
                .eq(ForumMessage::getUserId, userId).or().eq(ForumMessage::getActorId, userId));
        notificationMapper.delete(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId));
    }

    // ==================== 手动发布每日汇总 ====================

    public Map<String, Object> publish(int accountId, boolean force) {
        MediaAccount account = accountMapper.selectById(accountId);
        User user = account == null ? null : userMapper.selectById(account.getUserId());
        if (account == null || user == null) {
            throw BizException.notFound("资讯账号不存在");
        }
        if (!Boolean.TRUE.equals(account.getIsEnabled())) {
            throw BizException.badRequest("账号已停用，请先启用再发布");
        }
        if (!Boolean.TRUE.equals(account.getStationConnected())) {
            throw BizException.badRequest("账号未接入资讯站，请先在画布上重新连接");
        }
        return publishDigest(account, user, force);
    }

    private Map<String, Object> publishDigest(MediaAccount account, User user, boolean force) {
        LocalDate today = LocalDate.now();
        MediaPost existing = mediaPostMapper.selectOne(new LambdaQueryWrapper<MediaPost>()
                .eq(MediaPost::getAccountUserId, user.getId())
                .eq(MediaPost::getKind, "digest")
                .eq(MediaPost::getDigestDate, today)
                .last("LIMIT 1"));
        if (existing != null && !force) {
            return publishResult(false, "该账号今日已发布过汇总帖", null);
        }

        List<ExternalFeedItem> items = pickDigestItems(account);
        if (items.isEmpty()) {
            return publishResult(false, "近 24 小时无可汇总的资讯条目（请检查资讯源连接线是否已断开）", null);
        }

        if (existing != null) {
            mediaPostMapper.deleteById(existing.getId());
            CommunityPost oldPost = postMapper.selectById(existing.getPostId());
            if (oldPost != null) {
                commentMapper.delete(new LambdaQueryWrapper<CommunityComment>()
                        .eq(CommunityComment::getPostId, oldPost.getId()));
                likeMapper.delete(new LambdaQueryWrapper<CommunityLike>()
                        .eq(CommunityLike::getPostId, oldPost.getId()));
                postMapper.deleteById(oldPost.getId());
            }
        }

        String title = "每日资讯汇总 · " + today.getMonthValue() + "月" + today.getDayOfMonth() + "日";
        String intro = digestIntro(user.getName(), items);
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                body.append("\n\n");
            }
            body.append(i + 1).append(". ").append(itemLine(items.get(i)));
        }
        String content = intro + "\n\n" + body
                + "\n\n—— 以上内容由 " + user.getName() + " 自动整理自外部资讯源";

        CommunityPost post = createPost(user, title, content);
        MediaPost record = new MediaPost();
        record.setAccountUserId(user.getId());
        record.setPostId(post.getId());
        record.setKind("digest");
        record.setDigestDate(today);
        mediaPostMapper.insert(record);
        Map<String, Object> out = publishResult(true, "已发布今日汇总帖", post.getId());
        out.put("title", post.getTitle());
        return out;
    }

    private Map<String, Object> publishResult(boolean posted, String message, Integer postId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("posted", posted);
        out.put("message", message);
        out.put("post_id", postId);
        out.put("title", null);
        return out;
    }

    private List<ExternalFeedItem> pickDigestItems(MediaAccount account) {
        List<String> scope = jsonScope(account.getContentScope());
        Set<String> feedKeys = linkedFeedKeys(account);
        if (feedKeys != null && feedKeys.isEmpty()) {
            return List.of();
        }
        LocalDateTime since = LocalDateTime.now(ZoneOffset.UTC).minusHours(24);
        boolean hasScope = scope != null && !scope.isEmpty();
        return feedItemMapper.selectList(new LambdaQueryWrapper<ExternalFeedItem>()
                .ge(ExternalFeedItem::getCreatedAt, since)
                .eq(ExternalFeedItem::getReviewStatus, "approved")
                .in(hasScope, ExternalFeedItem::getSourceType, hasScope ? scope : List.of())
                .in(feedKeys != null, ExternalFeedItem::getFeedKey, feedKeys == null ? List.of() : feedKeys)
                .orderByDesc(ExternalFeedItem::getIsHighlight)
                .orderByDesc(ExternalFeedItem::getPublishedAt)
                .orderByDesc(ExternalFeedItem::getCreatedAt)
                .last("LIMIT " + DIGEST_ITEM_LIMIT));
    }

    private String itemLine(ExternalFeedItem item) {
        String label = FEED_TYPE_LABELS.getOrDefault(item.getSourceType(), item.getSourceType());
        String source = item.getSourceName() != null && !item.getSourceName().isEmpty()
                ? item.getSourceName()
                : (item.getFeedKey() != null && !item.getFeedKey().isEmpty() ? item.getFeedKey() : label);
        StringBuilder line = new StringBuilder(item.getTitle() == null ? "" : item.getTitle());
        if (item.getSummary() != null && !item.getSummary().isBlank()) {
            line.append("\n　").append(truncate(item.getSummary().strip(), 120));
        }
        line.append("\n　来源：").append(source).append(" · ").append(label);
        if (item.getLink() != null && !item.getLink().isEmpty()) {
            line.append("\n　原文：").append(item.getLink());
        }
        return line.toString();
    }

    private String digestIntro(String accountName, List<ExternalFeedItem> items) {
        StringBuilder titles = new StringBuilder();
        for (ExternalFeedItem item : items) {
            titles.append("- ").append(item.getTitle()).append('\n');
        }
        String prompt = "你是校园资讯账号「" + accountName + "」。根据下面今天的重点资讯标题，"
                + "写一句 40 字以内的导语，概括今日看点，不要罗列条目、不要使用 emoji 开头：\n" + titles;
        try {
            AiProviderService.ResolvedProvider cfg = providerService.resolveChat();
            if (!cfg.hasKey() || cfg.baseUrl() == null || cfg.baseUrl().isBlank()) {
                throw new IllegalStateException("未配置 LLM");
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", cfg.model());
            payload.put("messages", List.of(Map.of("role", "user", "content", prompt)));
            payload.put("max_tokens", 120);
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(cfg.baseUrl().replaceAll("/+$", "") + "/chat/completions"))
                    .timeout(Duration.ofSeconds(20))
                    .header("Authorization", "Bearer " + cfg.apiKey().trim())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + response.statusCode());
            }
            String content = objectMapper.readTree(response.body())
                    .path("choices").path(0).path("message").path("content").asText("");
            String first = content.strip().split("\\R", 2)[0].strip();
            if (!first.isEmpty()) {
                return truncate(first, 80);
            }
        } catch (Exception e) {
            log.info("[资讯账号] 导语 LLM 降级：{}", e.getMessage());
        }
        return "今天共整理 " + items.size() + " 条重点资讯，速览如下：";
    }

    private CommunityPost createPost(User user, String title, String content) {
        Map<Integer, Integer> circles = ensureMediaCircles();
        CommunityPost post = new CommunityPost();
        post.setStudentId(user.getId());
        post.setCircleId(circles.get(user.getId()));
        post.setCategory(MEDIA_CATEGORY);
        post.setTitle(truncate(title.strip(), 100));
        post.setContent(truncate(content.strip(), 5000));
        post.setViewCount(0);
        post.setLikeCount(0);
        post.setCommentCount(0);
        post.setFavoriteCount(0);
        postMapper.insert(post);
        return post;
    }

    /** 资讯账号 → 社区圈子单向同步，返回 user_id → circle_id。 */
    private Map<Integer, Integer> ensureMediaCircles() {
        List<MediaAccount> accounts = accountMapper.selectList(new LambdaQueryWrapper<MediaAccount>()
                .eq(MediaAccount::getIsEnabled, true)
                .eq(MediaAccount::getStationConnected, true));
        Map<Integer, Integer> result = new HashMap<>();
        if (accounts.isEmpty()) {
            return result;
        }
        Map<Integer, User> users = new HashMap<>();
        for (User user : userMapper.selectList(new LambdaQueryWrapper<User>().in(User::getId,
                accounts.stream().map(MediaAccount::getUserId).toList()))) {
            users.put(user.getId(), user);
        }
        for (MediaAccount account : accounts) {
            User user = users.get(account.getUserId());
            if (user == null) {
                continue;
            }
            List<String> scope = jsonScope(account.getContentScope());
            String first = scope == null || scope.isEmpty() ? "" : scope.get(0);
            String[] label = SCOPE_LABEL.getOrDefault(first, new String[]{"资讯", "校园资讯"});
            String name = shortName(user.getName() == null ? "" : user.getName(), account.getId());
            String description = "绵小城资讯账号 · " + label[1];

            CommunityCircle circle = circleMapper.selectOne(new LambdaQueryWrapper<CommunityCircle>()
                    .eq(CommunityCircle::getOwnerId, account.getUserId()).last("LIMIT 1"));
            if (circle != null) {
                if (!name.equals(circle.getName()) && circleMapper.selectCount(
                        new LambdaQueryWrapper<CommunityCircle>()
                                .eq(CommunityCircle::getName, name)
                                .ne(CommunityCircle::getId, circle.getId())) == 0) {
                    circle.setName(name);
                }
                circle.setCategory(label[0]);
                circle.setDescription(description);
                circleMapper.updateById(circle);
            } else {
                if (circleMapper.selectCount(new LambdaQueryWrapper<CommunityCircle>()
                        .eq(CommunityCircle::getName, name)) > 0) {
                    name = name + "·资讯";
                }
                circle = new CommunityCircle();
                circle.setName(name);
                circle.setDescription(description);
                circle.setCategory(label[0]);
                circle.setOwnerId(account.getUserId());
                circleMapper.insert(circle);
            }
            result.put(account.getUserId(), circle.getId());
        }
        return result;
    }

    private static String shortName(String name, int accountId) {
        if (name.isEmpty()) {
            return "资讯" + accountId;
        }
        return name.startsWith("绵小城") ? name.substring(3) : name;
    }

    // ==================== 资讯站配置 ====================

    public Map<String, Object> getStation() {
        return stationOut(getStationConfig());
    }

    @Transactional
    public Map<String, Object> updateStation(Map<String, Object> body) {
        MediaStationConfig station = getStationConfig();
        if (body.containsKey("name") && str(body.get("name")) != null) {
            String name = str(body.get("name"));
            if (name.isEmpty() || name.length() > 60) {
                throw BizException.unprocessable("name 长度需在 1-60 之间");
            }
            station.setName(name.strip().isEmpty() ? null : name.strip());
        }
        Object enabled = body.get("is_enabled");
        if (enabled instanceof Boolean b) {
            station.setIsEnabled(b);
        }
        Object interval = body.get("ingest_interval_minutes");
        if (interval != null) {
            int value = num(interval, "ingest_interval_minutes");
            if (value < 5 || value > 1440) {
                throw BizException.unprocessable("ingest_interval_minutes 需在 5-1440 之间");
            }
            station.setIngestIntervalMinutes(value);
        }
        Object digestHour = body.get("digest_hour");
        if (digestHour != null) {
            int value = num(digestHour, "digest_hour");
            if (value < 0 || value > 23) {
                throw BizException.unprocessable("digest_hour 需在 0-23 之间");
            }
            station.setDigestHour(value);
        }
        if (body.get("publish_mode") != null) {
            String mode = str(body.get("publish_mode"));
            if (!PUBLISH_MODES.contains(mode)) {
                throw BizException.unprocessable("publish_mode 仅支持 auto/digest/manual");
            }
            station.setPublishMode(mode);
        }
        if (body.containsKey("description") && str(body.get("description")) != null) {
            String description = str(body.get("description"));
            if (description.length() > 200) {
                throw BizException.unprocessable("description 不能超过 200 字");
            }
            station.setDescription(description.strip().isEmpty() ? null : description.strip());
        }
        stationMapper.updateById(station);
        return stationOut(station);
    }

    private MediaStationConfig getStationConfig() {
        MediaStationConfig station = stationMapper.selectById(STATION_ID);
        if (station == null) {
            station = new MediaStationConfig();
            station.setId(STATION_ID);
            station.setName(STATION_DEFAULT_NAME);
            station.setIsEnabled(true);
            station.setIngestIntervalMinutes(30);
            station.setDigestHour(8);
            station.setPublishMode("auto");
            station.setGraphInitialized(false);
            stationMapper.insert(station);
        }
        return station;
    }

    private Map<String, Object> stationOut(MediaStationConfig station) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", station.getId());
        out.put("name", station.getName());
        out.put("is_enabled", Boolean.TRUE.equals(station.getIsEnabled()));
        out.put("ingest_interval_minutes", station.getIngestIntervalMinutes());
        out.put("digest_hour", station.getDigestHour());
        out.put("publish_mode", station.getPublishMode());
        out.put("description", station.getDescription());
        out.put("updated_at", station.getUpdatedAt());
        return out;
    }

    // ==================== 画布图谱 ====================

    @Transactional
    public Map<String, Object> graph() {
        syncBuiltinSources();
        ensureStationGraph();
        MediaStationConfig station = getStationConfig();

        Map<String, Integer> keyCounts = new HashMap<>();
        QueryWrapper<ExternalFeedItem> countWrapper = new QueryWrapper<>();
        countWrapper.select("feed_key", "COUNT(id) AS cnt").groupBy("feed_key");
        for (Map<String, Object> row : feedItemMapper.selectMaps(countWrapper)) {
            Object key = row.get("feed_key");
            if (key != null) {
                keyCounts.put(String.valueOf(key), (int) toLong(row.get("cnt")));
            }
        }
        Map<String, LocalDateTime> lastSeen = lastSeenByKey();

        List<Map<String, Object>> accounts = new ArrayList<>();
        for (MediaAccount account : accountMapper.selectList(
                new LambdaQueryWrapper<MediaAccount>().orderByAsc(MediaAccount::getId))) {
            User user = userMapper.selectById(account.getUserId());
            if (user == null) {
                continue;
            }
            Map<String, Object> data = accountOut(account, user);
            data.put("links", listSourceLinks(account.getId()));
            accounts.add(data);
        }

        List<Map<String, Object>> sources = new ArrayList<>();
        for (FeedSource source : feedSourceMapper.selectList(new LambdaQueryWrapper<FeedSource>()
                .orderByAsc(FeedSource::getSortOrder).orderByAsc(FeedSource::getId))) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", source.getId());
            out.put("name", source.getName());
            out.put("kind", source.getKind());
            out.put("source_type", source.getSourceType());
            out.put("feed_key", source.getFeedKey());
            out.put("url", source.getUrl());
            out.put("enabled", Boolean.TRUE.equals(source.getEnabled()));
            out.put("is_builtin", Boolean.TRUE.equals(source.getIsBuiltin()));
            out.put("item_count", source.getFeedKey() == null ? 0
                    : keyCounts.getOrDefault(source.getFeedKey(), 0));
            out.put("last_ingested_at", source.getFeedKey() == null ? null
                    : lastSeen.get(source.getFeedKey()));
            sources.add(out);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("station", stationOut(station));
        out.put("accounts", accounts);
        out.put("sources", sources);
        return out;
    }

    private Map<String, LocalDateTime> lastSeenByKey() {
        Map<String, LocalDateTime> lastSeen = new HashMap<>();
        QueryWrapper<ExternalFeedItem> wrapper = new QueryWrapper<>();
        wrapper.select("feed_key", "MAX(created_at) AS last_at").groupBy("feed_key");
        for (Map<String, Object> row : feedItemMapper.selectMaps(wrapper)) {
            Object key = row.get("feed_key");
            LocalDateTime at = toLocalDateTime(row.get("last_at"));
            if (key != null && at != null) {
                lastSeen.put(String.valueOf(key), at);
            }
        }
        return lastSeen;
    }

    private void syncBuiltinSources() {
        for (BuiltinSource builtin : BUILTIN_SOURCES) {
            Long exists = feedSourceMapper.selectCount(new LambdaQueryWrapper<FeedSource>()
                    .eq(FeedSource::getKind, builtin.kind())
                    .eq(FeedSource::getUrl, builtin.url()));
            if (exists != null && exists > 0) {
                continue;
            }
            FeedSource source = new FeedSource();
            source.setName(builtin.name());
            source.setKind(builtin.kind());
            source.setSourceType(builtin.sourceType());
            source.setUrl(builtin.url());
            source.setQuery(builtin.query());
            source.setBaseUrl(builtin.baseUrl());
            source.setFilterKw(builtin.filterKw() == null ? "null" : builtin.filterKw());
            source.setDateOnly(builtin.dateOnly());
            source.setPerPage(builtin.perPage());
            source.setIsBuiltin(true);
            source.setEnabled(true);
            source.setSortOrder(0);
            feedSourceMapper.insert(source);
        }
    }

    private void ensureStationGraph() {
        MediaStationConfig station = getStationConfig();
        if (Boolean.TRUE.equals(station.getGraphInitialized())) {
            return;
        }
        List<MediaAccount> accounts = accountMapper.selectList(
                new LambdaQueryWrapper<MediaAccount>().orderByAsc(MediaAccount::getId));
        if (accounts.isEmpty()) {
            return;
        }
        List<FeedSource> sources = feedSourceMapper.selectList(new LambdaQueryWrapper<FeedSource>()
                .eq(FeedSource::getEnabled, true)
                .orderByAsc(FeedSource::getSortOrder).orderByAsc(FeedSource::getId));
        if (sources.isEmpty()) {
            return;
        }
        Set<String> existing = new LinkedHashSet<>();
        for (MediaSourceLink link : linkMapper.selectList(null)) {
            existing.add(link.getAccountId() + ":" + link.getFeedSourceId());
        }
        for (MediaAccount account : accounts) {
            List<String> scope = jsonScope(account.getContentScope());
            for (FeedSource source : sources) {
                if (scope != null && !scope.isEmpty() && !scope.contains(source.getSourceType())) {
                    continue;
                }
                String key = account.getId() + ":" + source.getId();
                if (existing.contains(key)) {
                    continue;
                }
                MediaSourceLink link = new MediaSourceLink();
                link.setAccountId(account.getId());
                link.setFeedSourceId(source.getId());
                link.setName(truncate(source.getName() == null || source.getName().isEmpty()
                        ? "资讯源" : source.getName(), 60));
                link.setEnabled(true);
                link.setSortOrder(0);
                linkMapper.insert(link);
                existing.add(key);
            }
        }
        station.setGraphInitialized(true);
        stationMapper.updateById(station);
    }

    // ==================== 连接线 ====================

    @Transactional
    public Map<String, Object> setStationConnected(int accountId, boolean connected) {
        MediaAccount account = accountMapper.selectById(accountId);
        User user = account == null ? null : userMapper.selectById(account.getUserId());
        if (account == null || user == null) {
            throw BizException.notFound("资讯账号不存在");
        }
        account.setStationConnected(connected);
        accountMapper.updateById(account);
        return accountOut(account, user);
    }

    public List<Map<String, Object>> listSourceLinks(int accountId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (MediaSourceLink link : linkMapper.selectList(new LambdaQueryWrapper<MediaSourceLink>()
                .eq(MediaSourceLink::getAccountId, accountId)
                .orderByAsc(MediaSourceLink::getSortOrder).orderByAsc(MediaSourceLink::getId))) {
            FeedSource source = feedSourceMapper.selectById(link.getFeedSourceId());
            if (source != null) {
                out.add(linkOut(link, source));
            }
        }
        return out;
    }

    @Transactional
    public Map<String, Object> createSourceLink(int accountId, Map<String, Object> body) {
        MediaAccount account = accountMapper.selectById(accountId);
        if (account == null || userMapper.selectById(account.getUserId()) == null) {
            throw BizException.notFound("资讯账号不存在");
        }
        Object rawId = body.get("feed_source_id");
        if (!(rawId instanceof Number)) {
            throw BizException.unprocessable("feed_source_id 必填");
        }
        int feedSourceId = ((Number) rawId).intValue();
        String name = str(body.get("name"));
        if (name != null && name.length() > 60) {
            throw BizException.unprocessable("name 不能超过 60 字");
        }
        FeedSource source = feedSourceMapper.selectById(feedSourceId);
        if (source == null) {
            throw BizException.badRequest("资讯源不存在");
        }
        Long dup = linkMapper.selectCount(new LambdaQueryWrapper<MediaSourceLink>()
                .eq(MediaSourceLink::getAccountId, accountId)
                .eq(MediaSourceLink::getFeedSourceId, feedSourceId));
        if (dup != null && dup > 0) {
            throw BizException.badRequest("该资讯源已连接到此账号，可直接重连原连接线");
        }
        String trimmed = name == null ? "" : name.strip();
        MediaSourceLink link = new MediaSourceLink();
        link.setAccountId(accountId);
        link.setFeedSourceId(feedSourceId);
        link.setName(truncate(trimmed.isEmpty()
                ? (source.getName() == null ? "资讯源" : source.getName()) : trimmed, 60));
        link.setEnabled(true);
        link.setSortOrder(0);
        linkMapper.insert(link);
        return linkOut(link, source);
    }

    @Transactional
    public Map<String, Object> updateSourceLink(int linkId, Map<String, Object> body) {
        MediaSourceLink link = linkMapper.selectById(linkId);
        FeedSource source = link == null ? null : feedSourceMapper.selectById(link.getFeedSourceId());
        if (link == null || source == null) {
            throw BizException.notFound("连接线不存在");
        }
        String name = str(body.get("name"));
        if (name != null) {
            if (name.isEmpty() || name.length() > 60) {
                throw BizException.unprocessable("name 长度需在 1-60 之间");
            }
            link.setName(truncate(name.strip(), 60));
        }
        Object enabled = body.get("enabled");
        if (enabled instanceof Boolean b) {
            link.setEnabled(b);
        }
        linkMapper.updateById(link);
        return linkOut(link, source);
    }

    @Transactional
    public void deleteSourceLink(int linkId) {
        if (linkMapper.selectById(linkId) == null) {
            throw BizException.notFound("连接线不存在");
        }
        linkMapper.deleteById(linkId);
    }

    private Map<String, Object> linkOut(MediaSourceLink link, FeedSource source) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", link.getId());
        out.put("account_id", link.getAccountId());
        out.put("feed_source_id", link.getFeedSourceId());
        out.put("name", link.getName());
        out.put("enabled", Boolean.TRUE.equals(link.getEnabled()));
        out.put("source_name", source.getName());
        out.put("source_type", source.getSourceType());
        out.put("source_kind", source.getKind());
        out.put("source_enabled", Boolean.TRUE.equals(source.getEnabled()));
        out.put("feed_key", source.getFeedKey());
        out.put("url", source.getUrl());
        return out;
    }

    /** 账号可见资讯源 feed_key 集合：null=未配置连接线（沿用内容方向），空集=全部断开。 */
    private Set<String> linkedFeedKeys(MediaAccount account) {
        List<MediaSourceLink> links = linkMapper.selectList(new LambdaQueryWrapper<MediaSourceLink>()
                .eq(MediaSourceLink::getAccountId, account.getId()));
        if (links.isEmpty()) {
            return null;
        }
        Set<String> keys = new LinkedHashSet<>();
        for (MediaSourceLink link : links) {
            FeedSource source = feedSourceMapper.selectById(link.getFeedSourceId());
            if (source == null || !Boolean.TRUE.equals(link.getEnabled())
                    || !Boolean.TRUE.equals(source.getEnabled())) {
                continue;
            }
            if (source.getFeedKey() != null && !source.getFeedKey().isEmpty()) {
                keys.add(source.getFeedKey());
            }
        }
        return keys;
    }

    // ==================== 通用 ====================

    private Map<String, Object> accountOut(MediaAccount account, User user) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", account.getId());
        out.put("user_id", user.getId());
        out.put("username", user.getUsername());
        out.put("name", user.getName());
        out.put("avatar", user.getAvatar());
        out.put("signature", user.getSignature());
        out.put("is_enabled", Boolean.TRUE.equals(account.getIsEnabled()));
        out.put("station_connected", Boolean.TRUE.equals(account.getStationConnected()));
        out.put("content_scope", jsonScope(account.getContentScope()));
        out.put("relay_interval_minutes", account.getRelayIntervalMinutes());
        Map<String, Object> stats = null;
        List<Map<String, Object>> rows = mediaPostMapper.selectMaps(new QueryWrapper<MediaPost>()
                .select("COUNT(id) AS cnt", "MAX(created_at) AS last_at")
                .eq("account_user_id", user.getId()));
        if (!rows.isEmpty()) {
            stats = rows.get(0);
        }
        out.put("post_count", stats == null ? 0 : (int) toLong(stats.get("cnt")));
        out.put("last_posted_at", stats == null ? null : toLocalDateTime(stats.get("last_at")));
        out.put("created_at", account.getCreatedAt());
        return out;
    }

    private String nextMediaUsername() {
        List<Object> rows = accountMapper.selectObjs(new QueryWrapper<MediaAccount>().select("MAX(id)"));
        int maxId = rows.isEmpty() || rows.get(0) == null ? 0 : ((Number) rows.get(0)).intValue();
        for (int seq = maxId + 1; seq < maxId + 100; seq++) {
            String username = String.format("media_%04d", seq);
            if (userMapper.selectCount(new LambdaQueryWrapper<User>()
                    .eq(User::getUsername, username)) == 0) {
                return username;
            }
        }
        throw BizException.badRequest("无法生成唯一账号名，请稍后重试");
    }

    private List<String> cleanScope(Object value) {
        if (!(value instanceof List<?> raw) || raw.isEmpty()) {
            return null;
        }
        List<String> cleaned = new ArrayList<>();
        for (Object item : raw) {
            if (item != null && FEED_SOURCE_TYPES.contains(String.valueOf(item))) {
                cleaned.add(String.valueOf(item));
            }
        }
        return cleaned.isEmpty() ? null : cleaned;
    }

    private int cleanRelayInterval(Object value) {
        if (!(value instanceof Number n)) {
            return DEFAULT_RELAY_INTERVAL;
        }
        int minutes = n.intValue();
        return RELAY_INTERVAL_OPTIONS.contains(minutes) ? minutes : DEFAULT_RELAY_INTERVAL;
    }

    private List<String> jsonScope(String raw) {
        if (raw == null || raw.isBlank() || "null".equals(raw.trim())) {
            return null;
        }
        try {
            List<String> parsed = objectMapper.readValue(raw, new TypeReference<List<String>>() {
            });
            return parsed == null || parsed.isEmpty() ? null : parsed;
        } catch (Exception e) {
            return null;
        }
    }

    private String writeJson(List<String> value) {
        if (value == null) {
            return "null";
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "null";
        }
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    private static int nvl(Integer value) {
        return value == null ? 0 : value;
    }

    private static int num(Object value, String field) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return (int) Double.parseDouble(String.valueOf(value).strip());
        } catch (Exception e) {
            throw BizException.unprocessable(field + " 需为整数");
        }
    }

    private static long toLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(String.valueOf(value).strip());
        } catch (Exception e) {
            return 0L;
        }
    }

    private static LocalDateTime toLocalDateTime(Object value) {
        if (value instanceof LocalDateTime dt) {
            return dt;
        }
        if (value instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime();
        }
        if (value instanceof java.util.Date date) {
            return LocalDateTime.ofInstant(date.toInstant(), ZoneOffset.UTC);
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return LocalDateTime.parse(s.replace(' ', 'T'));
            } catch (Exception ignored) {
                return null;
            }
        }
        return null;
    }
}
