package com.mian02.campus.module.portfolio.service;

import com.mian02.campus.module.growth.entity.Certificate;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.entity.StudentProject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 简历内容组装（与模板无关，复刻 Python resume_export.build_sections / build_header）：
 * 正文全部来自真实档案，模板只决定「怎么排」。
 */
public final class ResumeContentBuilder {

    private ResumeContentBuilder() {
    }

    /** 一条简历条目：head 加粗、meta 灰小字、lines 前面补圆点、chips 是技能标签。 */
    public static final class Entry {
        public String head = "";
        public String meta = "";
        public List<String> lines = new ArrayList<>();
        public List<String> chips = new ArrayList<>();
        public String tail = "";

        public static Entry of(String head, String meta, List<String> lines) {
            Entry e = new Entry();
            e.head = head == null ? "" : head;
            e.meta = meta == null ? "" : meta;
            if (lines != null) {
                e.lines = lines;
            }
            return e;
        }

        public static Entry chips(List<String> chips) {
            Entry e = new Entry();
            e.chips = chips;
            return e;
        }

        public static Entry tail(String tail) {
            Entry e = new Entry();
            e.tail = tail;
            return e;
        }

        public static Entry lines(List<String> lines) {
            Entry e = new Entry();
            e.lines = lines;
            return e;
        }

        public boolean isEmpty() {
            return head.isEmpty() && lines.isEmpty() && chips.isEmpty() && tail.isEmpty();
        }
    }

    public record Section(String key, String title, List<Entry> entries) {
    }

    /** 简历抬头（姓名 / 联系方式 / 求职意向） */
    public record Header(String name, List<String> contact, String targetLine, Double match) {
    }

    private static final Map<String, String> TYPE_LABEL = Map.of(
            "honor", "荣誉", "competition", "竞赛", "practice", "实践",
            "paper", "论文", "achievement", "成果");

