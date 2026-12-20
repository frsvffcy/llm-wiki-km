-- #749：知識缺口顯式標記與 hash 聚合計數（#735 第 6 點）。
-- 只有使用者在 INSUFFICIENT 結果按下「標記為知識缺口」才寫入（人觸發，
-- 比照 Ask→Proposal 模式）；不做被動 telemetry、不存答案與完整對話。
-- 同一 workspace 內以正規化問題 hash 聚合：重複標記只累計次數與
-- last_seen_at，不產生重複列。question_text 僅因顯式標記而保存，供
-- pull-based 清單可讀呈現。dismissed_at 為人工忽略；到期淡出由讀取端
-- 以 last_seen_at 判斷，不刪除資料。

CREATE TABLE knowledge_gap (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    workspace_id INTEGER NOT NULL REFERENCES workspace(id),
    question_hash TEXT NOT NULL,
    question_text TEXT NOT NULL,
    outcome TEXT NOT NULL,
    mark_count INTEGER NOT NULL DEFAULT 1,
    last_retrieved_evidence_count INTEGER NOT NULL DEFAULT 0,
    first_seen_at TEXT NOT NULL,
    last_seen_at TEXT NOT NULL,
    dismissed_at TEXT,
    UNIQUE (workspace_id, question_hash)
);

CREATE INDEX idx_knowledge_gap_workspace_last_seen
    ON knowledge_gap(workspace_id, last_seen_at);
