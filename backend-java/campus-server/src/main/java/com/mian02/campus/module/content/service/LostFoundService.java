package com.mian02.campus.module.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.content.entity.LostFoundComment;
import com.mian02.campus.module.content.entity.LostFoundItem;
import com.mian02.campus.module.content.mapper.LostFoundCommentMapper;
import com.mian02.campus.module.content.mapper.LostFoundItemMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 失物招领（对应 Python app/api/lost_found.py + app/services/lost_found_service.py）。
 *
 * 检索沿用 Python 的两阶段策略：关键词加权打分召回 → 全部落空时回捞最新待处理记录作候选。
 * 时间口径：type/status 是 Text 列存小写；created_at 与 claimed_at 按 Python 约定存 **UTC**。
 */
@Service
@RequiredArgsConstructor
public class LostFoundService {

    private static final Set<String> TYPES = Set.of("lost", "found");
    private static final Set<String> STATUSES = Set.of("open", "claimed", "closed");

    /** 检索时剥离的修饰词（保留原词参与打分，只是额外生成更通用的核心词） */
    private static final List<String> MODIFIERS = List.of(
            "我的", "我的一个", "一个", "这个", "那个", "自己", "本人",
            "黑色", "白色", "红色", "蓝色", "绿色", "灰色", "粉色", "棕色", "银色",
            "金色", "黄色", "紫色", "橙色", "深色", "浅色", "透明",
            "新的", "旧的", "小", "大");

    private static final double MATCH_THRESHOLD = 2.0;
    private static final int SCAN_LIMIT = 500;
    private static final Pattern TOKEN_SPLIT = Pattern.compile("[\\s,，、;；/|+]+");

    private final LostFoundItemMapper itemMapper;
    private final LostFoundCommentMapper commentMapper;
    private final UserMapper userMapper;

    /** 列表：默认按创建时间倒序；sort=hot 时留言多的在前（同数保持时间倒序）。 */
    public List<Map<String, Object>> list(String type, String status, String sort) {
        QueryWrapper<LostFoundItem> qw = new QueryWrapper<>();
        if (type != null && !type.isBlank()) {
            qw.eq("type", type);
        }
        if (status != null && !status.isBlank()) {
            qw.eq("status", status);
        }
        qw.orderByDesc("created_at");
        List<LostFoundItem> items = itemMapper.selectList(qw);
        Map<Integer, Integer> counts = commentCounts();
        if ("hot".equals(sort)) {
            items = new ArrayList<>(items);
            items.sort(Comparator.comparingInt((LostFoundItem it) -> counts.getOrDefault(it.getId(), 0)).reversed());
        }
        List<Map<String, Object>> out = new ArrayList<>(items.size());
        for (LostFoundItem it : items) {
            out.add(toOut(it, null, counts.getOrDefault(it.getId(), 0)));
        }
        return out;
    }

