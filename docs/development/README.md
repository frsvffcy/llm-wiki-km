# 開發文件索引

> 狀態：`CURRENT`。本目錄說明某項能力如何實作與驗證；權威來源是對應 Issue
> 加上程式碼與測試，本索引只提供可點入口，不是待辦清單（Refs #780）。

## 常駐規範

- [語言與術語規範](language-and-terminology.md)——人類可讀文字的單一規範來源
- [測試工作流程](testing.md)——測試分層、持續整合責任與完成稽核證據格式
- [模型與執行者路由](model-routing.md)——任務形狀、升級與校準政策
- [動作風險與自主權](action-risk-autonomy.md)——自主權關卡與能力對照
- [驗收條件與證據追溯](criterion-evidence-traceability.md)——驗收條件編號與證據列寫法
- [GitHub 交付治理](github-delivery-governance.md)——分支保護、合併設定與交付關卡
- [公開內容安全掃描](repository-public-hygiene.md)——公開儲存庫內容檢查

## 能力實作與決策紀錄

- [同步文件抽取資源契約](issue-287-bounded-document-extraction.md)（#287）
- [MCP 傳輸相容性決策](issue-330-mcp-transport-compatibility.md)（#330）
- [查詢轉換召回評估](issue-390-query-transformation-evaluation.md)（#390）
- [查詢轉換正式採用](issue-401-query-transformation-production-adoption.md)（#401）
- [查詢轉換發布決策](issue-408-query-transformation-release-decision.md)（#408）
- [遠端個人部署評估](issue-393-remote-personal-deployment-evaluation.md)（#393）
- [遠端部署維運](issue-418-remote-deployment-operations.md)（#418）
- [擁有者憑證金鑰衍生](issue-423-owner-credential-kdf.md)（#423）
- [權威圖譜進入實作企劃](issue-246-canonical-graph-ingress-plan.md)（#246）
- [搜尋未命中五分類評測](issue-575-retrieval-miss-attribution-evaluation.md)（#575）
- [範圍限定提問投影修正](issue-605-scoped-ask-query-projection.md)（#605）
- [有依據回答即時服務量測](issue-682-grounded-answer-live-provider-measurement.md)（#682）
- [提示快取適用性評估](prompt-caching-evaluation.md)（#354）
- [Unicode 格式字元正規化評估](unicode-format-chars-normalization-evaluation.md)（#380）
- [結構優先檢索演進方向](structure-first-rag-roadmap.md)（#290）

## 歷史決策紀錄

- [下一版版本決策與正式環境變更對帳](issue-642-release-scope-decision.md)（#642，`HISTORICAL`）
- [v0.2.0 產品觸發決策](v020-product-trigger-decision-20260916.md)

未標狀態的歷史紀錄保留當時脈絡，不回溯翻譯或改寫；現行行為以程式碼與測試為準。
