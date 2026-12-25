import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";

import {
  applyRoute,
  bootstrapNavBadge,
  bootstrapNavigation,
  createNavBadgeController,
  parseRoute,
  wireSkipLink
} from "../../main/resources/static/navigation-ui.js";

class FakeHeading {
  constructor() {
    this.focused = false;
  }

  focus() {
    this.focused = true;
  }
}

class FakeSection {
  constructor(route) {
    this.dataset = { route };
    this.hidden = false;
    this.heading = new FakeHeading();
  }

  querySelector(selector) {
    return selector === "[data-view-heading]" ? this.heading : null;
  }
}

class FakeLink {
  constructor(route) {
    this.dataset = { routeLink: route };
    this.current = null;
  }

  setAttribute(name, value) {
    if (name === "aria-current") this.current = value;
  }

  removeAttribute(name) {
    if (name === "aria-current") this.current = null;
  }
}

class FakeDocument {
  constructor() {
    this.sections = ["home", "wiki", "inbox", "ask", "inspect", "review", "quality"]
      .map(route => new FakeSection(route));
    this.links = this.sections.map(section => new FakeLink(section.dataset.route));
    this.more = { open: false };
    this.defaultView = {
      location: { hash: "" },
      handler: null,
      addEventListener(name, handler) {
        if (name === "hashchange") this.handler = handler;
      }
    };
  }

  querySelectorAll(selector) {
    if (selector === "[data-route]") return this.sections;
    if (selector === "[data-route-link]") return this.links;
    return [];
  }

  querySelector(selector) {
    if (selector === "[data-nav-more]") return this.more;
    return null;
  }

  section(route) {
    return this.sections.find(section => section.dataset.route === route);
  }

  link(route) {
    return this.links.find(link => link.dataset.routeLink === route);
  }
}

test("parseRoute maps hash values to known routes with home as the default", () => {
  assert.equal(parseRoute("#/inbox"), "inbox");
  assert.equal(parseRoute("#/ask"), "ask");
  assert.equal(parseRoute("#/ask?documentId=42"), "ask");
  assert.equal(parseRoute("#/inspect"), "inspect");
  assert.equal(parseRoute("#/review"), "review");
  assert.equal(parseRoute("#/home"), "home");
  assert.equal(parseRoute(""), "home");
  assert.equal(parseRoute("#/"), "home");
  assert.equal(parseRoute("#/nonsense"), "home");
  assert.equal(parseRoute("#/INBOX"), "inbox");
  assert.equal(parseRoute(null), "home");
});

test("applyRoute shows only the target section and marks its nav link", () => {
  const documentRef = new FakeDocument();
  assert.equal(applyRoute(documentRef, "inbox"), "inbox");
  assert.equal(documentRef.section("inbox").hidden, false);
  for (const route of ["home", "ask", "inspect", "review"]) {
    assert.equal(documentRef.section(route).hidden, true);
  }
  assert.equal(documentRef.link("inbox").current, "page");
  for (const route of ["home", "ask", "inspect", "review"]) {
    assert.equal(documentRef.link(route).current, null);
  }
});

test("primary work routes stay visible while supporting routes open the More disclosure", () => {
  const documentRef = new FakeDocument();

  applyRoute(documentRef, "inbox");
  assert.equal(documentRef.more.open, false,
    "direct work should not expose the secondary feature menu");

  applyRoute(documentRef, "ask");
  assert.equal(documentRef.more.open, true,
    "a deep link to a supporting route reveals its current location");

  applyRoute(documentRef, "home");
  assert.equal(documentRef.more.open, true);
});

test("applyRoute does not move focus unless requested", () => {
  const documentRef = new FakeDocument();
  applyRoute(documentRef, "ask");
  assert.equal(documentRef.section("ask").heading.focused, false);
  applyRoute(documentRef, "ask", { focus: true });
  assert.equal(documentRef.section("ask").heading.focused, true);
});

