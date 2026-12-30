# API

> 狀態：`CURRENT`。本文件解釋 current API surface、typed errors、authority boundaries。
> **Controllers＋contract tests 為 executable API authority**；實際 URI 以 latest `main` 的
> `@RestController` 與 tests 為準，本文件不複製完整 contract，不構成第二份 API truth。
> Historical endpoints 不出現在 current surface（見下「明確非 current」）。

## Surface 責任

- Browser 一律只呼叫本機 REST API（base path `/api/v1`，MCP 除外為 `/api/mcp`）；不直接操作 SQLite、不呼叫 LLM API、不接觸檔案系統。
- 成功一律 `{"data": ...}`（`web.ApiResponse`）；錯誤一律 `{"error": {code, message, timestamp, traceId}}`
  （`web.ApiError`），由 `@RestControllerAdvice` 統一轉換；Controller 保持精簡。
- 日期 ISO-8601 UTC；分頁 `page`／`size` 最大 200。
- 批次以 `processing_job` 為中心（非同步＋`processing_log`），HTTP 回 `202 Accepted`；per-jobId status query，
  無清單端點（UI 不自造工作權威來源）。
- Graph public API 只允許 explicit `graph/projection/{readiness,rebuild,repair}`；Ask 維持 read-only，
  不得自動 rebuild／repair；traversal 為 internal application boundary，無 public REST endpoint。
- Inspector（`/api/v1/retrieval/inspect`）與 locator（`/api/v1/source-chunks/{chunkId}/locator`）為
  read-only observation／navigation；citation identity（`WIKI:<knowledgeId>`／`SOURCE_CHUNK:<id>`）不變。
  Inspector 最終證據每項目另帶 `channels`（命中方式集合：`LEXICAL`／`VECTOR`／`GRAPH`）、
  `graphOnly`（是否僅由知識圖譜命中）與 `fusedRank`（在原始查詢融合順序中的名次，
  改寫查詢才命中的項目為 null）；頂層 `rerank` 為同一 second-stage rerank policy 的唯讀
  投影（`policyVersion`／`status`／`noOpReason` 與每項目重新排序前後 ordinal），
  最終證據順序維持重新排序前的交接順序。不暴露 raw score。
- 文件清單可用狀態篩選與移除復原（#786）：`GET /api/v1/inbox` additive 接受
  `usability` 參數（後端 usability 投影列舉，如 `READY_TO_USE`），判定由後端
  readiness 權威逐列 resolve 後過濾，總數為實際符合數；未知值回 typed 400。
  `DELETE /api/v1/inbox/files/{documentId}` 軟刪除後 staged 檔案保留 7 天，
  `POST /api/v1/inbox/files/{documentId}/restore` 可復原（重建重複群組不變量：
  同內容已有 canonical 時復原為其 DUPLICATE；原檔名被占用時改名不覆寫）；
  未刪除回 409 `DOCUMENT_NOT_DELETED`、保留檔不存在回 409
  `DOCUMENT_RESTORE_UNAVAILABLE`，逾期保留檔於下次移除時清理。
- 無來源拒答（#788）：Ask 證據不足回 `INSUFFICIENT_EVIDENCE`（正常結果、非錯誤），
  觸發條件明文定義於 `ai.ask.NoSourceRefusal`——無證據（不呼叫 provider）、
  證據不支撐問題核心（provider 判定，標準寫入 grounded answer prompt 契約
  `grounded-answer@v5`）；引用無法成立屬契約違規、回 `FAILED` 而非拒答。
  回應 additive 帶固定 `refusalMessage`（「知識庫裡沒有足夠來源回答這個問題。」，
  不由 provider 生成）與 `closestEvidence`（最接近證據的 provenance，
  不帶 citationId、明確標示未能支撐回答且不列為引用，`citations` 維持空）；
  非拒答回應不帶這兩個欄位。不做檢索前自動 routing／classifier。
  MCP `km_ask` 共用同一投影，一併帶出。
- WIKI 引用開啟入口（#782）：Ask citation 的 WIKI provenance additive 帶
  `knowledgeId`（引用身分 `WIKI:<knowledgeId>` 不變；SOURCE provenance 無此欄位），
  Browser 以原生連結連到閱讀視圖（`#/wiki?knowledgeId=…`），鍵盤可操作；
  `knowledgeId` 缺席時不顯示入口。MCP `km_ask` 共用同一投影，一併帶出。
