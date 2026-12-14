package com.mian02.campus.module.service.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.service.entity.PeerSurvey;
import com.mian02.campus.module.service.service.PeerSurveyAnalysisService;
import com.mian02.campus.module.service.service.PeerSurveyService;
import com.mian02.campus.module.service.service.TeacherAiDraftService;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 匿名问卷互评（对应 Python app/api/peer_survey.py）。
 * 管理员接口由 route-rules 拦截，「只能操作本人创建的问卷」在 controller 内判定（与 Python 一致）。
 */
@Slf4j
@RestController
@RequestMapping("/api/peer-surveys")
@RequiredArgsConstructor
public class PeerSurveyController {

    private final PeerSurveyService surveyService;
    private final PeerSurveyAnalysisService analysisService;
    private final TeacherAiDraftService teacherAiDraftService;

    @GetMapping("/mine")
    public List<Map<String, Object>> myResults(Authentication authentication) {
        return surveyService.myResults(currentUser(authentication).getId());
    }

    @GetMapping("")
    public List<Map<String, Object>> list(
            @RequestParam(value = "limit", defaultValue = "100") int limit,
            @RequestParam(value = "offset", defaultValue = "0") int offset,
            Authentication authentication) {
        if (limit < 1 || limit > 300) {
            throw BizException.unprocessable("limit 需在 1 到 300 之间");
        }
        if (offset < 0) {
            throw BizException.unprocessable("offset 需大于等于 0");
        }
        return surveyService.listSurveys(currentUser(authentication), limit, offset);
    }

    @GetMapping("/overview")
    public Map<String, Object> overview(Authentication authentication) {
        currentUser(authentication);
        return surveyService.overview();
    }

