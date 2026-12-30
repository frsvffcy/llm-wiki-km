package org.km.llmwiki.source;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 本機 OCR 分支（#760）：PDFBox 逐頁渲染 → 外部 {@code tesseract} subprocess
 * （參數陣列、無 shell、環境最小化、暫存檔在 workspace {@code temp/} 用後刪除）。
 * 全部上限 fail-closed typed 失敗；任一頁失敗整份不入索引（全有或全無）。
 */
@Component
public class TesseractOcrService {

    private static final Logger log = LoggerFactory.getLogger(TesseractOcrService.class);

    static final String ENGINE = "tesseract";
    private static final int VERSION_TIMEOUT_SECONDS = 5;
    private static final int MAX_VERSION_CHARACTERS = 128;
    // tessdata_fast 僅支援 Tesseract 4/5 LSTM（#800 評估）；major < 4 前置拒絕。
    private static final int MINIMUM_MAJOR_VERSION = 4;
    private static final Pattern VERSION_PATTERN =
            Pattern.compile("(?i)tesseract\\s+(\\d+)");

    private final OcrProperties properties;
    private final Supplier<Map<String, String>> parentEnvironment;

    @Autowired
    public TesseractOcrService(OcrProperties properties) {
        this(properties, System::getenv);
    }

    TesseractOcrService(OcrProperties properties,
                        Supplier<Map<String, String>> parentEnvironment) {
        this.properties = properties;
        this.parentEnvironment = parentEnvironment;
    }

    public boolean enabled() {
        return properties.isEnabled();
    }

    public record OcrOutcome(ParsedDocument parsed, OcrProvenance provenance) {
    }

    /**
     * 對 {@code ocrPageNos} 逐頁 OCR，其餘頁沿用既有文字層文字組裝
     * {@link ParsedDocument}（混合型 PDF）。呼叫端保證至少一頁需 OCR。
     */
    public OcrOutcome recognize(Path source, long documentId, Path tempDir,
                                List<ScannedPdfDetector.PdfPageInfo> pages,
                                Set<Integer> ocrPageNos, int maxOutputCharacters,
                                Consumer<String> progress) {
        if (pages.size() > properties.getMaxPages()) {
            throw OcrException.resourceLimit(
                    "PDF 頁數超過 OCR 上限（" + properties.getMaxPages() + " 頁）");
        }
        String engineVersion = preflight();
        long deadlineNanos = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(properties.getTotalTimeoutSeconds());
        List<ParsedBlock> blocks = new ArrayList<>();
        List<OcrProvenance.PageConfidence> pageConfidences = new ArrayList<>();
        long confidenceWordTotal = 0;
        double confidenceSum = 0;
        int outputCharacters = 0;
        int ocrDone = 0;
        try (PDDocument document = Loader.loadPDF(source.toFile())) {
            PDFRenderer renderer = new PDFRenderer(document);
            Files.createDirectories(tempDir);
            for (ScannedPdfDetector.PdfPageInfo page : pages) {
                String text;
                if (ocrPageNos.contains(page.pageNo())) {
                    if (System.nanoTime() > deadlineNanos) {
                        throw OcrException.resourceLimit("OCR 總處理時間超過上限");
                    }
                    PageResult result = recognizePage(document, renderer, page.pageNo() - 1,
                            tempDir, deadlineNanos);
                    text = result.text().strip();
                    pageConfidences.add(new OcrProvenance.PageConfidence(
                            page.pageNo(), result.averageConfidence()));
                    if (result.averageConfidence() != null) {
                        confidenceSum += result.averageConfidence() * result.wordCount();
                        confidenceWordTotal += result.wordCount();
                    }
                    ocrDone++;
                    progress.accept("OCR 第 " + ocrDone + "/" + ocrPageNos.size()
                            + " 頁完成（文件第 " + page.pageNo() + " 頁）");
                } else {
                    text = page.text() == null ? "" : page.text().strip();
                }
                outputCharacters += text.length();
                if (outputCharacters > maxOutputCharacters) {
                    throw OcrException.resourceLimit("OCR 輸出字元數超過抽取上限");
                }
                if (!text.isBlank()) {
                    blocks.add(new ParsedBlock(blocks.size() + 1, ParsedBlockKind.PARAGRAPH,
                            0, page.pageNo(), text, null, null));
                }
            }
        } catch (OcrException exception) {
            throw exception;
        } catch (IOException exception) {
            log.warn("OCR page processing failed documentId={} failureType={}",
                    documentId, exception.getClass().getSimpleName());
            throw OcrException.failed("OCR 處理失敗，無法讀取或渲染 PDF 頁面");
        }
        if (blocks.isEmpty()) {
            throw OcrException.failed("OCR 未辨識出可用文字");
        }
        String content = String.join("\n\n", blocks.stream().map(ParsedBlock::text).toList());
        Double averageConfidence = confidenceWordTotal == 0 ? null
                : confidenceSum / confidenceWordTotal;
        OcrProvenance provenance = new OcrProvenance(documentId, OcrProvenance.METHOD_OCR,
                ENGINE, engineVersion, properties.getLanguage(), OcrProperties.POLICY_VERSION,
                pages.size(), ocrPageNos.size(), averageConfidence, pageConfidences);
        ParsedDocument parsed = new ParsedDocument(content,
                Map.of("extractionMethod", OcrProvenance.METHOD_OCR,
                        "ocrEngine", ENGINE,
                        "ocrEngineVersion", engineVersion,
                        "ocrPolicyVersion", OcrProperties.POLICY_VERSION),
                blocks, "tesseract-ocr", OcrProperties.POLICY_VERSION);
        return new OcrOutcome(parsed, provenance);
    }

