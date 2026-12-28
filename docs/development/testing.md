# 開發者測試工作流程

> 狀態：`CURRENT`。本文件持有測試分層、CI 歸屬、權威測試套件對照與各能力契約的測試責任；可執行權威來源仍是目前程式碼、測試與 CI 工作流程，治理規範以 [`AGENTS.md`](../../AGENTS.md) 為準。

測試套件以 JUnit 5 標籤與 Maven profile 劃分。標籤指定在測試類別的邊界上，
因此測試不會因為類別名稱改變而默默換層。

| 層級 | 標籤 | 範圍 | 典型用途 |
| --- | --- | --- | --- |
| L1 單元／快速 | `unit` | 不啟動 Spring 應用程式上下文的純 Java 測試 | 每一次撰寫程式的迭代 |
| L2 功能／契約 | `contract` | 穩定的領域、API 形狀與搜尋行為契約 | 功能就緒的變更 |
| L3 整合 | `integration` | Spring、SQLite、Flyway、jOOQ、REST、檔案系統、交易、抽取器與 FTS 測試 | 受影響功能的驗證 |
| L4 完整迴歸 | 全部 Maven 測試（不以標籤過濾） | 完整的 Java 迴歸覆蓋，加上乾淨的 Maven 生命週期／程式碼產生 | 本機最終驗證，以及 `main`／每夜／手動的金絲雀檢查 |
| 建置完整性 | 刻意略過測試執行 | 乾淨的 Maven 生命週期、Flyway／jOOQ 程式碼產生、編譯、打包與驗證 | Pull 請求的證據 |

## 指令與預設行為

`mvn test` 刻意執行每一個測試。它仍是安全的預設，不得解讀為只跑快速層。
明確的 profile 如下：

```text
node --test src/test/js/ask-ui.test.mjs # Browser 提問 UI 契約迴歸套件
node --test src/test/js/navigation-ui.test.mjs # Browser 導覽外殼契約套件
node --test src/test/js/workspace-ui.test.mjs # Browser 工作區 UI 契約套件
node --test src/test/js/inbox-ui.test.mjs # Browser 管理文件 UI 契約套件
node --test src/test/js/graph-operations-ui.test.mjs # Browser 圖譜操作 UI 契約套件
node --test src/test/js/pr-metadata.test.mjs # PR 中繼資料防護迴歸套件
node --test src/test/js/merge-settings.test.mjs # 合併設定覆蓋契約套件
node --test src/test/js/merge-commit-guard.test.mjs # 合併後自動關閉防護套件
node --test src/test/js/language-governance.test.mjs # 語言治理 workflow 契約測試（#501）
mvn test -Pfast         # unit + contract；不含 Spring 上下文測試
mvn test -Pintegration  # 標記為 integration 的測試
mvn clean verify -Pbuild-integrity # 乾淨建置證據；刻意略過測試執行
mvn clean verify -Pfull # 全部測試，加上乾淨打包／建置完整性檢查
```

Browser UI 契約套件（提問、導覽外殼、工作區、管理文件與圖譜操作）直接以
Node.js 內建的測試執行器執行。它們不需要 npm 相依套件、前端建置、瀏覽器自動化
伺服器、服務提供者憑證或網路存取。PR 工作流程將執行環境固定為 Node.js 22 LTS，
並在 Maven 快速層之前，於 `Fast unit and contract tests` 工作中執行每一個套件。
任一套件失敗，該工作即失敗。獨立的 PR 中繼資料工作執行中繼資料防護迴歸套件
（含 #501 語言治理工作流程契約測試）、`node scripts/check-language-governance.mjs`，
並驗證即時的 Pull 請求事件。`PR Gate` 工作彙總 PR 中繼資料、快速、整合、
正式環境 ArcadeDB 圖譜轉接器、建置完整性與 sqlite-vec smoke 的結果，
除非每一個證據工作都成功，否則失敗。

`full` profile 刻意不套用任何包含或排除過濾。這保證新增的標記測試不會意外地
被移出最終關卡。`fast` 只是回饋；調查無關的建置失敗時可以略過，但在宣告功能
就緒之前，受影響的契約或整合測試必須執行。

`build-integrity` 是專用的 CI profile，不是臨時的 `-DskipTests` 呼叫。它設定
`pom.xml` 中定義的 Surefire 執行開關，因此測試仍會編譯，只是刻意略過執行。
所以 `mvn clean verify -Pbuild-integrity` 保留完整的乾淨 Maven 生命週期：
以 Flyway 為基礎的 jOOQ 產生、編譯、Spring Boot 打包與驗證。它與快速和
整合測試清單、以及本機與金絲雀的 `full` 關卡互補，而非取代它們。

`full` profile 只涵蓋 Maven。完整迴歸金絲雀執行
`mvn --batch-mode clean verify -Pfull`，加上與 PR 快速工作相同的必要確定性
Browser 契約套件，兩者都經由單一分類權威來源
`scripts/run-browser-contract-tests.sh`（Refs #561）。每一個
`src/test/js/*.test.mjs` Browser UI 套件，只要其 JavaScript 介面被觸及，
本機仍必須執行。

## MCP 任務層級評測（#583）

MCP 的協定／結構描述／REST 一致性／SDK 互通綠燈，只能證明轉接器契約；
不能直接證明使用工具的模型看得懂工具說明或能完成多工具組合。

確定性歸屬：

```text
src/test/resources/mcp-eval/task-corpus-v1.json
src/test/java/org/km/llmwiki/mcp/McpTaskEvaluationContractTest.java
src/test/java/org/km/llmwiki/mcp/McpTaskEvaluationFixtureIntegrationTest.java
```

重跑：

```bash
mvn test -Dtest=McpTaskEvaluationContractTest -Pfast
mvn test -Dtest=McpTaskEvaluationFixtureIntegrationTest -Pintegration
```

這兩個套件只驗由儲存庫持有語料、評分器負向金絲雀與真實
Spring／SQLite／FTS／MCP 執行器的 `TOOL_CONTRACT` 底層。真正的
`DISCOVERABILITY`／`COMPOSITION` 必須依
`docs/evaluations/2026-09-22-mcp-task-discoverability-evaluation.md`
執行明確選入的真實模型執行。

真實模型執行：

- 不進必要 PR CI；
- 不要求 CI 祕密；
- 不讀私人語料；
- 每次必須戳記模型／服務提供者／用戶端／協定／repo SHA／測試資料版本；
- 原始服務提供者追蹤不進 Git；
- 無穩定使用工具的用戶端證據時只能記 `CONDITIONAL GO`，不得把確定性測試
  假裝成模型可發現性 PASS。

## 依變更類型做本機驗證

本機最終關卡取決於變更是否可能影響產品、測試、建置或 CI 行為：

### 一般程式碼、測試架構與建置變更

對於正式環境程式碼、測試程式碼或測試架構、遷移／持久化、產生的來源、
Maven／打包行為或 CI 變更，PR 就緒需要兩個指令都執行：

```bash
mvn clean verify -Pfull
git diff --check
```

不得以 `-DskipTests`、`mvn compile`、`mvn clean package` 或只跑快速層的 profile
取代這個最終關卡。即使先前的撰寫回饋用了較窄的 profile，完整指令仍是乾淨的
迴歸與建置完整性檢查。

### 只改文件或只改 AGENTS 的變更

當變更只限於文件和／或 `AGENTS.md`，且不影響正式環境行為、測試行為或測試架構、
遷移／持久化、產生的來源、Maven 或打包行為、或 CI 工作流程行為時，
合理的只改文件驗證即足夠。它至少必須包含：

```bash
git diff --check
```

也要審查完整的差異，並在 PR 內文說明本機完整關卡未執行，是因為變更只改文件
且不影響上述行為。這個例外只改變本機驗證的預期：PR CI 的 `PR Gate` 工作
在合併前仍必須成功。它不得延伸到測試架構、建置、打包或 CI 行為的變更。

快速 profile 不能替代 jOOQ／Flyway 乾淨建置關卡。遷移、持久化接線、
產生的來源、打包或建置 plugin 的變更，即使撰寫迴圈只限於單元與契約測試，
仍需要完整指令。

## 有界向量可擴展性證據

對於儲存層的向量 KNN 變更，可擴展性證據必須是確定性且可檢視的。測試替身、
量測掛鉤或查詢契約斷言，必須證明應用程式端的向量解碼與權威內容重新驗證，
受設定的過量擷取與補充上限所約封裝（目前為 `min(200, 5 * requestedLimit)`，
最多五輪補充），而不是隨工作區中投影總數成長。正式環境轉接器契約也必須顯示，
距離計算、排序、`LIMIT` 與 `OFFSET` 都留在儲存／原生邊界之內，且無關的
工作區／語料／服務提供者／模型／維度／版本／新鮮度列，會在到達應用程式之前
先被過濾。

實際耗時（wall-clock）的基準測試可記錄為補充觀察，但時間門檻不能作為唯一的
驗收條件，因為執行器負載、原生擴充載入與快取狀態都會變動。當權威來源重新驗證
拒絕過期、不合格或已漂移的列時，結果數低於要求的上限是有效的；絕不得以無界的
工作區掃描、或把投影資料當作權威來源來補齊。

## 階段 3 圖譜能力邊界

階段 3 是與服務提供者無關的知識圖譜、有界圖譜檢索與 GraphRAG 能力；
它不是承諾以某個廠商作為領域權威來源。階段 3A 持有不可變的領域／投影契約。
Issue #244 新增預設安全停用的正式環境 ArcadeDB 圖譜投影轉接器，加上以 SQLite
為權威來源的生命週期／就緒狀態。Issue #252 新增獨立、與服務提供者無關的
有界遍歷讀取契約與查詢時的精確快照驗證，但仍不引入證據整合、圖譜 REST／UI、
提問模式、融合或 GraphRAG 介面。詞彙／向量檢索基準與其證據契約仍是目前啟用的
產品介面。架構與正式環境採用決策記錄在
[ADR 0007](../adr/0007-provider-neutral-knowledge-graph-and-graph-retrieval.md) 與
[ADR 0009](../adr/0009-arcadedb-production-projection-adoption.md)；有界遍歷記錄在
[ADR 0011](../adr/0011-bounded-graph-retrieval-snapshot-currentness.md)。

圖譜工作必須在每一個邊界提供證據：

- `org.km.llmwiki.graph.GraphDomainContractTest` 與
  `org.km.llmwiki.graph.GraphProjectionContractTest` 持有階段 3A 契約，涵蓋圖譜實體、
  關係、來源追溯、穩定身分、工作區範圍、有界中繼資料、確定性的重建輸入、
  投影快照與型別化失敗。`org.km.llmwiki.graph.GraphVendorNeutralContractTest`
  防護正式環境套件不引用廠商 API／查詢。Cypher、GQL、SQL-PGQ 與廠商 DTO
  留在轉接器測試中。
- `GraphProjectionLifecycleServiceTest` 持有跨資料庫排序、中斷操作的調和、
  就緒狀態降級、遺失 CAS 的重新驗證、型別化失敗對應，以及由世代持有的
  清除語意，且不使用程序本機的正確性鎖。
- `JooqGraphProjectionLifecycleRepositoryIntegrationTest` 持有 SQLite 持久的單調
  世代、並行保留、過期回呼的拒絕、服務提供者／版本漂移、
  遷移約封裝與重設完整性。SQLite 只儲存控制／就緒狀態證明，不儲存圖譜內容。
- `ArcadeDbGraphProjectionLifecycleIntegrationTest`、`ArcadeDbGraphProjectionBackendFactoryTest`
  與正式環境寫入器／重建器測試，持有真實內嵌後端的證據：暫存／發布的當機窗口、
  重新啟動、修復、清除／重建、工作區隔離、缺失／不相容的證明、確定性的
  關閉／重開，以及同路徑鎖定失敗。這些測試是整合層的證據；Linux 也將
  生命週期／工廠子集作為獨立的 PR 工作執行。
- 投影輸入維持確定性且以工作區為範圍，由預先驗證過的權威 `封存/`／`vault/`
  內容與權威中繼資料組裝；轉接器復原可以重建衍生狀態，但絕不賦予投影資料
  權威地位。
- `GraphTraversalContractTest`、`GraphTraversalServiceTest` 與
  `GraphVendorNeutralContractTest` 持有種子／深度／扇出／visited／候選項硬上限、讀／寫介面埠
  分離、證明排序、型別化失敗與 材料ized 結果驗證。`ArcadeDbGraphTraversalTest`
  持有確定性 BFS／重新啟動、cycle、每一種截斷、composite-prefix 來源／工作區隔離、
  格式錯誤／孤兒關係與 RID-independent 排序；`CanonicalGraphTraversalIntegrationTest`
  持有權威內容變更後拒絕 A 與 B 發布後拒絕較晚 A。查詢-time 快照現行性的
  共用契約由 `GraphSnapshotCurrentness` 單一來源持有（遍歷服務與證據准入
  共用），不得複製等價邏輯。
- `rag.GraphEvidenceAdmissionServiceTest`、`rag.GraphEvidenceVendorNeutralContractTest`、
  `rag.GraphEvidenceAdmissionBudgetTest` 與 `rag.GraphEvidenceAdmissionIntegrationTest` 持有圖譜
  候選項 → 權威證據准入邊界：消費窗口快照重新驗證（含
  確定性兩階段就緒狀態替身與權威內容變更／重建競態）、逐候選項
  工作區／權威來源／來源追溯／新鮮度／合格性重新驗證、已准入關係 profile
  強制執行、非證據 實體 與非引用來源權威來源語意、權威證據身分、
  硬性准入預算、確定性排序與重新啟動後相等性。
- 檢索測試證明圖譜候選項在 `EvidenceBundle` 組裝、引用來源建立與有依據回答
  驗證之前，會經過權威來源、來源追溯、新鮮度與合格性的重新驗證。准入邊界
  本身由上述圖譜證據准入套件持有；詞彙＋向量＋圖譜的融合排序與面向提問的
  編排，則由下方的階段 3D（#262）與階段 3E（#264）套件持有。
- 轉接器不可用的測試證明詞彙／向量檢索仍可使用，且操作失敗不會被回報為
  假的空圖譜結果。雲端轉接器評測也必須記錄本機優先／離線契合度、延遲、
  投影／同步複雜度、成本、IAM／安全、資料駐留／隱私、可操作性、規模、
  開發者體驗與可攜性／鎖定風險。

這些檢查依變更介面選用，且必須指派到既有的單元、契約或整合層；引入圖譜後端
不能作為繞過目前權威來源／證據套件、或僅因某廠商普遍可用就使其成為預設的理由。

## PR CI 與合併關卡

每一個 Pull 請求都執行 `.github/workflows/pr-ci.yml`，包含六個互補的證據工作
與一個彙總合併關卡。非 `main` 的堆疊 PR 必須帶有下方說明的明確中繼資料例外；
一般交付仍以 `main` 為目標：

| CI 工作 | 指令 | 用途 |
| --- | --- | --- |
| PR 中繼資料 | `sh scripts/run-browser-contract-tests.sh governance`<br>`node scripts/check-language-governance.mjs`<br>`node scripts/validate-pr-metadata.mjs`<br>`node scripts/audit-merge-settings.mjs` | 驗證 `main` 為基礎分支、明確的堆疊／非 Issue 例外，以及**PR 標題、PR 本體與每一則來源 commit 訊息**中不存在自動關閉關鍵字（`Closes/Fixes/Resolves` ＋ `#N`／`owner/repo#N`／Issue URL，含冒號／大寫變形，指向任何目標儲存庫；以單一關閉參照文法掃描；標題／commit 掃描原始文字，不享 Markdown 移除特權；commit 檢索失敗即失敗時關閉——Issue 只能在完成稽核後關閉；#349／#357）、非關閉式 Issue 參照（`Refs #N`），以及以唯讀權杖驗證同儲存庫 Issue 存在。Issue 連結（`Refs #N`／裸 `#N`）與 PR 血緣（`PR #N`／`Pull Request #N`／`/pull/N` URL）為分層契約（#411）：PR 參照不充當 Issue 連結、不觸發 Issue 存在性錯誤，`Refs #N` 指向 PR 仍失敗時關閉。標題／本體／基礎分支以當下 GitHub PR 中繼資料（即時 API）為權威來源，工作流程重跑不重用過期事件快照；目前中繼資料取回失敗即失敗時關閉。`audit-merge-settings.mjs` 以官方 enum＋已記錄基準驗證儲存庫合併／squash／rebase 設定，證明合併產生的 commit 文字皆可追溯到已受防護的標題／本體／來源 commit（#357）；Actions `GITHUB_TOKEN` 只能取得精簡的儲存庫物件（無合併設定欄位）時，進入已記錄的安全備援（結構性 enum 覆蓋測試＋合併後防護承接；見 `github-delivery-governance.md`）。`check-language-governance.mjs` 為目前 UI 與治理入口的有界回歸提醒（#501），失敗即失敗時關閉；術語唯一詳細來源仍為 `language-and-terminology.md` |
| 快速單元與契約測試 | `sh scripts/run-browser-contract-tests.sh check`<br>`sh scripts/run-browser-contract-tests.sh required`<br>`sh scripts/tests/test-browser-first-mile-smoke.sh`<br>`mvn --batch-mode test -Pfast` | 經由共用執行器的 Browser UI 契約迴歸（分類完整性防護，加上包含接線鎖定的確定性離線套件，每個檔案恰好一次）與打包關卡測試資料矩陣，再加上純 Java 與契約覆蓋的快速回饋 |
| 整合測試 | `mvn --batch-mode test -Pintegration` | Spring、SQLite、Flyway、檔案系統、REST、抽取器與 FTS 覆蓋 |
| 正式環境 ArcadeDB 圖譜轉接器 smoke | `mvn --batch-mode -Dtest=ArcadeDbGraphProjectionLifecycleIntegrationTest,ArcadeDbGraphProjectionBackendFactoryTest,CanonicalGraphIngressIntegrationTest,ArcadeDbGraphTraversalTest,CanonicalGraphTraversalIntegrationTest,GraphEvidenceAdmissionIntegrationTest,GraphProjectionOperationalApiIntegrationTest test` | Linux／Java 21 證據，涵蓋正式環境內嵌生命週期、權威內容進入／現行性、確定性有界遍歷、圖譜證據准入、操作 API 生命週期、重新啟動／復原、工作區隔離、檔案鎖定，以及確定性的資源關閉／重開契約 |
| 建置完整性 | `git diff --check`<br>`mvn --batch-mode clean verify -Pbuild-integrity` | 空白檢查，加上乾淨的 Flyway／jOOQ 來源產生、編譯、驗證與打包；Java 測試不重複執行 |
| sqlite-vec JDBC smoke | 固定版本的 Linux 封存檔下載、檢查碼與 `scripts/sqlite-vec-jdbc-smoke.sh` | Linux JDBC／原生擴充可攜性證據，失敗階段獨立區分 |
| PR 關卡 | 需要上方六個工作全部成功 | 穩定的彙總合併關卡；任一上游失敗、取消或略過即失敗 |

六個證據工作保留各自獨立的覆蓋，而 `PR Gate` 是穩定的彙總 PR 安全關卡。
它使用工作流程的 `needs` 結果，只有在 PR 中繼資料、快速、整合、
正式環境 ArcadeDB 圖譜轉接器、建置完整性與 sqlite-vec Smoke 全部回報
`success` 時才成功；上游失敗、取消或略過不能產生綠燈關卡。建置完整性工作的
`clean` 階段會在 Maven 執行 `generate-sources` 之前移除產生的建置輸出；接著 jOOQ
產生器將全部已發布的 Flyway 遷移套用到全新的暫時 SQLite 資料庫，
產生的來源會編譯進套件。Maven 相依套件快取只重用已下載的相依套件，
不取代這個乾淨建置語意。這個工作執行 `git diff --check` 並上傳套件產物，
而測試報告仍歸屬於快速與整合工作。

sqlite-vec 工作下載官方 v0.1.9 Linux x86_64 可載入封存檔，驗證其 SHA-256，
並檢查 Java 21 加上專案固定版本的 Xerial driver、擴充載入、`vec0` 與
3 維最近鄰查詢。這只是能力證據；它不啟用應用程式能力，也不建立向量持久化。
本機 macOS Apple Silicon 變體以官方 macOS aarch64 封存檔使用相同來源。平台矩陣與
確切檢查碼見 [ADR 0003](../adr/0003-vector-capability-and-sqlite-vec-feasibility.md)。

`.github/workflows/full-regression-canary.yml` 在每一次 push 到 `main` 時、
每日 Asia/Taipei 02:17，以及手動觸發時，執行 `mvn --batch-mode clean verify -Pfull`
作為 Maven 乾淨端到端證據，之後執行與 PR 快速工作相同的必要確定性 Browser
契約套件（`sh scripts/run-browser-contract-tests.sh check` 再 `required`，Refs #561）。
這讓 PR 與金絲雀共用單一分類權威來源，而不是兩份會漂移的檔案清單，同時完整的
Maven 迴歸金絲雀與 PR 的互補證據工作保留其分工，不移除完整的安全網。

在這個拆分之前，PR #216 記錄了快速 339 + 整合 249 = 完整 588 次 Java
測試執行，因此 PR 工作流程重複了 Java 迴歸清單。拆分之後，快速與整合
仍是 PR 僅有的 Java 測試層；建置完整性不執行 Java 測試。在 PR 說明中記錄
PR 工作流程的實際工作耗時與 Maven／Surefire 計數，作為前後實際耗時的證據。
這些數字是觀察值而非 SLA，因為執行器負載與相依套件快取狀態會變動。

邏輯 PR 關卡永遠需要一個以 `main` 為目標的 Pull 請求，加上成功的 PR 中繼資料、
快速、整合、正式環境 ArcadeDB 圖譜轉接器、建置完整性、sqlite-vec Smoke
與彙總 `PR Gate` 檢查。GitHub 分支保護規則或 ruleset 可以再將 `PR Gate` 設為
伺服器強制執行的必要檢查，但方案、可見性或權限可能使該強制執行不可用或
無法驗證。在這種情況下，貢獻者不得宣稱它已被強制執行，且必須在合併前明確檢視
每一個邏輯 PR 關卡檢查。不得從快速工作移除任何 Browser UI 指令，也不得減少
既有覆蓋。目前的能力證據與私人儲存庫備援見
[GitHub 交付治理](github-delivery-governance.md)。

## 標籤／profile smoke 檢查

前端指令必須回報每一個 Browser UI 契約套件通過。記錄 smoke 證據時，回報
`src/test/js/*.test.mjs` 套件的實際測試計數，而不是依賴寫死的計數。Profile
選用以執行每一個 Maven 指令並檢視 Surefire 摘要來驗證。快速執行必須回報
零個被略過的整合類別；整合執行必須執行標記為整合的類別；完整執行
必須執行 Maven 單元、契約與整合集合的聯集。變更測試標籤或 Maven
設定時，將這些檢查保留在 PR 說明中。

## 評測報告慣例

評測或儲存庫審查的報告檔名採 `<topic>-YYYYMMDD.md`。每份報告至少記錄分支、HEAD SHA、
當時 `origin/main` SHA，以及此次是唯讀審查還是實際執行測試／基準測試；同時列出
證據來源、診斷項目優先級、殘餘風險與非目標。

基準測試或指標是帶有語料、政策、版本與修訂版脈絡的版本化觀察，
不是普遍保證或固定 SLA。

### 檢索評測信任契約（#541）

可用於路線圖/預設決策的檢索基準測試，必須先證明「這次實驗有效」，再解讀
召回/MRR/精確率等品質分數。共通規則：