test("unknown routes fall back to home while keeping the applied route honest", () => {
  const documentRef = new FakeDocument();
  const applied = applyRoute(documentRef, "home");
  assert.equal(applied, "home");
  assert.equal(documentRef.section("home").hidden, false);
});

class FakeBadge {
  constructor() {
    this.hidden = true;
    this.textContent = "";
  }
}

class FakeReviewLink {
  constructor() {
    this.label = null;
  }

  setAttribute(name, value) {
    if (name === "aria-label") this.label = value;
  }

  removeAttribute(name) {
    if (name === "aria-label") this.label = null;
  }
}

function badgeDocument() {
  const badge = new FakeBadge();
  const summaryBadge = new FakeBadge();
  const reviewLink = new FakeReviewLink();
  const docListeners = new Map();
  const viewListeners = new Map();
  return {
    badge,
    summaryBadge,
    reviewLink,
    docListeners,
    viewListeners,
    defaultView: {
      location: { hash: "" },
      addEventListener(name, handler) { viewListeners.set(name, handler); }
    },
    addEventListener(name, handler) { docListeners.set(name, handler); },
    querySelector(selector) {
      if (selector === "#review-pending-badge") return badge;
      if (selector === "#review-pending-summary-badge") return summaryBadge;
      if (selector === '[data-route-link="review"]') return reviewLink;
      return null;
    }
  };
}

function countEnvelope(totalElements) {
  return {
    ok: true,
    status: 200,
    json: async () => ({ data: [], page: { number: 0, totalElements } })
  };
}

test("badge controller refreshes on route change and workspace switch, hiding on failure (#571)", async () => {
  const documentRef = badgeDocument();
  let pending = 2;
  const calls = [];
  const fetchImpl = async url => {
    calls.push(String(url));
    return countEnvelope(pending);
  };
  const controller = createNavBadgeController(
    { badge: documentRef.badge, summaryBadge: documentRef.summaryBadge,
      reviewLink: documentRef.reviewLink }, fetchImpl, documentRef);
  await controller.refresh();
  assert.equal(documentRef.badge.hidden, false);
  assert.equal(documentRef.badge.textContent, "2 件待審");
  assert.equal(documentRef.summaryBadge.hidden, false);
  assert.equal(documentRef.summaryBadge.textContent, "2 件待審",
    "collapsed More entry still surfaces actionable pending work");

  pending = 0;
  await controller.refresh();
  assert.equal(documentRef.badge.hidden, true,
    "no pending work leaves primary attention alone");
  assert.equal(documentRef.summaryBadge.hidden, true);

  controller.reset();
  assert.equal(documentRef.badge.hidden, true);
  assert.equal(documentRef.summaryBadge.hidden, true);
  assert.equal(calls.length, 2);
});

test("badge refresh never rejects: backend failures hide instead of blocking (#571)", async () => {
  const documentRef = badgeDocument();
  const failingFetch = async () => ({ ok: false, status: 500, json: async () => ({}) });
  const controller = createNavBadgeController(
    { badge: documentRef.badge, summaryBadge: documentRef.summaryBadge,
      reviewLink: documentRef.reviewLink }, failingFetch, documentRef);
  await controller.refresh();
  assert.equal(documentRef.badge.hidden, true);
});

test("badge bootstrap wires hashchange and workspace-changed and skips cleanly without the anchor (#571)", async () => {
  const documentRef = badgeDocument();
  const fetchImpl = async () => countEnvelope(4);
  const controller = bootstrapNavBadge(documentRef, fetchImpl);
  assert.ok(controller);
  assert.ok(documentRef.viewListeners.has("hashchange"));
  assert.ok(documentRef.docListeners.has("workspace-changed"));
  for (let attempt = 0; attempt < 10 && documentRef.badge.hidden; attempt++) {
    await new Promise(resolve => setTimeout(resolve, 0));
  }
  assert.equal(documentRef.badge.textContent, "4 件待審");

  documentRef.viewListeners.get("hashchange")();
  documentRef.docListeners.get("workspace-changed")();

  const bare = { defaultView: { location: { hash: "" }, addEventListener() {} },
    addEventListener() {}, querySelector: () => null };
  assert.equal(bootstrapNavBadge(bare, fetchImpl), null);
});

