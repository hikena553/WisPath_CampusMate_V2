package com.mian02.campus.module.portfolio.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 简历岗位知识库与模板目录（复刻 Python app/services/resume_export.py 的
 * INDUSTRIES / JOB_TYPE_OPTIONS / TEMPLATES / 证书级别权重）。
 *
 * 关键词同时用于「匹配打分」和「简历技能段落排序」；certs 只用于提示还缺什么证。
 */
public final class ResumeCatalog {

    private ResumeCatalog() {
    }

    /** 岗位定义：industry/industryLabel 在构建索引时补齐 */
    public record Job(String key, String label, List<String> keywords, List<String> certs,
                      String industry, String industryLabel) {
    }

    public record Industry(String key, String label, List<Job> jobs) {
    }

    public record Template(String key, String name, String tag, String desc, String accent,
                           String accentSoft, List<String> order, boolean compact) {
    }

    public static final List<String> JOB_TYPE_OPTIONS =
            List.of("校招实习", "校招全职", "社会招聘", "兼职 / 日常实习");

    private static final Map<String, Industry> INDUSTRIES = new LinkedHashMap<>();
    private static final List<Job> JOB_INDEX = new ArrayList<>();

    /** 证书级别 → 分量（满分 100 的证书维度里每张加的分） */
    private static final Map<String, Integer> CERT_LEVEL_WEIGHT = Map.of(
            "international", 26, "national", 22, "province", 17, "city", 11, "school", 6);

    private static final Map<String, String> CERT_LEVEL_LABEL = Map.of(
            "international", "国际级", "national", "国家级", "province", "省级",
            "city", "市级", "school", "校级");

    /** 四维权重与中文名 */
    public static final Map<String, Double> DIM_WEIGHTS = Map.of(
            "skill", 0.35, "project", 0.30, "academic", 0.20, "cert", 0.15);

    public static final Map<String, String> DIM_LABELS = Map.of(
            "skill", "专业技能", "project", "项目作品", "academic", "学业表现", "cert", "证书荣誉");

    private static final List<Template> TEMPLATES = List.of(
            new Template("classic", "经典单栏", "国企 · 考公 · 保研",
                    "黑白细线，信息规整，机器筛选与人工翻阅都稳",
                    "1F2328", "F2F4F3",
                    List.of("edu", "skill", "project", "cert", "practice", "self"), false),
            new Template("accent", "青绿强调", "互联网 · 技术岗",
                    "左侧色块抬头 + 强调色小节，技能提到项目前面",
                    "0F7A58", "EDF7F2",
                    List.of("skill", "project", "edu", "cert", "practice", "self"), false),
            new Template("compact", "紧凑双栏", "校招海投",
                    "字号收紧、技能多列、证书并排，一页塞进最多信息",
                    "1D4ED8", "EEF2FD",
                    List.of("edu", "skill", "project", "cert", "practice", "self"), true)
    );

