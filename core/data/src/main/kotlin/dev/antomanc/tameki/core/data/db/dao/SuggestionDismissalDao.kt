package dev.antomanc.tameki.core.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.antomanc.tameki.core.data.db.entity.SuggestionDismissalEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SuggestionDismissalDao {
    @Query("SELECT `key` FROM recurring_suggestion_dismissals")
    fun observeKeys(): Flow<List<String>>

    @Query("SELECT * FROM recurring_suggestion_dismissals ORDER BY `key`")
    suspend fun getAll(): List<SuggestionDismissalEntity>

    @Upsert
    suspend fun upsert(entity: SuggestionDismissalEntity)

    @Query("DELETE FROM recurring_suggestion_dismissals WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM recurring_suggestion_dismissals")
    suspend fun deleteAll()
}
