package org.km.llmwiki.source;

import org.km.llmwiki.web.PageResponse;
import org.km.llmwiki.search.SourceChunkIndexingService;
import org.km.llmwiki.search.embedding.EmbeddingProjectionJobService;
import org.km.llmwiki.workspace.NoActiveWorkspaceException;
import org.km.llmwiki.workspace.WorkspaceResponse;
import org.km.llmwiki.workspace.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

@Service
public class ExtractedContentService {

    private static final Logger log = LoggerFactory.getLogger(ExtractedContentService.class);

    static final int PREVIEW_CHUNK_SIZE = 2_000;
    private static final int MAX_PAGE_SIZE = 200;

    private final WorkspaceService workspaceService;
    private final DocumentRepository documentRepository;
    private final DocumentParserRegistry parserRegistry;
    private final ExtractedContentRepository extractedContentRepository;
    private final ExtractedContentNormalizer extractedContentNormalizer;
    private final ScannedPdfDetector scannedPdfDetector;
    private final ChunkingPolicyRegistry chunkingPolicies;
    private final NormalizationPolicyRegistry normalizationPolicies;
    private final SourceChunkRepository sourceChunkRepository;
    private final SourceChunkIndexingService sourceChunkIndexingService;
    private final EmbeddingProjectionJobService embeddingProjectionJobService;
    private final ExtractionResourceProperties extractionResourceProperties;
    private final TesseractOcrService ocrService;
    private final OcrProvenanceRepository ocrProvenanceRepository;

    public ExtractedContentService(WorkspaceService workspaceService, DocumentRepository documentRepository,
                                   DocumentParserRegistry parserRegistry,
                                   ExtractedContentRepository extractedContentRepository,
                                   ExtractedContentNormalizer extractedContentNormalizer,
                                   ScannedPdfDetector scannedPdfDetector,
                                   ChunkingPolicyRegistry chunkingPolicies,
                                   NormalizationPolicyRegistry normalizationPolicies,
                                   SourceChunkRepository sourceChunkRepository,
                                   SourceChunkIndexingService sourceChunkIndexingService,
                                   EmbeddingProjectionJobService embeddingProjectionJobService,
                                   ExtractionResourceProperties extractionResourceProperties,
                                   TesseractOcrService ocrService,
                                   OcrProvenanceRepository ocrProvenanceRepository) {
        this.workspaceService = workspaceService;
        this.documentRepository = documentRepository;
        this.parserRegistry = parserRegistry;
        this.extractedContentRepository = extractedContentRepository;
        this.extractedContentNormalizer = extractedContentNormalizer;
        this.scannedPdfDetector = scannedPdfDetector;
        this.chunkingPolicies = chunkingPolicies;
        this.normalizationPolicies = normalizationPolicies;
        this.sourceChunkRepository = sourceChunkRepository;
        this.sourceChunkIndexingService = sourceChunkIndexingService;
        this.embeddingProjectionJobService = embeddingProjectionJobService;
        this.extractionResourceProperties = extractionResourceProperties;
        this.ocrService = ocrService;
        this.ocrProvenanceRepository = ocrProvenanceRepository;
    }

    @Transactional(noRollbackFor = DocumentExtractionException.class)
    public ExtractionResponse extract(long documentId) {
        return extractIn(activeWorkspace(), documentId);
    }

    @Transactional(noRollbackFor = DocumentExtractionException.class)
    public ExtractionResponse extractForWorkspace(long workspaceId, long documentId) {
        return extractIn(workspaceService.get(workspaceId), documentId, message -> { });
    }

    /** 非同步 ingest 路徑：OCR 逐頁進度經 callback 寫入 processing_log。 */
    @Transactional(noRollbackFor = DocumentExtractionException.class)
    public ExtractionResponse extractForWorkspace(long workspaceId, long documentId,
                                                  Consumer<String> ocrProgress) {
        return extractIn(workspaceService.get(workspaceId), documentId, ocrProgress);
    }

    private ExtractionResponse extractIn(WorkspaceResponse workspace, long documentId) {
        return extractIn(workspace, documentId, message -> { });
    }

