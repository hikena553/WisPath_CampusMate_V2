package com.mian02.campus.module.school.controller;

import com.mian02.campus.module.school.service.SchoolService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 学校维度接口：公开目录 + 管理端维护（阶段三） */
@RestController
@RequiredArgsConstructor
public class SchoolController {

    private final SchoolService schoolService;

    /** 公开学校目录（注册页 / 企业端选择） */
    @GetMapping("/api/schools")
    public List<Map<String, Object>> listActive() {
        return schoolService.listActive();
    }

    @GetMapping("/api/admin/schools")
    public List<Map<String, Object>> adminList() {
        return schoolService.adminList();
    }

    @PostMapping("/api/admin/schools")
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        return schoolService.create(body);
    }

    @PutMapping("/api/admin/schools/{school_id}")
    public Map<String, Object> update(@PathVariable("school_id") int schoolId,
                                     @RequestBody Map<String, Object> body) {
        return schoolService.update(schoolId, body);
    }

    @DeleteMapping("/api/admin/schools/{school_id}")
    public Map<String, Object> delete(@PathVariable("school_id") int schoolId) {
        return schoolService.delete(schoolId);
    }
}
