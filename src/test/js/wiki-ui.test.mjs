import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

import {
  createWikiController,
  pageTypeLabel,
  renderWikiList,
  renderWikiMarkdown,
  wikiErrorMessage,
  WIKI_PAGE_TYPES
} from "../../main/resources/static/wiki-ui.js";
import { applyRoute, parseRoute } from "../../main/resources/static/navigation-ui.js";

class FakeElement {
  constructor(tagName = "div") {
    this.tagName = tagName;
    this.children = [];
    this.hidden = false;
    this.disabled = false;
    this.value = "";
    this.textContent = "";
    this.className = "";
    this.handlers = new Map();
    this.focusCount = 0;
    this.isConnected = true;
  }

  append(...nodes) { this.children.push(...nodes); }
  replaceChildren(...nodes) { this.children = nodes; }
  addEventListener(name, handler) { this.handlers.set(name, handler); }
  setAttribute(name, value) { this[`attr_${name}`] = value; }
  focus() { this.focusCount += 1; }
}

function uiElements() {
  const elements = {
    wikiFilterForm: new FakeElement("form"),
    typeFilter: new FakeElement("select"),
    wikiList: new FakeElement("ul"),
    wikiEmpty: new FakeElement("p"),
    wikiHint: new FakeElement("p"),
    wikiPageInfo: new FakeElement("span"),
    wikiPrevPage: new FakeElement("button"),
    wikiNextPage: new FakeElement("button"),
    wikiReadPanel: new FakeElement("section"),
    wikiReadHeading: new FakeElement("h3"),
    wikiReadMeta: new FakeElement("div"),
    wikiReadBody: new FakeElement("div"),
    wikiReadClose: new FakeElement("button")
  };
  elements.wikiReadPanel.hidden = true;
  return elements;
}

function fakeDocument(hash = "#/wiki") {
  const listeners = new Map();
  const viewListeners = new Map();
  const view = {
    location: { hash },
    history: {
      replaceState(_state, _title, next) { view.location.hash = next; }
    },
    addEventListener(name, handler) { viewListeners.set(name, handler); }
  };
  return {
    createElement: tag => new FakeElement(tag),
    defaultView: view,
    listeners,
    viewListeners,
    addEventListener(name, handler) { listeners.set(name, handler); }
  };
}

function flatText(element) {
  return [element.textContent,
    ...element.children.map(child => flatText(child))].join(" ");
}

function jsonResponse(status, payload) {
  return { ok: status < 400, status, json: async () => payload };
}

function pageRow(overrides = {}) {
  return {
    id: 1, knowledgeId: "wiki-arch", title: "Transformer Architecture",
    pageType: "CONCEPT", revision: 2, contentHash: "a".repeat(64),
    updatedAt: "2026-09-13T00:00:00Z", ...overrides
  };
}

function listPayload(rows, totalElements = rows.length) {
  return { data: rows, page: { number: 0, size: 20, totalElements, totalPages: 1 } };
}

test("page type filter covers the backend enum without guessing", () => {
  assert.deepEqual(WIKI_PAGE_TYPES, ["CONCEPT", "TECHNOLOGY", "TROUBLESHOOTING", "DECISION",
    "PROJECT", "REFERENCE", "HOWTO", "PERSON", "ORGANIZATION"]);
  assert.equal(pageTypeLabel("HOWTO"), "操作指南");
  assert.equal(pageTypeLabel("FUTURE_TYPE"), "FUTURE_TYPE");
});

test("typed errors stay operator-safe", () => {
  assert.equal(wikiErrorMessage({ code: "WIKI_PAGE_NOT_FOUND" }).title, "找不到頁面");
  assert.equal(wikiErrorMessage({ code: "WIKI_PAGE_UNAVAILABLE" }).title, "頁面內容不可用");
  assert.equal(wikiErrorMessage(undefined).title, "知識讀取失敗");
});