    /** 学生填写匿名问卷时的 AI 建议：学生可用，失败回退本地草稿。 */
    @PostMapping("/ai-suggestion")
    public Map<String, Object> aiSuggestion(@RequestBody(required = false) PeerSurveyService.SuggestionPayload payload,
                                            Authentication authentication) {
        User user = currentUser(authentication);
        if (!"STUDENT".equalsIgnoreCase(user.getRole())) {
            throw BizException.forbidden("Forbidden");
        }
        String brief = payload == null || payload.brief() == null ? "" : payload.brief();
        List<String> points = payload == null || payload.points() == null ? List.of() : payload.points();
        String reference = payload == null || payload.reference() == null ? "" : payload.reference();
        Integer rawMaxLength = payload == null ? null : payload.max_length();
        int maxLength = rawMaxLength == null ? 500 : rawMaxLength;
        if (brief.length() > 500) {
            throw BizException.unprocessable("brief 长度不能超过 500");
        }
        if (points.size() > 10) {
            throw BizException.unprocessable("points 数量不能超过 10");
        }
        if (reference.length() > 1200) {
            throw BizException.unprocessable("reference 长度不能超过 1200");
        }
        if (maxLength < 20 || maxLength > 2000) {
            throw BizException.unprocessable("max_length 需在 20 到 2000 之间");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        try {
            out.put("text", teacherAiDraftService.aiDraft("给同学的匿名评价建议", brief, points, reference, maxLength));
            out.put("source", "ai");
        } catch (Exception e) {
            log.warn("学生问卷 AI 建议失败，使用本地兜底: {}", e.getMessage());
            out.put("text", teacherAiDraftService.fallbackText(brief, points, reference, maxLength));
            out.put("source", "rule");
        }
        return out;
    }

    /** AI 辅助发起：一句场景描述 → 推荐标题与评价维度（模型不可用时本地兜底）。 */
    @PostMapping("/ai-draft")
    public Map<String, Object> aiDraft(@RequestBody(required = false) PeerSurveyService.AIDraftPayload payload,
                                       Authentication authentication) {
        currentUser(authentication);
        String scene = payload == null || payload.scene() == null ? "" : payload.scene();
        if (scene.length() > 200) {
            throw BizException.unprocessable("scene 长度不能超过 200");
        }
        return surveyService.aiDraft(scene, payload == null ? null : payload.target_type());
    }

    @PostMapping("")
    public Map<String, Object> create(@RequestBody(required = false) PeerSurveyService.CreatePayload payload,
                                      Authentication authentication) {
        return surveyService.create(currentUser(authentication), payload);
    }

    @PutMapping("/{survey_id}")
    public Map<String, Object> update(@PathVariable("survey_id") int surveyId,
                                      @RequestBody(required = false) PeerSurveyService.UpdatePayload payload,
                                      Authentication authentication) {
        currentUser(authentication);
        PeerSurvey survey = surveyService.require(surveyId);
        return surveyService.update(survey, payload == null ? new PeerSurveyService.UpdatePayload(
                null, null, null, null, null, null, null) : payload);
    }

    @DeleteMapping("/{survey_id}")
    public Map<String, Object> delete(@PathVariable("survey_id") int surveyId, Authentication authentication) {
        currentUser(authentication);
        return surveyService.delete(surveyService.require(surveyId));
    }

    @PostMapping("/{survey_id}/duplicate")
    public Map<String, Object> duplicate(@PathVariable("survey_id") int surveyId, Authentication authentication) {
        User user = currentUser(authentication);
        return surveyService.duplicate(surveyService.require(surveyId), user.getId());
    }

    @PatchMapping("/{survey_id}/status")
    public Map<String, Object> updateStatus(@PathVariable("survey_id") int surveyId,
                                            @RequestBody(required = false) PeerSurveyService.StatusPayload payload,
                                            Authentication authentication) {
        User user = currentUser(authentication);
        PeerSurvey survey = surveyService.require(surveyId);
        requireOwnerOrAdmin(user, survey, "只能操作本人创建的问卷");
        return surveyService.updateStatus(survey, payload == null ? null : payload.status());
    }

    /** 匿名提交：不记录提交人，仅落 HMAC 令牌用于防重。 */
    @PostMapping("/{survey_id}/responses")
    public Map<String, Object> submit(@PathVariable("survey_id") int surveyId,
                                      @RequestBody(required = false) PeerSurveyService.SubmitPayload payload,
                                      Authentication authentication) {
        User user = currentUser(authentication);
        return surveyService.submitResponse(surveyId, payload == null
                ? new PeerSurveyService.SubmitPayload(null, Map.of(), null) : payload, user);
    }

    @GetMapping("/{survey_id}/result")
    public Map<String, Object> result(@PathVariable("survey_id") int surveyId,
                                      @RequestParam(value = "target_teacher_id", required = false) Integer targetTeacherId,
                                      Authentication authentication) {
        User user = currentUser(authentication);
        PeerSurvey survey = surveyService.require(surveyId);
        requireOwnerOrAdmin(user, survey, "只能查看本人创建的问卷结果");
        return surveyService.aggregate(survey, targetTeacherId);
    }

    /** 单份问卷的智能分析：优先大模型，失败时回退本地规则。 */
    @GetMapping("/{survey_id}/analysis")
    public Map<String, Object> analysis(@PathVariable("survey_id") int surveyId, Authentication authentication) {
        User user = currentUser(authentication);
        PeerSurvey survey = surveyService.require(surveyId);
        requireOwnerOrAdmin(user, survey, "只能分析本人创建的问卷");
        return analysisService.analyze(survey);
    }

    private User currentUser(Authentication authentication) {
        return surveyService.requireCurrentUser(
                (int) ((AuthenticatedUser) authentication.getPrincipal()).id());
    }

    private static void requireOwnerOrAdmin(User user, PeerSurvey survey, String message) {
        if (!"ADMIN".equalsIgnoreCase(user.getRole()) && !user.getId().equals(survey.getCreatedBy())) {
            throw BizException.forbidden(message);
        }
    }
}
