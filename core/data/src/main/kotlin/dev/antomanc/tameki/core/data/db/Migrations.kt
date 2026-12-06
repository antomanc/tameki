package dev.antomanc.tameki.core.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.antomanc.tameki.core.model.entity.DefaultAccounts
import dev.antomanc.tameki.core.model.entity.DefaultCategories
import dev.antomanc.tameki.core.model.recurring.RecurrenceCalculator
import java.time.LocalDate

/**
 * v1 → v2: seedKey + customName on categories and accounts so locale changes do not freeze names.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE categories ADD COLUMN seedKey TEXT")
        db.execSQL("ALTER TABLE categories ADD COLUMN customName TEXT")
        db.execSQL("ALTER TABLE accounts ADD COLUMN seedKey TEXT")
        db.execSQL("ALTER TABLE accounts ADD COLUMN customName TEXT")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_categories_seedKey ON categories(seedKey)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_accounts_seedKey ON accounts(seedKey)")

        db.query("SELECT id, name FROM categories").use { cursor ->
            val idIdx = cursor.getColumnIndex("id")
            val nameIdx = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                val name = cursor.getString(nameIdx)
                val key = DefaultCategories.seedKeyForName(name)
                if (key != null) {
                    db.execSQL(
                        "UPDATE categories SET seedKey = ?, customName = NULL WHERE id = ?",
                        arrayOf<Any?>(key, id),
                    )
                } else {
                    db.execSQL(
                        "UPDATE categories SET customName = ? WHERE id = ?",
                        arrayOf<Any?>(name, id),
                    )
                }
            }
        }

        db.query("SELECT id, name FROM accounts").use { cursor ->
            val idIdx = cursor.getColumnIndex("id")
            val nameIdx = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                val name = cursor.getString(nameIdx)
                val key = DefaultAccounts.seedKeyForName(name)
                if (key != null) {
                    db.execSQL(
                        "UPDATE accounts SET seedKey = ?, customName = NULL WHERE id = ?",
                        arrayOf<Any?>(key, id),
                    )
                } else {
                    db.execSQL(
                        "UPDATE accounts SET customName = ? WHERE id = ?",
                        arrayOf<Any?>(name, id),
                    )
                }
            }
        }
    }
}

/**
 * v2 → v3: recurring.anchorDay, the day of month the schedule is anchored on. Existing rows get
 * the day the app derived from their dates until now, so no schedule changes on upgrade.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE recurring ADD COLUMN anchorDay INTEGER")
        db.query("SELECT id, startDate, nextDate FROM recurring").use { cursor ->
            val idIdx = cursor.getColumnIndex("id")
            val startIdx = cursor.getColumnIndex("startDate")
            val nextIdx = cursor.getColumnIndex("nextDate")
            while (cursor.moveToNext()) {
                val anchor = RecurrenceCalculator.derivedAnchorDay(
                    LocalDate.parse(cursor.getString(startIdx)),
                    LocalDate.parse(cursor.getString(nextIdx)),
                )
                db.execSQL(
                    "UPDATE recurring SET anchorDay = ? WHERE id = ?",
                    arrayOf<Any?>(anchor, cursor.getLong(idIdx)),
                )
            }
        }
    }
}

/**
 * v3 → v4: recurring.endsOn, the final charge of a plan cancelled with one charge still due.
 * No plan had one before, so every row starts with none.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE recurring ADD COLUMN endsOn TEXT")
    }
}

/**
 * v4 → v5: recurring.finalAmountMinor, the final charge's own amount. v4 wrote that amount over
 * the plan's price, so an ending plan whose price differs from its latest price point gets the
 * price back and keeps the charge's amount here instead.
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE recurring ADD COLUMN finalAmountMinor INTEGER")
        db.execSQL(
            """
            UPDATE recurring SET
                finalAmountMinor = amountMinor,
                amountMinor = (
                    SELECT p.amountMinor FROM recurring_price_points p
                    WHERE p.recurringId = recurring.id ORDER BY p.since DESC LIMIT 1
                )
            WHERE endsOn IS NOT NULL AND EXISTS (
                SELECT 1 FROM recurring_price_points p
                WHERE p.recurringId = recurring.id
                  AND p.since = (SELECT MAX(q.since) FROM recurring_price_points q WHERE q.recurringId = recurring.id)
                  AND p.currency = recurring.currency
                  AND p.amountMinor != recurring.amountMinor
            )
            """.trimIndent(),
        )
    }
}

/**
 * v6 ties an inbox item to the movement it stands for, so a duplicate check never offers the same
 * movement twice. Items handled before v6 stay untied: their link was never recorded.
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE inbox_items ADD COLUMN transactionId INTEGER")
    }
}

/**
 * v7 links a refund (an income row) to the expense it gives back. Every row starts unlinked: the
 * app never guessed which expense an earlier refund was for.
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN refundOf INTEGER")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_refundOf` ON `transactions` (`refundOf`)")
    }
}

/**
 * v8 remembers the recurring payment suggestions the user dismissed or created a plan from.
 * Nothing was dismissed before, so the table starts empty.
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `recurring_suggestion_dismissals` " +
                "(`key` TEXT NOT NULL, `dismissedOn` TEXT NOT NULL, PRIMARY KEY(`key`))",
        )
    }
}

val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE transactions ADD COLUMN chargedAmountMinor INTEGER")
        db.execSQL("ALTER TABLE transactions ADD COLUMN chargedCurrency TEXT")
    }
}

/** Every existing account counts in Today's accounts total until the user turns it off. */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE accounts ADD COLUMN includeInTotal INTEGER NOT NULL DEFAULT 1")
    }
}