    static {
        addIndustry("internet", "互联网 / 软件",
                job("backend", "后端开发工程师",
                        List.of("Java", "Python", "Go", "MySQL", "Redis", "微服务", "Spring", "FastAPI",
                                "Django", "数据库", "接口", "并发", "消息队列", "Linux", "Docker"),
                        List.of("软考中级", "计算机等级考试")),
                job("frontend", "前端开发工程师",
                        List.of("Vue", "React", "TypeScript", "JavaScript", "HTML", "CSS", "小程序",
                                "Node", "Webpack", "组件", "响应式", "Element", "ECharts"),
                        List.of("计算机等级考试", "前端相关认证")),
                job("mobile", "客户端开发工程师",
                        List.of("Android", "iOS", "Flutter", "Kotlin", "Swift", "小程序", "React Native", "性能优化"),
                        List.of("计算机等级考试")),
                job("qa", "测试 / 运维工程师",
                        List.of("Linux", "Docker", "自动化", "脚本", "测试", "CI", "监控", "Shell", "K8s"),
                        List.of("软考中级", "云计算认证")),
                job("pm", "产品经理",
                        List.of("需求", "原型", "Figma", "Axure", "用户研究", "数据分析", "项目管理",
                                "文档", "沟通", "竞品", "指标"),
                        List.of("产品相关认证")));
        addIndustry("ai", "人工智能 / 算法",
                job("algo", "算法工程师",
                        List.of("Python", "PyTorch", "TensorFlow", "机器学习", "深度学习", "NLP", "CV",
                                "推荐", "数学", "竞赛", "论文", "模型", "数据"),
                        List.of("数学建模竞赛", "Kaggle/天池竞赛")),
                job("data", "数据分析师",
                        List.of("SQL", "Python", "Excel", "统计", "可视化", "Tableau", "数据清洗",
                                "A/B", "指标", "报告"),
                        List.of("数据分析相关认证", "CDA")),
                job("ai_pm", "AI 产品 / 解决方案",
                        List.of("需求", "Prompt", "LLM", "原型", "数据", "方案", "行业", "沟通"),
                        List.of("AI 相关认证")));
        addIndustry("finance", "金融 / 银行",
                job("bank", "银行管培生",
                        List.of("金融", "会计", "经济", "风控", "Excel", "证书", "沟通", "实习",
                                "英语", "客户", "营销"),
                        List.of("银行从业", "证券从业", "基金从业")),
                job("quant", "量化 / 投研",
                        List.of("Python", "数学", "统计", "金融", "建模", "回测", "数据", "策略", "研报"),
                        List.of("CFA", "FRM", "证券从业")),
                job("audit", "审计 / 财务",
                        List.of("会计", "审计", "CPA", "Excel", "报表", "税务", "财务", "凭证"),
                        List.of("初级会计", "CPA")));
        addIndustry("edu", "教育 / 培训",
                job("teacher", "中小学教师",
                        List.of("教师资格", "教学", "实习", "班级管理", "表达", "课件", "教研",
                                "学科", "公开课", "班主任"),
                        List.of("教师资格证", "普通话等级")),
                job("curriculum", "课程研发 / 教研",
                        List.of("课程", "教研", "内容", "教学设计", "教案", "评估", "教研活动"),
                        List.of("教师资格证")));
        addIndustry("hardware", "硬件 / 智能制造",
                job("embedded", "嵌入式开发工程师",
                        List.of("C", "C++", "单片机", "STM32", "电路", "嵌入式", "Linux", "驱动",
                                "串口", "传感器"),
                        List.of("电子设计竞赛", "计算机等级考试")),
                job("mech", "机械 / 结构工程师",
                        List.of("CAD", "SolidWorks", "结构", "工艺", "仿真", "材料", "图纸", "建模"),
                        List.of("CAD 认证", "机械设计竞赛")));
        addIndustry("design", "设计 / 传媒",
                job("ui", "UI / UX 设计师",
                        List.of("Figma", "Sketch", "PS", "交互", "作品集", "视觉", "排版", "原型",
                                "设计规范", "用户"),
                        List.of("设计类竞赛")),
                job("media", "新媒体运营",
                        List.of("文案", "剪辑", "短视频", "公众号", "数据", "活动", "排版", "选题",
                                "社群", "增长"),
                        List.of("新媒体相关认证")));
        addIndustry("gov", "公共服务 / 事业单位",
                job("civil", "公务员 / 选调生",
                        List.of("申论", "行测", "公文", "政策", "党员", "学生干部", "志愿", "基层", "调研"),
                        List.of("学生干部经历", "志愿服务证明")),
                job("soe", "国企技术岗",
                        List.of("专业", "证书", "项目", "英语", "政治面貌", "党员", "实习", "规范"),
                        List.of("计算机等级考试", "英语四六级")));
        addIndustry("medical", "医疗 / 健康",
                job("medtech", "医疗技术 / 器械",
                        List.of("医学", "临床", "仪器", "数据", "检验", "影像", "规范", "实验"),
                        List.of("医学相关资格")));
        addIndustry("other", "暂不确定 / 综合岗",
                job("general", "综合管理培训生",
                        List.of("沟通", "团队", "项目", "实习", "组织", "协调", "学习能力", "写作",
                                "Excel", "PPT"),
                        List.of("英语四六级", "计算机等级考试")));
    }

