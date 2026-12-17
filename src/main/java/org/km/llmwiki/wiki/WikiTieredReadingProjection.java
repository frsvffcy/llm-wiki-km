package org.km.llmwiki.wiki;

import java.util.List;

/**
 * 已發布 Wiki 頁面的三層閱讀 projection（#745）。以 revision／contentHash 綁定
 * canonical 內容、即時產生；不新增持久化摘要真相，引用身分維持
 * {@code WIKI:<knowledgeId>}。
 *
 * <p>欄位依層級出現：L0 帶 {@code summary}（舊頁無 summary 時為 null）、
 * {@code outline} 與 {@code firstParagraph}；L1 另帶 {@code sections}；
 * L2 另帶全文 {@code markdown}。未達層級的欄位為 null／空清單，
 * 呼叫端不得把缺席解讀為內容不存在。
 */
public record WikiTieredReadingProjection(
        String knowledgeId,
        String title,
        WikiPageType pageType,
        int revision,
        String contentHash,
        String updatedAt,
        WikiReadingTier tier,
        String summary,
        List<OutlineEntry> outline,
        String firstParagraph,
        List<Section> sections,
        String markdown) {

    public WikiTieredReadingProjection {
        outline = outline == null ? List.of() : List.copyOf(outline);
        sections = sections == null ? List.of() : List.copyOf(sections);
    }

    /** 大綱項目：ATX heading 的層級（1～6）與文字。 */
    public record OutlineEntry(int level, String heading) {
    }

    /** L1 section：以二級 heading 切分；首個二級 heading 前的內容 heading 為 null。 */
    public record Section(String heading, String content) {
    }
}
