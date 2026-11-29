package dev.antomanc.tameki.capture

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.antomanc.tameki.core.model.TamekiIntents
import dev.antomanc.tameki.core.model.entity.InboxItem
import dev.antomanc.tameki.core.model.entity.InboxStatus
import dev.antomanc.tameki.core.model.repository.InboxRepository
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * User-visible "Inbox" notification summarizing PENDING items with Add / Dismiss actions.
 */
class InboxNotifier(
    private val context: Context,
    private val inbox: InboxRepository,
) {
    fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.capture_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.capture_channel_description)
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * The last capture whose Add was refused, and why. Kept while it waits, so a rebuild for
     * another reason (a new capture, an item handled in the app) keeps saying why instead of
     * offering an Add that would be refused again.
     */
    @Volatile
    private var lastBlocked: Pair<Long, InboxAcceptOutcome>? = null

    /**
     * Rebuilds the notification. [blocked] names a capture whose Add was refused (an invalid
     * transfer, or a likely duplicate) and why: while it is still the one the actions act on, the
     * text says so instead of the summary, so the tap is never silent. A likely duplicate also
     * trades Add for Compare, and the tap opens the comparison for that capture.
     */
    suspend fun refresh(blocked: Pair<Long, InboxAcceptOutcome>? = null) {
        ensureChannel()
        if (blocked != null) lastBlocked = blocked
        val pending = inbox.observe(InboxStatus.PENDING).first()
        if (lastBlocked?.first?.let { id -> pending.none { it.id == id } } == true) lastBlocked = null
        if (pending.isEmpty()) {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            return
        }
        val head = pending.first()
        val headBlock = lastBlocked?.takeIf { it.first == head.id }?.second
        val duplicate = headBlock is InboxAcceptOutcome.LikelyDuplicate
        val reason = when (headBlock) {
            is InboxAcceptOutcome.InvalidTransfer -> context.transferProblemText(headBlock.problem)
            is InboxAcceptOutcome.LikelyDuplicate -> context.getString(R.string.capture_inbox_duplicate)
            else -> null
        }
        val summary = reason ?: if (pending.size == 1) {
            context.getString(R.string.capture_inbox_summary_one)
        } else {
            context.getString(R.string.capture_inbox_summary_many, pending.size)
        }
        // Its own request code when it carries an item: an updated PendingIntent may keep old
        // extras, and a plain tap must never open the comparison of a capture already resolved.
        val openApp = if (duplicate) {
            openAppPending(compareItemId = head.id, requestCode = 4)
        } else {
            openAppPending(compareItemId = null, requestCode = 0)
        }
        val dismiss = actionPending(InboxActionReceiver.ACTION_DISMISS, head, requestCode = 2)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
        // A reason may not fit one line; the expanded style shows all of it.
        if (reason != null) builder.setStyle(NotificationCompat.BigTextStyle().bigText(reason))
        builder
            .setSmallIcon(dev.antomanc.tameki.core.data.R.drawable.ic_stat_tameki)
            .setContentTitle(context.getString(R.string.capture_inbox_title))
            .setContentText(summary)
            .setContentIntent(openApp)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setNumber(pending.size)
        if (duplicate) {
            // Add would be refused again: the one useful step is the side-by-side comparison.
            val compare = openAppPending(compareItemId = head.id, requestCode = 3)
            builder.addAction(0, context.getString(R.string.capture_action_compare), compare)
        } else {
            builder.addAction(0, context.getString(R.string.capture_action_add), actionPending(InboxActionReceiver.ACTION_ADD, head, requestCode = 1))
        }
        val notification = builder
            .addAction(0, context.getString(R.string.capture_action_dismiss), dismiss)
            .build()

        // Without POST_NOTIFICATIONS the item still waits in the in-app list; only the alert is skipped.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    /**
     * Keeps a notification on screen in step with the inbox: when a capture is handled in the
     * app (accepted, dismissed, compared), the notification drops it, or goes away with the last
     * one. A notification the user swiped away is never brought back. Runs for the process's life.
     */
    suspend fun follow() {
        inbox.observe(InboxStatus.PENDING)
            .map { items -> items.map { it.id } }
            .distinctUntilChanged()
            .collect { if (isShowing()) refresh() }
    }

    private fun isShowing(): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.activeNotifications.any { it.id == NOTIFICATION_ID }
    }

    private fun openAppPending(compareItemId: Long?, requestCode: Int): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        Intent().setClassName(context.packageName, MAIN_ACTIVITY).apply {
            putExtra(TamekiIntents.EXTRA_OPEN, TamekiIntents.OPEN_INBOX)
            if (compareItemId != null) putExtra(TamekiIntents.EXTRA_INBOX_ITEM, compareItemId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun actionPending(action: String, item: InboxItem, requestCode: Int): PendingIntent {
        val intent = Intent(context, InboxActionReceiver::class.java).apply {
            this.action = action
            putExtra(InboxActionReceiver.EXTRA_ITEM_ID, item.id)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val CHANNEL_ID: String = "detected_payments"
        const val NOTIFICATION_ID: Int = 41001
        private const val MAIN_ACTIVITY: String = "dev.antomanc.tameki.MainActivity"
    }
}
