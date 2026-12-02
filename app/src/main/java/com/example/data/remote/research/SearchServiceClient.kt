package com.example.data.remote.research

import com.example.core.error.AppError
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import com.example.core.security.SecretVault
import com.example.core.util.ConnectivityChecker
import com.example.data.local.prefs.SearchProviderType
import com.example.data.local.prefs.UserPreferencesRepository
import com.example.data.remote.providers.SourceCitation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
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

data class WebSearchResponse(
    val query: String,
    val providerLabel: String,
    val results: List<SourceCitation>,
)

class SearchServiceClient(
    private val client: OkHttpClient,
    private val secretVault: SecretVault,
    private val preferencesRepository: UserPreferencesRepository,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val tavilyUrl: String = "https://api.tavily.com/search",
    private val braveUrl: String = "https://api.search.brave.com/res/v1/web/search",
) {
    suspend fun search(query: String, maxResults: Int = 5): AppResult<WebSearchResponse> =
        withContext(Dispatchers.IO) {
            val prefs = preferencesRepository.current()
            when (prefs.searchProviderType) {
                SearchProviderType.NONE, SearchProviderType.GEMINI_GROUNDING -> {
                    AppResult.Failure(
                        AppError.from(
                            AppErrorCode.WEB_SEARCH_NOT_CONFIGURED,
                            overrideMessage = if (prefs.searchProviderType == SearchProviderType.GEMINI_GROUNDING) {
                                "Gemini Grounding runs inside Gemini chat turns. To run standalone search queries, configure Tavily or Brave Search API, or provide a public URL directly."
                            } else {
                                AppErrorCode.WEB_SEARCH_NOT_CONFIGURED.defaultMessage
                            }
                        )
                    )
                }
                SearchProviderType.TAVILY -> searchTavily(query, maxResults)
                SearchProviderType.BRAVE -> searchBrave(query, maxResults)
            }
        }

    private suspend fun searchTavily(query: String, maxResults: Int): AppResult<WebSearchResponse> {
        val key = secretVault.getSecret(SecretVault.SLOT_SEARCH_TAVILY_KEY)
            ?: return AppResult.Failure(
                AppError.from(
                    AppErrorCode.WEB_SEARCH_NOT_CONFIGURED,
                    overrideMessage = "Tavily Search is selected, but no Tavily API key is saved."
                )
            )
        return runCatching {
            val payload = buildJsonObject {
                put("api_key", key)
                put("query", query)
                put("max_results", maxResults.coerceIn(1, 8))
                put("include_answer", false)
            }.toString()

            val req = Request.Builder()
                .url(tavilyUrl)
                .post(payload.toRequestBody(JSON_MEDIA))
                .header("Content-Type", "application/json")
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return AppResult.Failure(
                        AppError.from(
                            AppErrorCode.WEB_SEARCH_FAILED,
                            httpStatus = resp.code,
                            rawDetails = "Tavily HTTP ${resp.code}: $body"
                        )
                    )
                }
                val root = json.parseToJsonElement(body).jsonObject
                val now = System.currentTimeMillis()
                val citations = root["results"]?.jsonArray?.mapNotNull { el ->
                    val obj = el.jsonObject
                    val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: url
                    val content = obj["content"]?.jsonPrimitive?.contentOrNull
                    val published = obj["published_date"]?.jsonPrimitive?.contentOrNull
                    SourceCitation(
                        title = title,
                        url = url,
                        accessedAtEpochMs = now,
                        publishedDate = published,
                        snippet = content?.take(500),
                        fetchSucceeded = true
                    )
                }.orEmpty()
                AppResult.Success(WebSearchResponse(query, "Tavily Search", citations))
            }
        }.getOrElse { ex ->
            if (ex is CancellationException) throw ex
            AppResult.Failure(AppError.from(AppErrorCode.WEB_SEARCH_FAILED, rawDetails = ex.message))
        }
    }

    private suspend fun searchBrave(query: String, maxResults: Int): AppResult<WebSearchResponse> {
        val key = secretVault.getSecret(SecretVault.SLOT_SEARCH_BRAVE_KEY)
            ?: return AppResult.Failure(
                AppError.from(
                    AppErrorCode.WEB_SEARCH_NOT_CONFIGURED,
                    overrideMessage = "Brave Search is selected, but no Brave Search API key is saved."
                )
            )
        return runCatching {
            val url = braveUrl.toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("count", maxResults.coerceIn(1, 8).toString())
                .build()
            val req = Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .header("X-Subscription-Token", key)
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return AppResult.Failure(
                        AppError.from(
                            AppErrorCode.WEB_SEARCH_FAILED,
                            httpStatus = resp.code,
                            rawDetails = "Brave HTTP ${resp.code}: $body"
                        )
                    )
                }
                val root = json.parseToJsonElement(body).jsonObject
                val now = System.currentTimeMillis()
                val results = root["web"]?.jsonObject?.get("results")?.jsonArray?.mapNotNull { el ->
                    val obj = el.jsonObject
                    val resUrl = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: resUrl
                    val desc = obj["description"]?.jsonPrimitive?.contentOrNull
                    val age = obj["page_age"]?.jsonPrimitive?.contentOrNull
                    SourceCitation(
                        title = title,
                        url = resUrl,
                        accessedAtEpochMs = now,
                        publishedDate = age,
                        snippet = desc?.take(500),
                        fetchSucceeded = true
                    )
                }.orEmpty()
                AppResult.Success(WebSearchResponse(query, "Brave Search", results))
            }
        }.getOrElse { ex ->
            if (ex is CancellationException) throw ex
            AppResult.Failure(AppError.from(AppErrorCode.WEB_SEARCH_FAILED, rawDetails = ex.message))
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
