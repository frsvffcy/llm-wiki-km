import { createDynamicPanelFocus } from "./dynamic-panel-focus.js";
import { clearSourceChunkInspector, inspectSourceChunk } from "./source-chunk-inspector-ui.js";
const RETRIEVAL_MODES = Object.freeze([
  { value: "HYBRID_FTS", label: "知識與來源文件（全文搜尋）" },
  { value: "WIKI_ONLY", label: "僅知識" },
  { value: "SOURCE_ONLY", label: "僅來源文件" },
  { value: "SEMANTIC_WIKI", label: "知識語意搜尋" },
  { value: "SEMANTIC_SOURCE", label: "來源文件語意搜尋" },
  { value: "HYBRID_VECTOR", label: "知識與來源文件（語意混合）" },
  { value: "HYBRID_GRAPH", label: "知識與來源文件（圖譜增強）" }
]);

// A document scope owns the corpus. The public mode values remain unchanged for REST
// compatibility, but the browser deliberately describes only the strategy that still varies
// inside the selected document; it must never suggest that Wiki content is searched.
const SCOPED_RETRIEVAL_MODES = Object.freeze([
  { value: "HYBRID_FTS", label: "此文件（全文策略）" },
  { value: "WIKI_ONLY", label: "此文件（全文策略）" },
  { value: "SOURCE_ONLY", label: "此文件（全文策略）" },
  { value: "SEMANTIC_WIKI", label: "此文件（語意策略）" },
  { value: "SEMANTIC_SOURCE", label: "此文件（語意策略）" },
  { value: "HYBRID_VECTOR", label: "此文件（全文＋向量策略）" },
  { value: "HYBRID_GRAPH", label: "此文件（全文＋向量＋圖譜策略）" }
]);

const ERROR_MESSAGES = Object.freeze({
  INVALID_REQUEST: ["問題格式不正確", "請輸入問題後再試一次。"],
  ANSWER_REQUEST_REJECTED: ["問題格式不正確", "請確認問題內容後再試一次。"],
  ASK_DOCUMENT_SCOPE_INVALID: ["這份文件目前無法提問", "文件已失效、移除或尚未準備完成；請重新選擇文件，或改問整個知識庫。"],
  ASK_DOCUMENT_SCOPE_STALE: ["這份文件需要重新處理", "文件的搜尋索引已過期；請重新處理文件，或改問整個知識庫。"],
  NO_ACTIVE_WORKSPACE: ["尚未開啟知識庫", "請先在本機應用程式中建立或開啟目前工作區。"],
  RETRIEVAL_UNAVAILABLE: ["搜尋服務暫時無法使用", "目前無法取得已索引的知識內容，請稍後再試。"],
  RETRIEVAL_VECTOR_UNAVAILABLE: ["語意搜尋暫時無法使用", "目前無法使用語意搜尋能力，請稍後再試或改用全文搜尋。"],
  ANSWER_PROVIDER_NOT_CONFIGURED: ["尚未設定回答服務", "回答服務預設未啟用。請依快速入門「提問前的一次性設定」設定 ANSWER_PROVIDER_ENABLED 等後端環境變數，重新啟動後再試。"],
  ANSWER_PROVIDER_AUTHENTICATION_FAILED: ["回答服務驗證失敗", "回答服務目前無法驗證請求，請檢查後端環境變數中的金鑰設定與伺服器端紀錄。"],
  ANSWER_PROVIDER_RATE_LIMITED: ["回答服務目前忙碌", "已達回答服務的使用限制，請稍後再試。"],
  ANSWER_PROVIDER_UNAVAILABLE: ["回答服務暫時無法使用", "回答服務目前沒有回應，請稍後再試。"],
  ANSWER_PROVIDER_SERVER_FAILURE: ["回答服務發生問題", "回答服務目前無法完成請求，請稍後再試。"],
  ANSWER_PROVIDER_INVALID_RESPONSE: ["回答服務回應無效", "這次回答未能通過安全驗證，請稍後再試。"]
});

const GENERIC_ERROR = ["無法取得回答", "發生未預期的問題，請稍後再試。"];

export function validateQuestion(question) {
  return typeof question === "string" && question.trim() ? null : "請先輸入問題。";
}

export function errorMessage(error) {
  const code = error && typeof error.code === "string" ? error.code : "";
  const [title, message] = ERROR_MESSAGES[code] || GENERIC_ERROR;
  return { title, message };
}

function text(value) {
  return value === null || value === undefined ? "" : String(value);
}

function detail(label, value) {
  const valueText = text(value);
  return valueText ? `${label}：${valueText}` : "";
}

// #751: datetime-local 輸入轉 ISO instant；留空或無效回 null（不過濾），
// 後端仍會 fail-closed 驗證範圍。
export function systemTimeBound(input) {
  const value = input && typeof input.value === "string" ? input.value.trim() : "";
  if (!value) return null;
  const parsed = new Date(value);
  return Number.isNaN(parsed.getTime()) ? null : parsed.toISOString();
}

function provenanceTitle(provenance) {
  if (!provenance) return "未命名來源";
  return provenance.type === "WIKI"
    ? text(provenance.title) || "知識頁面"
    : text(provenance.documentName) || "來源文件";
}

function provenanceDetails(provenance) {
  if (!provenance) return [];
  if (provenance.type === "WIKI") {
    return [
      detail("路徑", provenance.path),
      detail("版本", provenance.revision),
      detail("發布時間（系統）", provenance.publishedAt)
    ].filter(Boolean);
  }
  return [
    detail("頁碼", provenance.pageNo),
    detail("節次", provenance.section),
    detail("標題路徑", provenance.headingPath),
    detail("片段編號", provenance.chunkNo),
    detail("入庫時間（系統）", provenance.ingestedAt),
    provenance.textSource === "OCR"
      ? detail("文字來源", typeof provenance.ocrAverageConfidence === "number"
          ? `OCR 辨識文字（平均信心 ${provenance.ocrAverageConfidence.toFixed(1)}）`
          : "OCR 辨識文字")
      : ""
  ].filter(Boolean);
}

function appendTextElement(documentRef, parent, tag, className, value) {
  const node = documentRef.createElement(tag);
  if (className) node.className = className;
  node.textContent = text(value);
  parent.append(node);
  return node;
}

function isValidAnsweredPayload(data) {
  return data.status === "ANSWERED"
    && typeof data.answer === "string"
    && data.answer.trim().length > 0
    && Array.isArray(data.citations)
    && data.citations.length >= 1;
}

function formatReductionRatio(value) {
  return typeof value === "number" && Number.isFinite(value) && value >= 0 && value <= 1
    ? `${(value * 100).toFixed(1)}%`
    : "—";
}

function formatBoolean(value) {
  return value === true ? "是" : value === false ? "否" : "—";
}

function formatCount(value) {
  return Number.isSafeInteger(value) && value >= 0 ? String(value) : "—";
}

function formatLatencyMs(value) {
  return Number.isSafeInteger(value) && value >= 0 ? `${value} ms` : "—";
}

function formatSafeString(value) {
  return typeof value === "string" && /^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/.test(value)
    ? value : "—";
}

function formatProjectionFailureType(value) {
  // #778：診斷 enum 中文化，typed code 對應不變；未知值不漏英文原樣。
  return {
    INVALID_POLICY: "壓縮政策無效",
    PROJECTION_INVARIANT_VIOLATION: "壓縮結果違反不變條件",
    PROJECTION_LIMIT_EXCEEDED: "壓縮超出上限",
    UNSUPPORTED_CONTENT_KIND: "不支援的內容種類"
  }[value] || "—";
}