test("list renders typed rows with open actions and honest pager state", () => {
  const elements = uiElements();
  const opened = [];
  renderWikiList(elements, [pageRow(), pageRow({ knowledgeId: "wiki-b", title: "B" })],
    { number: 0, size: 20, totalElements: 42, totalPages: 3 },
    { createElement: () => new FakeElement() }, { onOpen: id => opened.push(id) });

  const text = flatText(elements.wikiList);
  assert.match(text, /Transformer Architecture/u);
  assert.match(text, /概念 · 版本 2/u);
  assert.doesNotMatch(text, /wiki-arch/u,
    "knowledgeId 不佔據清單第一哩（#762 F20）");
  assert.equal(elements.wikiEmpty.hidden, true);
  assert.equal(elements.wikiPageInfo.textContent, "第 1 / 3 頁（共 42 筆）");
  assert.equal(elements.wikiPrevPage.disabled, true);
  assert.equal(elements.wikiNextPage.disabled, false);
  elements.wikiList.children[0].children
    .find(child => child.className === "wiki-open").handlers.get("click")();
  assert.deepEqual(opened, ["wiki-arch"]);
});

test("refresh pages and filters through the existing read contract", async () => {
  const elements = uiElements();
  const calls = [];
  const fetchImpl = async url => {
    calls.push(String(url));
    return jsonResponse(200, listPayload([pageRow()]));
  };
  const controller = createWikiController(elements, fetchImpl, fakeDocument());
  await controller.refresh();
  assert.equal(calls.at(-1), "/api/v1/wiki?page=0&size=20");

  elements.typeFilter.value = "HOWTO";
  await controller.applyFilter({ preventDefault() {} });
  assert.equal(calls.at(-1), "/api/v1/wiki?page=0&size=20&pageType=HOWTO");

  await controller.nextPage();
  assert.equal(calls.at(-1), "/api/v1/wiki?page=1&size=20&pageType=HOWTO");
});

test("read renders semantic markdown, raw HTML stays inert, ids fold into details (#762)", async () => {
  const elements = uiElements();
  const fetchImpl = async url => {
    if (String(url) === "/api/v1/wiki/wiki-arch") {
      return jsonResponse(200, { data: pageRow({
        markdown: "# Transformer Architecture\n\n<script>alert(1)</script>"
      }) });
    }
    return jsonResponse(200, listPayload([]));
  };
  const controller = createWikiController(elements, fetchImpl, fakeDocument());
  await controller.openPage("wiki-arch");

  assert.equal(elements.wikiReadPanel.hidden, false);
  const [heading, paragraph] = elements.wikiReadBody.children;
  assert.equal(heading.tagName, "h4");
  assert.match(flatText(heading), /Transformer Architecture/u);
  assert.equal(paragraph.tagName, "p");
  assert.match(flatText(paragraph), /<script>alert\(1\)<\/script>/u,
    "raw HTML is inert text, never injected markup");
  const details = elements.wikiReadMeta.children
    .find(child => child.className === "wiki-read-details");
  assert.ok(details, "knowledgeId/contentHash 移入折疊詳細資訊");
  assert.match(flatText(details), /knowledgeId：wiki-arch/u);
  assert.match(flatText(details), /contentHash：a{64}/u);
  const metaLine = elements.wikiReadMeta.children
    .find(child => child.className === "wiki-read-meta");
  assert.doesNotMatch(metaLine.textContent, /knowledgeId|contentHash/u);
});

function collectElements(element, found = []) {
  found.push(element);
  element.children.forEach(child => collectElements(child, found));
  return found;
}

test("markdown subset renders headings, lists, code, table, quote and safe links (#762)", () => {
  const container = new FakeElement("div");
  const documentRef = { createElement: tag => new FakeElement(tag) };
  renderWikiMarkdown(documentRef, container, [
    "## 背景",
    "",
    "這是 **粗體**、*斜體*、`code` 與 [官方文件](https://example.com/docs)。",
    "",
    "- 第一項",
    "- 第二項",
    "  - 巢狀項",
    "- [x] 已完成",
    "",
    "1. 步驟一",
    "2. 步驟二",
    "",
    "> 引言文字",
    "",
    "| 欄位 | 值 |",
    "| --- | --- |",
    "| 型別 | CONCEPT |",
    "",
    "```java",
    "var x = \"<b>not markup</b>\";",
    "```",
    "",
    "---"
  ].join("\n"), []);

  const all = collectElements(container);
  const byTag = tag => all.filter(element => element.tagName === tag);
  assert.equal(byTag("h5").length, 1);
  assert.match(flatText(byTag("h5")[0]), /背景/u);
  assert.equal(byTag("strong").length, 1);
  assert.equal(byTag("em").length, 1);
  assert.ok(byTag("code").some(element => element.textContent === "code"));
  const external = byTag("a").find(element => element.attr_href === "https://example.com/docs");
  assert.ok(external);
  assert.equal(external.attr_rel, "noopener noreferrer");
  assert.equal(byTag("ul").length, 2, "巢狀清單獨立成列");
  assert.equal(byTag("ol").length, 1);
  const checkbox = byTag("input")[0];
  assert.equal(checkbox.type, "checkbox");
  assert.equal(checkbox.checked, true);
  assert.equal(checkbox.disabled, true);
  assert.equal(byTag("blockquote").length, 1);
  assert.equal(byTag("th").length, 2);
  assert.equal(byTag("td").length, 2);
  assert.match(flatText(byTag("pre")[0]), /<b>not markup<\/b>/u);
  assert.equal(byTag("b").length, 0, "程式碼區塊內容不成為標記");
  assert.equal(byTag("hr").length, 1);
});

