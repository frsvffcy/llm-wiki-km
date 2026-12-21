package org.km.llmwiki.web;

import org.km.llmwiki.ai.answer.ProviderUsageStatus;

import java.util.List;

/**
 * Operator-safe projection of one retrieval inspection. Carries only canonical identities,
 * modality-local ordinals, typed outcomes, disposition and stable reason codes, and budget
 * counts; raw scores, exception details, tokens, fingerprints, and paths never cross here.
 *
 * <p>Final evidence additionally carries a privacy-safe source projection (kind, navigation
 * identifiers, display label, inspection-time currentness) so Browser users can tell which
 * source an evidence item came from and open the canonical read-only locator/read view.
 * The identity stays the authority; the projection never carries paths, content, hashes,
 * or ranking inputs.
 *
 * <p>{@code signalSummaryScope} makes the top-level modality/fusion summary unambiguous:
 * {@code ORIGINAL_INPUT} means those fields describe only the original retrieval input.
 * Per-input traces and final evidence remain separately represented.
 */
public record RetrievalInspectionResponse(
        String query,
        String mode,
        String strategy,
        String fusionPolicyVersion,
        String signalSummaryScope,
        List<Modality> modalities,
        List<String> fusedOrder,
        List<Selection> selection,
        List<FinalEvidence> finalEvidence,
        ModalityDiagnostics modalityDiagnostics,
        int searchedCandidateCount,
        int rejectedCandidateCount,
        boolean insufficientEvidence,
        Budget budget,
        QueryTransformation queryTransformation,
        List<RetrievalInput> retrievalInputs,
        Rerank rerank) {

    /** Compatibility constructor for callers predating the explicit signal-summary scope. */
    public RetrievalInspectionResponse(
            String query,
            String mode,
            String strategy,
            String fusionPolicyVersion,
            List<Modality> modalities,
            List<String> fusedOrder,
            List<Selection> selection,
            List<FinalEvidence> finalEvidence,
            ModalityDiagnostics modalityDiagnostics,
            int searchedCandidateCount,
            int rejectedCandidateCount,
            boolean insufficientEvidence,
            Budget budget,
            QueryTransformation queryTransformation,
            List<RetrievalInput> retrievalInputs) {
        this(query, mode, strategy, fusionPolicyVersion, "ORIGINAL_INPUT", modalities,
                fusedOrder, selection, finalEvidence, modalityDiagnostics,
                searchedCandidateCount, rejectedCandidateCount, insufficientEvidence,
                budget, queryTransformation, retrievalInputs, null);
    }

    public record Modality(String modality, String outcome,
                           List<Candidate> candidates, List<Rejected> rejected) {
    }

    public record Candidate(String identity, int ordinal) {
    }

    public record Rejected(String identity, String reason) {
    }

    public record Selection(String identity, String disposition, String reason) {
    }

    @com.fasterxml.jackson.annotation.JsonInclude(
            com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record FinalEvidence(int ordinal, String identity, String kind, Long sourceChunkId,
                                String knowledgeId, String displayLabel, String currentness,
                                List<String> channels, boolean graphOnly, Integer fusedRank,
                                String publishedAt, String ingestedAt) {
        /** Compatibility constructor for projections built before the source projection. */
        public FinalEvidence(int ordinal, String identity) {
            this(ordinal, identity, null, null, null, null, null, List.of(), false, null,
                    null, null);
        }

        /** Compatibility constructor for projections built before channel observability. */
        public FinalEvidence(int ordinal, String identity, String kind, Long sourceChunkId,
                             String knowledgeId, String displayLabel, String currentness) {
            this(ordinal, identity, kind, sourceChunkId, knowledgeId, displayLabel, currentness,
                    List.of(), false, null, null, null);
        }

        /** Compatibility constructor for projections built before #751 time exposure. */
        public FinalEvidence(int ordinal, String identity, String kind, Long sourceChunkId,
                             String knowledgeId, String displayLabel, String currentness,
                             List<String> channels, boolean graphOnly, Integer fusedRank) {
            this(ordinal, identity, kind, sourceChunkId, knowledgeId, displayLabel, currentness,
                    channels, graphOnly, fusedRank, null, null);
        }
    }

    /**
     * Read-only projection of the same second-stage rerank policy the Ask path applies:
     * policy version, typed status, and per-item before/after ordinals. Final evidence
     * order stays the pre-rerank handoff order; no raw score is exposed.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(
            com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record Rerank(String policyVersion, String status, String noOpReason,
                         List<OrdinalMove> moves) {
        public record OrdinalMove(String identity, int beforeOrdinal, int afterOrdinal) {
        }
    }

    public record ModalityDiagnostics(String lexical, String vector, String graph) {
    }

    public record Budget(int maxItems, int maxCharacters, int usedItems, int usedCharacters,
                         int estimatedTokens, boolean truncated) {
    }

    public record QueryTransformation(String policyVersion, String status, String applicability,
                                      ProviderUsageStatus providerUsageStatus,
                                      int retrievalInputCount, Long providerLatencyMs,
                                      Integer providerInputTokens, Integer providerOutputTokens,
                                      Integer providerTotalTokens) {
    }

    public record RetrievalInput(int ordinal, String role, String query,
                                 List<Modality> modalities, List<String> fusedOrder,
                                 List<Selection> selection) {
    }
}