    private ExtractionResponse extractIn(WorkspaceResponse workspace, long documentId,
                                         Consumer<String> ocrProgress) {
        DocumentExtractionTarget document = target(workspace, documentId);
        scheduleSourceIndexSync(workspace.id(), document.documentId());
        DocumentParser parser = parserRegistry.findParser(document.mimeType(), document.fileName())
                .orElse(null);
        if (parser == null) {
            return unsupported(document);
        }

        try {
            Path source = resolveSource(workspace, document.sourcePath());
            DocumentParserLimits limits = extractionResourceProperties.limits();
            validateInputSize(source, limits);
            ParsedDocument parsed = parser.parse(source, limits);
            validateParsedDocument(parsed, limits);
            String parserError = parsed.metadata().get("parseError");
            if (parserError != null && !parserError.isBlank()) {
                throw extractionFailure(document, DocumentStatus.FAILED,
                        "EXTRACTION_PARSE_FAILED", "文件文字抽取失敗");
            }
            ExtractedContentNormalizer.CanonicalNormalization canonicalNormalization =
                    extractedContentNormalizer.canonicalize(parsed.content());
            String normalizedContent = canonicalNormalization.content();
            validateOutputSize(normalizedContent, limits);
            OcrProvenance ocrProvenance = null;
            boolean wholeDocumentOcr = scannedPdfDetector.requiresOcr(
                    source, document.mimeType(), document.fileName(), normalizedContent);
            if (scannedPdfDetector.isPdf(document.mimeType(), document.fileName())
                    && (wholeDocumentOcr || ocrService.enabled())) {
                List<ScannedPdfDetector.PdfPageInfo> pages = scannedPdfDetector.pageInfos(source);
                Set<Integer> ocrPages = wholeDocumentOcr
                        ? pages.stream().map(ScannedPdfDetector.PdfPageInfo::pageNo)
                                .collect(Collectors.toSet())
                        : pages.stream()
                                .filter(page -> page.hasImage() && page.textCharacters()
                                        < scannedPdfDetector.minimumTextCharacters())
                                .map(ScannedPdfDetector.PdfPageInfo::pageNo)
                                .collect(Collectors.toSet());
                if (wholeDocumentOcr && pages.isEmpty()) {
                    // 頁數超過逐頁偵測天花板或無法讀取：OCR 上限 typed 失敗或維持 NEED_OCR。
                    if (!ocrService.enabled()) {
                        return needOcr(document);
                    }
                    throw extractionFailure(document, DocumentStatus.FAILED,
                            OcrException.Code.OCR_RESOURCE_LIMIT.name(),
                            "PDF 頁數超過 OCR 上限");
                }
                if (!ocrPages.isEmpty()) {
                    if (!ocrService.enabled()) {
                        return needOcr(document);
                    }
                    try {
                        TesseractOcrService.OcrOutcome outcome = ocrService.recognize(
                                source, document.documentId(),
                                Path.of(workspace.rootPath()).resolve("temp"),
                                pages, ocrPages, limits.maxOutputCharacters(), ocrProgress);
                        parsed = outcome.parsed();
                        ocrProvenance = outcome.provenance();
                        canonicalNormalization =
                                extractedContentNormalizer.canonicalize(parsed.content());
                        normalizedContent = canonicalNormalization.content();
                        validateOutputSize(normalizedContent, limits);
                    } catch (OcrException exception) {
                        if (exception.code() == OcrException.Code.OCR_ENGINE_UNAVAILABLE
                                && wholeDocumentOcr) {
                            // 引擎缺席 fail-closed：與功能關閉時行為一致。
                            return needOcr(document);
                        }
                        if (exception.code() == OcrException.Code.OCR_ENGINE_UNAVAILABLE) {
                            // 混合型 PDF 引擎缺席維持現行行為（文字頁照常處理）。
                            ocrProvenance = null;
                        } else {
                            throw extractionFailure(document, DocumentStatus.FAILED,
                                    exception.code().name(), exception.getMessage());
                        }
                    }
                }
            }
            int chunkCount = chunkCount(normalizedContent);
            // Atomic lineage write (#412 C): extracted bytes, chunk rows and their
            // normalization version commit in the same transaction. Any failure rolls
            // back together, so no "new version metadata + old content" mixed state
            // can survive; the explicit failure paths below delete both sides.
            String normalizationVersion = normalizationPolicies.activeVersion();
            extractedContentRepository.save(document.documentId(), normalizedContent, chunkCount,
                    normalizationVersion);
            if (ocrProvenance != null) {
                ocrProvenanceRepository.save(ocrProvenance);
            } else {
                ocrProvenanceRepository.deleteByDocumentId(document.documentId());
            }
            sourceChunkRepository.replaceForDocument(document.documentId(),
                    chunkingPolicies.active().chunk(parsed, canonicalNormalization));
            documentRepository.markExtractionSucceeded(document.documentId(), sha256(normalizedContent));
            return new ExtractionResponse(document.documentId(), DocumentStatus.PROCESSED.name(), chunkCount,
                    normalizationVersion, null, null);
        } catch (DocumentParserResourceLimitException exception) {
            throw extractionFailure(document, DocumentStatus.FAILED,
                    "EXTRACTION_RESOURCE_LIMIT", "文件抽取超過同步資源上限");
        } catch (IOException exception) {
            throw extractionFailure(document, DocumentStatus.FAILED,
                    "EXTRACTION_SOURCE_UNAVAILABLE", "無法讀取待抽取的文件");
        }
    }

