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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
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
import java.util.UUID

class GeminiAdapter(
    private val client: OkHttpClient,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
    private val json: Json = Json { ignoreUnknownKeys = true },
) : AiProviderAdapter {

    override val providerId: ProviderId = ProviderId.GEMINI

    override suspend fun fetchModels(apiKey: String): AppResult<List<ProviderModelEntity>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/models?pageSize=100")
                    .get()
                    .header("x-goog-api-key", apiKey)
                    .header("Accept", "application/json")
                    .build()

                client.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext AppResult.Failure(
                            ProviderHttpErrorMapper.mapHttpError(ProviderId.GEMINI, resp, bodyStr)
                        )
                    }
                    parseCatalog(bodyStr)
                }
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                AppResult.Failure(ProviderHttpErrorMapper.mapThrowable(ProviderId.GEMINI, ex))
            }
        }

    private fun parseCatalog(bodyStr: String): AppResult<List<ProviderModelEntity>> {
        val now = System.currentTimeMillis()
        return runCatching {
            val root = json.parseToJsonElement(bodyStr).jsonObject
            val modelsArr = root["models"]?.jsonArray
                ?: return AppResult.Failure(
                    AppError.from(AppErrorCode.PROVIDER_RESPONSE_INVALID, rawDetails = "Missing 'models' array")
                )

            val models = modelsArr.mapNotNull { el ->
                val obj = el.jsonObject
                val fullName = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val modelId = fullName.removePrefix("models/").trim()
                val methods = obj["supportedGenerationMethods"]?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    ?.toSet()
                    .orEmpty()
                if (!methods.contains("generateContent")) return@mapNotNull null
                if (modelId.contains("embedding", ignoreCase = true) ||
                    modelId.contains("imagen", ignoreCase = true) ||
                    modelId.contains("veo", ignoreCase = true)
                ) {
                    return@mapNotNull null
                }

                val displayName = obj["displayName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: modelId
                val inputLimit = obj["inputTokenLimit"]?.jsonPrimitive?.intOrNull
                val isGemini = modelId.startsWith("gemini-")

                ProviderModelEntity(
                    id = "${ProviderId.GEMINI.name}::$modelId",
                    providerId = ProviderId.GEMINI.name,
                    modelId = modelId,
                    displayName = displayName,
                    contextWindow = inputLimit,
                    supportsTools = if (isGemini) true else null,
                    supportsVision = if (isGemini) true else null,
                    isFree = null, // Gemini API key free-tier vs paid depends on project billing
                    inputPricePerMillion = null,
                    outputPricePerMillion = null,
                    pricingTimestamp = null,
                    pricingUnit = null,
                    status = ModelVerificationStatus.LISTED.name,
                    fetchedAt = now,
                )
            }
            AppResult.Success(models)
        }.getOrElse { ex ->
            AppResult.Failure(
                AppError.from(AppErrorCode.PROVIDER_RESPONSE_INVALID, rawDetails = "Gemini catalog parse: ${ex.message}")
            )
        }
    }

    override suspend fun testModel(apiKey: String, modelId: String): AppResult<ModelTestResult> =
        withContext(Dispatchers.IO) {
            val cleanModel = modelId.trim().removePrefix("models/").trim()
            if (cleanModel.isEmpty() || cleanModel.contains(Regex("\\s"))) {
                return@withContext AppResult.Failure(
                    AppError.from(
                        AppErrorCode.PROVIDER_MODEL_UNAVAILABLE,
                        overrideMessage = "Invalid Gemini model ID \"$modelId\"."
                    )
                )
            }
            runCatching {
                val payload = buildJsonObject {
                    put("contents", buildJsonArray {
                        add(buildJsonObject {
                            put("role", "user")
                            put("parts", buildJsonArray {
                                add(buildJsonObject { put("text", "Reply with OK.") })
                            })
                        })
                    })
                    put("generationConfig", buildJsonObject {
                        put("maxOutputTokens", 128)
                    })
                }.toString()

                val req = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/models/$cleanModel:generateContent")
                    .post(payload.toRequestBody(JSON_MEDIA))
                    .header("x-goog-api-key", apiKey)
                    .header("Content-Type", "application/json")
                    .build()

                client.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext AppResult.Failure(
                            ProviderHttpErrorMapper.mapHttpError(ProviderId.GEMINI, resp, bodyStr)
                        )
                    }
                    val root = json.parseToJsonElement(bodyStr).jsonObject
                    val parts = root["candidates"]?.jsonArray?.firstOrNull()
                        ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray
                    val reply = parts
                        ?.mapNotNull { (it.jsonObject["text"] as? JsonPrimitive)?.contentOrNull }
                        ?.joinToString("")
                        ?.trim()
                        ?.ifBlank { null }
                        ?: "OK"
                    val usage = root["usageMetadata"]?.jsonObject
                    AppResult.Success(
                        ModelTestResult(
                            modelId = cleanModel,
                            verifiedAtEpochMs = System.currentTimeMillis(),
                            sampleReply = reply.take(80),
                            inputTokens = (usage?.get("promptTokenCount") as? JsonPrimitive)?.intOrNull,
                            outputTokens = (usage?.get("candidatesTokenCount") as? JsonPrimitive)?.intOrNull,
                        )
                    )
                }
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                AppResult.Failure(ProviderHttpErrorMapper.mapThrowable(ProviderId.GEMINI, ex))
            }
        }

    override fun streamChat(request: ProviderChatRequest): Flow<ProviderStreamEvent> = flow {
        val cleanModel = request.modelId.removePrefix("models/")
        val payload = buildGeminiPayload(request)
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/models/$cleanModel:streamGenerateContent?alt=sse")
            .post(payload.toRequestBody(JSON_MEDIA))
            .header("x-goog-api-key", request.apiKey)
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .build()

        val textBuffer = StringBuilder()
        val toolCalls = mutableListOf<ToolCallRequest>()
        val citations = linkedMapOf<String, SourceCitation>()
        var inputTokens: Int? = null
        var outputTokens: Int? = null
        var finishReason: String? = null

        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    emit(
                        ProviderStreamEvent.Failed(
                            ProviderHttpErrorMapper.mapHttpError(ProviderId.GEMINI, resp, errBody),
                            partialText = textBuffer.toString()
                        )
                    )
                    return@flow
                }

                val body = resp.body ?: run {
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

                        chunk["usageMetadata"]?.jsonObject?.let { u ->
                            u["promptTokenCount"]?.jsonPrimitive?.intOrNull?.let { inputTokens = it }
                            u["candidatesTokenCount"]?.jsonPrimitive?.intOrNull?.let { outputTokens = it }
                        }

                        val candidate = chunk["candidates"]?.jsonArray?.firstOrNull()?.jsonObject ?: continue
                        candidate["finishReason"]?.jsonPrimitive?.contentOrNull?.let { finishReason = it }

                        val parts = candidate["content"]?.jsonObject?.get("parts")?.jsonArray
                        parts?.forEach { partEl ->
                            val partObj = partEl.jsonObject
                            val txt = partObj["text"]?.jsonPrimitive?.contentOrNull
                            if (!txt.isNullOrEmpty()) {
                                textBuffer.append(txt)
                                emit(ProviderStreamEvent.TextDelta(txt))
                            }
                            partObj["functionCall"]?.jsonObject?.let { fc ->
                                val name = fc["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val args = fc["args"]?.toString() ?: "{}"
                                if (name.isNotBlank()) {
                                    toolCalls += ToolCallRequest(
                                        id = "gemini_${UUID.randomUUID().toString().take(8)}",
                                        name = name,
                                        argumentsJson = args
                                    )
                                }
                            }
                        }

                        // Grounding metadata citations (only genuine URLs returned by Google Search grounding)
                        candidate["groundingMetadata"]?.jsonObject
                            ?.get("groundingChunks")?.jsonArray
                            ?.forEach { gcEl ->
                                val web = gcEl.jsonObject["web"]?.jsonObject ?: return@forEach
                                val uri = web["uri"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                                val title = web["title"]?.jsonPrimitive?.contentOrNull ?: uri
                                citations.putIfAbsent(
                                    uri,
                                    SourceCitation(
                                        title = title,
                                        url = uri,
                                        accessedAtEpochMs = System.currentTimeMillis(),
                                        fetchSucceeded = true
                                    )
                                )
                            }
                    }
                }

                emit(
                    ProviderStreamEvent.Completed(
                        fullText = textBuffer.toString(),
                        toolCalls = toolCalls,
                        inputTokens = inputTokens,
                        outputTokens = outputTokens,
                        reportedCostUsd = null,
                        citations = citations.values.toList(),
                        finishReason = finishReason
                    )
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            emit(
                ProviderStreamEvent.Failed(
                    ProviderHttpErrorMapper.mapThrowable(ProviderId.GEMINI, t),
                    partialText = textBuffer.toString()
                )
            )
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun fetchQuota(apiKey: String): AppResult<ProviderQuotaInfo?> {
        return AppResult.Failure(
            AppError.from(
                AppErrorCode.USAGE_UNAVAILABLE,
                overrideMessage = "Google Gemini API keys do not expose project quota or billing balances via an API endpoint. Check Google AI Studio for project limits."
            )
        )
    }

    private fun buildGeminiPayload(request: ProviderChatRequest): String {
        val systemParts = request.messages
            .filter { it.role == InternalTurnRole.SYSTEM }
            .joinToString("\n\n") { it.content }

        val contents = buildJsonArray {
            for (msg in request.messages) {
                when (msg.role) {
                    InternalTurnRole.SYSTEM -> Unit
                    InternalTurnRole.USER -> {
                        add(buildJsonObject {
                            put("role", "user")
                            put("parts", buildJsonArray {
                                add(buildJsonObject { put("text", msg.content) })
                            })
                        })
                    }
                    InternalTurnRole.ASSISTANT -> {
                        add(buildJsonObject {
                            put("role", "model")
                            put("parts", buildJsonArray {
                                if (msg.content.isNotBlank()) {
                                    add(buildJsonObject { put("text", msg.content) })
                                }
                                for (tc in msg.toolCalls) {
                                    val argsObj = runCatching {
                                        json.parseToJsonElement(tc.argumentsJson).jsonObject
                                    }.getOrElse { buildJsonObject {} }
                                    add(buildJsonObject {
                                        put("functionCall", buildJsonObject {
                                            put("name", tc.name)
                                            put("args", argsObj)
                                        })
                                    })
                                }
                            })
                        })
                    }
                    InternalTurnRole.TOOL -> {
                        add(buildJsonObject {
                            put("role", "user")
                            put("parts", buildJsonArray {
                                add(buildJsonObject {
                                    put("functionResponse", buildJsonObject {
                                        put("name", msg.toolName ?: "tool")
                                        put("response", buildJsonObject {
                                            put("result", msg.content)
                                        })
                                    })
                                })
                            })
                        })
                    }
                }
            }
        }

        return buildJsonObject {
            if (systemParts.isNotBlank()) {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", systemParts) })
                    })
                })
            }
            put("contents", contents)
            put("generationConfig", buildJsonObject {
                put("maxOutputTokens", request.effortMode.maxOutputTokens)
            })
            val toolsArr = buildJsonArray {
                if (request.tools.isNotEmpty()) {
                    add(buildJsonObject {
                        put("functionDeclarations", buildJsonArray {
                            for (t in request.tools) {
                                add(buildJsonObject {
                                    put("name", t.name)
                                    put("description", t.description)
                                    put("parameters", t.parametersSchema)
                                })
                            }
                        })
                    })
                }
                if (request.enableGeminiGrounding) {
                    add(buildJsonObject {
                        put("google_search", buildJsonObject {})
                    })
                }
            }
            if (toolsArr.isNotEmpty()) {
                put("tools", toolsArr)
            }
        }.toString()
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
