package org.km.llmwiki.rag;

/** Provider-neutral request for one deterministic three-modality fusion retrieval. */
public record FusedEvidenceRequest(String query, Integer maxItems, Integer maxCharacters,
                                   boolean includeGraph, Long documentId,
                                   org.km.llmwiki.search.SystemTimeRange timeRange) {

    public FusedEvidenceRequest(String query, Integer maxItems, Integer maxCharacters,
                                boolean includeGraph, Long documentId) {
        this(query, maxItems, maxCharacters, includeGraph, documentId, null);
    }

    public FusedEvidenceRequest(String query, Integer maxItems, Integer maxCharacters,
                                boolean includeGraph) {
        this(query, maxItems, maxCharacters, includeGraph, null, null);
    }

    public FusedEvidenceRequest {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Fusion query is required");
        }
        if (documentId != null && documentId <= 0) {
            throw new IllegalArgumentException("Fusion documentId must be positive");
        }
        timeRange = timeRange == null
                ? org.km.llmwiki.search.SystemTimeRange.none() : timeRange;
    }

    public FusedEvidenceRequest withTimeRange(org.km.llmwiki.search.SystemTimeRange range) {
        return new FusedEvidenceRequest(query, maxItems, maxCharacters, includeGraph,
                documentId, range);
    }

    public static FusedEvidenceRequest of(String query) {
        return new FusedEvidenceRequest(query, null, null, true, null);
    }

    public static FusedEvidenceRequest of(String query, Integer maxItems, Integer maxCharacters,
                                          boolean includeGraph) {
        return new FusedEvidenceRequest(query, maxItems, maxCharacters, includeGraph, null);
    }

    public static FusedEvidenceRequest scoped(String query, Integer maxItems,
                                              Integer maxCharacters, long documentId) {
        return new FusedEvidenceRequest(query, maxItems, maxCharacters, false, documentId);
    }
}
