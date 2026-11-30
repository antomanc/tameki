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
    /** TRANSFER only: the destination. Two transfers of one amount to different accounts are two movements. */
    val toAccountId: Long? = null,
    val chargedAmount: Money? = null,
)

/**
 * Finds the recorded movement an inbox item most likely repeats. Only strong evidence counts:
 * same account, kind and amount (currency included), for a transfer the same destination too, a
 * compatible merchant and a time within [WINDOW]. Anything weaker returns null, so the user is never asked without a reason.
 */
object DuplicateMatcher {
    /**
     * How far apart the two times may be, either way. A manual entry stores the day the user
     * picked with the time they typed it, so its clock time says little: an expense typed in the
     * evening for a lunch, or the next morning for last night's dinner, must still match. Card
     * notifications also arrive late (a pre-authorisation posted the next working day). 48 hours
     * covers "yesterday's entry, today's notification" while a weekly purchase at the same shop
     * (the usual false positive) stays out of reach.
     *
     * Times are wall-clock [LocalDateTime]s, as the journal stores them, so the window is measured
     * on the wall clock: across a daylight-saving change 48 wall hours are 47 or 49 real ones. An
     * hour at the edge of a two-day window changes nothing that matters.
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
            .filter { it.kind == booking.kind && it.accountId == booking.accountId }
            .filter {
                it.amount == booking.amount ||
                    (booking.kind != TransactionKind.TRANSFER &&
                        (it.chargedAmount == booking.amount || it.amount == booking.chargedAmount ||
                            (it.chargedAmount != null && it.chargedAmount == booking.chargedAmount)))
            }
            .filter { booking.kind != TransactionKind.TRANSFER || it.toAccountId == booking.toAccountId }
            .filter { distance(it.occurredAt, booking.occurredAt) <= window }
            .filter { merchantsMatch(it.merchant, booking.merchant) }
            .sortedWith(
                compareBy<Transaction> { it.amount != booking.amount }
                    .thenBy { distance(it.occurredAt, booking.occurredAt) }
                    .thenByDescending { it.id },
            )
            .firstOrNull()
    }

    /** Calendar days a query must cover to see every movement within [WINDOW] of [at]. */
    fun searchDays(at: LocalDateTime, window: Duration = WINDOW): ClosedRange<LocalDate> =
        at.minus(window).toLocalDate()..at.plus(window).toLocalDate()

    /**
     * True when two merchant names are the same shop: equal once normalized, or one contained in
     * the other as whole words where every extra word only describes the shop (a city or country
     * tag, "store", "online", a card-reader prefix like "SUMUP", or an address after "via"):
     * "Esselunga" matches "ESSELUNGA MILANO 123", "Amazon" does not match "Amazon Prime". A
     * missing, one-letter or digits-only name is weak evidence, so it never matches.
     */
    fun merchantsMatch(a: String?, b: String?): Boolean {
        val left = merchantTokens(a ?: return false)
        val right = merchantTokens(b ?: return false)
        if (!identifying(left) || !identifying(right)) return false
        if (left.joinToString("") == right.joinToString("")) return true
        val (short, long) = if (left.size <= right.size) left to right else right to left
        if (short.joinToString("").length < MIN_CONTAINED_LENGTH) return false
        for (start in 0..long.size - short.size) {
            val end = start + short.size
            if (long.subList(start, end) != short) continue
            if (onlyDescribes(prefix = long.subList(0, start), suffix = long.subList(end, long.size))) return true
        }
        return false
    }

    /** [name] reduced to the words that identify the shop. */
    fun normalizeMerchant(name: String): String = merchantTokens(name).joinToString(" ")

    /** A recurring merchant identity, independent of statement descriptors and word spacing. */
    internal fun recurringIdentity(name: String?): String? {
        val tokens = merchantTokens(name ?: return null)
        if (!identifying(tokens)) return null
        val withoutPrefix = tokens.dropWhile { it in DESCRIPTORS }
        val address = withoutPrefix.indexOfFirst { it in STREET_WORDS }
        val words = if (address > 0) withoutPrefix.take(address) else withoutPrefix
        val core = words.dropLastWhile { it in DESCRIPTORS }
        val identity = core.joinToString("")
        return identity.takeIf { it.length >= MIN_CONTAINED_LENGTH && identifying(core) }
            ?: tokens.joinToString("")
    }

