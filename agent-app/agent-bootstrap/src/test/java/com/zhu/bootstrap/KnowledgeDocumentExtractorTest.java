package com.zhu.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhu.access.application.knowledge.KnowledgeDocumentExtractor;
import com.zhu.common.exception.BusinessException;
import com.zhu.common.exception.ErrorCode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;

/**
 * 知识库多格式抽取：PDF / DOCX / XLSX / PPTX / HTML / 纯文本。
 * 样例字节现场生成，不访问外部服务，不读仓库文件。
 */
class KnowledgeDocumentExtractorTest {

    private static final long LIMIT = 2L * 1024 * 1024;

    @Test
    void pdfIsExtractedPageByPageWithPageMarkers() throws Exception {
        String text = KnowledgeDocumentExtractor.extract(
                "two-pages.pdf", "application/pdf", twoPagePdf(), LIMIT);

        assertThat(text).contains("## 第 1 页", "alpha page one");
        assertThat(text).contains("## 第 2 页", "beta page two");
        assertThat(text.indexOf("alpha page one")).isLessThan(text.indexOf("beta page two"));
    }

    @Test
    void docxKeepsParagraphsAndTableRows() throws Exception {
        String text = KnowledgeDocumentExtractor.extract(
                "doc.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                docx(),
                LIMIT);

        assertThat(text).contains("第一段内容", "姓名 | 年龄", "张三 | 30");
    }

    @Test
    void xlsxTurnsHeaderAndRowsIntoKeyValueLines() throws Exception {
        String text = KnowledgeDocumentExtractor.extract(
                "sheet.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                xlsx(),
                LIMIT);

        assertThat(text).contains("## 工作表：产品表", "名称 | 价格");
        assertThat(text).contains("名称：苹果 | 价格：3.5");
        assertThat(text).contains("名称：香蕉 | 价格：2");
        assertThat(text).doesNotContain("空表");
    }

    @Test
    void pptxMarksSlidesAndKeepsTheirText() throws Exception {
        String text = KnowledgeDocumentExtractor.extract(
                "deck.pptx",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                pptx(),
                LIMIT);

        assertThat(text).contains("## 幻灯片 1", "第一页要点", "## 幻灯片 2", "第二页要点");
    }

    @Test
    void htmlDropsScriptsStylesAndKeepsBlockText() {
        String html = "<html><head><style>.x{color:red}</style>"
                + "<script>var secret = 1;</script></head><body>"
                + "<h1>标题一</h1><p>第一段 <b>加粗</b> 文字</p><ul><li>列表项A</li></ul>"
                + "</body></html>";
        String text = KnowledgeDocumentExtractor.extract(
                "page.html", "text/html", html.getBytes(StandardCharsets.UTF_8), LIMIT);

        assertThat(text).contains("标题一", "第一段", "加粗", "列表项A");
        assertThat(text).doesNotContain("secret", "var ", "color:red");
        assertThat(text).contains("\n");
    }

    @Test
    void plainTextStillWorks() {
        assertThat(KnowledgeDocumentExtractor.extract(
                        "a.md", "text/markdown", "你好".getBytes(StandardCharsets.UTF_8), LIMIT))
                .isEqualTo("你好");
    }

    @Test
    void rejectsUnsupportedType() {
        assertThatThrownBy(() -> KnowledgeDocumentExtractor.extract(
                        "a.exe", "application/octet-stream", new byte[] {1, 2, 3}, LIMIT))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
        assertThatThrownBy(() -> KnowledgeDocumentExtractor.extract(
                        "old.doc", "application/msword", new byte[] {1, 2, 3}, LIMIT))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("unsupported file type");
    }

    @Test
    void rejectsCorruptDocumentWithParseFailure() {
        assertThatThrownBy(() -> KnowledgeDocumentExtractor.extract(
                        "broken.pdf", "application/pdf", "%PDF-1.4 broken".getBytes(StandardCharsets.UTF_8), LIMIT))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("document parse failed")
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
    }

    @Test
    void rejectsDocumentWithoutExtractableText() {
        String html = "<html><body><script>var onlyScript = 1;</script></body></html>";
        assertThatThrownBy(() -> KnowledgeDocumentExtractor.extract(
                        "empty.html", "text/html", html.getBytes(StandardCharsets.UTF_8), LIMIT))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("no extractable text");
    }

    @Test
    void rejectsContentOverConfiguredLimitWithReadableLimit() {
        assertThatThrownBy(() -> KnowledgeDocumentExtractor.extract(
                        "a.txt", "text/plain", "0123456789".getBytes(StandardCharsets.UTF_8), 4))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("content exceeds 4 bytes");
        assertThat(KnowledgeDocumentExtractor.extract(
                        "a.txt", "text/plain", "x".getBytes(StandardCharsets.UTF_8), 0))
                .isEqualTo("x");
    }

    private static byte[] twoPagePdf() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String text : new String[] {"alpha page one", "beta page two"}) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    stream.newLineAtOffset(50, 700);
                    stream.showText(text);
                    stream.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] docx() throws IOException {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("第一段内容");
            XWPFTable table = doc.createTable(2, 2);
            table.getRow(0).getCell(0).setText("姓名");
            table.getRow(0).getCell(1).setText("年龄");
            table.getRow(1).getCell(0).setText("张三");
            table.getRow(1).getCell(1).setText("30");
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] xlsx() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("产品表");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("名称");
            header.createCell(1).setCellValue("价格");
            Row first = sheet.createRow(1);
            first.createCell(0).setCellValue("苹果");
            first.createCell(1).setCellValue(3.5);
            Row second = sheet.createRow(2);
            second.createCell(0).setCellValue("香蕉");
            second.createCell(1).setCellValue(2);
            workbook.createSheet("空表");
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] pptx() throws IOException {
        try (XMLSlideShow show = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlide first = show.createSlide();
            XSLFTextBox box1 = first.createTextBox();
            box1.setAnchor(new java.awt.Rectangle(50, 50, 300, 100));
            box1.setText("第一页要点");
            XSLFSlide second = show.createSlide();
            XSLFTextBox box2 = second.createTextBox();
            box2.setAnchor(new java.awt.Rectangle(50, 50, 300, 100));
            box2.setText("第二页要点");
            show.write(out);
            return out.toByteArray();
        }
    }
}
