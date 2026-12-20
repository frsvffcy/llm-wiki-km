package org.km.llmwiki.wiki;

/**
 * 知識缺口標記只接受證據不足（INSUFFICIENT_EVIDENCE）的結果；provider 類
 * 失敗與已回答結果屬營運或非缺口訊號，typed 拒絕且不持久化（#749）。
 */
public class KnowledgeGapNotEligibleException extends RuntimeException {

    public KnowledgeGapNotEligibleException(String outcome) {
        super("knowledge gap marking requires INSUFFICIENT_EVIDENCE outcome: " + outcome);
    }
}
