package com.mian02.campus.module.resource.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.ai.service.AiProviderService;
import com.mian02.campus.module.content.entity.CampusImpressionItem;
import com.mian02.campus.module.content.mapper.CampusImpressionItemMapper;
import com.mian02.campus.module.knowledge.entity.KnowledgeItem;
import com.mian02.campus.module.knowledge.mapper.KnowledgeItemMapper;
import com.mian02.campus.module.plan.entity.GrowthGoal;
import com.mian02.campus.module.plan.mapper.GrowthGoalMapper;
import com.mian02.campus.module.resource.entity.ResourceFavorite;
import com.mian02.campus.module.resource.entity.ResourceView;
import com.mian02.campus.module.resource.entity.StudyResource;
import com.mian02.campus.module.resource.mapper.ResourceFavoriteMapper;
import com.mian02.campus.module.resource.mapper.ResourceViewMapper;
import com.mian02.campus.module.resource.mapper.StudyResourceMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 资源中心（复刻 Python app/api/resources.py）：
 * 统一浏览（学习资源/知识库/校园印象/行业资讯）+ 收藏幂等 + 浏览/下载埋点 + 学习记录 + AI「为你发现」推荐流。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResourceCenterService {

    private static final List<String> INDUSTRY_KEYWORDS = List.of(
            "招聘", "就业", "实习", "行业", "竞赛", "考试", "四六级", "考研", "公务员", "证书", "创业", "技能");
    private static final Set<String> FAV_TYPES = Set.of(
            "knowledge", "announcement", "community", "campus", "papers", "agents", "opensource", "news", "study");

    private final StudyResourceMapper studyMapper;
    private final KnowledgeItemMapper knowledgeMapper;
    private final CampusImpressionItemMapper campusMapper;
    private final ResourceFavoriteMapper favoriteMapper;
    private final ResourceViewMapper viewMapper;
    private final GrowthGoalMapper goalMapper;
    private final AiProviderService providerService;
    private final UserMapper userMapper;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    // ==================== 统一浏览 ====================

    public List<Map<String, Object>> listItems(String category, String q, int page, int pageSize) {
        String cat = category == null ? "all" : category;
        if (!Set.of("all", "learning", "industry", "campus").contains(cat)) {
            throw BizException.unprocessable("category 参数不合法");
        }
        if (q != null && q.length() > 50) {
            throw BizException.unprocessable("q 最多 50 个字符");
        }
        if (page < 1 || pageSize < 1 || pageSize > 50) {
            throw BizException.unprocessable("分页参数不合法");
        }
        String keyword = q == null ? "" : q.trim();
        List<Map<String, Object>> result = new ArrayList<>();

        if (cat.equals("all") || cat.equals("learning")) {
            LambdaQueryWrapper<StudyResource> sq = new LambdaQueryWrapper<StudyResource>()
                    .eq(StudyResource::getStatus, "published");
            if (!keyword.isEmpty()) {
                sq.and(w -> w.like(StudyResource::getTitle, keyword)
                        .or().like(StudyResource::getDescription, keyword)
                        .or().like(StudyResource::getCategory, keyword));
            }
            sq.orderByDesc(StudyResource::getCreatedAt).last("LIMIT 100");
            for (StudyResource r : studyMapper.selectList(sq)) {
                result.add(studyToItem(r));
            }
            LambdaQueryWrapper<KnowledgeItem> kq = new LambdaQueryWrapper<>();
            if (!keyword.isEmpty()) {
                kq.and(w -> w.like(KnowledgeItem::getQuestion, keyword)
                        .or().like(KnowledgeItem::getAnswer, keyword)
                        .or().like(KnowledgeItem::getTags, keyword));
            }
            kq.orderByDesc(KnowledgeItem::getId).last("LIMIT 100");
            for (KnowledgeItem k : knowledgeMapper.selectList(kq)) {
                result.add(knowledgeToItem(k));
            }
        }
        if (cat.equals("all") || cat.equals("campus")) {
            LambdaQueryWrapper<CampusImpressionItem> cq = new LambdaQueryWrapper<>();
            if (!keyword.isEmpty()) {
                cq.like(CampusImpressionItem::getTitle, keyword);
            }
            cq.orderByDesc(CampusImpressionItem::getId).last("LIMIT 200");
            for (CampusImpressionItem c : campusMapper.selectList(cq)) {
                result.add(campusToItem(c));
            }
        }
        if (cat.equals("all") || cat.equals("industry")) {
            LambdaQueryWrapper<CampusImpressionItem> cq = new LambdaQueryWrapper<>();
            boolean first = true;
            for (String kw : INDUSTRY_KEYWORDS) {
                if (first) {
                    first = false;
                    cq.and(w -> w.like(CampusImpressionItem::getTitle, kw));
                } else {
                    cq.or(w -> w.like(CampusImpressionItem::getTitle, kw));
                }
            }
            cq.last("LIMIT 60");
            for (CampusImpressionItem c : campusMapper.selectList(cq)) {
                result.add(campusToItem(c));
            }
            LambdaQueryWrapper<KnowledgeItem> kq = new LambdaQueryWrapper<>();
            List<String> kws = List.of("就业", "考研", "竞赛", "证书", "四六级", "实习", "招聘");
            boolean firstK = true;
            for (String kw : kws) {
                if (firstK) {
                    firstK = false;
                    kq.and(w -> w.like(KnowledgeItem::getQuestion, kw));
                } else {
                    kq.or(w -> w.like(KnowledgeItem::getQuestion, kw));
                }
            }
            kq.last("LIMIT 40");
            for (KnowledgeItem k : knowledgeMapper.selectList(kq)) {
                result.add(knowledgeToItem(k));
            }
        }
        // 去重
        Set<String> seen = new HashSet<>();
        List<Map<String, Object>> merged = new ArrayList<>();
        for (Map<String, Object> r : result) {
            String key = r.get("item_type") + ":" + r.get("item_id");
            if (seen.add(key)) {
                merged.add(r);
            }
        }
        int start = (page - 1) * pageSize;
        if (start >= merged.size()) {
            return List.of();
        }
        int end = Math.min(start + pageSize, merged.size());
        return merged.subList(start, end);
    }

    private Map<String, Object> knowledgeToItem(KnowledgeItem k) {
        Map<String, Object> m = item("knowledge", k.getId(), k.getQuestion(), k.getCategory(),
                k.getAnswer() == null ? "" : truncate(k.getAnswer(), 120), null, "学习资源");
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("tags", k.getTags() == null ? "" : k.getTags());
        m.put("extra", extra);
        return m;
    }

    private Map<String, Object> campusToItem(CampusImpressionItem c) {
        Map<String, Object> m = item("campus", c.getId(), c.getTitle(), c.getSource(),
                c.getDate() == null ? "" : c.getDate(), c.getUrl(), "校园信息");
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("college_key", c.getCollegeKey() == null ? "" : c.getCollegeKey());
        extra.put("date", c.getDate() == null ? "" : c.getDate());
        m.put("extra", extra);
        return m;
    }

    private Map<String, Object> studyToItem(StudyResource r) {
        String link = r.getLinkUrl() != null && !r.getLinkUrl().isEmpty() ? r.getLinkUrl() : r.getFileUrl();
        Map<String, Object> m = item("study", r.getId(), r.getTitle(), r.getCategory(),
                r.getDescription() == null ? "" : r.getDescription(), link, "学习资源");
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("resource_type", r.getResourceType());
        extra.put("cover_url", r.getCoverUrl());
        m.put("extra", extra);
        return m;
    }

    private static Map<String, Object> item(String type, Integer id, String title, String category,
                                            String summary, String link, String source) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("item_type", type);
        m.put("item_id", id);
        m.put("title", title);
        m.put("category", category);
        m.put("summary", summary);
        m.put("link", link);
        m.put("source", source);
        m.put("extra", new LinkedHashMap<>());
        return m;
    }

    // ==================== 收藏 ====================

    public List<Map<String, Object>> favorites(long userId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ResourceFavorite f : favoriteMapper.selectList(new LambdaQueryWrapper<ResourceFavorite>()
                .eq(ResourceFavorite::getUserId, userId).orderByDesc(ResourceFavorite::getCreatedAt).last("LIMIT 200"))) {
            out.add(favoriteOut(f));
        }
        return out;
    }

    public Map<String, Object> createFavorite(long userId, Map<String, Object> body) {
        String itemType = body.get("item_type") == null ? "" : String.valueOf(body.get("item_type"));
        Integer itemId = toInt(body.get("item_id"));
        if (!FAV_TYPES.contains(itemType)) {
            throw BizException.badRequest("不支持的资源类型");
        }
        if (itemId == null) {
            throw BizException.unprocessable("item_id 不能为空");
        }
        ResourceFavorite exists = favoriteMapper.selectOne(new LambdaQueryWrapper<ResourceFavorite>()
                .eq(ResourceFavorite::getUserId, userId).eq(ResourceFavorite::getItemType, itemType)
                .eq(ResourceFavorite::getItemId, itemId).last("LIMIT 1"));
        if (exists != null) {
            return favoriteOut(exists);
        }
        String title = body.get("title") == null ? "" : String.valueOf(body.get("title"));
        String category = body.get("category") == null ? null : String.valueOf(body.get("category"));
        String summary = body.get("summary") == null ? null : String.valueOf(body.get("summary"));
        String link = body.get("link") == null ? null : String.valueOf(body.get("link"));
        if ("study".equals(itemType)) {
            StudyResource sr = studyMapper.selectById(itemId);
            if (sr == null) {
                throw BizException.notFound("学习资源不存在");
            }
            title = sr.getTitle();
            category = sr.getCategory();
            summary = sr.getDescription();
            link = sr.getLinkUrl() != null && !sr.getLinkUrl().isEmpty() ? sr.getLinkUrl() : sr.getFileUrl();
        }
        ResourceFavorite fav = new ResourceFavorite();
        fav.setUserId((int) userId);
        fav.setItemType(itemType);
        fav.setItemId(itemId);
        fav.setTitle(title.length() > 200 ? title.substring(0, 200) : title);
        fav.setCategory(category);
        fav.setSummary(summary == null ? null : (summary.length() > 500 ? summary.substring(0, 500) : summary));
        fav.setLink(link);
        favoriteMapper.insert(fav);
        return favoriteOut(favoriteMapper.selectById(fav.getId()));
    }

    public Map<String, Object> deleteFavorite(long userId, int favId) {
        ResourceFavorite fav = favoriteMapper.selectOne(new LambdaQueryWrapper<ResourceFavorite>()
                .eq(ResourceFavorite::getId, favId).eq(ResourceFavorite::getUserId, userId).last("LIMIT 1"));
        if (fav == null) {
            throw BizException.notFound("收藏不存在");
        }
        favoriteMapper.deleteById(favId);
        return Map.of("message", "deleted");
    }

    private Map<String, Object> favoriteOut(ResourceFavorite f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", f.getId());
        m.put("item_type", f.getItemType());
        m.put("item_id", f.getItemId());
        m.put("title", f.getTitle());
        m.put("category", f.getCategory());
        m.put("summary", f.getSummary());
        m.put("link", f.getLink());
        m.put("created_at", f.getCreatedAt());
        return m;
    }

    // ==================== 埋点 / 历史 ====================

    public Map<String, Object> track(long userId, Map<String, Object> body) {
        String itemType = body.get("item_type") == null ? "study" : String.valueOf(body.get("item_type"));
        if (itemType.length() > 20) {
            throw BizException.unprocessable("item_type 最多 20 个字符");
        }
        Integer itemId = toInt(body.get("item_id"));
        if (itemId == null) {
            throw BizException.unprocessable("item_id 不能为空");
        }
        String action = body.get("action") == null ? "view" : String.valueOf(body.get("action"));
        if (action.length() > 20) {
            throw BizException.unprocessable("action 最多 20 个字符");
        }
        if (!Set.of("view", "download", "favorite").contains(action)) {
            throw BizException.badRequest("不支持的动作");
        }
        Integer duration = toInt(body.get("duration_seconds"));
        if (duration == null) {
            duration = 0;
        }
        if (duration < 0 || duration > 86400) {
            throw BizException.unprocessable("duration_seconds 需在 0-86400 之间");
        }
        int viewCount = 0;
        int downloadCount = 0;
        if ("study".equals(itemType)) {
            StudyResource sr = studyMapper.selectById(itemId);
            if (sr == null) {
                throw BizException.notFound("学习资源不存在");
            }
            if ("view".equals(action)) {
                studyMapper.update(null, new LambdaUpdateWrapper<StudyResource>()
                        .eq(StudyResource::getId, itemId)
                        .setSql("view_count = COALESCE(view_count, 0) + 1"));
            } else if ("download".equals(action)) {
                studyMapper.update(null, new LambdaUpdateWrapper<StudyResource>()
                        .eq(StudyResource::getId, itemId)
                        .setSql("download_count = COALESCE(download_count, 0) + 1"));
            }
            StudyResource fresh = studyMapper.selectById(itemId);
            viewCount = fresh.getViewCount() == null ? 0 : fresh.getViewCount();
            downloadCount = fresh.getDownloadCount() == null ? 0 : fresh.getDownloadCount();
        }
        ResourceView view = new ResourceView();
        view.setUserId((int) userId);
        view.setItemType(itemType);
        view.setItemId(itemId);
        view.setAction(action);
        view.setDurationSeconds(duration);
        viewMapper.insert(view);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("view_count", viewCount);
        out.put("download_count", downloadCount);
        return out;
    }

    public List<Map<String, Object>> history(long userId, int limit) {
        int lim = Math.max(1, Math.min(200, limit));
        List<ResourceView> rows = viewMapper.selectList(new LambdaQueryWrapper<ResourceView>()
                .eq(ResourceView::getUserId, userId).orderByDesc(ResourceView::getCreatedAt).last("LIMIT " + lim));
        Map<Integer, String> studyTitles = new LinkedHashMap<>();
        List<Integer> studyIds = rows.stream().filter(r -> "study".equals(r.getItemType())).map(ResourceView::getItemId).distinct().toList();
        if (!studyIds.isEmpty()) {
            for (StudyResource sr : studyMapper.selectList(new LambdaQueryWrapper<StudyResource>()
                    .select(StudyResource::getId, StudyResource::getTitle).in(StudyResource::getId, studyIds))) {
                studyTitles.put(sr.getId(), sr.getTitle());
            }
        }
        Map<Integer, String> kbTitles = new LinkedHashMap<>();
        List<Integer> kbIds = rows.stream().filter(r -> "knowledge".equals(r.getItemType())).map(ResourceView::getItemId).distinct().toList();
        if (!kbIds.isEmpty()) {
            for (KnowledgeItem k : knowledgeMapper.selectList(new LambdaQueryWrapper<KnowledgeItem>()
                    .select(KnowledgeItem::getId, KnowledgeItem::getQuestion).in(KnowledgeItem::getId, kbIds))) {
                kbTitles.put(k.getId(), k.getQuestion());
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (ResourceView r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("item_type", r.getItemType());
            m.put("item_id", r.getItemId());
            m.put("action", r.getAction());
            m.put("duration_seconds", r.getDurationSeconds());
            String title = null;
            if ("study".equals(r.getItemType())) {
                title = studyTitles.get(r.getItemId());
            } else if ("knowledge".equals(r.getItemType())) {
                title = kbTitles.get(r.getItemId());
            }
            m.put("title", title != null ? title : "资源 #" + r.getItemId());
            m.put("created_at", r.getCreatedAt());
            out.add(m);
        }
        return out;
    }

    // ==================== AI 推荐流 ====================

    public List<Map<String, Object>> recommendFor(long userId, int limit) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return recommend(user, limit);
    }

    public List<Map<String, Object>> recommend(User user, int limit) {
        if (limit < 1 || limit > 12) {
            throw BizException.unprocessable("limit 需在 1-12 之间");
        }
        List<Map<String, Object>> candidates = buildCandidates();
        List<String> keywords = profileKeywords(user);
        try {
            List<Map<String, Object>> picked = llmRecommend(candidates, keywords, limit);
            if (picked != null && !picked.isEmpty()) {
                return picked;
            }
        } catch (Exception e) {
            log.debug("资源推荐 LLM 调用失败，回退规则推荐: {}", e.getMessage());
        }
        return fallbackRecommend(candidates, keywords, limit);
    }

    private List<Map<String, Object>> buildCandidates() {
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (StudyResource sr : studyMapper.selectList(new LambdaQueryWrapper<StudyResource>()
                .eq(StudyResource::getStatus, "published").orderByDesc(StudyResource::getCreatedAt).last("LIMIT 20"))) {
            candidates.add(studyToItem(sr));
        }
        for (KnowledgeItem k : knowledgeMapper.selectList(new LambdaQueryWrapper<KnowledgeItem>()
                .orderByDesc(KnowledgeItem::getId).last("LIMIT 20"))) {
            candidates.add(knowledgeToItem(k));
        }
        for (CampusImpressionItem c : campusMapper.selectList(new LambdaQueryWrapper<CampusImpressionItem>()
                .orderByDesc(CampusImpressionItem::getId).last("LIMIT 20"))) {
            candidates.add(campusToItem(c));
        }
        LambdaQueryWrapper<CampusImpressionItem> cq = new LambdaQueryWrapper<>();
        boolean first = true;
        for (String kw : INDUSTRY_KEYWORDS) {
            if (first) {
                first = false;
                cq.and(w -> w.like(CampusImpressionItem::getTitle, kw));
            } else {
                cq.or(w -> w.like(CampusImpressionItem::getTitle, kw));
            }
        }
        cq.last("LIMIT 15");
        for (CampusImpressionItem c : campusMapper.selectList(cq)) {
            candidates.add(campusToItem(c));
        }
        Set<String> seen = new HashSet<>();
        List<Map<String, Object>> merged = new ArrayList<>();
        for (Map<String, Object> r : candidates) {
            String key = r.get("item_type") + ":" + r.get("item_id");
            if (seen.add(key)) {
                merged.add(r);
            }
        }
        return merged.size() > 45 ? merged.subList(0, 45) : merged;
    }

    private List<String> profileKeywords(User user) {
        Set<String> keywords = new LinkedHashSet<>();
        try {
            if (user.getSkillsJson() != null && !user.getSkillsJson().isBlank()) {
                JsonNode raw = objectMapper.readTree(user.getSkillsJson());
                JsonNode skills = raw.path("skills");
                if (skills.isArray()) {
                    for (JsonNode s : skills) {
                        keywords.add(s.isObject() ? s.path("name").asText("") : s.asText(""));
                    }
                }
                JsonNode interests = raw.path("interests");
                if (interests.isArray()) {
                    for (JsonNode i : interests) {
                        keywords.add(i.asText(""));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        for (GrowthGoal g : goalMapper.selectList(new LambdaQueryWrapper<GrowthGoal>()
                .eq(GrowthGoal::getStudentId, user.getId()))) {
            if (g.getTitle() != null) keywords.add(g.getTitle());
            if (g.getGoalType() != null) keywords.add(g.getGoalType());
        }
        List<String> out = new ArrayList<>();
        for (String k : keywords) {
            if (k != null && k.length() > 1) {
                out.add(k);
            }
        }
        return out;
    }

    private List<Map<String, Object>> fallbackRecommend(List<Map<String, Object>> candidates, List<String> keywords, int limit) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            order.add(i);
        }
        Map<Integer, Integer> scores = new LinkedHashMap<>();
        for (int idx : order) {
            Map<String, Object> r = candidates.get(idx);
            int score = candidates.size() - idx;
            String text = (str(r.get("title")) + " " + str(r.get("category")) + " " + str(r.get("summary"))).toLowerCase(Locale.ROOT);
            for (String kw : keywords) {
                if (!kw.isEmpty() && text.contains(kw.toLowerCase(Locale.ROOT))) {
                    score += 40;
                }
            }
            scores.put(idx, score);
        }
        order.sort((a, b) -> Integer.compare(scores.get(b), scores.get(a)));
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, order.size()); i++) {
            Map<String, Object> r = candidates.get(order.get(i));
            String titleSummary = (str(r.get("title")) + str(r.get("summary"))).toLowerCase(Locale.ROOT);
            String kwHit = null;
            for (String kw : keywords) {
                if (!kw.isEmpty() && titleSummary.contains(kw.toLowerCase(Locale.ROOT))) {
                    kwHit = kw;
                    break;
                }
            }
            String reason;
            if (kwHit != null) {
                reason = "匹配你的「" + kwHit + "」方向，建议收藏";
            } else if ("校园信息".equals(r.get("source"))) {
                reason = "校园最新动态，值得关注";
            } else {
                reason = "热门学习资源，可提升技能储备";
            }
            Map<String, Object> item = new LinkedHashMap<>(r);
            item.put("reason", reason);
            out.add(item);
        }
        return out;
    }

    private List<Map<String, Object>> llmRecommend(List<Map<String, Object>> candidates, List<String> keywords, int limit) throws Exception {
        AiProviderService.ResolvedProvider cfg = providerService.resolveChat();
        if (!cfg.hasKey() || cfg.baseUrl() == null || cfg.baseUrl().isBlank()) {
            throw new RuntimeException("未配置 LLM");
        }
        StringBuilder pool = new StringBuilder();
        int n = Math.min(30, candidates.size());
        for (int i = 0; i < n; i++) {
            Map<String, Object> r = candidates.get(i);
            pool.append('[').append(i).append("] type=").append(r.get("item_type"))
                    .append(" title=").append(truncate(str(r.get("title")), 80))
                    .append(" category=").append(str(r.get("category")))
                    .append(" summary=").append(truncate(str(r.get("summary")), 60)).append('\n');
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.model());
        body.put("messages", List.of(
                Map.of("role", "system", "content",
                        "你是校园资源推荐助手。根据学生画像关键词和候选资源池，挑选最合适的资源。只输出 JSON，格式：{\"items\":[{\"index\":数字,\"reason\":\"推荐理由\"}]}，index 必须是候选池中的编号。"),
                Map.of("role", "user", "content",
                        "画像关键词：" + String.join("、", keywords) + "\n候选池：\n" + pool + "最多返回 " + limit + " 条。")));
        body.put("temperature", 0.4);
        HttpRequest req = HttpRequest.newBuilder(URI.create(cfg.baseUrl().replaceAll("/+$", "") + "/chat/completions"))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + cfg.apiKey().trim())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() >= 400) {
            throw new RuntimeException("HTTP " + resp.statusCode());
        }
        String content = objectMapper.readTree(resp.body()).path("choices").path(0).path("message").path("content").asText("");
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end < start) {
            throw new RuntimeException("无 JSON 输出");
        }
        JsonNode data = objectMapper.readTree(content.substring(start, end + 1));
        List<Map<String, Object>> picked = new ArrayList<>();
        for (JsonNode it : data.path("items")) {
            int idx = it.path("index").asInt(-1);
            String reason = it.path("reason").asText("").trim();
            if (reason.isEmpty()) {
                reason = "为你精选的内容";
            }
            if (idx >= 0 && idx < candidates.size()) {
                Map<String, Object> item = new LinkedHashMap<>(candidates.get(idx));
                item.put("reason", reason);
                picked.add(item);
            }
            if (picked.size() >= limit) {
                break;
            }
        }
        return picked;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static Integer toInt(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return (int) Double.parseDouble(String.valueOf(o).trim());
        } catch (Exception e) {
            return null;
        }
    }
}
