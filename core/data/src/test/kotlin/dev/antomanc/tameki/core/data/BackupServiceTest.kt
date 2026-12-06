package dev.antomanc.tameki.core.data

import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.backup.BackupCrypto
import dev.antomanc.tameki.core.data.backup.BackupServiceImpl
import dev.antomanc.tameki.core.data.backup.InMemoryBackupPasswordStore
import dev.antomanc.tameki.core.data.db.entity.ReceiptEntity
import dev.antomanc.tameki.core.data.db.entity.TransactionEntity
import dev.antomanc.tameki.core.data.settings.SettingsRepositoryImpl
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.entity.Cycle
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.entity.CycleUnit
import dev.antomanc.tameki.core.model.entity.Recurring
import dev.antomanc.tameki.core.model.entity.RecurringType
import dev.antomanc.tameki.core.model.entity.Transaction
import dev.antomanc.tameki.core.model.entity.TransactionKind
import dev.antomanc.tameki.core.model.entity.Worth
import java.io.File
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.zip.ZipInputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

class BackupServiceTest : DbTestRule() {
    private lateinit var settings: SettingsRepositoryImpl
    private lateinit var passwordStore: InMemoryBackupPasswordStore
    private lateinit var backup: BackupServiceImpl
    private val eur = CurrencyCode("EUR")
    private val password = "correct horse battery".toCharArray()

