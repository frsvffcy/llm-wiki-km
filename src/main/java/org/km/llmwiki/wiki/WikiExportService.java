package org.km.llmwiki.wiki;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.km.llmwiki.workspace.NoActiveWorkspaceException;
import org.km.llmwiki.workspace.WorkspaceResponse;
import org.km.llmwiki.workspace.WorkspaceService;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 唯讀匯出已發布 Wiki 為可攜 Markdown 包（#741，源自 #736 第 1 點）。
 *
 * <p>匯出是停更保險：複製 hash 驗證過的 canonical Markdown（frontmatter 與
 * wikilinks 原樣保留，Obsidian 可直接開啟），附 knowledgeId 對照表
 * （{@code knowledge-index.json}）與人類可讀索引（{@code index.md}）；
 * 可選一併打包來源文件 archive 原檔。匯出只輸出相對路徑，不含本機絕對
 * 路徑與憑證；不觸碰權威內容，不提供 round-trip 匯回（外部寫入權威
 * 內容必須走 Proposal 流程）。
 *
 * <p>整包在記憶體內有界組裝（fail-closed）：總量超限、canonical 內容
 * 驗證失敗、archive 原檔 hash 不符或路徑逃逸時，整體拒絕而非產出
 * 部分匯出。來源文件尚未 archive 時如實標示 unavailable，不阻擋匯出。
 */
@Service
public class WikiExportService {

    static final long MAX_EXPORT_BYTES = 256L * 1024 * 1024;
    private static final int MAX_SOURCES_PER_PAGE = 2_000;
    private static final long ZIP_ENTRY_TIME = 315_532_800_000L; // 1980-01-01，確定性輸出

    private final WorkspaceService workspaceService;
    private final PublishedWikiRepository repository;
    private final PublishedWikiContentReader contentReader;
    private final WikiExportSourceRepository sourceRepository;
    private final ObjectMapper objectMapper;

    public WikiExportService(WorkspaceService workspaceService,
                             PublishedWikiRepository repository,
                             PublishedWikiContentReader contentReader,
                             WikiExportSourceRepository sourceRepository,
                             ObjectMapper objectMapper) {
        this.workspaceService = workspaceService;
        this.repository = repository;
        this.contentReader = contentReader;
        this.sourceRepository = sourceRepository;
        this.objectMapper = objectMapper;
    }