test("malicious markdown cannot create executable nodes or unsafe hrefs (#762)", () => {
  const container = new FakeElement("div");
  const documentRef = { createElement: tag => new FakeElement(tag) };
  renderWikiMarkdown(documentRef, container, [
    "<script>alert(1)</script>",
    "",
    "<img src=x onerror=alert(1)>",
    "",
    "[點我](javascript:alert(1)) 與 [資料](data:text/html;base64,PHNjcmlwdD4=)",
    "",
    "![替代文字](https://example.com/x.png)",
    "",
    "[正常](mailto:someone@example.com)"
  ].join("\n"), []);

  const all = collectElements(container);
  assert.equal(all.filter(element => element.tagName === "script").length, 0);
  assert.equal(all.filter(element => element.tagName === "img").length, 0,
    "圖片不載入外部資源，只呈現 alt");
  assert.match(flatText(container), /圖片：替代文字/u);
  assert.match(flatText(container), /onerror=alert\(1\)/u,
    "原始 HTML 以惰性文字呈現");
  const hrefs = all.filter(element => element.tagName === "a")
    .map(element => element.attr_href);
  assert.deepEqual(hrefs, ["mailto:someone@example.com"],
    "javascript:/data: 連結降級為純文字，不產生 href");
  assert.match(flatText(container), /點我/u);
});

test("wikilink navigability follows backend links projection only (#762)", () => {
  const container = new FakeElement("div");
  const documentRef = { createElement: tag => new FakeElement(tag) };
  renderWikiMarkdown(documentRef, container,
    "見 [[Target Page]]、[[Target Page|目標頁]] 與 [[Missing Page]]。", [
      { targetTitle: "Target Page", label: "Target Page", knowledgeId: "wiki-target" },
      { targetTitle: "Target Page", label: "目標頁", knowledgeId: "wiki-target" },
      { targetTitle: "Missing Page", label: "Missing Page", knowledgeId: null }
    ]);

  const all = collectElements(container);
  const anchors = all.filter(element => element.tagName === "a");
  assert.equal(anchors.length, 2);
  assert.ok(anchors.every(anchor =>
    anchor.attr_href === "#/wiki?knowledgeId=wiki-target"),
    "已解析 wikilink 是可鍵盤啟用的錨點");
  const unresolved = all.find(element =>
    element.className === "wiki-md-wikilink wiki-md-wikilink--unresolved");
  assert.ok(unresolved, "未解析目標誠實呈現為不可導覽");
  assert.equal(unresolved.textContent, "Missing Page");
  assert.equal(unresolved.attr_href, undefined);

  const legacy = new FakeElement("div");
  renderWikiMarkdown(documentRef, legacy, "見 [[Target Page]]。", undefined);
  assert.equal(collectElements(legacy)
    .filter(element => element.tagName === "a").length, 0,
    "無 links 投影時不自行猜測目標");
});

test("read renders summary and outline when present, omits them for legacy pages", async () => {
  const elements = uiElements();
  const fetchImpl = async () => jsonResponse(200, {
    data: pageRow({
      markdown: "# Transformer Architecture\n\nBody.",
      summary: "注意力機制摘要",
      outline: [
        { level: 1, heading: "Transformer Architecture" },
        { level: 2, heading: "Background" }
      ]
    })
  });
  const controller = createWikiController(elements, fetchImpl, fakeDocument());
  await controller.openPage("wiki-arch");
  assert.match(flatText(elements.wikiReadMeta), /摘要：注意力機制摘要/u);
  assert.match(flatText(elements.wikiReadMeta), /大綱/u);
  assert.match(flatText(elements.wikiReadMeta), /Background/u);

  const legacy = uiElements();
  const legacyController = createWikiController(legacy, async () => jsonResponse(200, {
    data: pageRow({ markdown: "body", summary: null, outline: [] })
  }), fakeDocument());
  await legacyController.openPage("wiki-arch");
  assert.doesNotMatch(flatText(legacy.wikiReadMeta), /摘要：/u);
  assert.doesNotMatch(flatText(legacy.wikiReadMeta), /大綱/u);
});

