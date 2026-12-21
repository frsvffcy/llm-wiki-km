package org.km.llmwiki.wiki;

import java.util.List;

/**
 * Deterministic Vault Lint result for one workspace: the checked page count, the
 * sorted, typed findings, and per-page derived evidence counts (#753). The same
 * canonical snapshot at the same lint instant always produces an identical report
 * (#379); only the AGING_PAGE age observation is a function of when lint runs.
 */
public record VaultLintReport(long workspaceId, int checkedPageCount,
                              List<VaultLintFinding> findings,
                              List<VaultLintPageEvidence> pageEvidence) {

    public VaultLintReport {
        findings = List.copyOf(findings);
        pageEvidence = List.copyOf(pageEvidence);
    }
}
