package com.example.data.remote.connectors

import android.util.Base64
import com.example.core.error.AppError
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class GmailMessageSummary(
    val id: String,
    val threadId: String,
    val from: String,
    val to: String,
    val subject: String,
    val date: String,
    val snippet: String,
    val bodyText: String,
    val messageIdHeader: String?,
    val referencesHeader: String?,
    val listUnsubscribeHeader: String?,
)

data class GmailDraftInfo(
    val draftId: String,
    val messageId: String?,
    val threadId: String?,
    val to: String,
    val subject: String,
    val bodyPreview: String,
)

class GmailConnector(
    private val oauthManager: GoogleOAuthManager,
    private val httpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val baseUrl: String = "https://gmail.googleapis.com/gmail/v1",
) {
    suspend fun listMessages(query: String = "", maxResults: Int = 10): AppResult<List<GmailMessageSummary>> =
        withContext(Dispatchers.IO) {
            val token = when (val t = oauthManager.getValidAccessToken(SCOPE_READ)) {
                is AppResult.Success -> t.value
                is AppResult.Failure -> return@withContext t
            }
            runCatching {
                val urlBuilder = "${baseUrl.trimEnd('/')}/users/me/messages".toHttpUrl().newBuilder()
                    .addQueryParameter("maxResults", maxResults.coerceIn(1, 20).toString())
                if (query.isNotBlank()) urlBuilder.addQueryParameter("q", query)

                val req = Request.Builder()
                    .url(urlBuilder.build())
                    .get()
                    .header("Authorization", "Bearer $token")
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext AppResult.Failure(mapGmailHttpError(resp.code, body))
                    }
                    val ids = json.parseToJsonElement(body).jsonObject["messages"]?.jsonArray
                        ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
                        .orEmpty()

                    val out = mutableListOf<GmailMessageSummary>()
                    for (id in ids) {
                        when (val msg = readMessageWithToken(token, id)) {
                            is AppResult.Success -> out += msg.value
                            is AppResult.Failure -> return@withContext msg
                        }
                    }
                    AppResult.Success(out)
                }
            }.getOrElse { ex ->
                if (ex is CancellationException) throw ex
                AppResult.Failure(AppError.from(AppErrorCode.NET_SERVICE_UNAVAILABLE, rawDetails = ex.message))
            }
        }

    suspend fun readMessage(messageId: String): AppResult<GmailMessageSummary> = withContext(Dispatchers.IO) {
        val token = when (val t = oauthManager.getValidAccessToken(SCOPE_READ)) {
            is AppResult.Success -> t.value
            is AppResult.Failure -> return@withContext t
        }
        readMessageWithToken(token, messageId)
    }

    private fun readMessageWithToken(token: String, messageId: String): AppResult<GmailMessageSummary> {
        return runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/users/me/messages/$messageId?format=full")
                .get()
                .header("Authorization", "Bearer $token")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return AppResult.Failure(mapGmailHttpError(resp.code, body))

                val root = json.parseToJsonElement(body).jsonObject
                val threadId = root["threadId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val snippet = root["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val payload = root["payload"]?.jsonObject
                val headers = payload?.get("headers")?.jsonArray
                    ?.associate {
                        val h = it.jsonObject
                        (h["name"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()) to
                            (h["value"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    }.orEmpty()

                val decodedBody = extractPlainBody(payload).ifBlank { snippet }.take(12_000)

                AppResult.Success(
                    GmailMessageSummary(
                        id = messageId,
                        threadId = threadId,
                        from = headers["from"].orEmpty(),
                        to = headers["to"].orEmpty(),
                        subject = headers["subject"].orEmpty().ifBlank { "(No subject)" },
                        date = headers["date"].orEmpty(),
                        snippet = snippet,
                        bodyText = decodedBody,
                        messageIdHeader = headers["message-id"],
                        referencesHeader = headers["references"],
                        listUnsubscribeHeader = headers["list-unsubscribe"],
                    )
                )
            }
        }.getOrElse { ex ->
            AppResult.Failure(AppError.from(AppErrorCode.NET_SERVICE_UNAVAILABLE, rawDetails = ex.message))
        }
    }

    suspend fun listDrafts(maxResults: Int = 15): AppResult<List<GmailDraftInfo>> = withContext(Dispatchers.IO) {
        val token = when (val t = oauthManager.getValidAccessToken(SCOPE_READ)) {
            is AppResult.Success -> t.value
            is AppResult.Failure -> return@withContext t
        }
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/users/me/drafts?maxResults=${maxResults.coerceIn(1, 25)}")
                .get()
                .header("Authorization", "Bearer $token")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@withContext AppResult.Failure(mapGmailHttpError(resp.code, body))
                val draftsArr = json.parseToJsonElement(body).jsonObject["drafts"]?.jsonArray.orEmpty()
                val out = mutableListOf<GmailDraftInfo>()
                for (d in draftsArr) {
                    val dObj = d.jsonObject
                    val draftId = dObj["id"]?.jsonPrimitive?.contentOrNull ?: continue
                    val msgId = dObj["message"]?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
                    val threadId = dObj["message"]?.jsonObject?.get("threadId")?.jsonPrimitive?.contentOrNull
                    out += GmailDraftInfo(
                        draftId = draftId,
                        messageId = msgId,
                        threadId = threadId,
                        to = "",
                        subject = "(Draft $draftId)",
                        bodyPreview = ""
                    )
                }
                AppResult.Success(out)
            }
        }.getOrElse { ex ->
            AppResult.Failure(AppError.from(AppErrorCode.NET_SERVICE_UNAVAILABLE, rawDetails = ex.message))
        }
    }

    /**
     * Creates a Gmail draft ONLY (never sends). Preserves threadId and In-Reply-To/References headers.
     */
    suspend fun createDraft(
        to: String,
        subject: String,
        bodyText: String,
        threadId: String? = null,
        inReplyToMessageId: String? = null,
        references: String? = null,
    ): AppResult<GmailDraftInfo> = withContext(Dispatchers.IO) {
        val token = when (val t = oauthManager.getValidAccessToken(SCOPE_COMPOSE)) {
            is AppResult.Success -> t.value
            is AppResult.Failure -> return@withContext t
        }
        val rawMime = buildMimeMessage(to, subject, bodyText, inReplyToMessageId, references)
        val encoded = Base64.encodeToString(rawMime.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        val payload = buildJsonObject {
            put("message", buildJsonObject {
                put("raw", encoded)
                if (!threadId.isNullOrBlank()) put("threadId", threadId)
            })
        }.toString()

        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/users/me/drafts")
                .post(payload.toRequestBody(JSON_MEDIA))
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext AppResult.Failure(mapGmailHttpError(resp.code, body, isWrite = true))
                }
                val root = json.parseToJsonElement(body).jsonObject
                val draftId = root["id"]?.jsonPrimitive?.contentOrNull
                    ?: return@withContext AppResult.Failure(AppError.from(AppErrorCode.CONNECTOR_WRITE_UNKNOWN))
                val msgObj = root["message"]?.jsonObject
                AppResult.Success(
                    GmailDraftInfo(
                        draftId = draftId,
                        messageId = msgObj?.get("id")?.jsonPrimitive?.contentOrNull,
                        threadId = msgObj?.get("threadId")?.jsonPrimitive?.contentOrNull ?: threadId,
                        to = to,
                        subject = subject,
                        bodyPreview = bodyText.take(300)
                    )
                )
            }
        }.getOrElse { ex ->
            if (ex is CancellationException) throw ex
            AppResult.Failure(AppError.from(AppErrorCode.CONNECTOR_WRITE_UNKNOWN, rawDetails = ex.message))
        }
    }

    suspend fun updateDraft(
        draftId: String,
        to: String,
        subject: String,
        bodyText: String,
        threadId: String? = null,
        inReplyToMessageId: String? = null,
        references: String? = null,
    ): AppResult<GmailDraftInfo> = withContext(Dispatchers.IO) {
        val token = when (val t = oauthManager.getValidAccessToken(SCOPE_COMPOSE)) {
            is AppResult.Success -> t.value
            is AppResult.Failure -> return@withContext t
        }
        val rawMime = buildMimeMessage(to, subject, bodyText, inReplyToMessageId, references)
        val encoded = Base64.encodeToString(rawMime.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        val payload = buildJsonObject {
            put("id", draftId)
            put("message", buildJsonObject {
                put("raw", encoded)
                if (!threadId.isNullOrBlank()) put("threadId", threadId)
            })
        }.toString()

        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/users/me/drafts/$draftId")
                .put(payload.toRequestBody(JSON_MEDIA))
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext AppResult.Failure(mapGmailHttpError(resp.code, body, isWrite = true))
                }
                val root = json.parseToJsonElement(body).jsonObject
                val msgObj = root["message"]?.jsonObject
                AppResult.Success(
                    GmailDraftInfo(
                        draftId = root["id"]?.jsonPrimitive?.contentOrNull ?: draftId,
                        messageId = msgObj?.get("id")?.jsonPrimitive?.contentOrNull,
                        threadId = msgObj?.get("threadId")?.jsonPrimitive?.contentOrNull ?: threadId,
                        to = to,
                        subject = subject,
                        bodyPreview = bodyText.take(300)
                    )
                )
            }
        }.getOrElse { ex ->
            if (ex is CancellationException) throw ex
            AppResult.Failure(AppError.from(AppErrorCode.CONNECTOR_WRITE_UNKNOWN, rawDetails = ex.message))
        }
    }

    private fun buildMimeMessage(
        to: String,
        subject: String,
        bodyText: String,
        inReplyToMessageId: String?,
        references: String?,
    ): String = buildString {
        append("To: ").append(to.replace("\r", "").replace("\n", "")).append("\r\n")
        append("Subject: ").append(subject.replace("\r", "").replace("\n", "")).append("\r\n")
        if (!inReplyToMessageId.isNullOrBlank()) {
            append("In-Reply-To: ").append(inReplyToMessageId.trim()).append("\r\n")
        }
        val refLine = listOfNotNull(references?.trim()?.takeIf { it.isNotBlank() }, inReplyToMessageId?.trim()?.takeIf { it.isNotBlank() })
            .distinct()
            .joinToString(" ")
        if (refLine.isNotBlank()) {
            append("References: ").append(refLine).append("\r\n")
        }
        append("Content-Type: text/plain; charset=UTF-8\r\n")
        append("MIME-Version: 1.0\r\n\r\n")
        append(bodyText)
    }

    private fun extractPlainBody(payload: JsonObject?): String {
        if (payload == null) return ""
        val mime = payload["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val data = payload["body"]?.jsonObject?.get("data")?.jsonPrimitive?.contentOrNull
        if (mime == "text/plain" && !data.isNullOrBlank()) {
            return decodeBase64Url(data)
        }
        val parts = payload["parts"]?.jsonArray.orEmpty()
        for (p in parts) {
            val found = extractPlainBody(p.jsonObject)
            if (found.isNotBlank()) return found
        }
        if (!data.isNullOrBlank()) return decodeBase64Url(data)
        return ""
    }

    private fun decodeBase64Url(encoded: String): String {
        return runCatching {
            val bytes = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP)
            String(bytes, Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun mapGmailHttpError(code: Int, body: String, isWrite: Boolean = false): AppError {
        val errCode = when (code) {
            401 -> AppErrorCode.CONNECTOR_AUTH_EXPIRED
            403 -> if (body.contains("insufficientPermissions", ignoreCase = true)) {
                AppErrorCode.CONNECTOR_SCOPE_RESTRICTED
            } else {
                AppErrorCode.CONNECTOR_PERMISSION_DENIED
            }
            404 -> AppErrorCode.CONNECTOR_ITEM_NOT_FOUND
            409, 412 -> AppErrorCode.CONNECTOR_WRITE_CONFLICT
            in 500..599 -> if (isWrite) AppErrorCode.CONNECTOR_WRITE_UNKNOWN else AppErrorCode.NET_SERVICE_UNAVAILABLE
            else -> AppErrorCode.UNKNOWN_ERROR
        }
        return AppError.from(errCode, httpStatus = code, rawDetails = body)
    }

    companion object {
        const val SCOPE_READ = "https://www.googleapis.com/auth/gmail.readonly"
        const val SCOPE_COMPOSE = "https://www.googleapis.com/auth/gmail.compose"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
