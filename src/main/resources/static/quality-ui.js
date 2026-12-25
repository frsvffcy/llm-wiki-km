import { createDynamicPanelFocus } from "./dynamic-panel-focus.js";
import { isPublishedWikiPage } from "./wiki-page-contract.js";
import { pageTypeLabel } from "./wiki-ui.js";

/**
 * Vault Lint 分類檢視的瀏覽器投影（#383）。呈現由後端負責的唯讀診斷報告
 *（清單／篩選／詳細資料、權威頁面預覽與導覽連結）。本檔案不是 lint、連結解析、
 * 現況判定或修復的權威來源：診斷項目由後端排序，導覽目標透過既有讀取 API
 * 解析，本畫面不提供任何變更操作。
 */

const LINT_ENDPOINT = "/api/v1/vault-lint/findings";
const WIKI_ENDPOINT = "/api/v1/wiki";
const REPAIR_ENDPOINT = "/api/v1/repair/proposals";

export const FINDING_CATEGORIES = Object.freeze(["REFERENCE", "CANONICAL_CONTENT", "METADATA"]);

const CATEGORY_LABELS = Object.freeze({
  REFERENCE: "參照",
  CANONICAL_CONTENT: "內容",
  METADATA: "中繼資料"
});

export const FINDING_SEVERITIES = Object.freeze(["ERROR", "WARNING"]);

const SEVERITY_LABELS = Object.freeze({
  ERROR: "錯誤",
  WARNING: "警告"
});

const CODE_LABELS = Object.freeze({
  BROKEN_INTERNAL_LINK: "內部連結失效",
  ORPHAN_PAGE: "孤立頁面",
  CANONICAL_CONTENT_INVALID: "內容驗證失敗",
  CANONICAL_CONTENT_UNREADABLE: "內容無法讀取",
  DUPLICATE_IDENTITY: "識別重複",
  DANGLING_PROVENANCE: "來源懸空",
  SOURCE_SUPERSEDED: "來源已被取代",
  SOURCE_RETRACTED: "來源已刪除",
  DUPLICATE_TITLE: "標題重複",
  ALIAS_CONFLICT: "別名衝突",
  AGING_PAGE: "頁面長期未更新"
});

const ERROR_MESSAGES = Object.freeze({
  NO_ACTIVE_WORKSPACE: ["尚未開啟工作區", "請先至「工作區」建立或開啟知識庫，再回來重新整理。"],
  WIKI_PAGE_NOT_FOUND: ["頁面已不存在", "該頁面已不在已發布內容中，診斷項目可能已過時，請重新整理後再判讀。"],
  REPAIR_FINDING_STALE: ["修復對象已變動", "診斷項目已消失或改變，不會套用舊狀態；已重新讀取最新診斷。"],
  REPAIR_NOT_ELIGIBLE: ["無法修復", "此類診斷項目只能分類檢視，不提供修復動作。"]
});

/**
 * 這裡只提供後端拒絕原因的顯示文字，不是資格判定矩陣。
 * 是否提供修復操作只取決於每個診斷項目的後端 `repairEligible` 能力；未知代碼
 * 原樣顯示，且永遠不會啟用修復。
 */
const REPAIR_REFUSAL_LABELS = Object.freeze({
  AMBIGUOUS_TARGET: "連結目標不明確，無法推導修復動作，僅供分類檢視。",
  SEMANTIC_JUDGMENT_REQUIRED: "需要語意判斷，無法自動修復，僅供分類檢視。",
  TARGET_NOT_READABLE: "目標內容無法讀取，僅供分類檢視。",
  AMBIGUOUS_IDENTITY: "識別重複，無法判定修復對象，僅供分類檢視。",
  NO_RESOLVABLE_LINEAGE: "找不到可重建的受治理來源，僅供分類檢視。"
});

const GENERIC_ERROR = ["讀取失敗", "發生未預期的問題，請稍後再試。"];

export function categoryLabel(category) {
  const key = typeof category === "string" ? category.toUpperCase() : "";
  return CATEGORY_LABELS[key] || text(category);
}

export function severityLabel(severity) {
  const key = typeof severity === "string" ? severity.toUpperCase() : "";
  return SEVERITY_LABELS[key] || text(severity);
}

