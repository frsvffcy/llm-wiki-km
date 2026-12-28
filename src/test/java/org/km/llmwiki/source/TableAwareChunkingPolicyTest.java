package org.km.llmwiki.source;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #795 chunk-policy-v3-table-aware 契約：TABLE 依列切分＋表頭重複、caption 併入
 * 第一段、單列超限整列保留、非表格行為與 v1 等價（僅版本戳記不同）。
 */
@Tag("unit")
class TableAwareChunkingPolicyTest {

    private final NormalizationPolicyRegistry normalizationPolicies = new NormalizationPolicyRegistry(
            List.of(new NormalizationPolicyV1Current(), new NormalizationPolicyV2SelectedCfStrip()),
            NormalizationPolicyV2SelectedCfStrip.VERSION);
    private final ExtractedContentNormalizer normalizer =
            new ExtractedContentNormalizer(new ExtractedContentNormalizationProperties(),
                    normalizationPolicies);

    @Test
    void reportsVersionThreePolicyIdentity() {
        assertThat(policy().version()).isEqualTo("chunk-policy-v3-table-aware");
    }

    @Test
    void largeTableSplitsByRowsWithHeaderRepeatedWithinTargetLength() {
        String header = "| 產品 | Q1營收 | Q2營收 | 備註 |";
        String delimiter = "| --- | --- | --- | --- |";
        String rows = IntStream.rangeClosed(1, 200)
                .mapToObj(index -> "| 產品" + index + " | " + index + " | " + (index * 2)
                        + " | 備註文字說明 |")
                .collect(Collectors.joining("\n"));
        String table = header + "\n" + delimiter + "\n" + rows;
        assertThat(table.length()).isGreaterThan(SourceChunker.TARGET_MAX_CHUNK_LENGTH);
        ParsedDocument parsed = parsed(
                block(1, ParsedBlockKind.PARAGRAPH, "前言段落。"),
                block(2, ParsedBlockKind.CAPTION, "表一：產品營收"),
                block(3, ParsedBlockKind.TABLE, table),
                block(4, ParsedBlockKind.PARAGRAPH, "結論段落。"));

        List<SourceChunkDraft> chunks = policy().chunk(parsed, normalize(parsed));

        assertThat(chunks.get(0).content()).isEqualTo("前言段落。");
        assertThat(chunks.get(chunks.size() - 1).content()).isEqualTo("結論段落。");
        List<SourceChunkDraft> tableChunks = chunks.subList(1, chunks.size() - 1);
        assertThat(tableChunks).hasSizeGreaterThan(1);
        assertThat(tableChunks).allSatisfy(chunk -> {
            assertThat(chunk.content().length())
                    .isLessThanOrEqualTo(SourceChunker.TARGET_MAX_CHUNK_LENGTH);
            assertThat(chunk.content()).contains(header, delimiter);
            assertThat(chunk.chunkPolicyVersion()).isEqualTo("chunk-policy-v3-table-aware");
        });
        // caption 只在第一段；每一列恰好出現一次（表頭重複不算資料列）。
        assertThat(tableChunks.get(0).content()).startsWith("表一：產品營收");
        assertThat(tableChunks.subList(1, tableChunks.size()))
                .allSatisfy(chunk -> assertThat(chunk.content()).doesNotContain("表一"));
        String joined = tableChunks.stream().map(SourceChunkDraft::content)
                .collect(Collectors.joining("\n"));
        for (int index = 1; index <= 200; index++) {
            assertThat(joined).containsOnlyOnce("| 產品" + index + " |");
        }
    }

    @Test
    void smallTableIsStandaloneChunkAndOversizedSingleRowStaysWhole() {
        String smallTable = "| a | b |\n| --- | --- |\n| 1 | 2 |";
        String oversizedRow = "| " + "長".repeat(SourceChunker.TARGET_MAX_CHUNK_LENGTH) + " | 2 |";
        String bigTable = "| a | b |\n| --- | --- |\n" + oversizedRow + "\n| 3 | 4 |";
        ParsedDocument parsed = parsed(
                block(1, ParsedBlockKind.PARAGRAPH, "before"),
                block(2, ParsedBlockKind.TABLE, smallTable),
                block(3, ParsedBlockKind.TABLE, bigTable),
                block(4, ParsedBlockKind.PARAGRAPH, "after"));

        List<SourceChunkDraft> chunks = policy().chunk(parsed, normalize(parsed));

        assertThat(chunks).extracting(SourceChunkDraft::content).containsExactly(
                "before",
                smallTable,
                "| a | b |\n| --- | --- |\n" + oversizedRow,
                "| a | b |\n| --- | --- |\n| 3 | 4 |",
                "after");
    }

    @Test
    void captionWithoutFollowingTableIsNotLost() {
        ParsedDocument parsed = parsed(
                block(1, ParsedBlockKind.CAPTION, "孤立說明"),
                block(2, ParsedBlockKind.PARAGRAPH, "內文段落。"));

        List<SourceChunkDraft> chunks = policy().chunk(parsed, normalize(parsed));

        assertThat(chunks).extracting(SourceChunkDraft::content)
                .containsExactly("孤立說明", "內文段落。");
    }

    @Test
    void nonTableBehaviorMatchesVersionOneExceptVersionStamp() throws Exception {
        String content = """
                # Overview

                First paragraph.

                Second paragraph.

                ## Details

                Detail on the first page.\fDetail on the second page.
                """;
        ParsedDocument parsed = new ParsedDocument(content, Map.of());

        List<SourceChunkDraft> v1 = new SourceChunker(normalizer, normalizationPolicies)
                .chunk(parsed, normalize(parsed));
        List<SourceChunkDraft> v3 = policy().chunk(parsed, normalize(parsed));

        assertThat(v3).hasSize(v1.size());
        for (int index = 0; index < v1.size(); index++) {
            assertThat(v3.get(index).content()).isEqualTo(v1.get(index).content());
            assertThat(v3.get(index).normalizedContent())
                    .isEqualTo(v1.get(index).normalizedContent());
            assertThat(v3.get(index).section()).isEqualTo(v1.get(index).section());
            assertThat(v3.get(index).headingPath()).isEqualTo(v1.get(index).headingPath());
            assertThat(v3.get(index).pageNo()).isEqualTo(v1.get(index).pageNo());
            assertThat(v3.get(index).chunkPolicyVersion())
                    .isEqualTo("chunk-policy-v3-table-aware");
        }
    }

    private TableAwareChunkingPolicy policy() {
        return new TableAwareChunkingPolicy(normalizer, normalizationPolicies);
    }

    private ExtractedContentNormalizer.CanonicalNormalization normalize(ParsedDocument parsed) {
        return normalizer.canonicalize(parsed.content());
    }

    private ParsedDocument parsed(ParsedBlock... blocks) {
        return new ParsedDocument("irrelevant", Map.of(), List.of(blocks), "test", "v1");
    }

    private ParsedBlock block(int ordinal, ParsedBlockKind kind, String text) {
        return new ParsedBlock(ordinal, kind, 0, 1, text, null, null);
    }
}
