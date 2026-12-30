# 任務指南：備份／還原、升級、疑難排解與 provider 設定現況

> 狀態：`CURRENT`。本文件是任務操作指南，不是 API 或資料庫契約；可執行權威來源仍是目前程式碼、腳本與測試。第一次使用先看 [`getting-started-zh-TW.md`](getting-started-zh-TW.md)；全離線提問設定見 [`local-openai-compatible-provider-zh-TW.md`](local-openai-compatible-provider-zh-TW.md)。

## 1. 先分清三種 provider 設定（現況）

llm-wiki-km 有三條不同的 AI 設定路徑，不要混為一談：

| 路徑 | 用途 | 目前怎麼設定 | 預設 |
| --- | --- | --- | --- |
| 文件分析 | 文件進來後產生整理提案 | **無畫面、無 API 可改**（見下） | 離線 stub |
| 提問回答（Answer） | 提問頁的依據回答 | 環境變數（啟動前設定） | 停用 |
| 語意搜尋（Embedding） | 語意檢索 | 環境變數（啟動前設定） | 停用 |

### 文件分析：目前是離線 stub，沒有設定入口

- 文件分析目前只有離線 stub 實作：不連網路、不呼叫任何外部模型，產出的是待人工審閱的離線分析結果。
- 分析設定（provider／model／證據片段上限）由後端唯讀解析，預設 `stub`／`offline`／50；**目前不提供設定畫面，也不提供寫入 API**。這是刻意的現況，不是故障。
- 不要為了改分析模型去改資料庫：即使改了設定值，也不會換掉 stub 實作，只會讓紀錄與實際行為不一致。
- 之後若真的需要外部分析模型，會另行立案評估金鑰存放與資料外送邊界；在此之前，分析結果一律經「待我審核 → 草稿 → 人工發布」關卡，不會自動成為知識。

### 提問回答與語意搜尋：環境變數設定

- 以環境變數啟用，例如 `ANSWER_PROVIDER_ENABLED`、`ANSWER_PROVIDER_BASE_URL`、`ANSWER_PROVIDER_MODEL`；語意搜尋對應 `EMBEDDING_PROVIDER_*`。完整鍵名以 `src/main/resources/application.yml` 為準，本機模型範例見 [`local-openai-compatible-provider-zh-TW.md`](local-openai-compatible-provider-zh-TW.md)。
- 金鑰只由後端環境變數注入（例如 `OPENAI_API_KEY`），瀏覽器永遠不持有金鑰，也不要把金鑰寫進設定檔或知識頁面。
- 資料會送去哪裡，提問頁會揭露傳輸目的地分類；也可查詢 `GET /api/v1/system/ai-provider-egress`。揭露顯示「AI 設定不可用」時先檢查環境變數，不要假設是本機。

## 2. 備份

備份的權威集合只有三樣：`vault/`（知識頁面）、`archive/`（來源正本）、`data/knowledge.db`（資料庫）。搜尋索引、向量、圖譜都是衍生投影，還原後會重建，不進備份；金鑰與祕密永遠不進備份。

前提：備份單位是工作區根目錄，底下要有 `vault/`、`archive/`、`data/knowledge.db`。一般工作區不需要 `config/deployment.yml`（應用程式不會建立或讀取它，部署模式預設 `LOCAL_ONLY`，由環境變數決定）；若你自己放了該檔，備份會一併收錄，沒有則在清單記錄 `deployment-config=absent-default`。

步驟：

1. 停止服務（避免備份當下有人寫入；腳本會做 WAL checkpoint，但停機最穩妥）。
2. 執行備份腳本（在專案目錄下）：

   ```bash
   WORKSPACE_ROOT=/path/to/knowledge-root \
   BACKUP_DIR=/path/to/backups \
   sh deploy/backup/backup.sh
   ```

3. 確認輸出 `backup complete: ...`，並檢查新目錄裡有 `vault/`、`archive/`、`data/knowledge.db`、`MANIFEST.txt`。
4. 重新啟動服務。

其他規則：