    public ExtractedContentPreviewResponse preview(long documentId, Integer page, Integer size) {
        WorkspaceResponse workspace = activeWorkspace();
        DocumentExtractionTarget document = target(workspace, documentId);
        ExtractedContentRecord extracted = extractedContentRepository.findByDocumentId(documentId)
                .orElseThrow(() -> new DocumentExtractionException(
                        "EXTRACTED_CONTENT_NOT_FOUND", "尚無可預覽的抽取文字"));
        int pageNumber = page == null ? 0 : page;
        int pageSize = size == null ? 20 : size;
        validatePage(pageNumber, pageSize);
        List<ExtractedContentChunk> chunks = chunksFor(extracted.content(), pageNumber, pageSize);
        PageResponse.PageMeta pageMeta = PageResponse.of(chunks, pageNumber, pageSize,
                extracted.chunkCount()).page();
        return new ExtractedContentPreviewResponse(documentId, document.parseStatus(), extracted.chunkCount(),
                chunks, pageMeta);
    }

    private WorkspaceResponse activeWorkspace() {
        return workspaceService.findActiveWithoutValidation().orElseThrow(NoActiveWorkspaceException::new);
    }

    private DocumentExtractionTarget target(WorkspaceResponse workspace, long documentId) {
        return documentRepository.findExtractionTarget(workspace.id(), documentId)
                .orElseThrow(() -> new DocumentNotFoundException(documentId));
    }

    private ExtractionResponse needOcr(DocumentExtractionTarget document) {
        extractedContentRepository.deleteByDocumentId(document.documentId());
        sourceChunkRepository.deleteByDocumentId(document.documentId());
        ocrProvenanceRepository.deleteByDocumentId(document.documentId());
        documentRepository.markExtractionFailed(document.documentId(), DocumentStatus.NEED_OCR,
                "OCR_REQUIRED", "PDF 缺乏可用文字層，需先進行 OCR");
        return new ExtractionResponse(document.documentId(), DocumentStatus.NEED_OCR.name(), 0,
                normalizationPolicies.activeVersion(),
                "OCR_REQUIRED", "PDF 缺乏可用文字層，需先進行 OCR");
    }

    private DocumentExtractionException extractionFailure(DocumentExtractionTarget document,
                                                          DocumentStatus parseStatus,
                                                          String errorCode, String message) {
        extractedContentRepository.deleteByDocumentId(document.documentId());
        sourceChunkRepository.deleteByDocumentId(document.documentId());
        ocrProvenanceRepository.deleteByDocumentId(document.documentId());
        documentRepository.markExtractionFailed(document.documentId(), parseStatus, errorCode, message);
        return new DocumentExtractionException(errorCode, message);
    }

    private ExtractionResponse unsupported(DocumentExtractionTarget document) {
        String errorCode = "EXTRACTION_UNSUPPORTED_TYPE";
        String errorMessage = "不支援此文件類型的文字抽取";
        extractedContentRepository.deleteByDocumentId(document.documentId());
        sourceChunkRepository.deleteByDocumentId(document.documentId());
        ocrProvenanceRepository.deleteByDocumentId(document.documentId());
        documentRepository.markExtractionFailed(document.documentId(), DocumentStatus.UNSUPPORTED,
                errorCode, errorMessage);
        return new ExtractionResponse(document.documentId(), DocumentStatus.UNSUPPORTED.name(), 0,
                normalizationPolicies.activeVersion(), errorCode, errorMessage);
    }

