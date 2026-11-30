package dev.antomanc.tameki.core.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import androidx.room.withTransaction
import dev.antomanc.tameki.core.data.db.TamekiDatabase
import dev.antomanc.tameki.core.data.db.dao.TransactionDao
import dev.antomanc.tameki.core.data.db.entity.TransactionSplitEntity
import dev.antomanc.tameki.core.data.db.entity.TransactionTagEntity
import dev.antomanc.tameki.core.data.db.entity.toDomain
import dev.antomanc.tameki.core.data.db.entity.toEntity
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.SplitAllocator
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.validChargeFor
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.CheckedWrite
import dev.antomanc.tameki.core.model.repository.DayTotal
import dev.antomanc.tameki.core.model.repository.DeletedTransaction
import dev.antomanc.tameki.core.model.repository.TransactionFilter
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import dev.antomanc.tameki.core.model.repository.refundWriteProblem
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class TransactionRepositoryImpl(
    private val db: TamekiDatabase,
    private val categoryRepository: CategoryRepository,
) : TransactionRepository {
    private val dao: TransactionDao get() = db.transactionDao()

    override fun observe(filter: TransactionFilter): Flow<List<Transaction>> {
        val b = filter.bind()
        return dao.observeFiltered(
            fromIso = b.fromIso,
            toIso = b.toIso,
            accountId = b.accountId,
            categoryId = b.categoryId,
            source = b.source,
            tag = b.tag,
            ftsQuery = b.ftsQuery,
            transfersToFix = b.transfersToFix,
        ).map { list -> list.map { it.toDomain() } }
    }

    override fun observeTransfersToFixCount(): Flow<Int> = dao.observeTransfersToFixCount()

    fun paging(filter: TransactionFilter = TransactionFilter()): Flow<PagingData<Transaction>> {
        val b = filter.bind()
        return Pager(
            config = PagingConfig(pageSize = 40, enablePlaceholders = false),
            pagingSourceFactory = {
                dao.pagingSource(
                    fromIso = b.fromIso,
                    toIso = b.toIso,
                    accountId = b.accountId,
                    categoryId = b.categoryId,
                    source = b.source,
                    tag = b.tag,
                    ftsQuery = b.ftsQuery,
                    transfersToFix = b.transfersToFix,
                )
            },
        ).flow.map { pagingData -> pagingData.map { it.toDomain() } }
    }

    override fun observeDayTotals(filter: TransactionFilter): Flow<List<DayTotal>> {
        val b = filter.bind()
        return dao.observeDayTotals(
            fromIso = b.fromIso,
            toIso = b.toIso,
            accountId = b.accountId,
            categoryId = b.categoryId,
            source = b.source,
            tag = b.tag,
            ftsQuery = b.ftsQuery,
            transfersToFix = b.transfersToFix,
        ).map { rows ->
            rows.groupBy { it.day to it.currency }
                .map { (key, group) ->
                    val (day, currencyCode) = key
                    val currency = CurrencyCode(currencyCode)
                    var expense = 0L
                    var income = 0L
                    for (row in group) {
                        val minor = if (row.chargedSplitId == null) {
                            row.totalMinor
                        } else {
                            val splits = row.splits.sortedBy { it.ordinal }.map { it.toDomain() }
                            SplitAllocator.scaleTo(splits, Money(row.totalMinor, currency))
                                .filter { it.categoryId == filter.categoryId && it.amount.currency == currency }
                                .sumOf { it.amount.minor }
                        }
                        when (row.kind) {
                            TransactionKind.EXPENSE.name -> expense += minor
                            TransactionKind.INCOME.name -> income += minor
                        }
                    }
                    DayTotal(
                        date = LocalDate.parse(day),
                        currency = currency,
                        expense = Money(expense, currency),
                        income = Money(income, currency),
                    )
                }
                .sortedWith(compareByDescending<DayTotal> { it.date }.thenBy { it.currency.value })
        }
    }

    override suspend fun merchantExpensesSince(from: java.time.LocalDate, through: java.time.LocalDate): List<Transaction> =
        dao.merchantExpensesSince(from.atStartOfDay(), through.plusDays(1).atStartOfDay()).map { it.toDomain() }

    override suspend fun latestId(): Long = dao.latestId()

    override suspend fun get(id: Long): Transaction? {
        val entity = dao.get(id) ?: return null
        return entity.toDomain(dao.splitsFor(id), dao.tagsFor(id))
    }

    override suspend fun upsert(transaction: Transaction): Long {
        return db.withTransaction {
            val stored = withValidCharge(transaction)
            val id = dao.upsert(stored.toEntity())
            dao.deleteSplits(id)
            dao.deleteTags(id)
            if (transaction.splits.isNotEmpty()) {
                dao.upsertSplits(
                    transaction.splits.mapIndexed { index, split ->
                        TransactionSplitEntity(
                            transactionId = id,
                            ordinal = index,
                            categoryId = split.categoryId,
                            amountMinor = split.amount.minor,
                            currency = split.amount.currency.value,
                            note = split.note,
                        )
                    },
                )
            }
            if (transaction.tags.isNotEmpty()) {
                dao.upsertTags(
                    transaction.tags.map { tag ->
                        TransactionTagEntity(transactionId = id, tag = tag)
                    },
                )
            }
            val merchant = transaction.merchant?.trim()
            val categoryId = transaction.categoryId
            if (!merchant.isNullOrEmpty() && categoryId != null) {
                categoryRepository.rememberMerchantCategory(merchant, categoryId)
            }
            id
        }
    }

    /**
     * The charge invariant, checked against the account as stored now (inside the write
     * transaction, so an account whose currency changed since the sheet opened cannot slip a stale
     * charge in): an actual charge is kept only on a foreign, non-transfer movement whose account
     * holds the charge's currency. Otherwise the movement is written without it and counts at the
     * estimate, like any foreign movement with no charge.
     */
    private suspend fun withValidCharge(transaction: Transaction): Transaction {
        val charge = transaction.chargedAmount ?: return transaction
        val accountCurrency = db.accountDao().get(transaction.accountId)?.currency?.let(::CurrencyCode)
        return if (charge.validChargeFor(transaction.kind, transaction.amount.currency, accountCurrency)) {
            transaction
        } else {
            transaction.copy(chargedAmount = null)
        }
    }

    override suspend fun delete(id: Long) {
        db.withTransaction {
            dao.deleteSplits(id)
            dao.deleteTags(id)
            dao.delete(id)
            db.inboxDao().unlinkTransaction(id)
        }
    }

    override suspend fun deleteForUndo(id: Long): DeletedTransaction? = db.withTransaction {
        val transaction = get(id) ?: return@withTransaction null
        val linked = db.inboxDao().idsLinkedTo(id).toSet()
        delete(id)
        DeletedTransaction(transaction, linked)
    }

    override suspend fun refundsOf(expenseIds: Collection<Long>): List<Transaction> {
        if (expenseIds.isEmpty()) return emptyList()
        // SQLite caps bound parameters; a picker window can name more expenses than that.
        return expenseIds.distinct().chunked(MAX_BOUND_IDS).flatMap { chunk ->
            dao.refundsOf(chunk).map { it.toDomain() }
        }
    }

    override suspend fun upsertChecked(transaction: Transaction): CheckedWrite = db.withTransaction {
        when (val problem = refundWriteProblem(transaction)) {
            null -> CheckedWrite.Written(upsert(transaction))
            else -> CheckedWrite.Refused(problem)
        }
    }

    override suspend fun importLinked(rows: List<Transaction>, refundTargets: Map<Int, Int>): List<Long> =
        db.withTransaction {
            val ids = rows.map { upsert(it.copy(refundOf = null)) }
            for ((refund, expense) in refundTargets) {
                val id = ids.getOrNull(refund) ?: continue
                val expenseId = ids.getOrNull(expense) ?: continue
                upsert(rows[refund].copy(id = id, refundOf = expenseId))
            }
            ids
        }

    override suspend fun restore(deleted: DeletedTransaction): Long = db.withTransaction {
        val id = upsert(deleted.transaction)
        if (deleted.inboxItemIds.isNotEmpty()) db.inboxDao().relink(deleted.inboxItemIds.toList(), id)
        id
    }

    private companion object {
        const val MAX_BOUND_IDS = 500
    }
}
