package com.mian02.campus.module.academic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.academic.entity.RetakeIntent;
import com.mian02.campus.module.academic.mapper.RetakeIntentMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 重修意向（复刻 Python app/api/retake.py 的 5 个端点） */
@Service
@RequiredArgsConstructor
public class RetakeService {

    private static final Map<String, String> STATUS_LABELS = Map.of(
            "pending", "待审核", "accepted", "已受理", "rejected", "未受理");

    private final RetakeIntentMapper retakeMapper;
    private final UserMapper userMapper;
    private final NotificationService notificationService;

    public List<Map<String, Object>> myIntents(long userId) {
        User user = userMapper.selectById(userId);
        List<RetakeIntent> rows = retakeMapper.selectList(new LambdaQueryWrapper<RetakeIntent>()
                .eq(RetakeIntent::getStudentId, userId).orderByDesc(RetakeIntent::getCreatedAt));
        List<Map<String, Object>> out = new ArrayList<>();
        for (RetakeIntent r : rows) {
            out.add(serialize(r, user));
        }
        return out;
    }

    public Map<String, Object> create(long userId, String courseName, String semester, String reason) {
        String course = courseName == null ? "" : courseName.trim();
        String sem = semester == null ? "" : semester.trim();
        if (course.isEmpty() || course.length() > 100) {
            throw BizException.unprocessable("course_name 长度需在 1-100 之间");
        }
        if (sem.isEmpty() || sem.length() > 20) {
            throw BizException.unprocessable("semester 长度需在 1-20 之间");
        }
        String rsn = reason == null ? "" : reason.trim();
        if (rsn.length() > 500) {
            throw BizException.unprocessable("reason 最多 500 个字符");
        }
        RetakeIntent exists = retakeMapper.selectOne(new LambdaQueryWrapper<RetakeIntent>()
                .eq(RetakeIntent::getStudentId, userId).eq(RetakeIntent::getCourseName, course)
                .eq(RetakeIntent::getSemester, sem).last("LIMIT 1"));
        if (exists != null) {
            throw BizException.badRequest("这门课本学期已登记过重修意向");
        }
        RetakeIntent row = new RetakeIntent();
        row.setStudentId((int) userId);
        row.setCourseName(course);
        row.setSemester(sem);
        row.setReason(rsn.isEmpty() ? null : rsn);
        row.setStatus("pending");
        retakeMapper.insert(row);
        return serialize(retakeMapper.selectById(row.getId()), userMapper.selectById(userId));
    }

    public Map<String, Object> cancel(int intentId, long userId) {
        RetakeIntent row = retakeMapper.selectById(intentId);
        if (row == null || row.getStudentId() == null || row.getStudentId().longValue() != userId) {
            throw BizException.notFound("重修意向不存在");
        }
        if (!"pending".equals(row.getStatus())) {
            throw BizException.badRequest("只能撤销待审核的重修意向");
        }
        retakeMapper.deleteById(intentId);
        return Map.of("ok", true);
    }

    public Map<String, Object> adminList(String status, String semester, String keyword, int page, int pageSize) {
        LambdaQueryWrapper<RetakeIntent> q = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) {
            q.eq(RetakeIntent::getStatus, status);
        }
        if (semester != null && !semester.isBlank()) {
            q.eq(RetakeIntent::getSemester, semester);
        }
        q.orderByDesc(RetakeIntent::getCreatedAt);
        List<RetakeIntent> rows = retakeMapper.selectList(q);
        Map<Integer, User> userMap = new HashMap<>();
        List<Integer> ids = rows.stream().map(RetakeIntent::getStudentId).distinct().toList();
        if (!ids.isEmpty()) {
            for (User u : userMapper.selectBatchIds(ids)) {
                userMap.put(u.getId(), u);
            }
        }
        List<RetakeIntent> filtered = new ArrayList<>();
        String kw = keyword == null ? "" : keyword.trim();
        for (RetakeIntent r : rows) {
            if (kw.isEmpty()) {
                filtered.add(r);
                continue;
            }
            User stu = userMap.get(r.getStudentId());
            String name = stu == null || stu.getName() == null ? "" : stu.getName();
            String uname = stu == null || stu.getUsername() == null ? "" : stu.getUsername();
            String course = r.getCourseName() == null ? "" : r.getCourseName();
            if (name.contains(kw) || uname.contains(kw) || course.contains(kw)) {
                filtered.add(r);
            }
        }
        int total = filtered.size();
        int from = Math.min((page - 1) * pageSize, total);
        int to = Math.min(from + pageSize, total);
        List<Map<String, Object>> items = new ArrayList<>();
        for (RetakeIntent r : filtered.subList(from, to)) {
            items.add(serialize(r, userMap.get(r.getStudentId())));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        out.put("page", page);
        out.put("page_size", pageSize);
        return out;
    }

    public Map<String, Object> review(int intentId, String action, String reviewNote, int adminId) {
        if (!"accept".equals(action) && !"reject".equals(action)) {
            throw BizException.unprocessable("action 需为 accept 或 reject");
        }
        RetakeIntent row = retakeMapper.selectById(intentId);
        if (row == null) {
            throw BizException.notFound("重修意向不存在");
        }
        row.setStatus("accept".equals(action) ? "accepted" : "rejected");
        row.setReviewedBy(adminId);
        String note = reviewNote == null ? "" : reviewNote.trim();
        row.setReviewNote(note.isEmpty() ? null : note);
        retakeMapper.updateById(row);
        RetakeIntent saved = retakeMapper.selectById(intentId);
        User student = userMapper.selectById(saved.getStudentId());
        if (student != null) {
            String label = "accepted".equals(saved.getStatus()) ? "已受理" : "未受理";
            StringBuilder content = new StringBuilder(saved.getSemester() + "《" + saved.getCourseName() + "》重修意向" + label + "。");
            if (saved.getReviewNote() != null && !saved.getReviewNote().isEmpty()) {
                content.append("说明：").append(saved.getReviewNote());
            }
            content.append("最终选课结果请以教务系统为准。");
            notificationService.sendNotification(student.getId(), "重修意向审核结果", content.toString(),
                    NotificationService.TYPE_SYSTEM, "/student/schedule?tab=grades", saved.getId(), null,
                    NotificationService.LEVEL_NORMAL);
        }
        return serialize(saved, student);
    }

    private Map<String, Object> serialize(RetakeIntent row, User student) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", row.getId());
        m.put("student_id", row.getStudentId());
        m.put("student_name", student != null && student.getName() != null ? student.getName() : "");
        m.put("student_no", student != null && student.getUsername() != null ? student.getUsername() : "");
        m.put("class_name", student != null && student.getClassName() != null ? student.getClassName() : "");
        m.put("course_name", row.getCourseName());
        m.put("semester", row.getSemester());
        m.put("reason", row.getReason());
        m.put("status", row.getStatus());
        m.put("status_label", STATUS_LABELS.getOrDefault(row.getStatus(), row.getStatus()));
        m.put("review_note", row.getReviewNote());
        m.put("created_at", row.getCreatedAt() == null ? "" : row.getCreatedAt().toString());
        m.put("updated_at", row.getUpdatedAt() == null ? "" : row.getUpdatedAt().toString());
        return m;
    }
}
