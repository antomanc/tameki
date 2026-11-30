package dev.antomanc.tameki.core.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.LocalDate

/**
 * A recurring payment pattern the user dismissed or turned into a plan: its
 * `RecurringCandidate.key` and the day it was decided. Detection never offers that key again.
 */
@Entity(tableName = "recurring_suggestion_dismissals")
data class SuggestionDismissalEntity(
    @PrimaryKey val key: String,
    val dismissedOn: LocalDate,
)
