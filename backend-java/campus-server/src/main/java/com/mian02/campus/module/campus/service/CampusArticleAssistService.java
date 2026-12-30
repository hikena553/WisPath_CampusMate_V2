package com.mian02.campus.module.campus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.ai.service.AiProviderService;
import com.mian02.campus.module.content.entity.CampusArticleSocial;
import com.mian02.campus.module.content.mapper.CampusArticleSocialMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资讯阅读器正文底部辅助能力：AI 摘要卡 + 全文译文卡（中英对照）。
 *
 * <p>摘要：LLM 生成优先，Key 不可用/超时降级本地抽取式摘要；按正文哈希缓存，
 * 并定时预热高浏览量资讯摘要。</p>
 * <p>译文：自动识别源语言（中文正文默认出英文译文，英文正文默认出中文译文），
 * 逐段翻译保持原文-译文一一对应，支持指定 target_lang 切换。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CampusArticleAssistService {

    private static final int SUMMARY_LIMIT = 260;
    private static final int MAX_TRANSLATE_PARAS = 120;
    private static final int MAX_TRANSLATE_CHARS = 20000;

    private final CampusService campusService;
    private final ArticleTranslateEngine translateEngine;
    private final AiProviderService providerService;
    private final ObjectMapper objectMapper;
    private final CampusArticleSocialMapper socialMapper;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();

    private final Map<String, Map<String, Object>> summaryCache = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Map<String, Object>> eldest) {
                    return size() > 512;
                }
            });

    // ==================== 摘要 ====================

    public Map<String, Object> summary(String url) {
        Map<String, Object> article = campusService.readArticle(url);
        if (!"article".equals(article.get("kind"))) {
            throw BizException.badRequest("该页面没有可读正文，暂不能生成摘要");
        }
        String title = String.valueOf(article.getOrDefault("title", "") == null ? "" : article.get("title"));
        List<String> paras = extractParagraphs(String.valueOf(article.getOrDefault("content_html", "")));
        String fullText = String.join("\n", paras).strip();
        if (fullText.isEmpty()) {
            throw BizException.badRequest("正文为空，暂不能生成摘要");
        }
        Map<String, Object> cached = summaryCache.get(url);
        String signature = fullText.length() + ":" + fullText.hashCode();
        if (cached != null && signature.equals(cached.get("_sig"))) {
            return publicSummary(cached, url, title);
        }

        String text = fullText.length() > 6000 ? fullText.substring(0, 6000) : fullText;
        String ai = aiSummary(title, text);
        boolean aiGenerated = ai != null && !ai.isBlank();
        String summary = aiGenerated ? ai.strip() : localSummary(fullText, SUMMARY_LIMIT);

        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("_sig", signature);
        entry.put("summary", summary);
        entry.put("ai_generated", aiGenerated);
        summaryCache.put(url, entry);
        return publicSummary(entry, url, title);
    }

    private Map<String, Object> publicSummary(Map<String, Object> entry, String url, String title) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", url);
        out.put("title", title);
        out.put("summary", entry.get("summary"));
        out.put("ai_generated", entry.get("ai_generated"));
        return out;
    }

    /** 定时预热最近高浏览量资讯的摘要，点开阅读器正文底部摘要卡基本秒开。 */
    @Scheduled(fixedDelay = 180_000L, initialDelay = 30_000L)
    public void prewarmSummaries() {
        try {
            List<CampusArticleSocial> recent = socialMapper.selectList(
                    new LambdaQueryWrapper<CampusArticleSocial>()
                            .orderByDesc(CampusArticleSocial::getViewCount)
                            .last("limit 10"));
            for (CampusArticleSocial row : recent) {
                String url = row.getUrl();
                if (url == null || url.isBlank() || summaryCache.containsKey(url)) {
                    continue;
                }
                try {
                    summary(url);
                } catch (Exception e) {
                    log.debug("[资讯摘要预热] 跳过 {}：{}", url, e.getMessage());
                }
            }
        } catch (Exception e) {
            log.debug("[资讯摘要预热] 本轮跳过：{}", e.getMessage());
        }
    }

    private String aiSummary(String title, String text) {
        String prompt = "你是校园资讯编辑。请用简体中文为下面这篇校园资讯写一段导读摘要。要求："
                + "120-200 字，涵盖核心事项、关键时间/对象与注意事项，只陈述原文事实，"
                + "不分点、不加标题、不使用 emoji，不要编造原文没有的信息。\n"
                + "标题：" + title + "\n正文：\n" + text;
        try {
            AiProviderService.ResolvedProvider cfg = providerService.resolveChat();
            if (!cfg.hasKey() || cfg.baseUrl() == null || cfg.baseUrl().isBlank()) {
                return null;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", cfg.model());
            body.put("messages", List.of(Map.of("role", "user", "content", prompt)));
            body.put("temperature", 0.3);
            body.put("max_tokens", 600);
            HttpRequest req = HttpRequest.newBuilder(
                            URI.create(cfg.baseUrl().replaceAll("/+$", "") + "/chat/completions"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + cfg.apiKey().trim())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() >= 400) {
                return null;
            }
            String content = objectMapper.readTree(resp.body())
                    .path("choices").path(0).path("message").path("content").asText("").strip();
            return content.isEmpty() ? null : content;
        } catch (Exception e) {
            log.info("[资讯摘要] LLM 不可用，降级本地摘要：{}", e.getMessage());
            return null;
        }
    }

    static String localSummary(String text, int limit) {
        String joined = text.replaceAll("\\s+", " ").strip();
        StringBuilder out = new StringBuilder();
        for (String sentence : joined.split("(?<=[。！？!?；;])\\s*")) {
            String s = sentence.strip();
            if (s.length() < 8) {
                continue;
            }
            if (!out.isEmpty() && out.length() + s.length() > limit) {
                break;
            }
            out.append(s);
        }
        if (out.isEmpty()) {
            out = new StringBuilder(joined.substring(0, Math.min(limit, joined.length())));
        }
        return out.length() <= limit ? out.toString() : out.substring(0, limit).stripTrailing() + "…";
    }

    // ==================== 全文译文 ====================

    public Map<String, Object> translate(String url, String targetLang) {
        Map<String, Object> article = campusService.readArticle(url);
        if (!"article".equals(article.get("kind"))) {
            throw BizException.badRequest("该页面没有可读正文，暂不能生成译文");
        }
        String title = String.valueOf(article.getOrDefault("title", "") == null ? "" : article.get("title"));
        List<String> allParas = extractParagraphs(String.valueOf(article.getOrDefault("content_html", "")));
        if (allParas.isEmpty()) {
            throw BizException.badRequest("正文为空，暂不能生成译文");
        }
        List<String> paras = new ArrayList<>();
        int chars = 0;
        for (String p : allParas) {
            if (paras.size() >= MAX_TRANSLATE_PARAS || chars + p.length() > MAX_TRANSLATE_CHARS) {
                break;
            }
            paras.add(p);
            chars += p.length();
        }

        String sourceLang = detectSourceLang(title + "\n" + String.join("\n", paras));
        String target = normalizeTarget(targetLang, sourceLang);

        List<String> input = new ArrayList<>();
        input.add(title);
        input.addAll(paras);
        ArticleTranslateEngine.Result result = translateEngine.translate(input, target);

        List<Map<String, String>> pairs = new ArrayList<>();
        StringBuilder full = new StringBuilder();
        for (int i = 0; i < paras.size(); i++) {
            String translated = result.translations().get(i + 1);
            Map<String, String> pair = new LinkedHashMap<>();
            pair.put("source", paras.get(i));
            pair.put("translated", translated == null ? paras.get(i) : translated);
            pairs.add(pair);
            if (full.length() > 0) {
                full.append("\n\n");
            }
            full.append(pair.get("translated"));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", url);
        out.put("title", title);
        out.put("title_translated", result.translations().isEmpty() ? "" : result.translations().get(0));
        out.put("source_lang", sourceLang);
        out.put("target_lang", target);
        out.put("provider", result.provider());
        out.put("ai_generated", result.aiGenerated());
        out.put("pairs", pairs);
        out.put("translation_text", full.toString());
        return out;
    }

    static String normalizeTarget(String requested, String sourceLang) {
        if (requested != null) {
            String r = requested.strip().toLowerCase();
            if (r.startsWith("zh")) {
                return "zh";
            }
            if (r.startsWith("en")) {
                return "en";
            }
        }
        return "zh".equals(sourceLang) ? "en" : "zh";
    }

    static String detectSourceLang(String text) {
        int cjk = 0;
        for (int i = 0; i < Math.min(text.length(), 3000); i++) {
            char c = text.charAt(i);
            if (c >= '\u4e00' && c <= '\u9fff') {
                cjk++;
            }
        }
        return cjk >= 10 ? "zh" : "en";
    }

    /** 提取正文段落：优先 <p>/<li>/小标题，CMS 用 div 排版时退化为换行分段。 */
    static List<String> extractParagraphs(String html) {
        List<String> out = new ArrayList<>();
        if (html == null || html.isBlank()) {
            return out;
        }
        Document doc = Jsoup.parse(html);
        doc.select("script, style").remove();
        String last = "";
        for (Element el : doc.select("p, li, h2, h3, h4")) {
            String t = el.text().replace('\u00a0', ' ').replaceAll("\\s+", " ").strip();
            if (t.length() < 2 || t.equals(last)) {
                continue;
            }
            out.add(t);
            last = t;
        }
        int pChars = out.stream().mapToInt(String::length).sum();
        String whole = doc.body().text().replace('\u00a0', ' ').replaceAll("\\s+", " ").strip();
        if (out.isEmpty() || (pChars < whole.length() * 0.5 && whole.length() > pChars)) {
            List<String> fallback = new ArrayList<>();
            for (String line : doc.body().wholeText().split("\\n")) {
                String t = line.replace('\u00a0', ' ').strip();
                if (t.length() >= 2) {
                    fallback.add(t);
                }
            }
            if (String.join("", fallback).length() > pChars) {
                return fallback;
            }
        }
        return out;
    }
}
