package com.zhu.access.application.knowledge;

import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/**
 * 知识库上传的多格式正文抽取（同步，纯函数，不访问外部服务）。
 *
 * <p>支持：文字型 PDF（逐页）、DOCX（段落 + 表格行）、XLSX（每个 sheet：表头 + 键值行）、
 * PPTX（逐页文本形状 + 表格行）、HTML（去脚本样式后正文）、以及原有 9 种 UTF-8 纯文本。
 * 不做 OCR、老式 .doc/.xls/.ppt、压缩包、版面还原。页/工作表/幻灯片用文本标记写进正文，
 * 随切块与摘录一起进入检索结果。
 *
 * <p>失败一律抛 {@link BusinessException}（BAD_REQUEST）：不给模型线程，也不落库。
 * 正文上限由调用方按 Nacos 配置传入（UTF-8 字节）；超限文案带当前上限。
 */
public final class KnowledgeDocumentExtractor {

    private static final Set<String> TEXT_EXT = Set.of(
            "txt", "md", "markdown", "csv", "json", "log", "yml", "yaml", "xml");

    private static final String DOCX_MIME =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String PPTX_MIME =
            "application/vnd.openxmlformats-officedocument.presentationml.presentation";

    /** HTML 中按块换行的标签；行内标签的文字用空格接续。 */
    private static final Set<String> HTML_BLOCK_TAGS = Set.of(
            "p", "div", "section", "article", "header", "footer", "main", "aside", "nav",
            "h1", "h2", "h3", "h4", "h5", "h6",
            "ul", "ol", "li", "dl", "dt", "dd",
            "table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption",
            "blockquote", "pre", "figure", "figcaption", "hr", "address");

    private KnowledgeDocumentExtractor() {
    }

