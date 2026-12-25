/**
 * Workspace Browser surface (#352): a first-mile projection of the existing
 * `/api/v1/workspaces` contract — current workspace status, list, create, switch, and
 * the safe repair operation. The Browser never touches the filesystem or database:
 * root paths are supplied by the user exactly as the existing request contract defines
 * them, and every switch/create re-fetches current-scoped state so no previous
 * workspace's data can bleed into other views.
 */

const WORKSPACES_ENDPOINT = "/api/v1/workspaces";
const CURRENT_WORKSPACE_ENDPOINT = "/api/v1/workspaces/current";

const ERROR_MESSAGES = Object.freeze({
  NO_ACTIVE_WORKSPACE: ["尚未開啟知識庫", "建立工作區後即可開始管理文件；若已有工作區，可展開「切換工作區」。"],
  WORKSPACE_ALREADY_EXISTS: ["工作區已存在", "同名或同路徑的工作區已經存在，請改用名稱或路徑。"],
  WORKSPACE_NOT_FOUND: ["找不到工作區", "指定的工作區不存在，請重新整理清單。"],
  INVALID_REQUEST: ["輸入不正確", "請確認名稱與根目錄路徑皆已填寫（根目錄路徑需為絕對路徑）。"],
  NOT_FOUND: ["找不到資源", "要求的工作區不存在，請重新整理。"]
});

const GENERIC_ERROR = ["無法取得工作區狀態", "發生未預期的問題，請稍後再試。"];

export function workspaceErrorMessage(error) {
  const code = error && typeof error.code === "string" ? error.code : "";
  const [title, message] = ERROR_MESSAGES[code] || GENERIC_ERROR;
  return { title, message };
}

const WORKSPACE_STATUS_LABELS = Object.freeze({
  ACTIVE: "使用中",
  ARCHIVED: "已封存",
  DISABLED: "已停用"
});

