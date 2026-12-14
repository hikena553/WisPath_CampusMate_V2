package com.mian02.campus.module.knowledge.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.infra.storage.FileStorageService;
import com.mian02.campus.module.knowledge.entity.Document;
import com.mian02.campus.module.knowledge.service.KnowledgeService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 管理端知识库（/api/admin/knowledge*，17 个端点） */
@RestController
@RequestMapping("/api/admin/knowledge")
@RequiredArgsConstructor
public class AdminKnowledgeController {

    private static final Set<String> ALLOWED_UPLOAD_TYPES = Set.of("pdf", "docx", "txt");
    private static final long MAX_UPLOAD_SIZE = 10L * 1024 * 1024;

    private final KnowledgeService knowledgeService;
    private final FileStorageService storage;

    // ==================== 问答对 ====================

    @GetMapping
    public Map<String, Object> listKnowledge(
            @RequestParam(name = "category", required = false) String category,
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "page_size", defaultValue = "50") int pageSize) {
        return knowledgeService.listKnowledgeItems(category, search,
                Math.max(1, page), Math.min(200, Math.max(1, pageSize)));
    }

    @PostMapping
    public Map<String, Object> createKnowledge(@RequestBody Map<String, Object> body) {
        return knowledgeService.createKnowledgeItem(
                str(body.get("category")), str(body.get("question")), str(body.get("answer")), strOrNull(body.get("tags")));
    }

    @PutMapping("/{item_id}")
    public Map<String, Object> updateKnowledge(@PathVariable("item_id") int itemId,
                                               @RequestBody Map<String, Object> body) {
        return knowledgeService.updateKnowledgeItem(itemId, body);
    }

    @DeleteMapping("/{item_id}")
    public Map<String, Object> deleteKnowledge(@PathVariable("item_id") int itemId) {
        knowledgeService.deleteKnowledgeItem(itemId);
        return Map.of("message", "删除成功");
    }

    // ==================== 文档上传与查询 ====================

    @PostMapping("/upload")
    public Map<String, Object> uploadDocument(@RequestParam("file") MultipartFile file,
                                              Authentication authentication) throws Exception {
        String filename = file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
                ? "unnamed" : file.getOriginalFilename();
        String ext = "";
        int dot = filename.lastIndexOf('.');
        if (dot >= 0) {
            ext = filename.substring(dot + 1).toLowerCase();
        }
        if (!ALLOWED_UPLOAD_TYPES.contains(ext)) {
            throw BizException.badRequest("仅支持 PDF/DOCX/TXT 格式");
        }
        byte[] content = file.getBytes();
        if (content.length > MAX_UPLOAD_SIZE) {
            throw new BizException(413, "文件大小超过 10MB 限制");
        }
        Path dir = knowledgeService.documentsDir();
        Files.createDirectories(dir);
        String safeName = Path.of(filename).getFileName().toString();
        Path target = dir.resolve(safeName);
        Files.write(target, content);

        long userId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return knowledgeService.ingestUploadedFile(filename, ext, target.toString(), (int) userId);
    }

    @GetMapping("/documents")
    public List<Map<String, Object>> listDocuments() {
        return knowledgeService.listDocuments();
    }

    @PostMapping("/sources/url")
    public Map<String, Object> createUrlSource(@RequestBody Map<String, Object> body, Authentication authentication) {
        String url = str(body.get("url")).trim();
        if (url.isEmpty()) {
            throw BizException.badRequest("请填写数据源地址");
        }
        long userId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        try {
            Document doc = knowledgeService.createUrlDocument(url, strOrNull(body.get("title")), (int) userId);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("message", "网络数据源已入库");
            out.put("document_id", doc.getId());
            out.put("chunk_count", doc.getChunkCount());
            out.put("source_url", doc.getSourceUrl());
            return out;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(500, "数据源入库失败: " + e.getMessage());
        }
    }

    @PostMapping("/documents/{doc_id}/refetch")
    public Map<String, Object> refetch(@PathVariable("doc_id") int docId) {
        try {
            Document doc = knowledgeService.refetchUrlDocument(docId);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("message", "重新抓取完成");
            out.put("document_id", doc.getId());
            out.put("chunk_count", doc.getChunkCount());
            return out;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(500, "重新抓取失败: " + e.getMessage());
        }
    }

    @PostMapping("/reindex")
    public Map<String, Object> reindex() {
        Map<String, Object> result = knowledgeService.buildEmbeddingsForMissing(16, null);
        Object error = result.get("error");
        boolean hasError = error != null && !String.valueOf(error).isEmpty();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", hasError ? "向量索引重建失败" : "向量索引重建完成");
        out.put("model", knowledgeService.getEmbeddingModel());
        out.putAll(result);
        return out;
    }

    @GetMapping("/index-status")
    public Map<String, Object> indexStatus() {
        return knowledgeService.getIndexStatus();
    }

    @GetMapping("/embedding-config")
    public Map<String, Object> getEmbeddingConfig() {
        return knowledgeService.embeddingConfigOut();
    }

    @PostMapping("/embedding-config")
    public Map<String, Object> saveEmbeddingConfig(@RequestBody Map<String, Object> body) {
        return knowledgeService.saveEmbeddingConfig(str(body.get("model")), str(body.get("base_url")), str(body.get("api_key")));
    }

    @GetMapping("/source-stats")
    public Map<String, Object> sourceStats() {
        return knowledgeService.getSourceStats();
    }

    @DeleteMapping("/documents/{doc_id}")
    public Map<String, Object> deleteDocument(@PathVariable("doc_id") int docId) {
        if (!knowledgeService.deleteDocument(docId)) {
            throw BizException.notFound("文档不存在");
        }
        return Map.of("message", "删除成功");
    }

    // ==================== 分块 ====================

    @GetMapping("/documents/{doc_id}/chunks")
    public Map<String, Object> listChunks(@PathVariable("doc_id") int docId,
                                          @RequestParam(name = "page", defaultValue = "1") int page,
                                          @RequestParam(name = "page_size", defaultValue = "20") int pageSize) {
        return knowledgeService.listDocumentChunks(docId, Math.max(1, page), Math.min(200, Math.max(1, pageSize)));
    }

    @PutMapping("/chunks/{chunk_id}")
    public Map<String, Object> updateChunk(@PathVariable("chunk_id") int chunkId, @RequestBody Map<String, Object> body) {
        return knowledgeService.updateChunk(chunkId, str(body.get("content")));
    }

    @DeleteMapping("/chunks/{chunk_id}")
    public Map<String, Object> deleteChunk(@PathVariable("chunk_id") int chunkId) {
        return knowledgeService.deleteChunk(chunkId);
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String strOrNull(Object o) {
        if (o == null) {
            return null;
        }
        String s = String.valueOf(o);
        return s.isEmpty() ? null : s;
    }
}