test("常駐問題頁顯示重問入口，非 Ask 來源不顯示（#747）", async () => {
  const elements = uiElements();
  const question = "transformer 的核心架構原則是什麼？";
  const controller = createWikiController(elements, async () => jsonResponse(200, {
    data: pageRow({ markdown: "body", standingQuestion: question })
  }), fakeDocument());
  await controller.openPage("wiki-arch");
  assert.match(flatText(elements.wikiReadMeta), /重問並更新此頁/u);
  const link = elements.wikiReadMeta.children.find(
    child => child.className === "wiki-reask-link");
  assert.ok(link, "re-ask link rendered");
  assert.match(link.attr_href, /#\/ask\?targetKnowledgeId=wiki-arch/u);
  assert.match(decodeURIComponent(link.attr_href), /question=transformer/u);

  const legacy = uiElements();
  const legacyController = createWikiController(legacy, async () => jsonResponse(200, {
    data: pageRow({ markdown: "body", standingQuestion: null })
  }), fakeDocument());
  await legacyController.openPage("wiki-arch");
  assert.doesNotMatch(flatText(legacy.wikiReadMeta), /重問並更新此頁/u);
});

test("閱讀成功後將焦點移至標題，關閉時返回觸發按鈕", async () => {
  const elements = uiElements();
  const opener = new FakeElement("button");
  const fetchImpl = async () => jsonResponse(200, {
    data: pageRow({ markdown: "body" })
  });
  const controller = createWikiController(elements, fetchImpl, fakeDocument());

  await controller.openPage("wiki-arch", opener);
  assert.equal(elements.wikiReadHeading.focusCount, 1);
  assert.equal(elements.wikiReadPanel.hidden, false);

  controller.closePage();
  assert.equal(opener.focusCount, 1);
  assert.equal(elements.wikiReadPanel.hidden, true);
});

test("Wiki 讀取失敗時不將焦點移入面板", async () => {
  const elements = uiElements();
  const opener = new FakeElement("button");
  const fetchImpl = async () => jsonResponse(404, {
    error: { code: "WIKI_PAGE_NOT_FOUND" }
  });
  const controller = createWikiController(elements, fetchImpl, fakeDocument());

  await controller.openPage("wiki-missing", opener);
  assert.equal(elements.wikiReadHeading.focusCount, 0);
  assert.equal(opener.focusCount, 0);
  assert.equal(elements.wikiReadPanel.hidden, true);
  assert.match(elements.wikiHint.textContent, /找不到頁面/u);
});

test("Wiki 回應不完整時不聚焦未完成面板", async () => {
  const elements = uiElements();
  const opener = new FakeElement("button");
  const fetchImpl = async () => jsonResponse(200, { data: pageRow({ markdown: undefined }) });
  const controller = createWikiController(elements, fetchImpl, fakeDocument());

  await controller.openPage("wiki-arch", opener);
  assert.equal(elements.wikiReadHeading.focusCount, 0);
  assert.equal(elements.wikiReadPanel.hidden, true);
  assert.equal(opener.focusCount, 0);
  assert.match(elements.wikiHint.textContent, /知識讀取失敗/u);
});

test("Wiki 頁面 revision 必須是已發布版本", async () => {
  const elements = uiElements();
  const opener = new FakeElement("button");
  const fetchImpl = async () => jsonResponse(200, {
    data: pageRow({ revision: 0, markdown: "body" })
  });
  const controller = createWikiController(elements, fetchImpl, fakeDocument());

  await controller.openPage("wiki-arch", opener);
  assert.equal(elements.wikiReadHeading.focusCount, 0);
  assert.equal(elements.wikiReadPanel.hidden, true);
  assert.equal(opener.focusCount, 0);
  assert.match(elements.wikiHint.textContent, /知識讀取失敗/u);
});

test("unknown page and unavailable content surface distinct typed failures", async () => {
  const elements = uiElements();
  let mode = "not-found";
  const fetchImpl = async url => {
    if (String(url).startsWith("/api/v1/wiki/wiki-")) {
      if (mode === "not-found") {
        return jsonResponse(404, { error: { code: "WIKI_PAGE_NOT_FOUND", message: "gone" } });
      }
      return jsonResponse(409, { error: { code: "WIKI_PAGE_UNAVAILABLE", message: "drifted" } });
    }
    return jsonResponse(200, listPayload([]));
  };
  const controller = createWikiController(elements, fetchImpl, fakeDocument());

  mode = "not-found";
  await controller.openPage("wiki-unknown");
  assert.match(elements.wikiHint.textContent, /找不到頁面/u);

  mode = "unavailable";
  await controller.openPage("wiki-arch");
  assert.match(elements.wikiHint.textContent, /頁面內容不可用/u,
    "drifted/unavailable content is a distinct state, never silently stale");
});

test("empty workspace renders the empty state", async () => {
  const elements = uiElements();
  const fetchImpl = async () => jsonResponse(200, listPayload([]));
  const controller = createWikiController(elements, fetchImpl, fakeDocument());
  await controller.refresh();
  assert.equal(elements.wikiEmpty.hidden, false);
});

test("workspace switch clears the reading state and re-fetches", async () => {
  const documentRef = fakeDocument();
  const elements = uiElements();
  const calls = [];
  const fetchImpl = async url => {
    calls.push(String(url));
    if (String(url) === "/api/v1/wiki/wiki-arch") {
      return jsonResponse(200, { data: pageRow({ markdown: "body" }) });
    }
    return jsonResponse(200, listPayload([]));
  };
  const controller = createWikiController(elements, fetchImpl, documentRef);
  await controller.refresh();
  await controller.openPage("wiki-arch");
  elements.typeFilter.value = "CONCEPT";

  assert.equal(documentRef.listeners.has("workspace-changed"), true);
  await documentRef.listeners.get("workspace-changed")();

  assert.equal(elements.typeFilter.value, "");
  assert.equal(elements.wikiReadPanel.hidden, true);
  assert.match(calls.at(-1), /page=0&size=20$/u);
});

test("Wiki direct handoff refreshes the list and opens the authoritative published page (#645)", async () => {
  const elements = uiElements();
  const documentRef = fakeDocument("#/wiki?knowledgeId=wiki-arch");
  const calls = [];
  const fetchImpl = async url => {
    const target = String(url);
    calls.push(target);
    if (target === "/api/v1/wiki/wiki-arch") {
      return jsonResponse(200, { data: pageRow({ markdown: "body" }) });
    }
    return jsonResponse(200, listPayload([pageRow()]));
  };
  const controller = createWikiController(elements, fetchImpl, documentRef);

  assert.equal(controller.routeKnowledgeId(), "wiki-arch");
  assert.equal(await controller.applyRouteContext(), true);
  assert.deepEqual(calls, [
    "/api/v1/wiki?page=0&size=20",
    "/api/v1/wiki/wiki-arch"
  ]);
  assert.equal(elements.wikiReadPanel.hidden, false);
  assert.equal(elements.wikiReadHeading.focusCount, 1);
});

test("Wiki malformed route context does not become a detail authority request (#645)", async () => {
  const elements = uiElements();
  const documentRef = fakeDocument("#/wiki?knowledgeId=bad%2Fid");
  const calls = [];
  const fetchImpl = async url => {
    calls.push(String(url));
    return jsonResponse(200, listPayload([]));
  };
  const controller = createWikiController(elements, fetchImpl, documentRef);

  assert.equal(controller.routeKnowledgeId(), null);
  assert.equal(await controller.applyRouteContext(), false);
  assert.deepEqual(calls, ["/api/v1/wiki?page=0&size=20"]);
  assert.equal(elements.wikiReadPanel.hidden, true);
});

test("Wiki route context revalidates on Back/Forward and clears on workspace switch (#645)", async () => {
  const elements = uiElements();
  const documentRef = fakeDocument("#/wiki?knowledgeId=wiki-arch");
  let detailReads = 0;
  const fetchImpl = async url => {
    const target = String(url);
    if (target === "/api/v1/wiki/wiki-arch") {
      detailReads += 1;
      return jsonResponse(200, { data: pageRow({ markdown: "body" }) });
    }
    return jsonResponse(200, listPayload([]));
  };
  const controller = createWikiController(elements, fetchImpl, documentRef);
  await controller.applyRouteContext();
  assert.equal(elements.wikiReadPanel.hidden, false);

  documentRef.defaultView.location.hash = "#/review";
  await documentRef.viewListeners.get("hashchange")();
  assert.equal(elements.wikiReadPanel.hidden, true);

  documentRef.defaultView.location.hash = "#/wiki?knowledgeId=wiki-arch";
  await documentRef.viewListeners.get("hashchange")();
  assert.equal(elements.wikiReadPanel.hidden, false);
  assert.equal(detailReads, 2, "Forward navigation revalidates the published page");

  await documentRef.listeners.get("workspace-changed")();
  assert.equal(documentRef.defaultView.location.hash, "#/wiki",
    "workspace switch removes the stale knowledge route hint");
  assert.equal(elements.wikiReadPanel.hidden, true);
});

test("the wiki view is wired into the shared navigation shell", () => {
  assert.equal(parseRoute("#/wiki"), "wiki");
  const sections = ["home", "wiki", "inbox", "ask", "inspect", "review"]
    .map(route => ({ dataset: { route }, hidden: false, querySelector: () => null }));
  const links = sections.map(section => ({
    dataset: { routeLink: section.dataset.route }, current: null,
    setAttribute(name, value) { if (name === "aria-current") this.current = value; },
    removeAttribute(name) { if (name === "aria-current") this.current = null; }
  }));
  const documentRef = {
    querySelectorAll: selector => selector === "[data-route]" ? sections
      : selector === "[data-route-link]" ? links : [],
    defaultView: null
  };
  applyRoute(documentRef, "wiki");
  const wikiSection = sections.find(section => section.dataset.route === "wiki");
  const wikiLink = links.find(link => link.dataset.routeLink === "wiki");
  assert.equal(wikiSection.hidden, false);
  assert.equal(wikiLink.current, "page");
  for (const section of sections.filter(item => item.dataset.route !== "wiki")) {
    assert.equal(section.hidden, true);
  }
});

test("the module never injects markup via innerHTML", async () => {
  const source = await readFile(
    new URL("../../main/resources/static/wiki-ui.js", import.meta.url), "utf8");
  assert.doesNotMatch(source, /innerHTML/u);
});

test("wiki list loading guard: busy, disabled controls, double nextPage one fetch (#768 AC-02)", async () => {
  const elements = uiElements();
  const calls = [];
  let release;
  const fetchImpl = url => {
    calls.push(String(url));
    return new Promise(resolve => {
      release = () => resolve(jsonResponse(200, {
        data: [pageRow()],
        page: { number: 1, size: 20, totalElements: 40, totalPages: 2 }
      }));
    });
  };
  const controller = createWikiController(elements, fetchImpl, fakeDocument());
  const first = controller.nextPage();
  const second = controller.nextPage();
  assert.equal(elements.wikiList["attr_aria-busy"], "true");
  assert.equal(elements.wikiNextPage.disabled, true);
  assert.equal(elements.typeFilter.disabled, true);
  release();
  await Promise.all([first, second]);
  assert.equal(calls.length, 1);
  assert.match(calls[0], /page=1/u);
  assert.equal(elements.wikiList["attr_aria-busy"], "false");
  assert.equal(elements.typeFilter.disabled, false);
  const labels = [];
  const walk = el => {
    if (el["attr_aria-label"]) labels.push(el["attr_aria-label"]);
    el.children.forEach(walk);
  };
  walk(elements.wikiList);
  assert.ok(labels.some(label => label.includes("閱讀")
    && label.includes("Transformer Architecture")), `labels: ${labels}`);
});

test("inspector error regions alert and success announcement is not error-red (#768 AC-03)", async () => {
  const html = await readFile(
    new URL("../../main/resources/static/index.html", import.meta.url), "utf8");
  assert.match(html, /id="inspector-error"[^>]*role="alert"/u);
  assert.match(html, /id="source-inspector-error"[^>]*role="alert"/u);
  assert.match(html,
    /id="workspace-announcement" class="inline-feedback inline-feedback--success"/u);
  assert.doesNotMatch(html, /class="form-hint">時間範圍/u);
});