    /** 引擎版本字串納入 lineage；缺席或無法執行即 typed unavailable。 */
    String engineVersion() {
        Process process = null;
        try {
            process = start(List.of(properties.getBinaryPath(), "--version"));
            boolean finished = process.waitFor(VERSION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw OcrException.engineUnavailable();
            }
            String output = new String(process.getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
            String firstLine = output.lines().findFirst().orElse("").strip();
            if (process.exitValue() != 0 || firstLine.isBlank()) {
                throw OcrException.engineUnavailable();
            }
            var matcher = VERSION_PATTERN.matcher(firstLine);
            if (!matcher.find()) {
                throw OcrException.engineUnavailable();
            }
            if (Integer.parseInt(matcher.group(1)) < MINIMUM_MAJOR_VERSION) {
                throw OcrException.versionUnsupported();
            }
            return firstLine.length() > MAX_VERSION_CHARACTERS
                    ? firstLine.substring(0, MAX_VERSION_CHARACTERS) : firstLine;
        } catch (IOException exception) {
            throw OcrException.engineUnavailable();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            throw OcrException.engineUnavailable();
        }
    }

    /**
     * 前置偵測（#801）：版本下限＋語言包存在性，逐頁執行前完成，
     * 設定問題 typed 分類且不產生半套 chunks。回傳引擎版本字串。
     */
    String preflight() {
        String version = engineVersion();
        requireLanguageAvailable();
        return version;
    }

    private void requireLanguageAvailable() {
        Process process = null;
        try {
            process = start(List.of(properties.getBinaryPath(), "--list-langs"));
            boolean finished = process.waitFor(VERSION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw OcrException.languageUnavailable(properties.getLanguage());
            }
            String output = new String(process.getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
            process.getErrorStream().readAllBytes();
            if (process.exitValue() != 0) {
                throw OcrException.languageUnavailable(properties.getLanguage());
            }
            Set<String> available = output.lines().map(String::strip)
                    .filter(line -> !line.isBlank() && !line.startsWith("List of"))
                    .collect(java.util.stream.Collectors.toSet());
            for (String required : properties.getLanguage().split("\\+")) {
                if (!available.contains(required.strip())) {
                    throw OcrException.languageUnavailable(required.strip());
                }
            }
        } catch (IOException exception) {
            throw OcrException.engineUnavailable();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            throw OcrException.engineUnavailable();
        }
    }

    /**
     * 啟動回饋（#801）：啟用時偵測引擎與語言，缺席只警告不阻擋啟動；
     * log 不外露 binary 路徑以外的敏感資訊（路徑本身不記錄）。
     */
    void logStartupAvailability() {
        if (!enabled()) {
            return;
        }
        try {
            String version = preflight();
            log.info("本機 OCR 已啟用：{}，語言「{}」可用", version, properties.getLanguage());
        } catch (OcrException exception) {
            log.warn("本機 OCR 已啟用但不可用（{}）：{}；掃描 PDF 將維持「需要 OCR」，"
                    + "請依快速入門安裝步驟處理", exception.code(), exception.getMessage());
        }
    }

    private PageResult recognizePage(PDDocument document, PDFRenderer renderer, int pageIndex,
                                     Path tempDir, long deadlineNanos) throws IOException {
        PDPage page = document.getPage(pageIndex);
        double widthPixels = page.getMediaBox().getWidth() / 72.0 * properties.getDpi();
        double heightPixels = page.getMediaBox().getHeight() / 72.0 * properties.getDpi();
        if (widthPixels * heightPixels > properties.getMaxRenderPixels()) {
            throw OcrException.resourceLimit("PDF 頁面渲染像素超過 OCR 上限");
        }
        Path workDir = Files.createTempDirectory(tempDir, "ocr-page-");
        try {
            BufferedImage image = renderer.renderImageWithDPI(pageIndex, properties.getDpi(),
                    ImageType.GRAY);
            Path imagePath = workDir.resolve("page.png");
            if (!ImageIO.write(image, "png", imagePath.toFile())) {
                throw OcrException.failed("OCR 頁面影像寫入失敗");
            }
            Path outputBase = workDir.resolve("page");
            runTesseract(imagePath, outputBase, deadlineNanos);
            String text = readBounded(outputBase.resolveSibling("page.txt"));
            Confidence confidence = parseConfidence(
                    readBounded(outputBase.resolveSibling("page.tsv")));
            return new PageResult(text, confidence.average(), confidence.wordCount());
        } finally {
            deleteRecursively(workDir);
        }
    }

    private void runTesseract(Path imagePath, Path outputBase, long deadlineNanos)
            throws IOException {
        long remainingSeconds = TimeUnit.NANOSECONDS.toSeconds(deadlineNanos - System.nanoTime());
        if (remainingSeconds < 1) {
            throw OcrException.resourceLimit("OCR 總處理時間超過上限");
        }
        long timeoutSeconds = Math.min(properties.getPageTimeoutSeconds(), remainingSeconds);
        Process process;
        try {
            process = start(List.of(properties.getBinaryPath(), imagePath.toString(),
                    outputBase.toString(), "-l", properties.getLanguage(),
                    "--psm", Integer.toString(properties.getPageSegmentationMode()),
                    "txt", "tsv"));
        } catch (IOException exception) {
            throw OcrException.engineUnavailable();
        }
        try {
            // stdout/stderr 不承載結果（寫入檔案）；排空避免子程序阻塞，內容不外露。
            Thread drain = new Thread(() -> {
                try {
                    process.getInputStream().readAllBytes();
                    process.getErrorStream().readAllBytes();
                } catch (IOException ignored) {
                    // 子程序結束後串流關閉屬正常路徑。
                }
            });
            drain.setDaemon(true);
            drain.start();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
                throw OcrException.resourceLimit("OCR 單頁處理時間超過上限，子程序已終止");
            }
            if (process.exitValue() != 0) {
                throw OcrException.failed("OCR 引擎執行失敗");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw OcrException.failed("OCR 處理被中斷");
        }
    }

    private Process start(List<String> command) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command);
        Map<String, String> environment = builder.environment();
        String path = environment.getOrDefault("PATH", "/usr/bin:/bin");
        environment.clear();
        environment.put("PATH", path);
        environment.put("LANG", "C.UTF-8");
        environment.put("OMP_THREAD_LIMIT", "4");
        // #801 決定：支援 TESSDATA_PREFIX——自訂 tessdata 位置是 Windows
        // 不寫 Program Files／共用語言包目錄的正規作法，傳遞使用者明示
        // 設定的一個變數，不放寬其餘環境最小化。
        String tessdataPrefix = parentEnvironment.get().get("TESSDATA_PREFIX");
        if (tessdataPrefix != null && !tessdataPrefix.isBlank()) {
            environment.put("TESSDATA_PREFIX", tessdataPrefix);
        }
        return builder.start();
    }