function formatProjectionKinds(distribution) {
  if (!distribution || typeof distribution !== "object") return "—";
  const labels = { VERBATIM: "原文保留", NO_OP: "未壓縮",
    EXTRACTIVE: "擷取重點", TRUNCATED: "已截斷" };
  const parts = Object.keys(labels)
    .filter(kind => Number.isSafeInteger(distribution[kind]) && distribution[kind] > 0)
    .map(kind => `${labels[kind]} ${distribution[kind]}`);
  return parts.length > 0 ? parts.join(" · ") : "—";
}

function formatProviderUsageStatus(status) {
  return {
    NOT_ATTEMPTED: "尚未呼叫",
    AVAILABLE: "已取得",
    UNAVAILABLE: "未提供"
  }[status] || "—";
}

function retrievalStrategyLabel(strategy) {
  return {
    LEXICAL: "全文策略",
    SEMANTIC: "語意策略",
    HYBRID: "全文＋向量策略",
    FUSED: "全文＋向量＋圖譜策略"
  }[strategy] || "—";
}

function egressDestinationLabel(destination) {
  return {
    DISABLED: "AI 未啟用",
    LOCAL_LOOPBACK: "本機 AI",
    REMOTE_SECURE: "遠端安全連線",
    REMOTE_INSECURE_OPT_IN: "遠端明文連線（已明確開啟）",
    UNAVAILABLE_OR_INVALID: "AI 設定不可用"
  }[destination] || "AI 設定不可用";
}

function egressPurposeLabel(purpose) {
  return {
    ANSWER: "回答提供者",
    EMBEDDING: "向量嵌入提供者",
    QUERY_REWRITE: "查詢改寫提供者"
  }[purpose] || "AI 提供者";
}

function egressCategoryLabel(category) {
  return {
    QUESTION_TEXT: "使用者問題文字",
    EVIDENCE_CONTEXT_REPRESENTATION: "已通過驗證的證據所衍生的上下文表示",
    INSTRUCTION_CONTEXT: "應用程式內建的指示脈絡",
    GENERATION_SETTINGS: "生成參數（不含機密）",
    PROVIDER_RESPONSE_METADATA: "回答與使用量中繼資料",
    EMBEDDING_INPUT_REPRESENTATION: "經挑選的文本表示",
    QUERY_REWRITE_INPUT: "原始查詢與受保護的精確詞",
    QUERY_REWRITE_RESPONSE_METADATA: "查詢改寫與使用量中繼資料"
  }[category] || category;
}

function egressRows(descriptor) {
  const rows = [
    ["用途", egressPurposeLabel(descriptor.purpose)],
    ["資料去向", egressDestinationLabel(descriptor.destinationClass)]
  ];
  if (descriptor.providerType) rows.push(["提供者類型", descriptor.providerType]);
  if (descriptor.modelDisplayName) rows.push(["模型名稱", descriptor.modelDisplayName]);
  const categories = (descriptor.egressCategories || []).map(egressCategoryLabel);
  rows.push(["可能送出的資料類型", categories.length > 0 ? categories.join("、") : "無"]);
  return rows;
}

// #766：揭露不可得時不得靜默消失——顯示可見警告說明無法確認去向；
// 警告不阻擋提問，但使用者是在知情下送出。
function renderEgressUnavailable(elements, documentRef) {
  elements.aiEgressLabel.textContent = "AI 設定不可用";
  elements.aiEgress.className = "ai-egress ai-egress--unavailable";
  elements.aiEgress.hidden = false;
  const wrapper = documentRef.createElement("div");
  wrapper.className = "ai-egress-metric";
  const title = documentRef.createElement("dt");
  title.textContent = "資料去向";
  const content = documentRef.createElement("dd");
  content.textContent =
    "無法取得 AI 資料傳輸揭露，無法確認問題與證據的去向；提問仍可送出。";
  wrapper.append(title, content);
  elements.aiEgressDetail.replaceChildren(wrapper);
}

/**
 * Loads the application-owned provider egress disclosure and renders a low-noise trust
 * indicator next to the Ask input. Renders safe text only: no endpoints, no credentials, no
 * raw provider details. Configuration-level destination is not an execution fact; the answer
 * execution's actual provider usage is shown separately in the context diagnostics.
 */
export async function loadAiEgress(elements, fetchImpl = fetch, documentRef = document) {
  if (!elements.aiEgress || !elements.aiEgressLabel || !elements.aiEgressDetail) return;
  try {
    const response = await fetchImpl("/api/v1/system/ai-provider-egress", {
      headers: { Accept: "application/json" }
    });
    if (!response.ok) {
      renderEgressUnavailable(elements, documentRef);
      return;
    }
    const payload = await response.json();
    const descriptors = (Array.isArray(payload && payload.data) ? payload.data : [])
      .filter(item => item && item.destinationClass);
    if (descriptors.length === 0) {
      renderEgressUnavailable(elements, documentRef);
      return;
    }
    const byPurpose = new Map(descriptors.map(item => [item.purpose, item]));
    const answer = byPurpose.get("ANSWER") || descriptors[0];
    // The collapsed headline must never hide the most severe boundary (e.g. answer local but
    // embedding remote insecure); it always surfaces the worst destination across both.
    const worst = descriptors
      .reduce((severe, item) => egressSeverity(item.destinationClass) >
              egressSeverity(severe.destinationClass) ? item : severe, answer);
    elements.aiEgressLabel.textContent = egressDestinationLabel(worst.destinationClass);
    elements.aiEgress.className = "ai-egress "
        + egressDestinationClass(worst.destinationClass);
    elements.aiEgress.hidden = false;

    const rows = [];
    descriptors.forEach(descriptor => {
      egressRows(descriptor).forEach(([labelText, value]) => {
        const prefix = { ANSWER: "回答", EMBEDDING: "向量嵌入", QUERY_REWRITE: "查詢改寫" }
          [descriptor.purpose] || "AI";
        rows.push([`${prefix} · ${labelText}`, value]);
      });
    });
    rows.push(["本次執行是否實際呼叫提供者", "見回答結果的上下文與執行診斷（提供者使用情況）"]);
    elements.aiEgressDetail.replaceChildren(
      ...rows.map(([labelText, value]) => {
        const wrapper = documentRef.createElement("div");
        wrapper.className = "ai-egress-metric";
        const title = documentRef.createElement("dt");
        title.textContent = labelText;
        const content = documentRef.createElement("dd");
        content.textContent = value;
        wrapper.append(title, content);
        return wrapper;
      }));
  } catch (error) {
    // A network failure must never block asking or leak details, but the missing
    // disclosure stays visible (#766) instead of silently disappearing.
    renderEgressUnavailable(elements, documentRef);
  }
}

function egressSeverity(destination) {
  return {
    REMOTE_INSECURE_OPT_IN: 4,
    UNAVAILABLE_OR_INVALID: 3,
    REMOTE_SECURE: 2,
    LOCAL_LOOPBACK: 1,
    DISABLED: 0
  }[destination] || 0;
}

function egressDestinationClass(destination) {
  if (destination === "REMOTE_INSECURE_OPT_IN") return "ai-egress--insecure";
  if (destination === "REMOTE_SECURE") return "ai-egress--remote";
  if (destination === "LOCAL_LOOPBACK") return "ai-egress--local";
  return "ai-egress--off";
}

