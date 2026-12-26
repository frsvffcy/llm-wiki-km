package org.km.llmwiki.ai.ask;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.km.llmwiki.ai.answer.AnswerClient;
import org.km.llmwiki.ai.answer.AnswerContextAssembler;
import org.km.llmwiki.ai.answer.AnswerContextCompactionPolicyRegistry;
import org.km.llmwiki.ai.answer.ContextPolicyV1Current;
import org.km.llmwiki.ai.answer.EvidenceContextProjector;
import org.km.llmwiki.ai.answer.EvidenceContextProjectorService;
import org.km.llmwiki.ai.answer.AnswerContextBudget;
import org.km.llmwiki.ai.answer.AnswerFailureType;
import org.km.llmwiki.ai.answer.AnswerGenerationOptions;
import org.km.llmwiki.ai.answer.AnswerProviderMetadata;
import org.km.llmwiki.ai.answer.AnswerRequest;
import org.km.llmwiki.ai.answer.AnswerResult;
import org.km.llmwiki.ai.answer.AnswerUsageMetadata;
import org.km.llmwiki.ai.answer.ProviderUsageStatus;
import org.km.llmwiki.ai.answer.StubAnswerClient;
import org.km.llmwiki.rag.EvidenceBudget;
import org.km.llmwiki.rag.EvidenceBundle;
import org.km.llmwiki.rag.EvidenceItem;
import org.km.llmwiki.rag.EvidenceKind;
import org.km.llmwiki.rag.EvidenceWorkspace;
import org.km.llmwiki.rag.RetrievalMode;
import org.km.llmwiki.rag.RetrievalService;
import org.km.llmwiki.rag.RetrievalUnavailableException;
import org.km.llmwiki.rag.RetrievalDiagnostics;
import org.km.llmwiki.rag.RetrievalStrategy;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
class AskServiceTest {

    private static final EvidenceWorkspace WORKSPACE = new EvidenceWorkspace(7, "Personal Wiki");
    private static final AnswerProviderMetadata METADATA =
            new AnswerProviderMetadata("stub", "offline-model");

    @Test
    void answersWikiSourceAndMixedEvidenceWithAuthoritativeCitations() {
        EvidenceBundle bundle = bundle(List.of(
                wiki("architecture", "Architecture", "vault/architecture.md", "Wiki fact"),
                source(41L, 900L, "design.pdf", "Source fact")));
        AnswerResult generated = new AnswerResult("Grounded answer", List.of("E2", "E1", "E2"),
                false, METADATA, Optional.empty());
        RetrievalService retrieval = retrievalReturning(bundle);

        AskResult result = new AskService(retrieval, projector(), noopRerank(),
                StubAnswerClient.returning(generated)).ask(
                        AskRequest.defaults("What is the design?", RetrievalMode.HYBRID_FTS));

        assertThat(result.successful()).isTrue();
        assertThat(result.answer()).contains("Grounded answer");
        assertThat(result.citations()).extracting(AskCitation::citationId)
                .containsExactly("E1", "E2");
        assertThat(result.citations().get(0).provenance()).isEqualTo(
                new org.km.llmwiki.ai.answer.AnswerContextProvenance.Wiki(
                        "Architecture", "vault/architecture.md", 1, null, "architecture"));
        assertThat(result.citations().get(1).provenance()).isEqualTo(
                new org.km.llmwiki.ai.answer.AnswerContextProvenance.Source(
                        "design.pdf", 900L, 41L, 1, 1, "Overview", "Root > Overview"));
        assertThat(result.suppliedEvidence()).extracting(AskCitation::citationId)
                .containsExactly("E1", "E2");
        AskExecutionMetadata execution = result.executionMetadata();
        assertThat(execution.retrievedEvidenceItems()).isEqualTo(2);
        assertThat(execution.contextEvidenceItems()).isEqualTo(2);
        assertThat(execution.contextCodePoints()).isEqualTo(20);
        assertThat(execution.contextTruncated()).isFalse();
        // The active rerank policy executes on every ask (order-preserving for the noop
        // version); its execution metadata is typed and additive.
        assertThat(execution.rerankStatus()).isEqualTo(
                org.km.llmwiki.rag.RerankStatus.APPLIED);
        assertThat(execution.rerankPolicyVersion()).isEqualTo(
                org.km.llmwiki.rag.SecondStageRerankPolicy.NoOp.VERSION);
        assertThat(execution.rerankNoOpReason()).isNull();
        assertThat(execution.contextDiagnostics()).satisfies(diagnostics -> {
            assertThat(diagnostics.retrievedEvidenceCount()).isEqualTo(2);
            assertThat(diagnostics.admittedEvidenceCount()).isEqualTo(2);
            assertThat(diagnostics.answerContextBlockCount()).isEqualTo(2);
            assertThat(diagnostics.originalCodePoints()).isEqualTo(20);
            assertThat(diagnostics.packedCodePoints()).isEqualTo(20);
            assertThat(diagnostics.projectedCodePoints()).isEqualTo(20);
            assertThat(diagnostics.reductionRatio()).isZero();
            assertThat(diagnostics.truncated()).isFalse();
            assertThat(diagnostics.compacted()).isFalse();
            assertThat(diagnostics.projectionLatencyMs()).isNotNull().isGreaterThanOrEqualTo(0L);
            assertThat(diagnostics.answerLatencyMs()).isNotNull().isGreaterThanOrEqualTo(0L);
            assertThat(diagnostics.providerUsageStatus()).isEqualTo(ProviderUsageStatus.UNAVAILABLE);
            assertThat(diagnostics.providerInputTokens()).isNull();
            assertThat(diagnostics.providerOutputTokens()).isNull();
            assertThat(diagnostics.providerTotalTokens()).isNull();
        });
    }