- **環境戳記**：至少記錄語料/測試資料身分、排序/政策版本、已啟用
  通道、適用時的圖譜投影版本 + 世代、服務提供者/模型（若不適用明記
  `N/A`）、快取/種子身分（無快取明記 `N/A`）、確定性/隨機與執行種類；
  受追蹤/報告慣例仍須依上文保留分支／HEAD／origin-main 修訂版。
- **底層存活狀態**：需要圖譜/向量/重新排序/改寫底層的基準測試，在量測前／量測中
  必須有可執行觀察證明底層真的可用。必要底層不成立時結果為
  `EVAL_REFUSED`／`UNOBSERVED`，不得輸出可被誤讀成「功能沒幫助」的決策等級標題。
- **通道歸因**：報告至少能回答功能/通道是否真的被已觸及；對會改候選集／排序的
  功能，同時記錄是否觀察到候選項/排序差異。中繼資料/診斷不因此升格為
  證據/引用來源權威來源。
- **A/A 雜訊下限**：只有服務提供者、近似索引、外部執行期、隨機排序等真的有
  可量測雜訊的評測才要求 A/A。完全確定性測試資料不為儀式強制 A/A。
- **快取/現行性**：重用昂貴快取/種子時，身分必須包含會影響底層的
  程式碼/設定/測試資料內容身分；不符失敗時關閉。無快取的測試架構明記 `N/A`。
- **證據強度**：沿 #509 使用 `MEASURED`／`DERIVED_PROXY`／`UNOBSERVED`；
  `EVAL_REFUSED / UNOBSERVED ≠ PASS ≠ NO BENEFIT`。

目前適用性：

| 評測 | 底層需求 | 歸因 / 信任規則 |
| --- | --- | --- |
| 混合確定性測試資料 | 記憶體內詞彙 + 向量測試資料；無外部服務提供者/快取 | 測試資料指紋 + 詞彙/向量已觸及；確定性，因此 A/A = N/A |
| 圖譜品質/泛化 | READY/目前圖譜投影 + 與正式環境等價詞彙/向量/圖譜執行器 | 三個模式都需即時/已觸及；報告帶投影版本/世代 + 信任評估 |
| 重新排序 | 非空已通過資格判定基準候選項窗口 + 至少一個非控制組重新排序政策 | 逐查詢 `rerankTouched` 與 `rankingChanged`；沒候選或沒執行重新排序則拒絕解讀 |
| 查詢轉換 | 與正式環境等價檢索基準 + 至少一個非控制組轉換計畫 | 逐查詢改寫觸及 / 檢索差異；全部退回 ORIGINAL 而無改寫輸入時為 UNOBSERVED |

共通可執行持有者是
`rag.EvaluationTrustContract`／`rag.EvaluationTrustContractTest`（僅供測試，不進正式環境
服務路徑）。負向金絲雀至少覆蓋：底層資源不足、存活但未觸及的通道、
過期／不符的測試資料戳記；這些案例必須讓驗證器變紅，而不是產生看似正常的分數。`target/quality-reports/` 可維持被 Git 忽略執行期
證據；若要保存受追蹤摘要，必須說明用途，且不得取代本文件的權威測試歸屬。
`.ai_llm_wiki_km/` 若為僅本機／被 Git 忽略，只能在受追蹤文件中描述其權威來源與保存
邊界，不得假裝已透過 GitHub PR 更新私人檔案。

## 權威契約測試歸屬

跨故事的不變條件由既有權威套件負責；若不變條件沒有改變，後續故事應回歸或擴充下列套件，不另建等價的整合情境：

| 不變條件 | 權威持有者 | 驗證重點 |
| --- | --- | --- |
| 工作區隔離 | `workspace.WorkspaceApiIntegrationTest`、`workspace.WorkspaceOpenIntegrationTest` | 目前工作區、目錄邊界、可修復目錄與既有資料保留 |
| FTS 服務新鮮度 / 投影版本 | `search.FtsSearchIndexRepositoryIntegrationTest`、`search.SourceChunkIndexingServiceIntegrationTest`、`search.SearchApiIntegrationTest` | 權威雜湊／修訂版／合格性、工作區範圍、來源追溯與投影版本 |
| 保留結構的抽取與分段政策版本 | `source.FlatTextStructureSegmenterTest`、`source.SourceChunkerTest`、`source.HeadingAnchoredChunkingPolicyTest`、`source.TableAwareChunkingPolicyTest`、`source.ChunkingPolicyRegistryTest`、`source.ParsedDocumentTest`、`source.SourceChunkIntegrationTest`、`source.TikaDocumentParserIntegrationTest`、`source.TableStructureExtractionIntegrationTest` | 由應用程式持有區塊序號／來源追溯、v1 位元組等價、政策版本蓋章與過期版本掛鉤、抽取器/分段分離 |
| 向量嵌入投影生命週期 / 就緒狀態 | `search.embedding.EmbeddingProjectionServiceTest`、`search.embedding.EmbeddingProjectionRepositoryIntegrationTest`、`search.embedding.EmbeddingProjectionReadinessRepositoryIntegrationTest` | 權威來源衍生投影、工作區隔離、新鮮度、部分/就緒/過期/失敗狀態與中斷復原 |
| 圖譜投影生命週期 / 就緒狀態 | `graph.GraphProjectionLifecycleServiceTest`、`persistence.graph.JooqGraphProjectionLifecycleRepositoryIntegrationTest`、`persistence.graph.arcadedb.ArcadeDbGraphProjectionLifecycleIntegrationTest`、`persistence.graph.arcadedb.ArcadeDbGraphProjectionBackendFactoryTest` | SQLite-權威世代/就緒狀態、當機排序/調和、修復/清除、工作區隔離、證明不符、檔案鎖定與確定性資源生命週期 |
| 檢索失敗語意 | `rag.RetrievalServiceIntegrationTest`、`rag.RetrievalServiceTest` | 權威來源漂移、工作區範圍與失敗時關閉證據組裝 |
| FTS 重建 / 健康狀態 / 重新啟動復原 | `search.FtsRebuildHealthIntegrationTest` | 重建、缺失/過期/孤兒、部分失敗、已排入佇列/執行中復原與健康狀態 |
| CJK 搜尋品質 | `search.CjkFtsSearchQualitySpikeTest`、`search.CjkBigramProjectorTest` | CJK 短詞／bigram、技術 token、字面查詢與可重現召回/精確率證據 |

## 工作區版面驗證／明確修復測試責任（#284）

`workspace.WorkspaceLayoutValidatorTest` 負責驗證版面驗證器的副作用邊界：
`validate(Path)` 只能讀取根目錄與七個可重建子目錄；缺少目錄、普通檔案、
根目錄不存在與檔案系統不可用都必須以確定性、經 `DiagnosticRedaction` 處理的
問題回報，且 `repairedDirectories` 必須保持空白。只有明確呼叫 `repair(Path)` 才可建立缺少的
子目錄；根目錄本身不由修復建立。

`workspace.WorkspaceOpenIntegrationTest` 持有應用程式/API 契約：工作區建立仍
建立完整版面；啟動、`GET /api/v1/workspaces/current` 與 `PUT /api/v1/workspaces/current`
只做唯讀驗證，不因重複讀取或開啟而改變檔案系統；`POST
/api/v1/workspaces/current/repair` 與已登錄工作區 ID 修復才是變更，且不得
接受任意根目錄路徑、不得改動 `封存/`／`vault/` 權威內容，也不得破壞
單一目前工作區不變條件。控制器只轉送工作區權威來源，修復政策由
`WorkspaceService`／`WorkspaceLayoutValidator` 持有。

重跑命令：

```bash
mvn test -Dtest=WorkspaceLayoutValidatorTest -Pfast
mvn test -Dtest=WorkspaceOpenIntegrationTest -Pintegration
```

### Sprint 6 提問／回答權威歸屬

Sprint 6 的提問/回答是無狀態、ephemeral 回應介面；以下套件負責其跨故事
不變條件。這些測試只驗證有依據回應、引用來源、服務提供者傳輸、編排
與 presentation 契約，不代表回答已進入持久知識變更流程；任何 Save 回答至
知識能力仍須回到提案 → 草稿 → 人類審查 → 發布。

| 不變條件 | 權威持有者 | 驗證重點 |
| --- | --- | --- |
| 有依據提示詞 / 回應契約 | `ai.answer.GroundedAnswerPromptContractTest`、`ai.answer.GroundedAnswerResponseContractTest` | `grounded-answer@v5` 提示詞/結構描述、未知欄位拒絕、escaped/untrusted 證據邊界、有依據回答與引用來源驗證 |
| 證據-to-上下文 / 引用來源身分 | `ai.answer.AnswerContextAssemblerTest` | 有界上下文、證據身分、引用來源對應與證據排序 |
| 服務提供者傳輸 / 失敗分類法 | `ai.provider.ProviderEndpointSecurityPolicyTest`、`ai.answer.provider.openai.OpenAiCompatibleAnswerClientTest`、`ai.answer.provider.openai.OpenAiCompatibleAnswerClientHttpIntegrationTest`、`ai.answer.AnswerFailureTest` | 共用端點安全政策、請求傳輸、回應對應、逾時/HTTP/抽取失敗與型別化失敗語意 |
| 提問編排 / 不足證據 / 服務提供者失敗對應 | `ai.ask.AskServiceTest` | 檢索-to-回答編排、不足證據、服務提供者失敗與無狀態結果對應 |
| 提問 REST 請求 / 回應 / 錯誤契約 | `ai.ask.AskApiContractTest`、`ai.ask.AskApiIntegrationTest` | 請求驗證、`ApiResponse` 形狀、錯誤對應、HTTP 邊界與服務提供者停用行為 |
| Browser 提問 UI 呈現 / 無狀態 / 安全行為 | `src/test/js/ask-ui.test.mjs` | 引用來源呈現、independent submissions、安全錯誤顯示，以及 browser 不接觸服務提供者憑證或本機 files |
| Browser 圖譜投影操作 UI 轉接器 / 安全行為 | `src/test/js/graph-operations-ui.test.mjs` | 就緒狀態呈現、明確重建/修復、型別化操作 errors、重複提交保護、未知-on-就緒狀態失敗，以及 browser 不接觸圖譜後端內部細節或破壞性控制項 |

### 圖譜輔助提問產品化測試責任（#265）

REST 與 Browser 為僅轉接器：模式選取/驗證、DTO 對應、HTTP 錯誤對應、
安全診斷 presentation 與回答/引用來源呈現；控制器/UI 不得重新實作種子
選取、遍歷、權威來源重新驗證、融合/排序、現行性、去重或引用來源
身分。此不變條件由 `ai.ask.AskApiContractTest.controllerOwnsNoRetrievalFusionOrGraphPolicy`
（控制器 declared 欄位不得引用圖譜/融合型別）與 `src/test/js/ask-ui.test.mjs` 的
static-來源防護（不得出現廠商/內部 identifiers、不得呼叫提問以外的 `/api/v1` 端點）
共同鎖住。

`HYBRID_GRAPH` 的公開介面覆蓋：`AskApiContractTest` 驗證七個公開模式走同一 JSON
邊界、omitted 模式無預設注入、未知模式拒絕；`AskApiIntegrationTest` 驗證
`HYBRID_GRAPH` 200/ANSWERED、圖譜已降級但詞彙/向量基準足夠時仍為
`ANSWERED` + 有效引用來源（降級僅為型別化中繼資料，不得偽裝成整體失敗）、
內部細節不外洩。`ask-ui.test.mjs` 驗證模式選取器新增式（`HYBRID_FTS` 仍為
第一個選項且語意不變、標籤為圖譜增強且不含後端實作詞）、submit 傳送所選模式、
圖譜已降級/不可用呈現為安全通知而非失敗/不足 masquerade、
browser 依伺服器順序渲染引用來源不重排。

### Sprint 7 向量嵌入權威歸屬

向量嵌入是獨立於回答的與服務提供者無關邊界。`ai.embedding.EmbeddingContractTest`、
`ai.embedding.EmbeddingFailureTest` 與
`ai.embedding.provider.openai.OpenAiCompatibleEmbeddingClientTest` 負責輸入身分、有界
單一/批次 契約、finite/維度/cardinality/順序驗證、權威中繼資料、
用量與型別化失敗分類法。`ProviderEndpointSecurityPolicyTest` 與兩個服務提供者轉接器
共同驗證 HTTPS、loopback HTTP、遠端 HTTP 明確明確選入與失敗時關閉行為。
`OpenAiCompatibleEmbeddingClientHttpIntegrationTest` 使用
localhost 確定性測試資料驗證 `/embeddings` 傳輸與憑證邊界；不使用真實
服務提供者/網路/金鑰。

`EmbeddingRequest`/`EmbeddingResult` 的身分、向量維度、值、服務提供者/模型
中繼資料與選用用量僅供與服務提供者無關向量候選項邊界使用；不得依賴
OpenAI-compatible JSON、傳輸或憑證。向量嵌入契約不把原始 vectors 變成
提問、REST 或 Browser 公開資料。

### Sprint 7 提問語意／混合權威歸屬

提問沿用 `RetrievalRequest`、`RetrievalStrategy`、`RetrievalDiagnostics` 與既有
權威來源重新驗證 → `EvidenceBundle` → `AnswerContextAssembler` → `grounded-answer@v5`
流程。`WIKI_ONLY`、`SOURCE_ONLY`、`HYBRID_FTS` 維持原語意；新增 `SEMANTIC_WIKI`、
`SEMANTIC_SOURCE`、`HYBRID_VECTOR` 只透過既有 `retrievalMode` enum 擴充請求形狀。
`HYBRID_VECTOR` 的詞彙備援以安全檢索中繼資料標示已降級；語意向量
不可用回傳 `RETRIEVAL_VECTOR_UNAVAILABLE`/503，與 `INSUFFICIENT_EVIDENCE`/200 分離。
REST/Browser 僅顯示策略與 signal 狀態，不顯示原始分數、向量嵌入、native 路徑或
服務提供者憑證。Browser 契約套件持續驗證選取器、引用來源、型別化錯誤、已降級
通知、重複提交與無狀態/安全 DOM 不變條件；PR 與 smoke 證據必須回報當次實際
執行的測試數，不得維護固定數字。

### Sprint 7 向量嵌入投影生命週期／就緒狀態歸屬

`search.embedding.EmbeddingProjectionServiceTest` 驗證從權威 Wiki／來源內容
建立投影、內容變更新鮮度與服務提供者失敗；
`search.embedding.EmbeddingProjectionRepositoryIntegrationTest` 驗證投影持久化、
工作區隔離、失敗列與結構描述邊界；
`search.embedding.EmbeddingProjectionReadinessRepositoryIntegrationTest` 驗證
`QUEUED` → `REBUILDING` → `PARTIAL`／`READY`、`STALE` 與 linked 中斷復原。
`EmbeddingProjectionJobService` 的非同步排入佇列/重建入口與
`EmbeddingProjectionStartupReconciler` 的啟動復原是這些就緒狀態不變條件的正式環境
接線；若修改其編排，必須補充或更新受影響的整合/契約證據，不得
以服務/儲存庫單元覆蓋推定 REST 或啟動行為已被覆蓋。

Issue #214 的感知世代的生命週期證據由 V25--V27 提供：V25 的
`embedding_projection_operation` 是每個工作區/語料/處理工作的不可變
世代帳本；V26 持久化 `target_generation`、`applied_generation` 與
`projection_snapshot_token`；V27 將每個投影列綁定至 `projection_generation`。
`READY` 必須同時滿足目標操作已完成、有效 generations 沒有已排入佇列/執行中/
最新失敗、`applied_generation == target_generation`、權威來源與投影穩定-ID
集合相等、內容雜湊相等、所有列都是合法同一投影身分，且快照 token
存在。這些條件是已持久化證明，不以目前執行器的單執行緒順序作正確性前提。

測試必須覆蓋：同語料連續兩個已排入佇列 incrementals 完成後回到 `READY`；較舊完成
在較新世代待處理時不得恢復 `READY`；較舊失敗不得覆寫較新完整證明，而
最新有效失敗必須失敗時關閉；完整→增量與增量→完整 overlap；
服務提供者/模型/維度/投影版本漂移與混合中繼資料（不依賴列排序）；
舊版世代-zero 列不得成為新證明；empty-語料完整重建可確定性
`READY`；工作區隔離；以及重新啟動時多個已排入佇列/執行中 generations 的
`EmbeddingProjectionStartupReconciler` 復原。完整操作在已持久化世代邊界
上 supersede earlier 操作，later incrementals 再以目前權威來源/投影證明
驗證；因此完成/失敗競態的結果由世代/操作狀態決定，不由 thread 時間
決定。`target_generation` 與 `projection_snapshot_token` 也必須穩定地保留給 #215 的查詢
快照/重新驗證邊界；#215 的 TOCTOU 契約不在本 Issue 實作。

Issue #210 的生命週期證據必須明確覆蓋以下 transition：prior `READY` 在 Wiki
增量成功、來源 add/update 成功，以及孤兒/已被取代/不合格清理成功後
仍為 `READY`；prior `PARTIAL`、`FAILED`、`STALE` 或 `NOT_BUILT` 不得因單筆增量
成功提升為 `READY`；服務提供者/權威來源失敗必須保持失敗時關閉；權威內容變更
commit 後若交易建立、durable 排入佇列或派送失敗，就緒狀態必須留下
`STALE`/修復-needed 已持久化狀態。`incremental_prior_ready` 只保留作為舊版結構描述／
相容欄位，不能作為完成權威來源或由就緒狀態 API 暴露成服務就緒；世代
帳本與集合-based 證明才是目前不變條件。

增量操作計數器的測試要區分 `attempted`、`fresh/success`、`failed`、`removed`
與 `skipped`。正常清理不得增加 `failedCount`，且完成時必須驗證 `failedCount <=
expectedCount`、`processedCount == totalCount`；既有處理工作 API 沒有另行公開
`removedCount`，因此清理以相容的 `skippedCount` 表達。工作查詢的
`PARTIAL_FAILURE` 只可由真正失敗項目觸發。語意僅在就緒狀態非 `READY` 時必須
失敗時關閉；`HYBRID_VECTOR` 只能沿用既有已降級詞彙備援，不能把 scheduling
失敗顯示成 READY + zero-match。#211 的不可變工作語料中繼資料不屬於本組測試與修正
範圍。

這些套件是歸屬 map，不表示每個故事都要重跑全部套件；依 changed 介面執行 affected 持有者，PR 就緒再由完整關卡做完整迴歸。

### Issue #211 處理工作中繼資料與就緒狀態分離

`processing_job.operation_metadata_json` 是通用、可為空的不可變操作歷史
欄位。`EMBEDDING_REBUILD` 建立時由向量嵌入-owned 編解碼器寫入有界權威
`embedding-rebuild-operation-v1` JSON，只允許 `schema` 與 `corpus`（`WIKI`、`SOURCE`、`ALL`）。
工作查詢只從這份建立時中繼資料讀取語料；不得使用
`embedding_projection_readiness.processing_job_id` 反推歷史操作範圍。

就緒狀態仍是每個工作區/語料的目前服務狀態與目前 linked 工作，不是
歷史表。後續重建或增量工作改變目前 link 時，舊工作回應必須維持原本
的中繼資料。既有舊版工作沒有中繼資料，或中繼資料缺欄位、格式錯誤、超過上限、含
未知欄位或不在允許清單的值時，測試應驗證確定性未知語意：API 省略
`corpus`（領域值為 `null`），且絕不從就緒狀態猜測。

此範圍的 affected 證據至少包括 `EmbeddingProjectionJobQueryIntegrationTest` 的歷史
immutability、ALL/WIKI/SOURCE、工作區隔離、unrelated 工作、舊版中繼資料與
失敗 sanitization 案例，以及 `EmbeddingProjectionJobServiceTest` 的建立時中繼資料
斷言、`EmbeddingRebuildOperationMetadataCodecTest` 的有界/允許清單驗證。

## 自動化層級與清理防護

`testsupport.TestTierCoverageGuard` 掃描已編譯的 `target/test-classes`，以 JUnit `@Testable` 與可執行方法判定測試，不依賴檔名 正規表示式。它解析直接、組合式、繼承的 及 外層類別註解，因此 `@SpringIntegrationTest`、巢狀 測試與共用基礎類別都會取得正確層；抽象、介面、註解、enum 與非可執行 支援類別會排除。每個可執行測試類別必須有 `unit`、`contract` 或 `integration` 至少一層；完整僅例外必須同時加入明確允許清單、理由與本文件說明，目前允許清單為空。

`testsupport.DatabaseCleanupPolicy` 在每次共用 SQLite 重設前查詢 `sqlite_master`，對照應用程式結構描述與寫死的 清理順序。新應用程式／FTS 表格未納入清理時會快速失敗；`flyway_schema_history`、`sqlite_sequence`、FTS shadow tables，以及遷移-owned 不可變 `search_index_contract` 會明確保留，不以刪除中繼資料或破壞 FTS 隔離來通過檢查。測試專用結構描述探針必須在自身 `@AfterEach` 清除。

層清單的驗收條件是：unclassified 可執行測試 = 0；`fast` + `integration` 應覆蓋完整清單，若日後存在完整僅測試，必須有上述明確 documented 允許清單。PR 本體應記錄各層與完整的實際測試計數，以及 smoke 指令的結果。

## 權威圖譜進入測試責任（#246）

`persistence.graph.CanonicalGraphIngressIntegrationTest` 持有正式環境組裝器/現行性的權威對應、來源片段 重新抽取 身分、新鮮度、讀取時失效、重新啟動、工作區隔離、發布帳本與 SQLite 寫入者保留、過期/較新 操作競態、預算及不可用路徑。使用既有 隔離 整合上下文與真實 ArcadeDB，納入整合/完整及正式環境 smoke。底層生命週期/CAS/廠商-中立 不變條件繼續由既有套件持有，不重複建立等價測試。

`testsupport.AssumedCurrentGraphFixture` 僅供合成輸入的低層生命週期/後端測試顯式假設權威現行性；正式環境整合使用實際 `SqliteGraphCanonicalCurrentness`，不得以測試資料證明正式環境 READY。

## 有界圖譜檢索測試責任（#252）

`graph.GraphTraversalContractTest` 驗證查詢/界限/候選項契約與硬性最大值；`graph.GraphTraversalServiceTest` 驗證生命週期 → 後端證明 → 遍歷 → 後端證明 → 最終生命週期/權威檢查的排序、型別化漂移與失敗時關閉結果驗證。`persistence.graph.arcadedb.ArcadeDbGraphTraversalTest` 使用真實正式環境轉接器驗證確定性有向 BFS、重新啟動、循環、所有硬性停止診斷、複合索引前綴、工作區、列證明及孤兒／端點損壞。`persistence.graph.CanonicalGraphTraversalIntegrationTest` 使用隔離 SQLite、正式環境權威組裝器/生命週期與真實 ArcadeDB 重現權威內容變更 A 及較晚回呼 A/B 競態。

這些測試不證明 `EvidenceBundle`、提問、REST/UI、融合或 GraphRAG；圖譜候選項尚未取得引用來源權威來源。L5 挑戰必須另行檢查過期拓撲、SQLite/後端世代不符、指紋/版本/工作區漂移、RID/廠商排序洩漏 與極端界限，並在 PR 記錄 審查者獨立性限制。

## 圖譜證據准入測試責任（#260）