function appendDiagnosticMetric(documentRef, list, label, value) {
  const row = documentRef.createElement("div");
  row.className = "context-diagnostic-item";
  appendTextElement(documentRef, row, "dt", "context-diagnostic-label", label);
  appendTextElement(documentRef, row, "dd", "context-diagnostic-value", value);
  list.append(row);
}

function clearContextDiagnostics(elements) {
  if (elements.contextDiagnostics) elements.contextDiagnostics.hidden = true;
  if (elements.contextDiagnosticsList) elements.contextDiagnosticsList.replaceChildren();
}

function renderContextDiagnostics(elements, executionMetadata, documentRef) {
  clearContextDiagnostics(elements);
  if (!elements.contextDiagnostics || !elements.contextDiagnosticsList) return;
  const diagnostics = executionMetadata && executionMetadata.contextDiagnostics;
  if (!diagnostics || typeof diagnostics !== "object" || Array.isArray(diagnostics)) return;

  const metrics = [
    ["檢索證據", formatCount(diagnostics.retrievedEvidenceCount)],
    ["通過納入檢查的證據", formatCount(diagnostics.admittedEvidenceCount)],
    ["回答上下文區塊", formatCount(diagnostics.answerContextBlockCount)],
    ["原始字元數（code points）", formatCount(diagnostics.originalCodePoints)],
    ["打包後字元數（code points）", formatCount(diagnostics.packedCodePoints)],
    ["投影後字元數（code points）", formatCount(diagnostics.projectedCodePoints)],
    ["縮減比例", formatReductionRatio(diagnostics.reductionRatio)],
    ["基準已截斷", formatBoolean(diagnostics.truncated)],
    ["已壓縮", formatBoolean(diagnostics.compacted)],
    ["上下文政策", formatSafeString(diagnostics.contextPolicyVersion)],
    ["投影類型", formatProjectionKinds(diagnostics.projectionKindDistribution)],
    ["投影回退", formatBoolean(diagnostics.projectionFallbackUsed)],
    ["投影失敗類型", formatProjectionFailureType(diagnostics.projectionFailureType)],
    ["投影延遲", formatLatencyMs(diagnostics.projectionLatencyMs)],
    ["回答延遲", formatLatencyMs(diagnostics.answerLatencyMs)],
    ["提供者使用情況", formatProviderUsageStatus(diagnostics.providerUsageStatus)],
    ["提供者輸入 token 數", formatCount(diagnostics.providerInputTokens)],
    ["提供者輸出 token 數", formatCount(diagnostics.providerOutputTokens)],
    ["提供者總 token 數", formatCount(diagnostics.providerTotalTokens)]
  ];
  metrics.forEach(([label, value]) => appendDiagnosticMetric(
    documentRef, elements.contextDiagnosticsList, label, value));
  elements.contextDiagnostics.hidden = false;
}

export function renderAskResponse(elements, payload, documentRef = document) {
  const data = payload && payload.data ? payload.data : {};
  elements.empty.hidden = true;
  elements.error.hidden = true;
  elements.insufficient.hidden = true;
  elements.answer.hidden = true;
  elements.metadata.hidden = true;
  clearContextDiagnostics(elements);
  elements.citations.replaceChildren();
  elements.citationCount.textContent = "";
  elements.metadata.replaceChildren();
  clearClosestEvidence(elements);

  if (data.status === "INSUFFICIENT_EVIDENCE" || data.insufficientEvidence === true) {
    renderInsufficientState(elements, data.executionMetadata, data.refusalMessage);
    renderClosestEvidence(elements, data.closestEvidence, documentRef);
    elements.insufficient.hidden = false;
    // #749：證據不足時提供顯式「標記為知識缺口」入口（人觸發才記錄）。
    if (elements.markGap) {
      elements.markGap.disabled = false;
    }
    // #766：證據不足沒有可保存的回答，交接動作保持停用。
    if (elements.toProposal) {
      elements.toProposal.disabled = true;
    }
    if (elements.viewRetrieval) {
      elements.viewRetrieval.disabled = true;
    }
    if (elements.markGapHint) {
      elements.markGapHint.textContent = "";
    }
    renderContextDiagnostics(elements, data.executionMetadata, documentRef);
    return;
  }

  if (!isValidAnsweredPayload(data)) {
    showError(elements, undefined);
    return;
  }

  elements.answer.hidden = false;
  renderContextDiagnostics(elements, data.executionMetadata, documentRef);
  // The governed hand-off is offered only for a grounded answer (#374).
  if (elements.toProposal) {
    elements.toProposal.hidden = false;
    elements.toProposal.disabled = false;
    elements.toProposalHint.textContent = "";
  }
  if (elements.viewRetrieval) {
    elements.viewRetrieval.disabled = false;
  }
  // #570：同一審核工作流的直接 handoff；新回答尚未保存時不顯示。
  if (elements.toReview) {
    elements.toReview.hidden = true;
    elements.toReview.setAttribute("href", "#/review");
  }
  elements.answerText.textContent = data.answer;
  const citations = data.citations;
  elements.citationCount.textContent = `${citations.length} 筆`;

  citations.forEach((citation, index) => {
    const citationData = citation && typeof citation === "object" ? citation : {};
    const item = documentRef.createElement("li");
    item.className = "citation-item";
    appendTextElement(documentRef, item, "span", "citation-number", index + 1);
    const content = documentRef.createElement("div");
    appendTextElement(documentRef, content, "p", "citation-kind",
      citationData.evidenceKind === "SOURCE_CHUNK" ? "來源文件" : "知識頁面");
    appendTextElement(documentRef, content, "p", "citation-title",
      provenanceTitle(citationData.provenance));
    const details = provenanceDetails(citationData.provenance).join(" · ");
    appendTextElement(documentRef, content, "p", "citation-meta", details);
    const knowledgeId = citationData.provenance && citationData.provenance.knowledgeId;
    if (citationData.evidenceKind === "WIKI"
        && typeof knowledgeId === "string" && knowledgeId.trim()) {
      // #782：WIKI 引用開啟閱讀入口；原生連結鍵盤可操作，缺編號不顯示假入口。
      const open = documentRef.createElement("a");
      open.className = "citation-open";
      open.textContent = "開啟知識頁面";
      open.setAttribute("href", `#/wiki?knowledgeId=${encodeURIComponent(knowledgeId.trim())}`);
      content.append(open);
    }
    const chunkId = citationData.provenance && citationData.provenance.sourceChunkId;
    if (citationData.evidenceKind === "SOURCE_CHUNK" && chunkId) {
      const locate = documentRef.createElement("button");
      locate.type = "button";
      locate.className = "citation-locate";
      locate.textContent = "檢視來源位置";
      locate.setAttribute("data-chunk-id", String(chunkId));
      content.append(locate);
    }
    item.append(content);
    elements.citations.append(item);
  });

  const provider = data.providerMetadata;
  const retrieval = data.retrievalMetadata;
  const metadataParts = [];
  if (provider && (provider.provider || provider.model)) {
    metadataParts.push(`回答服務：${text(provider.provider)}${provider.model ? ` · ${text(provider.model)}` : ""}`);
  }
  if (retrieval && retrieval.degradedFallback === true) {
    metadataParts.push("搜尋提示：語意搜尋暫時不可用，已改用全文搜尋結果");
  }
  if (retrieval && retrieval.documentScoped === true) {
    metadataParts.push(`搜尋範圍：指定文件 · ${retrievalStrategyLabel(retrieval.strategy)}`);
  }
  // Graph signal degradation is a typed diagnostic from the server contract, never a failure:
  // the answer and its citations remain valid on the lexical/vector baseline.
  if (retrieval && retrieval.graphDegraded === true) {
    metadataParts.push("搜尋提示：知識圖譜訊號已降級，此回答仍以全文與語意搜尋結果為依據");
  }
  if (retrieval && retrieval.graphUnavailable === true) {
    metadataParts.push("搜尋提示：知識圖譜訊號暫時無法使用，此回答仍以全文與語意搜尋結果為依據");
  }
  if (metadataParts.length > 0) {
    elements.metadata.hidden = false;
    elements.metadata.textContent = metadataParts.join(" · ");
  }
}

