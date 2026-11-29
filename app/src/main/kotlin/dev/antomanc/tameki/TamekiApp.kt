package dev.antomanc.tameki

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.antomanc.tameki.capture.InboxNotifier
import dev.antomanc.tameki.capture.captureModule
import dev.antomanc.tameki.core.data.di.dataModule
import dev.antomanc.tameki.core.model.coroutines.runCatchingCancellable
import dev.antomanc.tameki.core.model.privacy.BalanceReveal
import dev.antomanc.tameki.feature.activity.activityModule
import dev.antomanc.tameki.feature.aibridge.aibridgeModule
import dev.antomanc.tameki.feature.home.homeModule
import dev.antomanc.tameki.feature.insights.insightsModule
import dev.antomanc.tameki.feature.settings.settingsModule
import dev.antomanc.tameki.feature.subscriptions.subscriptionsModule
import dev.antomanc.tameki.scan.mlkit.scanModule
import dev.antomanc.tameki.widget.widgetModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import dev.antomanc.tameki.widget.WidgetRefresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class TamekiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@TamekiApp)
            modules(appModules)
        }
        val koin = org.koin.core.context.GlobalContext.get()
        WidgetRefresher.start(
            context = this,
            scope = appScope,
            transactions = koin.get(),
            budgets = koin.get(),
            recurrings = koin.get(),
            rates = koin.get(),
        )
        // A capture handled in the app (confirmed, dismissed, compared) leaves the notification
        // too, so its Add never acts on something already decided.
        val inboxNotifier: InboxNotifier = koin.get()
        // Best effort: a failed read only leaves the notification as it was, never the app down.
        appScope.launch { runCatchingCancellable { inboxNotifier.follow() } }
        val balanceReveal: BalanceReveal = koin.get()
        // The process, not a screen: ON_STOP fires only once every activity is in the background
        // (and not on rotation), so tab switches keep revealed balances while reopening masks them.
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) = balanceReveal.hide()
            },
        )
    }

    /** Lives as long as the process: app-wide observers (the widget refresher) run here. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    companion object {
        val appModules = listOf(
            dataModule,
            scanModule,
            captureModule,
            appModule,
            homeModule,
            activityModule,
            subscriptionsModule,
            insightsModule,
            settingsModule,
            aibridgeModule,
            widgetModule,
        )
    }
}
