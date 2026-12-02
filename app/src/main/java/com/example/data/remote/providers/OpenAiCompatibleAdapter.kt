package com.example.data.remote.providers

import com.example.core.error.AppError
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import com.example.data.local.db.ModelVerificationStatus
import com.example.data.local.db.ProviderId
import com.example.data.local.db.ProviderModelEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader

class OpenAiCompatibleAdapter(
    override val providerId: ProviderId,
    private val baseUrl: String,
    private val client: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : AiProviderAdapter {

    init {
        require(providerId == ProviderId.GROQ || providerId == ProviderId.OPENROUTER)
    }

    override suspend fun fetchModels(apiKey: String): AppResult<List<ProviderModelEntity>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "${baseUrl.trimEnd('/')}/models"
                val requestBuilder = Request.Builder()
                    .url(url)
                    .get()
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")

                if (providerId == ProviderId.OPENROUTER) {
                    requestBuilder.header("X-Title", "Agenty Android Agent")
                }

                client.newCall(requestBuilder.build()).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext AppResult.Failure(
                            ProviderHttpErrorMapper.mapHttpError(providerId, response, bodyStr)
                        )
                    }
                    parseCatalog(bodyStr)
                }
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                AppResult.Failure(ProviderHttpErrorMapper.mapThrowable(providerId, ex))
            }
        }

    private fun parseCatalog(bodyStr: String): AppResult<List<ProviderModelEntity>> {
        val now = System.currentTimeMillis()
        return runCatching {
            val root = json.parseToJsonElement(bodyStr).jsonObject
            val data = root["data"]?.jsonArray
                ?: return AppResult.Failure(
                    AppError.from(AppErrorCode.PROVIDER_RESPONSE_INVALID, rawDetails = "Missing 'data' array in catalog")
                )

            val models = data.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
                if (isNonChatUtilityModel(id, obj)) return@mapNotNull null

                val displayName = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: id
                val contextWindow = obj["context_length"]?.jsonPrimitive?.intOrNull
                    ?: obj["context_window"]?.jsonPrimitive?.intOrNull

                val supportedParams = obj["supported_parameters"]?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    ?.toSet()
                val supportsTools = when {
                    supportedParams != null -> supportedParams.contains("tools")
                    providerId == ProviderId.GROQ -> null // Groq /models does not reliably publish tool capability
                    else -> null
                }

                val inputModalities = obj["architecture"]?.jsonObject
                    ?.get("input_modalities")?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    ?.toSet()
                val supportsVision = inputModalities?.contains("image")

                val pricingObj = obj["pricing"]?.jsonObject
                val promptPerToken = pricingObj?.get("prompt")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                val completionPerToken = pricingObj?.get("completion")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                val inputPerM = promptPerToken?.let { it * 1_000_000.0 }
                val outputPerM = completionPerToken?.let { it * 1_000_000.0 }
                val isFree = if (inputPerM != null && outputPerM != null) {
                    inputPerM == 0.0 && outputPerM == 0.0
                } else {
                    null
                }

                ProviderModelEntity(
                    id = "${providerId.name}::$id",
                    providerId = providerId.name,
                    modelId = id,
                    displayName = displayName,
                    contextWindow = contextWindow,
                    supportsTools = supportsTools,
                    supportsVision = supportsVision,
                    isFree = isFree,
                    inputPricePerMillion = inputPerM,
                    outputPricePerMillion = outputPerM,
                    pricingTimestamp = if (inputPerM != null || outputPerM != null) now else null,
                    pricingUnit = "USD / 1M tokens",
                    status = ModelVerificationStatus.LISTED.name,
                    fetchedAt = now,
                )
            }
            AppResult.Success(models)
        }.getOrElse { ex ->
            AppResult.Failure(
                AppError.from(AppErrorCode.PROVIDER_RESPONSE_INVALID, rawDetails = "Catalog parse error: ${ex.message}")
            )
        }
    }

    private fun isNonChatUtilityModel(id: String, obj: JsonObject): Boolean {
        val lower = id.lowercase()
        if (lower.contains("whisper") || lower.contains("tts") || lower.contains("guard") ||
            lower.contains("embedding") || lower.contains("moderation")
        ) {
            return true
        }
        val outputModalities = obj["architecture"]?.jsonObject
            ?.get("output_modalities")?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
        if (outputModalities != null && !outputModalities.contains("text")) {
            return true
        }
        return false
    }

    override suspend fun testModel(apiKey: String, modelId: String): AppResult<ModelTestResult> =
        withContext(Dispatchers.IO) {
            val cleanModel = modelId.trim()
            if (cleanModel.isEmpty()) {
                return@withContext AppResult.Failure(
                    AppError.from(AppErrorCode.PROVIDER_MODEL_UNAVAILABLE, overrideMessage = "Model ID cannot be empty.")
                )
            }
            runCatching {
                val payload = buildJsonObject {
                    put("model", cleanModel)
                    put("max_tokens", 64)
                    put("stream", false)
                    put("messages", buildJsonArray {
                        add(buildJsonObject {
                            put("role", "user")
                            put("content", "Reply with OK.")
                        })
                    })
                }.toString()

                val req = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/chat/completions")
                    .post(payload.toRequestBody(JSON_MEDIA))
                    .header("Authorization", "Bearer $apiKey")
                    .header("Content-Type", "application/json")
                    .apply {
                        if (providerId == ProviderId.OPENROUTER) {
                            header("X-Title", "Agenty Android Agent")
                        }
                    }
                    .build()

                client.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext AppResult.Failure(
                            ProviderHttpErrorMapper.mapHttpError(providerId, resp, bodyStr)
                        )
                    }
                    val root = json.parseToJsonElement(bodyStr).jsonObject
                    root["error"]?.let { errEl ->
                        val msg = (errEl as? JsonObject)?.get("message")?.let {
                            (it as? JsonPrimitive)?.contentOrNull
                        } ?: errEl.toString()
                        return@withContext AppResult.Failure(
                            AppError.from(
                                AppErrorCode.PROVIDER_MODEL_UNAVAILABLE,
                                overrideMessage = msg,
                                rawDetails = bodyStr
                            )
                        )
                    }
                    val messageObj = root["choices"]?.jsonArray?.firstOrNull()
                        ?.jsonObject?.get("message")?.jsonObject
                    val reply = (messageObj?.get("content") as? JsonPrimitive)?.contentOrNull
                        ?: (messageObj?.get("reasoning") as? JsonPrimitive)?.contentOrNull
                        ?: "OK"
                    val usage = root["usage"]?.jsonObject
                    val inTok = (usage?.get("prompt_tokens") as? JsonPrimitive)?.intOrNull
                    val outTok = (usage?.get("completion_tokens") as? JsonPrimitive)?.intOrNull
                    AppResult.Success(
                        ModelTestResult(
                            modelId = cleanModel,
                            verifiedAtEpochMs = System.currentTimeMillis(),
                            sampleReply = reply.trim().ifBlank { "OK" }.take(80),
                            inputTokens = inTok,
                            outputTokens = outTok,
                        )
                    )
                }
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                AppResult.Failure(ProviderHttpErrorMapper.mapThrowable(providerId, ex))
            }
        }

    override fun streamChat(request: ProviderChatRequest): Flow<ProviderStreamEvent> = flow {
        val bodyJson = buildChatPayload(request)
        val httpReq = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/chat/completions")
            .post(bodyJson.toRequestBody(JSON_MEDIA))
            .header("Authorization", "Bearer ${request.apiKey}")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .apply {
                if (providerId == ProviderId.OPENROUTER) {
                    header("X-Title", "Agenty Android Agent")
                }
            }
            .build()

        val textBuffer = StringBuilder()
        val toolAccumulators = linkedMapOf<Int, MutableToolCall>()
        var inputTokens: Int? = null
        var outputTokens: Int? = null
        var reportedCost: Double? = null
        var finishReason: String? = null

        try {
            val call = client.newCall(httpReq)
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    emit(
                        ProviderStreamEvent.Failed(
                            ProviderHttpErrorMapper.mapHttpError(providerId, response, errBody),
                            partialText = textBuffer.toString()
                        )
                    )
                    return@flow
                }

                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (!contentType.contains("text/event-stream")) {
                    // Non-streaming JSON response fallback
                    val raw = response.body?.string().orEmpty()
                    val parsed = parseNonStreamingCompletion(raw)
                    emit(parsed)
                    return@flow
                }

                val body = response.body ?: run {
                    emit(
                        ProviderStreamEvent.Failed(
                            AppError.from(AppErrorCode.PROVIDER_RESPONSE_INVALID, rawDetails = "Empty response body")
                        )
                    )
                    return@flow
                }

                BufferedReader(body.charStream()).use { reader ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = reader.readLine() ?: break
                        if (line.isBlank() || line.startsWith(":")) continue
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data == "[DONE]") break

                        val chunk = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull()
                            ?: continue

                        // Provider mid-stream error object
                        chunk["error"]?.let { errEl ->
                            val msg = (errEl as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
                                ?: errEl.toString()
                            emit(
                                ProviderStreamEvent.Failed(
                                    AppError.from(
                                        AppErrorCode.PROVIDER_RESPONSE_INVALID,
                                        overrideMessage = msg,
                                        rawDetails = data
                                    ),
                                    partialText = textBuffer.toString()
                                )
                            )
                            return@flow
                        }

                        chunk["usage"]?.jsonObject?.let { u ->
                            u["prompt_tokens"]?.jsonPrimitive?.intOrNull?.let { inputTokens = it }
                            u["completion_tokens"]?.jsonPrimitive?.intOrNull?.let { outputTokens = it }
                            u["cost"]?.jsonPrimitive?.doubleOrNull?.let { reportedCost = it }
                        }

                        val choice = chunk["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: continue
                        choice["finish_reason"]?.jsonPrimitive?.contentOrNull?.let { finishReason = it }

                        val delta = choice["delta"]?.jsonObject ?: continue
                        val deltaContent = delta["content"]?.jsonPrimitive?.contentOrNull
                        if (!deltaContent.isNullOrEmpty()) {
                            textBuffer.append(deltaContent)
                            emit(ProviderStreamEvent.TextDelta(deltaContent))
                        }

                        delta["tool_calls"]?.jsonArray?.forEach { tcEl ->
                            val tcObj = tcEl.jsonObject
                            val idx = tcObj["index"]?.jsonPrimitive?.intOrNull ?: 0
                            val acc = toolAccumulators.getOrPut(idx) { MutableToolCall() }
                            tcObj["id"]?.jsonPrimitive?.contentOrNull?.let { acc.id = it }
                            val fn = tcObj["function"]?.jsonObject
                            fn?.get("name")?.jsonPrimitive?.contentOrNull?.let { acc.name += it }
                            fn?.get("arguments")?.jsonPrimitive?.contentOrNull?.let { acc.arguments += it }
                        }
                    }
                }

                val finalToolCalls = toolAccumulators.values
                    .filter { it.name.isNotBlank() }
                    .mapIndexed { idx, tc ->
                        ToolCallRequest(
                            id = tc.id.ifBlank { "call_$idx" },
                            name = tc.name.trim(),
                            argumentsJson = tc.arguments.ifBlank { "{}" }
                        )
                    }

                emit(
                    ProviderStreamEvent.Completed(
                        fullText = textBuffer.toString(),
                        toolCalls = finalToolCalls,
                        inputTokens = inputTokens,
                        outputTokens = outputTokens,
                        reportedCostUsd = reportedCost,
                        finishReason = finishReason
                    )
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            emit(
                ProviderStreamEvent.Failed(
                    ProviderHttpErrorMapper.mapThrowable(providerId, t),
                    partialText = textBuffer.toString()
                )
            )
        }
    }.flowOn(Dispatchers.IO)

    private fun parseNonStreamingCompletion(raw: String): ProviderStreamEvent {
        return runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: return ProviderStreamEvent.Failed(
                    AppError.from(AppErrorCode.PROVIDER_RESPONSE_INVALID, rawDetails = "Missing choices")
                )
            val msg = choice["message"]?.jsonObject
            val content = msg?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
            val calls = msg?.get("tool_calls")?.jsonArray?.mapIndexed { idx, el ->
                val obj = el.jsonObject
                val fn = obj["function"]?.jsonObject
                ToolCallRequest(
                    id = obj["id"]?.jsonPrimitive?.contentOrNull ?: "call_$idx",
                    name = fn?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty(),
                    argumentsJson = fn?.get("arguments")?.jsonPrimitive?.contentOrNull ?: "{}"
                )
            }?.filter { it.name.isNotBlank() }.orEmpty()

            val usage = root["usage"]?.jsonObject
            ProviderStreamEvent.Completed(
                fullText = content,
                toolCalls = calls,
                inputTokens = usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull,
                outputTokens = usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull,
                reportedCostUsd = usage?.get("cost")?.jsonPrimitive?.doubleOrNull,
                finishReason = choice["finish_reason"]?.jsonPrimitive?.contentOrNull
            )
        }.getOrElse { ex ->
            ProviderStreamEvent.Failed(
                AppError.from(AppErrorCode.PROVIDER_RESPONSE_INVALID, rawDetails = ex.message)
            )
        }
    }

    override suspend fun fetchQuota(apiKey: String): AppResult<ProviderQuotaInfo?> =
        withContext(Dispatchers.IO) {
            if (providerId == ProviderId.GROQ) {
                return@withContext AppResult.Failure(
                    AppError.from(
                        AppErrorCode.USAGE_UNAVAILABLE,
                        overrideMessage = "Groq does not expose account-level remaining balance via a public key endpoint. Limits apply per organization and per-response headers.",
                    )
                )
            }
            // OpenRouter /api/v1/auth/key
            runCatching {
                val req = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/auth/key")
                    .get()
                    .header("Authorization", "Bearer $apiKey")
                    .build()

                client.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext AppResult.Failure(
                            ProviderHttpErrorMapper.mapHttpError(providerId, resp, bodyStr)
                        )
                    }
                    val data = json.parseToJsonElement(bodyStr).jsonObject["data"]?.jsonObject
                        ?: return@withContext AppResult.Failure(
                            AppError.from(AppErrorCode.USAGE_UNAVAILABLE)
                        )
                    val label = data["label"]?.jsonPrimitive?.contentOrNull
                    val usage = data["usage"]?.jsonPrimitive?.doubleOrNull
                    val limit = data["limit"]?.jsonPrimitive?.doubleOrNull
                    val remaining = data["limit_remaining"]?.jsonPrimitive?.doubleOrNull
                    val isFree = data["is_free_tier"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
                    AppResult.Success(
                        ProviderQuotaInfo(
                            providerId = ProviderId.OPENROUTER,
                            reportedAtEpochMs = System.currentTimeMillis(),
                            label = label,
                            usageUsd = usage,
                            limitUsd = limit,
                            remainingUsd = remaining,
                            isFreeTier = isFree,
                            note = "Reported by OpenRouter /auth/key for this API key. Other apps using this key share the quota."
                        )
                    )
                }
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                AppResult.Failure(ProviderHttpErrorMapper.mapThrowable(providerId, ex))
            }
        }

    private fun buildChatPayload(request: ProviderChatRequest): String {
        val messagesJson = buildJsonArray {
            for (msg in request.messages) {
                add(buildJsonObject {
                    put("role", when (msg.role) {
                        InternalTurnRole.SYSTEM -> "system"
                        InternalTurnRole.USER -> "user"
                        InternalTurnRole.ASSISTANT -> "assistant"
                        InternalTurnRole.TOOL -> "tool"
                    })
                    if (msg.role == InternalTurnRole.ASSISTANT && msg.toolCalls.isNotEmpty()) {
                        if (msg.content.isNotEmpty()) put("content", msg.content)
                        else put("content", JsonPrimitive(""))
                        put("tool_calls", buildJsonArray {
                            for (tc in msg.toolCalls) {
                                add(buildJsonObject {
                                    put("id", tc.id)
                                    put("type", "function")
                                    put("function", buildJsonObject {
                                        put("name", tc.name)
                                        put("arguments", tc.argumentsJson)
                                    })
                                })
                            }
                        })
                    } else {
                        put("content", msg.content)
                    }
                    if (msg.role == InternalTurnRole.TOOL && !msg.toolCallId.isNullOrBlank()) {
                        put("tool_call_id", msg.toolCallId)
                    }
                })
            }
        }

        return buildJsonObject {
            put("model", request.modelId)
            put("stream", true)
            put("max_tokens", request.effortMode.maxOutputTokens)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            put("messages", messagesJson)
            if (request.tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    for (tool in request.tools) {
                        add(buildJsonObject {
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("parameters", tool.parametersSchema)
                            })
                        })
                    }
                })
                put("tool_choice", "auto")
            }
        }.toString()
    }

    private data class MutableToolCall(
        var id: String = "",
        var name: String = "",
        var arguments: String = "",
    )

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