    @Test
    void noEvidenceReturnsInsufficientEvidenceWithoutCallingProvider() {
        RetrievalService retrieval = retrievalReturning(bundle(List.of()));
        AtomicInteger calls = new AtomicInteger();
        AnswerClient provider = request -> {
            calls.incrementAndGet();
            throw new AssertionError("provider must not be called");
        };

        AskResult result = new AskService(retrieval, projector(), noopRerank(), provider)
                .ask(AskRequest.defaults("unknown", RetrievalMode.WIKI_ONLY));

        assertThat(result.status()).isEqualTo(AskStatus.INSUFFICIENT_EVIDENCE);
        assertThat(result.insufficientEvidence()).isTrue();
        assertThat(result.answer()).isEmpty();
        assertThat(result.failure()).isEmpty();
        assertThat(calls).hasValue(0);
    }

    @Test
    void terminalHandoffDropsStaleEvidenceBeforeContextAndProvider() {
        EvidenceBundle retrieved = bundle(List.of(
                wiki("stale", "Stale", "vault/stale.md", "old canonical fact")));
        EvidenceBundle rejected = bundle(List.of());
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenReturn(retrieved);
        when(retrieval.revalidateForHandoff(any())).thenReturn(rejected);
        AnswerClient provider = mock(AnswerClient.class);

        AskResult result = new AskService(retrieval, projector(), noopRerank(), provider)
                .ask(AskRequest.defaults("question", RetrievalMode.WIKI_ONLY));

        assertThat(result.status()).isEqualTo(AskStatus.INSUFFICIENT_EVIDENCE);
        assertThat(result.suppliedEvidence()).isEmpty();
        assertThat(result.executionMetadata().contextEvidenceItems()).isZero();
        org.mockito.Mockito.verify(retrieval).revalidateForHandoff(any());
        org.mockito.Mockito.verifyNoInteractions(provider);
    }

    @Test
    void terminalAuthorityInfrastructureFailureStaysTypedAndNeverCallsProvider() {
        EvidenceBundle retrieved = bundle(List.of(
                source(41L, 900L, "design.pdf", "current source fact")));
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenReturn(retrieved);
        when(retrieval.revalidateForHandoff(any())).thenThrow(
                new RetrievalUnavailableException(
                        RetrievalUnavailableException.Dependency.SOURCE_AUTHORITY,
                        new org.jooq.exception.DataAccessException("authority unavailable")));
        AnswerClient provider = mock(AnswerClient.class);

        AskResult result = new AskService(retrieval, projector(), noopRerank(), provider)
                .ask(AskRequest.defaults("question", RetrievalMode.SOURCE_ONLY));

        assertThat(result.status()).isEqualTo(AskStatus.FAILED);
        assertThat(result.failure()).hasValueSatisfying(failure ->
                assertThat(failure.type()).isEqualTo(AskFailureType.RETRIEVAL_UNAVAILABLE));
        org.mockito.Mockito.verifyNoInteractions(provider);
    }

    @Test
    void queryRewriteOriginalWinsStillPassesThroughTerminalCurrentnessGuard() {
        EvidenceItem old = wiki("same", "Same", "vault/same.md", "old authority");
        EvidenceItem fresh = new EvidenceItem(EvidenceKind.WIKI, "same", WORKSPACE, 0.95,
                "fresh authority", "fresh", false, "fresh-hash", "same", "Same",
                "CONCEPT", "vault/same.md", 2, null, null, null, null, null, null, null);
        RetrievalDiagnostics originalDiagnostics = RetrievalDiagnostics.hybrid()
                .withLexicalOutcome(org.km.llmwiki.rag.ModalityOutcome.EMPTY);
        EvidenceBundle original = bundle(List.of(old), originalDiagnostics);
        EvidenceBundle rewritten = bundle(List.of(fresh), originalDiagnostics);
        AtomicInteger retrievalCalls = new AtomicInteger();
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenAnswer(invocation ->
                retrievalCalls.getAndIncrement() == 0 ? original : rewritten);
        when(retrieval.revalidateForHandoff(any())).thenAnswer(invocation -> {
            EvidenceBundle merged = invocation.getArgument(0);
            assertThat(merged.items()).singleElement()
                    .satisfies(item -> assertThat(item.contentHash()).isEqualTo("hash-same"));
            return bundle(List.of(), originalDiagnostics);
        });
        var policy = new org.km.llmwiki.ai.query.SingleRewritePolicyV1();
        var registry = new org.km.llmwiki.ai.query.QueryTransformationPolicyRegistry(
                List.of(policy), org.km.llmwiki.ai.query.SingleRewritePolicyV1.VERSION);
        var transformation = new org.km.llmwiki.ai.query.QueryTransformationService(
                registry, (query, protectedTokens) -> "資料庫 busy_timeout");
        AnswerClient provider = mock(AnswerClient.class);
        AskService service = new AskService(retrieval, projector(), noopRerank(), provider,
                transformation, null);

        AskResult result = service.ask(new AskRequest(
                "資料庫要怎麼設定 busy_timeout",
                RetrievalMode.HYBRID_VECTOR, null, null, null, null));

        assertThat(result.status()).isEqualTo(AskStatus.INSUFFICIENT_EVIDENCE);
        org.mockito.Mockito.verify(retrieval).revalidateForHandoff(any());
        org.mockito.Mockito.verifyNoInteractions(provider);
    }

