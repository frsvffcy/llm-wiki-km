package org.km.llmwiki.source;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** #760：subprocess 邊界以 fake binary 測試，CI 無 tesseract 也能跑。 */
@Tag("unit")
class TesseractOcrServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void recognizesPagesWithProvenanceAndConfidence() throws Exception {
        Path binary = fakeBinary("""
                #!/bin/sh
                if [ "$1" = "--version" ]; then echo "tesseract 5.3.4"; exit 0; fi
                if [ "$1" = "--list-langs" ]; then printf 'List of available languages (2):\nchi_tra\neng\n'; exit 0; fi
                printf '辨識出的繁中文字內容，這是掃描頁。' > "$2.txt"
                printf 'level\\tpage_num\\tblock_num\\tpar_num\\tline_num\\tword_num\\tleft\\ttop\\twidth\\theight\\tconf\\ttext\\n5\\t1\\t1\\t1\\t1\\t1\\t0\\t0\\t10\\t10\\t90\\t辨識\\n5\\t1\\t1\\t1\\t1\\t2\\t0\\t0\\t10\\t10\\t80\\t文字\\n' > "$2.tsv"
                """);
        TesseractOcrService service = service(binary);
        Path pdf = blankPdf(2);

        var outcome = service.recognize(pdf, 7L, tempDir.resolve("temp"),
                pages(2), Set.of(1, 2), 5_000_000, message -> { });

