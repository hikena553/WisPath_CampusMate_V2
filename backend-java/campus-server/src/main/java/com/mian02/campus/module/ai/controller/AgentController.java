package com.mian02.campus.module.ai.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.redis.RateLimitService;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.ai.service.AgentAccountService;
import com.mian02.campus.module.ai.service.AgentDailyReportService;
import com.mian02.campus.module.ai.service.AgentLlmService;
import com.mian02.campus.module.ai.service.AgentProactiveService;
import com.mian02.campus.module.ai.service.AgentRecommendationService;
import com.mian02.campus.module.ai.service.TeacherDailyReportService;
import com.mian02.campus.module.user.entity.User;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * AI 智能体接口（对应 Python app/api/agent.py）：
 * - POST /api/agent/chat（多 Agent 编排，待实现）
 * - POST /api/agent/analyze（流式纯文本生成）
 * - POST /api/agent/speech-to-text（语音识别，待实现）
 * - GET  /api/agent/recommendations
 * - GET  /api/agent/proactive
 * - GET  /api/agent/proactive/insight
 * - GET  /api/agent/daily-report
 * - GET  /api/agent/teacher-daily-report
 */
@Slf4j
@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentController {

    private static final int RATE_CHAT_PER_MIN = 30;
    private static final int RATE_ANALYZE_PER_MIN = 20;
    private static final int RATE_RECOMMENDATIONS_PER_MIN = 10;
    private static final int RATE_STT_PER_MIN = 10;

    private final RateLimitService rateLimitService;
    private final AgentAccountService accountService;
    private final AgentRecommendationService recommendationService;
    private final AgentProactiveService proactiveService;
    private final AgentDailyReportService dailyReportService;
    private final TeacherDailyReportService teacherDailyReportService;
    private final AgentLlmService llmService;

    private static int currentUserId(Authentication authentication) {
        return (int) ((AuthenticatedUser) authentication.getPrincipal()).id();
    }

    private static String clientIp(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        return ip == null ? "unknown" : ip;
    }

    private User loadUser(Authentication authentication) {
        return accountService.getUser(currentUserId(authentication));
    }

    private static String lowerRole(User user) {
        return user.getRole() == null ? "" : user.getRole().toLowerCase(java.util.Locale.ROOT);
    }

    // ==================== 推荐问题 ====================

    @GetMapping("/recommendations")
    public Map<String, Object> recommendations(Authentication authentication) {
        User user = loadUser(authentication);
        rateLimitService.check("agent:rec:user:" + user.getId(), RATE_RECOMMENDATIONS_PER_MIN, 60,
                "请求过于频繁，请稍候再试");
        return recommendationService.recommendations(user);
    }

    // ==================== 主动触达 ====================

    @GetMapping("/proactive")
    public Map<String, Object> proactive(@RequestParam(value = "student_id", required = false) Integer studentId,
                                         Authentication authentication) {
        User user = loadUser(authentication);
        return proactiveService.proactive(user, studentId);
    }

    @GetMapping("/proactive/insight")
    public Map<String, Object> proactiveInsight(Authentication authentication) {
        User user = loadUser(authentication);
        return proactiveService.proactiveInsight(user);
    }

    // ==================== 日报 ====================

    @GetMapping("/daily-report")
    public Map<String, Object> dailyReport(Authentication authentication) {
        User user = loadUser(authentication);
        if (!"student".equals(lowerRole(user))) {
            throw BizException.forbidden("今日报告仅学生可用");
        }
        return dailyReportService.buildDailyReport(user);
    }

    @GetMapping("/teacher-daily-report")
    public Map<String, Object> teacherDailyReport(Authentication authentication) {
        User user = loadUser(authentication);
        if (!"admin".equals(lowerRole(user))) {
            throw BizException.forbidden("教师日报仅教师可用");
        }
        return teacherDailyReportService.buildTeacherDailyReport(user);
    }

    // ==================== 分析流 ====================

    @PostMapping("/analyze")
    public ResponseEntity<StreamingResponseBody> analyze(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request,
            Authentication authentication) {
        User user = loadUser(authentication);
        String ip = clientIp(request);
        rateLimitService.check("agent:analyze:user:" + user.getId(), RATE_ANALYZE_PER_MIN, 60,
                "请求过于频繁，请稍候再试");
        rateLimitService.check("agent:analyze:ip:" + ip, RATE_ANALYZE_PER_MIN * 3, 60,
                "当前网络请求过于频繁，请稍候再试");
        if (body == null) {
            throw BizException.unprocessable("请求参数校验失败: prompt");
        }
        Object promptRaw = body.get("prompt");
        if (!(promptRaw instanceof String prompt)) {
            throw BizException.unprocessable("请求参数校验失败: prompt");
        }
        StreamingResponseBody stream = out -> llmService.analyzeStream(prompt, user, piece -> {
            try {
                out.write(piece.getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (Exception e) {
                log.debug("analyze stream write failed: {}", e.getMessage());
            }
        });
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "event-stream", StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noCache())
                .header("Connection", "keep-alive")
                .body(stream);
    }

    // ==================== 语音转文字 ====================

    @PostMapping("/speech-to-text")
    public Map<String, Object> speechToText(@RequestParam(value = "file", required = false) MultipartFile file,
                                            Authentication authentication, HttpServletRequest request) {
        User user = loadUser(authentication);
        rateLimitService.check("agent:stt:user:" + user.getId(), RATE_STT_PER_MIN, 60,
                "语音识别请求过于频繁，请稍候再试");
        rateLimitService.check("agent:stt:ip:" + clientIp(request), RATE_STT_PER_MIN * 3, 60,
                "当前网络请求过于频繁，请稍候再试");
        if (file == null) {
            throw BizException.unprocessable("请求参数校验失败: file");
        }
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isEmpty()) {
            throw BizException.badRequest("文件名为空");
        }
        String ext = filename.contains(".")
                ? filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT)
                : "";
        java.util.Set<String> allowed = java.util.Set.of("wav", "mp3", "webm", "ogg", "m4a");
        if (!allowed.contains(ext)) {
            // 文案顺序与 Python 端 set 迭代顺序保持一致（验收按字符串精确比对）
            throw BizException.badRequest("不支持的音频格式: " + ext + "，支持: mp3, m4a, wav, webm, ogg");
        }
        if (file.getSize() > 10L * 1024 * 1024) {
            throw BizException.badRequest("音频文件不能超过 10MB");
        }
        try {
            byte[] content = file.getBytes();
            String text = llmService.speechToText(content, filename);
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            out.put("text", text);
            return out;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(502, e.getMessage() == null ? "语音识别服务暂时不可用" : e.getMessage());
        }
    }

    // ==================== 对话（占位，后续实现） ====================

    @PostMapping("/chat")
    public ResponseEntity<StreamingResponseBody> chat(
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request,
            Authentication authentication) {
        User user = loadUser(authentication);
        rateLimitService.check("agent:chat:user:" + user.getId(), RATE_CHAT_PER_MIN, 60,
                "请求过于频繁，请稍候再试");
        rateLimitService.check("agent:chat:ip:" + clientIp(request), RATE_CHAT_PER_MIN * 3, 60,
                "当前网络请求过于频繁，请稍候再试");
        if (body == null || !(body.get("message") instanceof String message)) {
            throw BizException.unprocessable("请求参数校验失败: message");
        }
        int maxInput = (int) llmService.maxInputChars();
        if (message.length() > maxInput) {
            throw BizException.badRequest("消息过长，最多允许 " + maxInput + " 字");
        }
        throw new BizException(501, "智能体对话暂未迁移到 Java 后端");
    }
}
