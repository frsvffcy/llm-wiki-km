package org.km.llmwiki.wiki;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 唯讀匯出已發布 Wiki 為可攜 Markdown 包（#741）。
 *
 * <p>成功回應為 ZIP 二進位下載，是 ApiResponse envelope 的唯一例外；
 * 失敗仍走 typed {@code ApiError}。匯出不觸碰權威內容、不提供匯回。
 */
@RestController
@RequestMapping("/api/v1/wiki")
public class WikiExportController {

    private final WikiExportService exportService;

    public WikiExportController(WikiExportService exportService) {
        this.exportService = exportService;
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false, defaultValue = "false") boolean includeSources) {
        byte[] zip = exportService.exportPortablePackage(includeSources);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("llm-wiki-export.zip")
                        .build().toString())
                .body(zip);
    }
}
