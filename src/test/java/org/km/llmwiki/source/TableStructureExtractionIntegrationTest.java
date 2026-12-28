package org.km.llmwiki.source;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * #795 合成 corpus 契約：HTML／DOCX 表格還原為 Markdown TABLE block、MD 表格
 * 辨識為 TABLE、PDF 表格明確排除（攤平文字、無 TABLE block），且 XHTML 路徑
 * 受 bounded extraction 上限 fail-closed。
 */
@Tag("integration")
class TableStructureExtractionIntegrationTest {

    @TempDir
    Path tempDirectory;

    private final TikaDocumentParser parser = new TikaDocumentParser();

    @Test
    void htmlTableRestoresMarkdownTableBlockWithCaptionEmptyCellAndEscapes() throws Exception {
        Path source = write("report.html", """
                <html><head><title>季度營收</title></head><body>
                <h1>季度營收報告</h1><p>下表彙整三項產品的營收。</p>
                <table><caption>表一：產品營收（萬元）</caption>
                <thead><tr><th>產品</th><th>Q1營收</th><th>Q2營收</th><th>備註</th></tr></thead>
                <tbody>
                <tr><td>Alpha 訂閱</td><td>120</td><td>150</td><td>成長</td></tr>
                <tr><td>Beta 硬體</td><td>80</td><td></td><td>缺值|待補
第二行</td></tr>
                <tr><td colspan="4">合計 Q1 為 400，Q2 已知合計 360。</td></tr>
                </tbody></table>
                <p>結論：Gamma 服務為最大收入來源。</p></body></html>
                """);

        ParsedDocument parsed = parser.parse(source);

        assertThat(parsed.parserVersion()).isEqualTo("structure-v2");
        assertThat(parsed.blocks()).extracting(ParsedBlock::kind).containsExactly(
                ParsedBlockKind.HEADING,
                ParsedBlockKind.PARAGRAPH,
                ParsedBlockKind.CAPTION,
                ParsedBlockKind.TABLE,
                ParsedBlockKind.PARAGRAPH);
        assertThat(parsed.blocks().get(0).headingTitle()).isEqualTo("季度營收報告");
        assertThat(parsed.blocks().get(2).text()).isEqualTo("表一：產品營收（萬元）");
        assertThat(parsed.blocks().get(3).text()).isEqualTo("""
                | 產品 | Q1營收 | Q2營收 | 備註 |
                | --- | --- | --- | --- |
                | Alpha 訂閱 | 120 | 150 | 成長 |
                | Beta 硬體 | 80 |  | 缺值\\|待補 第二行 |
                | 合計 Q1 為 400，Q2 已知合計 360。 |  |  |  |""");
        // content 與 blocks 同源：還原文字含同一張 Markdown 表格。
        assertThat(parsed.content()).contains(parsed.blocks().get(3).text());
        assertThat(parsed.content()).contains("# 季度營收報告");
    }

    @Test
    void htmlNestedTableDegradesToOuterCellText() throws Exception {
        Path source = write("nested.html", """
                <html><body><table>
                <tr><th>項目</th><th>明細</th></tr>
                <tr><td>外層</td><td><table><tr><td>內層一</td><td>內層二</td></tr></table></td></tr>
                </table></body></html>
                """);

        ParsedDocument parsed = parser.parse(source);

        assertThat(parsed.blocks()).extracting(ParsedBlock::kind)
                .containsExactly(ParsedBlockKind.TABLE);
        assertThat(parsed.blocks().get(0).text())
                .contains("| 外層 | 內層一 內層二 |");
    }

    @Test
    void docxTableRestoresMarkdownTableBlockWithEmptyCellPreserved() throws Exception {
        Path source = tempDirectory.resolve("report.docx");
        try (XWPFDocument document = new XWPFDocument()) {
            document.createParagraph().createRun().setText("下表彙整三項產品的營收。");
            XWPFTable table = document.createTable(3, 4);
            String[][] cells = {
                    {"產品", "Q1營收", "Q2營收", "備註"},
                    {"Alpha 訂閱", "120", "150", "成長"},
                    {"Beta 硬體", "80", "", "缺值待補"}};
            for (int row = 0; row < cells.length; row++) {
                for (int column = 0; column < cells[row].length; column++) {
                    table.getRow(row).getCell(column).setText(cells[row][column]);
                }
            }
            document.createParagraph().createRun().setText("結論段落。");
            try (OutputStream output = Files.newOutputStream(source)) {
                document.write(output);
            }
        }

        ParsedDocument parsed = parser.parse(source);

        assertThat(parsed.blocks()).extracting(ParsedBlock::kind).containsExactly(
                ParsedBlockKind.PARAGRAPH,
                ParsedBlockKind.TABLE,
                ParsedBlockKind.PARAGRAPH);
        // 空儲存格保留、Beta 列不被切斷（#794 DOCX 最傷的切列問題）。
        assertThat(parsed.blocks().get(1).text()).isEqualTo("""
                | 產品 | Q1營收 | Q2營收 | 備註 |
                | --- | --- | --- | --- |
                | Alpha 訂閱 | 120 | 150 | 成長 |
                | Beta 硬體 | 80 |  | 缺值待補 |""");
        assertThat(parsed.content()).contains(parsed.blocks().get(1).text());
    }

