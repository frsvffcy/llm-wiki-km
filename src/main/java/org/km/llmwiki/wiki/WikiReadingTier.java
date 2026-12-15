package org.km.llmwiki.wiki;

/**
 * 三層按需閱讀層級（#745）：L0 大綱與首段、L1 section 切分、L2 全文。
 * 全部是 canonical 內容的確定性唯讀 projection，不持久化、不產生摘要真相。
 */
public enum WikiReadingTier {
    L0,
    L1,
    L2;

    /** 解析外部輸入；未知值 fail-closed，不靜默退回預設層級。 */
    public static WikiReadingTier parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return L0;
        }
        try {
            return valueOf(raw.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException("unknown tier: " + raw);
        }
    }
}
