package dev.antomanc.tameki.core.model.money

import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import org.junit.Test

class RateCoverageTest {
    private val today = LocalDate.of(2026, 12, 10)

    @Test
    fun pastDayWithNothingCachedNeedsItsMonth() {
        assertThat(RateCoverage.needsHistory(LocalDate.of(2026, 10, 4), today, null)).isTrue()
    }

    @Test
    fun pastDayCoveredOnlyByAnOlderMonthStillNeedsItsOwn() {
        // November was fetched, December never was: 3 December must not ride on 18 November.
        assertThat(
            RateCoverage.needsHistory(LocalDate.of(2026, 12, 3), today, LocalDate.of(2026, 11, 18)),
        ).isTrue()
    }

    @Test
    fun weekendUsesFridaysQuote() {
        // Sunday 4 October, Friday 2 October cached.
        assertThat(
            RateCoverage.needsHistory(LocalDate.of(2026, 10, 4), today, LocalDate.of(2026, 10, 2)),
        ).isFalse()
    }

    @Test
    fun easterMondayUsesThursdaysQuote() {
        // 2027: Good Friday 26 March, Easter Monday 29 March.
        assertThat(
            RateCoverage.needsHistory(LocalDate.of(2027, 3, 29), LocalDate.of(2027, 5, 1), LocalDate.of(2027, 3, 25)),
        ).isFalse()
    }

    @Test
    fun recentAndFutureDatesAreLeftToTheLatestRefresh() {
        assertThat(RateCoverage.needsHistory(today.minusDays(2), today, null)).isFalse()
        assertThat(RateCoverage.needsHistory(today.plusDays(20), today, null)).isFalse()
    }

    @Test
    fun latestIsStaleOnlyPastThePublicationGap() {
        assertThat(RateCoverage.latestIsStale(null, today)).isTrue()
        assertThat(RateCoverage.latestIsStale(today.minusDays(4), today)).isFalse()
        assertThat(RateCoverage.latestIsStale(today.minusDays(5), today)).isTrue()
    }
}
