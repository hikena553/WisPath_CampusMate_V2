package com.mian02.campus.module.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.huaban.analysis.jieba.JiebaSegmenter;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.crypto.CryptoService;
import com.mian02.campus.infra.storage.FileStorageService;
import com.mian02.campus.infra.vector.PgVectorStore;
import com.mian02.campus.module.ai.service.AiProviderService;
import com.mian02.campus.module.content.entity.ExternalFeedItem;
import com.mian02.campus.module.content.mapper.ExternalFeedItemMapper;
import com.mian02.campus.module.knowledge.entity.Document;
import com.mian02.campus.module.knowledge.entity.DocumentChunk;
import com.mian02.campus.module.knowledge.entity.KnowledgeItem;
import com.mian02.campus.module.knowledge.mapper.DocumentChunkMapper;
import com.mian02.campus.module.knowledge.mapper.DocumentMapper;
import com.mian02.campus.module.knowledge.mapper.KnowledgeItemMapper;
import com.mian02.campus.module.resource.entity.StudyResource;
import com.mian02.campus.module.resource.mapper.StudyResourceMapper;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 知识库服务（1:1 复刻 Python app/services/knowledge_service.py）：
 * - 文档解析（PDFBox / POI / TXT / jsoup URL）、500 字滑窗分块、向量缓存
 * - jieba 分词 + 关键词检索 + 向量余弦检索（≥0.3）+ RRF 融合 + 已审核资讯/学习资源召回
 * - 向量模型配置：管理端 system_settings（embedding_model/base_url/api_key）> 环境变量；
 *   若管理端配置了 EMBEDDING 能力的服务商路由，则优先走服务商配置。
 * - pgvector（可选）：campus.pg.enabled=true 时双写 vector_chunks，检索可走 PG。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeService {

    public static final String DEFAULT_EMBEDDING_MODEL = "qwen3.7-text-embedding";
    private static final Set<String> STOPWORDS = Set.of(
            "的", "了", "吗", "呢", "啊", "吧", "呀", "是", "我", "你", "他", "她", "它",
            "在", "有", "和", "与", "及", "或", "就", "都", "而", "也", "很", "一个",
            "怎么", "如何", "什么", "哪个", "请问", "一下", "可以", "需要", "没有", "这个");
    private static final String URL_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0 Safari/537.36";
    private static final int URL_TEXT_LIMIT = 200_000;

    private final KnowledgeItemMapper knowledgeMapper;
    private final DocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;
    private final ExternalFeedItemMapper feedMapper;
    private final StudyResourceMapper resourceMapper;
    private final UserMapper userMapper;
    private final SystemSettingMapper settingMapper;
    private final CryptoService cryptoService;
    private final AiProviderService providerService;
    private final FileStorageService storage;
    private final PgVectorStore pgVectorStore;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private final JiebaSegmenter segmenter = new JiebaSegmenter();

    @Value("${campus.ai.dashscope-api-key:}")
    private String envDashscopeApiKey;
    @Value("${campus.ai.llm-api-key:}")
    private String envLlmApiKey;
    @Value("${campus.ai.llm-base-url:}")
    private String envLlmBaseUrl;

    // ==================== 分词 ====================

    public String getSegmenterName() {
        // 与 Python get_segmenter_name()（jieba.__version__）保持一致
        return "jieba 0.42.1";
    }

    public List<String> segmentQuery(String text) {
        String t = text == null ? "" : text.replace("？", "").replace("?", "").replace("！", "").replace("!", "").trim();
        if (t.isEmpty()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        try {
            for (String tok : segmenter.sentenceProcess(t)) {
                String w = tok == null ? "" : tok.trim();
                if (w.length() > 1 && !STOPWORDS.contains(w)) {
                    tokens.add(w);
                }
            }
        } catch (Throwable e) {
            for (String w : t.split("\\s+")) {
                if (w.length() > 1) {
                    tokens.add(w);
                }
            }
        }
        if (tokens.isEmpty()) {
            tokens.add(t.length() > 10 ? t.substring(0, 10) : t);
        }
        return tokens.size() > 10 ? tokens.subList(0, 10) : tokens;
    }

    // ==================== 向量模型配置 ====================

    public Map<String, Object> getEmbeddingConfig() {
        String model = setting("embedding_model");
        String base = stripSlash(setting("embedding_base_url"));
        String key = setting("embedding_api_key");
        if (cryptoService.isEncrypted(key)) {
            key = cryptoService.decryptValue(key);
        }
        if (key == null || key.isBlank()) {
            key = firstNonBlank(envDashscopeApiKey, envLlmApiKey);
        }
        if (base == null || base.isBlank()) {
            base = stripSlash(envLlmBaseUrl);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("model", firstNonBlank(model, DEFAULT_EMBEDDING_MODEL));
        out.put("base_url", base == null ? "" : base);
        out.put("api_key", key == null ? "" : key.trim());
        out.put("configured", !(key == null || key.isBlank()) && !(base == null || base.isBlank()));
        return out;
    }

    public String getEmbeddingModel() {
        Map<String, Object> cfg = getEmbeddingConfig();
        if (Boolean.TRUE.equals(cfg.get("configured"))) {
            return (String) cfg.get("model");
        }
        // 兼容：若管理端配置了 EMBEDDING 服务商路由，即使旧配置未设密钥也可用
        AiProviderService.ResolvedProvider rp = providerService.resolveEmbedding();
        if (rp.profileId() > 0 && rp.hasKey() && rp.baseUrl() != null && !rp.baseUrl().isBlank()) {
            return (String) cfg.get("model");
        }
        return null;
    }

    public List<double[]> embedTexts(List<String> texts, List<String> errOut) {
        if (texts == null || texts.isEmpty()) {
            return null;
        }
        // 管理端配置了 EMBEDDING 服务商路由时走服务商（ccswitch 生效点之一）
        AiProviderService.ResolvedProvider rp = providerService.resolveEmbedding();
        String model;
        String base;
        String key;
        if (rp.profileId() > 0 && rp.hasKey() && rp.baseUrl() != null && !rp.baseUrl().isBlank()) {
            model = rp.model() == null || rp.model().isBlank() ? DEFAULT_EMBEDDING_MODEL : rp.model();
            base = rp.baseUrl();
            key = rp.apiKey();
        } else {
            Map<String, Object> cfg = getEmbeddingConfig();
            if (!Boolean.TRUE.equals(cfg.get("configured"))) {
                if (errOut != null) {
                    errOut.add("未配置向量模型密钥（请设置 DASHSCOPE_API_KEY 或在管理端配置）");
                }
                return null;
            }
            model = (String) cfg.get("model");
            base = (String) cfg.get("base_url");
            key = (String) cfg.get("api_key");
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("input", texts);
            HttpRequest req = HttpRequest.newBuilder(URI.create(stripSlash(base) + "/embeddings"))
                    .timeout(Duration.ofSeconds(30))
                    .header("Authorization", "Bearer " + key.trim())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new RuntimeException("HTTP " + resp.statusCode() + ": " + truncate(resp.body(), 200));
            }
            JsonNode data = objectMapper.readTree(resp.body()).path("data");
            List<IndexedVector> indexed = new ArrayList<>();
            if (data.isArray()) {
                int i = 0;
                for (JsonNode item : data) {
                    JsonNode emb = item.path("embedding");
                    if (!emb.isArray() || emb.isEmpty()) {
                        i++;
                        continue;
                    }
                    double[] vec = new double[emb.size()];
                    for (int j = 0; j < emb.size(); j++) {
                        vec[j] = emb.get(j).asDouble();
                    }
                    indexed.add(new IndexedVector(item.path("index").asInt(i), vec));
                    i++;
                }
            }
            indexed.sort(Comparator.comparingInt(IndexedVector::index));
            List<double[]> vectors = new ArrayList<>();
            for (IndexedVector iv : indexed) {
                vectors.add(iv.vector());
            }
            return vectors.isEmpty() ? null : vectors;
        } catch (Exception e) {
            log.warn("文本向量模型调用失败（{}）：{}，本次检索降级为关键词模式", model, e.getMessage());
            if (errOut != null) {
                errOut.add(model + " @ " + base + ": " + e.getMessage());
            }
            return null;
        }
    }

    private record IndexedVector(int index, double[] vector) {
    }

    public static double cosine(double[] a, double[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0.0;
        }
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return (na > 0 && nb > 0) ? dot / (Math.sqrt(na) * Math.sqrt(nb)) : 0.0;
    }

    private double[] chunkEmbedding(DocumentChunk chunk) {
        String raw = chunk.getEmbeddingJson();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(raw);
            if (!node.isArray() || node.isEmpty()) {
                return null;
            }
            double[] vec = new double[node.size()];
            for (int i = 0; i < node.size(); i++) {
                vec[i] = node.get(i).asDouble();
            }
            return vec;
        } catch (Exception e) {
            return null;
        }
    }

    public long countIndexedChunks() {
        return chunkMapper.selectCount(new LambdaQueryWrapper<DocumentChunk>().isNotNull(DocumentChunk::getEmbeddingJson));
    }

    public Map<String, Object> getIndexStatus() {
        long totalChunks = chunkMapper.selectCount(null);
        long indexed = countIndexedChunks();
        String model = getEmbeddingModel();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("segmenter", getSegmenterName());
        out.put("embedding_model", model);
        out.put("embedding_configured", model != null);
        out.put("qa_count", knowledgeMapper.selectCount(null));
        out.put("document_count", documentMapper.selectCount(null));
        out.put("total_chunks", totalChunks);
        out.put("indexed_chunks", indexed);
        out.put("index_coverage", totalChunks > 0 ? (Object) (Math.round(indexed * 1000.0 / totalChunks) / 10.0) : (Object) 0);
        return out;
    }

    // ==================== 检索 ====================

    public record SearchResult(List<Map<String, Object>> hits, Map<String, Object> meta) {
    }

    public SearchResult searchForUser(Long userId, String query, int limit) {
        User user = userId == null ? null : userMapper.selectById(userId);
        return searchKnowledge(query, limit, user);
    }

    public SearchResult searchKnowledge(String query, int limit, User user) {
        long t0 = System.currentTimeMillis();
        String expansion = profileExpansion(user);
        String searchText = (query + " " + expansion).trim();
        List<String> keywords = segmentQuery(searchText);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("engine", "smart-campus-rag");
        meta.put("segmenter", getSegmenterName());
        meta.put("segment_tokens", keywords);
        meta.put("retrieval", "hybrid");
        meta.put("profile_expanded", !expansion.isEmpty());
        meta.put("embedding_model", getEmbeddingModel());
        meta.put("indexed_chunks", countIndexedChunks());
        meta.put("note", "");
        meta.put("elapsed_ms", 0);

        List<Map<String, Object>> keywordResults = keywordSearch(keywords, limit * 2);
        VectorSearchOut vecOut = vectorSearch(searchText, limit * 2);
        if (!vecOut.note().isEmpty()) {
            meta.put("note", vecOut.note());
        }

        Map<String, Map<String, Object>> ranked = new LinkedHashMap<>();
        Map<String, Double> rrfScores = new HashMap<>();
        for (List<Map<String, Object>> rows : List.of(keywordResults, vecOut.results())) {
            int rank = 0;
            for (Map<String, Object> item : rows) {
                String key = item.get("type") + ":" + firstNonNull(item.get("document_id"), item.get("id"), item.get("chunk_id"));
                double score = 1.0 / (60 + rank + 1);
                rank++;
                if (ranked.containsKey(key)) {
                    rrfScores.merge(key, score, Double::sum);
                } else {
                    Map<String, Object> copy = new LinkedHashMap<>(item);
                    ranked.put(key, copy);
                    rrfScores.put(key, score);
                }
            }
        }
        for (Map<String, Object> item : externalHits(keywords, limit)) {
            String key = item.get("type") + ":" + item.get("id");
            ranked.put(key, new LinkedHashMap<>(item));
            rrfScores.put(key, 1.0 / 61);
        }
        List<Map.Entry<String, Double>> order = new ArrayList<>(rrfScores.entrySet());
        order.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        List<Map<String, Object>> merged = new ArrayList<>();
        for (Map.Entry<String, Double> e : order) {
            Map<String, Object> item = ranked.get(e.getKey());
            if (item == null) {
                continue;
            }
            item.put("score", round4(e.getValue()));
            item.remove("rrf");
            merged.add(item);
            if (merged.size() >= limit) {
                break;
            }
        }
        meta.put("elapsed_ms", (int) (System.currentTimeMillis() - t0));
        return new SearchResult(merged, meta);
    }

    private record VectorSearchOut(List<Map<String, Object>> results, String note) {
    }

    private List<Map<String, Object>> keywordSearch(List<String> keywords, int limit) {
        List<Map<String, Object>> results = new ArrayList<>();
        if (keywords.isEmpty() || limit <= 0) {
            return results;
        }
        List<String> kws = keywords.size() > 5 ? keywords.subList(0, 5) : keywords;
        LambdaQueryWrapper<KnowledgeItem> q = new LambdaQueryWrapper<>();
        buildOrLike(q, kws, true);
        q.last("LIMIT " + limit);
        for (KnowledgeItem item : knowledgeMapper.selectList(q)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "qa");
            m.put("id", item.getId());
            m.put("category", item.getCategory());
            m.put("question", item.getQuestion());
            m.put("answer", item.getAnswer());
            m.put("score", null);
            results.add(m);
        }
        if (results.size() < limit) {
            List<String> ckws = keywords.size() > 3 ? keywords.subList(0, 3) : keywords;
            LambdaQueryWrapper<DocumentChunk> cq = new LambdaQueryWrapper<>();
            boolean first = true;
            for (String kw : ckws) {
                if (first) {
                    first = false;
                    cq.and(w -> w.like(DocumentChunk::getContent, kw));
                } else {
                    cq.or(w -> w.like(DocumentChunk::getContent, kw));
                }
            }
            cq.last("LIMIT " + (limit - results.size()));
            for (DocumentChunk chunk : chunkMapper.selectList(cq)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("type", "document");
                m.put("content", truncate(chunk.getContent(), 500));
                m.put("document_id", chunk.getDocumentId());
                m.put("chunk_id", chunk.getId());
                m.put("chunk_index", chunk.getChunkIndex());
                m.put("score", null);
                results.add(m);
            }
        }
        return results;
    }

    private void buildOrLike(LambdaQueryWrapper<KnowledgeItem> q, List<String> kws, boolean includeTags) {
        boolean first = true;
        for (String kw : kws) {
            if (first) {
                first = false;
                q.and(w -> {
                    w.like(KnowledgeItem::getQuestion, kw).or().like(KnowledgeItem::getAnswer, kw);
                    if (includeTags) {
                        w.or().like(KnowledgeItem::getTags, kw);
                    }
                });
            } else {
                q.or(w -> {
                    w.like(KnowledgeItem::getQuestion, kw).or().like(KnowledgeItem::getAnswer, kw);
                    if (includeTags) {
                        w.or().like(KnowledgeItem::getTags, kw);
                    }
                });
            }
        }
    }

    private VectorSearchOut vectorSearch(String queryText, int limit) {
        String model = getEmbeddingModel();
        if (model == null) {
            return new VectorSearchOut(List.of(), "未配置向量模型密钥（DASHSCOPE_API_KEY / LLM_API_KEY）");
        }
        List<double[]> qVecs = embedTexts(List.of(queryText), null);
        if (qVecs == null || qVecs.isEmpty()) {
            return new VectorSearchOut(List.of(), "向量模型调用失败，本次检索降级为关键词模式");
        }
        double[] qVec = qVecs.get(0);

        // 若开启 pgvector，优先用 PG HNSW 检索；失败回退 MySQL JSON 余弦（Python 行为）
        if (pgVectorStore.isEnabled()) {
            List<PgVectorStore.VectorHit> pgHits = pgVectorStore.search(qVec, limit, 0.3);
            if (!pgHits.isEmpty()) {
                List<Map<String, Object>> results = new ArrayList<>();
                for (PgVectorStore.VectorHit hit : pgHits) {
                    DocumentChunk chunk = chunkMapper.selectById((int) hit.chunkId());
                    if (chunk == null) {
                        continue;
                    }
                    results.add(chunkHitMap(chunk, round4(hit.score())));
                }
                return new VectorSearchOut(results, "");
            }
        }

        List<DocumentChunk> chunks = chunkMapper.selectList(new LambdaQueryWrapper<DocumentChunk>()
                .isNotNull(DocumentChunk::getEmbeddingJson));
        if (chunks.isEmpty()) {
            return new VectorSearchOut(List.of(), "知识库尚未建立向量索引，请在管理端「文档管理」中执行重建索引");
        }
        List<Map.Entry<Double, DocumentChunk>> scored = new ArrayList<>();
        for (DocumentChunk chunk : chunks) {
            double[] vec = chunkEmbedding(chunk);
            if (vec == null) {
                continue;
            }
            double score = cosine(qVec, vec);
            if (score >= 0.3) {
                scored.add(Map.entry(score, chunk));
            }
        }
        scored.sort((a, b) -> Double.compare(b.getKey(), a.getKey()));
        List<Map<String, Object>> results = new ArrayList<>();
        for (Map.Entry<Double, DocumentChunk> e : scored) {
            results.add(chunkHitMap(e.getValue(), round4(e.getKey())));
            if (results.size() >= limit) {
                break;
            }
        }
        return new VectorSearchOut(results, "");
    }

    private Map<String, Object> chunkHitMap(DocumentChunk chunk, double score) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "document");
        m.put("content", truncate(chunk.getContent(), 500));
        m.put("document_id", chunk.getDocumentId());
        m.put("chunk_id", chunk.getId());
        m.put("chunk_index", chunk.getChunkIndex());
        m.put("score", score);
        return m;
    }

    private String profileExpansion(User user) {
        if (user == null) {
            return "";
        }
        List<String> bits = new ArrayList<>();
        for (String v : new String[]{user.getCollege(), user.getDepartment(), user.getGrade(), user.getEducation()}) {
            if (v != null && !v.isBlank()) {
                bits.add(v);
            }
        }
        try {
            if (user.getSkillsJson() != null && !user.getSkillsJson().isBlank()) {
                JsonNode node = objectMapper.readTree(user.getSkillsJson());
                JsonNode interests = node.path("interests");
                if (interests.isArray()) {
                    int i = 0;
                    for (JsonNode n : interests) {
                        if (i >= 8) {
                            break;
                        }
                        bits.add(n.asText());
                        i++;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return String.join(" ", bits);
    }

    private List<Map<String, Object>> externalHits(List<String> keywords, int limit) {
        if (keywords.isEmpty()) {
            return List.of();
        }
        List<String> kws = keywords.size() > 6 ? keywords.subList(0, 6) : keywords;
        int per = Math.max(1, limit / 2);
        LambdaQueryWrapper<ExternalFeedItem> fq = new LambdaQueryWrapper<ExternalFeedItem>()
                .eq(ExternalFeedItem::getReviewStatus, "approved");
        boolean first = true;
        for (String kw : kws) {
            if (first) {
                first = false;
                fq.and(w -> w.like(ExternalFeedItem::getTitle, kw));
            } else {
                fq.or(w -> w.like(ExternalFeedItem::getTitle, kw));
            }
        }
        fq.orderByDesc(ExternalFeedItem::getPublishedAt).last("LIMIT " + per);
        List<ExternalFeedItem> feedRows = feedMapper.selectList(fq);

        LambdaQueryWrapper<StudyResource> rq = new LambdaQueryWrapper<StudyResource>()
                .eq(StudyResource::getStatus, "published");
        boolean firstR = true;
        for (String kw : kws) {
            if (firstR) {
                firstR = false;
                rq.and(w -> w.like(StudyResource::getTitle, kw));
            } else {
                rq.or(w -> w.like(StudyResource::getTitle, kw));
            }
        }
        rq.orderByDesc(StudyResource::getCreatedAt).last("LIMIT " + per);
        List<StudyResource> resourceRows = resourceMapper.selectList(rq);

        List<Map<String, Object>> hits = new ArrayList<>();
        for (ExternalFeedItem r : feedRows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "feed");
            m.put("id", r.getId());
            m.put("title", r.getTitle());
            m.put("content", truncate(r.getSummary() != null && !r.getSummary().isEmpty() ? r.getSummary() : r.getTitle(), 400));
            m.put("url", r.getLink());
            m.put("score", 0.7);
            hits.add(m);
        }
        for (StudyResource r : resourceRows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "study");
            m.put("id", r.getId());
            m.put("title", r.getTitle());
            m.put("content", truncate(r.getDescription() != null && !r.getDescription().isEmpty() ? r.getDescription() : r.getTitle(), 400));
            m.put("url", r.getLinkUrl() != null && !r.getLinkUrl().isEmpty() ? r.getLinkUrl() : r.getFileUrl());
            m.put("score", 0.68);
            hits.add(m);
        }
        return hits;
    }

    // ==================== 知识库问答对 CRUD ====================

    public Map<String, Object> listKnowledgeItems(String category, String search, int page, int pageSize) {
        LambdaQueryWrapper<KnowledgeItem> q = new LambdaQueryWrapper<>();
        if (category != null && !category.isBlank()) {
            q.eq(KnowledgeItem::getCategory, category);
        }
        if (search != null && !search.isBlank()) {
            String s = search.trim();
            q.and(w -> w.like(KnowledgeItem::getQuestion, s).or().like(KnowledgeItem::getAnswer, s).or().like(KnowledgeItem::getTags, s));
        }
        long total = knowledgeMapper.selectCount(q);
        q.orderByAsc(KnowledgeItem::getId).last("LIMIT " + pageSize + " OFFSET " + ((page - 1) * pageSize));
        List<Map<String, Object>> items = new ArrayList<>();
        for (KnowledgeItem item : knowledgeMapper.selectList(q)) {
            items.add(knowledgeOut(item));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("total_pages", (total + pageSize - 1) / pageSize);
        return out;
    }

    public Map<String, Object> createKnowledgeItem(String category, String question, String answer, String tags) {
        KnowledgeItem item = new KnowledgeItem();
        item.setCategory(category);
        item.setQuestion(question);
        item.setAnswer(answer);
        item.setTags(tags);
        knowledgeMapper.insert(item);
        return knowledgeOut(knowledgeMapper.selectById(item.getId()));
    }

    public Map<String, Object> updateKnowledgeItem(int id, Map<String, Object> body) {
        KnowledgeItem item = knowledgeMapper.selectById(id);
        if (item == null) {
            throw BizException.notFound("知识库条目不存在");
        }
        if (body.containsKey("category") && body.get("category") != null) {
            item.setCategory(String.valueOf(body.get("category")));
        }
        if (body.containsKey("question") && body.get("question") != null) {
            item.setQuestion(String.valueOf(body.get("question")));
        }
        if (body.containsKey("answer") && body.get("answer") != null) {
            item.setAnswer(String.valueOf(body.get("answer")));
        }
        if (body.containsKey("tags") && body.get("tags") != null) {
            item.setTags(String.valueOf(body.get("tags")));
        }
        knowledgeMapper.updateById(item);
        return knowledgeOut(knowledgeMapper.selectById(id));
    }

    public void deleteKnowledgeItem(int id) {
        if (knowledgeMapper.selectById(id) == null) {
            throw BizException.notFound("知识库条目不存在");
        }
        knowledgeMapper.deleteById(id);
    }

    private Map<String, Object> knowledgeOut(KnowledgeItem item) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", item.getId());
        m.put("category", item.getCategory());
        m.put("question", item.getQuestion());
        m.put("answer", item.getAnswer());
        m.put("tags", item.getTags());
        return m;
    }

    // ==================== 文档管理 ====================

    public Path documentsDir() {
        return storage.getUploadRoot().resolve("documents");
    }

    /** 上传文档落库 + 解析 + 分块（自动向量化），返回上传接口响应体 */
    public Map<String, Object> ingestUploadedFile(String filename, String ext, String filePath, int uploadedBy) {
        Document doc = saveDocument(filename, ext, filePath, uploadedBy);
        try {
            List<String> chunks = parseDocument(filePath, ext);
            if (chunks.isEmpty()) {
                doc.setStatus("failed");
                documentMapper.updateById(doc);
                throw new BizException(422, "文档解析失败：未能提取到有效内容");
            }
            saveChunks(doc.getId(), chunks);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("message", "上传成功");
            out.put("document_id", doc.getId());
            out.put("chunk_count", chunks.size());
            return out;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            doc.setStatus("failed");
            documentMapper.updateById(doc);
            throw new BizException(500, "文档解析失败: " + e.getMessage());
        }
    }

    public Document saveDocument(String filename, String fileType, String filePath, int uploadedBy) {
        Document doc = new Document();
        doc.setFilename(filename);
        doc.setFileType(fileType);
        doc.setFilePath(filePath);
        doc.setStatus("processing");
        doc.setChunkCount(0);
        doc.setUploadedBy(uploadedBy);
        documentMapper.insert(doc);
        return documentMapper.selectById(doc.getId());
    }

    public List<String> parseDocument(String filePath, String fileType) {
        List<String> chunks = new ArrayList<>();
        try {
            if ("txt".equals(fileType)) {
                String content = Files.readString(Path.of(filePath), StandardCharsets.UTF_8);
                chunks = splitText(content);
            } else if ("pdf".equals(fileType)) {
                try (PDDocument pdf = Loader.loadPDF(new java.io.File(filePath))) {
                    PDFTextStripper stripper = new PDFTextStripper();
                    StringBuilder content = new StringBuilder();
                    for (int p = 1; p <= pdf.getNumberOfPages(); p++) {
                        stripper.setStartPage(p);
                        stripper.setEndPage(p);
                        try {
                            content.append(stripper.getText(pdf)).append("\n");
                        } catch (Exception ignored) {
                        }
                    }
                    chunks = splitText(content.toString());
                }
            } else if ("docx".equals(fileType)) {
                try (InputStream in = Files.newInputStream(Path.of(filePath));
                     XWPFDocument doc = new XWPFDocument(in)) {
                    StringBuilder content = new StringBuilder();
                    for (XWPFParagraph p : doc.getParagraphs()) {
                        if (p.getText() != null && !p.getText().trim().isEmpty()) {
                            content.append(p.getText()).append("\n");
                        }
                    }
                    chunks = splitText(content.toString());
                }
            }
        } catch (Exception e) {
            log.warn("文档解析失败 {}: {}", filePath, e.getMessage());
        }
        return chunks;
    }

    public List<String> splitText(String text) {
        return splitText(text, 500, 50);
    }

    public List<String> splitText(String text, int chunkSize, int overlap) {
        List<String> chunks = new ArrayList<>();
        if (text == null || text.strip().isEmpty()) {
            return chunks;
        }
        int start = 0;
        int len = text.length();
        while (start < len) {
            int end = Math.min(start + chunkSize, len);
            String chunk = text.substring(start, end).strip();
            if (!chunk.isEmpty()) {
                chunks.add(chunk);
            }
            start = end - overlap;
            if (start < 0) {
                start = 0;
            }
            if (end == len) {
                break;
            }
        }
        return chunks;
    }

    @Transactional
    public void saveChunks(int documentId, List<String> chunks) {
        for (int i = 0; i < chunks.size(); i++) {
            DocumentChunk chunk = new DocumentChunk();
            chunk.setDocumentId(documentId);
            chunk.setContent(chunks.get(i));
            chunk.setChunkIndex(i);
            chunkMapper.insert(chunk);
        }
        Document doc = documentMapper.selectById(documentId);
        if (doc != null) {
            doc.setStatus("completed");
            doc.setChunkCount(chunks.size());
            documentMapper.updateById(doc);
        }
        try {
            if (getEmbeddingModel() != null && !chunks.isEmpty()) {
                buildEmbeddingsForMissing(16, chunks.size());
            }
        } catch (Exception e) {
            log.warn("文档分块自动向量化失败: {}", e.getMessage());
        }
    }

    public Map<String, Object> buildEmbeddingsForMissing(int batchSize, Integer limit) {
        String model = getEmbeddingModel();
        Map<String, Object> out = new LinkedHashMap<>();
        if (model == null) {
            out.put("indexed", 0);
            out.put("skipped", 0);
            out.put("error", "未配置向量模型密钥（DASHSCOPE_API_KEY / LLM_API_KEY），无法建立向量索引");
            return out;
        }
        LambdaQueryWrapper<DocumentChunk> q = new LambdaQueryWrapper<DocumentChunk>()
                .and(w -> w.isNull(DocumentChunk::getEmbeddingJson)
                        .or().isNull(DocumentChunk::getEmbeddingModel)
                        .or().ne(DocumentChunk::getEmbeddingModel, model))
                .orderByAsc(DocumentChunk::getId);
        if (limit != null && limit > 0) {
            q.last("LIMIT " + limit);
        }
        List<DocumentChunk> missing = chunkMapper.selectList(q);
        if (missing.isEmpty()) {
            out.put("indexed", 0);
            out.put("skipped", 0);
            out.put("error", "");
            return out;
        }
        int total = 0;
        for (int i = 0; i < missing.size(); i += batchSize) {
            List<DocumentChunk> batch = missing.subList(i, Math.min(i + batchSize, missing.size()));
            List<String> texts = batch.stream().map(DocumentChunk::getContent).toList();
            List<String> errOut = new ArrayList<>();
            List<double[]> vecs = embedTexts(texts, errOut);
            if (vecs == null || vecs.isEmpty()) {
                int skipped = missing.size() - total;
                String reason = errOut.isEmpty() ? "未知错误" : errOut.get(0);
                out.put("indexed", total);
                out.put("skipped", skipped);
                out.put("error", "向量模型调用失败：" + reason);
                return out;
            }
            for (int j = 0; j < batch.size() && j < vecs.size(); j++) {
                DocumentChunk chunk = batch.get(j);
                double[] vec = vecs.get(j);
                try {
                    chunk.setEmbeddingJson(objectMapper.writeValueAsString(vec));
                } catch (Exception e) {
                    chunk.setEmbeddingJson("[]");
                }
                chunk.setEmbeddingModel(model);
                chunkMapper.updateById(chunk);
                if (pgVectorStore.isEnabled() && chunk.getDocumentId() != null) {
                    pgVectorStore.upsert(chunk.getId(), chunk.getDocumentId(), chunk.getContent(), vec, model);
                }
            }
            total += vecs.size();
        }
        out.put("indexed", total);
        out.put("skipped", 0);
        out.put("error", "");
        return out;
    }

    public List<Map<String, Object>> listDocuments() {
        List<Document> docs = documentMapper.selectList(new LambdaQueryWrapper<Document>()
                .orderByDesc(Document::getCreatedAt));
        List<Integer> ids = docs.stream().map(Document::getId).toList();
        Map<Integer, Long> embedded = getEmbeddedCounts(ids);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : docs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", d.getId());
            m.put("filename", d.getFilename());
            m.put("file_type", d.getFileType());
            m.put("status", d.getStatus());
            m.put("chunk_count", d.getChunkCount() == null ? 0 : d.getChunkCount());
            m.put("embedded_count", embedded.getOrDefault(d.getId(), 0L));
            m.put("source_type", d.getSourceType() == null || d.getSourceType().isEmpty() ? "file" : d.getSourceType());
            m.put("source_url", d.getSourceUrl());
            m.put("created_at", d.getCreatedAt() == null ? null : d.getCreatedAt().toString());
            out.add(m);
        }
        return out;
    }

    public Map<Integer, Long> getEmbeddedCounts(List<Integer> docIds) {
        Map<Integer, Long> counts = new HashMap<>();
        if (docIds == null || docIds.isEmpty()) {
            return counts;
        }
        com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<DocumentChunk> qw =
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<>();
        qw.select("document_id", "COUNT(id) AS cnt")
                .in("document_id", docIds).isNotNull("embedding_json").groupBy("document_id");
        for (Map<String, Object> row : chunkMapper.selectMaps(qw)) {
            Object did = row.get("document_id");
            Object cnt = row.get("cnt");
            if (did != null && cnt != null) {
                counts.put(((Number) did).intValue(), ((Number) cnt).longValue());
            }
        }
        return counts;
    }

    public Map<String, Object> getSourceStats() {
        long total = documentMapper.selectCount(null);
        long urlCount = documentMapper.selectCount(new LambdaQueryWrapper<Document>().eq(Document::getSourceType, "url"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("file_count", total - urlCount);
        out.put("url_count", urlCount);
        return out;
    }

    public boolean deleteDocument(int docId) {
        Document doc = documentMapper.selectById(docId);
        if (doc == null) {
            return false;
        }
        chunkMapper.delete(new LambdaQueryWrapper<DocumentChunk>().eq(DocumentChunk::getDocumentId, docId));
        if (pgVectorStore.isEnabled()) {
            pgVectorStore.deleteByDocument(docId);
        }
        if (doc.getFilePath() != null && !doc.getFilePath().isBlank()) {
            try {
                Files.deleteIfExists(Path.of(doc.getFilePath()));
            } catch (Exception ignored) {
            }
        }
        documentMapper.deleteById(docId);
        return true;
    }

    public Map<String, Object> listDocumentChunks(int docId, int page, int pageSize) {
        Document doc = documentMapper.selectById(docId);
        if (doc == null) {
            throw BizException.notFound("文档不存在");
        }
        long total = chunkMapper.selectCount(new LambdaQueryWrapper<DocumentChunk>().eq(DocumentChunk::getDocumentId, docId));
        List<DocumentChunk> rows = chunkMapper.selectList(new LambdaQueryWrapper<DocumentChunk>()
                .eq(DocumentChunk::getDocumentId, docId).orderByAsc(DocumentChunk::getChunkIndex)
                .last("LIMIT " + pageSize + " OFFSET " + ((page - 1) * pageSize)));
        List<Map<String, Object>> items = new ArrayList<>();
        for (DocumentChunk c : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("chunk_index", c.getChunkIndex());
            m.put("content", c.getContent());
            m.put("embedding_model", c.getEmbeddingModel());
            m.put("indexed", c.getEmbeddingJson() != null);
            items.add(m);
        }
        Map<String, Object> docInfo = new LinkedHashMap<>();
        docInfo.put("id", doc.getId());
        docInfo.put("filename", doc.getFilename());
        docInfo.put("chunk_count", total);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("document", docInfo);
        out.put("items", items);
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("total", total);
        return out;
    }

    public Map<String, Object> updateChunk(int chunkId, String content) {
        DocumentChunk chunk = chunkMapper.selectById(chunkId);
        if (chunk == null) {
            throw BizException.notFound("分块不存在");
        }
        String c = content == null ? "" : content.trim();
        if (c.isEmpty()) {
            throw BizException.badRequest("分块内容不能为空");
        }
        chunk.setContent(c);
        chunk.setEmbeddingJson(null);
        chunk.setEmbeddingModel(null);
        chunkMapper.updateById(chunk);
        if (pgVectorStore.isEnabled()) {
            pgVectorStore.deleteByChunk(chunkId);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("id", chunkId);
        return out;
    }

    public Map<String, Object> deleteChunk(int chunkId) {
        DocumentChunk chunk = chunkMapper.selectById(chunkId);
        if (chunk == null) {
            throw BizException.notFound("分块不存在");
        }
        Integer docId = chunk.getDocumentId();
        chunkMapper.deleteById(chunkId);
        if (pgVectorStore.isEnabled()) {
            pgVectorStore.deleteByChunk(chunkId);
        }
        if (docId != null) {
            long remain = chunkMapper.selectCount(new LambdaQueryWrapper<DocumentChunk>().eq(DocumentChunk::getDocumentId, docId));
            Document doc = documentMapper.selectById(docId);
            if (doc != null) {
                doc.setChunkCount((int) remain);
                documentMapper.updateById(doc);
            }
        }
        return Map.of("ok", true);
    }

    // ==================== URL 数据源 ====================

    public String fetchUrlText(String url) {
        String u = url == null ? "" : url.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            throw BizException.badRequest("网络数据源地址需以 http:// 或 https:// 开头");
        }
        String body;
        String contentType;
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(u))
                    .timeout(Duration.ofSeconds(20))
                    .header("User-Agent", URL_UA)
                    .GET().build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new RuntimeException("HTTP " + resp.statusCode());
            }
            contentType = resp.headers().firstValue("content-type").orElse("").toLowerCase();
            body = resp.body() == null ? "" : resp.body();
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("数据源抓取失败：" + e.getMessage());
        }
        String text;
        String stripped = body.stripLeading();
        if (contentType.contains("html") || stripped.startsWith("<")) {
            org.jsoup.nodes.Document soup = Jsoup.parse(body);
            soup.select("script,style,noscript,nav,footer,header").remove();
            String raw = soup.wholeText();
            StringBuilder sb = new StringBuilder();
            for (String line : raw.split("\\R")) {
                String t = line.strip();
                if (!t.isEmpty()) {
                    if (!sb.isEmpty()) {
                        sb.append('\n');
                    }
                    sb.append(t);
                }
            }
            text = sb.toString();
        } else {
            text = body;
        }
        return text.length() > URL_TEXT_LIMIT ? text.substring(0, URL_TEXT_LIMIT) : text;
    }

    public Document createUrlDocument(String url, String title, int uploadedBy) {
        String u = url == null ? "" : url.trim();
        String text = fetchUrlText(u);
        List<String> chunks = splitText(text);
        if (chunks.isEmpty()) {
            throw BizException.badRequest("未从该网络数据源提取到有效内容");
        }
        Document doc = new Document();
        String filename = (title == null || title.isBlank() ? u : title).trim();
        doc.setFilename(filename.length() > 255 ? filename.substring(0, 255) : filename);
        doc.setFileType("url");
        doc.setFilePath("");
        doc.setSourceUrl(u.length() > 700 ? u.substring(0, 700) : u);
        doc.setSourceType("url");
        doc.setStatus("processing");
        doc.setChunkCount(0);
        doc.setUploadedBy(uploadedBy);
        documentMapper.insert(doc);
        saveChunks(doc.getId(), chunks);
        return documentMapper.selectById(doc.getId());
    }

    public Document refetchUrlDocument(int docId) {
        Document doc = documentMapper.selectById(docId);
        if (doc == null) {
            throw BizException.notFound("数据源不存在");
        }
        if (!"url".equals(doc.getSourceType()) || doc.getSourceUrl() == null || doc.getSourceUrl().isBlank()) {
            throw BizException.badRequest("仅网络数据源支持重新抓取");
        }
        String text = fetchUrlText(doc.getSourceUrl());
        List<String> chunks = splitText(text);
        if (chunks.isEmpty()) {
            throw BizException.badRequest("重新抓取未提取到有效内容");
        }
        chunkMapper.delete(new LambdaQueryWrapper<DocumentChunk>().eq(DocumentChunk::getDocumentId, docId));
        if (pgVectorStore.isEnabled()) {
            pgVectorStore.deleteByDocument(docId);
        }
        saveChunks(docId, chunks);
        return documentMapper.selectById(docId);
    }

    // ==================== 向量模型配置项 ====================

    public Map<String, Object> embeddingConfigOut() {
        String model = setting("embedding_model");
        String base = setting("embedding_base_url");
        String apiKey = setting("embedding_api_key");
        String envKey = firstNonBlank(envDashscopeApiKey, envLlmApiKey);
        String envBase = stripSlash(envLlmBaseUrl);
        boolean usingFallback = (base == null || base.isBlank() || apiKey == null || apiKey.isBlank())
                && !(envKey.isEmpty() || envBase.isEmpty());
        String effectiveBase = !(base == null || base.isBlank()) ? base : envBase;
        String effectiveModel = !(model == null || model.isBlank()) ? model : DEFAULT_EMBEDDING_MODEL;
        boolean apiKeySet = !(apiKey == null || apiKey.isBlank()) || !envKey.isEmpty();
        String effectiveKey = (apiKey == null || apiKey.isBlank()) ? envKey : apiKey;
        boolean configured = !effectiveKey.isEmpty() && !effectiveBase.isEmpty();
        String hint;
        if (usingFallback) {
            hint = "当前使用环境变量配置（DASHSCOPE_API_KEY / LLM_BASE_URL）";
        } else if (apiKey == null || apiKey.isBlank()) {
            hint = "请在下方填写模型名、接口地址与密钥";
        } else {
            hint = "配置已保存";
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("model", effectiveModel);
        out.put("base_url", effectiveBase);
        out.put("api_key_set", apiKeySet);
        out.put("configured", configured);
        out.put("using_env_fallback", usingFallback);
        out.put("hint", hint);
        return out;
    }

    public Map<String, Object> saveEmbeddingConfig(String model, String baseUrl, String apiKey) {
        if (model != null && !model.trim().isEmpty()) {
            upsertSetting("embedding_model", model.trim());
        }
        if (baseUrl != null && !baseUrl.trim().isEmpty()) {
            String base = modelStripSlash(baseUrl.trim());
            if (!base.startsWith("http://") && !base.startsWith("https://")) {
                throw BizException.badRequest("接口地址需以 http:// 或 https:// 开头");
            }
            upsertSetting("embedding_base_url", base);
        }
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            upsertSetting("embedding_api_key", cryptoService.encryptValue(apiKey.trim()));
        }
        return embeddingConfigOut();
    }

    private void upsertSetting(String key, String value) {
        SystemSetting existing = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, key).last("LIMIT 1"));
        if (existing != null) {
            existing.setValue(value);
            settingMapper.updateById(existing);
        } else {
            SystemSetting s = new SystemSetting();
            s.setKey(key);
            s.setValue(value);
            settingMapper.insert(s);
        }
    }

    private String setting(String key) {
        SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, key).last("LIMIT 1"));
        return row == null ? null : row.getValue();
    }

    private static String stripSlash(String s) {
        if (s == null) {
            return "";
        }
        String r = s.trim();
        while (r.endsWith("/")) {
            r = r.substring(0, r.length() - 1);
        }
        return r;
    }

    private static String modelStripSlash(String s) {
        return stripSlash(s);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    private static Object firstNonNull(Object... values) {
        for (Object v : values) {
            if (v != null) {
                return v;
            }
        }
        return "";
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
