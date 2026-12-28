package org.km.llmwiki.source;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Application-owned segmentation of parser flat text into typed structural blocks.
 *
 * <p>The segmentation rules (page separators, blank-line paragraph boundaries, Markdown
 * heading detection, boundary whitespace trimming) are the exact rules the current chunker
 * has always applied to flat text; materializing them as typed blocks at the parser boundary
 * removes the need for every chunking policy to reverse-engineer structure from text.
 * Markdown tables (header row + delimiter row with matching cell counts, #795) are
 * recognized as {@link ParsedBlockKind#TABLE} blocks with their text unchanged; the
 * segmenter never invents FIGURE/CAPTION kinds a flat-text parser cannot observe and
 * never fabricates bounding boxes.
 */
final class FlatTextStructureSegmenter {

    static final Pattern PARAGRAPH_BOUNDARY =
            Pattern.compile("(?:\\r\\n|\\r|\\n)[\\t ]*(?:\\r\\n|\\r|\\n)+");
    static final Pattern MARKDOWN_HEADING =
            Pattern.compile("^[\\t ]{0,3}(#{1,6})[\\t ]+(.+?)[\\t ]*#*[\\t ]*$");
    private static final Pattern TABLE_DELIMITER_CELL =
            Pattern.compile("^[\\t ]*:?-{1,}:?[\\t ]*$");

    private FlatTextStructureSegmenter() {
    }

    static List<ParsedBlock> segment(String content, int maxBlocks)
            throws DocumentParserResourceLimitException {
        List<ParsedBlock> blocks = new ArrayList<>();
        String[] pages = content.split("\\f", -1);
        for (int pageIndex = 0; pageIndex < pages.length; pageIndex++) {
            for (String paragraph : PARAGRAPH_BOUNDARY.split(pages[pageIndex])) {
                String block = trimBoundaryWhitespace(paragraph);
                if (block.isEmpty()) {
                    continue;
                }
                for (Segment segment : splitTableSegments(block)) {
                    blocks.add(toBlock(blocks.size() + 1, segment, pageIndex + 1));
                    if (blocks.size() > maxBlocks) {
                        throw new DocumentParserResourceLimitException(
                                DocumentParserResourceLimitException.Resource.STRUCTURE_BLOCKS);
                    }
                }
            }
        }
        return List.copyOf(blocks);
    }

    /**
     * Splits one blank-line block into text and Markdown table segments. A table starts
     * at a header row immediately followed by a delimiter row whose cell count matches
     * the header, and continues while lines contain a pipe. Text before and after the
     * table stays its own segment; table text is preserved verbatim.
     */
    private static List<Segment> splitTableSegments(String block) {
        String[] lines = block.split("\\r\\n|\\r|\\n", -1);
        List<Segment> segments = new ArrayList<>();
        int index = 0;
        while (index < lines.length) {
            int tableStart = findTableStart(lines, index);
            if (tableStart < 0) {
                addTextSegment(segments, lines, index, lines.length);
                break;
            }
            addTextSegment(segments, lines, index, tableStart);
            int tableEnd = tableStart + 2;
            while (tableEnd < lines.length && lines[tableEnd].contains("|")
                    && !lines[tableEnd].isBlank()) {
                tableEnd++;
            }
            segments.add(new Segment(true, String.join("\n",
                    java.util.Arrays.copyOfRange(lines, tableStart, tableEnd))));
            index = tableEnd;
        }
        return segments;
    }

    private static int findTableStart(String[] lines, int from) {
        for (int index = from; index + 1 < lines.length; index++) {
            if (isTableHeader(lines[index], lines[index + 1])) {
                return index;
            }
        }
        return -1;
    }

    private static boolean isTableHeader(String headerLine, String delimiterLine) {
        if (!headerLine.contains("|") || !delimiterLine.contains("-")) {
            return false;
        }
        List<String> headerCells = splitCells(headerLine);
        List<String> delimiterCells = splitCells(delimiterLine);
        if (headerCells.isEmpty() || headerCells.size() != delimiterCells.size()) {
            return false;
        }
        return delimiterCells.stream()
                .allMatch(cell -> TABLE_DELIMITER_CELL.matcher(cell).matches());
    }

    /** Splits a Markdown table row into cells, honoring {@code \|} escapes. */
    static List<String> splitCells(String line) {
        String trimmed = line.trim();
        if (trimmed.startsWith("|")) {
            trimmed = trimmed.substring(1);
        }
        if (trimmed.endsWith("|") && !trimmed.endsWith("\\|")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        for (int index = 0; index < trimmed.length(); index++) {
            char character = trimmed.charAt(index);
            if (character == '\\' && index + 1 < trimmed.length()
                    && trimmed.charAt(index + 1) == '|') {
                cell.append("\\|");
                index++;
            } else if (character == '|') {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(character);
            }
        }
        cells.add(cell.toString());
        return cells;
    }

    private static void addTextSegment(List<Segment> segments, String[] lines, int from, int to) {
        if (from >= to) {
            return;
        }
        String text = trimBoundaryWhitespace(String.join("\n",
                java.util.Arrays.copyOfRange(lines, from, to)));
        if (!text.isEmpty()) {
            segments.add(new Segment(false, text));
        }
    }

    private static ParsedBlock toBlock(int ordinal, Segment segment, int pageNo) {
        if (segment.table()) {
            return new ParsedBlock(ordinal, ParsedBlockKind.TABLE, 0, pageNo, segment.text(),
                    null, null);
        }
        Matcher heading = MARKDOWN_HEADING.matcher(segment.text());
        if (heading.matches()) {
            return new ParsedBlock(ordinal, ParsedBlockKind.HEADING, heading.group(1).length(),
                    pageNo, segment.text(), heading.group(2), null);
        }
        return new ParsedBlock(ordinal, ParsedBlockKind.PARAGRAPH, 0, pageNo, segment.text(),
                null, null);
    }

    private static String trimBoundaryWhitespace(String content) {
        return content.replaceFirst("^[\\s&&[^\\f]]+", "")
                .replaceFirst("[\\s&&[^\\f]]+$", "");
    }

    private record Segment(boolean table, String text) {
    }
}