    @Test
    void providerInsufficientRetainsSafeEvidenceCountsAndAttemptedStatus() {
        EvidenceBundle bundle = bundle(List.of(
                wiki("one", "One", "vault/one.md", "relevant fact")));
        AnswerUsageMetadata usage = new AnswerUsageMetadata(12, 3, 15);
        AnswerClient provider = request -> new AnswerResult("證據仍不足", List.of(), true,
                METADATA, Optional.of(usage));

        AskResult result = new AskService(retrievalReturning(bundle), projector(), noopRerank(),
                provider).ask(AskRequest.defaults("question", RetrievalMode.WIKI_ONLY));

        assertThat(result.status()).isEqualTo(AskStatus.INSUFFICIENT_EVIDENCE);
        assertThat(result.suppliedEvidence()).hasSize(1);
        assertThat(result.executionMetadata().contextDiagnostics()).satisfies(diagnostics -> {
            assertThat(diagnostics.retrievedEvidenceCount()).isEqualTo(1);
            assertThat(diagnostics.admittedEvidenceCount()).isEqualTo(1);
            assertThat(diagnostics.answerContextBlockCount()).isEqualTo(1);
            assertThat(diagnostics.providerUsageStatus()).isEqualTo(ProviderUsageStatus.AVAILABLE);
        });
        assertThat(AskApiResponse.from(result).toString())
                .doesNotContain("relevant fact", "vault/one.md");
    }

    @Test
    void documentScopeIsRevalidatedBeforeRetrievalAndAgainBeforeProviderEgress() {
        AskDocumentScopeValidator validator = mock(AskDocumentScopeValidator.class);
        org.mockito.Mockito.doNothing()
                .doThrow(new AskDocumentScopeException(AskDocumentScopeException.Reason.STALE))
                .when(validator).requireCurrent(any());
        RetrievalService retrieval = retrievalReturning(bundle(List.of(
                source(41L, 900L, "design.pdf", "scoped fact"))));
        AnswerClient provider = mock(AnswerClient.class);
        AskService service = new AskService(retrieval, projector(), noopRerank(), provider,
                org.km.llmwiki.ai.query.QueryTransformationService.disabled(), validator);

        assertThatThrownBy(() -> service.ask(
                AskRequest.defaults("question", RetrievalMode.HYBRID_FTS, 900L)))
                .isInstanceOfSatisfying(AskDocumentScopeException.class,
                        failure -> assertThat(failure.reason())
                                .isEqualTo(AskDocumentScopeException.Reason.STALE));

        org.mockito.Mockito.verify(validator, org.mockito.Mockito.times(2)).requireCurrent(any());
        org.mockito.Mockito.verifyNoInteractions(provider);
    }

    @ParameterizedTest
    @EnumSource(AskDocumentScopeException.Reason.class)
    void documentScopeDriftWinsOverEmptyEvidenceAtConsumptionBoundary(
            AskDocumentScopeException.Reason reason) {
        AskDocumentScopeValidator validator = mock(AskDocumentScopeValidator.class);
        org.mockito.Mockito.doNothing()
                .doThrow(new AskDocumentScopeException(reason))
                .when(validator).requireCurrent(any());
        RetrievalService retrieval = retrievalReturning(bundle(List.of()));
        AnswerClient provider = mock(AnswerClient.class);
        AskService service = new AskService(retrieval, projector(), noopRerank(), provider,
                org.km.llmwiki.ai.query.QueryTransformationService.disabled(), validator);

        assertThatThrownBy(() -> service.ask(
                AskRequest.defaults("question", RetrievalMode.HYBRID_FTS, 900L)))
                .isInstanceOfSatisfying(AskDocumentScopeException.class,
                        failure -> assertThat(failure.reason()).isEqualTo(reason));

        org.mockito.Mockito.verify(validator, org.mockito.Mockito.times(2)).requireCurrent(any());
        org.mockito.Mockito.verify(retrieval).retrieve(any());
        org.mockito.Mockito.verifyNoInteractions(provider);
    }

    @Test
    void currentDocumentScopeWithNoEvidenceStillReturnsInsufficientEvidence() {
        AskDocumentScopeValidator validator = mock(AskDocumentScopeValidator.class);
        RetrievalService retrieval = retrievalReturning(bundle(List.of()));
        AnswerClient provider = mock(AnswerClient.class);
        AskService service = new AskService(retrieval, projector(), noopRerank(), provider,
                org.km.llmwiki.ai.query.QueryTransformationService.disabled(), validator);

        AskResult result = service.ask(
                AskRequest.defaults("unknown", RetrievalMode.HYBRID_FTS, 900L));

        assertThat(result.status()).isEqualTo(AskStatus.INSUFFICIENT_EVIDENCE);
        assertThat(result.insufficientEvidence()).isTrue();
        org.mockito.Mockito.verify(validator, org.mockito.Mockito.times(2)).requireCurrent(any());
        org.mockito.Mockito.verify(retrieval).retrieve(any());
        org.mockito.Mockito.verifyNoInteractions(provider);
    }

