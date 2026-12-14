package com.mian02.campus.module.campus.util;

import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 教务处/学院站列表解析（对应 Python app/utils/announcement_parser.py）。
 *
 * <p>各学院首页结构差异极大：标题可能藏在 a[title]、h3、span 或被拼进摘要正文，
 * 日期可能出现「2026-04-01 / 2026.04.01 / 10-14 + 2026 / 2026-10 + 14」等多种排布，
 * 因此这里按结构优先、正则兜底的顺序处理，只有月日缺年份时返回 null（不臆造年份）。</p>
 */
public final class AnnouncementParser {

    public static final String DEFAULT_BASE = "https://jwc.mycc.edu.cn";

    private static final int TITLE_MAX_LEN = 40;
    private static final List<String> PLACEHOLDER_TEXTS =
            List.of("查看更多", "更多", "进入官网", "查看详情", "了解详情");
    private static final List<String> DATE_CLASS_KEYWORDS =
            List.of("date", "datatime", "time", "nian", "ribbon", "riqi");

    private static final Pattern FULL_DATE = Pattern.compile("(\\d{4})\\s*[-./年]\\s*(\\d{1,2})\\s*[-./月]\\s*(\\d{1,2})\\s*日?");
    private static final Pattern MD = Pattern.compile("^\\s*(\\d{1,2})\\s*[-./月]\\s*(\\d{1,2})\\s*日?\\s*$");
    private static final Pattern YEAR = Pattern.compile("^\\s*(\\d{4})\\s*年?\\s*$");
    private static final Pattern MD_YEAR = Pattern.compile("(\\d{1,2})\\s*[-./月]\\s*(\\d{1,2})\\s*日?\\s*[,，]?\\s*(\\d{4})");
    private static final Pattern YM = Pattern.compile("^\\s*(\\d{4})\\s*[-./年]\\s*(\\d{1,2})\\s*月?\\s*$");
    private static final Pattern DAY = Pattern.compile("^\\s*(\\d{1,2})\\s*日?\\s*$");
    private static final Pattern TRAILING_ELLIPSIS =
            Pattern.compile("[\\s.．·]*[.．·]{2,}[\\s.．·…]*$|[\\s…]+$");
    private static final List<String> SUMMARY_MARKERS = List.of(
            "近日，", "近日,", "为进一步", "据悉，", "据悉,", "会议指出，", "会议认为，",
            "活动伊始，", "首先，", "随后，", "近日");

    private AnnouncementParser() {
    }

    /** 抓取/解析的中间结构（title 必填，其余可空）。 */
    public static class AnnouncementItem {
        public String title;
        public String date;
        public String url;
        public String imageUrl;
        public String collegeKey;
        public String source;

        public AnnouncementItem(String title, String date, String url) {
            this.title = title;
            this.date = date;
            this.url = url;
        }
    }

    public static String absolute(String baseUrl, String href) {
        String h = href == null ? "" : href.replace("../", "/");
        if (h.startsWith("http")) {
            return h;
        }
        String base = (baseUrl == null ? DEFAULT_BASE : baseUrl).replaceAll("/+$", "");
        return base + "/" + h.replaceAll("^/+", "");
    }

