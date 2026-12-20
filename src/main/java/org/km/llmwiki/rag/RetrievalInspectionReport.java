package org.km.llmwiki.rag;

import org.km.llmwiki.ai.query.QueryTransformationExecution;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Safe application-owned projection of one production retrieval execution. The report reuses
 * the canonical evidence identity vocabulary and typed diagnostics; raw backend scores, vendor
 * identifiers, exception details, snapshot tokens, fingerprints, and paths never enter this
 * boundary. The final evidence order is the production handoff order.
 *
 * <p>The top-level signal summary ({@code modalities}, {@code fusedOrder},
 * {@code itemModalities}, {@code modalityDiagnostics}) intentionally describes the
 * ORIGINAL retrieval input. Query transformation can add a second retrieval input; those
 * per-input traces live in {@code retrievalInputs}, while {@code selection},
 * {@code finalEvidence}, counts and budget describe the final production handoff.
 */
public record RetrievalInspectionReport(
        String query,
        RetrievalMode mode,
        RetrievalStrategy strategy,
        EvidenceWorkspace workspace,
        String fusionPolicyVersion,
        List<ModalitySection> modalities,
        List<String> fusedOrder,
        List<RetrievalInspectionTrace.SelectionTrace> selection,
        List<FinalEvidence> finalEvidence,
        Map<String, Set<CandidateSignal>> itemModalities,
        FusedModalityDiagnostics modalityDiagnostics,
        int searchedCandidateCount,
        int rejectedCandidateCount,
        boolean insufficientEvidence,
        EvidenceBudget budget,
        QueryTransformationExecution queryTransformation,
        List<InputObservation> retrievalInputs,
        RerankObservation rerank) {

    public RetrievalInspectionReport {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }
        if (mode == null || strategy == null) {
            throw new IllegalArgumentException("mode and strategy are required");
        }
        modalities = List.copyOf(modalities);
        fusedOrder = List.copyOf(fusedOrder);
        selection = List.copyOf(selection);
        finalEvidence = List.copyOf(finalEvidence);
        itemModalities = Map.copyOf(itemModalities);
        if (modalityDiagnostics == null) {
            throw new IllegalArgumentException("modality diagnostics are required");
        }
        if (budget == null) {
            throw new IllegalArgumentException("budget is required");
        }
        retrievalInputs = List.copyOf(retrievalInputs);
        // A candidate selected at fusion time can still be dropped by the terminal or handoff
        // currentness guards; the surviving count must match the identities whose LAST recorded
        // disposition is still SELECTED.
        java.util.Map<String, RetrievalInspectionTrace.Disposition> lastDispositions =
                new java.util.LinkedHashMap<>();
        for (RetrievalInspectionTrace.SelectionTrace trace : selection) {
            lastDispositions.put(trace.identity(), trace.disposition());
        }
        long surviving = lastDispositions.values().stream()
                .filter(disposition -> disposition
                        == RetrievalInspectionTrace.Disposition.SELECTED).count();
        if (finalEvidence.size() != surviving) {
            throw new IllegalArgumentException("final evidence must match surviving selections");
        }
    }

    /** Machine-readable scope for the top-level signal/fusion summary fields. */
    public SignalSummaryScope signalSummaryScope() {
        return SignalSummaryScope.ORIGINAL_INPUT;
    }

    public enum SignalSummaryScope {
        ORIGINAL_INPUT
    }

    /** Compatibility constructor for reports produced before query transformation observation. */
    public RetrievalInspectionReport(String query, RetrievalMode mode, RetrievalStrategy strategy,
                                     EvidenceWorkspace workspace, String fusionPolicyVersion,
                                     List<ModalitySection> modalities, List<String> fusedOrder,
                                     List<RetrievalInspectionTrace.SelectionTrace> selection,
                                     List<FinalEvidence> finalEvidence,
                                     Map<String, Set<CandidateSignal>> itemModalities,
                                     FusedModalityDiagnostics modalityDiagnostics,
                                     int searchedCandidateCount, int rejectedCandidateCount,
                                     boolean insufficientEvidence, EvidenceBudget budget) {
        this(query, mode, strategy, workspace, fusionPolicyVersion, modalities, fusedOrder,
                selection, finalEvidence, itemModalities, modalityDiagnostics,
                searchedCandidateCount, rejectedCandidateCount, insufficientEvidence, budget,
                null, List.of(), null);
    }

    public record ModalitySection(CandidateSignal modality, ModalityOutcome outcome,
                                  List<RetrievalInspectionTrace.CandidateTrace> candidates,
                                  List<RetrievalInspectionTrace.RejectedTrace> rejected) {
        public ModalitySection {
            if (modality == null || outcome == null) {
                throw new IllegalArgumentException("modality and outcome are required");
            }
            candidates = List.copyOf(candidates);
            rejected = List.copyOf(rejected);
        }
    }

    /**
     * Final evidence in production handoff order; ordinal is 1-based and application-owned.
     *
     * <p>The identity stays the authority ({@code WIKI:<knowledgeId>} /
     * {@code SOURCE_CHUNK:<id>}). The extra fields are a privacy-safe, human-readable
     * inspection-time projection built from the same authority-validated evidence that
     * survived the terminal currentness guards — never a second authority, never raw
     * internals (no path, content, hash, or ranking input):
     * <ul>
     *   <li>{@code kind}: {@code WIKI} or {@code SOURCE_CHUNK} (nullable for reports built
     *       before this projection existed).</li>
     *   <li>{@code sourceChunkId} / {@code knowledgeId}: navigation identifiers for the
     *       canonical read-only views (the existing Source Chunk locator flow for source
     *       chunks, the Published Wiki read surface for wiki pages).</li>
     *   <li>{@code displayLabel}: safe label (source document name / wiki title), never a
     *       filesystem path or private content.</li>
     *   <li>{@code currentness}: always {@code CURRENT} when present — final evidence holds
     *       only survivors of the terminal guards, i.e. current at inspection time. Fresh
     *       currentness must be revalidated through the canonical locator/read flow at
     *       navigation time; this field must never be reused to claim a chunk is still
     *       current afterwards.</li>
     * </ul>
     */
    public record FinalEvidence(int ordinal, String identity, String kind, Long sourceChunkId,
                                String knowledgeId, String displayLabel, String currentness,
                                List<CandidateSignal> channels, boolean graphOnly,
                                Integer fusedRank, String publishedAt, String ingestedAt) {
        public FinalEvidence {
            if (ordinal < 1) {
                throw new IllegalArgumentException("final evidence ordinal must be positive");
            }
            if (identity == null || identity.isBlank()) {
                throw new IllegalArgumentException("final evidence identity is required");
            }
            if (kind != null && !kind.equals("WIKI") && !kind.equals("SOURCE_CHUNK")) {
                throw new IllegalArgumentException("final evidence kind is invalid");
            }
            if (currentness != null && !currentness.equals("CURRENT")) {
                throw new IllegalArgumentException(
                        "final evidence only carries survivors, so currentness must be CURRENT");
            }
            channels = channels == null ? List.of() : List.copyOf(channels);
            if (graphOnly != (channels.size() == 1
                    && channels.get(0) == CandidateSignal.GRAPH)) {
                throw new IllegalArgumentException(
                        "graphOnly must match a graph-only channel set");
            }
            if (fusedRank != null && fusedRank < 1) {
                throw new IllegalArgumentException("fused rank must be positive");
            }
        }

        /** Compatibility constructor for reports produced before the source projection. */
        public FinalEvidence(int ordinal, String identity) {
            this(ordinal, identity, null, null, null, null, null, List.of(), false, null,
                    null, null);
        }

        /** Compatibility constructor for reports produced before channel observability. */
        public FinalEvidence(int ordinal, String identity, String kind, Long sourceChunkId,
                             String knowledgeId, String displayLabel, String currentness) {
            this(ordinal, identity, kind, sourceChunkId, knowledgeId, displayLabel, currentness,
                    List.of(), false, null, null, null);
        }

        /** Compatibility constructor for reports produced before #751 time exposure. */
        public FinalEvidence(int ordinal, String identity, String kind, Long sourceChunkId,
                             String knowledgeId, String displayLabel, String currentness,
                             List<CandidateSignal> channels, boolean graphOnly,
                             Integer fusedRank) {
            this(ordinal, identity, kind, sourceChunkId, knowledgeId, displayLabel, currentness,
                    channels, graphOnly, fusedRank, null, null);
        }
    }

    /**
     * Read-only projection of applying the same second-stage rerank policy the Ask path
     * uses to the inspected final evidence. This is an observation of that policy, never a
     * second pipeline: final evidence order stays the pre-rerank handoff order, and each
     * move records the ordinal before and after reranking so inspector/Ask order
     * differences are explainable. No raw score crosses this boundary.
     */
    public record RerankObservation(String policyVersion, RerankStatus status,
                                    RerankNoOpReason noOpReason, List<OrdinalMove> moves) {
        public RerankObservation {
            if (policyVersion == null || policyVersion.isBlank() || status == null) {
                throw new IllegalArgumentException("rerank observation identity is required");
            }
            moves = List.copyOf(moves);
        }

        public record OrdinalMove(String identity, int beforeOrdinal, int afterOrdinal) {
            public OrdinalMove {
                if (identity == null || identity.isBlank()
                        || beforeOrdinal < 1 || afterOrdinal < 1) {
                    throw new IllegalArgumentException("rerank ordinal move is invalid");
                }
            }
        }
    }

    /** One bounded retrieval input and the channel trace observed during that execution. */
    public record InputObservation(int ordinal, InputRole role, String query,
                                   List<ModalitySection> modalities,
                                   List<String> fusedOrder,
                                   List<RetrievalInspectionTrace.SelectionTrace> selection) {
        public InputObservation {
            if (ordinal < 1 || ordinal > 2 || role == null || query == null || query.isBlank()) {
                throw new IllegalArgumentException("retrieval input observation is invalid");
            }
            modalities = List.copyOf(modalities);
            fusedOrder = List.copyOf(fusedOrder);
            selection = List.copyOf(selection);
        }
    }

    public enum InputRole {
        ORIGINAL,
        REWRITE
    }

}
