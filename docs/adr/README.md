# 架構決策記錄索引

> 狀態：`CURRENT`。本目錄是架構決策的權威來源，記錄為什麼做這些決策；
> 現行行為仍以 latest `main` 的程式碼、Flyway migrations 與 contract tests 為準，
> 本索引只提供可點入口，不複製決策內容（Refs #780）。

## 決策清單

- [0001](0001-cjk-fts-tokenizer-and-retrieval-strategy.md)——中文全文檢索斷詞與檢索策略
- [0002](0002-grounded-answer-contract-v2.md)——有依據回答契約第二版，移除模型自報的服務提供者中繼資料
- [0003](0003-vector-capability-and-sqlite-vec-feasibility.md)——向量能力與 sqlite-vec 可行性邊界
- [0004](0004-provider-neutral-embedding-contract.md)——服務提供者中立的向量嵌入契約與轉接邊界
- [0005](0005-hybrid-retrieval-fusion-contract.md)——關鍵字與向量混合檢索融合契約
- [0006](0006-bounded-storage-level-vector-knn.md)——有界的儲存層向量近鄰搜尋與權威重新驗證
- [0007](0007-provider-neutral-knowledge-graph-and-graph-retrieval.md)——服務提供者中立的知識圖譜與圖譜檢索能力邊界
- [0008](0008-arcadedb-embedded-projection-feasibility-spike.md)——ArcadeDB 嵌入式投影轉接可行性試驗
- [0009](0009-arcadedb-production-projection-adoption.md)——ArcadeDB 正式圖譜投影採用
- [0010](0010-canonical-graph-ingress-currentness.md)——權威圖譜進入與現行性
- [0011](0011-bounded-graph-retrieval-snapshot-currentness.md)——有界圖譜檢索與查詢時快照現行性
- [0012](0012-deterministic-canonical-graph-relation-profile.md)——確定性權威圖譜關係設定第二版與版本遷移
- [0013](0013-evidence-context-projection-and-compaction-policy.md)——證據上下文投影與版本化壓縮政策
- [0014](0014-second-stage-rerank-adoption.md)——確定性第二階段重新排序正式採用

新增決策時依編號順序新增檔案，並同步在本索引加一列；已發布決策不回溯改寫，
取代關係寫在新決策內。
