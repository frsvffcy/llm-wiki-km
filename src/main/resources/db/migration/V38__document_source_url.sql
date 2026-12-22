-- #764 網頁剪藏：記錄剪藏文件的來源 URL（provenance）。
-- 上傳／rescan 文件為 NULL；只有經網頁剪藏擷取的文件帶值。
ALTER TABLE document ADD COLUMN source_url TEXT;