    private static String readBounded(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw OcrException.failed("OCR 引擎未產生輸出");
        }
        // 輸出字元天花板由呼叫端累計檢查；此處先以檔案大小防呆（UTF-8 每字元至多 4 bytes）。
        if (Files.size(file) > (long) ExtractionResourceProperties.ABSOLUTE_MAX_OUTPUT_CHARACTERS * 4) {
            throw OcrException.resourceLimit("OCR 輸出大小超過抽取上限");
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    /** tsv word conf（level=5、conf>=0）平均；無可用詞時信心缺席，不偽造。 */
    static Confidence parseConfidence(String tsv) {
        double sum = 0;
        int count = 0;
        for (String line : tsv.split("\n")) {
            String[] columns = line.split("\t", -1);
            if (columns.length < 12 || !"5".equals(columns[0].strip())) {
                continue;
            }
            try {
                double conf = Double.parseDouble(columns[10].strip());
                if (conf >= 0 && !columns[11].isBlank()) {
                    sum += conf;
                    count++;
                }
            } catch (NumberFormatException ignored) {
                // 單列損壞不讓整頁失敗；信心以可用詞計算。
            }
        }
        return new Confidence(count == 0 ? null : sum / count, count);
    }

    private static void deleteRecursively(Path dir) {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 暫存清理失敗不改寫 OCR 結果；temp/ 為可重建目錄。
                }
            });
        } catch (IOException ignored) {
            // 同上。
        }
    }

    record Confidence(Double average, int wordCount) {
    }

    private record PageResult(String text, Double averageConfidence, int wordCount) {
    }
}
