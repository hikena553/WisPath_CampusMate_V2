package com.mian02.campus.module.care.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.care.entity.AIDialogSummary;
import com.mian02.campus.module.care.entity.CareEvent;
import com.mian02.campus.module.care.entity.EmotionRecord;
import com.mian02.campus.module.care.entity.HomeVisitRecord;
import com.mian02.campus.module.care.entity.PraiseRecord;
import com.mian02.campus.module.care.mapper.AIDialogSummaryMapper;
import com.mian02.campus.module.care.mapper.CareEventMapper;
import com.mian02.campus.module.care.mapper.EmotionRecordMapper;
import com.mian02.campus.module.care.mapper.HomeVisitRecordMapper;
import com.mian02.campus.module.care.mapper.PraiseRecordMapper;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.user.entity.StudentProfileSnapshot;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.StudentProfileSnapshotMapper;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * AI 关怀助手（本地规则引擎，对应 Python app/services/care_ai.py 的表扬 / 家访 / 关怀事项建议）。
 * 不依赖外部 LLM：基于画像风险、心理预警、打卡、情绪与既往关怀记录生成可执行建议。
 */
@Service
@RequiredArgsConstructor
public class CareAiService {

    private static final Map<String, String> RISK_LABEL = Map.of(
            "severe", "高危", "moderate", "中危", "mild", "轻度", "normal", "正常");
    private static final Map<String, Integer> RISK_ORDER = Map.of(
            "severe", 0, "moderate", 1, "mild", 2, "normal", 3);
    private static final Map<String, String> EMOTION_LABEL = Map.ofEntries(
            Map.entry("happy", "开心"), Map.entry("sad", "难过"), Map.entry("angry", "生气"),
            Map.entry("fearful", "害怕"), Map.entry("disgusted", "厌恶"), Map.entry("surprised", "惊讶"),
            Map.entry("neutral", "平静"), Map.entry("positive", "积极"), Map.entry("negative", "低落"));
    private static final List<String> POSITIVE_EMOTIONS = List.of("happy", "positive", "surprised");

    private final UserMapper userMapper;
    private final StudentProfileSnapshotMapper snapshotMapper;
    private final AIDialogSummaryMapper alertMapper;
    private final PlanCheckinMapper checkinMapper;
    private final EmotionRecordMapper emotionMapper;
    private final CareEventMapper careEventMapper;
    private final HomeVisitRecordMapper visitMapper;
    private final PraiseRecordMapper praiseMapper;
    private final CarePsychologyService psychologyService;

    private static double round1(double value) {
        return new BigDecimal(value).setScale(1, RoundingMode.HALF_EVEN).doubleValue();
    }

