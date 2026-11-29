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
}
