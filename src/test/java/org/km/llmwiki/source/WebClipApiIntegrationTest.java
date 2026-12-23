package org.km.llmwiki.source;

import org.junit.jupiter.api.Test;
import org.km.llmwiki.testsupport.IsolatedIntegrationTest;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * #764 網頁剪藏 API：擷取器以 mock 注入（SSRF 驗證由
 * {@link WebClipFetcherTest} 鎖定），此處證明剪藏進 inbox、
 * 來源 URL provenance、可搜尋，以及 typed 失敗不留空殼文件。
 */
class WebClipApiIntegrationTest extends IsolatedIntegrationTest {

    private static final String HTML = """
            <!doctype html><html><head><title>剪藏範例</title></head>
            <body><h1>剪藏範例</h1><p>這是剪藏內容，關鍵字 clipsearchtoken。</p></body></html>
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private WebClipFetcher webClipFetcher;

    private Path createWorkspace() throws Exception {
        Path root = Path.of("target/test-data/web-clip-" + java.util.UUID.randomUUID()).toAbsolutePath();
        mockMvc.perform(post("/api/v1/workspaces")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"name": "Web Clip Test", "rootPath": "%s"}
                                """.formatted(root)))
                .andExpect(status().isCreated());
        return root;
    }

    @Test
    void clipStoresHtmlWithSourceUrlAndBecomesSearchable() throws Exception {
        Path root = createWorkspace();
        Mockito.when(webClipFetcher.fetch("https://example.com/article"))
                .thenReturn(new WebClipFetcher.FetchedPage(
                        URI.create("https://example.com/article"),
                        HTML.getBytes(StandardCharsets.UTF_8), "text/html"));

        String response = mockMvc.perform(post("/api/v1/inbox/clips")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"url":"https://example.com/article","autoProcess":true}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.fileName").value("example.com-article.html"))
                .andExpect(jsonPath("$.data.sourceUrl").value("https://example.com/article"))
                .andExpect(jsonPath("$.data.duplicate").value(false))
                .andReturn().getResponse().getContentAsString();
        long documentId = Long.parseLong(response.replaceAll(".*\"documentId\":(\\d+).*", "$1"));

        assertThat(root.resolve("inbox").resolve("example.com-article.html"))
                .content().contains("clipsearchtoken");
        assertThat(db().sql("SELECT source_url FROM document WHERE id = :id")
                .param("id", documentId).query(String.class).single())
                .isEqualTo("https://example.com/article");

        awaitIngestProcessingTasks();

        mockMvc.perform(get("/api/v1/inbox"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].documentId").value(documentId))
                .andExpect(jsonPath("$.data[0].sourceUrl").value("https://example.com/article"))
                .andExpect(jsonPath("$.data[0].usability.status").value("READY_TO_USE"));
        mockMvc.perform(get("/api/v1/search").param("query", "clipsearchtoken"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isNotEmpty());
    }

    @Test
    void typedFailureLeavesNoDocumentOrFile() throws Exception {
        Path root = createWorkspace();
        Mockito.when(webClipFetcher.fetch("http://127.0.0.1/admin"))
                .thenThrow(WebClipException.blockedTarget());
        Mockito.when(webClipFetcher.fetch("https://example.com/missing"))
                .thenThrow(WebClipException.httpError());

        mockMvc.perform(post("/api/v1/inbox/clips")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"url":"http://127.0.0.1/admin","autoProcess":true}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("WEB_CLIP_BLOCKED_TARGET"));
        mockMvc.perform(post("/api/v1/inbox/clips")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"url":"https://example.com/missing","autoProcess":true}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("WEB_CLIP_HTTP_ERROR"));

        assertThat(db().sql("SELECT COUNT(*) FROM document").query(Long.class).single())
                .isZero();
        try (var files = Files.list(root.resolve("inbox"))) {
            assertThat(files.toList()).isEmpty();
        }
    }
}
