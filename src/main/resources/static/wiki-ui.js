import { createDynamicPanelFocus } from "./dynamic-panel-focus.js";
import { isPublishedWikiPage } from "./wiki-page-contract.js";
import { boundedRouteParam, clearRouteQuery, routeMatches } from "./route-context.js";

/**
 * Published Wiki workspace (#373): a read-only Browser consumption surface over the
 * existing `/api/v1/wiki` authority projection — paged/type-filtered list, one-page
 * reading with the hash-validated canonical body, and hand-off links into Ask and the
 * diagnostics view. The Browser never decides publish state and never writes anything.
 */

const WIKI_ENDPOINT = "/api/v1/wiki";
const PAGE_SIZE = 20;

export const WIKI_PAGE_TYPES = Object.freeze([
  "CONCEPT", "TECHNOLOGY", "TROUBLESHOOTING", "DECISION", "PROJECT",
  "REFERENCE", "HOWTO", "PERSON", "ORGANIZATION"
]);

const PAGE_TYPE_LABELS = Object.freeze({
  CONCEPT: "概念",
  TECHNOLOGY: "技術",
  TROUBLESHOOTING: "疑難排解",
  DECISION: "決策",
  PROJECT: "專案",
  REFERENCE: "參考",
  HOWTO: "操作指南",
  PERSON: "人物",
  ORGANIZATION: "組織"
});

const ERROR_MESSAGES = Object.freeze({
  NO_ACTIVE_WORKSPACE: ["尚未開啟知識庫", "請先在工作區建立或選擇工作區。"],
  WIKI_PAGE_NOT_FOUND: ["找不到頁面", "此頁面不存在、已刪除或尚未發布。"],
  WIKI_PAGE_UNAVAILABLE: ["頁面內容不可用", "此頁面內容未通過權威內容驗證或暫時無法讀取；以後端狀態為準。"],
  INVALID_REQUEST: ["要求不正確", "請確認篩選條件後再試一次。"]
});

const GENERIC_ERROR = ["知識讀取失敗", "發生未預期的問題，請稍後再試。"];

export function pageTypeLabel(pageType) {
  const key = typeof pageType === "string" ? pageType.toUpperCase() : "";
  return PAGE_TYPE_LABELS[key] || text(pageType);
}

