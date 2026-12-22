package org.km.llmwiki.source;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

import static org.jooq.impl.DSL.excluded;
import static org.km.llmwiki.persistence.jooq.generated.Tables.DOCUMENT_OCR_PROVENANCE;

@Repository
public class OcrProvenanceRepository {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final DSLContext dsl;

    public OcrProvenanceRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void save(OcrProvenance provenance) {
        String now = DateTimeFormatter.ISO_INSTANT.format(Instant.now());
        dsl.insertInto(DOCUMENT_OCR_PROVENANCE)
                .columns(
                        DOCUMENT_OCR_PROVENANCE.DOCUMENT_ID,
                        DOCUMENT_OCR_PROVENANCE.EXTRACTION_METHOD,
                        DOCUMENT_OCR_PROVENANCE.ENGINE,
                        DOCUMENT_OCR_PROVENANCE.ENGINE_VERSION,
                        DOCUMENT_OCR_PROVENANCE.LANGUAGE,
                        DOCUMENT_OCR_PROVENANCE.POLICY_VERSION,
                        DOCUMENT_OCR_PROVENANCE.PAGE_COUNT,
                        DOCUMENT_OCR_PROVENANCE.OCR_PAGE_COUNT,
                        DOCUMENT_OCR_PROVENANCE.AVERAGE_CONFIDENCE,
                        DOCUMENT_OCR_PROVENANCE.PAGE_CONFIDENCES_JSON,
                        DOCUMENT_OCR_PROVENANCE.CREATED_AT,
                        DOCUMENT_OCR_PROVENANCE.UPDATED_AT)
                .values(
                        (int) provenance.documentId(),
                        provenance.extractionMethod(),
                        provenance.engine(),
                        provenance.engineVersion(),
                        provenance.language(),
                        provenance.policyVersion(),
                        provenance.pageCount(),
                        provenance.ocrPageCount(),
                        provenance.averageConfidence() == null
                                ? null : provenance.averageConfidence().floatValue(),
                        writePageConfidences(provenance.pageConfidences()),
                        now,
                        now)
                .onConflict(DOCUMENT_OCR_PROVENANCE.DOCUMENT_ID)
                .doUpdate()
                .set(DOCUMENT_OCR_PROVENANCE.EXTRACTION_METHOD,
                        excluded(DOCUMENT_OCR_PROVENANCE.EXTRACTION_METHOD))
                .set(DOCUMENT_OCR_PROVENANCE.ENGINE, excluded(DOCUMENT_OCR_PROVENANCE.ENGINE))
                .set(DOCUMENT_OCR_PROVENANCE.ENGINE_VERSION,
                        excluded(DOCUMENT_OCR_PROVENANCE.ENGINE_VERSION))
                .set(DOCUMENT_OCR_PROVENANCE.LANGUAGE, excluded(DOCUMENT_OCR_PROVENANCE.LANGUAGE))
                .set(DOCUMENT_OCR_PROVENANCE.POLICY_VERSION,
                        excluded(DOCUMENT_OCR_PROVENANCE.POLICY_VERSION))
                .set(DOCUMENT_OCR_PROVENANCE.PAGE_COUNT,
                        excluded(DOCUMENT_OCR_PROVENANCE.PAGE_COUNT))
                .set(DOCUMENT_OCR_PROVENANCE.OCR_PAGE_COUNT,
                        excluded(DOCUMENT_OCR_PROVENANCE.OCR_PAGE_COUNT))
                .set(DOCUMENT_OCR_PROVENANCE.AVERAGE_CONFIDENCE,
                        excluded(DOCUMENT_OCR_PROVENANCE.AVERAGE_CONFIDENCE))
                .set(DOCUMENT_OCR_PROVENANCE.PAGE_CONFIDENCES_JSON,
                        excluded(DOCUMENT_OCR_PROVENANCE.PAGE_CONFIDENCES_JSON))
                .set(DOCUMENT_OCR_PROVENANCE.UPDATED_AT,
                        excluded(DOCUMENT_OCR_PROVENANCE.UPDATED_AT))
                .execute();
    }

    public Optional<OcrProvenance> findByDocumentId(long documentId) {
        return dsl.selectFrom(DOCUMENT_OCR_PROVENANCE)
                .where(DOCUMENT_OCR_PROVENANCE.DOCUMENT_ID.eq((int) documentId))
                .fetchOptional(r -> new OcrProvenance(
                        r.getDocumentId().longValue(),
                        r.getExtractionMethod(),
                        r.getEngine(),
                        r.getEngineVersion(),
                        r.getLanguage(),
                        r.getPolicyVersion(),
                        r.getPageCount(),
                        r.getOcrPageCount(),
                        r.getAverageConfidence() == null
                                ? null : r.getAverageConfidence().doubleValue(),
                        readPageConfidences(r.getPageConfidencesJson())));
    }

    public void deleteByDocumentId(long documentId) {
        dsl.deleteFrom(DOCUMENT_OCR_PROVENANCE)
                .where(DOCUMENT_OCR_PROVENANCE.DOCUMENT_ID.eq((int) documentId))
                .execute();
    }

    private static String writePageConfidences(List<OcrProvenance.PageConfidence> pages) {
        try {
            return JSON.writeValueAsString(pages);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("OCR page confidences are not serializable", exception);
        }
    }

    private static List<OcrProvenance.PageConfidence> readPageConfidences(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return JSON.readValue(json, new TypeReference<>() {
            });
        } catch (JsonProcessingException exception) {
            // 損壞的衍生 metadata 不得讓 provenance 讀取整體失敗；信心缺席如實呈現。
            return List.of();
        }
    }
}
