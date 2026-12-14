package com.mian02.campus.module.profile.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.profile.service.ScoringService;
import com.mian02.campus.module.profile.service.StudentProfileService;
import com.mian02.campus.module.user.entity.StudentProfileSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 学生画像接口（/api/profile，复刻 Python app/api/profile.py 的 8 个端点）。
 * 返回 Map 保持 snake_case 字段名与 Python 完全一致。
 */
@RestController
@RequestMapping("/api/profile")
@RequiredArgsConstructor
public class ProfileController {

    private final StudentProfileService profileService;
    private final ScoringService scoringService;

    @GetMapping("/me")
    public Map<String, Object> myProfile(Authentication authentication) {
        AuthenticatedUser user = principal(authentication);
        if (!"student".equalsIgnoreCase(user.role())) {
            throw BizException.forbidden("仅学生可查看本人画像");
        }
        StudentProfileSnapshot snapshot = profileService.getLatestProfile((int) user.id());
        if (snapshot == null) {
            snapshot = profileService.ensureInitialProfile((int) user.id());
        }
        return serializeProfile(snapshot);
    }

    @GetMapping("/me/trajectory")
    public Map<String, Object> myTrajectory(Authentication authentication) {
        AuthenticatedUser user = principal(authentication);
        if (!"student".equalsIgnoreCase(user.role())) {
            throw BizException.forbidden("仅学生可查看本人成长轨迹");
        }
        return scoringService.getTrajectory((int) user.id());
    }

    @GetMapping("/student/{student_id}")
    public Map<String, Object> studentProfile(@PathVariable("student_id") int studentId, Authentication authentication) {
        AuthenticatedUser user = principal(authentication);
        profileService.assertStudentVisible(user.id(), user.role(), studentId);
        return serializeProfile(profileService.getLatestProfile(studentId));
    }

    @GetMapping("/student/{student_id}/trends")
    public Map<String, Object> studentTrends(@PathVariable("student_id") int studentId, Authentication authentication) {
        AuthenticatedUser user = principal(authentication);
        profileService.assertStudentVisible(user.id(), user.role(), studentId);
        List<StudentProfileSnapshot> history = profileService.getProfileHistory(studentId, 30);
        List<Map<String, Object>> trends = new ArrayList<>();
        for (StudentProfileSnapshot h : history) {
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("date", String.valueOf(h.getSnapshotDate()));
            point.put("academic_score", h.getAcademicScore());
            point.put("psychological_risk", h.getPsychologicalRisk());
            point.put("engagement_score", h.getEngagementScore());
            point.put("growth_score", h.getGrowthScore());
            point.put("overall_risk", h.getOverallRisk());
            trends.add(point);
        }
        java.util.Collections.reverse(trends);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("trends", trends);
        return out;
    }

    @GetMapping("/cohort/{student_id}")
    public Map<String, Object> studentCohort(@PathVariable("student_id") int studentId, Authentication authentication) {
        AuthenticatedUser user = principal(authentication);
        profileService.assertStudentVisible(user.id(), user.role(), studentId);
        Map<String, Object> cohort = scoringService.getCohortPercentile(studentId, null);
        List<Map<String, Object>> comparisons = new ArrayList<>();
        for (Map.Entry<String, Object> e : cohort.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("dimension", e.getKey());
            item.put("student_score", 0);
            item.put("cohort_avg", 0);
            item.put("percentile", e.getValue());
            comparisons.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("comparisons", comparisons);
        return out;
    }

    @GetMapping("/student/{student_id}/risk-indicators")
    public List<Map<String, Object>> studentRiskIndicators(@PathVariable("student_id") int studentId,
                                                           Authentication authentication) {
        AuthenticatedUser user = principal(authentication);
        profileService.assertStudentVisible(user.id(), user.role(), studentId);
        return scoringService.getRiskIndicators(studentId);
    }

    @GetMapping("/student/{student_id}/trajectory")
    public Map<String, Object> studentTrajectory(@PathVariable("student_id") int studentId, Authentication authentication) {
        AuthenticatedUser user = principal(authentication);
        profileService.assertStudentVisible(user.id(), user.role(), studentId);
        return scoringService.getTrajectory(studentId);
    }

    @PostMapping("/refresh")
    public Map<String, Object> refreshProfiles() {
        profileService.refreshAllProfilesAsync();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "画像刷新已启动");
        return out;
    }

    // ==================== 内部工具 ====================

    private static AuthenticatedUser principal(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }

    private Map<String, Object> serializeProfile(StudentProfileSnapshot s) {
        if (s == null) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", s.getId());
        out.put("student_id", s.getStudentId());
        out.put("snapshot_date", String.valueOf(s.getSnapshotDate()));
        out.put("academic_score", s.getAcademicScore());
        out.put("psychological_risk", s.getPsychologicalRisk());
        out.put("engagement_score", s.getEngagementScore());
        out.put("growth_score", s.getGrowthScore());
        out.put("overall_risk", s.getOverallRisk());
        out.put("behavioral_patterns", profileService.parseJson(s.getBehavioralPatterns(), null));
        out.put("key_insights", profileService.parseJson(s.getKeyInsights(), null));
        out.put("created_at", s.getCreatedAt());
        return out;
    }
}
