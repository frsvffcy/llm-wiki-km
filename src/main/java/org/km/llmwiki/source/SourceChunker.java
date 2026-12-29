package org.km.llmwiki.source;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Version 1 chunking policy: the exact behavior the original flat-text chunker always had
 * (page-, paragraph- and Markdown-heading-aware accumulation with a bounded target chunk
 * length), now expressed over typed structural blocks instead of reverse-engineering
 * structure from text.
 */
@Component
public class SourceChunker implements ChunkingPolicy {

    static final String CHUNK_POLICY_VERSION = "chunk-policy-v1-current";
    static final int TARGET_MAX_CHUNK_LENGTH = 3_000;

    private final ExtractedContentNormalizer normalizer;
    private final NormalizationPolicyRegistry normalizationPolicies;

    public SourceChunker(ExtractedContentNormalizer normalizer,
                         NormalizationPolicyRegistry normalizationPolicies) {
        this.normalizer = normalizer;
        this.normalizationPolicies = normalizationPolicies;
    }

    @Override
    public String version() {
        return policyVersion();
    }

    /** Provenance stamp for chunks this policy emits; subclasses override with their version. */
    protected String policyVersion() {
        return CHUNK_POLICY_VERSION;
    }

    /**
     * Whether TABLE blocks get standalone row-split chunks with repeated headers
     * (chunk-policy-v3-table-aware, #795). Version 1 keeps the exact legacy
     * accumulation for every non-heading kind.
     */
    protected boolean tableAware() {
        return false;
    }

    @Override
    public List<SourceChunkDraft> chunk(ParsedDocument parsed,
                                        ExtractedContentNormalizer.CanonicalNormalization canonicalNormalization) {
        List<ChunkingPolicySupport.ChunkCandidate> candidates = new ArrayList<>();
        List<String> headingLevels = new ArrayList<>();
        ChunkingPolicySupport.ChunkAccumulator accumulator = null;
        ParsedBlock pendingCaption = null;
        Integer previousPageNo = null;
        for (ParsedBlock block : parsed.blocks()) {
            if (!java.util.Objects.equals(previousPageNo, block.pageNo())) {
                if (accumulator != null && !accumulator.isEmpty()) {
                    candidates.add(toCandidate(accumulator, canonicalNormalization));
                }
                accumulator = null;
                if (pendingCaption != null) {
                    candidates.add(toCandidate(pendingCaption, headingLevels, canonicalNormalization));
                    pendingCaption = null;
                }
            }
            previousPageNo = block.pageNo();
            if (tableAware() && block.kind() == ParsedBlockKind.CAPTION) {
                if (accumulator != null && !accumulator.isEmpty()) {
                    candidates.add(toCandidate(accumulator, canonicalNormalization));
                }
                accumulator = null;
                if (pendingCaption != null) {
                    candidates.add(toCandidate(pendingCaption, headingLevels, canonicalNormalization));
                }
                pendingCaption = block;
                continue;
            }
            if (tableAware() && block.kind() == ParsedBlockKind.TABLE) {
                if (accumulator != null && !accumulator.isEmpty()) {
                    candidates.add(toCandidate(accumulator, canonicalNormalization));
                }
                accumulator = null;
                for (String tableChunk : splitTableRows(block.text(),
                        pendingCaption == null ? null : pendingCaption.text())) {
                    candidates.add(toCandidate(block, headingLevels, tableChunk,
                            canonicalNormalization));
                }
                pendingCaption = null;
                continue;
            }
            if (pendingCaption != null) {
                candidates.add(toCandidate(pendingCaption, headingLevels, canonicalNormalization));
                pendingCaption = null;
            }
            if (block.kind() == ParsedBlockKind.HEADING) {
                if (accumulator != null) {
                    candidates.add(toCandidate(accumulator, canonicalNormalization));
                }
                ChunkingPolicySupport.updateHeadingLevels(headingLevels, block.headingLevel(),
                        block.headingTitle());
                accumulator = newAccumulator(block, headingLevels);
                accumulator.append(block.text());
                continue;
            }
            if (accumulator == null) {
                accumulator = newAccumulator(block, headingLevels);
            }
            if (!accumulator.isEmpty()
                    && accumulator.lengthWith(block.text()) > TARGET_MAX_CHUNK_LENGTH) {
                candidates.add(toCandidate(accumulator, canonicalNormalization));
                accumulator = newAccumulator(block, headingLevels);
            }
            accumulator.append(block.text());
        }
        if (accumulator != null && !accumulator.isEmpty()) {
            candidates.add(toCandidate(accumulator, canonicalNormalization));
        }
        if (pendingCaption != null) {
            candidates.add(toCandidate(pendingCaption, headingLevels, canonicalNormalization));
        }
        return ChunkingPolicySupport.retainOriginalEvidence(candidates);
    }

