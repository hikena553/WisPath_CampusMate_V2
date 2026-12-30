package com.mian02.campus.module.career.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.career.entity.JobPlatform;
import com.mian02.campus.module.career.mapper.JobPlatformMapper;
import com.mian02.campus.module.content.entity.ExternalFeedItem;
import com.mian02.campus.module.content.mapper.ExternalFeedItemMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 就业每日热榜聚合服务：
 * - 数据源：系统内已审核招考/兼职资讯 + 各内置平台精选岗位目录（is_curated=true 标记，参与每日轮换热度排序）。
 * - 排序：热度分 = 基础热度 + 精选/推荐加权 + 新鲜度加权 + 当日种子哈希抖动（按北京时间日期每日轮换，日内稳定）+ 搜索词相关度加成。
 * - 岗位字段：统一抽取 company / city / salary / tags / platform_id，方便前端在热榜与弹窗中直接展示并选简历投递（不跳转外部平台）。
 */
@Service
@RequiredArgsConstructor
public class CareerHotRankService {

    private static final ZoneId CST = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final Pattern SALARY_PATTERN = Pattern.compile(
            "(\\d+(?:\\.\\d+)?\\s*[-~～–—至]\\s*\\d+(?:\\.\\d+)?\\s*[kK千元](?:\\s*/\\s*(?:月|天|日|小时|时))?|\\d+\\s*[kK](?:\\s*·\\s*\\d+\\s*[kK])?)");
    private static final List<String> KNOWN_CITIES = List.of(
            "北京", "上海", "广州", "深圳", "成都", "杭州", "重庆", "武汉", "西安", "南京", "苏州", "天津",
            "长沙", "济南", "郑州", "合肥", "青岛", "大连", "厦门", "福州", "哈尔滨", "石家庄", "呼和浩特",
            "乌鲁木齐", "沈阳", "宁波", "无锡", "佛山", "东莞", "珠海", "绵阳", "贵阳", "昆明", "南昌", "南宁");
    private static final List<String> TAG_TOKENS = List.of(
            "Java", "Python", "Vue", "React", "Node.js", "Android", "iOS", "Unity3D", "cocos2d-x", "C++", "Go",
            "前端", "后端", "小程序", "算法", "大数据", "数据分析", "测试", "运维", "云计算", "嵌入式",
            "UI", "设计", "剪辑", "文案", "运营", "远程", "兼职", "外包", "接单", "实习", "校招",
            "国企", "央企", "事业单位", "公务员", "选调", "银行", "事业编制", "应届");

    private static final Set<String> VALID_TYPES = Set.of("all", "career", "gig");

    private final JobPlatformMapper platformMapper;
    private final ExternalFeedItemMapper itemMapper;
    private final ObjectMapper objectMapper;

    private record Seed(String key, String type, String title, String company, String city, String salary,
                        List<String> tags, String summary, int platformId, String sourceName, String link,
                        int baseHeat, int hoursAgo, boolean highlight) {
    }

    public Map<String, Object> listHotRank(String typeParam, String qParam, Integer platformId, int limit) {
        String type = typeParam == null || typeParam.isBlank() ? "all" : typeParam.strip();
        if (!VALID_TYPES.contains(type)) {
            throw BizException.unprocessable("type 仅支持 all / career / gig");
        }
        String kw = qParam == null ? "" : qParam.strip();
        if (kw.length() > 60) {
            throw BizException.unprocessable("q 不能超过 60 字");
        }
        int size = Math.max(1, Math.min(limit <= 0 ? 30 : limit, 100));

        List<JobPlatform> platforms = platformMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<JobPlatform>()
                        .eq(JobPlatform::getEnabled, true)
                        .orderByAsc(JobPlatform::getSortOrder).orderByAsc(JobPlatform::getId));
        Map<Integer, JobPlatform> platformMap = new HashMap<>();
        for (JobPlatform p : platforms) {
            platformMap.put(p.getId(), p);
        }

        String dateStr = LocalDate.now(CST).format(DATE_FMT);
        LocalDateTime nowCst = LocalDateTime.now(CST).withNano(0);

        List<Map<String, Object>> pool = new ArrayList<>();
        Set<String> titles = new LinkedHashSet<>();
        for (Seed s : SEEDS) {
            Map<String, Object> row = fromSeed(s, dateStr, nowCst, platformMap, platforms);
            pool.add(row);
            titles.add(normalizeTitle(s.title()));
        }

        // 已审核的真实资讯条目追加在后，按标题去重，热度略低于精选热岗
        for (String st : List.of("career", "gig")) {
            QueryWrapper<ExternalFeedItem> qw = new QueryWrapper<>();
            qw.eq("review_status", "approved").eq("source_type", st)
                    .orderByDesc("is_highlight").orderByDesc("published_at").orderByDesc("id").last("LIMIT 60");
            for (ExternalFeedItem it : itemMapper.selectList(qw)) {
                if (!titles.add(normalizeTitle(it.getTitle()))) {
                    continue;
                }
                pool.add(fromFeedItem(it, dateStr, nowCst, platformMap, platforms));
            }
        }