// #788：最接近證據只在拒答時呈現，固定標示「未能支撐回答，不列為引用」，
// 不編號、不冒充引用清單。
const CLOSEST_EVIDENCE_LABEL = "以下是檢索到最接近的資料，未能支撐回答，不列為引用。";

function clearClosestEvidence(elements) {
  if (elements.insufficientClosest) elements.insufficientClosest.hidden = true;
  if (elements.insufficientClosestList) {
    elements.insufficientClosestList.replaceChildren();
  }
}

function renderClosestEvidence(elements, closestEvidence, documentRef) {
  clearClosestEvidence(elements);
  if (!elements.insufficientClosest || !elements.insufficientClosestList
      || !Array.isArray(closestEvidence) || closestEvidence.length === 0) {
    return;
  }
  if (elements.insufficientClosestLabel) {
    elements.insufficientClosestLabel.textContent = CLOSEST_EVIDENCE_LABEL;
  }
  closestEvidence.forEach((item) => {
    const entry = item && typeof item === "object" ? item : {};
    const li = documentRef.createElement("li");
    li.className = "closest-evidence-item";
    const kind = entry.evidenceKind === "SOURCE_CHUNK" ? "來源文件" : "知識頁面";
    li.textContent = `${kind}：${typeof entry.title === "string" && entry.title.trim() ? entry.title.trim() : "未命名資料"}`;
    elements.insufficientClosestList.append(li);
  });
  elements.insufficientClosest.hidden = false;
}

function refusalPrefix(refusalMessage) {
  // #788：固定拒答文案由後端契約提供並逐字呈現，不由 provider 生成。
  return typeof refusalMessage === "string" && refusalMessage.trim()
    ? `${refusalMessage.trim()} ` : "";
}

function renderInsufficientState(elements, executionMetadata, refusalMessage) {
  if (!elements.insufficientTitle || !elements.insufficientMessage) return;
  const diagnostics = executionMetadata && typeof executionMetadata === "object"
    && executionMetadata.contextDiagnostics
    && typeof executionMetadata.contextDiagnostics === "object"
    ? executionMetadata.contextDiagnostics : null;
  const retrieved = diagnostics && diagnostics.retrievedEvidenceCount;
  const admitted = diagnostics && diagnostics.admittedEvidenceCount;
  const blocks = diagnostics && diagnostics.answerContextBlockCount;
  const safeCounts = [retrieved, admitted, blocks]
    .every(value => Number.isInteger(value) && value >= 0);

  if (safeCounts && retrieved === 0 && admitted === 0 && blocks === 0
      && diagnostics.providerUsageStatus === "NOT_ATTEMPTED") {
    elements.insufficientTitle.textContent = "搜尋未找到可用內容";
    elements.insufficientMessage.textContent = refusalPrefix(refusalMessage)
      + "沒有找到可納入回答的已索引正文內容。檔名只用來確認目前選定的文件，不會作為回答依據；請改用正文中的關鍵字，或確認這份資料已完成整理與索引。";
    return;
  }
  const providerAttempted = diagnostics
    && (diagnostics.providerUsageStatus === "AVAILABLE"
      || diagnostics.providerUsageStatus === "UNAVAILABLE");
  if (safeCounts && retrieved > 0 && admitted > 0 && blocks > 0 && providerAttempted) {
    elements.insufficientTitle.textContent = "相關內容不足以形成回答";
    elements.insufficientMessage.textContent = refusalPrefix(refusalMessage)
      + "已找到相關內容，但仍不足以形成可引用的回答。請縮小問題範圍，或補充更明確的問題細節。";
    return;
  }
  elements.insufficientTitle.textContent = "目前沒有足夠證據";
  elements.insufficientMessage.textContent = refusalPrefix(refusalMessage)
    + "這次無法形成可引用的回答。可以改用更具體的問題，或確認資料已完成索引。";
}

function showError(elements, error) {
  const copy = errorMessage(error);
  elements.empty.hidden = true;
  elements.answer.hidden = true;
  elements.insufficient.hidden = true;
  elements.error.hidden = false;
  clearContextDiagnostics(elements);
  elements.errorTitle.textContent = copy.title;
  elements.errorMessage.textContent = copy.message;
  elements.citations.replaceChildren();
  elements.citationCount.textContent = "";
  elements.metadata.hidden = true;
  elements.metadata.replaceChildren();
  // #766：錯誤後沒有可保存的回答——交接動作隱藏並停用，不得重新啟用舊回答。
  if (elements.toProposal) {
    elements.toProposal.hidden = true;
    elements.toProposal.disabled = true;
  }
  if (elements.toProposalHint) {
    elements.toProposalHint.textContent = "";
  }
  if (elements.viewRetrieval) {
    elements.viewRetrieval.disabled = true;
  }
  if (elements.markGap) {
    elements.markGap.disabled = true;
  }
  if (elements.toReview) {
    elements.toReview.hidden = true;
    elements.toReview.setAttribute("href", "#/review");
  }
}

// #749 pull-based 知識缺口清單：只 render 後端投影（次數、重複標示、
// first/last seen），處置由人決定；dismiss 為人工忽略。不自動建 Proposal。
export function renderKnowledgeGaps(elements, items, documentRef = document) {
  if (!elements.gapList) return;
  elements.gapList.replaceChildren();
  const list = Array.isArray(items) ? items : [];
  if (elements.gapHint) {
    elements.gapHint.textContent = list.length === 0
      ? "目前沒有待補的知識缺口。"
      : `共 ${list.length} 項待補缺口。`;
  }
  list.forEach(item => {
    const data = item && typeof item === "object" ? item : {};
    const row = documentRef.createElement("li");
    row.className = "citation-item";
    const content = documentRef.createElement("div");
    appendTextElement(documentRef, content, "p", "citation-title",
      typeof data.question === "string" ? data.question : "");
    const parts = [];
    if (Number.isInteger(data.markCount) && data.markCount > 0) {
      parts.push(`標記 ${data.markCount} 次`);
    }
    if (data.repeated === true) {
      parts.push("重複出現，建議優先補充");
    }
    if (Number.isInteger(data.lastRetrievedEvidenceCount)) {
      parts.push(`最近檢索證據 ${data.lastRetrievedEvidenceCount} 筆`);
    }
    if (typeof data.lastSeenAt === "string" && data.lastSeenAt) {
      parts.push(`最近標記 ${data.lastSeenAt.slice(0, 10)}`);
    }
    appendTextElement(documentRef, content, "p", "citation-meta", parts.join(" · "));
    if (Number.isSafeInteger(data.id) && data.id > 0) {
      const dismiss = documentRef.createElement("button");
      dismiss.type = "button";
      dismiss.className = "citation-locate";
      dismiss.textContent = "忽略此項目";
      dismiss.setAttribute("data-gap-id", String(data.id));
      content.append(dismiss);
    }
    row.append(content);
    elements.gapList.append(row);
  });
}

