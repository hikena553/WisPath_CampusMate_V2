package com.mian02.campus.module.growth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.academic.entity.Grade;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.entity.StudentProject;
import com.mian02.campus.module.growth.mapper.StudentProjectMapper;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 技能与兴趣标签推导（复刻 Python app/services/growth_tags.py）：
 * 由成长记录 / 项目作品 / 课程成绩 + 对话沉淀的 skills_json 自动归纳，每条标签保留来源证据。
 */
@Service
@RequiredArgsConstructor
public class GrowthTagService {

    public static final Map<String, String> TYPE_LABELS = Map.of(
            "honor", "荣誉", "competition", "竞赛", "practice", "实践", "paper", "论文", "achievement", "成果");

    private static final String[][] SKILL_RULES = {
            {"编程开发", "编程", "开发", "代码", "前端", "后端", "算法", "软件", "程序", "网站", "小程序",
                    "系统实现", "数据库", "数据结构", "计算机网络", "操作系统", "github", "git", "linux",
                    "java", "python", "vue", "react", "javascript", "typescript", "c++", "c#", "html",
                    "css", "flask", "django", "spring", "fastapi", "api"},
            {"人工智能", "人工智能", "机器学习", "深度学习", "神经网络", "大模型", "智能体", "提示词", "prompt",
                    "nlp", "自然语言处理", "计算机视觉", "ocr", "图像识别", "模型训练", "智能算法", "aigc"},
            {"数据分析", "数据分析", "数据挖掘", "数据可视化", "统计", "大数据", "爬虫", "报表", "bi",
                    "excel", "指标", "看板", "sql"},
            {"UI/UX设计", "ui", "ux", "交互设计", "视觉设计", "界面设计", "原型", "figma", "sketch",
                    "photoshop", "设计规范", "配色", "排版", "设计"},
            {"项目管理", "项目管理", "项目负责", "统筹", "组织协调", "策划", "排期", "进度管理", "管理团队",
                    "负责人", "团队协作"},
            {"学术写作", "论文", "期刊", "综述", "文献", "写作", "撰稿", "投稿", "报告撰写", "学术"},
            {"演讲表达", "演讲", "汇报", "答辩", "宣讲", "讲解", "主持", "辩论", "分享会"},
            {"摄影摄像", "摄影", "拍摄", "摄像", "构图", "照片"},
            {"视频剪辑", "视频剪辑", "剪辑", "后期制作", "vlog", "动画制作", "短视频", "视频"},
            {"外语能力", "英语", "翻译", "外语", "日语", "雅思", "托福", "四六级"},
            {"竞赛实战", "竞赛", "比赛", "大赛", "挑战赛", "赛事", "获奖"},
            {"社会实践", "社会实践", "志愿服务", "支教", "实习", "公益", "调研", "实践"},
            {"科研能力", "科研", "研究", "实验", "课题", "专利", "创新项目", "成果"}
    };

    private static final String[][] INTEREST_RULES = {
            {"阅读", "阅读", "读书", "书单", "文学", "小说", "散文"},
            {"运动健身", "运动", "跑步", "篮球", "足球", "羽毛球", "健身", "游泳", "骑行", "乒乓球", "排球", "徒步"},
            {"音乐", "音乐", "唱歌", "乐器", "吉他", "钢琴", "乐队", "合唱"},
            {"摄影", "摄影", "拍照", "拍摄"},
            {"绘画", "绘画", "插画", "手绘", "美术", "素描"},
            {"影视", "电影", "影视", "追剧", "纪录片"},
            {"旅行", "旅行", "旅游", "citywalk", "自驾"},
            {"美食", "美食", "烹饪", "做饭", "烘焙"},
            {"游戏", "游戏", "电竞"},
            {"舞蹈", "舞蹈", "街舞"},
            {"公益", "公益", "志愿", "义工", "慈善"},
            {"创业", "创业", "商业模式"}
    };

    private static final Map<String, String> RECORD_TYPE_TAG = Map.of(
            "competition", "竞赛实战", "practice", "社会实践", "paper", "学术写作", "achievement", "科研能力");
    private static final int MAX_SKILL_TAGS = 8;
    private static final int MAX_INTEREST_TAGS = 6;
    private static final int MAX_EVIDENCE = 4;
    private static final Pattern ASCII_ONLY = Pattern.compile("^[a-z0-9+#./ -]+$");

    private final StudentProjectMapper projectMapper;
    private final ObjectMapper objectMapper;

