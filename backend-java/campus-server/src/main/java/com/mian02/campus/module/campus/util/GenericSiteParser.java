package com.mian02.campus.module.campus.util;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.regex.Pattern;

/**
 * 通用官网解析器：与绵城院专用解析器解耦，按 URL 直抓首页 / 列表页，
 * 提取候选链接（标题 + 绝对链接 + 邻近日期）。结构不统一时只做宽松兜底，失败或为空返回空列表。
 */
public final class GenericSiteParser {

    private static final int TITLE_MAX = 40;
    private static final int DEFAULT_LIMIT = 15;
    private static final Pattern FULL_DATE = Pattern.compile("(\\d{4})\\s*[-./年]\\s*(\\d{1,2})\\s*[-./月]\\s*(\\d{1,2})\\s*日?");
    private static final Set<String> PLACEHOLDER_TITLES = Set.of(
            "首页", "登录", "注册", "更多", "更多查看", "更多内容", "联系我们", "关于我们",
            "网站地图", "  搜索", "返回顶部", " English", "EN"
    );

    private GenericSiteParser() {
    }

    public static List<Map<String, Object>> parse(String html, String baseUrl) {
        return parse(html, baseUrl, DEFAULT_LIMIT);
    }

    public static List<Map<String, Object>> parse(String html, String baseUrl, int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (html == null || html.isEmpty()) {
            return out;
        }
        Document doc = Jsoup.parse(html, baseUrl == null ? "" : baseUrl);
        Set<String> seen = new LinkedHashSet<>();
        for (Element a : doc.select("a[href]")) {
            String title = a.text().trim();
            String href = a.absUrl("href");
            if (title.length() < 6 || href.isEmpty() || !href.startsWith("http")) {
                continue;
            }
            if (href.contains("#") && href.lastIndexOf('#') == href.length() - 1) {
                continue;
            }
            if (PLACEHOLDER_TITLES.contains(title)) {
                continue;
            }
            String dedupKey = href;
            if (!seen.add(dedupKey)) {
                continue;
            }
            if (title.length() > TITLE_MAX) {
                title = title.substring(0, TITLE_MAX);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("source", "website");
            item.put("title", title);
            item.put("url", href);
            item.put("date", extractDate(a));
            item.put("image_url", null);
            out.add(item);
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    /** 在链接自身及父节点文本中找 YYYY-MM-DD；找不到返回 null。 */
    private static String extractDate(Element a) {
        String around = a.text();
        Element parent = a.parent();
        if (parent != null) {
            around = parent.text();
        }
        var m = FULL_DATE.matcher(around);
        if (m.find()) {
            return String.format("%s-%02d-%02d", m.group(1), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        }
        return null;
    }
}