        assertThat(outcome.parsed().blocks()).hasSize(2);
        assertThat(outcome.parsed().blocks().get(0).pageNo()).isEqualTo(1);
        assertThat(outcome.parsed().blocks().get(1).pageNo()).isEqualTo(2);
        assertThat(outcome.parsed().content()).contains("辨識出的繁中文字內容");
        assertThat(outcome.provenance().extractionMethod()).isEqualTo("OCR");
        assertThat(outcome.provenance().engineVersion()).isEqualTo("tesseract 5.3.4");
        assertThat(outcome.provenance().policyVersion()).isEqualTo("ocr-policy-v2");
        assertThat(outcome.provenance().ocrPageCount()).isEqualTo(2);
        assertThat(outcome.provenance().averageConfidence()).isEqualTo(85.0);
        assertThat(outcome.provenance().pageConfidences()).hasSize(2);
        // 暫存檔用後刪除。
        try (var stream = Files.list(tempDir.resolve("temp"))) {
            assertThat(stream.toList()).isEmpty();
        }
    }

    @Test
    void defaultPolicyIsPsmThreeV2() {
        // #798 複測決定：預設 psm 3、policy ocr-policy-v2。
        assertThat(new OcrProperties().getPageSegmentationMode()).isEqualTo(3);
        assertThat(OcrProperties.POLICY_VERSION).isEqualTo("ocr-policy-v2");
    }

    @Test
    void missingBinaryIsTypedUnavailable() throws Exception {
        TesseractOcrService service = service(tempDir.resolve("no-such-tesseract"));
        Path pdf = blankPdf(1);
        assertThatThrownBy(() -> service.recognize(pdf, 7L, tempDir.resolve("temp"),
                pages(1), Set.of(1), 5_000_000, message -> { }))
                .isInstanceOf(OcrException.class)
                .extracting(e -> ((OcrException) e).code())
                .isEqualTo(OcrException.Code.OCR_ENGINE_UNAVAILABLE);
    }

    @Test
    void pageTimeoutKillsSubprocessWithResourceLimit() throws Exception {
        Path binary = fakeBinary("""
                #!/bin/sh
                if [ "$1" = "--version" ]; then echo "tesseract 5.3.4"; exit 0; fi
                if [ "$1" = "--list-langs" ]; then printf 'List of available languages (2):\nchi_tra\neng\n'; exit 0; fi
                sleep 30
                """);
        OcrProperties properties = properties(binary);
        properties.setPageTimeoutSeconds(1);
        TesseractOcrService service = new TesseractOcrService(properties);
        Path pdf = blankPdf(1);
        long started = System.nanoTime();
        assertThatThrownBy(() -> service.recognize(pdf, 7L, tempDir.resolve("temp"),
                pages(1), Set.of(1), 5_000_000, message -> { }))
                .isInstanceOf(OcrException.class)
                .extracting(e -> ((OcrException) e).code())
                .isEqualTo(OcrException.Code.OCR_RESOURCE_LIMIT);
        assertThat((System.nanoTime() - started) / 1_000_000_000).isLessThan(15);
    }

    @Test
    void pageCountAndPixelLimitsFailClosed() throws Exception {
        Path binary = fakeBinary("""
                #!/bin/sh
                if [ "$1" = "--version" ]; then echo "tesseract 5.3.4"; exit 0; fi
                if [ "$1" = "--list-langs" ]; then printf 'List of available languages (2):\nchi_tra\neng\n'; exit 0; fi
                printf '文字' > "$2.txt"
                printf 'level\\tconf\\n' > "$2.tsv"
                """);
        OcrProperties properties = properties(binary);
        properties.setMaxPages(1);
        TesseractOcrService service = new TesseractOcrService(properties);
        Path pdf = blankPdf(2);
        assertThatThrownBy(() -> service.recognize(pdf, 7L, tempDir.resolve("temp"),
                pages(2), Set.of(1, 2), 5_000_000, message -> { }))
                .isInstanceOf(OcrException.class)
                .extracting(e -> ((OcrException) e).code())
                .isEqualTo(OcrException.Code.OCR_RESOURCE_LIMIT);

        properties.setMaxPages(200);
        properties.setMaxRenderPixels(1_000);
        Path onePage = blankPdf(1);
        assertThatThrownBy(() -> service.recognize(onePage, 7L, tempDir.resolve("temp"),
                pages(1), Set.of(1), 5_000_000, message -> { }))
                .isInstanceOf(OcrException.class)
                .extracting(e -> ((OcrException) e).code())
                .isEqualTo(OcrException.Code.OCR_RESOURCE_LIMIT);
    }

    @Test
    void engineFailureAndEmptyOutputAreTypedFailed() throws Exception {
        Path failing = fakeBinary("""
                #!/bin/sh
                if [ "$1" = "--version" ]; then echo "tesseract 5.3.4"; exit 0; fi
                if [ "$1" = "--list-langs" ]; then printf 'List of available languages (2):\nchi_tra\neng\n'; exit 0; fi
                echo "secret internal detail" >&2
                exit 3
                """);
        Path pdf = blankPdf(1);
        assertThatThrownBy(() -> service(failing).recognize(pdf, 7L, tempDir.resolve("temp"),
                pages(1), Set.of(1), 5_000_000, message -> { }))
                .isInstanceOf(OcrException.class)
                .hasMessageNotContaining("secret")
                .extracting(e -> ((OcrException) e).code())
                .isEqualTo(OcrException.Code.OCR_FAILED);

        Path empty = fakeBinary("""
                #!/bin/sh
                if [ "$1" = "--version" ]; then echo "tesseract 5.3.4"; exit 0; fi
                if [ "$1" = "--list-langs" ]; then printf 'List of available languages (2):\nchi_tra\neng\n'; exit 0; fi
                printf '' > "$2.txt"
                printf 'level\\tconf\\n' > "$2.tsv"
                """);
        assertThatThrownBy(() -> service(empty).recognize(pdf, 7L, tempDir.resolve("temp"),
                pages(1), Set.of(1), 5_000_000, message -> { }))
                .isInstanceOf(OcrException.class)
                .extracting(e -> ((OcrException) e).code())
                .isEqualTo(OcrException.Code.OCR_FAILED);
    }

    @Test
    void missingLanguageIsTypedLanguageUnavailableNotFailed() throws Exception {
        // #801：語言包缺失前置偵測，typed 分類且訊息明示缺哪個語言。
        Path binary = fakeBinary("""
                #!/bin/sh
                if [ "$1" = "--version" ]; then echo "tesseract 5.3.4"; exit 0; fi
                if [ "$1" = "--list-langs" ]; then printf 'List of available languages (1):\neng\n'; exit 0; fi
                printf '不應執行到逐頁 OCR' > "$2.txt"
                """);
        Path pdf = blankPdf(1);
        assertThatThrownBy(() -> service(binary).recognize(pdf, 7L, tempDir.resolve("temp"),
                pages(1), Set.of(1), 5_000_000, message -> { }))
                .isInstanceOf(OcrException.class)
                .hasMessageContaining("chi_tra")
                .extracting(e -> ((OcrException) e).code())
                .isEqualTo(OcrException.Code.OCR_LANGUAGE_UNAVAILABLE);
    }

    @Test
    void oldEngineVersionIsTypedVersionUnsupported() throws Exception {
        Path binary = fakeBinary("""
                #!/bin/sh
                if [ "$1" = "--version" ]; then echo "tesseract 3.05.02"; exit 0; fi
                if [ "$1" = "--list-langs" ]; then printf 'chi_tra\n'; exit 0; fi
                printf '不應執行' > "$2.txt"
                """);
        Path pdf = blankPdf(1);
        assertThatThrownBy(() -> service(binary).recognize(pdf, 7L, tempDir.resolve("temp"),
                pages(1), Set.of(1), 5_000_000, message -> { }))
                .isInstanceOf(OcrException.class)
                .hasMessageContaining("tesseract 4")
                .extracting(e -> ((OcrException) e).code())
                .isEqualTo(OcrException.Code.OCR_ENGINE_VERSION_UNSUPPORTED);
    }

    @Test
    void tessdataPrefixIsPassedThroughToSubprocess() throws Exception {
        // #801 決定：支援 TESSDATA_PREFIX 傳遞；fake binary 只在收到時列出 chi_tra。
        Path binary = fakeBinary("""
                #!/bin/sh
                if [ "$1" = "--version" ]; then echo "tesseract 5.3.4"; exit 0; fi
                if [ "$1" = "--list-langs" ]; then
                  if [ "$TESSDATA_PREFIX" = "/custom/tessdata" ]; then printf 'chi_tra\n'; else printf 'eng\n'; fi
                  exit 0
                fi
                printf '辨識文字' > "$2.txt"
                printf 'level\tconf\n' > "$2.tsv"
                """);
        Path pdf = blankPdf(1);
        var withPrefix = new TesseractOcrService(properties(binary),
                () -> java.util.Map.of("TESSDATA_PREFIX", "/custom/tessdata"));
        assertThat(withPrefix.recognize(pdf, 7L, tempDir.resolve("temp"),
                pages(1), Set.of(1), 5_000_000, message -> { }).parsed().content())
                .contains("辨識文字");
        var withoutPrefix = new TesseractOcrService(properties(binary),
                java.util.Map::of);
        assertThatThrownBy(() -> withoutPrefix.recognize(pdf, 7L, tempDir.resolve("temp"),
                pages(1), Set.of(1), 5_000_000, message -> { }))
                .isInstanceOf(OcrException.class)
                .extracting(e -> ((OcrException) e).code())
                .isEqualTo(OcrException.Code.OCR_LANGUAGE_UNAVAILABLE);
    }

    @Test
    void startupAvailabilityCheckNeverBlocksStartup() throws Exception {
        // 啟用但 binary 缺席：只警告不拋例外；未啟用：直接略過。
        var missing = new OcrStartupAvailabilityCheck(
                service(tempDir.resolve("no-such-tesseract")));
        org.assertj.core.api.Assertions.assertThatCode(() -> missing.run(null))
                .doesNotThrowAnyException();
        OcrProperties disabled = new OcrProperties();
        var off = new OcrStartupAvailabilityCheck(new TesseractOcrService(disabled));
        org.assertj.core.api.Assertions.assertThatCode(() -> off.run(null))
                .doesNotThrowAnyException();
    }

    private TesseractOcrService service(Path binary) {
        return new TesseractOcrService(properties(binary));
    }

    private OcrProperties properties(Path binary) {
        OcrProperties properties = new OcrProperties();
        properties.setEnabled(true);
        properties.setBinaryPath(binary.toString());
        properties.setDpi(72);
        return properties;
    }

    private Path fakeBinary(String script) throws Exception {
        Path binary = Files.createTempFile(tempDir, "fake-tesseract-", ".sh");
        Files.writeString(binary, script);
        assertThat(binary.toFile().setExecutable(true)).isTrue();
        return binary;
    }

    private Path blankPdf(int pageCount) throws Exception {
        Path pdf = Files.createTempFile(tempDir, "scan-", ".pdf");
        try (PDDocument document = new PDDocument()) {
            for (int i = 0; i < pageCount; i++) {
                document.addPage(new PDPage(PDRectangle.A4));
            }
            document.save(pdf.toFile());
        }
        return pdf;
    }

    private static List<ScannedPdfDetector.PdfPageInfo> pages(int count) {
        return java.util.stream.IntStream.rangeClosed(1, count)
                .mapToObj(pageNo -> new ScannedPdfDetector.PdfPageInfo(pageNo, 0, true, ""))
                .toList();
    }
}
