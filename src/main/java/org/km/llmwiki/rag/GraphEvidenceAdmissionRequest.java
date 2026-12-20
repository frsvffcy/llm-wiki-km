package org.km.llmwiki.rag;

import org.km.llmwiki.graph.GraphProjectionSnapshot;
import org.km.llmwiki.graph.GraphTraversalResult;

/** Provider-neutral admission request: one traversal result plus its requesting workspace. */
public record GraphEvidenceAdmissionRequest(EvidenceWorkspace workspace,
                                            GraphTraversalResult traversal,
                                            GraphEvidenceAdmissionBudget budget,
                                            org.km.llmwiki.search.SystemTimeRange timeRange) {

    public GraphEvidenceAdmissionRequest {
        if (workspace == null || traversal == null) {
            throw new IllegalArgumentException("Graph evidence admission request is incomplete");
        }
        budget = budget == null ? GraphEvidenceAdmissionBudget.defaults() : budget;
        timeRange = timeRange == null
                ? org.km.llmwiki.search.SystemTimeRange.none() : timeRange;
    }

    public GraphEvidenceAdmissionRequest(EvidenceWorkspace workspace,
                                         GraphTraversalResult traversal,
                                         GraphEvidenceAdmissionBudget budget) {
        this(workspace, traversal, budget, null);
    }

    public static GraphEvidenceAdmissionRequest of(EvidenceWorkspace workspace,
                                                   GraphTraversalResult traversal) {
        return new GraphEvidenceAdmissionRequest(workspace, traversal, null, null);
    }

    public GraphProjectionSnapshot expectedSnapshot() {
        return traversal.snapshot();
    }
}