function elementsFrom(documentRef) {
  return {
    form: documentRef.getElementById("ask-form"),
    question: documentRef.getElementById("question"),
    retrievalMode: documentRef.getElementById("retrieval-mode"),
    publishedAfter: documentRef.getElementById("ask-published-after"),
    publishedBefore: documentRef.getElementById("ask-published-before"),
    submit: documentRef.getElementById("ask-submit"),
    hint: documentRef.getElementById("form-hint"),
    documentScope: documentRef.getElementById("ask-document-scope"),
    documentScopeLabel: documentRef.getElementById("ask-document-scope-label"),
    documentScopeClear: documentRef.getElementById("ask-document-scope-clear"),
    mergeTarget: documentRef.getElementById("ask-merge-target"),
    mergeTargetLabel: documentRef.getElementById("ask-merge-target-label"),
    mergeTargetClear: documentRef.getElementById("ask-merge-target-clear"),
    result: documentRef.getElementById("ask-result"),
    empty: documentRef.getElementById("result-empty"),
    error: documentRef.getElementById("result-error"),
    errorTitle: documentRef.getElementById("error-title"),
    errorMessage: documentRef.getElementById("error-message"),
    insufficient: documentRef.getElementById("result-insufficient"),
    insufficientTitle: documentRef.getElementById("insufficient-title"),
    insufficientMessage: documentRef.getElementById("insufficient-message"),
    insufficientClosest: documentRef.getElementById("insufficient-closest"),
    insufficientClosestLabel: documentRef.getElementById("insufficient-closest-label"),
    insufficientClosestList: documentRef.getElementById("insufficient-closest-list"),
    markGap: documentRef.getElementById("ask-mark-gap"),
    markGapHint: documentRef.getElementById("ask-mark-gap-hint"),
    gapList: documentRef.getElementById("knowledge-gap-list"),
    gapHint: documentRef.getElementById("knowledge-gap-hint"),
    gapRefresh: documentRef.getElementById("knowledge-gap-refresh"),
    answer: documentRef.getElementById("result-answer"),
    answerText: documentRef.getElementById("answer-text"),
    metadata: documentRef.getElementById("provider-metadata"),
    contextDiagnostics: documentRef.getElementById("context-diagnostics"),
    contextDiagnosticsList: documentRef.getElementById("context-diagnostics-list"),
    aiEgress: documentRef.getElementById("ai-egress"),
    aiEgressToggle: documentRef.getElementById("ai-egress-toggle"),
    aiEgressLabel: documentRef.getElementById("ai-egress-label"),
    aiEgressDetail: documentRef.getElementById("ai-egress-detail"),
    citations: documentRef.getElementById("citations"),
    citationCount: documentRef.getElementById("citation-count"),
    toProposal: documentRef.getElementById("ask-to-proposal"),
    toProposalHint: documentRef.getElementById("ask-to-proposal-hint"),
    toReview: documentRef.getElementById("ask-to-review"),
    viewRetrieval: documentRef.getElementById("ask-view-retrieval"),
    sourcePreview: documentRef.getElementById("ask-source-preview"),
    sourcePreviewHeading: documentRef.getElementById("ask-source-preview-heading"),
    sourcePreviewLoading: documentRef.getElementById("ask-source-preview-loading"),
    sourcePreviewMeta: documentRef.getElementById("ask-source-preview-meta"),
    sourcePreviewBody: documentRef.getElementById("ask-source-preview-body"),
    sourcePreviewClose: documentRef.getElementById("ask-source-preview-close"),
    sourcePreviewError: documentRef.getElementById("ask-source-preview-error"),
    sourcePreviewErrorTitle: documentRef.getElementById("ask-source-preview-error-title"),
    sourcePreviewErrorMessage: documentRef.getElementById("ask-source-preview-error-message"),
    sourcePreviewNotFound: documentRef.getElementById("ask-source-preview-not-found"),
    sourcePreviewNotFoundTitle: documentRef.getElementById("ask-source-preview-not-found-title"),
    sourcePreviewNotFoundMessage: documentRef.getElementById("ask-source-preview-not-found-message")
  };
}

// #776 F15：表單錯誤與欄位綁定——aria-describedby 已在 HTML 指向提示區，
// 這裡同步 aria-invalid，錯誤出現時標記、清除/成功時移除。
function markInvalid(field, invalid) {
  if (!field) return;
  if (invalid && typeof field.setAttribute === "function") {
    field.setAttribute("aria-invalid", "true");
  } else if (!invalid && typeof field.removeAttribute === "function") {
    field.removeAttribute("aria-invalid");
  }
}