    /** 組裝匯出 ZIP；includeSources 時一併打包來源文件 archive 原檔。 */
    public byte[] exportPortablePackage(boolean includeSources) {
        WorkspaceResponse workspace = workspaceService.findActiveWithoutValidation()
                .orElseThrow(NoActiveWorkspaceException::new);
        List<StoredPublishedWiki> pages = repository.findAllPublished(workspace.id());

        Budget budget = new Budget(MAX_EXPORT_BYTES);
        Map<String, byte[]> entries = new TreeMap<>();
        List<Map<String, Object>> pageIndex = new ArrayList<>();
        Map<Long, SourceEntry> sources = new TreeMap<>();

        for (StoredPublishedWiki page : pages) {
            var content = contentReader.readCanonicalContent(page, budget.remainingAsInt());
            budget.consume(content.byteCount());
            String exportPath = exportPath(page);
            if (entries.putIfAbsent(exportPath,
                    content.markdown().getBytes(StandardCharsets.UTF_8)) != null) {
                throw new PublishedWikiValidationException(
                        "Published Wiki export path is not unique");
            }
            List<Long> sourceIds = parseSourceDocumentIds(content.markdown());
            List<Map<String, Object>> pageSources = new ArrayList<>();
            for (Long documentId : sourceIds) {
                sources.computeIfAbsent(documentId, id -> new SourceEntry(id));
                pageSources.add(Map.of("documentId", documentId));
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("knowledgeId", page.knowledgeId());
            row.put("title", page.title());
            row.put("type", page.pageType().name());
            row.put("path", exportPath);
            row.put("revision", page.revision());
            row.put("contentHash", page.contentHash());
            row.put("sources", pageSources);
            pageIndex.add(row);
        }

        resolveSources(workspace, sources, includeSources, entries, budget);

        List<Map<String, Object>> sourceIndex = new ArrayList<>();
        for (SourceEntry source : sources.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("documentId", source.documentId);
            row.put("fileName", source.fileName);
            row.put("status", source.status);
            row.put("included", source.exportPath != null);
            row.put("path", source.exportPath);
            sourceIndex.add(row);
        }

        Map<String, Object> index = new LinkedHashMap<>();
        index.put("format", "llm-wiki-km-portable-export-v1");
        index.put("pages", pageIndex);
        index.put("sources", sourceIndex);
        entries.put("knowledge-index.json", writeJson(index));
        entries.put("index.md", renderIndexMarkdown(pageIndex)
                .getBytes(StandardCharsets.UTF_8));

        return zip(entries);
    }

    private void resolveSources(WorkspaceResponse workspace,
                                Map<Long, SourceEntry> sources,
                                boolean includeSources,
                                Map<String, byte[]> entries,
                                Budget budget) {
        if (sources.isEmpty()) {
            return;
        }
        Map<Long, WikiExportSourceRepository.ExportSource> found = new TreeMap<>();
        for (var source : sourceRepository.findByIds(workspace.id(), sources.keySet())) {
            found.put(source.documentId(), source);
        }
        for (SourceEntry entry : sources.values()) {
            var document = found.get(entry.documentId);
            if (document == null) {
                // frontmatter 指向不存在／跨 workspace 文件：如實標示，不洩漏他區資訊。
                entry.status = "NOT_FOUND";
                continue;
            }
            entry.fileName = document.originalFileName() != null
                    && !document.originalFileName().isBlank()
                    ? document.originalFileName() : document.fileName();
            entry.status = document.status();
            if (!includeSources) {
                continue;
            }
            byte[] bytes = readArchivedSource(workspace, document, budget);
            if (bytes == null) {
                entry.status = "ARCHIVE_UNAVAILABLE";
                continue;
            }
            String exportPath = "sources/document-" + entry.documentId + "-"
                    + sanitizeFileName(entry.fileName);
            if (entries.putIfAbsent(exportPath, bytes) != null) {
                throw new PublishedWikiValidationException(
                        "Published Wiki export source path is not unique");
            }
            entry.exportPath = exportPath;
        }
    }

    /** 讀取並驗證 archive 原檔；尚未 archive 回 null，hash 不符／路徑逃逸 fail-closed。 */
    private byte[] readArchivedSource(WorkspaceResponse workspace,
                                      WikiExportSourceRepository.ExportSource document,
                                      Budget budget) {
        if (document.archivePath() == null || document.archivePath().isBlank()) {
            return null;
        }
        try {
            Path relative = Path.of(document.archivePath());
            if (relative.isAbsolute() || relative.normalize().startsWith("..")) {
                throw new PublishedWikiValidationException(
                        "Archived source path is not a safe relative path");
            }
            if (relative.startsWith("archive")) {
                relative = relative.subpath(1, relative.getNameCount());
            }
            Path root = Path.of(workspace.archivePath()).toRealPath();
            Path target = root.resolve(relative).normalize();
            if (!target.startsWith(root) || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                    || Files.isSymbolicLink(target)
                    || !target.toRealPath().startsWith(root)) {
                return null;
            }
            byte[] bytes;
            try (var stream = Files.newInputStream(target, LinkOption.NOFOLLOW_LINKS)) {
                bytes = stream.readNBytes(budget.remainingAsInt() + 1);
            }
            budget.consume(bytes.length);
            if (!WikiContentHash.sha256(bytes).equals(document.sha256())) {
                throw new PublishedWikiValidationException(
                        "Archived source hash differs from document authority");
            }
            return bytes;
        } catch (IOException exception) {
            throw new PublishedWikiUnavailableException(
                    "Archived source could not be read", exception);
        }
    }

    private static String exportPath(StoredPublishedWiki page) {
        String logical = page.markdownPath();
        // canonical logical path 形如 vault/<folder>/<stem>.md；匯出根即 vault 內容。
        if (!logical.startsWith("vault/") || logical.contains("..")
                || logical.contains("\\")) {
            throw new PublishedWikiValidationException(
                    "Published Wiki logical path is not exportable");
        }
        return logical.substring("vault/".length());
    }

    /** 從已驗證 canonical frontmatter 解析 sources 的 document id（有界、容忍缺席）。 */
    static List<Long> parseSourceDocumentIds(String markdown) {
        if (!markdown.startsWith("---\n")) {
            return List.of();
        }
        int end = markdown.indexOf("\n---\n", 4);
        if (end < 0) {
            return List.of();
        }
        String[] lines = markdown.substring(4, end).split("\n", -1);
        var ids = new TreeSet<Long>();
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].equals("sources:")) {
                continue;
            }
            while (i + 1 < lines.length && lines[i + 1].startsWith("  - ")) {
                String value = lines[++i].substring(4).strip()
                        .replaceAll("^\"|\"$", "");
                if (value.startsWith("document:")) {
                    try {
                        ids.add(Long.parseLong(value.substring("document:".length())));
                    } catch (NumberFormatException ignored) {
                        // 非受控格式不進對照表；canonical 驗證已保證 frontmatter 完整性。
                    }
                }
                if (ids.size() > MAX_SOURCES_PER_PAGE) {
                    throw new PublishedWikiValidationException(
                            "Published Wiki sources exceed export bound");
                }
            }
            break;
        }
        return List.copyOf(ids);
    }

    private static String sanitizeFileName(String fileName) {
        String sanitized = fileName == null ? "source" : fileName.strip()
                .replaceAll("[^\\p{L}\\p{N}._-]+", "-")
                .replaceAll("^-+|-+$", "")
                .replaceAll("^\\.+", "");
        return sanitized.isBlank() ? "source" : sanitized;
    }

    private String renderIndexMarkdown(List<Map<String, Object>> pageIndex) {
        StringBuilder markdown = new StringBuilder("# 知識庫匯出索引\n\n");
        markdown.append("本包為已發布 Wiki 的唯讀匯出；頁面對照表見 `knowledge-index.json`。\n");
        if (pageIndex.isEmpty()) {
            markdown.append("\n目前沒有已發布頁面。\n");
            return markdown.toString();
        }
        String currentFolder = null;
        for (Map<String, Object> row : pageIndex) {
            String path = (String) row.get("path");
            String folder = path.contains("/") ? path.substring(0, path.indexOf('/')) : "";
            if (!folder.equals(currentFolder)) {
                currentFolder = folder;
                markdown.append("\n## ").append(folder).append("\n\n");
            }
            String target = path.endsWith(".md")
                    ? path.substring(0, path.length() - ".md".length()) : path;
            String title = ((String) row.get("title"))
                    .replace("[", "").replace("]", "").replace("|", "／");
            markdown.append("- [[").append(target).append("|").append(title)
                    .append("]]\n");
        }
        return markdown.toString();
    }

    private byte[] writeJson(Map<String, Object> index) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsBytes(index);
        } catch (JsonProcessingException exception) {
            throw new PublishedWikiUnavailableException(
                    "Export index could not be rendered", exception);
        }
    }

    private static byte[] zip(Map<String, byte[]> entries) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry zipEntry = new ZipEntry(entry.getKey());
                zipEntry.setTime(ZIP_ENTRY_TIME);
                zip.putNextEntry(zipEntry);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        } catch (IOException exception) {
            throw new PublishedWikiUnavailableException(
                    "Export package could not be assembled", exception);
        }
        return buffer.toByteArray();
    }

    private static final class SourceEntry {
        private final long documentId;
        private String fileName;
        private String status = "UNKNOWN";
        private String exportPath;

        private SourceEntry(long documentId) {
            this.documentId = documentId;
        }
    }

    private static final class Budget {
        private long remaining;

        private Budget(long total) {
            this.remaining = total;
        }

        private int remainingAsInt() {
            if (remaining < 1) {
                throw new PublishedWikiValidationException(
                        "Published Wiki export exceeds size bound");
            }
            return (int) Math.min(remaining, Integer.MAX_VALUE - 1L);
        }

        private void consume(long bytes) {
            remaining -= bytes;
            if (remaining < 0) {
                throw new PublishedWikiValidationException(
                        "Published Wiki export exceeds size bound");
            }
        }
    }
}
