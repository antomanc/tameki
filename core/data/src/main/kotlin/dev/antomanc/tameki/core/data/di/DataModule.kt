package dev.antomanc.tameki.core.data.di

import dev.antomanc.tameki.core.data.backup.AutoBackupWorker
import dev.antomanc.tameki.core.data.backup.BackupServiceImpl
import dev.antomanc.tameki.core.data.backup.KeystoreBackupPasswordStore
import dev.antomanc.tameki.core.data.csv.CsvServiceImpl
import dev.antomanc.tameki.core.data.db.TamekiDatabase
import dev.antomanc.tameki.core.data.exchange.FrankfurterExchangeRates
import dev.antomanc.tameki.core.data.reminder.AutoLogProcessor
import dev.antomanc.tameki.core.data.reminder.ReminderSchedulerImpl
import dev.antomanc.tameki.core.data.reminder.RenewalReminderWorker
import dev.antomanc.tameki.core.data.repository.AccountRepositoryImpl
import dev.antomanc.tameki.core.data.repository.BudgetRepositoryImpl
import dev.antomanc.tameki.core.data.repository.CategoryRepositoryImpl
import dev.antomanc.tameki.core.data.repository.GoalRepositoryImpl
import dev.antomanc.tameki.core.data.repository.InboxRepositoryImpl
import dev.antomanc.tameki.core.data.repository.RoomInboxLedger
import dev.antomanc.tameki.core.model.capture.InboxLedger
import dev.antomanc.tameki.core.data.repository.ReceiptRepositoryImpl
import dev.antomanc.tameki.core.data.repository.RecurringRepositoryImpl
import dev.antomanc.tameki.core.data.repository.TransactionRepositoryImpl
import dev.antomanc.tameki.core.data.seed.DatabaseSeeder
import dev.antomanc.tameki.core.data.settings.SettingsRepositoryImpl
import dev.antomanc.tameki.core.data.snooze.InsightSnoozeRepositoryImpl
import dev.antomanc.tameki.core.model.money.ExchangeRates
import dev.antomanc.tameki.core.model.repository.AccountRepository
import dev.antomanc.tameki.core.model.repository.AutoLogger
import dev.antomanc.tameki.core.model.repository.BackupPasswordStore
import dev.antomanc.tameki.core.model.repository.BackupService
import dev.antomanc.tameki.core.model.repository.BudgetRepository
import dev.antomanc.tameki.core.model.repository.CategoryRepository
import dev.antomanc.tameki.core.model.repository.CsvService
import dev.antomanc.tameki.core.model.repository.GoalRepository
import dev.antomanc.tameki.core.model.repository.InsightSnoozeRepository
import dev.antomanc.tameki.core.model.repository.InboxRepository
import dev.antomanc.tameki.core.model.repository.ReceiptRepository
import dev.antomanc.tameki.core.model.repository.RecurringRepository
import dev.antomanc.tameki.core.model.repository.ReminderScheduler
import dev.antomanc.tameki.core.model.repository.SettingsRepository
import dev.antomanc.tameki.core.model.repository.TransactionRepository
import dev.antomanc.tameki.core.data.repository.RecurringSuggestionRepositoryImpl
import dev.antomanc.tameki.core.model.recurring.RecurringSuggestionScanner
import dev.antomanc.tameki.core.model.recurring.RecurringSuggestionScans
import dev.antomanc.tameki.core.model.repository.RecurringSuggestionRepository
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.dsl.workerOf
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.bind
import org.koin.dsl.module

/** Room, DataStore, WorkManager workers and every repository/service behind a domain interface. */
val dataModule = module {
    single { DatabaseSeeder() }
    single {
        TamekiDatabase.build(androidContext(), seeder = get())
    }
    single { get<TamekiDatabase>().accountDao() }
    single { get<TamekiDatabase>().categoryDao() }
    single { get<TamekiDatabase>().transactionDao() }
    single { get<TamekiDatabase>().receiptDao() }
    single { get<TamekiDatabase>().recurringDao() }
    single { get<TamekiDatabase>().budgetDao() }
    single { get<TamekiDatabase>().goalDao() }
    single { get<TamekiDatabase>().inboxDao() }
    single { get<TamekiDatabase>().exchangeRateDao() }

    single { Clock.systemDefaultZone() }

    singleOf(::AccountRepositoryImpl) bind AccountRepository::class
    singleOf(::CategoryRepositoryImpl) bind CategoryRepository::class
    single {
        TransactionRepositoryImpl(get(), get())
    } bind TransactionRepository::class
    singleOf(::RecurringRepositoryImpl) bind RecurringRepository::class
    singleOf(::BudgetRepositoryImpl) bind BudgetRepository::class
    singleOf(::GoalRepositoryImpl) bind GoalRepository::class
    singleOf(::ReceiptRepositoryImpl) bind ReceiptRepository::class
    singleOf(::InboxRepositoryImpl) bind InboxRepository::class
    single<InboxLedger> { RoomInboxLedger(get(), get()) }
    single { SettingsRepositoryImpl(androidContext()) } bind SettingsRepository::class
    single<InsightSnoozeRepository> { InsightSnoozeRepositoryImpl(androidContext()) }
    single<RecurringSuggestionRepository> {
        RecurringSuggestionRepositoryImpl(androidContext(), get<TamekiDatabase>().suggestionDismissalDao())
    }
    single {
        RecurringSuggestionScanner(
            transactions = get(),
            recurrings = get(),
            suggestions = get(),
            clock = get(),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            dispatcher = Dispatchers.Default,
        )
    } bind RecurringSuggestionScans::class

    single { FrankfurterExchangeRates(get(), clock = get()) } bind ExchangeRates::class
    single<BackupPasswordStore> { KeystoreBackupPasswordStore(androidContext()) }
    single<BackupService> {
        BackupServiceImpl(androidContext(), get(), get(), get(), suggestions = get())
    }
    single<CsvService> { CsvServiceImpl(get(), get(), get(), get(), get()) }
    single { ReminderSchedulerImpl(androidContext()) } bind ReminderScheduler::class
    single { AutoLogProcessor(get()) } bind AutoLogger::class

    workerOf(::RenewalReminderWorker)
    workerOf(::AutoBackupWorker)
}
