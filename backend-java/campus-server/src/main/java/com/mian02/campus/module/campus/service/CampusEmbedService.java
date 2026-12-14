package com.mian02.campus.module.campus.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

/**
 * 校内页面「原版渲染」代理（对应 Python app/services/campus_embed.py）。
 *
 * <p>学校站点带 X-Frame-Options: SAMEORIGIN，浏览器拒绝把学校页面直接嵌进应用；
 * 这里以我们自己的响应返回页面（不带该头），并注入 &lt;base&gt; 指回学校站，
 * 相对路径的图片/样式继续生效。前端 iframe 必须带 sandbox（不含 allow-same-origin），
 * 脚本跑在不透明源，拿不到应用的 Cookie / localStorage。</p>
 */
@Service
public class CampusEmbedService {

    public static final String BRIDGE_SOURCE = "campus-reader";

    /** CSP：学校页有大量内联脚本与动态求值，脚本策略只能宽松；其余按最小权限收口。 */
    public static final String CSP = "default-src 'self' * data: blob: 'unsafe-inline' 'unsafe-eval'; "
            + "object-src 'none'; base-uri 'none'; frame-ancestors 'self'";

    private final ArticleReaderService readerService;

    public CampusEmbedService(ArticleReaderService readerService) {
        this.readerService = readerService;
    }

    public String buildEmbedHtml(String url) {
        ArticleReaderService.FetchedPage page = readerService.fetchHtml(url);
        Document doc = Jsoup.parse(page.html(), page.finalUrl());

        for (Element base : doc.select("base")) {
            base.remove();
        }
        for (Element meta : doc.select("meta")) {
            String httpEquiv = meta.attr("http-equiv").toLowerCase(Locale.ROOT);
            if (List.of("content-security-policy", "x-frame-options", "refresh").contains(httpEquiv)) {
                meta.remove();
            }
        }

        Element head = doc.head();
        if (head == null) {
            head = doc.prependElement("head");
        }
        String baseHref = ArticleReaderService.resolve(page.finalUrl(), ".");
        // 先补 viewport 再补 base，最终顺序为 base + viewport
        head.prependElement("meta")
                .attr("name", "viewport")
                .attr("content", "width=device-width, initial-scale=1");
        head.prependElement("base").attr("href", baseHref);

        Element body = doc.body();
        if (body != null) {
            body.append(bridgeScript(page.finalUrl(), ""));
        } else {
            doc.appendElement("body").append(bridgeScript(page.finalUrl(), ""));
        }
        return doc.outerHtml();
    }

    /** 抓取失败时给 iframe 的可读错误页（同时向父页面上报 error，前端切到错误态）。 */
    public String buildEmbedErrorHtml(String url, String message) {
        String safeMsg = (message == null || message.isEmpty() ? "页面暂不可用" : message)
                .replaceAll("<[^>]*>", "");
        String errorScript = bridgeScript(url,
                "post('error', { message: " + jsonString(safeMsg) + " });");
        return "<!DOCTYPE html>\n"
                + "<html lang=\"zh-CN\">\n"
                + "<head>\n"
                + "  <meta charset=\"utf-8\" />\n"
                + "  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\" />\n"
                + "  <title>页面暂不可用</title>\n"
                + "  <style>\n"
                + "    html, body { margin: 0; height: 100%; }\n"
                + "    body {\n"
                + "      display: flex; flex-direction: column; align-items: center; justify-content: center;\n"
                + "      gap: 10px; padding: 32px 24px; box-sizing: border-box; text-align: center;\n"
                + "      font-family: -apple-system, \"PingFang SC\", \"Microsoft YaHei\", system-ui, sans-serif;\n"
                + "      color: #4b5563; background: #f7f8fa;\n"
                + "    }\n"
                + "    .mark { font-size: 34px; }\n"
                + "    .title { font-size: 15px; font-weight: 600; color: #1f2329; }\n"
                + "    .desc { font-size: 13px; line-height: 1.6; max-width: 320px; color: #6b7280; }\n"
                + "  </style>\n"
                + "</head>\n"
                + "<body>\n"
                + "  <div class=\"mark\">📄</div>\n"
                + "  <div class=\"title\">页面暂不可用</div>\n"
                + "  <div class=\"desc\">" + safeMsg + "</div>\n"
                + errorScript + "\n"
                + "</body>\n"
                + "</html>\n";
    }

    /** 注入的桥接脚本：通知就绪、拦截页内链接、上报错误（前端 ArticleReader 监听 message）。 */
    private static String bridgeScript(String url, String extra) {
        return "\n<script>\n"
                + "(function () {\n"
                + "  var SOURCE = " + jsonString(BRIDGE_SOURCE) + ";\n"
                + "  var PAGE_URL = " + jsonString(url) + ";\n"
                + "  function post(type, payload) {\n"
                + "    try {\n"
                + "      parent.postMessage(Object.assign({ source: SOURCE, type: type, url: PAGE_URL }, payload || {}), '*');\n"
                + "    } catch (e) { /* 父窗口不存在时忽略 */ }\n"
                + "  }\n"
                + "  document.addEventListener('click', function (ev) {\n"
                + "    var a = ev.target && ev.target.closest ? ev.target.closest('a[href]') : null;\n"
                + "    if (!a) return;\n"
                + "    var href = a.getAttribute('href') || '';\n"
                + "    if (!href || href.charAt(0) === '#' || /^(javascript|mailto|tel):/i.test(href)) return;\n"
                + "    ev.preventDefault();\n"
                + "    var abs;\n"
                + "    try { abs = new URL(href, PAGE_URL).href; } catch (e) { return; }\n"
                + "    post('navigate', { url: abs, title: (a.textContent || '').trim().slice(0, 120) });\n"
                + "  }, true);\n"
                + "  window.addEventListener('error', function (e) {\n"
                + "    post('error', { message: (e && e.message) || '页面脚本异常' });\n"
                + "  });\n"
                + "  window.addEventListener('load', function () {\n"
                + "    post('ready', { title: document.title || '' });\n"
                + "  });\n"
                + "  post('ready', { title: document.title || '' });\n"
                + "  " + extra + "\n"
                + "})();\n"
                + "</script>\n";
    }

    /** 最小 JSON 字符串转义（只转义引号/反斜杠/换行，避免 URL 与中文被破坏）。 */
    public static String jsonString(String value) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : (value == null ? "" : value).toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.append('"').toString();
    }
}
