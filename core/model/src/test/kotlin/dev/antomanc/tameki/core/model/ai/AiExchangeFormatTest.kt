package dev.antomanc.tameki.core.model.ai

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Test

class AiExchangeFormatTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-18T12:00:00Z"), ZoneOffset.UTC)

    private val docExample = """
        {
          "tameki": 1,
          "transactions": [
            {
              "date": "2026-11-18",
              "time": "13:05",
              "kind": "expense",
              "amount": "12.50",
              "currency": "EUR",
              "merchant": "Esselunga",
              "category": "Groceries",
              "account": "Card",
              "note": "",
              "tags": [],
              "items": [
                { "name": "Latte", "amount": "1.29", "quantity": 1 }
              ]
            }
          ],
          "subscriptions": [
            {
              "name": "Netflix",
              "amount": "13.99",
              "currency": "EUR",
              "cycle": "1 month",
              "next_date": "2026-12-01",
              "trial_ends_on": null,
              "category": "Entertainment",
              "cancel_url": null
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parsesCanonicalDocExample() {
        val result = AiExchangeFormat.parse(docExample, clock = clock)
        assertThat(result.problems).isEmpty()
        assertThat(result.transactions).hasSize(1)
        val tx = result.transactions.single()
        assertThat(tx.amount?.minor).isEqualTo(1250L)
        assertThat(tx.merchant).isEqualTo("Esselunga")
        assertThat(tx.items.single().name).isEqualTo("Latte")
        // money-ok: quantity assertion
        assertThat(tx.items.single().quantity).isEqualTo(1.0)
        assertThat(result.subscriptions.single().name).isEqualTo("Netflix")
        assertThat(result.subscriptions.single().nextDate).isEqualTo(LocalDate.of(2026, 12, 1))
    }

    @Test
    fun docExampleMatchesMarkdownAndSchemaFiles() {
        val root = findRepoRoot()
        val md = Files.readString(root.resolve("docs/ai-format.md"))
        val schema = Files.readString(root.resolve("docs/ai-format.schema.json"))
        assertThat(md).contains("\"tameki\": 1")
        assertThat(md).contains("Esselunga")
        assertThat(schema).contains("\"const\": 1")
        assertThat(schema).contains("Esselunga")
        // Parsing the doc example keeps markdown/schema/tests in sync.
        val result = AiExchangeFormat.parse(docExample, clock = clock)
        assertThat(result.transactions).isNotEmpty()
        assertThat(result.subscriptions).isNotEmpty()
    }

    @Test
    fun stripsProseAndCodeFences() {
        val wrapped = """
            Sure! Here is the JSON:
            ```json
            { "tameki": 1, "transactions": [{ "amount": "9,99", "merchant": "Bar" }] }
            ```
            Hope that helps!
        """.trimIndent()
        val result = AiExchangeFormat.parse(wrapped, clock = clock)
        assertThat(result.transactions.single().amount?.minor).isEqualTo(999L)
        assertThat(result.transactions.single().occurredAt?.toLocalDate())
            .isEqualTo(LocalDate.of(2026, 11, 18))
    }

    @Test
    fun acceptsNumericAmountAndDefaultsCurrency() {
        val result = AiExchangeFormat.parse(
            """{"tameki":1,"transactions":[{"amount":12.5,"kind":"income"}]}""",
            baseCurrency = CurrencyCode("USD"),
            clock = clock,
        )
        assertThat(result.transactions.single().amount?.currency).isEqualTo(CurrencyCode("USD"))
        assertThat(result.transactions.single().amount?.minor).isEqualTo(1250L)
    }

    @Test
    fun decimalJsonNumberCannotBeMistakenForGroupedYen() {
        val result = AiExchangeFormat.parse(
            """{"tameki":1,"transactions":[{"amount":1.234,"currency":"JPY"}]}""",
            clock = clock,
        )
        assertThat(result.transactions.single().amount).isNull()
        assertThat(result.problems.single().path).isEqualTo("transactions[0].amount")
    }

    @Test
    fun parsesScientificNotationAsWritten() {
        val result = AiExchangeFormat.parse(
            """{"tameki":1,"transactions":[{"amount":1.999e1,"currency":"EUR"}]}""",
            clock = clock,
        )
        assertThat(result.transactions.single().amount?.minor).isEqualTo(1999L)
        assertThat(result.problems).isEmpty()
    }

    @Test
    fun transferReadsItsDestinationAccount() {
        val result = AiExchangeFormat.parse(
            """{"tameki":1,"transactions":[{"amount":"50","kind":"transfer","account":"Card","to_account":"Bank"}]}""",
            clock = clock,
        )
        val draft = result.transactions.single()
        assertThat(draft.kind).isEqualTo(dev.antomanc.tameki.core.model.entity.TransactionKind.TRANSFER)
        assertThat(draft.accountHint).isEqualTo("Card")
        assertThat(draft.toAccountHint).isEqualTo("Bank")
    }

    @Test
    fun malformedReturnsProblemsNeverThrows() {
        val result = AiExchangeFormat.parse("not json at all", clock = clock)
        assertThat(result.transactions).isEmpty()
        assertThat(result.problems).isNotEmpty()
    }

    @Test
    fun promptsRespectLocale() {
        val it = AiPrompts.naturalLanguageEntry(java.util.Locale.ITALIAN, listOf("Spesa"), listOf("Carta"))
        val en = AiPrompts.naturalLanguageEntry(java.util.Locale.ENGLISH, listOf("Groceries"), listOf("Card"))
        assertThat(it).contains("JSON")
        assertThat(it.lowercase()).contains("categorie")
        assertThat(en.lowercase()).contains("categories")
    }

    private fun findRepoRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        repeat(8) {
            if (Files.exists(dir.resolve("docs/ai-format.md"))) return dir
            dir = dir.parent ?: return Path.of(".")
        }
        // Gradle runs tests with module dir as cwd.
        val fromModule = Path.of("").toAbsolutePath().resolve("../..").normalize()
        if (Files.exists(fromModule.resolve("docs/ai-format.md"))) return fromModule
        return Path.of("../..").toAbsolutePath().normalize()
    }

    private fun amountOf(amount: String, currency: String): AiImportResult = AiExchangeFormat.parse(
        """{"tameki":1,"transactions":[{"amount":$amount,"currency":"$currency"}]}""",
        clock = clock,
    )

    private fun minorOf(amount: String, currency: String): Long? =
        amountOf(amount, currency).transactions.single().amount?.minor

    @Test
    fun theSameEuroAmountInEveryWrittenForm() {
        for (written in listOf("\"12.34\"", "12.34", "\"12,34\"", "\"12.340000\"", "12.340", "1.234e1")) {
            assertThat(minorOf(written, "EUR")).isEqualTo(1234L)
        }
        assertThat(minorOf("\"1.234,56\"", "EUR")).isEqualTo(123_456L)
        assertThat(minorOf("\"1,234.56\"", "EUR")).isEqualTo(123_456L)
    }

    @Test
    fun zeroAndThreeDecimalCurrencies() {
        assertThat(minorOf("1234", "JPY")).isEqualTo(1234L)
        assertThat(minorOf("\"1234\"", "JPY")).isEqualTo(1234L)
        assertThat(minorOf("1.234", "KWD")).isEqualTo(1234L)
        assertThat(minorOf("\"1.234\"", "KWD")).isEqualTo(1234L)
    }

    @Test
    fun tooManyDecimalsIsRejectedWithItsOwnProblem() {
        for ((amount, currency) in listOf("1.234" to "JPY", "12.345" to "EUR", "\"12.3456\"" to "EUR", "1.2345" to "KWD")) {
            val result = amountOf(amount, currency)
            assertThat(result.transactions.single().amount).isNull()
            val problem = result.problems.single()
            assertThat(problem.code).isEqualTo(ProblemCode.AMOUNT_TOO_PRECISE)
            assertThat(problem.path).isEqualTo("transactions[0].amount")
            assertThat(problem.arg).isEqualTo(amount.trim('"'))
        }
    }

    @Test
    fun ambiguousSeparatorIsAProblemNotAGuess() {
        for (amount in listOf("\"1.234\"", "\"1,234\"", "\"12.345\"")) {
            val result = amountOf(amount, "EUR")
            assertThat(result.transactions.single().amount).isNull()
            // Its own code, so the message can say how to write it instead of "cannot read".
            val problem = result.problems.single()
            assertThat(problem.code).isEqualTo(ProblemCode.AMBIGUOUS_AMOUNT)
            assertThat(problem.arg).isEqualTo(amount.trim('"'))
        }
        assertThat(minorOf("\"1.234\"", "JPY")).isEqualTo(1234L)
    }

    @Test
    fun hugeAmountsAreAnExplicitProblem() {
        for (amount in listOf("1e30", "9223372036854775807", "\"99999999999999999999.99\"", "1e999999999")) {
            val result = amountOf(amount, "EUR")
            assertThat(result.transactions.single().amount).isNull()
            assertThat(result.problems.single().code).isEqualTo(ProblemCode.AMOUNT_TOO_LARGE)
        }
    }

    @Test
    fun malformedAmountIsAProblem() {
        for (amount in listOf("\"9-30\"", "\"abc\"", "\"1e3\"", "\"\"")) {
            val result = amountOf(amount, "EUR")
            assertThat(result.transactions.single().amount).isNull()
            assertThat(result.problems.single().code).isEqualTo(ProblemCode.CANNOT_PARSE_AMOUNT)
        }
    }

    @Test
    fun negativeAmountsAreStoredAsTheirMagnitude() {
        assertThat(minorOf("-12.34", "EUR")).isEqualTo(1234L)
        assertThat(minorOf("\"-12,34\"", "EUR")).isEqualTo(1234L)
    }

    @Test
    fun lineItemAndSubscriptionAmountsUseTheSameRules() {
        val result = AiExchangeFormat.parse(
            """{"tameki":1,"transactions":[{"amount":"20","items":[{"name":"A","amount":1.999e1},{"name":"B","amount":1.005}]}],
              "subscriptions":[{"name":"Netflix","amount":"1.234,56","cycle":"1 month"}]}""",
            clock = clock,
        )
        assertThat(result.transactions.single().items.map { it.amount.minor }).containsExactly(1999L)
        assertThat(result.problems.map { it.code }).containsExactly(ProblemCode.AMOUNT_TOO_PRECISE)
        assertThat(result.subscriptions.single().amount?.minor).isEqualTo(123_456L)
    }

    private fun subscriptionsOf(array: String): AiImportResult =
        AiExchangeFormat.parse("""{"tameki":1,"subscriptions":$array}""", clock = clock)

    @Test
    fun aRejectedSubscriptionAmountKeepsItsRowAndItsProblem() {
        val result = subscriptionsOf(
            """[{"name":"Netflix","amount":"1.234","cycle":"1 month"},
                {"name":"Spotify","amount":"9.99","cycle":"1 month"}]""",
        )
        assertThat(result.subscriptions.map { it.name }).containsExactly("Netflix", "Spotify").inOrder()
        assertThat(result.subscriptions.map { it.amount?.minor }).containsExactly(null, 999L).inOrder()
        assertThat(result.subscriptionIndices).containsExactly(0, 1).inOrder()
        val problem = result.problems.single()
        assertThat(problem.code).isEqualTo(ProblemCode.AMBIGUOUS_AMOUNT)
        assertThat(problem.path).isEqualTo("subscriptions[0].amount")
    }

    @Test
    fun aSubscriptionWithoutAnAmountOrANameStaysARow() {
        val result = subscriptionsOf(
            """[{"name":"Netflix","cycle":"1 month"},{"amount":"5.00","cycle":"1 month"},{"name":"Spotify","amount":"9.99","cycle":"1 month"}]""",
        )
        assertThat(result.subscriptions.map { it.name }).containsExactly("Netflix", "", "Spotify").inOrder()
        assertThat(result.subscriptions.map { it.amount?.minor }).containsExactly(null, 500L, 999L).inOrder()
        assertThat(result.problems.map { it.path to it.code }).containsExactly(
            "subscriptions[0].amount" to ProblemCode.MISSING_AMOUNT,
            "subscriptions[1].name" to ProblemCode.MISSING_NAME,
        )
    }

    @Test
    fun draftsKeepTheirPositionInThePastedArraysWhenAnEntryIsNotAnObject() {
        val result = AiExchangeFormat.parse(
            """{"tameki":1,"transactions":["oops",{"amount":"5.00"}],
              "subscriptions":[7,{"name":"Spotify","amount":"1.5.5","cycle":"1 month"}]}""",
            clock = clock,
        )
        assertThat(result.transactionIndices).containsExactly(1)
        assertThat(result.subscriptionIndices).containsExactly(1)
        assertThat(result.problems.map { it.path }).containsExactly(
            "transactions[0]",
            "subscriptions[0]",
            "subscriptions[1].amount",
        )
    }

    private fun chargeOf(charged: String): AiImportResult = AiExchangeFormat.parse(
        """{"tameki":1,"transactions":[{"amount":"10.00","currency":"USD","charged_amount":$charged,"charged_currency":"EUR"}]}""",
        clock = clock,
    )

    @Test
    fun chargedAmountIsReadExactly() {
        for (written in listOf("\"9.30\"", "\"9,30\"", "9.3", "9.30", "9.3e0")) {
            val result = chargeOf(written)
            assertThat(result.transactions.single().chargedAmount?.minor).isEqualTo(930L)
            assertThat(result.problems).isEmpty()
        }
    }

    @Test
    fun malformedChargedAmountIsIgnoredWithAProblem() {
        for (written in listOf("\"9-30\"", "\"9.3055\"", "9.305", "\"9.305\"", "\"abc\"", "1e30")) {
            val result = chargeOf(written)
            assertThat(result.transactions.single().amount?.minor).isEqualTo(1000L)
            assertThat(result.transactions.single().chargedAmount).isNull()
            assertThat(result.problems.single().code).isEqualTo(ProblemCode.CHARGED_AMOUNT_IGNORED)
        }
    }

    @Test
    fun theReceiptPromptAsksForExactlyWhatTheParserReads() {
        for (locale in listOf(java.util.Locale.ENGLISH, java.util.Locale.ITALIAN)) {
            val prompt = AiPrompts.receiptExtraction(locale, listOf("Groceries"), listOf("Card"))
            assertThat(prompt).contains("\"12.50\"")
            assertThat(prompt).contains("\"1200\"")
        }
        assertThat(minorOf("\"12.50\"", "EUR")).isEqualTo(1250L)
        assertThat(minorOf("\"1200\"", "JPY")).isEqualTo(1200L)
    }
}
