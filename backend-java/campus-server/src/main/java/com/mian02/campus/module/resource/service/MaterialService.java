package com.mian02.campus.module.resource.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.resource.entity.MaterialArchive;
import com.mian02.campus.module.resource.mapper.MaterialArchiveMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 材料档案（复刻 Python app/services/material_service.py + app/api/material.py 的 4 个端点） */
@Service
@RequiredArgsConstructor
public class MaterialService {

    private static final Map<String, String> CATEGORY_LABELS = Map.of(
            "identity", "证件", "statement", "证明", "grade", "成绩单", "register", "学籍", "other", "其他");
    private static final Set<String> CATEGORIES = CATEGORY_LABELS.keySet();

    private final MaterialArchiveMapper materialMapper;
    private final UserMapper userMapper;
    private final NotificationService notificationService;

    public Map<String, Object> create(long userId, Map<String, Object> body) {
        String title = str(body.get("title")).trim();
        String fileUrl = str(body.get("file_url")).trim();
        if (title.isEmpty()) {
            throw BizException.badRequest("材料标题不能为空");
        }
        if (fileUrl.isEmpty()) {
            throw BizException.badRequest("请先上传材料文件");
        }
        String category = str(body.get("category")).trim();
        User user = userMapper.selectById(userId);
        MaterialArchive m = new MaterialArchive();
        m.setStudentId((int) userId);
        m.setTitle(title);
        m.setCategory((category.isEmpty() ? "other" : category).toUpperCase());
        m.setFileUrl(fileUrl);
        m.setFileName(str(body.get("file_name")));
        m.setFileType(str(body.get("file_type")));
        m.setRemark(body.get("remark") == null ? null : String.valueOf(body.get("remark")));
        m.setStatus("PENDING");
        materialMapper.insert(m);
        MaterialArchive saved = materialMapper.selectById(m.getId());
        if (user != null && user.getTutorId() != null) {
            String studentName = user.getName() == null ? "" : user.getName();
            notificationService.sendNotification(user.getTutorId(), "新的材料待归档",
                    "学生 " + studentName + " 上传了材料「" + saved.getTitle() + "」，请审核归档。",
                    "APPROVAL", "/teacher/approval", saved.getId(), (int) userId,
                    NotificationService.LEVEL_NORMAL);
        }
        return out(saved);
    }

    public List<Map<String, Object>> list(long userId, String role, String status) {
        LambdaQueryWrapper<MaterialArchive> q = new LambdaQueryWrapper<>();
        if (!"ADMIN".equalsIgnoreCase(role)) {
            q.eq(MaterialArchive::getStudentId, userId);
        }
        if (status != null && !status.isBlank()) {
            q.eq(MaterialArchive::getStatus, status.trim().toUpperCase());
        }
        q.orderByDesc(MaterialArchive::getCreatedAt);
        List<Map<String, Object>> out = new ArrayList<>();
        for (MaterialArchive m : materialMapper.selectList(q)) {
            out.add(out(m));
        }
        return out;
    }

    public Map<String, Object> get(long userId, String role, int materialId) {
        MaterialArchive m = materialMapper.selectById(materialId);
        if (m == null) {
            throw BizException.notFound("材料不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(role) && (m.getStudentId() == null || m.getStudentId().longValue() != userId)) {
            throw BizException.forbidden("无权查看该材料");
        }
        return out(m);
    }

    public Map<String, Object> delete(long userId, int materialId) {
        MaterialArchive m = materialMapper.selectOne(new LambdaQueryWrapper<MaterialArchive>()
                .eq(MaterialArchive::getId, materialId).eq(MaterialArchive::getStudentId, userId).last("LIMIT 1"));
        if (m == null) {
            throw BizException.notFound("材料不存在或无权删除");
        }
        materialMapper.deleteById(materialId);
        return Map.of("message", "已删除");
    }

    private Map<String, Object> out(MaterialArchive m) {
        String category = m.getCategory() == null ? null : m.getCategory().toLowerCase();
        String status = m.getStatus() == null ? null : m.getStatus().toLowerCase();
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("id", m.getId());
        o.put("student_id", m.getStudentId());
        o.put("title", m.getTitle());
        o.put("category", category);
        o.put("category_label", CATEGORY_LABELS.getOrDefault(category, "其他"));
        o.put("file_url", m.getFileUrl());
        o.put("file_name", m.getFileName());
        o.put("file_type", m.getFileType());
        o.put("remark", m.getRemark());
        o.put("status", status);
        o.put("reject_reason", m.getRejectReason());
        o.put("created_at", m.getCreatedAt() == null ? "" : m.getCreatedAt().toString());
        return o;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}
