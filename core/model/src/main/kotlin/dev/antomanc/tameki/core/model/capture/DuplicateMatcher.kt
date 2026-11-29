package dev.antomanc.tameki.core.model.capture

import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.text.Normalizer
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

/**
 * The movement an inbox item is about to book, after the accepting path resolved its account and
 * time. Matching runs on this, not on the raw draft, because each path resolves the account.
 */
data class PendingBooking(
    val kind: TransactionKind,
    val amount: Money,
    val accountId: Long,
    val merchant: String?,
    val occurredAt: LocalDateTime,
)

/**
 * Finds the recorded movement an inbox item most likely repeats. Only strong evidence counts:
 * same account, kind and amount (currency included), a compatible merchant and a time within
 * [WINDOW]. Anything weaker returns null, so the user is never asked without a reason.
 */
object DuplicateMatcher {
    /**
     * How far apart the two times may be, either way. A manual entry stores the day the user
     * picked with the time they typed it, so its clock time says little: an expense typed in the
     * evening for a lunch, or the next morning for last night's dinner, must still match. Card
     * notifications also arrive late (a pre-authorisation posted the next working day). 48 hours
     * covers "yesterday's entry, today's notification" while a weekly purchase at the same shop
     * (the usual false positive) stays out of reach.
     */
    val WINDOW: Duration = Duration.ofHours(48)

    /**
     * The recorded movement [booking] most likely repeats, or null. [linked] holds the ids of
     * movements already tied to an inbox item (booked from one, or confirmed as its duplicate):
     * they are never offered again.
     */
    fun find(
        booking: PendingBooking,
        recorded: List<Transaction>,
        linked: Set<Long>,
        window: Duration = WINDOW,
    ): Transaction? {
        if (booking.amount.minor <= 0L) return null
        return recorded
            .asSequence()
            .filter { it.id != 0L && it.id !in linked }
            .filter { it.kind == booking.kind && it.accountId == booking.accountId && it.amount == booking.amount }
            .filter { distance(it.occurredAt, booking.occurredAt) <= window }
            .filter { merchantsMatch(it.merchant, booking.merchant) }
            .sortedWith(
                compareBy<Transaction> { distance(it.occurredAt, booking.occurredAt) }
                    .thenByDescending { it.id },
            )
            .firstOrNull()
    }

    /** Calendar days a query must cover to see every movement within [WINDOW] of [at]. */
    fun searchDays(at: LocalDateTime, window: Duration = WINDOW): ClosedRange<LocalDate> =
        at.minus(window).toLocalDate()..at.plus(window).toLocalDate()

    /**
     * True when two merchant names are the same shop: equal once normalized, or one contained in
     * the other as whole words ("Esselunga" in "ESSELUNGA MILANO 123"). A missing name is weak
     * evidence, so it never matches.
     */
    fun merchantsMatch(a: String?, b: String?): Boolean {
        val left = merchantTokens(a ?: return false)
        val right = merchantTokens(b ?: return false)
        if (left.isEmpty() || right.isEmpty()) return false
        if (left.joinToString("") == right.joinToString("")) return true
        val (short, long) = if (left.size <= right.size) left to right else right to left
        if (short.joinToString("").length < MIN_CONTAINED_LENGTH) return false
        return long.windowed(short.size).any { it == short }
    }

    /** [name] reduced to the words that identify the shop. */
    fun normalizeMerchant(name: String): String = merchantTokens(name).joinToString(" ")

    private fun merchantTokens(name: String): List<String> {
        val folded = Normalizer.normalize(name, Normalizer.Form.NFD)
            .replace(COMBINING_MARKS, "")
            .lowercase(Locale.ROOT)
            .replace(APOSTROPHES, "")
            // "S.p.A." and "s.r.l." become one word before the dots split anything.
            .replace(DOTTED_ABBREVIATION) { it.value.replace(".", "") }
        val words = folded.split(SEPARATORS).filter { it.isNotEmpty() }
        val kept = mutableListOf<String>()
        for ((index, word) in words.withIndex()) {
            val next = words.getOrNull(index + 1)
            val storeNumber = word.all(Char::isDigit) ||
                STORE_NUMBER.matches(word) ||
                (word in NUMBER_WORDS && next != null && next.all(Char::isDigit))
            if (!storeNumber && word !in SUFFIXES) kept += word
        }
        return kept
    }

    private fun distance(a: LocalDateTime, b: LocalDateTime): Duration = Duration.between(a, b).abs()

    private const val MIN_CONTAINED_LENGTH = 3
    private val COMBINING_MARKS = Regex("\\p{M}+")
    private val APOSTROPHES = Regex("['’`]")
    private val DOTTED_ABBREVIATION = Regex("(?<![\\p{L}\\p{N}])(?:\\p{L}\\.){2,}(?:\\p{L}(?![\\p{L}\\p{N}]))?")
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")
    private val STORE_NUMBER = Regex("(?:n|nr|no)\\d+")
    private val NUMBER_WORDS = setOf("n", "nr", "no", "num")

    /** Legal forms and country tags that card notifications append to a shop's name. Not "coop": it is a chain. */
    private val SUFFIXES = setOf(
        "srl", "srls", "spa", "sapa", "snc", "sas", "ss", "scarl", "scrl",
        "ltd", "limited", "inc", "llc", "plc", "corp", "co", "gmbh", "ag", "sa", "sl", "bv", "nv",
        "it", "ita", "eu",
    )
}
