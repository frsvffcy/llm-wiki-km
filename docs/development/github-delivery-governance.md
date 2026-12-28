# GitHub 交付治理

> 狀態：`CURRENT`。本文件持有 GitHub 託管能力邊界、預設分支強制執行、可見性變更與合併設定覆蓋的治理記錄；正式交付契約仍以 `AGENTS.md` 為準。

本文件記錄儲存庫託管的能力邊界；正式交付契約仍以 `AGENTS.md` 為準。

## 目前證據（2026-09-05）

- `gh repo view` 顯示 `frsvffcy/llm-wiki-km` 為 `PUBLIC`。
- `gh api repos/frsvffcy/llm-wiki-km/rulesets` 回傳空清單。
- 目前已驗證的權杖可執行 fetch／push，並可讀取 PR、Issue 與檢查中繼資料；但 REST
  分支保護端點與 GraphQL `branchProtectionRules` 都回傳 HTTP 403
  `Resource not accessible by personal access token`。這只能證明目前執行者無法檢查
  保護，**不能**證明保護存在或不存在。
- 可用 API 權杖未揭露帳號的方案／權益；任何可見性變更前，都必須從儲存庫
  設定另行確認。目前執行者也無法使用唯讀瀏覽器備援。Issue #234 沒有變更
  可見性設定。

GitHub 官方文件說明：GitHub Free 的受保護分支僅適用公開儲存庫；GitHub Pro、
Team、Enterprise Cloud 與 Enterprise Server 則支援公開與私人儲存庫。因此，若擁有者
沒有合適方案，從公開改為私人可能移除伺服器端強制執行的保護。來源：[受保護分支
說明](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches)。

## 預設分支異動的強制執行與事件記錄（#361，2026-09-13）

### 事件（永久記錄，不以強制推送／改寫歷史隱藏）

2026-09-12 一次只需讀取／評估／建立 Issue 的工作中，代理連接器誤呼叫 GitHub
檔案寫入動作，直接在預設分支 `main` 建立 `__noop` 檔案；發現後立即刪除。樹狀結構
已恢復至 PR #359 合併樹（`3b0dc5a...`），**無產品碼殘留**，但歷史留下兩個未經
PR／`PR Gate` 的直接 commit：

```text
pre-incident main = 86ff24d68f9041538b2114d93fd4519117f172bc
accidental write  = c5cdb00d7ac33a01cc9dbb757bcd3f4b1e15d874
rollback delete   = 39c53a1a0450962ee254c01b7e4480a580ed1636
post-rollback tree= 3b0dc5a64d130fdf8c50a25a7428dd6608ab08d7
```

此事件是 #360「工具能力不等於執行授權」的具體證據，也是本節
伺服器端強制執行的動機。

### 強制執行狀態（2026-09-13 盤點＋調整後）

| 控制面 | 設定 |
| --- | --- |
| 舊版分支保護（`main`） | `protected: true`；必要狀態檢查 `PR Gate`（`strict`）；必要 PR 審查（0 個核准＝需 PR、免真人簽核）；`allow_force_pushes: false`；`allow_deletions: false`；**`enforce_admins: false`**（事件前現況） |
| **儲存庫規則集 `main-default-branch-gate`（id 23079243）** | `enforcement: active`；目標 `~DEFAULT_BRANCH`；規則：`pull_request`（0 個核准）、`required_status_checks`（`PR Gate`，`strict`）、`deletion`、`non_fast_forward`；**`bypass_actors: []`——含擁有者／管理員／連接器在內無任何繞過** |

* 舊版分支保護的**寫入**端點（`PATCH` 保護／`PUT enforce_admins`）
  對本儲存庫的 OAuth 權杖一律回 HTTP 404（`GET` 200），故管理員強制執行以
  **規則集**實作（GitHub 原生方案二）；舊版保護保留作非管理員的第二層。
