package com.example.data.remote.connectors

import com.example.core.error.AppError
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class DriveFileSummary(
    val id: String,
    val name: String,
    val mimeType: String,
    val modifiedTime: String?,
    val sizeBytes: Long?,
)

data class DocsContentResult(
    val documentId: String,
    val title: String,
    val revisionId: String?,
    val bodyText: String,
)

data class SheetsRangeResult(
    val spreadsheetId: String,
    val title: String,
    val sheetNames: List<String>,
    val range: String,
    val displayValues: List<List<String>>,
    val formulaValues: List<List<String>>,
)

data class CalendarInfo(
    val id: String,
    val summary: String,
    val timeZone: String?,
    val accessRole: String?,
)

data class CalendarEventSummary(
    val id: String,
    val summary: String,
    val start: String,
    val end: String,
    val timeZone: String?,
    val etag: String?,
    val attendees: List<String>,
)

class DriveConnector(
    private val oauthManager: GoogleOAuthManager,
    private val httpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val baseUrl: String = "https://www.googleapis.com/drive/v3",
) {
    suspend fun listAuthorizedFiles(query: String = "", pageSize: Int = 20): AppResult<List<DriveFileSummary>> =
        withContext(Dispatchers.IO) {
            val token = when (val t = oauthManager.getValidAccessToken(SCOPE_DRIVE_FILE)) {
                is AppResult.Success -> t.value
                is AppResult.Failure -> return@withContext t
            }
            runCatching {
                val urlBuilder = "${baseUrl.trimEnd('/')}/files".toHttpUrl().newBuilder()
                    .addQueryParameter("pageSize", pageSize.coerceIn(1, 50).toString())
                    .addQueryParameter("fields", "files(id,name,mimeType,modifiedTime,size)")
                val qParts = mutableListOf("trashed = false")
                if (query.isNotBlank()) {
                    val escaped = query.replace("'", "\\'")
                    qParts += "name contains '$escaped'"
                }
                urlBuilder.addQueryParameter("q", qParts.joinToString(" and "))

                val req = Request.Builder().url(urlBuilder.build()).get()
                    .header("Authorization", "Bearer $token").build()
                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) return@withContext AppResult.Failure(mapGoogleApiError(resp.code, body))
                    val files = json.parseToJsonElement(body).jsonObject["files"]?.jsonArray.orEmpty().mapNotNull { el ->
                        val o = el.jsonObject
                        val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                        DriveFileSummary(
                            id = id,
                            name = o["name"]?.jsonPrimitive?.contentOrNull ?: id,
                            mimeType = o["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            modifiedTime = o["modifiedTime"]?.jsonPrimitive?.contentOrNull,
                            sizeBytes = o["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        )
                    }
                    AppResult.Success(files)
                }
            }.getOrElse { ex ->
                AppResult.Failure(AppError.from(AppErrorCode.NET_SERVICE_UNAVAILABLE, rawDetails = ex.message))
            }
        }

    suspend fun readTextFile(fileId: String): AppResult<String> = withContext(Dispatchers.IO) {
        val token = when (val t = oauthManager.getValidAccessToken(SCOPE_DRIVE_FILE)) {
            is AppResult.Success -> t.value
            is AppResult.Failure -> return@withContext t
        }
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/files/$fileId?alt=media")
                .get()
                .header("Authorization", "Bearer $token")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@withContext AppResult.Failure(mapGoogleApiError(resp.code, body))
                AppResult.Success(body.take(40_000))
            }
        }.getOrElse { ex ->
            AppResult.Failure(AppError.from(AppErrorCode.NET_SERVICE_UNAVAILABLE, rawDetails = ex.message))
        }
    }

    companion object {
        const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    }
}