export function workspaceStatusLabel(status) {
  const key = typeof status === "string" ? status.toUpperCase() : "";
  return WORKSPACE_STATUS_LABELS[key] || text(status);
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

export function validateWorkspaceInput(name, rootPath) {
  if (!String(name ?? "").trim()) {
    return "請輸入工作區名稱。";
  }
  if (!String(rootPath ?? "").trim()) {
    return "請輸入根目錄路徑（絕對路徑）。";
  }
  return null;
}

export function renderWorkspaceShell(elements, status) {
  const hasWorkspace = Boolean(status && status.workspace);
  if (elements.homeWork) elements.homeWork.hidden = !hasWorkspace;
  if (elements.nav) elements.nav.hidden = !hasWorkspace;
  if (elements.workspacePanel) elements.workspacePanel.hidden = !hasWorkspace;
  // Only force the setup surface open when there is no workspace; never force-close
  // a disclosure the user expanded (closing it would hide the success hint and
  // drop keyboard focus).
  if (!hasWorkspace && elements.management) elements.management.open = true;
  if (elements.managementSummary) elements.managementSummary.hidden = !hasWorkspace;
  if (elements.analysisPanel) elements.analysisPanel.hidden = !hasWorkspace;
  return hasWorkspace;
}

export function renderCurrentWorkspace(elements, status, documentRef = document) {
  const workspace = status && status.workspace ? status.workspace : null;
  const layout = status && status.layout ? status.layout : {};
  elements.currentEmpty.hidden = Boolean(workspace);
  elements.current.hidden = !workspace;
  elements.repair.hidden = !workspace;
  elements.currentName.textContent = workspace ? text(workspace.name) : "";
  elements.currentPath.textContent = workspace ? text(workspace.rootPath) : "";
  elements.currentStatus.textContent = workspace ? `狀態：${workspaceStatusLabel(workspace.status)}` : "";
  const problems = Array.isArray(layout.problems) ? layout.problems : [];
  const repaired = Array.isArray(layout.repairedDirectories) ? layout.repairedDirectories : [];
  elements.layoutState.textContent = workspace
    ? (layout.valid ? "目錄結構完整" : "目錄結構需要修復")
    : "";
  elements.layoutState.className = workspace
    ? (layout.valid ? "workspace-layout workspace-layout--ok" : "workspace-layout workspace-layout--broken")
    : "workspace-layout";
  elements.layoutDetail.replaceChildren();
  if (problems.length > 0) {
    problems.forEach(problem => {
      appendTextElement(documentRef, elements.layoutDetail, "p", "workspace-problem",
        `問題：${text(problem)}`);
    });
  }
  if (repaired.length > 0) {
    appendTextElement(documentRef, elements.layoutDetail, "p", "workspace-repaired",
      `已自動修復目錄：${repaired.join("、")}`);
  }
}

export function renderWorkspaceList(elements, workspaces, currentWorkspaceId,
                                     documentRef = document, { onSwitch } = {}) {
  elements.list.replaceChildren();
  const rows = (Array.isArray(workspaces) ? workspaces : [])
    .filter(workspace => workspace.id !== currentWorkspaceId);
  if (rows.length === 0) {
    appendTextElement(documentRef, elements.list, "li", "workspace-list-empty",
      "目前沒有其他工作區。");
    return;
  }
  rows.forEach(workspace => {
    const item = documentRef.createElement("li");
    item.className = "workspace-list-item";
    appendTextElement(documentRef, item, "span", "workspace-list-name", text(workspace.name));
    appendTextElement(documentRef, item, "span", "workspace-list-meta", text(workspace.rootPath));
    const open = documentRef.createElement("button");
    open.type = "button";
    open.className = "workspace-switch";
    open.textContent = "切換至此工作區";
    open.addEventListener("click", () => {
      if (typeof onSwitch === "function") onSwitch(workspace.id);
    });
    item.append(open);
    elements.list.append(item);
  });
}

async function readEnvelope(response) {
  try {
    return await response.json();
  } catch {
    return null;
  }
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

export function createWorkspaceController(elements, fetchImpl = fetch, documentRef = document,
                                          hooks = {}) {
  let inFlight = false;
  const submitLabel = elements.createSubmit.textContent || "建立工作區";

  function setHint(message, tone = "info") {
    elements.hint.textContent = message;
    elements.hint.className = `inline-feedback inline-feedback--${tone}`;
  }

  function showTypedError(error) {
    const { title, message } = workspaceErrorMessage(error);
    setHint(`${title}：${message}`, "error");
    markInvalid(elements.name, true);
    markInvalid(elements.rootPath, true);
  }

  function announceWorkspaceChanged() {
    if (typeof hooks.onWorkspaceChanged === "function") {
      hooks.onWorkspaceChanged();
    }
  }

  function announce(message) {
    // Success is announced in a live region outside the management <details>:
    // a hint inside a collapsed disclosure is neither seen nor read aloud.
    if (elements.announcement) elements.announcement.textContent = message;
    setHint(message, "success");
    markInvalid(elements.name, false);
    markInvalid(elements.rootPath, false);
    if (elements.homeWorkHeading && typeof elements.homeWorkHeading.focus === "function") {
      elements.homeWorkHeading.focus();
    }
  }

  function showLoadError() {
    if (elements.loadErrorMessage) {
      elements.loadErrorMessage.textContent =
        "無法連線到本機服務，工作區狀態載入失敗。請確認服務正在執行，然後重新載入。";
    }
    if (elements.loadError) elements.loadError.hidden = false;
    // Keep the create form reachable instead of leaving a near-blank page.
    if (elements.management) elements.management.open = true;
  }

  async function refresh() {
    let currentResponse;
    let listResponse;
    try {
      [currentResponse, listResponse] = await Promise.all([
        fetchImpl(CURRENT_WORKSPACE_ENDPOINT),
        fetchImpl(WORKSPACES_ENDPOINT)
      ]);
    } catch {
      showLoadError();
      return null;
    }
    if (elements.loadError) elements.loadError.hidden = true;
    const currentEnvelope = await readEnvelope(currentResponse);
    const listEnvelope = await readEnvelope(listResponse);
    const status = currentResponse.ok && currentEnvelope ? currentEnvelope.data : null;
    const workspaces = listResponse.ok && listEnvelope ? listEnvelope.data : [];
    renderCurrentWorkspace(elements, status, documentRef);
    renderWorkspaceShell(elements, status);
    const currentId = status && status.workspace ? status.workspace.id : null;
    renderWorkspaceList(elements, workspaces, currentId, documentRef,
      { onSwitch: workspaceId => switchTo(workspaceId) });
    setHint(status ? "" : workspaceErrorMessage({ code: "NO_ACTIVE_WORKSPACE" }).message,
      status ? "info" : "warning");
    return status;
  }

  async function submitCreate(event) {
    event.preventDefault();
    if (inFlight) return;
    const name = elements.name.value;
    const rootPath = elements.rootPath.value;
    const validationMessage = validateWorkspaceInput(name, rootPath);
    if (validationMessage) {
      setHint(validationMessage, "warning");
      const invalidField = String(name ?? "").trim() ? elements.rootPath : elements.name;
      markInvalid(elements.name, invalidField === elements.name);
      markInvalid(elements.rootPath, invalidField === elements.rootPath);
      if (invalidField && typeof invalidField.focus === "function") invalidField.focus();
      return;
    }
    markInvalid(elements.name, false);
    markInvalid(elements.rootPath, false);
    inFlight = true;
    elements.createSubmit.disabled = true;
    elements.createSubmit.textContent = "建立中…";
    elements.hint.textContent = "";
    try {
      const response = await fetchImpl(WORKSPACES_ENDPOINT, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ name: name.trim(), rootPath: rootPath.trim() })
      });
      const envelope = await readEnvelope(response);
      if (!response.ok) {
        showTypedError(envelope && envelope.error ? envelope.error : undefined);
        return;
      }
      elements.name.value = "";
      elements.rootPath.value = "";
      // A freshly created workspace becomes active server-side: treat it like a switch.
      announceWorkspaceChanged();
      await refresh();
      announce(`工作區「${text(envelope.data.name)}」已建立並啟用。`);
    } catch {
      showTypedError(undefined);
    } finally {
      inFlight = false;
      elements.createSubmit.disabled = false;
      elements.createSubmit.textContent = submitLabel;
    }
  }

  async function switchTo(workspaceId) {
    if (inFlight) return;
    inFlight = true;
    elements.hint.textContent = "";
    try {
      const response = await fetchImpl(CURRENT_WORKSPACE_ENDPOINT, {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ workspaceId })
      });
      const envelope = await readEnvelope(response);
      if (!response.ok) {
        showTypedError(envelope && envelope.error ? envelope.error : undefined);
        return;
      }
      announceWorkspaceChanged();
      await refresh();
      announce(`已切換至工作區「${text(envelope.data.workspace.name)}」，相關畫面已重新載入。`);
    } catch {
      showTypedError(undefined);
    } finally {
      inFlight = false;
    }
  }

  async function repair() {
    if (inFlight) return;
    inFlight = true;
    elements.hint.textContent = "";
    try {
      const response = await fetchImpl(`${CURRENT_WORKSPACE_ENDPOINT}/repair`, {
        method: "POST"
      });
      const envelope = await readEnvelope(response);
      if (!response.ok) {
        showTypedError(envelope && envelope.error ? envelope.error : undefined);
        return;
      }
      await refresh();
      setHint("已執行目錄修復。", "success");
    } catch {
      showTypedError(undefined);
    } finally {
      inFlight = false;
    }
  }

  elements.form.addEventListener("submit", submitCreate);
  elements.repair.addEventListener("click", repair);
  if (elements.retry) elements.retry.addEventListener("click", () => refresh());
  return { refresh, submitCreate, switchTo, repair };
}