- 保留份數預設最新 7 份，可用 `BACKUP_RETENTION_COUNT` 調整；舊份會被自動刪除，備份目的地不要放其他重要檔案。
- 缺 `vault/`、`archive/` 或資料庫時腳本會拒絕備份（部分集合不算備份）；看到 `backup refused` 先查工作區路徑是否指對，不要繞過檢查手抄檔案。
- 備份不含金鑰：還原到新機器時，環境變數要另外準備。

## 3. 還原

還原是把一份備份放到**空目錄**，再讓服務啟動驗證。不要直接覆蓋正在使用的工作區。

1. 停止服務。
2. 執行還原腳本，目標必須是空目錄（非空會被拒絕）：

   ```bash
   BACKUP_ARTIFACT=/path/to/backups/llm-wiki-km-<時間戳> \
   TARGET_ROOT=/path/to/restored-root \
   sh deploy/backup/restore.sh
   ```

3. 依腳本輸出的順序：啟動服務 → 等 Flyway 驗證／遷移 → 等搜尋、向量、圖譜投影重建 → 檢查 `GET /api/v1/system/status` 與 `GET /api/v1/system/deployment` → 全部就緒才開始使用。
4. 還原到與原來不同的路徑時，工作區紀錄裡的根路徑仍指向舊位置；最簡單是還原回原路徑。必須換路徑時，先備份再處理，不要在服務運行中改資料庫。

清單或檔案不完整時腳本會拒絕還原（fail-closed）；不要手動補檔案湊數，改用另一份完整備份。

## 4. 升級

1. 先備份（第 2 節），確認備份完成再動手。
2. 從 [GitHub Releases](https://github.com/frsvffcy/llm-wiki-km/releases) 下載新版 JAR，並以同頁 `.sha256` 核對完整性。最新已發布版以 Releases 頁為準；自行建置的 `main` 是發布後開發版，版號與已發布資產同名時內容不同，不要混用。
3. 停止服務，換上新 JAR（需要 Java 21），以相同環境變數與工作區啟動。
4. 啟動時 Flyway 會自動套用新 migration；等服務就緒後檢查 `GET /api/v1/system/status`，再開瀏覽器確認工作區與知識頁面正常。
5. 升級失敗或行為異常：停服務，回到舊 JAR；若資料庫已被新 migration 改過，改用升級前備份還原（第 3 節）再啟動舊版。已套用的 migration 不會自動倒退，所以升級前備份不能省。

## 5. 疑難排解

| 症狀 | 先查什麼 |
| --- | --- |
| 服務起不來 | Java 是否為 21（`java -version`）；8765 埠是否被占用；啟動輸出最後的錯誤訊息 |
| 瀏覽器連不上 | 服務只綁本機 `127.0.0.1:8765`；確認服務在跑、網址是 `http://localhost:8765` |
| 提問說 provider 未設定 | `ANSWER_PROVIDER_ENABLED` 與模型環境變數是否在啟動前設定；改完要重啟服務 |
| 傳輸揭露顯示不可用 | 查 `GET /api/v1/system/ai-provider-egress` 與環境變數；不要假設資料沒外送 |
| 文件分析結果很陽春 | 這是離線 stub 的預期行為（第 1 節），不是設定錯誤 |
| 掃描 PDF 顯示需要 OCR | 本機 OCR 預設關閉；依快速入門跨平台步驟安裝 tesseract（4 以上）與 `chi_tra` 語言包，以 `tesseract --version`／`--list-langs` 驗證，再以 `EXTRACTION_OCR_ENABLED=true` 啟用後重新處理；啟動 log 會警告引擎／語言缺席，Windows 未設 PATH 時改設 `EXTRACTION_OCR_BINARY_PATH` |
| 備份被拒絕 | 工作區路徑是否正確、`vault/`／`archive/`／`data/knowledge.db` 是否齊全（第 2 節） |
| 還原被拒絕 | 目標目錄是否為空、備份清單與檔案是否完整（第 3 節） |
| 上傳失敗 | 格式是否支援、單檔／批次／抽取上限（上傳區有提示）；錯誤訊息會指出原因 |

查不到原因時，保留啟動輸出與錯誤訊息原文再求助；不要貼出金鑰或完整環境變數。
