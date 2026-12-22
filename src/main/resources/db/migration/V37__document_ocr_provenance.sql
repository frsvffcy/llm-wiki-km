-- #760：本機 OCR provenance。OCR 文字不是原文，引用時必須可區分；
-- chunk 身分（SOURCE_CHUNK:<id>）不變，文件層保存 extractionMethod、
-- 引擎與版本、語言、policy version 與信心（文件平均＋逐頁，bounded）。
-- 非 OCR 文件無列；re-extraction 時與 extracted content／chunks 同交易
-- 原子替換或刪除，不留 stale provenance。

CREATE TABLE document_ocr_provenance (
    document_id INTEGER PRIMARY KEY
        REFERENCES document(id) ON DELETE CASCADE,
    extraction_method TEXT NOT NULL,
    engine TEXT NOT NULL,
    engine_version TEXT NOT NULL,
    language TEXT NOT NULL,
    policy_version TEXT NOT NULL,
    page_count INTEGER NOT NULL,
    ocr_page_count INTEGER NOT NULL,
    average_confidence REAL,
    page_confidences_json TEXT NOT NULL DEFAULT '[]',
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