    @Test
    void markdownTableIsRecognizedAsTableBlockWithTextUnchanged() throws Exception {
        String table = """
                | 產品 | Q1營收 |
                | --- | ---: |
                | Alpha 訂閱 | 120 |
                | Beta 硬體 |  |""";
        Path source = write("notes.md", "# 營收\n\n前言段落。\n\n" + table + "\n\n結論段落。\n");

        ParsedDocument parsed = parser.parse(source);

        assertThat(parsed.blocks()).extracting(ParsedBlock::kind).containsExactly(
                ParsedBlockKind.HEADING,
                ParsedBlockKind.PARAGRAPH,
                ParsedBlockKind.TABLE,
                ParsedBlockKind.PARAGRAPH);
        assertThat(parsed.blocks().get(2).text()).isEqualTo(table);
    }

    @Test
    void pdfTableStaysFlattenedTextWithoutTableBlock() throws Exception {
        Path source = tempDirectory.resolve("report.pdf");
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(72, 720);
                stream.showText("Product Q1 Q2 Note");
                stream.newLineAtOffset(0, -20);
                stream.showText("Alpha 120 150 growth");
                stream.endText();
            }
            document.save(source.toFile());
        }

        ParsedDocument parsed = parser.parse(source);

        assertThat(parsed.content()).contains("Alpha 120 150 growth");
        assertThat(parsed.blocks()).extracting(ParsedBlock::kind)
                .doesNotContain(ParsedBlockKind.TABLE);
    }

    @Test
    void nonTableHtmlKeepsHeadingParagraphAndListStructure() throws Exception {
        Path source = write("page.html", """
                <html><head><title>標題</title></head><body>
                <h1>主標題</h1><p>第一段。</p>
                <ul><li>第一項</li><li>第二項</li></ul>
                <h2>次標題</h2><p>第二段。</p>
                </body></html>
                """);

        ParsedDocument parsed = parser.parse(source);

        assertThat(parsed.blocks()).extracting(ParsedBlock::kind).containsExactly(
                ParsedBlockKind.HEADING,
                ParsedBlockKind.PARAGRAPH,
                ParsedBlockKind.PARAGRAPH,
                ParsedBlockKind.PARAGRAPH,
                ParsedBlockKind.HEADING,
                ParsedBlockKind.PARAGRAPH);
        assertThat(parsed.blocks()).extracting(ParsedBlock::text).containsExactly(
                "# 主標題", "第一段。", "第一項", "第二項", "## 次標題", "第二段。");
        assertThat(parsed.content()).doesNotContain("標題\n\n# 主標題");
    }

    @Test
    void htmlFragmentWithoutBodyTagsStillExtracts() throws Exception {
        Path source = write("fragment.html",
                "<h1>片段標題</h1><table><tr><th>a</th></tr><tr><td>1</td></tr></table>");

        ParsedDocument parsed = parser.parse(source);

        assertThat(parsed.blocks()).extracting(ParsedBlock::kind).containsExactly(
                ParsedBlockKind.HEADING, ParsedBlockKind.TABLE);
        assertThat(parsed.content()).contains("| a |", "| 1 |");
    }

    @Test
    void xhtmlPathFailsClosedOnOutputAndStructureLimits() throws Exception {
        Path source = write("large.html",
                "<html><body><p>" + "字".repeat(500) + "</p></body></html>");
        assertThatThrownBy(() -> parser.parse(source,
                new DocumentParserLimits(100_000, 100, 10_000, 1_000)))
                .isInstanceOf(DocumentParserResourceLimitException.class)
                .extracting(exception -> ((DocumentParserResourceLimitException) exception).resource())
                .isEqualTo(DocumentParserResourceLimitException.Resource.OUTPUT_CHARACTERS);

        Path manyBlocks = write("many.html",
                "<html><body><p>一</p><p>二</p><p>三</p></body></html>");
        assertThatThrownBy(() -> parser.parse(manyBlocks,
                new DocumentParserLimits(100_000, 10_000, 10_000, 2)))
                .isInstanceOf(DocumentParserResourceLimitException.class)
                .extracting(exception -> ((DocumentParserResourceLimitException) exception).resource())
                .isEqualTo(DocumentParserResourceLimitException.Resource.STRUCTURE_BLOCKS);
    }

    private Path write(String fileName, String content) throws Exception {
        Path source = tempDirectory.resolve(fileName);
        Files.writeString(source, content);
        return source;
    }
}