function elementsFrom(documentRef) {
  const byId = id => documentRef.getElementById(id);
  return {
    form: byId("workspace-create-form"),
    name: byId("workspace-name"),
    rootPath: byId("workspace-root-path"),
    createSubmit: byId("workspace-create-submit"),
    hint: byId("workspace-hint"),
    announcement: byId("workspace-announcement"),
    loadError: byId("workspace-load-error"),
    loadErrorMessage: byId("workspace-load-error-message"),
    retry: byId("workspace-retry"),
    homeWorkHeading: byId("home-work-heading"),
    current: byId("workspace-current"),
    currentEmpty: byId("workspace-current-empty"),
    currentName: byId("workspace-current-name"),
    currentPath: byId("workspace-current-path"),
    currentStatus: byId("workspace-current-status"),
    layoutState: byId("workspace-layout-state"),
    layoutDetail: byId("workspace-layout-detail"),
    list: byId("workspace-list"),
    repair: byId("workspace-repair"),
    homeWork: byId("home-work-panel"),
    workspacePanel: byId("workspace-panel"),
    management: byId("workspace-management"),
    managementSummary: byId("workspace-management-summary"),
    analysisPanel: byId("analysis-readiness-panel"),
    nav: byId("app-nav")
  };
}

export function bootstrapWorkspaceUi(documentRef = document, hooks = {}, fetchImpl = fetch) {
  const elements = elementsFrom(documentRef);
  if (!elements.form) return null;
  const controller = createWorkspaceController(elements, fetchImpl, documentRef, {
    ...hooks,
    onWorkspaceChanged: () => {
      // The inbox (and future workspace-scoped views) subscribe to this document event
      // so a switch clears and re-fetches everything current-scoped (no cross-
      // workspace bleed). Hooks compose on top of the event for direct consumers.
      if (typeof hooks.onWorkspaceChanged === "function") {
        hooks.onWorkspaceChanged();
      }
      if (documentRef && typeof documentRef.dispatchEvent === "function"
              && typeof CustomEvent === "function") {
        documentRef.dispatchEvent(new CustomEvent("workspace-changed"));
      }
    }
  });
  controller.refresh();
  return controller;
}

if (typeof document !== "undefined") bootstrapWorkspaceUi();