    private record JobDef(String key, String label, List<String> keywords, List<String> certs) {
    }

    private static JobDef job(String key, String label, List<String> keywords, List<String> certs) {
        return new JobDef(key, label, keywords, certs);
    }

    private static void addIndustry(String key, String label, JobDef... jobs) {
        List<Job> list = new ArrayList<>();
        for (JobDef d : jobs) {
            list.add(new Job(d.key(), d.label(), d.keywords(), d.certs(), key, label));
        }
        INDUSTRIES.put(key, new Industry(key, label, List.copyOf(list)));
        JOB_INDEX.addAll(list);
    }

    public static List<Industry> industries() {
        return List.copyOf(INDUSTRIES.values());
    }

    public static List<Job> jobIndex() {
        return JOB_INDEX;
    }

    public static List<Template> templates() {
        return TEMPLATES;
    }

    public static Template template(String key) {
        for (Template t : TEMPLATES) {
            if (t.key().equals(key)) {
                return t;
            }
        }
        return null;
    }

    public static int certWeight(String level) {
        Integer w = CERT_LEVEL_WEIGHT.get(level);
        return w == null ? 8 : w;
    }

    public static String certLevelLabel(String level) {
        return CERT_LEVEL_LABEL.getOrDefault(level, "");
    }

    /** 用户手动输入的岗位：库里没有现成定义，就按输入文本合成一个。 */
    private static Job customJobDef(String customJob, String industry) {
        String label = trimToLength(customJob == null ? "" : customJob.strip(), 20);
        if (label.isEmpty()) {
            label = "自定义岗位";
        }
        List<String> keywords = new ArrayList<>(new LinkedHashSet<>(splitTokens(label)));
        keywords.add(label);
        keywords.addAll(List.of("沟通", "团队协作", "学习能力", "Office", "英语"));
        keywords = new ArrayList<>(new LinkedHashSet<>(keywords));
        Industry ind = industry == null ? null : INDUSTRIES.get(industry);
        String industryLabel = ind == null ? "自定义方向" : ind.label();
        return new Job("custom", label, keywords, List.of(), industry == null ? "" : industry, industryLabel);
    }

    /** 定位岗位定义：自定义岗位优先合成，其余按 job_key 全局找，找不到退回综合岗。 */
    public static Job findJob(String industry, String jobKey, String customJob) {
        if ("custom".equals(jobKey)) {
            return customJobDef(customJob, industry);
        }
        boolean hasJobKey = jobKey != null && !jobKey.isEmpty();
        if (hasJobKey) {
            for (Job j : JOB_INDEX) {
                if (j.key().equals(jobKey) && (industry == null || industry.isEmpty() || j.industry().equals(industry))) {
                    return j;
                }
            }
            for (Job j : JOB_INDEX) {
                if (j.key().equals(jobKey)) {
                    return j;
                }
            }
        }
        if (industry != null && !industry.isEmpty()) {
            Industry ind = INDUSTRIES.get(industry);
            if (ind != null) {
                return ind.jobs().get(0);
            }
        }
        for (Job j : JOB_INDEX) {
            if (j.key().equals("general")) {
                return j;
            }
        }
        throw new IllegalStateException("岗位目录缺少 general 岗位");
    }

    /** 按 [,，、;；/|] 分词（与 Python _split_tokens 一致）。 */
    public static List<String> splitTokens(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String t : raw.split("[,，、;；/|]")) {
            String s = t.strip();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    /** 文件名安全化：把路径/空白等替换成 -，并截断到 40 字符。 */
    public static String safeFilename(String text) {
        if (text == null) {
            return "resume";
        }
        String cleaned = text.replaceAll("[\\\\/:*?\"<>|\\s]+", "-");
        cleaned = cleaned.replaceAll("^-+|-+$", "");
        if (cleaned.length() > 40) {
            cleaned = cleaned.substring(0, 40);
        }
        return cleaned.isEmpty() ? "resume" : cleaned;
    }

    private static String trimToLength(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