export function codeLabel(code) {
  const key = typeof code === "string" ? code.toUpperCase() : "";
  return CODE_LABELS[key] || text(code);
}

export function triageErrorMessage(error) {
  const code = error && typeof error.code === "string" ? error.code : "";
  const [title, message] = ERROR_MESSAGES[code] || GENERIC_ERROR;
  return { title, message };
}

function text(value) {
  return value === null || value === undefined ? "" : String(value);
}

export function appendTextElement(documentRef, parent, tag, className, value) {
  const element = documentRef.createElement(tag);
  element.className = className;
  element.textContent = value;
  parent.append(element);
  return element;
}

export function repairRefusalLabel(reason) {
  const key = typeof reason === "string" ? reason.toUpperCase() : "";
  return REPAIR_REFUSAL_LABELS[key] || text(reason);
}

export function renderFindingList(documentRef, listElement, findings) {
  listElement.replaceChildren();
  findings.forEach((entry, index) => {
    const finding = entry && entry.finding ? entry.finding : {};
    const item = documentRef.createElement("li");
    item.className = "triage-item";
    appendTextElement(documentRef, item, "p", "triage-item-title",
      `${codeLabel(finding.code)} · ${text(finding.knowledgeId)}`);
    const badgeRow = documentRef.createElement("p");
    badgeRow.className = "triage-item-badges";
    const severityBadge = appendTextElement(documentRef, badgeRow, "span",
      `status-badge status-badge--triage-${text(finding.severity).toLowerCase()}`,
      severityLabel(finding.severity));
    severityBadge.setAttribute("data-status", text(finding.severity));
    const categoryBadge = appendTextElement(documentRef, badgeRow, "span",
      `status-badge status-badge--triage-${text(finding.category).toLowerCase()}`,
      categoryLabel(finding.category));
    categoryBadge.setAttribute("data-status", text(finding.category));
    appendTextElement(documentRef, item, "p", "triage-item-detail", text(finding.detail));
    const open = documentRef.createElement("button");
    open.type = "button";
    open.className = "list-action";
    open.textContent = "檢視內容與定位";
    open.setAttribute("aria-label",
      `檢視內容與定位「${codeLabel(finding.code)} · ${text(finding.knowledgeId)}」`);
    open.setAttribute("data-finding-index", String(index));
    item.append(badgeRow, open);
    listElement.append(item);
  });
}

export function renderFindingDetail(documentRef, elements, finding, pageEvidence = null) {
  elements.triageDetailTitle.textContent =
    `${codeLabel(finding.code)} · ${text(finding.knowledgeId)}`;
  // 衍生證據計數（derived）只表示發布時引用量，不代表證據目前仍有效。
  const evidence = pageEvidence
    && Number.isInteger(pageEvidence.derivedEvidenceChunkCount)
    && Number.isInteger(pageEvidence.derivedEvidenceDocumentCount)
    ? ` · 引用證據：${pageEvidence.derivedEvidenceChunkCount} 個段落／${pageEvidence.derivedEvidenceDocumentCount} 份文件`
    : "";
  elements.triageDetailMeta.textContent =
    `類別：${categoryLabel(finding.category)} · 嚴重度：${severityLabel(finding.severity)} · 路徑：${text(finding.logicalPath)}${evidence}`;
  elements.triageDetailExplanation.textContent = text(finding.detail);
}

export function renderPagePreview(documentRef, pageElement, page) {
  pageElement.replaceChildren();
  appendTextElement(documentRef, pageElement, "p", "triage-page-title", text(page.title));
  appendTextElement(documentRef, pageElement, "p", "triage-page-meta",
    `類型：${pageTypeLabel(page.pageType)} · 版本 ${text(page.revision)} · 知識編號：${text(page.knowledgeId)}`);
}

async function readEnvelope(response) {
  try {
    return await response.json();
  } catch {
    return null;
  }
}


