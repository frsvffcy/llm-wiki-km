import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

import {
  autoDraftErrorMessage,
  createReviewController,
  draftStatusLabel,
  governanceErrorMessage,
  invalidationLabel,
  proposalStatusLabel,
  publishOutcomeLabel,
  renderProposalList,
  renderPublishOutcome,
  PROPOSAL_STATUSES
} from "../../main/resources/static/review-ui.js";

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
    proposalFilterForm: new FakeElement("form"),
    statusFilter: new FakeElement("select"),
    proposalList: new FakeElement("ul"),
    proposalEmpty: new FakeElement("p"),
    reviewHint: new FakeElement("p"),
    proposalPageInfo: new FakeElement("span"),
    proposalPrevPage: new FakeElement("button"),
    proposalNextPage: new FakeElement("button"),
    proposalDetail: new FakeElement("section"),
    proposalDetailHeading: new FakeElement("h3"),
    proposalDetailTitle: new FakeElement("h4"),
    proposalDetailMeta: new FakeElement("p"),
    proposalDetailSummary: new FakeElement("p"),
    proposalDetailRationale: new FakeElement("p"),
    proposalDetailTarget: new FakeElement("p"),
    proposalDetailSource: new FakeElement("p"),
    proposalEvidence: new FakeElement("ul"),
    proposalActions: new FakeElement("div"),
    proposalDetailClose: new FakeElement("button"),
    draftCreate: new FakeElement("button"),
    draftPanel: new FakeElement("section"),
    draftMeta: new FakeElement("div"),
    draftHint: new FakeElement("p"),
    draftPreview: new FakeElement("button"),
    draftDiff: new FakeElement("button"),
    draftRegenerate: new FakeElement("button"),
    draftInvalidate: new FakeElement("button"),
    draftPublish: new FakeElement("button"),
    draftContent: new FakeElement("div"),
    publishResult: new FakeElement("p")
  };
  elements.proposalDetail.hidden = true;
  return elements;
}

