package org.km.llmwiki.eval.historical;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 歷史問題評估集 fixture 格式（#757）。
 *
 * <p>真實 fixture 指向私人 vault，只能放在 gitignore 保護的 local-only 路徑
 * （{@code historical-eval-local/}），永遠不入庫；入庫的只有虛構內容的 synthetic 範例。
 * 解析 fail-closed：未知欄位、重複題目 id、身分格式錯誤、insufficient 負例帶
 * required citation、可回答題目缺 required citation，一律拒絕，不做寬鬆猜測。
 */
record HistoricalEvalFixture(String version, List<EvalCase> cases) {

    /** 目前支援的 fixture 格式版本。 */
    static final String SUPPORTED_VERSION = "historical-eval-v1";

    HistoricalEvalFixture {
        if (!SUPPORTED_VERSION.equals(version)) {
            throw new IllegalArgumentException("不支援的 fixture 版本：" + version);
        }
        if (cases == null || cases.isEmpty()) {
            throw new IllegalArgumentException("fixture 至少要有一題");
        }
        cases = List.copyOf(cases);
        Set<String> ids = new HashSet<>();
        for (EvalCase evalCase : cases) {
            if (!ids.add(evalCase.id())) {
                throw new IllegalArgumentException("題目 id 重複：" + evalCase.id());
            }
        }
    }

    /**
     * 一題歷史問題。
     *
     * @param expectedInsufficient true 表示知識庫內應無足夠證據（out-of-corpus 負例）
     * @param requiredCitations 可回答題目必須被引用到的身分 label；負例必須為空
     */
    record EvalCase(String id, String question, boolean expectedInsufficient,
                    List<RequiredCitation> requiredCitations) {

        EvalCase {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("題目 id 不可空白");
            }
            if (question == null || question.isBlank()) {
                throw new IllegalArgumentException("題目文字不可空白：" + id);
            }
            requiredCitations = requiredCitations == null
                    ? List.of() : List.copyOf(requiredCitations);
            if (expectedInsufficient && !requiredCitations.isEmpty()) {
                throw new IllegalArgumentException(
                        "insufficient 負例不得帶 required citation：" + id);
            }
            if (!expectedInsufficient && requiredCitations.isEmpty()) {
                throw new IllegalArgumentException(
                        "可回答題目至少要一個 required citation label：" + id);
            }
            Set<String> identities = new HashSet<>();
            for (RequiredCitation citation : requiredCitations) {
                if (!identities.add(citation.identity())) {
                    throw new IllegalArgumentException(
                            "required citation 身分重複：" + id + " / " + citation.identity());
                }
            }
        }
    }

    /**
     * 預期引用 label。{@code identity} 為引用身分（{@code WIKI:<knowledgeId>} 或
     * {@code SOURCE_CHUNK:<id>}）；{@code pinnedRevision} 為策展當下的 Wiki revision，
     * 供 label 腐爛偵測（頁面前進後人工修訂），SOURCE_CHUNK 可為 null。
     */
    record RequiredCitation(String identity, Integer pinnedRevision) {

        RequiredCitation {
            if (identity == null
                    || !(identity.startsWith("WIKI:") && identity.length() > 5
                    || identity.startsWith("SOURCE_CHUNK:") && identity.length() > 13)) {
                throw new IllegalArgumentException("引用身分格式錯誤：" + identity);
            }
            if (pinnedRevision != null && pinnedRevision < 1) {
                throw new IllegalArgumentException("pinnedRevision 必須為正整數：" + identity);
            }
        }
    }

    static HistoricalEvalFixture load(Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            return parse(input);
        }
    }

    static HistoricalEvalFixture parse(InputStream input) throws IOException {
        ObjectMapper mapper = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
        try {
            return mapper.readValue(input, HistoricalEvalFixture.class);
        } catch (com.fasterxml.jackson.databind.exc.ValueInstantiationException failure) {
            // 驗證失敗以 IllegalArgumentException 呈現，不洩漏 Jackson 包裝型別。
            throw new IllegalArgumentException(
                    "fixture 驗證失敗：" + failure.getCause().getMessage(), failure);
        }
    }
}