class DocsConnector(
    private val oauthManager: GoogleOAuthManager,
    private val httpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val baseUrl: String = "https://docs.googleapis.com/v1",
) {
    suspend fun readDocument(documentId: String): AppResult<DocsContentResult> = withContext(Dispatchers.IO) {
        val token = when (val t = oauthManager.getValidAccessToken(SCOPE_DOCS)) {
            is AppResult.Success -> t.value
            is AppResult.Failure -> return@withContext t
        }
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/documents/$documentId")
                .get()
                .header("Authorization", "Bearer $token")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@withContext AppResult.Failure(mapGoogleApiError(resp.code, body))
                val root = json.parseToJsonElement(body).jsonObject
                val title = root["title"]?.jsonPrimitive?.contentOrNull ?: documentId
                val revisionId = root["revisionId"]?.jsonPrimitive?.contentOrNull
                val contentArr = root["body"]?.jsonObject?.get("content")?.jsonArray.orEmpty()
                val textBuilder = StringBuilder()
                for (el in contentArr) {
                    val para = el.jsonObject["paragraph"]?.jsonObject ?: continue
                    val elems = para["elements"]?.jsonArray.orEmpty()
                    for (pe in elems) {
                        val txt = pe.jsonObject["textRun"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                        if (txt != null) textBuilder.append(txt)
                    }
                }
                AppResult.Success(
                    DocsContentResult(
                        documentId = documentId,
                        title = title,
                        revisionId = revisionId,
                        bodyText = textBuilder.toString().take(40_000)
                    )
                )
            }
        }.getOrElse { ex ->
            AppResult.Failure(AppError.from(AppErrorCode.NET_SERVICE_UNAVAILABLE, rawDetails = ex.message))
        }
    }

    suspend fun replaceAllText(
        documentId: String,
        findText: String,
        replaceText: String,
        requiredRevisionId: String?,
    ): AppResult<String> = withContext(Dispatchers.IO) {
        val token = when (val t = oauthManager.getValidAccessToken(SCOPE_DOCS)) {
            is AppResult.Success -> t.value
            is AppResult.Failure -> return@withContext t
        }
        val payload = buildJsonObject {
            put("requests", buildJsonArray {
                add(buildJsonObject {
                    put("replaceAllText", buildJsonObject {
                        put("containsText", buildJsonObject {
                            put("text", findText)
                            put("matchCase", true)
                        })
                        put("replaceText", replaceText)
                    })
                })
            })
            if (!requiredRevisionId.isNullOrBlank()) {
                put("writeControl", buildJsonObject {
                    put("requiredRevisionId", requiredRevisionId)
                })
            }
        }.toString()

        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/documents/$documentId:batchUpdate")
                .post(payload.toRequestBody(JSON_MEDIA))
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext AppResult.Failure(mapGoogleApiError(resp.code, body, isWrite = true))
                }
                val occurrences = json.parseToJsonElement(body).jsonObject["replies"]?.jsonArray
                    ?.firstOrNull()?.jsonObject?.get("replaceAllText")?.jsonObject
                    ?.get("occurrencesChanged")?.jsonPrimitive?.intOrNull ?: 0
                AppResult.Success("Updated $occurrences occurrence(s) in Google Doc.")
            }
        }.getOrElse { ex ->
            AppResult.Failure(AppError.from(AppErrorCode.CONNECTOR_WRITE_UNKNOWN, rawDetails = ex.message))
        }
    }

    companion object {
        const val SCOPE_DOCS = "https://www.googleapis.com/auth/documents"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}