- 系統時間暴露與 opt-in 範圍過濾（#751）：Search 結果、Ask citation provenance
  與 Inspector 最終證據 additive 帶系統時間——知識頁為 `publishedAt`
  （目前版本發佈時間）、來源文件為 `ingestedAt`（入庫時間）；兩者都是系統
  時間，不是文件本身的日期。`GET /api/v1/search`、`POST /api/v1/ask`、
  `GET /api/v1/retrieval/inspect` 與 MCP `km_search`／`km_ask`／
  `km_retrieval_inspect` 接受可選 `publishedAfter`（含）／`publishedBefore`
  （不含）ISO-8601 UTC instant，依上述系統時間過濾；預設不帶即不過濾、
  行為與既有契約完全一致。格式錯誤或起訖倒置 fail-closed 回 typed 錯誤。
  過濾只排除範圍外候選，不改變排序、不做 recency boost，deterministic 不變。
- 本機 OCR（#760）：掃描 PDF 抽取預設維持 `NEED_OCR`＋`OCR_REQUIRED`；
  設定 `EXTRACTION_OCR_ENABLED=true` 且外部 `tesseract` binary 可用時，
  抽取走 PDFBox 逐頁渲染＋subprocess OCR 分支（混合型 PDF 僅對缺文字的
  影像頁 OCR），進既有 normalization／chunking／索引，chunk 帶正確
  `pageNo`。頁數／單頁與總逾時／渲染像素／輸出字元上限 fail-closed，
  typed 錯誤 `OCR_RESOURCE_LIMIT`／`OCR_ENGINE_UNAVAILABLE`／
  `OCR_LANGUAGE_UNAVAILABLE`／`OCR_ENGINE_VERSION_UNSUPPORTED`（#801：
  `--list-langs` 與版本下限 4 前置偵測）／`OCR_FAILED`，
  不產生半套 chunks；引擎缺席、語言缺失或版本過舊時行為與未啟用一致
  （維持 `NEED_OCR`），啟用時啟動 log 記錄可用性或警告，
  `TESSDATA_PREFIX` 傳遞至 OCR 子程序。OCR provenance
  （`textSource=OCR`、引擎版本、`ocr-policy-v2`（#798 預設 psm 3）、
  平均信心）保存於
  文件層，locator 與 Ask citation provenance additive 帶
  `textSource`／`ocrAverageConfidence`，引用身分不變。文件內容
  不離開本機。
- 表格結構還原（#795）：HTML／DOCX／DOC 抽取經 XHTML 事件流把表格還原為
  Markdown 表格文字並產 TABLE block（空儲存格保留、caption 獨立 block；
  colspan／rowspan 不精確還原，合併列以單格列呈現），MD 表格辨識為 TABLE；
  PDF 表格仍為攤平文字。chunk 預設 policy `chunk-policy-v3-table-aware`
  對 TABLE 依列切分並重複表頭；既有文件須重新抽取才更新，引用身分不變。
- Search 回應的 `score` 是名次衍生的偽分數（`1 / (60 + 名次)`），只表達同一清單內的
  相對順序，不是相關性量測、不可跨查詢或跨清單比較，也不是 BM25／cosine 等原始分數。
- MCP（`POST /api/mcp`）為唯讀優先、僅限 loopback 的 adapter；另一個 adapter，不是新的權威來源。
- Owner session（`POST`／`GET`／`DELETE /api/v1/owner/session`＋`/rotation`）為 single-user
  admission boundary（`web/security/`；local-only 預設關閉；cookie／Bearer 雙 credential 同一
  server-side authority；contract 細節以 controller＋tests 為準）。
- Deployment readiness（`GET /api/v1/system/deployment`）為唯讀 operator-safe 投影
 （`system/`；mode／supportState／backendBind＋有界布林值；無效設定回 `NOT_READY`）。