`rag.GraphEvidenceAdmissionServiceTest` 以確定性兩階段就緒狀態替身（非 睡眠／重試）驗證 消費窗口 TOCTOU：遍歷回傳後權威/投影漂移於准入前失敗時關閉、權威來源讀取期間漂移於最終檢查丟棄整批、停用/未就緒/後端不可用維持型別化失敗、逐候選項工作區/權威來源/來源追溯/新鮮度/合格性漂移以型別化拒絕拒絕、`MENTIONS`/`RELATED_TO` 路徑不得成為證據路徑、非證據 實體 與 SOURCE_DOCUMENT 非引用來源權威來源語意、重複身分 去重、硬性准入預算、depth-衍生確定性分數與權威來源讀取失敗不得偽裝成不足證據。

`rag.GraphEvidenceVendorNeutralContractTest` 持有准入正式環境 sources 的廠商-中立 掃描、與服務提供者無關契約介面（記錄 components/套件）、權威 `WIKI:`/`SOURCE_CHUNK:` 證據身分契約與有界拒絕診斷。`rag.GraphEvidenceAdmissionBudgetTest` 持有硬性預算界限。

`rag.GraphEvidenceAdmissionIntegrationTest` 使用隔離 SQLite、正式環境權威組裝器/生命週期與真實 ArcadeDB 驗證正式環境遍歷 → 准入 → 權威證據：wiki/來源片段權威身分、權威內容變更競態、投影重建競態、後端重新啟動後准入相等性，以及圖譜停用時型別化 `CAPABILITY_DISABLED` 且詞彙基準（`RetrievalService`）完全不受影響。納入整合/完整與正式環境 ArcadeDB 圖譜轉接器 smoke 工作。

准入產出的是 re已驗證 權威 `EvidenceItem`，不等於融合/提問/REST 接入；詞彙 + 向量 + 圖譜融合排序與已降級模態契約屬後續階段 3D 故事。

## 模態融合與發布現行性測試責任（#262）

`rag.ModalityRankFusionTest` 持有身分級 reciprocal 排名融合的數學：逐通道 以一為起點 排名、跨通道累加、平手裁決身分、通道完成順序無關性、逐通道重複不得放大排名、原始分數完全不在契約內。

`rag.FusedEvidenceServiceTest` 以確定性兩階段替身與真實 `GraphTraversalService`（模擬介面埠）驗證三模融合：原始分數 尺度 不主導融合後順序、跨模態 命中 折疊為單一權威身分、終端投影漂移丟棄僅圖譜證據且保留詞彙基準、終端權威修訂版/合格性漂移丟棄過期證據、終端拒絕不補位、圖譜停用/過期/基礎設施失敗的型別化降級、向量不可用保留詞彙、詞彙基礎設施失敗型別化（非不足證據）、跨工作區候選項於通道重新驗證被拒、重複 命中 不得繞過 全域 預算、遍歷查詢的關係 詞彙表 僅限已准入 profile（`MENTIONS`/`RELATED_TO` 不得進入）、重複呼叫確定性。

`rag.FusedEvidenceIntegrationTest` 使用隔離 SQLite、真實 FTS 服務、正式環境權威組裝器/生命週期與真實 ArcadeDB：三模端到端融合（詞彙發現的 種子 + 圖譜發現的 非種子目標）、權威內容變更以呼叫計數屏障發生在通道重新驗證與終端發布之間並由終端防護拒絕、投影重建後融合僅以世代 B 提供服務且過期詞彙候選項被重新驗證拒絕、圖譜 excluded/停用時型別化 DISABLED 且詞彙基準完整。納入整合/完整。

融合輸出 `FusedEvidenceResult`（re已驗證、去重ed、預算有界、終端-受防護的 項目，並攜帶逐項目模態來源追溯與已准入圖譜快照作為交接診斷），本身不接提問/REST；圖譜有依據提問介面由 #264 的融合後檢索編排接續。

## 圖譜輔助提問編排與最後一哩交接現行性測試責任（#264）

`rag.FusedRetrievalOrchestratorTest` 持有 `HYBRID_GRAPH` 面向提問的 編排的單元契約：`FusedEvidenceResult` → `EvidenceBundle` 保留權威身分/順序/模式/預算、最後一哩權威修訂版與來源合格性漂移於交接被丟棄且 fuse 只呼叫一次（無默默回填）、最後一哩投影漂移丟棄僅圖譜證據且跨模態證據保留獨立詞彙證明鏈、圖譜降級不得拖垮詞彙基準、交接基礎設施失敗為型別化 `RetrievalUnavailableException`（非不足證據）、跨工作區身分於交接被拒、交接丟棄後預算/計數反映 survivors 且選取截斷保留、重複呼叫確定性、圖譜未參與時不進行投影檢查、`FusedModalityDiagnostics` → `RetrievalDiagnostics` 的型別化降級對應（已降級 ≠ 正常 zero 結果）。

`rag.RetrievalServiceTest` 補上 `FUSED` 策略分派（delegate 至 orchestrator、不得直接觸碰通道）、未接線時失敗時關閉，以及明確契約：`HYBRID_GRAPH` 為新增式模式，既有六個模式的語料/策略語意完全不變。`ai.ask.AskServiceTest` 驗證 FUSED 檢索失敗保留型別化失敗與融合後診斷；`AskApiContractTest`/`AskApiIntegrationTest` 驗證 `HYBRID_GRAPH` 於 API 邊界被接受、圖譜 signal 中繼資料可達 Browser 且不含內部細節。

`rag.FusedRetrievalOrchestrationIntegrationTest` 使用隔離 SQLite、真實 FTS、正式環境權威組裝器/生命週期與真實 ArcadeDB：三模端到端封裝（詞彙種子 + 圖譜發現的 目標、確定性重複）、權威內容變更以探針 + 呼叫計數屏障精確發生在提問交接重新驗證並被丟棄（融合終端防護仍見目前狀態）、投影漂移以就緒狀態 reader 屏障在交接觸發重建至世代 B，僅圖譜證據被拒而詞彙基準存活；共用上下文的停用投影經共用 orchestrator 仍服務詞彙基準。納入整合/完整。

圖譜有依據提問仍為無狀態/唯讀；`FusedRetrievalOrchestrator` 不寫入 `vault/`/`封存/`，圖譜證據僅能經 STORY-807 准入進入封裝，`MENTIONS`/`RELATED_TO` 無法繞過關係 profile。REST productization、Browser 模式選取器、圖譜 REST/UI 依後續故事另行建立。

## 圖譜檢索失敗正規化測試責任（#268）

`rag.GraphRetrievalFailurePolicyTest` 持有選用圖譜邊界共用的失敗正規化契約：已辨識操作失敗（`GraphProjectionFailureType` 操作家族與 控制層 `DataAccessException`）→ 型別化 `DEGRADE`（DISABLED/NOT_READY/DEGRADED/UNAVAILABLE + 有界廠商-free 細節）；完整性/正確性違規（`PROJECTION_CORRUPT`/`INVALID_PROJECTION_INPUT`/`INVALID_PROVENANCE`/`CROSS_WORKSPACE`/`INVALID_TRAVERSAL_BOUNDS`/`LOCAL_VALIDATION`）→ `FAIL_CLOSED`，以 `RetrievalUnavailableException(Dependency.GRAPH)` 型別化失敗，不得偽裝成選用模態降級；未辨識執行期故障 → `PROPAGATE`（不得 blanket 吞成降級）。

`rag.FusedEvidenceServiceTest` 以確定性故障注入驗證 初始 就緒狀態、遍歷 預先檢查、後端開啟/讀取/遍歷、終端發布防護各邊界：控制層/後端基礎設施故障 → 圖譜模態型別化 UNAVAILABLE/DEGRADED 且詞彙/向量基準完整；終端基礎設施故障丟棄僅圖譜證據（`詞彙inalRejectedCount` 計入、無默默回填）、跨模態/詞彙證據保留獨立證明鏈；損壞證明與跨工作區 → 型別化 `GRAPH` 失敗時關閉；未預期 執行期缺陷原樣傳播。此套件同時鎖住後端不變條件-破壞 結果（如 visitedNodeCount < 種子）不得被吞成降級。

`rag.FusedRetrievalOrchestratorTest` 覆蓋提問交接邊界的同一政策：交接就緒狀態基礎設施故障 → 僅圖譜失敗時關閉、跨模態保留、基準繼續、`graphUnavailable` 型別化診斷、fuse 只呼叫一次；損壞證明 → 型別化 `GRAPH` 失敗時關閉；未預期 執行期缺陷傳播。`ai.ask.AskServiceTest`/`AskApiIntegrationTest` 驗證型別化 `GRAPH` 失敗映射為 `RETRIEVAL_UNAVAILABLE`（非 `INSUFFICIENT_EVIDENCE`）、圖譜不可用/降級 + 足夠基準仍 `ANSWERED` + 有效引用來源、內部細節不外洩 REST/Browser。既有七個公開模式語意不變（`HYBRID_FTS`/`HYBRID_VECTOR` 未被改義）。

## 圖譜投影操作 API 測試責任（#271）

`graph.GraphProjectionStatusResponseTest` 持有安全公開狀態投影的契約：記錄結構不得含指紋/token/持有者/路徑欄位、就緒/BUILDING（含操作種類）/STALE/REPAIR_REQUIRED/後端失敗/損壞的狀態、世代、失敗程式碼、可重試 與修復建議推導，且字串值不得攜帶 十六進位 指紋、快照 token 或持有者 材料。

`graph.GraphProjectionApiIntegrationTest` 持有操作 REST 契約：就緒狀態為純狀態查詢（DISABLED 亦回 200）、重建/修復成功回 READY DTO、停用/not-configured 操作拒絕為 409 型別化（非假成功）、已被取代 → 409、後端已鎖定/檔案系統 → 503、損壞 → 500（不得偽裝成不可用）、無目前工作區 → 404、控制器以目前工作區為目標、控制器 declared 欄位不得引用後端/持久化型別。

`persistence.graph.GraphProjectionOperationalApiIntegrationTest` 使用隔離 SQLite 與真實 ArcadeDB：重建 → READY（DTO 不含權威指紋/vault 路徑）→ 權威刪除 → STALE + 修復建議 → 修復 → READY 世代單調；較晚重建完成經操作介面埠仍被生命週期 CAS 拒絕且最終 READY 為較新世代；併發重建一律型別化（不得無型別故障）且事後循序重建收斂 READY；預置作用中操作呈現 BUILDING/操作種類而非 READY；HYBRID_GRAPH檢索在 NOT_READY下僅型別化降級、世代不變（提問不得自動重建）。此套件納入 PR CI 的正式環境 ArcadeDB smoke 清單。

## Browser 圖譜投影操作 UI 測試責任（#277）

`src/test/js/graph-operations-ui.test.mjs` 持有 Browser 圖譜投影操作的轉接器與安全契約：就緒狀態生命週期標籤、投影版本／世代／操作／失敗的安全 DTO 呈現、明確 `Rebuild`／`Repair` POST、操作後就緒狀態重新整理、待處理重複提交鎖定、409／503／500 型別化錯誤、格式錯誤／網路回應的 `UNKNOWN` 備援，以及不提供破壞性控制項、不接觸圖譜後端內部細節、路徑、RID、token 或原始例外。Browser 不持有圖譜生命週期/現行性政策；REST 狀態、失敗分類法與 SQLite-權威正確性仍由 #271 的 Java 契約/整合套件負責。

重跑命令：

```bash
node --test src/test/js/graph-operations-ui.test.mjs
```

## 圖譜輔助檢索品質關卡測試責任（#272）

`rag.GraphRetrievalQualityGateTest`（整合層）持有確定性離線圖譜輔助檢索品質關卡：以版本化黃金語料（`rag.GraphRetrievalGoldenCorpus`，`graph-retrieval-golden-v1`）驅動與正式環境等價的應用程式契約處理流程——真實 SQLite FTS、真實 `VectorCandidateSearchService`（就緒狀態快照 + 權威來源重新驗證 + 身分平手裁決）、真實 ArcadeDB 投影生命週期/遍歷/准入、真實 `FusedEvidenceService`/`FusedRetrievalOrchestrator`——在 `HYBRID_FTS`/`HYBRID_VECTOR`/`HYBRID_GRAPH` 三種模式下計算身分層級召回@k=8、MRR、雜訊、圖譜新增發現，寫出 `target/quality-reports/graph-retrieval-quality.json` 與 `.md` 報告。

兩個確定性測試資料邊界必須區分清楚：`rag.DeterministicConceptEmbeddingClient` 取代外部向量嵌入服務提供者（12 維概念向量、無網路、無 睡眠；`EmbeddingClient` 是既有可替換服務提供者契約）；`rag.DeterministicVectorSimilaritySearch` 取代 SQLite + sqlite-vec KNN 儲存 轉接器（實作同一有界 KNN 契約：新鮮度/中繼資料過濾、餘弦 正規化到 [0,1]、相同 `distance ASC, evidence_kind ASC, stable_id ASC` 決定性排序，於記憶體對已持久化 `embedding_projection` 列計算）。正式環境 SQLite/sqlite-vec 轉接器的正確性仍由其專屬契約測試與 CI sqlite-vec smoke 持有；本套件不取代兩者的既有證據，也不因測試資料而繞過任何權威來源/現行性邊界。

硬性關卡（任何一項違反即失敗）：安全違規恆為空（過期雜湊、外部工作區、`MENTIONS`-僅三類負向樣本在任何模式都不得被檢索）；基準模式的僅圖譜找到恆為 0；`HYBRID_GRAPH` 必須找回僅圖譜相關目標（圖譜新增增益不是測試資料產物）；重建前 `HYBRID_GRAPH` 對 NOT_READY投影必須型別化降級且保留詞彙+向量基準（`degradedBaselineRetained`）。指標下限為量測基準減餘裕（下限是下限不是固定，低於下限的下降才視為迴歸）：STORY-812 初版量測HYBRID_FTS 0.444/0.667、HYBRID_VECTOR 0.889/1.000、HYBRID_GRAPH 1.000/0.833，並經 STORY-813 排序校準後HYBRID_GRAPH量測值為 1.000/1.000、下限更新為 0.40/0.60、0.80/0.90、0.95/0.90；更新語料或排序後必須同步檢查基準記錄。此套件的報告是文字資產、不進 Git；重跑命令：`mvn test -Dtest=GraphRetrievalQualityGateTest -Pintegration`。

## 融合排序校準測試責任（#276）

`rag.GraphFusionRankingCalibrationTest`（整合層）持有由應用程式持有融合排序政策的離線校準與選取迴歸契約：以 `fusion-rrf-v1`（k=60 均勻，STORY-812 基準）為對照，對有界確定性候選項 政策（不同 k、有界模態 加權）在黃金語料（`graph-retrieval-golden-v1`，獨立工作區）與保留集語料（`graph-retrieval-holdout-v1`，另一獨立工作區）上計算身分層級召回@8/MRR/圖譜新增，寫出 `target/quality-reports/fusion-ranking-calibration.json` 與 `.md`。保留集語料刻意重現黃金 Q2 的平手裁決缺陷機制（僅圖譜雜訊身分在字序上排在相關向量 命中 之前），使選取必須在全新資料上成立；保留集並攜帶自有過期雜湊負向樣本（`holdout-stale-db`，於保留集工作區內被任何模式檢索即安全違規）與外部工作區負向樣本，安全檢查不是空集合。

選定政策為 `fusion-rrf-v2-graph-damped`（k=60 不變；GRAPH 通道貢獻 乘上有界 0.75 權重）。量測：黃金HYBRID_GRAPH MRR 0.8333→1.0000、保留集 0.8333→1.0000（合併 0.8333→1.0000），召回@8 與圖譜新增發現（2/2）不變，`HYBRID_FTS`/`HYBRID_VECTOR` 彙總 跨政策完全一致（融合政策只作用於融合後邊界）。被拒候選：`cand-k20-均勻`（0.8333，k 不是此缺陷的槓桿）、`cand-k20-graph-damped`（1.0000，但 k 變更為非必要差異）、`cand-k60-vector-提升`（1.0000，提升 向量的改動面大於 阻尼 噪聲通道）。防過度擬合 證據：留一查詢 六個 折 全部選定 ≥ 基準、敏感度 鄰域 k∈{40,60,80}×w∈{0.65,0.75,0.85} 九點全部保持圖譜新增 2/2、召回 1.0、MRR ≥ 基準（選定點不是 needle）。

契約要點：`rag.FusionRankingPolicy` 為版本化/有界值物件（k∈[1,200]、權重∈[0.25,2.0]、全部模態必須有權重、未知版本快速失敗）；`rag.ModalityRankFusion.fuse(channels, policy)` 維持 以一為起點 排名、通道內第一排名去重、身分-ascending 平手裁決；權重是應用程式常數，原始 FTS 分數/向量相似度/路徑 multiplicity/後端順序一律不進融合運算。正式環境接線：`rag.FusionRankingPolicyProvider`（`km.rag.fusion.policy-version`，預設 `fusion-rrf-v2-graph-damped`）→ `FusedEvidenceService`；`ReciprocalRankFusion`（`HYBRID_FTS`/`HYBRID_VECTOR` 的兩通道邊界）刻意不動，可觀察 語意不變。圖譜種子選取刻意維持 均勻 基準政策。校準測試同時重新驗證 `FusionRankingPolicy.production()` == 測試內 SELECTED 政策，未經記錄的政策抽換會失敗。關卡下限依新量測值更新（HYBRID_GRAPH下限 MRR 0.75→0.90）。

## 圖譜排序泛化評測責任（#280）

`rag.GraphRetrievalGeneralizationEvaluationTest`（整合層）持有融合排序的版本化泛化評測關卡：以多元化語料（`rag.GraphRetrievalEvaluationCorpusV2`，`graph-retrieval-evaluation-v2`，獨立工作區）驅動與 STORY-812/813 相同的與正式環境等價處理流程（真實 FTS、真實 `VectorCandidateSearchService`、真實 ArcadeDB 投影遍歷/准入/融合），在 `HYBRID_FTS`/`HYBRID_VECTOR`/`HYBRID_GRAPH` 三模式下、分別以 `fusion-rrf-v1`（基準）與 `fusion-rrf-v2-graph-damped`（正式環境）各跑一次，寫出 `target/quality-reports/graph-retrieval-generalization-v2.json` 與 `.md`（含逐查詢類別/per-關係診斷）。語料覆蓋全部已准入關係情境：`LINKS_TO` 1-跳（含跨模態重複收合）、`LINKS_TO` 2-跳（經 中介 樞紐）、`LINKS_TO` 多目標（單一種子兩個僅圖譜目標）、`DERIVED_FROM`→`CONTAINS` 2-跳到 `SOURCE_CHUNK` 引用來源權威來源（`SOURCE_DOCUMENT` 為非引用來源權威來源必須被准入拒絕）、`MENTIONS` 純文字 NO-GO 負向（被提及的 頁面為禁止身分）；`TAGGED_WITH` 以 死路 TAG 節點 呈現（標籤永遠無法產生遍歷路徑，虛假標籤增益會以安全違規呈現）。安全負向：過期雜湊頁、已刪除舊版文件的來源片段身分（權威投影必須排除）、外部工作區頁。

設計約封裝（正式環境語意，不是測試資料自由度）：向量通道是 無門檻 前 K 名（每個 已嵌入 頁面在每個查詢都是候選項，與概念重疊無關）、圖譜准入預算每查詢最多 4 個證據項目並依遍歷順序截斷、融合後預算服務 k=8、正式環境政策對圖譜通道有 0.75 阻尼。語料因此只保留兩個 已嵌入 頁面（跨模態重複與過期安全頁），使每個查詢的基準通道最多貢獻兩個身分、每個查詢最多兩個可准入的遍歷候選項，所有僅圖譜相關目標在兩種政策下都落在服務窗口內；語料膨脹量測的是預算壓力而非排序品質。此語料量測泛化（關係覆蓋、預算 契合、跨政策無退化），不是排序區辨力——平手裁決缺陷機制由保留集語料持有。

硬性關卡：兩次評測的安全違規恆為空；`HYBRID_FTS`/`HYBRID_VECTOR` 的圖譜新增找到恆為 0；選定政策下每個情境的僅圖譜相關必須被 `HYBRID_GRAPH` 完整找回（缺一即 NO-GO）；每個查詢的選定 `HYBRID_GRAPH` 召回/MRR 不得低於基準政策；`HYBRID_FTS`/`HYBRID_VECTOR` 的逐查詢 retrieved 順序跨政策完全一致（融合政策只作用於融合後邊界）；`FusionRankingPolicy.production()` 版本維持 `fusion-rrf-v2-graph-damped`，未經記錄的抽換即失敗。量測（#280 初版）：HYBRID_GRAPH召回 1.000、MRR 1.000（基準 0.900）、圖譜新增 5/5；`HYBRID_FTS`/`HYBRID_VECTOR` 召回 0.600/MRR 1.000 跨政策一致；決策 GO。重跑命令：`mvn test -Dtest=GraphRetrievalGeneralizationEvaluationTest -Pintegration`。

## 診斷資訊遮蔽測試責任（#282）

`web.DiagnosticRedactionTest`（單元層）持有單一由應用程式持有診斷遮蔽政策的契約：以主動 證偽 字串驗證本機絕對路徑（POSIX/Windows）、`Authorization: Bearer`、祕密-like 指派（api 金鑰/token/密碼）、`sk-` 形式金鑰、ArcadeDB RID-like `#N:N`、SQL 片段（`SELECT ... FROM`/`INSERT INTO`/`CREATE TRIGGER`/`jdbc:`）、服務提供者原始回應 JSON 片段與堆疊 框架 樣式全部不得通過——祕密/身分/路徑以 `[REDACTED]` token 取代，不安全內部 標記 直接收合到 呼叫者 備援；長度以 `MAX_LENGTH=256` 硬上界（提問/向量嵌入/回答沿用既有 160 界限參數化）、確定性、與地區設定無關；`persistedFailure(stableReason, throwable)` 只取 最上層訊息、永不包含例外類別簡單名稱或 巢狀 原因鏈。`web.GlobalExceptionHandlerTest`（契約層）持有公開 REST 錯誤對應：DuplicateWorkspace 的根目錄路徑不得回本體（固定訊息）、惡意 `IllegalArgumentException`/Wiki/抽取訊息收合到 per-型別備援、not-found 的安全資源 identifier 保留、圖譜/提問/檢索型別化對應的程式碼/HTTP 狀態不得被 sanitization 改變。

`search.FtsRebuildHealthIntegrationTest` 擴充（整合層）持有已持久化診斷的端到端紅線：FTS 重建失敗由惡意 SQLite trigger 訊息觸發時，`search_index_rebuild_state.failure_detail`、`processing_log.metadata` 與 `/api/v1/search/index/health` 回應只出現 `fts_rebuild_failed: <sanitized summary>`（`FtsRebuildService` 為唯一寫入點，完整根目錄原因只進伺服器側紀錄）；直接以原始惡意失敗_細節寫入狀態列（模擬舊版/pre-fix 資料）時，健康狀態讀取投影必須在回應前重新套用遮蔽（路徑僅訊息以 `[REDACTED]` token 呈現、不安全訊息收合）。既有提問/向量嵌入/回答/圖譜失敗型別委派同一政策，長度與備援語意不變；已建立的型別化失敗程式碼／HTTP 狀態不得默默 break。

