package dev.antomanc.tameki.core.model.capture

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.entity.TransactionKind
import org.junit.Test

class DeepLinkRequestTest {
    @Test
    fun parsesFullLink() {
        val result = DeepLinkRequest.parse(
            "tameki://add?amount=12.50&currency=EUR&kind=expense&merchant=Esselunga&category=Groceries&account=Card&date=2026-11-18&note=Latte&tags=food,shop&save=0",
        ).getOrThrow()
        assertThat(result.save).isFalse()
        assertThat(result.draft.amount?.minor).isEqualTo(1250L)
        assertThat(result.draft.merchant).isEqualTo("Esselunga")
        assertThat(result.draft.kind).isEqualTo(TransactionKind.EXPENSE)
        assertThat(result.tags).containsExactly("food", "shop")
    }

    @Test
    fun transferCarriesItsDestinationHint() {
        val result = DeepLinkRequest.parse(
            "tameki://add?amount=50&kind=transfer&account=Card&to_account=Savings%20box",
        ).getOrThrow()
        assertThat(result.draft.kind).isEqualTo(TransactionKind.TRANSFER)
        assertThat(result.draft.accountHint).isEqualTo("Card")
        assertThat(result.draft.toAccountHint).isEqualTo("Savings box")
    }

    @Test
    fun silentSaveFlag() {
        val result = DeepLinkRequest.parse("tameki://add?amount=1&save=1").getOrThrow()
        assertThat(result.save).isTrue()
    }

    @Test
    fun rejectsBadScheme() {
        val result = DeepLinkRequest.parse("https://add?amount=1")
        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun rejectsBadAmount() {
        val result = DeepLinkRequest.parse("tameki://add?amount=nope&currency=EUR")
        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun readsTheAmountTheSameOnEveryPhone() {
        // "1.234" is 1234 in Italy and 1.234 elsewhere: neither is guessed, in any default locale.
        val saved = java.util.Locale.getDefault()
        try {
            for (locale in listOf(java.util.Locale.ITALY, java.util.Locale.US)) {
                java.util.Locale.setDefault(locale)
                val exact = DeepLinkRequest.parse("tameki://add?amount=12.50&currency=EUR&save=1").getOrThrow()
                assertThat(exact.draft.amount?.minor).isEqualTo(1250L)
                assertThat(exact.save).isTrue()
                val grouped = DeepLinkRequest.parse("tameki://add?amount=1.234,56&currency=EUR").getOrThrow()
                assertThat(grouped.draft.amount?.minor).isEqualTo(123_456L)
            }
        } finally {
            java.util.Locale.setDefault(saved)
        }
    }

    @Test
    fun anAmbiguousOrInexactAmountOpensTheSheetEmptyAndNeverSavesSilently() {
        for (amount in listOf("1.234", "1,234", "12.345", "12.5001", "99999999999999999999")) {
            val result = DeepLinkRequest.parse("tameki://add?amount=$amount&currency=EUR&save=1").getOrThrow()
            assertThat(result.draft.amount).isNull()
            assertThat(result.save).isFalse()
        }
        // A currency without decimals reads the same text as a thousand.
        val yen = DeepLinkRequest.parse("tameki://add?amount=1.234&currency=JPY&save=1").getOrThrow()
        assertThat(yen.draft.amount?.minor).isEqualTo(1234L)
        assertThat(yen.save).isTrue()
    }

    @Test
    fun defaultsCurrency() {
        val result = DeepLinkRequest.parse(
            "tameki://add?amount=3",
            defaultCurrency = CurrencyCode("USD"),
        ).getOrThrow()
        assertThat(result.draft.amount?.currency).isEqualTo(CurrencyCode("USD"))
    }
}