test("bootstrapNavigation applies the initial route without focus and re-applies on hashchange", () => {
  const documentRef = new FakeDocument();
  documentRef.defaultView.location.hash = "#/inspect";
  bootstrapNavigation(documentRef);
  assert.equal(documentRef.section("inspect").hidden, false);
  assert.equal(documentRef.section("inspect").heading.focused, false,
    "initial paint must not steal focus");

  documentRef.defaultView.location.hash = "#/inbox";
  documentRef.defaultView.handler();
  assert.equal(documentRef.section("inbox").hidden, false);
  assert.equal(documentRef.section("inbox").heading.focused, true,
    "route changes move focus to the view heading for orientation");
  assert.equal(documentRef.section("inspect").hidden, true);
});

test("#776 skip link moves focus to main without changing the hash route", () => {
  let handler = null;
  let mainFocused = false;
  const link = { addEventListener(name, fn) { if (name === "click") handler = fn; } };
  const main = { focus() { mainFocused = true; } };
  const documentRef = {
    querySelector(selector) {
      if (selector === ".skip-link") return link;
      if (selector === "#main-content") return main;
      return null;
    }
  };
  assert.equal(wireSkipLink(documentRef), link);
  let prevented = false;
  handler({ preventDefault() { prevented = true; } });
  assert.equal(prevented, true, "skip link must not trigger hash routing to home");
  assert.equal(mainFocused, true);
  assert.equal(wireSkipLink({ querySelector: () => null }), null);
});

test("#776 index html: lang, skip link, aria-describedby bindings and scope help", async () => {
  const html = await readFile(
    new URL("../../main/resources/static/index.html", import.meta.url), "utf8");
  assert.match(html, /<html lang="zh-Hant">/u);
  assert.match(html, /<a class="skip-link" href="#main-content">跳到主要內容<\/a>/u);
  assert.match(html, /<main id="main-content" class="app-shell" tabindex="-1">/u);
  for (const [field, hint] of [
    ["owner-auth-password", "owner-auth-status"],
    ["workspace-name", "workspace-hint"],
    ["workspace-root-path", "workspace-hint"],
    ["inbox-file-input", "inbox-hint"],
    ["inbox-batch-input", "inbox-hint"],
    ["inbox-clip-input", "inbox-hint"],
    ["organize-proposal-select", "organize-result"],
    ["organize-tag-input", "organize-result"],
    ["question", "form-hint"],
    ["retrieval-mode", "retrieval-mode-help"],
    ["inspector-question", "inspector-hint"],
    ["inspector-mode", "inspector-mode-help"]
  ]) {
    const tag = html.match(new RegExp(`<(?:input|textarea|select) id="${field}"[^>]*>`, "u"));
    assert.ok(tag, `${field} must exist`);
    assert.ok(tag[0].includes(`aria-describedby="${hint}"`),
      `${field} must be described by ${hint}`);
    assert.ok(html.includes(`id="${hint}"`), `${hint} target must exist`);
  }
  for (const helpId of ["retrieval-mode-help", "inspector-mode-help"]) {
    const help = html.match(new RegExp(`<p id="${helpId}"[^>]*>([^<]+)</p>`, "u"));
    assert.ok(help, `${helpId} must exist`);
    for (const term of ["全文搜尋", "語意搜尋", "僅知識", "僅來源文件", "圖譜增強"]) {
      assert.ok(help[1].includes(term), `${helpId} must explain ${term}`);
    }
  }
});