同一政策亦涵蓋其餘會被公開/唯讀 API 讀取的已持久化/衍生診斷：`EmbeddingProjectionService` 的 非型別化投影失敗、`EmbeddingProjectionJobService.recordFailure`（允許清單內的 原因 + 已清理摘要，不再包含例外類別簡單名稱）、`/api/v1/search/index/embedding/readiness` 的讀取投影（`EmbeddingProjectionJobQueryIntegrationTest.readinessProjectionRedactsLegacyRawFailureDetails`）、`WorkspaceLayoutValidator` 的版面 問題（`WorkspaceLayoutValidatorTest`）、批次 上傳 的逐檔案失敗訊息（`InboxFileService`）、Wiki 發布補償／復原帳本（`WikiCreatePublishService`/`WikiMergePublishService` 的 `wiki_publish_operation.failure_detail`，穩定原因 + 已清理摘要，不再包含類別簡單名稱）與 Wiki FTS 同步帳本（`PublishedWikiIndexingService`，細節僅含已清理訊息）。`GlobalExceptionHandler` 對每個 已對應 例外於伺服器側紀錄保留完整原因鏈（DEBUG 層級），回應只含已清理投影。`DiagnosticRedaction` 的不安全判定刻意不讓裸 `exception` 關鍵字在類名子字串（如 `IllegalStateException`）中誤爆——writer 端不再輸出類別簡單名稱，FQCN 形式與真正的 獨立 `exception` 字樣仍收合。

## FTS 重建原子准入測試責任（#283）

`search.FtsRebuildAdmissionIntegrationTest`（整合層）持有 FTS 重建的確定性並發准入契約。重複語意為 **型別化拒絕**：同一工作區的 實體 語料（`ALL` = `WIKI`+`SOURCE`）與任何 QUEUED/RUNNING 的列相 重疊 即拒絕，HTTP 409 + 穩定程式碼 `FTS_REBUILD_IN_PROGRESS`（`FtsRebuildAdmissionConflictException`，不再以通用 `IllegalStateException` 500 作 衝突 語意）；`WIKI` 與 `SOURCE` 可並行准入，`ALL` 與兩者皆互斥。原子歸屬：`FtsRebuildService.start` 在單一交易內先 `processing_job` INSERT（交易首個寫入語句，於 SQLite 寫入鎖定取得最新 已提交 快照），再由 `FtsRebuildStateRepository.claimQueued` 於同一寫入鎖內對每個語料執行「終端列 重新排入佇列 UPDATE；否則 受防護的 `INSERT … WHERE NOT EXISTS (in-progress)`」——宣稱 回傳數少於請求語料數即型別化 衝突 並整體回復（被拒准入不留孤兒工作、不偷走持有者）。可觀察的 SQLite 行為由兩條 雙連線 測試鎖定：舊版檢查-後建立的過期快照寫入以 `SQLITE_BUSY` 型別化失敗（不會默默 雙重准入），未 commit 持有者讓 competitor 的首個寫入等待busy_timeout後鎖定失敗且不留下任何帳本殘留。歸屬完整性：`markRunning`/`markCompleted`/`markFailed` 皆以 `processing_job_id` 為條件，較晚回呼對已換手的狀態更新 0 列。啟動 reconciler 只 recover QUEUED/RUNNING（reconcile 後 COMPLETED 持有者不動、健康狀態維持 HEALTHY）。忙碌逾時角色：逾時不是競態 fix；`SQLiteProperties` 的屬性 binding 會在應用程式啟動快速失敗拒絕 `<= 0`，預設為 `5000`，且每個 connection 仍套用該設定。極端鎖競爭（准入交易超過對手連線的busy_timeout）會以 SQLite 忙碌失敗失敗時關閉（交易回復、無帳本殘留），該路徑為基礎設施層 可觀察 而非重複准入決策，不屬於型別化 409 語意。重跑命令：`mvn test -Dtest=FtsRebuildAdmissionIntegrationTest -Pintegration`。

## 處理工作狀態查詢測試責任（#286）

處理工作狀態的共用公開投影只允許
`QUEUED`／`RUNNING`／`COMPLETED`／`FAILED`／`CANCELLED`／`PAUSED` 六種已持久化狀態。
`COMPLETED` 的語意是執行器完成，不是所有項目成功；`totalCount`、`processedCount`、
`successCount`、`failedCount` 與 `skippedCount` 是部分語意權威來源。當
`COMPLETED + failedCount > 0` 時，狀態保持 `COMPLETED`，另以 `PARTIAL_FAILURE` 失敗
程式碼表示部分失敗。分析與 FTS 重建狀態查詢都是唯讀，不得觸發 retry、
修復、重建、排入佇列或任何權威／投影變更。

`processing.DocumentAnalysisJobIntegrationTest`（整合層）驗證
`GET /api/v1/analysis/jobs/{jobId}` 的 accepted 生命週期、計數器、部分失敗、安全
失敗程式碼／摘要，以及未知、跨工作區、錯誤型別工作 id 統一為
`404 PROCESSING_JOB_NOT_FOUND`。`search.FtsRebuildHealthIntegrationTest` 擴充驗證
`GET /api/v1/search/index/rebuild/{jobId}` 的相同生命週期／部分語意、不可變
FTS 語料中繼資料、安全失敗投影與工作區/型別隔離；舊版或格式錯誤
中繼資料必須回報未知語料，不得從目前 `/api/v1/search/index/health` 狀態猜測。
`search.FtsRebuildOperationMetadataCodecTest`（單元層）則鎖定有界權威中繼資料
的 allow-清單、權威編碼與舊版／格式錯誤拒絕。

操作狀態與 `/api/v1/search/index/health` 的歸屬必須分離：狀態端點
描述單一處理工作的生命週期與計數器，健康狀態端點描述作用中
工作區／語料的目前服務就緒狀態與缺失／過期／孤兒投影健康狀態。
兩個端點都只能回傳對操作者安全失敗程式碼／摘要；原始例外、堆疊追蹤、
路徑、SQL、credentials、服務提供者/後端細節不得越過 REST 邊界。

受影響測試與完整關卡：

```bash
mvn -Dtest=DocumentAnalysisJobIntegrationTest test -Pintegration
mvn -Dtest=FtsRebuildHealthIntegrationTest test -Pintegration
mvn -Dtest=FtsRebuildOperationMetadataCodecTest test -Pfast
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 保留結構的匯入與版本化分段政策測試責任（#291）

`source.ParsedDocument` 除既有 `content`/`metadata` 外，攜帶由應用程式持有型別化
structure（`source.ParsedBlock`：穩定序號、`ParsedBlockKind` 最小集合
`HEADING`/`PARAGRAPH`/`TABLE`/`FIGURE`/`CAPTION`、標題層級、頁面無、標題標題、
選用可為空 `boundingBox`）與抽取器來源追溯（`parserId`/`parserVersion`）。
區塊序號由應用程式在抽取順序內指派（1-based、gapless），廠商區塊 id、
版面中繼資料與原始分數一律不跨抽取器邊界；Tika 基準永遠不虛構
`TABLE`/`FIGURE`/`CAPTION` 或邊界框框，weak 抽取器必須輸出空值定位器。

`source.FlatTextStructureSegmenter`（單元層）持有 flat 文字 → 型別化區塊的單一
segmentation 規則契約：`\f` 頁界（1-based 頁面無）、空白-line 段落邊界、
Markdown 標題偵測（含 尾隨 `#` 與 no-space 非標題負向）、邊界空白字元 trim、
空白字元僅區塊跳過、gapless 序號，以及 `STRUCTURE_BLOCKS` 型別化資源
上限（超過 `最大值StructureBlocks` 即失敗，不默默截斷）。

分段與抽取器真分離：`source.ChunkingPolicy` 為版本化政策介面，政策
消費型別化區塊而非從 flat 文字反推結構。`source.SourceChunkerTest`（單元層）以
測試內獨立保存的舊版 flat-文字 reference 實作，鎖定 v1 區塊-driven 政策
（`chunk-policy-v1-current`）在 標題／段落／頁面、過大 段落、尾隨
雜湊、層級略過、CRLF、空白字元僅、`\f` 邊界等測試資料上與重構前行為
位元組等價。`source.TableAwareChunkingPolicy`
（`chunk-policy-v3-table-aware`，正式環境預設，#795）與 v1 累積等價，差異僅在
`TABLE` 獨立成來源片段並依列切分、每段重複表頭與分隔列（caption 併入第一段、
單列超限整列保留），由 `source.TableAwareChunkingPolicyTest` 持有；
`source.TableStructureExtractionIntegrationTest` 以合成 corpus 鎖定 HTML／DOCX
表格還原（空儲存格、caption、跳脫、巢狀降級）、MD 表格辨識、PDF 無 TABLE
block 與 XHTML 路徑有界 fail-closed。`source.HeadingAnchoredChunkingPolicy`
（`chunk-policy-v2-heading-anchor`，非預設）的 structure-aware 語意由
`source.HeadingAnchoredChunkingPolicyTest` 持有：標題綁定其後第一個段落（不因
純字數邊界分離）、`TABLE`/`FIGURE`/`CAPTION` 為 獨立 原子來源片段、標題
上下文跨原子來源片段與頁面 flush 仍可追溯、單一 過大 區塊永不被切割、輸出
確定性。`source.ChunkingPolicyRegistryTest` 鎖定未知版本快速失敗與
重複版本拒絕；作用中版本由 `app.source.chunking.policy-version`
（預設 `chunk-policy-v3-table-aware`）選擇。

版本化來源追溯與下游重建契約：`source_chunk.chunk_policy_version`（V29 遷移，
既有列回填為 v1-目前）由 `SourceChunkDraft` → 儲存庫寫入，並隨
`SourceChunk` 讀取模型經 REST 暴露；`source.SourceChunkIntegrationTest` 驗證每次
抽取皆以作用中版本蓋章、manual 過期版本經
`SourceChunkRepository.findDocumentIdsWithStaleChunkPolicy` 可偵測、重新抽取後
掛鉤回空且全部列回到作用中版本。此掛鉤是下游 invalidation 的可執行
entry point：政策版本變更要求重新抽取（重寫來源片段與內容雜湊並沿既有
FTS 同步／向量嵌入路徑更新投影），不得靜默混用多個政策版本的來源片段。
FTS 合格性指紋、權威來源與來源片段推導性質（parsed structure 與
來源片段皆為衍生、可重建，永遠不是引用來源權威來源）不因本契約改變。
`source.TikaDocumentParserIntegrationTest` 另鎖定基準抽取器的區塊產出、抽取器
來源追溯、空值邊界框框、抽取失敗路徑的空區塊，以及
`STRUCTURE_BLOCKS` 資源上限。`source.DocumentParserResourceContractTest` 鎖定
`最大值StructureBlocks` 的 limits 契約與屬性 ceiling。

版本化正規化政策（#412，決策權威來源 #380）：`source.NormalizationPolicy`
為版本化介面（`normalization-policy-v1-current` 基準/回復目標、
`normalization-policy-v2-selected-cf-strip` 正式環境預設），`source.NormalizationPolicyRegistry`
以未知/空白/重複快速失敗解析作用中版本（`app.抽取ion.normalization.policy-version`）。
移除矩陣唯一權威來源為 `source.NormalizationPolicyV2SelectedCfStrip`（僅 U+00AD/U+200B/U+2060/非開頭
U+FEFF；ZWJ/ZWNJ/BiDi 永不移除；確定性、不需服務提供者、與地區設定無關），經
`source.ExtractedContentNormalizer` 單一排序套用（行 endings → NFC → 選定-Cf 政策 →
ISO-Control → 尾隨 WS → 重複 edges → 空白-line 收合）。血緣由
`source_chunk.normalization_policy_version` + `document_抽取ed_content.normalization_policy_version`
承載（V34 遷移，歷史列回填為 v1-目前；分段與正規化為正交維度，不得重用
`chunk_policy_version` 窗口）；`SourceChunkRepository.findDocumentIdsWithStaleNormalizationPolicy`
為可執行過期掛鉤，升級唯一路徑為既有 re-抽取（位元組 + 版本同一交易原子重寫，
失敗路徑刪除兩側不留混合狀態；回復亦需 re-抽取）。`ExtractionResponse.normalizationPolicyVersion`
與 `SourceChunk` 讀取模型經 REST 暴露目前版本（對操作者安全中繼資料，無路徑/祕密）。
`source.NormalizationPolicyV2SelectedCfStripTest`、`source.NormalizationPolicyRegistryTest`、
`source.NormalizationPolicyNormalizerTest`（單元層）持有移除/keep/BOM-contextual/登錄表快速失敗與
正式環境-normalizer matching 恢復；`source.NormalizationPolicyExtractionIntegrationTest`（整合層）
持有抽取蓋章、V1-過期 → re-抽取升級、FTS 乾淨查詢 matching、定位器 CURRENT/404、
失敗無錯配；歷史回填由 `persistence.HistoricalUpgradeMatrixIntegrationTest` 與
`persistence.HistoricalUpgradeSmokeIntegrationTest` 持有。

受影響測試與完整關卡：

```bash
mvn -Dtest='SourceChunkerTest,FlatTextStructureSegmenterTest,HeadingAnchoredChunkingPolicyTest,TableAwareChunkingPolicyTest,ChunkingPolicyRegistryTest,ParsedDocumentTest' test -Pfast
mvn -Dtest='TikaDocumentParserIntegrationTest,TableStructureExtractionIntegrationTest,SourceChunkIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 來源片段引用定位器測試責任（#293）

`source.SourceChunkLocatorService` 是 被引用的 來源片段的唯讀 導覽 邊界：定位器只能由權威來源快照（`SourceSearchAuthorityRepository` + `SourceSearchEligibilityPolicy`，與檢索重新驗證同一合格性契約）產生，永不參與引用來源身分、去重、排序或權威來源；`source.ChunkCurrentness`（`CURRENT`/`NOT_CURRENT` + 重用 `rag.AuthorityRejectionReason` 原因程式碼）表達檢視當下的現行性。`source.SourceLocator` 為 向前相容 契約（未來版面-aware 抽取器可加結構性區塊 id / 邊界框 區域；Tika 無邊界框框時保持空值，不偽造精確率）。引用來源身分（`SOURCE_CHUNK:<id>`）不變。

公開投影：`GET /api/v1/source-chunks/{chunkId}/locator`（既有 `SourceChunkController` 的僅轉接器新增）與 `web.SourceLocatorResponse` 只含安全導航欄位與有界權威預覽（≤1,600 碼點 + 已截斷 旗標）；**絕對 路徑、`file://`、封存/SQLite/圖譜內部細節、ArcadeDB RID、原始抽取器中繼資料、例外細節一律不出現**。`NOT_CURRENT` 時不暴露任何內容（失敗時關閉），只回來源片段列的誠實導航中繼資料 + 型別化原因；`unknown`/`other-workspace`/`DELETED document`/重新抽取後消失的 chunkId 皆為同一安全 `404 SOURCE_CHUNK_NOT_FOUND`（不洩漏存在性）。檢視器完全唯讀（列計數驗證），不重新抽取/re-來源片段/重建。

`source.SourceChunkLocatorServiceTest`（單元層）持有現行性判定、預覽界限、非目前的 無內容語意與 404/作用中工作區型別化 失敗。`web.SourceLocatorApiTest`（整合層）持有 REST 投影契約與負向 洩漏 斷言。`source.SourceChunkLocatorIntegrationTest`（整合層，真 SQLite）持有目前/不合格/已刪除/跨工作區/未知/re-抽取漂移與唯讀列計數。Browser：`ask-ui.js` 的 SOURCE 引用來源提供安全 定位 按鈕（`data-chunk-id`），`source-chunk-inspector-ui.js` 事件委託開啟檢視器；`src/test/js/source-chunk-inspector-ui.test.mjs`（Node 內建執行器，PR 快速工作）持有安全文字呈現（無 innerHTML）、非目前/404 語意、重複開啟清除過期先前定位器（含錯誤/網路）、靜態禁令（無 POST/變更/抽取、無檔案://、無原始內部細節字樣）；`ask-ui.test.mjs` 同步回歸引用來源 按鈕 契約。

受影響測試與完整關卡：

```bash
node --test src/test/js/source-chunk-inspector-ui.test.mjs
node --test src/test/js/ask-ui.test.mjs
mvn -Dtest='SourceChunkLocatorServiceTest' test -Pfast
mvn -Dtest='SourceChunkLocatorIntegrationTest,SourceLocatorApiTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 檢索檢視器測試責任（#292）

讀取僅檢索檢視器是**觀察器，不是第二套檢索 engine**：`rag.RetrievalInspectorService` 重用正式環境檢索邊界（`RetrievalService.retrieve(request, collector)` 的選用收集器 overload），提問路徑傳空值收集器、行為零改變；檢視器永不呼叫回答服務提供者、不重建/修復、不寫權威狀態。觀察到的最終證據順序與正式環境提問交接 **由 construction 一致**（同一執行）。

權威來源拒絕的型別化分類法：詞彙/向量的 `CandidateAuthorityRevalidator` 改為型別化結果（`rag.RevalidationOutcome` / `rag.PublicationOutcome` + `rag.AuthorityRejectionReason`：`WORKSPACE_MISMATCH`/`IDENTITY_MISMATCH`/`AUTHORITY_MISSING`/`STALE_REVISION`/`INELIGIBLE`），由明確的權威比較點產生、不從例外訊息推論；圖譜 rejections 重用既有 `GraphEvidenceRejectionReason`，圖譜漂移重用 `GraphProjectionFailureType.publicCode()`。

公開投影安全：`web.RetrievalInspectorController`（`GET /api/v1/retrieval/inspect?question&mode`，僅轉接器）與 `web.RetrievalInspectionResponse` 只含權威身分、模態本機序號、型別化結果、處置/原因程式碼與預算計數；**原始分數、RRF 分數、例外細節、圖譜/向量細節文字、RID、快照 token、指紋、路徑一律不出現**（`RetrievalInspectorApiTest` 以負向斷言鎖定，含 ArcadeDB RID 格式 正規表示式）。無排序滑桿、無變更端點、不呼叫提問。

`rag.RetrievalInspectorServiceTest`（單元層）持有追蹤/收集器組裝、政策版本（僅 FUSED）、型別化降級對應（degradedFallback→DEGRADED、不可用→UNAVAILABLE、DISABLED、候選項存在）、報告不變條件的正向與拒絕路徑（最終證據與倖存選取數不一致即快速失敗），以及終端/交接漂移丟棄（SELECTED 後被 REJECTED）的報告可觀察性。`web.RetrievalInspectorApiTest`（整合層）持有 REST 投影契約（模式驗證、安全 DTO、錯誤對應）。`rag.RetrievalInspectorIntegrationTest`（整合層，真 FTS + 真向量嵌入就緒狀態測試資料 + 真 ArcadeDB 生命週期）持有七種公開模式的代表性案例：WIKI_ONLY/SOURCE_ONLY/HYBRID_FTS（詞彙候選項、vault-漂移 INELIGIBLE 拒絕、最終證據）、SEMANTIC_WIKI/SEMANTIC_SOURCE/HYBRID_VECTOR（向量嵌入-backed 候選項、停用圖譜）、HYBRID_GRAPH（圖譜通道、fusedOrder、政策版本）、圖譜停用（型別化停用/不可用 + 詞彙基準保留）、**正式環境一致性**（inspect 最終 == 正式環境檢索順序）、重複確定性與 inspect 前後權威列計數不變。`src/test/js/retrieval-inspector-ui.test.mjs`（Node 內建執行器，PR 快速工作）持有 Browser 契約：安全文字呈現、型別化降級通知（非失敗）、重複檢視清除過期先前追蹤、錯誤/網路後不保留舊結果、靜態禁令（無提問端點、無 POST/變更、無滑桿、無原始分數/相似度/指紋字樣、無 innerHTML/localStorage/eval）。

受影響測試與完整關卡：

```bash
node --test src/test/js/retrieval-inspector-ui.test.mjs
mvn -Dtest='RetrievalInspectorServiceTest' test -Pfast
mvn -Dtest='RetrievalInspectorApiTest,RetrievalInspectorIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 檢索檢視器最終證據來源投影測試責任（#484）

`RetrievalInspectionReport.FinalEvidence` 在既有 `ordinal + identity`（權威來源不變）之外，攜帶 隱私安全檢視當下 來源投影：`kind`（`WIKI`／`SOURCE_CHUNK`）、導覽識別字（`sourceChunkId`／`knowledgeId`）、安全 `displayLabel`（來源文件名稱／Wiki 標題，永不含路徑／內容／雜湊／排序輸入）、`currentness`（僅 `CURRENT`；最終證據只收終端 防護 倖存者，屬檢視當下狀態，導覽時新鮮度一律由權威定位器／讀取 流程 重驗）。未知 `kind`／非 `CURRENT` 即快速失敗；2-arg 相容建構子保留給歷史報告。`RetrievalInspectorService` 只從已權威來源-已驗證 的 `EvidenceItem` 投影（documentName＋chunkNo／標題），不新增檢索／融合／權威來源／現行性規則；`web.RetrievalInspectionResponse.FinalEvidence`（`NON_NULL`）經共用 `RetrievalInspectionMapper` 同步投影，REST／MCP 同 對應器、無第二套權威來源。

Browser（`retrieval-inspector-ui.js`）：最終證據不再是純文字 `li`，而是種類標示＋安全來源標示＋現行性＋導覽控制——SOURCE 經共用 `inspectSourceChunk` 呈現er 開啟既有 `#/inspect` 來源片段檢視（同端點、同失敗時關閉型別化狀態；新檢視先清定位器 面板），WIKI 以原生錨點前往既有唯讀 `#/wiki`；無可用導覽識別字時維持純文字、不偽造目標；全 `textContent`、零 `innerHTML`；`workspace-changed` 照舊清空（含富化後投影）。

`rag.RetrievalInspectorServiceTest`（單元層）持有富化投影組裝（雙語料種類／識別字／標籤／CURRENT）、相容建構子與種類／現行性快速失敗。`web.RetrievalInspectorApiTest`（整合層）持有 REST 投影契約（含 `sourceChunkId` 缺席語意）與新欄位隱私負向斷言（無內容／雜湊／修訂版／分數／路徑金鑰、無絕對路徑／端點／祕密字樣）。`web.SourceLocatorApiTest`（整合層）持有格式錯誤／超出範圍 chunkId 失敗時關閉（`NOT_FOUND`／`SOURCE_CHUNK_NOT_FOUND`，不派送）。`rag.RetrievalInspectorIntegrationTest`（整合層，真 FTS）持有目前修訂版（SOURCE_ONLY富化投影）、wiki 過期 同層 排除＋倖存者投影、SUPERSEDED 排除＋定位器 `404` 失敗時關閉、已定案 漂移永不投影為 CURRENT、跨工作區（定位器 `404`＋檢視不洩漏外部身分）。`src/test/js/retrieval-inspector-ui.test.mjs`（Node 內建執行器，PR 快速工作）持有富化 呈現、導覽控制、點擊開啟 開啟權威定位器 面板、新檢視清除定位器 面板、工作區切換清除、失敗時關閉純文字；`src/test/js/source-chunk-inspector-ui.test.mjs` 持有 `clearSourceChunkInspector` 語意。

受影響測試與完整關卡：

