package com.mian02.campus.module.portfolio.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.growth.entity.Certificate;
import com.mian02.campus.module.growth.entity.GrowthRecord;
import com.mian02.campus.module.growth.entity.StudentProject;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 简历匹配度（复刻 Python resume_export.evaluate）：
 * 四个维度（技能命中 / 项目支撑 / 学业表现 / 证书荣誉）加权，返回可解释的打分与建议。
 */
@Service
@RequiredArgsConstructor
public class ResumeMatchService {

    private final ObjectMapper objectMapper;

    /** 只算匹配度，不生成文件。 */
    public Map<String, Object> evaluate(ResumeProfile profile, String industry, String jobKey, String customJob) {
        ResumeCatalog.Job job = ResumeCatalog.findJob(industry, jobKey, customJob);
        String corpus = corpus(profile);

        SkillResult skill = scoreSkill(job, corpus);
        ProjectResult project = scoreProject(profile, job);
        AcademicResult academic = scoreAcademic(profile);
        CertResult cert = scoreCert(profile);

        List<Map<String, Object>> dims = new ArrayList<>();
        dims.add(dim("skill", skill.score(), skill.note(job)));
        dims.add(dim("project", project.score(), project.note()));
        dims.add(dim("academic", academic.score(), academic.note()));
        dims.add(dim("cert", cert.score(), cert.note()));

        double total = 0;
        for (Map<String, Object> d : dims) {
            total += ((Double) d.get("score")) * ((Double) d.get("weight"));
        }
        total = ResumeNumbers.round(total, 1);

        // 建议投递：同行业全部岗位 + 综合岗兜底，按分数排序
        List<ResumeCatalog.Job> pool = new ArrayList<>();
        for (ResumeCatalog.Job j : ResumeCatalog.jobIndex()) {
            if (j.industry().equals(job.industry())) {
                pool.add(j);
            }
        }
        if (!"other".equals(job.industry())) {
            for (ResumeCatalog.Job j : ResumeCatalog.jobIndex()) {
                if (j.key().equals("general")) {
                    pool.add(j);
                    break;
                }
            }
        }
        List<Map<String, Object>> suggest = new ArrayList<>();
        for (ResumeCatalog.Job j : pool) {
            SkillResult s = scoreSkill(j, corpus);
            ProjectResult p = scoreProject(profile, j);
            double est = ResumeNumbers.round(
                    s.score() * ResumeCatalog.DIM_WEIGHTS.get("skill")
                            + p.score() * ResumeCatalog.DIM_WEIGHTS.get("project")
                            + academic.score() * ResumeCatalog.DIM_WEIGHTS.get("academic")
                            + cert.score() * ResumeCatalog.DIM_WEIGHTS.get("cert"), 1);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("job_key", j.key());
            item.put("label", j.label());
            item.put("score", est);
            item.put("why", s.hits().isEmpty()
                    ? "关键词覆盖较少，建议先补项目"
                    : "命中 " + String.join("、", s.hits().subList(0, Math.min(4, s.hits().size()))));
            suggest.add(item);
        }
        suggest.sort((a, b) -> Double.compare((Double) b.get("score"), (Double) a.get("score")));
        if (suggest.size() > 3) {
            suggest = new ArrayList<>(suggest.subList(0, 3));
        }

        List<String> gapList = new ArrayList<>(skill.gaps().subList(0, Math.min(5, skill.gaps().size())));
        List<String> tips = new ArrayList<>();
        if (!gapList.isEmpty()) {
            tips.add("补齐这几个关键词能直接抬分：" + String.join("、", gapList) + "（写进项目描述或技能栏）");
        }
        Map<String, Object> low = dims.get(0);
        for (Map<String, Object> d : dims) {
            if (((Double) d.get("score")) < ((Double) low.get("score"))) {
                low = d;
            }
        }
        if (((Double) low.get("score")) < 60) {
            tips.add("最拖分的是「" + low.get("label") + "」：" + low.get("note"));
        }
        if (profile.projects().isEmpty()) {
            tips.add("至少补 1 个项目，并上传 2 张以上截图——有图的项目在初筛里可信度高得多");
        } else {
            int maxImages = 0;
            for (StudentProject p : profile.projects()) {
                maxImages = Math.max(maxImages, projectImages(p).size());
            }
            if (maxImages < 2) {
                tips.add("项目还缺过程截图，建议补 2~3 张（主页/关键界面/数据结果）");
            }
        }
        if (profile.certs().isEmpty()) {
            tips.add("证书栏是空的：竞赛、软考、四六级都能算，先把已有的录进来");
        }

        Map<String, Object> jobOut = new LinkedHashMap<>();
        jobOut.put("key", job.key());
        jobOut.put("label", job.label());
        jobOut.put("industry", job.industry());
        jobOut.put("industry_label", job.industryLabel());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("job", jobOut);
        out.put("score", total);
        out.put("level", levelOf(total));
        out.put("dims", dims);
        out.put("hits", skill.hits());
        out.put("gaps", gapList);
        out.put("suggest", suggest);
        out.put("tips", tips);
        return out;
    }

