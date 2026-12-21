package org.km.llmwiki.wiki;

import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.List;

import static org.km.llmwiki.persistence.jooq.generated.Tables.KNOWLEDGE_PAGE;
import static org.km.llmwiki.persistence.jooq.generated.Tables.KNOWLEDGE_PROPOSAL;

/** jOOQ-only read boundary for Published Wiki metadata used by rebuildable projections. */
@Repository
public class PublishedWikiRepository {

    private final DSLContext dsl;

    public PublishedWikiRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public Optional<StoredPublishedWiki> findPublishedById(long workspaceId, long knowledgePageId) {
        return dsl.selectFrom(KNOWLEDGE_PAGE)
                .where(KNOWLEDGE_PAGE.ID.eq(Math.toIntExact(knowledgePageId)))
                .and(KNOWLEDGE_PAGE.WORKSPACE_ID.eq(Math.toIntExact(workspaceId)))
                .and(KNOWLEDGE_PAGE.STATUS.eq(PageStatus.PUBLISHED.name()))
                .fetchOptional(this::map);
    }

    public Optional<StoredPublishedWiki> findPublishedByKnowledgeId(long workspaceId, String knowledgeId) {
        return dsl.selectFrom(KNOWLEDGE_PAGE)
                .where(KNOWLEDGE_PAGE.WORKSPACE_ID.eq(Math.toIntExact(workspaceId)))
                .and(KNOWLEDGE_PAGE.KNOWLEDGE_ID.eq(knowledgeId))
                .and(KNOWLEDGE_PAGE.STATUS.eq(PageStatus.PUBLISHED.name()))
                .fetchOptional(this::map);
    }

    public Optional<StoredPublishedWiki> findPublishedByMarkdownPath(long workspaceId, String markdownPath) {
        return dsl.selectFrom(KNOWLEDGE_PAGE)
                .where(KNOWLEDGE_PAGE.WORKSPACE_ID.eq(Math.toIntExact(workspaceId)))
                .and(KNOWLEDGE_PAGE.MARKDOWN_PATH.eq(markdownPath))
                .and(KNOWLEDGE_PAGE.STATUS.eq(PageStatus.PUBLISHED.name()))
                .fetchOptional(this::map);
    }

    /**
     * #747: 常駐問題 lineage——頁面目前版本的來源 proposal 若為 ASK ingress，
     * 回傳其原始問題供一鍵重問預填；非 ASK 來源或無 lineage 回 empty。
     * workspace-scoped，跨 workspace 不洩漏。
     */
    public Optional<String> findStandingQuestion(long workspaceId, String knowledgeId) {
        return dsl.select(KNOWLEDGE_PROPOSAL.ASK_QUESTION)
                .from(KNOWLEDGE_PAGE)
                .join(KNOWLEDGE_PROPOSAL)
                .on(KNOWLEDGE_PROPOSAL.ID.eq(KNOWLEDGE_PAGE.PROPOSAL_ID))
                .where(KNOWLEDGE_PAGE.WORKSPACE_ID.eq(Math.toIntExact(workspaceId)))
                .and(KNOWLEDGE_PAGE.KNOWLEDGE_ID.eq(knowledgeId))
                .and(KNOWLEDGE_PAGE.STATUS.eq(PageStatus.PUBLISHED.name()))
                .and(KNOWLEDGE_PROPOSAL.WORKSPACE_ID.eq(Math.toIntExact(workspaceId)))
                .and(KNOWLEDGE_PROPOSAL.SOURCE_KIND.eq("ASK"))
                .fetchOptional(KNOWLEDGE_PROPOSAL.ASK_QUESTION)
                .filter(question -> question != null && !question.isBlank());
    }

    public List<StoredPublishedWiki> findAllPublished(long workspaceId) {
        return dsl.selectFrom(KNOWLEDGE_PAGE)
                .where(KNOWLEDGE_PAGE.WORKSPACE_ID.eq(Math.toIntExact(workspaceId)))
                .and(KNOWLEDGE_PAGE.STATUS.eq(PageStatus.PUBLISHED.name()))
                .orderBy(KNOWLEDGE_PAGE.KNOWLEDGE_ID.asc())
                .fetch(this::map);
    }

    private StoredPublishedWiki map(org.km.llmwiki.persistence.jooq.generated.tables.records.KnowledgePageRecord record) {
        return new StoredPublishedWiki(record.getId().longValue(), record.getWorkspaceId().longValue(),
                record.getKnowledgeId(), record.getTitle(), record.getNormalizedTitle(),
                WikiPageType.valueOf(record.getType()), record.getMarkdownPath(),
                PageStatus.valueOf(record.getStatus()), record.getContentHash(), record.getRevision(),
                record.getCreatedAt(), record.getUpdatedAt(), record.getPublishedAt());
    }
}