class SheetsConnector(
    private val oauthManager: GoogleOAuthManager,
    private val httpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val baseUrl: String = "https://sheets.googleapis.com/v4",
) {
    suspend fun readRange(spreadsheetId: String, rangeA1: String): AppResult<SheetsRangeResult> =
        withContext(Dispatchers.IO) {
            val token = when (val t = oauthManager.getValidAccessToken(SCOPE_SHEETS)) {
                is AppResult.Success -> t.value
                is AppResult.Failure -> return@withContext t
            }
            runCatching {
                val metaReq = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/spreadsheets/$spreadsheetId?fields=properties.title,sheets.properties.title")
                    .get().header("Authorization", "Bearer $token").build()
                var title = spreadsheetId
                var sheetNames = emptyList<String>()
                httpClient.newCall(metaReq).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) return@withContext AppResult.Failure(mapGoogleApiError(resp.code, body))
                    val root = json.parseToJsonElement(body).jsonObject
                    title = root["properties"]?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull ?: spreadsheetId
                    sheetNames = root["sheets"]?.jsonArray?.mapNotNull {
                        it.jsonObject["properties"]?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull
                    }.orEmpty()
                }

                val targetRange = rangeA1.ifBlank {
                    sheetNames.firstOrNull()?.let { "$it!A1:Z30" } ?: "A1:Z30"
                }

                val displayRows = fetchValues(token, spreadsheetId, targetRange, "FORMATTED_VALUE")
                    ?: return@withContext AppResult.Failure(AppError.from(AppErrorCode.CONNECTOR_ITEM_NOT_FOUND))
                val formulaRows = fetchValues(token, spreadsheetId, targetRange, "FORMULA") ?: displayRows

                AppResult.Success(
                    SheetsRangeResult(
                        spreadsheetId = spreadsheetId,
                        title = title,
                        sheetNames = sheetNames,
                        range = targetRange,
                        displayValues = displayRows,
                        formulaValues = formulaRows
                    )
                )
            }.getOrElse { ex ->
                AppResult.Failure(AppError.from(AppErrorCode.NET_SERVICE_UNAVAILABLE, rawDetails = ex.message))
            }
        }

    private fun fetchValues(token: String, spreadsheetId: String, range: String, renderOption: String): List<List<String>>? {
        val url = "${baseUrl.trimEnd('/')}/spreadsheets/$spreadsheetId/values/$range".toHttpUrl().newBuilder()
            .addQueryParameter("valueRenderOption", renderOption)
            .build()
        val req = Request.Builder().url(url).get().header("Authorization", "Bearer $token").build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            val values = json.parseToJsonElement(body).jsonObject["values"]?.jsonArray ?: return emptyList()
            values.map { rowEl ->
                rowEl.jsonArray.map { cell -> cell.jsonPrimitive.contentOrNull.orEmpty() }
            }
        }
    }

    suspend fun updateRange(
        spreadsheetId: String,
        rangeA1: String,
        values: List<List<String>>,
    ): AppResult<String> = withContext(Dispatchers.IO) {
        val token = when (val t = oauthManager.getValidAccessToken(SCOPE_SHEETS)) {
            is AppResult.Success -> t.value
            is AppResult.Failure -> return@withContext t
        }
        val payload = buildJsonObject {
            put("range", rangeA1)
            put("majorDimension", "ROWS")
            put("values", JsonArray(values.map { row -> JsonArray(row.map { JsonPrimitive(it) }) }))
        }.toString()

        runCatching {
            val url = "${baseUrl.trimEnd('/')}/spreadsheets/$spreadsheetId/values/$rangeA1".toHttpUrl().newBuilder()
                .addQueryParameter("valueInputOption", "USER_ENTERED")
                .build()
            val req = Request.Builder()
                .url(url)
                .put(payload.toRequestBody(JSON_MEDIA))
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext AppResult.Failure(mapGoogleApiError(resp.code, body, isWrite = true))
                }
                val updatedCells = json.parseToJsonElement(body).jsonObject["updatedCells"]?.jsonPrimitive?.intOrNull ?: 0
                AppResult.Success("Updated $updatedCells cell(s) in $rangeA1.")
            }
        }.getOrElse { ex ->
            AppResult.Failure(AppError.from(AppErrorCode.CONNECTOR_WRITE_UNKNOWN, rawDetails = ex.message))
        }
    }

    companion object {
        const val SCOPE_SHEETS = "https://www.googleapis.com/auth/spreadsheets"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}