    /** True when [name] is strong enough evidence to compare: not missing, one letter or digits only. */
    fun identifies(name: String?): Boolean = name != null && identifying(merchantTokens(name))

    private fun identifying(tokens: List<String>): Boolean {
        val joined = tokens.joinToString("")
        return joined.length >= MIN_NAME_LENGTH && joined.any(Char::isLetter)
    }

    /**
     * The words around a contained name say where or how the shop sells, never which shop: every
     * one is a descriptor, and an address (from a street word on) may close the name.
     */
    private fun onlyDescribes(prefix: List<String>, suffix: List<String>): Boolean {
        if (!prefix.all { it in DESCRIPTORS }) return false
        val address = suffix.indexOfFirst { it in STREET_WORDS }
        val beforeAddress = if (address < 0) suffix else suffix.subList(0, address)
        return beforeAddress.all { it in DESCRIPTORS }
    }

    private fun merchantTokens(name: String): List<String> {
        val folded = fold(name)
            .replace(APOSTROPHES, "")
            // "S.p.A." and "s.r.l." become one word before the dots split anything.
            .replace(DOTTED_ABBREVIATION) { it.value.replace(".", "") }
            // "#0457" is a store code wherever it appears.
            .replace(HASH_CODE, " ")
        val words = folded.split(SEPARATORS).filter { it.isNotEmpty() }
        val kept = mutableListOf<String>()
        var index = 0
        while (index < words.size) {
            val word = words[index]
            val nextIsNumber = words.getOrNull(index + 1)?.let(::isNumber) == true
            when {
                word in SUFFIXES || STORE_NUMBER.matches(word) -> index += 1
                // "N. 12", "nr 3": the number word and its number are a store code.
                word in NUMBER_WORDS && nextIsNumber -> index += 2
                // "store 1234": the word stays (a descriptor), its number goes.
                word in STORE_WORDS && nextIsNumber -> {
                    kept += word
                    index += 2
                }
                else -> {
                    kept += word
                    index += 1
                }
            }
        }
        // A chain's branch code: "CONAD 1234", "ESSELUNGA MILANO 123". Any other number is part
        // of the name ("Studio 54", "Bar 2000").
        if (kept.any { it in CHAINS }) {
            while (kept.size > 1 && isNumber(kept.last()) && kept.last().length >= MIN_BRANCH_CODE_DIGITS) {
                kept.removeAt(kept.lastIndex)
            }
        }
        return kept
    }

    /**
     * Lower case without accents. Letters that are not a base letter plus a mark (Ł, Đ, ß, Ø...)
     * have no decomposition, so they are spelled out the way such names are typed without them.
     */
    private fun fold(name: String): String {
        val stripped = Normalizer.normalize(name, Normalizer.Form.NFD)
            .replace(COMBINING_MARKS, "")
            .lowercase(Locale.ROOT)
        return buildString(stripped.length) {
            for (char in stripped) append(LETTER_FOLDS[char] ?: char)
        }
    }

    private fun isNumber(word: String): Boolean = word.isNotEmpty() && word.all(Char::isDigit)

    private fun distance(a: LocalDateTime, b: LocalDateTime): Duration = Duration.between(a, b).abs()

    private const val MIN_CONTAINED_LENGTH = 3
    private const val MIN_NAME_LENGTH = 2
    private const val MIN_BRANCH_CODE_DIGITS = 3
    private val COMBINING_MARKS = Regex("\\p{M}+")
    private val APOSTROPHES = Regex("['’`]")
    private val DOTTED_ABBREVIATION = Regex("(?<![\\p{L}\\p{N}])(?:\\p{L}\\.){2,}(?:\\p{L}(?![\\p{L}\\p{N}]))?")
    private val HASH_CODE = Regex("#\\s*\\d+")
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")
    private val STORE_NUMBER = Regex("(?:n|nr|no)\\d+")
    private val NUMBER_WORDS = setOf("n", "nr", "no", "num")

