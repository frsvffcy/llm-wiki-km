package org.km.llmwiki.source;

import org.km.llmwiki.web.ApiResponse;
import org.km.llmwiki.web.PageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/v1/inbox")
public class InboxController {

    private final InboxFileService inboxFileService;
    private final InboxScanService inboxScanService;
    private final InboxListService inboxListService;
    private final WebClipService webClipService;

    public InboxController(InboxFileService inboxFileService, InboxScanService inboxScanService,
                           InboxListService inboxListService, WebClipService webClipService) {
        this.inboxFileService = inboxFileService;
        this.inboxScanService = inboxScanService;
        this.inboxListService = inboxListService;
        this.webClipService = webClipService;
    }

    @GetMapping
    public PageResponse<List<InboxDocumentRow>> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String parseStatus,
            @RequestParam(required = false) String extension,
            @RequestParam(required = false) String usability,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return inboxListService.list(status, parseStatus, extension, usability, sort, page, size);
    }

    /** Active-workspace display/readiness projection used by the document-scoped Ask UI. */
    @GetMapping("/documents/{documentId}")
    public ApiResponse<InboxDocumentRow> getDocument(@PathVariable long documentId) {
        if (documentId <= 0) {
            throw new IllegalArgumentException("documentId must be positive");
        }
        return new ApiResponse<>(inboxListService.getInboxDocument(documentId)
                .orElseThrow(() -> new DocumentNotFoundException(documentId)));
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/files/{documentId}")
    public org.springframework.http.ResponseEntity<Void> delete(
            @org.springframework.web.bind.annotation.PathVariable long documentId) {
        inboxFileService.delete(documentId);
        return org.springframework.http.ResponseEntity.noContent().build();
    }

    /** 移除復原（#786 F14）：還原保留期內的軟刪除文件；失敗為 typed 409。 */
    @PostMapping("/files/{documentId}/restore")
    public org.springframework.http.ResponseEntity<Void> restore(
            @org.springframework.web.bind.annotation.PathVariable long documentId) {
        inboxFileService.restore(documentId);
        return org.springframework.http.ResponseEntity.noContent().build();
    }

    @PostMapping("/rescan")
    public ApiResponse<RescanResponse> rescan() {
        return new ApiResponse<>(inboxScanService.rescan());
    }

    @PostMapping("/files")
    public ResponseEntity<ApiResponse<UploadedFileResponse>> upload(
            @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "false") boolean autoProcess) {
        UploadedFileResponse response = inboxFileService.upload(file, autoProcess);
        return ResponseEntity.status(HttpStatus.CREATED).body(new ApiResponse<>(response));
    }

    /** 網頁剪藏（#764）：使用者明確觸發的 egress，SSRF 防護見 WebClipFetcher。 */
    @PostMapping("/clips")
    public ResponseEntity<ApiResponse<WebClipService.ClipResponse>> clip(
            @org.springframework.web.bind.annotation.RequestBody WebClipService.ClipRequest request) {
        WebClipService.ClipResponse response = webClipService.clip(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(new ApiResponse<>(response));
    }

    @PostMapping("/files/batch")
    public ApiResponse<BatchUploadResponse> uploadBatch(
            @RequestParam(value = "files", required = false) List<MultipartFile> files,
            @RequestParam(value = "files[]", required = false) List<MultipartFile> filesWithBrackets,
            @RequestParam(defaultValue = "false") boolean autoProcess) {
        List<MultipartFile> all = new ArrayList<>();
        if (files != null) {
            all.addAll(files);
        }
        if (filesWithBrackets != null) {
            all.addAll(filesWithBrackets);
        }
        if (all.isEmpty()) {
            throw new IllegalArgumentException("at least one file is required");
        }
        return new ApiResponse<>(inboxFileService.uploadAll(all, autoProcess));
    }
}