class CalendarConnector(
    private val oauthManager: GoogleOAuthManager,
    private val httpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val baseUrl: String = "https://www.googleapis.com/calendar/v3",
) {
    suspend fun listCalendars(): AppResult<List<CalendarInfo>> = withContext(Dispatchers.IO) {
        val token = when (val t = oauthManager.getValidAccessToken(SCOPE_CALENDAR_READ)) {
            is AppResult.Success -> t.value
            is AppResult.Failure -> return@withContext t
        }
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/users/me/calendarList")
                .get().header("Authorization", "Bearer $token").build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@withContext AppResult.Failure(mapGoogleApiError(resp.code, body))
                val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty().mapNotNull { el ->
                    val o = el.jsonObject
                    val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    CalendarInfo(
                        id = id,
                        summary = o["summary"]?.jsonPrimitive?.contentOrNull ?: id,
                        timeZone = o["timeZone"]?.jsonPrimitive?.contentOrNull,
                        accessRole = o["accessRole"]?.jsonPrimitive?.contentOrNull
                    )
                }
                AppResult.Success(items)
            }
        }.getOrElse { ex ->
            AppResult.Failure(AppError.from(AppErrorCode.NET_SERVICE_UNAVAILABLE, rawDetails = ex.message))
        }
    }

    suspend fun listUpcomingEvents(
        calendarId: String = "primary",
        timeMinIso: String,
        maxResults: Int = 15,
    ): AppResult<List<CalendarEventSummary>> = withContext(Dispatchers.IO) {
        val token = when (val t = oauthManager.getValidAccessToken(SCOPE_CALENDAR_READ)) {
            is AppResult.Success -> t.value
            is AppResult.Failure -> return@withContext t
        }
        runCatching {
            val url = "${baseUrl.trimEnd('/')}/calendars/$calendarId/events".toHttpUrl().newBuilder()
                .addQueryParameter("timeMin", timeMinIso)
                .addQueryParameter("singleEvents", "true")
                .addQueryParameter("orderBy", "startTime")
                .addQueryParameter("maxResults", maxResults.coerceIn(1, 30).toString())
                .build()
            val req = Request.Builder().url(url).get().header("Authorization", "Bearer $token").build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@withContext AppResult.Failure(mapGoogleApiError(resp.code, body))
                val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty().mapNotNull { el ->
                    val o = el.jsonObject
                    val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val startObj = o["start"]?.jsonObject
                    val endObj = o["end"]?.jsonObject
                    val startStr = startObj?.get("dateTime")?.jsonPrimitive?.contentOrNull
                        ?: startObj?.get("date")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val endStr = endObj?.get("dateTime")?.jsonPrimitive?.contentOrNull
                        ?: endObj?.get("date")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val attendees = o["attendees"]?.jsonArray?.mapNotNull {
                        it.jsonObject["email"]?.jsonPrimitive?.contentOrNull
                    }.orEmpty()
                    CalendarEventSummary(
                        id = id,
                        summary = o["summary"]?.jsonPrimitive?.contentOrNull ?: "(Untitled event)",
                        start = startStr,
                        end = endStr,
                        timeZone = startObj?.get("timeZone")?.jsonPrimitive?.contentOrNull,
                        etag = o["etag"]?.jsonPrimitive?.contentOrNull,
                        attendees = attendees
                    )
                }
                AppResult.Success(items)
            }
        }.getOrElse { ex ->
            AppResult.Failure(AppError.from(AppErrorCode.NET_SERVICE_UNAVAILABLE, rawDetails = ex.message))
        }
    }

    suspend fun createEvent(
        calendarId: String = "primary",
        summary: String,
        startIso: String,
        endIso: String,
        timeZone: String,
        description: String? = null,
        attendeeEmails: List<String> = emptyList(),
        sendUpdates: String = "none",
    ): AppResult<CalendarEventSummary> = withContext(Dispatchers.IO) {
        val token = when (val t = oauthManager.getValidAccessToken(SCOPE_CALENDAR_EVENTS)) {
            is AppResult.Success -> t.value
            is AppResult.Failure -> return@withContext t
        }
        val payload = buildJsonObject {
            put("summary", summary)
            if (!description.isNullOrBlank()) put("description", description)
            put("start", buildJsonObject {
                put("dateTime", startIso)
                put("timeZone", timeZone)
            })
            put("end", buildJsonObject {
                put("dateTime", endIso)
                put("timeZone", timeZone)
            })
            if (attendeeEmails.isNotEmpty()) {
                put("attendees", buildJsonArray {
                    for (email in attendeeEmails) {
                        add(buildJsonObject { put("email", email) })
                    }
                })
            }
        }.toString()

        runCatching {
            val url = "${baseUrl.trimEnd('/')}/calendars/$calendarId/events".toHttpUrl().newBuilder()
                .addQueryParameter("sendUpdates", sendUpdates)
                .build()
            val req = Request.Builder()
                .url(url)
                .post(payload.toRequestBody(JSON_MEDIA))
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext AppResult.Failure(mapGoogleApiError(resp.code, body, isWrite = true))
                }
                val o = json.parseToJsonElement(body).jsonObject
                AppResult.Success(
                    CalendarEventSummary(
                        id = o["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        summary = o["summary"]?.jsonPrimitive?.contentOrNull ?: summary,
                        start = startIso,
                        end = endIso,
                        timeZone = timeZone,
                        etag = o["etag"]?.jsonPrimitive?.contentOrNull,
                        attendees = attendeeEmails
                    )
                )
            }
        }.getOrElse { ex ->
            AppResult.Failure(AppError.from(AppErrorCode.CONNECTOR_WRITE_UNKNOWN, rawDetails = ex.message))
        }
    }

    companion object {
        const val SCOPE_CALENDAR_READ = "https://www.googleapis.com/auth/calendar.readonly"
        const val SCOPE_CALENDAR_EVENTS = "https://www.googleapis.com/auth/calendar.events"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}

private fun mapGoogleApiError(code: Int, body: String, isWrite: Boolean = false): AppError {
    val errCode = when (code) {
        401 -> AppErrorCode.CONNECTOR_AUTH_EXPIRED
        403 -> if (body.contains("insufficient", ignoreCase = true)) {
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