    @Test
    void unscopedNoEvidenceDoesNotConsultDocumentScopeValidator() {
        AskDocumentScopeValidator validator = mock(AskDocumentScopeValidator.class);
        RetrievalService retrieval = retrievalReturning(bundle(List.of()));
        AnswerClient provider = mock(AnswerClient.class);
        AskService service = new AskService(retrieval, projector(), noopRerank(), provider,
                org.km.llmwiki.ai.query.QueryTransformationService.disabled(), validator);

        AskResult result = service.ask(
                AskRequest.defaults("unknown", RetrievalMode.WIKI_ONLY));

        assertThat(result.status()).isEqualTo(AskStatus.INSUFFICIENT_EVIDENCE);
        org.mockito.Mockito.verifyNoInteractions(validator, provider);
        org.mockito.Mockito.verify(retrieval).retrieve(any());
    }

    @Test
    void invalidDocumentScopeFailsBeforeRetrievalOrProviderExecution() {
        AskDocumentScopeValidator validator = mock(AskDocumentScopeValidator.class);
        org.mockito.Mockito.doThrow(
                new AskDocumentScopeException(AskDocumentScopeException.Reason.INVALID))
                .when(validator).requireCurrent(any());
        RetrievalService retrieval = mock(RetrievalService.class);
        AnswerClient provider = mock(AnswerClient.class);
        AskService service = new AskService(retrieval, projector(), noopRerank(), provider,
                org.km.llmwiki.ai.query.QueryTransformationService.disabled(), validator);

        assertThatThrownBy(() -> service.ask(
                AskRequest.defaults("question", RetrievalMode.HYBRID_FTS, 900L)))
                .isInstanceOf(AskDocumentScopeException.class);

        org.mockito.Mockito.verifyNoInteractions(retrieval, provider);
    }

    @Test
    void staleEvidenceRejectedByRetrievalCanStillProduceAnAnswerFromValidEvidence() {
        EvidenceBundle bundle = bundle(List.of(
                wiki("valid", "Valid", "vault/valid.md", "authoritative valid fact")));
        AtomicReference<AnswerRequest> captured = new AtomicReference<>();
        AnswerClient provider = request -> {
            captured.set(request);
            return new AnswerResult("Only the valid page is cited", List.of("E1"), false,
                    METADATA, Optional.empty());
        };

        AskResult result = new AskService(retrievalReturning(bundle), projector(), noopRerank(),
                provider).ask(AskRequest.defaults("mixed", RetrievalMode.WIKI_ONLY));

        assertThat(result.successful()).isTrue();
        assertThat(result.citations()).extracting(AskCitation::authorityIdentity)
                .containsExactly("WIKI:valid");
        assertThat(captured).hasValueSatisfying(request -> assertThat(request.context().blocks())
                .extracting(block -> block.authorityIdentity()).containsExactly("WIKI:valid"));
    }

    @Test
    void retrievalUnavailableIsTypedAndNeverConvertedToInsufficientEvidence() {
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenThrow(new RetrievalUnavailableException(
                RetrievalUnavailableException.Dependency.SEARCH_INDEX,
                new IllegalStateException("database unavailable")));
        AnswerClient provider = request -> {
            throw new AssertionError("provider must not be called");
        };

        AskResult result = new AskService(retrieval, projector(), noopRerank(), provider)
                .ask(AskRequest.defaults("question", RetrievalMode.HYBRID_FTS));

        assertThat(result.status()).isEqualTo(AskStatus.FAILED);
        assertThat(result.insufficientEvidence()).isFalse();
        assertThat(result.failure()).hasValueSatisfying(failure -> {
            assertThat(failure.type()).isEqualTo(AskFailureType.RETRIEVAL_UNAVAILABLE);
            assertThat(failure.retrievalDependency()).contains(
                    RetrievalUnavailableException.Dependency.SEARCH_INDEX);
        });
        assertThat(result.retrievalDiagnostics()).isEqualTo(RetrievalDiagnostics.lexical());
        assertThat(AskApiResponse.from(result).retrievalMetadata()).isEqualTo(
                new AskApiResponse.RetrievalMetadata("LEXICAL", true, false, false, false,
                        false, false, false));
    }

    @Test
    void scopedRetrievalFailureRetainsResolvedCorpusAndStrategyDiagnostics() {
        AskDocumentScopeValidator validator = mock(AskDocumentScopeValidator.class);
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenThrow(new RetrievalUnavailableException(
                RetrievalUnavailableException.Dependency.SEARCH_INDEX,
                new IllegalStateException("database unavailable")));
        AnswerClient provider = mock(AnswerClient.class);
        AskService service = new AskService(retrieval, projector(), noopRerank(), provider,
                org.km.llmwiki.ai.query.QueryTransformationService.disabled(), validator);

        AskResult result = service.ask(
                AskRequest.defaults("question", RetrievalMode.WIKI_ONLY, 900L));

        assertThat(result.status()).isEqualTo(AskStatus.FAILED);
        assertThat(result.retrievalDiagnostics()).satisfies(diagnostics -> {
            assertThat(diagnostics.requestedMode()).isEqualTo(RetrievalMode.WIKI_ONLY);
            assertThat(diagnostics.resolvedCorpus())
                    .isEqualTo(org.km.llmwiki.search.SearchCorpus.SOURCE);
            assertThat(diagnostics.documentScoped()).isTrue();
            assertThat(diagnostics.strategy()).isEqualTo(RetrievalStrategy.LEXICAL);
        });
        org.mockito.Mockito.verify(validator).requireCurrent(any());
        org.mockito.Mockito.verifyNoInteractions(provider);
    }

