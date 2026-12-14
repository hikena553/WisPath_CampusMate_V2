package com.mian02.campus.module.service.service;

import com.mian02.campus.module.ai.service.LlmChatService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 教师端「AI 帮我写」统一文案起草（对应 Python app/services/teacher_ai_draft_service.py）。
 *
 * 场景 + 补充描述 + 必须覆盖的要点 + 本地参考草稿 → 一段可直接编辑的中文文案；
 * 模型未配置或生成失败时抛异常，由接口层回退到本地参考草稿，保证按钮永远有结果。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeacherAiDraftService {

    private static final int MIN_LEN = 12;

    private final LlmChatService llmChatService;

    public String aiDraft(String scene, String brief, List<String> points, String reference,
                          int maxLength) throws Exception {
        String sceneText = truncate((scene == null ? "" : scene).strip(), 40);
        if (sceneText.isEmpty()) {
            sceneText = "教师工作记录";
        }
        String briefText = truncate((brief == null ? "" : brief).strip(), 500);
        String referenceText = truncate((reference == null ? "" : reference).strip(), 1200);
        List<String> cleanPoints = new ArrayList<>();
        if (points != null) {
            for (String point : points) {
                String text = point == null ? "" : point.strip();
                if (!text.isEmpty()) {
                    cleanPoints.add(truncate(text, 40));
                }
                if (cleanPoints.size() >= 10) {
                    break;
                }
            }
        }
        int limit = Math.max(20, Math.min(maxLength, 2000));

        String pointLine = cleanPoints.isEmpty() ? "无固定要点，按场景自然展开" : String.join("、", cleanPoints);
        String refLine = referenceText.isEmpty() ? "（无）" : referenceText;
        String briefLine = briefText.isEmpty() ? "（未填写）" : briefText;
        String prompt = "你是高校辅导员工作台的写作助手。请根据下面的信息，起草一段可直接提交的中文文案。\n"
                + "场景：" + sceneText + "\n"
                + "老师补充描述：" + briefLine + "\n"
                + "必须覆盖的要点：" + pointLine + "\n"
                + "可参考的本地草稿（包含真实的场景、对象与时间，请在此基础上改写润色，保留其中的事实）：\n"
                + refLine + "\n"
                + "要求：\n"
                + "1. 用第一人称，具体、克制，避免空泛套话；\n"
                + "2. 覆盖全部要点，行文连贯，不要逐条罗列；\n"
                + "3. 不得编造未提供的人名、数字、日期或结果；\n"
                + "4. 不超过 " + limit + " 字；\n"
                + "5. 只输出正文，不要标题、不要解释、不要引号。";

        String raw = llmChatService.complete(prompt, 0.45, Math.min(2000, Math.max(400, (int) (limit * 1.6))));
        String text = stripQuotes((raw == null ? "" : raw).strip());
        if (text.length() < MIN_LEN) {
            throw new IllegalStateException("模型未返回有效的文案内容");
        }
        return truncate(text, limit);
    }

    /** 接口层兜底文案（保证 200 返回，不触发前端全局错误提示）。 */
    public String fallbackText(String brief, List<String> points, String reference, int maxLength) {
        int limit = Math.max(20, Math.min(maxLength, 2000));
        String referenceText = reference == null ? "" : reference.strip();
        if (!referenceText.isEmpty()) {
            return truncate(referenceText, limit);
        }
        String base = brief == null ? "" : brief.strip();
        if (base.isEmpty()) {
            return "";
        }
        String text = (rstripMark(base)) + "。";
        if (points != null && !points.isEmpty()) {
            text += "围绕" + String.join("、", points) + "逐项补充完整。";
        }
        return truncate(text, limit);
    }

    private static String stripQuotes(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isQuote(text.charAt(start))) {
            start++;
        }
        while (end > start && isQuote(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    /** 对应 Python 的 base.rstrip('。')：去掉结尾全部句号 */
    private static String rstripMark(String text) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '。') {
            end--;
        }
        return text.substring(0, end);
    }

    private static boolean isQuote(char c) {
        return c == '"' || c == '“' || c == '”';
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() > max ? text.substring(0, max) : text;
    }
}
