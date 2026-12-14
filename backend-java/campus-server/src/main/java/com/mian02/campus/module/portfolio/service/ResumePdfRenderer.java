package com.mian02.campus.module.portfolio.service;

import com.mian02.campus.module.portfolio.service.ResumeCatalog.Template;
import com.mian02.campus.module.portfolio.service.ResumeContentBuilder.Entry;
import com.mian02.campus.module.portfolio.service.ResumeContentBuilder.Header;
import com.mian02.campus.module.portfolio.service.ResumeContentBuilder.Section;
import org.apache.fontbox.ttf.TrueTypeCollection;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PDF 简历渲染（复刻 Python resume_export.render_pdf）：
 * 嵌入系统宋体/黑体，中文按字符断行并做禁则处理——中文没有空格，按空格断行会整行溢出。
 * 缺字体不是 500，而是抛 {@link ResumeFontMissingException}，上层转 503 并给出可执行提示。
 */
@Service
public class ResumePdfRenderer {

    private static final float MM = 72f / 25.4f;
    private static final float PAGE_W = 210f;
    private static final float PAGE_H = 297f;
    private static final float TOP = 15f;
    private static final float BOTTOM = 15f;
    private static final float PHOTO_W = 24f;
    private static final float PHOTO_H = 33f;
    private static final float PHOTO_TOP = 8f;

    private static final String[][] SONG_CANDIDATES = {
            {"C:/Windows/Fonts/simsun.ttc", "SimSun"},
            {"C:/Windows/Fonts/simsun.ttf", "SimSun"},
            {"/usr/share/fonts/truetype/arphic/uming.ttc", "AR PL UMing"},
            {"/usr/share/fonts/opentype/noto/NotoSerifCJK-Regular.ttc", "Noto Serif CJK"},
            {"/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc", "WenQuanYi"},
            {"/System/Library/Fonts/Supplemental/Songti.ttc", "Songti"},
    };
    private static final String[][] HEI_CANDIDATES = {
            {"C:/Windows/Fonts/simhei.ttf", "SimHei"},
            {"C:/Windows/Fonts/msyh.ttc", "Microsoft YaHei"},
            {"/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc", "Noto Sans CJK"},
            {"/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc", "WenQuanYi"},
            {"/System/Library/Fonts/PingFang.ttc", "PingFang"},
    };

    /** 禁止出现在行首的标点 */
    private static final String NO_LINE_START = "，。、；：？！）〉》」』】〕…·%,.;:!?)]}’”";
    /** 禁止出现在行尾的标点 */
    private static final String NO_LINE_END = "（〈《「『【〔([{‘“";

    /** 缺中文字体的环境问题：上层转 503，而不是 500 空白。 */
    public static class ResumeFontMissingException extends RuntimeException {
        public ResumeFontMissingException(String message) {
            super(message);
        }
    }

