# docs 導覽

> 狀態：`CURRENT`。本文件是 `docs/` 的導航與責任說明，不是 executable contract。
> 可執行權威來源見各節所指（Flyway、Controllers＋contract tests、ADR、GitHub Issues、Git／PR／CI）。

## 權威來源順序

```text
Schema authority
→ Flyway migrations（src/main/resources/db/migration/ ＋ src/main/java/db/migration/）

API authority
→ latest main Controllers + API contract tests

Architecture decisions
→ docs/adr/

Current work / roadmap ownership
→ GitHub Issues + Phase Gate + AGENTS.md

Delivery evidence
→ Git / PR / CI

Current docs
→ 對上述 authority 的導航與解釋，不複製成第二份 executable truth
```

## 目錄責任

```text
architecture/        = 現在系統長什麼樣
adr/                 = 為什麼做這些決策
development/         = 某項能力如何實作 / 驗證
evaluations/         = 某方案值不值得採用 / 歷史 review evidence
measurements/        = benchmark / measurement evidence
guides/              = 人怎麼理解、學習系統
architecture/legacy/ = 我們以前怎麼想；不可作 current contract
```

| 目錄 | 內容 | 權威來源 | 不可作什麼 |
| --- | --- | --- | --- |
| `architecture/` | Current VoT：system-overview、use-cases、capability-map、schema、api | Flyway／Controllers＋tests／ADR／Issues 的導航投影 | 不得成為第二份 executable schema／API contract |
| `architecture/legacy/` | 02／10／11／12／13 原始長文件＋14／15 planning 的凍結歷史快照 | 無（`HISTORICAL`／non-authoritative） | 不得引用為 current table／endpoint／package／roadmap |
| `adr/` | 架構決策記錄（ADR 0001～0014） | 決策權威來源 | 不得被 current docs 反向改寫 |
| `development/` | 能力實作／驗證說明（含 testing、model-routing、action-risk、治理與各 Issue design record） | 對應 Issue＋code／tests | 不是 roadmap backlog |
| `development/issue-642-release-scope-decision.md` | 歷史版本範圍決策紀錄（`HISTORICAL`，0.3.0 已發布） | `v0.2.1` → 當時 main 的可追溯範圍紀錄 | 不得讀成現行下一版決策 |
| `evaluations/` | 評估決策證據（含歷史 review；見 `evaluations/README.md` 的 `TRACK_FULL`／`LINEAGE_ONLY` 治理） | 當時評估證據；current status 以 lineage／Issue／ADR／latest code 為準 | 不得自動升格為 adoption／backlog |
| `measurements/` | 基準測試／量測證據 | 當次量測方法與結果 | 不得升格為長期 SLA |
| `release/` | 已發布版本紀錄（最新 v0.3.3）與候選程序 | 對應 tag／Release／候選項的來源文件 | 候選說明不代表已發布或已通過發布關卡 |
| `guides/` | Current 學習指南（Markdown single-source） | Learning aid；`≠ Executable Contract ≠ ADR authority` | 不得反向定義 runtime |

## 文件狀態標記

Current／legacy／evaluation／guide 採用可見頁首標記，至少可辨識：

- `CURRENT`——latest `main` 可執行、有測試的現況導航
- `HISTORICAL`——曾有效或早期設計，現非執行契約
- `PROPOSED`／`CONDITIONAL`——未批准或條件式候選（需證據關卡＋另開 Issue）
- 每份 current 文件另標 `executable authority`／相關 ADR／`superseded-by`（適用時）

避免在每份文件重複維護大量 current schema／API inventory；inventory 的 executable truth
永遠在 Flyway／Controllers／tests，不在 `docs/`。

## 入口

- 新手 5–10 分鐘導覽：[guides/getting-started-zh-TW.md](guides/getting-started-zh-TW.md)
- 下載已發布版（最新 v0.3.3，不需 Maven 建置）：[GitHub Releases](https://github.com/frsvffcy/llm-wiki-km/releases)；版本紀錄見 [release/v0.3.3-release-notes.md](release/v0.3.3-release-notes.md)（已正式發布）
- 全離線 Ask／本機模型設定：[guides/local-openai-compatible-provider-zh-TW.md](guides/local-openai-compatible-provider-zh-TW.md)
- 任務指南（備份／還原、升級、疑難排解、provider 設定現況）：[guides/operations-zh-TW.md](guides/operations-zh-TW.md)
- 外部 agent 邊界與 Worklog 慣例：[guides/external-agent-rules-zh-TW.md](guides/external-agent-rules-zh-TW.md)
- 每日日誌與 after-action 輕量慣例：[guides/daily-journal-zh-TW.md](guides/daily-journal-zh-TW.md)
- 歷史問題評估集（local-only 手動量測）：[guides/historical-eval-set-zh-TW.md](guides/historical-eval-set-zh-TW.md)
- 語言與術語單一規範：[development/language-and-terminology.md](development/language-and-terminology.md)
- 現在系統長什麼樣：[architecture/README.md](architecture/README.md) → [architecture/system-overview.md](architecture/system-overview.md)
- 支援哪些流程：[architecture/use-cases.md](architecture/use-cases.md)
- 能力由誰持有：[architecture/capability-map.md](architecture/capability-map.md)
- Schema 責任與生命週期：[architecture/schema.md](architecture/schema.md)
- API surface 與邊界：[architecture/api.md](architecture/api.md)
- 歷史版本範圍決策範例：[development/issue-642-release-scope-decision.md](development/issue-642-release-scope-decision.md)（`HISTORICAL`）
- 發布候選程序：[release/release-candidate-procedure-v1.md](release/release-candidate-procedure-v1.md)
- 以前怎麼想：[architecture/legacy/README.md](architecture/legacy/README.md)（`HISTORICAL` 索引）
- 如何學習：[guides/architecture-learning-guide.md](guides/architecture-learning-guide.md)
- 為什麼這樣決策：[adr/README.md](adr/README.md)
- 如何實作／驗證：[development/README.md](development/README.md)（含 [testing.md](development/testing.md)）
- 版本紀錄與發布程序：[release/README.md](release/README.md)
- 評估證據治理：[evaluations/README.md](evaluations/README.md)
- 歷史 review 證據：[evaluations/2026-09-10-local-personal-wiki-architecture-review.md](evaluations/2026-09-10-local-personal-wiki-architecture-review.md)

## 語言與學習入口

使用者入口與 current 文件預設採繁體中文（臺灣用語）。技術識別字、API path、JSON key、enum、CLI／library 名稱與外部原文依規範保留英文。新增或修改人類可讀文字前，請先閱讀
[`development/language-and-terminology.md`](development/language-and-terminology.md)；第一次使用產品則從
[`guides/getting-started-zh-TW.md`](guides/getting-started-zh-TW.md) 開始。

這兩份文件是現行文件治理與學習輔助，不取代 Flyway、Controllers、contract tests、ADR 或 GitHub Issues 的可執行權威來源。

Refs #410。