```bash
node --test src/test/js/retrieval-inspector-ui.test.mjs src/test/js/source-chunk-inspector-ui.test.mjs
mvn -Dtest='RetrievalInspectorServiceTest' test -Pfast
mvn -Dtest='RetrievalInspectorApiTest,SourceLocatorApiTest,RetrievalInspectorIntegrationTest,SourceChunkLocatorIntegrationTest,SourceChunkLocatorServiceTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 回答上下文壓縮評測測試責任（#308）

`ai.answer.AnswerContextCompactionEvaluationTest`（單元層）持有回答上下文
壓縮的不需服務提供者評測關卡：以版本化語料
（`ai.answer.AnswerContextCompactionCorpusV1`，`answer-context-compaction-corpus-v1`，14
案例：單一-fact、多證據、跨文件、long-prose、tail-fact、large-表格、
來源程式碼、cjk、混合-language、衝突ing-證據、單一-supporting-sentence、
圖譜新增證據、過期-非目前負向、already-short）驅動正式環境基準
（`AnswerContextAssembler` + `AnswerContextBudget.DEFAULT` 的確定性截斷）與
確定性/內容感知壓縮候選（`ai.answer.AnswerContextCompactionCandidates`：
head-tail-窗口、sentence-skeleton），寫出
`target/quality-reports/answer-context-compaction-evaluation-v1.{json,md}`（Jackson 真實
JSON 序列化 + Markdown 表；含逐案例縮減/保留/額外負擔與逐查詢迴歸
清單，被 Git 忽略執行期證據）。量測語意：縮減與保留以 post-組裝的
基準上下文為分母（欄位 `baseline cp`），基準行的額外負擔為 `n/a`（不量測）；
`最大值TotalCodePoints` 的總預算互動未由語料施壓，屬如實記錄的未測互動；
過期-非目前負向的「拒絕者不得復活」由骨架繼承結構性強制（語料不持有
非目前標記），其量測事實僅覆蓋目前項目內容保留。

候選契約：區塊骨架（citationId、authorityIdentity、順序、來源追溯、權威
contentHash）自基準繼承，內容往返原始證據項目重新投影（僅壓縮基準無法
恢復基準已截斷的 tail 事實）；結構化（表格/程式碼）與 short 內容的安全動作是
政策 NO-OP，可能超過逐項目預算並以負縮減如實記錄（不隱藏、不補位）。
Supporting-fact 保留以語料宣告的精確子字串量測。

硬性關卡：不變條件（citationId／authorityIdentity／contentHash／來源追溯/種類恆等、
無空白區塊、projected identities ⊆ 基準、不足證據語意）對全部案例恆
為空；強制案例（tail-fact、large-表格、來源程式碼、cjk、衝突ing-證據、
過期-非目前負向、already-short）的保留下限 1.0 對每個候選項硬性成立；
迴歸逐案例顯示（不得只以彙總平均呈現）。非強制的品質迴歸
（long-prose、單一-supporting-sentence 的 middle-of-prose 事實遺失）是**記錄的證據**而非
關卡失敗——NO-OP-if-不安全是合法候選結果，中段事實遺失證明無差別套用不安全。

量測（#308 初版）：基準截斷在 tail-fact、large-表格、來源程式碼、cjk 四個強制
案例丟失 tail 區正確性-critical 內容（保留 0）；兩個候選項在全部強制
案例保留 1.0；sentence-skeleton 在 tail-fact（縮減 0.954）與 cjk（0.983）同時達成
正確性與高縮減；結構化 NO-OP 在 large-表格的服務提供者輸入擴張
（縮減 -1.172）與來源程式碼（-0.022）如實記錄；middle-of-prose 案例（long-prose、
單一-supporting-sentence）上候選項低於基準（真實迴歸，逐案例顯示）；
壓縮額外負擔 ≤ 2.5 ms（基準行為 n/a）。服務提供者 token 與 端到端 延遲
**不由本關卡量測**
（不需服務提供者為前提，碼點與 token 是不同單位）。

決策（#308）：**CONDITIONAL GO（範圍窄）**——tail-loaded/結構化情境的確定性
候選項證明正確性安全且 skeleton 具顯著縮減；middle-loaded prose 證明不
安全；安全的適用性判定器尚未存在，不得以「量測起來省 token」代替。後續架構
issue 必須先建立可判定的適用性邊界（或由上層明確明確選入的逐請求政策）並
完成服務提供者-dependent token/延遲基準測試，才可考慮
`EvidenceContextProjector`/`AnswerContextCompactionPolicy`；正式環境預設
（`AnswerContextAssembler`）不變，本 Issue 無正式環境變更。重跑命令：
`mvn test -Dtest=AnswerContextCompactionEvaluationTest -Pfast`。

受影響測試與完整關卡：

```bash
mvn -Dtest='AnswerContextCompactionEvaluationTest' test -Pfast
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 證據上下文投影測試責任（#309）

`ai.answer.EvidenceContextProjector` / `ai.answer.EvidenceContextProjectorService` 是唯一的
正式環境上下文封裝路徑（ADR 0013）：`AnswerContextAssembler` 先組有界基準
（權威身分/引用來源/來源追溯/雜湊權威，不改），再由作用中版本化
`AnswerContextCompactionPolicy` 對基準做確定性投影。提問路徑
（`ai.ask.AskService`）注入 `EvidenceContextProjector`（單一呼叫位置），REST/提問 DTO 零變更。

`ai.answer.AnswerContextCompactionPolicyRegistryTest`（單元層）持有政策登錄表
契約：未知版本快速失敗、重複版本拒絕、空白版本拒絕、作用中
resolution。`ai.answer.ContextPolicyV1CurrentTest`（單元層）以 #308 語料全 14 案例
鎖定正式環境預設 `context-policy-v1-current` 為基準的身分投影
（逐區塊位元組等價）且 kinds 只能是 `VERBATIM`/`TRUNCATED`（永不 `EXTRACTIVE`/
`NO_OP`）。`ai.answer.EvidenceContextProjectorServiceTest`（單元層）持有 projector
邊界：身分投影恆等 + 完整型別化中繼資料（policyVersion/計數/碼點/
縮減）、同輸入同輸出的確定性、惡意政策的失敗時關閉（身分漂移、
多餘區塊、預算擴張 `PROJECTION_LIMIT_EXCEEDED`、謊報截斷 旗標、空值
投影、空白版本、政策執行期故障全部型別化備援）、備援一律回到
有界基準（`fallbackUsed` + 型別化 `ContextProjectionFailureType`，不得 silently
unbounded），以及明確政策 overload 的 `EXTRACTIVE` 投影（壓縮不擴張、雜湊恆等、
縮減誠實）。`ai.ask.AskServiceTest` 以正式環境 projector 建構並維持 16 條提問
編排回歸（引用來源驗證、型別化檢索/服務提供者失敗、預算、
確定性）；`AskApiContractTest`/`AskApiIntegrationTest` 維持 REST 契約零變更回歸。

受影響測試與完整關卡：

```bash
mvn -Dtest='AnswerContextCompactionPolicyRegistryTest,ContextPolicyV1CurrentTest,EvidenceContextProjectorServiceTest,AskServiceTest' test -Pfast
mvn -Dtest='AnswerContextCompactionEvaluationTest' test -Pfast
mvn -Dtest='AskApiContractTest' test -Pfast
mvn -Dtest='AskApiIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 提問上下文可觀察性測試責任（#310）

`ai.answer.AnswerContextDiagnostics` 是單次提問請求-scoped 的由應用程式持有安全
彙總；`ai.ask.AskService` 在檢索、有界基準、版本化投影與
回答服務提供者結果邊界建立它，`AskApiResponse` 只投影允許公開的欄位。診斷
不得持久化完整 `AnswerContext`、提示詞、服務提供者承載內容或例外，也不得改變
檢索排序、引用來源權威來源、上下文預算或壓縮政策。

固定的生命週期語意如下：`retrievedEvidenceCount` 取權威
`EvidenceBundle.searchedCandidateCount()`；`admittedEvidenceCount` 取最終證據
項目；`answerContextBlockCount` 取 projected `AnswerContext` 區塊。`originalCodePoints`、
`packedCodePoints` 與 `projectedCodePoints` 都是應用程式上下文的 Unicode 碼點
量測，與服務提供者回報的輸入/output/total tokens 完全分離。`packedCodePoints` 是
投影前的有界基準；`已截斷` 是基準截斷，`compacted` 只表示
投影後碼點低於基準；`reductionRatio` 使用原始作為分母，空上下文
固定為有限的 `0.0`。

服務提供者用量使用型別化狀態：未進行服務提供者呼叫為 `NOT_ATTEMPTED`，有至少一個
verified counter 為 `AVAILABLE`，服務提供者呼叫沒有可用用量為 `UNAVAILABLE`；缺失的
counter 維持 `null`，不可轉成 `0`。投影政策版本、種類 distribution、備援
失敗與延遲只保留有界型別化中繼資料。REST 與 Browser 必須沿用允許清單、
enum 與文字-節點 遮蔽；不能輸出原始證據、提示詞、絕對 路徑、雜湊、token、
服務提供者承載內容、例外或 ArcadeDB RID。檢索檢視器仍是唯讀 observer，
不得為取得診斷呼叫回答服務提供者。

`ai.ask.AskServiceTest` 覆蓋正常提問、CJK 碼點、截斷、壓縮中繼資料、
available/不可用/not-attempted 用量、服務提供者/null-結果失敗、檢索失敗、
重複請求狀態隔離、REST 投影與 no-服務提供者呼叫。`AskApiContractTest`
與 `AskApiIntegrationTest` 覆蓋公開 DTO/JSON 的生命週期欄位、可為空計數器、
惡意政策/RID/路徑/雜湊遮蔽；`src/test/js/ask-ui.test.mjs` 覆蓋安全文字呈現、
enum/number 驗證、過期承載內容隔離與服務提供者診斷顯示。上下文
投影的基準截斷中繼資料必須與 `AnswerContext.usage().已截斷()` 一致，
不接受 呼叫者 謊報。

受影響測試與完整關卡：

```bash
node --test src/test/js/ask-ui.test.mjs
node --test src/test/js/retrieval-inspector-ui.test.mjs
mvn -Dtest='AskServiceTest,AskApiContractTest' test -Pfast
mvn -Dtest='AskApiIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Spring 整合上下文邊界

純 Java 邏輯不得為取得相依性注入而預設使用 `@SpringBootTest`；包括 projector、
政策、驗證器、對應器、comparator、預算、指紋、snippet helper 與值物件
規則——這些屬 `unit` 層，plain JUnit + 直接建構即可。僅在需要 Spring 接線、SQLite/FTS5、
Flyway、jOOQ、REST、交易或檔案系統整合時使用整合上下文。

新整合測試優先使用既有共用整合測試 註解/基礎基礎設施
（如 `testsupport.IsolatedIntegrationTest` 及其 組合式 註解），不自行創造不同的
上下文 signature；確有隔離需求（不同屬性集合、外部後端等）時，PR 本體必須
說明理由與對上下文快取／測試隔離的影響。共用上下文、SQLite 清理與重設
策略必須維持測試隔離：新增 persistent 表格時同步檢查重設掛鉤與
`DatabaseCleanupPolicy` completeness 防護。

## 量測與 Java 版本規範

* 專案執行期/建置的權威 Java 是 21；正式 performance/時間 前／後 比較應
  盡量使用 Java 21、相近測試清單與相同指令。
* 不同 Java 版本、執行器、相依性快取狀態或指令的結果只能作方向性證據，
  不得宣稱單一優化造成差異；量測結果不是固定 SLA，報告應記錄環境、指令、清單與
  變異限制（評測報告慣例見上節）。
* Wall-clock 基準測試只能作 supplemental 觀察；時間 threshold 不得作為唯一
  驗收 criterion（見有界向量 scalability 證據節的對應語意）。

## 第二階段重新排序評測測試責任（#316）

`rag.RerankEvaluationIntegrationTest`（整合層）持有第二階段重新排序的
不需服務提供者評測關卡（語料 `rag.RerankEvaluationCorpusV1`，
`rerank-evaluation-corpus-v1`，15 queries：zh-natural、zh-混合-tech、精確錯誤程式碼
（ORA-12899 類）、類別 token（NoSuchMethodError）、套件 token（jakarta.持久化）、
屬性 token（busy_timeout）、語意 改述、精確-vs-語意競爭、
多相關、雜訊-high-相似度、圖譜新增、跨模態（Wiki + SourceChunk）、
過期/外部負向、already-good、混合內容；較晚相關排序
由精確詞元與跨模態 queries 的基準排名 > 1 情境涵蓋）。基準是
目前正式環境確定性排序（`GraphRetrievalQualityFixture` 的
與正式環境等價處理流程：真實 FTS cjk-bigram-v1、確定性概念 embeddings、
真實 ArcadeDB 投影遍歷/准入、`fusion-rrf-v2-graph-damped` 融合，k=8）；
候選項是僅供評測確定性策略（`rag.SecondStageRerankPolicies`：
`rerank-v1-exact-anchor` 技術 token 與標題/標題錨點加權、
`rerank-v1-coverage-blend` 覆蓋率與基準排名混合；純 Java 字串/集合運算，平手裁決
回基準順序，只重新排序已資格判定的封裝項目）。報告寫出
`target/quality-reports/rerank-evaluation-v1.{json,md}`（Jackson JSON + Markdown，含
分支/HEAD、被 Git 忽略）。

阻擋性正確性關卡（逐重新排序政策套用，違規標明政策）：身分集合
完全保留（重新排序只重新排序已資格判定的封裝項目，不得復活、丟棄或重識別
證據）、禁止 identities（過期雜湊、已刪除舊版來源片段、外部工作區）不得
出現、EXACT_TOKEN 查詢的 reranked MRR 不得低於基準（精確 technical-token
保護；強於彙總關卡）、圖譜新增的排名保留關卡（基準窗口含
僅圖譜相關時重新排序不得使其劣化）、already-good 基準不得退化、確定性
由二次執行的 reranked 順序相等推導（不是 hard寫死 旗標）、逐查詢迴歸逐條
記錄（不得只以彙總呈現）。相關身分落在基準融合後窗口外是
候選項世代訊號，記錄為語料窗口觀察（不是重新排序正確性
關卡）：本語料量測第二階段 reordering，候選項世代與圖譜新增
發現的 reachability 由 #272/#280 語料 持有。安全負向查詢以 1.0 計入
平均（與 #272/#280 基準測試契約相同，觀察記錄此慣例）。
CONDITIONAL-GO 門檻 +0.05 平均 MRR 是語料-尺度 heuristic（14+ 查詢規模下約三次
one-排名改善的等效值），確定性且僅對本語料有效，不得解讀為 universal 宣稱。

量測（#316）：NO_RERANK 平均 MRR 0.6451、`rerank-v1-exact-anchor` 0.8833（逐查詢零
迴歸；精確詞元類別 0.1667～0.3333 → 0.25～1.0；屬性-token 由窗口外
觀察如實記錄）、`rerank-v1-coverage-blend` 0.7444；重新排序額外負擔 scoped 到
重新排序呼叫本身（精確錨點 6.7ms／覆蓋-blend 3.2ms 逐全語料執行；檢索
時間分開記錄）；無模型產物、離線；正確性違規為零。本機
cross-encoder 候選項為 **feasibility NO-GO**（本評測不引入本機模型
執行期相依性；CI 保持確定性/不需服務提供者；重評價需 dedicated 採用 issue
先證明相依性、license、memory 與 reproducibility 約封裝）。決策：**CONDITIONAL GO
（範圍窄）**——確定性第二階段排序有 reproducible 增益且零正確性
迴歸，但正式環境採用必須另開 issue 定義型別化政策邊界（作用點在
EvidenceBundle 資格判定後、上下文封裝前）、精確詞元保護關卡、型別化
routing/no-op 語意、代表性查詢分佈確認與版本化政策；採用改變最終證據
順序後，#308 的壓縮基準測試需以新基準重新確認。本 Issue 無正式環境
變更、不新增公開檢索模式、不新增證據/檢索_世代持久化。重跑
命令：`mvn test -Dtest=RerankEvaluationIntegrationTest -Pintegration`。

## 歷史已安裝狀態升級矩陣測試責任（#322）

`persistence.HistoricalUpgradeMatrixIntegrationTest`（整合層）持有歷史
SQLite installed-狀態升級關卡：以 **由儲存庫持有合成已填入資料測試資料**
（`persistence.HistoricalUpgradeFixtures`——reviewable 原始 SQL setup，絕非 binary 快照、
絕非真實使用者資料；Flyway 遷移仍是唯一可執行結構描述權威來源）在基準
版本真實執行 Flyway 遷移鏈至已填入資料基準，插入代表性權威/領域
資料後以真實遷移鏈升到最新結構描述。代表性語意邊界（依
遷移語意轉折點，非 O(N²) 全排列）：**V18**（CJK 之前 投影時期，V19 重建
FTS + V20～V29 全鏈）、**V24**（向量嵌入之前世代帳本，V25～V27）、**V27**
（圖譜之前生命週期，V28）、**V28**（版本化之前 ChunkingPolicy 回填，V29）。
V34（正規化政策版本 columns）無獨立基準——所有既有邊界升級後皆須滿足
V34 回填語意（全部歷史列為 `normalization-policy-v1-current`，不得假裝 V2 目前）。
不宣稱 oldest-支援 support 窗口（目前無正式 released 基準政策）。

關卡（每個邊界）：權威資料 preservation 以由應用程式持有穩定身分
+ 權威欄位清單驗證（工作區/setting/文件/抽取ed 內容/來源片段/
處理工作/紀錄/分析/候選項/提案/wiki 草稿/發布操作/知識頁面；
衍生列順序、廠商識別字、RID、transient timestamps 一律不是 equality 權威來源）；
工作區隔離（外部工作區文件不洩漏）、soft-delete/狀態/來源追溯語意不因
回填漂移；衍生 projections 不假目前——FTS 由 V19 重建 後身分清空
（確定性重建訊號）且同步/重建狀態的投影_版本回填為
`cjk-bigram-v1`、向量嵌入就緒狀態的歷史 READY 列保留為舊版基準但無虛構
操作歷史/快照 token（目標/applied 世代 = 0）、圖譜生命週期不得因
遷移發明 READY 列、V29 把全部歷史來源片段回填為 `chunk-policy-v1-current`（無
默默混用，過期政策掛鉤回空）、V34 把全部歷史 `source_chunk`/`document_抽取ed_content`
列回填為 `normalization-policy-v1-current`（正式環境 V2 預設下 honest 過期，
過期正規化掛鉤非空；不得假目前）；重複 migrate idempotent（第二次 migrate
`migrationsExecuted = 0` 且清單 byte-identical，破壞性回填不得重跑）。應用程式層級讀取器對非空歷史狀態也有關卡：V24 的舊版 READY
就緒狀態列經正式環境 `EmbeddingProjectionReadinessRepository` 讀出後目標/applied
世代為 0 且無快照 token（虛構歷史禁令的應用程式層級證明）。V28
的READY 生命週期列是 SQLite 歷史狀態（結構描述關卡保留其語意）；「服務提供者投影
不存在時不得假 READY」的應用程式層級防護由 smoke 的 `readiness()` NOT_READY關卡
（空生命週期）與 ADR 0010 的權威指紋重新驗證契約持有；測試資料
的 vault Markdown 與權威雜湊es 自洽（權威內容讀取不失敗時關閉），
健康狀態的語料語意為語料固定版本斷言。
`persistence.HistoricalUpgradeSmokeIntegrationTest`（整合層、
`@DynamicPropertySource` 綁定測試資料 DB）以最新應用程式邊界對最高風險的 V18
邊界做開啟/讀取 smoke：工作區可安全開啟、文件/來源片段/published wiki
權威讀取可用、來源片段政策掛鉤回空、正規化列為 v1 基準且在 V2 預設下
honest 過期（過期正規化掛鉤非空直到 re-抽取）、FTS 空投影查詢不炸且
`GET /api/v1/search/index/health` 回 `REBUILD_REQUIRED`（不假健康）、向量嵌入
就緒狀態不得被發明、圖譜就緒狀態不得宣稱 READY（直到明確重建）、啟動
Flyway no-op + 二次 migrate no-op。

挑戰案例已內建為關卡：已填入資料列通過全部 中介 遷移（遷移
鏈真跑，不載入最新結構描述跳過）；新 constraint 對已填入資料資料的相容性由
population+遷移成功證明；回填語意由清單+投影斷言鎖定；無 binary
測試資料（不會測試資料/遷移漂移）；timestamps/RID 不進 equality（假失敗防護）；idempotent
二次斷言防破壞性回填重跑。

受影響測試與完整關卡：

```bash
mvn -Dtest='HistoricalUpgradeMatrixIntegrationTest,HistoricalUpgradeSmokeIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 服務提供者外傳透明度測試責任（#323）

`ai.provider.ProviderEndpointSecurityPolicy.classify`（#281 傳輸政策的延伸，不另造
第二套端點安全邏輯）持有目的地 classification 語意（單元層）：loopback
http/https 一律 `LOCAL_LOOPBACK`（主機為準，hostname 前綴 localhost 不是 loopback）、遠端
https 為 `REMOTE_SECURE`、遠端 http 僅在明確明確選入時為
`REMOTE_INSECURE_OPT_IN`、無明確選入的遠端 http 與格式錯誤/userinfo/查詢/片段
端點一律 `UNAVAILABLE_OR_INVALID`（揭露不得與傳輸政策不一致）。
`ai.provider.ProviderEgressServiceTest`（單元層）持有描述子邊界：停用服務提供者
為 `DISABLED` 且無任何外傳 category、回答與向量嵌入的資料-category 揭露
各自準確（回答：question 文字／已准入證據衍生上下文表示／
instruction 上下文／世代 settings／服務提供者回應中繼資料；向量嵌入：僅選定
輸入表示）、政策無效設定不宣稱任何資料 category、描述子絕不含
API 金鑰／原始端點／祕密-bearing URL／路徑；URL-like/路徑-like/多-line 的
顯示欄位值視為 operator 誤配置並丟棄；混合回答/向量嵌入目的地（案例 6）
各描述子分別表述，UI headline 以最嚴重目的地呈現。

`system.SystemStatusControllerTest`（整合層，轉接器 slice）持有
`GET /api/v1/system/ai-provider-egress` 的 REST 契約：allowlisted 欄位（purpose/
destinationClass/providerType/modelDisplayName/egressCategories）、停用時可為空
中繼資料、負向 洩漏 斷言（無 http/金鑰/token/路徑/baseUrl）與服務失敗的型別化
錯誤不含例外/原始細節。`system.ProviderEgressIntegrationTest`（完整上下文，
整合層）以 real `ProviderEgressService` + real 設定驗證接線（預設
設定兩個邊界皆 `DISABLED` 且無任何服務提供者細節）。執行界限的「本次是否
實際呼叫服務提供者」由 #310 的 `ProviderUsageStatus`（`NOT_ATTEMPTED`／`AVAILABLE`／
`UNAVAILABLE`）持有，設定層級描述子（本契約）與執行層級事實
分開呈現；設定層級揭露不得偽裝成執行事實，服務提供者 tokens
不可用維持 null/型別化語意。Browser：`ask-ui.test.mjs`（Node 內建執行器，PR
快速工作）持有外傳 indicator 契約——本機／遠端 secure／遠端 insecure 明確選入／
停用的標籤與類別（不只顏色；insecure 以雙倍邊框+警示記號醒目）、細節只渲染
安全文字（無端點/憑證）、揭露不可得時顯示可見警告且永不擋提問（#766）、每次 submit 後
重新整理（服務提供者切換後不保留過期目的地）、UI 模組的唯一非提問端點僅限
唯讀 `system/ai-provider-egress`。

受影響測試與完整關卡：

```bash
node --test src/test/js/ask-ui.test.mjs
mvn -Dtest='ProviderEndpointSecurityPolicyTest,ProviderEgressServiceTest' test -Pfast
mvn -Dtest='SystemStatusControllerTest,ProviderEgressIntegrationTest,AskApiIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 第二階段重新排序正式環境採用測試責任（#326）

