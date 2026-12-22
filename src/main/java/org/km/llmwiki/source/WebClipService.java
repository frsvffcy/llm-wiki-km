package org.km.llmwiki.source;

import org.km.llmwiki.workspace.NoActiveWorkspaceException;
import org.km.llmwiki.workspace.WorkspaceResponse;
import org.km.llmwiki.workspace.WorkspaceService;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * 網頁剪藏服務（#764）：使用者明確觸發的 egress。先確認 active
 * workspace 才連線；擷取成功後以 HTML 檔案存入 inbox、記錄來源
 * URL 為 provenance，並走既有 extraction → chunking → indexing
 * 管線（autoProcess 時排入既有 INGEST job）。擷取失敗 typed 拋出，
 * 不建立任何文件列或空殼檔案。
 */
@Service
public class WebClipService {

    private final WorkspaceService workspaceService;
    private final WebClipFetcher fetcher;
    private final InboxFileService inboxFileService;
    private final IngestProcessingService ingestProcessingService;

    public WebClipService(WorkspaceService workspaceService, WebClipFetcher fetcher,
                          InboxFileService inboxFileService,
                          IngestProcessingService ingestProcessingService) {
        this.workspaceService = workspaceService;
        this.fetcher = fetcher;
        this.inboxFileService = inboxFileService;
        this.ingestProcessingService = ingestProcessingService;
    }

    public record ClipRequest(String url, Boolean autoProcess) {
    }

    public record ClipResponse(Long documentId, String fileName, String status,
                               boolean duplicate, String sourceUrl) {
    }

    public ClipResponse clip(ClipRequest request) {
        if (request == null || request.url() == null || request.url().isBlank()) {
            throw WebClipException.invalidUrl();
        }
        WorkspaceResponse workspace = workspaceService.findActiveWithoutValidation()
                .orElseThrow(NoActiveWorkspaceException::new);
        WebClipFetcher.FetchedPage page = fetcher.fetch(request.url());
        String fileName = clipFileName(page.finalUrl());
        UploadedFileResponse stored = inboxFileService.storeBytes(
                workspace, fileName, page.body(), page.contentType(),
                page.finalUrl().toString());
        boolean autoProcess = Boolean.TRUE.equals(request.autoProcess());
        if (autoProcess && !stored.duplicate()) {
            ingestProcessingService.enqueue(workspace.id(), List.of(stored.documentId()));
        }
        return new ClipResponse(stored.documentId(), stored.fileName(), stored.status(),
                stored.duplicate(), page.finalUrl().toString());
    }

    /** 由最終 URL 衍生安全檔名：host＋path slug＋.html，長度有界。 */
    static String clipFileName(URI url) {
        StringBuilder name = new StringBuilder();
        String host = url.getHost() == null ? "web-clip" : url.getHost();
        name.append(host.toLowerCase(Locale.ROOT));
        String path = url.getPath() == null ? "" : url.getPath();
        for (String segment : path.split("/")) {
            if (segment.isBlank()) {
                continue;
            }
            String slug = segment.toLowerCase(Locale.ROOT)
                    .replaceAll("\\.(html?|xhtml|php|aspx?|jsp)$", "")
                    .replaceAll("[^a-z0-9\\u4e00-\\u9fff]+", "-")
                    .replaceAll("^-+|-+$", "");
            if (!slug.isEmpty()) {
                name.append('-').append(slug);
            }
            if (name.length() > 80) {
                break;
            }
        }
        String base = name.length() > 100 ? name.substring(0, 100) : name.toString();
        base = base.replaceAll("-+$", "");
        if (base.isBlank()) {
            base = "web-clip";
        }
        return base + ".html";
    }
}
