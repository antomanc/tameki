package dev.antomanc.tameki.core.data

import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.data.backup.AutoBackupWorker
import dev.antomanc.tameki.core.data.backup.BackupServiceImpl
import dev.antomanc.tameki.core.data.backup.InMemoryBackupPasswordStore
import dev.antomanc.tameki.core.data.settings.SettingsRepositoryImpl
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.entity.Account
import dev.antomanc.tameki.core.model.entity.AccountType
import dev.antomanc.tameki.core.model.repository.BackupPasswordStore
import dev.antomanc.tameki.core.model.repository.BackupService
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.annotation.Config

@Config(sdk = [34])
class AutoBackupWorkerTest : DbTestRule() {
    private lateinit var settings: SettingsRepositoryImpl
    private lateinit var passwordStore: InMemoryBackupPasswordStore
    private lateinit var backup: BackupServiceImpl
    private val eur = CurrencyCode("EUR")
    private val clock = Clock.fixed(Instant.parse("2026-11-18T12:00:00Z"), ZoneOffset.UTC)

    @Before
    fun init() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        settings = testSettings()
        passwordStore = InMemoryBackupPasswordStore()
        backup = BackupServiceImpl(context, db, settings, passwordStore)
        runCatching { stopKoin() }
        startKoin {
            modules(
                module {
                    single<BackupService> { backup }
                    single<BackupPasswordStore> { passwordStore }
                    single<Clock> { clock }
                },
            )
        }
    }

    @After
    fun tearDownKoin() {
        runCatching { stopKoin() }
    }

    @Test
    fun writesEncryptedBackupAndRecordsSuccess() = runTest {
        accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val folder = File(context.cacheDir, "auto_backups").also { it.mkdirs() }
        // Configured directly, not through scheduleAutoBackup: that enqueues the periodic work,
        // which the test WorkManager starts at once, and a second worker running beside this one
        // is not what this test checks.
        passwordStore.save("secret".toCharArray())
        settings.setAutoBackupFolderUri(folder.toURI().toString())

        val worker = TestListenableWorkerBuilder<AutoBackupWorker>(context).build()
        val result = worker.doWork()
        assertThat(result).isEqualTo(ListenableWorker.Result.success())

        val files = folder.listFiles { f -> f.name.endsWith(".tameki") }?.toList().orEmpty()
        assertThat(files).hasSize(1)
        assertThat(files.single().name).contains("tameki-autobackup-")
        assertThat(settings.observeAutoBackupLastSuccessAt().first()).isEqualTo(Instant.parse("2026-11-18T12:00:00Z"))
        assertThat(settings.observeAutoBackupLastFailureAt().first()).isNull()
    }

    @Test
    fun overlappingRunsEachWriteTheirOwnCopy() = runTest {
        accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        val folder = File(context.cacheDir, "auto_backups_overlap").also { it.mkdirs() }
        passwordStore.save("secret".toCharArray())
        settings.setAutoBackupFolderUri(folder.toURI().toString())

        // Several runs at once: none may delete another's export under it.
        val results = (1..RUNS).map {
            async(Dispatchers.Default) { TestListenableWorkerBuilder<AutoBackupWorker>(context).build().doWork() }
        }.awaitAll()

        assertThat(results.toSet()).containsExactly(ListenableWorker.Result.success())
        assertThat(folder.listFiles { f -> f.name.endsWith(".tameki") }?.toList().orEmpty()).hasSize(1)
        assertThat(context.cacheDir.listFiles { f -> f.name.startsWith("auto_backup_") && f.isFile }.orEmpty()).isEmpty()
    }

    private companion object {
        const val RUNS = 8
    }

    @Test
    fun lostFolderPermissionRecordsFailure() = runTest {
        accounts.upsert(Account(name = "Card", currency = eur, type = AccountType.CARD))
        passwordStore.save("secret".toCharArray())
        settings.setAutoBackupFolderUri("content://com.android.externalstorage.documents/tree/primary%3ALost")

        val worker = TestListenableWorkerBuilder<AutoBackupWorker>(context).build()
        val result = worker.doWork()
        assertThat(result).isEqualTo(ListenableWorker.Result.failure())
        assertThat(settings.observeAutoBackupLastFailureAt().first()).isNotNull()
        assertThat(settings.observeAutoBackupLastFailureReason().first()).contains("permission")
    }
}
