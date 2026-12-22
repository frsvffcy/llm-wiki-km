package org.km.llmwiki.wiki;

import java.util.List;

/**
 * One Published Wiki page for reading: canonical metadata plus the hash-validated body
 * content (front matter stripped). Markdown is rendered by the Browser as inert text.
 * {@code summary}（舊頁為 null）與 {@code outline} 為 #745 additive 欄位，
 * 與三層閱讀 projection 共用同一確定性切分。{@code standingQuestion} 為 #747
 * additive 欄位：頁面源自 Ask ingress 時的原始問題（供一鍵重問預填），
 * 非 Ask 來源為 null。{@code links} 為 #762 additive 欄位：內文 wikilink 的
 * 後端解析結果（目標未發布或重複標題歧義時 knowledgeId 為 null），
 * Browser 只依此呈現可導覽或不可導覽，不自行解析連結目標。
 */
public record PublishedWikiPage(long id, String knowledgeId, String title, WikiPageType pageType,
                                int revision, String contentHash, String updatedAt, String markdown,
                                String summary,
                                List<WikiTieredReadingProjection.OutlineEntry> outline,
                                String standingQuestion,
                                List<WikiLinkResolution> links) {

    public PublishedWikiPage {
        outline = outline == null ? List.of() : List.copyOf(outline);
        links = links == null ? List.of() : List.copyOf(links);
    }

    public static PublishedWikiPage of(StoredPublishedWiki page, String searchableContent,
                                       String summary,
                                       List<WikiTieredReadingProjection.OutlineEntry> outline,
                                       String standingQuestion,
                                       List<WikiLinkResolution> links) {
        return new PublishedWikiPage(page.id(), page.knowledgeId(), page.title(), page.pageType(),
                page.revision(), page.contentHash(), page.updatedAt(), searchableContent,
                summary, outline, standingQuestion, links);
    }
}
