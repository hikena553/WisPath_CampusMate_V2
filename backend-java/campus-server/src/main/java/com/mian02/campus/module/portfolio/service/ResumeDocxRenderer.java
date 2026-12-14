package com.mian02.campus.module.portfolio.service;

import com.mian02.campus.module.portfolio.service.ResumeCatalog.Template;
import com.mian02.campus.module.portfolio.service.ResumeContentBuilder.Entry;
import com.mian02.campus.module.portfolio.service.ResumeContentBuilder.Header;
import com.mian02.campus.module.portfolio.service.ResumeContentBuilder.Section;
import org.apache.poi.util.Units;
import org.apache.poi.xwpf.model.XWPFHeaderFooterPolicy;
import org.apache.poi.xwpf.usermodel.LineSpacingRule;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBody;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBorder;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFonts;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPBdr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageSz;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTShd;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTabStop;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTabs;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblBorders;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STHdrFtr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STShd;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTabJc;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.util.List;

/**
 * DOCX 简历渲染（复刻 Python resume_export.render_docx）：
 * 字体是硬要求——显式写 w:eastAsia，只设 font.name 的话 Word 中文会回退成等线/雅黑。
 */
@Service
public class ResumeDocxRenderer {

    private static final int TWIPS_PER_CM = 567;
    private static final String BODY_EA = "宋体";
    private static final String TITLE_EA = "黑体";