    private static String riskLevel(Float score) {
        double value = score == null ? 0 : score.doubleValue();
        if (value >= 60) {
            return "severe";
        }
        if (value >= 40) {
            return "moderate";
        }
        if (value >= 20) {
            return "mild";
        }
        return "normal";
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private User requireStudent(int studentId) {
        User student = userMapper.selectById(studentId);
        if (student == null || !"STUDENT".equalsIgnoreCase(student.getRole())) {
            throw BizException.notFound("学生不存在");
        }
        return student;
    }

    public Map<String, Object> studentContext(int studentId) {
        User student = requireStudent(studentId);
        LocalDate today = LocalDate.now();

        List<StudentProfileSnapshot> snapshots = snapshotMapper.selectList(
                new LambdaQueryWrapper<StudentProfileSnapshot>()
                        .eq(StudentProfileSnapshot::getStudentId, studentId)
                        .orderByDesc(StudentProfileSnapshot::getSnapshotDate)
                        .orderByDesc(StudentProfileSnapshot::getId)
                        .last("LIMIT 1"));
        StudentProfileSnapshot snapshot = snapshots.isEmpty() ? null : snapshots.get(0);

        List<AIDialogSummary> alerts = alertMapper.selectList(new LambdaQueryWrapper<AIDialogSummary>()
                .eq(AIDialogSummary::getStudentId, studentId)
                .orderByAsc(AIDialogSummary::getResolved)
                .orderByDesc(AIDialogSummary::getCreatedAt)
                .last("LIMIT 1"));
        AIDialogSummary alert = alerts.isEmpty() ? null : alerts.get(0);

        long checkin7 = checkinMapper.selectCount(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, studentId)
                .ge(PlanCheckin::getCheckDate, today.minusDays(7)));
        long checkin30 = checkinMapper.selectCount(new LambdaQueryWrapper<PlanCheckin>()
                .eq(PlanCheckin::getStudentId, studentId)
                .ge(PlanCheckin::getCheckDate, today.minusDays(30)));

        List<EmotionRecord> emotions = emotionMapper.selectList(new LambdaQueryWrapper<EmotionRecord>()
                .eq(EmotionRecord::getUserId, studentId)
                .orderByDesc(EmotionRecord::getCreatedAt)
                .last("LIMIT 1"));
        EmotionRecord emotion = emotions.isEmpty() ? null : emotions.get(0);

        long careCount = careEventMapper.selectCount(new LambdaQueryWrapper<CareEvent>()
                .eq(CareEvent::getStudentId, studentId));
        long visitCount = visitMapper.selectCount(new LambdaQueryWrapper<HomeVisitRecord>()
                .eq(HomeVisitRecord::getStudentId, studentId)
                .eq(HomeVisitRecord::getIsDeleted, false));
        long praiseCount = praiseMapper.selectCount(new LambdaQueryWrapper<PraiseRecord>()
                .eq(PraiseRecord::getStudentId, studentId)
                .eq(PraiseRecord::getIsDeleted, false));

        String profileLevel = snapshot == null ? "normal" : riskLevel(snapshot.getOverallRisk());
        String alertLevel = alert != null && !Boolean.TRUE.equals(alert.getResolved())
                ? lower(alert.getLevel()) : "normal";
        String level = profileLevel;
        if (("severe".equals(alertLevel) || "moderate".equals(alertLevel))
                && RISK_ORDER.get(alertLevel) < RISK_ORDER.get(level)) {
            level = alertLevel;
        }

        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("student_id", student.getId());
        ctx.put("student_name", student.getName());
        ctx.put("class_name", student.getClassName() == null ? "" : student.getClassName());
        ctx.put("risk_level", level);
        ctx.put("risk_label", RISK_LABEL.getOrDefault(level, level));
        ctx.put("risk_score", snapshot == null || snapshot.getOverallRisk() == null
                ? 0.0 : round1(snapshot.getOverallRisk().doubleValue()));
        ctx.put("psychological_risk", snapshot == null || snapshot.getPsychologicalRisk() == null
                ? 0.0 : round1(snapshot.getPsychologicalRisk().doubleValue()));
        ctx.put("snapshot_date", snapshot == null || snapshot.getSnapshotDate() == null
                ? null : snapshot.getSnapshotDate().toString());
        ctx.put("alert_id", alert == null ? null : alert.getId());
        ctx.put("alert_summary", alert == null ? null : alert.getSummary());
        ctx.put("alert_resolved", alert == null ? null : Boolean.TRUE.equals(alert.getResolved()));
        ctx.put("alert_level", alert == null ? null : lower(alert.getLevel()));
        ctx.put("checkin_7d", (int) checkin7);
        ctx.put("checkin_30d", (int) checkin30);
        ctx.put("last_emotion", emotion == null ? null : emotion.getEmotion());
        ctx.put("last_emotion_label", emotion == null || emotion.getEmotion() == null
                ? null : EMOTION_LABEL.getOrDefault(emotion.getEmotion(), emotion.getEmotion()));
        ctx.put("care_count", (int) careCount);
        ctx.put("visit_count", (int) visitCount);
        ctx.put("praise_count", (int) praiseCount);
        return ctx;
    }

    public Map<String, Object> praiseSuggestion(int studentId) {
        Map<String, Object> ctx = studentContext(studentId);
        List<String> basis = new ArrayList<>();
        int checkin7 = (Integer) ctx.get("checkin_7d");
        String emotion = (String) ctx.get("last_emotion");
        String level = (String) ctx.get("risk_level");
        String summary = (String) ctx.get("alert_summary");

        if (checkin7 >= 5) {
            basis.add("近 7 天完成 " + checkin7 + " 次学习打卡");
        }
        if (emotion != null && POSITIVE_EMOTIONS.contains(emotion)) {
            basis.add("最近情绪状态为「" + ctx.get("last_emotion_label") + "」");
        }
        if ("severe".equals(level) || "moderate".equals(level)) {
            basis.add("当前" + ctx.get("risk_label") + "，需要正向支持");
        }
        if (summary != null) {
            basis.add("存在未闭环心理预警，适合温和鼓励");
        }
        if (basis.isEmpty()) {
            basis.add("近期学习与生活状态平稳");
        }

        String reason;
        String badge;
        if (checkin7 >= 5) {
            reason = "近 7 天坚持完成 " + checkin7 + " 次学习打卡，保持稳定学习节奏";
            badge = "自律之星";
        } else if (emotion != null && POSITIVE_EMOTIONS.contains(emotion)) {
            reason = "近期情绪状态积极，能主动调整自己并保持学习投入";
            badge = "积极心态星";
        } else if ("severe".equals(level) || "moderate".equals(level)) {
            reason = "面对近期压力仍坚持学习与生活，展现出很强的韧性";
            badge = "韧性成长星";
        } else {
            reason = "近期表现平稳，持续参与学习与校园活动";
            badge = "稳步成长星";
        }

        String message = "看到你" + reason + "，想对你说：你的努力和坚持值得被看见，继续保持！"
                + "如果最近有压力，也欢迎来 AI 成长导师这里聊聊。";
        Map<String, Object> out = new LinkedHashMap<>(ctx);
        out.put("basis", basis);
        out.put("reason", reason);
        out.put("badge_name", badge);
        out.put("praise_type", "badge");
        out.put("message", message);
        return out;
    }

