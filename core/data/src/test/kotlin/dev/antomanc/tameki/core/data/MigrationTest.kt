package dev.antomanc.tameki.core.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.db.TamekiDatabase
import java.io.File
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
