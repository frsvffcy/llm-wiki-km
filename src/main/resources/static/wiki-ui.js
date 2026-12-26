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
    if (typeof actions.onOpen === "function") {
      const open = documentRef.createElement("button");
      open.type = "button";
      open.className = "wiki-open";
      open.textContent = "閱讀";
      open.setAttribute("aria-label", `閱讀「${text(data.title)}」`);
      open.addEventListener("click", event =>
        actions.onOpen(data.knowledgeId, event && event.currentTarget));
      item.append(open);
    }
    elements.wikiList.append(item);
  });
}

/**
 * F20（#762）：安全 Markdown 子集渲染。canonical 內文是不可信輸入——
 * 一律以 createElement＋textContent 組裝語意元素，永不以字串注入標記；
 * 原始 HTML（script、img onerror 等）只會成為惰性文字。外部連結只允許
 * http／https／mailto，其餘 scheme（javascript:、data: 等）降級為純文字；
 * 圖片不載入外部資源，只呈現 alt 文字。wikilink 是否可導覽以後端
 * `links` 解析投影為準（#762），Browser 不自行解析連結目標；未解析
 * （目標未發布或重複標題歧義）誠實呈現為不可導覽標示。
 */
const SAFE_LINK_SCHEMES = Object.freeze(["http:", "https:", "mailto:"]);

function safeLinkHref(url) {
  const trimmed = text(url).trim();
  const schemeMatch = /^([a-z][a-z0-9+.-]*:)/iu.exec(trimmed);
  if (!schemeMatch) return null;
  return SAFE_LINK_SCHEMES.includes(schemeMatch[1].toLowerCase()) ? trimmed : null;
}

function appendInline(documentRef, parent, source, linkIndex, depth = 0) {
  const input = text(source);
  if (!input) return;
  if (depth > 3) {
    parent.append(documentRef.createTextNode
      ? documentRef.createTextNode(input)
      : Object.assign(documentRef.createElement("span"), { textContent: input }));
    return;
  }
  const pattern = new RegExp([
    "\\\\([\\\\`*_{}\\[\\]()#+\\-.!|~])", // 跳脫字元
    "`([^`]+)`", // 程式碼片段
    "!\\[([^\\]]*)\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)", // 圖片（只呈現 alt）
    "\\[\\[([^\\]]+)\\]\\]", // wikilink
    "\\[([^\\]]+)\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)", // Markdown 連結
    "<((?:https?|mailto):[^>\\s]+)>", // autolink
    "\\*\\*([^*]+)\\*\\*", // 粗體
    "~~([^~]+)~~", // 刪除線
    "\\*([^*]+)\\*", // 斜體
    "_([^_]+)_" // 斜體（底線）
  ].join("|"), "gu");
  let lastIndex = 0;
  let match;
  const appendText = value => {
    if (!value) return;
    if (typeof documentRef.createTextNode === "function") {
      parent.append(documentRef.createTextNode(value));
    } else {
      appendTextElement(documentRef, parent, "span", "wiki-md-text", value);
    }
  };
  while ((match = pattern.exec(input)) !== null) {
    appendText(input.slice(lastIndex, match.index));
    lastIndex = pattern.lastIndex;
    const [, escaped, code, imageAlt, , wikilink, linkLabel, linkUrl,
      autolink, bold, strike, italicStar, italicUnderscore] = match;
    if (escaped !== undefined) {
      appendText(escaped);
    } else if (code !== undefined) {
      appendTextElement(documentRef, parent, "code", "wiki-md-code", code);
    } else if (imageAlt !== undefined) {
      appendTextElement(documentRef, parent, "span", "wiki-md-image-alt",
        imageAlt ? `圖片：${imageAlt}` : "圖片");
    } else if (wikilink !== undefined) {
      appendWikilink(documentRef, parent, wikilink, linkIndex);
    } else if (linkLabel !== undefined) {
      const href = safeLinkHref(linkUrl);
      if (href === null) {
        appendInline(documentRef, parent, linkLabel, linkIndex, depth + 1);
      } else {
        const anchor = documentRef.createElement("a");
        anchor.className = "wiki-md-link";
        anchor.setAttribute("href", href);
        if (/^https?:/iu.test(href)) {
          anchor.setAttribute("target", "_blank");
          anchor.setAttribute("rel", "noopener noreferrer");
        }
        appendInline(documentRef, anchor, linkLabel, linkIndex, depth + 1);
        parent.append(anchor);
      }
    } else if (autolink !== undefined) {
      const anchor = documentRef.createElement("a");
      anchor.className = "wiki-md-link";
      anchor.setAttribute("href", autolink);
      if (/^https?:/iu.test(autolink)) {
        anchor.setAttribute("target", "_blank");
        anchor.setAttribute("rel", "noopener noreferrer");
      }
      anchor.textContent = autolink;
      parent.append(anchor);
    } else if (bold !== undefined) {
      const strong = documentRef.createElement("strong");
      appendInline(documentRef, strong, bold, linkIndex, depth + 1);
      parent.append(strong);
    } else if (strike !== undefined) {
      const del = documentRef.createElement("del");
      appendInline(documentRef, del, strike, linkIndex, depth + 1);
      parent.append(del);
    } else {
      const em = documentRef.createElement("em");
      appendInline(documentRef, em, italicStar ?? italicUnderscore, linkIndex, depth + 1);
      parent.append(em);
    }
  }
  appendText(input.slice(lastIndex));
}