    private val LETTER_FOLDS = mapOf(
        'ł' to "l", 'ŀ' to "l", 'đ' to "d", 'ð' to "d", 'ß' to "ss", 'æ' to "ae", 'œ' to "oe",
        'ø' to "o", 'þ' to "th", 'ı' to "i", 'ħ' to "h", 'ŧ' to "t",
    )

    /** Legal forms and country tags that card notifications append to a shop's name. Not "coop": it is a chain. */
    private val SUFFIXES = setOf(
        "srl", "srls", "spa", "sapa", "snc", "sas", "ss", "scarl", "scrl",
        "ltd", "limited", "inc", "llc", "llp", "lp", "plc", "corp", "co", "gmbh", "ag", "kg", "kgaa", "ohg", "ug",
        "se", "sa", "sl", "sarl", "bv", "bvba", "nv", "oy", "ab", "aps", "sro", "kft", "zrt", "pty", "pte",
        "doo", "dd", "ad",
        "it", "ita", "eu",
    )

    /** Words that say how a shop sells, kept in the name but never enough to tell two shops apart. */
    private val STORE_WORDS = setOf(
        "store", "shop", "online", "web", "negozio", "filiale", "pv", "punto", "vendita",
        "supermercato", "ipermercato", "prodavnica", "trgovina",
    )

    /** Card readers and wallets that prefix the shop's name on a statement. */
    private val PROCESSORS = setOf(
        "sumup", "zettle", "izettle", "sq", "square", "paypal", "pp", "satispay", "nexi", "stripe", "pos",
    )

    private val PLACES = setOf(
        // Country tags beyond the stripped ones.
        "italia", "italy", "de", "fr", "es", "uk", "gb", "us", "usa", "ch", "at", "nl", "be", "ie",
        "rs", "srb", "srbija", "serbia", "hr", "hrv", "hrvatska", "croatia", "si", "ba",
        // Cities a card statement appends.
        "milano", "roma", "torino", "napoli", "firenze", "bologna", "venezia", "genova", "palermo",
        "bari", "catania", "verona", "padova", "trieste", "brescia", "bergamo", "parma", "modena",
        "pisa", "monza", "como", "varese", "cagliari", "perugia", "ancona", "pescara", "salerno",
        "trento", "bolzano", "udine", "lecce", "messina", "rimini", "ravenna", "ferrara", "livorno",
        "novara", "vicenza", "treviso", "beograd", "belgrade", "nis", "kragujevac", "subotica",
        "zagreb", "split", "rijeka", "osijek", "zadar", "pula", "ljubljana", "sarajevo", "london",
        "paris", "berlin", "madrid", "barcelona", "wien", "vienna", "munchen", "munich",
        "amsterdam", "bruxelles", "brussels", "dublin", "lisboa", "lisbon", "zurich", "geneve",
        "praha", "prague", "budapest", "warszawa", "krakow", "lodz", "athens",
    )

    private val DESCRIPTORS = STORE_WORDS + PROCESSORS + PLACES

    /** Words that start an address: what follows them is where the shop is, not which. */
    private val STREET_WORDS = setOf(
        "via", "viale", "vle", "piazza", "pza", "piazzale", "corso", "largo", "strada", "vicolo",
        "street", "road", "avenue", "ulica", "trg", "bulevar", "cesta",
    )

    /** Chains whose statements end in a branch code. */
    private val CHAINS = setOf(
        "esselunga", "conad", "coop", "ipercoop", "carrefour", "lidl", "aldi", "eurospin", "penny",
        "pam", "despar", "spar", "eurospar", "interspar", "iper", "bennet", "tigros", "famila", "crai",
        "unes", "sigma", "md", "todis", "ikea", "decathlon", "mediaworld", "unieuro", "euronics",
        "obi", "tigota", "autogrill", "mcdonalds", "starbucks", "zara", "primark", "kiko", "sephora",
        "douglas", "q8", "eni", "enilive", "ip", "tamoil", "esso", "shell", "agip", "maxi", "idea",
        "roda", "univerexport", "konzum", "kaufland", "plodine", "tommy", "studenac", "dm",
        "mercator", "tesco", "rewe", "edeka", "billa", "hofer", "migros", "monoprix", "auchan",
        "intermarche", "leclerc",
    )
}
