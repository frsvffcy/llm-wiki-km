import { createDynamicPanelFocus } from "./dynamic-panel-focus.js";

/**
 * Inbox Browser surface (#352, #451): a first-mile projection of the existing `/api/v1/inbox`
 * and `/api/v1/documents` contracts — paged/filtered document list with the two typed
 * backend states plus the application-owned usability/readiness projection, single/batch
 * upload, rescan, soft delete, bounded automatic processing, retry, and extracted-content
 * preview. Browser upload opts into backend-owned bounded processing; this module never
 * chains extraction/indexing itself and never derives search readiness from parseStatus.
 * When the current workspace changes, all state is reset and re-fetched.
 */

const INBOX_ENDPOINT = "/api/v1/inbox";

/**
 * 網頁剪藏 egress 揭露（#764）：擷取前明示將連線的網站。
 * 只解析主機名呈現，不做任何連線；不合法網址回到一般揭露文案。
 */
export function clipDisclosureText(url) {
  const base = "剪藏會由本機後端連線至該網站擷取公開 HTML，"
    + "不帶登入憑證與 cookie；需要登入的頁面無法剪藏。";
  if (typeof url !== "string" || url.trim() === "") return base;
  try {
    const parsed = new URL(url.trim());
    if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return base;
    return `剪藏將連線至 ${parsed.host} 擷取公開 HTML，`
      + "不帶登入憑證與 cookie；需要登入的頁面無法剪藏。";
  } catch {
    return base;
  }
}
const DOCUMENTS_ENDPOINT_BASE = "/api/v1/documents";
const PAGE_SIZE = 20;

export const DOCUMENT_STATUSES = Object.freeze([
  "PENDING", "PROCESSING", "PROCESSED", "ARCHIVED", "DUPLICATE",
  "UNSUPPORTED", "NEED_OCR", "FAILED", "DELETED", "SUPERSEDED"
]);

/**
 * Inbox state contract (#451): `status` is the document lifecycle and `parseStatus`
 * is the independent extraction lifecycle. Only PENDING/DUPLICATE can appear in the
 * inbox projection (DELETED/SUPERSEDED/ARCHIVED are excluded by the backend base
 * condition; PROCESSING/PROCESSED/FAILED/UNSUPPORTED/NEED_OCR are never written to
 * `document.status` in production). The lifecycle filter must not offer extraction
 * states, and extraction states filter `document.parse_status` only.
 */
export const LIFECYCLE_FILTER_STATUSES = Object.freeze(["PENDING", "DUPLICATE"]);

export const PARSE_STATUSES = Object.freeze(["PROCESSED", "FAILED", "UNSUPPORTED", "NEED_OCR"]);

/**
 * 可用狀態篩選軸（#786 F21）：值域與後端 usability 投影列舉一致，
 * 篩選判定由後端 readiness 權威執行，Browser 不自行推導可用狀態。
 */
export const USABILITY_FILTER_STATUSES = Object.freeze([
  "READY_TO_USE", "PROCESSING", "NOT_PROCESSED", "INDEX_PENDING", "INDEX_STALE",
  "NOT_SEARCHABLE", "NEED_OCR", "UNSUPPORTED", "FAILED", "DUPLICATE"
]);

const STATUS_LABELS = Object.freeze({
  PENDING: "待處理",
  PROCESSING: "處理中",
  PROCESSED: "已處理",
  ARCHIVED: "已封存",
  DUPLICATE: "重複檔案",
  UNSUPPORTED: "不支援的格式",
  NEED_OCR: "需要 OCR",
  FAILED: "處理失敗",
  DELETED: "已刪除",
  SUPERSEDED: "已由新版取代"
});

const PARSE_STATUS_LABELS = Object.freeze({
  PROCESSED: "已抽取",
  FAILED: "抽取失敗",
  UNSUPPORTED: "不支援抽取",
  NEED_OCR: "需要 OCR"
});

const NOT_EXTRACTED_LABEL = "尚未抽取";


const USABILITY_LABELS = Object.freeze({
  PROCESSING: "系統正在處理",
  READY_TO_USE: "可以開始使用",
  NOT_PROCESSED: "尚未處理",
  INDEX_PENDING: "搜尋索引尚未就緒",
  INDEX_STALE: "搜尋索引需要更新",
  NOT_SEARCHABLE: "沒有可搜尋內容",
  NEED_OCR: "需要 OCR",
  UNSUPPORTED: "不支援此格式",
  FAILED: "處理失敗",
  DUPLICATE: "內容已存在"
});

const USABILITY_DETAILS = Object.freeze({
  PROCESSING: "系統會自動完成文字抽取與搜尋索引，完成後即可提問。",
  READY_TO_USE: "文件已完成處理，搜尋索引已是最新版本。",
  NOT_PROCESSED: "尚未完成處理，可重新啟動處理。",
  INDEX_PENDING: "文件已抽取，但搜尋索引尚未同步完成；目前不會把它當成可搜尋內容。",
  INDEX_STALE: "文件內容已變動，現有搜尋索引不再符合目前內容；請重新處理。",
  NOT_SEARCHABLE: "文件沒有符合目前搜尋索引條件的可用內容。",
  NEED_OCR: "文件缺少可用文字層（多為掃描 PDF）。可依快速入門指南啟用本機 OCR 後，重新處理此文件。",
  UNSUPPORTED: "目前不支援此文件格式的文字抽取。",
  FAILED: "自動處理失敗，可重新處理。",
  DUPLICATE: "內容與既有文件相同，不會重複處理。"
});

export function usabilityLabel(usability) {
  const key = usability && typeof usability.status === "string"
    ? usability.status.toUpperCase() : "";
  return USABILITY_LABELS[key] || "無法確認可用狀態";
}

export function usabilityDetail(usability) {
  const key = usability && typeof usability.status === "string"
    ? usability.status.toUpperCase() : "";
  return USABILITY_DETAILS[key] || "請重新整理後再確認。";
}