    private Map<String, Object> dim(String key, double score, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", ResumeCatalog.DIM_LABELS.get(key));
        m.put("score", score);
        m.put("weight", ResumeCatalog.DIM_WEIGHTS.get(key));
        m.put("note", note);
        return m;
    }

    private static String levelOf(double score) {
        if (score >= 80) {
            return "高";
        }
        if (score >= 65) {
            return "中上";
        }
        if (score >= 50) {
            return "中等";
        }
        return "偏低";
    }

    // ==================== 语料 ====================

    private static String corpus(ResumeProfile profile) {
        List<String> parts = new ArrayList<>(profile.skills());
        for (StudentProject p : profile.projects()) {
            parts.add(nullToEmpty(p.getProjectName()));
            parts.add(nullToEmpty(p.getMyRole()));
            parts.add(nullToEmpty(p.getTechStack()));
            parts.add(nullToEmpty(p.getDescription()));
        }
        for (Certificate c : profile.certs()) {
            parts.add(nullToEmpty(c.getTitle()));
            parts.add(nullToEmpty(c.getCompetitionName()));
            parts.add(nullToEmpty(c.getDescription()));
        }
        for (ResumeProfile.Course g : profile.topCourses()) {
            parts.add(g.name());
        }
        for (GrowthRecord r : profile.records()) {
            parts.add(nullToEmpty(r.getTitle()));
            parts.add(nullToEmpty(r.getDescription()));
        }
        parts.add(profile.major());
        return String.join(" ", parts).toLowerCase(Locale.ROOT);
    }

    // ==================== 各维度 ====================

    private record SkillResult(double score, List<String> hits, List<String> gaps) {
        String note(ResumeCatalog.Job job) {
            return "命中 " + hits.size() + "/" + job.keywords().size() + " 个岗位关键词";
        }
    }

    private SkillResult scoreSkill(ResumeCatalog.Job job, String corpus) {
        List<String> hits = new ArrayList<>();
        List<String> gaps = new ArrayList<>();
        for (String k : job.keywords()) {
            if (corpus.contains(k.toLowerCase(Locale.ROOT))) {
                hits.add(k);
            } else {
                gaps.add(k);
            }
        }
        double ratio = job.keywords().isEmpty() ? 0 : (double) hits.size() / job.keywords().size();
        // 命中率直接映射，但给一个下限：技能全空时不是 0 分，避免总分被拉成个位数
        double score = hits.isEmpty() ? 10 : 12 + ratio * 88;
        return new SkillResult(ResumeNumbers.round(Math.min(100, score), 1), hits, gaps);
    }

    private record ProjectResult(double score, String note) {
    }