`rag.SecondStageRerankPolicy`（版本化、確定性、與服務提供者無關）為正式環境
第二階段重新排序邊界：政策只重新排序已完成權威來源/現行性資格判定的
權威證據（`RerankResult` 為 ordered view；身分集合/引用來源/內容雜湊/
來源追溯不可變），不得執行檢索/遍歷/權威來源讀取/服務提供者呼叫，不得接收
廠商 id/RID/原始分數；`RerankStatus`（`APPLIED`／`NO_OP_INSUFFICIENT_CANDIDATES`／
`NO_OP_UNSUPPORTED_SHAPE`）與 `RerankNoOpReason` 是型別化適用性/no-op 語意。正式環境
政策：`rerank-policy-v1-noop`（回復目標）與 `rerank-policy-v1-exact-anchor`
（#316 勝出者的正式環境化；精確 technical-token/標題錨點主導、CJK bigram 次之、
plain 覆蓋最後、平手裁決回由應用程式持有基準順序；政策自身的身分集合
honesty 關卡 + 執行器的不變條件重新驗證雙層防護——政策輸出改變身分集合或
執行期故障時確定性備援回基準順序並型別化 no-op）。
`rag.SecondStageRerankService`（執行邊界）對每次政策輸出重新驗證阻擋性
不變條件（身分集合完全相同、無復活/丟棄/重識別），`rag.SecondStageRerankPolicyRegistry`
（`km.rag.rerank.policy-version`，env `KM_RAG_RERANK_POLICY_VERSION`）未知/重複/空白
快速失敗；回復即切回 noop 版本，不需重建任何投影。

`rag.SecondStageRerankServiceTest`（單元層）持有執行器邊界：noop 回復目標、
型別化 no-op、精確錨點重新排序與身分不變條件、惡意政策/執行期故障的
型別化備援、登錄表快速失敗。`rag.RerankPolicyWiringIntegrationTest`（完整上下文）
驗證正式環境預設接線（adopted `rerank-policy-v1-exact-anchor` + noop 回復目標
保持註冊）。`rag.RerankEvaluationIntegrationTest` 擴充正式環境政策採用迴歸：
正式環境邊界（登錄表 + 執行器）以 #316 語料重跑正式環境檢索 output，
阻擋性關卡（身分/禁止/圖譜排名保留/精確詞元保護/確定性）對
正式環境政策成立（正式環境執行的圖譜新增關卡與一致性關卡皆為 已強制執行
違規；本語料的圖譜新增身分在基準窗口外由語料窗口
觀察如實記錄，發現 reachability 由 #280 持有），且正式環境排序與 #316
評測勝出者 **逐查詢完全一致**（一致性關卡）。`ai.answer.AnswerContextCompactionRebaselineTest`（單元層）為 #308
re-基準關卡：reranked 封裝順序對每個語料案例的 supporting-fact 保留不得
低於 no-重新排序基準（逐案例 no-迴歸；#308 強制下限由壓縮候選項
關卡本身持有，組裝器截斷語意不因採用改變），且重新排序只改順序不改 per-區塊
身分/雜湊/來源追溯/內容語意。

執行中繼資料：`AskExecutionMetadata`/`AskApiResponse.ExecutionMetadata` 的新增式
型別化欄位（`rerankPolicyVersion`／`rerankStatus`／`rerankNoOpReason`；APPLIED 無 no-op
原因、no-op 必帶原因、版本為安全 identifier、服務提供者結果不可變 copy 保留
重新排序中繼資料）；`ai.ask.AskService` 的提問路徑在權威來源/現行性資格判定後
、上下文封裝前套用作用中政策（檢索側終端/交接現行性防護仍是
該 consumption 窗口的權威——重新排序是純記憶體內重新排序，不新增窗口 gap、無默默
回填可能）。無新公開檢索模式、無原始分數 blending、無 cross-encoder/
遠端 reranker、無 Browser 滑桿；`context-policy-v1-current` 基準語意不變，
`EXTRACTIVE` 壓縮未被啟用。量測（#326 採用）：#316 正式環境一致性 0.8833 平均
MRR（與評測勝出者逐查詢一致）、#308 re-基準逐案例零迴歸、
精確錨點額外負擔為純 Java 運算（量測 ~4–7ms/語料執行）、zero 模型產物。

受影響測試與完整關卡：

```bash
mvn -Dtest='SecondStageRerankServiceTest' test -Pfast
mvn -Dtest='RerankPolicyWiringIntegrationTest,RerankEvaluationIntegrationTest' test -Pintegration
mvn -Dtest='AnswerContextCompactionRebaselineTest,AskServiceTest' test -Pfast
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 唯讀本機 MCP 轉接器測試責任（#327／#330）

`mcp.McpServerController`（`POST /api/mcp`）是唯讀第一、僅本機迴路的 MCP
Streamable HTTP 轉接器。目前 `2026-07-28` 使用無狀態 `server/discover`／`tools/list`／
`tools/call`（現代時期明確拒絕 `ping`／`初始ize`）；有界舊版 `2025-06-18` 才使用 初始ize/初始ized 流程。兩個時期由
`McpProtocolVersions` 單一權威來源明列，不共用隱藏工作階段狀態；自訂編解碼器採用
決策為 `KEEP_CUSTOM_CODEC`，完整證據與重評門檻見
`docs/development/issue-330-mcp-transport-compatibility.md`。本版無 SSE 串流；伺服器直接回
JSON 回應。**MCP 是另一個轉接器，不是新的
權威來源**：工具委派既有應用程式契約的共用應用程式邊界（SystemStatus/
搜尋/RetrievalInspector/SourceLocator/提問——提問經 `ai.ask.AskApplicationService`，
檢視器經 `web.RetrievalInspectionMapper`＋`rag.RetrievalInspectorService`；見 #331 節），
不建第二套檢索/提問處理流程；MCP 不直接
操作 SQLite/FS/ArcadeDB/sqlite-vec/服務提供者端點/金鑰。

安全／驗證排序固定：精確主機/Origin loopback 防護 → 已啟用/token → 媒體語意 →
解碼後本體硬上限 → JSON 抽取 → 協定時期/header-本體一致性 → 派送。整個 HTTP 伺服器
已綁 127.0.0.1（application.yml）——無遠端綁定路徑；來源缺少時允許 CLI/desktop，存在時只
接受結構合法的 localhost/127.0.0.1 來源；主機只接受精確 localhost/127.0.0.1（可帶合法介面埠）；
驗證 token 為後端僅設定（`app.mcp.enabled`/`app.mcp.auth-token`，
env `MCP_ADAPTER_*`），**失敗時關閉**——unconfigured 轉接器對任何本體確定性回
503 `MCP_DISABLED`（永不抽取本體），token 以常數時間比較（`MessageDigest.isEqual`）、
錯誤 token 401 且不回顯 token；請求本體硬上限（`app.mcp.最大值-body-bytes`，預設
256 KiB）由請求 stream只讀界限 + 1 位元組強制執行；格式錯誤 JSON 為型別化
`INVALID_REQUEST`。POST要求 JSON 內容型別，Accept明列 JSON與SSE；GET/DELETE回 `405 Allow: POST`；
現代通知失敗時關閉，舊版 `notifications/初始ized`回 202/no 本體。
傳輸錯誤封裝（#345／#350）：401／403／503／415／406／413 各關卡的決策順序不變，
錯誤封裝於本體可解析時以有界盡力而為讀取回填請求 id（不派送、
不增加讀取上限）；回填與正常請求驗證共用單一 JSON-RPC id classifier
（`McpJsonRpc.classifyRequestId`）——字串與任何 JSON 數字 id 可回填（回顯原值；
#358：兩個支援時期結構描述均 `RequestId = string | number`，小數／指數
id 為合法且以精確 BigDecimal 值原樣回填，無截斷／double round），
布林／物件／陣列／明確-null id 一律收合為 `id: null` 且
結構化內容不反射進回應；over-界限截斷、抽取錯誤、根目錄 non-物件亦維持
`id: null`。

工具介面（`mcp.McpCapabilityManifest`）：`km_status`／`km_search`／`km_retrieval_inspect`／
`km_source_locator`／`km_ask`／`km_wiki_read`——全部唯讀（無權威內容變更、無重建/修復、無
設定變更；未知工具名稱自 #335 起為協定層 `InvalidParams` `-32602`，
不再有寫入工具備援）；註解是用戶端提示
而伺服器強制真正邊界。搜尋/檢視器/定位器/提問完全重用既有 DTO 投影
（SearchResult/RetrievalInspectionResponse/SourceLocator/AskApiResponse——REST 與 MCP 零
漂移，無第二條路徑）。提問的外傳揭露重用 #323 `ProviderEgressService` 的
設定層級 descriptors（標示為 `CONFIGURATION`）＋ #310 執行層級
`ProviderUsageStatus`（標示為 `EXECUTION`；`NOT_ATTEMPTED` 不誤報為已外送）。

`mcp.McpServerContractTest`（停用模式，整合層）：有效傳輸上的任何本體均
失敗時關閉 `MCP_DISABLED` 無 token洩漏；無效來源先於停用/本體抽取回 403。
`mcp.McpEnabledModeContractTest`（已啟用模式 + `@DynamicPropertySource` token）：持有版本化
現代/舊版傳輸層契約、無狀態重複、版本/方法/名稱/meta 一致性、Base64 名稱、發現、
通知/媒體/GET/DELETE、精確主機/Origin與後綴攻擊、驗證/本體界限排序、六個唯讀工具、
未知寫入-like 工具、安全錯誤/外傳無跨請求滲漏等確定性/離線迴歸。

受影響測試與完整關卡：

```bash
mvn -Dtest='McpServerContractTest,McpEnabledModeContractTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## MCP 共用應用程式邊界與轉接器相依防護測試責任（#331）

`ai.ask.AskApplicationService` 是 REST 與 MCP 共用的提問應用程式邊界：嚴格請求
抽取（`AskApiRequest.fromJson` 規則）、`AskService` 編排委派、`AskResult`→
`AskApiResponse` 安全投影、`FAILED`→`AskApiException` 型別化對應四者各只有一份
實作。`AskController` 與 `mcp.McpToolExecutor` 都只呼叫此邊界再各自套用傳輸
封裝（REST `ApiResponse`／MCP JSON-RPC 結果），不互相呼叫轉接器；`AskService` 仍是
唯一編排權威來源。`web.RetrievalInspectionMapper`（pure static：嚴格查詢
驗證＋安全報告投影，逐字搬移自控制器）同理被兩轉接器共用；
`RetrievalInspectorService` 仍是唯一執行路徑。MCP 提問承載內容為 `AskApiResponse`
本體（不再含 `ApiResponse` HTTP wrapper）；外傳 EXECUTION 行改從 `AskResult`
應用程式物件讀取（`executionMetadata().contextDiagnostics().providerUsageStatus()`），
不再經 REST 回應物件。

`mcp.McpAdapterDependencyGuardTest`（單元層）為可執行架構防護：掃描
compiled 正式環境 classes 的 constant 池（含描述子-已嵌入 型別），斷言 mcp
套件不引用任何 `@RestController` 類別、且 `@RestController` 不引用 mcp 套件——
註解-based（改名控制器名稱無法繞過），掃描失敗即測試失敗。防護已以臨時違規
import falsify 驗證會 fire。

`mcp.McpAdapterParityTest`（單元層）以受控 doubles 驗證 REST↔MCP 應用程式欄位
一致性（非 JSON 位元組等價）：已回答提問全欄位相等＋引用來源/順序＋執行
中繼資料（含重新排序欄位）＋`NOT_ATTEMPTED`/`UNAVAILABLE` 外傳行；no-證據兩側同為
`INSUFFICIENT_EVIDENCE`；服務提供者失敗同一 `AskFailureType` 且兩側封裝各自正確、
祕密不洩漏；無效模式同訊息拒絕；檢視器不足/已降級報告全等；
未知來源片段同為型別化 `NOT_FOUND` 無存在性洩漏；封裝分離（MCP 承載內容無 `data`、
REST 承載內容無 MCP 封裝欄位）。
`mcp.McpAdapterParityIntegrationTest`（整合層，真實堆疊＋最小測試資料）驗證
正式環境接線下的一致性：證據-bearing 檢視器報告全等＋finalEvidence 內容、
圖譜停用降級診斷全等且非健康、停用服務提供者提問同一失敗
型別、狀態工具委派一致。

受影響測試與完整關卡：

