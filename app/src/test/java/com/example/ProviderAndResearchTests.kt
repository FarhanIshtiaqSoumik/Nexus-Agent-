package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.error.AppErrorCode
import com.example.core.security.SecretVault
import com.example.core.security.VaultCipherEngine
import com.example.core.util.DiffEngine
import com.example.core.util.DiffLineType
import com.example.data.local.db.ConversationEntity
import com.example.data.local.db.MessageEntity
import com.example.data.local.db.MessageRole
import com.example.data.local.db.MessageStatus
import com.example.data.local.db.ProviderId
import com.example.data.local.db.ProviderModelEntity
import com.example.data.local.prefs.SearchProviderType
import com.example.data.local.prefs.UserPreferencesRepository
import com.example.data.remote.providers.GeminiAdapter
import com.example.data.remote.providers.InternalChatMessage
import com.example.data.remote.providers.InternalTurnRole
import com.example.data.remote.providers.OpenAiCompatibleAdapter
import com.example.data.remote.providers.ProviderChatRequest
import com.example.data.remote.providers.ProviderStreamEvent
import com.example.data.remote.research.SearchServiceClient
import com.example.data.remote.research.WebPageReader
import com.example.domain.agent.ContextManager
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProviderAndResearchTests {

    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private val httpClient = OkHttpClient()

    private val testCipherEngine = object : VaultCipherEngine {
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.reversedArray()
        override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext.reversedArray()
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `openrouter adapter parses catalog streams SSE and fetches live quota`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "data": [
                    {
                      "id": "openai/gpt-4o-mini",
                      "name": "GPT-4o mini",
                      "context_length": 128000,
                      "supported_parameters": ["tools", "temperature"],
                      "architecture": {"input_modalities": ["text", "image"], "output_modalities": ["text"]},
                      "pricing": {"prompt": "0.00000015", "completion": "0.00000060"}
                    },
                    {
                      "id": "openai/whisper-1",
                      "name": "Whisper"
                    }
                  ]
                }
                """.trimIndent()
            )
        )

        val adapter = OpenAiCompatibleAdapter(
            providerId = ProviderId.OPENROUTER,
            baseUrl = server.url("/api/v1").toString(),
            client = httpClient
        )

        val catalogRes = adapter.fetchModels("sk-or-test-key")
        assertTrue(catalogRes.isSuccess)
        val models = catalogRes.getOrNull().orEmpty()
        assertEquals(1, models.size) // whisper-1 excluded
        assertEquals("openai/gpt-4o-mini", models.first().modelId)
        assertEquals(128000, models.first().contextWindow)
        assertEquals(true, models.first().supportsTools)
        assertEquals(true, models.first().supportsVision)

        val sseBody = """
            data: {"choices":[{"delta":{"content":"Hello "}}]}

            data: {"choices":[{"delta":{"content":"world"},"finish_reason":"stop"}],"usage":{"prompt_tokens":12,"completion_tokens":4,"cost":0.00002}}

            data: [DONE]
        """.trimIndent()
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseBody)
        )

        val events = adapter.streamChat(
            ProviderChatRequest(
                providerId = ProviderId.OPENROUTER,
                modelId = "openai/gpt-4o-mini",
                apiKey = "sk-or-test-key",
                messages = listOf(InternalChatMessage(InternalTurnRole.USER, "Hi"))
            )
        ).toList()

        val completed = events.filterIsInstance<ProviderStreamEvent.Completed>().single()
        assertEquals("Hello world", completed.fullText)
        assertEquals(12, completed.inputTokens)
        assertEquals(4, completed.outputTokens)

        server.enqueue(
            MockResponse().setBody(
                """{"data":{"label":"Main Key","usage":1.25,"limit":10.0,"limit_remaining":8.75,"is_free_tier":false}}"""
            )
        )
        val quota = adapter.fetchQuota("sk-or-test-key").getOrNull()!!
        assertEquals(8.75, quota.remainingUsd!!, 0.001)
        assertEquals(false, quota.isFreeTier)
    }

    @Test
    fun `groq quota honestly reports USAGE_UNAVAILABLE`() = runTest {
        val groq = OpenAiCompatibleAdapter(ProviderId.GROQ, server.url("/openai/v1").toString(), httpClient)
        val res = groq.fetchQuota("gsk_test")
        assertFalse(res.isSuccess)
        assertEquals(AppErrorCode.USAGE_UNAVAILABLE, res.errorOrNull()?.code)
    }

    @Test
    fun `gemini adapter parses models streams grounding citations and reports quota unavailable`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "models": [
                    {
                      "name": "models/gemini-2.5-flash",
                      "displayName": "Gemini 2.5 Flash",
                      "inputTokenLimit": 1000000,
                      "supportedGenerationMethods": ["generateContent"]
                    },
                    {
                      "name": "models/text-embedding-004",
                      "supportedGenerationMethods": ["embedContent"]
                    }
                  ]
                }
                """.trimIndent()
            )
        )
        val gemini = GeminiAdapter(client = httpClient, baseUrl = server.url("/v1beta").toString())
        val models = gemini.fetchModels("AIzaTestKey1234567890").getOrNull().orEmpty()
        assertEquals(1, models.size)
        assertEquals("gemini-2.5-flash", models.first().modelId)

        val geminiSse = """
            data: {"candidates":[{"content":{"parts":[{"text":"Verified answer."}]},"finishReason":"STOP","groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://developer.android.com","title":"Android Developers"}}]}}],"usageMetadata":{"promptTokenCount":20,"candidatesTokenCount":5}}

            data: [DONE]
        """.trimIndent()
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(geminiSse)
        )
        val events = gemini.streamChat(
            ProviderChatRequest(
                providerId = ProviderId.GEMINI,
                modelId = "gemini-2.5-flash",
                apiKey = "AIzaTestKey1234567890",
                messages = listOf(InternalChatMessage(InternalTurnRole.USER, "Check docs")),
                enableGeminiGrounding = true
            )
        ).toList()

        val completed = events.filterIsInstance<ProviderStreamEvent.Completed>().single()
        assertEquals("Verified answer.", completed.fullText)
        assertEquals(1, completed.citations.size)
        assertEquals("https://developer.android.com", completed.citations.first().url)

        val quotaRes = gemini.fetchQuota("AIzaTestKey1234567890")
        assertEquals(AppErrorCode.USAGE_UNAVAILABLE, quotaRes.errorOrNull()?.code)
    }

    @Test
    fun `web page reader refuses loopback MockWebServer address`() = runTest {
        val reader = WebPageReader(httpClient)
        val localUrl = server.url("/secret").toString() // binds to 127.0.0.1 or localhost
        val res = reader.readPublicPage(localUrl)
        assertFalse(res.isSuccess)
        assertEquals(AppErrorCode.WEB_UNSAFE_ADDRESS, res.errorOrNull()?.code)
    }

    @Test
    fun `search service client calls Tavily when configured and reports missing setup otherwise`() = runTest {
        val vault = SecretVault(context, testCipherEngine)
        val prefsRepo = UserPreferencesRepository(context)
        prefsRepo.setSearchProviderType(SearchProviderType.NONE)

        val searchClient = SearchServiceClient(
            client = httpClient,
            secretVault = vault,
            preferencesRepository = prefsRepo,
            tavilyUrl = server.url("/search").toString()
        )

        val unconfigured = searchClient.search("kotlin coroutines")
        assertEquals(AppErrorCode.WEB_SEARCH_NOT_CONFIGURED, unconfigured.errorOrNull()?.code)

        prefsRepo.setSearchProviderType(SearchProviderType.TAVILY)
        vault.putSecret(SecretVault.SLOT_SEARCH_TAVILY_KEY, "tvly-test-key")
        server.enqueue(
            MockResponse().setBody(
                """{"results":[{"title":"Kotlin Docs","url":"https://kotlinlang.org","content":"Official guide"}]}"""
            )
        )
        val result = searchClient.search("kotlin coroutines")
        assertTrue(result.isSuccess)
        assertEquals("https://kotlinlang.org", result.getOrNull()?.results?.firstOrNull()?.url)
    }

    @Test
    fun `context manager warns on unsupported tools and provider switches and diff engine computes line edits`() {
        val cm = ContextManager()
        val now = System.currentTimeMillis()
        val convo = ConversationEntity(
            id = "c1",
            title = "Work",
            activeProviderId = ProviderId.GEMINI.name,
            activeModelId = "gemini-2.5-flash",
            createdAt = now,
            updatedAt = now
        )
        val msgs = listOf(
            MessageEntity("m1", "c1", MessageRole.USER.name, "Edit my file", MessageStatus.COMPLETED.name, createdAt = now)
        )
        val target = ProviderModelEntity(
            id = "GROQ::no-tools",
            providerId = ProviderId.GROQ.name,
            modelId = "no-tools",
            displayName = "No-Tools Model",
            contextWindow = 8000,
            supportsTools = false,
            fetchedAt = now
        )
        val warning = cm.evaluateModelSwitchWarning(convo, msgs, target, requiresTools = true)
        assertTrue(warning.needsWarning)
        assertTrue(warning.message.contains("tool-calling"))

        val diff = DiffEngine.computeLineDiff("line1\noldLine\nline3", "line1\nnewLine\nline3")
        assertTrue(diff.any { it.type == DiffLineType.REMOVED && it.text == "oldLine" })
        assertTrue(diff.any { it.type == DiffLineType.ADDED && it.text == "newLine" })
    }

    @Test
    fun `manual model add test and provider deletion behave cleanly`() = runTest {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.data.local.db.CairnDatabase::class.java
        ).allowMainThreadQueries().build()

        val vault = SecretVault(context, testCipherEngine)
        vault.clearAll()
        val gateway = com.example.data.remote.providers.ProviderGateway(
            secretVault = vault,
            modelDao = db.providerModelDao(),
            statusDao = db.providerStatusDao(),
            connectivityChecker = object : com.example.core.util.ConnectivityChecker {
                override val isOnline: kotlinx.coroutines.flow.StateFlow<Boolean> =
                    kotlinx.coroutines.flow.MutableStateFlow(true)
                override fun isCurrentlyOnline(): Boolean = true
            },
            adapters = mapOf(
                ProviderId.OPENROUTER to OpenAiCompatibleAdapter(
                    providerId = ProviderId.OPENROUTER,
                    baseUrl = server.url("/api/v1").toString(),
                    client = httpClient
                )
            )
        )

        val added = gateway.addManualModel(ProviderId.OPENROUTER, "  openai/o3-mini  ")!!
        assertEquals("openai/o3-mini", added.modelId)

        // Missing key should persist TEST_FAILED and actionable reason instead of failing silently
        val noKeyRes = gateway.testSingleModel(ProviderId.OPENROUTER, added.modelId)
        assertFalse(noKeyRes.isSuccess)
        val afterNoKey = db.providerModelDao().getModel(ProviderId.OPENROUTER.name, "openai/o3-mini")!!
        assertEquals(com.example.data.local.db.ModelVerificationStatus.TEST_FAILED.name, afterNoKey.status)
        assertTrue(afterNoKey.testErrorReason!!.contains("OpenRouter"))

        // Save key + simulate reasoning/model response without temperature parameter
        vault.putSecret(SecretVault.SLOT_OPENROUTER_KEY, "sk-or-test")
        server.enqueue(
            MockResponse().setBody(
                """{"choices":[{"message":{"content":"OK"}}],"usage":{"prompt_tokens":9,"completion_tokens":2}}"""
            )
        )
        val okRes = gateway.testSingleModel(ProviderId.OPENROUTER, added.modelId)
        assertTrue(okRes.isSuccess)
        val recordedReq = server.takeRequest()
        val reqBody = recordedReq.body.readUtf8()
        assertFalse(reqBody.contains("\"temperature\""))

        val afterOk = db.providerModelDao().getModel(ProviderId.OPENROUTER.name, "openai/o3-mini")!!
        assertEquals(com.example.data.local.db.ModelVerificationStatus.TESTED_OK.name, afterOk.status)

        // Deleting provider removes key and all its models
        gateway.deleteKey(ProviderId.OPENROUTER)
        assertFalse(gateway.hasKey(ProviderId.OPENROUTER))
        assertTrue(db.providerModelDao().getModelsForProvider(ProviderId.OPENROUTER.name).isEmpty())
        db.close()
    }
}
