package com.mian02.campus.module.service.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.SecurityProperties;
import com.mian02.campus.module.academic.entity.College;
import com.mian02.campus.module.academic.mapper.CollegeMapper;
import com.mian02.campus.module.ai.service.LlmChatService;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.service.entity.PeerSurvey;
import com.mian02.campus.module.service.entity.PeerSurveyResponse;
import com.mian02.campus.module.service.mapper.PeerSurveyMapper;
import com.mian02.campus.module.service.mapper.PeerSurveyResponseMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 匿名问卷互评（对应 Python app/api/peer_survey.py + services/peer_survey_service.py）。
 *
 * 匿名硬约束（与 Python 完全一致）：
 * - `peer_survey_responses` 不存提交人，只用 HMAC 匿名令牌防重，令牌不出任何接口；
 * - 结果只返回聚合分布，样本量 < {@link #MIN_SAMPLE} 时不出均分与分布；
 * - 令牌 = HMAC-SHA256(SECRET_KEY, "peer-survey:{survey_id}:{user_id}") 十六进制前 48 位，
 *   必须与 Python 逐位一致，否则两侧互相认为对方没交过卷。
 *
 * 口径：`status` / `target_type` 列存枚举名（DRAFT/OPEN/CLOSED、PEER/STUDENT），出入参小写；
 * `created_at` / `submitted_at` 是本地时间（Python 默认 datetime.now），对外 ISO 秒。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PeerSurveyService {

    /** 低于该样本量不出分布（防止小样本反推个人） */
    public static final int MIN_SAMPLE = 5;

    private static final DateTimeFormatter ISO_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final List<String> STATUSES = List.of("DRAFT", "OPEN", "CLOSED");

    private static final Map<String, List<String>> DEFAULT_LABELS = Map.of(
            "PEER", List.of("关心学生", "处事公正", "沟通及时", "工作负责"),
            "STUDENT", List.of("学习态度", "纪律表现", "协作沟通", "文明礼仪", "成长进步"));

    private static final List<DraftRule> DRAFT_RULES = List.of(
            new DraftRule(List.of("教学", "课堂", "评教", "课程"), "课程教学反馈",
                    List.of("讲解清晰", "课堂互动", "进度适中", "学习收获", "资料实用")),
            new DraftRule(List.of("活动", "比赛", "讲座", "培训"), "活动组织反馈",
                    List.of("组织有序", "内容有用", "时间安排", "参与收获", "愿意推荐")),
            new DraftRule(List.of("家访", "家长", "家校", "沟通"), "家校沟通反馈",
                    List.of("沟通及时", "信息清晰", "态度耐心", "协同有效")),
            new DraftRule(List.of("互评", "辅导员", "同事", "协作"), "辅导员互评",
                    List.of("关心学生", "处事公正", "沟通及时", "工作负责")));

    private final PeerSurveyMapper surveyMapper;
    private final PeerSurveyResponseMapper responseMapper;
    private final UserMapper userMapper;
    private final CollegeMapper collegeMapper;
    private final NotificationService notificationService;
    private final SecurityProperties securityProperties;
    private final ObjectMapper objectMapper;
    private final LlmChatService llmChatService;

    private record DraftRule(List<String> keywords, String title, List<String> labels) {
    }

    // ==================== 请求体 ====================

    public record QuestionPayload(String key, String label, Integer max) {
    }

    public record CreatePayload(String title, String target_type, String target_scope, Integer target_id,
                                String period, String scale_hint, List<QuestionPayload> questions,
                                String status) {
    }

    public record UpdatePayload(String title, String target_type, String target_scope, Integer target_id,
                                String period, String scale_hint, List<QuestionPayload> questions) {
    }

    public record StatusPayload(String status) {
    }

    public record SubmitPayload(Integer target_teacher_id, Map<String, Object> scores, String suggestion) {
    }

    public record AIDraftPayload(String scene, String target_type) {
    }

    public record SuggestionPayload(String brief, List<String> points, String reference, Integer max_length) {
    }

    // ==================== 基础查询 ====================

    public User requireCurrentUser(int id) {
        User user = userMapper.selectById(id);
        if (user == null) {
            throw BizException.notFound("用户不存在");
        }
        return user;
    }

    public PeerSurvey require(int surveyId) {
        PeerSurvey survey = surveyMapper.selectById(surveyId);
        if (survey == null) {
            throw BizException.notFound("问卷不存在");
        }
        return survey;
    }

    /** 匿名令牌：HMAC 摘要，仅用于防重，不暴露身份（与 Python compute_token 一致）。 */
    public String computeToken(int userId, int surveyId) {
        String secret = securityProperties.getSecretKey();
        if (secret == null || secret.isEmpty()) {
            throw new IllegalStateException("campus.security.secret-key 未配置，无法计算匿名令牌");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(
                    ("peer-survey:" + surveyId + ":" + userId).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.substring(0, 48);
        } catch (Exception e) {
            throw new IllegalStateException("计算匿名令牌失败: " + e.getMessage(), e);
        }
    }

    public boolean hasSubmitted(int surveyId, String token) {
        return responseMapper.selectCount(new QueryWrapper<PeerSurveyResponse>()
                .eq("survey_id", surveyId)
                .eq("anonymous_token", token)) > 0;
    }

    private int countResponses(int surveyId) {
        return Math.toIntExact(responseMapper.selectCount(
                new QueryWrapper<PeerSurveyResponse>().eq("survey_id", surveyId)));
    }

    // ==================== 可见范围 ====================

    /** 问卷可见/可提交的学生范围（与 Python _eligible_student_query 一致）。 */
    private List<Integer> eligibleStudentIds(PeerSurvey survey) {
        QueryWrapper<User> wrapper = new QueryWrapper<User>().select("id").eq("role", "STUDENT");
        String scope = survey.getTargetScope();
        if ("college".equals(scope)) {
            if (isBlank(survey.getTargetName())) {
                return List.of();
            }
            wrapper.eq("college", survey.getTargetName());
        } else if ("student".equals(scope)) {
            User target = targetStudent(survey);
            if (target == null) {
                return List.of();
            }
            wrapper.ne("id", target.getId());
            if (target.getClassGroupId() != null) {
                wrapper.eq("class_group_id", target.getClassGroupId());
            } else if (!isBlank(target.getCollege())) {
                // 未分班时退回到同学院，避免把评价范围扩大到全校
                wrapper.eq("college", target.getCollege());
            } else {
                return List.of();
            }
        } else if (!"STUDENT".equals(survey.getTargetType())) {
            return List.of();
        }
        List<Integer> ids = new ArrayList<>();
        for (Object row : userMapper.selectObjs(wrapper)) {
            if (row instanceof Number number) {
                ids.add(number.intValue());
            }
        }
        return ids;
    }

    private User targetStudent(PeerSurvey survey) {
        if (!"student".equals(survey.getTargetScope()) || survey.getTargetId() == null) {
            return null;
        }
        return userMapper.selectOne(new QueryWrapper<User>()
                .eq("id", survey.getTargetId())
                .eq("role", "STUDENT")
                .last("LIMIT 1"));
    }

    /** 当前用户是否在问卷对象范围内（管理员恒真，非学生恒假）。 */
    public boolean isEligible(PeerSurvey survey, User user) {
        if (isAdmin(user)) {
            return true;
        }
        if (!"STUDENT".equalsIgnoreCase(user.getRole())) {
            return false;
        }
        return eligibleStudentIds(survey).contains(user.getId());
    }

    // ==================== 列表 / 序列化 ====================

    public List<Map<String, Object>> listSurveys(User user, int limit, int offset) {
        List<PeerSurvey> surveys = surveyMapper.selectList(new QueryWrapper<PeerSurvey>()
                .orderByAsc("status").orderByDesc("id"));
        if (user != null && "STUDENT".equalsIgnoreCase(user.getRole())) {
            // 学生只能看到已开放且符合对象范围的问卷：草稿/已关闭问卷不应经 API 泄漏
            List<PeerSurvey> visible = new ArrayList<>();
            for (PeerSurvey survey : surveys) {
                if ("OPEN".equals(survey.getStatus()) && isEligible(survey, user)) {
                    visible.add(survey);
                }
            }
            surveys = visible;
        }
        int from = Math.min(offset, surveys.size());
        int to = Math.min(offset + limit, surveys.size());
        List<Map<String, Object>> out = new ArrayList<>();
        for (PeerSurvey survey : surveys.subList(from, to)) {
            Map<String, Object> item = serialize(survey, countResponses(survey.getId()), false);
            if (user != null) {
                item.put("my_submitted", hasSubmitted(survey.getId(), computeToken(user.getId(), survey.getId())));
            }
            out.add(item);
        }
        return out;
    }

    public Map<String, Object> serialize(PeerSurvey survey, int responseCount, boolean mySubmitted) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", survey.getId());
        out.put("title", survey.getTitle());
        out.put("target_type", survey.getTargetType() == null
                ? "student" : survey.getTargetType().toLowerCase(Locale.ROOT));
        out.put("target_scope", survey.getTargetScope());
        out.put("target_id", survey.getTargetId());
        out.put("target_name", survey.getTargetName());
        out.put("period", survey.getPeriod());
        out.put("scale_hint", survey.getScaleHint());
        out.put("questions", loadQuestions(survey.getQuestionsJson()));
        out.put("status", survey.getStatus() == null ? "draft" : survey.getStatus().toLowerCase(Locale.ROOT));
        out.put("created_by", survey.getCreatedBy());
        out.put("created_at", survey.getCreatedAt() == null ? "" : survey.getCreatedAt().format(ISO_SECONDS));
        out.put("response_count", responseCount);
        out.put("my_submitted", mySubmitted);
        return out;
    }

    // ==================== 写操作 ====================

    @Transactional
    public Map<String, Object> create(User user, CreatePayload payload) {
        if (payload == null) {
            throw BizException.unprocessable("请求体不能为空");
        }
        validateTitle(payload.title());
        if (payload.target_id() == null || payload.target_id() <= 0) {
            throw BizException.unprocessable("target_id 需大于 0");
        }
        if (payload.scale_hint() != null && payload.scale_hint().length() > 200) {
            throw BizException.unprocessable("scale_hint 长度不能超过 200");
        }
        validateQuestions(payload.questions());
        String targetType = payload.target_type() == null ? "student" : payload.target_type();
        if ("peer".equals(targetType)) {
            throw BizException.badRequest("匿名问卷评价对象只能是学生");
        }
        String targetScope = payload.target_scope() == null ? "college" : payload.target_scope();
        String targetName = resolveTarget(targetScope, payload.target_id());
        List<Map<String, Object>> cleaned = cleanSurveyQuestions(payload.questions());
        if (cleaned.isEmpty()) {
            throw BizException.badRequest("至少设置一个量化评价维度");
        }

        PeerSurvey survey = new PeerSurvey();
        survey.setTitle(truncate(payload.title().strip(), 200));
        survey.setTargetType("STUDENT");
        survey.setTargetScope(targetScope);
        survey.setTargetId(payload.target_id());
        survey.setTargetName(targetName);
        survey.setPeriod(payload.period());
        String hint = (payload.scale_hint() == null || payload.scale_hint().isEmpty())
                ? "1 分最低，5 分最高" : payload.scale_hint();
        survey.setScaleHint(truncate(hint.strip(), 200));
        survey.setQuestionsJson(toJson(cleaned));
        survey.setStatus(normalizeStatus(payload.status()));
        survey.setCreatedBy(user.getId());
        surveyMapper.insert(survey);
        // 回读：内存对象带纳秒，与 Python ISO 输出不一致
        PeerSurvey saved = surveyMapper.selectById(survey.getId());
        if ("OPEN".equals(saved.getStatus())) {
            notifySurveyOpen(saved);
        }
        return serialize(saved, 0, false);
    }

    @Transactional
    public Map<String, Object> update(PeerSurvey survey, UpdatePayload payload) {
        int responseCount = countResponses(survey.getId());
        boolean targetTouched = payload.target_scope() != null || payload.target_id() != null;
        String targetName = survey.getTargetName();
        if (targetTouched) {
            if (payload.target_scope() == null || payload.target_id() == null) {
                throw BizException.badRequest("请同时选择对象范围与对象");
            }
            if (responseCount > 0 && (!payload.target_scope().equals(survey.getTargetScope())
                    || !payload.target_id().equals(survey.getTargetId()))) {
                throw BizException.badRequest("已有答卷，不能修改评价对象");
            }
            targetName = resolveTarget(payload.target_scope(), payload.target_id());
        }
        String questionsJson = survey.getQuestionsJson();
        if (payload.questions() != null) {
            List<Map<String, Object>> cleaned = cleanSurveyQuestions(payload.questions());
            if (cleaned.isEmpty()) {
                throw BizException.badRequest("至少设置一个量化评价维度");
            }
            List<Map<String, Object>> current = loadQuestions(survey.getQuestionsJson());
            if (responseCount > 0 && !cleaned.equals(current)) {
                throw BizException.badRequest("已有答卷，不能修改评价维度");
            }
            questionsJson = toJson(cleaned);
        }
        String title = survey.getTitle();
        if (payload.title() != null) {
            title = payload.title().strip();
            if (title.isEmpty()) {
                throw BizException.badRequest("问卷标题不能为空");
            }
            title = truncate(title, 200);
        }
        // period / scale_hint 随编辑请求整体覆盖，允许传空值清空
        String hint = payload.scale_hint() == null ? "" : payload.scale_hint().strip();

        LambdaUpdateWrapper<PeerSurvey> wrapper = new LambdaUpdateWrapper<PeerSurvey>()
                .eq(PeerSurvey::getId, survey.getId())
                .set(PeerSurvey::getTitle, title)
                .set(PeerSurvey::getTargetScope, targetTouched ? payload.target_scope() : survey.getTargetScope())
                .set(PeerSurvey::getTargetId, targetTouched ? payload.target_id() : survey.getTargetId())
                .set(PeerSurvey::getTargetName, targetName)
                .set(PeerSurvey::getQuestionsJson, questionsJson)
                .set(PeerSurvey::getPeriod, payload.period())
                .set(PeerSurvey::getScaleHint, hint.isEmpty() ? null : truncate(hint, 200))
                .set(PeerSurvey::getUpdatedAt, LocalDateTime.now());
        surveyMapper.update(null, wrapper);
        return serialize(surveyMapper.selectById(survey.getId()), responseCount, false);
    }

    @Transactional
    public Map<String, Object> updateStatus(PeerSurvey survey, String status) {
        String previous = survey.getStatus();
        survey.setStatus(normalizeStatus(status));
        surveyMapper.updateById(survey);
        PeerSurvey saved = surveyMapper.selectById(survey.getId());
        if ("OPEN".equals(saved.getStatus()) && !"OPEN".equals(previous)) {
            notifySurveyOpen(saved);
        }
        return serialize(saved, countResponses(saved.getId()), false);
    }

    @Transactional
    public Map<String, Object> delete(PeerSurvey survey) {
        int deleted = responseMapper.delete(new QueryWrapper<PeerSurveyResponse>()
                .eq("survey_id", survey.getId()));
        surveyMapper.deleteById(survey.getId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "问卷已删除");
        out.put("deleted_responses", deleted);
        return out;
    }

    @Transactional
    public Map<String, Object> duplicate(PeerSurvey survey, int createdBy) {
        PeerSurvey copy = new PeerSurvey();
        copy.setTitle(truncate(survey.getTitle() + "（副本）", 200));
        copy.setTargetType("STUDENT");
        copy.setTargetScope(survey.getTargetScope());
        copy.setTargetId(survey.getTargetId());
        copy.setTargetName(survey.getTargetName());
        copy.setPeriod(survey.getPeriod());
        copy.setScaleHint(survey.getScaleHint());
        copy.setQuestionsJson(survey.getQuestionsJson());
        copy.setStatus("DRAFT");
        copy.setCreatedBy(createdBy);
        surveyMapper.insert(copy);
        return serialize(surveyMapper.selectById(copy.getId()), 0, false);
    }

    /** 匿名提交：同一问卷 + 同一对象 + 同一令牌只允许一次（数据库唯一约束兜底）。 */
    @Transactional
    public Map<String, Object> submitResponse(int surveyId, SubmitPayload payload, User user) {
        // Pydantic dict[str, int] 在进业务前就拦掉非整数，保持与 Python 同样的 422 行为
        validateScores(payload.scores());
        PeerSurvey survey = require(surveyId);
        if (!"OPEN".equals(survey.getStatus())) {
            throw BizException.badRequest("问卷未开放，无法提交");
        }
        if (!isEligible(survey, user)) {
            throw BizException.forbidden("你不在该问卷的评价范围内");
        }
        int targetId;
        if (!isBlank(survey.getTargetScope())) {
            targetId = survey.getTargetId() == null ? 0 : survey.getTargetId();
        } else {
            targetId = payload.target_teacher_id() == null ? 0 : payload.target_teacher_id();
            if (targetId == 0) {
                throw BizException.badRequest("请选择评价对象");
            }
        }

        List<Map<String, Object>> questions = loadQuestions(survey.getQuestionsJson());
        if (questions.isEmpty()) {
            throw BizException.conflict("问卷没有可评分的维度");
        }
        Map<String, Integer> cleanedScores = new LinkedHashMap<>();
        for (Map<String, Object> question : questions) {
            Object keyValue = question.get("key");
            if (keyValue == null || String.valueOf(keyValue).isEmpty()) {
                continue;
            }
            String key = String.valueOf(keyValue);
            int value = toIntOrZero(payload.scores() == null ? null : payload.scores().get(key));
            int max = question.get("max") instanceof Number number ? number.intValue() : 5;
            if (value < 1 || value > max) {
                throw BizException.conflict("请完成全部量化评分");
            }
            cleanedScores.put(key, value);
        }

        String token = computeToken(user.getId(), survey.getId());
        if (responseMapper.selectCount(new QueryWrapper<PeerSurveyResponse>()
                .eq("survey_id", survey.getId())
                .eq("target_teacher_id", targetId)
                .eq("anonymous_token", token)) > 0) {
            throw BizException.conflict("你已提交过对该对象的评价");
        }

        String suggestion = payload.suggestion() == null ? "" : payload.suggestion().strip();
        PeerSurveyResponse response = new PeerSurveyResponse();
        response.setSurveyId(survey.getId());
        response.setTargetTeacherId(targetId != 0 ? targetId
                : (survey.getTargetId() == null ? 0 : survey.getTargetId()));
        response.setScoresJson(scoresJson(cleanedScores));
        response.setSuggestion(suggestion.isEmpty() ? null : truncate(suggestion, 500));
        response.setAnonymousToken(token);
        response.setSubmittedAt(LocalDateTime.now());
        try {
            responseMapper.insert(response);
        } catch (DuplicateKeyException e) {
            throw BizException.conflict("你已提交过对该对象的评价");
        }
        // 只告诉创建者「收到一份匿名评价」，不含任何提交人信息
        try {
            notificationService.sendNotification(survey.getCreatedBy(), "收到一份匿名评价",
                    "「" + survey.getTitle() + "」收到一份新的匿名评价。", "SYSTEM",
                    "/admin/surveys", survey.getId(), null, null);
        } catch (Exception e) {
            log.warn("问卷提交通知失败 survey={}: {}", survey.getId(), e.getMessage());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "提交成功（匿名）");
        return out;
    }

    // ==================== 聚合结果 ====================

    /** 聚合结果：只出分布与均分，任何单条答卷不出接口。 */
    public Map<String, Object> aggregate(PeerSurvey survey, Integer targetTeacherId) {
        QueryWrapper<PeerSurveyResponse> wrapper = new QueryWrapper<PeerSurveyResponse>()
                .eq("survey_id", survey.getId());
        if (targetTeacherId != null) {
            wrapper.eq("target_teacher_id", targetTeacherId);
        }
        // 不写 ORDER BY：Python 侧同样没有排序，建议列表顺序取决于 MySQL 选中的索引顺序
        // （无过滤走 uq_peer_response_token，带对象过滤走 index_merge），
        // 保持同样谓词才能让两侧拿到同样的行序
        List<PeerSurveyResponse> responses = responseMapper.selectList(wrapper);

        List<Map<String, Object>> questions = loadQuestions(survey.getQuestionsJson());
        int count = responses.size();
        boolean enough = count >= MIN_SAMPLE;

        Map<String, Map<String, Object>> statMap = new LinkedHashMap<>();
        for (Map<String, Object> question : questions) {
            Object keyValue = question.get("key");
            if (keyValue == null || String.valueOf(keyValue).isEmpty()) {
                continue;
            }
            String key = String.valueOf(keyValue);
            Map<String, Object> stat = new LinkedHashMap<>();
            stat.put("key", key);
            stat.put("label", question.get("label") == null ? key : question.get("label"));
            stat.put("max", question.get("max") instanceof Number number ? number.intValue() : 5);
            stat.put("average", null);
            stat.put("distribution", new LinkedHashMap<String, Object>());
            stat.put("response_count", count);
            statMap.put(key, stat);
        }

        if (enough) {
            Map<String, Double> sums = new LinkedHashMap<>();
            Map<String, Integer> hits = new LinkedHashMap<>();
            for (String key : statMap.keySet()) {
                sums.put(key, 0.0);
                hits.put(key, 0);
            }
            for (PeerSurveyResponse response : responses) {
                Map<String, Object> scores = loadScores(response.getScoresJson());
                for (String key : statMap.keySet()) {
                    Object value = scores.get(key);
                    if (!(value instanceof Number number)) {
                        continue;
                    }
                    sums.put(key, sums.get(key) + number.doubleValue());
                    hits.put(key, hits.get(key) + 1);
                    @SuppressWarnings("unchecked")
                    Map<String, Object> distribution = (Map<String, Object>) statMap.get(key).get("distribution");
                    String bucket = String.valueOf(number.intValue());
                    Object before = distribution.get(bucket);
                    distribution.put(bucket, (before instanceof Number b ? b.intValue() : 0) + 1);
                }
            }
            for (Map.Entry<String, Map<String, Object>> entry : statMap.entrySet()) {
                String key = entry.getKey();
                entry.getValue().put("average",
                        hits.get(key) > 0 ? round(sums.get(key) / hits.get(key), 2) : null);
                entry.getValue().put("response_count", hits.get(key));
            }
        }

        List<Double> averages = new ArrayList<>();
        for (Map<String, Object> stat : statMap.values()) {
            if (stat.get("average") instanceof Number number) {
                averages.add(number.doubleValue());
            }
        }
        Double overall = null;
        if (!averages.isEmpty()) {
            double sum = 0;
            for (Double value : averages) {
                sum += value;
            }
            overall = round(sum / averages.size(), 2);
        }

        List<String> suggestions = new ArrayList<>();
        if (enough) {
            for (PeerSurveyResponse response : responses) {
                if (response.getSuggestion() != null && !response.getSuggestion().strip().isEmpty()) {
                    suggestions.add(response.getSuggestion().strip());
                    if (suggestions.size() >= 20) {
                        break;
                    }
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("survey_id", survey.getId());
        out.put("title", survey.getTitle());
        out.put("target_teacher_id", targetTeacherId != null ? targetTeacherId : survey.getTargetId());
        out.put("target_scope", survey.getTargetScope());
        out.put("target_name", survey.getTargetName());
        out.put("scale_hint", survey.getScaleHint());
        out.put("response_count", count);
        out.put("min_sample", MIN_SAMPLE);
        out.put("enough_sample", enough);
        out.put("overall_average", overall);
        out.put("questions", new ArrayList<>(statMap.values()));
        out.put("suggestions", suggestions);
        return out;
    }

    /** 管理员问卷总览：参与率、覆盖学生、近 14 天趋势与对象统计（只出聚合数据）。 */
    public Map<String, Object> overview() {
        List<PeerSurvey> surveys = surveyMapper.selectList(new QueryWrapper<PeerSurvey>()
                .orderByDesc("id"));
        List<PeerSurveyResponse> responses = responseMapper.selectList(null);
        Map<Integer, List<PeerSurveyResponse>> bySurvey = new LinkedHashMap<>();
        for (PeerSurveyResponse response : responses) {
            bySurvey.computeIfAbsent(response.getSurveyId(), k -> new ArrayList<>()).add(response);
        }

        List<Map<String, Object>> items = new ArrayList<>();
        Set<Integer> coveredIds = new LinkedHashSet<>();
        List<Double> participationRates = new ArrayList<>();
        Map<Integer, Double> surveyOverall = new LinkedHashMap<>();
        Map<String, Integer> scopeCounts = new LinkedHashMap<>();
        scopeCounts.put("college", 0);
        scopeCounts.put("student", 0);
        scopeCounts.put("legacy", 0);

        for (PeerSurvey survey : surveys) {
            String scopeKey = ("college".equals(survey.getTargetScope()) || "student".equals(survey.getTargetScope()))
                    ? survey.getTargetScope() : "legacy";
            scopeCounts.put(scopeKey, scopeCounts.get(scopeKey) + 1);
            List<Integer> eligibleIds = eligibleStudentIds(survey);
            boolean active = !"DRAFT".equals(survey.getStatus());
            if (active) {
                coveredIds.addAll(eligibleIds);
            }
            int count = bySurvey.getOrDefault(survey.getId(), List.of()).size();
            int audience = eligibleIds.size();
            double rate = audience > 0 ? round(count * 100.0 / audience, 1) : 0.0;
            if (audience > 0 && active) {
                participationRates.add(rate);
            }
            boolean enough = count >= MIN_SAMPLE;
            Double overall = null;
            if (enough) {
                Object value = aggregate(survey, null).get("overall_average");
                overall = value instanceof Number number ? number.doubleValue() : null;
            }
            surveyOverall.put(survey.getId(), overall);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", survey.getId());
            item.put("title", survey.getTitle());
            item.put("target_scope", survey.getTargetScope());
            item.put("target_name", survey.getTargetName());
            item.put("status", survey.getStatus() == null ? "draft" : survey.getStatus().toLowerCase(Locale.ROOT));
            item.put("response_count", count);
            item.put("audience_count", audience);
            item.put("participation_rate", rate);
            item.put("overall_average", overall);
            item.put("enough_sample", enough);
            item.put("question_count", loadQuestions(survey.getQuestionsJson()).size());
            item.put("period", survey.getPeriod());
            items.add(item);
        }

        LocalDate today = LocalDate.now();
        Map<String, Integer> dayCounts = new LinkedHashMap<>();
        for (int index = 13; index >= 0; index--) {
            dayCounts.put(today.minusDays(index).toString(), 0);
        }
        for (PeerSurveyResponse response : responses) {
            if (response.getSubmittedAt() == null) {
                continue;
            }
            String key = response.getSubmittedAt().toLocalDate().toString();
            if (dayCounts.containsKey(key)) {
                dayCounts.put(key, dayCounts.get(key) + 1);
            }
        }
        List<Map<String, Object>> trend = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : dayCounts.entrySet()) {
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("date", entry.getKey());
            point.put("count", entry.getValue());
            trend.add(point);
        }

        Map<String, Map<String, Object>> targetMap = new LinkedHashMap<>();
        for (PeerSurvey survey : surveys) {
            String scope = isBlank(survey.getTargetScope()) ? "legacy" : survey.getTargetScope();
            String name = isBlank(survey.getTargetName()) ? "未指定" : survey.getTargetName();
            String key = scope + "\u0000" + name;
            Map<String, Object> entry = targetMap.get(key);
            if (entry == null) {
                entry = new LinkedHashMap<>();
                entry.put("target_scope", scope);
                entry.put("target_name", name);
                entry.put("survey_count", 0);
                entry.put("response_count", 0);
                entry.put("averages", new ArrayList<Double>());
                targetMap.put(key, entry);
            }
            entry.put("survey_count", (Integer) entry.get("survey_count") + 1);
            entry.put("response_count", (Integer) entry.get("response_count")
                    + bySurvey.getOrDefault(survey.getId(), List.of()).size());
            Double overall = surveyOverall.get(survey.getId());
            if (overall != null) {
                @SuppressWarnings("unchecked")
                List<Double> averages = (List<Double>) entry.get("averages");
                averages.add(overall);
            }
        }
        List<Map<String, Object>> targets = new ArrayList<>();
        for (Map<String, Object> entry : targetMap.values()) {
            @SuppressWarnings("unchecked")
            List<Double> averages = (List<Double>) entry.remove("averages");
            Double average = null;
            if (!averages.isEmpty()) {
                double sum = 0;
                for (Double value : averages) {
                    sum += value;
                }
                average = round(sum / averages.size(), 2);
            }
            entry.put("average", average);
            targets.add(entry);
        }
        targets.sort((left, right) -> {
            int cmp = Integer.compare((Integer) right.get("response_count"), (Integer) left.get("response_count"));
            return cmp != 0 ? cmp : String.valueOf(left.get("target_name"))
                    .compareTo(String.valueOf(right.get("target_name")));
        });
        if (targets.size() > 12) {
            targets = new ArrayList<>(targets.subList(0, 12));
        }

        double averageParticipation = 0.0;
        if (!participationRates.isEmpty()) {
            double sum = 0;
            for (Double value : participationRates) {
                sum += value;
            }
            averageParticipation = round(sum / participationRates.size(), 1);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("survey_count", surveys.size());
        out.put("open_count", (int) surveys.stream().filter(s -> "OPEN".equals(s.getStatus())).count());
        out.put("response_count", responses.size());
        out.put("covered_students", coveredIds.size());
        out.put("average_participation", averageParticipation);
        out.put("scope_counts", scopeCounts);
        out.put("surveys", items);
        out.put("trend", trend);
        out.put("targets", targets);
        return out;
    }

    /** 我的被评结果：按问卷聚合（只含被评对象是自己的答卷）。 */
    public List<Map<String, Object>> myResults(int teacherId) {
        List<PeerSurveyResponse> rows = responseMapper.selectList(new QueryWrapper<PeerSurveyResponse>()
                .select("survey_id")
                .eq("target_teacher_id", teacherId)
                .groupBy("survey_id")
                .orderByAsc("survey_id"));
        List<Map<String, Object>> out = new ArrayList<>();
        for (PeerSurveyResponse row : rows) {
            PeerSurvey survey = surveyMapper.selectById(row.getSurveyId());
            if (survey == null) {
                continue;
            }
            Map<String, Object> data = aggregate(survey, teacherId);
            data.put("period", survey.getPeriod());
            data.put("target_type", survey.getTargetType() == null
                    ? "peer" : survey.getTargetType().toLowerCase(Locale.ROOT));
            out.add(data);
        }
        return out;
    }

    // ==================== AI 辅助发起问卷 ====================

    /** AI 辅助发起：场景描述 → 问卷标题 + 评价维度；模型不可用时本地规则兜底。 */
    public Map<String, Object> aiDraft(String scene, String targetType) {
        String target = "peer".equals(targetType) ? "PEER" : "STUDENT";
        String text = scene == null ? "" : truncate(scene.strip(), 200);
        Map<String, Object> fallback = fallbackDraft(text, target);
        String prompt = "你是高校辅导员的问卷设计助手。请根据下面的使用场景，设计一份匿名评价问卷。\n"
                + "评价类型：" + targetLabel(target) + "；使用场景：" + (text.isEmpty() ? "常规匿名互评" : text) + "。\n"
                + "要求：\n"
                + "1. 标题不超过 40 字，说明周期或对象；\n"
                + "2. 给出 4–6 个可量化、可聚合的评价维度，每个维度为 1–5 分；\n"
                + "3. 维度名称不超过 8 个汉字，具体可观察，不要空泛套话；\n"
                + "4. 只输出 JSON，不要解释。格式："
                + "{\"title\":\"标题\",\"questions\":[{\"key\":\"english_key\",\"label\":\"维度名称\",\"max\":5}]}";
        try {
            Map<String, Object> parsed = LlmChatService.parseJsonLoose(llmComplete(prompt, 0.35, 700));
            if (parsed == null) {
                throw new IllegalStateException("模型未返回 JSON");
            }
            List<Map<String, Object>> questions = cleanAiQuestions(parsed.get("questions"));
            if (questions.size() < 3) {
                throw new IllegalStateException("模型未返回足够的评价维度");
            }
            String title = parsed.get("title") == null ? "" : String.valueOf(parsed.get("title")).strip();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("title", title.isEmpty() ? fallback.get("title") : truncate(title, 200));
            out.put("questions", questions);
            out.put("source", "ai");
            return out;
        } catch (Exception e) {
            log.warn("问卷 AI 生成失败，使用本地规则兜底: {}", e.getMessage());
            return fallback;
        }
    }

    private Map<String, Object> fallbackDraft(String scene, String target) {
        DraftRule hit = null;
        for (DraftRule rule : DRAFT_RULES) {
            boolean matched = false;
            for (String keyword : rule.keywords()) {
                if (scene.contains(keyword)) {
                    matched = true;
                    break;
                }
            }
            if (matched) {
                hit = rule;
                break;
            }
        }
        List<String> labels = hit != null ? hit.labels() : DEFAULT_LABELS.get(target);
        String base = hit != null ? hit.title() : (scene.isEmpty() ? targetLabel(target) : scene);
        String title = truncate(LocalDateTime.now().getYear() + "年" + targetLabel(target) + " · " + base, 200);
        List<Map<String, Object>> questions = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            Map<String, Object> question = new LinkedHashMap<>();
            question.put("key", "q" + (i + 1));
            question.put("label", labels.get(i));
            question.put("max", 5);
            questions.add(question);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("title", title);
        out.put("questions", questions);
        out.put("source", "rule");
        return out;
    }

    /** 清洗模型输出：3–8 个维度、中文标签、ASCII 键名、1–5 分。 */
    private List<Map<String, Object>> cleanAiQuestions(Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (!(raw instanceof List<?> list)) {
            return out;
        }
        List<String> labels = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (Object item : list) {
            String label;
            String key;
            if (item instanceof String text) {
                label = text.strip();
                key = "";
            } else if (item instanceof Map<?, ?> map) {
                Object rawLabel = map.get("label") != null ? map.get("label") : map.get("name");
                label = rawLabel == null ? "" : String.valueOf(rawLabel).strip();
                key = map.get("key") == null ? "" : String.valueOf(map.get("key")).strip();
            } else {
                continue;
            }
            label = truncate(label, 14);
            if (label.isEmpty() || labels.contains(label)) {
                continue;
            }
            key = truncate(key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", ""), 24);
            if (key.isEmpty()) {
                key = "q" + (labels.size() + 1);
            }
            if (keys.contains(key)) {
                key = "q" + (labels.size() + 1);
            }
            labels.add(label);
            keys.add(key);
            if (labels.size() >= 8) {
                break;
            }
        }
        for (int i = 0; i < labels.size(); i++) {
            Map<String, Object> question = new LinkedHashMap<>();
            question.put("key", keys.get(i));
            question.put("label", labels.get(i));
            question.put("max", 5);
            out.add(question);
        }
        return out;
    }

    private static String targetLabel(String target) {
        return "PEER".equals(target) ? "同行互评（旧）" : "学生评价";
    }

    // ==================== 内部工具 ====================

    private void notifySurveyOpen(PeerSurvey survey) {
        try {
            List<Integer> ids;
            String link;
            if (survey.getTargetScope() == null && "PEER".equals(survey.getTargetType())) {
                // 旧版同行互评：对象已不存在，保留能力，通知管理员
                ids = new ArrayList<>();
                for (User user : userMapper.selectList(new QueryWrapper<User>().select("id").eq("role", "ADMIN"))) {
                    ids.add(user.getId());
                }
                link = "/admin/surveys";
            } else {
                ids = eligibleStudentIds(survey);
                link = "/student/surveys";
            }
            if (ids.isEmpty()) {
                return;
            }
            notificationService.sendBatchNotifications(ids, "新的匿名评价问卷",
                    "「" + survey.getTitle() + "」已开放，欢迎参与匿名评价。", "SYSTEM",
                    link, survey.getId(), null, null);
        } catch (Exception e) {
            log.warn("问卷开放通知失败 survey={}: {}", survey.getId(), e.getMessage());
        }
    }

    /** 清洗 1–10 分量化维度：保留顺序、去重、限制数量。 */
    private List<Map<String, Object>> cleanSurveyQuestions(List<QuestionPayload> raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        Set<String> keys = new HashSet<>();
        for (int index = 0; index < raw.size(); index++) {
            QuestionPayload item = raw.get(index);
            if (item == null) {
                continue;
            }
            String label = truncate(item.label() == null ? "" : item.label().strip(), 60);
            if (label.isEmpty()) {
                continue;
            }
            String key = truncate((item.key() == null ? "" : item.key()).toLowerCase(Locale.ROOT)
                    .replaceAll("[^a-z0-9_]", ""), 24);
            if (key.isEmpty()) {
                key = "q" + (index + 1);
            }
            while (keys.contains(key)) {
                key = "q" + (index + 1) + "_" + keys.size();
            }
            int max = item.max() == null || item.max() == 0 ? 5 : item.max();
            max = Math.min(Math.max(2, max), 10);
            keys.add(key);
            Map<String, Object> question = new LinkedHashMap<>();
            question.put("key", key);
            question.put("label", label);
            question.put("max", max);
            out.add(question);
            if (out.size() >= 12) {
                break;
            }
        }
        return out;
    }

    private String resolveTarget(String targetScope, int targetId) {
        if (!"college".equals(targetScope) && !"student".equals(targetScope)) {
            throw BizException.badRequest("对象范围无效");
        }
        if ("college".equals(targetScope)) {
            College college = collegeMapper.selectById(targetId);
            if (college == null) {
                throw BizException.badRequest("所选分院不存在");
            }
            return college.getName();
        }
        User student = userMapper.selectOne(new QueryWrapper<User>()
                .eq("id", targetId)
                .eq("role", "STUDENT")
                .last("LIMIT 1"));
        if (student == null) {
            throw BizException.badRequest("所选学生不存在");
        }
        return student.getName();
    }

    private static void validateTitle(String title) {
        if (title == null) {
            throw BizException.unprocessable("title 为必填项");
        }
        if (title.isEmpty()) {
            throw BizException.unprocessable("title 长度不能小于 1");
        }
        if (title.length() > 200) {
            throw BizException.unprocessable("title 长度不能超过 200");
        }
    }

    private static void validateQuestions(List<QuestionPayload> questions) {
        if (questions == null) {
            return;
        }
        for (QuestionPayload question : questions) {
            if (question == null) {
                throw BizException.unprocessable("questions 元素不能为 null");
            }
            if (question.key() == null || question.label() == null) {
                throw BizException.unprocessable("questions 的 key/label 为必填项");
            }
        }
    }

    private static String normalizeStatus(String status) {
        if (status != null) {
            String upper = status.toUpperCase(Locale.ROOT);
            if (STATUSES.contains(upper)) {
                return upper;
            }
        }
        return "DRAFT";
    }

    private static int toIntOrZero(Object raw) {
        if (raw instanceof Number number) {
            return number.intValue();
        }
        if (raw instanceof String text) {
            try {
                return Integer.parseInt(text.strip());
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return 0;
    }

    /** 对应 Pydantic `dict[str, int]`：null / 小数 / 非数字字符串一律 422。 */
    private static void validateScores(Map<String, Object> scores) {
        if (scores == null) {
            return;
        }
        for (Map.Entry<String, Object> entry : scores.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Integer || value instanceof Long || value instanceof Boolean) {
                continue;
            }
            if (value instanceof Double || value instanceof Float || value instanceof BigDecimal) {
                double number = ((Number) value).doubleValue();
                if (number != Math.rint(number)) {
                    throw BizException.unprocessable("scores 必须是整数");
                }
                continue;
            }
            if (value instanceof String text) {
                try {
                    Integer.parseInt(text.strip());
                    continue;
                } catch (NumberFormatException e) {
                    throw BizException.unprocessable("scores 必须是整数");
                }
            }
            throw BizException.unprocessable("scores 必须是整数");
        }
    }

    private static String scoresJson(Map<String, Integer> scores) {
        StringBuilder builder = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Integer> entry : scores.entrySet()) {
            if (!first) {
                builder.append(", ");
            }
            builder.append('"').append(entry.getKey()).append("\": ").append(entry.getValue());
            first = false;
        }
        return builder.append('}').toString();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadScores(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        try {
            Object data = objectMapper.readValue(raw, Object.class);
            return data instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        } catch (Exception e) {
            return Map.of();
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadQuestions(String raw) {
        if (raw == null || raw.isEmpty()) {
            return new ArrayList<>();
        }
        try {
            Object data = objectMapper.readValue(raw, Object.class);
            return data instanceof List<?> list ? new ArrayList<>((List<Map<String, Object>>) list)
                    : new ArrayList<>();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw BizException.badRequest("问卷维度不是合法 JSON");
        }
    }

    private String llmComplete(String prompt, double temperature, int maxTokens) throws Exception {
        return llmChatService.complete(prompt, temperature, maxTokens);
    }

    /**
     * 对齐 Python round()：按 double 的『精确二进制值』做 half-even，
     * 因此必须用 new BigDecimal(double)，不能用 BigDecimal.valueOf（后者按十进制字符串，会把 3.835 舍成 3.84）。
     */
    private static double round(double value, int scale) {
        return new BigDecimal(value).setScale(scale, RoundingMode.HALF_EVEN).doubleValue();
    }

    private static boolean isAdmin(User user) {
        return "ADMIN".equalsIgnoreCase(user.getRole());
    }

    private static boolean isBlank(String text) {
        return text == null || text.isEmpty();
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() > max ? text.substring(0, max) : text;
    }
}
