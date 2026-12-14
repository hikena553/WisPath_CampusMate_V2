package com.mian02.campus.module.plan.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 外部学习平台接入目录（复刻 Python app/services/platform_catalog.py）：
 * 平台识别、网址归一化、指标/分类字典。
 */
public final class PlatformCatalog {

    public static final Map<String, String> METRIC_LABELS = new LinkedHashMap<>();
    public static final Map<String, String> CATEGORY_LABELS = new LinkedHashMap<>();

    static {
        METRIC_LABELS.put("minutes", "分钟");
        METRIC_LABELS.put("count", "题数/数量");
        METRIC_LABELS.put("score", "得分");
        METRIC_LABELS.put("progress", "进度");
        METRIC_LABELS.put("times", "次数");

        CATEGORY_LABELS.put("mooc", "慕课");
        CATEGORY_LABELS.put("coding", "算法");
        CATEGORY_LABELS.put("english", "英语");
        CATEGORY_LABELS.put("exam", "考试");
        CATEGORY_LABELS.put("task", "待办");
        CATEGORY_LABELS.put("other", "综合");
    }

    public static final class Spec {
        public final String key;
        public final String name;
        public final String category;
        public final List<String> domains;
        public final String deepLink;
        public final List<String> metrics;
        public final String dataMode;
        public final String description;

        Spec(String key, String name, String category, List<String> domains, String deepLink,
             List<String> metrics, String dataMode, String description) {
            this.key = key;
            this.name = name;
            this.category = category;
            this.domains = List.copyOf(domains);
            this.deepLink = deepLink;
            this.metrics = List.copyOf(metrics);
            this.dataMode = dataMode;
            this.description = description;
        }
    }

    public static final List<Spec> PLATFORM_SPECS = List.of(
            new Spec("icourse163", "中国大学MOOC", "mooc", List.of("icourse163.org"),
                    "https://www.icourse163.org/", List.of("minutes", "progress", "score"), "manual",
                    "慕课学习：时长、课程进度、测验成绩"),
            new Spec("xuetangx", "学堂在线", "mooc", List.of("xuetangx.com"),
                    "https://www.xuetangx.com/", List.of("minutes", "progress", "score"), "manual",
                    "慕课学习：时长、章节进度、考试成绩"),
            new Spec("netease_open", "网易公开课", "mooc", List.of("open.163.com"),
                    "https://open.163.com/", List.of("minutes", "count"), "manual",
                    "公开课：观看时长、课程数"),
            new Spec("coursera", "Coursera", "mooc", List.of("coursera.org"),
                    "https://www.coursera.org/", List.of("minutes", "progress", "score"), "manual",
                    "在线课程：时长、进度、作业得分"),
            new Spec("edx", "edX", "mooc", List.of("edx.org"),
                    "https://www.edx.org/", List.of("minutes", "progress", "score"), "manual",
                    "在线课程：时长、进度、测验成绩"),
            new Spec("leetcode", "力扣 LeetCode", "coding", List.of("leetcode.cn", "leetcode.com"),
                    "https://leetcode.cn/problemset/", List.of("count", "minutes"), "manual",
                    "刷题记录：通过题数、投入分钟"),
            new Spec("luogu", "洛谷", "coding", List.of("luogu.com.cn"),
                    "https://www.luogu.com.cn/problem/list", List.of("count", "minutes"), "manual",
                    "算法题：通过题数、投入分钟"),
            new Spec("nowcoder", "牛客网", "coding", List.of("nowcoder.com"),
                    "https://www.nowcoder.com/", List.of("count", "minutes", "score"), "manual",
                    "笔试题/面经：题数、时长、测评得分"),
            new Spec("codeforces", "Codeforces", "coding", List.of("codeforces.com"),
                    "https://codeforces.com/problemset", List.of("count", "minutes", "score"), "manual",
                    "算法竞赛：过题数、比赛得分"),
            new Spec("shanbay", "扇贝", "english", List.of("shanbay.com"),
                    "https://www.shanbay.com/", List.of("count", "minutes", "score"), "manual",
                    "单词/听力：词数、分钟、正确率"),
            new Spec("baicizhan", "百词斩", "english", List.of("baicizhan.com"),
                    "https://www.baicizhan.com/", List.of("count", "minutes"), "manual",
                    "单词打卡：词数、分钟"),
            new Spec("maimemo", "墨墨背单词", "english", List.of("maimemo.com"),
                    "https://www.maimemo.com/", List.of("count", "minutes"), "manual",
                    "单词记忆：复习词数、分钟"),
            new Spec("liulishuo", "流利说", "english", List.of("liulishuo.com"),
                    "https://www.liulishuo.com/", List.of("minutes", "score"), "manual",
                    "口语练习：分钟、评测得分"),
            new Spec("fenbi", "粉笔", "exam", List.of("fenbi.com"),
                    "https://www.fenbi.com/", List.of("count", "score", "minutes"), "manual",
                    "刷题/模考：题数、得分、时长"),
            new Spec("cet", "四六级考试网", "exam", List.of("cet.neea.edu.cn", "neea.edu.cn"),
                    "https://cet.neea.edu.cn/", List.of("score", "count", "minutes"), "manual",
                    "四六级：模考得分、套题数"),
            new Spec("kaoyan", "考研帮", "exam", List.of("kaoyan.com"),
                    "https://www.kaoyan.com/", List.of("minutes", "count", "score"), "manual",
                    "考研复习：时长、题数、模考分"),
            new Spec("chaoxing", "学习通", "mooc", List.of("chaoxing.com"),
                    "https://www.chaoxing.com/", List.of("minutes", "progress", "score"), "manual",
                    "课程学习：时长、章节进度、测验分"),
            new Spec("zhihuishu", "智慧树", "mooc", List.of("zhihuishu.com"),
                    "https://www.zhihuishu.com/", List.of("minutes", "progress", "score"), "manual",
                    "共享课：时长、进度、考试分"),
            new Spec("bilibili", "哔哩哔哩", "other", List.of("bilibili.com", "b23.tv"),
                    "https://www.bilibili.com/", List.of("minutes", "count"), "manual",
                    "视频学习：观看分钟、课程数"),
            new Spec("study163", "网易云课堂", "mooc", List.of("study.163.com"),
                    "https://study.163.com/", List.of("minutes", "progress", "score"), "manual",
                    "技能课程：时长、进度、作业分"),
            new Spec("weread", "微信读书", "other", List.of("weread.qq.com"),
                    "https://weread.qq.com/", List.of("minutes", "count"), "manual",
                    "阅读：阅读分钟、章节/书籍数"),
            new Spec("todoist", "Todoist", "task", List.of("todoist.com"),
                    "https://todoist.com/", List.of("count", "minutes", "times"), "manual",
                    "待办执行：完成数、投入分钟、次数"),
            new Spec("dida365", "滴答清单", "task", List.of("dida365.com"),
                    "https://dida365.com/", List.of("count", "minutes", "times"), "manual",
                    "待办执行：完成数、投入分钟、次数"),
            new Spec("forest", "Forest", "task", List.of("forestapp.cc"),
                    "https://www.forestapp.cc/", List.of("minutes", "times"), "manual",
                    "专注森林：专注分钟、次数")
    );

