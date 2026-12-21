package org.km.llmwiki.wiki;

/**
 * 單一已發布頁面的衍生證據計數（#753，吸收 #735 第 1 點）：跨該頁全部已發布
 * draft，沿 proposal_evidence 推導的 distinct source chunk／document 數。
 *
 * <p>這是唯讀衍生投影（derived），不是持久化真相：不寫入任何表或 frontmatter，
 * 每次 lint 即時重算。計數只表示「發布時引用過多少證據」，不代表證據目前仍有效
 * （來源狀態另由 SOURCE_SUPERSEDED／SOURCE_RETRACTED finding 浮現），也不做信心
 * 衰減或自動降級。
 */
public record VaultLintPageEvidence(String knowledgeId, int derivedEvidenceChunkCount,
                                    int derivedEvidenceDocumentCount) {

    public VaultLintPageEvidence {
        if (knowledgeId == null || knowledgeId.isBlank()) {
            throw new IllegalArgumentException("evidence knowledgeId is required");
        }
        if (derivedEvidenceChunkCount < 0 || derivedEvidenceDocumentCount < 0) {
            throw new IllegalArgumentException("derived evidence counts must not be negative");
        }
    }
}