        // 计数（不受 q / platform_id 影响，供前端平台筛选胶囊与类型页签显示真实数量）
        Map<String, Integer> typeCounts = new LinkedHashMap<>();
        typeCounts.put("career", 0);
        typeCounts.put("gig", 0);
        Map<String, Map<String, Integer>> platformCountsByType = new HashMap<>();
        for (Map<String, Object> row : pool) {
            String t = str(row.get("source_type"));
            typeCounts.merge(t, 1, Integer::sum);
            String pid = str(row.get("platform_id"));
            if (!pid.isEmpty()) {
                Map<String, Integer> sub = platformCountsByType.computeIfAbsent(t, k -> new LinkedHashMap<>());
                sub.merge(pid, 1, Integer::sum);
            }
        }

        String kwLower = kw.toLowerCase(Locale.ROOT);
        List<Map<String, Object>> filtered = new ArrayList<>();
        for (Map<String, Object> row : pool) {
            if (!type.equals("all") && !type.equals(row.get("source_type"))) {
                continue;
            }
            if (platformId != null && platformId > 0) {
                Object rowPid = row.get("platform_id");
                if (rowPid == null || ((Number) rowPid).intValue() != platformId) {
                    continue;
                }
            }
            int bonus = 0;
            if (!kwLower.isEmpty()) {
                bonus = keywordBonus(row, kwLower);
                if (bonus <= 0) {
                    continue;
                }
            }
            int baseScore = ((Number) row.get("base_heat")).intValue();
            int score = baseScore + bonus;
            row.remove("base_heat");
            row.put("hot_score", score);
            filtered.add(row);
        }

        filtered.sort((a, b) -> {
            int cmp = Integer.compare(((Number) b.get("hot_score")).intValue(), ((Number) a.get("hot_score")).intValue());
            if (cmp != 0) return cmp;
            return Integer.compare(((Number) a.get("id")).intValue(), ((Number) b.get("id")).intValue());
        });

        int totalAvailable = filtered.size();
        List<Map<String, Object>> items = filtered.size() > size ? new ArrayList<>(filtered.subList(0, size)) : filtered;
        for (int i = 0; i < items.size(); i++) {
            Map<String, Object> m = items.get(i);
            int rank = i + 1;
            m.put("rank", rank);
            String badge = rank == 1 ? "爆" : (rank <= 3 ? "热" : (Boolean.TRUE.equals(m.get("is_highlight")) ? "荐" : "新"));
            m.put("hot_badge", badge);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", dateStr);
        out.put("type", type);
        out.put("q", kw);
        out.put("total", items.size());
        out.put("total_available", totalAvailable);
        out.put("type_counts", typeCounts);
        out.put("platform_counts", platformCountsByType);
        out.put("keywords", extractKeywords(pool, type, kwLower));
        out.put("items", items);
        return out;
    }

    // ==================== 行转换与热度计算 ====================

    private Map<String, Object> fromSeed(Seed s, String dateStr, LocalDateTime nowCst,
                                         Map<Integer, JobPlatform> platformMap, List<JobPlatform> platforms) {
        Map<String, Object> m = new LinkedHashMap<>();
        int seq = Integer.parseInt(s.key().substring(1));
        m.put("id", -(s.type().equals("career") ? 10000 : 20000) - seq);
        m.put("job_key", "hot-" + s.type() + "-" + s.key());
        m.put("notice_id", null);
        m.put("source_type", s.type());
        m.put("title", s.title());
        m.put("company", s.company());
        m.put("city", s.city());
        m.put("salary", s.salary());
        m.put("tags", new ArrayList<>(s.tags()));
        m.put("summary", s.summary());
        m.put("link", s.link());
        m.put("source_name", s.sourceName());
        int pid = resolvePlatformId(s.platformId(), s.sourceName(), platformMap, platforms);
        m.put("platform_id", pid);
        JobPlatform p = platformMap.get(pid);
        m.put("platform_name", p != null ? p.getName() : s.sourceName());
        m.put("is_highlight", s.highlight());
        m.put("is_curated", true);
        LocalDateTime pub = nowCst.minusHours(s.hoursAgo());
        m.put("published_at", pub.format(ISO));
        m.put("time_label", pub.toLocalDate().equals(LocalDate.now(CST))
                ? "今天 " + String.format("%02d:%02d", pub.getHour(), pub.getMinute())
                : pub.format(DateTimeFormatter.ofPattern("MM-dd HH:mm")));
        m.put("base_heat", s.baseHeat() + freshnessBonus(s.hoursAgo()) + dailyJitter(dateStr + "|" + s.key()));
        return m;
    }