// #778 F15 殘留：篩選表單錯誤與欄位綁定——aria-describedby 已在 HTML 指向提示區，
// 這裡同步 aria-invalid，錯誤出現時標記、清除/成功時移除（比照 #776）。
function markInvalid(field, invalid) {
  if (!field) return;
  if (invalid && typeof field.setAttribute === "function") {
    field.setAttribute("aria-invalid", "true");
  } else if (!invalid && typeof field.removeAttribute === "function") {
    field.removeAttribute("aria-invalid");
  }
}

export function createQualityController(elements, fetchImpl = fetch, documentRef = document) {
  const state = { category: "", severity: "", findings: [], pageEvidence: [], checkedPageCount: 0, fetchedAt: "", selectedIndex: -1 };
  const panelFocus = createDynamicPanelFocus({
    panel: elements.triageDetail,
    heading: elements.triageDetailHeading,
    documentRef
  });
  let repairInFlight = false;
  let listInFlight = false;
  let detailRequest = 0;

  function showTypedError(error, hint = elements.triageHint) {
    const { title, message } = triageErrorMessage(error);
    hint.textContent = `${title}：${message}`;
    if (hint === elements.triageHint) {
      markInvalid(elements.categoryFilter, true);
      markInvalid(elements.severityFilter, true);
    }
  }

  function entryFinding(entry) {
    return entry && entry.finding ? entry.finding : {};
  }

  function visibleFindings() {
    return state.findings.filter(entry => {
      const finding = entryFinding(entry);
      return (state.category === "" || text(finding.category).toUpperCase() === state.category)
        && (state.severity === "" || text(finding.severity).toUpperCase() === state.severity);
    });
  }

  function renderMeta() {
    const when = state.fetchedAt === "" ? "尚未讀取" : `讀取時間：${state.fetchedAt}`;
    elements.triageMeta.textContent =
      `共掃描 ${state.checkedPageCount} 頁 · 符合篩選 ${visibleFindings().length} 項 · ${when}`;
  }

  function renderList() {
    const visible = visibleFindings();
    renderFindingList(documentRef, elements.triageList, visible);
    elements.triageEmpty.hidden = visible.length !== 0;
    renderMeta();
  }

  function reset() {
    // 工作區隔離：切換工作區後不保留診斷項目、詳細資料或篩選狀態。
    detailRequest += 1;
    panelFocus.dismiss();
    state.category = "";
    state.severity = "";
    state.findings = [];
    state.pageEvidence = [];
    state.checkedPageCount = 0;
    state.fetchedAt = "";
    state.selectedIndex = -1;
    elements.categoryFilter.value = "";
    elements.severityFilter.value = "";
    elements.triageList.replaceChildren();
    elements.triageDetail.hidden = true;
    elements.triageDetailTitle.textContent = "";
    elements.triageDetailMeta.textContent = "";
    elements.triageDetailExplanation.textContent = "";
    elements.triagePage.replaceChildren();
    elements.triagePageHint.textContent = "";
    elements.triageRepair.hidden = true;
    elements.triageRepairHint.textContent = "";
    elements.triageRefusal.hidden = true;
    elements.triageRefusal.textContent = "";
    elements.triageHint.textContent = "";
    markInvalid(elements.categoryFilter, false);
    markInvalid(elements.severityFilter, false);
    elements.triageMeta.textContent = "";
  }

  async function refresh() {
    // F21（#768）：清單載入守衛——忙碌期間 aria-busy＋停用重新整理/篩選。
    if (listInFlight) return;
    listInFlight = true;
    elements.triageList.setAttribute?.("aria-busy", "true");
    if (elements.triageRefresh) elements.triageRefresh.disabled = true;
    elements.categoryFilter.disabled = true;
    elements.severityFilter.disabled = true;
    try {
      await refreshFindings();
    } finally {
      listInFlight = false;
      elements.triageList.setAttribute?.("aria-busy", "false");
      if (elements.triageRefresh) elements.triageRefresh.disabled = false;
      elements.categoryFilter.disabled = false;
      elements.severityFilter.disabled = false;
    }
  }

  async function refreshFindings() {
    detailRequest += 1;
    panelFocus.dismiss();
    elements.triageHint.textContent = "";
    markInvalid(elements.categoryFilter, false);
    markInvalid(elements.severityFilter, false);
    let response;
    try {
      response = await fetchImpl(LINT_ENDPOINT);
    } catch {
      showTypedError(null);
      return;
    }
    const envelope = await readEnvelope(response);
    if (!response.ok) {
      showTypedError(envelope && envelope.error);
      return;
    }
    const data = envelope && envelope.data ? envelope.data : null;
    if (!data || !Array.isArray(data.findings)) {
      showTypedError(null);
      return;
    }
    // 後端順序是確定性權威來源；使用者端不重新排序。
    state.findings = data.findings;
    state.pageEvidence = Array.isArray(data.pageEvidence) ? data.pageEvidence : [];
    state.checkedPageCount = Number.isInteger(data.checkedPageCount) ? data.checkedPageCount : 0;
    state.fetchedAt = new Date().toISOString();
    state.selectedIndex = -1;
    panelFocus.dismiss();
    elements.triageDetail.hidden = true;
    renderList();
  }

  function applyFilter() {
    detailRequest += 1;
    panelFocus.dismiss();
    state.category = text(elements.categoryFilter.value).toUpperCase();
    state.severity = text(elements.severityFilter.value).toUpperCase();
    state.selectedIndex = -1;
    elements.triageDetail.hidden = true;
    renderList();
  }

  async function selectFinding(index, opener = null) {
    const visible = visibleFindings();
    const entry = visible[index];
    if (!entry) return;
    const finding = entryFinding(entry);
    const context = panelFocus.begin(opener);
    const request = ++detailRequest;
    state.selectedIndex = index;
    renderFindingDetail(documentRef, elements, finding,
      state.pageEvidence.find(entry => entry && entry.knowledgeId === finding.knowledgeId) || null);
    renderRepairCapability(entry);
    elements.triageDetail.hidden = false;
    elements.triagePageHint.textContent = "";
    elements.triagePage.replaceChildren();
    let response;
    try {
      response = await fetchImpl(`${WIKI_ENDPOINT}/${encodeURIComponent(text(finding.knowledgeId))}`);
    } catch {
      if (request === detailRequest && panelFocus.isCurrent(context)) {
        elements.triagePageHint.textContent = "讀取權威內容失敗，請稍後再試。";
      }
      return;
    }
    const envelope = await readEnvelope(response);
    if (request !== detailRequest || !panelFocus.isCurrent(context)) return;
    if (!response.ok) {
      const { title, message } = triageErrorMessage(envelope && envelope.error);
      elements.triagePageHint.textContent = `${title}：${message}`;
      return;
    }
    const page = envelope && envelope.data ? envelope.data : null;
    if (!isPublishedWikiPage(page, finding.knowledgeId)) {
      elements.triagePageHint.textContent = "讀取權威內容失敗，請稍後再試。";
      return;
    }
    renderPagePreview(documentRef, elements.triagePage, page);
    panelFocus.focusPanel(context);
  }

  function renderRepairCapability(entry) {
    // 只有後端能力明確允許時才提供修復操作；拒絕原因只是已由後端決定的結果之
    // 顯示文字。
    const eligible = entry && entry.repairEligible === true;
    elements.triageRepair.hidden = !eligible;
    elements.triageRepairCreate.disabled = false;
    elements.triageRepairCreate.textContent = "建立修復提案";
    elements.triageRepairHint.textContent = "";
    if (eligible) {
      elements.triageRefusal.hidden = true;
      elements.triageRefusal.textContent = "";
    } else {
      elements.triageRefusal.hidden = false;
      elements.triageRefusal.textContent =
        repairRefusalLabel(entry && entry.repairRefusalReason);
    }
  }

  async function createRepairProposal() {
    // 明確的人工作動並加上防重複送出保護。只把權威識別字送往後端；診斷細節、
    // 路徑與修復文字會在命令執行時由伺服器端重建，過時狀態則在後端安全拒絕。
    if (repairInFlight) return;
    const entry = visibleFindings()[state.selectedIndex];
    const finding = entryFinding(entry);
    if (!entry || entry.repairEligible !== true || text(finding.knowledgeId) === "") return;
    repairInFlight = true;
    elements.triageRepairCreate.disabled = true;
    elements.triageRepairCreate.textContent = "建立修復提案中…";
    elements.triageRepairHint.textContent = "";
    try {
      const response = await fetchImpl(REPAIR_ENDPOINT, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ knowledgeId: text(finding.knowledgeId) })
      });
      const envelope = await readEnvelope(response);
      if (!response.ok) {
        const { title, message } = triageErrorMessage(envelope && envelope.error);
        elements.triageRepairHint.className = "inline-feedback inline-feedback--error";
        elements.triageRepairHint.textContent = `${title}：${message}已重新讀取最新診斷。`;
        await refresh();
        return;
      }
      const duplicate = envelope && envelope.data && envelope.data.duplicate === true;
      elements.triageRepairHint.className = "inline-feedback inline-feedback--success";
      elements.triageRepairHint.textContent = duplicate
        ? "已存在相同狀態的修復提案，未重複建立；請至「審核」繼續。"
        : "修復提案已建立並進入審核；核准後才會產生草稿，核准不會自動發布。請至「審核」繼續。";
      await refresh();
    } catch {
      elements.triageRepairHint.className = "inline-feedback inline-feedback--error";
      elements.triageRepairHint.textContent = "建立修復提案失敗，請稍後再試。";
    } finally {
      repairInFlight = false;
      elements.triageRepairCreate.disabled = false;
      elements.triageRepairCreate.textContent = "建立修復提案";
    }
  }

  function closeDetail() {
    detailRequest += 1;
    state.selectedIndex = -1;
    elements.triageDetail.hidden = true;
    panelFocus.close();
  }

  if (elements.triageList) {
    elements.triageList.addEventListener("click", event => {
      const target = event && event.target;
      const raw = target && typeof target.getAttribute === "function"
        ? target.getAttribute("data-finding-index") : null;
      if (raw === null || raw === "") return;
      const opener = target && typeof target.closest === "function"
        ? target.closest("[data-finding-index]") : target;
      return selectFinding(Number(raw), opener);
    });
  }
  if (elements.triageFilterForm) {
    elements.triageFilterForm.addEventListener("submit", event => {
      if (event && typeof event.preventDefault === "function") event.preventDefault();
      applyFilter();
    });
  }
  if (elements.triageRefresh) {
    elements.triageRefresh.addEventListener("click", () => refresh());
  }
  if (elements.triageDetailClose) {
    elements.triageDetailClose.addEventListener("click", () => closeDetail());
  }
  if (elements.triageRepairCreate) {
    elements.triageRepairCreate.addEventListener("click", () => createRepairProposal());
  }
  if (documentRef && typeof documentRef.addEventListener === "function") {
    documentRef.addEventListener("workspace-changed", () => {
      reset();
      refresh();
    });
  }
  return { refresh, applyFilter, selectFinding, closeDetail, createRepairProposal, reset };
}

