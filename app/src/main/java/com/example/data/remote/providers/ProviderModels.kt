package com.example.data.remote.providers

import com.example.core.error.AppError
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import com.example.data.local.db.ProviderId
import com.example.data.local.db.ProviderModelEntity
import com.example.data.local.prefs.EffortMode
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.Response
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

@Serializable
data class SourceCitation(
    val title: String,
    val url: String,
    val accessedAtEpochMs: Long,
    val publishedDate: String? = null,
    val snippet: String? = null,
    val fetchSucceeded: Boolean = true,
)

@Serializable
data class ToolCallRequest(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

@Serializable
data class ToolExecutionRecord(
    val callId: String,
    val toolName: String,
    val targetSummary: String,
    val success: Boolean,
    val resultSummary: String,
    val errorCode: String? = null,
)

data class AgentToolDefinition(
    val name: String,
    val description: String,
    val parametersSchema: JsonObject,
)

enum class InternalTurnRole {
    SYSTEM,
    USER,
    ASSISTANT,
    TOOL
}

data class InternalChatMessage(
    val role: InternalTurnRole,
    val content: String,
    val toolCalls: List<ToolCallRequest> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
)

data class ProviderChatRequest(
    val providerId: ProviderId,
    val modelId: String,
    val apiKey: String,
    val messages: List<InternalChatMessage>,
    val tools: List<AgentToolDefinition> = emptyList(),
    val effortMode: EffortMode = EffortMode.BALANCED,
    val enableGeminiGrounding: Boolean = false,
)

data class ProviderQuotaInfo(
    val providerId: ProviderId,
    val reportedAtEpochMs: Long,
    val label: String?,
    val usageUsd: Double? = null,
    val limitUsd: Double? = null,
    val remainingUsd: Double? = null,
    val isFreeTier: Boolean? = null,
    val note: String? = null,
)

data class ModelTestResult(
    val modelId: String,
    val verifiedAtEpochMs: Long,
    val sampleReply: String,
    val inputTokens: Int?,
    val outputTokens: Int?,
)

sealed interface ProviderStreamEvent {
    data class TextDelta(val delta: String) : ProviderStreamEvent
    data class Completed(
        val fullText: String,
        val toolCalls: List<ToolCallRequest>,
        val inputTokens: Int?,
        val outputTokens: Int?,
        val reportedCostUsd: Double?,
        val citations: List<SourceCitation> = emptyList(),
        val finishReason: String? = null,
    ) : ProviderStreamEvent
    data class Failed(val error: AppError, val partialText: String = "") : ProviderStreamEvent
}

interface AiProviderAdapter {
    val providerId: ProviderId
    suspend fun fetchModels(apiKey: String): AppResult<List<ProviderModelEntity>>
    suspend fun testModel(apiKey: String, modelId: String): AppResult<ModelTestResult>
    fun streamChat(request: ProviderChatRequest): Flow<ProviderStreamEvent>
    suspend fun fetchQuota(apiKey: String): AppResult<ProviderQuotaInfo?>
}

object ProviderHttpErrorMapper {
    fun mapHttpError(
        providerId: ProviderId,
        response: Response,
        rawBody: String,
    ): AppError {
        val code = response.code
        val retryAfter = response.header("Retry-After")?.toLongOrNull()
            ?: response.header("x-ratelimit-reset-requests")?.filter { it.isDigit() }?.toLongOrNull()
        val lower = rawBody.lowercase()

        val errorCode = when (code) {
            401 -> AppErrorCode.PROVIDER_KEY_INVALID
            402 -> AppErrorCode.PROVIDER_BILLING_REQUIRED
            403 -> when {
                lower.contains("api key not valid") ||
                    lower.contains("invalid api key") ||
                    lower.contains("api_key_invalid") -> AppErrorCode.PROVIDER_KEY_INVALID
                lower.contains("billing") || lower.contains("credit") -> AppErrorCode.PROVIDER_BILLING_REQUIRED
                else -> AppErrorCode.PROVIDER_ACCESS_DENIED
            }
            404 -> AppErrorCode.PROVIDER_MODEL_UNAVAILABLE
            429 -> when {
                lower.contains("insufficient_quota") ||
                    lower.contains("credit balance") ||
                    lower.contains("billing") -> AppErrorCode.PROVIDER_BILLING_REQUIRED
                else -> AppErrorCode.PROVIDER_RATE_LIMITED
            }
            400 -> when {
                lower.contains("api key not valid") || lower.contains("api_key_invalid") -> AppErrorCode.PROVIDER_KEY_INVALID
                lower.contains("context") || lower.contains("token") && lower.contains("limit") -> AppErrorCode.CONTEXT_TOO_LARGE
                lower.contains("tool") || lower.contains("function") && lower.contains("not supported") -> AppErrorCode.PROVIDER_CAPABILITY_UNSUPPORTED
                else -> AppErrorCode.PROVIDER_RESPONSE_INVALID
            }
            413 -> AppErrorCode.CONTEXT_TOO_LARGE
            in 500..599 -> AppErrorCode.NET_SERVICE_UNAVAILABLE
            else -> AppErrorCode.UNKNOWN_ERROR
        }

        val overrideMsg = if (errorCode == AppErrorCode.PROVIDER_RATE_LIMITED && retryAfter != null) {
            "${providerId.displayName} rate limit reached. Try again in ~${retryAfter}s or select another model."
        } else null

        return AppError.from(
            code = errorCode,
            overrideMessage = overrideMsg,
            httpStatus = code,
            retryAfterSeconds = retryAfter,
            rawDetails = "HTTP $code from ${providerId.displayName}: $rawBody"
        )
    }

    fun mapThrowable(providerId: ProviderId, t: Throwable): AppError {
        return when (t) {
            is SSLException -> AppError.from(AppErrorCode.NET_TLS_ERROR, rawDetails = t.message)
            is SocketTimeoutException, is InterruptedIOException -> AppError.from(
                AppErrorCode.NET_TIMEOUT,
                rawDetails = "${providerId.displayName} timeout: ${t.message}"
            )
            is UnknownHostException -> AppError.from(
                AppErrorCode.NET_OFFLINE,
                rawDetails = "${providerId.displayName} DNS error: ${t.message}"
            )
            else -> AppError.from(
                AppErrorCode.UNKNOWN_ERROR,
                rawDetails = "${providerId.displayName}: ${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }
}