function fakeDocument(hash = "#/review") {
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
    createElement: () => new FakeElement(),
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

function proposalRow(overrides = {}) {
  return {
    id: 12, action: "CREATE", status: "REVIEW", title: "transformer 架構",
    summary: "建議建立 transformer 主題頁", rationale: "多份文件高信心指向此主題",
    confidence: 0.87, targetReference: "wiki:transformer",
    sourceDocument: { id: 3, fileName: "notes.pdf", sourcePath: "/host/absolute/inbox/notes.pdf" },
    evidence: [{ sourceChunkId: 9, chunkNo: 2, pageNo: 1, section: "arch",
      headingPath: "system > arch", content: "transformer 使用 self-attention" }],
    ...overrides
  };
}

function proposalDetailPayload(overrides = {}) {
  return { data: proposalDetailRow(overrides) };
}

function proposalDetailRow(overrides = {}) {
  return {
    id: 12, action: "CREATE", status: "REVIEW", title: "transformer 架構",
    summary: "建議建立 transformer 主題頁", rationale: "多份文件高信心指向此主題",
    confidence: 0.87, targetReference: "wiki:transformer",
    sourceDocument: { id: 3, fileName: "notes.pdf", sourcePath: "/host/absolute/inbox/notes.pdf" },
    evidence: [{ sourceChunkId: 9, chunkNo: 2, pageNo: 1, section: "arch",
      headingPath: "system > arch", content: "transformer 使用 self-attention" }],
    allowedTransitions: ["APPROVED", "REJECTED"],
    ...overrides
  };
}

function draftRow(overrides = {}) {
  return {
    id: 21, proposalId: 12, action: "CREATE", pageType: "CONCEPT",
    title: "transformer 架構", targetTitle: "transformer 架構", targetPageType: "CONCEPT",
    targetKnowledgeId: null, targetPath: "vault/concepts/transformer.md",
    status: "READY", publishReady: true,
    expectedContentHash: "a".repeat(64), baseContentHash: "b".repeat(64),
    renderedContentHash: "c".repeat(64), inputHash: "d".repeat(64),
    sourceChunkIds: [9], invalidatedReason: null, regeneratedFromDraftId: null,
    createdAt: "2026-09-13T00:00:00Z", updatedAt: "2026-09-13T00:00:00Z",
    ...overrides
  };
}

test("proposal statuses and labels cover the backend enum without drift", () => {
  assert.deepEqual(PROPOSAL_STATUSES, ["DRAFT", "REVIEW", "APPROVED", "REJECTED"]);
  assert.equal(proposalStatusLabel("REVIEW"), "審核中");
  assert.equal(proposalStatusLabel("FUTURE_STATE"), "FUTURE_STATE",
    "unknown states render raw instead of a guessed label");
  assert.equal(invalidationLabel("TARGET_CHANGED"), "目標頁面已變動");
  assert.equal(draftStatusLabel("READY"), "就緒（可發布）",
    "draft lifecycle states use their own label map, not the proposal one");
});

test("typed publish outcome and governance errors are operator-safe", () => {
  assert.equal(publishOutcomeLabel("PUBLISHED", "CREATED"), "已發布：建立新知識頁面");
  assert.equal(publishOutcomeLabel("NO_OP", "NO_OP"), "無操作：此草稿先前已成功發布");
  assert.match(publishOutcomeLabel("WEIRD", "X"), /WEIRD/u);
  assert.equal(governanceErrorMessage({ code: "WIKI_PUBLISH_OPTIMISTIC_LOCK_CONFLICT" }).title,
    "內容已被他人更新");
  assert.equal(governanceErrorMessage(undefined).title, "治理操作失敗");
  for (const code of ["WIKI_PUBLISH_FILESYSTEM_FAILURE", "WIKI_PUBLISH_METADATA_FAILURE",
      "WIKI_PUBLISH_RECONCILIATION_REQUIRED"]) {
    const message = governanceErrorMessage({ code }).message;
    assert.doesNotMatch(message, /管理者/, code);
    assert.match(message, /伺服器端紀錄/, code);
  }
});

test("proposal list renders typed badges, meta, and pager honestly", () => {
  const elements = uiElements();
  renderProposalList(elements, [proposalRow()],
    { number: 0, size: 20, totalElements: 1, totalPages: 1 },
    { createElement: () => new FakeElement() }, { onSelect: () => {} });
  const text = flatText(elements.proposalList);
  assert.match(text, /#12 transformer 架構/u);
  assert.match(text, /審核中/u);
  assert.match(text, /建立新頁 · 信心 0\.87/u);
  assert.equal(elements.proposalPrevPage.disabled, true);
  assert.equal(elements.proposalNextPage.disabled, true);
  const open = elements.proposalList.children[0].children.find(child => child.className === "proposal-open list-action");
  assert.equal(open.textContent, "檢視並審核");
});

test("detail renders evidence as text and hides host paths from the browser", async () => {
  const elements = uiElements();
  const calls = [];
  const fetchImpl = async url => {
    calls.push(String(url));
    return jsonResponse(200, proposalDetailPayload());
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  await controller.selectProposal(12);

  assert.equal(calls.at(-1), "/api/v1/proposals/12");
  const evidenceText = flatText(elements.proposalEvidence);
  assert.match(evidenceText, /transformer 使用 self-attention/u);
  const detailText = [
    elements.proposalDetailTitle, elements.proposalDetailMeta,
    elements.proposalDetailSummary, elements.proposalDetailRationale,
    elements.proposalDetailTarget, elements.proposalDetailSource
  ].map(flatText).join(" ");
  assert.match(detailText, /notes\.pdf/u);
  assert.doesNotMatch(detailText, /\/host\/absolute\/inbox\/notes\.pdf/u,
    "workspace-relative stored path must not be rendered (challenge 9)");
  const buttons = elements.proposalActions.children.map(child => child.textContent);
  assert.deepEqual(buttons, ["核准", "拒絕"],
    "mutation buttons are derived from the response's allowedTransitions");
});

test("提案詳情載入成功後聚焦標題，關閉時返回觸發按鈕", async () => {
  const elements = uiElements();
  const opener = new FakeElement("button");
  const controller = createReviewController(elements,
    async () => jsonResponse(200, proposalDetailPayload()), fakeDocument());

  await controller.selectProposal(12, opener);
  assert.equal(elements.proposalDetailHeading.focusCount, 1);
  assert.equal(elements.proposalDetail.hidden, false);

  elements.proposalDetailClose.handlers.get("click")();
  assert.equal(elements.proposalDetail.hidden, true);
  assert.equal(opener.focusCount, 1);
});

test("提案詳情載入失敗時不將焦點移入未完成內容", async () => {
  const elements = uiElements();
  const opener = new FakeElement("button");
  const controller = createReviewController(elements,
    async () => jsonResponse(200, { data: { id: 99 } }), fakeDocument());

  await controller.selectProposal(12, opener);
  assert.equal(elements.proposalDetailHeading.focusCount, 0);
  assert.equal(elements.proposalDetail.hidden, true);
  assert.equal(opener.focusCount, 0);
});

test("proposal transition patches the existing contract and never auto-publishes", async () => {
  const elements = uiElements();
  const calls = [];
  const fetchImpl = async (url, options) => {
    calls.push({ url: String(url), method: options?.method, body: options?.body });
    if (String(url).endsWith("/status")) {
      return jsonResponse(200, proposalDetailPayload({ status: "APPROVED" }));
    }
    if (String(url).includes("/proposals/")) {
      return jsonResponse(200, proposalDetailPayload({ status: "APPROVED" }));
    }
    return jsonResponse(200, { data: [], page: { number: 0, totalPages: 0 } });
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());

  await controller.transitionProposal(12, "APPROVED");

  assert.deepEqual(calls[0], {
    url: "/api/v1/proposals/12/status",
    method: "PATCH",
    body: JSON.stringify({ status: "APPROVED" })
  });
  assert.ok(calls.every(call => !String(call.url).includes("/publish")),
    "approval must not trigger publish (challenge 1)");
  assert.equal(elements.draftCreate.hidden, false,
    "an APPROVED proposal unlocks the draft lifecycle entry");
});

test("mutation buttons render only from the response capability and fail closed", async () => {
  const elements = uiElements();
  const documentRef = fakeDocument();
  const fetchImpl = async url => {
    if (String(url) === "/api/v1/proposals/12") {
      return jsonResponse(200, proposalDetailPayload({
        status: "APPROVED", allowedTransitions: [] }));
    }
    return jsonResponse(200, { data: [], page: { number: 0, totalPages: 0 } });
  };
  const controller = createReviewController(elements, fetchImpl, documentRef);
  await controller.selectProposal(12);
  assert.equal(elements.proposalActions.children.length, 0,
    "a terminal state's empty capability renders no mutation buttons");
});

test("a missing or malformed capability fails closed with no invented default", async () => {
  const elements = uiElements();
  const fetchImpl = async url => jsonResponse(200, proposalDetailPayload({
    allowedTransitions: undefined }));
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  await controller.selectProposal(12);
  assert.equal(elements.proposalActions.children.length, 0,
    "missing capability renders no mutation buttons (challenge 4)");

  const malformedElements = uiElements();
  const malformedFetch = async url => jsonResponse(200, proposalDetailPayload({
    allowedTransitions: "APPROVED" }));
  const malformedController = createReviewController(malformedElements, malformedFetch,
    fakeDocument());
  await malformedController.selectProposal(12);
  assert.equal(malformedElements.proposalActions.children.length, 0,
    "malformed capability renders no mutation buttons");
});

test("unknown future transition targets are dropped instead of being offered", async () => {
  const elements = uiElements();
  const fetchImpl = async url => jsonResponse(200, proposalDetailPayload({
    status: "DRAFT", allowedTransitions: ["REVIEW", "FUTURE_STATE"] }));
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  await controller.selectProposal(12);
  const targets = elements.proposalActions.children.map(child => child.textContent);
  assert.deepEqual(targets, ["送入審核"],
    "unknown statuses are not offered as transitions (challenge 8)");
});

test("a typed stale transition failure reloads the authoritative state and stays visible", async () => {
  const elements = uiElements();
  let authoritative = proposalDetailPayload({ status: "REVIEW",
    allowedTransitions: ["APPROVED", "REJECTED"] });
  const fetchImpl = async (url, options) => {
    if (options?.method === "PATCH") {
      return jsonResponse(400, {
        error: { code: "INVALID_REQUEST", message: "stale transition" }
      });
    }
    // After the failure the guard re-reads; the authoritative state has narrowed.
    return jsonResponse(200, authoritative);
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  authoritative = proposalDetailPayload({ status: "APPROVED", allowedTransitions: [] });
  await controller.transitionProposal(12, "APPROVED");

  assert.match(elements.reviewHint.textContent, /此狀態轉換不被允許/u,
    "typed failure stays visible after the re-read");
  assert.equal(elements.proposalActions.children.length, 0,
    "buttons reflect the authoritative post-failure capability (challenge 3)");
});

test("create draft posts proposalId and renders the backend-owned draft state", async () => {
  const elements = uiElements();
  const calls = [];
  const fetchImpl = async (url, options) => {
    calls.push({ url: String(url), method: options?.method, body: options?.body });
    if (url === "/api/v1/wiki-drafts" && options?.method === "POST") {
      return jsonResponse(201, { data: draftRow() });
    }
    if (String(url) === "/api/v1/wiki-drafts/21") {
      return jsonResponse(200, { data: draftRow() });
    }
    if (String(url).includes("/proposals")) {
      return jsonResponse(200, proposalDetailPayload({ status: "APPROVED" }));
    }
    return jsonResponse(200, { data: [], page: { number: 0, totalPages: 0 } });
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  await controller.selectProposal(12);
  await controller.createDraft();

  assert.deepEqual(calls.find(call => call.method === "POST"), {
    url: "/api/v1/wiki-drafts",
    method: "POST",
    body: JSON.stringify({ proposalId: 12 })
  });
  const meta = flatText(elements.draftMeta);
  assert.match(meta, /草稿 #21（提案 #12）/u);
  assert.match(meta, /狀態 就緒（可發布） · 可發布（publishReady）：是/u);
  assert.equal(elements.draftPublish.disabled, false);
});

test("implicit invalidation from the server re-read is rendered as the truth", async () => {
  const elements = uiElements();
  const fetchImpl = async url => {
    if (String(url) === "/api/v1/wiki-drafts/21") {
      return jsonResponse(200, { data: draftRow({
        status: "INVALIDATED", publishReady: false,
        invalidatedReason: "TARGET_CHANGED" }) });
    }
    return jsonResponse(200, proposalDetailPayload({ status: "APPROVED" }));
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  await controller.loadDraft(21);

  const meta = flatText(elements.draftMeta);
  assert.match(meta, /已失效：目標頁面已變動/u);
  assert.equal(elements.draftPublish.disabled, true,
    "a stale/invalidated draft can never be published (challenge 3)");
});

test("preview and diff render content as text nodes, never markup injection", async () => {
  const elements = uiElements();
  const documentRef = fakeDocument();
  const fetchImpl = async url => {
    if (String(url).endsWith("/preview")) {
      return jsonResponse(200, { data: {
        id: 21, proposalId: 12, action: "CREATE", targetPath: "vault/concepts/x.md",
        status: "READY", publishReady: true, sourceChunkIds: [9],
        evidence: [{ sourceChunkId: 9, chunkNo: 1, pageNo: null, section: "s",
          headingPath: "h", excerpt: "<img src=x onerror=alert(1)> excerpt" }],
        renderedContentHash: "c".repeat(64),
        markdown: "# Title with <script>alert(1)</script>" } });
    }
    if (String(url).endsWith("/diff")) {
      return jsonResponse(200, { data: {
        id: 21, status: "READY", publishReady: true, targetPath: "vault/concepts/x.md",
        baseContentHash: "b".repeat(64), renderedContentHash: "c".repeat(64),
        currentContent: "old", renderedContent: "new",
        unifiedDiff: "--- a/vault/concepts/x.md\n+++ b/vault/concepts/x.md\n@@\n-old\n+new" } });
    }
    return jsonResponse(200, { data: draftRow() });
  };
  const controller = createReviewController(elements, fetchImpl, documentRef);
  await controller.loadDraft(21);
  await controller.showPreview();
  const previewText = flatText(elements.draftContent);
  assert.match(previewText, /<script>alert\(1\)<\/script>/u,
    "unsafe content appears only as inert text");
  await controller.showDiff();
  assert.match(flatText(elements.draftContent), /-old\n\+new/u);
});

test("publish renders the backend typed outcome, including NO_OP on repeat", async () => {
  const elements = uiElements();
  let mode = "create";
  const fetchImpl = async (url, options) => {
    if (String(url).endsWith("/publish")) {
      if (mode === "conflict") {
        return jsonResponse(409, {
          error: { code: "WIKI_PUBLISH_OPTIMISTIC_LOCK_CONFLICT", message: "hash mismatch" }
        });
      }
      if (mode === "merge") {
        return jsonResponse(200, { data: {
          result: "PUBLISHED", outcome: "MERGED", attemptId: 4, operationId: "op",
          workspaceId: 1, proposalId: 12, draftId: 21, knowledgePageId: 2,
          knowledgeId: "WIKI:x", targetPath: "vault/concepts/x.md",
          contentHash: "e".repeat(64), revision: 2, publishedAt: "2026-09-13T01:00:00Z",
          beforeHash: "b".repeat(64), afterHash: "e".repeat(64) } });
      }
      return jsonResponse(201, { data: {
        result: "PUBLISHED", outcome: "CREATED", attemptId: 3, operationId: "op",
        workspaceId: 1, proposalId: 12, draftId: 21, knowledgePageId: 1,
        knowledgeId: "WIKI:x", targetPath: "vault/concepts/x.md",
        contentHash: "e".repeat(64), revision: 1, publishedAt: "2026-09-13T00:00:00Z" } });
    }
    return jsonResponse(200, { data: draftRow({ status: "PUBLISHED", publishReady: false }) });
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  await controller.loadDraft(21);

  await controller.publishDraft();
  let text = flatText(elements.publishResult);
  assert.match(text, /已發布：建立新知識頁面/u);
  assert.match(text, /knowledgeId：WIKI:x/u);
  const handoff = elements.publishResult.children
    .find(child => child.className.split(/\s+/u).includes("wiki-handoff"));
  assert.ok(handoff, "publish success exposes the next task in the same flow");
  assert.equal(handoff.textContent, "閱讀已發布知識");
  assert.equal(handoff.attr_href, "#/wiki?knowledgeId=WIKI%3Ax");
  assert.match(handoff.className, /list-action/u,
    "publish success promotes the next task with the shared action style");
  assert.equal(elements.draftPublish.disabled, true,
    "publish success keeps the publish button disabled (F18)");

  mode = "merge";
  await controller.publishDraft();
  assert.match(flatText(elements.publishResult), /已發布：更新既有知識頁面/u);
  assert.equal(elements.draftPublish.disabled, true,
    "repeat publish success keeps the publish button disabled (F18)");

  mode = "conflict";
  await controller.publishDraft();
  assert.equal(elements.draftPublish.disabled, false,
    "typed publish failure re-enables the publish button for retry (F18)");
  assert.match(elements.draftHint.textContent, /內容已被他人更新/u);
  assert.equal(flatText(elements.publishResult).includes("已發布：更新既有知識頁面"), false,
    "a failed publish must not keep showing the previous success (challenge 4)");
  assert.ok(elements.publishResult.hidden === false || flatText(elements.publishResult).length === 0
    ? flatText(elements.publishResult).includes("已發布：更新既有知識頁面") === false : true);
});

test("double-submit guard prevents a second concurrent publish request", async () => {
  const elements = uiElements();
  const calls = [];
  let release;
  const gate = new Promise(resolve => { release = resolve; });
  const fetchImpl = async (url, options) => {
    if (String(url).endsWith("/publish")) {
      calls.push("publish");
      await gate;
      return jsonResponse(201, { data: {
        result: "PUBLISHED", outcome: "CREATED", attemptId: 3, operationId: "op",
        workspaceId: 1, proposalId: 12, draftId: 21, knowledgePageId: 1,
        knowledgeId: "WIKI:x", targetPath: "vault/concepts/x.md",
        contentHash: "e".repeat(64), revision: 1, publishedAt: "2026-09-13T00:00:00Z" } });
    }
    return jsonResponse(200, { data: draftRow({ status: "PUBLISHED", publishReady: false }) });
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  await controller.loadDraft(21);
  const first = controller.publishDraft();
  const second = controller.publishDraft();
  release();
  await Promise.all([first, second]);
  assert.equal(calls.filter(entry => entry === "publish").length, 1,
    "in-flight publish blocks a second submission (challenge 5)");
});

test("draft preview/diff use GET while invalidate/regenerate/publish stay POST (#490)", async () => {
  const elements = uiElements();
  const calls = [];
  const fetchImpl = async (url, options) => {
    const target = String(url);
    // Browser fetch defaults to GET when no explicit method is set.
    calls.push({ url: target, method: options?.method ?? "GET" });
    if (target.endsWith("/preview")) {
      return jsonResponse(200, { data: {
        id: 21, proposalId: 12, action: "CREATE", targetPath: "vault/concepts/x.md",
        status: "READY", publishReady: true, sourceChunkIds: [9], evidence: [],
        renderedContentHash: "c".repeat(64), markdown: "# preview" } });
    }
    if (target.endsWith("/diff")) {
      return jsonResponse(200, { data: {
        id: 21, status: "READY", publishReady: true, targetPath: "vault/concepts/x.md",
        baseContentHash: "b".repeat(64), renderedContentHash: "c".repeat(64),
        currentContent: "old", renderedContent: "new", unifiedDiff: "--- a\n+++ b\n-old\n+new" } });
    }
    if (target.endsWith("/invalidate")) {
      return jsonResponse(200, { data: draftRow() });
    }
    if (target.endsWith("/regenerate")) {
      return jsonResponse(201, { data: draftRow({ id: 22 }) });
    }
    if (target.endsWith("/publish")) {
      return jsonResponse(201, { data: {
        result: "PUBLISHED", outcome: "CREATED", attemptId: 3, operationId: "op",
        workspaceId: 1, proposalId: 12, draftId: 22, knowledgePageId: 1,
        knowledgeId: "WIKI:x", targetPath: "vault/concepts/x.md",
        contentHash: "e".repeat(64), revision: 1, publishedAt: "2026-09-13T00:00:00Z" } });
    }
    return jsonResponse(200, { data: draftRow() });
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  await controller.loadDraft(21);
  await controller.showPreview();
  await controller.showDiff();
  await controller.invalidateDraft();
  await controller.regenerateDraft();
  await controller.publishDraft();

  const methodsFor = suffix =>
    calls.filter(call => call.url.endsWith(suffix)).map(call => call.method);
  assert.deepEqual(methodsFor("/preview"), ["GET"],
    "read-only preview must follow the backend GET contract, not the mutation POST");
  assert.deepEqual(methodsFor("/diff"), ["GET"],
    "read-only diff must follow the backend GET contract, not the mutation POST");
  assert.deepEqual(methodsFor("/invalidate"), ["POST"],
    "invalidate is a mutation and must stay POST");
  assert.deepEqual(methodsFor("/regenerate"), ["POST"],
    "regenerate is a mutation and must stay POST");
  assert.deepEqual(methodsFor("/publish"), ["POST"],
    "publish is a mutation and must stay POST");
});

test("preview typed failure surfaces the backend error instead of success (#490)", async () => {
  const elements = uiElements();
  const fetchImpl = async url => {
    if (String(url).endsWith("/preview")) {
      return jsonResponse(404, {
        error: { code: "WIKI_DRAFT_NOT_FOUND", message: "draft gone" }
      });
    }
    return jsonResponse(200, { data: draftRow() });
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  await controller.loadDraft(21);
  await controller.showPreview();
  assert.match(elements.draftHint.textContent, /找不到知識草稿/u,
    "preview failure must stay a visible typed error, never a fake success");
});

test("workspace switch clears proposal, draft, and publish state", async () => {
  const documentRef = fakeDocument();
  const elements = uiElements();
  const calls = [];
  const fetchImpl = async url => {
    calls.push(String(url));
    if (String(url) === "/api/v1/wiki-drafts/21") {
      return jsonResponse(200, { data: draftRow() });
    }
    if (String(url).includes("/proposals")) {
      return jsonResponse(200, proposalDetailPayload());
    }
    return jsonResponse(200, { data: [], page: { number: 0, totalPages: 0 } });
  };
  const controller = createReviewController(elements, fetchImpl, documentRef);
  await controller.selectProposal(12);
  elements.proposalDetail.hidden = false;
  elements.statusFilter.value = "APPROVED";

  assert.equal(documentRef.listeners.has("workspace-changed"), true);
  await documentRef.listeners.get("workspace-changed")();

  assert.equal(elements.statusFilter.value, "REVIEW");
  assert.equal(elements.proposalDetail.hidden, true);
  assert.equal(elements.draftPanel.hidden, true);
  assert.equal(elements.publishResult.hidden, true);
  assert.match(calls.at(-1), /page=0&size=20&status=REVIEW$/u);
});

test("approve presents the auto-prepared draft preview in the same flow without publishing (#570)", async () => {
  const elements = uiElements();
  const calls = [];
  const fetchImpl = async (url, options) => {
    const target = String(url);
    calls.push({ url: target, method: options?.method ?? "GET" });
    if (target.endsWith("/status")) {
      return jsonResponse(200, proposalDetailPayload({ status: "APPROVED", allowedTransitions: [],
        autoDraft: { draftId: 55, draftStatus: "READY", reused: false,
          errorCode: null, errorMessage: null } }));
    }
    if (target === "/api/v1/wiki-drafts/55") {
      return jsonResponse(200, { data: draftRow({ id: 55 }) });
    }
    if (target === "/api/v1/wiki-drafts/55/preview") {
      return jsonResponse(200, { data: {
        id: 55, proposalId: 12, action: "CREATE", targetPath: "vault/concepts/x.md",
        status: "READY", publishReady: true, sourceChunkIds: [9], evidence: [],
        renderedContentHash: "c".repeat(64), markdown: "# auto preview" } });
    }
    if (target.includes("/proposals/")) {
      return jsonResponse(200, proposalDetailPayload({
        status: "APPROVED", allowedTransitions: [] }));
    }
    return jsonResponse(200, { data: [], page: { number: 0, totalPages: 0 } });
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  await controller.transitionProposal(12, "APPROVED");

  assert.equal(elements.draftCreate.hidden, true,
    "an auto-prepared draft supersedes the manual create entry");
  assert.match(elements.draftHint.textContent, /發布仍需你明確確認/u);
  assert.match(flatText(elements.draftContent), /# auto preview/u,
    "preview is visible in the same task flow without extra clicks");
  assert.ok(calls.every(call => !call.url.includes("/publish")),
    "approval never publishes");
  assert.ok(!calls.some(call => call.url === "/api/v1/wiki-drafts" && call.method === "POST"),
    "the auto path never POSTs a manual draft create");
});

test("approve keeps the proposal approved and offers the manual draft retry on auto-draft failure (#570)", async () => {
  const elements = uiElements();
  const calls = [];
  const fetchImpl = async (url, options) => {
    const target = String(url);
    calls.push({ url: target, method: options?.method ?? "GET" });
    if (target.endsWith("/status")) {
      return jsonResponse(200, proposalDetailPayload({ status: "APPROVED", allowedTransitions: [],
        autoDraft: { draftId: null, draftStatus: null, reused: false,
          errorCode: "AUTO_DRAFT_INVALID_NORMALIZED_DATA", errorMessage: "typed" } }));
    }
    if (target.includes("/proposals/")) {
      return jsonResponse(200, proposalDetailPayload({
        status: "APPROVED", allowedTransitions: [] }));
    }
    return jsonResponse(200, { data: [], page: { number: 0, totalPages: 0 } });
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  await controller.transitionProposal(12, "APPROVED");

  assert.equal(elements.draftCreate.hidden, false,
    "the explicit create entry stays as the typed recovery path");
  assert.match(elements.draftHint.textContent, /可按「建立草稿」重試/u);
  assert.ok(calls.every(call => !call.url.includes("/publish")),
    "a failed auto-draft never fake-publishes");
  assert.ok(!calls.some(call => call.url.includes("/wiki-drafts/")),
    "no draft fetch is invented when preparation failed");
});

test("auto-draft recovery copy is typed and never leaks backend internals (#570)", () => {
  assert.match(autoDraftErrorMessage("AUTO_DRAFT_INVALID_NORMALIZED_DATA"), /可按「建立草稿」重試/u);
  assert.match(autoDraftErrorMessage("AUTO_DRAFT_UNSUPPORTED_ACTION"), /不會產生草稿/u);
  assert.match(autoDraftErrorMessage("FUTURE_CODE"), /可按「建立草稿」重試/u,
    "unknown codes fail closed to the generic retry copy");
});

test("Review 預設只呈現待處理 REVIEW，direct handoff 直接開啟權威提案 (#645)", async () => {
  const elements = uiElements();
  const documentRef = fakeDocument("#/review?proposalId=12");
  const calls = [];
  const fetchImpl = async url => {
    const target = String(url);
    calls.push(target);
    if (target === "/api/v1/proposals/12") {
      return jsonResponse(200, proposalDetailPayload());
    }
    return jsonResponse(200, {
      data: [proposalRow()],
      page: { number: 0, size: 20, totalElements: 1, totalPages: 1 }
    });
  };
  const controller = createReviewController(elements, fetchImpl, documentRef);

  assert.equal(elements.statusFilter.value, "REVIEW");
  assert.equal(controller.routeProposalId(), 12);
  assert.equal(await controller.applyRouteContext(), true);
  assert.ok(calls.includes("/api/v1/proposals?page=0&size=20&status=REVIEW"),
    "entering Review refreshes the current pending task list");
  assert.ok(calls.includes("/api/v1/proposals/12"),
    "the route hint is revalidated through the authoritative detail endpoint");
  assert.equal(elements.proposalDetail.hidden, false);
  assert.equal(elements.proposalDetailHeading.focusCount, 1);
});

test("Review malformed route id never becomes an authority request (#645)", async () => {
  const elements = uiElements();
  const documentRef = fakeDocument("#/review?proposalId=not-a-number");
  const calls = [];
  const fetchImpl = async url => {
    calls.push(String(url));
    return jsonResponse(200, {
      data: [], page: { number: 0, size: 20, totalElements: 0, totalPages: 0 }
    });
  };
  const controller = createReviewController(elements, fetchImpl, documentRef);

  assert.equal(controller.routeProposalId(), null);
  assert.equal(await controller.applyRouteContext(), false);
  assert.deepEqual(calls, ["/api/v1/proposals?page=0&size=20&status=REVIEW"]);
  assert.equal(elements.proposalDetail.hidden, true);
});

test("Review route context clears across workspace switch and Back/Forward (#645)", async () => {
  const elements = uiElements();
  const documentRef = fakeDocument("#/review?proposalId=12");
  let detailReads = 0;
  const fetchImpl = async url => {
    const target = String(url);
    if (target === "/api/v1/proposals/12") {
      detailReads += 1;
      return jsonResponse(200, proposalDetailPayload());
    }
    return jsonResponse(200, {
      data: [], page: { number: 0, size: 20, totalElements: 0, totalPages: 0 }
    });
  };
  const controller = createReviewController(elements, fetchImpl, documentRef);
  await controller.applyRouteContext();
  assert.equal(elements.proposalDetail.hidden, false);

  documentRef.defaultView.location.hash = "#/ask";
  await documentRef.viewListeners.get("hashchange")();
  assert.equal(elements.proposalDetail.hidden, true,
    "leaving Review dismisses the contextual detail without restoring stale focus");

  documentRef.defaultView.location.hash = "#/review?proposalId=12";
  await documentRef.viewListeners.get("hashchange")();
  assert.equal(elements.proposalDetail.hidden, false);
  assert.equal(detailReads, 2, "Forward navigation revalidates the proposal");

  await documentRef.listeners.get("workspace-changed")();
  assert.equal(documentRef.defaultView.location.hash, "#/review",
    "workspace change removes the stale proposal route hint");
  assert.equal(elements.proposalDetail.hidden, true);
});

test("the browser holds no proposal transition state machine copy (#370)", async () => {
  const source = await readFile(
    new URL("../../main/resources/static/review-ui.js", import.meta.url), "utf8");
  assert.doesNotMatch(source, /TRANSITIONS\s*=/u,
    "the removed hardcoded matrix must not return");
  assert.doesNotMatch(source, /case\s+["']?APPROVED/u,
    "no switch/if replacement of the transition matrix (challenge 1)");
  assert.match(source, /allowedTransitions/u,
    "mutation buttons are driven by the backend capability projection");
});

test("the module never injects markup via innerHTML", async () => {
  const source = await readFile(
    new URL("../../main/resources/static/review-ui.js", import.meta.url), "utf8");
  assert.doesNotMatch(source, /innerHTML/u,
    "proposal/draft/model content must only enter the DOM as text (challenge 7)");
});

test("review list loading guard: busy, disabled controls, double nextPage one fetch (#768 AC-02)", async () => {
  const elements = uiElements();
  const calls = [];
  let release;
  const fetchImpl = url => {
    calls.push(String(url));
    return new Promise(resolve => {
      release = () => resolve(jsonResponse(200, {
        data: [proposalRow()],
        page: { number: 1, size: 20, totalElements: 40, totalPages: 2 }
      }));
    });
  };
  const controller = createReviewController(elements, fetchImpl, fakeDocument());
  const first = controller.nextPage();
  const second = controller.nextPage();
  assert.equal(elements.proposalList["attr_aria-busy"], "true");
  assert.equal(elements.proposalNextPage.disabled, true);
  assert.equal(elements.statusFilter.disabled, true);
  release();
  await Promise.all([first, second]);
  assert.equal(calls.length, 1);
  assert.match(calls[0], /page=1/u);
  assert.equal(elements.proposalList["attr_aria-busy"], "false");
  assert.equal(elements.statusFilter.disabled, false);
  const labels = [];
  const walk = el => {
    if (el["attr_aria-label"]) labels.push(el["attr_aria-label"]);
    el.children.forEach(walk);
  };
  walk(elements.proposalList);
  assert.ok(labels.some(label => label.includes("檢視並審核")
    && label.includes("transformer")), `labels: ${labels}`);
});
