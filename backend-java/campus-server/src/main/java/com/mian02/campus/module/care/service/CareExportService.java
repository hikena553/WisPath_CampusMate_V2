package com.mian02.campus.module.care.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.care.entity.CareEvent;
import com.mian02.campus.module.care.entity.HomeVisitRecord;
import com.mian02.campus.module.care.entity.PraiseRecord;
import com.mian02.campus.module.care.mapper.CareEventMapper;
import com.mian02.campus.module.care.mapper.HomeVisitRecordMapper;
import com.mian02.campus.module.care.mapper.PraiseRecordMapper;
import com.mian02.campus.module.service.entity.HelpRequest;
import com.mian02.campus.module.service.mapper.HelpRequestMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 关怀与求助记录导出（对应 Python app/api/care_export.py）。
 * 输出 CSV：UTF-8 BOM + CRLF + 最小引号，Excel 直接打开不乱码。
 */
@Service
@RequiredArgsConstructor
public class CareExportService {

    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final Map<String, String> EVENT_TYPE_LABEL = Map.of(
            "birthday", "生日关怀", "difficulty", "困难学生", "academic", "学业预警", "other", "其他");
    private static final Map<String, String> VISIT_METHOD_LABEL = Map.of(
            "home", "实地家访", "phone", "电话", "video", "视频", "school", "校内约谈家长", "other", "其他");
    private static final Map<String, String> PRAISE_TYPE_LABEL = Map.of("praise", "表扬", "badge", "徽章");
    private static final Map<String, String> HELP_CATEGORY_LABEL = Map.of(
            "academic", "学业困扰", "life", "生活困难", "mental", "心理情绪",
            "relation", "人际关系", "other", "其他");
    private static final Map<String, String> HELP_STATUS_LABEL = Map.of(
            "pending", "待受理", "processing", "处理中", "resolved", "已办结");
    private static final Map<String, String> AI_LEVEL_LABEL = Map.of(
            "severe", "高危", "moderate", "中危", "mild", "轻度");

    private final CareEventMapper careEventMapper;
    private final HomeVisitRecordMapper visitMapper;
    private final PraiseRecordMapper praiseMapper;
    private final HelpRequestMapper helpRequestMapper;
    private final UserMapper userMapper;
    private final CarePsychologyService psychologyService;

    public record CsvFile(String filename, byte[] content) {
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private Map<Integer, String> studentNames(Set<Integer> ids) {
        List<Integer> clean = new ArrayList<>();
        for (Integer id : ids) {
            if (id != null) {
                clean.add(id);
            }
        }
        Map<Integer, String> out = new HashMap<>();
        if (clean.isEmpty()) {
            return out;
        }
        for (User user : userMapper.selectBatchIds(clean)) {
            out.put(user.getId(), user.getName());
        }
        return out;
    }