    public static List<Section> buildSections(ResumeProfile profile, ResumeCatalog.Job target,
                                              Map<String, Object> match, ResumeCatalog.Template template) {
        Map<String, Section> sections = new LinkedHashMap<>();

        // 教育背景
        List<String> schoolBits = new ArrayList<>();
        if (!profile.college().isEmpty()) {
            schoolBits.add(profile.college());
        }
        if (!profile.major().isEmpty()) {
            schoolBits.add(profile.major());
        }
        String eduHead = schoolBits.isEmpty() ? "在读" : String.join(" · ", schoolBits);
        List<String> metaBits = new ArrayList<>();
        String cls = profile.className();
        if (profile.gradeYear() != null && !cls.contains(String.valueOf(profile.gradeYear()))) {
            // 班级名本身通常已含「2023级」，再补一遍会变成「2023级 | 2023级xx班」
            metaBits.add(profile.gradeYear() + "级");
        }
        if (!cls.isEmpty()) {
            metaBits.add(cls);
        }
        if (profile.gradeCount() > 0) {
            metaBits.add("均分 " + ResumeNumbers.pyFloat(profile.avgScore())
                    + " / 绩点 " + ResumeNumbers.pyFloat(profile.gpa()));
        }
        if (profile.credits() != 0) {
            metaBits.add("已修 " + ResumeNumbers.pyFloat(profile.credits()) + " 学分");
        }
        List<String> eduLines = new ArrayList<>();
        if (!profile.topCourses().isEmpty()) {
            List<String> courseBits = new ArrayList<>();
            for (int i = 0; i < Math.min(4, profile.topCourses().size()); i++) {
                ResumeProfile.Course c = profile.topCourses().get(i);
                courseBits.add(c.name() + " " + (int) c.score());
            }
            eduLines.add("主修课程：" + String.join("、", courseBits));
        }
        sections.put("edu", new Section("edu", "教育背景",
                List.of(Entry.of(eduHead, String.join("｜", metaBits), eduLines))));

        // 专业技能：命中岗位关键词的排前面，让 HR 三秒内看到对口的
        List<String> kws = target.keywords().stream().map(k -> k.toLowerCase(Locale.ROOT)).toList();
        List<String> ordered = new ArrayList<>();
        List<String> rest = new ArrayList<>();
        for (String s : profile.skills()) {
            boolean hit = false;
            String low = s.toLowerCase(Locale.ROOT);
            for (String k : kws) {
                if (low.contains(k) || k.contains(low)) {
                    hit = true;
                    break;
                }
            }
            (hit ? ordered : rest).add(s);
        }
        ordered.addAll(rest);
        List<Entry> skillEntries = ordered.isEmpty()
                ? List.of(Entry.tail("还没有录入技能，建议先在资料里补充"))
                : List.of(Entry.chips(new ArrayList<>(ordered.subList(0, Math.min(16, ordered.size())))));
        sections.put("skill", new Section("skill", "专业技能", skillEntries));

        // 项目经历
        List<Entry> projectEntries = new ArrayList<>();
        for (StudentProject p : profile.projects().subList(0, Math.min(4, profile.projects().size()))) {
            String period = ym(p.getStartDate()) + " – "
                    + (p.getEndDate() == null ? "至今" : ym(p.getEndDate()));
            List<String> metas = new ArrayList<>();
            metas.add(period);
            if (p.getMyRole() != null && !p.getMyRole().isEmpty()) {
                metas.add(p.getMyRole());
            }
            metas.add(Boolean.TRUE.equals(p.getIsTeam()) ? "团队项目" : "个人项目");
            List<String> lines = cleanSentences(p.getDescription(), 3);
            if (p.getTechStack() != null && !p.getTechStack().isEmpty()) {
                lines.add("技术栈：" + String.join("、", ResumeCatalog.splitTokens(p.getTechStack())));
            }
            if (p.getProjectLink() != null && !p.getProjectLink().isEmpty()) {
                lines.add("项目链接：" + p.getProjectLink());
            }
            projectEntries.add(Entry.of(nullToEmpty(p.getProjectName()), String.join("｜", metas), lines));
        }
        sections.put("project", new Section("project", "项目经历", projectEntries));

        // 荣誉证书
        List<Entry> certEntries = new ArrayList<>();
        for (Certificate c : profile.certs().subList(0, Math.min(8, profile.certs().size()))) {
            List<String> metas = new ArrayList<>();
            if (c.getCompetitionName() != null && !c.getCompetitionName().isEmpty()) {
                metas.add(c.getCompetitionName());
            }
            String levelLabel = ResumeCatalog.certLevelLabel(lower(c.getAwardLevel()));
            if (!levelLabel.isEmpty()) {
                metas.add(levelLabel);
            }
            if (c.getDate() != null) {
                metas.add(c.getDate().toString().substring(0, 7));
            }
            certEntries.add(Entry.of(nullToEmpty(c.getTitle()), String.join("｜", metas), null));
        }
        sections.put("cert", new Section("cert", "荣誉证书", certEntries));

        // 校园经历与实践（成长记录里挑非项目的）
        List<Entry> practiceEntries = new ArrayList<>();
        for (GrowthRecord r : profile.records().subList(0, Math.min(5, profile.records().size()))) {
            List<String> metas = new ArrayList<>();
            String type = lower(r.getType());
            metas.add(TYPE_LABEL.getOrDefault(type, "经历"));
            if (r.getDate() != null) {
                metas.add(r.getDate().toString().substring(0, 7));
            }
            practiceEntries.add(Entry.of(nullToEmpty(r.getTitle()),
                    String.join("｜", metas), cleanSentences(r.getDescription(), 1)));
        }
        sections.put("practice", new Section("practice", "校园经历与实践", practiceEntries));

        // 自我评价
        sections.put("self", new Section("self", "自我评价",
                List.of(Entry.lines(List.of(objectiveText(profile, target, match))))));

        // 空段落不占位（否则导出后每节都有一条空标题）
        List<Section> result = new ArrayList<>();
        for (String key : template.order()) {
            Section s = sections.get(key);
            if (s == null) {
                continue;
            }
            boolean hasContent = false;
            for (Entry e : s.entries()) {
                if (!e.isEmpty()) {
                    hasContent = true;
                    break;
                }
            }
            if (hasContent) {
                result.add(s);
            }
        }
        return result;
    }

    public static Header buildHeader(ResumeProfile profile, ResumeCatalog.Job target,
                                     String jobType, String city, Double matchScore) {
        List<String> contact = new ArrayList<>();
        if (!profile.phone().isEmpty()) {
            contact.add(profile.phone());
        }
        if (!profile.studentNo().isEmpty()) {
            contact.add("学号 " + profile.studentNo());
        }
        String political = userPolitical(profile);
        if (!political.isEmpty()) {
            contact.add(political);
        }
        List<String> targetBits = new ArrayList<>();
        targetBits.add("求职意向：" + target.label());
        targetBits.add(target.industryLabel());
        if (jobType != null && !jobType.isEmpty()) {
            targetBits.add(jobType);
        }
        if (city != null && !city.isEmpty()) {
            targetBits.add(city);
        }
        return new Header(profile.name(), contact, String.join(" · ", targetBits), matchScore);
    }

