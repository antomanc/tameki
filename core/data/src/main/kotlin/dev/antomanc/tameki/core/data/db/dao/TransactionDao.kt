package dev.antomanc.tameki.core.data.db.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.antomanc.tameki.core.data.db.entity.TransactionAggregate
import dev.antomanc.tameki.core.data.db.entity.TransactionEntity
import dev.antomanc.tameki.core.data.db.entity.TransactionSplitEntity
import dev.antomanc.tameki.core.data.db.entity.TransactionTagEntity
import java.time.LocalDateTime
import kotlinx.coroutines.flow.Flow

/**
 * SQL twin of `TransferRules.problemOf(t, accounts) != null` for a row aliased `t`: a transfer
 * whose destination is null, the source itself, unknown, archived or in another currency than the
 * amount, or whose source is unknown or in another currency than the amount. Both accounts sharing
 * the amount's currency is exactly "same currencies, amount in that currency". `TransferSqlTest`
 * keeps it in step with the Kotlin rule.
 */
internal const val TRANSFER_NEEDS_FIX: String = """(
          t.kind = 'TRANSFER' AND (
            t.toAccountId IS NULL
            OR t.toAccountId = t.accountId
            OR NOT EXISTS (
              SELECT 1 FROM accounts dest
              WHERE dest.id = t.toAccountId AND dest.archived = 0 AND dest.currency = t.currency
            )
            OR NOT EXISTS (
              SELECT 1 FROM accounts src WHERE src.id = t.accountId AND src.currency = t.currency
            )
          )
        )"""

data class DayTotalRow(
    val day: String,
    val kind: String,
    val currency: String,
    val totalMinor: Long,
    val chargedSplitId: Long?,
    @androidx.room.Relation(parentColumn = "chargedSplitId", entityColumn = "transactionId")
    val splits: List<TransactionSplitEntity>,
)

@Dao
interface TransactionDao {
    @Transaction
    @Query(
        """
        SELECT t.* FROM transactions t
        WHERE
          (:fromIso IS NULL OR t.occurredAt >= :fromIso)
          AND (:toIso IS NULL OR t.occurredAt < :toIso)
          AND (:accountId IS NULL OR t.accountId = :accountId
               OR (t.kind = 'TRANSFER' AND t.toAccountId = :accountId))
          AND (:categoryId IS NULL OR t.categoryId = :categoryId
               OR EXISTS (
                 SELECT 1 FROM transaction_splits s
                 WHERE s.transactionId = t.id AND s.categoryId = :categoryId
               ))
          AND (:source IS NULL OR t.source = :source)
          AND (:tag IS NULL OR EXISTS (
                 SELECT 1 FROM transaction_tags tags
                 WHERE tags.transactionId = t.id AND tags.tag = :tag
               ))
          AND (
            :ftsQuery IS NULL
            OR t.id IN (SELECT rowid FROM transactions_fts WHERE transactions_fts MATCH :ftsQuery)
          )
          AND (:transfersToFix = 0 OR """ + TRANSFER_NEEDS_FIX + """)
        ORDER BY t.occurredAt DESC, t.id DESC
        """,
    )
    fun observeFiltered(
        fromIso: LocalDateTime?,
        toIso: LocalDateTime?,
        accountId: Long?,
        categoryId: Long?,
        source: String?,
        tag: String?,
        ftsQuery: String?,
        transfersToFix: Boolean,
    ): Flow<List<TransactionAggregate>>

    @Transaction
    @Query(
        """
        SELECT t.* FROM transactions t
        WHERE
          (:fromIso IS NULL OR t.occurredAt >= :fromIso)
          AND (:toIso IS NULL OR t.occurredAt < :toIso)
          AND (:accountId IS NULL OR t.accountId = :accountId
               OR (t.kind = 'TRANSFER' AND t.toAccountId = :accountId))
          AND (:categoryId IS NULL OR t.categoryId = :categoryId
               OR EXISTS (
                 SELECT 1 FROM transaction_splits s
                 WHERE s.transactionId = t.id AND s.categoryId = :categoryId
               ))
          AND (:source IS NULL OR t.source = :source)
          AND (:tag IS NULL OR EXISTS (
                 SELECT 1 FROM transaction_tags tags
                 WHERE tags.transactionId = t.id AND tags.tag = :tag
               ))
          AND (
            :ftsQuery IS NULL
            OR t.id IN (SELECT rowid FROM transactions_fts WHERE transactions_fts MATCH :ftsQuery)
          )
          AND (:transfersToFix = 0 OR """ + TRANSFER_NEEDS_FIX + """)
        ORDER BY t.occurredAt DESC, t.id DESC
        """,
    )
    fun pagingSource(
        fromIso: LocalDateTime?,
        toIso: LocalDateTime?,
        accountId: Long?,
        categoryId: Long?,
        source: String?,
        tag: String?,
        ftsQuery: String?,
        transfersToFix: Boolean,
    ): PagingSource<Int, TransactionAggregate>

