package dev.antomanc.tameki.core.data

import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.csv.CsvServiceImpl
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.repository.CsvColumns
import dev.antomanc.tameki.core.model.repository.CsvProblemKind
import java.io.File
import java.time.LocalDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CsvRefundTest : DbTestRule() {
    private val eur = CurrencyCode("EUR")

    private val service by lazy { CsvServiceImpl(transactions, accounts, categories, testSettings(), db, java.util.Locale.ITALY) }

    private fun csv() = service

    private val mapping = mapOf(
        CsvColumns.DATE to "date",
        CsvColumns.AMOUNT to "amount",
        CsvColumns.CURRENCY to "currency",
        CsvColumns.MERCHANT to "merchant",
        CsvColumns.ACCOUNT to "account",
        CsvColumns.KIND to "kind",
        CsvColumns.ID to "id",
        CsvColumns.REFUND_OF to "refund_of",
    )

    @Test
    fun anExportedRefundComesBackLinkedToItsExpense() = runTest {
        val cardId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val expenseId = transactions.upsert(
            Transaction(
                kind = TransactionKind.EXPENSE,
                amount = Money(8_000L, eur),
                accountId = cardId,
                merchant = "Zalando",
                occurredAt = LocalDateTime.of(2026, 10, 5, 12, 0),
            ),
        )
        transactions.upsert(
            Transaction(
                kind = TransactionKind.INCOME,
                amount = Money(3_000L, eur),
                accountId = cardId,
                merchant = "Zalando",
                occurredAt = LocalDateTime.of(2026, 11, 2, 12, 0),
                refundOf = expenseId,
            ),
        )
        val file = File(context.cacheDir, "refunds.csv")
        csv().exportTransactions(file)
        assertThat(file.readLines().first()).endsWith(",to_account,id,refund_of")

        db.transactionDao().deleteAll()
        val result = csv().importTransactions(file, mapping)

        assertThat(result.imported).isEqualTo(2)
        val stored = transactions.observe().first()
        val expense = stored.single { it.kind == TransactionKind.EXPENSE }
        val refund = stored.single { it.kind == TransactionKind.INCOME }
        assertThat(refund.refundOf).isEqualTo(expense.id)
    }

    @Test
    fun aRefundThatPassesItsExpenseImportsAsPlainIncome() = runTest {
        accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val file = File(context.cacheDir, "toomuch.csv")
        file.writeText(
            """
            date,amount,currency,merchant,account,kind,id,refund_of
            2026-11-02,50.00,EUR,Zalando,Card,income,2,1
            2026-10-05,30.00,EUR,Zalando,Card,expense,1,
            """.trimIndent(),
        )
        val preview = csv().previewImport(file, mapping)
        assertThat(preview.problems.map { it.lineNumber to it.kind })
            .containsExactly(2 to CsvProblemKind.REFUND_LINK_IGNORED)

        val result = csv().importTransactions(file, mapping)
        assertThat(result.imported).isEqualTo(2)
        assertThat(transactions.observe().first().map { it.refundOf }).containsExactly(null, null)
    }

    @Test
    fun aRefundListedBeforeItsExpenseIsLinkedOnceBothExist() = runTest {
        accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val file = File(context.cacheDir, "order.csv")
        file.writeText(
            """
            date,amount,currency,merchant,account,kind,id,refund_of
            2026-11-02,20.00,EUR,Zalando,Card,income,b,a
            2026-10-05,30.00,EUR,Zalando,Card,expense,a,
            """.trimIndent(),
        )
        csv().importTransactions(file, mapping)
        val stored = transactions.observe().first()
        val expense = stored.single { it.kind == TransactionKind.EXPENSE }
        assertThat(stored.single { it.kind == TransactionKind.INCOME }.refundOf).isEqualTo(expense.id)
    }

    private fun sameDay(kind: TransactionKind, cardId: Long, refundOf: Long? = null) = Transaction(
        kind = kind,
        amount = Money(5_000L, eur),
        accountId = cardId,
        merchant = "Zalando",
        occurredAt = LocalDateTime.of(2026, 11, 2, 12, 0),
        refundOf = refundOf,
    )

    @Test
    fun aSameDayFullRefundSurvivesARoundTrip() = runTest {
        val cardId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val expenseId = transactions.upsert(sameDay(TransactionKind.EXPENSE, cardId))
        transactions.upsert(sameDay(TransactionKind.INCOME, cardId, refundOf = expenseId))
        val file = File(context.cacheDir, "sameday.csv")
        csv().exportTransactions(file)

        db.transactionDao().deleteAll()
        val result = csv().importTransactions(file, mapping)

        assertThat(result.imported).isEqualTo(2)
        assertThat(result.skippedDuplicates).isEqualTo(0)
        val stored = transactions.observe().first()
        val expense = stored.single { it.kind == TransactionKind.EXPENSE }
        assertThat(stored.single { it.kind == TransactionKind.INCOME }.refundOf).isEqualTo(expense.id)
    }

    @Test
    fun aRefundComesBackLinkedToTheStoredExpenseItRepeats() = runTest {
        val cardId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val expenseId = transactions.upsert(sameDay(TransactionKind.EXPENSE, cardId))
        val refundId = transactions.upsert(sameDay(TransactionKind.INCOME, cardId, refundOf = expenseId))
        val file = File(context.cacheDir, "relink.csv")
        csv().exportTransactions(file)
        transactions.delete(refundId)

        val result = csv().importTransactions(file, mapping)

        assertThat(result.imported).isEqualTo(1)
        assertThat(result.skippedDuplicates).isEqualTo(1)
        assertThat(result.unlinkedRefunds).isEqualTo(0)
        val refund = transactions.observe().first().single { it.kind == TransactionKind.INCOME }
        assertThat(refund.refundOf).isEqualTo(expenseId)
    }

    @Test
    fun aLinkToAnAmbiguousStoredExpenseIsReportedNotGuessed() = runTest {
        accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val cardId = accounts.observeAll().first().single().id
        transactions.upsert(sameDay(TransactionKind.EXPENSE, cardId))
        transactions.upsert(sameDay(TransactionKind.EXPENSE, cardId))
        val file = File(context.cacheDir, "ambiguous.csv")
        file.writeText(
            """
            date,amount,currency,merchant,account,kind,id,refund_of
            2026-11-02,50.00,EUR,Zalando,Card,expense,a,
            2026-11-02,50.00,EUR,Zalando,Card,income,b,a
            """.trimIndent(),
        )
        val result = csv().importTransactions(file, mapping)

        assertThat(result.imported).isEqualTo(1)
        assertThat(result.unlinkedRefunds).isEqualTo(1)
        assertThat(transactions.observe().first().single { it.kind == TransactionKind.INCOME }.refundOf).isNull()
    }
}