```bash
mvn -Dtest='McpAdapterDependencyGuardTest,McpAdapterParityTest' test -Pfast
mvn -Dtest='McpAdapterParityIntegrationTest,AskApiIntegrationTest,RetrievalInspectorApiTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## MCP 舊版協商、逐時期登錄與 Tier-1 SDK 一致性測試責任（#334）

舊版 `初始ize` 採反向提案協商（MCP 2025-11-25 生命週期）：requested 在
`LEGACY_SUPPORTED` 內即回顯，否則回伺服器最新支援舊版修訂版（現為 `2025-06-18`）
由用戶端決定接受或斷線；缺失／空白版本才型別化 `-32022`。版本權威來源已拆分：
`MODERN_SUPPORTED` 只供 `server/discover` 廣告（不含舊版修訂版），
`LEGACY_SUPPORTED` 只供 `初始ize` 協商，`ALL_SUPPORTED` 只出現在錯誤
診斷；`server/discover` 回 `["2026-07-28"]`。方法 availability 由逐時期登錄表
明示（現代：`server/discover`、`tools/list`、`tools/call`；舊版：`初始ize`、
`notifications/初始ized`、`ping`、`tools/list`、`tools/call`）——現代 `ping`／`初始ize`
與舊版 `server/discover` 確定性拒絕，不再經共用 switch 意外成功。主機/Origin／
驗證／本體界限／標頭一致性／唯讀邊界語意不變。

`mcp.McpProtocolVersionsTest`（單元層）鎖定時期 partition（不相交、精確值、新增
修訂版必須明確指定時期）、協商回顯／反向提案／失敗時關閉與逐時期
方法登錄表。`McpEnabledModeContractTest` 持有傳輸層層迴歸：舊版回顯、
`2025-11-25`／`2024-01-01` 反向提案、缺失版本型別化拒絕、discover 無舊版
修訂版、現代 ping 拒絕且舊版 ping 不回歸。

固定版本 Tier-1 SDK 即時互通（`@modelcontextprotocol/sdk@1.30.0`，最新已發布舊版時期
用戶端）：`src/test/js/mcp-sdk-interop.test.mjs` 以 `MCP_SMOKE_URL`／`MCP_SMOKE_TOKEN`／
`MCP_SDK_PATH` env 驅動，無 env 時 self-略過（不進必要 CI 關卡）。重現步驟：
`npm install --prefix <scratch> @modelcontextprotocol/sdk@1.30.0`、
`MCP_ADAPTER_ENABLED=true MCP_ADAPTER_AUTH_TOKEN=<token> java -jar target/*.jar`、
設 env 後 `node --test src/test/js/mcp-sdk-interop.test.mjs`。已驗證 7/7：
反向提案上傳輸層、SDK connect 接受、工具/清單六工具、`inputSchema` 物件、
`tools/call`、舊版 ping、未知工具以 JSON-RPC `-32602` 錯誤封裝回絕（SDK 用戶端
呈現為已拒絕 promise，`error.code === -32602`；#335 起未知工具屬協定層
`InvalidParams`，不再以工具層 `isError` 呈現）。現代面由 #340 的 v2 測試架構
持有（`src/test/js/mcp-modern-interop.test.mjs`，固定版本 `@modelcontextprotocol/client@
2.0.0`）；`CUSTOM_CODEC_CONFORMANCE = FULL GO`（見 issue-330 決策記錄）。

受影響測試與完整關卡：

```bash
node --test src/test/js/mcp-sdk-interop.test.mjs
mvn -Dtest='McpProtocolVersionsTest' test -Pfast
mvn -Dtest='McpServerContractTest,McpEnabledModeContractTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## MCP 工具輸入契約與結構描述／驗證器單一權威來源測試責任（#335）

`tools/list` 的 `inputSchema` 與 `tools/call` 的執行期驗證由同一個
`mcp.McpToolInputContract`（逐工具欄位清單：`McpFieldContract`）產生，兩者不得分歧：
結構描述投影（`type`／`最大值Length`／`minimum`／`最大值imum`／`enum`／`required`／
`additionalProperties: false`）與嚴格驗證器都從同一份欄位清單派生。驗證
失敗時關閉且無 coercion：STRING 只接受 JSON 字串（碼點量測），INTEGER 只接受
JSON 整數且必須能轉換為目標型別（`int`/`long` 溢位、小數、數字字串、布林一律
拒絕）；未知欄位（`additionalProperties: false` 已強制執行，含 `km_status`的任意參數與
`km_ask`的未刊登欄位）、缺漏必要、空白必要、enum 拼寫錯誤、界限違規全部在
MCP 邊界拒絕，不會觸發搜尋／檢視器／定位器／提問執行。訊息對操作者安全：
僅有界欄位名稱 + 規則文案（與被重用的應用程式契約對齊：
`retrievalMode is invalid`、`size must be between 1 and 200`、
`documentId must be positive`、`page must be >= 0`、
`must not exceed N Unicode code points`），不攜帶原始 JSON／路徑／例外。
`km_search` 的 `corpus`/`pageType` 自 #341 起為權威精確 enum（`wiki` 等別名
不再接受；REST／搜尋應用程式層的大小寫不敏感 正規化維持既有
行為，不屬 MCP 已宣稱 結構描述的一部分）；`mode`/`retrievalMode` 為精確案例
enum；預設只用於欄位缺席（存在空白視為值而驗證，enum 空白即無效）；
必要字串的非空白規則由結構描述 `pattern`（ECMA 空白字元集合）與執行期
同一字元集共同表達。未知工具名稱屬協定層
`InvalidParams` `-32602`（現代時期 HTTP 400、舊版時期 HTTP 200 JSON-RPC 錯誤
封裝；Tier-1 SDK 伺服器行為一致），不再回 `UNSUPPORTED_TOOL` 結果封裝；
自 #341 起 known 工具的結構性／inputSchema 驗證失敗亦走同一協定
錯誤層（現代 HTTP 400、舊版 200 封裝，在 handler／應用程式服務執行
前；控制器先驗證再呼叫 `executeValidated`，執行器保留 defensive re-驗證）；
genuine 執行／business 失敗（檢索不可用、服務提供者失敗、來源
not-found、執行期領域驗證）維持工具層 `isError` 語意。
`McpToolError.UNSUPPORTED_TOOL` 已移除（遺留 `IllegalStateException` 失敗時關閉
內部不變式）。

`mcp.McpToolInputContractTest`（單元層）持有結構描述↔驗證器同一性（描述子
結構描述 ≡ 契約結構描述）、無 coercion、界限/enum/必要、預設值/正規化、
安全名稱遮蔽，以及執行器「無效輸入不觸發任何應用程式服務」
（Mockito verifyNoInteractions）。`McpEnabledModeContractTest` 持有傳輸層層：現代
工具/清單結構描述形狀（型別化 properties、必要、最大值Length、enum、預設、
additionalProperties:假）、現代未知工具 400+`-32602`、舊版未知工具 200
JSON-RPC `-32602` 封裝。

已知的宣稱面偏差（失敗時關閉方向，重評 Tier-1 現代用戶端發布後再議）：
（1）`最大值Length` 以 Unicode 碼點計量——固定版本一致性驗證器
（networknt `MaxLengthValidator`）同為碼點，兩邊一致；此註記僅針對
通用用戶端側檢查（JSON 結構描述標準單位是 UTF-16 程式碼 units）；（2）`corpus`/`pageType` 的大小寫別名路徑已於
#341 移除（MCP 面改為權威精確 enum；REST 層正規化不變，不屬 MCP
結構描述的一部分）；（3）`question` 的 4000 cp 上限在移除前量測（REST 契約移除後量測），
MCP 面較嚴；（4）known 工具的結構性無效參數（型別錯誤、未知欄位）依本轉接器既有
自訂分類法回工具層 `INVALID_REQUEST`，official SDK 伺服器對此類也回
協定層 InvalidParams——缺失/空白 `params.name` 維持既有 `-32600`；
（5）現代時期未知工具自 #340 起以 HTTP 400 呈現（v2 傳輸只解析 400
封裝；spec 只對未知方法強制 404；決策更新於 issue-330 doc）。

受影響測試與完整關卡：

```bash
mvn -Dtest='McpToolInputContractTest,McpAdapterParityTest,McpProtocolVersionsTest' test -Pfast
mvn -Dtest='McpServerContractTest,McpEnabledModeContractTest,McpAdapterParityIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 完成程式碼審查證據（#336）

規範權威來源是 `AGENTS.md` §3「完成程式碼審查關卡」；本節只定義稽核
證據的格式與存放，不另立相異規則。

稽核在合併後、關閉 Issue 前（或進入下一 Sprint／故事前）執行，對象是最新
`main` 的 actual 程式碼，不是 PR 本體或測試計數。結論以下列格式記錄於原 Issue
comment，且該 comment 必須存在於關閉之前（關閉由稽核決策驅動，不由合併
的關鍵字驅動；PR 本體已禁 closing 關鍵字，見 AGENTS.md §3）；有
corrective/stabilization follow-up 時，結論同時連結至新 Issue：

```text
Completion Audit
- Latest main SHA:
- Reviewed merged PR(s):
- Production files reviewed:
- Test files reviewed:
- AC ↔ Code ↔ Test gaps:
- Architecture/security residuals:
- External conformance evidence (if applicable):
- Required CI:
- Decision: FULL GO / CONDITIONAL GO / NO-GO
- Follow-up Issues:
```

撰寫要求：`AC ↔ Code ↔ Test gaps` 須逐條阻擋性 AC 給出
AC → implementation location → 可執行測試/證據三元組，缺一即不可判
FULL GO；`Architecture/security residuals` 須明確寫「無」或列出殘餘與處置
（另開 Issue 編號或接受理由），不得以「已審查」一語帶過。`Decision` 為
CONDITIONAL GO 時必須同時記載限制範圍；安全／正確性／外部-conformance
類殘餘不得判 FULL GO。

逐 AC 證據列（L3＋／正確性-sensitive 建議；L1／L2 不強制）：`AC ↔ Code ↔ Test gaps`
可以下列表格表達，每列為 `AC-ID | PASS／FAIL／UNVERIFIED | observation | evidence source`
（詳細契約見 `criterion-evidence-可追溯性.md` §2～§6）。`observation` 須寫實際觀察內容；
`evidence source` 優先為來源差異／精確 lines、可執行測試、CI 工作／執行、API re-fetch／
事後條件、screenshot／browser 觀察、發布產物檢查碼／清單、新鮮儲存庫稽核。
`agent 說已完成`、`tool call 回 success`、`PR merged` 本身不得計為證據；變更／UI／外部
側 效果 須另有 事後條件 觀察；L4／L5 須揭露驗證器是否為新鮮／模型獨立。
`UNVERIFIED` 不得判 `FULL GO`。

Retrospective 依據：#327（PR #329）完成報告＋完整測試全綠後，實際程式碼
稽核發現 MCP 目前-spec／安全 gap 而產出 #330（協定／傳輸修正）與
#331（轉接器分層共用邊界）；#330（PR #332）全綠後，再次由實際程式碼
稽核發現舊版協商／逐時期 conformance 問題（→ #334）與工具/清單
結構描述／執行期驗證漂移（→ #335，後由 #341 收斂為精確驗收與
協定錯誤層）。
兩次的共同模式是測試鎖住了過粗或錯誤的契約（存在性而非語意），只有打開 actual
差異＋core 程式碼＋測試 implementation 才能看見——這正是本關卡要求調和
三元組與「測試是否鎖錯契約」檢查的原因。

## MCP 精確契約接受與無效參數協定層測試責任（#341）

#335 留下兩個可執行漂移，#341 關閉：

1. Enum 驗收不等價（已宣稱 ⊂ 執行期）：`corpus`／`pageType` 的
   `caseInsensitive` 別名路徑已移除——`McpFieldContract` 不再有
   `caseInsensitive` 欄位（結構上無法再引入結構描述表達不了的別名）；MCP 外部
   契約只接受權威精確值，REST／搜尋應用程式層的既有
   正規化不動（`SearchCorpus.from`、`validatePageType` 照常正規化，收到的已是
   權威值）。
2. 空白／預設語意：預設只用於欄位缺席；存在值（含空白）一律驗證。
   選用 enum 的空白（`""`、`"   "`）因不在 enum 內而無效，不再默默套預設；
   必要字串的非空白規則由結構描述 `pattern` 與執行期同一 ECMA
   空白字元字元集（`McpToolInputContract.NON_BLANK_PATTERN`，WhiteSpace＋
   LineTerminator；astral 字元在兩邊皆為內容）共同表達；明確 JSON 空值視為
   存在值（型別不合即無效），只有缺席才套預設。
3. Long／int 型別上限屬 已宣稱 契約的一部分：無明確 最大值 的 long 欄位補
   `最大值imum: 9223372036854775807`，intRange 無 最大值 者補 `最大值imum: 2147483647`
  （執行期以 `canConvertToLong`／`canConvertToInt` 執行；`McpFieldContract`
   constructor 對 misdeclared 預設快速失敗：enum/range/碼點違規與
   必要+預設一律 `IllegalArgumentException`）。
4. 錯誤層：結構性／inputSchema 驗證失敗在控制器 routing 層
   即轉為 JSON-RPC `-32602`（現代 HTTP 400——工具存在而參數不合法；舊版 HTTP 200
   封裝供已發布 Tier-1 用戶端解析為已拒絕呼叫），handler／應用程式
   服務不執行（`executeValidated` 只收已驗證參數；`execute` 保留 defensive
   re-驗證供直接呼叫者）。`isError=true` 只保留給通過結構性驗證後
   的執行／business 失敗；缺失／空白 `params.name` 維持既有 `-32600`。

`mcp.McpToolSchemaParityTest`（單元層）以固定版本 real 驗證器
（`com.networknt:json-schema-validator:1.5.9` 測試範圍，2020-12 dialect）對每個
代表性測試資料同時執行 generated `inputSchema` 驗證與
`McpToolInputContract.validate()`，assert 驗收／拒絕一致：大小寫／混合
enum、空白 enum、缺失選用＋預設、必要空白字串（含 NBSP／BOM／FS／NEL
等 ECMA 邊界字元）、Unicode 最大值Length 邊界（含 surrogate pair 在 256／4000 上下）、
整數 min／最大值／溢位（含 2^63）、額外 屬性、空值／小數／錯誤型別、
non-物件 arguments。`McpEnabledModeContractTest` 新增傳輸層層：known 工具錯誤
型別／缺失必要／enum typo 在現代回 400+`-32602`、舊版回 200 封裝
且無 `isError`；structurally 有效但執行期失敗（不存在來源片段）兩時期皆維持
工具層 `isError`。`mcp-sdk-interop.test.mjs` 新增無效-arguments 案例
（舊版用戶端收到已拒絕 promise，`error.code === -32602`）。

一致性的精確邊界（`McpToolSchemaParityTest` 以 equality 斷言，無已知
驗收集合例外）：（）整數欄位採 JSON 結構描述 2020-12
mathematical-整數語意（#348）：傳輸層以精確 BigDecimal 解析浮點（
`McpJsonRpc` `USE_BIG_DECIMAL_FOR_FLOATS`），整數-float 表示（`2.0`、
`1e2`、`-0.0`）與裸整數同集、兩平面同判；真 小數（含
`1.0000000000000001` 這類會被 double round 掉的值）與超過 int/long 的 整數
表示（`9223372036854775808.0`）兩平面同判拒絕——精確轉換、無
截斷、無 溢位。固定版本 networknt 1.5.9 的 `最大值imum` 比較在極大指數
DecimalNode（約 1e100 以上）有 upstream 缺陷（會 over-accept），該範圍不在
一致性測試資料內，執行期的失敗時關閉行為（`size:1e300` → `-32602`）由
單元／傳輸層測試鎖定——執行期從不接受結構描述判無效者的不變量仍成立；
（b）根目錄 `arguments: null`：視為存在 mistyped 值，
兩邊同判無效（Java-null／缺失仍視為缺席）；（c）FS-僅（U+001C）等 ECMA
非空白控制字元：結構性兩邊同判有效，應用程式層（`isBlank`）拒絕時走
工具層 `isError`（分類法允許的執行期領域驗證）；（d）傳輸層層用
validate→`-32602`，`McpToolExecutor.execute()` 的 defensive re-驗證維持
工具層 `isError`（僅直接呼叫者可見，傳輸層不經過）。外部 sender 注意：`wiki`／
`Wiki`／`concept`／padded enum 自 #341 起為 `-32602`，不再靜默正規化。

受影響測試與完整關卡：

```bash
mvn -Dtest='McpToolInputContractTest,McpToolSchemaParityTest,McpAdapterParityTest' test -Pfast
mvn -Dtest='McpServerContractTest,McpEnabledModeContractTest,McpAdapterParityIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## Tier-1 SDK v2 現代即時互通與編解碼器 FULL GO（#340）

`src/test/js/mcp-modern-interop.test.mjs`（固定版本 `@modelcontextprotocol/client@
2.0.0`，env 驅動、無 env self-略過，不進必要 CI 關卡；重現步驟見檔頭）以 official
v2 用戶端對即時伺服器執行現代傳輸層：`auto` 選 `modern`（`getProtocolEra()`
證明）、`pin: '2026-07-28'` 連線、`listTools` 六工具、`km_status`／`km_search`／
`km_retrieval_inspect` 成功（with-args 成功需先經 REST 建 scratch 工作區，檔頭有
reproducible 命令）、未知工具與無效 arguments 皆為型別化 `-32602`
拒絕、`ping` 非法（用戶端端拒絕）、重複無狀態、固定不存在修訂版 loud
拒絕，以及同一用戶端對舊版僅替身測試資料的舊版備援（時期證明＋
替身工具可列）。舊版面沿用 `mcp-sdk-interop.test.mjs`（v1.30.0）既有證據，
#340 已重跑確認無回歸。

Official conformance 執行器評估：穩定 `@modelcontextprotocol/conformance@0.1.16`
無任何 `2026-07-28` 情境；`0.2.0-alpha.11` 雖有現代情境但為
prerelease 且無驗證 passthrough（強制 bearer 下全數 `AUTHENTICATION_FAILED`，
已實測）、工具呼叫情境綁定測試資料工具、能力情境針對未宣告
能力——故不採為關卡，現代外部證據由 v2-用戶端測試架構持有；穩定
執行器出現代情境＋驗證支援後重評。附帶觀察：傳輸錯誤封裝的
`"id": null` 被執行器傳輸層結構描述檢查標記（pre-existing，非 verdict blocker）。

受影響測試與完整關卡：

```bash
MCP_SMOKE_URL=http://127.0.0.1:8765/api/mcp MCP_SMOKE_TOKEN=<token> MCP_V2_SDK_PATH=<pinned v2 install>/node_modules node --test src/test/js/mcp-modern-interop.test.mjs
node --test src/test/js/mcp-sdk-interop.test.mjs
mvn -Dtest='McpServerContractTest,McpEnabledModeContractTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 受治理修復進入測試責任（#384）

修復是診斷項目經人類明確動作進入既有治理主幹的唯一合法路徑（診斷項目本身不是
authorization token）。契約要點：

- 合格性唯一權威來源為後端（`VaultRepairService`）：v1 僅
  `CANONICAL_CONTENT_INVALID`＋resolvable governed 血緣（來源提案
  reviewable、action CREATE|MERGE、證據非空、來源資料經真實 converter
  dry-執行可渲染、目標對 `hashActiveVaultFile` 可讀——缺失/symlink/非一般檔
  型別化拒絕 `TARGET_NOT_READABLE`，不產生死提案）可修；其餘程式碼型別化拒絕
 （ambiguous／語意／unreadable／重複／no-血緣）；Unicode 正規化
  不在 eligible 之列（#380 另開 Issue，不偷渡）。
- 指令只收權威 `knowledgeId`：變更當下重驗工作區、頁面列、
  re-lint 診斷項目（同一身分存在當前 `CANONICAL_CONTENT_INVALID` 診斷項目）、
  血緣；計畫與 去重 雜湊由當下診斷項目細節重建（失敗類別改變時以新
  細節產生新計畫供完整差異審視，不重播舊狀態）；無任何診斷項目→409
  `REPAIR_FINDING_STALE`、不合格→422 `REPAIR_NOT_ELIGIBLE`、外部／未知→
  404 `WIKI_PAGE_NOT_FOUND`（不洩漏存在性）；用戶端細節／路徑／文字不作權威來源。
- 還原語意：normalized 資料為來源拷貝（呈現 與來源同確定性
  保證），人類在預覽／差異看到目前-file vs regenerated 完整差異；
  草稿基準固定實際 drifted 位元組（`planWriteRepair` 專屬 file-雜湊快照，
  嚴格 MERGE 路徑不動——`rejectsMergeHashMismatch` 回歸鎖定）；發布樂觀鎖、
  idempotency、no-auto-發布維持既有語意。
- Idempotency：`(workspace, 去重_hash)` 部分 unique 索引（V31 建立採 V30
  重建模式；jOOQ 無新 column 故 codegen 不變）＋lost-競態回勝出者；
  REJECTED 提案不佔用索引（V32：索引 predicate 加 `status != 'REJECTED'`），
  被拒修復可重新提案為新 REVIEW 提案；Browser 重複提交防護。
- V31/V32 遷移測試鎖定重建 preserve（提案／證據／草稿／
  `publish_operation`／`publish_attempt` 列、兩套部分索引共存且 不相交、
  CHECK 拒絕未知種類、REJECTED 後同雜湊可重插）。
- Browser（`quality-ui.js`）：修復按鈕只讀後端 `repairEligible`（靜態斷言無
  程式碼矩陣、POST 唯一且本體僅 knowledgeId）；重複提交防護；201／200
  重複／409／422 型別化提示＋重讀權威 findings；無 innerHTML。

受影響測試與完整關卡：

```bash
mvn -Dtest='RepairProposalIngressIntegrationTest,RepairProposalMigrationTest,VaultLintApiIntegrationTest,WikiDraftApiIntegrationTest,AskProposalIngressIntegrationTest' test -Pintegration
node --test src/test/js/quality-ui.test.mjs
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 查詢轉換召回評測測試責任（#390）

查詢側語意轉換（rewriting／多查詢／HyDE）先採基準測試第一
評測；#390 本身不修改正式環境、不新增公開檢索模式，決策門檻為
GO TO ADOPTION ISSUE / CONDITIONAL GO / NO-GO / DEFER（完整方法論、結果與採用契約
見 `docs/development/issue-390-query-transformation-evaluation.md`）。契約要點：

- **範圍證明（來源層鎖定）**：#401 採用後，
  `rag.QueryTransformationScopeBoundaryTest`（單元）斷言 `AskService` 的 stage 順序固定為
  檢索(question 原樣) → 有界查詢轉換 → 重新排序 → 上下文投影；
  轉換必須透過由應用程式持有共用服務，且不得新增公開檢索模式、
  持久化或權威內容變更。#129 `cjk-bigram-v1` 仍是不需服務提供者確定性詞彙
  投影，不能與語意改寫混稱。
- **語料／測試資料**：`rag.QueryTransformationEvaluationCorpusV1`
  （`query-transformation-evaluation-corpus-v1`）逐字重用 #316 語料的 16 pages 與 15
  queries，另加 `multi-intent`／`no-evidence` 查詢 形狀；改寫測試資料
  （`query-rewrite-fixtures-v1`）為僅供評測擬真模擬（受保護候選／alt 措辭／
  unprotected 探針），方法論與 per-改寫 token-overlap 稽核在報告發布以供 bias 審查。
- **量測分離**：`rag.QueryTransformationEvaluationIntegrationTest`（整合）在
  與正式環境等價檢索堆疊（真 FTS＋確定性 embeddings＋真 ArcadeDB
  生命週期＋正式環境融合/預算/權威來源）上量測 ORIGINAL_QUERY vs SINGLE_REWRITE vs
  unprotected 探針（unlock 後含有界多查詢）：候選項世代池召回（經
  正式環境 `RetrievalInspectionCollector`，逐通道）與融合後窗口召回@8/MRR
  分開呈現；重新排序為重新排序僅且候選項中立，刻意不重套。
- **型別化未命中分類法**：`AUTHORITY_CURRENTNESS_REJECTION`／`FUSION_BUDGET_CROWDOUT`／
  `GRAPH_ONLY_REACHABILITY`／`CANDIDATE_GENERATION_LEXICAL_WORDING_MISMATCH`／
  `..._SEMANTIC_PARAPHRASE_MISMATCH`／`BACKEND_UNAVAILABLE_CONTRIBUTION`（診斷顯示
  模態不可用時強制附加）；權威來源拒絕與 no-證據不得歸因查詢
  不符。
- **阻擋性關卡**：禁止（過期/外部/已刪除）身分不得進入任何 variant 的
  post-資格判定證據；所有 surfaced 身分屬權威全集（外部連池
  都不得出現）；受保護候選項的 EXACT_TOKEN／圖譜新增保留；原始查詢
  永遠是第一個檢索輸入；扇出 ≤ 3 硬上限；四個備援情境
  （服務提供者不可用／格式錯誤／重複／over-limit）型別化備援且與
  原始查詢行為逐身分一致（不得誤譯 `INSUFFICIENT_EVIDENCE`）；兩次完整通過
  逐身分可重現。後端降級情境（移除向量嵌入投影）驗證未命中
  歸因不把後端問題誤歸因 wording。
- **Unlock ladder**：`MULTI_QUERY_BOUNDED` 僅在 SINGLE_REWRITE 有可重現召回增益
  （池或窗口）且零違規時量測；HyDE 於確定性 core 鎖定（測試資料
  pseudo-文件必然語料-crafted，需即時服務提供者 controlled 量測）。
- **判定語意**：池無增益但存在可重現融合後窗口召回復原（本輪：`property-token`
  0→1.0 召回@8，wording-不符觸發的 擠出 經受保護改寫的詞彙命中
  恢復）→ **CONDITIONAL GO**；unprotected 探針同步證實精確詞元保護為
  採用硬性要件。採用須另開 Issue：版本化政策、型別化適用性/no-op、
  精確詞元保護、硬性扇出、#323/#310 外傳揭露、檢索檢視器
  可觀察但非控制層、原始查詢可追溯、預設切換前重跑品質關卡＋即時
  量測＋不需服務提供者融合側 槓桿s 的成本比較。
- **報告**：`target/quality-reports/query-transformation-evaluation-v1.{json,md}`
  （被 Git 忽略執行期證據）；決策與理由記錄於報告與 issue 文件。

## 查詢轉換正式環境採用測試責任（#401）

#401 只建立預設停用的正式環境接縫；已啟用候選項是
`query-transform-single-rewrite-v1`，回復目標是 `query-transform-disabled-v1`，完整契約與
預設切換關卡見 `docs/development/issue-401-query-transformation-production-adoption.md`。

- `ai.query.QueryTransformationPolicyRegistryTest`：版本選取、未知／空白／重複快速失敗，
  回復不依賴投影重建。
- `ai.query.QueryTransformationServiceTest`：嚴格詞彙未命中／擠出 適用性、原始第一、
  扇出 ≤2、受保護精確 token、NFC／碼點／投影詞彙 界限、型別化備援、工作區／
  穩定身分／預算權威來源及服務提供者用量。
- `ai.query.provider.openai.OpenAiCompatibleQueryRewriteClientTest`：設定／傳輸逾時、
  請求承載內容、有界結構化回應、用量、中斷 與安全失敗對應；CI 不使用即時服務提供者。
- `rag.RetrievalInspectorServiceTest`、`mcp.McpAdapterParityTest`：檢視器重用正式環境服務，
  原始／改寫 逐輸入觀察與 REST/MCP 新增式一致性；檢視器不是控制層。
- `system.ProviderEgressIntegrationTest`、`ai.provider.ProviderEgressServiceTest`、提問／檢視器 JS 測試：
  #323 設定揭露、#310 執行中繼資料與安全 DOM 呈現。

任何預設切換前必須重跑 #390、#272／#280／#316、完成即時服務提供者 controlled 量測，
提問上下文形狀改變時另重跑 #308；這些是發布決策證據，不納入無憑證的 CI。

受影響測試與完整關卡：

```bash
mvn -Dtest='QueryTransformationScopeBoundaryTest,QueryTransformationEvaluationIntegrationTest' test
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 查詢轉換發布決策測試責任（#408）

#408 只做發布決策（`CONDITIONAL GO / KEEP DISABLED`），不切換正式環境
預設、不新增公開檢索模式。完整程序、re-關卡證據、三臂比較與
決策見 `docs/development/issue-408-query-transformation-release-decision.md`（本節只定義
可執行歸屬，不另立相異規則）。

- `ai.query.QueryRewriteLiveMeasurementProcedureTest`（單元層）：`query-rewrite-live-
  measurement-v1` 的 executable 契約——procedure 版本形狀、`UNAVAILABLE` 不得零填充、
  `AVAILABLE` 至少一 counter、停用服務提供者失敗時關閉無外傳、精確詞元阻擋性
  （無第二次檢索）、`DiagnosticRedaction`＋`ProviderEndpointSecurityPolicy` 一致性。
  CI 永不使用即時服務提供者／網路／金鑰。
- `rag.QueryTransformationReleaseComparisonIntegrationTest`（整合層）：同一
  語料（`query-transformation-evaluation-corpus-v1`）三臂比較——`BASELINE_ORIGINAL_K8`
 （k=8 零外傳）、`SINGLE_REWRITE_K8`（受保護測試資料、原始第一、扇出 ≤2、
  k=8）、`PROVIDER_FREE_WINDOW_12`（僅供評測有界 k=12、零外傳、單輸入、
  不改正式環境預算）。阻擋性關卡：禁止／權威／外部、原始第一、
  扇出、精確詞元／圖譜新增保留、窗口-12 零外傳形狀、兩次通過可重現；
  逐查詢 deltas 與雜訊／碼點成本並呈，不以彙總掩蓋查詢類別迴歸。
  報告寫出 `target/quality-reports/query-transformation-release-comparison-v1.{json,md}`
 （被 Git 忽略執行期證據）。

即時服務提供者欄位（token 用量、改寫延遲、端到端 差異、逾時／rate-limit
分布、真實改寫品質）在無 configured 服務提供者時一律型別化 `UNAVAILABLE`，不得偽造；
`GO TO DEFAULT ENABLEMENT` 必須有即時證據，否則只能 `KEEP DISABLED`。

受影響測試與完整關卡：

```bash
mvn -Dtest='QueryRewriteLiveMeasurementProcedureTest' test -Pfast
mvn -Dtest='QueryTransformationReleaseComparisonIntegrationTest,QueryTransformationEvaluationIntegrationTest' test -Pintegration
mvn -Dtest='GraphRetrievalQualityGateTest,GraphRetrievalGeneralizationEvaluationTest,RerankEvaluationIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 遠端個人部署基準防護測試責任（#393）

#393 為架構／威脅模型／決策關卡評測（CONDITIONAL GO），不修改
正式環境、不新增公開模式、不改綁定預設。完整盤點、threat 模型、四模式決策與
安全＋操作採用 contracts 見
`docs/development/issue-393-remote-personal-deployment-evaluation.md`（本節只定義
可執行歸屬，不另立相異規則）。

- `web.RemotePersonalDeploymentBaselineGuardTest`（單元層，來源層 tripwire；
  #417 已按本節預告改寫為採用契約）：`application.yml` 維持
  `address: 127.0.0.1` 且無 `0.0.0.0`；`src/main/java` 無
  `SecurityFilterChain`／`EnableWebSecurity`／`ForwardedHeaderFilter`／
  `CorsConfiguration`／`PreAuthorize`（擁有者邊界維持由應用程式持有，
  不引入 框架work 安全鏈）；`web/security/` 無 tenant／organization／
  role 概念（單一-user，無多-user 結構描述）；擁有者驗證預設關閉
  （`OWNER_AUTH_ENABLED:false`，僅本機不變）；`"Origin"` 檢查只存在 mcp
  套件與 `web/security/` 擁有者邊界（`/api/v1` 的 Origin/CSRF 缺口由
  #417 對持有者介面關閉）。任何改變綁定、放寬邊界或在別處新增
  來源檢查的 PR 必須同步更新本防護與 #393 評測，不得靜默刪除。

受影響測試與完整關卡：

```bash
mvn -Dtest='RemotePersonalDeploymentBaselineGuardTest' test -Pfast
mvn test -Pfast
git diff --check
```

## 遠端部署操作測試責任（#418）

#418 為操作採用（模式 1 私人進入 → 主機本機轉送器 →
loopback 的SUPPORTED升格；模式 2 維持 CANDIDATE；模式 3 維持 REJECT），不新增
領域權威來源、儲存 權威來源、備份套件/端點、遷移或
多-user/HA 範圍。完整 topology、packaging 決策、持久化 map、
備份/還原與 operability 契約見
`docs/development/issue-418-remote-deployment-operations.md`（本節只定義
可執行歸屬，不另立相異規則）。

- `system.DeploymentPropertiesTest`、`system.DeploymentProfileValidatorTest`
 （單元）：`app.deployment` 預設維持僅本機基準；後端綁定非
  loopback、萬用字元轉送器、非 loopback 目標、多實例、僅本機帶
  轉送器範圍、私有進入無範圍或無擁有者驗證全快速失敗；驗證可
  重複執行（重新啟動語意）。
- `system.BrowserOriginPolicyTest`（單元，#422）：權威 browser 來源語法
  權威來源——`http`/`https`＋明確有效介面埠＋lowercase 權威；
  userinfo／路徑／查詢／片段／不支援 scheme／萬用字元／空白全快速失敗；
  loopback 與 IP-字面判定供驗證器的遠端／DNS 分流。
- `system.DeploymentProfileValidatorTest`（單元，#422 擴充，#423 hardened）：
  PRIVATE_INGRESS需權威 browser 來源（缺即失敗）＋非 loopback＋
  `host:port` 轉送器範圍＋擁有者驗證＋**版本化密碼驗證器**
  （舊版雜湊只許LOCAL_ONLY，遠端即失敗）＋代理信任需對等端
  允許清單＋allowlists 接受進入＋
  轉送器暴露進入介面埠（IP-字面另需位址一致）＋cookie 傳輸與
  scheme 相容（https 需 Secure／http 需明確私人-tunnel non-Secure）；
  LOCAL_ONLY帶 browser 來源即失敗；REVERSE_PROXY 宣告的來源同驗；
  十字覆蓋錯誤／格式錯誤全失敗時關閉且訊息不回顯值。
- `system.PersistentStateClassifierTest`、`system.BackupConsistencyPolicyTest`
 （單元）：權威（vault／封存／知識.db／工作區狀態／
  部署設定）vs 可重建（FTS5／向量／圖譜／快取／logs／暫時）；
  未知種類失敗時關閉；DB-僅、檔案僅、衍生僅、含祕密、未做 WAL
  checkpoint 全判 incomplete；部分／損壞還原全失敗時關閉；理由維持
  對操作者安全。
- `system.DeploymentReadinessServiceTest`（單元）：LOCAL_ONLY與已驗證
  PRIVATE_INGRESS回SUPPORTED、REVERSE_PROXY_CANDIDATE永遠 CANDIDATE、缺
  browser 來源／cookie 不符／localhost-僅允許清單／**舊版雜湊
  遠端** 的PRIVATE_INGRESS回 NOT_READY而不拋出（#422 失敗安全＋#423）；
  投影無祕密／路徑／RID／服務提供者 材料。
- `system.DeploymentOperationsGuardTest`（單元，來源層）：`deploy/` 無
  萬用字元綁定、轉送器範例皆指 loopback 後端、container 鎖 Java 21 +
  non-根目錄 + 單一實例、無備份套件/端點、無 PostgreSQL／Kubernetes／
  HA 語彙。
- `system.DeploymentApiContractTest`（契約，`@WebMvcTest`）：
  `GET /api/v1/system/deployment` 走 `{"data": ...}` 封裝，SUPPORTED與
  CANDIDATE 同形，本體無祕密／路徑／後端身分。
- `system.DeploymentReadinessIntegrationTest`（整合）：預設配置回
  LOCAL_ONLY + SUPPORTED + loopback 綁定。
- `system.DeploymentPrivateIngressIntegrationTest`（整合）：模式 1 配置 +
  擁有者邊界下部署介面回SUPPORTED，未登入讀取 401 失敗時關閉；
  線上值一律用真正遠端主機／來源（#422，不再以 localhost 冒充），另含
  錯誤主機／錯誤來源失敗時關閉。
- `system.DeploymentBrowserTransportIntegrationTest`（整合，#422 §E）：
  真實 TCP 轉送器 socket＋原始-socket HTTP 用戶端走正式環境過濾鏈，
  用真正遠端主機／來源完成 login → 工作階段 cookie（http profile 斷言
  HttpOnly＋SameSite=Lax＋無 Secure）→ authenticated 部署 GET
  （SUPPORTED）＋重建後仍成立；錯誤主機／來源／密碼／無工作階段／
  cookie-變更無來源全失敗時關閉；後端綁定位址維持 loopback。
  MockMvc-僅不得作為SUPPORTED的唯一傳輸證據。
- `system.DeploymentNegativeExposureIntegrationTest`（整合）：
  loopback-界限 listener 即僅本機迴路的 socket 語意，萬用字元後端與
  萬用字元轉送器被拒且拒絕可重複（重新啟動仍成立）。
- `system.BackupRestoreSmokeIntegrationTest`（整合）：真實 WAL SQLite 檔
  + 權威檔案走完備份 → 還原 → reopen（權威列仍在）+
  Flyway 歷史存在；部分／損壞／衍生僅全失敗時關閉。

## 擁有者憑證強化測試責任（#423）

#423 將擁有者密碼驗證器從未加鹽 SHA-256 升級為版本化加鹽
adaptive KDF（PBKDF2-HMAC-SHA256 相依性-free 基準），不建多-user
結構描述。完整 algorithm 決策、校準、遷移契約見
`docs/development/issue-423-owner-credential-kdf.md`（本節只定義可執行
歸屬，不另立相異規則）。

- `web/security.OwnerPasswordVerifierTest`（單元）：正式環境 KDF 對共享向量
  可驗（跨實作校對）；同密碼兩次產生不同驗證器且皆可驗；salt／成本／
  金鑰竄改、截斷、未知 scheme／版本、範圍外成本、舊版 64-十六進位 全
  失敗時關閉且訊息不回顯值；成本下限拒近快速雜湊；超長輸入失敗時關閉；
  format 無 plaintext。
- `web/security.OwnerPasswordVerifierToolTest`（單元）：stdin 產生可驗
  驗證器（stdout 僅驗證器）；空密碼／非法 iterations／`--password`
  全失敗時關閉且 stdout 無殘留。
- `web/security.OwnerSecurityPropertiesTest`（單元）：版本化驗證器通過、
  舊版雜湊為有界遷移 aid、雙配置快速失敗、無憑證
  快速失敗、格式錯誤驗證器快速失敗。
- `web/security.OwnerSessionServiceTest`（單元）：hardened 驗證語意、舊版
  遷移 aid 可驗、超長失敗時關閉；工作階段生命週期不因 KDF 退化。
- `system.DeploymentProfileValidatorTest`、`system.DeploymentReadinessServiceTest`
  （單元）：PRIVATE_INGRESS＋舊版即失敗／NOT_READY；LOCAL_ONLY＋舊版可
  通過（遷移 aid）。
- `web/security.OwnerSecurityIntegrationTest`、
  `web/security.OwnerSecurityThrottleIntegrationTest`、
  `system.DeploymentPrivateIngressIntegrationTest`、
  `system.DeploymentBrowserTransportIntegrationTest`（整合）：一律改用
  hardened 驗證器（含 KDF 在 limiter 之後的 abuse 順序證據）。
- `system.DeploymentOperationsGuardTest`（單元，來源層）：範例教
  `OWNER_PASSWORD_VERIFIER=` 且不提供舊版啟用行。

受影響測試與完整關卡：

```bash
mvn -Dtest='OwnerPasswordVerifierTest,OwnerPasswordVerifierToolTest,OwnerSecurityPropertiesTest,OwnerSessionServiceTest,DeploymentProfileValidatorTest,DeploymentReadinessServiceTest,DeploymentOperationsGuardTest' test -Pfast
mvn -Dtest='OwnerSecurityIntegrationTest,OwnerSecurityThrottleIntegrationTest,DeploymentPrivateIngressIntegrationTest,DeploymentBrowserTransportIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 架構真相來源防漂移測試責任（#424）

#424 將架構 VoT 對齊最新 `main`（V34 正規化血緣、
選定-Cf 預設、持有者安全、遠端部署目前真相），並以
可執行防護降低下一次遷移／控制器／能力新增後的默默
漂移機率。目前 docs 繼續只是導航／解釋，不升格為結構描述／API 權威來源
（不符仍以 Flyway／Controllers／測試為準）。舊版正文保持
`HISTORICAL` 凍結。

- `docs.ArchitectureVoTAntiDriftTest`（單元）：目前文件不得重建固定
  遷移區間真相、use-案例不得把已完成的遠端部署留給 #393、
  api／能力導航須到達持有者工作階段與部署就緒狀態、
  正規化目前語意不得退回舊基準、模式 2／直接綁定不得誤升格、
  Issue 血緣（#417／#422／#423）有效、舊版快照保持 `HISTORICAL` 凍結。
  本防護只讀文字不斷言執行期；舊文件經反向驗證 6／7 紅（舊版凍結項綠），
  證明漂移類別可被捕捉。

受影響測試與完整關卡：

```bash
mvn -Dtest='ArchitectureVoTAntiDriftTest' test -Pfast
mvn test -Pfast
git diff --check
```

受影響測試與完整關卡：

```bash
mvn -Dtest='DeploymentPropertiesTest,BrowserOriginPolicyTest,DeploymentProfileValidatorTest,PersistentStateClassifierTest,BackupConsistencyPolicyTest,DeploymentReadinessServiceTest,DeploymentOperationsGuardTest,DeploymentApiContractTest' test -Pfast
mvn -Dtest='DeploymentReadinessIntegrationTest,DeploymentPrivateIngressIntegrationTest,DeploymentBrowserTransportIntegrationTest,DeploymentNegativeExposureIntegrationTest,BackupRestoreSmokeIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 版本化黃金工作區產品旅程驗收測試責任（#429）

`acceptance.ProductAcceptanceCorpusV1`（`product-acceptance-corpus-v1`）是版本級
發布-journey 的測試資料權威來源：UTF-8 Markdown／Tika-結構化 HTML／繁中／
精確詞元 anchors，無私人資料與祕密；`ProductAcceptanceHarness` 經公開
`/api/v1` 完成工作區→ingest→抽取→FTS/inspect/定位器→有依據提問→明確
提問→提案→草稿→審查→發布→Wiki 讀取→Vault Lint→重新啟動/現行性，
使用者 action 不得經直接 DB 插入／vault 寫入 shortcut（由
`ProductAcceptanceCorpusContractTest` 靜態邊界鎖定），async 等待一律有界
polling（禁止 睡眠-luck）。

- `ProductAcceptanceCorpusContractTest`（契約）：語料版本／形狀／隱私／
  替身向量確定性／報告遮蔽／測試架構無持久化依賴。
- `ProductAcceptanceBaselineJourneyIntegrationTest`（整合）：DEFINED_PORT
  真實 loopback HTTP（RANDOM_PORT 違反部署快速失敗，故每類固定空閒埠＋
  對齊轉送器目標）、暫時 SQLite、正式環境 預設值；選用服務提供者
  停用保持型別化 503，不拖垮基準。
- `ProductAcceptanceFullCapabilityJourneyIntegrationTest`（整合）：
  確定性 loopback 替身經真正正式環境 OpenAI-compatible 傳輸接縫
 （`JdkOpenAiCompatible*Transport` 實際執行，服務下方無替身）完成向量嵌入
  READY、圖譜重建 READY、`HYBRID_GRAPH` ANSWERED 與完整治理鏈；sqlite-vec
  缺席時語意 KNN 為型別化 SKIP 並阻止發布 FULL-GO（絕不假-green）。
- `ProductAcceptanceJarProcessIntegrationTest`（整合）：乾淨 built JAR 子行程
  ＋controlled 重新啟動（權威／Flyway／就緒狀態／引用來源現行性不漂移）；
  JAR 缺席時 prerequisite abort（SKIP 明示），發布工作流程先 `mvn package`
  再執行（`scripts/run-product-acceptance.sh`）。
- `WikiDraftApiIntegrationTest` 新增 #429 驗收診斷項目迴歸：pristine
  工作區首個 CONCEPT 草稿會建立缺失的 `vault/concepts`（正式環境修正於
  `WikiDraftPersistenceService.createReadyDraft`，僅 CREATE_NEW、containment＋
  symlink-安全），escaping symlink 仍失敗時關閉且不向外寫入。

報告（`target/release-evidence/`，被 Git 忽略）是證據不是權威來源，不含
祕密／原始服務提供者承載內容／權威全文。

受影響測試與完整關卡：

```bash
mvn -Dtest='ProductAcceptanceCorpusContractTest' test -Pfast
mvn -Dtest='ProductAcceptanceBaselineJourneyIntegrationTest,ProductAcceptanceFullCapabilityJourneyIntegrationTest,ProductAcceptanceJarProcessIntegrationTest,WikiDraftApiIntegrationTest' test -Pintegration
mvn test -Pfast
mvn test -Pintegration
mvn clean verify -Pfull
git diff --check
```

## 發布候選產物／安裝／復原測試責任（#430）

`release.ReleaseCandidateContractTest`（單元／契約）是發布可執行邊界的
靜態防護：`pom.xml` 的 `project.build.outputTimestamp` 固定、Maven-版本唯一真相
（無第二份版本常數；`--expected-version` 僅失敗時關閉比對）、乾淨生命週期
（不重用 developer `target/`）、清單欄位（sourceCommit／artifactSha256／Java／
程序／Flyway highest／相依性指紋／語料／createdAt／runIdentity，
無祕密／路徑／工作區資料）、確定性相依性 TSV（`dependency:list
-Dsort=true`，較弱選項，非 主控台 紀錄貼上）、封裝衛生（無 DB／vault／封存／
圖譜／env／金鑰）、乾淨-install 只用候選項 JAR（不用 `spring-boot:run`）、
備份→新鮮根目錄還原重用 #418 契約並針對候選項重驗、native 固定版本
v0.1.9＋雙平台檢查碼（無 `latest` 浮動；缺失為型別化不可用）、發布 notes
SUPPORTED／CANDIDATE／NOT SUPPORTED（不把模式 2／OCR／MCP 寫入升格）、工作流程
`workflow_dispatch` 僅＋`contents: read`（無標籤／發布／發布副作用；失敗／
略過不產 READY）。

可執行程序權威來源是 `scripts/build-release-candidate.sh`
（`release-candidate-procedure-v1`）、`scripts/verify-reproducible-build.sh`
（兩次乾淨建置 bit-identical）、`scripts/generate-dependency-inventory.sh`、
`scripts/check-release-bundle-衛生.sh`、`scripts/clean-install-smoke.sh`
（只用候選項 JAR＋暫時根目錄；shutdown 無孤兒／已鎖定 DB）、
`scripts/candidate-backup-restore-smoke.sh`（候選項乾淨安裝→有界
測試資料→備份→新鮮根目錄還原→相同候選項重新啟動→Flyway／現行性／
就緒狀態→來源片段／檢索可讀；工作區絕對路徑經 operator rewiring 遷移，
非 user-流程 shortcut）、`scripts/browser-first-mile-smoke.sh`（#454 §C：驗證精確候選項 JAR
內含 #450 `[hidden]` 權威來源＋#451 生命週期／parseStatus 雙投影；manual 層見
`docs/release/v0.1.1-browser-smoke-checklist.md`，不導入 headless 框架work）、
`scripts/check-release-readiness.sh`（消費 #429＋#454 §B
`target/release-evidence/*-product-acceptance.json`（版本-agnostic 萬用字元比對；FAIL→NO-GO、
SKIP／缺失→CONDITIONAL 阻止 READY；#456 R4：強制單一清單/封裝、清單
版本 == Maven、現行產物 SHA == 清單、逐份報告 `sourceCommit` ==
清單 `sourceCommit`，任一缺失／格式錯誤／不一致即 NO-GO；READY 後仍需 A2 人類
驗證才可發布），
 文件見 `docs/release/release-candidate-procedure-v1.md`、
 `docs/release/native-capability-matrix.md`、
 `docs/release/v0.3.3-release-notes.md`（最新已發布版本；`v0.1.0-release-notes.md`／`v0.1.1-release-notes.md`／`v0.2.0-release-notes.md`／`v0.2.1-release-notes.md`／`v0.3.0-release-notes.md`／`v0.3.1-release-notes.md`／`v0.3.2-release-notes.md` 為歷史已發布來源）、
 `docs/release/v0.1.1-browser-smoke-checklist.md`（v0.1.1 歷史來源），工作流程為
`.github/workflows/release-candidate.yml`（保留 14 天，無 secrets）。

## 發布身分單一真相測試責任（#456）

R1–R4 把版本、產物、報告與清單收斂為失敗時關閉單一真相：

- `system.ApplicationVersionTest`（單元）：執行期版本等於 `pom.xml` project
  版本（直接子，非 parent starter 版號）；`target/classes/version.properties`
  過濾值一致；來源模板為 `@project.version@` 佔位符；拒絕未過濾／空白版本。
  `system.SystemStatusService` 不得再含版本常數（由
  `ReleaseCandidateContractTest.runtimeVersionMatchesMavenIdentity` 靜態鎖定）。
- `release.ReleaseIdentityShellContractTest`（契約）：執行 hermetic 的
  `scripts/tests/test-release-identity.sh`（無 Maven／無網路／暫時測試資料），覆蓋
  mtime 無關的精確解析、相對／絕對路徑一致且不依賴 `$OLDPWD`、過期內部版本、
  附屬檔過期交換、報告/清單 commit 交叉比對、單一清單/封裝
  歧義失敗時關閉（挑戰案例 2–7），以及 #458 的精確 resolver
 （過期 mtime 下仍選 Maven 候選項、明確重驗、附屬檔缺席 warn-僅／
  存在必驗、SHA 交換失敗時關閉）。
- `release.ReleaseCandidateContractTest`（單元測試）：從版本化發布 notes 的「發布狀態：PUBLISHED」標記推導最新已發布版本，並要求 `pom.xml` 專案根元素的 `version` 高於該版本，拒絕目前 `main` 同版或版本倒退；此標記只記錄發布狀態，不是建置／執行期版本來源。另檢查發布腳本與 GitHub Actions 設定不會把目前開發版另行硬編為版本來源。
- `scripts/tests/test-release-identity.sh` 加入 `0.2.2` 精確候選 JAR 解析測試資料：版本由呼叫端 Maven 版本指定；較舊或錯誤檔名仍失敗時關閉，且不依賴 mtime。
- `scripts/clean-install-smoke.sh` 在 booted 候選項上證明執行期 ==
  清單 `Implementation-Version` == `app.version` == Maven（R1 packaged
  證明；挑戰案例 1 的執行期側）。
- `scripts/run-product-acceptance.sh`（R2）、`scripts/browser-first-mile-smoke.sh`
  （R3）、`scripts/check-release-readiness.sh`（R4）的結構契約（無 `ls -t` 挑選、
  canonicalize 呼叫點、sourceCommit 比對點、單一清單要求）由
  `ReleaseCandidateContractTest` 靜態鎖定；#458 起 Browser packaged smoke、
  乾淨-install smoke、備份/還原 smoke 皆重用
  `release_identity_resolve_candidate_jar`＋
  `release_identity_verify_candidate_sidecar_if_present` 的同一精確產物
  身分契約（無 `ls -t`／`head -1`、Maven 推導檔名、啟動前驗內部雙版本
  與附屬檔；無附屬檔為明確較弱模式，就緒狀態仍拒絕 READY），由
  `candidateSmokeGatesShareTheExactResolverWithoutMtime` 鎖定；共用實作唯一來源是
  `scripts/release-identity.sh`（五個 consumer 皆來源它，由
  `releaseIdentityHelpersAreSingleSourcedAndTested` 鎖定）。
- 本 Issue 不重發／重建 `v0.1.1`，不觸碰任何既有標籤／發布／assets。

受影響測試與發布 dry 執行（`target/` 為被 Git 忽略證據）：

```bash
mvn -Dtest='ApplicationVersionTest,ReleaseCandidateContractTest,ReleaseIdentityShellContractTest' test -Pfast
sh scripts/tests/test-release-identity.sh
sh scripts/build-release-candidate.sh --allow-dirty
sh scripts/clean-install-smoke.sh
sh scripts/browser-first-mile-smoke.sh
sh scripts/browser-first-mile-smoke.sh --jar target/release-candidate/llm-wiki-km-*.jar
sh scripts/run-product-acceptance.sh --skip-build
sh scripts/check-release-readiness.sh
mvn test -Pfast
mvn clean verify -Pfull
git diff --check
```

## v0.1.1 修補驗收測試責任（#454）

`acceptance.ProductAcceptanceHarness.documentAnalysisJourney` 是 #429 歸屬上的新增式 hardening，
不另造第二套驗收 框架work：新鮮工作區阻擋性 journey 經正式環境
工作區／inbox／抽取／分析公開／應用程式邊界
（`GET /api/v1/analysis/readiness` → `POST /api/v1/analysis/jobs` → 有界 poll
`GET /api/v1/analysis/jobs/{jobId}`），驗證提示詞由 bootstrap 自動存在（`promptStatus=READY`）、
就緒狀態 `analysisReady=true`（`provider=stub`／`model=offline` 正式環境離線備援）、
抽取 `parseStatus=PROCESSED`、工作 `successCount>0`／`failedCount=0`。測試架構禁止直接
`Files.write` 提示詞、禁止直接 INSERT `setting`／`document_analysis`／`processing_job`；
缺失／無效提示詞型別化迴歸仍由 #448 套件持有。

Browser 第一-mile 為三層證據（單一真相來源見
`docs/release/v0.1.1-browser-smoke-checklist.md`）：Node contracts
（`hidden-visibility.test.mjs`＋`inbox-ui.test.mjs`，PR 快速持有 mutually-exclusive 空狀態
與 dual-狀態投影）＋ packaged-產物內容關卡
（`browser-first-mile-smoke.sh`，精確候選項 JAR 的 `BOOT-INF/classes/static/` 必須含修正 bits）
＋ 有界 manual checklist（精確產物＋乾淨根目錄＋新鮮工作區，無 DOM／DB 偽造）。
無 headless real-browser 即無法可靠防回歸的具體證據出現前，不導入 Playwright／Selenium。

受影響測試與發布 dry 執行：

```bash
mvn -Dtest='ReleaseCandidateContractTest' test -Pfast
sh scripts/build-release-candidate.sh --allow-dirty
sh scripts/verify-reproducible-build.sh --allow-dirty
sh scripts/clean-install-smoke.sh
sh scripts/candidate-backup-restore-smoke.sh
sh scripts/browser-first-mile-smoke.sh
sh scripts/run-product-acceptance.sh --skip-build
sh scripts/check-release-readiness.sh
mvn test -Pfast
mvn clean verify -Pfull
git diff --check
```

### 檢索未命中五分類評測（#568／#575）

`rag.RetrievalMissAttributionEvaluationIntegrationTest`（整合層）以
`retrieval-miss-attribution-corpus-v1` 驅動真實 FTS、來源就緒狀態關卡、直接搜尋與
面向提問的 檢索檢視器，將未命中唯一歸因為 `INDEX_READINESS`、`QUERY_PROJECTION`、
`RANKING_WINDOW`、`AUTHORITY_REJECT` 或 `CORPUS_MISMATCH`。它量測候選項/最終證據
存在、召回@8、預算 處置 與穩定拒絕原因，並以兩個僅供評測
有界 槓桿（精確錨點、保留產品脈絡的受保護改寫）重現確定性類人
未命中的 前／後；正式環境查詢轉換、重新排序、融合、上下文 預設值 都由可執行
斷言 鎖定。報告寫入
`target/quality-reports/retrieval-miss-attribution-v1.{json,md}`。完整契約、關卡矩陣與重跑
方式見 `docs/development/issue-575-retrieval-miss-attribution-evaluation.md`。

### 範圍限定提問查詢投影修正（#605）

`search.ScopedDocumentQueryFallbackPolicyTest`（契約層）鎖定
`scoped-document-query-fallback-v2` 的精確 技術錨點保留、文件內
詞彙 保留（無寫死的 前綴／後綴 允許清單）、多種真人 改述／填充詞／語序與
拒絕任意 擴張／單一-bigram 擴張。`rag.ScopedDocumentLexicalFallbackIntegrationTest`（整合層）走真實
上傳／抽取／來源片段／FTS，持有選定文件候選項/證據、CJK、#568
`QUERY_PROJECTION` 形狀、僅檔名非證據、原始查詢 可追溯性，以及
外部/過期/已被取代/已刪除失敗時關閉。Browser 的 零命中/服務提供者不足文案 由
`src/test/js/ask-ui.test.mjs` 持有；後端安全計數/狀態由 `ai.ask.AskServiceTest` 持有。
完整決策、候選比較與 驗收條件證據見
`docs/development/issue-605-scoped-ask-query-projection.md`。

## Git 公開內容安全關卡（#578）

PR 中繼資料除既有 PR 中繼資料／語言治理外，還必須執行儲存庫公開內容衛生關卡。CI 同時跑受追蹤樹 與 PR 變更檔案 模式；任一診斷項目或 掃描器 執行失敗都不得視為通過。

本機 commit 前可用 暫存模式先檢查。掃描類別、佔位符 允許清單、隱私安全紀錄與發布封裝衛生分工，統一記錄於 `docs/development/repository-public-hygiene.md`。
