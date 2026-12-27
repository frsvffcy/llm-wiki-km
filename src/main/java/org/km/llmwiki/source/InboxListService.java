package org.km.llmwiki.source;

import org.km.llmwiki.web.PageResponse;
import org.km.llmwiki.workspace.NoActiveWorkspaceException;
import org.km.llmwiki.workspace.WorkspaceResponse;
import org.km.llmwiki.workspace.WorkspaceService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Service
public class InboxListService {

    private static final int MAX_PAGE_SIZE = 200;
    private static final Map<String, String> SORTABLE_COLUMNS = Map.of(
            "createdAt", "created_at",
            "fileName", "file_name",
            "fileSize", "file_size",
            "status", "status");

    private final WorkspaceService workspaceService;
    private final DocumentRepository documentRepository;
    private final DocumentUsabilityReadinessService readinessService;

    public InboxListService(WorkspaceService workspaceService,
                            DocumentRepository documentRepository,
                            DocumentUsabilityReadinessService readinessService) {
        this.workspaceService = workspaceService;
        this.documentRepository = documentRepository;
        this.readinessService = readinessService;
    }

    /**
     * Inbox list contract (#451): {@code status} filters the document lifecycle column
     * ({@code DOCUMENT.STATUS}) and {@code parseStatus} filters the independent extraction
     * column ({@code DOCUMENT.PARSE_STATUS}). Neither filter is mapped onto the other column.
     *
     * <p>可用狀態篩選（#786 F21）：{@code usability} 是後端合成投影（active INGEST＋
     * extraction＋Source FTS sync/freshness），唯一權威為
     * {@link DocumentUsabilityReadinessService}；新鮮度指紋無法以 SQL 複製而不漂移，
     * 故帶 usability 時分批掃描基礎篩選後的候選列、逐列 resolve 後過濾再分頁，
     * 總數為實際符合數。未帶 usability 時維持原 SQL 分頁路徑不變。
     */
    public PageResponse<List<InboxDocumentRow>> list(String status, String parseStatus, String extension,
                                                     String usability, String sort, Integer page,
                                                     Integer size) {
        WorkspaceResponse workspace = workspaceService.findActiveWithoutValidation()
                .orElseThrow(NoActiveWorkspaceException::new);

        String statusFilter = validateStatus(status, "status");
        String parseStatusFilter = validateStatus(parseStatus, "parseStatus");
        String extensionFilter = normalizeExtension(extension);
        DocumentUsabilityReadiness.Status usabilityFilter = validateUsability(usability);
        String orderBy = resolveOrderBy(sort);
        int pageNumber = requiredPage(page);
        int pageSize = boundedSize(size);

        if (usabilityFilter != null) {
            return listFilteredByUsability(workspace.id(), statusFilter, parseStatusFilter,
                    extensionFilter, usabilityFilter, orderBy, pageNumber, pageSize);
        }

        long totalElements = documentRepository.countInboxDocuments(workspace.id(), statusFilter,
                parseStatusFilter, extensionFilter);
        List<InboxDocumentRow> items = totalElements == 0
                ? List.of()
                : documentRepository.findInboxDocuments(workspace.id(), statusFilter, parseStatusFilter,
                        extensionFilter, orderBy, pageSize, pageNumber * pageSize)
                        .stream()
                        .map(row -> row.withUsability(readinessService.resolve(workspace.id(), row)))
                        .toList();

        return PageResponse.of(items, pageNumber, pageSize, totalElements);
    }

    private PageResponse<List<InboxDocumentRow>> listFilteredByUsability(
            long workspaceId, String statusFilter, String parseStatusFilter,
            String extensionFilter, DocumentUsabilityReadiness.Status usabilityFilter,
            String orderBy, int pageNumber, int pageSize) {
        List<InboxDocumentRow> matches = new java.util.ArrayList<>();
        int offset = 0;
        while (true) {
            List<InboxDocumentRow> batch = documentRepository.findInboxDocuments(workspaceId,
                    statusFilter, parseStatusFilter, extensionFilter, orderBy,
                    MAX_PAGE_SIZE, offset);
            if (batch.isEmpty()) {
                break;
            }
            for (InboxDocumentRow row : batch) {
                DocumentUsabilityReadiness readiness = readinessService.resolve(workspaceId, row);
                if (readiness.status() == usabilityFilter) {
                    matches.add(row.withUsability(readiness));
                }
            }
            if (batch.size() < MAX_PAGE_SIZE) {
                break;
            }
            offset += MAX_PAGE_SIZE;
        }
        int from = Math.min(pageNumber * pageSize, matches.size());
        int to = Math.min(from + pageSize, matches.size());
        return PageResponse.of(List.copyOf(matches.subList(from, to)),
                pageNumber, pageSize, matches.size());
    }

    private static DocumentUsabilityReadiness.Status validateUsability(String usability) {
        if (usability == null || usability.isBlank()) {
            return null;
        }
        try {
            return DocumentUsabilityReadiness.Status.valueOf(
                    usability.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Unknown usability filter: " + usability);
        }
    }

    public Optional<InboxDocumentRow> getInboxDocument(long documentId) {
        WorkspaceResponse workspace = workspaceService.findActiveWithoutValidation()
                .orElseThrow(NoActiveWorkspaceException::new);
        return documentRepository.findInboxDocument(workspace.id(), documentId)
                .map(row -> row.withUsability(readinessService.resolve(workspace.id(), row)));
    }

    private static String validateStatus(String status, String paramName) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        try {
            return DocumentStatus.valueOf(normalized).name();
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Unknown " + paramName + " filter: " + status);
        }
    }

    static String normalizeExtension(String extension) {
        if (extension == null) {
            return null;
        }
        String normalized = extension.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return null;
        }
        if (normalized.startsWith(".")) {
            normalized = normalized.substring(1);
        }
        return normalized.isEmpty() ? null : normalized;
    }

    private static String resolveOrderBy(String sort) {
        if (sort == null || sort.isBlank()) {
            return "created_at DESC";
        }
        String[] parts = sort.split(",", 2);
        String columnKey = parts[0].trim();
        String column = SORTABLE_COLUMNS.get(columnKey);
        if (column == null) {
            throw new IllegalArgumentException("Unsupported sort field: " + columnKey
                    + ", allowed: " + SORTABLE_COLUMNS.keySet());
        }
        String direction = "asc";
        if (parts.length > 1 && !parts[1].isBlank()) {
            direction = parts[1].trim().toLowerCase(Locale.ROOT);
            if (!direction.equals("asc") && !direction.equals("desc")) {
                throw new IllegalArgumentException("Unsupported sort direction: " + parts[1]);
            }
        }
        return column + " " + direction.toUpperCase(Locale.ROOT);
    }

    private static int requiredPage(Integer page) {
        if (page != null && page < 0) {
            throw new IllegalArgumentException("page must be >= 0");
        }
        return page == null ? 0 : page;
    }

    private static int boundedSize(Integer size) {
        int resolved = size == null ? 20 : size;
        if (resolved < 1) {
            throw new IllegalArgumentException("size must be >= 1");
        }
        if (resolved > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be <= " + MAX_PAGE_SIZE);
        }
        return resolved;
    }
}
