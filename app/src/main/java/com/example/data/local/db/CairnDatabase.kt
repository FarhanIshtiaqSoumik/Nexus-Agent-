package com.example.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        ProviderModelEntity::class,
        ProviderStatusEntity::class,
        MemoryItemEntity::class,
        AuthorizedFileEntity::class,
        ScheduledTaskEntity::class,
        TaskRunEntity::class,
        EmailDraftMappingEntity::class,
        ActivityLogEntity::class,
        UsageRecordEntity::class,
        ConnectorStateEntity::class,
    ],
    version = 1,
    exportSchema = false
)
abstract class CairnDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun providerModelDao(): ProviderModelDao
    abstract fun providerStatusDao(): ProviderStatusDao
    abstract fun memoryDao(): MemoryDao
    abstract fun authorizedFileDao(): AuthorizedFileDao
    abstract fun scheduledTaskDao(): ScheduledTaskDao
    abstract fun activityLogDao(): ActivityLogDao
    abstract fun usageRecordDao(): UsageRecordDao
    abstract fun connectorStateDao(): ConnectorStateDao

    companion object {
        fun build(context: Context): CairnDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                CairnDatabase::class.java,
                "cairn.db"
            ).build()
        }
    }
}
