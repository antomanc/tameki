package dev.antomanc.tameki

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.DefaultAccounts
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.DayTotal
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import dev.antomanc.tameki.onboarding.OnboardingAccountDraft
import dev.antomanc.tameki.onboarding.applyOnboardingAccounts
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OnboardingAccountsTest {
    private val eur = CurrencyCode("EUR")
    private val gbp = CurrencyCode("GBP")
    private val clock = Clock.fixed(java.time.Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC)

    private class Accounts(initial: List<Account>) : AccountRepository {
        val items = MutableStateFlow(initial)
        override fun observeAll(includeArchived: Boolean): Flow<List<Account>> = items
        override suspend fun get(id: Long) = items.value.firstOrNull { it.id == id }
        override suspend fun upsert(account: Account): Long {
            val id = account.id.takeIf { it != 0L } ?: (items.value.maxOfOrNull { it.id } ?: 0L) + 1
            items.value = items.value.filter { it.id != id } + account.copy(id = id)
            return id
        }
        override suspend fun archive(id: Long, archived: Boolean) = Unit
    }

    private class Transactions(initial: List<Transaction>) : TransactionRepository {
        val items = MutableStateFlow(initial)
        override fun observe(filter: TransactionFilter): Flow<List<Transaction>> =
            items.map { list -> list.filter { filter.accountId == null || it.accountId == filter.accountId } }
        override fun observeDayTotals(filter: TransactionFilter): Flow<List<DayTotal>> = flowOf(emptyList())
        override suspend fun get(id: Long) = items.value.firstOrNull { it.id == id }
        override suspend fun upsert(transaction: Transaction): Long {
            items.value = items.value + transaction.copy(id = items.value.size + 1L)
            return items.value.size.toLong()
        }
        override suspend fun delete(id: Long) = Unit
    }

    private val seededCard = Account(
        id = 2, name = "Card", currency = eur, type = AccountType.CARD, seedKey = DefaultAccounts.CARD, sortOrder = 1,
    )
    private val seededCash = Account(
        id = 1, name = "Cash", currency = eur, type = AccountType.CASH, seedKey = DefaultAccounts.CASH, sortOrder = 0,
    )
    private val drafts = listOf(OnboardingAccountDraft("Cash"), OnboardingAccountDraft("Card", Money(50_00, gbp)))

    @Test
    fun anAccountWithHistoryKeepsItsCurrencyWhenTheBaseCurrencyChanges() = runTest {
        val booked = Transaction(
            id = 9, kind = TransactionKind.EXPENSE, amount = Money(1_000, CurrencyCode("USD")),
            chargedAmount = Money(930, eur), accountId = seededCard.id, occurredAt = LocalDateTime.of(2026, 11, 1, 9, 0),
        )
        val accounts = Accounts(listOf(seededCash, seededCard))
        val transactions = Transactions(listOf(booked))

        applyOnboardingAccounts(accounts, transactions, drafts, gbp, clock, "Opening balance")

        val byId = accounts.items.value.associateBy { it.id }
        assertThat(byId.getValue(seededCard.id).currency).isEqualTo(eur)
        // The opening balance follows the account that kept its currency.
        assertThat(transactions.items.value.last().amount).isEqualTo(Money(50_00, eur))
        // Nothing booked on cash: it follows the chosen currency.
        assertThat(byId.getValue(seededCash.id).currency).isEqualTo(gbp)
    }

    @Test
    fun anUntouchedAccountWithoutHistoryFollowsTheChosenCurrency() = runTest {
        val accounts = Accounts(listOf(seededCash, seededCard))
        applyOnboardingAccounts(accounts, Transactions(emptyList()), drafts, gbp, clock, "Opening balance")
        assertThat(accounts.items.value.map { it.currency }).containsExactly(gbp, gbp)
    }

    @Test
    fun aSeededAccountLeftOutOfTheDraftsStaysInItsCurrencyWhenItHasHistory() = runTest {
        val extra = seededCard.copy(id = 3, seedKey = "extra")
        val booked = Transaction(
            id = 9, kind = TransactionKind.EXPENSE, amount = Money(1_000, eur), accountId = extra.id,
            occurredAt = LocalDateTime.of(2026, 11, 1, 9, 0),
        )
        val accounts = Accounts(listOf(seededCash, seededCard, extra))
        applyOnboardingAccounts(accounts, Transactions(listOf(booked)), drafts, gbp, clock, "Opening balance")
        assertThat(accounts.items.value.first { it.id == extra.id }.currency).isEqualTo(eur)
    }
}
