package org.km.llmwiki.search;

import java.util.List;

/** Workspace-scoped canonical document state used to derive the rebuildable Source FTS projection. */
public record SourceSearchAuthorityDocument(long workspaceId, long documentId, String documentName,
                                            String documentSha256, String documentStatus,
                                            String parseStatus,
                                            List<SourceSearchAuthorityChunk> chunks,
                                            String ingestedAt,
                                            String textSource,
                                            Double ocrAverageConfidence) {
    public SourceSearchAuthorityDocument {
        if (documentSha256 == null || documentSha256.isBlank()) {
            throw new IllegalArgumentException("Source document authority requires the archive sha256");
        }
        chunks = List.copyOf(chunks);
    }

    /** Compatibility constructor before #751 system-time exposure. */
    public SourceSearchAuthorityDocument(long workspaceId, long documentId, String documentName,
                                         String documentSha256, String documentStatus,
                                         String parseStatus,
                                         List<SourceSearchAuthorityChunk> chunks) {
        this(workspaceId, documentId, documentName, documentSha256, documentStatus,
                parseStatus, chunks, null, null, null);
    }

    /** Compatibility constructor before #760 OCR provenance. */
    public SourceSearchAuthorityDocument(long workspaceId, long documentId, String documentName,
                                         String documentSha256, String documentStatus,
                                         String parseStatus,
                                         List<SourceSearchAuthorityChunk> chunks,
                                         String ingestedAt) {
        this(workspaceId, documentId, documentName, documentSha256, documentStatus,
                parseStatus, chunks, ingestedAt, null, null);
    }
}