    /**
     * 按格式抽取正文并检查上限。
     *
     * @param fileName        原始文件名，扩展名用于分发
     * @param contentType     Content-Type，可空；用于无扩展名时兜底
     * @param bytes           文件字节
     * @param maxContentBytes 正文上限（UTF-8 字节）；&lt;=0 表示不检查（仅测试用）
     * @return 非空白正文（已 trim）
     */
    public static String extract(String fileName, String contentType, byte[] bytes, long maxContentBytes) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "file is empty");
        }
        String ext = extension(fileName);
        String mime = normalizeMime(contentType);
        String text;
        try {
            if ("pdf".equals(ext) || "application/pdf".equals(mime)) {
                text = readPdf(bytes);
            } else if ("docx".equals(ext) || DOCX_MIME.equals(mime)) {
                text = readDocx(bytes);
            } else if ("xlsx".equals(ext) || XLSX_MIME.equals(mime)) {
                text = readXlsx(bytes);
            } else if ("pptx".equals(ext) || PPTX_MIME.equals(mime)) {
                text = readPptx(bytes);
            } else if ("html".equals(ext) || "htm".equals(ext)
                    || "text/html".equals(mime) || "application/xhtml+xml".equals(mime)) {
                text = readHtml(bytes);
            } else if (isTextLike(ext, mime)) {
                text = KnowledgeTextFileReader.decodeUtf8(fileName, contentType, bytes);
            } else {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "unsupported file type");
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException | IOException ex) {
            throw new BusinessException(
                    ErrorCode.BAD_REQUEST, "document parse failed: " + ex.getClass().getSimpleName());
        }
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.BAD_REQUEST, "no extractable text (scanned or empty document)");
        }
        long size = text.getBytes(StandardCharsets.UTF_8).length;
        if (maxContentBytes > 0 && size > maxContentBytes) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "content exceeds " + formatLimit(maxContentBytes));
        }
        return text;
    }

    /** 文字型 PDF：逐页抽，页前加 {@code ## 第 N 页}；空白页跳过。 */
    private static String readPdf(byte[] bytes) throws IOException {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            int pages = doc.getNumberOfPages();
            StringBuilder out = new StringBuilder();
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= pages; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(doc);
                if (pageText == null || pageText.isBlank()) {
                    continue;
                }
                if (out.length() > 0) {
                    out.append("\n\n");
                }
                out.append("## 第 ").append(page).append(" 页\n").append(pageText.trim());
            }
            return out.toString();
        }
    }

    /** DOCX：按正文顺序抽段落；表格每行用 {@code 列1 | 列2} 表示，单元格内换行压成空格。 */
    private static String readDocx(byte[] bytes) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            StringBuilder out = new StringBuilder();
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    String line = paragraph.getText();
                    if (line != null && !line.isBlank()) {
                        appendLine(out, line.trim());
                    }
                } else if (element instanceof XWPFTable table) {
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            String value = cell.getText();
                            cells.add(value == null ? "" : value.replaceAll("\\s*\\n\\s*", " ").trim());
                        }
                        String line = String.join(" | ", cells).trim();
                        if (!line.isBlank() && !onlySeparators(line)) {
                            appendLine(out, line);
                        }
                    }
                }
            }
            return out.toString();
        }
    }

    /**
     * XLSX：每个 sheet 前加 {@code ## 工作表：名称}。第一条非空行当表头；之后每条非空行转成
     * {@code 列名：值 | 列名：值}（空值跳过；多出的列用「列N」）。空值与空 sheet 跳过。
     */
    private static String readXlsx(byte[] bytes) throws IOException {
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            for (int index = 0; index < workbook.getNumberOfSheets(); index++) {
                Sheet sheet = workbook.getSheetAt(index);
                int first = sheet.getFirstRowNum();
                int last = sheet.getLastRowNum();
                if (first < 0 || last < first) {
                    continue;
                }
                List<String> headers = null;
                StringBuilder sheetOut = new StringBuilder();
                for (int r = first; r <= last; r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) {
                        continue;
                    }
                    int lastCell = Math.max(row.getLastCellNum(), 0);
                    List<String> cells = new ArrayList<>();
                    boolean any = false;
                    for (int c = 0; c < lastCell; c++) {
                        Cell cell = row.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                        String value = cell == null
                                ? ""
                                : formatter.formatCellValue(cell, evaluator).replaceAll("\\s+", " ").trim();
                        cells.add(value);
                        if (!value.isEmpty()) {
                            any = true;
                        }
                    }
                    if (!any) {
                        continue;
                    }
                    if (headers == null) {
                        headers = new ArrayList<>(cells.size());
                        for (int c = 0; c < cells.size(); c++) {
                            String name = cells.get(c);
                            headers.add(name.isEmpty() ? "列" + (c + 1) : name);
                        }
                        appendLine(sheetOut, String.join(" | ", headers));
                        continue;
                    }
                    List<String> parts = new ArrayList<>();
                    for (int c = 0; c < cells.size(); c++) {
                        String value = cells.get(c);
                        if (value.isEmpty()) {
                            continue;
                        }
                        String name = c < headers.size() ? headers.get(c) : "列" + (c + 1);
                        parts.add(name + "：" + value);
                    }
                    if (!parts.isEmpty()) {
                        appendLine(sheetOut, String.join(" | ", parts));
                    }
                }
                if (sheetOut.length() > 0) {
                    if (out.length() > 0) {
                        out.append("\n\n");
                    }
                    String name = sheet.getSheetName() == null ? "Sheet" + (index + 1) : sheet.getSheetName();
                    out.append("## 工作表：").append(name).append('\n').append(sheetOut);
                }
            }
        }
        return out.toString();
    }

    /** PPTX：每页加 {@code ## 幻灯片 N}，抽该页文本形状与表格行；空页跳过。 */
    private static String readPptx(byte[] bytes) throws IOException {
        try (XMLSlideShow show = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
            StringBuilder out = new StringBuilder();
            int number = 0;
            for (XSLFSlide slide : show.getSlides()) {
                number++;
                StringBuilder slideOut = new StringBuilder();
                for (XSLFShape shape : slide.getShapes()) {
                    if (shape instanceof XSLFTable table) {
                        for (XSLFTableRow row : table.getRows()) {
                            List<String> cells = new ArrayList<>();
                            for (XSLFTableCell cell : row.getCells()) {
                                String value = cell.getText();
                                cells.add(value == null ? "" : value.replaceAll("\\s*\\n\\s*", " ").trim());
                            }
                            String line = String.join(" | ", cells).trim();
                            if (!line.isBlank() && !onlySeparators(line)) {
                                appendLine(slideOut, line);
                            }
                        }
                    } else if (shape instanceof XSLFTextShape textShape) {
                        String value = textShape.getText();
                        if (value != null && !value.isBlank()) {
                            appendLine(slideOut, value.replaceAll("\\r\\n?", "\n").trim());
                        }
                    }
                }
                if (slideOut.length() > 0) {
                    if (out.length() > 0) {
                        out.append("\n\n");
                    }
                    out.append("## 幻灯片 ").append(number).append('\n').append(slideOut);
                }
            }
            return out.toString();
        }
    }

    /** HTML：jsoup 解析，移除脚本/样式/模板，块级标签之间换行，行内文字用空格接续。 */
    private static String readHtml(byte[] bytes) {
        Document doc = Jsoup.parse(new String(bytes, StandardCharsets.UTF_8));
        doc.select("script, style, noscript, template").remove();
        Element root = doc.body() == null ? doc : doc.body();
        StringBuilder out = new StringBuilder();
        appendHtml(root, out);
        return out.toString().replaceAll("\\n{2,}", "\n").trim();
    }

    private static void appendHtml(Node node, StringBuilder out) {
        for (Node child : node.childNodes()) {
            if (child instanceof TextNode textNode) {
                String value = textNode.text().replaceAll("\\s+", " ").trim();
                if (!value.isEmpty()) {
                    if (out.length() > 0 && out.charAt(out.length() - 1) != '\n'
                            && out.charAt(out.length() - 1) != ' ') {
                        out.append(' ');
                    }
                    out.append(value);
                }
            } else if (child instanceof Element element) {
                String tag = element.normalName();
                if ("br".equals(tag)) {
                    newline(out);
                    continue;
                }
                boolean block = HTML_BLOCK_TAGS.contains(tag);
                if (block) {
                    newline(out);
                }
                appendHtml(element, out);
                if (block) {
                    newline(out);
                }
            }
        }
    }

    private static void newline(StringBuilder out) {
        int len = out.length();
        while (len > 0 && out.charAt(len - 1) == ' ') {
            len--;
        }
        out.setLength(len);
        if (len > 0 && out.charAt(len - 1) != '\n') {
            out.append('\n');
        }
    }

    private static void appendLine(StringBuilder out, String line) {
        String value = line == null ? "" : line.trim();
        if (value.isEmpty()) {
            return;
        }
        if (out.length() > 0) {
            out.append('\n');
        }
        out.append(value);
    }

    private static boolean onlySeparators(String line) {
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c != ' ' && c != '|' && c != '\t' && c != '\u00a0') {
                return false;
            }
        }
        return true;
    }

    /** 纯文本族：扩展名命中，或 MIME 是文本类。 */
    private static boolean isTextLike(String ext, String mime) {
        if (TEXT_EXT.contains(ext)) {
            return true;
        }
        if (mime.startsWith("text/")) {
            return true;
        }
        return "application/json".equals(mime)
                || "application/xml".equals(mime)
                || "application/yaml".equals(mime)
                || "application/x-yaml".equals(mime);
    }

    private static String extension(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "";
        }
        String name = fileName.trim().toLowerCase(Locale.ROOT);
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0 && slash + 1 < name.length()) {
            name = name.substring(slash + 1);
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1);
    }

    private static String normalizeMime(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return "";
        }
        String mime = contentType.trim().toLowerCase(Locale.ROOT);
        int semi = mime.indexOf(';');
        if (semi > 0) {
            mime = mime.substring(0, semi).trim();
        }
        return mime;
    }

    /** 上限转成可读值：整 MB 用「nMB」，否则用字节数。 */
    static String formatLimit(long bytes) {
        if (bytes > 0 && bytes % (1024L * 1024L) == 0) {
            return (bytes / (1024L * 1024L)) + "MB";
        }
        return bytes + " bytes";
    }
}
