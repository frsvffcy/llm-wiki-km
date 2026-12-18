package org.km.llmwiki.wiki;

import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

import static org.km.llmwiki.persistence.jooq.generated.Tables.KNOWLEDGE_GAP;

/**
 * 知識缺口標記的持久化（#749）。workspace-scoped；同一正規化問題 hash
 * 只保留一列，重複標記累計次數並更新 last_seen_at，同時清除先前 dismiss
 * （使用者再次標記代表缺口重新浮現）。不存答案與完整對話。
 */
@Repository
public class KnowledgeGapRepository {

    private final DSLContext dsl;

    public KnowledgeGapRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public record StoredKnowledgeGap(
            long id,
            String questionText,
            String outcome,
            int markCount,
            int lastRetrievedEvidenceCount,
            String firstSeenAt,
            String lastSeenAt,
            String dismissedAt) {
    }

    /** 顯式標記一次：新建或累計既有聚合列，回傳更新後的列。 */
    public StoredKnowledgeGap recordMark(long workspaceId, String questionHash,
                                         String questionText, String outcome,
                                         int retrievedEvidenceCount, String now) {
        dsl.insertInto(KNOWLEDGE_GAP)
                .set(KNOWLEDGE_GAP.WORKSPACE_ID, (int) workspaceId)
                .set(KNOWLEDGE_GAP.QUESTION_HASH, questionHash)
                .set(KNOWLEDGE_GAP.QUESTION_TEXT, questionText)
                .set(KNOWLEDGE_GAP.OUTCOME, outcome)
                .set(KNOWLEDGE_GAP.MARK_COUNT, 1)
                .set(KNOWLEDGE_GAP.LAST_RETRIEVED_EVIDENCE_COUNT, retrievedEvidenceCount)
                .set(KNOWLEDGE_GAP.FIRST_SEEN_AT, now)
                .set(KNOWLEDGE_GAP.LAST_SEEN_AT, now)
                .onConflict(KNOWLEDGE_GAP.WORKSPACE_ID, KNOWLEDGE_GAP.QUESTION_HASH)
                .doUpdate()
                .set(KNOWLEDGE_GAP.QUESTION_TEXT, questionText)
                .set(KNOWLEDGE_GAP.OUTCOME, outcome)
                .set(KNOWLEDGE_GAP.MARK_COUNT, KNOWLEDGE_GAP.MARK_COUNT.plus(1))
                .set(KNOWLEDGE_GAP.LAST_RETRIEVED_EVIDENCE_COUNT, retrievedEvidenceCount)
                .set(KNOWLEDGE_GAP.LAST_SEEN_AT, now)
                .setNull(KNOWLEDGE_GAP.DISMISSED_AT)
                .execute();
        return findByHash(workspaceId, questionHash).orElseThrow(
                () -> new IllegalStateException("knowledge gap row must exist after mark"));
    }

    public Optional<StoredKnowledgeGap> findByHash(long workspaceId, String questionHash) {
        return dsl.selectFrom(KNOWLEDGE_GAP)
                .where(KNOWLEDGE_GAP.WORKSPACE_ID.eq((int) workspaceId))
                .and(KNOWLEDGE_GAP.QUESTION_HASH.eq(questionHash))
                .fetchOptional(KnowledgeGapRepository::toStored);
    }

    /** pull-based 清單：未 dismiss 且 last_seen_at 未逾期的項目。 */
    public List<StoredKnowledgeGap> listVisible(long workspaceId, String visibleSince) {
        return dsl.selectFrom(KNOWLEDGE_GAP)
                .where(KNOWLEDGE_GAP.WORKSPACE_ID.eq((int) workspaceId))
                .and(KNOWLEDGE_GAP.DISMISSED_AT.isNull())
                .and(KNOWLEDGE_GAP.LAST_SEEN_AT.ge(visibleSince))
                .orderBy(KNOWLEDGE_GAP.MARK_COUNT.desc(), KNOWLEDGE_GAP.LAST_SEEN_AT.desc(),
                        KNOWLEDGE_GAP.ID.asc())
                .fetch(KnowledgeGapRepository::toStored);
    }

    /** 人工忽略；只影響目前 workspace 的列，回傳是否命中。 */
    public boolean dismiss(long workspaceId, long id, String now) {
        return dsl.update(KNOWLEDGE_GAP)
                .set(KNOWLEDGE_GAP.DISMISSED_AT, now)
                .where(KNOWLEDGE_GAP.WORKSPACE_ID.eq((int) workspaceId))
                .and(KNOWLEDGE_GAP.ID.eq((int) id))
                .execute() > 0;
    }

    private static StoredKnowledgeGap toStored(
            org.km.llmwiki.persistence.jooq.generated.tables.records.KnowledgeGapRecord record) {
        return new StoredKnowledgeGap(
                record.getId().longValue(),
                record.getQuestionText(),
                record.getOutcome(),
                record.getMarkCount(),
                record.getLastRetrievedEvidenceCount(),
                record.getFirstSeenAt(),
                record.getLastSeenAt(),
                record.getDismissedAt());
    }
}