    @Transaction
    @Query(
        """
        SELECT substr(t.occurredAt, 1, 10) AS day, t.kind AS kind,
               COALESCE(t.chargedCurrency, t.currency) AS currency,
               CASE WHEN :categoryId IS NOT NULL AND t.chargedAmountMinor IS NOT NULL
                    AND EXISTS (SELECT 1 FROM transaction_splits s WHERE s.transactionId = t.id)
                    THEN t.id END AS chargedSplitId,
               SUM(
                 CASE
                   WHEN t.chargedAmountMinor IS NOT NULL THEN t.chargedAmountMinor
                   WHEN :categoryId IS NULL THEN t.amountMinor
                   WHEN EXISTS (
                     SELECT 1 FROM transaction_splits s0 WHERE s0.transactionId = t.id
                   ) THEN COALESCE(
                     (
                       SELECT SUM(s.amountMinor) FROM transaction_splits s
                       WHERE s.transactionId = t.id AND s.categoryId = :categoryId
                     ),
                     0
                   )
                   ELSE t.amountMinor
                 END
               ) AS totalMinor
        FROM transactions t
        WHERE
          (:fromIso IS NULL OR t.occurredAt >= :fromIso)
          AND (:toIso IS NULL OR t.occurredAt < :toIso)
          AND (:accountId IS NULL OR t.accountId = :accountId
               OR (t.kind = 'TRANSFER' AND t.toAccountId = :accountId))
          AND (:categoryId IS NULL OR t.categoryId = :categoryId
               OR EXISTS (
                 SELECT 1 FROM transaction_splits s
                 WHERE s.transactionId = t.id AND s.categoryId = :categoryId
               ))
          AND (:source IS NULL OR t.source = :source)
          AND (:tag IS NULL OR EXISTS (
                 SELECT 1 FROM transaction_tags tags
                 WHERE tags.transactionId = t.id AND tags.tag = :tag
               ))
          AND (
            :ftsQuery IS NULL
            OR t.id IN (SELECT rowid FROM transactions_fts WHERE transactions_fts MATCH :ftsQuery)
          )
          AND (:transfersToFix = 0 OR """ + TRANSFER_NEEDS_FIX + """)
        GROUP BY day, t.kind, COALESCE(t.chargedCurrency, t.currency), chargedSplitId
        ORDER BY day DESC
        """,
    )
    fun observeDayTotals(
        fromIso: LocalDateTime?,
        toIso: LocalDateTime?,
        accountId: Long?,
        categoryId: Long?,
        source: String?,
        tag: String?,
        ftsQuery: String?,
        transfersToFix: Boolean,
    ): Flow<List<DayTotalRow>>

    /** Stored transfers that break the transfer rule; feeds the journal's notice. */
    @Query("SELECT COUNT(*) FROM transactions t WHERE " + TRANSFER_NEEDS_FIX)
    fun observeTransfersToFixCount(): Flow<Int>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun get(id: Long): TransactionEntity?

    /** The charge auto-log wrote for plan [recurringId] at [occurredAt], or null. */
    @Query("SELECT * FROM transactions WHERE recurringId = :recurringId AND occurredAt = :occurredAt LIMIT 1")
    suspend fun findRecurringCharge(recurringId: Long, occurredAt: LocalDateTime): TransactionEntity?

    @Query("UPDATE transactions SET amountMinor = :amountMinor WHERE id = :id")
    suspend fun updateAmount(id: Long, amountMinor: Long): Int

    @Upsert
    suspend fun upsert(entity: TransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: TransactionEntity): Long

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()

    @Query("SELECT * FROM transaction_splits WHERE transactionId = :transactionId ORDER BY ordinal")
    suspend fun splitsFor(transactionId: Long): List<TransactionSplitEntity>

    @Query("DELETE FROM transaction_splits WHERE transactionId = :transactionId")
    suspend fun deleteSplits(transactionId: Long)

    @Upsert
    suspend fun upsertSplits(entities: List<TransactionSplitEntity>)

    @Query("SELECT * FROM transaction_tags WHERE transactionId = :transactionId")
    suspend fun tagsFor(transactionId: Long): List<TransactionTagEntity>

    @Query("DELETE FROM transaction_tags WHERE transactionId = :transactionId")
    suspend fun deleteTags(transactionId: Long)

    @Upsert
    suspend fun upsertTags(entities: List<TransactionTagEntity>)

    @Query("SELECT * FROM transactions ORDER BY occurredAt DESC, id DESC")
    suspend fun getAll(): List<TransactionEntity>

    /** What recurring detection reads: merchant expenses since [from], none a plan logged. */
    @Query(
        "SELECT * FROM transactions WHERE kind = 'EXPENSE' AND toAccountId IS NULL AND refundOf IS NULL " +
            "AND recurringId IS NULL AND merchant IS NOT NULL AND occurredAt >= :from AND occurredAt < :until ORDER BY occurredAt, id",
    )
    suspend fun merchantExpensesSince(from: LocalDateTime, until: LocalDateTime): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id IN (:ids)")
    suspend fun suggestionEvidence(ids: List<Long>): List<TransactionEntity>

    @Query("SELECT COALESCE(MAX(id), 0) FROM transactions")
    suspend fun latestId(): Long

    /** The refunds linked to [expenseIds], through the `refundOf` index. */
    @Transaction
    @Query("SELECT * FROM transactions WHERE kind = 'INCOME' AND refundOf IN (:expenseIds)")
    suspend fun refundsOf(expenseIds: List<Long>): List<TransactionAggregate>

    /** Stored rows a CSV row repeats exactly (same kind included), for linking to them. */
    @Query(
        """
        SELECT id FROM transactions
        WHERE occurredAt = :occurredAt
          AND kind = :kind
          AND amountMinor = :amountMinor
          AND currency = :currency
          AND IFNULL(merchant, '') = IFNULL(:merchant, '')
          AND accountId = :accountId
        """,
    )
    suspend fun exactDuplicateIds(
        occurredAt: LocalDateTime,
        kind: String,
        amountMinor: Long,
        currency: String,
        merchant: String?,
        accountId: Long,
    ): List<Long>

    @Query("DELETE FROM transaction_splits")
    suspend fun deleteAllSplits()

    @Query("DELETE FROM transaction_tags")
    suspend fun deleteAllTags()
}
