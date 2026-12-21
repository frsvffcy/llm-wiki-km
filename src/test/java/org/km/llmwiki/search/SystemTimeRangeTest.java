package org.km.llmwiki.search;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
class SystemTimeRangeTest {

    @Test
    void inactiveRangeAcceptsEverything() {
        SystemTimeRange range = SystemTimeRange.parse(null, "  ");
        assertThat(range.isActive()).isFalse();
        assertThat(range.contains(null)).isTrue();
        assertThat(range.contains("not-a-date")).isTrue();
    }

    @Test
    void afterInclusiveBeforeExclusiveAndFailClosed() {
        SystemTimeRange range = SystemTimeRange.parse(
                "2026-09-01T00:00:00Z", "2026-10-01T00:00:00Z");
        assertThat(range.contains("2026-09-01T00:00:00Z")).isTrue();
        assertThat(range.contains("2026-09-15T12:00:00Z")).isTrue();
        assertThat(range.contains("2026-10-01T00:00:00Z")).isFalse();
        assertThat(range.contains("2026-08-31T23:59:59Z")).isFalse();
        assertThat(range.contains(null)).isFalse();
        assertThat(range.contains("not-a-date")).isFalse();
    }

    @Test
    void rejectsMalformedAndInvertedBounds() {
        assertThatThrownBy(() -> SystemTimeRange.parse("2026-09-01", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("publishedAfter");
        assertThatThrownBy(() -> SystemTimeRange.parse(
                "2026-10-01T00:00:00Z", "2026-09-01T00:00:00Z"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("publishedAfter must be before publishedBefore");
    }
}
