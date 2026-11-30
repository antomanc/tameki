package dev.antomanc.tameki.core.ui.navigation

import kotlinx.serialization.Serializable

/**
 * Type-safe navigation routes. They live in core:ui so features never depend on each other:
 * a feature takes its arguments as a route and the app owns the NavHost.
 */
@Serializable
data object HomeRoute

@Serializable
data class ActivityRoute(
    val openInbox: Boolean = false,
    /** Pre-applied category facet when a bar or insight opens the journal. */
    val categoryId: Long? = null,
    /** Pre-applied account facet when tapping an account card on Today. */
    val accountId: Long? = null,
    /** The capture whose «Same payment?» comparison to open, from the inbox notification. */
    val compareInboxId: Long? = null,
    /** Selected statement day, in journal time. Opens the 30 days ending on this date. */
    val statementEpochDay: Long? = null,
)

@Serializable
data object SubscriptionsRoute

@Serializable
data class InsightsRoute(val openBudget: Boolean = false)

@Serializable
data object SettingsRoute

@Serializable
data object BalanceCheckRoute

@Serializable
data object AiBridgeRoute

/** FAB long-press → scan a receipt. Wired as a TODO destination until the capture flow lands. */
@Serializable
data object ScanReceiptRoute

/** FAB long-press → paste AI JSON. Wired as a TODO destination until the AI bridge flow lands. */
@Serializable
data object PasteFromAiRoute

/** FAB long-press / Recurring tab → create a recurring payment. */
@Serializable
data object NewRecurringRoute

@Serializable
data class RecurringDetailRoute(val id: Long)

/**
 * [id] null means create. [fromSuggestion] is a `RecurringCandidate.key` whose charges prefill a
 * new plan (the «Possible recurring» card).
 */
@Serializable
data class EditRecurringRoute(
    val id: Long? = null,
    val fromSuggestion: String? = null,
    val suggestionRevision: String? = null,
)

@Serializable
data object SubscriptionsReviewRoute