/** Only these statuses may be removed, exactly as the backend soft-delete contract allows. */
export const DELETABLE_STATUSES = Object.freeze([
  "PENDING", "FAILED", "DUPLICATE", "UNSUPPORTED", "NEED_OCR"
]);

const EXTRACTION_ERROR_MESSAGES = Object.freeze({
  EXTRACTION_PARSE_FAILED: "文件內容無法讀取",
  EXTRACTION_RESOURCE_LIMIT: "文件超過抽取資源上限",
  EXTRACTION_SOURCE_UNAVAILABLE: "來源檔案目前無法讀取",
  EXTRACTION_UNSUPPORTED_TYPE: "不支援的檔案格式",
  OCR_REQUIRED: "此文件需要 OCR 後才能抽取，可依快速入門指南啟用本機 OCR 後重新處理",
  EXTRACTED_CONTENT_NOT_FOUND: "此文件尚未有抽取內容，請先執行抽取。"
});

const ERROR_MESSAGES = Object.freeze({
  NO_ACTIVE_WORKSPACE: ["尚未開啟知識庫", "請先在工作區建立或選擇工作區。"],
  DOCUMENT_NOT_FOUND: ["找不到文件", "指定的文件不存在或已移除，請重新整理清單。"],
  DOCUMENT_ALREADY_PROCESSED: ["文件已處理", "此文件已進入處理流程，無法移除。"],
  DOCUMENT_NOT_DELETED: ["無法復原", "此文件未處於已移除狀態，請重新整理清單。"],
  DOCUMENT_RESTORE_UNAVAILABLE: ["無法復原", "保留的檔案已不存在（可能已超過保留期），無法復原此文件。"],
  INVALID_REQUEST: ["要求不正確", "請確認輸入內容後再試一次。"]
});

const GENERIC_ERROR = ["文件操作失敗", "發生未預期的問題，請稍後再試。"];

const CLIENT_FAILURE_MESSAGES = Object.freeze({
  TRANSPORT: ["無法更新文件清單", "無法連線到應用程式；目前顯示的處理狀態可能已過期，請確認應用程式仍在執行後重新整理。"],
  JSON: ["無法讀取文件回應", "服務回應格式不正確；目前顯示的處理狀態可能已過期，請重新整理。"],
  RENDER: ["無法更新文件畫面", "已取得最新資料，但畫面更新失敗；目前顯示的處理狀態可能已過期，請重新整理。"],
  TIMER: ["無法自動更新處理進度", "已顯示目前進度，但自動更新未啟動；請重新整理以取得最新狀態。"]
});

export function statusLabel(status) {
  const key = typeof status === "string" ? status.toUpperCase() : "";
  return STATUS_LABELS[key] || text(status);
}

export function parseStatusLabel(parseStatus) {
  const key = typeof parseStatus === "string" ? parseStatus.toUpperCase() : "";
  if (!key) return NOT_EXTRACTED_LABEL;
  return PARSE_STATUS_LABELS[key] || text(parseStatus);
}

export function extractActionLabel(parseStatus) {
  const key = typeof parseStatus === "string" ? parseStatus.toUpperCase() : "";
  return key === "PROCESSED" ? "重新抽取" : "執行抽取";
}

export function isDeletable(status) {
  const key = typeof status === "string" ? status.toUpperCase() : "";
  return DELETABLE_STATUSES.includes(key);
}

export function extractionOutcome(extraction, error) {
  if (error) {
    const code = typeof error.code === "string" ? error.code : "";
    return {
      tone: "failed",
      label: EXTRACTION_ERROR_MESSAGES[code] || "抽取失敗",
      detail: error.message ? text(error.message) : ""
    };
  }
  const parseStatus = extraction && typeof extraction.parseStatus === "string"
    ? extraction.parseStatus.toUpperCase() : "";
  if (parseStatus === "PROCESSED") {
    return {
      tone: "success",
      label: `抽取完成，共 ${text(extraction.chunkCount)} 個片段`,
      detail: ""
    };
  }
  if (parseStatus === "UNSUPPORTED") {
    return {
      tone: "unsupported",
      label: "不支援的檔案格式",
      detail: extraction.errorMessage ? text(extraction.errorMessage) : ""
    };
  }
  if (parseStatus === "NEED_OCR") {
    return {
      tone: "need-ocr",
      label: "此文件需要 OCR 後才能抽取",
      detail: "可依快速入門指南啟用本機 OCR 後，重新處理此文件。"
    };
  }
  return { tone: "failed", label: "抽取失敗", detail: "" };
}

