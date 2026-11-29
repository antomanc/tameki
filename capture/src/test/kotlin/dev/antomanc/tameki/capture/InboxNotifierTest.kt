package dev.antomanc.tameki.capture

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.antomanc.tameki.core.model.CurrencyCode
import dev.antomanc.tameki.core.model.Money
import dev.antomanc.tameki.core.model.TamekiIntents
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.entity.TransactionDraft
import dev.antomanc.tameki.core.model.entity.TransactionSource
import dev.antomanc.tameki.core.model.repository.InboxRepository
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InboxNotifierTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val eur = CurrencyCode("EUR")
    private val inbox = MemoryInbox()

    @Before
    fun grant() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private suspend fun capture(): Long = inbox.upsert(
        InboxItem(
            draft = TransactionDraft(amount = Money(1_250, eur), merchant = "ESSELUNGA SPA"),
            origin = TransactionSource.NOTIFICATION,
            rawText = "Pagamento di 12,50 EUR presso ESSELUNGA SPA",
            receivedAt = Instant.parse("2026-11-18T09:00:00Z"),
        ),
    )

    private fun posted(): Notification? =
        shadowOf(manager).getNotification(InboxNotifier.NOTIFICATION_ID)

    private fun Notification.text(): String = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    private fun Notification.actionTitles(): List<String> = actions.map { it.title.toString() }

    @Test
    fun aLikelyDuplicateSaysSoAndTradesAddForCompareOnThatCapture() = runTest {
        val item = capture()
        val notifier = InboxNotifier(app, inbox)

        notifier.refresh(item to InboxAcceptOutcome.LikelyDuplicate(transactionId = 4))

        val notification = checkNotNull(posted())
        assertThat(notification.text()).isEqualTo(app.getString(R.string.capture_inbox_duplicate))
        assertThat(notification.actionTitles()).containsExactly(
            app.getString(R.string.capture_action_compare),
            app.getString(R.string.capture_action_dismiss),
        ).inOrder()
        for (intent in listOf(notification.contentIntent, notification.actions.first().actionIntent)) {
            val opened = shadowOf(intent).savedIntent
            assertThat(shadowOf(intent).isActivityIntent).isTrue()
            assertThat(opened.getStringExtra(TamekiIntents.EXTRA_OPEN)).isEqualTo(TamekiIntents.OPEN_INBOX)
            assertThat(opened.getLongExtra(TamekiIntents.EXTRA_INBOX_ITEM, -1L)).isEqualTo(item)
        }
    }

    @Test
    fun anOrdinaryCaptureOffersAddAndATapOpensTheInbox() = runTest {
        capture()
        InboxNotifier(app, inbox).refresh()

        val notification = checkNotNull(posted())
        assertThat(notification.text()).isEqualTo(app.getString(R.string.capture_inbox_summary_one))
        assertThat(notification.actionTitles()).containsExactly(
            app.getString(R.string.capture_action_add),
            app.getString(R.string.capture_action_dismiss),
        ).inOrder()
        val opened = shadowOf(notification.contentIntent).savedIntent
        assertThat(opened.getStringExtra(TamekiIntents.EXTRA_OPEN)).isEqualTo(TamekiIntents.OPEN_INBOX)
        assertThat(opened.hasExtra(TamekiIntents.EXTRA_INBOX_ITEM)).isFalse()
    }

    @Test
    fun aRebuildForANewCaptureKeepsTheReasonWhileTheBlockedOneIsOnTop() = runTest {
        val blocked = capture()
        val notifier = InboxNotifier(app, inbox)
        notifier.refresh(blocked to InboxAcceptOutcome.LikelyDuplicate(transactionId = 4))

        notifier.refresh()

        assertThat(checkNotNull(posted()).text()).isEqualTo(app.getString(R.string.capture_inbox_duplicate))
    }

    @Test
    fun resolvingTheCaptureInTheAppUpdatesOrCancelsAShownNotification() = runTest {
        val first = capture()
        val second = capture()
        val notifier = InboxNotifier(app, inbox)
        notifier.refresh(second to InboxAcceptOutcome.LikelyDuplicate(transactionId = 4))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { notifier.follow() }

        // «Already recorded» in the app: the compared capture leaves the notification.
        inbox.setStatus(second, InboxStatus.DISMISSED)
        val updated = checkNotNull(posted())
        assertThat(updated.text()).isEqualTo(app.getString(R.string.capture_inbox_summary_one))
        assertThat(updated.actionTitles().first()).isEqualTo(app.getString(R.string.capture_action_add))
        assertThat(shadowOf(updated.contentIntent).savedIntent.hasExtra(TamekiIntents.EXTRA_INBOX_ITEM)).isFalse()

        // The last one is confirmed in the app: nothing is left to show.
        inbox.setStatus(first, InboxStatus.ACCEPTED)
        assertThat(posted()).isNull()
    }

    @Test
    fun aNotificationTheUserSwipedAwayIsNotBroughtBack() = runTest {
        val first = capture()
        capture()
        val notifier = InboxNotifier(app, inbox)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { notifier.follow() }

        inbox.setStatus(first, InboxStatus.DISMISSED)

        assertThat(posted()).isNull()
    }

    /** Newest first, like the DAO; every write emits, like Room's invalidation. */
    private class MemoryInbox : InboxRepository {
        private val items = MutableStateFlow<List<InboxItem>>(emptyList())

        override fun observe(status: InboxStatus?): Flow<List<InboxItem>> =
            items.map { list -> list.filter { status == null || it.status == status }.sortedByDescending { it.id } }

        override suspend fun get(id: Long): InboxItem? = items.value.firstOrNull { it.id == id }

        override suspend fun upsert(item: InboxItem): Long {
            val id = if (item.id == 0L) (items.value.maxOfOrNull { it.id } ?: 0L) + 1 else item.id
            items.value = items.value.filter { it.id != id } + item.copy(id = id)
            return id
        }

        override suspend fun setStatus(id: Long, status: InboxStatus) {
            items.value = items.value.map { if (it.id == id) it.copy(status = status) else it }
        }
    }
}
