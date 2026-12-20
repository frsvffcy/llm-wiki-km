package org.km.llmwiki.search;

import org.km.llmwiki.web.PageResponse;
import org.km.llmwiki.wiki.WikiPageType;
import org.km.llmwiki.workspace.NoActiveWorkspaceException;
import org.km.llmwiki.workspace.WorkspaceResponse;
import org.km.llmwiki.workspace.WorkspaceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Shared application boundary used by REST search and Retrieval orchestration. */
@Service
public class SearchService {

    static final int MAX_PAGE_SIZE = 200;
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int RRF_RANK_CONSTANT = 60;

    private static final Comparator<SearchCandidate> RESULT_ORDER =
            Comparator.comparingDouble(SearchCandidate::score).reversed()
                    .thenComparing(result -> result.kind().name())
                    .thenComparing(SearchCandidate::stableId);

    private final WorkspaceService workspaceService;
    private final FtsSearchIndexRepository repository;
    private final SearchServingConsistencyGate consistencyGate;
    private final ScopedDocumentQueryFallbackPolicy scopedFallbackPolicy;
    private final SourceSearchAuthorityRepository authorityRepository;

    public SearchService(WorkspaceService workspaceService, FtsSearchIndexRepository repository,
                         SearchServingConsistencyGate consistencyGate,
                         ScopedDocumentQueryFallbackPolicy scopedFallbackPolicy,
                         SourceSearchAuthorityRepository authorityRepository) {
        this.workspaceService = workspaceService;
        this.repository = repository;
        this.consistencyGate = consistencyGate;
        this.scopedFallbackPolicy = scopedFallbackPolicy;
        this.authorityRepository = authorityRepository;
    }

    public PageResponse<List<SearchResult>> search(String query, String corpusValue,
                                                    String pageTypeValue, Long documentId,
                                                    Integer page, Integer size) {
        return search(query, corpusValue, pageTypeValue, documentId, page, size, null, null);
    }

    public PageResponse<List<SearchResult>> search(String query, String corpusValue,
                                                    String pageTypeValue, Long documentId,
                                                    Integer page, Integer size,
                                                    String publishedAfter, String publishedBefore) {
        SystemTimeRange timeRange = SystemTimeRange.parse(publishedAfter, publishedBefore);
        SearchCorpus corpus = SearchCorpus.from(corpusValue);
        String pageType = validatePageType(pageTypeValue);
        Long validatedDocumentId = validateDocumentId(documentId);
        validateCompatibleFilters(corpus, pageType, validatedDocumentId);
        int pageNumber = validatePage(page);
        int pageSize = validateSize(size);
        SearchCandidatePage candidates = findCandidates(new SearchQuery(query, corpus, pageType,
                validatedDocumentId, pageNumber, pageSize, timeRange));
        return PageResponse.of(candidates.items().stream().map(SearchResult::from).toList(),
                candidates.page(), candidates.size(), candidates.totalElements());
    }