export function createAskController(elements, fetchImpl = fetch, documentRef = document) {
  let inFlight = false;
  let proposalInFlight = false;
  let gapMarkInFlight = false;
  let lastGroundedSubmission = null;
  // #749：最近一次證據不足的提問，供顯式標記使用（不自動記錄）。
  let lastInsufficientSubmission = null;
  let requestedDocumentId = null;
  let activeDocumentId = null;
  // #747 常駐問題更新目標（路由提示；後端 ingress 重新驗證）。
  let mergeTargetKnowledgeId = null;
  const previewFocus = createDynamicPanelFocus({ panel: elements.sourcePreview,
    heading: elements.sourcePreviewHeading, documentRef });
  let workspaceEpoch = 0;
  const submitLabel = elements.submit.textContent || "取得回答";

  function routeDocumentId() {
    const view = documentRef.defaultView;
    const hash = view && view.location ? String(view.location.hash || "") : "";
    if (!hash.startsWith("#/ask")) return null;
    const query = hash.includes("?") ? hash.slice(hash.indexOf("?") + 1) : "";
    const raw = new URLSearchParams(query).get("documentId");
    if (!raw || !/^[1-9][0-9]*$/.test(raw)) return null;
    const value = Number(raw);
    return Number.isSafeInteger(value) ? value : null;
  }

  function renderScope(label, available = true) {
    if (!elements.documentScope || !elements.documentScopeLabel) return;
    setRetrievalModeOptions(available);
    elements.documentScope.hidden = false;
    elements.documentScopeLabel.textContent = available
      ? `目前範圍：${label}（搜尋文件正文）` : "指定的文件目前無法使用";
  }

  function setRetrievalModeOptions(scoped) {
    if (!elements.retrievalMode || typeof elements.retrievalMode.replaceChildren !== "function") {
      return;
    }
    const modes = scoped ? SCOPED_RETRIEVAL_MODES : RETRIEVAL_MODES;
    const selected = elements.retrievalMode.value;
    elements.retrievalMode.replaceChildren(...modes.map(mode => {
      const option = documentRef.createElement("option");
      option.value = mode.value;
      option.textContent = mode.label;
      return option;
    }));
    elements.retrievalMode.value = modes.some(mode => mode.value === selected)
      ? selected : modes[0].value;
  }

  function clearScope({ updateHash = true, invalidate = true } = {}) {
    if (invalidate && (requestedDocumentId !== null || activeDocumentId !== null)) {
      workspaceEpoch += 1;
    }
    requestedDocumentId = null;
    activeDocumentId = null;
    setRetrievalModeOptions(false);
    if (elements.documentScope) elements.documentScope.hidden = true;
    if (elements.documentScopeLabel) elements.documentScopeLabel.textContent = "";
    if (updateHash) {
      const view = documentRef.defaultView;
      if (view && view.location && String(view.location.hash || "").startsWith("#/ask")) {
        view.location.hash = "#/ask";
      }
    }
  }

  async function loadDocumentScope() {
    const documentId = routeDocumentId();
    if (documentId === null) {
      clearScope({ updateHash: false });
      return;
    }
    if (requestedDocumentId !== documentId) {
      workspaceEpoch += 1;
    }
    const epoch = workspaceEpoch;
    requestedDocumentId = documentId;
    activeDocumentId = null;
    renderScope("正在確認文件…");
    try {
      const response = await fetchImpl(`/api/v1/inbox/documents/${documentId}`, {
        headers: { Accept: "application/json" }
      });
      const payload = await response.json();
      if (epoch !== workspaceEpoch || requestedDocumentId !== documentId) return;
      const row = payload && payload.data;
      const ready = response.ok && row && row.documentId === documentId
        && row.usability && row.usability.status === "READY_TO_USE"
        && row.usability.searchReady === true;
      if (!ready) {
        renderScope("", false);
        return;
      }
      activeDocumentId = documentId;
      renderScope(row.fileName || row.originalFileName || `文件 ${documentId}`);
    } catch {
      if (epoch === workspaceEpoch && requestedDocumentId === documentId) {
        renderScope("", false);
      }
    }
  }

  function renderMergeTarget(label) {
    if (!elements.mergeTarget || !elements.mergeTargetLabel) return;
    if (!mergeTargetKnowledgeId) {
      elements.mergeTarget.hidden = true;
      elements.mergeTargetLabel.textContent = "";
      return;
    }
    elements.mergeTarget.hidden = false;
    elements.mergeTargetLabel.textContent =
      `更新目標：${label}（新答案保存後經審核更新此頁，不會建立新頁）`;
  }

  function clearMergeTarget() {
    mergeTargetKnowledgeId = null;
    renderMergeTarget("");
  }

  // #747 一鍵重問：由 Wiki 頁帶入原始問題預填與更新目標。問題只預填不自動送出，
  // 全程人觸發；target 先向後端確認存在於目前工作區，失效則清除並如實提示。
  async function loadMergeTarget() {
    const view = documentRef.defaultView;
    const hash = view && view.location ? String(view.location.hash || "") : "";
    if (!hash.startsWith("#/ask")) return;
    const query = hash.includes("?") ? hash.slice(hash.indexOf("?") + 1) : "";
    const params = new URLSearchParams(query);
    const target = params.get("targetKnowledgeId");
    const question = params.get("question");
    if (question && question.trim() && elements.question.value !== question) {
      elements.question.value = question.slice(0, 4000);
    }
    if (!target || /[\s/#?]/.test(target) || target.length > 128) {
      clearMergeTarget();
      return;
    }
    mergeTargetKnowledgeId = target;
    renderMergeTarget("正在確認頁面…");
    try {
      const response = await fetchImpl(`/api/v1/wiki/${encodeURIComponent(target)}`, {
        headers: { Accept: "application/json" }
      });
      const payload = await response.json();
      if (mergeTargetKnowledgeId !== target) return;
      const page = payload && payload.data;
      if (!response.ok || !page || page.knowledgeId !== target) {
        clearMergeTarget();
        elements.hint.textContent = "更新目標頁面不存在或不在目前工作區，已改為一般提問。";
        return;
      }
      renderMergeTarget(page.title || target);
    } catch {
      if (mergeTargetKnowledgeId === target) {
        clearMergeTarget();
        elements.hint.textContent = "無法確認更新目標頁面，已改為一般提問。";
      }
    }
  }

  if (elements.aiEgressToggle && elements.aiEgressDetail) {
    elements.aiEgressToggle.addEventListener("click", () => {
      const expanded = elements.aiEgressToggle.getAttribute("aria-expanded") === "true";
      elements.aiEgressToggle.setAttribute("aria-expanded", expanded ? "false" : "true");
      elements.aiEgressDetail.hidden = expanded;
    });
  }

  async function submit(event) {
    event.preventDefault();
    if (inFlight) return;
    const refreshEgress = () => loadAiEgress(elements, fetchImpl, documentRef);

    const question = elements.question.value;
    const validationMessage = validateQuestion(question);
    if (validationMessage) {
      elements.hint.textContent = validationMessage;
      markInvalid(elements.question, true);
      elements.question.focus();
      return;
    }
    markInvalid(elements.question, false);
    if (requestedDocumentId !== null && activeDocumentId !== requestedDocumentId) {
      elements.hint.textContent = "指定的文件尚未通過可用性確認，請改問整個知識庫或重新選擇文件。";
      return;
    }

    inFlight = true;
    elements.hint.textContent = "正在搜尋並整理回答…";
    elements.submit.disabled = true;
    // #766：新問題處理中停用結果區動作，避免保存／標記上一題的舊結果。
    if (elements.toProposal) elements.toProposal.disabled = true;
    if (elements.viewRetrieval) elements.viewRetrieval.disabled = true;
    if (elements.markGap) elements.markGap.disabled = true;
    elements.submit.textContent = "處理中…";
    elements.result.setAttribute("aria-busy", "true");
    const submissionEpoch = workspaceEpoch;
    try {
      const requestBody = {
        question: question.trim(),
        retrievalMode: elements.retrievalMode.value
      };
      if (activeDocumentId !== null) requestBody.documentId = activeDocumentId;
      const publishedAfter = systemTimeBound(elements.publishedAfter);
      const publishedBefore = systemTimeBound(elements.publishedBefore);
      if (publishedAfter) requestBody.publishedAfter = publishedAfter;
      if (publishedBefore) requestBody.publishedBefore = publishedBefore;
      const response = await fetchImpl("/api/v1/ask", {
        method: "POST",
        headers: { "Content-Type": "application/json", Accept: "application/json" },
        body: JSON.stringify(requestBody)
      });
      let payload;
      try {
        payload = await response.json();
      } catch {
        payload = {};
      }
      if (submissionEpoch !== workspaceEpoch) return;
      if (!response.ok || !payload.data) {
        lastGroundedSubmission = null;
        lastInsufficientSubmission = null;
        showError(elements, payload.error, documentRef);
      } else {
        // #766：只有有效 grounded 回答可交接；證據不足／無效 payload 清除舊提交，
        // propose 與檢索診斷交接一律 no-op。
        lastGroundedSubmission = isValidAnsweredPayload(payload.data) ? {
          question: question.trim(),
          retrievalMode: requestBody.retrievalMode,
          documentId: activeDocumentId,
          data: payload.data
        } : null;
        const diagnostics = payload.data.executionMetadata
          && payload.data.executionMetadata.contextDiagnostics;
        lastInsufficientSubmission =
          payload.data.status === "INSUFFICIENT_EVIDENCE"
            ? {
              question: question.trim(),
              retrievedEvidenceCount: diagnostics
                && Number.isInteger(diagnostics.retrievedEvidenceCount)
                ? diagnostics.retrievedEvidenceCount : 0
            }
            : null;
        renderAskResponse(elements, payload, documentRef);
      }
    } catch {
      lastGroundedSubmission = null;
      lastInsufficientSubmission = null;
      showError(elements, undefined, documentRef);
    } finally {
      inFlight = false;
      elements.submit.disabled = false;
      elements.submit.textContent = submitLabel;
      elements.result.setAttribute("aria-busy", "false");
      elements.hint.textContent = "";
      refreshEgress();
    }
  }

  // Explicit Ask -> saved knowledge (#374 task language, #570 handoff): a separate
  // governed mutation command, never an Ask side effect. Only a grounded answer
  // can be handed off, with a double-submit guard and typed failure display.
  // Saving never publishes: review, approval, and the explicit publish gate stay
  // in the review workspace, linked directly from here.
  async function proposeFromAnswer() {
    if (inFlight || proposalInFlight || !lastGroundedSubmission) return;
    const data = lastGroundedSubmission.data;
    const citations = (data.citations || []).map(citation => ({
      evidenceId: citation.citationId,
      kind: citation.evidenceKind === "WIKI" ? "WIKI" : "SOURCE",
      sourceChunkId: citation.provenance && citation.provenance.sourceChunkId,
      wikiPath: citation.provenance && citation.provenance.path,
      wikiRevision: citation.provenance && citation.provenance.revision
    }));
    proposalInFlight = true;
    elements.toProposal.disabled = true;
    elements.toProposalHint.textContent = "保存成知識…";
    try {
      const response = await fetchImpl("/api/v1/ask/proposals", {
        method: "POST",
        headers: { "Content-Type": "application/json", Accept: "application/json" },
        body: JSON.stringify({
          question: lastGroundedSubmission.question,
          answerText: data.answer,
          provider: data.providerMetadata && data.providerMetadata.provider,
          model: data.providerMetadata && data.providerMetadata.model,
          citations,
          // #747: 有更新目標時建立 MERGE proposal；後端重新驗證 target。
          ...(mergeTargetKnowledgeId ? { targetKnowledgeId: mergeTargetKnowledgeId } : {})
        })
      });
      let envelope;
      try { envelope = await response.json(); } catch { envelope = {}; }
      if (!response.ok) {
        // A failed hand-off stays retryable: only a successful creation pins the button.
        elements.toProposal.disabled = false;
        const code = envelope && envelope.error && envelope.error.code;
        elements.toProposalHint.textContent = code === "ASK_CITATION_INVALID"
          ? "保存失敗：引用的證據已失效或不在目前工作區，請重新提問後再試。"
          : code === "WIKI_PAGE_NOT_FOUND"
            ? "保存失敗：更新目標頁面不存在或不在目前工作區。"
            : "保存失敗，請稍後再試。";
        return;
      }
      const duplicate = envelope.data && envelope.data.duplicate;
      elements.toProposalHint.textContent = duplicate
        ? "此結果先前已保存成知識，可前往待我審核繼續。"
        : mergeTargetKnowledgeId
          ? "已保存為更新提案並進入審核（不會立即發布）。核准後草稿會呈現新舊內容差異，最後由你決定是否發布更新此頁。"
          : "已保存成知識並進入審核（不會立即發布）。核准後會自動準備可預覽的草稿，最後由你決定是否發布。";
      elements.toProposal.disabled = true;
      // Preserve the authoritative proposal identity across the Browser handoff (#645).
      // The route value is only a navigation hint; Review re-fetches the proposal from
      // the backend before rendering it.
      const proposalId = Number(envelope?.data?.proposal?.id);
      if (elements.toReview && Number.isSafeInteger(proposalId) && proposalId > 0) {
        elements.toReview.setAttribute("href", `#/review?proposalId=${proposalId}`);
        elements.toReview.hidden = false;
      }
    } catch {
      elements.toProposalHint.textContent = "保存失敗，請稍後再試。";
    } finally {
      proposalInFlight = false;
    }
  }

  // #749 顯式標記知識缺口：獨立的人觸發 mutation，Ask 本身不記錄任何訊號。
  // 只送問題與 outcome／retrieved 數，不送答案或完整對話；不自動建 Proposal。
  async function markKnowledgeGap() {
    if (inFlight || gapMarkInFlight || !lastInsufficientSubmission) return;
    gapMarkInFlight = true;
    if (elements.markGap) elements.markGap.disabled = true;
    if (elements.markGapHint) elements.markGapHint.textContent = "標記中…";
    try {
      const response = await fetchImpl("/api/v1/ask/knowledge-gaps", {
        method: "POST",
        headers: { "Content-Type": "application/json", Accept: "application/json" },
        body: JSON.stringify({
          question: lastInsufficientSubmission.question,
          outcome: "INSUFFICIENT_EVIDENCE",
          retrievedEvidenceCount: lastInsufficientSubmission.retrievedEvidenceCount
        })
      });
      let envelope;
      try { envelope = await response.json(); } catch { envelope = {}; }
      if (!response.ok) {
        if (elements.markGap) elements.markGap.disabled = false;
        if (elements.markGapHint) {
          elements.markGapHint.textContent = "標記失敗，請稍後再試。";
        }
        return;
      }
      const count = envelope.data && envelope.data.markCount;
      if (elements.markGapHint) {
        elements.markGapHint.textContent = Number.isInteger(count) && count > 1
          ? `已標記為知識缺口（累計 ${count} 次），可在下方清單檢視。`
          : "已標記為知識缺口，可在下方清單檢視。";
      }
      await loadKnowledgeGaps();
    } catch {
      if (elements.markGap) elements.markGap.disabled = false;
      if (elements.markGapHint) {
        elements.markGapHint.textContent = "標記失敗，請稍後再試。";
      }
    } finally {
      gapMarkInFlight = false;
    }
  }

  async function loadKnowledgeGaps() {
    if (!elements.gapList) return;
    const epoch = workspaceEpoch;
    try {
      const response = await fetchImpl("/api/v1/ask/knowledge-gaps", {
        headers: { Accept: "application/json" }
      });
      const payload = await response.json();
      if (epoch !== workspaceEpoch) return;
      if (!response.ok || !payload.data) {
        if (elements.gapHint) {
          elements.gapHint.textContent = "知識缺口清單暫時無法取得。";
        }
        return;
      }
      renderKnowledgeGaps(elements, payload.data.items, documentRef);
    } catch {
      if (epoch === workspaceEpoch && elements.gapHint) {
        elements.gapHint.textContent = "知識缺口清單暫時無法取得。";
      }
    }
  }

  async function dismissKnowledgeGap(id) {
    try {
      const response = await fetchImpl(`/api/v1/ask/knowledge-gaps/${id}/dismiss`, {
        method: "POST",
        headers: { Accept: "application/json" }
      });
      if (response.ok) {
        await loadKnowledgeGaps();
      } else if (elements.gapHint) {
        elements.gapHint.textContent = "忽略失敗，請重新整理後再試。";
      }
    } catch {
      if (elements.gapHint) {
        elements.gapHint.textContent = "忽略失敗，請稍後再試。";
      }
    }
  }

  // Diagnostics hand-off (#375): jump to the retrieval inspector with the same query,
  // so the user can see why this evidence was found. Read-only navigation only.
  function viewRetrievalDiagnostics() {
    if (inFlight || !lastGroundedSubmission) return;
    const inspectorQuestion = documentRef.getElementById("inspector-question");
    const inspectorMode = documentRef.getElementById("inspector-mode");
    if (inspectorQuestion) {
      inspectorQuestion.value = lastGroundedSubmission.question;
    }
    if (inspectorMode && lastGroundedSubmission.retrievalMode) {
      inspectorMode.value = lastGroundedSubmission.retrievalMode;
    }
    const params = new URLSearchParams();
    if (lastGroundedSubmission.retrievalMode) {
      params.set("mode", lastGroundedSubmission.retrievalMode);
    }
    if (Number.isSafeInteger(lastGroundedSubmission.documentId)
        && lastGroundedSubmission.documentId > 0) {
      params.set("documentId", String(lastGroundedSubmission.documentId));
    }
    const view = documentRef.defaultView;
    if (view && view.location) {
      const query = params.toString();
      view.location.hash = query ? `#/inspect?${query}` : "#/inspect";
    }
  }

  // 引用預覽沿用診斷工作區的權威定位與唯讀呈現，讓使用者在回答旁理解來源。
  async function openInlinePreview(chunkId, trigger = null) {
    if (!elements.sourcePreview) return;
    const context = previewFocus.begin(trigger);
    await inspectInlineChunk(chunkId, context);
    if (!previewFocus.isCurrent(context)) return;
    // 包含失敗狀態也帶到面板，讓使用者看見本次操作結果。
    elements.sourcePreview.hidden = false;
    if (previewFocus.focusPanel(context)
        && typeof elements.sourcePreview.scrollIntoView === "function") {
      elements.sourcePreview.scrollIntoView({ block: "start", behavior: "auto" });
    }
  }

  async function inspectInlineChunk(chunkId, context) {
    // 沿用共用定位呈現器，讓成功、找不到來源與錯誤狀態都能在引用預覽顯示。
    const inlineElements = {
      result: elements.sourcePreview,
      loading: elements.sourcePreviewLoading,
      error: elements.sourcePreviewError,
      errorTitle: elements.sourcePreviewErrorTitle,
      errorMessage: elements.sourcePreviewErrorMessage,
      notFound: elements.sourcePreviewNotFound,
      notFoundTitle: elements.sourcePreviewNotFoundTitle,
      notFoundMessage: elements.sourcePreviewNotFoundMessage,
      metadata: elements.sourcePreviewMeta,
      preview: elements.sourcePreviewBody
    };
    try {
      await inspectSourceChunk(inlineElements, chunkId, fetchImpl, documentRef,
        () => previewFocus.isCurrent(context));
    } catch {
      if (previewFocus.isCurrent(context)) {
        elements.sourcePreviewMeta.textContent = "來源預覽暫時無法取得，請稍後再試。";
      }
    }
  }

  // Inline citation interaction (#381): citation "檢視來源位置" buttons render the
  // authoritative locator preview directly in the Ask view.
  if (elements.citations && typeof elements.citations.addEventListener === "function") {
    elements.citations.addEventListener("click", clickEvent => {
      const target = clickEvent.target;
      const chunkId = target && typeof target.getAttribute === "function"
        ? target.getAttribute("data-chunk-id")
        : null;
      if (chunkId) {
        clickEvent.preventDefault();
        return openInlinePreview(chunkId, target);
      }
    });
  }
  elements.form.addEventListener("submit", submit);
  if (elements.toProposal) {
    elements.toProposal.addEventListener("click", proposeFromAnswer);
  }
  if (elements.markGap) {
    elements.markGap.addEventListener("click", markKnowledgeGap);
  }
  if (elements.gapRefresh) {
    elements.gapRefresh.addEventListener("click", loadKnowledgeGaps);
  }
  if (elements.gapList && typeof elements.gapList.addEventListener === "function") {
    elements.gapList.addEventListener("click", clickEvent => {
      const target = clickEvent.target;
      const raw = target && typeof target.getAttribute === "function"
        ? target.getAttribute("data-gap-id")
        : null;
      const id = raw && /^[1-9][0-9]*$/.test(raw) ? Number(raw) : null;
      if (id !== null && Number.isSafeInteger(id)) {
        clickEvent.preventDefault();
        return dismissKnowledgeGap(id);
      }
    });
  }
  if (elements.viewRetrieval) {
    elements.viewRetrieval.addEventListener("click", viewRetrievalDiagnostics);
  }
  if (elements.sourcePreviewClose) {
    elements.sourcePreviewClose.addEventListener("click", () => {
      elements.sourcePreview.hidden = true;
      previewFocus.close();
    });
  }
  if (elements.documentScopeClear) {
    elements.documentScopeClear.addEventListener("click", () => {
      clearScope();
      lastGroundedSubmission = null;
      elements.empty.hidden = false;
      elements.answer.hidden = true;
      elements.insufficient.hidden = true;
      elements.error.hidden = true;
      elements.citations.replaceChildren();
    });
  }
  const view = documentRef.defaultView;
  if (view && typeof view.addEventListener === "function") {
    view.addEventListener("hashchange", () => {
      const hash = view.location ? String(view.location.hash || "") : "";
      if (!hash.startsWith("#/ask")) {
        previewFocus.dismiss();
        if (elements.sourcePreview) elements.sourcePreview.hidden = true;
        clearSourceChunkInspector({
          result: elements.sourcePreview,
          loading: elements.sourcePreviewLoading,
          error: elements.sourcePreviewError,
          notFound: elements.sourcePreviewNotFound,
          metadata: elements.sourcePreviewMeta,
          preview: elements.sourcePreviewBody
        });
      }
      loadDocumentScope();
      loadMergeTarget();
      if (hash.startsWith("#/ask")) loadKnowledgeGaps();
    });
  }
  if (typeof documentRef.addEventListener === "function") {
    documentRef.addEventListener("workspace-changed", () => {
      workspaceEpoch += 1;
      previewFocus.dismiss();
      clearSourceChunkInspector({ result: elements.sourcePreview, loading: elements.sourcePreviewLoading,
        error: elements.sourcePreviewError, notFound: elements.sourcePreviewNotFound,
        metadata: elements.sourcePreviewMeta, preview: elements.sourcePreviewBody });
      clearScope({ invalidate: false });
      clearMergeTarget();
      lastGroundedSubmission = null;
      lastInsufficientSubmission = null;
      elements.empty.hidden = false;
      elements.answer.hidden = true;
      elements.insufficient.hidden = true;
      elements.error.hidden = true;
      elements.citations.replaceChildren();
      if (elements.gapList) elements.gapList.replaceChildren();
      loadKnowledgeGaps();
    });
  }
  if (elements.mergeTargetClear) {
    elements.mergeTargetClear.addEventListener("click", clearMergeTarget);
  }
  setRetrievalModeOptions(false);
  loadDocumentScope();
  loadMergeTarget();
  loadKnowledgeGaps();
  return { submit, proposeFromAnswer, viewRetrievalDiagnostics, openInlinePreview,
    loadDocumentScope, clearScope, loadMergeTarget, clearMergeTarget,
    markKnowledgeGap, loadKnowledgeGaps, dismissKnowledgeGap };
}

export function bootstrapAskUi(documentRef = document) {
  const elements = elementsFrom(documentRef);
  if (!elements.form) return null;
  const controller = createAskController(elements, fetch, documentRef);
  loadAiEgress(elements, fetch, documentRef);
  return controller;
}

if (typeof document !== "undefined") bootstrapAskUi();

export { RETRIEVAL_MODES, SCOPED_RETRIEVAL_MODES };