    /** 关键词检索：命中返回 matched；未命中用 candidates 给出最新待处理记录。 */
    public Map<String, Object> search(String q, String type, int limit) {
        if (q == null || q.isEmpty()) {
            throw BizException.unprocessable("q 至少 1 个字符");
        }
        if (limit < 1 || limit > 20) {
            throw BizException.unprocessable("limit 需在 1-20 之间");
        }
        String keyword = q.strip();
        String itemType = TYPES.contains(type) ? type : "all";

        QueryWrapper<LostFoundItem> qw = new QueryWrapper<>();
        qw.eq("status", "open");
        if (!"all".equals(itemType)) {
            qw.eq("type", itemType);
        }
        qw.orderByDesc("created_at").last("LIMIT " + SCAN_LIMIT);
        List<LostFoundItem> rows = itemMapper.selectList(qw);

        Tokens tokens = tokenize(keyword);
        List<String> terms = tokens.terms;
        Set<String> core = tokens.core;
        List<Map.Entry<LostFoundItem, Double>> scored = new ArrayList<>();
        if (!terms.isEmpty()) {
            for (LostFoundItem it : rows) {
                double s = scoreItem(it, terms, core);
                if (s >= MATCH_THRESHOLD) {
                    scored.add(Map.entry(it, round2(s)));
                }
            }
        }
        scored.sort((a, b) -> {
            int byScore = Double.compare(b.getValue(), a.getValue());
            return byScore != 0 ? byScore : Long.compare(epoch(b.getKey()), epoch(a.getKey()));
        });
        List<LostFoundItem> matches = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, scored.size()); i++) {
            matches.add(scored.get(i).getKey());
        }

        List<LostFoundItem> candidates = new ArrayList<>();
        if (matches.isEmpty()) {
            boolean preferFound = "all".equals(itemType);
            List<LostFoundItem> ordered = new ArrayList<>(rows);
            ordered.sort(Comparator
                    .comparingInt((LostFoundItem it) -> preferFound && "found".equals(it.getType()) ? 0 : 1)
                    .thenComparing(Comparator.comparingLong((LostFoundItem it) -> -epoch(it))));
            candidates = ordered.subList(0, Math.min(8, ordered.size()));
        }

        List<Map<String, Object>> matchedOut = new ArrayList<>();
        for (LostFoundItem it : matches) {
            matchedOut.add(toOut(it, null, commentCount(it.getId())));
        }
        List<Map<String, Object>> candidateOut = new ArrayList<>();
        for (LostFoundItem it : candidates) {
            candidateOut.add(toOut(it, null, commentCount(it.getId())));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keyword", keyword);
        out.put("found", !matchedOut.isEmpty());
        out.put("scanned", rows.size());
        out.put("matched", matchedOut);
        out.put("candidates", candidateOut);
        return out;
    }

    public Map<String, Object> detail(int itemId) {
        LostFoundItem item = itemMapper.selectById(itemId);
        if (item == null) {
            throw BizException.notFound("物品不存在");
        }
        return toOut(item, loadComments(item.getId()), null);
    }

    @Transactional
    public Map<String, Object> create(long userId, String type, String title, String description,
                                      String location, String contact, String imageUrl) {
        requireUser(userId);
        if (type == null) {
            throw BizException.unprocessable("type 不能为空");
        }
        if (!TYPES.contains(type)) {
            throw BizException.badRequest("类型必须为 lost 或 found");
        }
        if (title == null) {
            throw BizException.unprocessable("title 不能为空");
        }
        LostFoundItem item = new LostFoundItem();
        item.setUserId((int) userId);
        item.setType(type);
        item.setTitle(title);
        item.setDescription(description == null ? "" : description);
        item.setLocation(location == null ? "" : location);
        item.setContact(contact == null ? "" : contact);
        item.setImageUrl(imageUrl);
        item.setStatus("open");
        item.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS));
        itemMapper.insert(item);
        return toOut(item, List.of(), null);
    }

    /** 状态流转：closed 为终态；进入 claimed 必须带认领人信息；离开 claimed 清空认领快照。 */
    @Transactional
    public Map<String, Object> updateStatus(long userId, int itemId, String status,
                                            String claimantName, String claimantContact, String claimNote) {
        User user = requireUser(userId);
        LostFoundItem item = itemMapper.selectById(itemId);
        if (item == null) {
            throw BizException.notFound("物品不存在");
        }
        if (!isAdmin(user) && !Integer.valueOf((int) userId).equals(item.getUserId())) {
            throw BizException.forbidden("无权操作");
        }
        if (status == null) {
            throw BizException.unprocessable("status 不能为空");
        }
        if (!STATUSES.contains(status)) {
            throw BizException.badRequest("状态不合法");
        }
        String current = item.getStatus();
        if ("closed".equals(current)) {
            throw BizException.badRequest("物品已关闭，状态不可再变更");
        }
        if ("claimed".equals(status)) {
            if (claimantName == null || claimantName.strip().isEmpty()) {
                throw BizException.badRequest("认领人姓名必填");
            }
            if (claimantContact == null || claimantContact.strip().isEmpty()) {
                throw BizException.badRequest("认领人联系方式必填");
            }
            item.setClaimantName(claimantName.strip());
            item.setClaimantContact(claimantContact.strip());
            String note = claimNote == null ? "" : claimNote.strip();
            item.setClaimNote(note.isEmpty() ? null : note);
            item.setClaimedBy((int) userId);
            item.setClaimedAt(LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS));
        } else if ("claimed".equals(current)) {
            item.setClaimantName(null);
            item.setClaimantContact(null);
            item.setClaimNote(null);
            item.setClaimedBy(null);
            item.setClaimedAt(null);
        }
        item.setStatus(status);
        // updateById 默认忽略 null 字段，这里要显式把认领快照清空
        if ("claimed".equals(current) && !"claimed".equals(status)) {
            itemMapper.update(null, new LambdaUpdateWrapper<LostFoundItem>()
                    .eq(LostFoundItem::getId, item.getId())
                    .set(LostFoundItem::getStatus, status)
                    .set(LostFoundItem::getClaimantName, null)
                    .set(LostFoundItem::getClaimantContact, null)
                    .set(LostFoundItem::getClaimNote, null)
                    .set(LostFoundItem::getClaimedBy, null)
                    .set(LostFoundItem::getClaimedAt, null));
        } else {
            itemMapper.updateById(item);
        }
        LostFoundItem fresh = itemMapper.selectById(itemId);
        return toOut(fresh, loadComments(itemId), null);
    }

    @Transactional
    public Map<String, Object> delete(long userId, int itemId) {
        User user = requireUser(userId);
        LostFoundItem item = itemMapper.selectById(itemId);
        if (item == null) {
            throw BizException.notFound("物品不存在");
        }
        if (!isAdmin(user) && !Integer.valueOf((int) userId).equals(item.getUserId())) {
            throw BizException.forbidden("无权删除");
        }
        commentMapper.delete(new LambdaQueryWrapper<LostFoundComment>().eq(LostFoundComment::getItemId, itemId));
        itemMapper.deleteById(itemId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已删除");
        return out;
    }

    @Transactional
    public Map<String, Object> createComment(long userId, int itemId, String content) {
        User user = requireUser(userId);
        if (content == null) {
            throw BizException.unprocessable("content 不能为空");
        }
        if (itemMapper.selectById(itemId) == null) {
            throw BizException.notFound("物品不存在");
        }
        String text = content.strip();
        if (text.isEmpty()) {
            throw BizException.badRequest("留言内容不能为空");
        }
        LostFoundComment c = new LostFoundComment();
        c.setItemId(itemId);
        c.setUserId((int) userId);
        c.setContent(text);
        c.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS));
        commentMapper.insert(c);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", c.getId());
        out.put("item_id", c.getItemId());
        out.put("user_id", c.getUserId());
        out.put("user_name", user.getName());
        out.put("content", c.getContent());
        out.put("created_at", c.getCreatedAt());
        return out;
    }

    // ==================== 内部 ====================

    private Map<String, Object> toOut(LostFoundItem item, List<Map<String, Object>> comments, Integer commentCount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", item.getId());
        m.put("user_id", item.getUserId());
        User owner = item.getUserId() == null ? null : userMapper.selectById(item.getUserId());
        m.put("user_name", owner == null ? null : owner.getName());
        m.put("type", item.getType());
        m.put("title", item.getTitle());
        m.put("description", item.getDescription() == null ? "" : item.getDescription());
        m.put("location", item.getLocation() == null ? "" : item.getLocation());
        m.put("contact", item.getContact() == null ? "" : item.getContact());
        m.put("image_url", item.getImageUrl());
        m.put("status", item.getStatus());
        m.put("claimant_name", item.getClaimantName());
        m.put("claimant_contact", item.getClaimantContact());
        m.put("claim_note", item.getClaimNote());
        m.put("claimed_by", item.getClaimedBy());
        m.put("claimed_at", item.getClaimedAt());
        m.put("created_at", item.getCreatedAt());
        int total = commentCount != null ? commentCount
                : (comments != null ? comments.size() : commentCount(item.getId()));
        m.put("comment_count", total);
        m.put("comments", comments);
        return m;
    }

    private List<Map<String, Object>> loadComments(int itemId) {
        List<LostFoundComment> rows = commentMapper.selectList(new LambdaQueryWrapper<LostFoundComment>()
                .eq(LostFoundComment::getItemId, itemId)
                .orderByAsc(LostFoundComment::getCreatedAt));
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (LostFoundComment c : rows) {
            User cu = userMapper.selectById(c.getUserId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("item_id", c.getItemId());
            m.put("user_id", c.getUserId());
            m.put("user_name", cu == null ? null : cu.getName());
            m.put("content", c.getContent());
            m.put("created_at", c.getCreatedAt());
            out.add(m);
        }
        return out;
    }

    private Map<Integer, Integer> commentCounts() {
        QueryWrapper<LostFoundComment> qw = new QueryWrapper<>();
        qw.select("item_id", "COUNT(*) AS cnt").groupBy("item_id");
        Map<Integer, Integer> counts = new HashMap<>();
        for (Map<String, Object> row : commentMapper.selectMaps(qw)) {
            Object itemId = row.get("item_id");
            Object cnt = row.get("cnt");
            if (itemId instanceof Number n) {
                counts.put(n.intValue(), cnt instanceof Number c ? c.intValue() : 0);
            }
        }
        return counts;
    }

    private int commentCount(Integer itemId) {
        if (itemId == null) {
            return 0;
        }
        return commentMapper.selectCount(new LambdaQueryWrapper<LostFoundComment>()
                .eq(LostFoundComment::getItemId, itemId)).intValue();
    }

    private static long epoch(LostFoundItem item) {
        return item.getCreatedAt() == null ? 0L : item.getCreatedAt().toEpochSecond(ZoneOffset.UTC);
    }

    private static double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_EVEN).doubleValue();
    }

    private static final class Tokens {
        final List<String> terms;
        final Set<String> core;

        Tokens(List<String> terms, Set<String> core) {
            this.terms = terms;
            this.core = core;
        }
    }

    private static Tokens tokenize(String keyword) {
        List<String> raw = new ArrayList<>();
        for (String chunk : TOKEN_SPLIT.split(keyword.strip())) {
            String t = chunk.strip();
            if (!t.isEmpty()) {
                raw.add(t);
            }
        }
        Set<String> core = new LinkedHashSet<>();
        for (String term : raw) {
            String stripped = term;
            boolean changed = true;
            while (changed && stripped.length() > 1) {
                changed = false;
                for (String mod : MODIFIERS) {
                    if (stripped.startsWith(mod) && stripped.length() > mod.length()) {
                        stripped = stripped.substring(mod.length());
                        changed = true;
                        break;
                    }
                }
            }
            if (stripped.length() >= 2) {
                core.add(stripped);
            }
        }
        List<String> terms = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<String> ordered = new ArrayList<>(core);
        ordered.addAll(raw);
        for (String t : ordered) {
            if (seen.add(t)) {
                terms.add(t);
            }
        }
        return new Tokens(terms, core);
    }

    private static Set<String> bigrams(String text) {
        String cleaned = text.replaceAll("\\s+", "");
        Set<String> grams = new HashSet<>();
        if (cleaned.length() < 2) {
            if (!cleaned.isEmpty()) {
                grams.add(cleaned);
            }
            return grams;
        }
        for (int i = 0; i < cleaned.length() - 1; i++) {
            grams.add(cleaned.substring(i, i + 2));
        }
        return grams;
    }

    private static double scoreItem(LostFoundItem item, List<String> terms, Set<String> core) {
        String title = item.getTitle() == null ? "" : item.getTitle();
        String description = item.getDescription() == null ? "" : item.getDescription();
        String location = item.getLocation() == null ? "" : item.getLocation();
        double score = 0.0;
        for (String term : terms) {
            double weight = core.contains(term) ? 1.5 : 1.0;
            double bonus = Math.max(1.0, term.length() * 0.5);
            if (title.contains(term)) {
                score += 3.0 * weight * bonus;
            } else if (description.contains(term)) {
                score += 2.0 * weight * bonus;
            } else if (location.contains(term)) {
                score += 1.0 * weight;
            }
        }
        if (!core.isEmpty()) {
            Set<String> titleGrams = bigrams(title);
            for (String term : core) {
                Set<String> shared = new HashSet<>(titleGrams);
                shared.retainAll(bigrams(term));
                if (!shared.isEmpty()) {
                    score += 1.0 * shared.size();
                }
            }
        }
        return score;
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
}
