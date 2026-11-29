package dev.antomanc.tameki.core.model.capture

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.TransactionKind
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Test

class RefundNotificationTest {
    private val posted = Instant.parse("2026-11-18T12:00:00Z")

    private fun parse(text: String) =
        PaymentNotificationParser.parse("com.bank", "Carta", text, posted, ZoneOffset.UTC)

    @Test
    fun aReversedCardPaymentIsIncomeInTheRefundCategory() {
        val draft = parse("Storno pagamento di 12,50 € presso Zalando")
        assertThat(draft?.kind).isEqualTo(TransactionKind.INCOME)
        assertThat(draft?.amount).isEqualTo(Money(1250, CurrencyCode("EUR")))
        assertThat(draft?.merchant).isEqualTo("Zalando")
        assertThat(draft?.categoryHint).isEqualTo(PaymentNotificationParser.REFUND_CATEGORY_HINT)
    }

    @Test
    fun refundWordsInItalianAndEnglishAreRefunds() {
        for (text in listOf("Rimborso di 30,00 € da Amazon", "Refund of €30.00 from Amazon", "Pagamento di 30,00 EUR presso Amazon stornato")) {
            val draft = parse(text)
            assertThat(draft?.kind).isEqualTo(TransactionKind.INCOME)
            assertThat(draft?.categoryHint).isEqualTo("refund")
        }
    }

    @Test
    fun plainIncomeHasNoRefundHint() {
        val draft = parse("Bonifico ricevuto di 100,00 EUR da Mario Rossi")
        assertThat(draft?.kind).isEqualTo(TransactionKind.INCOME)
        assertThat(draft?.categoryHint).isNull()
    }

    @Test
    fun aCardNumberInTheTitleIsNeverTheRefundedAmount() {
        val draft = PaymentNotificationParser.parse("com.bank", "Carta ****1234", "Rimborsato 12,50 EUR", posted, ZoneOffset.UTC)
        assertThat(draft?.kind).isEqualTo(TransactionKind.INCOME)
        assertThat(draft?.amount).isEqualTo(Money(1250, CurrencyCode("EUR")))
        assertThat(draft?.categoryHint).isEqualTo("refund")
    }

    @Test
    fun theRefundPhraseGivesTheAmountInEitherLanguage() {
        val cases = mapOf(
            "Stornati 9,99 € sulla carta *5678" to Money(999, CurrencyCode("EUR")),
            "Refunded \$5.00 from Amazon (card 4321)" to Money(500, CurrencyCode("USD")),
            "Reversal of 3,20 EUR, carta ****9876" to Money(320, CurrencyCode("EUR")),
        )
        for ((text, expected) in cases) {
            val draft = PaymentNotificationParser.parse("com.bank", "Carta ****1234", text, posted, ZoneOffset.UTC)
            assertThat(draft?.amount).isEqualTo(expected)
        }
    }

    @Test
    fun theFallbackNeedsACurrencyBesideTheNumber() {
        // Income with no rule: a bare number (a card, a reference) is not money.
        assertThat(PaymentNotificationParser.parse("com.bank", "Carta ****1234", "Accredito rif. 445566", posted, ZoneOffset.UTC))
            .isNull()
        val draft = PaymentNotificationParser.parse("com.bank", "Carta ****1234", "Credit of 40,00 EUR, card ****1234", posted, ZoneOffset.UTC)
        assertThat(draft?.amount).isEqualTo(Money(4_000, CurrencyCode("EUR")))
    }
}
