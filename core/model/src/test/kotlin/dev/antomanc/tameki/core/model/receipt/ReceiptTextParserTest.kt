package dev.antomanc.tameki.core.model.receipt

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import java.time.LocalDate
import org.junit.Test

class ReceiptTextParserTest {
    @Test
    fun extractsTotalMerchantDateAndItems() {
        val text = """
            ESSELUNGA
            Via Roma 1
            Latte intero        1,29
            Pane                2,50
            TOTALE EUR         12,50
            Data 18/11/2026
        """.trimIndent()
        val draft = ReceiptTextParser.parse(text, today = LocalDate.of(2026, 11, 18))
        assertThat(draft.merchant).isEqualTo("ESSELUNGA")
        assertThat(draft.amount?.minor).isEqualTo(1250L)
        assertThat(draft.amount?.currency).isEqualTo(CurrencyCode("EUR"))
        assertThat(draft.occurredAt?.toLocalDate()).isEqualTo(LocalDate.of(2026, 11, 18))
        assertThat(draft.items).hasSize(2)
    }

    @Test
    fun keepsGroupingInReceiptLineItems() {
        for (price in listOf("1.234,56", "1,234.56")) {
            val draft = ReceiptTextParser.parse(
                "STORE\nDesk $price\nTOTAL $price",
                today = LocalDate.of(2026, 5, 1),
            )
            assertThat(draft.amount?.minor).isEqualTo(123456L)
            assertThat(draft.items.single().amount.minor).isEqualTo(123456L)
        }
    }

    @Test
    fun fallsBackToTodayWhenNoDate() {
        val draft = ReceiptTextParser.parse(
            "CAFE\nTOTAL 3.00",
            today = LocalDate.of(2026, 5, 1),
        )
        assertThat(draft.occurredAt?.toLocalDate()).isEqualTo(LocalDate.of(2026, 5, 1))
    }

    @Test
    fun aWeightIsNotAPrice() {
        val draft = ReceiptTextParser.parse(
            "STORE\nTomatoes 1,500\nHam 0,125\nBread 2,50\nTOTAL 2,50",
            today = LocalDate.of(2026, 5, 1),
        )
        assertThat(draft.items.map { it.name }).containsExactly("Bread")
    }

    @Test
    fun totalWithMoreDecimalsThanTheCurrencyIsNotGuessed() {
        val draft = ReceiptTextParser.parse("STORE\nTOTAL 12.345", today = LocalDate.of(2026, 5, 1))
        assertThat(draft.amount).isNull()
    }

    @Test
    fun receiptAmountsDoNotDependOnTheDeviceLocale() {
        val previous = java.util.Locale.getDefault()
        try {
            for (locale in listOf(java.util.Locale.ITALY, java.util.Locale.US)) {
                java.util.Locale.setDefault(locale)
                val draft = ReceiptTextParser.parse("STORE\nDesk 1.234,56\nTOTAL 1.234,56", today = LocalDate.of(2026, 5, 1))
                assertThat(draft.amount?.minor).isEqualTo(123_456L)
                assertThat(draft.items.single().amount.minor).isEqualTo(123_456L)
            }
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }
}
