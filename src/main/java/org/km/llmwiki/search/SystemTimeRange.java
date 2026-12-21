package org.km.llmwiki.search;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * Opt-in system-time range filter (#751). The bounds apply to system timestamps only:
 * a Wiki page's {@code published_at} (when the current revision was published) and a
 * source document's {@code created_at} (when it was ingested into this workspace).
 * They are never document-authored dates, and the filter never reorders results —
 * it only excludes candidates whose system timestamp falls outside the range.
 *
 * <p>{@code after} is inclusive, {@code before} is exclusive. Both bounds absent means
 * the filter is off and behavior is identical to the unfiltered contract.
 */
public record SystemTimeRange(Instant after, Instant before) {

    public SystemTimeRange {
        if (after != null && before != null && !after.isBefore(before)) {
            throw new IllegalArgumentException(
                    "publishedAfter must be before publishedBefore");
        }
    }

    public static SystemTimeRange none() {
        return new SystemTimeRange(null, null);
    }

    /** Parses the public {@code publishedAfter}/{@code publishedBefore} parameters. */
    public static SystemTimeRange parse(String publishedAfter, String publishedBefore) {
        return new SystemTimeRange(parseBound(publishedAfter, "publishedAfter"),
                parseBound(publishedBefore, "publishedBefore"));
    }

    private static Instant parseBound(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value.strip());
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException(
                    field + " must be an ISO-8601 UTC instant");
        }
    }

    public boolean isActive() {
        return after != null || before != null;
    }

    /**
     * Fail-closed membership test for one system timestamp. An inactive range accepts
     * everything; an active range rejects missing or unparseable timestamps rather
     * than guessing.
     */
    public boolean contains(String systemTimestamp) {
        if (!isActive()) {
            return true;
        }
        if (systemTimestamp == null || systemTimestamp.isBlank()) {
            return false;
        }
        final Instant instant;
        try {
            instant = Instant.parse(systemTimestamp.strip());
        } catch (DateTimeParseException invalid) {
            return false;
        }
        return (after == null || !instant.isBefore(after))
                && (before == null || instant.isBefore(before));
    }

    public String afterText() {
        return after == null ? null : after.toString();
    }

    public String beforeText() {
        return before == null ? null : before.toString();
    }
}