export function inboxErrorMessage(error) {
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

export function formatFileSize(bytes) {
  const value = Number(bytes);
  if (!Number.isFinite(value) || value < 0) return "";
  if (value < 1024) return `${value} B`;
  if (value < 1024 * 1024) return `${(value / 1024).toFixed(1)} KB`;
  return `${(value / (1024 * 1024)).toFixed(1)} MB`;
}

/**
 * F19（#762）：輪詢重繪不得銷毀鍵盤焦點。以 documentId 為鍵重用列節點並
 * 原地更新徽章／說明／動作；動作集合不變時按鈕節點 identity 不變，焦點
 * 自然保留。動作集合改變（例如處理完成後「重新處理」換成「開始提問」）且
 * 焦點原在該列動作上時，把焦點移到同列的同鍵動作，缺席則移到同列第一個
 * 動作，不讓焦點掉回 body。快取以 list 元素為鍵，workspace 切換的 reset
 * 必須清除，避免跨 workspace 重用同 documentId 的舊列。
 */
const inboxRowCache = new WeakMap();

export function clearInboxRowCache(list) {
  if (list) inboxRowCache.delete(list);
}

function removeChildElement(parent, child) {
  if (typeof parent.removeChild === "function") {
    parent.removeChild(child);
    return;
  }
  const index = parent.children.indexOf(child);
  if (index >= 0) parent.children.splice(index, 1);
}

function insertChildElement(parent, child, index) {
  if (typeof parent.insertBefore === "function") {
    parent.insertBefore(child, parent.children[index] || null);
    return;
  }
  parent.children.splice(index, 0, child);
}

function createInboxRowEntry(documentRef) {
  const item = documentRef.createElement("li");
  item.className = "inbox-item";
  const name = appendTextElement(documentRef, item, "p", "inbox-file-name", "");
  const metadata = documentRef.createElement("p");
  metadata.className = "inbox-item-meta";
  const metaText = appendTextElement(documentRef, metadata, "span", "inbox-item-meta-text", "");
  const badge = appendTextElement(documentRef, metadata, "span", "status-badge", "");
  item.append(metadata);
  const detail = appendTextElement(documentRef, item, "p", "inbox-usability-detail", "");
  return {
    item, name, metaText, badge, detail,
    error: null, sourceLink: null, actionRow: null, actionSignature: null,
    actionElements: new Map(), actions: {}, documentId: null, fileName: ""
  };
}

function desiredInboxActions(data, usability, actions) {
  const parseKey = typeof data.parseStatus === "string" ? data.parseStatus.toUpperCase() : "";
  const nextAction = typeof usability.nextAction === "string"
    ? usability.nextAction.toUpperCase() : "";
  const desired = [];
  if (nextAction === "START_USING") desired.push("use");
  if (nextAction === "RETRY_PROCESSING" && typeof actions.onExtract === "function") {
    desired.push("extract");
  }
  if (parseKey === "PROCESSED" && typeof actions.onPreview === "function") {
    desired.push("preview");
  }
  // #569：已抽取文件提供整理入口；實際面板由 organize-ui 經 open-organize 事件開啟，
  // 此處不持有 organize 狀態、不做任何分類推導。
  if (parseKey === "PROCESSED" && typeof actions.onOrganize === "function") {
    desired.push("organize");
  }
  if (typeof actions.onRemove === "function" && isDeletable(data.status)) {
    desired.push("remove");
  }
  return desired;
}

function createInboxActionElement(documentRef, entry, key) {
  // 處理器一律經 entry.actions／entry.documentId 派發，重用節點時不會
  // 捕捉到過期的 actions 物件。
  if (key === "use") {
    const use = documentRef.createElement("a");
    use.className = "wiki-handoff inbox-use list-action";
    use.textContent = "開始提問";
    return use;
  }
  const button = documentRef.createElement("button");
  button.type = "button";
  if (key === "extract") {
    button.className = "inbox-extract";
    button.textContent = "重新處理";
    button.addEventListener("click", () => entry.actions.onExtract(entry.documentId));
  } else if (key === "preview") {
    button.className = "inbox-preview";
    button.textContent = "檢視處理內容";
    button.addEventListener("click", event =>
      entry.actions.onPreview(entry.documentId, event && event.currentTarget));
  } else if (key === "organize") {
    button.className = "inbox-organize";
    button.textContent = "整理與標籤";
    button.addEventListener("click", event =>
      entry.actions.onOrganize(entry.documentId, event && event.currentTarget));
  } else {
    button.className = "inbox-remove";
    button.textContent = "移除文件";
    button.addEventListener("click", () =>
      entry.actions.onRemove(entry.documentId, entry.fileName));
  }
  return button;
}

function updateInboxRow(documentRef, entry, data, actions, focusedActionKey) {
  entry.actions = actions;
  entry.documentId = data.documentId;
  entry.fileName = text(data.fileName);
  entry.name.textContent = text(data.fileName);
  entry.metaText.textContent =
    `${text(data.extension)} · ${formatFileSize(data.fileSize)} · 建立於 ${text(data.createdAt)}`;
  const usability = data.usability && typeof data.usability === "object" ? data.usability : {};
  const usabilityKey = typeof usability.status === "string"
    ? usability.status.toUpperCase() : "";
  entry.badge.className =
    `status-badge status-badge--usability-${usabilityKey.toLowerCase() || "unknown"}`;
  entry.badge.textContent = usabilityLabel(usability);
  entry.badge.setAttribute("data-usability-status", usabilityKey);
  entry.detail.textContent = usabilityDetail(usability);
  const sourceUrl = typeof data.sourceUrl === "string" ? data.sourceUrl : "";
  if (/^https?:\/\//i.test(sourceUrl)) {
    if (!entry.sourceLink) {
      entry.sourceLink = documentRef.createElement("a");
      entry.sourceLink.className = "inbox-source-link";
      entry.sourceLink.textContent = "來源連結";
      entry.sourceLink.target = "_blank";
      entry.sourceLink.rel = "noopener noreferrer";
      insertChildElement(entry.item, entry.sourceLink, 3);
    }
    entry.sourceLink.href = sourceUrl;
  } else if (entry.sourceLink) {
    removeChildElement(entry.item, entry.sourceLink);
    entry.sourceLink = null;
  }
  if (data.errorCode) {
    if (!entry.error) {
      entry.error = documentRef.createElement("p");
      entry.error.className = "inbox-item-error";
      insertChildElement(entry.item, entry.error, 3);
    }
    entry.error.textContent =
      `${text(data.errorCode)}${data.errorMessage ? `：${text(data.errorMessage)}` : ""}`;
  } else if (entry.error) {
    removeChildElement(entry.item, entry.error);
    entry.error = null;
  }
  const desired = desiredInboxActions(data, usability, actions);
  const signature = desired.join(",");
  if (signature !== entry.actionSignature) {
    if (entry.actionRow) {
      removeChildElement(entry.item, entry.actionRow);
      entry.actionRow = null;
    }
    const previousActions = entry.actionElements;
    entry.actionElements = new Map();
    if (desired.length > 0) {
      const actionRow = documentRef.createElement("div");
      actionRow.className = "inbox-actions";
      desired.forEach(key => {
        // 同鍵動作重用原節點：狀態改變時焦點所在的按鈕 identity 不變。
        const element = previousActions.get(key)
          || createInboxActionElement(documentRef, entry, key);
        entry.actionElements.set(key, element);
        actionRow.append(element);
      });
      entry.actionRow = actionRow;
      entry.item.append(actionRow);
    }
    entry.actionSignature = signature;
    if (focusedActionKey !== null && entry.actionElements.size > 0) {
      const successor = entry.actionElements.get(focusedActionKey)
        || entry.actionElements.values().next().value;
      successor.focus();
    }
  }
  const use = entry.actionElements.get("use");
  if (use) {
    use.href = `#/ask?documentId=${encodeURIComponent(String(data.documentId))}`;
  }
  // F15（#768）：泛用動作按鈕以 aria-label 帶項目名，螢幕閱讀器可區分列。
  const actionLabels = {
    use: "開始提問", extract: "重新處理", preview: "檢視處理內容",
    organize: "整理與標籤", remove: "移除文件"
  };
  entry.actionElements.forEach((element, key) => {
    element.setAttribute("aria-label",
      `${actionLabels[key] || key}「${entry.fileName}」`);
  });
}

export function renderInboxList(elements, rows, pageMeta, documentRef = document, actions = {}) {
  const items = Array.isArray(rows) ? rows : [];
  // Pager state stays honest on every render, including the empty list.
  const meta = pageMeta && typeof pageMeta === "object" ? pageMeta : {};
  elements.pageInfo.textContent = Number.isFinite(meta.totalPages)
    ? `第 ${(meta.number ?? 0) + 1} / ${meta.totalPages} 頁（共 ${meta.totalElements} 筆）`
    : "";
  elements.prevPage.disabled = !(meta.number > 0);
  elements.nextPage.disabled = Number.isFinite(meta.totalPages)
    ? !(meta.number < meta.totalPages - 1) : true;
  if (items.length === 0) {
    clearInboxRowCache(elements.list);
    elements.list.replaceChildren();
    elements.empty.hidden = false;
    return;
  }
  elements.empty.hidden = true;
  let cache = inboxRowCache.get(elements.list);
  if (!cache) {
    cache = new Map();
    inboxRowCache.set(elements.list, cache);
  }
  const active = documentRef ? documentRef.activeElement : null;
  const nextCache = new Map();
  const orderedItems = [];
  items.forEach((row, index) => {
    const data = row && typeof row === "object" ? row : {};
    const key = data.documentId === null || data.documentId === undefined
      ? `row-${index}` : String(data.documentId);
    let entry = cache.get(key);
    if (!entry) entry = createInboxRowEntry(documentRef);
    let focusedActionKey = null;
    if (active) {
      for (const [actionKey, element] of entry.actionElements) {
        if (element === active) focusedActionKey = actionKey;
      }
    }
    updateInboxRow(documentRef, entry, data, actions, focusedActionKey);
    nextCache.set(key, entry);
    orderedItems.push(entry.item);
  });
  inboxRowCache.set(elements.list, nextCache);
  // 列集合與順序未變時完全不碰 list 子節點，焦點與捲動位置都不受輪詢干擾；
  // 改變時才重排，並在焦點因移除而遺失時以 documentId＋動作鍵還原。
  const currentItems = Array.from(elements.list.children || []);
  const unchanged = currentItems.length === orderedItems.length
    && currentItems.every((item, index) => item === orderedItems[index]);
  if (!unchanged) {
    let focusRestore = null;
    if (active) {
      for (const entry of nextCache.values()) {
        for (const element of entry.actionElements.values()) {
          if (element === active) focusRestore = element;
        }
      }
    }
    elements.list.replaceChildren(...orderedItems);
    if (focusRestore && documentRef.activeElement !== focusRestore) {
      focusRestore.focus();
    }
  }
}

export function renderBatchResult(elements, batch, documentRef = document) {
  elements.batchResult.replaceChildren();
  const data = batch && typeof batch === "object" ? batch : {};
  // Partial failure must stay visible: the summary is only "all accepted" when the
  // backend reports zero failures (challenge case 3).
  const summary = `批次上傳：共 ${text(data.total)} 檔，接受 ${text(data.accepted)}，`
    + `重複 ${text(data.duplicate)}，失敗 ${text(data.failed)}`;
  appendTextElement(documentRef, elements.batchResult, "p", "inbox-batch-summary", summary);
  const failures = Array.isArray(data.failures) ? data.failures : [];
  if (failures.length > 0) {
    const list = documentRef.createElement("ul");
    list.className = "inbox-batch-failures";
    failures.forEach(failure => {
      const data2 = failure && typeof failure === "object" ? failure : {};
      appendTextElement(documentRef, list, "li", "inbox-batch-failure",
        `${text(data2.fileName)}：${text(data2.error)}`);
    });
    elements.batchResult.append(list);
  }
  elements.batchResult.hidden = false;
}

export function renderRescan(elements, rescan, documentRef = document) {
  const data = rescan && typeof rescan === "object" ? rescan : {};
  elements.rescanResult.textContent = `重新掃描完成：新文件 ${text(data.newDocuments)}，`
    + `重複 ${text(data.duplicates)}，既有 ${text(data.existing)}，移除 ${text(data.removed)}`;
  elements.rescanResult.hidden = false;
}

export function renderPreview(elements, preview, documentRef = document) {
  const data = preview && typeof preview === "object" ? preview : {};
  elements.previewPanel.hidden = false;
  elements.previewMeta.textContent = `文件 ${text(data.documentId)}：抽取狀態 ${text(data.parseStatus)}，`
    + `共 ${text(data.chunkCount)} 個片段（預覽為每片段前 2000 字元的受限長度摘要）`;
  elements.previewChunks.replaceChildren();
  const chunks = Array.isArray(data.chunks) ? data.chunks : [];
  chunks.forEach(chunk => {
    const item = documentRef.createElement("li");
    item.className = "preview-chunk";
    appendTextElement(documentRef, item, "p", "preview-chunk-index",
      `片段 ${text(chunk && chunk.chunkIndex)}`);
    appendTextElement(documentRef, item, "p", "preview-chunk-content",
      text(chunk && chunk.content));
    elements.previewChunks.append(item);
  });
  const meta = data.page && typeof data.page === "object" ? data.page : {};
  elements.previewPageInfo.textContent = Number.isFinite(meta.totalPages)
    ? `預覽第 ${(meta.number ?? 0) + 1} / ${meta.totalPages} 頁` : "";
  elements.previewPrev.disabled = !(meta.number > 0);
  elements.previewNext.disabled = Number.isFinite(meta.totalPages)
    ? !(meta.number < meta.totalPages - 1) : true;
}

async function readEnvelope(response) {
  try {
    return await response.json();
  } catch {
    return null;
  }
}

/**
 * Browser host method 必須透過所屬 global object 呼叫。若把 Window.setTimeout
 * 複製到其他物件後當作 method 呼叫，可能因 receiver 不合法而無法排入第一個
 * PROCESSING poll。
 */
export function createBrowserTimers(globalRef = globalThis) {
  return {
    set: (callback, delay) => globalRef.setTimeout(callback, delay),
    clear: timerId => globalRef.clearTimeout(timerId)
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

export function createInboxController(elements, fetchImpl = fetch, documentRef = document,
                                      timers = createBrowserTimers(), diagnostics = console,
                                      confirmImpl = message =>
                                        typeof confirm !== "function" || confirm(message)) {
  const state = { page: 0, status: "", parseStatus: "", usability: "", documentId: null, previewPage: 0 };
  // F14（#786）：最近一次移除的復原入口；失敗保留供重試，workspace 切換清除。
  let pendingUndo = null;
  const panelFocus = createDynamicPanelFocus({
    panel: elements.previewPanel,
    heading: elements.previewHeading,
    documentRef
  });
  let inFlight = false;
  let processingRefreshTimer = null;
  let previewRequest = 0;
  let previewContext = null;
  // F19（#762）：記住每份文件上次觀察到的 usability，只在轉為
  // READY_TO_USE 的那一次以 polite live region 播報；首次載入已就緒
  // 不播報，維持就緒不重複播報。
  const knownUsability = new Map();

  function announceReadyTransitions(rows) {
    const readyNames = [];
    rows.forEach(row => {
      if (!row || row.documentId === null || row.documentId === undefined) return;
      const key = String(row.documentId);
      const status = row.usability && typeof row.usability.status === "string"
        ? row.usability.status.toUpperCase() : "";
      const previous = knownUsability.get(key);
      if (previous !== undefined && previous !== "READY_TO_USE"
          && status === "READY_TO_USE") {
        readyNames.push(text(row.fileName));
      }
      knownUsability.set(key, status);
    });
    if (readyNames.length > 0 && elements.announcement) {
      elements.announcement.textContent =
        readyNames.map(name => `「${name}」可以開始使用。`).join("");
    }
  }

  function scheduleProcessingRefresh(rows) {
    const processing = rows.some(row => row && row.usability
      && String(row.usability.status || "").toUpperCase() === "PROCESSING");
    if (!processing) {
      if (processingRefreshTimer !== null) {
        timers.clear(processingRefreshTimer);
        processingRefreshTimer = null;
      }
      return;
    }
    if (processingRefreshTimer !== null) return;
    processingRefreshTimer = timers.set(async () => {
      processingRefreshTimer = null;
      if (inFlight) {
        // The timer may race with another mutation/filter refresh. Re-arm from
        // the last authoritative PROCESSING row instead of silently dropping
        // automatic progress and forcing a manual Browser refresh.
        scheduleProcessingRefresh(rows);
        return;
      }
      await refresh();
    }, 750);
  }

  // F21（#768）：hint 依語意套用 tone，成功訊息不再以錯誤紅呈現。
  function setHint(message, tone = "info") {
    elements.hint.textContent = message;
    elements.hint.className = `inline-feedback inline-feedback--${tone}`;
    if (tone === "success") {
      markInvalid(elements.fileInput, false);
      markInvalid(elements.batchInput, false);
      markInvalid(elements.clipInput, false);
    }
  }

  function showTypedError(error) {
    const { title, message } = inboxErrorMessage(error);
    setHint(`${title}：${message}`, "error");
  }

  function showClientFailure(stage) {
    const [title, message] = CLIENT_FAILURE_MESSAGES[stage] || GENERIC_ERROR;
    setHint(`${title}：${message}`, "error");
    // 只留下 stable、無內容的證據，用來區分未進入 Spring 的 Browser failure。
    // 禁止記錄 response body、文件資料、exception message 或 raw exception。
    if (diagnostics && typeof diagnostics.error === "function") {
      diagnostics.error("Inbox client failure", {
        code: `INBOX_LIST_${stage}_FAILED`,
        stage
      });
    }
  }

  function reset() {
    // Workspace isolation: nothing from the previous workspace survives a switch.
    if (processingRefreshTimer !== null) {
      timers.clear(processingRefreshTimer);
      processingRefreshTimer = null;
    }
    previewRequest += 1;
    previewContext = null;
    knownUsability.clear();
    if (elements.announcement) elements.announcement.textContent = "";
    clearInboxRowCache(elements.list);
    panelFocus.dismiss();
    state.page = 0;
    state.status = "";
    state.parseStatus = "";
    state.usability = "";
    state.documentId = null;
    state.previewPage = 0;
    hideUndo();
    elements.statusFilter.value = "";
    if (elements.parseStatusFilter) elements.parseStatusFilter.value = "";
    if (elements.usabilityFilter) elements.usabilityFilter.value = "";
    elements.list.replaceChildren();
    elements.batchResult.hidden = true;
    elements.batchResult.replaceChildren();
    elements.rescanResult.hidden = true;
    elements.previewPanel.hidden = true;
    elements.pageInfo.textContent = "";
  }

  async function fetchList() {
    // Internal list fetch without the in-flight guard (#517): the caller must
    // already hold the lock (`refresh` acquires it; mutations hold it across
    // the mutation + follow-up fetch). Success leaves `hint` untouched so a
    // mutation success message set by the caller survives; failure renders the
    // typed list error. Returns true only when the list was re-rendered from
    // backend authority (no optimistic local rows).
    const params = new URLSearchParams({ page: String(state.page), size: String(PAGE_SIZE) });
    if (state.status) params.set("status", state.status);
    if (state.parseStatus) params.set("parseStatus", state.parseStatus);
    if (state.usability) params.set("usability", state.usability);

    let response;
    try {
      response = await fetchImpl(`${INBOX_ENDPOINT}?${params.toString()}`);
    } catch {
      showClientFailure("TRANSPORT");
      return false;
    }

    let envelope;
    try {
      envelope = await response.json();
    } catch {
      showClientFailure("JSON");
      return false;
    }
    if (!response.ok) {
      showTypedError(envelope && envelope.error ? envelope.error : undefined);
      return false;
    }

    const rows = envelope && Array.isArray(envelope.data) ? envelope.data : [];
    const pageMeta = envelope && envelope.page ? envelope.page : null;
    try {
      renderInboxList(elements, rows, pageMeta, documentRef, {
        onExtract: extract,
        onPreview: (documentId, opener) => openPreview(documentId, 0, opener),
        onOrganize: openOrganize,
        onRemove: remove
      });
    } catch {
      showClientFailure("RENDER");
      return false;
    }
    announceReadyTransitions(rows);
    try {
      scheduleProcessingRefresh(rows);
    } catch {
      showClientFailure("TIMER");
      return false;
    }
    return true;
  }

  async function refresh() {
    if (inFlight) return;
    inFlight = true;
    elements.hint.textContent = "";
    elements.list.setAttribute?.("aria-busy", "true");
    elements.prevPage.disabled = true;
    elements.nextPage.disabled = true;
    try {
      const listOk = await fetchList();
      if (!listOk) {
        // 載入失敗時還原分頁可用性，避免守衛把按鈕永久停用。
        elements.prevPage.disabled = !(state.page > 0);
        elements.nextPage.disabled = false;
      }
    } finally {
      inFlight = false;
      elements.list.setAttribute?.("aria-busy", "false");
    }
  }

  async function uploadSingle(event) {
    event.preventDefault();
    if (inFlight) return;
    const file = elements.fileInput.files && elements.fileInput.files[0];
    if (!file) {
      setHint("請先選擇要上傳的檔案。", "warning");
      markInvalid(elements.fileInput, true);
      if (typeof elements.fileInput.focus === "function") elements.fileInput.focus();
      return;
    }
    markInvalid(elements.fileInput, false);
    inFlight = true;
    setHint("上傳中…", "info");
    try {
      const data = new FormData();
      data.append("file", file);
      const response = await fetchImpl(INBOX_ENDPOINT + "/files?autoProcess=true",
        { method: "POST", body: data });
      const envelope = await readEnvelope(response);
      if (!response.ok) {
        showTypedError(envelope && envelope.error ? envelope.error : undefined);
        return;
      }
      const uploaded = envelope.data || {};
      const successMessage = uploaded.duplicate
        ? `「${text(uploaded.fileName)}」為重複檔案：內容與既有文件相同。`
        : `「${text(uploaded.fileName)}」已上傳，系統會自動處理；完成後即可開始提問。`;
      elements.fileInput.value = "";
      // Mutation holds the lock, so follow-up must use fetchList(): refresh()
      // would early-return on inFlight and leave a stale projection (#517).
      // Filter/page state is preserved because fetchList reuses current state.
      const listOk = await fetchList();
      if (!listOk) return;
      setHint(successMessage, "success");
    } catch {
      showTypedError(undefined);
    } finally {
      inFlight = false;
    }
  }

  async function uploadBatch(event) {
    event.preventDefault();
    if (inFlight) return;
    const files = Array.from(elements.batchInput.files || []);
    if (files.length === 0) {
      setHint("請先選擇要批次上傳的檔案。", "warning");
      markInvalid(elements.batchInput, true);
      if (typeof elements.batchInput.focus === "function") elements.batchInput.focus();
      return;
    }
    markInvalid(elements.batchInput, false);
    inFlight = true;
    setHint("批次上傳中…", "info");
    try {
      const data = new FormData();
      files.forEach(file => data.append("files", file));
      const response = await fetchImpl(INBOX_ENDPOINT + "/files/batch?autoProcess=true",
        { method: "POST", body: data });
      const envelope = await readEnvelope(response);
      if (!response.ok) {
        showTypedError(envelope && envelope.error ? envelope.error : undefined);
        return;
      }
      renderBatchResult(elements, envelope.data, documentRef);
      const listOk = await fetchList();
      if (!listOk) return;
      elements.hint.textContent = "";
    } catch {
      showTypedError(undefined);
    } finally {
      inFlight = false;
    }
  }

  async function clipWebPage(event) {
    event.preventDefault();
    if (inFlight) return;
    const url = elements.clipInput && typeof elements.clipInput.value === "string"
      ? elements.clipInput.value.trim() : "";
    if (!url) {
      setHint("請先貼上要剪藏的公開網頁網址。", "warning");
      markInvalid(elements.clipInput, true);
      if (elements.clipInput && typeof elements.clipInput.focus === "function") {
        elements.clipInput.focus();
      }
      return;
    }
    markInvalid(elements.clipInput, false);
    inFlight = true;
    setHint("剪藏中…", "info");
    try {
      const response = await fetchImpl(INBOX_ENDPOINT + "/clips", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ url, autoProcess: true })
      });
      const envelope = await readEnvelope(response);
      if (!response.ok) {
        showTypedError(envelope && envelope.error ? envelope.error : undefined);
        return;
      }
      const clipped = envelope.data || {};
      const successMessage = clipped.duplicate
        ? `「${text(clipped.fileName)}」為重複內容：與既有文件相同。`
        : `已剪藏「${text(clipped.fileName)}」，系統會自動處理；完成後即可開始提問。`;
      elements.clipInput.value = "";
      updateClipDisclosure();
      const listOk = await fetchList();
      if (!listOk) return;
      setHint(successMessage, "success");
    } catch {
      showTypedError(undefined);
    } finally {
      inFlight = false;
    }
  }

  function updateClipDisclosure() {
    if (!elements.clipDisclosure) return;
    const url = elements.clipInput && typeof elements.clipInput.value === "string"
      ? elements.clipInput.value.trim() : "";
    elements.clipDisclosure.textContent = clipDisclosureText(url);
  }

  async function rescan() {
    if (inFlight) return;
    inFlight = true;
    elements.hint.textContent = "";
    try {
      const response = await fetchImpl(INBOX_ENDPOINT + "/rescan", { method: "POST" });
      const envelope = await readEnvelope(response);
      if (!response.ok) {
        showTypedError(envelope && envelope.error ? envelope.error : undefined);
        return;
      }
      renderRescan(elements, envelope.data, documentRef);
      await fetchList();
    } catch {
      showTypedError(undefined);
    } finally {
      inFlight = false;
    }
  }

  async function extract(documentId) {
    if (inFlight) return;
    inFlight = true;
    setHint("重新處理中…", "info");
    try {
      const response = await fetchImpl(
        `${DOCUMENTS_ENDPOINT_BASE}/${documentId}/extract`, { method: "POST" });
      const envelope = await readEnvelope(response);
      if (!response.ok) {
        const outcome = extractionOutcome(null, envelope && envelope.error
          ? envelope.error : undefined);
        setHint(`抽取失敗：${outcome.label}`
          + (outcome.detail ? `（${outcome.detail}）` : ""), "error");
        return;
      }
      const outcome = extractionOutcome(envelope.data, null);
      const listOk = await fetchList();
      if (!listOk) return;
      setHint(outcome.label, "success");
    } catch {
      showTypedError(undefined);
    } finally {
      inFlight = false;
    }
  }

  function validPreview(data, documentId) {
    return data !== null && typeof data === "object" && !Array.isArray(data)
      && String(data.documentId) === String(documentId)
      && Number.isInteger(data.chunkCount) && data.chunkCount >= 0
      && Array.isArray(data.chunks)
      && data.chunks.every(chunk => chunk !== null && typeof chunk === "object"
        && Number.isInteger(chunk.chunkIndex) && chunk.chunkIndex >= 0
        && typeof chunk.content === "string")
      && data.page !== null && typeof data.page === "object"
      && Number.isInteger(data.page.number) && data.page.number >= 0
      && Number.isInteger(data.page.size) && data.page.size > 0
      && Number.isInteger(data.page.totalElements) && data.page.totalElements >= 0
      && Number.isInteger(data.page.totalPages) && data.page.totalPages >= 0;
  }

  async function loadPreview(documentId, page, context, request, focusOnSuccess) {
    const current = () => request === previewRequest && panelFocus.isCurrent(context);
    state.documentId = documentId;
    state.previewPage = page;
    elements.hint.textContent = "";
    try {
      const params = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
      const response = await fetchImpl(
        `${DOCUMENTS_ENDPOINT_BASE}/${documentId}/extracted-content?${params.toString()}`);
      const envelope = await readEnvelope(response);
      if (!current()) return;
      if (!response.ok || !envelope || !validPreview(envelope.data, documentId)) {
        const error = envelope && envelope.error ? envelope.error : undefined;
        const code = error && typeof error.code === "string" ? error.code : "";
        setHint(response.ok
          ? GENERIC_ERROR[1]
          : EXTRACTION_ERROR_MESSAGES[code] || inboxErrorMessage(error).message, "error");
        return;
      }
      renderPreview(elements, envelope.data, documentRef);
      if (focusOnSuccess) panelFocus.focusPanel(context);
    } catch {
      if (current()) showTypedError(undefined);
    }
  }

  async function openPreview(documentId, page = 0, opener = null) {
    const context = panelFocus.begin(opener);
    previewContext = context;
    const request = ++previewRequest;
    elements.previewPanel.hidden = true;
    await loadPreview(documentId, page, context, request, true);
  }

  function showUndo(documentId, fileName) {
    pendingUndo = { documentId, fileName };
    if (!elements.undoBar) return;
    if (elements.undoText) {
      elements.undoText.textContent = fileName
        ? `已移除「${fileName}」。` : "已移除文件。";
    }
    if (elements.undoButton) {
      elements.undoButton.disabled = false;
      elements.undoButton.setAttribute("aria-label",
        fileName ? `復原移除「${fileName}」` : "復原移除");
    }
    elements.undoBar.hidden = false;
    // 移除按鈕隨列消失，焦點移到復原按鈕，不讓鍵盤焦點掉回 body。
    if (elements.undoButton && typeof elements.undoButton.focus === "function") {
      elements.undoButton.focus();
    }
  }

  function hideUndo() {
    pendingUndo = null;
    if (elements.undoBar) elements.undoBar.hidden = true;
  }

  function dismissUndo() {
    hideUndo();
  }

  async function restoreRemoved() {
    if (inFlight || !pendingUndo) return;
    const { documentId, fileName } = pendingUndo;
    inFlight = true;
    if (elements.undoButton) elements.undoButton.disabled = true;
    try {
      const response = await fetchImpl(
        `${INBOX_ENDPOINT}/files/${documentId}/restore`, { method: "POST" });
      if (!response.ok && response.status !== 204) {
        const envelope = await readEnvelope(response);
        // 失敗保留復原入口供重試，並以 typed 訊息明示原因。
        if (elements.undoButton) elements.undoButton.disabled = false;
        showTypedError(envelope && envelope.error ? envelope.error : undefined);
        return;
      }
      hideUndo();
      const listOk = await fetchList();
      if (!listOk) return;
      setHint(fileName ? `已復原「${fileName}」。` : "已復原文件。", "success");
    } catch {
      if (elements.undoButton) elements.undoButton.disabled = false;
      showTypedError(undefined);
    } finally {
      inFlight = false;
    }
  }

  async function remove(documentId, fileName = "") {
    if (inFlight) return;
    // F14（#768／#786）：移除前確認，顯示檔名與後果；取消不送 DELETE。
    const label = fileName ? `「${fileName}」` : "這份文件";
    if (!confirmImpl(`確定要移除文件${label}嗎？`
        + "文件會標記為已刪除並從清單消失；移除後可立即復原，系統保留檔案 7 天供復原。")) return;
    inFlight = true;
    elements.hint.textContent = "";
    try {
      const response = await fetchImpl(
        `${INBOX_ENDPOINT}/files/${documentId}`, { method: "DELETE" });
      if (!response.ok && response.status !== 204) {
        const envelope = await readEnvelope(response);
        showTypedError(envelope && envelope.error ? envelope.error : undefined);
        return;
      }
      const listOk = await fetchList();
      if (!listOk) return;
      setHint("已移除文件（標記為已刪除）。", "success");
      showUndo(documentId, fileName);
    } catch {
      showTypedError(undefined);
    } finally {
      inFlight = false;
    }
  }

  async function applyFilter(event) {
    event.preventDefault();
    if (inFlight) return;
    state.page = 0;
    state.status = elements.statusFilter.value;
    state.parseStatus = elements.parseStatusFilter ? elements.parseStatusFilter.value : "";
    state.usability = elements.usabilityFilter ? elements.usabilityFilter.value : "";
    await refresh();
  }

  async function nextPage() {
    if (inFlight) return;
    state.page += 1;
    await refresh();
  }

  async function prevPage() {
    if (inFlight) return;
    state.page = Math.max(0, state.page - 1);
    await refresh();
  }

  async function previewNext() {
    await changePreviewPage(state.previewPage + 1);
  }

  async function previewPrev() {
    await changePreviewPage(Math.max(0, state.previewPage - 1));
  }

  async function changePreviewPage(page) {
    if (state.documentId === null || !previewContext
        || !panelFocus.isCurrent(previewContext)) return;
    const request = ++previewRequest;
    await loadPreview(state.documentId, page, previewContext, request, false);
  }

  function closePreview() {
    previewRequest += 1;
    elements.previewPanel.hidden = true;
    state.documentId = null;
    previewContext = null;
    panelFocus.close();
  }

  function openOrganize(documentId, opener = null) {
    // #569：跨模組 handoff 經 DOM 事件（organize-ui 監聽開啟；workspace-ui 的
    // workspace-changed 即為既有前例）。inbox 不持有 organize 面板狀態。
    if (documentRef && typeof documentRef.dispatchEvent === "function"
        && typeof CustomEvent === "function") {
      documentRef.dispatchEvent(new CustomEvent("open-organize", {
        detail: { documentId, opener }
      }));
    }
  }

  if (elements.undoButton) {
    elements.undoButton.addEventListener("click", restoreRemoved);
  }
  if (elements.undoDismiss) {
    elements.undoDismiss.addEventListener("click", dismissUndo);
  }
  elements.filterForm.addEventListener("submit", applyFilter);
  elements.uploadForm.addEventListener("submit", uploadSingle);
  if (elements.clipForm) {
    elements.clipForm.addEventListener("submit", clipWebPage);
    if (elements.clipInput && typeof elements.clipInput.addEventListener === "function") {
      elements.clipInput.addEventListener("input", updateClipDisclosure);
    }
    updateClipDisclosure();
  }
  elements.batchForm.addEventListener("submit", uploadBatch);
  elements.rescan.addEventListener("click", rescan);
  elements.prevPage.addEventListener("click", prevPage);
  elements.nextPage.addEventListener("click", nextPage);
  elements.previewPrev.addEventListener("click", previewPrev);
  elements.previewNext.addEventListener("click", previewNext);
  elements.previewClose.addEventListener("click", closePreview);
  if (documentRef && typeof documentRef.addEventListener === "function") {
    documentRef.addEventListener("workspace-changed", () => {
      reset();
      return refresh();
    });
  }
  return {
    refresh, reset, uploadSingle, uploadBatch, clipWebPage, updateClipDisclosure, rescan,
    extract, openPreview, closePreview, remove, restoreRemoved, dismissUndo,
    applyFilter, nextPage, prevPage
  };
}

