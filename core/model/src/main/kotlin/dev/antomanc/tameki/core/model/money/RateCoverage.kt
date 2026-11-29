package dev.antomanc.tameki.core.model.money

import java.time.LocalDate

/**
 * When the ECB cache can answer for a date, and when it needs the month downloaded.
 *
 * The ECB publishes on TARGET working days only, so the newest quote on or before a date can be a
 * few days old (Thursday's rate covers Good Friday through Easter Monday). Anything older means
 * that stretch was never downloaded, even if some earlier quote exists.
 */
object RateCoverage {
    /** Longest gap between two ECB publications: Thursday to Easter Monday. */
    const val MAX_PUBLICATION_GAP_DAYS = 4L

    /**
     * True when [on] is a past date the cache does not cover. [newestQuoteOnOrBefore] is the newest
     * stored ECB quote dated on or before [on], for any currency. Recent and future dates are the
     * latest-rate refresh's job, not history's.
     */
    fun needsHistory(on: LocalDate, today: LocalDate, newestQuoteOnOrBefore: LocalDate?): Boolean {
        if (!on.isBefore(today.minusDays(MAX_PUBLICATION_GAP_DAYS))) return false
        return newestQuoteOnOrBefore == null ||
            newestQuoteOnOrBefore.isBefore(on.minusDays(MAX_PUBLICATION_GAP_DAYS))
    }

    /** True when the newest stored quote is older than any publication gap allows. */
    fun latestIsStale(newestQuote: LocalDate?, today: LocalDate): Boolean =
        newestQuote == null || newestQuote.isBefore(today.minusDays(MAX_PUBLICATION_GAP_DAYS))
}
