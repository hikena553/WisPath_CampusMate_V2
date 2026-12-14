package com.mian02.campus.module.portfolio.service;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.storage.FileStorageService;
import com.mian02.campus.module.portfolio.service.ResumeCatalog.Industry;
import com.mian02.campus.module.portfolio.service.ResumeCatalog.Job;
import com.mian02.campus.module.portfolio.service.ResumeCatalog.Template;
import com.mian02.campus.module.portfolio.service.ResumeContentBuilder.Entry;
import com.mian02.campus.module.portfolio.service.ResumeContentBuilder.Header;
import com.mian02.campus.module.portfolio.service.ResumeContentBuilder.Section;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 简历导出对外入口（复刻 Python resume_export.generate 与 /resume/options、/template-preview、/match）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResumeExportService {

    private static final String DOCX_MIME =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String PDF_MIME = "application/pdf";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final ResumeProfileAssembler profileAssembler;
    private final ResumeMatchService matchService;
    private final ResumeDocxRenderer docxRenderer;
    private final ResumePdfRenderer pdfRenderer;
    private final PortfolioService portfolioService;
    private final FileStorageService fileStorageService;
    private final UserMapper userMapper;

    private User requireUser(int userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return user;
    }

    // ==================== 选项 ====================

    /** 导出向导第 1 步要用的选项：行业 → 岗位两级，加求职类型与模板。 */
    public Map<String, Object> options() {
        List<Map<String, Object>> industries = new ArrayList<>();
        for (Industry ind : ResumeCatalog.industries()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", ind.key());
            item.put("label", ind.label());
            List<Map<String, Object>> jobs = new ArrayList<>();
            for (Job job : ind.jobs()) {
                Map<String, Object> j = new LinkedHashMap<>();
                j.put("key", job.key());
                j.put("label", job.label());
                jobs.add(j);
            }
            item.put("jobs", jobs);
            industries.add(item);
        }
        List<Map<String, Object>> templates = new ArrayList<>();
        for (Template t : ResumeCatalog.templates()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", t.key());
            item.put("name", t.name());
            item.put("tag", t.tag());
            item.put("desc", t.desc());
            item.put("accent", t.accent());
            item.put("accent_soft", t.accentSoft());
            item.put("order", t.order());
            item.put("compact", t.compact());
            templates.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("industries", industries);
        out.put("job_types", ResumeCatalog.JOB_TYPE_OPTIONS);
        out.put("templates", templates);
        return out;
    }

    // ==================== 匹配 ====================

    /** 只算匹配度，不生成文件——向导第 2 步用它实时反馈，改岗位就重算。 */
    public Map<String, Object> match(int userId, Map<String, Object> body) {
        User user = requireUser(userId);
        ResumeProfile profile = profileAssembler.collect(user);
        return matchService.evaluate(profile, strOrNull(body, "industry"),
                strOrNull(body, "job_key"), strOrNull(body, "custom_job"));
    }

    // ==================== 模板预览 ====================

    /** 模板预览 = 真实渲染：走与导出完全相同的管线出一页 PDF，再转 PNG 回前端。 */
    public Map<String, Object> templatePreview(int userId, String templateKey, String photoUrl,
                                               String industry, String jobKey, String customJob,
                                               String jobType, String city) {
        Template template = ResumeCatalog.template(templateKey == null ? "classic" : templateKey);
        if (template == null) {
            throw BizException.notFound("模板不存在");
        }
        User user = requireUser(userId);
        ResumeProfile profile = profileAssembler.collect(user);
        Job target = ResumeCatalog.findJob(industry, jobKey, customJob);
        Map<String, Object> match = matchService.evaluate(profile, industry, jobKey, customJob);
        Header header = ResumeContentBuilder.buildHeader(profile, target, jobType, city, asDouble(match.get("score")));
        List<Section> sections = ResumeContentBuilder.buildSections(profile, target, match, template);

        byte[] pdf;
        try {
            pdf = pdfRenderer.render(header, sections, template, resolvePhoto(photoUrl));
        } catch (ResumePdfRenderer.ResumeFontMissingException e) {
            throw new BizException(503, e.getMessage());
        } catch (IOException e) {
            throw new BizException(500, "简历渲染失败：" + e.getMessage());
        }
        byte[] png = firstPagePng(pdf);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("template_key", templateKey == null ? "classic" : templateKey);
        out.put("image", "data:image/png;base64," + Base64.getEncoder().encodeToString(png));
        return out;
    }

    private byte[] firstPagePng(byte[] pdf) {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            BufferedImage image = new PDFRenderer(doc).renderImage(0, 1.6f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BizException(500, "简历预览渲染失败：" + e.getMessage());
        }
    }

    // ==================== 生成 ====================

    /** 一次性产出：匹配报告 + 文件字节（base64）+ 建议文件名。 */
    public Map<String, Object> generate(int userId, Map<String, Object> body) {
        String fmt = body.get("fmt") == null ? "docx" : String.valueOf(body.get("fmt"));
        if (!"docx".equals(fmt) && !"pdf".equals(fmt)) {
            throw BizException.badRequest("只支持 docx / pdf");
        }
        User user = requireUser(userId);
        String industry = strOrNull(body, "industry");
        String jobKey = strOrNull(body, "job_key");
        String customJob = strOrNull(body, "custom_job");
        String templateKey = body.get("template_key") == null ? "classic" : String.valueOf(body.get("template_key"));
        String jobType = body.get("job_type") == null ? "" : String.valueOf(body.get("job_type"));
        String city = body.get("city") == null ? "" : String.valueOf(body.get("city"));
        boolean save = !(body.get("save") instanceof Boolean b) || b;

        ResumeProfile profile = profileAssembler.collect(user);
        Map<String, Object> match = matchService.evaluate(profile, industry, jobKey, customJob);
        Template template = ResumeCatalog.template(templateKey);
        if (template == null) {
            template = ResumeCatalog.templates().get(0);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> matchJob = (Map<String, Object>) match.get("job");
        String resolvedJobKey = (jobKey == null || jobKey.isEmpty()) ? String.valueOf(matchJob.get("key")) : jobKey;
        Job target = ResumeCatalog.findJob(industry, resolvedJobKey, customJob);

        List<Section> sections = ResumeContentBuilder.buildSections(profile, target, match, template);
        String objective = strOrNull(body, "objective");
        if (objective != null && !objective.isEmpty()) {
            // 用户/大模型给的自我评价优先，替换最后那节
            List<Section> replaced = new ArrayList<>();
            for (Section s : sections) {
                if ("self".equals(s.key())) {
                    replaced.add(new Section("self", "自我评价", List.of(Entry.lines(List.of(objective)))));
                } else {
                    replaced.add(s);
                }
            }
            sections = replaced;
        }
        Header header = ResumeContentBuilder.buildHeader(profile, target, jobType, city,
                asDouble(match.get("score")));

        byte[] data;
        String ext;
        String mime;
        try {
            if ("pdf".equals(fmt)) {
                data = pdfRenderer.render(header, sections, template, resolvePhoto(strOrNull(body, "photo_url")));
                ext = "pdf";
                mime = PDF_MIME;
            } else {
                data = docxRenderer.render(header, sections, template, resolvePhoto(strOrNull(body, "photo_url")));
                ext = "docx";
                mime = DOCX_MIME;
            }
        } catch (ResumePdfRenderer.ResumeFontMissingException e) {
            // 缺中文字体等环境问题：给出可执行的提示，而不是 500 空白
            throw new BizException(503, e.getMessage());
        } catch (IOException e) {
            throw new BizException(500, "简历渲染失败：" + e.getMessage());
        }

        String filename = ResumeCatalog.safeFilename(profile.name()) + "-"
                + ResumeCatalog.safeFilename(target.label()) + "-简历." + ext;
        Integer resumeId = null;
        if (save) {
            resumeId = storeResume(user, filename, data, ext);
        }

        List<Map<String, Object>> sectionSummary = new ArrayList<>();
        for (Section s : sections) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", s.key());
            item.put("title", s.title());
            item.put("count", s.entries().size());
            sectionSummary.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("filename", filename);
        out.put("mime", mime);
        out.put("size", data.length);
        out.put("format", ext);
        out.put("match", match);
        out.put("sections", sectionSummary);
        out.put("resume_id", resumeId);
        out.put("b64", Base64.getEncoder().encodeToString(data));
        return out;
    }

    /** 落盘到 uploads/documents 并登记到「我的简历」列表。 */
    private int storeResume(User user, String filename, byte[] data, String ext) {
        try {
            Path dir = fileStorageService.categoryDir("documents");
            if (dir == null) {
                dir = fileStorageService.getUploadRoot().resolve("documents");
            }
            Files.createDirectories(dir);
            String stored = "resume_" + user.getId() + "_" + LocalDateTime.now().format(STAMP) + "." + ext;
            Files.write(dir.resolve(stored), data);
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("filename", filename);
            request.put("url", "/api/files/documents/" + stored);
            request.put("file_size", data.length);
            Map<String, Object> row = portfolioService.createResume(user.getId(), request);
            return ((Number) row.get("id")).intValue();
        } catch (IOException e) {
            throw new BizException(500, "简历保存失败：" + e.getMessage());
        }
    }

    /**
     * 把上传文件 URL 解析成字节（证件照渲染用）：统一按文件名在 uploads 下找，
     * 找不到就返回 null——照片缺席不该挡住导出。
     */
    private byte[] resolvePhoto(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String name = Path.of(url.replace('\\', '/')).getFileName().toString().strip();
        if (name.isEmpty()) {
            return null;
        }
        Path root = fileStorageService.getUploadRoot();
        if (root == null || !Files.isDirectory(root)) {
            return null;
        }
        try (Stream<Path> stream = Files.walk(root)) {
            Optional<Path> hit = stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().equals(name))
                    .findFirst();
            if (hit.isPresent()) {
                return Files.readAllBytes(hit.get());
            }
        } catch (IOException e) {
            log.warn("读取证件照失败 {}: {}", url, e.getMessage());
        }
        return null;
    }

    private static double asDouble(Object v) {
        return v instanceof Number n ? n.doubleValue() : 0d;
    }

    private static String strOrNull(Map<String, Object> body, String key) {
        Object v = body.get(key);
        return v == null ? null : String.valueOf(v);
    }
}
