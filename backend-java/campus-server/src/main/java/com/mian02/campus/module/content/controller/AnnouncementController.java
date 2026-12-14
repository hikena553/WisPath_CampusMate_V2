package com.mian02.campus.module.content.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.content.service.AnnouncementService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 公告：教师端（管理员）发布/编辑/撤回/触达提醒 + 学生端列表与已读。
 * 路径与 Python 端逐条一致（/api/teacher/announcements*、/api/student/announcements*）。
 */
@RestController
@RequiredArgsConstructor
public class AnnouncementController {

    private final AnnouncementService announcementService;

    // ==================== 教师端（管理员） ====================

    @GetMapping("/api/teacher/announcement-classes")
    public List<Map<String, Object>> listClasses(Authentication authentication) {
        return announcementService.listClasses(userId(authentication));
    }

    @GetMapping("/api/teacher/announcements")
    public List<Map<String, Object>> list(Authentication authentication) {
        return announcementService.listTeacherAnnouncements(userId(authentication));
    }

    @GetMapping("/api/teacher/announcements/page")
    public Map<String, Object> page(@RequestParam(value = "status", required = false) String status,
                                    @RequestParam(value = "page", defaultValue = "1") int page,
                                    @RequestParam(value = "page_size", defaultValue = "20") int pageSize,
                                    Authentication authentication) {
        return announcementService.page(userId(authentication), status, page, pageSize);
    }

    @PostMapping("/api/teacher/announcements")
    public Map<String, Object> create(@RequestParam("title") String title,
                                      @RequestParam("content") String content,
                                      @RequestParam(value = "urgency", defaultValue = "normal") String urgency,
                                      @RequestParam(value = "class_group_id", required = false) Integer classGroupId,
                                      @RequestParam(value = "file", required = false) MultipartFile file,
                                      Authentication authentication) {
        return announcementService.create(userId(authentication), title, content, urgency, classGroupId, file);
    }

    @PutMapping("/api/teacher/announcements/{announcement_id}")
    public Map<String, Object> update(@PathVariable("announcement_id") int announcementId,
                                      @RequestParam("title") String title,
                                      @RequestParam("content") String content,
                                      @RequestParam(value = "urgency", defaultValue = "normal") String urgency,
                                      @RequestParam(value = "class_group_id", required = false) Integer classGroupId,
                                      @RequestParam(value = "file", required = false) MultipartFile file,
                                      Authentication authentication) {
        return announcementService.update(userId(authentication), announcementId, title, content,
                urgency, classGroupId, file);
    }

    @DeleteMapping("/api/teacher/announcements/{announcement_id}")
    public Map<String, Object> delete(@PathVariable("announcement_id") int announcementId,
                                      Authentication authentication) {
        return announcementService.delete(userId(authentication), announcementId);
    }

    @PostMapping("/api/teacher/announcements/{announcement_id}/withdraw")
    public Map<String, Object> withdraw(@PathVariable("announcement_id") int announcementId,
                                        Authentication authentication) {
        return announcementService.withdraw(userId(authentication), announcementId);
    }

    @PostMapping("/api/teacher/announcements/{announcement_id}/republish")
    public Map<String, Object> republish(@PathVariable("announcement_id") int announcementId,
                                         Authentication authentication) {
        return announcementService.republish(userId(authentication), announcementId);
    }

    @GetMapping("/api/teacher/announcements/reach")
    public Map<String, Object> reach(Authentication authentication) {
        return announcementService.reach(userId(authentication));
    }

    @PostMapping("/api/teacher/announcements/remind")
    public Map<String, Object> remind(Authentication authentication) {
        return announcementService.remind(userId(authentication));
    }

    // ==================== 学生端 ====================

    @GetMapping("/api/student/announcements")
    public List<Map<String, Object>> listForStudent(
            @RequestParam(value = "unread_only", defaultValue = "false") boolean unreadOnly,
            Authentication authentication) {
        return announcementService.listStudentAnnouncements(userId(authentication), unreadOnly);
    }

    @GetMapping("/api/student/announcements/unread-count")
    public Map<String, Object> unreadCount(Authentication authentication) {
        return announcementService.unreadCount(userId(authentication));
    }

    @PostMapping("/api/student/announcements/{announcement_id}/read")
    public Map<String, Object> markRead(@PathVariable("announcement_id") int announcementId,
                                        Authentication authentication) {
        return announcementService.markRead(userId(authentication), announcementId);
    }

    private static long userId(Authentication authentication) {
        return ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
