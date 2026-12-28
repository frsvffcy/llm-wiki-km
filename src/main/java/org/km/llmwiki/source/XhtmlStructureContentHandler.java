package org.km.llmwiki.source;

import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * XHTML 事件流結構擷取（#795）：同一事件流同時產出還原文字與 typed blocks，
 * 兩者同源，預覽文字與引用 chunk 不會不一致。
 *
 * <p>表格還原為 Markdown 表格文字並產 {@link ParsedBlockKind#TABLE} block：
 * 第一列為表頭列（th 與否皆然，DOCX 無 th 區別）、空儲存格保留、儲存格內
 * {@code |} 跳脫為 {@code \|}、換行摺疊為空白、欄數不足的列以空儲存格補齊。
 * caption（或直接位於 table 下的文字）產獨立 {@link ParsedBlockKind#CAPTION} block。
 * Tika XHTML 不保留 colspan／rowspan 屬性，合併儲存格以單格列呈現（限制揭露）。
 * 巢狀表格降級為外層儲存格文字（以空白分隔），不產巢狀 TABLE block。
 *
 * <p>輸出受 {@link DocumentParserLimits} 有界：總字元、block 數與表格儲存格數
 * 任一超限即以 typed {@link DocumentParserResourceLimitException} fail-closed，
 * 不產半成品。
 */
final class XhtmlStructureContentHandler extends DefaultHandler {

    private static final Set<String> SKIPPED_ELEMENTS = Set.of("head", "script", "style");
    private static final Set<String> BLOCK_ELEMENTS = Set.of(
            "p", "div", "li", "blockquote", "pre", "dt", "dd", "figcaption", "summary",
            "address", "section", "article", "header", "footer", "main", "nav", "aside",
            "figure", "ul", "ol", "dl", "hr");

    private final DocumentParserLimits limits;
    private final List<ParsedBlock> blocks = new ArrayList<>();
    private final StringBuilder paragraph = new StringBuilder();

    private int skippedDepth;
    private boolean inBody;
    private int headingLevel;
    private long outputCharacters;
    private long tableCells;

    private TableBuilder table;
    private int tableDepth;

    XhtmlStructureContentHandler(DocumentParserLimits limits) {
        this.limits = limits;
    }

    List<ParsedBlock> blocks() {
        return List.copyOf(blocks);
    }

    /** 還原文字與 blocks 同源：block 文字以空行串接。 */
    String content() {
        StringBuilder content = new StringBuilder();
        for (ParsedBlock block : blocks) {
            if (!content.isEmpty()) {
                content.append("\n\n");
            }
            content.append(block.text());
        }
        return content.toString();
    }

    @Override
    public void startElement(String uri, String localName, String qName, Attributes attributes)
            throws SAXException {
        String element = elementName(localName, qName);
        if (SKIPPED_ELEMENTS.contains(element)) {
            skippedDepth++;
            return;
        }
        if (skippedDepth > 0) {
            return;
        }
        if (element.equals("body")) {
            inBody = true;
            return;
        }
        if (!inBody) {
            return;
        }
        if (tableDepth > 0) {
            startInTable(element);
            return;
        }
        if (element.equals("table")) {
            flushParagraph();
            table = new TableBuilder();
            tableDepth = 1;
            return;
        }
        if (element.length() == 2 && element.charAt(0) == 'h'
                && element.charAt(1) >= '1' && element.charAt(1) <= '6') {
            flushParagraph();
            headingLevel = element.charAt(1) - '0';
            return;
        }
        if (element.equals("br")) {
            paragraph.append('\n');
            return;
        }
        if (element.equals("img")) {
            String alt = attributes.getValue("alt");
            if (alt != null && !alt.isBlank()) {
                paragraph.append(alt.trim());
            }
            return;
        }
        if (BLOCK_ELEMENTS.contains(element)) {
            flushParagraph();
        }
    }

    @Override
    public void endElement(String uri, String localName, String qName) throws SAXException {
        String element = elementName(localName, qName);
        if (SKIPPED_ELEMENTS.contains(element)) {
            skippedDepth = Math.max(0, skippedDepth - 1);
            return;
        }
        if (skippedDepth > 0 || !inBody) {
            return;
        }
        if (element.equals("body")) {
            flushParagraph();
            inBody = false;
            return;
        }
        if (tableDepth > 0) {
            endInTable(element);
            return;
        }
        if (headingLevel > 0 && element.equals("h" + headingLevel)) {
            String title = collapseWhitespace(paragraph.toString());
            paragraph.setLength(0);
            if (!title.isEmpty()) {
                addBlock(ParsedBlockKind.HEADING, headingLevel,
                        "#".repeat(headingLevel) + " " + title, title);
            }
            headingLevel = 0;
            return;
        }
        if (BLOCK_ELEMENTS.contains(element)) {
            flushParagraph();
        }
    }

    @Override
    public void characters(char[] ch, int start, int length) throws SAXException {
        if (skippedDepth > 0 || !inBody) {
            return;
        }
        String text = new String(ch, start, length);
        countOutput(text.length());
        if (tableDepth > 0) {
            table.characters(text);
            return;
        }
        paragraph.append(text);
    }

    private void startInTable(String element) throws SAXException {
        switch (element) {
            case "table" -> tableDepth++;
            case "caption" -> {
                if (tableDepth == 1) {
                    table.startCaption();
                }
            }
            case "tr" -> {
                if (tableDepth == 1) {
                    table.startRow();
                } else {
                    table.characters(" ");
                }
            }
            case "td", "th" -> {
                if (tableDepth > 1) {
                    table.characters(" ");
                } else {
                    tableCells++;
                    if (tableCells > limits.maxStructureBlocks()) {
                        throw limit(DocumentParserResourceLimitException.Resource.STRUCTURE_BLOCKS);
                    }
                    table.startCell();
                }
            }
            case "br" -> table.characters("\n");
            case "p", "div", "li" -> table.characters(" ");
            default -> {
                // inline 元素不改變表格結構
            }
        }
    }

    private void endInTable(String element) throws SAXException {
        switch (element) {
            case "table" -> {
                tableDepth--;
                if (tableDepth == 0) {
                    finishTable();
                } else {
                    table.characters(" ");
                }
            }
            case "caption" -> {
                if (tableDepth == 1) {
                    table.endCaption();
                }
            }
            case "tr" -> {
                if (tableDepth == 1) {
                    table.endRow();
                }
            }
            case "td", "th" -> {
                if (tableDepth == 1) {
                    table.endCell();
                }
            }
            case "p", "div", "li" -> table.characters(" ");
            default -> {
            }
        }
    }

    private void finishTable() throws SAXException {
        String caption = collapseWhitespace(table.captionText());
        List<List<String>> rows = table.rows();
        table = null;
        boolean hasContent = rows.stream().flatMap(List::stream).anyMatch(cell -> !cell.isEmpty());
        if (!caption.isEmpty()) {
            addBlock(ParsedBlockKind.CAPTION, 0, caption, null);
        }
        if (!hasContent) {
            return;
        }
        int columns = rows.stream().mapToInt(List::size).max().orElse(0);
        StringBuilder markdown = new StringBuilder();
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            if (rowIndex > 0) {
                markdown.append('\n');
            }
            List<String> row = rows.get(rowIndex);
            markdown.append('|');
            for (int column = 0; column < columns; column++) {
                String cell = column < row.size() ? row.get(column) : "";
                markdown.append(' ').append(cell).append(" |");
            }
            if (rowIndex == 0) {
                markdown.append('\n').append('|');
                for (int column = 0; column < columns; column++) {
                    markdown.append(" --- |");
                }
            }
        }
        // Markdown 分隔符與分隔列是還原產生的額外字元，同樣計入輸出上限。
        countOutput(markdown.length());
        addBlock(ParsedBlockKind.TABLE, 0, markdown.toString(), null);
    }

    private void flushParagraph() throws SAXException {
        String text = trimBlock(paragraph.toString());
        paragraph.setLength(0);
        if (!text.isEmpty()) {
            addBlock(ParsedBlockKind.PARAGRAPH, 0, text, null);
        }
    }

    private void addBlock(ParsedBlockKind kind, int level, String text, String headingTitle)
            throws SAXException {
        blocks.add(new ParsedBlock(blocks.size() + 1, kind, level, 1, text, headingTitle, null));
        if (blocks.size() > limits.maxStructureBlocks()) {
            throw limit(DocumentParserResourceLimitException.Resource.STRUCTURE_BLOCKS);
        }
    }

    private void countOutput(int characters) throws SAXException {
        outputCharacters += characters;
        if (outputCharacters > limits.maxOutputCharacters()) {
            throw limit(DocumentParserResourceLimitException.Resource.OUTPUT_CHARACTERS);
        }
    }

    private static SAXException limit(DocumentParserResourceLimitException.Resource resource) {
        return new SAXException(new DocumentParserResourceLimitException(resource));
    }

    private static String elementName(String localName, String qName) {
        String name = localName == null || localName.isEmpty() ? qName : localName;
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }

    private static String collapseWhitespace(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }

    private static String trimBlock(String text) {
        return text.replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n[ \\t]+", "\n")
                .replaceAll("\\n{3,}", "\n\n").trim();
    }

    /** 表格事件收集：列／儲存格／caption；巢狀表格文字降級進外層儲存格。 */
    private static final class TableBuilder {
        private final List<List<String>> rows = new ArrayList<>();
        private final StringBuilder caption = new StringBuilder();
        private List<String> currentRow;
        private StringBuilder currentCell;
        private boolean inCaption;

        void startCaption() {
            inCaption = true;
        }

        void endCaption() {
            inCaption = false;
        }

        void startRow() {
            endRow();
            currentRow = new ArrayList<>();
        }

        void endRow() {
            endCell();
            if (currentRow != null && !currentRow.isEmpty()) {
                rows.add(currentRow);
            }
            currentRow = null;
        }

        void startCell() {
            if (currentRow == null) {
                startRow();
            }
            endCell();
            currentCell = new StringBuilder();
        }

        void endCell() {
            if (currentCell != null && currentRow != null) {
                currentRow.add(escapeCell(currentCell.toString()));
            }
            currentCell = null;
        }

        void characters(String text) {
            if (inCaption) {
                caption.append(text);
            } else if (currentCell != null) {
                currentCell.append(text);
            } else if (!text.isBlank()) {
                // 直接位於 table 下的文字（HTML caption 經 Tika 攤平的形狀）視為 caption
                caption.append(text);
            }
        }

        String captionText() {
            return caption.toString();
        }

        List<List<String>> rows() {
            endRow();
            return rows;
        }

        private static String escapeCell(String text) {
            return collapseWhitespace(text).replace("|", "\\|");
        }
    }
}