- Wiki 三層閱讀 projection（`GET /api/v1/wiki/{knowledgeId}/projection?tier=L0|L1|L2`，
  預設 `L0`）：L0 回 metadata、受控 `summary`（舊頁未寫入時為 null）、heading
  `outline` 與首段；L1 另回二級 heading 切分的 `sections`；L2 另回全文 `markdown`。
  projection 以 `revision`／`contentHash` 綁定 canonical 內容、即時確定性產生，
  不持久化摘要真相，引用身分維持 `WIKI:<knowledgeId>`。單頁讀取
  （`GET /api/v1/wiki/{knowledgeId}`）additive 帶 `summary` 與 `outline`。
  新發佈頁 frontmatter 保留受控 `summary` 欄位；舊頁無此欄位仍可讀取。
  MCP `km_wiki_read`（`knowledgeId`＋可選 `tier`，預設 `L0`）共用同一 projection。
  單頁讀取另 additive 帶 `standingQuestion`：頁面源自 Ask ingress 時的原始問題
  （供一鍵重問預填），非 Ask 來源為 null。單頁讀取另 additive 帶 `links`：
  內文 wikilink 的後端解析結果（`targetTitle`／`label`／`knowledgeId`），
  以正規化標題在同一 workspace 已發布頁精確比對（與 Vault Lint broken-link
  同一規則）；目標未發布或重複標題歧義時 `knowledgeId` 為 null，Browser
  只依此呈現可導覽或不可導覽，不自行解析連結目標（#762）。
- Ask → Proposal ingress（`POST /api/v1/ask/proposals`）為獨立的人觸發 mutation
  command，Ask 本身維持唯讀。可選 `targetKnowledgeId` 指定常駐問題更新目標：
  缺席時建立 CREATE proposal；提供時後端在 mutation 當下重新驗證 target 為目前
  workspace 的已發布頁（未知／跨 workspace 回 typed 404、不洩漏存在性），建立
  MERGE proposal（`mergeTargetReference` 為 `WIKI:<knowledgeId>`，draft
  title／pageType 沿用 target），經既有 Proposal → Draft → 人工審核 → Publish
  更新既有頁、不產生重複頁。引用現行性驗證與 fail-closed 不變；dedup
  hash 納入 target，同一答案對不同 target 是不同提案。無排程／訂閱。
- 知識缺口標記（`POST /api/v1/ask/knowledge-gaps`）為獨立的人觸發 mutation：
  只有使用者在證據不足（`INSUFFICIENT_EVIDENCE`）結果按下「標記為知識缺口」
  才寫入，Ask 本身不做被動 telemetry。provider 類 `FAILED` 與 `ANSWERED`
  回 typed 422 `KNOWLEDGE_GAP_NOT_ELIGIBLE` 且不持久化。聚合以正規化問題
  hash 計數（outcome、retrieved 數、first/last seen），不存答案與完整對話；
  問題文字僅因顯式標記保存。1 次標記即進 pull-based 清單
  （`GET /api/v1/ask/knowledge-gaps`），累計達 3 次標示 `repeated`；
  `POST /api/v1/ask/knowledge-gaps/{id}/dismiss` 為人工忽略，90 天未再
  標記的項目自動淡出（不刪除，再次標記重新浮現）。workspace-scoped；
  處置由人決定，不自動建 Proposal。
- Wiki 唯讀匯出（`GET /api/v1/wiki/export`，可選 `includeSources=true` 一併打包來源
  archive 原檔）回傳可攜 Markdown 包 ZIP（canonical Markdown＋`index.md`＋
  `knowledge-index.json` 對照表），是成功 envelope 的唯一二進位例外；失敗仍為
  typed `ApiError`。匯出只含相對路徑、不觸碰權威內容、不提供匯回。

### Ask 文件範圍與檢索模式

`POST /api/v1/ask` 未帶 `documentId` 時，既有 `retrievalMode` corpus／strategy 語意完全不變。
帶入應用程式持有的正整數 `documentId` 時，文件範圍對 corpus 有最高優先權：只搜尋該份
`SOURCE` 文件；`retrievalMode` 只選擇該文件內的 retrieval strategy，不得再被解讀成 Wiki corpus。

| 公開 `retrievalMode` | 限定後的 corpus | 限定後的策略 |
|---|---|---|
| `WIKI_ONLY` | `SOURCE` | `LEXICAL` |
| `SOURCE_ONLY` | `SOURCE` | `LEXICAL` |
| `HYBRID_FTS` | `SOURCE` | `LEXICAL` |
| `SEMANTIC_WIKI` | `SOURCE` | `SEMANTIC` |
| `SEMANTIC_SOURCE` | `SOURCE` | `SEMANTIC` |
| `HYBRID_VECTOR` | `SOURCE` | `HYBRID` |
| `HYBRID_GRAPH` | `SOURCE` | `FUSED` |

