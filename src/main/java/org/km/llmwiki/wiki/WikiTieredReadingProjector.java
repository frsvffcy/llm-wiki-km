package org.km.llmwiki.wiki;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 確定性三層閱讀投影器（#745）：只從已驗證的 canonical Markdown 即時切分，
 * 不呼叫 LLM、不寫入任何持久化摘要。同一 contentHash 必產生同一 projection。
 *
 * <p>切分規則：ATX heading（{@code #}～{@code ######}）構成 outline，code fence
 * 內的 {@code #} 不算 heading；L1 以二級 heading 切 section；首段是標題後第一個
 * 非 heading、非空的段落，上限 {@value #FIRST_PARAGRAPH_MAX_CODE_POINTS} code points，
 * 超限截斷並以「…」標示。
 */
public final class WikiTieredReadingProjector {

    static final int FIRST_PARAGRAPH_MAX_CODE_POINTS = 500;

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.+?)\\s*#*\\s*$");
    private static final String FRONTMATTER_SEPARATOR = "\n---\n\n";

    private WikiTieredReadingProjector() {
    }

    public static WikiTieredReadingProjection project(StoredPublishedWiki page,
                                                      String canonicalMarkdown,
                                                      String searchableContent,
                                                      WikiReadingTier tier) {
        List<WikiTieredReadingProjection.OutlineEntry> outline = outline(searchableContent);
        String firstParagraph = firstParagraph(searchableContent);
        List<WikiTieredReadingProjection.Section> sections = tier == WikiReadingTier.L0
                ? List.of() : sections(searchableContent);
        String markdown = tier == WikiReadingTier.L2 ? searchableContent : null;
        return new WikiTieredReadingProjection(page.knowledgeId(), page.title(), page.pageType(),
                page.revision(), page.contentHash(), page.updatedAt(), tier,
                summary(canonicalMarkdown), outline, firstParagraph, sections, markdown);
    }

    /** frontmatter 的受控 summary 欄位；舊頁未寫入時回 null，不視為錯誤。 */
    public static String summary(String canonicalMarkdown) {
        int separator = canonicalMarkdown.indexOf(FRONTMATTER_SEPARATOR);
        if (!canonicalMarkdown.startsWith("---\n") || separator < 0) {
            return null;
        }
        for (String line : canonicalMarkdown.substring(4, separator).split("\n", -1)) {
            if (line.startsWith("summary: ")) {
                return unquote(line.substring("summary: ".length()).strip());
            }
        }
        return null;
    }

    public static List<WikiTieredReadingProjection.OutlineEntry> outline(String body) {
        List<WikiTieredReadingProjection.OutlineEntry> outline = new ArrayList<>();
        boolean inFence = false;
        for (String line : body.split("\n", -1)) {
            if (isFence(line)) {
                inFence = !inFence;
                continue;
            }
            if (inFence) {
                continue;
            }
            Matcher matcher = HEADING.matcher(line);
            if (matcher.matches()) {
                outline.add(new WikiTieredReadingProjection.OutlineEntry(
                        matcher.group(1).length(), matcher.group(2).strip()));
            }
        }
        return List.copyOf(outline);
    }

    static String firstParagraph(String body) {
        boolean inFence = false;
        StringBuilder paragraph = new StringBuilder();
        for (String line : body.split("\n", -1)) {
            if (isFence(line)) {
                if (paragraph.length() > 0) {
                    break;
                }
                inFence = !inFence;
                continue;
            }
            if (inFence || HEADING.matcher(line).matches()) {
                if (paragraph.length() > 0) {
                    break;
                }
                continue;
            }
            if (line.isBlank()) {
                if (paragraph.length() > 0) {
                    break;
                }
                continue;
            }
            if (paragraph.length() > 0) {
                paragraph.append('\n');
            }
            paragraph.append(line.strip());
        }
        if (paragraph.length() == 0) {
            return null;
        }
        String text = paragraph.toString();
        if (text.codePointCount(0, text.length()) <= FIRST_PARAGRAPH_MAX_CODE_POINTS) {
            return text;
        }
        int end = text.offsetByCodePoints(0, FIRST_PARAGRAPH_MAX_CODE_POINTS);
        return text.substring(0, end) + "…";
    }

    static List<WikiTieredReadingProjection.Section> sections(String body) {
        List<WikiTieredReadingProjection.Section> sections = new ArrayList<>();
        String heading = null;
        StringBuilder content = new StringBuilder();
        boolean inFence = false;
        boolean seenTitle = false;
        for (String line : body.split("\n", -1)) {
            if (isFence(line)) {
                inFence = !inFence;
                content.append(line).append('\n');
                continue;
            }
            Matcher matcher = inFence ? null : HEADING.matcher(line);
            if (matcher != null && matcher.matches() && matcher.group(1).length() == 1
                    && !seenTitle && heading == null && content.toString().isBlank()) {
                // 頁面標題不進 section 內容；標題已由 projection 的 title 欄位承載。
                seenTitle = true;
                continue;
            }
            if (matcher != null && matcher.matches() && matcher.group(1).length() == 2) {
                addSection(sections, heading, content);
                heading = matcher.group(2).strip();
                content = new StringBuilder();
                continue;
            }
            content.append(line).append('\n');
        }
        addSection(sections, heading, content);
        return List.copyOf(sections);
    }

    private static void addSection(List<WikiTieredReadingProjection.Section> sections,
                                   String heading, StringBuilder content) {
        String text = content.toString().strip();
        if (heading == null && text.isEmpty()) {
            return;
        }
        sections.add(new WikiTieredReadingProjection.Section(heading, text));
    }

    private static boolean isFence(String line) {
        String stripped = line.stripLeading();
        return stripped.startsWith("```") || stripped.startsWith("~~~");
    }

    private static String unquote(String value) {
        if (value.length() < 2 || !value.startsWith("\"") || !value.endsWith("\"")) {
            return value.isEmpty() ? null : value;
        }
        String inner = value.substring(1, value.length() - 1);
        StringBuilder result = new StringBuilder(inner.length());
        for (int i = 0; i < inner.length(); i++) {
            char current = inner.charAt(i);
            if (current == '\\' && i + 1 < inner.length()) {
                char next = inner.charAt(++i);
                result.append(next == 'n' ? '\n' : next);
            } else {
                result.append(current);
            }
        }
        String unquoted = result.toString();
        return unquoted.isBlank() ? null : unquoted;
    }
}
