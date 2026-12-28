package org.km.llmwiki.ai.ask;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.km.llmwiki.ai.answer.AnswerContextProvenance;
import org.km.llmwiki.ai.answer.AnswerProviderMetadata;
import org.km.llmwiki.ai.answer.AnswerContextDiagnostics;
import org.km.llmwiki.rag.RerankNoOpReason;
import org.km.llmwiki.rag.RerankStatus;
import org.km.llmwiki.ai.answer.ContextProjectionFailureType;
import org.km.llmwiki.ai.answer.ProjectionKind;
import org.km.llmwiki.ai.answer.ProviderUsageStatus;
import org.km.llmwiki.rag.EvidenceKind;
import org.km.llmwiki.rag.RetrievalDiagnostics;
import org.km.llmwiki.ai.query.QueryTransformationStatus;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Safe, provider-neutral response projection for the Ask REST API. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AskApiResponse(
        AskStatus status,
        String answer,
        boolean insufficientEvidence,
        String refusalMessage,
        List<ClosestEvidence> closestEvidence,
        List<Citation> citations,
        ProviderMetadata providerMetadata,
        ExecutionMetadata executionMetadata,
        RetrievalMetadata retrievalMetadata
) {

    private static final Pattern SAFE_CONTEXT_POLICY_VERSION =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    public AskApiResponse(AskStatus status, String answer, boolean insufficientEvidence,
                          List<Citation> citations, ProviderMetadata providerMetadata,
                          ExecutionMetadata executionMetadata) {
        this(status, answer, insufficientEvidence, null, null, citations, providerMetadata,
                executionMetadata, null);
    }

    /** 相容建構子（#788 前的形狀）：無拒答欄位。 */
    public AskApiResponse(AskStatus status, String answer, boolean insufficientEvidence,
                          List<Citation> citations, ProviderMetadata providerMetadata,
                          ExecutionMetadata executionMetadata,
                          RetrievalMetadata retrievalMetadata) {
        this(status, answer, insufficientEvidence, null, null, citations, providerMetadata,
                executionMetadata, retrievalMetadata);
    }

    public AskApiResponse {
        citations = citations == null ? List.of() : List.copyOf(citations);
        closestEvidence = closestEvidence == null ? null : List.copyOf(closestEvidence);
    }

    static AskApiResponse from(AskResult result) {
        boolean refused = result.insufficientEvidence();
        return new AskApiResponse(
                result.status(),
                result.answerText().orElse(null),
                refused,
                // #788：拒答文案固定、不由 provider 生成；最接近證據只在拒答時附上，
                // 明確標示於前端且不列為引用（citations 維持空）。
                refused ? NoSourceRefusal.MESSAGE : null,
                refused ? result.suppliedEvidence().stream()
                        .map(ClosestEvidence::from).toList() : null,
                result.citations().stream().map(Citation::from).toList(),
                result.providerMetadata().map(ProviderMetadata::from).orElse(null),
                ExecutionMetadata.from(result.executionMetadata()),
                RetrievalMetadata.from(result.retrievalDiagnostics()));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Citation(String citationId, EvidenceKind evidenceKind, Provenance provenance) {
        static Citation from(AskCitation citation) {
            return new Citation(citation.citationId(), citation.evidenceKind(),
                    Provenance.from(citation.provenance()));
        }
    }

    /**
     * 拒答時附上的最接近證據（#788）：刻意不帶 citationId，不得冒充引用；
     * 前端以固定標示呈現（未能支撐回答、不列為引用）。最小投影只留類型與
     * 標題／文件名稱——不帶路徑、身分或內容，維持拒答投影不洩漏證據細節
     * 的既有安全契約。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ClosestEvidence(EvidenceKind evidenceKind, String title) {
        static ClosestEvidence from(AskCitation citation) {
            String title = switch (citation.provenance()) {
                case AnswerContextProvenance.Wiki wiki -> wiki.title();
                case AnswerContextProvenance.Source source -> source.documentName();
            };
            return new ClosestEvidence(citation.evidenceKind(), title);
        }
    }

    /** Human-usable provenance; it deliberately has no internal content or hash fields. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Provenance(
            String type,
            String title,
            String path,
            Integer revision,
            String knowledgeId,
            String documentName,
            Long documentId,
            Long sourceChunkId,
            Integer chunkNo,
            Integer pageNo,
            String section,
            String headingPath,
            String publishedAt,
            String ingestedAt,
            String textSource,
            Double ocrAverageConfidence
    ) {
        static Provenance from(AnswerContextProvenance provenance) {
            return switch (provenance) {
                case AnswerContextProvenance.Wiki wiki -> new Provenance(
                        "WIKI", wiki.title(), safeWikiPath(wiki.path()), wiki.revision(),
                        wiki.knowledgeId(),
                        null, null, null, null, null, null, null, wiki.publishedAt(), null,
                        null, null);
                case AnswerContextProvenance.Source source -> new Provenance(
                        "SOURCE", null, null, null, null, source.documentName(), source.documentId(),
                        source.sourceChunkId(), source.chunkNo(), source.pageNo(), source.section(),
                        source.headingPath(), null, source.ingestedAt(),
                        source.textSource(), source.ocrAverageConfidence());
            };
        }

        private static String safeWikiPath(String path) {
            if (path == null || path.isBlank() || path.indexOf('\0') >= 0
                    || path.startsWith("/") || path.startsWith("\\")
                    || path.matches("^[A-Za-z]:[\\\\/].*")) {
                return null;
            }
            String normalized = path.replace('\\', '/');
            if (normalized.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) {
                return null;
            }
            for (String segment : normalized.split("/", -1)) {
                if (segment.equals("..")) {
                    return null;
                }
            }
            return normalized;
        }
    }

    public record ProviderMetadata(String provider, String model) {
        static ProviderMetadata from(AnswerProviderMetadata metadata) {
            return new ProviderMetadata(metadata.provider(), metadata.model());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ExecutionMetadata(
            int retrievedEvidenceItems,
            int contextEvidenceItems,
            int contextCodePoints,
            boolean contextTruncated,
            ContextDiagnostics contextDiagnostics,
            String rerankPolicyVersion,
            RerankStatus rerankStatus,
            RerankNoOpReason rerankNoOpReason,
            QueryTransformationMetadata queryTransformation
    ) {
        static ExecutionMetadata from(AskExecutionMetadata metadata) {
            return new ExecutionMetadata(metadata.retrievedEvidenceItems(),
                    metadata.contextEvidenceItems(), metadata.contextCodePoints(),
                    metadata.contextTruncated(),
                    ContextDiagnostics.from(metadata.contextDiagnostics()),
                    metadata.rerankPolicyVersion(), metadata.rerankStatus(),
                    metadata.rerankNoOpReason(),
                    QueryTransformationMetadata.from(metadata.queryTransformation()));
        }
    }

    /** Bounded per-Ask query transformation facts; query content is never exposed here. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record QueryTransformationMetadata(
            String policyVersion,
            QueryTransformationStatus status,
            org.km.llmwiki.ai.query.QueryTransformationApplicability applicability,
            ProviderUsageStatus providerUsageStatus,
            int retrievalInputCount,
            Long providerLatencyMs,
            Integer providerInputTokens,
            Integer providerOutputTokens,
            Integer providerTotalTokens
    ) {
        static QueryTransformationMetadata from(
                org.km.llmwiki.ai.query.QueryTransformationExecution execution) {
            return execution == null ? null : new QueryTransformationMetadata(
                    execution.policyVersion(), execution.status(), execution.applicability(),
                    execution.providerUsageStatus(), execution.retrievalInputCount(),
                    execution.providerLatencyMs(), execution.providerInputTokens(),
                    execution.providerOutputTokens(), execution.providerTotalTokens());
        }
    }

    /** Safe context lifecycle and provider-measurement projection; never contains content. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ContextDiagnostics(
            int retrievedEvidenceCount,
            int admittedEvidenceCount,
            int answerContextBlockCount,
            int originalCodePoints,
            int packedCodePoints,
            int projectedCodePoints,
            double reductionRatio,
            boolean truncated,
            boolean compacted,
            String contextPolicyVersion,
            Map<ProjectionKind, Integer> projectionKindDistribution,
            boolean projectionFallbackUsed,
            ContextProjectionFailureType projectionFailureType,
            Long projectionLatencyMs,
            Long answerLatencyMs,
            ProviderUsageStatus providerUsageStatus,
            Integer providerInputTokens,
            Integer providerOutputTokens,
            Integer providerTotalTokens
    ) {
        static ContextDiagnostics from(AnswerContextDiagnostics diagnostics) {
            return new ContextDiagnostics(
                    diagnostics.retrievedEvidenceCount(),
                    diagnostics.admittedEvidenceCount(),
                    diagnostics.answerContextBlockCount(),
                    diagnostics.originalCodePoints(),
                    diagnostics.packedCodePoints(),
                    diagnostics.projectedCodePoints(),
                    diagnostics.reductionRatio(),
                    diagnostics.truncated(),
                    diagnostics.compacted(),
                    safeContextPolicyVersion(diagnostics.contextPolicyVersion()),
                    diagnostics.projectionKindDistribution(),
                    diagnostics.projectionFallbackUsed(),
                    diagnostics.projectionFailureType(),
                    diagnostics.projectionLatencyMs(),
                    diagnostics.answerLatencyMs(),
                    diagnostics.providerUsageStatus(),
                    diagnostics.providerInputTokens(),
                    diagnostics.providerOutputTokens(),
                    diagnostics.providerTotalTokens());
        }

        private static String safeContextPolicyVersion(String value) {
            return value != null && SAFE_CONTEXT_POLICY_VERSION.matcher(value).matches()
                    ? value : null;
        }
    }

    /** Safe retrieval signal summary; excludes scores, reasons, vectors, and provider details. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RetrievalMetadata(
            String strategy,
            boolean lexicalSignalUsed,
            boolean vectorSignalUsed,
            boolean degradedFallback,
            boolean vectorUnavailable,
            boolean graphSignalUsed,
            boolean graphDegraded,
            boolean graphUnavailable,
            String requestedMode,
            String resolvedCorpus,
            Boolean documentScoped
    ) {
        public RetrievalMetadata(String strategy, boolean lexicalSignalUsed,
                                 boolean vectorSignalUsed, boolean degradedFallback,
                                 boolean vectorUnavailable, boolean graphSignalUsed,
                                 boolean graphDegraded, boolean graphUnavailable) {
            this(strategy, lexicalSignalUsed, vectorSignalUsed, degradedFallback,
                    vectorUnavailable, graphSignalUsed, graphDegraded, graphUnavailable,
                    null, null, null);
        }

        static RetrievalMetadata from(RetrievalDiagnostics diagnostics) {
            if (diagnostics == null) return null;
            return new RetrievalMetadata(diagnostics.strategy().name(),
                    diagnostics.lexicalSignalUsed(), diagnostics.vectorSignalUsed(),
                    diagnostics.degradedFallback(), diagnostics.vectorUnavailable(),
                    diagnostics.graphSignalUsed(), diagnostics.graphDegraded(),
                    diagnostics.graphUnavailable(),
                    diagnostics.requestedMode() == null ? null : diagnostics.requestedMode().name(),
                    diagnostics.resolvedCorpus() == null ? null : diagnostics.resolvedCorpus().name(),
                    diagnostics.documentScoped());
        }
    }
}