限定範圍的 response，其 `retrievalMetadata` 會回傳 `requestedMode`、`resolvedCorpus`、
`documentScoped=true` 與既有 `strategy`；未指定文件的 response 不新增這三個欄位。Browser 在範圍
有效時只顯示「此文件＋策略」語意，清除範圍或切換 workspace 後恢復原本未限定範圍的選項文案。

## Current holders（導航級；實際 mapping 以 code／tests 為準）

Workspace／Inbox／Extraction／Chunks／Analysis jobs／Proposals／Wiki drafts／publish／
Search／Search index（含 embedding rebuild／readiness）／Retrieval inspect／Graph projection ops／
Ask／Ask proposals／Repair proposals／Wiki read／Wiki 唯讀匯出／Vault Lint findings／System status（含 ai-provider-egress）／
Owner session／Deployment readiness／MCP。`PUT /api/v1/workspaces/current` 與
`DELETE /api/v1/inbox/files/{documentId}` 為 current mapping（`WorkspaceController`、`InboxController`）。新增 holder（如 Wiki read、Ask／Repair ingress、Vault Lint、
Owner session、Deployment readiness）皆經既有 Proposal → Draft → Human Review → Publish
或 read-only observation／admission 語意，不擴大 canonical mutation 面。
`POST /api/v1/inbox/clips` 為網頁剪藏入口（#764）：使用者明確觸發的 egress，
後端以 SSRF 防護擷取公開 HTML（僅 http/https、拒絕 URL 內嵌 userinfo、
DNS 解析位址全數公開才連線且綁定已驗證位址防 rebinding、重導向逐跳
重驗、大小／逾時有界、Content-Type＋內容嗅探僅接受 HTML、不帶
Authorization／Cookie），成功後存入 inbox 並記錄 `document.source_url`
provenance（V38），走既有 extraction 管線；失敗為 typed
`WEB_CLIP_*` 錯誤且不建立文件。Inbox 列投影 additive 帶 `sourceUrl`。
`GET /api/v1/vault-lint/findings` 回傳 typed findings（含 #753 的來源狀態
`SOURCE_SUPERSEDED`／`SOURCE_RETRACTED`、重複標題／alias 衝突、超齡頁面
`AGING_PAGE`，皆 WARNING、只標示不刪改已發布內容）與每頁衍生證據計數
`pageEvidence`（衍生計數，即時推導、不持久化）；repair capability 仍由後端逐項判定。

## Typed errors 與 diagnostic boundary

- Public REST error 用 stable code＋allowlisted／sanitized message；HTTP status 與 code 由 typed exception 決定。
- Exception class／cause chain／stack／本機 path／secret／SQL fragment／RID／token／provider raw response
  一律不得進 response 或 persisted public field；redaction 用共用 `web.DiagnosticRedaction`；
  完整 root cause 只進 server-side log（#282）。
- Unknown／cross-workspace／wrong-type job id 一律同一 safe `404 PROCESSING_JOB_NOT_FOUND`；
  drifted chunk 顯示 not-current＋typed reason 且不暴露內容（locator）；stale／foreign／deleted 不得進入 Evidence。

## 明確非 current 的 Historical／Conceptual endpoints

以下從未實作或僅為早期規劃名，不得視為 current REST contract：

```text
POST /api/v1/graph/traverse
POST /api/v1/graph/path
POST /api/v1/graph/sync
GET  /api/v1/graph/view（v1.8 Historical version planning）
/graph/status
/ontology/*
/quality/*
POST /api/v1/workspaces/init、POST /api/v1/workspaces/open（早期規劃名）
POST /api/v1/documents/{id}/process、POST /api/v1/wiki/match、POST /api/v1/documents/{id}/normalize
GET /api/v1/jobs/{id}（早期規劃名；actual 為 per-type per-jobId query）
```

Actual Graph contract 僅 `graph/projection/{readiness,rebuild,repair}`；`v1.5 Ask` 已交付為 Browser Ask UI，
`v1.8 Graph UI` 未實作（未來候選項）。版本命名對照與完整歷史清單見
`legacy/13-rest-api-v0.1.md` §150（含 Current／Historical 三態標記），但該 legacy 文件本身為 non-authoritative。

Refs #410、#424。相關：#282、#292、#293、#306、#327／#330 系、#373、#374、#375、#379、#381、#417、#418、#422、#423。