    public static String userPolitical(ResumeProfile profile) {
        List<String> bits = new ArrayList<>();
        if (!profile.gender().isEmpty()) {
            bits.add(profile.gender());
        }
        if (!profile.political().isEmpty()) {
            bits.add(profile.political());
        }
        return String.join("｜", bits);
    }

    /** 自我评价：由档案事实拼出来的句子，不吹牛、不出现档案里没有的东西。 */
    private static String objectiveText(ResumeProfile profile, ResumeCatalog.Job target, Map<String, Object> match) {
        List<String> bits = new ArrayList<>();
        String edu = profile.college() + profile.major();
        if (!edu.isEmpty()) {
            String yr = profile.gradeYear() == null ? "" : profile.gradeYear() + "级";
            bits.add(yr.isEmpty() ? edu + "在读" : edu + yr + "在读");
        }
        if (!profile.skills().isEmpty()) {
            bits.add("熟悉 " + String.join("、",
                    profile.skills().subList(0, Math.min(5, profile.skills().size()))));
        }
        if (!profile.projects().isEmpty()) {
            StudentProject best = profile.projects().get(0);
            int bestLen = -1;
            for (StudentProject p : profile.projects()) {
                int len = p.getDescription() == null ? 0 : p.getDescription().length();
                if (len > bestLen) {
                    bestLen = len;
                    best = p;
                }
            }
            String role = best.getMyRole() == null || best.getMyRole().isEmpty()
                    ? "参与" : "作为" + best.getMyRole();
            bits.add(role + "完成「" + nullToEmpty(best.getProjectName()) + "」等 "
                    + profile.projects().size() + " 个项目");
        }
        if (!profile.certs().isEmpty()) {
            Certificate top = profile.certs().get(0);
            String lv = ResumeCatalog.certLevelLabel(lower(top.getAwardLevel()));
            bits.add(lv.isEmpty() ? "获" + nullToEmpty(top.getTitle()) : "获" + lv + nullToEmpty(top.getTitle()));
        }
        if (profile.gradeCount() > 0 && profile.avgScore() >= 80) {
            bits.add("学业均分 " + ResumeNumbers.pyFloat(profile.avgScore()));
        }

        String head = bits.isEmpty() ? "" : String.join("，", bits) + "。";
        String goal = "求职意向为" + target.industryLabel() + "方向的「" + target.label() + "」";
        @SuppressWarnings("unchecked")
        List<String> gaps = (List<String>) match.getOrDefault("gaps", List.of());
        String tail = goal + "，与该岗位的档案匹配度为 " + ResumeNumbers.pyFloat(asDouble(match.get("score")))
                + " 分（" + match.get("level") + "）。";
        if (!gaps.isEmpty()) {
            tail += "目前正在补齐 " + String.join("、", gaps.subList(0, Math.min(3, gaps.size()))) + " 等能力。";
        } else {
            tail += "技能面与岗位要求基本对齐，可快速上手。";
        }
        return head + tail;
    }

    // ==================== 小工具 ====================

    private static double asDouble(Object v) {
        return v instanceof Number n ? n.doubleValue() : 0d;
    }

    /** 把项目描述拆成 2~3 条陈述句：中文按句号/分号切，没有标点再按逗号切。 */
    static List<String> cleanSentences(String text, int limit) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        for (String s : text.strip().split("[。；;\\n]+")) {
            String t = s.replaceAll("^[ ，,、]+", "").replaceAll("[ ，,、]+$", "");
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        if (out.size() <= 1) {
            out.clear();
            for (String s : text.strip().split("[，,]")) {
                String t = s.strip();
                if (!t.isEmpty()) {
                    out.add(t);
                }
            }
        }
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    private static String ym(LocalDate d) {
        return d == null ? "" : d.getYear() + "." + String.format("%02d", d.getMonthValue());
    }

    private static String lower(String v) {
        return v == null ? "" : v.strip().toLowerCase(Locale.ROOT);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
