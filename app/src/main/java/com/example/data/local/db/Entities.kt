package com.example.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class ProviderId(val displayName: String, val keyConsoleUrl: String, val dashboardUrl: String) {
    GROQ(
        displayName = "Groq",
        keyConsoleUrl = "https://console.groq.com/keys",
        dashboardUrl = "https://console.groq.com/settings/limits"
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        keyConsoleUrl = "https://openrouter.ai/settings/keys",
        dashboardUrl = "https://openrouter.ai/activity"
    ),
    GEMINI(
        displayName = "Google Gemini",
        keyConsoleUrl = "https://aistudio.google.com/apikey",
        dashboardUrl = "https://aistudio.google.com/usage"
    )
}

enum class ModelVerificationStatus {
    LISTED,
    TESTED_OK,
    TEST_FAILED,
    UNKNOWN
}

enum class MessageRole {
    USER,
    ASSISTANT,
    TOOL,
    SYSTEM_NOTICE
}

enum class MessageStatus {
    SENDING,
    STREAMING,
    WAITING_APPROVAL,
    COMPLETED,
    STOPPED,
    INTERRUPTED,
    FAILED
}

enum class MemoryStatus {
    APPROVED,
    PENDING_SUGGESTION
}

enum class MemoryScope {
    GLOBAL,
    CONVERSATION
}

enum class TaskRecurrence {
    DAILY,
    WEEKDAYS,
    WEEKLY,
    ONCE
}

enum class MissedRunPolicy {
    ASK,
    SKIP,
    RUN_WHEN_AVAILABLE
}

enum class ScheduledTaskStatus {
    UPCOMING,
    PAUSED,
    COMPLETED,
    MISSED,
    FAILED,
    UNCERTAIN
}

enum class TaskRunOutcome {
    SUCCESS,
    SKIPPED,
    MISSED,
    FAILED,
    UNCERTAIN,
    BLOCKED_OFFLINE,
    BLOCKED_PERMISSION
}

enum class EmailClassification {
    CLIENT_REPLY,
    OTP_SKIPPED,
    PROMO_SKIPPED,
    AUTOMATED_SKIPPED,
    UNCERTAIN
}

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isTemporary: Boolean = false,
    val activeProviderId: String? = null,
    val activeModelId: String? = null,
    val summaryText: String? = null,
    val summaryUpToMessageId: String? = null,
    val draftInputText: String = "",
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId"), Index("createdAt")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val status: String,
    val providerId: String? = null,
    val modelId: String? = null,
    val effortMode: String? = null,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val estimatedCostUsd: Double? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val errorRecovery: String? = null,
    val errorDetails: String? = null,
    val citationsJson: String? = null,
    val toolCallsJson: String? = null,
    val attachmentsJson: String? = null,
    val createdAt: Long,
)

@Entity(tableName = "provider_models", indices = [Index("providerId")])
data class ProviderModelEntity(
    @PrimaryKey val id: String, // "$providerId::$modelId"
    val providerId: String,
    val modelId: String,
    val displayName: String,
    val contextWindow: Int? = null,
    val supportsTools: Boolean? = null,
    val supportsVision: Boolean? = null,
    val isFree: Boolean? = null,
    val inputPricePerMillion: Double? = null,
    val outputPricePerMillion: Double? = null,
    val pricingTimestamp: Long? = null,
    val pricingUnit: String? = "USD / 1M tokens",
    val status: String = ModelVerificationStatus.LISTED.name,
    val lastVerifiedAt: Long? = null,
    val testErrorReason: String? = null,
    val isFavorite: Boolean = false,
    val isManual: Boolean = false,
    val fetchedAt: Long,
)

@Entity(tableName = "provider_statuses")
data class ProviderStatusEntity(
    @PrimaryKey val providerId: String,
    val isConnected: Boolean = false,
    val lastVerifiedAt: Long? = null,
    val catalogLastRefreshedAt: Long? = null,
    val lastErrorCode: String? = null,
    val lastErrorMessage: String? = null,
)

@Entity(tableName = "memory_items", indices = [Index("status"), Index("updatedAt")])
data class MemoryItemEntity(
    @PrimaryKey val id: String,
    val content: String,
    val category: String,
    val sourceDescription: String,
    val scope: String = MemoryScope.GLOBAL.name,
    val conversationId: String? = null,
    val status: String = MemoryStatus.APPROVED.name,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "authorized_files")
data class AuthorizedFileEntity(
    @PrimaryKey val uriString: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastKnownModified: Long,
    val lastKnownHash: String,
    val isPersistableWrite: Boolean,
    val lastOpenedAt: Long,
)

@Entity(tableName = "scheduled_tasks")
data class ScheduledTaskEntity(
    @PrimaryKey val id: String,
    val title: String,
    val description: String,
    val connectorId: String,
    val accountEmail: String? = null,
    val authorizedActionsJson: String,
    val scheduleHour: Int,
    val scheduleMinute: Int,
    val timezoneId: String,
    val recurrence: String = TaskRecurrence.DAILY.name,
    val maxItemsPerRun: Int = 10,
    val autoDraftApproved: Boolean = false,
    val missedRunPolicy: String = MissedRunPolicy.ASK.name,
    val status: String = ScheduledTaskStatus.UPCOMING.name,
    val nextRunAt: Long?,
    val lastRunAt: Long? = null,
    val lastResultSummary: String? = null,
    val lastErrorCode: String? = null,
    val rulesJson: String = "{}",
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "task_runs",
    foreignKeys = [
        ForeignKey(
            entity = ScheduledTaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("taskId"), Index("startedAt")]
)
data class TaskRunEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val scheduledFor: Long,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val outcome: String,
    val summary: String,
    val inspectedCount: Int = 0,
    val draftedCount: Int = 0,
    val skippedCount: Int = 0,
    val uncertainCount: Int = 0,
    val detailsJson: String? = null,
    val errorCode: String? = null,
)

@Entity(tableName = "email_draft_mappings", indices = [Index("taskId"), Index("threadId")])
data class EmailDraftMappingEntity(
    @PrimaryKey val id: String, // "$taskId::$messageId"
    val taskId: String,
    val messageId: String,
    val threadId: String,
    val draftId: String? = null,
    val subjectRedacted: String,
    val senderLabel: String,
    val classification: String,
    val status: String, // DRAFT_CREATED, SKIPPED, UNCERTAIN, USER_OVERRIDDEN
    val updatedAt: Long,
)

@Entity(tableName = "activity_logs", indices = [Index("timestamp"), Index("connectorId")])
data class ActivityLogEntity(
    @PrimaryKey val id: String,
    val timestamp: Long,
    val conversationId: String? = null,
    val taskId: String? = null,
    val connectorId: String,
    val toolName: String,
    val targetSummary: String,
    val approvalStatus: String,
    val outcome: String,
    val errorCode: String? = null,
    val safeDetails: String? = null,
)

@Entity(tableName = "usage_records", indices = [Index("timestamp"), Index("providerId"), Index("conversationId")])
data class UsageRecordEntity(
    @PrimaryKey val id: String,
    val timestamp: Long,
    val conversationId: String? = null,
    val providerId: String,
    val modelId: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val estimatedCostUsd: Double? = null,
    val pricingTimestamp: Long? = null,
    val isEstimated: Boolean = false,
)

@Entity(tableName = "connector_states")
data class ConnectorStateEntity(
    @PrimaryKey val connectorId: String,
    val status: String,
    val accountIdentity: String? = null,
    val grantedScopesJson: String = "[]",
    val lastUsedAt: Long? = null,
    val lastErrorCode: String? = null,
    val lastErrorMessage: String? = null,
)