    /** FTS is refreshed only after canonical extraction state has committed successfully. */
    private void scheduleSourceIndexSync(long workspaceId, long documentId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            synchronizeWithoutAffectingCanonicalResult(workspaceId, documentId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                synchronizeWithoutAffectingCanonicalResult(workspaceId, documentId);
            }
        });
    }

    private void synchronizeWithoutAffectingCanonicalResult(long workspaceId, long documentId) {
        try {
            sourceChunkIndexingService.synchronizeDocument(workspaceId, documentId);
        } catch (RuntimeException ignored) {
            // Canonical Source Chunk commit must never be rewritten as an extraction failure.
        }
        try {
            embeddingProjectionJobService.enqueueSourceDocument(workspaceId, documentId);
        } catch (RuntimeException schedulingFailure) {
            log.warn("Embedding projection scheduling failed after canonical Source extraction; "
                            + "repair state should be STALE (workspaceId={}, documentId={}, failureType={})",
                    workspaceId, documentId, schedulingFailure.getClass().getSimpleName());
        }
    }

    private static Path resolveSource(WorkspaceResponse workspace, String sourcePath) throws IOException {
        Path root = Path.of(workspace.rootPath()).toRealPath();
        Path source = root.resolve(sourcePath).normalize();
        if (!source.startsWith(root) || !Files.isRegularFile(source)) {
            throw new IOException("document source is unavailable");
        }
        Path realSource = source.toRealPath();
        if (!realSource.startsWith(root)) {
            throw new IOException("document source escapes the workspace");
        }
        return realSource;
    }

    private static void validateInputSize(Path source, DocumentParserLimits limits) throws IOException {
        if (Files.size(source) > limits.maxInputBytes()) {
            throw new DocumentParserResourceLimitException(
                    DocumentParserResourceLimitException.Resource.INPUT_BYTES);
        }
    }

    private static void validateParsedDocument(ParsedDocument parsed, DocumentParserLimits limits)
            throws DocumentParserResourceLimitException {
        validateOutputSize(parsed.content(), limits);
        if (metadataCharacters(parsed.metadata()) > limits.maxMetadataCharacters()) {
            throw new DocumentParserResourceLimitException(
                    DocumentParserResourceLimitException.Resource.METADATA_CHARACTERS);
        }
    }

    private static void validateOutputSize(String content, DocumentParserLimits limits)
            throws DocumentParserResourceLimitException {
        if (content.length() > limits.maxOutputCharacters()) {
            throw new DocumentParserResourceLimitException(
                    DocumentParserResourceLimitException.Resource.OUTPUT_CHARACTERS);
        }
    }

    private static long metadataCharacters(java.util.Map<String, String> metadata) {
        long characters = 0;
        for (var entry : metadata.entrySet()) {
            characters = Math.addExact(characters, entry.getKey().length());
            characters = Math.addExact(characters, entry.getValue().length());
        }
        return characters;
    }

    private static int chunkCount(String content) {
        return (content.length() + PREVIEW_CHUNK_SIZE - 1) / PREVIEW_CHUNK_SIZE;
    }

    private static List<ExtractedContentChunk> chunksFor(String content, int page, int size) {
        int firstChunk = Math.multiplyExact(page, size);
        int totalChunks = chunkCount(content);
        int lastChunk = Math.min(firstChunk + size, totalChunks);
        List<ExtractedContentChunk> chunks = new ArrayList<>();
        for (int chunkIndex = firstChunk; chunkIndex < lastChunk; chunkIndex++) {
            int start = chunkIndex * PREVIEW_CHUNK_SIZE;
            int end = Math.min(start + PREVIEW_CHUNK_SIZE, content.length());
            chunks.add(new ExtractedContentChunk(chunkIndex, content.substring(start, end)));
        }
        return List.copyOf(chunks);
    }

    private static void validatePage(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("page must not be negative");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
    }

    private static String sha256(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