function appendWikilink(documentRef, parent, raw, linkIndex) {
  const parts = raw.split("|", 2);
  const targetTitle = parts[0].trim();
  const label = parts.length > 1 && parts[1].trim() ? parts[1].trim() : targetTitle;
  const resolved = linkIndex.get(`${targetTitle}\0${label}`);
  if (resolved) {
    const anchor = documentRef.createElement("a");
    anchor.className = "wiki-md-wikilink";
    anchor.setAttribute("href",
      `#/wiki?knowledgeId=${encodeURIComponent(resolved)}`);
    anchor.textContent = label;
    parent.append(anchor);
    return;
  }
  const span = appendTextElement(documentRef, parent, "span",
    "wiki-md-wikilink wiki-md-wikilink--unresolved", label);
  span.setAttribute("title", "目標頁面尚未發布或無法解析");
}

function splitTableRow(line) {
  return line.trim().replace(/^\|/u, "").replace(/\|$/u, "")
    .split("|").map(cell => cell.trim());
}

function isTableSeparator(line) {
  return /^\s*\|?[\s:|-]+\|?\s*$/u.test(line) && line.includes("-");
}

export function renderWikiMarkdown(documentRef, container, markdown, links) {
  const linkIndex = new Map();
  (Array.isArray(links) ? links : []).forEach(link => {
    if (link && typeof link.targetTitle === "string"
        && typeof link.knowledgeId === "string" && link.knowledgeId) {
      const label = typeof link.label === "string" && link.label
        ? link.label : link.targetTitle;
      linkIndex.set(`${link.targetTitle}\0${label}`, link.knowledgeId);
    }
  });
  const lines = text(markdown).replace(/\r\n?/gu, "\n").split("\n");
  const blocks = [];
  let index = 0;
  const isBlank = line => line.trim() === "";
  while (index < lines.length) {
    const line = lines[index];
    if (isBlank(line)) {
      index += 1;
      continue;
    }
    const fence = /^\s*```/u.exec(line);
    if (fence) {
      const codeLines = [];
      index += 1;
      while (index < lines.length && !/^\s*```/u.test(lines[index])) {
        codeLines.push(lines[index]);
        index += 1;
      }
      index += 1; // 結束 fence（缺席時越界即結束）
      const pre = documentRef.createElement("pre");
      pre.className = "wiki-md-pre";
      appendTextElement(documentRef, pre, "code", "wiki-md-code-block",
        codeLines.join("\n"));
      blocks.push(pre);
      continue;
    }
    const heading = /^(#{1,6})\s+(.*?)\s*#*\s*$/u.exec(line);
    if (heading) {
      // 面板標題已是 h3，內文標題整體下移，避免跳級。
      const level = Math.min(6, heading[1].length + 3);
      const element = documentRef.createElement(`h${level}`);
      element.className = "wiki-md-heading";
      appendInline(documentRef, element, heading[2], linkIndex);
      blocks.push(element);
      index += 1;
      continue;
    }
    if (/^\s*(?:-{3,}|\*{3,}|_{3,})\s*$/u.test(line)) {
      const hr = documentRef.createElement("hr");
      hr.className = "wiki-md-hr";
      blocks.push(hr);
      index += 1;
      continue;
    }
    if (/^\s*>/u.test(line)) {
      const quoteLines = [];
      while (index < lines.length && /^\s*>/u.test(lines[index])) {
        quoteLines.push(lines[index].replace(/^\s*>\s?/u, ""));
        index += 1;
      }
      const quote = documentRef.createElement("blockquote");
      quote.className = "wiki-md-quote";
      const paragraph = documentRef.createElement("p");
      paragraph.className = "wiki-md-p";
      appendInline(documentRef, paragraph, quoteLines.join("\n"), linkIndex);
      quote.append(paragraph);
      blocks.push(quote);
      continue;
    }
    if (line.includes("|") && index + 1 < lines.length
        && isTableSeparator(lines[index + 1])) {
      const headerCells = splitTableRow(line);
      index += 2;
      const bodyRows = [];
      while (index < lines.length && !isBlank(lines[index])
          && lines[index].includes("|")) {
        bodyRows.push(splitTableRow(lines[index]));
        index += 1;
      }
      const table = documentRef.createElement("table");
      table.className = "wiki-md-table";
      const thead = documentRef.createElement("thead");
      const headRow = documentRef.createElement("tr");
      headerCells.forEach(cell => {
        const th = documentRef.createElement("th");
        appendInline(documentRef, th, cell, linkIndex);
        headRow.append(th);
      });
      thead.append(headRow);
      table.append(thead);
      const tbody = documentRef.createElement("tbody");
      bodyRows.forEach(cells => {
        const tr = documentRef.createElement("tr");
        headerCells.forEach((_, cellIndex) => {
          const td = documentRef.createElement("td");
          appendInline(documentRef, td, cells[cellIndex] || "", linkIndex);
          tr.append(td);
        });
        tbody.append(tr);
      });
      table.append(tbody);
      blocks.push(table);
      continue;
    }
    const listItem = /^(\s*)(?:[-*+]|\d+[.)])\s+(.*)$/u.exec(line);
    if (listItem) {
      const rootList = buildMarkdownList(documentRef, lines, index, linkIndex);
      blocks.push(rootList.element);
      index = rootList.nextIndex;
      continue;
    }
    const paragraphLines = [line.trim()];
    index += 1;
    while (index < lines.length && !isBlank(lines[index])
        && !/^(#{1,6})\s+/u.test(lines[index])
        && !/^\s*```/u.test(lines[index])
        && !/^\s*>/u.test(lines[index])
        && !/^(\s*)(?:[-*+]|\d+[.)])\s+/u.test(lines[index])
        && !(lines[index].includes("|") && index + 1 < lines.length
          && isTableSeparator(lines[index + 1]))) {
      paragraphLines.push(lines[index].trim());
      index += 1;
    }
    const paragraph = documentRef.createElement("p");
    paragraph.className = "wiki-md-p";
    appendInline(documentRef, paragraph, paragraphLines.join("\n"), linkIndex);
    blocks.push(paragraph);
  }
  container.replaceChildren(...blocks);
}

function buildMarkdownList(documentRef, lines, startIndex, linkIndex) {
  let index = startIndex;
  const rootIndent = /^(\s*)/u.exec(lines[index])[1].length;
  const rootOrdered = /^\s*\d+[.)]\s+/u.test(lines[index]);
  const root = documentRef.createElement(rootOrdered ? "ol" : "ul");
  root.className = "wiki-md-list";
  const stack = [{ indent: rootIndent, list: root, ordered: rootOrdered }];
  while (index < lines.length) {
    const match = /^(\s*)([-*+]|\d+[.)])\s+(.*)$/u.exec(lines[index]);
    if (!match) break;
    const indent = match[1].length;
    const ordered = /\d/u.test(match[2]);
    if (indent < rootIndent) break;
    while (stack.length > 1 && indent < stack[stack.length - 1].indent) {
      stack.pop();
    }
    let current = stack[stack.length - 1];
    if (indent > current.indent) {
      const nested = documentRef.createElement(ordered ? "ol" : "ul");
      nested.className = "wiki-md-list";
      const parentItem = current.list.children[current.list.children.length - 1];
      if (!parentItem) break;
      parentItem.append(nested);
      current = { indent, list: nested, ordered };
      stack.push(current);
    } else if (ordered !== current.ordered && stack.length === 1) {
      break;
    }
    const item = documentRef.createElement("li");
    item.className = "wiki-md-item";
    let content = match[3];
    const task = /^\[([ xX])\]\s+(.*)$/u.exec(content);
    if (task) {
      const checkbox = documentRef.createElement("input");
      checkbox.type = "checkbox";
      checkbox.disabled = true;
      checkbox.checked = task[1].toLowerCase() === "x";
      checkbox.className = "wiki-md-task";
      item.append(checkbox);
      content = task[2];
    }
    appendInline(documentRef, item, content, linkIndex);
    current.list.append(item);
    index += 1;
  }
  return { element: root, nextIndex: index };
}

export function renderWikiPage(elements, page, documentRef = document) {
  const data = page && typeof page === "object" ? page : {};
  elements.wikiReadPanel.hidden = false;
  elements.wikiReadMeta.replaceChildren();
  appendTextElement(documentRef, elements.wikiReadMeta, "p", "wiki-read-title", text(data.title));
  appendTextElement(documentRef, elements.wikiReadMeta, "p", "wiki-read-meta",
    `${pageTypeLabel(data.pageType)} · 版本 ${text(data.revision)}`
    + ` · 更新於 ${text(data.updatedAt)}`);
  const details = documentRef.createElement("details");
  details.className = "wiki-read-details";
  appendTextElement(documentRef, details, "summary", "wiki-read-details-summary",
    "詳細資訊");
  appendTextElement(documentRef, details, "p", "wiki-read-id",
    `knowledgeId：${text(data.knowledgeId)}`);
  appendTextElement(documentRef, details, "p", "wiki-read-hash",
    `contentHash：${text(data.contentHash)}`);
  elements.wikiReadMeta.append(details);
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
  renderWikiMarkdown(documentRef, elements.wikiReadBody, data.markdown, data.links);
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

export function createWikiController(elements, fetchImpl = fetch, documentRef = document) {
  const state = { page: 0, pageType: "", knowledgeId: null };
  const panelFocus = createDynamicPanelFocus({
    panel: elements.wikiReadPanel,
    heading: elements.wikiReadHeading,
    documentRef
  });
  let listInFlight = false;
  let readRequest = 0;

  function showTypedError(error) {
    const { title, message } = wikiErrorMessage(error);
    elements.wikiHint.textContent = `${title}：${message}`;
    markInvalid(elements.typeFilter, true);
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
    markInvalid(elements.typeFilter, false);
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
    // F21（#768）：清單載入守衛——忙碌期間 aria-busy＋停用分頁/篩選，
    // 連點不重複送出、不跳頁；完成或失敗都還原。
    if (listInFlight) return;
    listInFlight = true;
    elements.wikiList.setAttribute?.("aria-busy", "true");
    elements.wikiPrevPage.disabled = true;
    elements.wikiNextPage.disabled = true;
    elements.typeFilter.disabled = true;
    markInvalid(elements.typeFilter, false);
    try {
      const params = new URLSearchParams({ page: String(state.page), size: String(PAGE_SIZE) });
      if (state.pageType) params.set("pageType", state.pageType);
      const response = await fetchImpl(`${WIKI_ENDPOINT}?${params.toString()}`);
      const envelope = await readEnvelope(response);
      const rows = envelope && envelope.data;
      const pageMeta = envelope && envelope.page;
      if (!response.ok || !Array.isArray(rows)
          || !pageMeta || typeof pageMeta !== "object" || Array.isArray(pageMeta)) {
        showTypedError(envelope && envelope.error ? envelope.error : undefined);
        elements.wikiPrevPage.disabled = !(state.page > 0);
        elements.wikiNextPage.disabled = false;
        return;
      }
      renderWikiList(elements, rows, pageMeta,
        documentRef, { onOpen: openPage });
    } catch {
      showTypedError(undefined);
      elements.wikiPrevPage.disabled = !(state.page > 0);
      elements.wikiNextPage.disabled = false;
    } finally {
      listInFlight = false;
      elements.wikiList.setAttribute?.("aria-busy", "false");
      elements.typeFilter.disabled = false;
    }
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
    if (listInFlight) return;
    state.page = 0;
    state.pageType = elements.typeFilter.value;
    await refresh();
  }

  async function nextPage() {
    if (listInFlight) return;
    state.page += 1;
    await refresh();
  }

  async function prevPage() {
    if (listInFlight) return;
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
