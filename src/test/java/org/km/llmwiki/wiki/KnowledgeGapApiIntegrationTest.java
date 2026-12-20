package org.km.llmwiki.wiki;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.km.llmwiki.testsupport.IsolatedIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 知識缺口顯式標記與 pull-based 清單（#749）：只有 INSUFFICIENT_EVIDENCE
 * 可標記（provider 類 FAILED 不進清單），同問題 hash 聚合計數，dismiss 與
 * 到期淡出控制清單噪音，不自動建 Proposal。
 */
class KnowledgeGapApiIntegrationTest extends IsolatedIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @TempDir
    Path tempDir;

    @Test
    void explicitMarkEntersListAndRepeatedMarksAggregateByHash() throws Exception {
        createWorkspace("active");

        mockMvc.perform(post("/api/v1/ask/knowledge-gaps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"公司差旅上限是多少","outcome":"INSUFFICIENT_EVIDENCE",
                                 "retrievedEvidenceCount":0}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.question").value("公司差旅上限是多少"))
                .andExpect(jsonPath("$.data.markCount").value(1))
                .andExpect(jsonPath("$.data.repeated").value(false));

        // 正規化後同 hash（空白／大小寫差異）只累計，不產生重複列。
        mockMvc.perform(post("/api/v1/ask/knowledge-gaps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":" 公司差旅上限是多少 ","outcome":"INSUFFICIENT_EVIDENCE",
                                 "retrievedEvidenceCount":2}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.markCount").value(2));
        mockMvc.perform(post("/api/v1/ask/knowledge-gaps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"公司差旅上限是多少","outcome":"INSUFFICIENT_EVIDENCE",
                                 "retrievedEvidenceCount":1}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.markCount").value(3))
                .andExpect(jsonPath("$.data.repeated").value(true))
                .andExpect(jsonPath("$.data.lastRetrievedEvidenceCount").value(1));

        mockMvc.perform(get("/api/v1/ask/knowledge-gaps"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].markCount").value(3))
                .andExpect(jsonPath("$.data.items[0].repeated").value(true));

        // 不存答案、不自動建 Proposal。
        assertThat(db().sql("SELECT COUNT(*) FROM knowledge_proposal")
                .query(Integer.class).single()).isZero();
        assertThat(db().sql("SELECT question_text FROM knowledge_gap")
                .query(String.class).single()).isEqualTo("公司差旅上限是多少");
    }

    @Test
    void providerFailureAndAnsweredOutcomesAreRejectedAndNotPersisted() throws Exception {
        createWorkspace("active");

        for (String outcome : new String[] {"FAILED", "ANSWERED"}) {
            mockMvc.perform(post("/api/v1/ask/knowledge-gaps")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"question":"某個問題","outcome":"%s",
                                     "retrievedEvidenceCount":0}
                                    """.formatted(outcome)))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.error.code").value("KNOWLEDGE_GAP_NOT_ELIGIBLE"));
        }

        mockMvc.perform(get("/api/v1/ask/knowledge-gaps"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(0));
        assertThat(db().sql("SELECT COUNT(*) FROM knowledge_gap")
                .query(Integer.class).single()).isZero();
    }

    @Test
    void dismissHidesItemAndRemarkResurfacesIt() throws Exception {
        createWorkspace("active");
        String created = mockMvc.perform(post("/api/v1/ask/knowledge-gaps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"年假天數如何計算","outcome":"INSUFFICIENT_EVIDENCE",
                                 "retrievedEvidenceCount":0}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(created).path("data").path("id").asLong();

        mockMvc.perform(post("/api/v1/ask/knowledge-gaps/" + id + "/dismiss"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/ask/knowledge-gaps"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(0));

        // 再次顯式標記代表缺口重新浮現，dismiss 清除、次數累計。
        mockMvc.perform(post("/api/v1/ask/knowledge-gaps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"年假天數如何計算","outcome":"INSUFFICIENT_EVIDENCE",
                                 "retrievedEvidenceCount":0}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.markCount").value(2));
        mockMvc.perform(get("/api/v1/ask/knowledge-gaps"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1));

        mockMvc.perform(post("/api/v1/ask/knowledge-gaps/999999/dismiss"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("KNOWLEDGE_GAP_NOT_FOUND"));
    }

    @Test
    void staleItemsFadeOutOfListWithoutDeletion() throws Exception {
        long workspaceId = createWorkspace("active");
        String stale = DateTimeFormatter.ISO_INSTANT.format(
                Instant.now().minus(91, ChronoUnit.DAYS));
        db().sql("""
                        INSERT INTO knowledge_gap
                            (workspace_id, question_hash, question_text, outcome, mark_count,
                             last_retrieved_evidence_count, first_seen_at, last_seen_at)
                        VALUES (:ws, 'stale-hash', '很久以前的缺口', 'INSUFFICIENT_EVIDENCE', 5, 0,
                                :stale, :stale)
                        """)
                .param("ws", workspaceId)
                .param("stale", stale)
                .update();

        mockMvc.perform(get("/api/v1/ask/knowledge-gaps"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(0));
        // 淡出不刪除資料。
        assertThat(db().sql("SELECT COUNT(*) FROM knowledge_gap")
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void gapsAreWorkspaceScoped() throws Exception {
        createWorkspace("active");
        mockMvc.perform(post("/api/v1/ask/knowledge-gaps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"只屬於目前工作區","outcome":"INSUFFICIENT_EVIDENCE",
                                 "retrievedEvidenceCount":0}
                                """))
                .andExpect(status().isCreated());

        // 另一 workspace 的列不可見、也不可 dismiss。
        long otherId = createWorkspaceRowOnly("other");
        db().sql("""
                        INSERT INTO knowledge_gap
                            (workspace_id, question_hash, question_text, outcome, mark_count,
                             last_retrieved_evidence_count, first_seen_at, last_seen_at)
                        VALUES (:ws, 'foreign-hash', '其他工作區缺口', 'INSUFFICIENT_EVIDENCE', 1, 0,
                                :now, :now)
                        """)
                .param("ws", otherId)
                .param("now", DateTimeFormatter.ISO_INSTANT.format(Instant.now()))
                .update();
        long foreignGapId = db().sql(
                        "SELECT id FROM knowledge_gap WHERE question_hash = 'foreign-hash'")
                .query(Long.class).single();

        mockMvc.perform(get("/api/v1/ask/knowledge-gaps"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].question").value("只屬於目前工作區"));
        mockMvc.perform(post("/api/v1/ask/knowledge-gaps/" + foreignGapId + "/dismiss"))
                .andExpect(status().isNotFound());
    }

    private long createWorkspace(String name) throws Exception {
        Path root = tempDir.resolve(name);
        Files.createDirectories(root.resolve("vault"));
        Files.createDirectories(root.resolve("inbox"));
        Files.createDirectories(root.resolve("archive"));
        Files.createDirectories(root.resolve("data"));
        return insertWorkspace(name, root);
    }

    private long createWorkspaceRowOnly(String name) throws Exception {
        Path root = tempDir.resolve(name);
        Files.createDirectories(root);
        return insertWorkspace(name, root);
    }

    private long insertWorkspace(String name, Path root) {
        String now = DateTimeFormatter.ISO_INSTANT.format(Instant.now());
        db().sql("""
                        INSERT INTO workspace (name, root_path, inbox_path, archive_path, vault_path,
                            data_path, status, created_at, updated_at)
                        VALUES (:name, :root, :inbox, :archive, :vault, :data, 'ARCHIVED', :now, :now)
                        """)
                .param("name", name)
                .param("root", root.toString())
                .param("inbox", root.resolve("inbox").toString())
                .param("archive", root.resolve("archive").toString())
                .param("vault", root.resolve("vault").toString())
                .param("data", root.resolve("data").toString())
                .param("now", now)
                .update();
        long id = db().sql("SELECT id FROM workspace WHERE name = :name")
                .param("name", name).query(Long.class).single();
        if (name.equals("active")) {
            db().sql("UPDATE workspace SET status = 'ACTIVE' WHERE id = :id")
                    .param("id", id).update();
        }
        return id;
    }
}
