package dev.antomanc.tameki.core.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.db.TamekiDatabase
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Upgrades a database built from an exported schema with the app's own builder. Room validates
 * every table against the current entities when it opens, so a migration that leaves the schema
 * different from a fresh install fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {
    private lateinit var context: Context
    private val name = "migration-test.db"

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(name)
    }

    @After fun tearDown() {
        context.deleteDatabase(name)
    }

    @Test fun v2To3StoresTheAnchorEachPlanWasAlreadyUsing() = runTest {
        createFromSchema(version = 2) { db ->
            // Due on the 31st, currently clamped into February: stays on the 31st.
            db.execSQL(recurringInsert(id = 1, start = "2026-01-31", next = "2026-02-28"))
            // Started on the 10th, moved to the 25th: anchored on the 25th.
            db.execSQL(recurringInsert(id = 2, start = "2026-01-10", next = "2026-03-25"))
        }

        val db = TamekiDatabase.build(context, name = name)
        try {
            val rows = db.recurringDao().getAll().associateBy { it.id }
            assertThat(rows.getValue(1).anchorDay).isEqualTo(31)
            assertThat(rows.getValue(2).anchorDay).isEqualTo(25)
        } finally {
            db.close()
        }
    }

    @Test fun v3To4AddsAnEmptyFinalChargeAndKeepsEveryPlan() = runTest {
        createFromSchema(version = 3) { db ->
            db.execSQL(recurringInsert(id = 1, start = "2026-01-31", next = "2026-02-28"))
            db.execSQL("UPDATE recurring SET anchorDay = 31 WHERE id = 1")
        }

        val db = TamekiDatabase.build(context, name = name)
        try {
            val row = db.recurringDao().getAll().single()
            assertThat(row.endsOn).isNull()
            assertThat(row.anchorDay).isEqualTo(31)
            assertThat(row.status).isEqualTo("ACTIVE")
        } finally {
            db.close()
        }
    }

    @Test fun v4To5KeepsTheFinalChargeApartFromThePlansPrice() = runTest {
        createFromSchema(version = 4) { db ->
            // v4 wrote a 16.99 final charge over the 13.99 price.
            db.execSQL(recurringInsert(id = 1, start = "2026-01-01", next = "2026-12-15"))
            db.execSQL("UPDATE recurring SET amountMinor = 1699, endsOn = '2026-12-15', anchorDay = 1 WHERE id = 1")
            db.execSQL(pricePointInsert(id = 1, since = "2026-01-01", minor = 1399))
            // Same price as its final charge: nothing to split.
            db.execSQL(recurringInsert(id = 2, start = "2026-01-01", next = "2026-12-15"))
            db.execSQL("UPDATE recurring SET endsOn = '2026-12-15', anchorDay = 1 WHERE id = 2")
            db.execSQL(pricePointInsert(id = 2, since = "2026-01-01", minor = 80000))
            // Not ending: untouched even though its price differs from its history.
            db.execSQL(recurringInsert(id = 3, start = "2026-01-01", next = "2026-12-01"))
            db.execSQL(pricePointInsert(id = 3, since = "2026-01-01", minor = 70000))
        }

        val db = TamekiDatabase.build(context, name = name)
        try {
            val rows = db.recurringDao().getAll().associateBy { it.id }
            assertThat(rows.getValue(1).amountMinor).isEqualTo(1399)
            assertThat(rows.getValue(1).finalAmountMinor).isEqualTo(1699)
            assertThat(rows.getValue(2).amountMinor).isEqualTo(80000)
            assertThat(rows.getValue(2).finalAmountMinor).isNull()
            assertThat(rows.getValue(3).amountMinor).isEqualTo(80000)
            assertThat(rows.getValue(3).finalAmountMinor).isNull()
        } finally {
            db.close()
        }
    }

    @Test fun v5To6KeepsEveryInboxItemUntied() = runTest {
        createFromSchema(version = 5) { db ->
            db.execSQL(
                "INSERT INTO inbox_items (id, draftJson, origin, rawText, receivedAt, status) " +
                    "VALUES (1, '{}', 'NOTIFICATION', 'Hai pagato 12,50 €', '2026-11-18T09:00:00Z', 'PENDING')",
            )
            db.execSQL(
                "INSERT INTO inbox_items (id, draftJson, origin, rawText, receivedAt, status) " +
                    "VALUES (2, '{}', 'NOTIFICATION', '', '2026-11-18T09:00:00Z', 'ACCEPTED')",
            )
        }

        val db = TamekiDatabase.build(context, name = name)
        try {
            val rows = db.inboxDao().getAll().associateBy { it.id }
            assertThat(rows.keys).containsExactly(1L, 2L)
            assertThat(rows.getValue(1).status).isEqualTo("PENDING")
            assertThat(rows.getValue(1).rawText).isEqualTo("Hai pagato 12,50 €")
            assertThat(rows.values.map { it.transactionId }).containsExactly(null, null)
            assertThat(db.inboxDao().linkedTransactionIds()).isEmpty()
        } finally {
            db.close()
        }
    }

    @Test fun v6To7LeavesEveryMovementUnlinked() = runTest {
        createFromSchema(version = 6) { db ->
            db.execSQL(
                "INSERT INTO transactions (id, kind, amountMinor, currency, accountId, occurredAt, source) " +
                    "VALUES (1, 'EXPENSE', 8000, 'EUR', 1, '2026-10-05T12:00', 'MANUAL')",
            )
            db.execSQL(
                "INSERT INTO transactions (id, kind, amountMinor, currency, accountId, merchant, occurredAt, source) " +
                    "VALUES (2, 'INCOME', 3000, 'EUR', 1, 'Rimborso', '2026-11-02T09:00', 'NOTIFICATION')",
            )
        }

        val db = TamekiDatabase.build(context, name = name)
        try {
            val rows = db.transactionDao().getAll().associateBy { it.id }
            assertThat(rows.keys).containsExactly(1L, 2L)
            assertThat(rows.values.map { it.refundOf }).containsExactly(null, null)
            assertThat(rows.getValue(2).merchant).isEqualTo("Rimborso")
            // The new column is writable through the DAO.
            db.transactionDao().upsert(rows.getValue(2).copy(refundOf = 1))
            assertThat(db.transactionDao().get(2)?.refundOf).isEqualTo(1L)
        } finally {
            db.close()
        }
    }

    @Test fun v7To8StartsWithNoDismissedSuggestionAndKeepsTheJournal() = runTest {
        createFromSchema(version = 7) { db ->
            db.execSQL(
                "INSERT INTO transactions (id, kind, amountMinor, currency, accountId, merchant, occurredAt, source) " +
                    "VALUES (1, 'EXPENSE', 3900, 'EUR', 1, 'Palestra', '2026-10-05T08:00', 'MANUAL')",
            )
        }

        val db = TamekiDatabase.build(context, name = name)
        try {
            assertThat(db.transactionDao().getAll().map { it.id }).containsExactly(1L)
            assertThat(db.suggestionDismissalDao().getAll()).isEmpty()
            db.suggestionDismissalDao().upsert(
                dev.antomanc.tameki.core.data.db.entity.SuggestionDismissalEntity(
                    "palestra|1|3900|EUR",
                    java.time.LocalDate.of(2026, 11, 20),
                ),
            )
            assertThat(db.suggestionDismissalDao().getAll().single().key).isEqualTo("palestra|1|3900|EUR")
        } finally {
            db.close()
        }
    }

    @Test fun v8To9KeepsOriginalAmountAndCanStoreAnActualCharge() = runTest {
        createFromSchema(version = 8) { db ->
            db.execSQL(
                "INSERT INTO transactions (id, kind, amountMinor, currency, accountId, occurredAt, source) " +
                    "VALUES (1, 'EXPENSE', 1000, 'USD', 1, '2026-11-18T12:00', 'MANUAL')",
            )
        }

        val db = TamekiDatabase.build(context, name = name)
        try {
            val dao = db.transactionDao()
            val original = dao.getAll().single()
            assertThat(original.amountMinor).isEqualTo(1000L)
            assertThat(original.currency).isEqualTo("USD")
            assertThat(original.chargedAmountMinor).isNull()
            assertThat(original.chargedCurrency).isNull()
            dao.upsert(original.copy(chargedAmountMinor = 930L, chargedCurrency = "EUR"))
            assertThat(dao.getAll().single()).isEqualTo(original.copy(chargedAmountMinor = 930L, chargedCurrency = "EUR"))
        } finally {
            db.close()
        }
    }

    @Test fun v9To10CountsEveryExistingAccountInTheTotal() = runTest {
        createFromSchema(version = 9) { db ->
            db.execSQL(
                "INSERT INTO accounts (id, name, currency, type, archived, sortOrder) " +
                    "VALUES (1, 'Bank', 'EUR', 'BANK', 0, 0), (2, 'Savings', 'EUR', 'SAVINGS', 0, 1)",
            )
        }

        val db = TamekiDatabase.build(context, name = name)
        try {
            val dao = db.accountDao()
            val accounts = dao.observeAll(includeArchived = true).first()
            assertThat(accounts.map { it.includeInTotal }).containsExactly(true, true)
            val savings = accounts.single { it.id == 2L }
            dao.upsert(savings.copy(includeInTotal = false))
            assertThat(dao.get(2)?.includeInTotal).isFalse()
        } finally {
            db.close()
        }
    }

    private fun pricePointInsert(id: Long, since: String, minor: Long) =
        "INSERT INTO recurring_price_points (recurringId, since, amountMinor, currency) " +
            "VALUES ($id, '$since', $minor, 'EUR')"

    private fun recurringInsert(id: Long, start: String, next: String) =
        "INSERT INTO recurring (id, type, name, amountMinor, currency, cycleEvery, cycleUnit, startDate, " +
            "nextDate, status, remindDaysBefore, autoLog, sharedWith) VALUES ($id, 'BILL', 'Rent', 80000, " +
            "'EUR', 1, 'MONTH', '$start', '$next', 'ACTIVE', 2, 0, 1)"

    private fun createFromSchema(version: Int, fill: (androidx.sqlite.db.SupportSQLiteDatabase) -> Unit) {
        val file = File("schemas/${TamekiDatabase::class.java.name}/$version.json")
        val database = Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        for (entity in database.getValue("entities").jsonArray.map { it.jsonObject }) {
                            createEntity(db, entity)
                        }
                        for (query in database.getValue("setupQueries").jsonArray) {
                            db.execSQL(query.jsonPrimitive.content)
                        }
                    }

                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                        Unit
                },
            )
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        try {
            fill(helper.writableDatabase)
        } finally {
            helper.close()
        }
    }

    private fun createEntity(db: androidx.sqlite.db.SupportSQLiteDatabase, entity: JsonObject) {
        val table = entity.getValue("tableName").jsonPrimitive.content
        fun sql(raw: String) = raw.replace("\${TABLE_NAME}", table)
        db.execSQL(sql(entity.getValue("createSql").jsonPrimitive.content))
        entity["indices"]?.jsonArray?.forEach { db.execSQL(sql(it.jsonObject.getValue("createSql").jsonPrimitive.content)) }
        entity["contentSyncTriggers"]?.jsonArray?.forEach { db.execSQL(sql(it.jsonPrimitive.content)) }
    }
}