    public byte[] render(Header header, List<Section> sections, Template template, byte[] photo) throws IOException {
        try (XWPFDocument doc = new XWPFDocument()) {
            boolean compact = template.compact();
            double base = compact ? 9.0 : 10.0;
            double side = compact ? 1.7 : 2.0;
            double textWidthCm = 21.0 - side * 2;

            if (photo != null && photo.length > 0) {
                // 有证件照时抬头顶进左格、照片放右格（一寸照比例）
                XWPFTable table = doc.createTable(1, 2);
                table.setWidth((int) Math.round(textWidthCm * TWIPS_PER_CM));
                noBorders(table);
                XWPFTableCell left = table.getRow(0).getCell(0);
                XWPFTableCell right = table.getRow(0).getCell(1);
                left.setWidth(String.valueOf(Math.round((textWidthCm - 2.6) * TWIPS_PER_CM)));
                right.setWidth(String.valueOf(Math.round(2.6 * TWIPS_PER_CM)));
                emitHeader(() -> firstParagraph(left), left::addParagraph, header, template, base);
                XWPFParagraph photoParagraph = firstParagraph(right);
                photoParagraph.setAlignment(ParagraphAlignment.RIGHT);
                addPhoto(photoParagraph, photo, 3.2);
            } else {
                emitHeader(doc::createParagraph, doc::createParagraph, header, template, base);
            }

            for (Section section : sections) {
                XWPFParagraph hp = doc.createParagraph();
                if ("accent".equals(template.key())) {
                    shade(hp, template.accentSoft());
                    hp.setIndentationLeft(cm(0.15));
                } else {
                    bottomBorder(hp, template.accent(), 6);
                }
                spacing(hp, compact ? 7 : 9, 3, compact);
                makeRun(hp, section.title(), TITLE_EA, "Arial", base + 1, true, template.accent());

                for (Entry entry : section.entries()) {
                    if (!entry.head.isEmpty()) {
                        XWPFParagraph tp = doc.createParagraph();
                        if (!entry.meta.isEmpty()) {
                            // 右对齐制表位：岗位/时间落在行尾，视觉上像正经简历
                            CTPPr pPr = ensurePPr(tp);
                            CTTabs tabs = pPr.addNewTabs();
                            CTTabStop tab = tabs.addNewTab();
                            tab.setVal(STTabJc.RIGHT);
                            tab.setPos(BigInteger.valueOf(Math.round(textWidthCm * TWIPS_PER_CM)));
                        }
                        spacing(tp, 2, 1, compact);
                        makeRun(tp, entry.head, TITLE_EA, "Arial", base, true, "1F2328");
                        if (!entry.meta.isEmpty()) {
                            makeRun(tp, "\t" + entry.meta, BODY_EA, "Times New Roman", base - 1, false, "6B7480");
                        }
                    } else if (!entry.meta.isEmpty()) {
                        XWPFParagraph mp = doc.createParagraph();
                        spacing(mp, 0, 1, compact);
                        makeRun(mp, entry.meta, BODY_EA, "Times New Roman", base - 1, false, "6B7480");
                    }

                    for (String line : entry.lines) {
                        XWPFParagraph bp = doc.createParagraph();
                        bp.setIndentationLeft(cm(0.44));
                        bp.setFirstLineIndent(-cm(0.44));
                        spacing(bp, 0, 1, compact);
                        makeRun(bp, "· ", BODY_EA, "Times New Roman", base, false, "2B333B");
                        makeRun(bp, line, BODY_EA, "Times New Roman", base, false, "2B333B");
                    }

                    if (!entry.chips.isEmpty()) {
                        if (compact) {
                            // 紧凑模板：技能排成 3 列无框表格，竖着看不浪费行
                            int cols = 3;
                            int rows = (entry.chips.size() + cols - 1) / cols;
                            XWPFTable table = doc.createTable(rows, cols);
                            noBorders(table);
                            for (int idx = 0; idx < entry.chips.size(); idx++) {
                                XWPFTableCell cell = table.getRow(idx / cols).getCell(idx % cols);
                                XWPFParagraph cp = firstParagraph(cell);
                                cp.setSpacingAfter(0);
                                makeRun(cp, entry.chips.get(idx), BODY_EA, "Times New Roman", base, false, "2B333B");
                            }
                        } else {
                            XWPFParagraph cp = doc.createParagraph();
                            cp.setIndentationLeft(cm(0.44));
                            cp.setFirstLineIndent(-cm(0.44));
                            spacing(cp, 0, 1, compact);
                            makeRun(cp, "· ", BODY_EA, "Times New Roman", base, false, "2B333B");
                            makeRun(cp, String.join("　·　", entry.chips),
                                    BODY_EA, "Times New Roman", base, false, "2B333B");
                        }
                    }

                    if (!entry.tail.isEmpty()) {
                        XWPFParagraph tp = doc.createParagraph();
                        spacing(tp, 0, 0, compact);
                        makeRun(tp, entry.tail, BODY_EA, "Times New Roman", base, false, "6B7480");
                    }
                }
            }

            // 页面：A4 + 页脚（先建 sectPr，再挂页脚引用）
            CTBody body = doc.getDocument().getBody();
            CTSectPr sectPr = body.isSetSectPr() ? body.getSectPr() : body.addNewSectPr();
            setupPage(sectPr, side);
            addFooter(doc, header.name());

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    // ==================== 抬头 ====================

    private interface ParagraphSource {
        XWPFParagraph get();
    }

    private void emitHeader(ParagraphSource first, ParagraphSource next,
                            Header header, Template template, double base) {
        boolean compact = template.compact();
        XWPFParagraph p = first.get();
        spacing(p, 0, 2, compact);
        makeRun(p, header.name(), TITLE_EA, "Arial", compact ? 17 : 19, true, template.accent());

        if (!header.contact().isEmpty()) {
            XWPFParagraph cp = next.get();
            spacing(cp, 0, 2, compact);
            makeRun(cp, String.join("　|　", header.contact()), BODY_EA, "Times New Roman", base - 1, false, "4A5560");
        }

        XWPFParagraph tp = next.get();
        if ("accent".equals(template.key())) {
            leftBorder(tp, template.accent(), 14);
            tp.setIndentationLeft(cm(0.2));
        } else if ("classic".equals(template.key())) {
            bottomBorder(tp, "C9D0D6", 8);
        }
        spacing(tp, 0, compact ? 6 : 8, compact);
        makeRun(tp, header.targetLine(), TITLE_EA, "Arial", base - 0.5, true, "2B333B");
    }

    private void addFooter(XWPFDocument doc, String name) {
        XWPFHeaderFooterPolicy policy = doc.createHeaderFooterPolicy();
        XWPFFooter footer = policy.createFooter(STHdrFtr.DEFAULT);
        XWPFParagraph fp;
        if (footer.getParagraphs().isEmpty()) {
            fp = footer.createParagraph();
        } else {
            fp = footer.getParagraphs().get(0);
        }
        fp.setAlignment(ParagraphAlignment.CENTER);
        makeRun(fp, name + " · 求职简历 · 由校园成长档案生成", BODY_EA, "Times New Roman", 7.5, false, "A7AEB6");
    }

    private void addPhoto(XWPFParagraph p, byte[] photo, double heightCm) {
        int pictureType = isPng(photo) ? XWPFDocument.PICTURE_TYPE_PNG : XWPFDocument.PICTURE_TYPE_JPEG;
        String filename = isPng(photo) ? "photo.png" : "photo.jpg";
        double widthCm = heightCm;
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(photo));
            if (img != null && img.getHeight() > 0) {
                widthCm = heightCm * img.getWidth() / img.getHeight();
            }
        } catch (IOException ignored) {
            // 读不出尺寸就按正方形画，缺照片不应挡住导出
        }
        try {
            XWPFRun run = p.createRun();
            run.addPicture(new ByteArrayInputStream(photo), pictureType, filename,
                    Units.toEMU(widthCm * 72 / 2.54), Units.toEMU(heightCm * 72 / 2.54));
        } catch (Exception ignored) {
            // 图片损坏不能挡住整个导出
        }
    }

