package org.km.llmwiki.wiki;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.km.llmwiki.testsupport.IsolatedIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 唯讀匯出已發布 Wiki 為可攜 Markdown 包（#741）：匯出包含 canonical
 * Markdown、knowledgeId 對照表與索引，wikilink 目標存在，只輸出相對
 * 路徑；來源原檔可選打包且 hash 驗證，草稿與跨 workspace 頁面不入包。
 */
class WikiExportApiIntegrationTest extends IsolatedIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @TempDir
    Path tempDir;

    @Test
    void exportsPublishedPagesWithIndexMappingAndResolvableWikilinks() throws Exception {
        Workspace active = createWorkspace("active");
        long documentId = seedDocument(active, "paper.pdf", "archive/paper.pdf",
                "PDF-BYTES".getBytes(StandardCharsets.UTF_8));
        seedPublishedPage(active, "wiki-arch", "Transformer Architecture", "CONCEPT",
                "# Transformer Architecture\n\nSee [[Rescan How To]].", documentId);
        seedPublishedPage(active, "wiki-howto", "Rescan How To", "HOWTO",
                "# Rescan How To\n\nDrop files into inbox.", null);
        seedPublishedPage(active, "wiki-draft", "Unpublished Draft", "CONCEPT",
                "# Unpublished Draft\n\nNot exported.", null, "DRAFT");

        byte[] zip = mockMvc.perform(get("/api/v1/wiki/export"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/zip"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("llm-wiki-export.zip")))
                .andReturn().getResponse().getContentAsByteArray();

        Map<String, String> entries = unzipText(zip);
        assertThat(entries.keySet()).containsExactlyInAnyOrder(
                "concepts/transformer-architecture.md",
                "howtos/rescan-how-to.md",
                "index.md",
                "knowledge-index.json");
        assertThat(entries.get("concepts/transformer-architecture.md"))
                .contains("id: \"wiki-arch\"")
                .contains("- \"document:" + documentId + "\"")
                .contains("[[Rescan How To]]");
        // wikilink 目標頁面存在於匯出包內（Obsidian 可解析）。
        assertThat(entries).containsKey("howtos/rescan-how-to.md");
        assertThat(entries.get("index.md"))
                .contains("[[concepts/transformer-architecture|Transformer Architecture]]")
                .contains("[[howtos/rescan-how-to|Rescan How To]]")
                .doesNotContain("Unpublished Draft");

        JsonNode index = new ObjectMapper().readTree(entries.get("knowledge-index.json"));
        assertThat(index.get("format").asText()).isEqualTo("llm-wiki-km-portable-export-v1");
        assertThat(index.get("pages")).hasSize(2);
        JsonNode first = index.get("pages").get(0);
        assertThat(first.get("knowledgeId").asText()).isEqualTo("wiki-arch");
        assertThat(first.get("title").asText()).isEqualTo("Transformer Architecture");
        assertThat(first.get("path").asText())
                .isEqualTo("concepts/transformer-architecture.md");
        assertThat(first.get("sources").get(0).get("documentId").asLong())
                .isEqualTo(documentId);
        assertThat(index.get("sources")).hasSize(1);
        assertThat(index.get("sources").get(0).get("fileName").asText())
                .isEqualTo("paper.pdf");
        assertThat(index.get("sources").get(0).get("included").asBoolean()).isFalse();

        // AC-03：匯出內容不含本機絕對路徑。
        entries.values().forEach(content -> assertThat(content)
                .doesNotContain(tempDir.toString(), "/tmp/", "vault_path", "archive_path"));
    }

    @Test
    void includeSourcesPacksHashVerifiedArchiveOriginals() throws Exception {
        Workspace active = createWorkspace("active");
        long documentId = seedDocument(active, "paper.pdf", "archive/paper.pdf",
                "PDF-BYTES".getBytes(StandardCharsets.UTF_8));
        seedPublishedPage(active, "wiki-arch", "Transformer Architecture", "CONCEPT",
                "# Transformer Architecture\n\nBody.", documentId);

        byte[] zip = mockMvc.perform(get("/api/v1/wiki/export")
                        .param("includeSources", "true"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        Map<String, String> entries = unzipText(zip);
        String sourcePath = "sources/document-" + documentId + "-paper.pdf";
        assertThat(entries).containsEntry(sourcePath, "PDF-BYTES");
        JsonNode index = new ObjectMapper().readTree(entries.get("knowledge-index.json"));
        assertThat(index.get("sources").get(0).get("included").asBoolean()).isTrue();
        assertThat(index.get("sources").get(0).get("path").asText()).isEqualTo(sourcePath);
    }

    @Test
    void driftedArchiveOriginalFailsClosedWithTypedError() throws Exception {
        Workspace active = createWorkspace("active");
        long documentId = seedDocument(active, "paper.pdf", "archive/paper.pdf",
                "PDF-BYTES".getBytes(StandardCharsets.UTF_8));
        Files.writeString(active.root().resolve("archive/paper.pdf"), "TAMPERED");
        seedPublishedPage(active, "wiki-arch", "Transformer Architecture", "CONCEPT",
                "# Transformer Architecture\n\nBody.", documentId);

        mockMvc.perform(get("/api/v1/wiki/export").param("includeSources", "true"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("WIKI_PAGE_UNAVAILABLE"));
    }

    @Test
    void emptyWorkspaceExportsIndexOnlyPackage() throws Exception {
        createWorkspace("active");

        byte[] zip = mockMvc.perform(get("/api/v1/wiki/export"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        Map<String, String> entries = unzipText(zip);
        assertThat(entries.keySet()).containsExactlyInAnyOrder(
                "index.md", "knowledge-index.json");
        JsonNode index = new ObjectMapper().readTree(entries.get("knowledge-index.json"));
        assertThat(index.get("pages")).isEmpty();
        assertThat(index.get("sources")).isEmpty();
    }

    private Map<String, String> unzipText(byte[] zip) throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipInputStream stream = new ZipInputStream(new ByteArrayInputStream(zip),
                StandardCharsets.UTF_8)) {
            var entry = stream.getNextEntry();
            while (entry != null) {
                entries.put(entry.getName(),
                        new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                entry = stream.getNextEntry();
            }
        }
        return entries;
    }

    private record Workspace(long id, Path root) {
    }

    private Workspace createWorkspace(String name) throws Exception {
        Path root = tempDir.resolve(name);
        Files.createDirectories(root.resolve("vault/concepts"));
        Files.createDirectories(root.resolve("vault/howtos"));
        Files.createDirectories(root.resolve("inbox"));
        Files.createDirectories(root.resolve("archive"));
        Files.createDirectories(root.resolve("data"));
        long id = insert("""
                INSERT INTO workspace (name, root_path, inbox_path, archive_path, vault_path, data_path, status,
                    created_at, updated_at)
                VALUES (:name, :root, :inbox, :archive, :vault, :data, 'ACTIVE', :now, :now)
                """, "name", name, "root", root.toString(), "inbox", root.resolve("inbox").toString(),
                "archive", root.resolve("archive").toString(), "vault", root.resolve("vault").toString(),
                "data", root.resolve("data").toString(), "now", "2026-09-01T00:00:00Z");
        return new Workspace(id, root);
    }

    private long seedDocument(Workspace workspace, String fileName, String archivePath,
                              byte[] bytes) throws Exception {
        Files.write(workspace.root().resolve(archivePath), bytes);
        return insert("""
                INSERT INTO document (workspace_id, file_name, original_file_name, source_path,
                    archive_path, sha256, status, created_at, updated_at)
                VALUES (:workspace, :fileName, :fileName, :sourcePath, :archivePath, :sha256,
                    'ARCHIVED', :now, :now)
                """, "workspace", workspace.id(), "fileName", fileName,
                "sourcePath", "inbox/" + fileName, "archivePath", archivePath,
                "sha256", WikiContentHash.sha256(bytes), "now", "2026-09-01T00:00:00Z");
    }

    private void seedPublishedPage(Workspace workspace, String knowledgeId, String title,
                                   String pageType, String body, Long sourceDocumentId)
            throws Exception {
        seedPublishedPage(workspace, knowledgeId, title, pageType, body, sourceDocumentId,
                "PUBLISHED");
    }

    private void seedPublishedPage(Workspace workspace, String knowledgeId, String title,
                                   String pageType, String body, Long sourceDocumentId,
                                   String status) throws Exception {
        String stem = java.text.Normalizer.normalize(title.strip(), java.text.Normalizer.Form.NFC);
        stem = stem.toLowerCase(java.util.Locale.ROOT);
        stem = stem.replaceAll("\\s+", "-").replaceAll("[^\\p{L}\\p{N}\\-_]", "")
                .replaceAll("-{2,}", "-").replaceAll("^-+|-+$", "");
        String logicalPath = "vault/" + WikiPageType.valueOf(pageType).folderName()
                + "/" + stem + ".md";
        String sources = sourceDocumentId == null ? "sources: []\n"
                : "sources:\n  - \"document:" + sourceDocumentId + "\"\n";
        String markdown = """
                ---
                id: "%s"
                title: "%s"
                type: "%s"
                status: "%s"
                %s---

                %s""".formatted(knowledgeId, title, pageType, status, sources, body);
        Files.writeString(workspace.root().resolve(logicalPath), markdown);
        insert("""
                INSERT INTO knowledge_page (workspace_id, knowledge_id, title, normalized_title, type,
                    markdown_path, status, content_hash, revision, created_at, updated_at)
                VALUES (:workspace, :knowledgeId, :title, :normalizedTitle, :type, :path,
                    :status, :hash, 1, :now, :now)
                """, "workspace", workspace.id(), "knowledgeId", knowledgeId, "title", title,
                "normalizedTitle", WikiTargetReference.normalizeTitle(title), "type", pageType,
                "path", logicalPath, "status", status,
                "hash", WikiContentHash.sha256(markdown), "now", "2026-09-01T00:00:00Z");
    }

    private long insert(String sql, Object... parameters) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        var statement = db().sql(sql);
        for (int index = 0; index < parameters.length; index += 2) {
            statement = statement.param((String) parameters[index], parameters[index + 1]);
        }
        statement.update(keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("insert did not return a key");
        }
        return key.longValue();
    }
}