    /**
     * Shared application boundary for deterministic FTS candidates.
     *
     * <p>REST and Retrieval call this method; neither calls the other's controller.
     */
    @Transactional(readOnly = true)
    public SearchCandidatePage findCandidates(SearchQuery query) {
        if (query == null || query.corpus() == null) {
            throw new IllegalArgumentException("Search query and corpus are required");
        }
        validateCompatibleFilters(query.corpus(), query.pageType(), query.documentId());
        int pageNumber = validatePage(query.page());
        int pageSize = validateSize(query.size());
        long offset = candidateOffset(pageNumber, pageSize);

        WorkspaceResponse workspace = workspaceService.findActiveWithoutValidation()
                .orElseThrow(NoActiveWorkspaceException::new);
        if (query.query() == null || query.query().isBlank()) {
            return new SearchCandidatePage(List.of(), pageNumber, pageSize, 0);
        }

        String normalizedQuery = Normalizer.normalize(query.query().strip(), Normalizer.Form.NFC);
        // Validate once before any count query. Repository methods independently enforce the same boundary.
        FtsMatchQuery.literalExpression(normalizedQuery);

        String effectiveQuery = normalizedQuery;
        Set<Long> freshSourceDocumentIds = freshSourceDocumentIds(
                query, workspace.id(), effectiveQuery);
        long wikiTotal = countWiki(query, workspace.id(), effectiveQuery);
        long sourceTotal = countSource(query, workspace.id(), effectiveQuery,
                freshSourceDocumentIds);
        if (wikiTotal == 0 && sourceTotal == 0 && isScopedSourceQuery(query)) {
            Set<String> documentVocabulary =
                    scopedDocumentVocabulary(workspace.id(), query.documentId());
            var fallback = scopedFallbackPolicy.fallback(normalizedQuery, documentVocabulary);
            if (fallback.isPresent()) {
                effectiveQuery = fallback.get();
                freshSourceDocumentIds = freshSourceDocumentIds(
                        query, workspace.id(), effectiveQuery);
                sourceTotal = countSource(query, workspace.id(), effectiveQuery,
                        freshSourceDocumentIds);
            }
        }
        long total = Math.addExact(wikiTotal, sourceTotal);
        if (total == 0 || offset >= total) {
            return new SearchCandidatePage(List.of(), pageNumber, pageSize, total);
        }

        int candidateLimit = Math.toIntExact(Math.min(total, Math.addExact(offset, pageSize)));
        SearchWorkspaceProvenance provenance =
                new SearchWorkspaceProvenance(workspace.id(), workspace.name());
        List<SearchCandidate> fused = new ArrayList<>();
        if (includesWiki(query.corpus()) && wikiTotal > 0) {
            addWikiResults(fused, provenance,
                    repository.searchWiki(workspace.id(), normalizedQuery, query.pageType(),
                            (int) Math.min(wikiTotal, candidateLimit), query.timeRange()));
        }
        if (includesSource(query.corpus()) && sourceTotal > 0) {
            addSourceResults(fused, provenance,
                    repository.searchSource(workspace.id(), effectiveQuery, query.documentId(),
                            (int) Math.min(sourceTotal, candidateLimit), freshSourceDocumentIds,
                            query.timeRange()));
        }

        fused.sort(RESULT_ORDER);
        int fromIndex = Math.toIntExact(offset);
        int toIndex = Math.min(fused.size(), Math.addExact(fromIndex, pageSize));
        List<SearchCandidate> items = fromIndex >= fused.size()
                ? List.of() : List.copyOf(fused.subList(fromIndex, toIndex));
        return new SearchCandidatePage(items, pageNumber, pageSize, total);
    }

    private Set<Long> freshSourceDocumentIds(SearchQuery query, long workspaceId,
                                             String effectiveQuery) {
        return includesSource(query.corpus())
                ? consistencyGate.freshSourceDocumentIds(workspaceId, effectiveQuery,
                query.documentId()) : Set.of();
    }

    private long countWiki(SearchQuery query, long workspaceId, String effectiveQuery) {
        return includesWiki(query.corpus())
                ? repository.countWikiSearch(workspaceId, effectiveQuery, query.pageType(),
                        query.timeRange()) : 0;
    }

    private long countSource(SearchQuery query, long workspaceId, String effectiveQuery,
                             Set<Long> freshSourceDocumentIds) {
        return includesSource(query.corpus())
                ? repository.countSourceSearch(workspaceId, effectiveQuery, query.documentId(),
                freshSourceDocumentIds, query.timeRange()) : 0;
    }

    private static boolean isScopedSourceQuery(SearchQuery query) {
        return query.corpus() == SearchCorpus.SOURCE && query.documentId() != null;
    }

