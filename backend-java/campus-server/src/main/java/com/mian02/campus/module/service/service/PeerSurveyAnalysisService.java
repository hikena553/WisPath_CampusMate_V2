package com.mian02.campus.module.service.service;

import com.mian02.campus.module.ai.service.LlmChatService;
import com.mian02.campus.module.service.entity.PeerSurvey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 匿名问卷结果分析（对应 Python app/services/peer_survey_analysis.py）。
 *
 * 只使用聚合结果与匿名建议，不读取、不推理任何提交人身份；
 * 样本不足时直接返回本地规则结论，模型不可用时同样兜底，保证接口永远有结果。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PeerSurveyAnalysisService {

    private static final DateTimeFormatter UTC_ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSxxx");

    private final PeerSurveyService peerSurveyService;
    private final LlmChatService llmChatService;

    public Map<String, Object> analyze(PeerSurvey survey) {
        Map<String, Object> data = peerSurveyService.aggregate(survey, null);
        Map<String, Object> fallback = buildRuleAnalysis(data);
        boolean enough = Boolean.TRUE.equals(data.get("enough_sample"));
        if (!enough || ((List<?>) data.get("questions")).isEmpty()) {
            return fallback;
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", data.get("title"));
        payload.put("target_scope", data.get("target_scope"));
        payload.put("target_name", data.get("target_name"));
        payload.put("response_count", data.get("response_count"));
        payload.put("overall_average", data.get("overall_average"));
        List<Map<String, Object>> questions = new ArrayList<>();
        for (Map<String, Object> item : asMapList(data.get("questions"))) {
            Map<String, Object> brief = new LinkedHashMap<>();
            brief.put("label", item.get("label"));
            brief.put("average", item.get("average"));
            brief.put("max", item.get("max"));
            brief.put("response_count", item.get("response_count"));
            brief.put("distribution", item.get("distribution"));
            questions.add(brief);
        }
        payload.put("questions", questions);
        List<?> suggestions = data.get("suggestions") instanceof List<?> list ? list : List.of();
        payload.put("suggestions", suggestions.size() > 5 ? suggestions.subList(0, 5) : suggestions);

        String prompt = "你是高校匿名问卷分析助手。请只根据下面的聚合数据生成中文分析，"
                + "不要推测填写人身份，不要编造数据。\n"
                + "要求：\n"
                + "1. summary 120 字以内，概括总体表现和维度差异；\n"
                + "2. highlights 2–4 条主要发现；\n"
                + "3. risks 1–3 条需要关注的问题，没有明显问题时写“暂无明显风险”；\n"
                + "4. actions 2–4 条可执行的改进建议；\n"
                + "5. 只输出 JSON，不要解释。格式："
                + "{\"summary\":\"...\",\"highlights\":[\"...\"],\"risks\":[\"...\"],\"actions\":[\"...\"]}\n"
                + "聚合数据：" + toJson(payload);
        try {
            Map<String, Object> parsed = LlmChatService.parseJsonLoose(llmChatService.complete(prompt, 0.3, 800));
            if (parsed == null) {
                parsed = Map.of();
            }
            String summary = parsed.get("summary") == null ? "" : String.valueOf(parsed.get("summary")).strip();
            if (summary.isEmpty()) {
                throw new IllegalStateException("模型未返回分析摘要");
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("survey_id", survey.getId());
            out.put("source", "ai");
            out.put("summary", truncate(summary, 600));
            out.put("highlights", orElse(cleanList(parsed.get("highlights")), fallback.get("highlights")));
            out.put("risks", orElse(cleanList(parsed.get("risks")), fallback.get("risks")));
            out.put("actions", orElse(cleanList(parsed.get("actions")), fallback.get("actions")));
            out.put("generated_at", nowUtc());
            return out;
        } catch (Exception e) {
            log.warn("问卷 AI 分析失败，使用本地规则兜底 survey={}: {}", survey.getId(), e.getMessage());
            return fallback;
        }
    }

    /** 本地规则分析（纯确定性，可逐字节对拍）。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> buildRuleAnalysis(Map<String, Object> data) {
        String title = data.get("title") == null || String.valueOf(data.get("title")).isEmpty()
                ? "问卷" : String.valueOf(data.get("title"));
        String target = data.get("target_name") == null || String.valueOf(data.get("target_name")).isEmpty()
                ? "未指定对象" : String.valueOf(data.get("target_name"));
        Object scopeValue = data.get("target_scope");
        String scope = "college".equals(scopeValue) ? "分院" : ("student".equals(scopeValue) ? "学生" : "对象");
        int count = data.get("response_count") instanceof Number number ? number.intValue() : 0;
        int minSample = data.get("min_sample") instanceof Number number ? number.intValue() : 5;
        List<String> suggestions = new ArrayList<>();
        if (data.get("suggestions") instanceof List<?> list) {
            for (Object item : list) {
                suggestions.add(String.valueOf(item));
            }
        }

        List<Map<String, Object>> questions = new ArrayList<>();
        for (Map<String, Object> item : asMapList(data.get("questions"))) {
            if (item.get("average") != null) {
                questions.add(item);
            }
        }

        if (!Boolean.TRUE.equals(data.get("enough_sample")) || questions.isEmpty()) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("survey_id", data.get("survey_id"));
            out.put("source", "rule");
            out.put("summary", "「" + title + "」面向" + scope + "「" + target + "」目前收到 " + count
                    + " 份答卷，低于 " + minSample + " 份统计门槛，暂不展示均分与分布。");
            List<String> highlights = new ArrayList<>();
            highlights.add("当前有效答卷 " + count + " 份");
            out.put("highlights", highlights);
            List<String> risks = new ArrayList<>();
            risks.add("样本量不足，现有数据不足以形成稳定结论");
            out.put("risks", risks);
            List<String> actions = new ArrayList<>();
            actions.add("继续邀请" + scope + "范围内的学生参与，至少达到 " + minSample + " 份");
            actions.add("样本达标后再查看维度均分、分布与改进建议");
            out.put("actions", actions);
            out.put("generated_at", nowUtc());
            return out;
        }

        List<Map<String, Object>> ordered = new ArrayList<>(questions);
        ordered.sort(Comparator.comparingDouble(item -> ((Number) item.get("average")).doubleValue()));
        Map<String, Object> low = ordered.get(0);
        Map<String, Object> high = ordered.get(ordered.size() - 1);
        double overall = data.get("overall_average") instanceof Number number ? number.doubleValue() : 0.0;
        double gap = round(((Number) high.get("average")).doubleValue()
                - ((Number) low.get("average")).doubleValue(), 2);

        int totalHits = 0;
        for (Map<String, Object> item : questions) {
            totalHits += item.get("response_count") instanceof Number number ? number.intValue() : 0;
        }
        if (totalHits == 0) {
            totalHits = 1;
        }
        int lowHits = 0;
        int highHits = 0;
        for (Map<String, Object> item : questions) {
            Map<String, Object> distribution = item.get("distribution") instanceof Map<?, ?> map
                    ? (Map<String, Object>) map : Map.of();
            lowHits += bucket(distribution, "1") + bucket(distribution, "2");
            highHits += bucket(distribution, "4") + bucket(distribution, "5");
        }
        double lowRatio = pct(lowHits, totalHits);
        double highRatio = pct(highHits, totalHits);

        String tone;
        if (overall >= 4.2) {
            tone = "整体评价较高";
        } else if (overall >= 3.5) {
            tone = "整体评价中等偏上";
        } else if (overall >= 3) {
            tone = "整体评价中等";
        } else {
            tone = "整体评价偏低";
        }

        String summary = "「" + title + "」面向" + scope + "「" + target + "」共收到 " + count + " 份有效答卷，"
                + "总体均分 " + fmt(overall) + " 分（5 分制），" + tone + "。"
                + "最高维度为「" + high.get("label") + "」（" + fmt(((Number) high.get("average")).doubleValue())
                + " 分），最低维度为「" + low.get("label") + "」（"
                + fmt(((Number) low.get("average")).doubleValue()) + " 分）。";

        List<String> highlights = new ArrayList<>();
        highlights.add("「" + high.get("label") + "」得分最高，为 "
                + fmt(((Number) high.get("average")).doubleValue()) + " 分");
        highlights.add("4–5 分正向反馈占比 " + fmt(highRatio) + "%");
        highlights.add("样本量 " + count + " 份，已达到统计门槛");
        if (!suggestions.isEmpty()) {
            highlights.add("共收到 " + suggestions.size() + " 条匿名建议");
        }

        List<String> risks = new ArrayList<>();
        if (((Number) low.get("average")).doubleValue() < 3.5) {
            risks.add("「" + low.get("label") + "」均分 " + fmt(((Number) low.get("average")).doubleValue())
                    + "，是当前相对短板");
        }
        if (lowRatio >= 20) {
            risks.add("1–2 分低分反馈占比 " + fmt(lowRatio) + "%，需要关注具体原因");
        }
        if (gap >= 0.8) {
            risks.add("维度间最大差距 " + fmt(gap) + " 分，评价不够均衡");
        }
        if (count < 20) {
            risks.add("样本量 " + count + " 份，结论的稳定性有限");
        }
        if (risks.isEmpty()) {
            risks.add("暂无明显风险项，可保持当前做法");
        }

        List<String> actions = new ArrayList<>();
        actions.add("围绕「" + low.get("label") + "」制定 1 条可执行改进措施，并在下一周期复盘");
        actions.add("保持「" + high.get("label") + "」的做法，沉淀为可复制经验");
        actions.add("将本次结果反馈给被评对象/分院，明确下一周期改进目标");
        if (!suggestions.isEmpty()) {
            actions.add(2, "整理 " + suggestions.size() + " 条匿名建议，优先处理被多次提到的具体问题");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("survey_id", data.get("survey_id"));
        out.put("source", "rule");
        out.put("summary", summary);
        out.put("highlights", head(highlights, 4));
        out.put("risks", head(risks, 4));
        out.put("actions", head(actions, 4));
        out.put("generated_at", nowUtc());
        return out;
    }

    // ==================== 工具 ====================

    private String toJson(Object value) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asMapList(Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    out.add((Map<String, Object>) map);
                }
            }
        }
        return out;
    }

    private static int bucket(Map<String, Object> distribution, String key) {
        Object value = distribution.get(key);
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static List<String> cleanList(Object raw) {
        List<String> out = new ArrayList<>();
        if (!(raw instanceof List<?> list)) {
            return out;
        }
        for (Object item : list) {
            String text = String.valueOf(item).strip();
            if (!text.isEmpty() && !out.contains(text)) {
                out.add(truncate(text, 160));
            }
            if (out.size() >= 4) {
                break;
            }
        }
        return out;
    }

    private static Object orElse(Object value, Object fallback) {
        if (value instanceof List<?> list && !list.isEmpty()) {
            return value;
        }
        return fallback;
    }

    private static List<String> head(List<String> list, int max) {
        return list.size() > max ? new ArrayList<>(list.subList(0, max)) : list;
    }

    private static double pct(int value, int total) {
        return total == 0 ? 0.0 : round(value * 100.0 / total, 1);
    }

    /** 对齐 Python round()：按 double 的精确二进制值做 half-even */
    private static double round(double value, int scale) {
        return new BigDecimal(value).setScale(scale, RoundingMode.HALF_EVEN).doubleValue();
    }

    /** Python str(float) 与 Java Double.toString 在本场景（1–2 位小数）输出一致 */
    private static String fmt(double value) {
        return Double.toString(value);
    }

    private static String nowUtc() {
        return OffsetDateTime.now(ZoneOffset.UTC).format(UTC_ISO);
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() > max ? text.substring(0, max) : text;
    }
}