    private Map<String, Object> fromFeedItem(ExternalFeedItem it, String dateStr, LocalDateTime nowCst,
                                             Map<Integer, JobPlatform> platformMap, List<JobPlatform> platforms) {
        String title = str(it.getTitle());
        String summary = str(it.getSummary());
        String link = str(it.getLink());
        String text = title + " " + summary;

        String city = extractFirst(text, KNOWN_CITIES);
        if (city.isEmpty() && "gig".equals(it.getSourceType())) {
            city = "远程 / 线上";
        }
        String salary = extractSalary(text, it.getMeta());
        List<String> tags = extractTags(text);

        JobPlatform matched = matchPlatform(link, it.getSourceName(), platforms);
        Integer pid = matched != null ? matched.getId() : ("gig".equals(it.getSourceType()) ? 16 : 11);
        String pname = matched != null ? matched.getName() : defaultPlatformName(pid);

        int hoursAgo = 48;
        LocalDateTime pub = it.getPublishedAt() != null ? it.getPublishedAt() : nowCst.minusHours(36);
        // external_feed_items 为 UTC 时间，转北京时间展示
        LocalDateTime pubCst = it.getPublishedAt() != null ? it.getPublishedAt().plusHours(8) : pub;
        if (it.getPublishedAt() != null) {
            hoursAgo = (int) Math.max(0, java.time.Duration.between(it.getPublishedAt(), LocalDateTime.now(java.time.ZoneOffset.UTC)).toHours());
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", it.getId());
        m.put("job_key", "notice-" + it.getId());
        m.put("notice_id", it.getId());
        m.put("source_type", it.getSourceType());
        m.put("title", title);
        m.put("company", summary.length() > 0 ? pname : pname);
        m.put("city", city);
        m.put("salary", salary);
        m.put("tags", tags);
        m.put("summary", summary.isEmpty() ? defaultSummary(it.getSourceType(), title, pname) : summary);
        m.put("link", link);
        m.put("source_name", str(it.getSourceName()));
        m.put("platform_id", pid);
        m.put("platform_name", pname);
        m.put("is_highlight", Boolean.TRUE.equals(it.getIsHighlight()));
        m.put("is_curated", false);
        m.put("published_at", pubCst.format(ISO));
        m.put("time_label", it.getPublishedAt() == null ? "近期收录" : (pubCst.toLocalDate().toString().equals(dateStr) ? "今天 " + pubCst.format(DateTimeFormatter.ofPattern("HH:mm")) : pubCst.toLocalDate().toString()));
        int base = 540 + (Boolean.TRUE.equals(it.getIsHighlight()) ? 120 : 0);
        m.put("base_heat", base + freshnessBonus(hoursAgo) + dailyJitter(dateStr + "|notice|" + it.getId()));
        return m;
    }

    private static String defaultSummary(String type, String title, String pname) {
        return "gig".equals(type)
                ? "来自「" + pname + "」的兼职/外包信息聚合：「" + title + "」，可在本弹窗中选择简历投递并记录接单。"
                : "来自「" + pname + "」的招聘/招考资讯聚合：「" + title + "」，可在弹窗中选择简历直接投递。";
    }

    private static int freshnessBonus(int hoursAgo) {
        if (hoursAgo <= 24) return 50;
        if (hoursAgo <= 72) return 28;
        return 10;
    }

    private static int keywordBonus(Map<String, Object> row, String kwLower) {
        int total = 0;
        String title = str(row.get("title")).toLowerCase(Locale.ROOT);
        if (title.contains(kwLower)) total += 140;
        for (String w : kwLower.split("\\s+")) {
            if (w.isEmpty()) continue;
            boolean hit = title.contains(w)
                    || str(row.get("company")).toLowerCase(Locale.ROOT).contains(w)
                    || str(row.get("city")).toLowerCase(Locale.ROOT).contains(w)
                    || str(row.get("summary")).toLowerCase(Locale.ROOT).contains(w)
                    || tagsText(row).toLowerCase(Locale.ROOT).contains(w)
                    || str(row.get("source_name")).toLowerCase(Locale.ROOT).contains(w)
                    || str(row.get("platform_name")).toLowerCase(Locale.ROOT).contains(w);
            if (hit) total += 100;
        }
        return total;
    }

    @SuppressWarnings("unchecked")
    private static String tagsText(Map<String, Object> row) {
        Object tags = row.get("tags");
        if (tags instanceof List<?> l) {
            StringBuilder sb = new StringBuilder();
            for (Object o : l) sb.append(o).append(' ');
            return sb.toString();
        }
        return "";
    }

    private static int dailyJitter(String seed) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(seed.getBytes(StandardCharsets.UTF_8));
            int v = ((digest[0] & 0xff) << 8) | (digest[1] & 0xff);
            return v % 70;
        } catch (Exception e) {
            return Math.abs(seed.hashCode() % 70);
        }
    }

    private static List<String> extractKeywords(List<Map<String, Object>> pool, String type, String kwLower) {
        Map<String, Integer> freq = new LinkedHashMap<>();
        for (Map<String, Object> row : pool) {
            if (!type.equals("all") && !type.equals(row.get("source_type"))) continue;
            Object tags = row.get("tags");
            if (tags instanceof List<?> l) {
                for (Object t : l) {
                    String s = String.valueOf(t).strip();
                    if (s.length() >= 2 && !List.of("兼职", "接单", "应届", "校招").contains(s)) {
                        freq.merge(s, 1, Integer::sum);
                    }
                }
            }
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(freq.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : sorted) {
            if (!kwLower.isEmpty() && e.getKey().toLowerCase(Locale.ROOT).equals(kwLower)) continue;
            out.add(e.getKey());
            if (out.size() >= 8) break;
        }
        return out;
    }

    // ==================== 文本解析辅助 ====================

    private static String normalizeTitle(String title) {
        return str(title).toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).strip();
    }

    private static String extractFirst(String text, List<String> dict) {
        for (String k : dict) {
            if (text.contains(k)) return k;
        }
        return "";
    }

    private static List<String> extractTags(String text) {
        List<String> out = new ArrayList<>();
        for (String t : TAG_TOKENS) {
            if (out.size() >= 4) break;
            if (text.toLowerCase(Locale.ROOT).contains(t.toLowerCase(Locale.ROOT)) && !out.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }

    private static String extractSalary(String text, String metaJson) {
        if (metaJson != null && !metaJson.isBlank()) {
            try {
                Map<String, Object> m = new ObjectMapper().readValue(metaJson, new TypeReference<>() {
                });
                for (String k : List.of("salary", "price", "budget", "pay")) {
                    Object v = m.get(k);
                    if (v != null && !str(v).isEmpty() && !"null".equals(str(v))) {
                        return str(v).length() <= 30 ? str(v) : str(v).substring(0, 30);
                    }
                }
            } catch (Exception ignored) {
                // ignore malformed meta
            }
        }
        Matcher m = SALARY_PATTERN.matcher(text);
        return m.find() ? m.group(1).replaceAll("\\s+", "") : "";
    }

    private JobPlatform matchPlatform(String link, String sourceName, List<JobPlatform> platforms) {
        String l = link.toLowerCase(Locale.ROOT);
        for (JobPlatform p : platforms) {
            try {
                if (p.getDomains() == null) continue;
                List<String> doms = objectMapper.readValue(p.getDomains(), new TypeReference<List<String>>() {
                });
                for (String d : doms) {
                    if (d != null && !d.isBlank() && l.contains(d.toLowerCase(Locale.ROOT))) {
                        return p;
                    }
                }
            } catch (Exception ignored) {
                // skip malformed domains json
            }
        }
        String sn = sourceName == null ? "" : sourceName;
        for (JobPlatform p : platforms) {
            if (sn.contains(p.getName())) return p;
        }
        return null;
    }

    private static int resolvePlatformId(int candidate, String sourceName, Map<Integer, JobPlatform> platformMap, List<JobPlatform> platforms) {
        String name = sourceName.split(" · ")[0].trim();
        JobPlatform direct = platformMap.get(candidate);
        if (direct != null && direct.getName() != null && direct.getName().contains(name)) {
            return direct.getId();
        }
        for (JobPlatform p : platforms) {
            if (p.getName() != null && (p.getName().equals(name) || p.getName().contains(name) || name.contains(p.getName()))) {
                return p.getId();
            }
        }
        return direct != null ? direct.getId() : candidate;
    }

    private static String defaultPlatformName(int pid) {
        for (Seed s : SEEDS) {
            if (s.platformId() == pid) return s.sourceName().split(" · ")[0];
        }
        return "内置就业平台";
    }

    private static Seed s(String key, String type, String title, String company, String city, String salary,
                          String tags, String summary, int platformId, String sourceName, String link,
                          int baseHeat, int hoursAgo, boolean highlight) {
        return new Seed(key, type, title, company, city, salary, List.of(tags.split(",")), summary, platformId,
                sourceName, link, baseHeat, hoursAgo, highlight);
    }

    private static final List<Seed> SEEDS = List.of(
            // ========== 招考公告 · 每日热榜（career） ==========
            s("c1", "career", "国家电网 2027 届第一批高校毕业生招聘公告", "国家电网有限公司", "北京", "央企正式工 · 六险二金", "央企,校招,电气,公告", "第一批统一校园招聘启动，电工类、计算机类、通信类、财会类专业可报，统一网申与笔试。", 11, "国聘网 · 央国企校招精选", "https://www.iguopin.com/", 986, 2, true),
            s("c2", "career", "中国移动 2027 校园招聘 · 大数据与云计算开发岗", "中国移动通信集团", "成都", "15-25K · 国企编制", "国企,校招,大数据,云计算", "面向 2027 届本科及以上毕业生，开放大数据开发、云计算运维、网络优化等方向。", 11, "国聘网 · 央国企校招精选", "https://www.iguopin.com/", 962, 3, true),
            s("c3", "career", "中国工商银行 2027 秋季校园招聘 · 科技菁英计划", "中国工商银行", "上海", "18-28K · 六险二金", "银行,校招,Java,科技岗", "科技菁英岗位方向：软件开发、数据分析、信息安全，金融+科技复合培养。", 11, "国聘网 · 央国企校招精选", "https://www.iguopin.com/", 948, 5, true),
            s("c4", "career", "中国航天科技集团 2027 校园招聘 · 软件研发工程师", "中国航天科技集团", "西安", "18-30K · 事业编制", "央企,事业编制,C++,嵌入式", "航天软件研制与嵌入式控制系统开发，面向计算机、软件工程、自动化专业应届生。", 11, "国聘网 · 央国企校招精选", "https://www.iguopin.com/", 955, 6, true),
            s("c5", "career", "四川省属事业单位 2026 下半年公开招聘工作人员公告", "四川省人力资源和社会保障厅", "成都", "事业编制 · 全额拨款", "事业单位,公告,笔试", "省属事业单位公开招考，含综合管理岗、信息技术岗与专业技术岗，网上报名后统一笔试。", 12, "国家大学生就业服务平台 · 精选公告", "https://www.ncss.cn/", 970, 4, true),
            s("c6", "career", "国家公务员招录考试报名启动（国考专题）", "国家公务员局招录专题", "北京", "公务员编制 · 全国有岗", "公务员,报名,笔试", "中央机关及其直属机构年度考试录用公务员报名与职位表查询专题。", 12, "国家大学生就业服务平台 · 精选公告", "https://www.ncss.cn/", 958, 8, true),
            s("c7", "career", "南方电网 2027 校园招聘 · 信息通信类专场", "中国南方电网", "广州", "16-26K · 六险二金", "国企,校招,云计算,运维", "信息通信运维、网络安全、数字化平台建设岗位，本科及以上学历可报。", 11, "国聘网 · 央国企校招精选", "https://www.iguopin.com/", 912, 9, false),
            s("c8", "career", "成都市属国企 2026 秋季联合招聘会 · 数字化岗位专场", "成都国企联合招聘专场", "成都", "12-22K · 国企直签", "国企,校招,后端,前端", "成都市属国有企业联合开放后端开发、前端开发、项目管理、财务管培生等岗位。", 12, "国家大学生就业服务平台 · 精选公告", "https://www.ncss.cn/", 908, 7, false),
            s("c9", "career", "国家开发银行 2027 校园招聘 · 信息科技岗", "国家开发银行", "北京", "18-26K · 六险二金", "银行,校招,后端,大数据", "总行及分行信息科技岗，参与核心系统研发与金融科技项目建设。", 11, "国聘网 · 央国企校招精选", "https://www.iguopin.com/", 905, 12, false),
            s("c10", "career", "中国铁路成都局集团 2027 届高校毕业生招聘公告", "中国铁路成都局集团", "成都", "国企编制 · 综合补贴", "国企,校招,本科", "面向应届本科、专科毕业生招聘运输生产、机务、电务及信息化相关岗位。", 11, "国聘网 · 央国企校招精选", "https://www.iguopin.com/", 895, 15, false),

            s("c11", "career", "Java 后端开发工程师（2027 届校招可投）", "星辰数智科技", "成都", "12-20K·14薪", "Java,校招,后端", "负责业务中台微服务开发，要求熟悉 Java、Spring Boot、MySQL 与 Redis，有项目经验优先。", 9, "BOSS直聘 · 校招热岗精选", "https://www.zhipin.com/", 936, 2, true),
            s("c12", "career", "前端开发工程师（Vue / React 应届生专场）", "云帆互联科技", "成都", "10-18K·13薪", "前端,Vue,校招", "参与 SaaS 平台与数据可视化产品前端研发，熟悉 Vue3 或 React、TypeScript。", 9, "BOSS直聘 · 校招热岗精选", "https://www.zhipin.com/", 918, 5, false),
            s("c13", "career", "大数据分析工程师 · 校园招聘", "远景智慧科技", "深圳", "15-25K·15薪", "大数据,校招,Python", "负责离线数仓建设、指标口径梳理与 BI 看板开发，熟悉 SQL / Python / Hive。", 9, "BOSS直聘 · 校招热岗精选", "https://www.zhipin.com/", 902, 10, false),
            s("c14", "career", "软件测试开发工程师（自动化测试方向）", "锐捷信息科技", "南京", "11-19K·13薪", "测试,校招,Python", "搭建自动化测试框架，编写接口与性能测试脚本，支持应届生培养。", 9, "BOSS直聘 · 校招热岗精选", "https://www.zhipin.com/", 868, 18, false),
            s("c15", "career", "AI 应用开发实习生（可转正）", "智语人工智能科技", "北京", "250-400元/天", "实习,Python,算法", "基于大模型 API 开发企业知识库问答与智能体应用，每周到岗 4 天及以上。", 9, "BOSS直聘 · 校招热岗精选", "https://www.zhipin.com/", 876, 16, false),
            s("c16", "career", "产品经理（校招管培生 · 数字化方向）", "锦程网络科技", "杭州", "12-20K·14薪", "校招,产品,运营", "协助产品需求调研、原型设计与迭代跟进，理工科背景加分。", 9, "BOSS直聘 · 校招热岗精选", "https://www.zhipin.com/", 845, 22, false),

            s("c17", "career", "前程无忧 2027 校园招聘 · 软件开发工程师精选专场", "前程无忧校园招聘", "上海", "14-24K", "校招,后端,Java", "汇聚 300+ 雇主软件开发类校招职位，覆盖 Java、C++、Go 与测试开发方向。", 10, "前程无忧 · 校招专区精选", "https://www.51job.com/", 924, 4, true),
            s("c18", "career", "制造龙头集团 2027 届管培生招聘（研发 / 供应链 / 财务）", "海天精工制造集团", "宁波", "11-18K·13薪", "校招,国企,应届", "面向机械、电气、计算机、工业工程等专业开放管培生轮岗通道。", 10, "前程无忧 · 校招专区精选", "https://www.51job.com/", 860, 14, false),
            s("c19", "career", "半导体与集成电路企业 2027 校招 · 嵌入式软件岗", "华芯微电子科技", "苏州", "18-32K·15薪", "校招,嵌入式,C++", "从事芯片固件、驱动程序与嵌入式 Linux 开发，本科及以上可投。", 10, "前程无忧 · 校招专区精选", "https://www.51job.com/", 890, 11, false),
            s("c20", "career", "快消零售集团 2026 社会招聘 · 电商运营与数据专员", "优选零售控股集团", "广州", "8-15K", "运营,数据分析", "负责电商平台活动运营与销售数据复盘，接受 1-3 年经验或优秀应届生。", 10, "前程无忧 · 精选社招", "https://www.51job.com/", 830, 20, false),
            s("c21", "career", "医药研发企业 · 临床数据管理专员（应届可投）", "康瑞生物医药", "上海", "10-16K·13薪", "校招,数据分析,英语", "负责临床试验数据清理与质控，生物、医学、计算机相关专业均可投递。", 10, "前程无忧 · 精选社招", "https://www.51job.com/", 812, 26, false),
            s("c22", "career", "汽车零部件企业 2027 校招 · 数字化与 IT 运维岗", "中德汽车零部件有限公司", "重庆", "9-16K·14薪", "校招,运维", "企业 ERP/MES 系统维护、网络与信息安全管理，提供住宿与餐补。", 10, "前程无忧 · 校招专区精选", "https://www.51job.com/", 800, 30, false),

            s("c23", "career", "全国高校 2026 届离校未就业毕业生专场招聘活动", "国家大学生就业服务平台", "全国", "官方免费 · 专场直投", "校招,应届,官方专场", "教育部高校就业公共服务专场，覆盖信息技术、先进制造、现代服务、文化教育等行业。", 12, "国家大学生就业服务平台 · 精选公告", "https://www.ncss.cn/", 935, 3, true),
            s("c24", "career", "中央企业 2027 届高校毕业生秋季校园联合招聘", "国资委央企招聘专区", "北京", "央企直招 · 全国多岗", "央企,校招,国企", "央企校招专场汇聚百余家中央企业总部及子企业岗位，支持在线简历投递。", 12, "国家大学生就业服务平台 · 精选公告", "https://www.ncss.cn/", 946, 6, true),
            s("c25", "career", "科研助理岗位专项招聘公告（高校与科研院所）", "高校科研助理招聘专栏", "成都", "6-10K · 科研训练", "事业单位,应届,科研", "高校重点实验室科研助理岗位招募，适合有志于继续深造或科研工作的应届毕业生。", 12, "国家大学生就业服务平台 · 精选公告", "https://www.ncss.cn/", 850, 17, false),
            s("c26", "career", "四川省 2027 届高校毕业生师范类与综合类双选会", "四川省高校就业指导中心", "绵阳", "线下双选 · 100+单位", "校招,公告,教育", "线下大型校园双选会预告，含教育单位、国企与民营企业，需提前报名参会。", 12, "国家大学生就业服务平台 · 精选公告", "https://www.ncss.cn/", 836, 23, false),
            s("c27", "career", "紧缺选调生招录公告解读与报考指南（应届本科及以上）", "省级选调生招录专题", "成都", "公务员行政编制", "选调,公务员,应届", "面向重点高校应届毕业生的紧缺选调公告、职位表与报考条件汇总解读。", 12, "国家大学生就业服务平台 · 精选公告", "https://www.ncss.cn/", 900, 13, false),
            s("c28", "career", "基层就业项目招募公告（三支一扶 / 西部计划）", "基层就业项目专栏", "全国", "服务期补贴 · 政策加分", "事业单位,应届,公告", "基层服务项目招募公告与报名通道汇总，服务期满享受考研加分与考公定向招录政策。", 12, "国家大学生就业服务平台 · 精选公告", "https://www.ncss.cn/", 822, 28, false),

            // ========== 兼职接单 · 热榜（gig） ==========
            s("g1", "gig", "Python 爬虫与数据清洗兼职（长期远程可接）", "云图数据工作室", "远程", "300-800元/天", "Python,远程,数据分析,兼职", "按脚本稳定性与交付周期结算，需熟悉 requests / 正则解析 / Excel 清洗，远程协作。", 16, "程序员客栈 · 远程兼职精选", "https://www.proginn.com/", 975, 1, true),
            s("g2", "gig", "Vue3 + Element Plus 后台管理系统前端外包", "青禾软件外包团队", "远程", "4000-8000元/项目", "Vue,前端,外包,接单", "根据 UI 设计稿完成后台列表、表单与图表页面开发，要求组件化清晰、按期交付。", 15, "码市 · 项目外包精选", "https://codemart.com/", 952, 2, true),
            s("g3", "gig", "Java Spring Boot 后端接口开发兼职", "微芒信息技术工作室", "远程", "500-900元/天", "Java,后端,远程,接单", "负责企业小程序后端接口与数据库表设计，需熟悉 Spring Boot、MyBatis 与接口文档编写。", 16, "程序员客栈 · 远程兼职精选", "https://www.proginn.com/", 940, 3, true),
            s("g4", "gig", "微信小程序商城页面开发（前端切图兼职）", "臻选电商服务商", "杭州", "3000-6000元/单", "小程序,前端,接单", "完成首页、商品详情、购物车与下单页面前端开发，按页面验收分批结算。", 14, "猪八戒网 · 悬赏任务精选", "https://www.zbj.com/", 918, 4, false),
            s("g5", "gig", "Python 自动化办公脚本定制（表格处理 / 批量整理）", "效率工具小店", "远程", "200-800元/单", "Python,远程,接单", "帮助客户编写 Excel 批量合并、文件重命名与数据提取脚本，短平快小单。", 14, "猪八戒网 · 悬赏任务精选", "https://www.zbj.com/", 912, 5, false),
            s("g6", "gig", "Node.js 接口开发与小工具后端搭建", "极简云工作室", "远程", "300-550元/天", "Node.js,后端,远程", "使用 Node.js / Express / NestJS 开发轻量后端服务，部署至云服务器并交付接口文档。", 16, "程序员客栈 · 远程兼职精选", "https://www.proginn.com/", 896, 6, false),
            s("g7", "gig", "React 数据可视化大屏前端兼职开发", "数智可视化团队", "成都", "350-600元/天", "React,前端,远程", "基于 ECharts 开发数据大屏组件与自适应布局，可远程兼职。", 16, "程序员客栈 · 远程兼职精选", "https://www.proginn.com/", 885, 8, false),
            s("g8", "gig", "AI 小工具开发兼职（RAG 知识库 / 聊天机器人）", "新智应用实验室", "远程", "500-1200元/单", "Python,算法,远程,接单", "使用大模型 API + 向量库搭建文档问答小工具，交付可运行源码与部署说明。", 15, "码市 · 项目外包精选", "https://codemart.com/", 925, 3, true),
            s("g9", "gig", "Android 客户端功能模块外包开发", "移动应用工作室", "深圳", "400-700元/天", "Android,前端,外包", "开发 Android 端订单与消息推送模块，熟悉 Kotlin / Jetpack 组件。", 15, "码市 · 项目外包精选", "https://codemart.com/", 870, 10, false),
            s("g10", "gig", "Unity3D 小游戏关卡功能开发（可远程）", "星游互娱工作室", "远程", "6000-12000元/项目", "Unity3D,外包,接单", "负责 2D/3D 小游戏玩法逻辑与界面交互开发，按里程碑验收结算。", 15, "码市 · 项目外包精选", "https://codemart.com/", 862, 12, false),
            s("g11", "gig", "网站静态页面切图与落地页制作（HTML/CSS）", "品牌视觉设计坊", "远程", "200-600元/页", "前端,接单,远程", "根据 PSD / Figma 设计稿还原响应式静态页面，支持移动端适配。", 14, "猪八戒网 · 悬赏任务精选", "https://www.zbj.com/", 855, 9, false),
            s("g12", "gig", "企业官网文案撰写与公众号排版兼职", "知行内容工作室", "远程", "100-350元/篇", "文案,兼职,远程", "撰写科技、校园与职场类原创稿件，提供封面图与排版，日结或周结。", 14, "猪八戒网 · 悬赏任务精选", "https://www.zbj.com/", 838, 15, false),
            s("g13", "gig", "短视频剪辑兼职（口播 / 课程切片）", "星火传媒工作室", "远程", "80-260元/条", "剪辑,接单,远程", "根据脚本完成 60-120 秒短视频剪辑、字幕与封面包装，长期供稿优先。", 14, "猪八戒网 · 悬赏任务精选", "https://www.zbj.com/", 880, 7, false),
            s("g14", "gig", "UI 图标与活动 Banner 设计兼职", "像素美学设计社", "远程", "150-900元/单", "UI,设计,接单", "负责 App 图标、活动 Banner 与信息长图设计，熟练使用 Figma / PS。", 14, "猪八戒网 · 悬赏任务精选", "https://www.zbj.com/", 832, 18, false),
            s("g15", "gig", "Python 机器学习作业辅导与代码调试（远程助教）", "牛客编程训练营", "线上", "120-300元/小时", "Python,算法,远程", "辅导 Python 基础、数据结构算法与机器学习入门实验，按课时结算。", 13, "牛客网 · 兼职信息精选", "https://www.nowcoder.com/", 874, 8, false),
            s("g16", "gig", "算法题解作者招募（Java / C++ / Python）", "牛客创作者中心", "线上", "50-120元/题", "Java,Python,算法,兼职", "撰写清晰的算法题解文章与思路视频脚本，平台按月结算稿费。", 13, "牛客网 · 兼职信息精选", "https://www.nowcoder.com/", 866, 11, false),
            s("g17", "gig", "编程课程校园大使 / 社群运营兼职", "牛客校园合作", "线上", "1500-3000元/月", "运营,兼职,校园", "负责校园技术社群日常运营、活动宣传与资料整理，时间灵活可线上完成。", 13, "牛客网 · 兼职信息精选", "https://www.nowcoder.com/", 840, 16, false),
            s("g18", "gig", "技术博客撰稿人（后端 / 前端 / 数据库实战）", "开发者内容社区", "线上", "150-500元/篇", "文案,Java,前端,兼职", "原创技术实战文章投稿，需有代码截图与真实踩坑经验，长期约稿。", 13, "牛客网 · 兼职信息精选", "https://www.nowcoder.com/", 822, 21, false),
            s("g19", "gig", "软件功能体验测试兼职（按用例提交缺陷报告）", "众测云测平台", "远程", "30-120元/任务", "测试,兼职,远程", "按测试用例体验 Web/App 功能并提交清晰复现步骤与截图，新手友好。", 13, "牛客网 · 兼职信息精选", "https://www.nowcoder.com/", 858, 13, false),
            s("g20", "gig", "Java 毕业设计级项目代码讲解（远程语音）", "学长编程辅导工作室", "线上", "100-200元/次", "Java,后端,兼职", "面向基础薄弱同学讲解 Spring Boot 项目结构与接口流程，需表达清晰有耐心。", 13, "牛客网 · 兼职信息精选", "https://www.nowcoder.com/", 816, 25, false),

            s("g21", "gig", "PHP / Java 企业官网二次开发兼职", "迅捷企业服务商", "远程", "1500-4000元/项目", "Java,前端,外包", "基于开源 CMS 修改官网模板、增加新闻栏目与表单功能。", 16, "程序员客栈 · 远程兼职精选", "https://www.proginn.com/", 810, 19, false),
            s("g22", "gig", "数据标注与文本分类质检兼职（弹性工时）", "智标数据科技", "线上", "20-40元/小时", "兼职,数据分析,远程", "对 AI 训练语料进行意图分类与质量检查，培训后上岗，日结/周结可选。", 14, "猪八戒网 · 悬赏任务精选", "https://www.zbj.com/", 848, 14, false),
            s("g23", "gig", "C++ 算法逻辑模块外包开发", "极客算法工作室", "远程", "600-1000元/天", "C++,算法,外包", "实现图像处理与路径规划中的算法模块，需熟悉 C++17 与 CMake。", 15, "码市 · 项目外包精选", "https://codemart.com/", 806, 24, false),
            s("g24", "gig", "Vibe Coding 小工具快速原型开发", "AI 创客空间", "线上", "300-900元/单", "Python,前端,接单,远程", "借助 AI 编程工具快速完成网页小工具原型开发并部署上线。", 16, "程序员客栈 · 远程兼职精选", "https://www.proginn.com/", 892, 4, true)
    );
}