    @Before
    fun initBackup() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        settings = testSettings()
        passwordStore = InMemoryBackupPasswordStore()
        backup = BackupServiceImpl(context, db, settings, passwordStore)
    }

    @Test
    fun linkedInboxItemsSurviveARoundTripAndATieToAMissingMovementIsDropped() = runTest {
        val accountId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val booked = transactions.upsert(
            Transaction(
                kind = TransactionKind.EXPENSE,
                amount = Money(1_250, eur),
                accountId = accountId,
                merchant = "ESSELUNGA SPA",
                occurredAt = LocalDateTime.of(2026, 11, 18, 10, 0),
            ),
        )
        fun capture(status: InboxStatus, linkedTo: Long?) = InboxItem(
            draft = TransactionDraft(amount = Money(1_250, eur), merchant = "ESSELUNGA SPA"),
            origin = TransactionSource.NOTIFICATION,
            rawText = "",
            receivedAt = Instant.parse("2026-11-18T09:00:00Z"),
            status = status,
            transactionId = linkedTo,
        )
        val accepted = inbox.upsert(capture(InboxStatus.ACCEPTED, booked))
        val dismissed = inbox.upsert(capture(InboxStatus.DISMISSED, booked))
        // Written straight to storage: an older build could leave a tie to a deleted movement.
        val dangling = inbox.upsert(capture(InboxStatus.DISMISSED, 999L))

        val file = File(context.cacheDir, "inbox-links.tameki")
        backup.export(file, password)
        db.inboxDao().deleteAll()
        db.transactionDao().deleteAll()
        backup.import(file, password)

        assertThat(inbox.get(accepted)?.transactionId).isEqualTo(booked)
        assertThat(inbox.get(accepted)?.status).isEqualTo(InboxStatus.ACCEPTED)
        assertThat(inbox.get(dismissed)?.transactionId).isEqualTo(booked)
        assertThat(inbox.get(dangling)?.transactionId).isNull()
        assertThat(inbox.get(dangling)?.status).isEqualTo(InboxStatus.DISMISSED)
        assertThat(inbox.linkedTransactionIds()).containsExactly(booked)
    }

    @Test
    fun roundTripExportWipeImport() = runTest {
        val accountId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        transactions.upsert(
            Transaction(
                kind = TransactionKind.EXPENSE,
                amount = Money(1_299L, eur),
                accountId = accountId,
                merchant = "Esselunga",
                note = "latte",
                tags = setOf("food"),
                occurredAt = LocalDateTime.of(2026, 11, 18, 13, 5),
            ),
        )

        val file = File(context.cacheDir, "roundtrip.tameki")
        backup.export(file, password)

        db.transactionDao().deleteAllTags()
        db.transactionDao().deleteAllSplits()
        db.transactionDao().deleteAll()
        db.accountDao().deleteAll()
        assertThat(transactions.observe().first()).isEmpty()

        backup.import(file, password)

        val restoredAccounts = accounts.observeAll(includeArchived = true).first()
        assertThat(restoredAccounts.map { it.name }).contains("Card")
        val restoredTx = transactions.observe().first()
        assertThat(restoredTx).hasSize(1)
        assertThat(restoredTx.single().merchant).isEqualTo("Esselunga")
        assertThat(restoredTx.single().amount.minor).isEqualTo(1_299L)
        assertThat(restoredTx.single().tags).containsExactly("food")
    }

    @Test
    fun actualChargeSurvivesRestore() = runTest {
        val card = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val original = Transaction(
            kind = TransactionKind.EXPENSE,
            amount = Money(1000, CurrencyCode("USD")),
            chargedAmount = Money(930, eur),
            accountId = card,
            occurredAt = LocalDateTime.of(2026, 11, 18, 12, 0),
        )
        val id = transactions.upsert(original)
        val file = File(context.cacheDir, "actual-charge.tameki")
        backup.export(file, password)
        transactions.delete(id)
        backup.import(file, password)
        assertThat(transactions.get(id)).isEqualTo(original.copy(id = id))
    }

    @Test
    fun aRestoredChargeInTheWrongCurrencyIsDroppedAndTheRestoreGoesOn() = runTest {
        val card = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val usd = CurrencyCode("USD")
        fun row(chargedMinor: Long, chargedCurrency: String, merchant: String) = TransactionEntity(
            kind = TransactionKind.EXPENSE.name,
            amountMinor = 1_000,
            currency = usd.value,
            accountId = card,
            merchant = merchant,
            occurredAt = LocalDateTime.of(2026, 11, 18, 12, 0),
            chargedAmountMinor = chargedMinor,
            chargedCurrency = chargedCurrency,
        )
        // Written straight to storage: an edited file or an older build could carry these pairs.
        val good = db.transactionDao().upsert(row(930, "EUR", "Good"))
        val wrongCurrency = db.transactionDao().upsert(row(810, "GBP", "Wrong currency"))
        val sameAsOriginal = db.transactionDao().upsert(row(930, "USD", "Same as original"))
        val file = File(context.cacheDir, "bad-charge.tameki")
        backup.export(file, password)
        db.transactionDao().deleteAll()
        backup.import(file, password)

        assertThat(transactions.get(good)?.chargedAmount).isEqualTo(Money(930, eur))
        assertThat(transactions.get(wrongCurrency)?.chargedAmount).isNull()
        assertThat(transactions.get(wrongCurrency)?.amount).isEqualTo(Money(1_000, usd))
        assertThat(transactions.get(sameAsOriginal)?.chargedAmount).isNull()
        assertThat(transactions.observe().first()).hasSize(3)
    }

    @Test
    fun aRefundKeepsItsLinkThroughARestore() = runTest {
        val accountId = accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val expenseId = transactions.upsert(
            Transaction(
                kind = TransactionKind.EXPENSE,
                amount = Money(8_000L, eur),
                accountId = accountId,
                merchant = "Zalando",
                occurredAt = LocalDateTime.of(2026, 10, 5, 12, 0),
            ),
        )
        val refundId = transactions.upsert(
            Transaction(
                kind = TransactionKind.INCOME,
                amount = Money(3_000L, eur),
                accountId = accountId,
                occurredAt = LocalDateTime.of(2026, 11, 2, 9, 0),
                refundOf = expenseId,
            ),
        )
        val file = File(context.cacheDir, "refund.tameki")
        backup.export(file, password)
        db.transactionDao().deleteAll()

        backup.import(file, password)

        assertThat(transactions.get(refundId)?.refundOf).isEqualTo(expenseId)
        assertThat(transactions.get(expenseId)?.refundOf).isNull()
    }

    @Test
    fun wrongPasswordFailsCleanly() = runTest {
        accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val file = File(context.cacheDir, "badpass.tameki")
        backup.export(file, password)

        val before = accounts.observeAll(includeArchived = true).first()
        try {
            backup.import(file, "wrong-password".toCharArray())
            throw AssertionError("expected WrongPasswordException")
        } catch (_: BackupCrypto.WrongPasswordException) {
            // expected
        }
        val after = accounts.observeAll(includeArchived = true).first()
        assertThat(after).isEqualTo(before)
    }

    @Test
    fun truncatedBackupReportsCorruptedNotWrongPassword() {
        val encrypted = BackupCrypto.encrypt("hello".toByteArray(), password)
        val truncated = encrypted.copyOf(10)
        try {
            BackupCrypto.decrypt(truncated, password)
            throw AssertionError("expected InvalidBackupException")
        } catch (e: BackupCrypto.InvalidBackupException) {
            assertThat(e.message).isEqualTo("corrupted file")
        } catch (_: BackupCrypto.WrongPasswordException) {
            throw AssertionError("truncated file must not look like wrong password")
        }
    }

    @Test
    fun roundTripKeepsTheDayASubscriptionWasRated() = runTest {
        val ratedOn = LocalDate.of(2026, 9, 1)
        recurring.upsert(
            Recurring(
                type = RecurringType.SUBSCRIPTION,
                name = "Netflix",
                amount = Money(1_399L, eur),
                cycle = Cycle(1, CycleUnit.MONTH),
                startDate = LocalDate.of(2025, 1, 1),
                nextDate = LocalDate.of(2026, 12, 1),
                worth = Worth.LOVE,
                worthRatedOn = ratedOn,
            ),
        )
        val file = File(context.cacheDir, "rating.tameki")
        backup.export(file, password)

        db.recurringDao().deleteAllPricePoints()
        db.recurringDao().deleteAll()

        backup.import(file, password)

        val restored = recurring.observeAll().first().single()
        assertThat(restored.worth).isEqualTo(Worth.LOVE)
        assertThat(restored.worthRatedOn).isEqualTo(ratedOn)
    }

    /** On the 31st, now on 30 Apr: the stored anchor (31) is not what the dates alone would give (30). */
    private fun anchoredOn31st(start: LocalDate) = Recurring(
        type = RecurringType.BILL,
        name = "Affitto",
        amount = Money(65_000L, eur),
        cycle = Cycle(1, CycleUnit.MONTH),
        startDate = start,
        nextDate = LocalDate.of(2027, 4, 30),
        anchorDay = 31,
    )

    @Test
    fun roundTripKeepsTheAnchorDay() = runTest {
        recurring.upsert(anchoredOn31st(start = LocalDate.of(2026, 1, 10)))
        val file = File(context.cacheDir, "anchor.tameki")
        backup.export(file, password)

        db.recurringDao().deleteAllPricePoints()
        db.recurringDao().deleteAll()

        backup.import(file, password)

        assertThat(recurring.observeAll().first().single().anchorDay).isEqualTo(31)
    }

    @Test
    fun roundTripKeepsTheFinalChargeOfAnEndingPlan() = runTest {
        val finalDay = LocalDate.of(2027, 4, 30)
        val plan = anchoredOn31st(start = LocalDate.of(2026, 1, 10))
        val finalAmount = Money(plan.amount.minor + 200, plan.amount.currency)
        recurring.upsert(plan.copy(endsOn = finalDay, finalAmount = finalAmount))
        val file = File(context.cacheDir, "ending.tameki")
        backup.export(file, password)
        db.recurringDao().deleteAllPricePoints()
        db.recurringDao().deleteAll()

        backup.import(file, password)

        val restored = recurring.observeAll().first().single()
        assertThat(restored.endsOn).isEqualTo(finalDay)
        assertThat(restored.finalAmount).isEqualTo(finalAmount)
        assertThat(restored.amount).isEqualTo(plan.amount)
    }

    @Test
    fun anOldBackupWithoutAnAnchorGetsTheDerivedOne() = runTest {
        recurring.upsert(anchoredOn31st(start = LocalDate.of(2026, 1, 31)))
        val file = File(context.cacheDir, "old-anchor.tameki")
        backup.export(file, password)
        // Rewrite the backup as an app without anchors wrote it: no anchorDay field at all.
        val oldFile = File(context.cacheDir, "old-anchor-stripped.tameki")
        oldFile.writeBytes(withDataJson(file) { it.replace(Regex(",?\"anchorDay\":\\d+"), "") })
        assertThat(dataJsonOf(oldFile)).doesNotContain("anchorDay")

        db.recurringDao().deleteAllPricePoints()
        db.recurringDao().deleteAll()

        backup.import(oldFile, password)

        // Start on the 31st, next on 30 Apr (the 31st clamped): the plan stays on the 31st.
        assertThat(recurring.observeAll().first().single().anchorDay).isEqualTo(31)
    }

    @Test
    fun anOldBackupWithoutSuggestionDismissalsRestoresWithNone() = runTest {
        val file = File(context.cacheDir, "old-suggestions.tameki")
        backup.export(file, password)
        val oldFile = File(context.cacheDir, "old-suggestions-stripped.tameki")
        oldFile.writeBytes(withDataJson(file) { it.replace(",\"suggestionDismissals\":[]", "") })
        assertThat(dataJsonOf(oldFile)).doesNotContain("suggestionDismissals")
        db.suggestionDismissalDao().upsert(
            dev.antomanc.tameki.core.data.db.entity.SuggestionDismissalEntity(
                "fitlab|1|3900|EUR", LocalDate.of(2026, 11, 20),
            ),
        )

        backup.import(oldFile, password)

        assertThat(db.suggestionDismissalDao().getAll()).isEmpty()
    }

    @Test
    fun anAccountLeftOutOfTheTotalStaysOutAfterARoundTrip() = runTest {
        accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        accounts.upsert(Account(name = "Savings", currency = eur, type = AccountType.SAVINGS, includeInTotal = false))
        val file = File(context.cacheDir, "include-in-total.tameki")
        backup.export(file, password)
        db.accountDao().deleteAll()

        backup.import(file, password)

        val restored = accounts.observeAll(includeArchived = true).first().associate { it.name to it.includeInTotal }
        assertThat(restored).containsAtLeast("Card", true, "Savings", false)
    }

    @Test
    fun anOldBackupWithoutIncludeInTotalCountsEveryAccount() = runTest {
        accounts.upsert(Account(name = "Savings", currency = eur, type = AccountType.SAVINGS, includeInTotal = false))
        val file = File(context.cacheDir, "old-include.tameki")
        backup.export(file, password)
        val oldFile = File(context.cacheDir, "old-include-stripped.tameki")
        oldFile.writeBytes(withDataJson(file) { it.replace(Regex(",?\"includeInTotal\":(true|false)"), "") })
        assertThat(dataJsonOf(oldFile)).doesNotContain("includeInTotal")
        db.accountDao().deleteAll()

        backup.import(oldFile, password)

        assertThat(accounts.observeAll(includeArchived = true).first().map { it.includeInTotal }).doesNotContain(false)
    }

    private fun dataJsonOf(backupFile: File): String {
        val zip = BackupCrypto.decrypt(backupFile.readBytes(), password)
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            var entry = input.nextEntry
            while (entry != null) {
                if (entry.name == "data.json") return input.readBytes().toString(Charsets.UTF_8)
                entry = input.nextEntry
            }
        }
        throw AssertionError("data.json missing")
    }

    /** The backup at [backupFile] with its data.json rewritten by [edit], re-encrypted. */
    private fun withDataJson(backupFile: File, edit: (String) -> String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("data.json"))
            zip.write(edit(dataJsonOf(backupFile)).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return BackupCrypto.encrypt(out.toByteArray(), password)
    }

    @Test
    fun importWritesAnEncryptedPreRestoreSnapshotOfTheOldData() = runTest {
        val oldId = accounts.upsert(Account(name = "Old card", currency = eur, type = AccountType.CARD))
        val file = File(context.cacheDir, "snapshot-source.tameki")
        backup.export(file, password)

        // The account is about to be replaced; the automatic snapshot must still carry it.
        accounts.upsert(Account(id = oldId, name = "Renamed", currency = eur, type = AccountType.CARD))
        backup.import(file, password)

        val snapshot = File(context.filesDir, "pre-restore").listFiles()
            ?.filter { it.name.startsWith("pre-restore-") }
            ?.maxByOrNull { it.lastModified() }
        assertThat(snapshot).isNotNull()
        val zipBytes = BackupCrypto.decrypt(requireNotNull(snapshot).readBytes(), password)
        var dataJson: String? = null
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "data.json") dataJson = zip.readBytes().toString(Charsets.UTF_8)
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        assertThat(dataJson).isNotNull()
        assertThat(dataJson!!).contains("Renamed")
    }

    @Test
    fun missingReceiptImageDoesNotReuseExistingFile() = runTest {
        accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        // Image path that does not exist → export omits receipt bytes from the zip.
        db.receiptDao().upsert(
            ReceiptEntity(
                id = 42,
                imagePath = File(context.cacheDir, "missing-source.jpg").absolutePath,
                rawText = null,
                createdAt = Instant.parse("2026-11-18T12:00:00Z"),
            ),
        )
        val file = File(context.cacheDir, "no-image.tameki")
        backup.export(file, password)

        db.receiptDao().deleteAllItems()
        db.receiptDao().deleteAll()
        db.accountDao().deleteAll()

        val receiptsDir = File(context.filesDir, "receipts").also { it.mkdirs() }
        val stale = File(receiptsDir, "42.jpg")
        stale.writeText("STALE_IMAGE")

        backup.import(file, password)

        val restored = db.receiptDao().get(42)
        assertThat(restored).isNotNull()
        assertThat(restored!!.imagePath).isEmpty()
        assertThat(stale.readText()).isEqualTo("STALE_IMAGE")
    }
}