    private PlatformCatalog() {
    }

    public static String normalizeHost(String host) {
        String h = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
        while (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (h.startsWith("www.")) {
            h = h.substring(4);
        }
        return h;
    }

    public record UrlCheck(String normalized, String host, String error) {
    }

    /** 校验并归一化粘贴的网址：只接受 http/https，禁止账号密码，host 去 www./尾点/小写。 */
    public static UrlCheck normalizeUrl(String raw) {
        String text = raw == null ? "" : raw.strip();
        if (text.isEmpty()) {
            return new UrlCheck(null, null, "请输入平台网址");
        }
        if (text.contains(" ") || text.contains("\n")) {
            return new UrlCheck(null, null, "网址不能包含空格");
        }
        String scheme = null;
        int colon = text.indexOf(':');
        if (colon > 0) {
            String candidate = text.substring(0, colon);
            if (candidate.matches("[A-Za-z][A-Za-z0-9+.-]*")) {
                scheme = candidate.toLowerCase(Locale.ROOT);
            }
        }
        if (scheme == null || (!scheme.equals("http") && !scheme.equals("https"))) {
            return new UrlCheck(null, null, "只支持 http/https 网址");
        }
        String rest = text.substring(colon + 1);
        String netloc = "";
        if (rest.startsWith("//")) {
            rest = rest.substring(2);
            int end = rest.length();
            for (char stop : new char[]{'/', '?', '#'}) {
                int idx = rest.indexOf(stop);
                if (idx >= 0 && idx < end) {
                    end = idx;
                }
            }
            netloc = rest.substring(0, end);
            rest = rest.substring(end);
        }
        String pathQuery = rest;
        String path;
        String query = null;
        int hash = pathQuery.indexOf('#');
        if (hash >= 0) {
            pathQuery = pathQuery.substring(0, hash);
        }
        int q = pathQuery.indexOf('?');
        if (q >= 0) {
            path = pathQuery.substring(0, q);
            query = pathQuery.substring(q + 1);
        } else {
            path = pathQuery;
        }
        if (path.isEmpty()) {
            path = "/";
        }

        String userinfo = null;
        String hostport = netloc;
        int at = netloc.lastIndexOf('@');
        if (at >= 0) {
            userinfo = netloc.substring(0, at);
            hostport = netloc.substring(at + 1);
        }
        if (userinfo != null && !userinfo.isEmpty()) {
            String username = userinfo;
            String password = null;
            int pc = userinfo.indexOf(':');
            if (pc >= 0) {
                username = userinfo.substring(0, pc);
                password = userinfo.substring(pc + 1);
            }
            if (!username.isEmpty() || (password != null && !password.isEmpty())) {
                return new UrlCheck(null, null, "网址不能包含账号密码");
            }
        }

        String host;
        String portStr = null;
        if (hostport.startsWith("[")) {
            int close = hostport.indexOf(']');
            if (close < 0) {
                return new UrlCheck(null, null, "网址缺少域名");
            }
            host = hostport.substring(1, close);
            String after = hostport.substring(close + 1);
            if (after.startsWith(":")) {
                portStr = after.substring(1);
            }
        } else {
            int lastColon = hostport.lastIndexOf(':');
            if (lastColon >= 0) {
                host = hostport.substring(0, lastColon);
                portStr = hostport.substring(lastColon + 1);
            } else {
                host = hostport;
            }
        }
        if (host == null || host.isEmpty()) {
            return new UrlCheck(null, null, "网址缺少域名");
        }
        host = normalizeHost(host);
        if (host.isEmpty()) {
            return new UrlCheck(null, null, "网址缺少域名");
        }
        if (!host.contains(".")) {
            return new UrlCheck(null, null, "域名格式不正确");
        }
        Integer port = null;
        if (portStr != null && !portStr.isEmpty()) {
            if (!portStr.matches("[0-9]+")) {
                return new UrlCheck(null, null, "端口不合法");
            }
            try {
                long p = Long.parseLong(portStr);
                if (p < 0 || p > 65535) {
                    return new UrlCheck(null, null, "端口不合法");
                }
                port = (int) p;
            } catch (NumberFormatException e) {
                return new UrlCheck(null, null, "端口不合法");
            }
        }
        StringBuilder normalized = new StringBuilder();
        normalized.append(scheme).append("://").append(host);
        if (port != null && port != 0) {
            normalized.append(':').append(port);
        }
        normalized.append(path);
        if (query != null && !query.isEmpty()) {
            normalized.append('?').append(query);
        }
        return new UrlCheck(normalized.toString(), host, null);
    }

    public static boolean hostMatches(String host, String domain) {
        String h = normalizeHost(host);
        String d = normalizeHost(domain);
        if (h.isEmpty() || d.isEmpty()) {
            return false;
        }
        return h.equals(d) || h.endsWith("." + d);
    }

    public static Spec matchSpec(String host) {
        for (Spec spec : PLATFORM_SPECS) {
            for (String d : spec.domains) {
                if (hostMatches(host, d)) {
                    return spec;
                }
            }
        }
        return null;
    }

    public static List<String> specMetrics(Spec spec) {
        if (spec == null) {
            return new ArrayList<>(List.of("minutes"));
        }
        List<String> raw = spec.metrics == null || spec.metrics.isEmpty() ? List.of("minutes") : spec.metrics;
        List<String> out = new ArrayList<>();
        for (String m : raw) {
            if (METRIC_LABELS.containsKey(m)) {
                out.add(m);
            }
        }
        return out;
    }

    public static List<String> parseMetrics(String raw) {
        List<String> out = new ArrayList<>();
        if (raw != null) {
            for (String part : raw.split(",", -1)) {
                String m = part.trim();
                if (!m.isEmpty() && METRIC_LABELS.containsKey(m)) {
                    out.add(m);
                }
            }
        }
        if (out.isEmpty()) {
            out.add("minutes");
        }
        return out;
    }

    public static Map<String, Object> specOut(Spec spec) {
        List<String> metrics = specMetrics(spec);
        List<String> labels = new ArrayList<>();
        for (String m : metrics) {
            labels.add(METRIC_LABELS.get(m));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", spec.key);
        m.put("name", spec.name);
        m.put("category", spec.category);
        m.put("category_label", CATEGORY_LABELS.getOrDefault(spec.category, "综合"));
        m.put("domains", new ArrayList<>(spec.domains));
        m.put("deep_link", spec.deepLink);
        m.put("metrics", metrics);
        m.put("metric_labels", labels);
        m.put("data_mode", spec.dataMode == null ? "manual" : spec.dataMode);
        m.put("description", spec.description);
        return m;
    }
}
