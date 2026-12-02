package com.example.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE isArchived = 0 ORDER BY isPinned DESC, updatedAt DESC")
    fun observeActiveConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE isArchived = 1 ORDER BY updatedAt DESC")
    fun observeArchivedConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observeConversation(id: String): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun getConversation(id: String): ConversationEntity?

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    suspend fun getAllConversations(): List<ConversationEntity>

    @Query(
        """
        SELECT DISTINCT c.* FROM conversations c
        LEFT JOIN messages m ON c.id = m.conversationId
        WHERE c.title LIKE '%' || :query || '%' OR m.content LIKE '%' || :query || '%'
        ORDER BY c.isPinned DESC, c.updatedAt DESC
        """
    )
    fun searchConversations(query: String): Flow<List<ConversationEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(conversation: ConversationEntity)

    @Query("UPDATE conversations SET draftInputText = :draft, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateDraft(id: String, draft: String, updatedAt: Long)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM conversations")
    suspend fun deleteAll()
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeMessages(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    suspend fun getMessages(conversationId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun getMessage(id: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE status IN ('SENDING', 'STREAMING')")
    suspend fun getInFlightMessages(): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: MessageEntity)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ProviderModelDao {
    @Query("SELECT * FROM provider_models ORDER BY isFavorite DESC, displayName ASC")
    fun observeAllModels(): Flow<List<ProviderModelEntity>>

    @Query("SELECT * FROM provider_models WHERE providerId = :providerId ORDER BY isFavorite DESC, displayName ASC")
    fun observeModelsForProvider(providerId: String): Flow<List<ProviderModelEntity>>

    @Query("SELECT * FROM provider_models WHERE providerId = :providerId")
    suspend fun getModelsForProvider(providerId: String): List<ProviderModelEntity>

    @Query("SELECT * FROM provider_models WHERE providerId = :providerId AND modelId = :modelId LIMIT 1")
    suspend fun getModel(providerId: String, modelId: String): ProviderModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(models: List<ProviderModelEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(model: ProviderModelEntity)

    @Query("UPDATE provider_models SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("DELETE FROM provider_models WHERE providerId = :providerId AND isManual = 0")
    suspend fun clearDiscoveredForProvider(providerId: String)

    @Query("DELETE FROM provider_models WHERE providerId = :providerId")
    suspend fun deleteAllForProvider(providerId: String)
}

@Dao
interface ProviderStatusDao {
    @Query("SELECT * FROM provider_statuses")
    fun observeAll(): Flow<List<ProviderStatusEntity>>

    @Query("SELECT * FROM provider_statuses WHERE providerId = :providerId")
    suspend fun get(providerId: String): ProviderStatusEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(status: ProviderStatusEntity)

    @Query("DELETE FROM provider_statuses")
    suspend fun clearAll()
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memory_items WHERE status = 'APPROVED' ORDER BY updatedAt DESC")
    fun observeApprovedMemories(): Flow<List<MemoryItemEntity>>

    @Query("SELECT * FROM memory_items WHERE status = 'PENDING_SUGGESTION' ORDER BY createdAt DESC")
    fun observePendingSuggestions(): Flow<List<MemoryItemEntity>>

    @Query("SELECT * FROM memory_items WHERE status = 'APPROVED'")
    suspend fun getApprovedMemories(): List<MemoryItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MemoryItemEntity)

    @Query("DELETE FROM memory_items WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM memory_items")
    suspend fun deleteAll()
}

@Dao
interface AuthorizedFileDao {
    @Query("SELECT * FROM authorized_files ORDER BY lastOpenedAt DESC")
    fun observeAll(): Flow<List<AuthorizedFileEntity>>

    @Query("SELECT * FROM authorized_files WHERE uriString = :uriString")
    suspend fun get(uriString: String): AuthorizedFileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(file: AuthorizedFileEntity)

    @Query("DELETE FROM authorized_files WHERE uriString = :uriString")
    suspend fun deleteByUri(uriString: String)

    @Query("DELETE FROM authorized_files")
    suspend fun deleteAll()
}

@Dao
interface ScheduledTaskDao {
    @Query("SELECT * FROM scheduled_tasks ORDER BY COALESCE(nextRunAt, 9223372036854775807) ASC")
    fun observeTasks(): Flow<List<ScheduledTaskEntity>>

    @Query("SELECT * FROM scheduled_tasks")
    suspend fun getAllTasks(): List<ScheduledTaskEntity>

    @Query("SELECT * FROM scheduled_tasks WHERE id = :id")
    suspend fun getTask(id: String): ScheduledTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: ScheduledTaskEntity)

    @Query("DELETE FROM scheduled_tasks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM task_runs WHERE taskId = :taskId ORDER BY startedAt DESC")
    fun observeRuns(taskId: String): Flow<List<TaskRunEntity>>

    @Query("SELECT * FROM task_runs ORDER BY startedAt DESC LIMIT 50")
    fun observeRecentRuns(): Flow<List<TaskRunEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRun(run: TaskRunEntity)

    @Query("SELECT * FROM email_draft_mappings WHERE taskId = :taskId ORDER BY updatedAt DESC")
    fun observeEmailMappings(taskId: String): Flow<List<EmailDraftMappingEntity>>

    @Query("SELECT * FROM email_draft_mappings WHERE taskId = :taskId AND messageId = :messageId LIMIT 1")
    suspend fun getEmailMapping(taskId: String, messageId: String): EmailDraftMappingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEmailMapping(mapping: EmailDraftMappingEntity)
}

@Dao
interface ActivityLogDao {
    @Query("SELECT * FROM activity_logs ORDER BY timestamp DESC LIMIT 500")
    fun observeRecent(): Flow<List<ActivityLogEntity>>

    @Query("SELECT * FROM activity_logs WHERE conversationId = :conversationId ORDER BY timestamp DESC")
    fun observeForConversation(conversationId: String): Flow<List<ActivityLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: ActivityLogEntity)

    @Query("DELETE FROM activity_logs")
    suspend fun deleteAll()
}

@Dao
interface UsageRecordDao {
    @Query("SELECT * FROM usage_records ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<UsageRecordEntity>>

    @Query("SELECT * FROM usage_records WHERE conversationId = :conversationId ORDER BY timestamp DESC")
    fun observeForConversation(conversationId: String): Flow<List<UsageRecordEntity>>

    @Query("SELECT COALESCE(SUM(estimatedCostUsd), 0.0) FROM usage_records WHERE timestamp >= :sinceEpochMs")
    suspend fun sumCostSince(sinceEpochMs: Long): Double

    @Query("SELECT COALESCE(SUM(inputTokens + outputTokens), 0) FROM usage_records WHERE timestamp >= :sinceEpochMs")
    suspend fun sumTokensSince(sinceEpochMs: Long): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: UsageRecordEntity)

    @Query("DELETE FROM usage_records")
    suspend fun deleteAll()
}

@Dao
interface ConnectorStateDao {
    @Query("SELECT * FROM connector_states")
    fun observeAll(): Flow<List<ConnectorStateEntity>>

    @Query("SELECT * FROM connector_states WHERE connectorId = :connectorId")
    suspend fun get(connectorId: String): ConnectorStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: ConnectorStateEntity)

    @Query("DELETE FROM connector_states")
    suspend fun deleteAll()
}