    /**
     * Document-local vocabulary for the scoped fallback: projected terms from the scoped
     * document's eligible canonical chunks. Workspace-scoped, eligibility-filtered, and
     * fail-closed to empty so stale/ineligible/foreign documents never guide a fallback.
     */
    private Set<String> scopedDocumentVocabulary(long workspaceId, Long documentId) {
        if (documentId == null) {
            return Set.of();
        }
        try {
            var authority = authorityRepository.findDocument(workspaceId, documentId);
            if (authority.isEmpty()
                    || !SourceSearchEligibilityPolicy.documentEligible(authority.get())) {
                return Set.of();
            }
            Set<String> vocabulary = new HashSet<>();
            for (var chunk : authority.get().chunks()) {
                if (!SourceSearchEligibilityPolicy.chunkEligible(chunk)
                        || chunk.normalizedContent() == null) {
                    continue;
                }
                vocabulary.addAll(CjkBigramProjector.tokens(chunk.normalizedContent()));
            }
            return Set.copyOf(vocabulary);
        } catch (RuntimeException lookupFailure) {
            return Set.of();
        }
    }

    private static void addWikiResults(List<SearchCandidate> results,
                                       SearchWorkspaceProvenance workspace,
                                       List<WikiFtsSearchMatch> matches) {
        for (int index = 0; index < matches.size(); index++) {
            WikiFtsSearchMatch match = matches.get(index);
            results.add(new SearchCandidate(SearchResultKind.WIKI, match.knowledgeId(), score(index),
                    SearchSnippet.bounded(match.snippet()), workspace,
                    match.knowledgeId(), match.title(), match.pageType(), match.path(), match.revision(),
                    match.indexedContentHash(), null, null,
                    null, null, null, null, null, null, null)
                    .withSystemTimestamps(match.publishedAt(), null));
        }
    }

    private static void addSourceResults(List<SearchCandidate> results,
                                         SearchWorkspaceProvenance workspace,
                                         List<SourceFtsSearchMatch> matches) {
        for (int index = 0; index < matches.size(); index++) {
            SourceFtsSearchMatch match = matches.get(index);
            String stableId = Long.toString(match.sourceChunkId());
            results.add(new SearchCandidate(SearchResultKind.SOURCE_CHUNK, stableId, score(index),
                    SearchSnippet.bounded(match.snippet()), workspace,
                    null, null, null, null, null, match.indexedContentHash(),
                    match.documentFingerprint(), match.eligibleChunkCount(),
                    match.sourceChunkId(), match.documentId(), match.documentName(), match.chunkNo(),
                    match.pageNo(), match.section(), match.headingPath())
                    .withSystemTimestamps(null, match.ingestedAt()));
        }
    }

    private static double score(int zeroBasedRank) {
        return 1.0d / (RRF_RANK_CONSTANT + zeroBasedRank + 1);
    }

    private static boolean includesWiki(SearchCorpus corpus) {
        return corpus == SearchCorpus.WIKI || corpus == SearchCorpus.ALL;
    }

    private static boolean includesSource(SearchCorpus corpus) {
        return corpus == SearchCorpus.SOURCE || corpus == SearchCorpus.ALL;
    }

    private static String validatePageType(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.strip().toUpperCase(Locale.ROOT);
        try {
            return WikiPageType.valueOf(normalized).name();
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Unknown pageType filter: " + value);
        }
    }

    private static Long validateDocumentId(Long documentId) {
        if (documentId != null && documentId <= 0) {
            throw new IllegalArgumentException("documentId must be positive");
        }
        return documentId;
    }

    private static void validateCompatibleFilters(SearchCorpus corpus, String pageType,
                                                  Long documentId) {
        if (corpus == SearchCorpus.WIKI && documentId != null) {
            throw new IllegalArgumentException("documentId filter is only available for SOURCE or ALL");
        }
        if (corpus == SearchCorpus.SOURCE && pageType != null) {
            throw new IllegalArgumentException("pageType filter is only available for WIKI or ALL");
        }
    }

    private static int validatePage(Integer page) {
        if (page != null && page < 0) {
            throw new IllegalArgumentException("page must be >= 0");
        }
        return page == null ? 0 : page;
    }

    private static int validateSize(Integer size) {
        int resolved = size == null ? DEFAULT_PAGE_SIZE : size;
        if (resolved < 1 || resolved > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        return resolved;
    }

    private static long candidateOffset(int page, int size) {
        long offset = Math.multiplyExact((long) page, size);
        if (offset > Integer.MAX_VALUE - size) {
            throw new IllegalArgumentException("page is too large");
        }
        return offset;
    }
}
