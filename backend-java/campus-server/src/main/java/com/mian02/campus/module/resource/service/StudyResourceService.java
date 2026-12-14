package com.mian02.campus.module.resource.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.academic.mapper.CourseMapper;
import com.mian02.campus.module.resource.entity.StudyResource;
import com.mian02.campus.module.resource.mapper.StudyResourceMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 学习资源（复刻 Python app/api/study_resource.py 的 5 个端点） */
@Service
@RequiredArgsConstructor
public class StudyResourceService {

    private static final List<String> CATEGORIES = List.of("专业课程", "学习资料", "行业资讯", "时政信息", "校园信息");
    private static final Set<String> CATEGORY_SET = Set.copyOf(CATEGORIES);
    private static final Set<String> TYPES = Set.of("course", "document", "video", "link");

    private final StudyResourceMapper resourceMapper;
    private final CourseMapper courseMapper;

    // ==================== 学生端 ====================

    public List<Map<String, Object>> listPublished(String category, String q, int limit) {
        int lim = Math.max(1, Math.min(200, limit));
        LambdaQueryWrapper<StudyResource> query = new LambdaQueryWrapper<StudyResource>()
                .eq(StudyResource::getStatus, "published");
        if (category != null && CATEGORY_SET.contains(category)) {
            query.eq(StudyResource::getCategory, category);
        }
        if (q != null && !q.isBlank()) {
            String kw = q.trim();
            query.and(w -> w.like(StudyResource::getTitle, kw).or().like(StudyResource::getDescription, kw));
        }
        query.orderByDesc(StudyResource::getCreatedAt).last("LIMIT " + lim);
        List<Map<String, Object>> out = new ArrayList<>();
        for (StudyResource r : resourceMapper.selectList(query)) {
            out.add(serialize(r));
        }
        return out;
    }

    // ==================== 管理端 ====================

    public List<Map<String, Object>> adminList(String category) {
        LambdaQueryWrapper<StudyResource> q = new LambdaQueryWrapper<>();
        if (category != null && CATEGORY_SET.contains(category)) {
            q.eq(StudyResource::getCategory, category);
        }
        q.orderByDesc(StudyResource::getCreatedAt);
        List<Map<String, Object>> out = new ArrayList<>();
        for (StudyResource r : resourceMapper.selectList(q)) {
            out.add(serialize(r));
        }
        return out;
    }

    public Map<String, Object> create(Map<String, Object> body, int adminId) {
        StudyResource req = parseRequest(body);
        validate(req);
        if (req.getCourseId() != null && req.getCourseId() != 0 && courseMapper.selectById(req.getCourseId()) == null) {
            throw BizException.notFound("关联课程不存在");
        }
        req.setUploadedBy(adminId);
        req.setViewCount(0);
        req.setDownloadCount(0);
        resourceMapper.insert(req);
        return serialize(resourceMapper.selectById(req.getId()));
    }

    public Map<String, Object> update(int resourceId, Map<String, Object> body) {
        StudyResource row = resourceMapper.selectById(resourceId);
        if (row == null) {
            throw BizException.notFound("资源不存在");
        }
        StudyResource req = parseRequest(body);
        validate(req);
        if (req.getCourseId() != null && req.getCourseId() != 0 && courseMapper.selectById(req.getCourseId()) == null) {
            throw BizException.notFound("关联课程不存在");
        }
        row.setTitle(req.getTitle());
        row.setCategory(req.getCategory());
        row.setResourceType(req.getResourceType());
        row.setCourseId(req.getCourseId());
        row.setDescription(req.getDescription());
        row.setFileUrl(req.getFileUrl());
        row.setLinkUrl(req.getLinkUrl());
        row.setCoverUrl(req.getCoverUrl());
        row.setStatus(req.getStatus());
        resourceMapper.updateById(row);
        return serialize(resourceMapper.selectById(resourceId));
    }

    public Map<String, Object> delete(int resourceId) {
        StudyResource row = resourceMapper.selectById(resourceId);
        if (row == null) {
            throw BizException.notFound("资源不存在");
        }
        resourceMapper.deleteById(resourceId);
        return Map.of("message", "已删除");
    }

    // ==================== 内部 ====================

    private StudyResource parseRequest(Map<String, Object> body) {
        StudyResource r = new StudyResource();
        String title = body.get("title") == null ? "" : String.valueOf(body.get("title"));
        if (title.isEmpty() || title.length() > 200) {
            throw BizException.unprocessable("title 长度需在 1-200 之间");
        }
        r.setTitle(title);
        r.setCategory(body.get("category") == null ? "学习资料" : String.valueOf(body.get("category")));
        r.setResourceType(body.get("resource_type") == null ? "link" : String.valueOf(body.get("resource_type")));
        r.setCourseId(toInt(body.get("course_id")));
        r.setDescription(body.get("description") == null ? null : String.valueOf(body.get("description")));
        r.setFileUrl(body.get("file_url") == null ? null : String.valueOf(body.get("file_url")));
        r.setLinkUrl(body.get("link_url") == null ? null : String.valueOf(body.get("link_url")));
        r.setCoverUrl(body.get("cover_url") == null ? null : String.valueOf(body.get("cover_url")));
        r.setStatus(body.get("status") == null ? "published" : String.valueOf(body.get("status")));
        return r;
    }

    private void validate(StudyResource r) {
        if (!CATEGORY_SET.contains(r.getCategory())) {
            throw BizException.badRequest("分类必须是：" + String.join("/", CATEGORIES));
        }
        if (!TYPES.contains(r.getResourceType())) {
            throw BizException.badRequest("资源类型必须是：" + String.join("/", List.of("course", "document", "video", "link")));
        }
        boolean hasFile = r.getFileUrl() != null && !r.getFileUrl().trim().isEmpty();
        boolean hasLink = r.getLinkUrl() != null && !r.getLinkUrl().trim().isEmpty();
        if (!hasFile && !hasLink) {
            throw BizException.badRequest("文件地址或外链至少填一个");
        }
    }

    public Map<String, Object> serialize(StudyResource r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("title", r.getTitle());
        m.put("category", r.getCategory());
        m.put("resource_type", r.getResourceType());
        m.put("course_id", r.getCourseId());
        m.put("description", r.getDescription());
        m.put("file_url", r.getFileUrl());
        m.put("link_url", r.getLinkUrl());
        m.put("cover_url", r.getCoverUrl());
        m.put("status", r.getStatus());
        m.put("view_count", r.getViewCount() == null ? 0 : r.getViewCount());
        m.put("download_count", r.getDownloadCount() == null ? 0 : r.getDownloadCount());
        m.put("created_at", r.getCreatedAt() == null ? null : r.getCreatedAt().toString());
        m.put("updated_at", r.getUpdatedAt() == null ? null : r.getUpdatedAt().toString());
        return m;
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