export function wikiErrorMessage(error) {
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

export function renderWikiList(elements, rows, pageMeta, documentRef = document, actions = {}) {
  elements.wikiList.replaceChildren();
  const items = Array.isArray(rows) ? rows : [];
  const meta = pageMeta && typeof pageMeta === "object" ? pageMeta : {};
  elements.wikiPageInfo.textContent = Number.isFinite(meta.totalPages)
    ? `第 ${(meta.number ?? 0) + 1} / ${meta.totalPages} 頁（共 ${meta.totalElements} 筆）` : "";
  elements.wikiPrevPage.disabled = !(meta.number > 0);
  elements.wikiNextPage.disabled = Number.isFinite(meta.totalPages)
    ? !(meta.number < meta.totalPages - 1) : true;
  if (items.length === 0) {
    elements.wikiEmpty.hidden = false;
    return;
  }
  elements.wikiEmpty.hidden = true;
  items.forEach(row => {
    const data = row && typeof row === "object" ? row : {};
    const item = documentRef.createElement("li");
    item.className = "wiki-item";
    appendTextElement(documentRef, item, "p", "wiki-item-title", text(data.title));
    appendTextElement(documentRef, item, "p", "wiki-item-meta",
      `${pageTypeLabel(data.pageType)} · 版本 ${text(data.revision)} · 更新於 ${text(data.updatedAt)}`);
    appendTextElement(documentRef, item, "p", "wiki-item-id", text(data.knowledgeId));
    if (typeof actions.onOpen === "function") {
      const open = documentRef.createElement("button");
      open.type = "button";
      open.className = "wiki-open";
      open.textContent = "閱讀";
      open.addEventListener("click", event =>
        actions.onOpen(data.knowledgeId, event && event.currentTarget));
      item.append(open);
    }
    elements.wikiList.append(item);
  });
}

export function renderWikiPage(elements, page, documentRef = document) {
  const data = page && typeof page === "object" ? page : {};
  elements.wikiReadPanel.hidden = false;
  elements.wikiReadMeta.replaceChildren();
  appendTextElement(documentRef, elements.wikiReadMeta, "p", "wiki-read-title", text(data.title));
  appendTextElement(documentRef, elements.wikiReadMeta, "p", "wiki-read-meta",
    `${pageTypeLabel(data.pageType)} · knowledgeId：${text(data.knowledgeId)} · 版本 ${text(data.revision)}`
    + ` · 更新於 ${text(data.updatedAt)}`);
  appendTextElement(documentRef, elements.wikiReadMeta, "p", "wiki-read-hash",
    `contentHash：${text(data.contentHash)}`);
  if (typeof data.summary === "string" && data.summary.trim()) {
    appendTextElement(documentRef, elements.wikiReadMeta, "p", "wiki-read-summary",
      `摘要：${data.summary}`);
  }
  const outline = Array.isArray(data.outline) ? data.outline : [];
  const headings = outline.filter(entry => entry && typeof entry.heading === "string"
    && entry.heading.trim());
  if (headings.length > 0) {
    appendTextElement(documentRef, elements.wikiReadMeta, "p", "wiki-read-outline-label", "大綱");
    const list = documentRef.createElement("ul");
    list.className = "wiki-read-outline";
    headings.forEach(entry => {
      const item = documentRef.createElement("li");
      item.className = `wiki-outline-level-${Number.isInteger(entry.level) ? entry.level : 2}`;
      item.textContent = entry.heading;
      list.append(item);
    });
    elements.wikiReadMeta.append(list);
  }
  elements.wikiReadBody.textContent = text(data.markdown);
  // #747 常駐問題：一鍵預填原始問題重問；新答案經審核後 MERGE 更新此頁。
  // 路由值只是導航提示，target 由後端 ingress 重新驗證。
  if (typeof data.standingQuestion === "string" && data.standingQuestion.trim()
      && typeof data.knowledgeId === "string" && data.knowledgeId) {
    const params = new URLSearchParams({
      targetKnowledgeId: data.knowledgeId,
      question: data.standingQuestion
    });
    const link = documentRef.createElement("a");
    link.className = "wiki-reask-link";
    link.setAttribute("href", `#/ask?${params.toString()}`);
    link.textContent = "重問並更新此頁";
    elements.wikiReadMeta.append(link);
  }
}

async function readEnvelope(response) {
  try {
    return await response.json();
  } catch {
    return null;
  }
}

export function createWikiController(elements, fetchImpl = fetch, documentRef = document) {
  const state = { page: 0, pageType: "", knowledgeId: null };
  const panelFocus = createDynamicPanelFocus({
    panel: elements.wikiReadPanel,
    heading: elements.wikiReadHeading,
    documentRef
  });
  let inFlight = false;
  let readRequest = 0;

  function showTypedError(error) {
    const { title, message } = wikiErrorMessage(error);
    elements.wikiHint.textContent = `${title}：${message}`;
  }

  function reset() {
    readRequest += 1;
    panelFocus.dismiss();
    state.page = 0;
    state.pageType = "";
    state.knowledgeId = null;
    elements.typeFilter.value = "";
    elements.wikiList.replaceChildren();
    elements.wikiReadPanel.hidden = true;
    elements.wikiHint.textContent = "";
    elements.wikiPageInfo.textContent = "";
  }

  function routeKnowledgeId() {
    const view = documentRef.defaultView;
    const hash = view && view.location ? String(view.location.hash || "") : "";
    return boundedRouteParam(hash, "wiki", "knowledgeId");
  }

  function dismissRoutePage() {
    readRequest += 1;
    panelFocus.dismiss();
    state.knowledgeId = null;
    elements.wikiReadPanel.hidden = true;
  }

  async function applyRouteContext() {
    const view = documentRef.defaultView;
    const hash = view && view.location ? String(view.location.hash || "") : "";
    if (!routeMatches(hash, "wiki")) {
      dismissRoutePage();
      return false;
    }
    await refresh();
    const knowledgeId = routeKnowledgeId();
    if (knowledgeId === null) {
      dismissRoutePage();
      return false;
    }
    await openPage(knowledgeId);
    return !elements.wikiReadPanel.hidden;
  }

  async function refresh() {
    const params = new URLSearchParams({ page: String(state.page), size: String(PAGE_SIZE) });
    if (state.pageType) params.set("pageType", state.pageType);
    const response = await fetchImpl(`${WIKI_ENDPOINT}?${params.toString()}`);
    const envelope = await readEnvelope(response);
    const rows = envelope && envelope.data;
    const pageMeta = envelope && envelope.page;
    if (!response.ok || !Array.isArray(rows)
        || !pageMeta || typeof pageMeta !== "object" || Array.isArray(pageMeta)) {
      showTypedError(envelope && envelope.error ? envelope.error : undefined);
      return;
    }
    renderWikiList(elements, rows, pageMeta,
      documentRef, { onOpen: openPage });
  }

  async function openPage(knowledgeId, opener = null) {
    const context = panelFocus.begin(opener);
    const request = ++readRequest;
    state.knowledgeId = null;
    elements.wikiReadPanel.hidden = true;
    elements.wikiHint.textContent = "";
    let response;
    try {
      response = await fetchImpl(`${WIKI_ENDPOINT}/${encodeURIComponent(knowledgeId)}`);
    } catch {
      if (request === readRequest && panelFocus.isCurrent(context)) showTypedError(undefined);
      return;
    }
    const envelope = await readEnvelope(response);
    if (request !== readRequest || !panelFocus.isCurrent(context)) return;
    if (!response.ok) {
      showTypedError(envelope && envelope.error ? envelope.error : undefined);
      return;
    }
    if (!isPublishedWikiPage(envelope && envelope.data, knowledgeId)) {
      showTypedError(undefined);
      return;
    }
    renderWikiPage(elements, envelope.data, documentRef);
    state.knowledgeId = knowledgeId;
    panelFocus.focusPanel(context);
  }

  async function applyFilter(event) {
    event.preventDefault();
    state.page = 0;
    state.pageType = elements.typeFilter.value;
    await refresh();
  }

  async function nextPage() {
    state.page += 1;
    await refresh();
  }

  async function prevPage() {
    state.page = Math.max(0, state.page - 1);
    await refresh();
  }

  function closePage() {
    readRequest += 1;
    elements.wikiReadPanel.hidden = true;
    state.knowledgeId = null;
    panelFocus.close();
  }

  elements.wikiFilterForm.addEventListener("submit", applyFilter);
  elements.wikiPrevPage.addEventListener("click", prevPage);
  elements.wikiNextPage.addEventListener("click", nextPage);
  elements.wikiReadClose.addEventListener("click", closePage);
  const view = documentRef.defaultView;
  if (view && typeof view.addEventListener === "function") {
    view.addEventListener("hashchange", () => applyRouteContext());
  }
  if (documentRef && typeof documentRef.addEventListener === "function") {
    documentRef.addEventListener("workspace-changed", () => {
      reset();
      clearRouteQuery(view, "wiki");
      return applyRouteContext();
    });
  }
  return {
    refresh, reset, openPage, applyFilter, nextPage, prevPage, closePage,
    applyRouteContext, routeKnowledgeId
  };
}

function elementsFrom(documentRef) {
  const byId = id => documentRef.getElementById(id);
  return {
    wikiFilterForm: byId("wiki-filter-form"),
    typeFilter: byId("wiki-type-filter"),
    wikiList: byId("wiki-list"),
    wikiEmpty: byId("wiki-empty"),
    wikiHint: byId("wiki-hint"),
    wikiPageInfo: byId("wiki-page-info"),
    wikiPrevPage: byId("wiki-prev-page"),
    wikiNextPage: byId("wiki-next-page"),
    wikiReadPanel: byId("wiki-read-panel"),
    wikiReadHeading: byId("wiki-read-heading"),
    wikiReadMeta: byId("wiki-read-meta"),
    wikiReadBody: byId("wiki-read-body"),
    wikiReadClose: byId("wiki-read-close")
  };
}

export function bootstrapWikiUi(documentRef = document) {
  const elements = elementsFrom(documentRef);
  if (!elements.wikiList) return null;
  const controller = createWikiController(elements, fetch, documentRef);
  controller.applyRouteContext();
  return controller;
}

if (typeof document !== "undefined") bootstrapWikiUi();
