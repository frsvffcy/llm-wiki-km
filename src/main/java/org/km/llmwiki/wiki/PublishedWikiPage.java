package org.km.llmwiki.wiki;

import java.util.List;

/**
 * One Published Wiki page for reading: canonical metadata plus the hash-validated body
 * content (front matter stripped). Markdown is rendered by the Browser as inert text.
 * {@code summary}（舊頁為 null）與 {@code outline} 為 #745 additive 欄位，
 * 與三層閱讀 projection 共用同一確定性切分。
 */
public record PublishedWikiPage(long id, String knowledgeId, String title, WikiPageType pageType,
                                int revision, String contentHash, String updatedAt, String markdown,
                                String summary,
                                List<WikiTieredReadingProjection.OutlineEntry> outline) {

    public PublishedWikiPage {
        outline = outline == null ? List.of() : List.copyOf(outline);
    }

    public static PublishedWikiPage of(StoredPublishedWiki page, String searchableContent,
                                       String summary,
                                       List<WikiTieredReadingProjection.OutlineEntry> outline) {
        return new PublishedWikiPage(page.id(), page.knowledgeId(), page.title(), page.pageType(),
                page.revision(), page.contentHash(), page.updatedAt(), searchableContent,
                summary, outline);
    }
}
