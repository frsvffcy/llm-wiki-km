package org.km.llmwiki.wiki;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 單頁讀取的 wikilink 解析投影（#762）：Browser 閱讀檢視需要把內文
 * {@code [[目標]]}／{@code [[目標|標籤]]} 呈現為可導覽連結，但連結目標的
 * 解析權威在後端——與 Vault Lint 的 broken-link 檢查同一規則：以
 * {@link WikiTargetReference#normalizeTitle(String)} 正規化後，在同一 workspace
 * 的已發布頁中精確比對 {@code normalizedTitle}。恰好一頁命中才回傳其
 * {@code knowledgeId}；零命中（目標未發布）或多頁命中（重複標題歧義，
 * #753 DUPLICATE_TITLE）一律回傳 null，不猜測、不模糊比對，Browser 據此
 * 誠實呈現為不可導覽。alias 不是解析目標（與 lint 一致）。
 */
public record WikiLinkResolution(String targetTitle, String label, String knowledgeId) {

    /** 與 VaultLintService 相同的 wikilink 形狀，避免兩處解析漂移。 */
    private static final Pattern WIKILINK = Pattern.compile("\\[\\[([^\\]]+)\\]\\]");

    public WikiLinkResolution {
        if (targetTitle == null || targetTitle.isBlank()
                || label == null || label.isBlank()) {
            throw new IllegalArgumentException("wikilink targetTitle and label must not be blank");
        }
    }

    /**
     * 解析內文全部 wikilink（依出現順序、相同目標＋標籤去重）。
     * 目標文字無法正規化（空白等）時視為不可解析，不讓單一壞連結擋下整頁讀取。
     */
    public static List<WikiLinkResolution> resolveAll(String body,
                                                      List<StoredPublishedWiki> publishedPages) {
        Map<String, List<StoredPublishedWiki>> byNormalizedTitle = publishedPages.stream()
                .collect(Collectors.groupingBy(StoredPublishedWiki::normalizedTitle));
        Map<String, WikiLinkResolution> distinct = new LinkedHashMap<>();
        if (body == null || body.isEmpty()) {
            return List.of();
        }
        for (var match : WIKILINK.matcher(body).results().toList()) {
            String[] parts = match.group(1).split("\\|", 2);
            String targetTitle = parts[0].strip();
            String label = parts.length > 1 && !parts[1].strip().isEmpty()
                    ? parts[1].strip() : targetTitle;
            if (targetTitle.isEmpty()) {
                continue;
            }
            distinct.computeIfAbsent(targetTitle + "\0" + label,
                    key -> new WikiLinkResolution(targetTitle, label,
                            resolve(targetTitle, byNormalizedTitle)));
        }
        return List.copyOf(new ArrayList<>(distinct.values()));
    }

    private static String resolve(String targetTitle,
                                  Map<String, List<StoredPublishedWiki>> byNormalizedTitle) {
        String normalized;
        try {
            normalized = WikiTargetReference.normalizeTitle(targetTitle);
        } catch (RuntimeException invalid) {
            return null;
        }
        List<StoredPublishedWiki> matches = byNormalizedTitle.getOrDefault(normalized, List.of());
        return matches.size() == 1 ? matches.get(0).knowledgeId() : null;
    }
}
