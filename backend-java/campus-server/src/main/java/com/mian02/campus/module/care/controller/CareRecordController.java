package com.mian02.campus.module.care.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.care.service.CareRecordService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 教师侧写记录（对应 Python app/api/care_record.py）：
 * 关怀记录 / 谈心谈话 / 评语，同时提供「我的工作量」统计。
 * 角色由 route-rules.json 限定为管理员。
 */
@RestController
@RequestMapping("/api/care-records")
@RequiredArgsConstructor
public class CareRecordController {

    private final CareRecordService careRecordService;

    @GetMapping("/workload")
    public Map<String, Object> workload(Authentication authentication) {
        User user = careRecordService.requireCurrentUser(currentUserId(authentication));
        return careRecordService.workloadStats(user.getId());
    }

    @GetMapping("")
    public List<Map<String, Object>> list(
            @RequestParam(value = "student_id", required = false) Integer studentId,
            @RequestParam(value = "record_type", required = false) String recordType,
            @RequestParam(value = "limit", defaultValue = "100") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset,
            Authentication authentication) {
        if (limit < 1 || limit > 200) {
            throw BizException.unprocessable("limit 需在 1 到 200 之间");
        }
        if (offset < 0) {
            throw BizException.unprocessable("offset 需大于等于 0");
        }
        User user = careRecordService.requireCurrentUser(currentUserId(authentication));
        if (studentId != null) {
            careRecordService.assertStudentVisible(user, studentId);
            return careRecordService.listRecords(studentId, null, recordType, limit, offset);
        }
        // 未指定学生时只返回本人撰写的记录，避免越权浏览
        return careRecordService.listRecords(null, user.getId(), recordType, limit, offset);
    }

    @PostMapping("")
    public Map<String, Object> create(
            @RequestBody(required = false) CareRecordService.CareRecordPayload payload,
            Authentication authentication) {
        User user = careRecordService.requireCurrentUser(currentUserId(authentication));
        return careRecordService.createRecord(user, payload);
    }

    @PatchMapping("/{record_id}")
    public Map<String, Object> update(@PathVariable("record_id") int recordId,
                                      @RequestBody(required = false) Map<String, Object> payload,
                                      Authentication authentication) {
        User user = careRecordService.requireCurrentUser(currentUserId(authentication));
        return careRecordService.updateRecord(user, recordId, payload);
    }

    @DeleteMapping("/{record_id}")
    public Map<String, Object> delete(@PathVariable("record_id") int recordId,
                                      Authentication authentication) {
        User user = careRecordService.requireCurrentUser(currentUserId(authentication));
        return careRecordService.deleteRecord(user, recordId);
    }

    private int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