    public Map<String, List<Map<String, Object>>> derive(User user, List<GrowthRecord> records, List<Grade> grades) {
        if (records == null) {
            records = List.of();
        }
        if (grades == null) {
            grades = List.of();
        }
        List<StudentProject> projects = projectMapper.selectList(new LambdaQueryWrapper<StudentProject>()
                .eq(StudentProject::getStudentId, user.getId()));
        Map<String, Map<String, Object>> tags = new LinkedHashMap<>();

        for (GrowthRecord r : records) {
            String text = recordText(r);
            String typeKey = r.getType() == null ? "" : r.getType().toLowerCase(Locale.ROOT);
            String typeLabel = TYPE_LABELS.getOrDefault(typeKey, typeKey);
            String extra = firstNonEmpty(r.getCompetitionLevel(), r.getHonorLevel(), r.getPracticeType(),
                    r.getPaperType(), r.getAchievementType());
            Map<String, Object> ev = recordEvidence(r, typeLabel, extra);
            for (String[] rule : SKILL_RULES) {
                if (hit(text, rule)) {
                    add(tags, rule[0], "skill", ev);
                }
            }
            for (String[] rule : INTEREST_RULES) {
                if (hit(text, rule)) {
                    add(tags, rule[0], "interest", ev);
                }
            }
            String typeTag = RECORD_TYPE_TAG.get(typeKey);
            if (typeTag != null) {
                add(tags, typeTag, "skill", ev);
            }
        }
        for (StudentProject p : projects) {
            String text = joinNonEmpty(p.getProjectName(), p.getTechStack(), p.getMyRole(), p.getDescription());
            Map<String, Object> ev = projectEvidence(p);
            for (String[] rule : SKILL_RULES) {
                if (hit(text, rule)) {
                    add(tags, rule[0], "skill", ev);
                }
            }
            for (String[] rule : INTEREST_RULES) {
                if (hit(text, rule)) {
                    add(tags, rule[0], "interest", ev);
                }
            }
        }
        for (Grade g : grades) {
            String text = g.getCourseName() == null ? "" : g.getCourseName();
            Map<String, Object> ev = gradeEvidence(g);
            for (String[] rule : SKILL_RULES) {
                if (hit(text, rule)) {
                    add(tags, rule[0], "skill", ev);
                }
            }
        }
        mergeStored(user, tags, "skill");
        mergeStored(user, tags, "interest");
        Map<String, List<Map<String, Object>>> out = new LinkedHashMap<>();
        out.put("skills", finalizeTags(tags, "skill", MAX_SKILL_TAGS));
        out.put("interests", finalizeTags(tags, "interest", MAX_INTEREST_TAGS));
        return out;
    }

    private static boolean hit(String text, String[] rule) {
        String low = text == null ? "" : text.toLowerCase(Locale.ROOT);
        for (int i = 1; i < rule.length; i++) {
            String kw = rule[i];
            if (ASCII_ONLY.matcher(kw).matches()) {
                Pattern p = Pattern.compile("(?<![a-z0-9])" + Pattern.quote(kw) + "(?![a-z0-9])");
                Matcher m = p.matcher(low);
                if (m.find()) {
                    return true;
                }
            } else if (low.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private static String recordText(GrowthRecord r) {
        return joinNonEmpty(r.getTitle(), r.getDescription(), r.getHonorLevel(), r.getOrganizer(),
                r.getCompetitionLevel(), r.getPracticeType(), r.getPaperType(), r.getPaperName(),
                r.getAchievementType(), r.getAchievementName());
    }

    private static String joinNonEmpty(String... vals) {
        StringBuilder sb = new StringBuilder();
        for (String v : vals) {
            if (v != null && !v.isEmpty()) {
                if (!sb.isEmpty()) sb.append(' ');
                sb.append(v);
            }
        }
        return sb.toString();
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isEmpty()) {
                return v;
            }
        }
        return null;
    }

    private static String clip(String text, int limit) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String clean = text.replaceAll("\\s+", " ").trim();
        return clean.length() <= limit ? clean : clean.substring(0, limit) + "…";
    }

    private static Map<String, Object> evidence(String source, String label, String title, String date, String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", source);
        m.put("label", label);
        m.put("title", title);
        m.put("date", date);
        m.put("detail", detail);
        return m;
    }

    private static Map<String, Object> recordEvidence(GrowthRecord r, String typeLabel, String extra) {
        String detail = clip(r.getDescription(), 46);
        if (detail.isEmpty()) {
            detail = joinNonEmpty(typeLabel, extra).replace(" ", " / ");
        }
        return evidence("record", typeLabel, r.getTitle() == null || r.getTitle().isEmpty() ? typeLabel : r.getTitle(),
                r.getDate() == null ? "" : r.getDate().toString(), detail);
    }