function elementsFrom(documentRef) {
  const byId = id => documentRef.getElementById(id);
  return {
    triageFilterForm: byId("triage-filter-form"),
    categoryFilter: byId("triage-category-filter"),
    severityFilter: byId("triage-severity-filter"),
    triageRefresh: byId("triage-refresh"),
    triageHint: byId("triage-hint"),
    triageMeta: byId("triage-meta"),
    triageEmpty: byId("triage-empty"),
    triageList: byId("triage-list"),
    triageDetail: byId("triage-detail"),
    triageDetailHeading: byId("triage-detail-heading"),
    triageDetailTitle: byId("triage-detail-title"),
    triageDetailMeta: byId("triage-detail-meta"),
    triageDetailExplanation: byId("triage-detail-explanation"),
    triagePage: byId("triage-page"),
    triagePageHint: byId("triage-page-hint"),
    triageDetailClose: byId("triage-detail-close"),
    triageRepair: byId("triage-repair"),
    triageRepairCreate: byId("triage-repair-create"),
    triageRepairHint: byId("triage-repair-hint"),
    triageRefusal: byId("triage-refusal")
  };
}

export function bootstrapQualityUi(documentRef = document) {
  const elements = elementsFrom(documentRef);
  if (!elements.triageList) return null;
  const controller = createQualityController(elements, fetch, documentRef);
  controller.refresh();
  return controller;
}

if (typeof document !== "undefined") bootstrapQualityUi();
