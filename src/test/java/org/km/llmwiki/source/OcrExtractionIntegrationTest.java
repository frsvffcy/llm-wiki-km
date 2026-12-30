package org.km.llmwiki.source;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;
import org.km.llmwiki.testsupport.IsolatedIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** #760：OCR 開啟＋fake binary 時掃描／混合型 PDF 進索引並帶 provenance。 */
class OcrExtractionIntegrationTest extends IsolatedIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void ocrProperties(DynamicPropertyRegistry registry) throws Exception {
        Path dir = Path.of("target/test-data/ocr-fake").toAbsolutePath();
        Files.createDirectories(dir);
        Path binary = dir.resolve("fake-tesseract.sh");
        Files.writeString(binary, """
                #!/bin/sh
                if [ "$1" = "--version" ]; then echo "tesseract 5.3.4"; exit 0; fi
                if [ "$1" = "--list-langs" ]; then printf 'List of available languages (2):\nchi_tra\neng\n'; exit 0; fi
                printf '掃描頁辨識文字，內容足以建立索引片段供檢索使用。' > "$2.txt"
                printf 'level\\tpage_num\\tblock_num\\tpar_num\\tline_num\\tword_num\\tleft\\ttop\\twidth\\theight\\tconf\\ttext\\n5\\t1\\t1\\t1\\t1\\t1\\t0\\t0\\t10\\t10\\t92\\t掃描\\n' > "$2.tsv"
                """);
        binary.toFile().setExecutable(true);
        registry.add("app.extraction.ocr.enabled", () -> "true");
        registry.add("app.extraction.ocr.binary-path", binary::toString);
        registry.add("app.extraction.ocr.dpi", () -> "72");
    }

    @Test
    void scannedPdfIsOcrIndexedWithProvenanceAndLocatorMarking() throws Exception {
        createWorkspace();
        long documentId = upload("scanned.pdf", blankPdf());

        mockMvc.perform(post("/api/v1/documents/{documentId}/extract", documentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parseStatus").value("PROCESSED"));

        assertThat(db().sql("SELECT COUNT(*) FROM source_chunk WHERE document_id = :id AND page_no = 1")
                .param("id", documentId).query(Integer.class).single()).isGreaterThan(0);
        assertThat(db().sql("SELECT extraction_method FROM document_ocr_provenance WHERE document_id = :id")
                .param("id", documentId).query(String.class).single()).isEqualTo("OCR");
        assertThat(db().sql("SELECT policy_version FROM document_ocr_provenance WHERE document_id = :id")
                .param("id", documentId).query(String.class).single()).isEqualTo("ocr-policy-v2");
        assertThat(db().sql("SELECT engine_version FROM document_ocr_provenance WHERE document_id = :id")
                .param("id", documentId).query(String.class).single()).isEqualTo("tesseract 5.3.4");

        long chunkId = db().sql("SELECT id FROM source_chunk WHERE document_id = :id ORDER BY chunk_no LIMIT 1")
                .param("id", documentId).query(Long.class).single();
        mockMvc.perform(get("/api/v1/source-chunks/{chunkId}/locator", chunkId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.textSource").value("OCR"))
                .andExpect(jsonPath("$.data.ocrAverageConfidence").value(92.0))
                .andExpect(jsonPath("$.data.pageNo").value(1));
    }

    @Test
    void mixedPdfOcrsOnlyImagePagesWithoutText() throws Exception {
        createWorkspace();
        long documentId = upload("mixed.pdf", mixedPdf());

        mockMvc.perform(post("/api/v1/documents/{documentId}/extract", documentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parseStatus").value("PROCESSED"));

        assertThat(db().sql("SELECT ocr_page_count FROM document_ocr_provenance WHERE document_id = :id")
                .param("id", documentId).query(Integer.class).single()).isEqualTo(1);
        assertThat(db().sql("SELECT page_count FROM document_ocr_provenance WHERE document_id = :id")
                .param("id", documentId).query(Integer.class).single()).isEqualTo(2);
        assertThat(db().sql("SELECT COUNT(*) FROM source_chunk WHERE document_id = :id AND page_no = 2")
                .param("id", documentId).query(Integer.class).single()).isGreaterThan(0);
        assertThat(db().sql("SELECT COUNT(*) FROM document_extracted_content WHERE document_id = :id "
                        + "AND content LIKE '%掃描頁辨識文字%'")
                .param("id", documentId).query(Integer.class).single()).isEqualTo(1);
    }

    private long upload(String fileName, byte[] content) throws Exception {
        String response = mockMvc.perform(multipart("/api/v1/inbox/files")
                        .file(new MockMultipartFile("file", fileName, "application/pdf", content)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return Long.parseLong(response.replaceAll(".*\\\"documentId\\\":(\\d+).*", "$1"));
    }

    private void createWorkspace() throws Exception {
        Path root = Path.of("target/test-data/ocr-root-" + UUID.randomUUID()).toAbsolutePath();
        mockMvc.perform(post("/api/v1/workspaces")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"name": "OCR Test", "rootPath": "%s"}
                                """.formatted(root)))
                .andExpect(status().isCreated());
    }

    private static byte[] blankPdf() throws Exception {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(output);
            return output.toByteArray();
        }
    }

    private static byte[] mixedPdf() throws Exception {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PDPage textPage = new PDPage();
            document.addPage(textPage);
            try (PDPageContentStream stream = new PDPageContentStream(document, textPage)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(72, 720);
                stream.showText("x".repeat(60));
                stream.endText();
            }
            PDPage imagePage = new PDPage();
            document.addPage(imagePage);
            BufferedImage image = new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB);
            try (PDPageContentStream stream = new PDPageContentStream(document, imagePage)) {
                stream.drawImage(LosslessFactory.createFromImage(document, image), 72, 600, 200, 200);
            }
            document.save(output);
            return output.toByteArray();
        }
    }
}
