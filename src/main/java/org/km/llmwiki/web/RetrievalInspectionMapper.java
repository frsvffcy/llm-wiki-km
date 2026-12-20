package org.km.llmwiki.web;

import org.km.llmwiki.rag.DocumentRetrievalScope;
import org.km.llmwiki.rag.RetrievalInspectionReport;
import org.km.llmwiki.rag.RetrievalMode;
import org.km.llmwiki.rag.RetrievalRequest;

/**
 * Shared application-facing Retrieval Inspector boundary used by the REST and MCP adapters.
 *
 * <p>Input validation and the safe report projection live here in one implementation so both
 * adapters observe identical inspector semantics without calling each other's adapter classes.
 * Final evidence, rejection, and degradation semantics stay in
 * {@link org.km.llmwiki.rag.RetrievalInspectorService}; this mapper adds no retrieval, fusion,
 * authority, or currentness policy of its own, never mutates canonical state, and never calls
 * an answer provider.
 *
 * <p>This mapper never depends on servlet/HTTP/MCP types, and it never wraps results in a
 * transport envelope — the REST {@code ApiResponse} envelope and the MCP JSON-RPC mapping
 * each remain the responsibility of their own adapter.
 */
public final class RetrievalInspectionMapper {

    private static final int MAX_QUESTION_CODE_POINTS = 4_000;

    private RetrievalInspectionMapper() {
    }

    /**
     * Shared strict query validation: a raw question plus mode becomes a validated
     * {@link RetrievalRequest} with identical rules for every adapter (blank/strip/4000
     * code-point question bound, required retrieval mode).
     */
    public static RetrievalRequest validate(String question, String mode) {
        return validate(question, mode, null);
    }

    public static RetrievalRequest validate(String question, String mode, Long documentId) {
        return validate(question, mode, documentId, null, null);
    }

    public static RetrievalRequest validate(String question, String mode, Long documentId,
                                            String publishedAfter, String publishedBefore) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank");
        }
        String normalized = question.strip();
        if (normalized.codePointCount(0, normalized.length()) > MAX_QUESTION_CODE_POINTS) {
            throw new IllegalArgumentException("question must not exceed 4000 Unicode code points");
        }
        RetrievalMode retrievalMode;
        try {
            retrievalMode = mode == null ? null : RetrievalMode.valueOf(mode);
        } catch (IllegalArgumentException malformedMode) {
            throw new IllegalArgumentException("unknown retrieval mode: requested mode is not supported");
        }
        if (retrievalMode == null) {
            throw new IllegalArgumentException("retrieval mode is required");
        }
        if (documentId != null && documentId <= 0) {
            throw new IllegalArgumentException("documentId must be positive");
        }
        return RetrievalRequest.of(normalized, retrievalMode, retrievalMode.strategy(),
                null, null, documentId == null ? null : new DocumentRetrievalScope(documentId))
                .withTimeRange(org.km.llmwiki.search.SystemTimeRange.parse(
                        publishedAfter, publishedBefore));
    }

    /** Shared safe projection: an application report becomes the transport-neutral response. */
    public static RetrievalInspectionResponse toResponse(RetrievalInspectionReport report) {
        return new RetrievalInspectionResponse(
                report.query(),
                report.mode().name(),
                report.strategy().name(),
                report.fusionPolicyVersion(),
                report.signalSummaryScope().name(),
                report.modalities().stream().map(section -> new RetrievalInspectionResponse.Modality(
                        section.modality().name(),
                        section.outcome().name(),
                        section.candidates().stream().map(candidate ->
                                new RetrievalInspectionResponse.Candidate(candidate.identity(),
                                        candidate.ordinal())).toList(),
                        section.rejected().stream().map(rejected ->
                                new RetrievalInspectionResponse.Rejected(rejected.identity(),
                                        rejected.reasonCode())).toList())).toList(),
                report.fusedOrder(),
                report.selection().stream().map(trace -> new RetrievalInspectionResponse.Selection(
                        trace.identity(), trace.disposition().name(), trace.reasonCode())).toList(),
                report.finalEvidence().stream().map(evidence ->
                        new RetrievalInspectionResponse.FinalEvidence(evidence.ordinal(),
                                evidence.identity(), evidence.kind(), evidence.sourceChunkId(),
                                evidence.knowledgeId(), evidence.displayLabel(),
                                evidence.currentness(),
                                evidence.channels().stream().map(Enum::name).toList(),
                                evidence.graphOnly(), evidence.fusedRank(),
                                evidence.publishedAt(), evidence.ingestedAt())).toList(),
                new RetrievalInspectionResponse.ModalityDiagnostics(
                        report.modalityDiagnostics().lexical().name(),
                        report.modalityDiagnostics().vector().name(),
                        report.modalityDiagnostics().graph().name()),
                report.searchedCandidateCount(),
                report.rejectedCandidateCount(),
                report.insufficientEvidence(),
                new RetrievalInspectionResponse.Budget(
                        report.budget().maxItems(),
                        report.budget().maxCharacters(),
                        report.budget().usedItems(),
                        report.budget().usedCharacters(),
                        report.budget().estimatedTokens(),
                        report.budget().truncated()),
                queryTransformation(report),
                report.retrievalInputs().stream().map(input ->
                        new RetrievalInspectionResponse.RetrievalInput(
                                input.ordinal(), input.role().name(), input.query(),
                                input.modalities().stream().map(section ->
                                        new RetrievalInspectionResponse.Modality(
                                                section.modality().name(), section.outcome().name(),
                                                section.candidates().stream().map(candidate ->
                                                        new RetrievalInspectionResponse.Candidate(
                                                                candidate.identity(),
                                                                candidate.ordinal())).toList(),
                                                section.rejected().stream().map(rejected ->
                                                        new RetrievalInspectionResponse.Rejected(
                                                                rejected.identity(),
                                                                rejected.reasonCode())).toList()))
                                        .toList(),
                                input.fusedOrder(),
                                input.selection().stream().map(trace ->
                                        new RetrievalInspectionResponse.Selection(trace.identity(),
                                                trace.disposition().name(), trace.reasonCode()))
                                        .toList()))
                        .toList(),
                rerank(report));
    }

    private static RetrievalInspectionResponse.Rerank rerank(
            RetrievalInspectionReport report) {
        var observation = report.rerank();
        return observation == null ? null : new RetrievalInspectionResponse.Rerank(
                observation.policyVersion(), observation.status().name(),
                observation.noOpReason() == null ? null : observation.noOpReason().name(),
                observation.moves().stream().map(move ->
                        new RetrievalInspectionResponse.Rerank.OrdinalMove(move.identity(),
                                move.beforeOrdinal(), move.afterOrdinal())).toList());
    }

    private static RetrievalInspectionResponse.QueryTransformation queryTransformation(
            RetrievalInspectionReport report) {
        var execution = report.queryTransformation();
        return execution == null ? null : new RetrievalInspectionResponse.QueryTransformation(
                execution.policyVersion(), execution.status().name(),
                execution.applicability().name(), execution.providerUsageStatus(),
                execution.retrievalInputCount(), execution.providerLatencyMs(),
                execution.providerInputTokens(), execution.providerOutputTokens(),
                execution.providerTotalTokens());
    }
}
