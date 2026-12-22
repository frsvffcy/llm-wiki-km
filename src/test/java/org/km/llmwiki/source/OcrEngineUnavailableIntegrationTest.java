package org.km.llmwiki.source;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.km.llmwiki.testsupport.IsolatedIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** #760 AC-01：OCR 開啟但 binary 缺席時 fail-closed，行為與現行一致（NEED_OCR）。 */
class OcrEngineUnavailableIntegrationTest extends IsolatedIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void ocrProperties(DynamicPropertyRegistry registry) {
        registry.add("app.extraction.ocr.enabled", () -> "true");
        registry.add("app.extraction.ocr.binary-path", () -> "/nonexistent/tesseract-760");
    }

    @Test
    void missingEngineKeepsNeedOcrWithoutChunksOrProvenance() throws Exception {
        Path root = Path.of("target/test-data/ocr-unavailable-root-" + UUID.randomUUID())
                .toAbsolutePath();
        mockMvc.perform(post("/api/v1/workspaces")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"name": "OCR Unavailable Test", "rootPath": "%s"}
                                """.formatted(root)))
                .andExpect(status().isCreated());
        String response = mockMvc.perform(multipart("/api/v1/inbox/files")
                        .file(new MockMultipartFile("file", "scanned.pdf", "application/pdf",
                                blankPdf())))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long documentId = Long.parseLong(response.replaceAll(".*\\\"documentId\\\":(\\d+).*", "$1"));

        mockMvc.perform(post("/api/v1/documents/{documentId}/extract", documentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parseStatus").value("NEED_OCR"))
                .andExpect(jsonPath("$.data.errorCode").value("OCR_REQUIRED"));

        assertThat(db().sql("SELECT COUNT(*) FROM source_chunk WHERE document_id = :id")
                .param("id", documentId).query(Integer.class).single()).isZero();
        assertThat(db().sql("SELECT COUNT(*) FROM document_ocr_provenance WHERE document_id = :id")
                .param("id", documentId).query(Integer.class).single()).isZero();
    }

    private static byte[] blankPdf() throws Exception {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(output);
            return output.toByteArray();
        }
    }
}
