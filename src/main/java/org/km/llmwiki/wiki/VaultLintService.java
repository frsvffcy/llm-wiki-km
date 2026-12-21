package org.km.llmwiki.wiki;

import org.jooq.DSLContext;
import org.km.llmwiki.persistence.jooq.generated.Tables;
import org.km.llmwiki.workspace.NoActiveWorkspaceException;
import org.km.llmwiki.workspace.WorkspaceResponse;
import org.km.llmwiki.workspace.WorkspaceService;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Deterministic, bounded, read-only Vault Lint (#379). Scans the current published Wiki
 * of the active workspace through the same canonical authorities every other surface
 * uses — {@link PublishedWikiRepository} for durable metadata and
 * {@link PublishedWikiContentReader} for hash-validated content — and reports typed
 * findings: broken internal links, orphan pages, canonical content/schema validation
 * failures, and dangling provenance references. #753 adds source-status findings
 * (a published page whose cited source document was superseded or retracted),
 * duplicate-title / alias-conflict findings, an aging-page observation, and per-page
 * derived evidence counts — all read-only derivations, never a second truth.
 *
 * <p>Hard boundaries: no mutation of vault/archive/SQLite/Proposal/Draft or any derived
 * projection; no LLM or provider calls; no auto-fix. Derived projection drift (FTS /
 * Embedding / Graph) is deliberately NOT scanned here — projection health belongs to
 * its own contracts (#116 / #286) and must never be promoted to canonical truth.
 * Findings are sorted deterministically; the same canonical snapshot always yields an
 * identical report.
 */
@Service
public class VaultLintService {

    /** Bounded per-page read budget, aligned with the extraction absolute ceiling. */
    private static final int MAX_PAGE_BYTES = 1_000_000;
    private static final int MAX_DETAIL = 256;
    private static final Pattern WIKILINK = Pattern.compile("\\[\\[([^\\]]+)\\]\\]");

    /**
     * AGING_PAGE 門檻（#753）：頁面 {@code updated_at} 超過 180 天未更新即浮現為
     * WARNING 觀察。個人知識庫的補充節奏以月計，半年未觸碰的頁面值得人工再驗證
     * 結論是否仍成立；門檻刻意寬鬆以控制 finding 噪音，只標示、不自動降級或改寫。
     */
    static final long AGING_THRESHOLD_DAYS = 180;

    private final WorkspaceService workspaceService;
    private final PublishedWikiRepository publishedWikiRepository;
    private final PublishedWikiContentReader contentReader;
    private final KnowledgeProposalRepository proposalRepository;
    private final DSLContext dsl;

    public VaultLintService(WorkspaceService workspaceService,
                            PublishedWikiRepository publishedWikiRepository,
                            PublishedWikiContentReader contentReader,
                            KnowledgeProposalRepository proposalRepository,
                            DSLContext dsl) {
        this.workspaceService = workspaceService;
        this.publishedWikiRepository = publishedWikiRepository;
        this.contentReader = contentReader;
        this.proposalRepository = proposalRepository;
        this.dsl = dsl;
    }

    public VaultLintReport lintActiveWorkspace() {
        WorkspaceResponse workspace = workspaceService.findActiveWithoutValidation()
                .orElseThrow(NoActiveWorkspaceException::new);
        List<StoredPublishedWiki> pages =
                publishedWikiRepository.findAllPublished(workspace.id());

        Map<String, List<StoredPublishedWiki>> byKnowledgeId = pages.stream()
                .collect(Collectors.groupingBy(StoredPublishedWiki::knowledgeId));
        Map<String, List<StoredPublishedWiki>> byNormalizedTitle = pages.stream()
                .collect(Collectors.groupingBy(StoredPublishedWiki::normalizedTitle));

        Set<String> referencedTitles = new HashSet<>();
        Map<String, Set<String>> aliasesByKnowledgeId = new HashMap<>();
        List<VaultLintFinding> findings = new ArrayList<>();

        for (StoredPublishedWiki page : pages) {
            // Canonical identity integrity: duplicate stable identity is a structural
            // defect even though the durable schema also guards it (defense in depth).
            if (byKnowledgeId.get(page.knowledgeId()).size() > 1) {
                findings.add(finding(page, VaultLintFinding.Code.DUPLICATE_IDENTITY,
                        VaultLintFinding.Severity.ERROR, "duplicate knowledgeId in workspace"));
            }

            // Canonical content: the reader is the production authority — hash-validated
            // canonical bytes plus frontmatter agreement with durable metadata. Reusing it
            // here means the lint can never drift from the published-content contract.
            String body;
            try {
                PublishedWikiContentReader.CanonicalContent canonical =
                        contentReader.readCanonicalContent(page, MAX_PAGE_BYTES);
                body = canonical.searchableContent();
                // Aliases live only in the hash-validated frontmatter; a page whose
                // content fails validation contributes no alias claims (fail closed).
                aliasesByKnowledgeId.put(page.knowledgeId(),
                        extractFrontmatterAliases(canonical.markdown()));
            } catch (PublishedWikiValidationException invalid) {
                findings.add(finding(page, VaultLintFinding.Code.CANONICAL_CONTENT_INVALID,
                        VaultLintFinding.Severity.ERROR, bounded(invalid.getMessage())));
                continue;
            } catch (PublishedWikiUnavailableException unavailable) {
                findings.add(finding(page, VaultLintFinding.Code.CANONICAL_CONTENT_UNREADABLE,
                        VaultLintFinding.Severity.ERROR, bounded(unavailable.getMessage())));
                continue;
            }

            // Internal link integrity: every wikilink target must resolve to a published
            // page in the same workspace. No fuzzy-title guessing, no link rewriting.
            for (String target : extractWikilinkTargets(body)) {
                if (target.equals(page.normalizedTitle())) {
                    continue; // self-references are neither broken nor inbound references
                }
                if (!byNormalizedTitle.containsKey(target)) {
                    findings.add(finding(page, VaultLintFinding.Code.BROKEN_INTERNAL_LINK,
                            VaultLintFinding.Severity.ERROR,
                            "wikilink target not published: " + target));
                    continue;
                }
                referencedTitles.add(target);
            }
        }

        // Orphan knowledge: a published page with no inbound reference from another
        // published page. A health observation — never an error or an auto-deletion.
        for (StoredPublishedWiki page : pages) {
            if (!referencedTitles.contains(page.normalizedTitle())) {
                findings.add(finding(page, VaultLintFinding.Code.ORPHAN_PAGE,
                        VaultLintFinding.Severity.WARNING,
                        "no inbound reference from other published pages"));
            }
        }

        // Provenance/reference integrity: a page pointing at a proposal must find it.
        for (StoredPublishedWiki page : pages) {
            Long proposalId = pageProposalId(page);
            if (proposalId != null
                    && proposalRepository.findReviewableById(workspace.id(), proposalId).isEmpty()) {
                findings.add(finding(page, VaultLintFinding.Code.DANGLING_PROVENANCE,
                        VaultLintFinding.Severity.WARNING,
                        "referenced proposal is missing from the workspace"));
            }
        }

        // Duplicate titles (#753): two published pages sharing one normalized title
        // make wikilink resolution ambiguous even though identity stays distinct.
        for (StoredPublishedWiki page : pages) {
            int sharing = byNormalizedTitle.get(page.normalizedTitle()).size();
            if (sharing > 1) {
                findings.add(finding(page, VaultLintFinding.Code.DUPLICATE_TITLE,
                        VaultLintFinding.Severity.WARNING,
                        bounded("normalized title shared by " + sharing
                                + " published pages: " + page.normalizedTitle())));
            }
        }

        // Alias conflicts (#753): a normalized alias claimed by two pages, or equal
        // to another page's normalized title, is an ambiguous reference target.
        Map<String, Set<String>> aliasClaimants = new HashMap<>();
        aliasesByKnowledgeId.forEach((knowledgeId, aliases) -> aliases.forEach(alias ->
                aliasClaimants.computeIfAbsent(alias, key -> new LinkedHashSet<>())
                        .add(knowledgeId)));
        for (StoredPublishedWiki page : pages) {
            for (String alias : aliasesByKnowledgeId.getOrDefault(page.knowledgeId(), Set.of())) {
                boolean claimedByOther = aliasClaimants.getOrDefault(alias, Set.of()).stream()
                        .anyMatch(other -> !other.equals(page.knowledgeId()));
                boolean shadowsOtherTitle = byNormalizedTitle.getOrDefault(alias, List.of())
                        .stream().anyMatch(other -> !other.knowledgeId().equals(page.knowledgeId()));
                if (claimedByOther || shadowsOtherTitle) {
                    findings.add(finding(page, VaultLintFinding.Code.ALIAS_CONFLICT,
                            VaultLintFinding.Severity.WARNING,
                            bounded("alias conflicts with another published page: " + alias)));
                }
            }
        }

        // Aging pages (#753): a timeliness observation only — the page is flagged
        // for human re-verification, never auto-demoted or rewritten.
        Instant lintInstant = Instant.now();
        for (StoredPublishedWiki page : pages) {
            long ageDays = ageInDays(page.updatedAt(), lintInstant);
            if (ageDays > AGING_THRESHOLD_DAYS) {
                findings.add(finding(page, VaultLintFinding.Code.AGING_PAGE,
                        VaultLintFinding.Severity.WARNING,
                        "page not updated for " + ageDays + " days (threshold "
                                + AGING_THRESHOLD_DAYS + " days); re-verify before relying on it"));
            }
        }

        // Source status + derived evidence counts (#753): walk published draft ->
        // proposal_evidence -> source_chunk -> document. A cited document that was
        // superseded or deleted (retracted) surfaces on every page that cited it;
        // the published page itself is only flagged, never edited or deleted.
        Map<String, PageEvidenceAccumulator> evidenceByKnowledgeId =
                collectPageEvidence(workspace.id(), pages);
        for (StoredPublishedWiki page : pages) {
            PageEvidenceAccumulator evidence = evidenceByKnowledgeId.get(page.knowledgeId());
            if (evidence == null) {
                continue;
            }
            for (Map.Entry<Long, String> source : evidence.documentStatuses.entrySet()) {
                if ("SUPERSEDED".equals(source.getValue())) {
                    findings.add(finding(page, VaultLintFinding.Code.SOURCE_SUPERSEDED,
                            VaultLintFinding.Severity.WARNING,
                            "cited source document " + source.getKey()
                                    + " was superseded by a newer version"));
                } else if ("DELETED".equals(source.getValue())) {
                    findings.add(finding(page, VaultLintFinding.Code.SOURCE_RETRACTED,
                            VaultLintFinding.Severity.WARNING,
                            "cited source document " + source.getKey() + " was deleted"));
                }
            }
        }
        List<VaultLintPageEvidence> pageEvidence = pages.stream()
                .map(page -> {
                    PageEvidenceAccumulator evidence =
                            evidenceByKnowledgeId.get(page.knowledgeId());
                    return new VaultLintPageEvidence(page.knowledgeId(),
                            evidence == null ? 0 : evidence.chunkIds.size(),
                            evidence == null ? 0 : evidence.documentStatuses.size());
                })
                .sorted(Comparator.comparing(VaultLintPageEvidence::knowledgeId))
                .toList();

        findings.sort(VaultLintFinding::compareTo);
        return new VaultLintReport(workspace.id(), pages.size(), findings, pageEvidence);
    }

    /**
     * 沿已發布 draft 鏈推導每頁的證據集合：CREATE draft 以頁面的 proposal_id 連結，
     * MERGE draft 以 target_knowledge_id 連結；證據經 proposal_evidence → source_chunk
     * → document，文件限同 workspace（跨 workspace 不洩漏、也不計入）。
     */
    private Map<String, PageEvidenceAccumulator> collectPageEvidence(
            long workspaceId, List<StoredPublishedWiki> pages) {
        Map<Long, String> knowledgeIdByProposalId = new HashMap<>();
        for (StoredPublishedWiki page : pages) {
            Long proposalId = pageProposalId(page);
            if (proposalId != null) {
                knowledgeIdByProposalId.put(proposalId, page.knowledgeId());
            }
        }
        var draft = Tables.WIKI_DRAFT;
        var evidence = Tables.KNOWLEDGE_PROPOSAL_EVIDENCE;
        var chunk = Tables.SOURCE_CHUNK;
        var document = Tables.DOCUMENT;
        Map<String, PageEvidenceAccumulator> byKnowledgeId = new HashMap<>();
        dsl.select(draft.PROPOSAL_ID, draft.TARGET_KNOWLEDGE_ID, chunk.ID,
                        document.ID, document.STATUS)
                .from(draft)
                .join(evidence).on(evidence.KNOWLEDGE_PROPOSAL_ID.eq(draft.PROPOSAL_ID))
                .join(chunk).on(chunk.ID.eq(evidence.SOURCE_CHUNK_ID))
                .join(document).on(document.ID.eq(chunk.DOCUMENT_ID))
                .where(draft.WORKSPACE_ID.eq((int) workspaceId))
                .and(draft.STATUS.eq("PUBLISHED"))
                .and(document.WORKSPACE_ID.eq((int) workspaceId))
                .fetch()
                .forEach(row -> {
                    String knowledgeId = row.get(draft.TARGET_KNOWLEDGE_ID);
                    if (knowledgeId == null) {
                        Integer proposalId = row.get(draft.PROPOSAL_ID);
                        knowledgeId = proposalId == null ? null
                                : knowledgeIdByProposalId.get(proposalId.longValue());
                    }
                    if (knowledgeId == null) {
                        return;
                    }
                    PageEvidenceAccumulator accumulator = byKnowledgeId
                            .computeIfAbsent(knowledgeId, key -> new PageEvidenceAccumulator());
                    accumulator.chunkIds.add(row.get(chunk.ID).longValue());
                    accumulator.documentStatuses.put(
                            row.get(document.ID).longValue(), row.get(document.STATUS));
                });
        return byKnowledgeId;
    }

    private static final class PageEvidenceAccumulator {
        private final Set<Long> chunkIds = new HashSet<>();
        private final Map<Long, String> documentStatuses = new HashMap<>();
    }

    /** updated_at 解析失敗時回傳 -1（不產生 finding，fail closed 不誤報）。 */
    static long ageInDays(String updatedAt, Instant lintInstant) {
        try {
            return Duration.between(Instant.parse(updatedAt), lintInstant).toDays();
        } catch (DateTimeParseException | NullPointerException unparsable) {
            return -1;
        }
    }

    /**
     * 從 hash 已驗證的 canonical Markdown frontmatter 擷取 aliases（renderer 格式：
     * {@code aliases: []} 或 {@code aliases:} 後接 {@code   - "value"} 列），
     * 以同一 title normalization authority 正規化。無法辨識的形狀回傳空集合。
     */
    static Set<String> extractFrontmatterAliases(String markdown) {
        Set<String> aliases = new LinkedHashSet<>();
        if (markdown == null || !markdown.startsWith("---\n")) {
            return aliases;
        }
        int frontmatterEnd = markdown.indexOf("\n---\n", 4);
        if (frontmatterEnd < 0) {
            return aliases;
        }
        boolean inAliases = false;
        for (String line : markdown.substring(4, frontmatterEnd).split("\n")) {
            if (line.startsWith("aliases:")) {
                inAliases = true;
                continue;
            }
            if (inAliases && line.startsWith("  - ")) {
                String value = unquote(line.substring(4).strip());
                if (!value.isBlank()) {
                    aliases.add(WikiTargetReference.normalizeTitle(value));
                }
                continue;
            }
            if (!line.startsWith(" ")) {
                inAliases = false;
            }
        }
        return aliases;
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1)
                    .replace("\\\"", "\"").replace("\\\\", "\\");
        }
        return value;
    }

    /** Wikilink targets ([[Page]] or [[Page|alias]]), normalized by the same authority. */
    static List<String> extractWikilinkTargets(String body) {
        List<String> targets = new ArrayList<>();
        for (String raw : WIKILINK.matcher(body == null ? "" : body).results()
                .map(matchResult -> matchResult.group(1))
                .map(group -> group.split("\\|", 2)[0].trim())
                .toList()) {
            if (!raw.isEmpty()) {
                targets.add(WikiTargetReference.normalizeTitle(raw));
            }
        }
        return targets;
    }

    private VaultLintFinding finding(StoredPublishedWiki page, VaultLintFinding.Code code,
                                     VaultLintFinding.Severity severity, String detail) {
        VaultLintFinding.Category category = switch (code) {
            case BROKEN_INTERNAL_LINK, ORPHAN_PAGE, DANGLING_PROVENANCE,
                 SOURCE_SUPERSEDED, SOURCE_RETRACTED ->
                    VaultLintFinding.Category.REFERENCE;
            case CANONICAL_CONTENT_INVALID, CANONICAL_CONTENT_UNREADABLE, DUPLICATE_IDENTITY ->
                    VaultLintFinding.Category.CANONICAL_CONTENT;
            case DUPLICATE_TITLE, ALIAS_CONFLICT, AGING_PAGE ->
                    VaultLintFinding.Category.METADATA;
        };
        return new VaultLintFinding(code, category, severity, page.knowledgeId(),
                page.markdownPath(), detail);
    }

    private Long pageProposalId(StoredPublishedWiki page) {
        Integer proposalId = dsl.select(Tables.KNOWLEDGE_PAGE.PROPOSAL_ID)
                .from(Tables.KNOWLEDGE_PAGE)
                .where(Tables.KNOWLEDGE_PAGE.ID.eq((int) page.id()))
                .fetchOne(0, Integer.class);
        return proposalId == null ? null : proposalId.longValue();
    }

    private String bounded(String detail) {
        String value = detail == null ? "" : detail.strip();
        return value.length() <= MAX_DETAIL ? value : value.substring(0, MAX_DETAIL);
    }
}
