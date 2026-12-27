package org.km.llmwiki.source;

import org.km.llmwiki.web.DiagnosticRedaction;
import org.km.llmwiki.workspace.NoActiveWorkspaceException;
import org.km.llmwiki.workspace.WorkspaceResponse;
import org.km.llmwiki.workspace.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

@Service
public class InboxFileService {

    private static final Logger log = LoggerFactory.getLogger(InboxFileService.class);
    private static final int MAX_NAME_ALLOCATION_ATTEMPTS = 10_000;
    /** 移除復原保留期（#786）：staged 檔案保留 7 天，逾期的在下次移除時清理。 */
    static final java.time.Duration RESTORE_RETENTION = java.time.Duration.ofDays(7);
    private static final String STAGED_DELETE_PREFIX = "delete-";
    private static final Set<String> DELETABLE_STATUSES = java.util.Set.of(
            DocumentStatus.PENDING.name(),
            DocumentStatus.FAILED.name(),
            DocumentStatus.DUPLICATE.name(),
            DocumentStatus.UNSUPPORTED.name(),
            DocumentStatus.NEED_OCR.name());

    private final WorkspaceService workspaceService;
    private final DocumentRepository documentRepository;
    private final DocumentRegistrationService registrationService;
    private final IngestProcessingService ingestProcessingService;

    public InboxFileService(WorkspaceService workspaceService, DocumentRepository documentRepository,
                            DocumentRegistrationService registrationService,
                            IngestProcessingService ingestProcessingService) {
        this.workspaceService = workspaceService;
        this.documentRepository = documentRepository;
        this.registrationService = registrationService;
        this.ingestProcessingService = ingestProcessingService;
    }

    public BatchUploadResponse uploadAll(List<MultipartFile> files) {
        return uploadAll(files, false);
    }

    public BatchUploadResponse uploadAll(List<MultipartFile> files, boolean autoProcess) {
        WorkspaceResponse workspace = workspaceService.findActiveWithoutValidation()
                .orElseThrow(NoActiveWorkspaceException::new);
        List<UploadedFileResponse> documents = new ArrayList<>();
        List<BatchUploadResponse.FailedFile> failures = new ArrayList<>();

        for (MultipartFile file : files) {
            String fileName = file == null ? "" : String.valueOf(file.getOriginalFilename());
            try {
                if (file == null || file.isEmpty()) {
                    throw new IllegalArgumentException("uploaded file must not be empty");
                }
                documents.add(uploadIn(workspace, sanitizeFileName(fileName), file));
            } catch (RuntimeException exception) {
                failures.add(new BatchUploadResponse.FailedFile(fileName,
                        DiagnosticRedaction.publicMessage(exception.getMessage(),
                                "Uploaded file was rejected")));
            }
        }

        long duplicates = documents.stream().filter(UploadedFileResponse::duplicate).count();
        if (autoProcess) {
            ingestProcessingService.enqueue(workspace.id(), documents.stream()
                    .filter(document -> !document.duplicate())
                    .map(UploadedFileResponse::documentId)
                    .toList());
        }
        return new BatchUploadResponse(files.size(), documents.size(), (int) duplicates, failures.size(),
                List.copyOf(documents), List.copyOf(failures));
    }

    public UploadedFileResponse upload(MultipartFile file) {
        return upload(file, false);
    }