function elementsFrom(documentRef) {
  const byId = id => documentRef.getElementById(id);
  return {
    filterForm: byId("inbox-filter-form"),
    statusFilter: byId("inbox-status-filter"),
    parseStatusFilter: byId("inbox-parse-status-filter"),
    usabilityFilter: byId("inbox-usability-filter"),
    undoBar: byId("inbox-undo"),
    undoText: byId("inbox-undo-text"),
    undoButton: byId("inbox-undo-button"),
    undoDismiss: byId("inbox-undo-dismiss"),
    list: byId("inbox-list"),
    empty: byId("inbox-empty"),
    hint: byId("inbox-hint"),
    announcement: byId("inbox-announcement"),
    pageInfo: byId("inbox-page-info"),
    prevPage: byId("inbox-prev-page"),
    nextPage: byId("inbox-next-page"),
    uploadForm: byId("inbox-upload-form"),
    fileInput: byId("inbox-file-input"),
    batchForm: byId("inbox-batch-form"),
    batchInput: byId("inbox-batch-input"),
    clipForm: byId("inbox-clip-form"),
    clipInput: byId("inbox-clip-input"),
    clipDisclosure: byId("inbox-clip-disclosure"),
    rescan: byId("inbox-rescan"),
    batchResult: byId("inbox-batch-result"),
    rescanResult: byId("inbox-rescan-result"),
    previewPanel: byId("inbox-preview-panel"),
    previewHeading: byId("inbox-preview-heading"),
    previewMeta: byId("inbox-preview-meta"),
    previewChunks: byId("inbox-preview-chunks"),
    previewPageInfo: byId("inbox-preview-page-info"),
    previewPrev: byId("inbox-preview-prev"),
    previewNext: byId("inbox-preview-next"),
    previewClose: byId("inbox-preview-close")
  };
}

export function bootstrapInboxUi(documentRef = document) {
  const elements = elementsFrom(documentRef);
  if (!elements.list) return null;
  const controller = createInboxController(elements, fetch, documentRef);
  controller.refresh();
  return controller;
}

if (typeof document !== "undefined") bootstrapInboxUi();
