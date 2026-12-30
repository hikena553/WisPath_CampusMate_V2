package com.mian02.campus.module.community.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.community.entity.CommunityCircle;
import com.mian02.campus.module.community.entity.CommunityCircleMember;
import com.mian02.campus.module.community.entity.CommunityComment;
import com.mian02.campus.module.community.entity.CommunityLike;
import com.mian02.campus.module.community.entity.CommunityPost;
import com.mian02.campus.module.community.entity.Follow;
import com.mian02.campus.module.community.mapper.CommunityCircleMapper;
import com.mian02.campus.module.community.mapper.CommunityCircleMemberMapper;
import com.mian02.campus.module.community.mapper.CommunityCommentMapper;
import com.mian02.campus.module.community.mapper.CommunityLikeMapper;
import com.mian02.campus.module.community.mapper.CommunityPostMapper;
import com.mian02.campus.module.community.mapper.FollowMapper;
import com.mian02.campus.module.content.entity.CampusImpressionItem;
import com.mian02.campus.module.content.entity.MediaAccount;
import com.mian02.campus.module.content.mapper.CampusImpressionItemMapper;
import com.mian02.campus.module.content.mapper.MediaAccountMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.plan.entity.GrowthGoal;
import com.mian02.campus.module.plan.mapper.GrowthGoalMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 交流社区（对应 Python app/api/community.py）。
 *
 * 口径要点：
 * - 圈子：资讯账号单向同步出圈子（画布账号在社区里始终可加入）；列表按「已加入优先、成员数降序」；
 * - 信息流：按好友设置过滤不可见作者；热榜/推荐用同一套打分（新鲜度 / 热度 / 兴趣 / 质量）；
 * - 互动：点赞、评论写论坛互动消息（自己触发自己的互动不打扰）；
 * - 封面：images[0] 优先，汇总帖不当封面用，单条资讯取正文第一张可用图。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommunityService {

    private static final Set<String> CATEGORIES = Set.of("学习", "打卡", "技术", "提问", "分享", "求助", "资讯");
    private static final int MAX_POST_IMAGES = 9;
    private static final int FEED_SCAN = 200;
    private static final Duration RECENT_WINDOW = Duration.ofDays(7);

    private static final String ROLE_ADMIN = "ADMIN";
    private static final String ROLE_MEDIA = "MEDIA";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final CommunityCircleMapper circleMapper;
    private final CommunityCircleMemberMapper circleMemberMapper;
    private final CommunityPostMapper postMapper;
    private final CommunityCommentMapper commentMapper;
    private final CommunityLikeMapper likeMapper;
    private final FollowMapper followMapper;
    private final UserMapper userMapper;
    private final MediaAccountMapper mediaAccountMapper;
    private final CampusImpressionItemMapper impressionMapper;
    private final GrowthGoalMapper growthGoalMapper;
    private final SocialService socialService;
    private final CommunitySummaryService summaryService;
    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    // ==================== 圈子 ====================

    @Transactional
    public List<Map<String, Object>> listCircles(int userId) {
        User current = requireUser(userId);
        ensureMediaCircles();
        List<CommunityCircle> circles = circleMapper.selectList(new LambdaQueryWrapper<CommunityCircle>()
                .orderByDesc(CommunityCircle::getCreatedAt));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (CommunityCircle circle : circles) {
            rows.add(circleOut(circle, current));
        }
        rows.sort((a, b) -> {
            boolean aJoined = Boolean.TRUE.equals(a.get("joined"));
            boolean bJoined = Boolean.TRUE.equals(b.get("joined"));
            if (aJoined != bJoined) {
                return aJoined ? -1 : 1;
            }
            return Integer.compare((Integer) b.get("member_count"), (Integer) a.get("member_count"));
        });
        return rows;
    }

    @Transactional
    public Map<String, Object> createCircle(int userId, String name, String description, String category) {
        if (name == null) {
            throw BizException.unprocessable("请输入圈子名称");
        }
        User current = requireUser(userId);
        String trimmed = name.strip();
        if (trimmed.length() < 2 || trimmed.length() > 30) {
            throw BizException.badRequest("圈子名称需为 2-30 个字");
        }
        if (circleMapper.selectCount(new LambdaQueryWrapper<CommunityCircle>()
                .eq(CommunityCircle::getName, trimmed)) > 0) {
            throw BizException.badRequest("圈子名称已存在");
        }
        String cat = category == null || category.isEmpty() ? "学习" : category.strip();
        if (cat.length() > 20) {
            cat = cat.substring(0, 20);
        }
        String desc = description == null ? "" : description.strip();
        if (desc.length() > 300) {
            desc = desc.substring(0, 300);
        }
        CommunityCircle circle = new CommunityCircle();
        circle.setName(trimmed);
        circle.setDescription(desc.isEmpty() ? null : desc);
        circle.setCategory(cat);
        circle.setOwnerId(current.getId());
        circleMapper.insert(circle);
        addMember(circle.getId(), current.getId(), "owner");
        notifyAdminsOnCircleCreate(current, trimmed, cat);
        return circleOut(circleMapper.selectById(circle.getId()), current);
    }

    @Transactional
    public Map<String, Object> joinCircle(int userId, int circleId) {
        User current = requireUser(userId);
        CommunityCircle circle = circleMapper.selectById(circleId);
        if (circle == null) {
            throw BizException.notFound("圈子不存在");
        }
        boolean exists = circleMemberMapper.selectCount(new LambdaQueryWrapper<CommunityCircleMember>()
                .eq(CommunityCircleMember::getCircleId, circleId)
                .eq(CommunityCircleMember::getUserId, userId)) > 0;
        if (!exists) {
            addMember(circleId, userId, "member");
        }
        return circleOut(circle, current);
    }

    @Transactional
    public Map<String, Object> leaveCircle(int userId, int circleId) {
        User current = requireUser(userId);
        CommunityCircle circle = circleMapper.selectById(circleId);
        if (circle == null) {
            throw BizException.notFound("圈子不存在");
        }
        if (Objects.equals(circle.getOwnerId(), userId)) {
            throw BizException.badRequest("圈主不能退出自己的圈子");
        }
        circleMemberMapper.delete(new LambdaQueryWrapper<CommunityCircleMember>()
                .eq(CommunityCircleMember::getCircleId, circleId)
                .eq(CommunityCircleMember::getUserId, userId));
        return circleOut(circle, current);
    }

    private Map<String, Object> circleOut(CommunityCircle circle, User current) {
        int memberCount = Math.toIntExact(circleMemberMapper.selectCount(
                new LambdaQueryWrapper<CommunityCircleMember>()
                        .eq(CommunityCircleMember::getCircleId, circle.getId())));
        boolean joined = circleMemberMapper.selectCount(new LambdaQueryWrapper<CommunityCircleMember>()
                .eq(CommunityCircleMember::getCircleId, circle.getId())
                .eq(CommunityCircleMember::getUserId, current.getId())) > 0;
        User owner = circle.getOwnerId() == null ? null : userMapper.selectById(circle.getOwnerId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", circle.getId());
        out.put("name", circle.getName());
        out.put("description", circle.getDescription());
        out.put("category", circle.getCategory());
        out.put("owner_id", circle.getOwnerId());
        out.put("owner_name", owner == null ? "" : owner.getName());
        out.put("member_count", memberCount);
        out.put("joined", joined);
        out.put("is_owner", Objects.equals(circle.getOwnerId(), current.getId()));
        out.put("is_media", owner != null && ROLE_MEDIA.equalsIgnoreCase(owner.getRole()));
        out.put("created_at", circle.getCreatedAt());
        return out;
    }

    private void addMember(int circleId, int userId, String role) {
        CommunityCircleMember member = new CommunityCircleMember();
        member.setCircleId(circleId);
        member.setUserId(userId);
        member.setRole(role);
        member.setJoinedAt(LocalDateTime.now(ZoneOffset.UTC));
        circleMemberMapper.insert(member);
    }

    /** 资讯账号 → 圈子单向同步：画布上的账号在社区里始终有一个可加入的圈子。 */
    private void ensureMediaCircles() {
        List<MediaAccount> accounts = mediaAccountMapper.selectList(new LambdaQueryWrapper<MediaAccount>()
                .eq(MediaAccount::getIsEnabled, true)
                .eq(MediaAccount::getStationConnected, true));
        if (accounts.isEmpty()) {
            return;
        }
        Set<Integer> userIds = new LinkedHashSet<>();
        for (MediaAccount account : accounts) {
            if (account.getUserId() != null) {
                userIds.add(account.getUserId());
            }
        }
        Map<Integer, User> users = new LinkedHashMap<>();
        if (!userIds.isEmpty()) {
            for (User user : userMapper.selectBatchIds(userIds)) {
                users.put(user.getId(), user);
            }
        }
        for (MediaAccount account : accounts) {
            User user = users.get(account.getUserId());
            if (user == null) {
                continue;
            }
            String scope = firstScope(account.getContentScope());
            String[] label = scopeLabel(scope);
            String name = shortName(user.getName() == null || user.getName().isEmpty()
                    ? "资讯" + account.getId() : user.getName());
            CommunityCircle circle = circleMapper.selectOne(new LambdaQueryWrapper<CommunityCircle>()
                    .eq(CommunityCircle::getOwnerId, account.getUserId()).last("LIMIT 1"));
            if (circle != null) {
                // 账号改名 / 改方向后同步圈子；名称被其他圈子占用时保留原名
                if (!name.equals(circle.getName()) && circleMapper.selectCount(
                        new LambdaQueryWrapper<CommunityCircle>()
                                .eq(CommunityCircle::getName, name)
                                .ne(CommunityCircle::getId, circle.getId())) == 0) {
                    circle.setName(name);
                }
                circle.setCategory(label[0]);
                circle.setDescription("绵小城资讯账号 · " + label[1]);
                circleMapper.updateById(circle);
                continue;
            }
            if (circleMapper.selectCount(new LambdaQueryWrapper<CommunityCircle>()
                    .eq(CommunityCircle::getName, name)) > 0) {
                name = name + "·资讯";
            }
            CommunityCircle created = new CommunityCircle();
            created.setName(name);
            created.setDescription("绵小城资讯账号 · " + label[1]);
            created.setCategory(label[0]);
            created.setOwnerId(account.getUserId());
            circleMapper.insert(created);
        }
    }

    private String firstScope(String contentScope) {
        if (contentScope == null || contentScope.isBlank() || "null".equals(contentScope.strip())) {
            return "";
        }
        try {
            JsonNode node = objectMapper.readTree(contentScope);
            if (node != null && node.isArray() && !node.isEmpty()) {
                JsonNode first = node.get(0);
                return first.isTextual() ? first.asText() : first.asText("");
            }
        } catch (Exception ignored) {
            // 脏数据当空处理，不阻塞圈子同步
        }
        return "";
    }

    private static String shortName(String name) {
        return name.startsWith("绵小城") ? name.substring(3) : name;
    }

    private static String[] scopeLabel(String scope) {
        String value = scope == null ? "" : scope;
        return switch (value) {
            case "news" -> new String[]{"时政", "时政资讯"};
            case "ai_news" -> new String[]{"AI", "AI 前沿"};
            case "papers" -> new String[]{"论文", "论文速递"};
            case "opensource" -> new String[]{"开源", "开源项目"};
            case "agents" -> new String[]{"智能体", "智能体观察"};
            case "rankings" -> new String[]{"榜单", "权威榜单"};
            case "cn_ai" -> new String[]{"国产模型", "国产模型"};
            default -> new String[]{"资讯", "校园资讯"};
        };
    }

    private void notifyAdminsOnCircleCreate(User current, String name, String category) {
        try {
            List<User> admins = userMapper.selectList(new LambdaQueryWrapper<User>()
                    .eq(User::getRole, ROLE_ADMIN));
            List<Integer> adminIds = new ArrayList<>();
            for (User admin : admins) {
                adminIds.add(admin.getId());
            }
            if (adminIds.isEmpty()) {
                return;
            }
            String actor = current.getName() == null || current.getName().isEmpty()
                    ? current.getUsername() : current.getName();
            notificationService.sendBatchNotifications(adminIds, "学生新建圈子",
                    actor + " 创建了学习圈子「" + name + "」，分类：" + category
                            + "。可在资讯账号画布中查看同步节点。",
                    "SYSTEM", "/admin/feeds", null, null, "NORMAL");
        } catch (Exception e) {
            log.error("notify admins on circle create failed", e);
        }
    }

    // ==================== 帖子列表 ====================

    public List<Map<String, Object>> listPosts(int userId, String category, Integer circleId, String q,
                                               int page, int pageSize, String sort) {
        requireUser(userId);
        if (page < 1) {
            throw BizException.unprocessable("page 需大于等于 1");
        }
        if (pageSize < 1 || pageSize > 50) {
            throw BizException.unprocessable("page_size 需在 1-50 之间");
        }
        if (q != null && q.length() > 50) {
            throw BizException.unprocessable("q 长度不能超过 50");
        }
        LambdaQueryWrapper<CommunityPost> query = new LambdaQueryWrapper<>();
        if (circleId != null) {
            query.eq(CommunityPost::getCircleId, circleId);
        }
        if (category != null && !category.isEmpty() && !"全部".equals(category)) {
            query.eq(CommunityPost::getCategory, category);
        }
        if (q != null && !q.isEmpty()) {
            String keyword = q.strip();
            query.and(w -> w.like(CommunityPost::getTitle, keyword)
                    .or().like(CommunityPost::getContent, keyword));
        }
        applyHidden(query, socialService.hiddenAuthorIds(userId));
        if ("hot".equals(sort)) {
            query.orderByDesc(CommunityPost::getLikeCount).orderByDesc(CommunityPost::getCreatedAt);
        } else {
            query.orderByDesc(CommunityPost::getCreatedAt);
        }
        query.last("LIMIT " + pageSize + " OFFSET " + ((page - 1) * pageSize));
        return toPostOuts(postMapper.selectList(query), userId, false);
    }

    public List<Map<String, Object>> listFollowingPosts(int userId, int page, int pageSize) {
        requireUser(userId);
        if (page < 1) {
            throw BizException.unprocessable("page 需大于等于 1");
        }
        if (pageSize < 1 || pageSize > 50) {
            throw BizException.unprocessable("page_size 需在 1-50 之间");
        }
        LambdaQueryWrapper<CommunityPost> query = new LambdaQueryWrapper<CommunityPost>()
                .inSql(CommunityPost::getStudentId,
                        "SELECT following_id FROM user_follows WHERE follower_id = " + userId)
                .ne(CommunityPost::getStudentId, userId);
        applyHidden(query, socialService.hiddenAuthorIds(userId));
        query.orderByDesc(CommunityPost::getCreatedAt).orderByDesc(CommunityPost::getId)
                .last("LIMIT " + pageSize + " OFFSET " + ((page - 1) * pageSize));
        return toPostOuts(postMapper.selectList(query), userId, false);
    }

    public List<Map<String, Object>> listMyPosts(int userId, int limit) {
        requireUser(userId);
        if (limit < 1 || limit > 200) {
            throw BizException.unprocessable("limit 需在 1-200 之间");
        }
        List<CommunityPost> posts = postMapper.selectList(new LambdaQueryWrapper<CommunityPost>()
                .eq(CommunityPost::getStudentId, userId)
                .orderByDesc(CommunityPost::getCreatedAt)
                .last("LIMIT " + limit));
        return toPostOuts(posts, userId, true);
    }

    public List<Map<String, Object>> listUserPosts(int userId, int targetId, int limit, Integer beforeId) {
        requireUser(userId);
        if (userMapper.selectById(targetId) == null) {
            throw BizException.notFound("用户不存在");
        }
        if (limit < 1 || limit > 100) {
            throw BizException.unprocessable("limit 需在 1-100 之间");
        }
        if (socialService.hiddenForViewer(targetId, userId)) {
            return List.of();
        }
        LambdaQueryWrapper<CommunityPost> query = new LambdaQueryWrapper<CommunityPost>()
                .eq(CommunityPost::getStudentId, targetId);
        if (beforeId != null) {
            query.lt(CommunityPost::getId, beforeId);
        }
        query.orderByDesc(CommunityPost::getCreatedAt).orderByDesc(CommunityPost::getId)
                .last("LIMIT " + limit);
        return toPostOuts(postMapper.selectList(query), userId, false);
    }

    private void applyHidden(LambdaQueryWrapper<CommunityPost> query, Set<Integer> hidden) {
        if (!hidden.isEmpty()) {
            query.notIn(CommunityPost::getStudentId, hidden);
        }
    }

    // ==================== 帖子详情与写链路 ====================

    @Transactional
    public Map<String, Object> getPost(int userId, int postId) {
        User current = requireUser(userId);
        CommunityPost post = postMapper.selectById(postId);
        if (post == null) {
            throw BizException.notFound("帖子不存在");
        }
        post.setViewCount((post.getViewCount() == null ? 0 : post.getViewCount()) + 1);
        post.setUpdatedAt(LocalDateTime.now());
        postMapper.updateById(post);
        return postOut(postMapper.selectById(postId), current, true);
    }

    @Transactional
    public Map<String, Object> createPost(int userId, String category, String title, String content,
                                          String coverText, Integer circleId, List<String> images) {
        User current = requireUser(userId);
        if (title == null) {
            throw BizException.unprocessable("标题不能为空");
        }
        if (content == null) {
            throw BizException.unprocessable("内容不能为空");
        }
        String cat = category == null || category.isEmpty() ? "分享" : category;
        if (!CATEGORIES.contains(cat)) {
            throw BizException.badRequest("分类不合法");
        }
        String trimmedTitle = title.strip();
        if (trimmedTitle.isEmpty() || trimmedTitle.length() > 100) {
            throw BizException.badRequest("标题不能为空且不超过100字");
        }
        String trimmedContent = content.strip();
        if (trimmedContent.isEmpty()) {
            throw BizException.badRequest("内容不能为空");
        }
        if (circleId != null) {
            if (circleMapper.selectById(circleId) == null) {
                throw BizException.notFound("圈子不存在");
            }
            boolean member = circleMemberMapper.selectCount(new LambdaQueryWrapper<CommunityCircleMember>()
                    .eq(CommunityCircleMember::getCircleId, circleId)
                    .eq(CommunityCircleMember::getUserId, userId)) > 0;
            if (!member) {
                throw BizException.badRequest("请先加入圈子再发帖");
            }
        }
        CommunityPost post = new CommunityPost();
        post.setStudentId(userId);
        post.setCircleId(circleId);
        post.setCategory(cat);
        post.setTitle(trimmedTitle);
        post.setContent(trimmedContent);
        String cover = coverText == null ? "" : coverText.strip();
        if (cover.length() > 120) {
            cover = cover.substring(0, 120);
        }
        post.setCoverText(cover.isEmpty() ? null : cover);
        post.setImages(imagesToDb(images));
        post.setViewCount(0);
        post.setLikeCount(0);
        post.setCommentCount(0);
        post.setFavoriteCount(0);
        postMapper.insert(post);
        return postOut(postMapper.selectById(post.getId()), current, true);
    }

    @Transactional
    public Map<String, Object> updatePost(int userId, int postId, Map<String, Object> body) {
        User current = requireUser(userId);
        CommunityPost post = postMapper.selectOne(new LambdaQueryWrapper<CommunityPost>()
                .eq(CommunityPost::getId, postId)
                .eq(CommunityPost::getStudentId, userId)
                .last("LIMIT 1"));
        if (post == null) {
            throw BizException.notFound("帖子不存在或无权修改");
        }
        if (body != null && body.get("category") != null) {
            if (!CATEGORIES.contains(String.valueOf(body.get("category")))) {
                throw BizException.badRequest("分类不合法");
            }
        }
        boolean changed = false;
        if (body != null) {
            if (body.get("category") != null) {
                post.setCategory(String.valueOf(body.get("category")).strip());
                changed = true;
            }
            if (body.get("title") != null) {
                post.setTitle(String.valueOf(body.get("title")).strip());
                changed = true;
            }
            if (body.get("content") != null) {
                post.setContent(String.valueOf(body.get("content")).strip());
                changed = true;
            }
            if (body.get("cover_text") != null) {
                post.setCoverText(String.valueOf(body.get("cover_text")).strip());
                changed = true;
            }
            if (body.get("circle_id") != null) {
                post.setCircleId(Integer.valueOf(String.valueOf(body.get("circle_id"))));
                changed = true;
            }
            if (body.get("images") != null) {
                post.setImages(imagesToDb(asStringList(body.get("images"))));
                changed = true;
            }
        }
        if (!changed) {
            return postOut(post, current, true);
        }
        post.setUpdatedAt(LocalDateTime.now());
        postMapper.updateById(post);
        return postOut(postMapper.selectById(postId), current, true);
    }

    @Transactional
    public Map<String, Object> deletePost(int userId, int postId) {
        User current = requireUser(userId);
        CommunityPost post = postMapper.selectById(postId);
        if (post == null) {
            throw BizException.notFound("帖子不存在");
        }
        if (!Objects.equals(post.getStudentId(), userId) && !ROLE_ADMIN.equalsIgnoreCase(current.getRole())) {
            throw BizException.forbidden("无权删除他人帖子");
        }
        commentMapper.delete(new LambdaQueryWrapper<CommunityComment>().eq(CommunityComment::getPostId, postId));
        likeMapper.delete(new LambdaQueryWrapper<CommunityLike>().eq(CommunityLike::getPostId, postId));
        postMapper.deleteById(postId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "deleted");
        return out;
    }

    @Transactional
    public Map<String, Object> toggleLike(int userId, int postId) {
        User current = requireUser(userId);
        CommunityPost post = postMapper.selectById(postId);
        if (post == null) {
            throw BizException.notFound("帖子不存在");
        }
        CommunityLike existing = likeMapper.selectOne(new LambdaQueryWrapper<CommunityLike>()
                .eq(CommunityLike::getPostId, postId)
                .eq(CommunityLike::getStudentId, userId)
                .last("LIMIT 1"));
        boolean liked;
        int count;
        if (existing != null) {
            likeMapper.deleteById(existing.getId());
            count = Math.max(0, (post.getLikeCount() == null ? 0 : post.getLikeCount()) - 1);
            liked = false;
        } else {
            CommunityLike like = new CommunityLike();
            like.setPostId(postId);
            like.setStudentId(userId);
            likeMapper.insert(like);
            count = (post.getLikeCount() == null ? 0 : post.getLikeCount()) + 1;
            liked = true;
            socialService.pushForumMessage(post.getStudentId(), current, "LIKE", postId, post.getTitle(), null);
        }
        post.setLikeCount(count);
        post.setUpdatedAt(LocalDateTime.now());
        postMapper.updateById(post);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("liked", liked);
        out.put("count", count);
        return out;
    }

    // ==================== 评论 ====================

    public List<Map<String, Object>> listComments(int userId, int postId) {
        requireUser(userId);
        if (postMapper.selectById(postId) == null) {
            throw BizException.notFound("帖子不存在");
        }
        List<CommunityComment> comments = commentMapper.selectList(new LambdaQueryWrapper<CommunityComment>()
                .eq(CommunityComment::getPostId, postId)
                .orderByAsc(CommunityComment::getCreatedAt));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (CommunityComment comment : comments) {
            User author = comment.getStudentId() == null ? null : userMapper.selectById(comment.getStudentId());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", comment.getId());
            out.put("post_id", comment.getPostId());
            out.put("student_id", comment.getStudentId());
            out.put("content", comment.getContent());
            out.put("created_at", comment.getCreatedAt());
            out.put("author_name", author == null ? "匿名同学" : author.getName());
            out.put("author_avatar", author == null ? null : author.getAvatar());
            rows.add(out);
        }
        return rows;
    }

    @Transactional
    public Map<String, Object> createComment(int userId, int postId, String content) {
        User current = requireUser(userId);
        CommunityPost post = postMapper.selectById(postId);
        if (post == null) {
            throw BizException.notFound("帖子不存在");
        }
        if (content == null) {
            throw BizException.unprocessable("评论内容不能为空");
        }
        String trimmed = content.strip();
        if (trimmed.isEmpty()) {
            throw BizException.badRequest("评论不能为空");
        }
        if (trimmed.length() > 500) {
            trimmed = trimmed.substring(0, 500);
        }
        post.setCommentCount((post.getCommentCount() == null ? 0 : post.getCommentCount()) + 1);
        post.setUpdatedAt(LocalDateTime.now());
        postMapper.updateById(post);

        CommunityComment comment = new CommunityComment();
        comment.setPostId(postId);
        comment.setStudentId(userId);
        comment.setContent(trimmed);
        commentMapper.insert(comment);
        socialService.pushForumMessage(post.getStudentId(), current, "COMMENT", postId, post.getTitle(), trimmed);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", comment.getId());
        out.put("post_id", comment.getPostId());
        out.put("student_id", comment.getStudentId());
        out.put("content", comment.getContent());
        out.put("created_at", commentMapper.selectById(comment.getId()).getCreatedAt());
        out.put("author_name", current.getName());
        out.put("author_avatar", current.getAvatar());
        return out;
    }

    @Transactional
    public Map<String, Object> deleteComment(int userId, int commentId) {
        User current = requireUser(userId);
        CommunityComment comment = commentMapper.selectById(commentId);
        if (comment == null) {
            throw BizException.notFound("评论不存在");
        }
        CommunityPost post = comment.getPostId() == null ? null : postMapper.selectById(comment.getPostId());
        boolean commentOwner = Objects.equals(comment.getStudentId(), userId);
        boolean postOwner = post != null && Objects.equals(post.getStudentId(), userId);
        if (!commentOwner && !postOwner) {
            throw BizException.forbidden("无权删除");
        }
        if (post != null) {
            post.setCommentCount(Math.max(0, (post.getCommentCount() == null ? 0 : post.getCommentCount()) - 1));
            post.setUpdatedAt(LocalDateTime.now());
            postMapper.updateById(post);
        }
        commentMapper.deleteById(commentId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "deleted");
        return out;
    }

    // ==================== 热帖与推荐 ====================

    public List<Map<String, Object>> recommendPosts(int userId, int limit, int days) {
        User current = requireUser(userId);
        if (limit < 1 || limit > 30) {
            throw BizException.unprocessable("limit 需在 1-30 之间");
        }
        if (days < 1 || days > 365) {
            throw BizException.unprocessable("days 需在 1-365 之间");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<CommunityPost> posts = postMapper.selectList(new LambdaQueryWrapper<CommunityPost>()
                .ge(CommunityPost::getCreatedAt, now.minusDays(days))
                .ne(CommunityPost::getStudentId, userId)
                .orderByDesc(CommunityPost::getCreatedAt)
                .last("LIMIT " + FEED_SCAN));
        if (posts.isEmpty()) {
            return List.of();
        }
        Map<Integer, User> authors = authorsOf(posts);
        List<CommunityPost> visible = new ArrayList<>();
        for (CommunityPost post : posts) {
            if (authors.containsKey(post.getStudentId())) {
                visible.add(post);
            }
        }
        Set<Integer> mediaIds = new HashSet<>();
        for (User author : authors.values()) {
            if (ROLE_MEDIA.equalsIgnoreCase(author.getRole())) {
                mediaIds.add(author.getId());
            }
        }
        Set<String> newsTitles = newsTitles();
        Profile profile = interestProfile(current);
        List<CommunityPost> ranked = new ArrayList<>();
        for (CommunityPost post : visible) {
            if (newsTitles.contains(normTitle(post.getTitle()))) {
                continue;
            }
            if (mediaIds.contains(post.getStudentId()) && !mostlyChinese(post.getTitle())) {
                continue;
            }
            ranked.add(post);
        }
        ranked.sort(Comparator.comparingDouble(
                (CommunityPost post) -> score(post, now, profile, mediaIds.contains(post.getStudentId()))).reversed());
        List<CommunityPost> picked = diversify(ranked, limit, mediaIds, Math.max(1, limit / 2));
        return toPostOuts(picked, userId, false);
    }

    public List<Map<String, Object>> hotPosts(int userId, int limit) {
        User current = requireUser(userId);
        if (limit < 1 || limit > 20) {
            throw BizException.unprocessable("limit 需在 1-20 之间");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<CommunityPost> posts = postMapper.selectList(new LambdaQueryWrapper<CommunityPost>()
                .orderByDesc(CommunityPost::getCreatedAt)
                .last("LIMIT " + FEED_SCAN));
        Profile profile = interestProfile(current);
        posts.sort(Comparator.comparingDouble(
                (CommunityPost post) -> score(post, now, profile, false)).reversed());
        List<CommunityPost> top = posts.size() > limit ? new ArrayList<>(posts.subList(0, limit)) : posts;
        return toPostOuts(top, userId, false);
    }

    private Map<Integer, User> authorsOf(List<CommunityPost> posts) {
        Set<Integer> ids = new LinkedHashSet<>();
        for (CommunityPost post : posts) {
            if (post.getStudentId() != null) {
                ids.add(post.getStudentId());
            }
        }
        Map<Integer, User> map = new LinkedHashMap<>();
        if (ids.isEmpty()) {
            return map;
        }
        for (User user : userMapper.selectBatchIds(ids)) {
            map.put(user.getId(), user);
        }
        return map;
    }

    private Set<String> newsTitles() {
        Set<String> titles = new HashSet<>();
        for (CampusImpressionItem item : impressionMapper.selectList(null)) {
            if (item.getTitle() != null) {
                titles.add(normTitle(item.getTitle()));
            }
        }
        return titles;
    }

    private record Profile(Set<String> keywords, Set<Integer> followed, Set<String> likedCategories) {
    }

    private Profile interestProfile(User user) {
        Set<String> keywords = new LinkedHashSet<>();
        try {
            String raw = user.getSkillsJson();
            if (raw != null && !raw.isBlank() && !"null".equals(raw.strip())) {
                JsonNode node = objectMapper.readTree(raw);
                if (node != null && node.isObject()) {
                    JsonNode skills = node.path("skills");
                    if (skills.isArray()) {
                        for (JsonNode item : skills) {
                            String name = item.isTextual() ? item.asText()
                                    : (item.isObject() ? item.path("name").asText("") : "");
                            if (!name.isBlank()) {
                                keywords.addAll(keywordVariants(name));
                            }
                        }
                    }
                    JsonNode interests = node.path("interests");
                    if (interests.isArray()) {
                        for (JsonNode item : interests) {
                            if (item.isTextual() && !item.asText().isBlank()) {
                                keywords.addAll(keywordVariants(item.asText()));
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // 技能画像脏数据不影响推荐
        }
        Set<String> goals = new LinkedHashSet<>();
        try {
            for (GrowthGoal goal : growthGoalMapper.selectList(new LambdaQueryWrapper<GrowthGoal>()
                    .eq(GrowthGoal::getStudentId, user.getId()))) {
                if (goal.getTitle() != null) {
                    goals.add(goal.getTitle());
                }
                if (goal.getGoalType() != null) {
                    goals.add(goal.getGoalType());
                }
            }
            for (String goal : goals) {
                keywords.addAll(keywordVariants(goal));
            }
        } catch (Exception ignored) {
            // 目标表异常时退化为仅按技能画像
        }
        Set<Integer> followed = new HashSet<>();
        try {
            for (Follow follow : followMapper.selectList(new LambdaQueryWrapper<Follow>()
                    .eq(Follow::getFollowerId, user.getId()))) {
                if (follow.getFollowingId() != null) {
                    followed.add(follow.getFollowingId());
                }
            }
        } catch (Exception ignored) {
            // 关注关系读取失败不影响推荐
        }
        Set<String> likedCategories = new HashSet<>();
        try {
            LocalDateTime since = LocalDateTime.now(ZoneOffset.UTC).minus(RECENT_WINDOW);
            List<CommunityLike> likes = likeMapper.selectList(new LambdaQueryWrapper<CommunityLike>()
                    .eq(CommunityLike::getStudentId, user.getId())
                    .ge(CommunityLike::getCreatedAt, since));
            Set<Integer> postIds = new HashSet<>();
            for (CommunityLike like : likes) {
                if (like.getPostId() != null) {
                    postIds.add(like.getPostId());
                }
            }
            if (!postIds.isEmpty()) {
                for (CommunityPost post : postMapper.selectBatchIds(postIds)) {
                    if (post.getCategory() != null) {
                        likedCategories.add(post.getCategory());
                    }
                }
            }
        } catch (Exception ignored) {
            // 近期点赞读取失败不影响推荐
        }
        keywords.remove("");
        return new Profile(keywords, followed, likedCategories);
    }

    private static Set<String> keywordVariants(String keyword) {
        Set<String> variants = new LinkedHashSet<>();
        if (keyword == null) {
            return variants;
        }
        String k = keyword.strip().toLowerCase(Locale.ROOT);
        if (k.isEmpty()) {
            return variants;
        }
        variants.add(k);
        if (k.length() >= 4 && isAllChinese(k)) {
            for (int i = 0; i + 2 <= k.length(); i++) {
                variants.add(k.substring(i, i + 2));
            }
        }
        return variants;
    }

    private static boolean isAllChinese(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch < '\u4e00' || ch > '\u9fff') {
                return false;
            }
        }
        return !text.isEmpty();
    }

    private static double score(CommunityPost post, LocalDateTime now, Profile profile, boolean isMedia) {
        double likeCount = post.getLikeCount() == null ? 0 : post.getLikeCount();
        double commentCount = post.getCommentCount() == null ? 0 : post.getCommentCount();
        double viewCount = post.getViewCount() == null ? 0 : post.getViewCount();
        String content = post.getContent() == null ? "" : post.getContent();
        double ageDays = 999.0;
        if (post.getCreatedAt() != null) {
            double seconds = Duration.between(post.getCreatedAt(), now).toNanos() / 1_000_000_000.0;
            ageDays = Math.max(0.0, seconds / 86400.0);
        }
        double freshness = 100.0 * Math.pow(0.5, ageDays / 3.0);
        double base = likeCount * 3 + commentCount * 5 + viewCount * 0.2;
        double heat = Math.min(100.0, 22.0 * Math.log1p(Math.max(0.0, base)));
        double interest = 0.0;
        if (post.getStudentId() != null && profile.followed().contains(post.getStudentId())) {
            interest += 45;
        }
        if (post.getCategory() != null && profile.likedCategories().contains(post.getCategory())) {
            interest += 30;
        }
        if (!profile.keywords().isEmpty()) {
            String text = ((post.getTitle() == null ? "" : post.getTitle()) + " " + content)
                    .toLowerCase(Locale.ROOT);
            for (String keyword : profile.keywords()) {
                if (text.contains(keyword)) {
                    interest += 25;
                    break;
                }
            }
        }
        interest = Math.min(100.0, interest);
        double quality = 0.0;
        if (post.getImages() != null && !post.getImages().isEmpty()) {
            quality += 3;
        }
        if (content.length() >= 80) {
            quality += 2;
        }
        if (ageDays < 1 && base < 3) {
            freshness = Math.max(freshness, 62);
        }
        double bonus = isMedia ? 0 : 10;
        return 0.45 * freshness + 0.30 * heat + 0.20 * interest + 0.05 * quality + bonus;
    }

    private static List<CommunityPost> diversify(List<CommunityPost> ranked, int limit,
                                                 Set<Integer> mediaIds, int mediaCap) {
        List<CommunityPost> pool = new ArrayList<>(ranked);
        List<CommunityPost> out = new ArrayList<>();
        String lastCategory = null;
        Integer lastAuthor = null;
        int mediaUsed = 0;
        while (!pool.isEmpty() && out.size() < limit) {
            int picked = -1;
            for (boolean strict : new boolean[]{true, false}) {
                for (int i = 0; i < pool.size(); i++) {
                    CommunityPost post = pool.get(i);
                    if (mediaUsed >= mediaCap && mediaIds.contains(post.getStudentId())) {
                        continue;
                    }
                    if (Objects.equals(post.getStudentId(), lastAuthor)) {
                        continue;
                    }
                    if (strict && Objects.equals(post.getCategory(), lastCategory)) {
                        continue;
                    }
                    picked = i;
                    break;
                }
                if (picked >= 0) {
                    break;
                }
            }
            if (picked < 0) {
                for (int i = 0; i < pool.size(); i++) {
                    if (!(mediaUsed >= mediaCap && mediaIds.contains(pool.get(i).getStudentId()))) {
                        picked = i;
                        break;
                    }
                }
            }
            if (picked < 0) {
                break;
            }
            CommunityPost post = pool.remove(picked);
            out.add(post);
            lastCategory = post.getCategory();
            lastAuthor = post.getStudentId();
            if (mediaIds.contains(post.getStudentId())) {
                mediaUsed++;
            }
        }
        return out;
    }

    private static String normTitle(String title) {
        String text = title == null ? "" : title.toLowerCase(Locale.ROOT);
        String drop = " \t\r\n·—－-|｜「」『』【】《》()（）[]，,。.、：:；;！!？?“”\"'";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (drop.indexOf(ch) < 0) {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static boolean mostlyChinese(String title) {
        String text = title == null ? "" : title;
        int letters = 0;
        int chinese = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (!Character.isLetter(ch)) {
                continue;
            }
            letters++;
            if (ch >= '\u4e00' && ch <= '\u9fff') {
                chinese++;
            }
        }
        return letters > 0 && chinese * 1.0 / letters >= 0.5;
    }

    // ==================== 帖子出参 ====================

    public Map<String, Object> postSummary(int userId, int postId) {
        requireUser(userId);
        CommunityPost post = postMapper.selectById(postId);
        if (post == null) {
            throw BizException.notFound("帖子不存在");
        }
        return enrichAndPersist(post);
    }

    /**
     * 生成并落库帖子的摘要 / 封面（幂等，build 自带缓存）。
     * 摘要写进 summary/summary_ai，抓到的原文封面回填进 images（仅当 images 为空）。
     * 这样列表与详情都能直接读库拿到摘要与封面，不必等用户点进详情才抓原文。
     */
    private Map<String, Object> enrichAndPersist(CommunityPost post) {
        Map<String, Object> result = summaryService.build(post);
        String summary = result.get("summary") instanceof String s ? s : null;
        if (summary != null && summary.length() > 640) {
            summary = summary.substring(0, 640);
        }
        boolean ai = Boolean.TRUE.equals(result.get("ai_generated"));
        Object cover = result.get("cover_image");
        String images = post.getImages() == null ? "" : post.getImages();
        String trimmed = images.strip();
        String coverUrl = cover instanceof String c && !c.isEmpty() ? c : null;
        boolean backfillCover = coverUrl != null && (trimmed.isEmpty() || "[]".equals(trimmed));

        // 用 LambdaUpdateWrapper 显式 set：summary 可能为 null，updateById 会忽略 null 字段
        LambdaUpdateWrapper<CommunityPost> uw = new LambdaUpdateWrapper<CommunityPost>()
                .eq(CommunityPost::getId, post.getId())
                .set(CommunityPost::getSummary, summary)
                .set(CommunityPost::getSummaryAi, ai);
        if (backfillCover) {
            String newImages = toJson(List.of(coverUrl));
            uw.set(CommunityPost::getImages, newImages);
            uw.set(CommunityPost::getUpdatedAt, LocalDateTime.now());
            post.setImages(newImages);
        }
        postMapper.update(null, uw);
        post.setSummary(summary);
        post.setSummaryAi(ai);
        return result;
    }

    /**
     * 后台预热资讯帖：把摘要与封面提前抓回并落库，列表/详情打开时直接读库秒开。
     * 低频执行、每轮限量，避免打爆上游；与请求路径解耦，不增加列表接口延迟。
     */
    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void warmPendingSummaries() {
        List<CommunityPost> pending = postMapper.selectList(new LambdaQueryWrapper<CommunityPost>()
                .eq(CommunityPost::getCategory, "资讯")
                .isNull(CommunityPost::getSummary)
                // 入库满 1 分钟再预热：避开刚创建、正被对拍验收的帖子，避免并发写库抖动
                .lt(CommunityPost::getCreatedAt, LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1))
                .orderByDesc(CommunityPost::getId)
                .last("LIMIT 20"));
        int done = 0;
        for (CommunityPost post : pending) {
            try {
                enrichAndPersist(post);
                done++;
            } catch (Exception e) {
                log.info("[社区预热] 帖子 {} 跳过：{}", post.getId(), e.getMessage());
            }
        }
        if (done > 0) {
            log.info("[社区预热] 已补热 {} 条资讯帖摘要与封面", done);
        }
    }

    private List<Map<String, Object>> toPostOuts(List<CommunityPost> posts, int userId, boolean withContent) {
        User current = requireUser(userId);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (CommunityPost post : posts) {
            rows.add(postOut(post, current, withContent));
        }
        return rows;
    }

    private Map<String, Object> postOut(CommunityPost post, User current, boolean withContent) {
        User author = post.getStudentId() == null ? null : userMapper.selectById(post.getStudentId());
        boolean liked = likeMapper.selectCount(new LambdaQueryWrapper<CommunityLike>()
                .eq(CommunityLike::getPostId, post.getId())
                .eq(CommunityLike::getStudentId, current.getId())) > 0;
        boolean authorIsFollowing = followMapper.selectCount(new LambdaQueryWrapper<Follow>()
                .eq(Follow::getFollowerId, current.getId())
                .eq(Follow::getFollowingId, post.getStudentId())) > 0;
        String content = post.getContent() == null ? "" : post.getContent();
        if (!withContent && content.length() > 120) {
            content = content.substring(0, 120) + "…";
        }
        String circleName = null;
        if (post.getCircleId() != null) {
            CommunityCircle circle = circleMapper.selectById(post.getCircleId());
            circleName = circle == null ? null : circle.getName();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", post.getId());
        out.put("student_id", post.getStudentId());
        out.put("category", post.getCategory());
        out.put("title", post.getTitle());
        out.put("content", content);
        out.put("cover_text", post.getCoverText());
        out.put("view_count", post.getViewCount());
        out.put("like_count", post.getLikeCount());
        out.put("comment_count", post.getCommentCount());
        out.put("created_at", post.getCreatedAt());
        out.put("author_name", author == null ? "匿名同学" : author.getName());
        out.put("author_avatar", author == null ? null : author.getAvatar());
        out.put("author_is_following", authorIsFollowing);
        out.put("liked", liked);
        out.put("images", parseImages(post.getImages()));
        out.put("cover_image", coverImageFor(post));
        out.put("summary", post.getSummary());
        out.put("summary_ai", Boolean.TRUE.equals(post.getSummaryAi()));
        out.put("circle_id", post.getCircleId());
        out.put("circle_name", circleName);
        return out;
    }

    /** 服务端统一算封面：已上传的 images[0] 优先；汇总帖不用配图；单条资讯取正文第一张。 */
    private static String coverImageFor(CommunityPost post) {
        String raw = post.getImages();
        if (raw != null && !raw.isEmpty()) {
            for (String url : parseImages(raw)) {
                if (CommunitySummaryService.isUsableCover(url)) {
                    return url;
                }
            }
        }
        String content = post.getContent() == null ? "" : post.getContent();
        if (!content.toLowerCase(Locale.ROOT).contains("<img")) {
            return null;
        }
        if (CommunitySummaryService.extractSourceLinks(content, post.getTitle()).size() >= 3) {
            return null;
        }
        String inline = CommunitySummaryService.extractInlineCover(content);
        return inline.isEmpty() ? null : inline;
    }

    private static List<String> parseImages(String raw) {
        List<String> images = new ArrayList<>();
        if (raw == null || raw.isBlank() || "null".equals(raw.strip())) {
            return images;
        }
        try {
            JsonNode node = JSON.readTree(raw);
            if (node != null && node.isArray()) {
                for (JsonNode item : node) {
                    if (item == null || item.isNull()) {
                        continue;
                    }
                    if (item.isBoolean() && !item.asBoolean()) {
                        continue;
                    }
                    if (item.isNumber() && item.asDouble() == 0) {
                        continue;
                    }
                    String text = item.isTextual() ? item.asText() : item.asText("");
                    if (text.isEmpty()) {
                        continue;
                    }
                    images.add(text);
                }
            }
        } catch (Exception ignored) {
            // 脏数据按无图处理
        }
        return images;
    }

    private String imagesToDb(List<String> images) {
        if (images == null || images.isEmpty()) {
            return null;
        }
        List<String> cleaned = new ArrayList<>();
        for (String image : images) {
            if (image == null) {
                continue;
            }
            String trimmed = image.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (cleaned.size() >= MAX_POST_IMAGES) {
                break;
            }
            cleaned.add(trimmed);
        }
        if (cleaned.isEmpty()) {
            return null;
        }
        return toJson(cleaned);
    }

    private String toJson(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> asStringList(Object value) {
        List<String> values = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    values.add(String.valueOf(item));
                }
            }
        }
        return values;
    }

    private User requireUser(int userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return user;
    }
}
