package org.km.llmwiki.ai.ask;

/**
 * 無來源拒答的明文定義（#788）：觸發條件、固定文案與最接近證據標示的單一權威來源。
 *
 * <p>觸發條件（任一成立即明確拒答，狀態 {@link AskStatus#INSUFFICIENT_EVIDENCE}）：
 * <ol>
 *   <li><b>無證據</b>：檢索後合格證據為空，或證據 context 為空。確定性拒答，
 *       不呼叫 provider（{@code AskService} 閘門一）。</li>
 *   <li><b>證據不支撐問題核心</b>：有證據但只能支撐背景、相關主題或部分子問題，
 *       不足以支撐核心答案（provider 判定，{@code AskService} 閘門二；判定標準
 *       明文寫入 grounded answer prompt 契約）。不得以部分回答充當完整回答。</li>
 *   <li><b>引用無法成立</b>：生成內容無法對應到任何一筆
 *       {@code WIKI:<knowledgeId>}／{@code SOURCE_CHUNK:<id>} 引用。此為契約違規，
 *       視為 provider 無效回應（{@link AskStatus#FAILED}），<b>不是拒答</b>——
 *       不得把系統錯誤包裝成誠實拒答。</li>
 * </ol>
 *
 * <p>不觸發拒答：證據支撐核心主張但細節不全——照常回答、只引用實際支撐的部分，
 * 不補寫無來源細節。
 *
 * <p>不做自動 routing／classifier 在檢索前預判不可答；拒答只由上述證據閘門決定。
 * 拒答是正常結果，不是錯誤：不帶 answerText、citations 為空（{@link AskResult}
 * 不變式強制），文案固定、不由 provider 自由生成，避免夾帶無來源內容。
 * 最接近證據可附，但必須以 {@link #CLOSEST_EVIDENCE_LABEL} 明確標示且不列為引用。
 */
public final class NoSourceRefusal {

    /** 固定拒答文案：不由 provider 生成，逐字呈現。 */
    public static final String MESSAGE = "知識庫裡沒有足夠來源回答這個問題。";

    /** 最接近證據的固定標示：明確說明未能支撐回答、且不列為引用。 */
    public static final String CLOSEST_EVIDENCE_LABEL =
            "以下是檢索到最接近的資料，未能支撐回答，不列為引用。";

    private NoSourceRefusal() {
    }
}
