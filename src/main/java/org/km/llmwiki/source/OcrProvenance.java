package org.km.llmwiki.source;

import java.util.List;

/**
 * 文件層 OCR provenance（#760）：extractionMethod 恆為 {@code OCR}，
 * 信心為 0–100 的 tesseract word conf 平均（文件層與逐頁）。
 */
public record OcrProvenance(
        long documentId,
        String extractionMethod,
        String engine,
        String engineVersion,
        String language,
        String policyVersion,
        int pageCount,
        int ocrPageCount,
        Double averageConfidence,
        List<PageConfidence> pageConfidences) {

    public static final String METHOD_OCR = "OCR";

    public OcrProvenance {
        pageConfidences = pageConfidences == null ? List.of() : List.copyOf(pageConfidences);
    }

    public record PageConfidence(int pageNo, Double averageConfidence) {
    }
}