* **負向寫入探測（2026-09-13）**：以儲存庫擁有者身分（`admin: true`）經 contents
  API 直接寫 `main` → GitHub **以 HTTP 409 拒絕**：
  `"Repository rule violations found — Changes must be made through a pull request. Required status check \"PR Gate\" is expected."`；
  `main` SHA 前後不變。正面路徑（分支 → PR → `PR Gate` → 合併）由本 Issue 自身的
  PR 交付即為即時證據。
* **緊急路徑**：不設常設繞過。如需緊急直接寫入，由人類明確授權後
  暫時調整規則集強制執行，完成後立即恢復 `active`，並留下原因／執行者／時間戳記／
  受影響參照的稽核軌跡＋事後審查。代理不得自行認定緊急。

## 可見性變更影響檢查表

將本儲存庫從公開改為私人前，必須取得人類明確授權，並記錄：

1. **分支保護／規則集**：確認目前方案支援私人儲存庫規則。若支援，應保護
   `main`、要求 pull request、要求分支為最新、將單一彙總 `PR Gate` 設為必要
   檢查，並阻止擁有者／管理員繞過，除非是人類明確授權的單次緊急處置。可見性變更後
   必須重新讀取並確認實際生效規則。
2. **Actions**：確認 Actions 仍啟用、私人儲存庫的分鐘數／儲存空間可接受，且 PR CI 與
   `main`／nightly canary 都能執行。中繼資料工作只使用自動產生的 `GITHUB_TOKEN`，
   權限限定為 `contents: read`、`issues: read`、`pull-requests: read`，不需要儲存庫
   祕密或寫入權限。來源：[在工作流程中使用 `GITHUB_TOKEN` 進行
   驗證](https://docs.github.com/en/actions/security-for-github-actions/security-guides/automatic-token-authentication)。
3. **GitHub Apps 與連接器**：公開儲存庫通常不需要私人儲存庫授權即可讀取；
   切換後，每個必要的 GitHub App、Codex／ChatGPT 連接器、CI 整合與憑證都必須
   明確授權存取此儲存庫。來源：[安裝自己的 GitHub
   App](https://docs.github.com/en/apps/using-github-apps/installing-your-own-github-app)。
4. **Fork 與公開存取**：GitHub 會將公開 fork 分離，而不是把它們一併改為私人；部分
   GitHub Free 功能也可能失效。變更前必須檢查協作者、複製憑證、Pages／
   安全功能、fork 影響與外部連結。來源：[設定儲存庫
   可見性](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/managing-repository-settings/setting-repository-visibility)。

## 合併設定覆蓋契約與合併後守衛（#357）

PR 中繼資料守衛以單一關閉參照文法掃描 **PR 標題、PR 內文與所有來源
commit 訊息**。merge／squash／rebase 生成的預設分支 commit 文字是否全部可追溯到
這三個已受守衛的輸入面，取決於儲存庫合併設定，因此該設定是治理契約的一部分，
不是隱性假設。

### 記錄的基準（2026-09-12，`gh api repos/frsvffcy/llm-wiki-km` 實測）

```text
allow_merge_commit = true          merge_commit_title   = MERGE_MESSAGE
allow_squash_merge = true          merge_commit_message = PR_TITLE
allow_rebase_merge = true          squash_merge_commit_title   = COMMIT_OR_PR_TITLE
                                   squash_merge_commit_message = COMMIT_MESSAGES
```

官方 enum 對照 `github/rest-api-description` 的 `api.github.com.json` 中
`full-repository` schema（2026-09-12）：`merge_commit_title`＝`PR_TITLE | MERGE_MESSAGE`；
`merge_commit_message`＝`PR_BODY | PR_TITLE | BLANK`；`squash_merge_commit_title`＝
`PR_TITLE | COMMIT_OR_PR_TITLE`；`squash_merge_commit_message`＝
`PR_BODY | COMMIT_MESSAGES | BLANK`。

### 覆蓋對照

| 生成機制 | 文字來源 | 受守衛的輸入面 |
| --- | --- | --- |
| 合併 commit 標題（`MERGE_MESSAGE`） | `Merge pull request #N from <branch>` | 無關鍵字常數（分支名不含 `#`，無關閉關鍵字） |
| 合併 commit 內文（`PR_TITLE`） | PR 標題 | PR 標題守衛 |
| squash 標題（`COMMIT_OR_PR_TITLE`） | 單一 commit 主旨或 PR 標題 | commit 守衛／PR 標題守衛 |
| squash 內文（`COMMIT_MESSAGES`） | 來源 commit 訊息 | commit 守衛 |
| rebase | 來源 commit 訊息 | commit 守衛 |

enum 的其他組合（`PR_BODY`／`PR_TITLE`／`BLANK`）同樣只對照到標題／內文／commit 或
無關鍵字常數，因此官方 enum 內的任何設定組合都被現有守衛覆蓋；enum 之外的值
代表守衛無法建模的新文字來源。

### 可執行強制執行

- `scripts/audit-merge-settings.mjs`：讀取即時設定，對照官方 enum 與
  `RECORDED_BASELINE`（含上表）。**可讀取時**：取得失敗、未知 enum 值或偏離基準一律
  以結束碼 1 結束（失敗即關閉、不得無聲漂移；基準更新必須經 PR 同步本文件）。於 PR CI 的
  `PR metadata` 工作與 `main` 推送守衛各執行一次。
- **已記錄的安全備援（2026-09-12 CI 實證）**：Actions `GITHUB_TOKEN` 屬細粒度
  權杖，`GET /repos` 對它回傳縮減版儲存庫物件（缺少 `allow_merge_commit` 等全部
  受治理欄位；見 `github/orgs/community` 討論 153258；Actions 工作流程無
  `administration` 範圍、GraphQL 亦無標題／訊息欄位）。此時稽核進入備援並
  以結束碼 0 結束：覆蓋正確性改由 (1)「官方 enum 逐值對照到受守衛輸入面」的結構
  覆蓋測試與 (2) `main` 推送的合併後守衛對實際合併 commit 訊息的掃描承接
  （任何設定漂移產生的文字都會流經合併 commit 訊息，關閉關鍵字仍會被
  偵測並以確定性方式重新開啟）——漂移因此仍被防禦涵蓋，只是無法在合併前警告。
  升級路徑：擁有者提供具儲存庫權限的傳統 PAT 作為
  `MERGE_SETTINGS_AUDIT_TOKEN` 祕密，即可恢復完整即時稽核，程式碼無須變更。
- `scripts/audit-merge-commit.mjs`（`.github/workflows/main-merge-guard.yml`，`main` 推送）：
  合併介面允許合併當下人為編輯 commit 訊息，合併前狀態檢查無法看見該殘留。
  守衛掃描實際合併／推送 commit 訊息（同一文法），命中關閉參照時
  以確定性方式重新開啟被自動關閉的同儲存庫 Issue 並留下稽核留言，
  讓「合併後、稽核前保持 `OPEN`」不變條件恢復，同時使該工作流程失敗以讓違規可見。
- 已知殘留：守衛以本儲存庫的關閉參照文法為權威來源；直接
  推送 `main`（治理上已禁止）與同一次推送中非 `head` 的歷史改寫不在掃描模型內，由
  交付紀律而非自動化涵蓋。

## 私人儲存庫＋邏輯式 `PR Gate` 備援

若私人儲存庫無法使用伺服器端保護，交付正確性要求仍維持不變：

```text
latest main → dedicated branch → local final verification → commit → push
→ PR targeting main → wait for all six evidence jobs and aggregate PR Gate
→ merge through the PR → verify main → verify Issue completed
```

合併者必須檢查 `gh pr checks <pr>`，並確認 `PR Metadata`、`Fast`、`Integration`、
`production ArcadeDB Graph adapter`、`Build Integrity`、`sqlite-vec Smoke` 與
`PR Gate` 都成功。本機推送前守衛可作為縱深防禦，但不能取代
PR／Actions 證據，且 Issue #234 不導入此項機制。推送、PR、檢查、合併或合併後
驗證任何一步失敗，都仍是必須如實回報的阻礙；擁有者權限與儲存庫隱私絕非
提前宣稱 `DONE` 的理由。