    public byte[] render(Header header, List<Section> sections, Template template, byte[] photo) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            LoadedFonts fonts = loadFonts(doc);
            try {
                Canvas canvas = new Canvas(doc, fonts, template);
                drawHeader(canvas, header, template.key(), photo, doc);
                for (Section section : sections) {
                    canvas.heading(section.title());
                    for (Entry entry : section.entries()) {
                        if (!entry.head.isEmpty()) {
                            canvas.entryHead(entry.head, entry.meta);
                        } else if (!entry.meta.isEmpty()) {
                            canvas.paragraph(entry.meta, fonts.body, canvas.base, "6B7480", 0, false);
                        }
                        for (String line : entry.lines) {
                            canvas.paragraph(line, fonts.body, canvas.base, "2B333B", 3.2f, true);
                        }
                        if (!entry.chips.isEmpty()) {
                            canvas.chips(entry.chips);
                        }
                        if (!entry.tail.isEmpty()) {
                            canvas.paragraph(entry.tail, fonts.body, canvas.base, "6B7480", 0, false);
                        }
                    }
                }
                canvas.footerAll(header.name());
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                doc.save(out);
                return out.toByteArray();
            } finally {
                fonts.close();
            }
        }
    }

    private void drawHeader(Canvas c, Header header, String templateKey, byte[] photo, PDDocument doc) throws IOException {
        boolean compact = c.compact;
        boolean hasPhoto = photo != null && photo.length > 0;

        // accent 模板用满宽色块打底；色带必须在照片之前铺，否则色带会切掉照片上沿
        if ("accent".equals(templateKey)) {
            float bandH = hasPhoto ? Math.max(30f, PHOTO_TOP + PHOTO_H + 1f) : 30f;
            c.fillRect(0, 0, PAGE_W, bandH, c.template.accentSoft());
            c.fillRect(0, 0, PAGE_W, 1.8f, c.template.accent());
            c.y = 9f;
        }

        if (hasPhoto) {
            try {
                PDImageXObject image = PDImageXObject.createFromByteArray(doc, photo, "photo");
                c.image(image, PAGE_W - c.side - PHOTO_W, PHOTO_TOP, PHOTO_W, PHOTO_H);
            } catch (Exception ignored) {
                // 图片损坏不能挡住整个导出（只是让出右侧宽度会有一点空）
            }
        }

        float nameW = c.contentW - (hasPhoto ? PHOTO_W + 4 : 0);
        float nameSize = compact ? 18f : 20f;
        c.text(c.fonts.head, nameSize, c.template.accent(), c.side, c.y, header.name());
        c.y += 9f;

        if (!header.contact().isEmpty()) {
            String contactLine = String.join("　|　", header.contact());
            if (hasPhoto) {
                contactLine = c.wrap(contactLine, c.fonts.body, c.base - 1, nameW).get(0);
            }
            c.paragraphAt(contactLine, c.fonts.body, c.base - 1, "4A5560", c.side, nameW, 4.8f);
        }

        c.y += 0.6f;
        if ("classic".equals(templateKey)) {
            c.paragraphAt(header.targetLine(), c.fonts.head, c.base, "2B333B", c.side, c.contentW, 5.0f);
            c.hLine(c.side, c.y + 0.6f, hasPhoto ? nameW : c.contentW, "C9D0D6", 0.3f);
            c.y += 2.0f;
        } else {
            float y0 = c.y;
            int rows = Math.max(1, c.wrap(header.targetLine(), c.fonts.head, c.base, c.contentW - 3).size());
            float hh = c.lineH * rows + 1.2f;
            c.fillRect(c.side, y0 - 0.4f, 1.2f, hh, c.template.accent());
            c.paragraphAt(header.targetLine(), c.fonts.head, c.base, "2B333B", c.side + 3.0f, c.contentW - 3.0f, 5.0f);
        }

        // 照片比文字抬头高时，正文从照片下缘开始，避免第一小节标题顶进照片
        if (hasPhoto) {
            c.y = Math.max(c.y, PHOTO_TOP + PHOTO_H + 3f);
        }
    }

    // ==================== 字体 ====================

    private record LoadedFonts(PDType0Font body, PDType0Font head, List<Closeable> resources) {
        void close() {
            for (Closeable res : resources) {
                try {
                    res.close();
                } catch (IOException ignored) {
                    // 关闭失败无补救价值
                }
            }
        }
    }

    private LoadedFonts loadFonts(PDDocument doc) throws IOException {
        List<Closeable> resources = new ArrayList<>();
        PDType0Font body = tryLoad(doc, SONG_CANDIDATES, resources);
        PDType0Font head = tryLoad(doc, HEI_CANDIDATES, resources);
        if (head == null) {
            head = body;
        }
        if (body == null) {
            body = head;
        }
        if (body == null) {
            throw new ResumeFontMissingException(
                    "服务器缺少中文字体（宋体/黑体），请先导出 DOCX；或安装 fonts-wqy-zenhei");
        }
        return new LoadedFonts(body, head, resources);
    }

    private PDType0Font tryLoad(PDDocument doc, String[][] candidates, List<Closeable> resources) {
        for (String[] cand : candidates) {
            Path path = Path.of(cand[0]);
            if (!Files.isRegularFile(path)) {
                continue;
            }
            try {
                if (cand[0].toLowerCase(Locale.ROOT).endsWith(".ttc")) {
                    TrueTypeCollection ttc = new TrueTypeCollection(path.toFile());
                    TrueTypeFont ttf = ttc.getFontByName(cand[1]);
                    if (ttf == null) {
                        List<TrueTypeFont> all = new ArrayList<>();
                        ttc.processAllFonts(all::add);
                        ttf = all.isEmpty() ? null : all.get(0);
                    }
                    if (ttf == null) {
                        ttc.close();
                        continue;
                    }
                    PDType0Font font = PDType0Font.load(doc, ttf, true);
                    resources.add(ttc);
                    return font;
                }
                File file = path.toFile();
                return PDType0Font.load(doc, file);
            } catch (Exception ignored) {
                // 换下一个候选字体
            }
        }
        return null;
    }

    // ==================== 排版画布 ====================

    private static final class Canvas {
        private final PDDocument doc;
        private final LoadedFonts fonts;
        private final Template template;
        private final boolean compact;
        private final float base;
        private final float side;
        private final float contentW;
        private final float lineH;
        private PDPageContentStream cs;
        private float y;

        Canvas(PDDocument doc, LoadedFonts fonts, Template template) throws IOException {
            this.doc = doc;
            this.fonts = fonts;
            this.template = template;
            this.compact = template.compact();
            this.base = compact ? 9f : 10f;
            this.side = compact ? 17f : 19f;
            this.contentW = PAGE_W - side * 2;
            this.lineH = base * 0.55f;
            newPage();
        }

        private void newPage() throws IOException {
            if (cs != null) {
                cs.close();
            }
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            cs = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true);
            y = TOP;
        }

        private void ensure(float height) throws IOException {
            if (y + height > PAGE_H - BOTTOM) {
                newPage();
            }
        }

        private void setFill(String hex) throws IOException {
            int[] rgb = rgb(hex);
            cs.setNonStrokingColor(rgb[0] / 255f, rgb[1] / 255f, rgb[2] / 255f);
        }

        private void setStroke(String hex) throws IOException {
            int[] rgb = rgb(hex);
            cs.setStrokingColor(rgb[0] / 255f, rgb[1] / 255f, rgb[2] / 255f);
        }

        /** 宽度按 mm 返回（字号 pt、字宽 1/1000 em） */
        float width(String text, PDFont font, float size) throws IOException {
            return font.getStringWidth(text) / 1000f * size / MM;
        }

        void text(PDFont font, float size, String color, float xMm, float topMm, String text) throws IOException {
            if (text == null || text.isEmpty()) {
                return;
            }
            cs.beginText();
            cs.setFont(font, size);
            setFill(color);
            cs.newLineAtOffset(xMm * MM, (PAGE_H - topMm) * MM - size * 0.78f);
            try {
                cs.showText(text);
            } finally {
                cs.endText();
            }
        }

        void fillRect(float xMm, float topMm, float wMm, float hMm, String color) throws IOException {
            setFill(color);
            cs.addRect(xMm * MM, (PAGE_H - topMm - hMm) * MM, wMm * MM, hMm * MM);
            cs.fill();
        }

        void hLine(float xMm, float topMm, float wMm, String color, float lineWidth) throws IOException {
            setStroke(color);
            cs.setLineWidth(lineWidth);
            cs.moveTo(xMm * MM, (PAGE_H - topMm) * MM);
            cs.lineTo((xMm + wMm) * MM, (PAGE_H - topMm) * MM);
            cs.stroke();
        }

        void image(PDImageXObject image, float xMm, float topMm, float wMm, float hMm) throws IOException {
            cs.drawImage(image, xMm * MM, (PAGE_H - topMm - hMm) * MM, wMm * MM, hMm * MM);
        }

        void paragraph(String text, PDFont font, float size, String color, float indentMm, boolean bullet)
                throws IOException {
            paragraphAt(text, font, size, color, side + indentMm, contentW - indentMm, bullet, side, lineH);
        }

        void paragraphAt(String text, PDFont font, float size, String color, float xMm, float widthMm,
                         float lineHeight) throws IOException {
            paragraphAt(text, font, size, color, xMm, widthMm, false, xMm - 3.2f, lineHeight);
        }

        private void paragraphAt(String text, PDFont font, float size, String color, float xMm, float widthMm,
                                 boolean bullet, float bulletX, float lineHeight) throws IOException {
            if (text == null || text.isEmpty()) {
                return;
            }
            List<String> lines = wrap(text, font, size, widthMm);
            for (int i = 0; i < lines.size(); i++) {
                ensure(lineHeight);
                if (bullet && i == 0) {
                    text(font, size, color, bulletX, y, "·");
                }
                text(font, size, color, xMm, y, lines.get(i));
                y += lineHeight;
            }
        }

        void heading(String title) throws IOException {
            float hh = (base + 1) * 0.55f + 1.6f;
            y += compact ? 2.2f : 3.0f;
            if (y + hh + 4 > PAGE_H - BOTTOM) {
                newPage();
            }
            if ("accent".equals(template.key())) {
                fillRect(side - 1.5f, y - 1.2f, contentW + 3f, hh, template.accentSoft());
                fillRect(side - 1.5f, y - 1.2f, 1.2f, hh, template.accent());
                text(fonts.head, base + 1, template.accent(), side + 1.4f, y, title);
                y += hh - 0.4f;
            } else {
                text(fonts.head, base + 1, template.accent(), side, y, title);
                y += hh - 1.0f;
                hLine(side, y + 0.2f, contentW, template.accent(), 0.3f);
                y += 1.4f;
            }
        }

        void entryHead(String head, String meta) throws IOException {
            if (meta == null || meta.isEmpty()) {
                paragraph(head, fonts.head, base, "1F2328", 0, false);
                return;
            }
            float metaW = Math.min(contentW * 0.6f, width(meta, fonts.body, base - 1) + 1.5f);
            float headW = contentW - metaW;
            // 标题过长时截断加省略号——挤到第二行反而更难读
            String shown = head;
            while (!shown.isEmpty() && width(shown, fonts.head, base) > headW) {
                shown = shown.substring(0, shown.length() - 1);
            }
            if (!shown.equals(head)) {
                shown = shown.length() > 1 ? shown.substring(0, shown.length() - 1) + "…" : shown;
            }
            ensure(lineH);
            text(fonts.head, base, "1F2328", side, y, shown);
            float mw = width(meta, fonts.body, base - 1);
            text(fonts.body, base - 1, "6B7480", side + contentW - mw, y, meta);
            y += lineH;
        }

        void chips(List<String> items) throws IOException {
            int cols = compact ? 4 : 3;
            float gap = 2.5f;
            float lead = 3.2f;
            float colW = (contentW - lead - gap * (cols - 1)) / cols;
            float rowH = lineH + 0.6f;

            List<List<String>> rows = new ArrayList<>();
            List<String> buf = new ArrayList<>();
            for (String item : items) {
                if (width(item, fonts.body, base) > colW - 1.5f) {
                    // 长条目单独占整行，避免横穿到右列
                    if (!buf.isEmpty()) {
                        rows.add(buf);
                        buf = new ArrayList<>();
                    }
                    rows.add(List.of(item));
                    continue;
                }
                buf.add(item);
                if (buf.size() == cols) {
                    rows.add(buf);
                    buf = new ArrayList<>();
                }
            }
            if (!buf.isEmpty()) {
                rows.add(buf);
            }

            boolean first = true;
            for (List<String> row : rows) {
                ensure(rowH);
                if (first) {
                    text(fonts.body, base, "2B333B", side, y, "·");
                    first = false;
                }
                if (row.size() == 1) {
                    text(fonts.body, base, "2B333B", side + lead, y, row.get(0));
                } else {
                    for (int col = 0; col < row.size(); col++) {
                        text(fonts.body, base, "2B333B", side + lead + col * (colW + gap), y, row.get(col));
                    }
                }
                y += rowH;
            }
        }

        void footerAll(String name) throws IOException {
            if (cs != null) {
                cs.close();
                cs = null;
            }
            String text = name + " · 求职简历 · 由校园成长档案生成";
            for (PDPage page : doc.getPages()) {
                try (PDPageContentStream stream =
                             new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                    stream.setFont(fonts.body, 7.5f);
                    stream.setNonStrokingColor(167 / 255f, 174 / 255f, 182 / 255f);
                    float w = fonts.body.getStringWidth(text) / 1000f * 7.5f;
                    stream.beginText();
                    stream.newLineAtOffset((PAGE_W * MM - w) / 2f, 13f * MM);
                    stream.showText(text);
                    stream.endText();
                }
            }
        }

        /**
         * 按字符宽度断行，并做两件默认断行不做的事：
         * 1. 禁则处理——「，。」不能落在行首；
         * 2. 西文不断词——FastAPI 这种词宁可整词挪到下一行。
         */
        List<String> wrap(String text, PDFont font, float size, float widthMm) throws IOException {
            List<String> lines = new ArrayList<>();
            float limit = widthMm * MM;
            StringBuilder cur = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (ch == '\n') {
                    lines.add(cur.toString());
                    cur.setLength(0);
                    continue;
                }
                if (metric(font, size, cur.toString() + ch) <= limit) {
                    cur.append(ch);
                    continue;
                }
                int cut = cur.length();
                if (NO_LINE_START.indexOf(ch) >= 0 && cur.length() > 0) {
                    cut = cur.length() - 1;
                } else if (!isCjk(ch) && Character.isLetterOrDigit(ch)) {
                    int i2 = cur.length();
                    while (i2 > 0 && Character.isLetterOrDigit(cur.charAt(i2 - 1)) && !isCjk(cur.charAt(i2 - 1))) {
                        i2--;
                    }
                    if (i2 > 0 && i2 < cur.length()) {
                        cut = i2;
                    }
                }
                while (cut > 0 && NO_LINE_END.indexOf(cur.charAt(cut - 1)) >= 0) {
                    cut--;
                }
                cut = Math.max(cut, 1);
                lines.add(cur.substring(0, cut).stripTrailing());
                String rest = cur.substring(cut);
                cur.setLength(0);
                cur.append(rest).append(ch);
            }
            if (cur.length() > 0) {
                lines.add(cur.toString());
            }
            return lines;
        }

        private static float metric(PDFont font, float size, String text) throws IOException {
            return font.getStringWidth(text) / 1000f * size;
        }

        private static boolean isCjk(char ch) {
            return (ch >= '\u2e80' && ch <= '\u9fff') || (ch >= '\uff00' && ch <= '\uffef');
        }

        private static int[] rgb(String hex) {
            String h = hex == null ? "" : hex.replace("#", "").trim();
            if (h.length() != 6) {
                return new int[]{0, 0, 0};
            }
            return new int[]{
                    Integer.parseInt(h.substring(0, 2), 16),
                    Integer.parseInt(h.substring(2, 4), 16),
                    Integer.parseInt(h.substring(4, 6), 16)};
        }
    }
}
