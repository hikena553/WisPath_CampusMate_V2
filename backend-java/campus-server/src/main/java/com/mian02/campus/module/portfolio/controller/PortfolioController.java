package com.mian02.campus.module.portfolio.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.portfolio.service.PortfolioService;
import com.mian02.campus.module.portfolio.service.ResumeExportService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 我的作品集（/api/portfolio 14 个端点）：证书荣誉 + 个人简历 + 简历导出。 */
@RestController
@RequiredArgsConstructor
public class PortfolioController {

    private final PortfolioService portfolioService;
    private final ResumeExportService resumeExportService;

    // ==================== 证书荣誉 ====================

    @GetMapping("/api/portfolio/certificates")
    public List<Map<String, Object>> listCertificates(Authentication authentication) {
        return portfolioService.listCertificates(userId(authentication));
    }

    @PostMapping("/api/portfolio/certificates")
    public Map<String, Object> createCertificate(@RequestBody Map<String, Object> body,
                                                 Authentication authentication) {
        return portfolioService.createCertificate(userId(authentication), body);
    }

    @PutMapping("/api/portfolio/certificates/{cert_id}")
    public Map<String, Object> updateCertificate(@PathVariable("cert_id") int certId,
                                                 @RequestBody Map<String, Object> body,
                                                 Authentication authentication) {
        return portfolioService.updateCertificate(userId(authentication), certId, body);
    }

    @DeleteMapping("/api/portfolio/certificates/{cert_id}")
    public Map<String, Object> deleteCertificate(@PathVariable("cert_id") int certId,
                                                 Authentication authentication) {
        return portfolioService.deleteCertificate(userId(authentication), certId);
    }

    @GetMapping("/api/portfolio/certificates/admin/list")
    public List<Map<String, Object>> listCertificatesForAdmin(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword) {
        return portfolioService.listCertificatesForAdmin(status, keyword);
    }

    @PostMapping("/api/portfolio/certificates/{cert_id}/review")
    public Map<String, Object> reviewCertificate(@PathVariable("cert_id") int certId,
                                                 @RequestBody Map<String, Object> body,
                                                 Authentication authentication) {
        return portfolioService.reviewCertificate(userId(authentication), certId, body);
    }

    // ==================== 个人简历 ====================

    @GetMapping("/api/portfolio/resumes")
    public List<Map<String, Object>> listResumes(Authentication authentication) {
        return portfolioService.listResumes(userId(authentication));
    }

    @PostMapping("/api/portfolio/resumes")
    public Map<String, Object> createResume(@RequestBody Map<String, Object> body,
                                            Authentication authentication) {
        return portfolioService.createResume(userId(authentication), body);
    }

    @PutMapping("/api/portfolio/resumes/{resume_id}/current")
    public Map<String, Object> setCurrentResume(@PathVariable("resume_id") int resumeId,
                                                Authentication authentication) {
        return portfolioService.setCurrentResume(userId(authentication), resumeId);
    }

    @DeleteMapping("/api/portfolio/resumes/{resume_id}")
    public Map<String, Object> deleteResume(@PathVariable("resume_id") int resumeId,
                                            Authentication authentication) {
        return portfolioService.deleteResume(userId(authentication), resumeId);
    }

    // ==================== 简历导出 ====================

    @GetMapping("/api/portfolio/resume/options")
    public Map<String, Object> resumeOptions() {
        return resumeExportService.options();
    }

    @GetMapping("/api/portfolio/resume/template-preview")
    public Map<String, Object> resumeTemplatePreview(
            @RequestParam(name = "template_key", required = false, defaultValue = "classic") String templateKey,
            @RequestParam(name = "photo_url", required = false) String photoUrl,
            @RequestParam(required = false) String industry,
            @RequestParam(name = "job_key", required = false) String jobKey,
            @RequestParam(name = "custom_job", required = false) String customJob,
            @RequestParam(name = "job_type", required = false, defaultValue = "") String jobType,
            @RequestParam(required = false, defaultValue = "") String city,
            Authentication authentication) {
        return resumeExportService.templatePreview(userId(authentication), templateKey, photoUrl,
                industry, jobKey, customJob, jobType, city);
    }

    @PostMapping("/api/portfolio/resume/match")
    public Map<String, Object> resumeMatch(@RequestBody Map<String, Object> body,
                                           Authentication authentication) {
        return resumeExportService.match(userId(authentication), body);
    }

    @PostMapping("/api/portfolio/resume/generate")
    public Map<String, Object> resumeGenerate(@RequestBody Map<String, Object> body,
                                              Authentication authentication) {
        return resumeExportService.generate(userId(authentication), body);
    }

    private static int userId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