    /**
     * Legacy flat-text adapter kept for pre-existing callers; delegates through the same
     * application-owned segmentation rules and the version 1 policy.
     */
    List<SourceChunkDraft> chunk(String content,
                                 ExtractedContentNormalizer.CanonicalNormalization canonicalNormalization)
            throws DocumentParserResourceLimitException {
        return chunk(new ParsedDocument(content, java.util.Map.of()), canonicalNormalization);
    }

    private ChunkingPolicySupport.ChunkAccumulator newAccumulator(ParsedBlock block,
                                                                  List<String> headingLevels) {
        return new ChunkingPolicySupport.ChunkAccumulator(block.pageNo(),
                ChunkingPolicySupport.currentSection(headingLevels),
                ChunkingPolicySupport.currentHeadingPath(headingLevels));
    }

    private ChunkingPolicySupport.ChunkCandidate toCandidate(ChunkingPolicySupport.ChunkAccumulator accumulator,
                                                             ExtractedContentNormalizer.CanonicalNormalization canonicalNormalization) {
        String originalContent = accumulator.content();
        String normalizedContent = normalizer.normalizeChunk(originalContent, canonicalNormalization);
        return new ChunkingPolicySupport.ChunkCandidate(accumulator.pageNo(), accumulator.section(),
                accumulator.headingPath(), originalContent, normalizedContent,
                ChunkingPolicySupport.sha256(normalizedContent), policyVersion(),
                normalizationPolicies.activeVersion());
    }

    private ChunkingPolicySupport.ChunkCandidate toCandidate(ParsedBlock block,
                                                             List<String> headingLevels,
                                                             ExtractedContentNormalizer.CanonicalNormalization canonicalNormalization) {
        return toCandidate(block, headingLevels, block.text(), canonicalNormalization);
    }

    private ChunkingPolicySupport.ChunkCandidate toCandidate(ParsedBlock block,
                                                             List<String> headingLevels,
                                                             String originalContent,
                                                             ExtractedContentNormalizer.CanonicalNormalization canonicalNormalization) {
        String normalizedContent = normalizer.normalizeChunk(originalContent, canonicalNormalization);
        return new ChunkingPolicySupport.ChunkCandidate(block.pageNo(),
                ChunkingPolicySupport.currentSection(headingLevels),
                ChunkingPolicySupport.currentHeadingPath(headingLevels),
                originalContent, normalizedContent,
                ChunkingPolicySupport.sha256(normalizedContent), policyVersion(),
                normalizationPolicies.activeVersion());
    }

    /**
     * Splits a Markdown TABLE block into row-boundary chunks within the target length,
     * repeating the header and delimiter rows (and the caption, on the first chunk) so
     * every chunk stays self-describing. A single row that exceeds the target together
     * with the repeated header is emitted whole — rows are never split mid-row. Tables
     * without a recognizable delimiter row split by lines without header repetition.
     */
    static List<String> splitTableRows(String tableText, String caption) {
        String[] lines = tableText.split("\n", -1);
        boolean hasHeader = lines.length >= 2
                && FlatTextStructureSegmenter.splitCells(lines[1]).stream()
                        .allMatch(cell -> cell.trim().matches(":?-{1,}:?"))
                && lines[1].contains("-");
        String header = hasHeader ? lines[0] + "\n" + lines[1] : null;
        int firstRow = hasHeader ? 2 : 0;
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        if (caption != null && !caption.isBlank()) {
            current.append(caption);
        }
        if (header != null) {
            if (!current.isEmpty()) {
                current.append("\n\n");
            }
            current.append(header);
        }
        boolean currentHasRow = false;
        for (int index = firstRow; index < lines.length; index++) {
            String row = lines[index];
            int lengthWithRow = current.length() + (current.isEmpty() ? 0 : 1) + row.length();
            if (currentHasRow && lengthWithRow > TARGET_MAX_CHUNK_LENGTH) {
                chunks.add(current.toString());
                current = new StringBuilder();
                if (header != null) {
                    current.append(header);
                }
                currentHasRow = false;
                lengthWithRow = current.length() + (current.isEmpty() ? 0 : 1) + row.length();
            }
            if (!current.isEmpty()) {
                current.append('\n');
            }
            current.append(row);
            currentHasRow = true;
        }
        if (currentHasRow || chunks.isEmpty()) {
            chunks.add(current.toString());
        }
        return chunks;
    }
}
