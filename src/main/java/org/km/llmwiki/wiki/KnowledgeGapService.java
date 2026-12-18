package org.km.llmwiki.wiki;

import org.km.llmwiki.ai.ask.AskStatus;
import org.km.llmwiki.wiki.KnowledgeGapRepository.StoredKnowledgeGap;
import org.km.llmwiki.workspace.NoActiveWorkspaceException;
import org.km.llmwiki.workspace.WorkspaceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * 知識缺口顯式標記與 pull-based 清單（#749，#735 第 6 點）。
 *
 * <p>治理邊界：Ask 本身維持唯讀、不做被動 telemetry——只有使用者在
 * INSUFFICIENT_EVIDENCE 結果按下「標記為知識缺口」才寫入（人觸發，
 * 比照 Ask→Proposal 模式）。provider 類 FAILED 與 ANSWERED typed 拒絕，
 * 不進清單。聚合以正規化問題 hash 計數（outcome、retrieved 數、
 * first/last seen），不存答案與完整對話；問題文字僅因顯式標記保存，
 * 供清單可讀呈現。處置由人決定，不自動建 Proposal。
 *
 * <p>門檻語意依評估結論：1 次顯式標記即進清單；累計達
 * {@link #REPEATED_THRESHOLD} 次標示為重複出現（優先處置訊號）。
 * 到期淡出：{@link #FADE_AFTER} 未再被標記的項目不再顯示（不刪除，
 * 再次標記即重新浮現）；dismiss 為人工忽略，再次標記同樣重新浮現。
 */
@Service
public class KnowledgeGapService {

    static final int REPEATED_THRESHOLD = 3;
    static final Duration FADE_AFTER = Duration.ofDays(90);
    private static final int MAX_QUESTION = 4_000;
    private static final int MAX_RETRIEVED = 10_000;

    private final WorkspaceService workspaceService;
    private final KnowledgeGapRepository repository;

    public KnowledgeGapService(WorkspaceService workspaceService,
                               KnowledgeGapRepository repository) {
        this.workspaceService = workspaceService;
        this.repository = repository;
    }

    public record MarkKnowledgeGapRequest(String question, String outcome,
                                          Integer retrievedEvidenceCount) {
    }

    public record KnowledgeGapItem(
            long id,
            String question,
            String outcome,
            int markCount,
            boolean repeated,
            int lastRetrievedEvidenceCount,
            String firstSeenAt,
            String lastSeenAt) {

        static KnowledgeGapItem from(StoredKnowledgeGap stored) {
            return new KnowledgeGapItem(
                    stored.id(),
                    stored.questionText(),
                    stored.outcome(),
                    stored.markCount(),
                    stored.markCount() >= REPEATED_THRESHOLD,
                    stored.lastRetrievedEvidenceCount(),
                    stored.firstSeenAt(),
                    stored.lastSeenAt());
        }
    }

    public record KnowledgeGapList(long workspaceId, List<KnowledgeGapItem> items) {
    }

    @Transactional
    public KnowledgeGapItem mark(MarkKnowledgeGapRequest request) {
        if (request == null || request.question() == null
                || request.question().isBlank()
                || request.question().length() > MAX_QUESTION
                || request.question().indexOf('\n') >= 0) {
            throw new IllegalArgumentException(
                    "question must be a single line of 1.." + MAX_QUESTION + " characters");
        }
        if (!AskStatus.INSUFFICIENT_EVIDENCE.name().equals(request.outcome())) {
            throw new KnowledgeGapNotEligibleException(String.valueOf(request.outcome()));
        }
        int retrieved = request.retrievedEvidenceCount() == null
                ? 0 : request.retrievedEvidenceCount();
        if (retrieved < 0 || retrieved > MAX_RETRIEVED) {
            throw new IllegalArgumentException(
                    "retrievedEvidenceCount must be between 0 and " + MAX_RETRIEVED);
        }
        long workspaceId = activeWorkspaceId();
        String question = request.question().strip();
        StoredKnowledgeGap stored = repository.recordMark(
                workspaceId, questionHash(question), question,
                AskStatus.INSUFFICIENT_EVIDENCE.name(), retrieved, now());
        return KnowledgeGapItem.from(stored);
    }

    @Transactional(readOnly = true)
    public KnowledgeGapList list() {
        long workspaceId = activeWorkspaceId();
        String visibleSince = DateTimeFormatter.ISO_INSTANT.format(
                Instant.now().minus(FADE_AFTER));
        List<KnowledgeGapItem> items = repository.listVisible(workspaceId, visibleSince)
                .stream().map(KnowledgeGapItem::from).toList();
        return new KnowledgeGapList(workspaceId, items);
    }

    @Transactional
    public void dismiss(long id) {
        long workspaceId = activeWorkspaceId();
        if (!repository.dismiss(workspaceId, id, now())) {
            throw new KnowledgeGapNotFoundException(id);
        }
    }

    /** 正規化（trim、空白摺疊、大小寫摺疊）後 SHA-256，作為聚合鍵。 */
    static String questionHash(String question) {
        String normalized = question.strip()
                .replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalized.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
    }

    private long activeWorkspaceId() {
        return workspaceService.findActiveWithoutValidation()
                .orElseThrow(NoActiveWorkspaceException::new)
                .id();
    }

    private String now() {
        return DateTimeFormatter.ISO_INSTANT.format(Instant.now());
    }
}