    public UploadedFileResponse upload(MultipartFile file, boolean autoProcess) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("uploaded file must not be empty");
        }
        String fileName = sanitizeFileName(file.getOriginalFilename());
        WorkspaceResponse workspace = workspaceService.findActiveWithoutValidation()
                .orElseThrow(NoActiveWorkspaceException::new);
        UploadedFileResponse uploaded = uploadIn(workspace, fileName, file);
        if (autoProcess && !uploaded.duplicate()) {
            ingestProcessingService.enqueue(workspace.id(), List.of(uploaded.documentId()));
        }
        return uploaded;
    }

    /**
     * 網頁剪藏（#764）儲存入口：擷取完成的 HTML bytes 以與上傳相同
     * 的 inbox 寫入＋SHA-256 註冊路徑入庫，並記錄來源 URL provenance。
     */
    public UploadedFileResponse storeBytes(WorkspaceResponse workspace, String fileName,
                                           byte[] content, String mimeType, String sourceUrl) {
        return storeIn(workspace, sanitizeFileName(fileName),
                new java.io.ByteArrayInputStream(content), mimeType, sourceUrl);
    }

    private UploadedFileResponse uploadIn(WorkspaceResponse workspace, String fileName, MultipartFile file) {
        try {
            return storeIn(workspace, fileName, file.getInputStream(), file.getContentType(), null);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not store uploaded file", exception);
        }
    }

    private UploadedFileResponse storeIn(WorkspaceResponse workspace, String fileName,
                                         InputStream content, String mimeType, String sourceUrl) {
        Path inbox = Path.of(workspace.inboxPath());
        Path stored = null;
        try (InputStream input = content) {
            WrittenFile written = writeToInbox(input, inbox, fileName);
            stored = written.path();

            DocumentRegistrationService.RegistrationResult registration;
            try {
                registration = registrationService.register(
                        workspace.id(), fileName, stored.getFileName().toString(),
                        "inbox/" + stored.getFileName().toString(), written.sha256(),
                        written.size(), mimeType, null, sourceUrl);
            } catch (RuntimeException exception) {
                Files.deleteIfExists(stored);
                stored = null;
                throw exception;
            }

            boolean duplicate = "DUPLICATE".equals(registration.status());
            return new UploadedFileResponse(registration.documentId(), stored.getFileName().toString(),
                    registration.status(), duplicate);
        } catch (IOException | NoSuchAlgorithmException exception) {
            if (stored != null) {
                try {
                    Files.deleteIfExists(stored);
                } catch (IOException ignored) {
                }
            }
            throw new IllegalStateException("Could not store uploaded file", exception);
        }
    }


    /**
     * Consistency model: the physical file is first moved (atomic rename) into the workspace
     * {@code temp/} staging directory; only then is the database row soft-deleted. If the database
     * update or transaction commit fails, the staged file is restored to its original inbox location
     * so no state change survives. After a successful commit the staged copy is retained under a
     * deterministic {@code delete-{documentId}-{fileName}} name for the restore window (#786,
     * {@link #RESTORE_RETENTION}); expired retained copies are purged opportunistically on the
     * next delete. A crash between the move and the database update leaves at most an
     * unreferenced file under {@code temp/}; a later rescan reconciles the missing-inbox state
     * through its removed-document detection.
     */
    @org.springframework.transaction.annotation.Transactional
    public void delete(long documentId) {
        WorkspaceResponse workspace = workspaceService.findActiveWithoutValidation()
                .orElseThrow(NoActiveWorkspaceException::new);
        DocumentDeletionView document = documentRepository.findDeletionView(workspace.id(), documentId)
                .orElseThrow(() -> new DocumentNotFoundException(documentId));

        if (!DELETABLE_STATUSES.contains(document.status())) {
            throw new DocumentAlreadyProcessedException(documentId, document.status());
        }

        Path lexicalTarget = Path.of(workspace.rootPath()).toAbsolutePath().normalize()
                .resolve(document.sourcePath()).normalize();
        if (Files.isSymbolicLink(lexicalTarget)) {
            throw new IllegalArgumentException(
                    "document path is a symbolic link: " + document.sourcePath());
        }

        Path targetParentReal;
        try {
            targetParentReal = lexicalTarget.getParent().toRealPath();
        } catch (IOException exception) {
            throw new IllegalArgumentException(
                    "document path parent does not resolve inside the workspace inbox: "
                            + document.sourcePath(), exception);
        }
        Path inboxRealPath = inboxRealPath(workspace);
        if (!targetParentReal.startsWith(inboxRealPath)) {
            throw new IllegalArgumentException(
                    "document path escapes the workspace inbox: " + document.sourcePath());
        }
        Path target = targetParentReal.resolve(lexicalTarget.getFileName());

        boolean wasCanonical = DocumentStatus.PENDING.name().equals(document.status());

        Path stagingDirectory = Path.of(workspace.rootPath()).resolve("temp");
        Path staged;
        try {
            Files.createDirectories(stagingDirectory);
            purgeExpiredRetainedDeletes(stagingDirectory);
            Path stagingTarget = stagingDirectory.resolve(
                    stagedDeleteName(documentId, target.getFileName().toString()));
            staged = moveToStaging(target, stagingTarget);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not stage inbox file for deletion", exception);
        }

        registerStagedFileLifecycle(staged, target);
        documentRepository.markDeleted(documentId);

        if (wasCanonical) {
            promoteSuccessorFor(workspace.id(), documentId,
                    Path.of(workspace.rootPath()).toAbsolutePath().normalize());
        }
    }

    /**
     * 移除復原（#786 F14）：把保留期內的 staged 檔案移回 inbox 並還原生命週期。
     * 重複群組不變量以當下狀態重建：同內容已有現行 canonical（例如移除 canonical
     * 時已晉升的 successor）則復原為其 DUPLICATE，否則復原為 PENDING canonical；
     * 不產生兩份 canonical。原檔名已被新文件占用時以 {@code -1} 後綴改名，不覆寫。
     * 未刪除或保留檔不存在為 typed 409 fail-closed，不改任何狀態。
     */
    @org.springframework.transaction.annotation.Transactional
    public void restore(long documentId) {
        WorkspaceResponse workspace = workspaceService.findActiveWithoutValidation()
                .orElseThrow(NoActiveWorkspaceException::new);
        DocumentDeletionView document = documentRepository.findDeletionView(workspace.id(), documentId)
                .orElseThrow(() -> new DocumentNotFoundException(documentId));
        if (!DocumentStatus.DELETED.name().equals(document.status())) {
            throw new DocumentNotRestorableException(documentId,
                    DocumentNotRestorableException.Reason.NOT_DELETED);
        }

        Path relativeSource = Path.of(document.sourcePath());
        String fileName = relativeSource.getFileName().toString();
        Path staged = Path.of(workspace.rootPath()).resolve("temp")
                .resolve(stagedDeleteName(documentId, fileName));
        if (Files.isSymbolicLink(staged) || !Files.isRegularFile(staged)) {
            throw new DocumentNotRestorableException(documentId,
                    DocumentNotRestorableException.Reason.RETAINED_FILE_MISSING);
        }

        Path lexicalTarget = Path.of(workspace.rootPath()).toAbsolutePath().normalize()
                .resolve(document.sourcePath()).normalize();
        Path targetParentReal;
        try {
            targetParentReal = lexicalTarget.getParent().toRealPath();
        } catch (IOException exception) {
            throw new IllegalArgumentException(
                    "document path parent does not resolve inside the workspace inbox: "
                            + document.sourcePath(), exception);
        }
        if (!targetParentReal.startsWith(inboxRealPath(workspace))) {
            throw new IllegalArgumentException(
                    "document path escapes the workspace inbox: " + document.sourcePath());
        }

        Path target = allocateFreeTarget(targetParentReal, fileName);
        String restoredFileName = target.getFileName().toString();
        Path relativeParent = relativeSource.getParent();
        String restoredSourcePath = relativeParent == null
                ? restoredFileName
                : relativeParent.resolve(restoredFileName).toString().replace('\\', '/');

        var canonical = documentRepository.findCanonicalByWorkspaceAndSha256(
                workspace.id(), document.sha256());
        String restoredStatus = canonical.isPresent()
                ? DocumentStatus.DUPLICATE.name()
                : DocumentStatus.PENDING.name();
        Long duplicateOf = canonical.map(DocumentSummary::id).orElse(null);

        try {
            moveFromStaging(staged, target);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not restore staged inbox file", exception);
        }
        registerRestoreRollback(staged, target);
        documentRepository.restoreDocument(documentId, restoredStatus, duplicateOf,
                restoredSourcePath, restoredFileName);
    }

    private static Path allocateFreeTarget(Path directory, String fileName) {
        String base = fileName;
        String extension = "";
        int dot = fileName.lastIndexOf('.');
        if (dot > 0) {
            base = fileName.substring(0, dot);
            extension = fileName.substring(dot);
        }
        for (int attempt = 0; attempt < MAX_NAME_ALLOCATION_ATTEMPTS; attempt++) {
            String candidateName = attempt == 0 ? fileName : base + "-" + attempt + extension;
            Path candidate = directory.resolve(candidateName);
            if (!Files.exists(candidate) && !Files.isSymbolicLink(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not allocate a free inbox slot for: " + fileName);
    }

    private static void moveFromStaging(Path staged, Path target) throws IOException {
        try {
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(staged, target);
        }
    }

    private static void registerRestoreRollback(Path staged, Path restoredLocation) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Restore staging requires an active transaction synchronization");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == TransactionSynchronization.STATUS_COMMITTED) {
                    return;
                }
                restoreFromStaging(restoredLocation, staged);
            }
        });
    }

    private void promoteSuccessorFor(long workspaceId, long deletedCanonicalId, Path root) {
        List<DocumentSummary> duplicates =
                documentRepository.findCurrentDuplicatesOf(workspaceId, deletedCanonicalId);
        if (duplicates.isEmpty()) {
            return;
        }
        DocumentSummary successor = duplicates.stream()
                .filter(candidate -> Files.exists(root.resolve(candidate.sourcePath())))
                .findFirst()
                .orElse(duplicates.get(0));
        documentRepository.promoteDuplicateToCanonical(successor.id());
        documentRepository.repointDuplicates(deletedCanonicalId, successor.id());
    }

    private static Path moveToStaging(Path target, Path stagingTarget) throws IOException {
        // 同 documentId 的既有 staged 檔只可能是先前 crash 的孤兒（文件目前未刪除），
        // 以本次移除的檔案取代，避免確定性命名碰撞使移除失敗。
        try {
            Files.move(target, stagingTarget,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(target, stagingTarget, StandardCopyOption.REPLACE_EXISTING);
        }
        return stagingTarget;
    }

    private static String stagedDeleteName(long documentId, String fileName) {
        return STAGED_DELETE_PREFIX + documentId + "-" + fileName;
    }

    /** 清理逾保留期的 staged 移除檔（#786）；best-effort，失敗只記錄不擋移除。 */
    private static void purgeExpiredRetainedDeletes(Path stagingDirectory) {
        java.time.Instant cutoff = java.time.Instant.now().minus(RESTORE_RETENTION);
        try (var entries = Files.list(stagingDirectory)) {
            entries.filter(path -> path.getFileName().toString().startsWith(STAGED_DELETE_PREFIX))
                    .filter(path -> !Files.isSymbolicLink(path) && Files.isRegularFile(path))
                    .forEach(path -> {
                        try {
                            if (Files.getLastModifiedTime(path).toInstant().isBefore(cutoff)) {
                                Files.deleteIfExists(path);
                            }
                        } catch (IOException purgeFailure) {
                            log.warn("Expired retained delete file could not be purged: {}",
                                    path, purgeFailure);
                        }
                    });
        } catch (IOException listFailure) {
            log.warn("Retained delete purge could not list {}: {}",
                    stagingDirectory, listFailure.toString());
        }
    }

    private static void registerStagedFileLifecycle(Path staged, Path originalLocation) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Delete staging requires an active transaction synchronization");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            // 提交成功後 staged 檔保留供復原（#786），不刪除；逾期由下次移除清理。

            @Override
            public void afterCompletion(int status) {
                if (status == TransactionSynchronization.STATUS_COMMITTED) {
                    return;
                }
                restoreFromStaging(staged, originalLocation);
            }
        });
    }

    private static void restoreFromStaging(Path staged, Path originalLocation) {
        try {
            Files.createDirectories(originalLocation.getParent());
            Files.move(staged, originalLocation);
        } catch (IOException restoreFailure) {
            log.error("Delete rolled back, but staged file could not be restored to {}; "
                    + "the staged copy remains at {}", originalLocation, staged, restoreFailure);
        }
    }

    private static Path inboxRealPath(WorkspaceResponse workspace) {
        try {
            return Path.of(workspace.inboxPath()).toRealPath();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not resolve workspace inbox directory", exception);
        }
    }

    private static WrittenFile writeToInbox(InputStream input, Path inbox, String fileName)
            throws IOException, NoSuchAlgorithmException {
        Files.createDirectories(inbox);
        String base = fileName;
        String extension = "";
        int dot = fileName.lastIndexOf('.');
        if (dot > 0) {
            base = fileName.substring(0, dot);
            extension = fileName.substring(dot);
        }
        for (int attempt = 0; attempt < MAX_NAME_ALLOCATION_ATTEMPTS; attempt++) {
            String candidateName = attempt == 0 ? fileName : base + "-" + attempt + extension;
            Path candidate = inbox.resolve(candidateName);
            try (FileChannel channel = FileChannel.open(candidate,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                return transferWithDigest(input, channel, candidate);
            } catch (FileAlreadyExistsException ignored) {
            } catch (IOException exception) {
                Files.deleteIfExists(candidate);
                throw exception;
            }
        }
        throw new IllegalStateException("Could not allocate a free inbox slot for: " + fileName);
    }

    private static WrittenFile transferWithDigest(InputStream input, FileChannel channel, Path target)
            throws IOException, NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (DigestInputStream digesting = new DigestInputStream(input, digest)) {
            byte[] buffer = new byte[8192];
            long size = 0;
            while (true) {
                int read = digesting.read(buffer);
                if (read < 0) {
                    break;
                }
                ByteBuffer wrapped = ByteBuffer.wrap(buffer, 0, read);
                while (wrapped.hasRemaining()) {
                    size += channel.write(wrapped);
                }
            }
            return new WrittenFile(target, HexFormat.of().formatHex(digest.digest()), size);
        }
    }

    private record WrittenFile(Path path, String sha256, long size) {
    }

    private static String sanitizeFileName(String original) {
        if (original == null || original.isBlank()) {
            throw new IllegalArgumentException("file name must not be blank");
        }
        String name = original.trim();
        int lastSeparator = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (lastSeparator >= 0) {
            name = name.substring(lastSeparator + 1);
        }
        if (name.isBlank() || ".".equals(name) || "..".equals(name)) {
            throw new IllegalArgumentException("file name is not a valid document name: " + original);
        }
        if (name.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("file name contains illegal characters");
        }
        return name;
    }
}
