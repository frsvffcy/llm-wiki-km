package org.km.llmwiki.wiki;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 三層閱讀 projection（#745）：確定性切分、revision/contentHash 綁定、
 * 舊頁無 summary 相容、未知 tier fail-closed。
 */
@Tag("unit")
class WikiTieredReadingProjectorTest {

    private static final String BODY = """
            # Transformer 架構

            第一部分說明注意力機制。
            延續同一段落。

            ## 背景

            背景內容。

            ```markdown
            # 不是 heading
            ## 也不是 section
            ```

            ## 細節

            ### 子題

            細節內容。
            """;

    private static final String CANONICAL = """
            ---
            id: "wiki-arch"
            title: "Transformer 架構"
            type: "CONCEPT"
            status: "PUBLISHED"
            summary: "注意力機制 \\"摘要\\""
            ---

            """ + BODY;

    private static StoredPublishedWiki page() {
        return new StoredPublishedWiki(1L, 1L, "wiki-arch", "Transformer 架構",
                "transformer 架構", WikiPageType.CONCEPT, "vault/concepts/transformer.md",
                PageStatus.PUBLISHED, "abc123", 3, "2026-09-01T00:00:00Z",
                "2026-09-02T00:00:00Z");
    }

    @Test
    void l0CarriesSummaryOutlineAndFirstParagraphWithoutFullText() {
        var projection = WikiTieredReadingProjector.project(page(), CANONICAL, BODY,
                WikiReadingTier.L0);

        assertThat(projection.tier()).isEqualTo(WikiReadingTier.L0);
        assertThat(projection.revision()).isEqualTo(3);
        assertThat(projection.contentHash()).isEqualTo("abc123");
        assertThat(projection.summary()).isEqualTo("注意力機制 \"摘要\"");
        assertThat(projection.outline()).extracting(
                        WikiTieredReadingProjection.OutlineEntry::level,
                        WikiTieredReadingProjection.OutlineEntry::heading)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1, "Transformer 架構"),
                        org.assertj.core.groups.Tuple.tuple(2, "背景"),
                        org.assertj.core.groups.Tuple.tuple(2, "細節"),
                        org.assertj.core.groups.Tuple.tuple(3, "子題"));
        assertThat(projection.firstParagraph())
                .isEqualTo("第一部分說明注意力機制。\n延續同一段落。");
        assertThat(projection.sections()).isEmpty();
        assertThat(projection.markdown()).isNull();
    }

    @Test
    void l1SplitsSectionsBySecondLevelHeadingsAndL2AddsFullText() {
        var l1 = WikiTieredReadingProjector.project(page(), CANONICAL, BODY, WikiReadingTier.L1);
        assertThat(l1.sections()).extracting(WikiTieredReadingProjection.Section::heading)
                .containsExactly(null, "背景", "細節");
        assertThat(l1.sections().get(0).content()).contains("第一部分說明注意力機制。");
        assertThat(l1.sections().get(1).content()).contains("# 不是 heading");
        assertThat(l1.sections().get(2).content()).contains("### 子題");
        assertThat(l1.markdown()).isNull();

        var l2 = WikiTieredReadingProjector.project(page(), CANONICAL, BODY, WikiReadingTier.L2);
        assertThat(l2.markdown()).isEqualTo(BODY);
        assertThat(l2.sections()).hasSize(3);
    }

    @Test
    void oldPageWithoutSummaryProjectsNullSummaryAndStillReads() {
        String oldCanonical = CANONICAL.replace("summary: \"注意力機制 \\\"摘要\\\"\"\n", "");
        var projection = WikiTieredReadingProjector.project(page(), oldCanonical, BODY,
                WikiReadingTier.L0);
        assertThat(projection.summary()).isNull();
        assertThat(projection.firstParagraph()).isNotBlank();
    }

    @Test
    void projectionIsDeterministicAndUnknownTierFailsClosed() {
        assertThat(WikiTieredReadingProjector.project(page(), CANONICAL, BODY, WikiReadingTier.L1))
                .isEqualTo(WikiTieredReadingProjector.project(page(), CANONICAL, BODY,
                        WikiReadingTier.L1));
        assertThat(WikiReadingTier.parse(null)).isEqualTo(WikiReadingTier.L0);
        assertThat(WikiReadingTier.parse("l2")).isEqualTo(WikiReadingTier.L2);
        assertThatThrownBy(() -> WikiReadingTier.parse("L3"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void firstParagraphIsBoundedWithTruncationMarker() {
        String body = "# 標題\n\n" + "字".repeat(600) + "\n\n## 後續\n\n內容。\n";
        var projection = WikiTieredReadingProjector.project(page(), CANONICAL, body,
                WikiReadingTier.L0);
        assertThat(projection.firstParagraph()).endsWith("…")
                .hasSize(501);
    }
}
