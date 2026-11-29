package dev.antomanc.tameki

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.automation.SilentSavePolicy
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionKind
import org.junit.Test

class SilentSavePolicyTest {
    private val eur = CurrencyCode("EUR")
    private val card = Account(1, "Card", eur, AccountType.CARD)
    private val bank = Account(2, "Bank", eur, AccountType.BANK, sortOrder = 1)
    private val old = Account(3, "Old", eur, AccountType.SAVINGS, archived = true)
    private val active = listOf(card, bank)
    private val all = active + old

    @Test
    fun requiresBothSettingAndFlag() {
        assertThat(SilentSavePolicy.shouldSilentSave(false, true)).isFalse()
        assertThat(SilentSavePolicy.shouldSilentSave(true, false)).isFalse()
        assertThat(SilentSavePolicy.shouldSilentSave(true, true)).isTrue()
        assertThat(SilentSavePolicy.shouldSilentSave(false, false)).isFalse()
    }

    @Test
    fun anExpenseWithoutAHintUsesTheFirstAccountAndAnUnknownHintOpensTheSheet() {
        val expense = TransactionDraft(kind = TransactionKind.EXPENSE)
        assertThat(SilentSavePolicy.target(expense, eur, active, all)).isEqualTo(SilentSavePolicy.Target(1, null))
        assertThat(SilentSavePolicy.target(expense.copy(accountHint = "bank"), eur, active, all))
            .isEqualTo(SilentSavePolicy.Target(2, null))
        assertThat(SilentSavePolicy.target(expense.copy(accountHint = "Ghost"), eur, active, all)).isNull()
    }

    @Test
    fun aValidTransferSavesBothSides() {
        val transfer = TransactionDraft(kind = TransactionKind.TRANSFER, accountHint = "Card", toAccountHint = "bank")
        assertThat(SilentSavePolicy.target(transfer, eur, active, all)).isEqualTo(SilentSavePolicy.Target(1, 2))
    }

    @Test
    fun aTransferWithoutASourceHintOpensTheSheetInsteadOfUsingTheFirstAccount() {
        val transfer = TransactionDraft(kind = TransactionKind.TRANSFER, toAccountHint = "Bank")
        assertThat(SilentSavePolicy.target(transfer, eur, active, all)).isNull()
    }

    @Test
    fun anInvalidTransferOpensTheSheet() {
        val base = TransactionDraft(kind = TransactionKind.TRANSFER, accountHint = "Card")
        assertThat(SilentSavePolicy.target(base, eur, active, all)).isNull()
        assertThat(SilentSavePolicy.target(base.copy(toAccountHint = "Card"), eur, active, all)).isNull()
        assertThat(SilentSavePolicy.target(base.copy(toAccountHint = "Old"), eur, active, all)).isNull()
        assertThat(SilentSavePolicy.target(base.copy(toAccountHint = "Bank"), CurrencyCode("USD"), active, all)).isNull()
    }
}