    private ProjectResult scoreProject(ResumeProfile profile, ResumeCatalog.Job job) {
        List<StudentProject> projects = profile.projects();
        if (projects.isEmpty()) {
            return new ProjectResult(20.0, "还没有项目经历，这是简历最大的空洞");
        }
        List<String> kws = job.keywords().stream().map(k -> k.toLowerCase(Locale.ROOT)).toList();
        double best = 0.0;
        String bestName = "";
        int bestHits = 0;
        for (StudentProject p : projects) {
            String blob = String.join(" ",
                    nullToEmpty(p.getProjectName()), nullToEmpty(p.getMyRole()),
                    nullToEmpty(p.getTechStack()), nullToEmpty(p.getDescription()))
                    .toLowerCase(Locale.ROOT);
            int hits = 0;
            for (String k : kws) {
                if (blob.contains(k)) {
                    hits++;
                }
            }
            int imgs = projectImages(p).size();
            String desc = nullToEmpty(p.getDescription());
            double score = 42.0;
            score += Math.min(20, (projects.size() - 1) * 8);              // 数量：多一个项目 +8，封顶 20
            score += desc.length() >= 80 ? 12 : (desc.isEmpty() ? 0 : 6);
            score += imgs >= 2 ? 8 : (imgs > 0 ? 4 : 0);                   // 有图的项目可信度高
            score += isEmpty(p.getProjectLink()) ? 0 : 6;
            score += isEmpty(p.getMyRole()) ? 0 : 6;
            score += Math.min(14, hits * 3.5);                             // 与岗位的相关度
            score = Math.min(100, score);
            if (score > best) {
                best = score;
                bestName = nullToEmpty(p.getProjectName());
                bestHits = hits;
            }
        }
        String note = bestHits > 0
                ? "「" + bestName + "」与岗位技术栈有 " + bestHits + " 处交集"
                : "「" + bestName + "」描述里缺少岗位关键词，面试官看不出相关性";
        return new ProjectResult(ResumeNumbers.round(best, 1), note);
    }

    private record AcademicResult(double score, String note) {
    }

    private AcademicResult scoreAcademic(ResumeProfile profile) {
        if (profile.gradeCount() == 0) {
            return new AcademicResult(55.0, "没有成绩数据，按中位计分");
        }
        double avg = profile.avgScore();
        double base;
        if (avg >= 90) {
            base = 96;
        } else if (avg >= 85) {
            base = 88;
        } else if (avg >= 80) {
            base = 78;
        } else if (avg >= 75) {
            base = 66;
        } else if (avg >= 70) {
            base = 55;
        } else if (avg >= 60) {
            base = 42;
        } else {
            base = 30;
        }
        if (profile.passRate() >= 99) {
            base += 3;
        }
        String note = "均分 " + ResumeNumbers.pyFloat(avg) + "、绩点 "
                + ResumeNumbers.pyFloat(profile.gpa()) + "、" + profile.gradeCount() + " 门课程";
        return new AcademicResult(ResumeNumbers.round(Math.min(100, base), 1), note);
    }

    private record CertResult(double score, String note) {
    }

    private CertResult scoreCert(ResumeProfile profile) {
        List<Certificate> certs = profile.certs();
        if (certs.isEmpty()) {
            return new CertResult(25.0, "还没有证书荣誉");
        }
        double total = 30.0;
        for (Certificate c : certs) {
            total += ResumeCatalog.certWeight(lower(c.getAwardLevel()));
        }
        for (Certificate c : certs) {
            if ("approved".equals(lower(c.getStatus()))) {
                total += 6;
                break;
            }
        }
        return new CertResult(ResumeNumbers.round(Math.min(100, total), 1), certs.size() + " 项证书荣誉");
    }

    /** 项目图片（images 存 JSON 数组字符串，解析失败按空处理）。 */
    public List<String> projectImages(StudentProject p) {
        List<String> out = new ArrayList<>();
        String raw = p.getImages();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        try {
            JsonNode node = objectMapper.readTree(raw);
            if (node != null && node.isArray()) {
                for (JsonNode x : node) {
                    String s = x.asText("");
                    if (!s.isEmpty()) {
                        out.add(s);
                    }
                }
            }
        } catch (Exception ignored) {
            // 脏数据不影响打分
        }
        return out;
    }

    private static String lower(String v) {
        return v == null ? "" : v.strip().toLowerCase(Locale.ROOT);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static boolean isEmpty(String s) {
        return s == null || s.isEmpty();
    }
}