    private static boolean isPng(byte[] data) {
        return data.length > 8 && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G';
    }

    // ==================== 页面 / 样式 ====================

    private void setupPage(CTSectPr sectPr, double sideCm) {
        CTPageSz sz = sectPr.isSetPgSz() ? sectPr.getPgSz() : sectPr.addNewPgSz();
        sz.setW(BigInteger.valueOf(11906));
        sz.setH(BigInteger.valueOf(16838));
        CTPageMar mar = sectPr.isSetPgMar() ? sectPr.getPgMar() : sectPr.addNewPgMar();
        mar.setLeft(BigInteger.valueOf(cm(sideCm)));
        mar.setRight(BigInteger.valueOf(cm(sideCm)));
        mar.setTop(BigInteger.valueOf(cm(1.6)));
        mar.setBottom(BigInteger.valueOf(cm(1.5)));
    }

    private void spacing(XWPFParagraph p, double beforePt, double afterPt, boolean compact) {
        p.setSpacingBefore(twips(beforePt));
        p.setSpacingAfter(twips(afterPt));
        p.setSpacingBetween(compact ? 1.08 : 1.18, LineSpacingRule.AUTO);
    }

    /** 同时写 ascii/hAnsi/eastAsia/cs：只设 font.name 时 Word 中文会回退到等线。 */
    private XWPFRun makeRun(XWPFParagraph p, String text, String ea, String ascii,
                            double size, boolean bold, String color) {
        XWPFRun run = p.createRun();
        run.setText(text == null ? "" : text);
        CTRPr rPr = run.getCTR().addNewRPr();
        CTFonts fonts = rPr.addNewRFonts();
        fonts.setAscii(ascii);
        fonts.setHAnsi(ascii);
        fonts.setEastAsia(ea);
        fonts.setCs(ascii);
        if (bold) {
            rPr.addNewB().setVal(Boolean.TRUE);
        }
        if (color != null && !color.isEmpty()) {
            rPr.addNewColor().setVal(color.replace("#", "").toUpperCase());
        }
        rPr.addNewSz().setVal(BigInteger.valueOf(Math.round(size * 2)));
        return run;
    }

    private static CTPPr ensurePPr(XWPFParagraph p) {
        CTP ctp = p.getCTP();
        return ctp.isSetPPr() ? ctp.getPPr() : ctp.addNewPPr();
    }

    private static void shade(XWPFParagraph p, String fill) {
        CTShd shd = ensurePPr(p).addNewShd();
        shd.setVal(STShd.CLEAR);
        shd.setColor("auto");
        shd.setFill(fill);
    }

    private static void bottomBorder(XWPFParagraph p, String color, int sz) {
        CTPBdr bdr = ensurePPr(p).addNewPBdr();
        CTBorder bottom = bdr.addNewBottom();
        bottom.setVal(STBorder.SINGLE);
        bottom.setSz(BigInteger.valueOf(sz));
        bottom.setSpace(BigInteger.valueOf(3));
        bottom.setColor(color.replace("#", "").toUpperCase());
    }

    private static void leftBorder(XWPFParagraph p, String color, int sz) {
        CTPBdr bdr = ensurePPr(p).addNewPBdr();
        CTBorder left = bdr.addNewLeft();
        left.setVal(STBorder.SINGLE);
        left.setSz(BigInteger.valueOf(sz));
        left.setSpace(BigInteger.valueOf(6));
        left.setColor(color.replace("#", "").toUpperCase());
    }

    private static void noBorders(XWPFTable table) {
        CTTblBorders borders = table.getCTTbl().getTblPr().isSetTblBorders()
                ? table.getCTTbl().getTblPr().getTblBorders()
                : table.getCTTbl().getTblPr().addNewTblBorders();
        for (CTBorder b : new CTBorder[]{borders.addNewTop(), borders.addNewLeft(), borders.addNewBottom(),
                borders.addNewRight(), borders.addNewInsideH(), borders.addNewInsideV()}) {
            b.setVal(STBorder.NONE);
            b.setSz(BigInteger.valueOf(0));
        }
    }

    private static XWPFParagraph firstParagraph(XWPFTableCell cell) {
        List<XWPFParagraph> paragraphs = cell.getParagraphs();
        return paragraphs.isEmpty() ? cell.addParagraph() : paragraphs.get(0);
    }

    private static int cm(double value) {
        return (int) Math.round(value * TWIPS_PER_CM);
    }

    private static int twips(double points) {
        return (int) Math.round(points * 20);
    }
}