    @ParameterizedTest
    @EnumSource(value = RetrievalMode.class, names = {"SEMANTIC_WIKI", "SEMANTIC_SOURCE"})
    void semanticVectorUnavailableIsTypedAndRetainsSemanticDiagnostics(RetrievalMode mode) {
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenThrow(new RetrievalUnavailableException(
                RetrievalUnavailableException.Dependency.VECTOR_SEARCH,
                new IllegalStateException("vector unavailable")));
        AtomicInteger calls = new AtomicInteger();
        AnswerClient provider = request -> {
            calls.incrementAndGet();
            throw new AssertionError("provider must not be called");
        };

        AskResult result = new AskService(retrieval, projector(), noopRerank(), provider)
                .ask(AskRequest.defaults("question", mode));

        assertThat(result.failure()).hasValueSatisfying(failure -> {
            assertThat(failure.type()).isEqualTo(AskFailureType.RETRIEVAL_VECTOR_UNAVAILABLE);
            assertThat(failure.retrievalDependency()).contains(
                    RetrievalUnavailableException.Dependency.VECTOR_SEARCH);
        });
        assertThat(result.insufficientEvidence()).isFalse();
        assertThat(calls).hasValue(0);
        assertThat(result.retrievalDiagnostics()).isEqualTo(
                RetrievalDiagnostics.unavailableSemantic(
                        "Retrieval dependency is unavailable: VECTOR_SEARCH"));
        assertThat(AskApiResponse.from(result).retrievalMetadata()).isEqualTo(
                new AskApiResponse.RetrievalMetadata("SEMANTIC", false, false, false, true,
                        false, false, false));
    }

    @Test
    void hybridVectorUnavailableIsTypedAndRetainsDegradedHybridDiagnostics() {
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenThrow(new RetrievalUnavailableException(
                RetrievalUnavailableException.Dependency.VECTOR_SEARCH,
                new IllegalStateException("vector unavailable")));

        AskResult result = new AskService(retrieval, projector(), noopRerank(),
                request -> {
                    throw new AssertionError("provider must not be called");
                }).ask(AskRequest.defaults("question", RetrievalMode.HYBRID_VECTOR));

        assertThat(result.failure()).hasValueSatisfying(failure ->
                assertThat(failure.type()).isEqualTo(AskFailureType.RETRIEVAL_VECTOR_UNAVAILABLE));
        assertThat(result.retrievalDiagnostics()).isEqualTo(
                RetrievalDiagnostics.degradedHybrid(
                        "Retrieval dependency is unavailable: VECTOR_SEARCH"));
        assertThat(AskApiResponse.from(result).retrievalMetadata()).isEqualTo(
                new AskApiResponse.RetrievalMetadata("HYBRID", true, false, true, true,
                        false, false, false));
    }

    @Test
    void fusedRetrievalUnavailableIsTypedAndRetainsFusedDiagnostics() {
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenThrow(new RetrievalUnavailableException(
                RetrievalUnavailableException.Dependency.SEARCH_INDEX,
                new IllegalStateException("database unavailable")));

        AskResult result = new AskService(retrieval, projector(), noopRerank(),
                request -> {
                    throw new AssertionError("provider must not be called");
                }).ask(AskRequest.defaults("question", RetrievalMode.HYBRID_GRAPH));

        assertThat(result.status()).isEqualTo(AskStatus.FAILED);
        assertThat(result.insufficientEvidence()).isFalse();
        assertThat(result.failure()).hasValueSatisfying(failure -> {
            assertThat(failure.type()).isEqualTo(AskFailureType.RETRIEVAL_UNAVAILABLE);
            assertThat(failure.retrievalDependency()).contains(
                    RetrievalUnavailableException.Dependency.SEARCH_INDEX);
        });
        assertThat(result.retrievalDiagnostics()).isEqualTo(RetrievalDiagnostics.fused());
        assertThat(AskApiResponse.from(result).retrievalMetadata()).isEqualTo(
                new AskApiResponse.RetrievalMetadata("FUSED", true, true, false, false,
                        true, false, false));
    }

    @Test
    void graphIntegrityFailClosedSurfacesAsTypedRetrievalFailureNotInsufficientEvidence() {
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenThrow(new RetrievalUnavailableException(
                RetrievalUnavailableException.Dependency.GRAPH,
                new IllegalStateException("graph integrity violation")));
        AtomicInteger calls = new AtomicInteger();
        AnswerClient provider = request -> {
            calls.incrementAndGet();
            throw new AssertionError("provider must not be called");
        };

        AskResult result = new AskService(retrieval, projector(), noopRerank(), provider)
                .ask(AskRequest.defaults("question", RetrievalMode.HYBRID_GRAPH));

        assertThat(result.status()).isEqualTo(AskStatus.FAILED);
        assertThat(result.insufficientEvidence()).isFalse();
        assertThat(result.failure()).hasValueSatisfying(failure -> {
            assertThat(failure.type()).isEqualTo(AskFailureType.RETRIEVAL_UNAVAILABLE);
            assertThat(failure.retrievalDependency()).contains(
                    RetrievalUnavailableException.Dependency.GRAPH);
        });
        assertThat(calls).hasValue(0);
        assertThat(result.retrievalDiagnostics()).isEqualTo(RetrievalDiagnostics.fused());
    }