    private static String csvLine(List<String> fields) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            String field = fields.get(i);
            if (field == null) {
                field = "";
            }
            if (field.indexOf(',') >= 0 || field.indexOf('"') >= 0
                    || field.indexOf('\r') >= 0 || field.indexOf('\n') >= 0) {
                builder.append('"').append(field.replace("\"", "\"\"")).append('"');
            } else {
                builder.append(field);
            }
        }
        builder.append("\r\n");
        return builder.toString();
    }

    private static CsvFile build(String filename, List<String> headers, List<List<String>> rows) {
        StringBuilder builder = new StringBuilder();
        builder.append(csvLine(headers));
        for (List<String> row : rows) {
            builder.append(csvLine(row));
        }
        byte[] body = ("\ufeff" + builder).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return new CsvFile(filename, body);
    }

    private static String label(Map<String, String> map, String key) {
        if (key == null) {
            return "";
        }
        return map.getOrDefault(key, key);
    }

    // ==================== 关怀事项 ====================

    public CsvFile exportEvents() {
        List<CareEvent> events = careEventMapper.selectList(new LambdaQueryWrapper<CareEvent>()
                .orderByDesc(CareEvent::getEventDate)
                .orderByDesc(CareEvent::getId));
        Set<Integer> ids = new LinkedHashSet<>();
        for (CareEvent event : events) {
            ids.add(event.getStudentId());
        }
        Map<Integer, String> names = studentNames(ids);
        List<List<String>> rows = new ArrayList<>();
        for (CareEvent event : events) {
            String title = event.getTitle() == null ? "" : event.getTitle();
            String source = title.startsWith("AI ") ? "AI"
                    : Boolean.TRUE.equals(event.getAutoGenerated()) ? "系统" : "人工";
            String type = lower(event.getEventType());
            String method = event.getCareMethod();
            if (method == null || method.isBlank()) {
                if (title.startsWith("AI ")) {
                    method = "AI 关怀";
                } else if ("birthday".equals(type)) {
                    method = "生日关怀";
                } else if ("academic".equals(type)) {
                    method = "学业帮扶";
                } else if ("difficulty".equals(type)) {
                    method = "心理疏导";
                } else {
                    method = "谈心谈话";
                }
            }
            List<String> row = new ArrayList<>();
            row.add(String.valueOf(event.getEventDate()));
            row.add(names.getOrDefault(event.getStudentId(), ""));
            row.add(label(EVENT_TYPE_LABEL, type));
            row.add(method);
            row.add(event.getTitle());
            row.add(event.getNote() == null ? "" : event.getNote());
            row.add("done".equals(lower(event.getStatus())) ? "已完成" : "待处理");
            row.add(source);
            rows.add(row);
        }
        return build("care-events.csv", List.of("日期", "学生", "类型", "关怀方式", "标题", "内容", "状态", "来源"), rows);
    }

    // ==================== 家访 ====================

    public CsvFile exportVisits() {
        List<HomeVisitRecord> visits = visitMapper.selectList(new LambdaQueryWrapper<HomeVisitRecord>()
                .eq(HomeVisitRecord::getIsDeleted, false)
                .orderByDesc(HomeVisitRecord::getVisitDate)
                .orderByDesc(HomeVisitRecord::getId));
        Set<Integer> ids = new LinkedHashSet<>();
        for (HomeVisitRecord visit : visits) {
            ids.add(visit.getStudentId());
        }
        Map<Integer, String> names = studentNames(ids);
        List<List<String>> rows = new ArrayList<>();
        for (HomeVisitRecord visit : visits) {
            List<String> row = new ArrayList<>();
            row.add(String.valueOf(visit.getVisitDate()));
            row.add(names.getOrDefault(visit.getStudentId(), ""));
            row.add(label(VISIT_METHOD_LABEL, lower(visit.getMethod())));
            row.add(visit.getContent());
            row.add(visit.getFollowUp() == null ? "" : visit.getFollowUp());
            row.add("done".equals(lower(visit.getFollowUpStatus())) ? "已回访" : "待回访");
            rows.add(row);
        }
        return build("care-visits.csv", List.of("家访日期", "学生", "方式", "家访内容", "后续计划", "回访状态"), rows);
    }

    // ==================== 正向激励 ====================

    public CsvFile exportPraises() {
        List<PraiseRecord> praises = praiseMapper.selectList(new LambdaQueryWrapper<PraiseRecord>()
                .eq(PraiseRecord::getIsDeleted, false)
                .orderByDesc(PraiseRecord::getOccurredOn)
                .orderByDesc(PraiseRecord::getId));
        Set<Integer> ids = new LinkedHashSet<>();
        for (PraiseRecord praise : praises) {
            ids.add(praise.getStudentId());
        }
        Map<Integer, String> names = studentNames(ids);
        List<List<String>> rows = new ArrayList<>();
        for (PraiseRecord praise : praises) {
            List<String> row = new ArrayList<>();
            row.add(praise.getOccurredOn() == null ? "" : praise.getOccurredOn().toString());
            row.add(names.getOrDefault(praise.getStudentId(), ""));
            row.add(label(PRAISE_TYPE_LABEL, lower(praise.getPraiseType())));
            row.add(praise.getBadgeName() == null ? "" : praise.getBadgeName());
            row.add(praise.getReason());
            rows.add(row);
        }
        return build("care-praises.csv", List.of("日期", "学生", "类型", "称号", "表扬事由"), rows);
    }

    // ==================== 匿名求助 ====================

    public CsvFile exportHelpRequests(String status) {
        LambdaQueryWrapper<HelpRequest> wrapper = new LambdaQueryWrapper<HelpRequest>()
                .eq(HelpRequest::getIsDeleted, false)
                .eq(status != null && !status.isBlank(), HelpRequest::getStatus, status)
                .orderByDesc(HelpRequest::getCreatedAt);
        List<HelpRequest> requests = helpRequestMapper.selectList(wrapper);
        Set<Integer> ids = new LinkedHashSet<>();
        for (HelpRequest request : requests) {
            ids.add(request.getStudentId());
        }
        Map<Integer, String> names = studentNames(ids);
        List<List<String>> rows = new ArrayList<>();
        for (HelpRequest request : requests) {
            String handleMode;
            if (Boolean.TRUE.equals(request.getAiHandled())) {
                handleMode = "AI 自动办结";
            } else if ("moderate".equals(request.getAiLevel()) || "severe".equals(request.getAiLevel())) {
                handleMode = "转人工";
            } else {
                handleMode = "未分诊";
            }
            String aiLevel = request.getAiLevel() == null ? "" : request.getAiLevel();
            List<String> row = new ArrayList<>();
            row.add(request.getCreatedAt() == null ? "" : request.getCreatedAt().format(MINUTE));
            row.add(Boolean.TRUE.equals(request.getAnonymous())
                    ? "匿名" : names.getOrDefault(request.getStudentId(), ""));
            row.add(label(HELP_CATEGORY_LABEL, request.getCategory()));
            row.add(request.getContent());
            row.add(AI_LEVEL_LABEL.getOrDefault(aiLevel, ""));
            row.add(request.getAiReason() == null ? "" : request.getAiReason());
            row.add(handleMode);
            row.add(request.getReply() == null ? "" : request.getReply());
            row.add(label(HELP_STATUS_LABEL, lower(request.getStatus())));
            rows.add(row);
        }
        return build("care-help-requests.csv",
                List.of("提交时间", "学生", "类别", "求助内容", "AI等级", "AI依据", "处理方式", "回复", "状态"), rows);
    }

    // ==================== 心理台账 ====================

    public CsvFile exportPsychology() {
        List<Map<String, Object>> overview = psychologyService.overviewRows();
        List<List<String>> rows = new ArrayList<>();
        for (Map<String, Object> item : overview) {
            List<String> row = new ArrayList<>();
            row.add(item.get("name") == null ? "" : String.valueOf(item.get("name")));
            row.add(item.get("username") == null ? "" : String.valueOf(item.get("username")));
            row.add(item.get("class_name") == null ? "" : String.valueOf(item.get("class_name")));
            row.add(item.get("risk_label") == null ? "" : String.valueOf(item.get("risk_label")));
            boolean noSnapshot = item.get("snapshot_date") == null;
            row.add(csvScore(item.get("risk_score"), noSnapshot));
            row.add(csvScore(item.get("psychological_risk"), noSnapshot));
            row.add(item.get("snapshot_date") == null ? "" : String.valueOf(item.get("snapshot_date")));
            row.add(item.get("last_emotion_label") == null ? "" : String.valueOf(item.get("last_emotion_label")));
            row.add(String.valueOf(item.get("checkin_7d")));
            row.add(String.valueOf(item.get("checkin_30d")));
            row.add(item.get("process_label") == null ? "" : String.valueOf(item.get("process_label")));
            row.add(item.get("alert_summary") == null ? "" : String.valueOf(item.get("alert_summary")));
            rows.add(row);
        }
        return build("care-psychology-ledger.csv",
                List.of("学生", "学号", "班级", "风险等级", "综合风险", "心理风险", "最近评估",
                        "最近情绪", "7天打卡", "30天打卡", "处理进度", "最新预警"), rows);
    }

    /**
     * Python 心理台账：无快照时 risk_score / psychological_risk 为 int 0（str → "0"），
     * 有快照时为 float（str → "0.0"），这里按同一口径格式化 CSV 单元格。
     */
    private static String csvScore(Object value, boolean noSnapshot) {
        if (value == null) {
            return "0";
        }
        if (noSnapshot && value instanceof Number n && n.doubleValue() == 0.0) {
            return "0";
        }
        return String.valueOf(value);
    }
}