    /** 通知公告列表（只认 info/1011/ 链接，标题尾部 YYYY-MM-DD 拆成 date）。 */
    public static List<AnnouncementItem> parseAnnouncementList(String html, String baseUrl) {
        List<AnnouncementItem> items = new ArrayList<>();
        for (Element li : org.jsoup.Jsoup.parse(html).select("li")) {
            Element a = li.selectFirst("a");
            if (a == null) {
                continue;
            }
            String href = a.attr("href");
            if (!href.contains("info/1011/")) {
                continue;
            }
            String text = a.text().trim();
            Matcher m = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})$").matcher(text);
            String date = m.find() ? m.group(1) : null;
            String title = date != null ? text.substring(0, Math.max(0, text.length() - 10)) : text;
            items.add(new AnnouncementItem(title, date, absolute(baseUrl, href)));
        }
        return items;
    }

    /** 教务处首页 .function-icons 系统入口。 */
    public static List<AnnouncementItem> parseSystemEntries(String html, String baseUrl) {
        List<AnnouncementItem> items = new ArrayList<>();
        for (Element a : org.jsoup.Jsoup.parse(html).select(".function-icons a.icon-item")) {
            Element p = a.selectFirst("p");
            String href = a.attr("href");
            if (p == null || href.isEmpty()) {
                continue;
            }
            items.add(new AnnouncementItem(p.text().trim(), null, absolute(baseUrl, href)));
        }
        return items;
    }

    /** 通用新闻列表：教学动态/通知公告/高教信息/教学建设。 */
    public static List<AnnouncementItem> parseNewsList(String html, String baseUrl, String urlMarker) {
        List<AnnouncementItem> items = new ArrayList<>();
        for (Element a : org.jsoup.Jsoup.parse(html).select("a[href]")) {
            String href = a.attr("href");
            if (urlMarker != null && !href.contains(urlMarker)) {
                continue;
            }
            if (urlMarker != null && !href.startsWith("http") && !href.contains("info/")) {
                continue;
            }
            String text = a.text().trim();
            if (text.length() < 6 || text.equals("查看更多") || text.equals("更多") || text.equals("查看详情")) {
                continue;
            }
            String date = null;
            Matcher m = Pattern.compile("(\\d{2})(\\d{4})[-.](\\d{2})").matcher(text);
            if (m.lookingAt()) {
                date = String.format("%s-%s-%s", m.group(2), m.group(3), m.group(1));
                text = text.substring(m.end()).trim();
            } else {
                m = Pattern.compile("(\\d{2})-(\\d{2})(\\d{4})").matcher(text);
                if (m.lookingAt()) {
                    date = String.format("%s-%s-%s", m.group(3), m.group(1), m.group(2));
                    text = text.substring(m.end()).trim();
                } else {
                    m = Pattern.compile("(\\d{4}[-.]\\d{2}[-.]\\d{2})$").matcher(text);
                    if (m.find()) {
                        date = m.group(1);
                        text = text.substring(0, m.start()).trim();
                    } else {
                        m = Pattern.compile("(\\d{4}[-.]\\d{2}[-.]\\d{2})").matcher(text);
                        if (m.find()) {
                            date = m.group(1);
                            text = text.replace(m.group(0), "").trim();
                        }
                    }
                }
            }
            items.add(new AnnouncementItem(text, date, absolute(baseUrl, href)));
        }
        return items;
    }

    /** 详情页正文第一张 __local 图片（站点图标/菜单图不带该前缀，天然跳过）。 */
    public static String parseDetailFirstImage(String html, String baseUrl) {
        for (Element img : org.jsoup.Jsoup.parse(html).select("img")) {
            String src = img.attr("src");
            if (src.contains("__local")) {
                return absolute(baseUrl, src);
            }
        }
        return null;
    }

    /** 学院首页新闻列表：取 href 含 /info/ 的链接，标题按结构清洗、日期按节点组合。 */
    public static List<AnnouncementItem> parseCollegeNews(String html, String collegeKey, String baseUrl) {
        List<AnnouncementItem> items = new ArrayList<>();
        Map<String, AnnouncementItem> byUrl = new LinkedHashMap<>();
        for (Element a : org.jsoup.Jsoup.parse(html).select("a[href]")) {
            String href = a.attr("href");
            if (!href.contains("info/")) {
                continue;
            }
            String rawText = a.text().trim();
            if (rawText.isEmpty() || PLACEHOLDER_TEXTS.contains(rawText)) {
                continue;
            }
            boolean placeholder = PLACEHOLDER_TEXTS.stream().anyMatch(rawText::startsWith);
            if (placeholder) {
                continue;
            }
            String url = absolute(baseUrl, href);
            String date = extractDate(a, parentLi(a));

            AnnouncementItem existing = byUrl.get(url);
            if (existing != null) {
                if (date != null && existing.date == null) {
                    existing.date = date;
                }
                continue;
            }
            String title = titleFromStructure(a);
            if (title != null && !title.isEmpty()) {
                title = cleanTitle(title, false);
            } else {
                title = cleanTitle(stripTitleNoise(rawText), true);
            }
            if (title.isEmpty() || title.length() < 6) {
                continue;
            }
            AnnouncementItem item = new AnnouncementItem(title, date, url);
            item.collegeKey = collegeKey;
            byUrl.put(url, item);
            items.add(item);
        }
        return items;
    }

    // ==================== 内部：标题 ====================

    private static Element parentLi(Element a) {
        for (Element p : a.parents()) {
            if ("li".equals(p.tagName())) {
                return p;
            }
        }
        return null;
    }

    private static boolean isDateNode(Element node) {
        String cls = node.attr("class").toLowerCase();
        if (cls.isEmpty()) {
            return false;
        }
        return DATE_CLASS_KEYWORDS.stream().anyMatch(cls::contains);
    }

    private static String stripTitleNoise(String text) {
        String t = text == null ? "" : text.replace('\u3000', ' ');
        return TRAILING_ELLIPSIS.matcher(t).replaceAll("").trim();
    }

    private static boolean looksLikeSummary(String text) {
        if (text.length() > TITLE_MAX_LEN) {
            return true;
        }
        String stripped = text.stripLeading();
        return SUMMARY_MARKERS.stream().anyMatch(stripped::startsWith);
    }

    private static String titleFromStructure(Element a) {
        String attrTitle = stripTitleNoise(a.attr("title"));
        if (!attrTitle.isEmpty()) {
            return attrTitle;
        }
        for (String tag : new String[]{"h1", "h2", "h3", "h4", "strong", "b", "em"}) {
            Element node = a.selectFirst(tag);
            if (node != null) {
                String text = stripTitleNoise(node.text().trim());
                if (!text.isEmpty()) {
                    return text;
                }
            }
        }
        for (Element node : a.select("p, div, span")) {
            if (isDateNode(node)) {
                continue;
            }
            String raw = node.text().trim();
            if (extractFullDate(node.text()) != null && raw.length() <= 12) {
                continue;
            }
            String text = stripTitleNoise(node.text().trim());
            if (!text.isEmpty() && !looksLikeSummary(text)) {
                return text;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Element child : a.children()) {
            if (isDateNode(child) || "p".equals(child.tagName())) {
                continue;
            }
            sb.append(child.text().trim());
        }
        String direct = a.ownText().trim();
        String text = stripTitleNoise((direct + " " + sb).trim());
        return text.isEmpty() ? null : text;
    }

    private static String cleanTitle(String raw, boolean allowMarkerCut) {
        String text = stripTitleNoise(raw);
        if (text.isEmpty()) {
            return "";
        }
        if (allowMarkerCut) {
            int cut = text.length();
            for (String marker : SUMMARY_MARKERS) {
                int idx = text.indexOf(marker);
                if (idx >= 8 && idx < cut) {
                    cut = idx;
                }
            }
            if (cut < text.length()) {
                text = stripTitleNoise(text.substring(0, cut));
                if (text.isEmpty()) {
                    text = stripTitleNoise(raw);
                }
            }
        }
        if (text.isEmpty()) {
            return "";
        }
        if (text.length() <= TITLE_MAX_LEN) {
            return text;
        }
        Matcher m = Pattern.compile("[。！？；!?;]").matcher(text);
        if (m.find() && m.start() >= 6) {
            return stripTitleNoise(text.substring(0, m.start()));
        }
        return text.substring(0, TITLE_MAX_LEN - 1).stripTrailing() + "…";
    }

    // ==================== 内部：日期 ====================

    private static String normDate(String year, String month, String day) {
        int y;
        int m;
        int d;
        try {
            y = Integer.parseInt(year);
            m = Integer.parseInt(month);
            d = Integer.parseInt(day);
        } catch (NumberFormatException e) {
            return null;
        }
        if (m < 1 || m > 12 || d < 1 || d > 31) {
            return null;
        }
        if (y < 2000 || y > 2100) {
            return null;
        }
        return String.format("%04d-%02d-%02d", y, m, d);
    }

    private static String extractFullDate(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Matcher m = FULL_DATE.matcher(text);
        return m.find() ? normDate(m.group(1), m.group(2), m.group(3)) : null;
    }

    private static String extractDate(Element a, Element li) {
        for (Element node : a.getAllElements()) {
            String text = node.text().trim();
            if (text.isEmpty()) {
                continue;
            }
            if (node == a || isDateNode(node)) {
                String date = extractFullDate(text);
                if (date != null) {
                    return date;
                }
            }
        }
        String self = extractFullDate(a.text());
        if (self != null) {
            return self;
        }
        Element scope = li != null ? li : a.parent();
        if (scope == null) {
            return null;
        }
        for (Element node : scope.getAllElements()) {
            if (node == a || node == scope || a.parents().contains(node)) {
                continue;
            }
            String date = extractFullDate(node.text());
            if (date != null) {
                return date;
            }
        }
        String combined = scope.text().trim();
        String date = extractFullDate(combined);
        if (date != null) {
            return date;
        }
        Matcher mdy = MD_YEAR.matcher(combined);
        if (mdy.find()) {
            return normDate(mdy.group(3), mdy.group(1), mdy.group(2));
        }
        String ymPart = null;
        String ymMonth = null;
        String dayPart = null;
        for (Element node : scope.select("span, div, p, em, i")) {
            if (node == a || a.parents().contains(node)) {
                continue;
            }
            String raw = node.text().trim();
            if (raw.isEmpty() || raw.length() > 24) {
                continue;
            }
            Matcher ym = YM.matcher(raw);
            if (ym.matches()) {
                if (ymPart == null) {
                    ymPart = ym.group(1);
                    ymMonth = ym.group(2);
                }
                continue;
            }
            Matcher dm = DAY.matcher(raw);
            if (dm.matches() && dayPart == null) {
                dayPart = dm.group(1);
            }
        }
        if (ymPart != null && dayPart != null) {
            return normDate(ymPart, ymMonth, dayPart);
        }
        String mdPart = null;
        String mdMonth = null;
        String yearPart = null;
        for (Element node : scope.select("h1, h2, h3, span, div, p")) {
            if (node == a || a.parents().contains(node)) {
                continue;
            }
            String text = node.text().trim();
            if (text.isEmpty() || text.length() > 12) {
                continue;
            }
            if (mdPart == null) {
                Matcher md = MD.matcher(text);
                if (md.matches()) {
                    mdPart = md.group(1);
                    mdMonth = md.group(2);
                    continue;
                }
            }
            if (mdPart != null && yearPart == null) {
                Matcher y = YEAR.matcher(text);
                if (y.matches()) {
                    yearPart = y.group(1);
                    break;
                }
            }
        }
        if (mdPart != null && yearPart != null) {
            return normDate(yearPart, mdPart, mdMonth);
        }
        return null;
    }

    /** 供解析器外部读取全部元素的便捷入口（避免调用方直接依赖 jsoup Elements）。 */
    public static Elements selectAll(String html, String cssQuery) {
        return org.jsoup.Jsoup.parse(html).select(cssQuery);
    }
}
