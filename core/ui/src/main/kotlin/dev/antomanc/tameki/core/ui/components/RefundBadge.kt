package dev.antomanc.tameki.core.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.antomanc.tameki.core.ui.R

/**
 * A journal row that is a linked refund. It gives back part of an expense instead of earning
 * money, so the row says so: «Refund · Zalando». [expenseTitle] is null when the expense is gone
 * (the link is kept until the user unlinks it): the row still says «Refund».
 */
data class RefundBadge(val expenseTitle: String?)

/** The row's meta line with the refund label in front, joined like the rest of the meta. */
@Composable
fun refundMeta(badge: RefundBadge?, meta: String?): String? {
    if (badge == null) return meta
    val label = badge.expenseTitle?.let { stringResource(R.string.ui_refund_of, it) }
        ?: stringResource(R.string.ui_refund)
    return listOfNotNull(label, meta?.takeIf { it.isNotBlank() }).joinToString(" · ")
}