    @Test
    void hybridDiagnosticsAreCarriedToAskResult() {
        EvidenceBundle bundle = bundle(List.of(wiki("one", "One", "vault/one.md", "fact")),
                RetrievalDiagnostics.degradedHybrid("vector unavailable"));
        AskResult result = new AskService(retrievalReturning(bundle), projector(), noopRerank(),
                StubAnswerClient.returning(new AnswerResult("grounded", List.of("E1"), false,
                        METADATA, Optional.empty())))
                .ask(AskRequest.defaults("question", RetrievalMode.HYBRID_VECTOR));

        assertThat(result.successful()).isTrue();
        assertThat(result.retrievalDiagnostics().strategy()).isEqualTo(RetrievalStrategy.HYBRID);
        assertThat(result.retrievalDiagnostics().degradedFallback()).isTrue();
        assertThat(result.retrievalDiagnostics().vectorUnavailable()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = AnswerFailureType.class, names = {
            "CONFIGURATION_UNAVAILABLE_OR_DISABLED",
            "AUTHENTICATION_OR_AUTHORIZATION",
            "RATE_LIMIT_OR_QUOTA",
            "TIMEOUT_OR_NETWORK_UNAVAILABLE",
            "PROVIDER_SERVER_FAILURE",
            "INVALID_PROVIDER_RESPONSE"
    })
    void providerFailuresRemainTypedAndRetainSuppliedEvidence(AnswerFailureType providerFailure) {
        EvidenceBundle bundle = bundle(List.of(wiki("one", "One", "vault/one.md", "fact")));
        AskResult result = new AskService(retrievalReturning(bundle), projector(), noopRerank(),
                StubAnswerClient.failing(providerFailure, "authorization: Bearer secret"))
                .ask(AskRequest.defaults("question", RetrievalMode.WIKI_ONLY));

        assertThat(result.status()).isEqualTo(AskStatus.FAILED);
        assertThat(result.answer()).isEmpty();
        assertThat(result.suppliedEvidence()).extracting(AskCitation::citationId)
                .containsExactly("E1");
        assertThat(result.failure()).hasValueSatisfying(failure -> {
            assertThat(failure.type()).isNotEqualTo(AskFailureType.RETRIEVAL_UNAVAILABLE);
            assertThat(failure.diagnostic()).doesNotContain("secret");
        });
    }

    @Test
    void hallucinatedCitationIsAnInvalidGenerationFailure() {
        EvidenceBundle bundle = bundle(List.of(wiki("one", "One", "vault/one.md", "fact")));
        AskResult result = new AskService(retrievalReturning(bundle), projector(), noopRerank(),
                StubAnswerClient.returning(new AnswerResult("hallucinated", List.of("E99"), false,
                        METADATA, Optional.empty())))
                .ask(AskRequest.defaults("question", RetrievalMode.WIKI_ONLY));

        assertThat(result.status()).isEqualTo(AskStatus.FAILED);
        assertThat(result.successful()).isFalse();
        assertThat(result.failure()).hasValueSatisfying(failure ->
                assertThat(failure.type()).isEqualTo(AskFailureType.PROVIDER_INVALID_RESPONSE));
        assertThat(result.suppliedEvidence()).hasSize(1);
    }

    @Test
    void unexpectedProviderRuntimeExceptionIsNotReclassifiedAsInvalidResponse() {
        EvidenceBundle bundle = bundle(List.of(wiki("one", "One", "vault/one.md", "fact")));
        IllegalStateException unexpected = new IllegalStateException("programming defect");
        AnswerClient provider = request -> {
            throw unexpected;
        };

        assertThatThrownBy(() -> new AskService(retrievalReturning(bundle),
                projector(), noopRerank(), provider)
                .ask(AskRequest.defaults("question", RetrievalMode.WIKI_ONLY)))
                .isSameAs(unexpected);
    }

    @Test
    void contextBudgetIsAppliedBeforeProviderAndProducesAValidBoundedRequest() {
        EvidenceBundle bundle = bundle(List.of(
                wiki("one", "One", "vault/one.md", "A😀BC"),
                wiki("two", "Two", "vault/two.md", "second")));
        AtomicReference<AnswerRequest> captured = new AtomicReference<>();
        AnswerClient provider = request -> {
            captured.set(request);
            return new AnswerResult("bounded", List.of("E1"), false, METADATA,
                    Optional.empty());
        };

        AskResult result = new AskService(retrievalReturning(bundle), projector(), noopRerank(), provider)
                .ask(new AskRequest("question", RetrievalMode.WIKI_ONLY, 8, 100,
                        new AnswerContextBudget(8, 3, 5), new AnswerGenerationOptions(20)));

        assertThat(result.successful()).isTrue();
        assertThat(captured).hasValueSatisfying(request -> {
            assertThat(request.context().usage().usedCodePoints()).isEqualTo(5);
            assertThat(request.context().usage().truncated()).isTrue();
            assertThat(request.options().maxOutputCodePoints()).isEqualTo(20);
        });
        assertThat(result.executionMetadata().contextDiagnostics()).satisfies(diagnostics -> {
            assertThat(diagnostics.originalCodePoints()).isEqualTo(10);
            assertThat(diagnostics.packedCodePoints()).isEqualTo(5);
            assertThat(diagnostics.projectedCodePoints()).isEqualTo(5);
            assertThat(diagnostics.reductionRatio()).isEqualTo(1.0d - (5.0d / 10.0d));
            assertThat(diagnostics.truncated()).isTrue();
            assertThat(diagnostics.compacted()).isFalse();
            assertThat(diagnostics.projectionKindDistribution())
                    .containsEntry(org.km.llmwiki.ai.answer.ProjectionKind.TRUNCATED, 2)
                    .containsEntry(org.km.llmwiki.ai.answer.ProjectionKind.VERBATIM, 0);
        });
    }

    @Test
    void providerUsageIsReportedSeparatelyFromApplicationCodePointMeasurements() {
        EvidenceBundle bundle = bundle(List.of(wiki("one", "One", "vault/one.md", "CJK😀內容")));
        AnswerUsageMetadata usage = new AnswerUsageMetadata(17, 5, 22);
        AnswerResult generated = new AnswerResult("回答", List.of("E1"), false, METADATA,
                Optional.of(usage));

        AskResult result = new AskService(retrievalReturning(bundle), projector(), noopRerank(),
                StubAnswerClient.returning(generated))
                .ask(AskRequest.defaults("question", RetrievalMode.WIKI_ONLY));

        assertThat(result.successful()).isTrue();
        assertThat(result.usage()).contains(usage);
        assertThat(result.executionMetadata().contextDiagnostics()).satisfies(diagnostics -> {
            assertThat(diagnostics.originalCodePoints()).isEqualTo(6);
            assertThat(diagnostics.packedCodePoints()).isEqualTo(6);
            assertThat(diagnostics.projectedCodePoints()).isEqualTo(6);
            assertThat(diagnostics.providerUsageStatus()).isEqualTo(ProviderUsageStatus.AVAILABLE);
            assertThat(diagnostics.providerInputTokens()).isEqualTo(17);
            assertThat(diagnostics.providerOutputTokens()).isEqualTo(5);
            assertThat(diagnostics.providerTotalTokens()).isEqualTo(22);
        });
    }

    @Test
    void providerFailureReportsUnavailableUsageWithoutLeakingProviderDiagnostic() {
        EvidenceBundle bundle = bundle(List.of(wiki("one", "One", "vault/one.md", "fact")));

        AskResult result = new AskService(retrievalReturning(bundle), projector(), noopRerank(),
                StubAnswerClient.failing(AnswerFailureType.PROVIDER_SERVER_FAILURE,
                        "provider payload secret-token /Users/example/prompt"))
                .ask(AskRequest.defaults("question", RetrievalMode.WIKI_ONLY));

        assertThat(result.status()).isEqualTo(AskStatus.FAILED);
        assertThat(result.executionMetadata().contextDiagnostics()).satisfies(diagnostics -> {
            assertThat(diagnostics.providerUsageStatus()).isEqualTo(ProviderUsageStatus.UNAVAILABLE);
            assertThat(diagnostics.providerInputTokens()).isNull();
            assertThat(diagnostics.providerOutputTokens()).isNull();
            assertThat(diagnostics.providerTotalTokens()).isNull();
            assertThat(diagnostics.answerLatencyMs()).isNotNull().isGreaterThanOrEqualTo(0L);
        });
        assertThat(AskApiResponse.from(result).executionMetadata().contextDiagnostics())
                .satisfies(diagnostics -> {
                    assertThat(diagnostics.providerUsageStatus()).isEqualTo(
                            ProviderUsageStatus.UNAVAILABLE);
                    assertThat(diagnostics.providerInputTokens()).isNull();
                    assertThat(diagnostics.providerOutputTokens()).isNull();
                    assertThat(diagnostics.providerTotalTokens()).isNull();
                });
        assertThat(AskApiResponse.from(result).toString())
                .doesNotContain("secret-token", "/Users/example/prompt");
    }

    @Test
    void retrievalFailureMarksProviderAsNotAttemptedAndKeepsEmptyContextDiagnostics() {
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenThrow(new RetrievalUnavailableException(
                RetrievalUnavailableException.Dependency.SEARCH_INDEX,
                new IllegalStateException("private search path")));

        AskResult result = new AskService(retrieval, projector(), noopRerank(), request -> {
            throw new AssertionError("provider must not be called");
        }).ask(AskRequest.defaults("question", RetrievalMode.WIKI_ONLY));

        assertThat(result.executionMetadata().contextDiagnostics()).satisfies(diagnostics -> {
            assertThat(diagnostics.retrievedEvidenceCount()).isZero();
            assertThat(diagnostics.admittedEvidenceCount()).isZero();
            assertThat(diagnostics.answerContextBlockCount()).isZero();
            assertThat(diagnostics.providerUsageStatus()).isEqualTo(ProviderUsageStatus.NOT_ATTEMPTED);
            assertThat(diagnostics.projectionLatencyMs()).isNull();
            assertThat(diagnostics.answerLatencyMs()).isNull();
        });
    }

    @Test
    void requestScopedDiagnosticsDoNotBleedAcrossRepeatedCalls() {
        EvidenceBundle firstBundle = bundle(List.of(wiki("first", "First", "vault/first.md",
                "first fact")));
        EvidenceBundle secondBundle = bundle(List.of(wiki("second", "Second", "vault/second.md",
                "second fact is longer")));
        AtomicInteger retrievalCalls = new AtomicInteger();
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenAnswer(invocation -> retrievalCalls.getAndIncrement() == 0
                ? firstBundle : secondBundle);
        when(retrieval.revalidateForHandoff(any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        AskService service = new AskService(retrieval, projector(), noopRerank(),
                StubAnswerClient.returning(new AnswerResult("回答", List.of("E1"), false,
                        METADATA, Optional.empty())));

        AskResult first = service.ask(AskRequest.defaults("first", RetrievalMode.WIKI_ONLY));
        AskResult second = service.ask(AskRequest.defaults("second", RetrievalMode.WIKI_ONLY));

        assertThat(first.executionMetadata().contextDiagnostics().originalCodePoints())
                .isEqualTo("first fact".codePointCount(0, "first fact".length()));
        assertThat(second.executionMetadata().contextDiagnostics().originalCodePoints())
                .isEqualTo("second fact is longer".codePointCount(0,
                        "second fact is longer".length()));
        assertThat(first.executionMetadata().contextDiagnostics().providerInputTokens()).isNull();
        assertThat(second.executionMetadata().contextDiagnostics().providerInputTokens()).isNull();
    }

    @Test
    void rejectsAnswerThatExceedsTheRequestScopedOutputBound() {
        EvidenceBundle bundle = bundle(List.of(wiki("one", "One", "vault/one.md", "fact")));
        AnswerClient provider = request -> new AnswerResult("a".repeat(21), List.of("E1"), false,
                METADATA, Optional.empty());

        AskResult result = new AskService(retrievalReturning(bundle), projector(), noopRerank(), provider)
                .ask(new AskRequest("question", RetrievalMode.WIKI_ONLY, 8, 100,
                        AnswerContextBudget.DEFAULT, new AnswerGenerationOptions(20)));

        assertThat(result.status()).isEqualTo(AskStatus.FAILED);
        assertThat(result.failure()).hasValueSatisfying(failure ->
                assertThat(failure.type()).isEqualTo(AskFailureType.PROVIDER_INVALID_RESPONSE));
    }

    @Test
    void deterministicStubProducesTheSameAskResultForTheSameInput() {
        EvidenceBundle bundle = bundle(List.of(wiki("one", "One", "vault/one.md", "fact")));
        AskService service = new AskService(retrievalReturning(bundle), projector(), noopRerank(),
                StubAnswerClient.returning(new AnswerResult("deterministic", List.of("E1"), false,
                        METADATA, Optional.empty())));

        AskResult first = service.ask(AskRequest.defaults("question", RetrievalMode.WIKI_ONLY));
        AskResult second = service.ask(AskRequest.defaults("question", RetrievalMode.WIKI_ONLY));

        assertThat(first).isEqualTo(second);
    }

    @Test
    void askRequestRejectsUnboundedRetrievalAndGenerationSettings() {
        assertThatThrownBy(() -> new AskRequest("question", RetrievalMode.WIKI_ONLY,
                AskRequest.MAX_RETRIEVAL_ITEMS + 1, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AskRequest("question", RetrievalMode.WIKI_ONLY,
                null, AskRequest.MAX_RETRIEVAL_CHARACTERS + 1, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static org.km.llmwiki.rag.SecondStageRerankService noopRerank() {
        return new org.km.llmwiki.rag.SecondStageRerankService(
                new org.km.llmwiki.rag.SecondStageRerankPolicyRegistry(
                        java.util.List.of(new org.km.llmwiki.rag.SecondStageRerankPolicy.NoOp()),
                        org.km.llmwiki.rag.SecondStageRerankPolicy.NoOp.VERSION));
    }

    private static EvidenceContextProjector projector() {
        return new EvidenceContextProjectorService(new AnswerContextAssembler(),
                new AnswerContextCompactionPolicyRegistry(List.of(new ContextPolicyV1Current()),
                        ContextPolicyV1Current.VERSION));
    }

    private static RetrievalService retrievalReturning(EvidenceBundle bundle) {
        RetrievalService retrieval = mock(RetrievalService.class);
        when(retrieval.retrieve(any())).thenReturn(bundle);
        when(retrieval.revalidateForHandoff(any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        return retrieval;
    }

    private static EvidenceBundle bundle(List<EvidenceItem> items) {
        return bundle(items, RetrievalDiagnostics.lexical());
    }

    private static EvidenceBundle bundle(List<EvidenceItem> items, RetrievalDiagnostics diagnostics) {
        int characters = items.stream().mapToInt(item ->
                item.content().codePointCount(0, item.content().length())).sum();
        return new EvidenceBundle("question", RetrievalMode.HYBRID_FTS, WORKSPACE, items,
                new EvidenceBudget(8, 100_000, items.size(), characters, (characters + 3) / 4,
                        false), items.size(), 0, items.isEmpty(), diagnostics);
    }

    private static EvidenceItem wiki(String id, String title, String path, String content) {
        return new EvidenceItem(EvidenceKind.WIKI, id, WORKSPACE, 0.9, content, "snippet", false,
                "hash-" + id, id, title, "CONCEPT", path, 1,
                null, null, null, null, null, null, null);
    }

    private static EvidenceItem source(long chunkId, long documentId, String documentName,
                                       String content) {
        return new EvidenceItem(EvidenceKind.SOURCE_CHUNK, Long.toString(chunkId), WORKSPACE, 0.8,
                content, "snippet", false, "hash-source-" + chunkId, null, null, null, null,
                null, chunkId, documentId, documentName, 1, 1, "Overview", "Root > Overview");
    }
}
