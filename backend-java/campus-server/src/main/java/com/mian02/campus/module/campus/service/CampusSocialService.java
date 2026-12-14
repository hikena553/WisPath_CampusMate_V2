package com.mian02.campus.module.campus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.content.entity.CampusArticleComment;
import com.mian02.campus.module.content.entity.CampusArticleFavorite;
import com.mian02.campus.module.content.entity.CampusArticleLike;
import com.mian02.campus.module.content.entity.CampusArticleRepost;
import com.mian02.campus.module.content.entity.CampusArticleSocial;
import com.mian02.campus.module.content.mapper.CampusArticleCommentMapper;
import com.mian02.campus.module.content.mapper.CampusArticleFavoriteMapper;
import com.mian02.campus.module.content.mapper.CampusArticleLikeMapper;
import com.mian02.campus.module.content.mapper.CampusArticleRepostMapper;
import com.mian02.campus.module.content.mapper.CampusArticleSocialMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 资讯互动（对应 Python app/api/campus.py 的互动段）。
 *
 * <p>资讯来自校站爬虫、没有内部 id，所以统一用「原文链接」当文章唯一键：计数集中在
 * campus_article_socials 这一行，点赞/评论/转发三张明细表只存 url + user_id。
 * 计数是「明细表 + 汇总行」双写：汇总行供列表一次性取数，明细表保证可追溯。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CampusSocialService {

    private static final int MAX_URL = 700;
    private static final int MAX_COMMENT = 500;
    private static final int MAX_REPOST = 120;

    private final CampusArticleSocialMapper socialMapper;
    private final CampusArticleLikeMapper likeMapper;
    private final CampusArticleFavoriteMapper favoriteMapper;
    private final CampusArticleCommentMapper commentMapper;
    private final CampusArticleRepostMapper repostMapper;
    private final UserMapper userMapper;

    // ==================== 汇总行 ====================

    private CampusArticleSocial socialRow(String url, boolean create) {
        CampusArticleSocial row = socialMapper.selectOne(new LambdaQueryWrapper<CampusArticleSocial>()
                .eq(CampusArticleSocial::getUrl, url));
        if (row == null && create) {
            CampusArticleSocial created = new CampusArticleSocial();
            created.setUrl(url);
            created.setTitle("");
            created.setSource("");
            created.setLikeCount(0);
            created.setFavoriteCount(0);
            created.setCommentCount(0);
            created.setRepostCount(0);
            created.setViewCount(0);
            socialMapper.insert(created);
            row = socialMapper.selectById(created.getId());
        }
        return row;
    }

    /** 记录/刷新文章元信息：空值不覆盖已有值，避免列表接口没传封面把图抹掉。 */
    private CampusArticleSocial updateSocialMeta(String url, String title, String source, String imageUrl) {
        CampusArticleSocial row = socialRow(url, true);
        boolean dirty = false;
        if (title != null && !title.isBlank()) {
            row.setTitle(cut(title.strip(), 200));
            dirty = true;
        }
        if (source != null && !source.isBlank()) {
            row.setSource(cut(source.strip(), 30));
            dirty = true;
        }
        if (imageUrl != null && !imageUrl.isEmpty()) {
            row.setImageUrl(cut(imageUrl, 500));
            dirty = true;
        }
        if (dirty) {
            socialMapper.updateById(row);
        }
        return row;
    }

    private static int count(Integer value) {
        return value == null ? 0 : value;
    }

    /** 与 Python 侧 Field(min_length=8, max_length=700) 对齐：长度不合法按 422 拒绝。 */
    private static void requireUrl(String url) {
        if (url == null || url.length() < 8 || url.length() > MAX_URL) {
            throw BizException.unprocessable("url 长度需在 8-700 之间");
        }
    }

    // ==================== 批量状态 ====================

    /** 资讯流批量取互动状态：查不到汇总行的文章不返回（前端按 0 渲染）。 */
    public Map<String, Object> interactions(List<String> urls, long userId) {
        List<String> clean = new ArrayList<>();
        for (String u : urls == null ? List.<String>of() : urls) {
            if (u != null && !u.isEmpty() && u.length() <= MAX_URL) {
                clean.add(u);
            }
            if (clean.size() >= 120) {
                break;
            }
        }
        if (clean.isEmpty()) {
            return Map.of();
        }
        Map<String, CampusArticleSocial> byUrl = new HashMap<>();
        for (CampusArticleSocial row : socialMapper.selectList(new LambdaQueryWrapper<CampusArticleSocial>()
                .in(CampusArticleSocial::getUrl, clean))) {
            byUrl.put(row.getUrl(), row);
        }
        Set<String> liked = likeMapper.selectList(new LambdaQueryWrapper<CampusArticleLike>()
                        .in(CampusArticleLike::getArticleUrl, clean)
                        .eq(CampusArticleLike::getUserId, userId)
                        .select(CampusArticleLike::getArticleUrl)).stream()
                .map(CampusArticleLike::getArticleUrl).collect(Collectors.toSet());
        Set<String> favorited = favoriteMapper.selectList(new LambdaQueryWrapper<CampusArticleFavorite>()
                        .in(CampusArticleFavorite::getArticleUrl, clean)
                        .eq(CampusArticleFavorite::getUserId, userId)
                        .select(CampusArticleFavorite::getArticleUrl)).stream()
                .map(CampusArticleFavorite::getArticleUrl).collect(Collectors.toSet());

        Map<String, Object> out = new LinkedHashMap<>();
        for (String url : clean) {
            CampusArticleSocial row = byUrl.get(url);
            if (row == null) {
                continue;
            }
            out.put(url, interactOut(url, row, row.getTitle(), liked.contains(url), favorited.contains(url)));
        }
        return out;
    }

    private static Map<String, Object> interactOut(String url, CampusArticleSocial row, String title,
                                                   boolean liked, boolean favorited) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("url", url);
        m.put("title", title == null ? "" : title);
        m.put("source", row == null || row.getSource() == null ? "" : row.getSource());
        m.put("image_url", row == null ? null : row.getImageUrl());
        m.put("like_count", row == null ? 0 : count(row.getLikeCount()));
        m.put("favorite_count", row == null ? 0 : count(row.getFavoriteCount()));
        m.put("comment_count", row == null ? 0 : count(row.getCommentCount()));
        m.put("repost_count", row == null ? 0 : count(row.getRepostCount()));
        m.put("view_count", row == null ? 0 : count(row.getViewCount()));
        m.put("liked", liked);
        m.put("favorited", favorited);
        m.put("updated_at", row == null ? null : row.getUpdatedAt());
        return m;
    }

    /** 单篇互动状态：文章标题优先用抓取结果兜底（汇总行可能还没落标题）。 */
    public Map<String, Object> articleSocial(String url, long userId, String articleTitle) {
        CampusArticleSocial row = socialRow(url, false);
        boolean liked = likeMapper.selectCount(new LambdaQueryWrapper<CampusArticleLike>()
                .eq(CampusArticleLike::getArticleUrl, url)
                .eq(CampusArticleLike::getUserId, userId)) > 0;
        boolean favorited = favoriteMapper.selectCount(new LambdaQueryWrapper<CampusArticleFavorite>()
                .eq(CampusArticleFavorite::getArticleUrl, url)
                .eq(CampusArticleFavorite::getUserId, userId)) > 0;
        String title = articleTitle != null && !articleTitle.isEmpty() ? articleTitle
                : (row == null || row.getTitle() == null ? "" : row.getTitle());
        return interactOut(url, row, title, liked, favorited);
    }

    // ==================== 详情浏览数 ====================

    /** 详情子页浏览 +1：信息流划过不算阅读。 */
    public CampusArticleSocial bumpView(String url) {
        CampusArticleSocial row = updateSocialMeta(url, null, null, null);
        row.setViewCount(count(row.getViewCount()) + 1);
        socialMapper.updateById(row);
        return socialMapper.selectById(row.getId());
    }

    public void refreshTitleIfAny(String url, String title) {
        if (title != null && !title.isBlank()) {
            updateSocialMeta(url, title, null, null);
        }
    }

    // ==================== 收藏列表 ====================

    public List<Map<String, Object>> favorites(long userId, int limit) {
        if (limit < 1 || limit > 200) {
            throw BizException.unprocessable("limit 需在 1-200 之间");
        }
        List<CampusArticleFavorite> favs = favoriteMapper.selectList(
                new LambdaQueryWrapper<CampusArticleFavorite>()
                        .eq(CampusArticleFavorite::getUserId, userId)
                        .orderByDesc(CampusArticleFavorite::getCreatedAt)
                        .last("LIMIT " + limit));
        if (favs.isEmpty()) {
            return List.of();
        }
        List<String> urls = favs.stream().map(CampusArticleFavorite::getArticleUrl).toList();
        Map<String, CampusArticleSocial> socials = new HashMap<>();
        for (CampusArticleSocial s : socialMapper.selectList(new LambdaQueryWrapper<CampusArticleSocial>()
                .in(CampusArticleSocial::getUrl, urls))) {
            socials.put(s.getUrl(), s);
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (CampusArticleFavorite f : favs) {
            CampusArticleSocial s = socials.get(f.getArticleUrl());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", f.getId());
            m.put("url", f.getArticleUrl());
            String title = s == null || s.getTitle() == null ? "" : s.getTitle();
            m.put("title", title.isEmpty() ? f.getArticleUrl() : title);
            m.put("source", s == null || s.getSource() == null ? "" : s.getSource());
            m.put("image_url", s == null ? null : s.getImageUrl());
            m.put("created_at", f.getCreatedAt());
            items.add(m);
        }
        return items;
    }

    // ==================== 评论 ====================

    public List<Map<String, Object>> comments(String url, int page, int pageSize, long userId) {
        requireUrl(url);
        if (page < 1 || pageSize < 1 || pageSize > 100) {
            throw BizException.unprocessable("page/page_size 参数不合法");
        }
        List<CampusArticleComment> rows = commentMapper.selectList(
                new LambdaQueryWrapper<CampusArticleComment>()
                        .eq(CampusArticleComment::getArticleUrl, url)
                        .orderByAsc(CampusArticleComment::getCreatedAt)
                        .orderByAsc(CampusArticleComment::getId)
                        .last("LIMIT " + pageSize + " OFFSET " + ((page - 1) * pageSize)));
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<Integer> userIds = rows.stream().map(CampusArticleComment::getUserId).collect(Collectors.toSet());
        Map<Integer, User> authors = new HashMap<>();
        for (User u : userMapper.selectList(new LambdaQueryWrapper<User>()
                .in(User::getId, userIds).select(User::getId, User::getName, User::getAvatar))) {
            authors.put(u.getId(), u);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (CampusArticleComment r : rows) {
            User a = authors.get(r.getUserId());
            out.add(commentOut(r, a == null ? "匿名同学" : a.getName(), a == null ? null : a.getAvatar(),
                    r.getUserId() == userId));
        }
        return out;
    }

    private static Map<String, Object> commentOut(CampusArticleComment r, String authorName,
                                                  String authorAvatar, boolean mine) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("article_url", r.getArticleUrl());
        m.put("user_id", r.getUserId());
        m.put("content", r.getContent());
        m.put("created_at", r.getCreatedAt());
        m.put("author_name", authorName);
        m.put("author_avatar", authorAvatar);
        m.put("mine", mine);
        return m;
    }

    public Map<String, Object> createComment(String url, String content, long userId) {
        requireUrl(url);
        if (content == null || content.isEmpty() || content.length() > MAX_COMMENT) {
            throw BizException.unprocessable("评论内容长度需在 1-500 之间");
        }
        User user = requireUser(userId);
        String text = content.strip();
        if (text.isEmpty()) {
            throw BizException.badRequest("评论内容不能为空");
        }
        CampusArticleSocial row = updateSocialMeta(url, null, null, null);
        CampusArticleComment comment = new CampusArticleComment();
        comment.setArticleUrl(url);
        comment.setUserId(user.getId());
        comment.setContent(cut(text, MAX_COMMENT));
        commentMapper.insert(comment);
        row.setCommentCount(count(row.getCommentCount()) + 1);
        socialMapper.updateById(row);
        CampusArticleComment saved = commentMapper.selectById(comment.getId());
        return commentOut(saved, user.getName(), user.getAvatar(), true);
    }

    public Map<String, Object> deleteComment(int commentId, long userId) {
        User user = requireUser(userId);
        CampusArticleComment comment = commentMapper.selectById(commentId);
        if (comment == null) {
            throw BizException.notFound("评论不存在");
        }
        boolean admin = user.getRole() != null && "ADMIN".equalsIgnoreCase(user.getRole());
        if (comment.getUserId() != user.getId() && !admin) {
            throw BizException.forbidden("只能删除自己的评论");
        }
        CampusArticleSocial row = socialRow(comment.getArticleUrl(), false);
        commentMapper.deleteById(commentId);
        if (row != null) {
            row.setCommentCount(Math.max(0, count(row.getCommentCount()) - 1));
            socialMapper.updateById(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    // ==================== 点赞 / 收藏 / 转发 ====================

    public Map<String, Object> toggleLike(String url, long userId) {
        requireUrl(url);
        CampusArticleSocial row = updateSocialMeta(url, null, null, null);
        CampusArticleLike existing = likeMapper.selectOne(new LambdaQueryWrapper<CampusArticleLike>()
                .eq(CampusArticleLike::getArticleUrl, url)
                .eq(CampusArticleLike::getUserId, userId));
        if (existing != null) {
            likeMapper.deleteById(existing.getId());
            row.setLikeCount(Math.max(0, count(row.getLikeCount()) - 1));
            socialMapper.updateById(row);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("liked", false);
            out.put("count", row.getLikeCount());
            return out;
        }
        CampusArticleLike created = new CampusArticleLike();
        created.setArticleUrl(url);
        created.setUserId((int) userId);
        row.setLikeCount(count(row.getLikeCount()) + 1);
        try {
            likeMapper.insert(created);
            socialMapper.updateById(row);
        } catch (DuplicateKeyException e) {
            // 并发双击撞 (article_url, user_id) 唯一约束：按已点赞回传真实计数
            CampusArticleSocial fresh = socialRow(url, false);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("liked", true);
            out.put("count", fresh == null ? 0 : count(fresh.getLikeCount()));
            return out;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("liked", true);
        out.put("count", row.getLikeCount());
        return out;
    }

    public Map<String, Object> toggleFavorite(String url, long userId) {
        requireUrl(url);
        CampusArticleSocial row = updateSocialMeta(url, null, null, null);
        CampusArticleFavorite existing = favoriteMapper.selectOne(new LambdaQueryWrapper<CampusArticleFavorite>()
                .eq(CampusArticleFavorite::getArticleUrl, url)
                .eq(CampusArticleFavorite::getUserId, userId));
        if (existing != null) {
            favoriteMapper.deleteById(existing.getId());
            row.setFavoriteCount(Math.max(0, count(row.getFavoriteCount()) - 1));
            socialMapper.updateById(row);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("favorited", false);
            out.put("count", row.getFavoriteCount());
            return out;
        }
        CampusArticleFavorite created = new CampusArticleFavorite();
        created.setArticleUrl(url);
        created.setUserId((int) userId);
        row.setFavoriteCount(count(row.getFavoriteCount()) + 1);
        try {
            favoriteMapper.insert(created);
            socialMapper.updateById(row);
        } catch (DuplicateKeyException e) {
            CampusArticleSocial fresh = socialRow(url, false);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("favorited", true);
            out.put("count", fresh == null ? 0 : count(fresh.getFavoriteCount()));
            return out;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("favorited", true);
        out.put("count", row.getFavoriteCount());
        return out;
    }

    /** 转发：每次记一行（不去重），附言仅留档。 */
    public Map<String, Object> repost(String url, String content, long userId) {
        requireUrl(url);
        if (content != null && content.length() > MAX_REPOST) {
            throw BizException.unprocessable("附言不能超过 120 字");
        }
        CampusArticleSocial row = updateSocialMeta(url, null, null, null);
        CampusArticleRepost repost = new CampusArticleRepost();
        repost.setArticleUrl(url);
        repost.setUserId((int) userId);
        // channel 列 NOT NULL 且库内无默认值（Python 侧靠模型 default 落 timeline）
        repost.setChannel("timeline");
        repost.setContent(cut(content == null ? "" : content.strip(), MAX_REPOST));
        repostMapper.insert(repost);
        row.setRepostCount(count(row.getRepostCount()) + 1);
        socialMapper.updateById(row);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("count", row.getRepostCount());
        return out;
    }

    private static String cut(String value, int max) {
        return value.length() > max ? value.substring(0, max) : value;
    }

    private User requireUser(long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return user;
    }
}
