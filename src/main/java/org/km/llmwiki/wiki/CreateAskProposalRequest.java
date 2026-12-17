package org.km.llmwiki.wiki;

import java.util.List;

/**
 * Explicit human request to turn one Ask result into a governed Proposal (#374). The
 * Ask itself stays read-only; this is the separate, user-triggered mutation command.
 *
 * <p>#747: {@code targetKnowledgeId} 是可選的常駐問題更新目標。缺席（null）維持
 * CREATE 新頁；提供時 ingress 建立指定 target 的 MERGE proposal，經既有
 * Proposal → Draft → Human Review → Publish 更新既有已發布頁，不產生重複頁。
 * target 只由後端依目前 workspace 重新驗證，Browser 傳入值不是授權。
 */
public record CreateAskProposalRequest(String question, String answerText, String provider,
                                       String model, List<AskCitationInput> citations,
                                       String targetKnowledgeId) {

    /** 相容建構子：未指定 target 時維持 #374 的 CREATE 行為。 */
    public CreateAskProposalRequest(String question, String answerText, String provider,
                                    String model, List<AskCitationInput> citations) {
        this(question, answerText, provider, model, citations, null);
    }
}