    public Map<String, Object> visitSuggestion(int studentId) {
        Map<String, Object> ctx = studentContext(studentId);
        List<String> basis = new ArrayList<>();
        List<String> parts = new ArrayList<>();
        parts.add("围绕当前" + ctx.get("risk_label") + "风险进行沟通");

        String summary = (String) ctx.get("alert_summary");
        String emotion = (String) ctx.get("last_emotion");
        String level = (String) ctx.get("risk_level");

        if (summary != null) {
            basis.add("存在心理预警");
            parts.add("重点了解预警事件「" + (summary.length() > 40 ? summary.substring(0, 40) : summary)
                    + "」后的情绪、睡眠与学习状态");
        }
        if (emotion != null && List.of("sad", "negative", "fearful", "angry").contains(emotion)) {
            basis.add("最近情绪为「" + ctx.get("last_emotion_label") + "」");
            parts.add("关注近期情绪波动，了解压力来源与支持系统");
        }
        if ((Integer) ctx.get("checkin_30d") == 0) {
            basis.add("近 30 天无学习打卡");
            parts.add("了解近期学习投入下降的原因，协商可执行的小目标");
        }
        if ("severe".equals(level) || "moderate".equals(level)) {
            basis.add("综合风险 " + ctx.get("risk_score") + " 分");
            parts.add("与家长确认家庭支持情况，共同制定一周跟进计划");
        } else {
            parts.add("了解学生近期生活与学习安排，给予正向支持");
        }
        if (basis.isEmpty()) {
            basis.add("常规关怀回访");
        }

        String method;
        if ("severe".equals(level)) {
            method = "school";
        } else if ("moderate".equals(level)) {
            method = "phone";
        } else {
            method = "video";
        }
        String followUp;
        if ("severe".equals(level)) {
            followUp = "3 天后回访学生情绪与安全情况";
        } else if ("moderate".equals(level)) {
            followUp = "1 周后回访学生情绪与学习状态";
        } else {
            followUp = "2 周后回访学生近况";
        }

        Map<String, Object> out = new LinkedHashMap<>(ctx);
        out.put("basis", basis);
        out.put("method", method);
        out.put("content", String.join("；", parts) + "。");
        out.put("follow_up", followUp);
        return out;
    }

    @Transactional
    public List<Map<String, Object>> suggestCareEvents(User admin, int limit) {
        List<Map<String, Object>> rows = psychologyService.overviewRows();
        LocalDateTime since = LocalDateTime.now().minusDays(7);
        List<Map<String, Object>> created = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            if (created.size() >= limit) {
                break;
            }
            String level = String.valueOf(row.get("risk_level"));
            if (!"severe".equals(level) && !"moderate".equals(level)) {
                continue;
            }
            Integer studentId = (Integer) row.get("student_id");
            long exists = careEventMapper.selectCount(new LambdaQueryWrapper<CareEvent>()
                    .eq(CareEvent::getStudentId, studentId)
                    .eq(CareEvent::getStatus, "PENDING")
                    .ge(CareEvent::getCreatedAt, since));
            if (exists > 0) {
                continue;
            }
            List<String> notes = new ArrayList<>();
            notes.add("风险等级：" + row.get("risk_label") + "（" + row.get("risk_score") + " 分）");
            notes.add("近 7 天打卡 " + row.get("checkin_7d") + " 次");
            Object alertSummary = row.get("alert_summary");
            if (alertSummary != null) {
                String text = String.valueOf(alertSummary);
                notes.add("最新预警：" + (text.length() > 80 ? text.substring(0, 80) : text));
            }
            if (row.get("last_emotion_label") != null) {
                notes.add("最近情绪：" + row.get("last_emotion_label"));
            }
            CareEvent event = new CareEvent();
            event.setTeacherId(admin.getId());
            event.setStudentId(studentId);
            event.setEventType("DIFFICULTY");
            event.setCareMethod("心理疏导");
            event.setEventDate(LocalDate.now());
            event.setTitle("AI 关怀建议：" + row.get("risk_label") + "学生跟进");
            event.setNote(String.join("；", notes));
            event.setAutoGenerated(true);
            event.setStatus("PENDING");
            careEventMapper.insert(event);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", event.getId());
            item.put("student_id", studentId);
            item.put("student_name", row.get("name"));
            item.put("title", event.getTitle());
            item.put("note", event.getNote());
            created.add(item);
        }
        return created;
    }
}
