package dev.antomanc.tameki.core.model.entity

import dev.antomanc.tameki.core.model.Money
import java.time.LocalDate

enum class CycleUnit {
    DAY,
    WEEK,
    MONTH,
    YEAR,
}

/** Every [every] [unit], e.g. every 3 MONTH or every 2 WEEK. */
data class Cycle(
    val every: Int,
    val unit: CycleUnit,
) {
    init {
        require(every > 0) { "Cycle.every must be positive" }
    }
}

enum class RecurringType {
    SUBSCRIPTION,
    BILL,
    INCOME,
}

enum class RecurringStatus {
    ACTIVE,
    TRIAL,
    PAUSED,
    CANCELLED,
}

/** User "is it worth it?" rating; null means not rated yet. */
enum class Worth {
    LOVE,
    OK,
    RARELY,
    UNUSED,
}


data class PricePoint(
    val amount: Money,
    val since: LocalDate,
)

/**
 * Subscription, bill or recurring income.
 * [sharedWith] > 1 splits the normalized cost so roommate/family plans don't inflate insights.
 * [annualAlternative] is the known yearly plan price — insights never invent one.
 * [worthRatedOn] is the day the current [worth] was given; see `SubscriptionReview` for the age
 * after which the rating is considered stale. Null when the rating predates the date column.
 * [anchorDay] is the day of month the monthly and yearly schedule is anchored on: a plan anchored
 * on the 31st renews on 30 April and 28/29 February, then on the 31st again. Null means "not set
 * yet" (imports, old backups); `RecurrenceCalculator.anchorDay` then derives it from the dates,
 * and every write to the database stores the derived value.
 * [endsOn] is the last charge of a plan the user cancelled while one more charge was still due:
 * the schedule stops after it and the plan closes once it has passed. Null for every other plan.
 * [finalAmount] is that last charge's amount when it differs from the plan's price; the price
 * itself ([amount], [priceHistory]) stays the plan's, so reactivating brings it back unchanged.
 * Null whenever [endsOn] is.
 */
data class Recurring(
    val id: Long = 0L,
    val type: RecurringType,
    val name: String,
    val amount: Money,
    val cycle: Cycle,
    val startDate: LocalDate,
    val nextDate: LocalDate,
    val trialEndsOn: LocalDate? = null,
    val status: RecurringStatus = RecurringStatus.ACTIVE,
    val accountId: Long? = null,
    val categoryId: Long? = null,
    val cancelUrl: String? = null,
    val note: String? = null,
    val worth: Worth? = null,
    val worthRatedOn: LocalDate? = null,
    val remindDaysBefore: Int = 2,
    val autoLog: Boolean = false,
    val priceHistory: List<PricePoint> = emptyList(),
    val annualAlternative: Money? = null,
    val brandKey: String? = null,
    val sharedWith: Int = 1,
    val anchorDay: Int? = null,
    val endsOn: LocalDate? = null,
    val finalAmount: Money? = null,
) {
    init {
        require(sharedWith >= 1) { "sharedWith must be >= 1" }
        require(anchorDay == null || anchorDay in 1..31) { "anchorDay must be in 1..31" }
    }
}