    private static Map<String, Object> projectEvidence(StudentProject p) {
        String detail = clip(p.getTechStack(), 40);
        if (detail.isEmpty()) {
            detail = clip(p.getMyRole(), 40);
        }
        if (detail.isEmpty()) {
            detail = Boolean.TRUE.equals(p.getIsTeam()) ? "团队项目" : "个人项目";
        }
        return evidence("project", "项目", p.getProjectName(),
                p.getStartDate() == null ? "" : p.getStartDate().toString(), detail);
    }

    private static Map<String, Object> gradeEvidence(Grade g) {
        String detail = "";
        if (g.getScore() != null) {
            detail = g.getScore() + " 分";
        }
        return evidence("course", "课程", g.getCourseName() == null ? "课程" : g.getCourseName(),
                g.getSemester() == null ? "" : g.getSemester(), detail);
    }

    @SuppressWarnings("unchecked")
    private static void add(Map<String, Map<String, Object>> tags, String name, String kind, Map<String, Object> ev) {
        String key = kind + "|" + name;
        Map<String, Object> item = tags.computeIfAbsent(key, k -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("kind", kind);
            m.put("evidence", new ArrayList<Map<String, Object>>());
            return m;
        });
        List<Map<String, Object>> list = (List<Map<String, Object>>) item.get("evidence");
        String id = ev.get("source") + "|" + ev.get("title") + "|" + ev.get("date");
        for (Map<String, Object> e : list) {
            if ((e.get("source") + "|" + e.get("title") + "|" + e.get("date")).equals(id)) {
                return;
            }
        }
        list.add(ev);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> finalizeTags(Map<String, Map<String, Object>> tags, String kind, int limit) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> t : tags.values()) {
            if (!kind.equals(t.get("kind"))) {
                continue;
            }
            List<Map<String, Object>> ev = (List<Map<String, Object>>) t.get("evidence");
            ev.sort((a, b) -> String.valueOf(b.get("date")).compareTo(String.valueOf(a.get("date"))));
            if (ev.size() > MAX_EVIDENCE) {
                t.put("evidence", new ArrayList<>(ev.subList(0, MAX_EVIDENCE)));
            }
            items.add(t);
        }
        items.sort((a, b) -> {
            int sa = ((List<?>) a.get("evidence")).size();
            int sb = ((List<?>) b.get("evidence")).size();
            if (sa != sb) {
                return Integer.compare(sb, sa);
            }
            return String.valueOf(a.get("name")).compareTo(String.valueOf(b.get("name")));
        });
        return items.size() > limit ? new ArrayList<>(items.subList(0, limit)) : items;
    }

    @SuppressWarnings("unchecked")
    private void mergeStored(User user, Map<String, Map<String, Object>> tags, String kind) {
        if (user.getSkillsJson() == null || user.getSkillsJson().isBlank()) {
            return;
        }
        Map<String, Object> stored;
        try {
            stored = objectMapper.readValue(user.getSkillsJson(), Map.class);
        } catch (Exception e) {
            return;
        }
        if ("skill".equals(kind)) {
            Object raw = stored.get("skills");
            if (!(raw instanceof List<?> list)) {
                return;
            }
            for (Object s : list) {
                String name = null;
                String context = "";
                if (s instanceof Map<?, ?> m) {
                    name = m.get("name") == null ? null : String.valueOf(m.get("name"));
                    context = m.get("context") == null ? "" : String.valueOf(m.get("context"));
                } else if (s != null) {
                    name = String.valueOf(s);
                }
                if (name == null || name.trim().isEmpty()) {
                    continue;
                }
                String detail = clip(context, 46);
                if (detail.isEmpty()) {
                    detail = "绵小城在对话中识别到你提到过这一技能";
                }
                add(tags, name.trim(), "skill", evidence("chat", "对话", "与绵小城的对话", "", detail));
            }
        } else {
            Object raw = stored.get("interests");
            if (!(raw instanceof List<?> list)) {
                return;
            }
            for (Object s : list) {
                if (s == null || String.valueOf(s).trim().isEmpty()) {
                    continue;
                }
                add(tags, String.valueOf(s).trim(), "interest",
                        evidence("chat", "对话", "与绵小城的对话", "", "绵小城在对话中识别到你提到过这一兴趣"));
            }
        }
    }
}
