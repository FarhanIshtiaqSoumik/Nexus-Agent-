package com.example

import android.content.Context
import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.core.error.AppErrorCode
import com.example.core.security.SecretVault
import com.example.core.security.VaultCipherEngine
import com.example.core.util.ConnectivityChecker
import com.example.data.local.db.CairnDatabase
import com.example.data.local.db.MissedRunPolicy
import com.example.data.local.db.ProviderId
import com.example.data.local.db.ProviderModelDao
import com.example.data.local.db.ProviderStatusDao
import com.example.data.local.db.ScheduledTaskEntity
import com.example.data.local.db.ScheduledTaskStatus
import com.example.data.local.db.TaskRecurrence
import com.example.data.local.db.TaskRunOutcome
import com.example.data.local.prefs.UserPreferencesRepository
import com.example.data.remote.connectors.GmailConnector
import com.example.data.remote.connectors.GoogleOAuthManager
import com.example.data.remote.providers.OpenAiCompatibleAdapter
import com.example.data.remote.providers.ProviderGateway
import com.example.domain.scheduler.GmailReviewRunner
import com.example.domain.scheduler.TaskScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
class SchedulerAndGmailReviewTests {

    private lateinit var context: Context
    private lateinit var db: CairnDatabase
    private lateinit var server: MockWebServer
    private lateinit var vault: SecretVault
    private lateinit var prefsRepo: UserPreferencesRepository
    private val httpClient = OkHttpClient()

    private val testCipherEngine = object : VaultCipherEngine {
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext
        override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext
    }

    private class FakeConnectivity(initialOnline: Boolean = true) : ConnectivityChecker {
        private val flow = MutableStateFlow(initialOnline)
        override val isOnline: StateFlow<Boolean> = flow
        override fun isCurrentlyOnline(): Boolean = flow.value
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, CairnDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().build()
        )
        server = MockWebServer()
        server.start()
        vault = SecretVault(context, testCipherEngine)
        vault.clearAll()
        prefsRepo = UserPreferencesRepository(context)
    }

    @After
    fun teardown() {
        server.shutdown()
        db.close()
    }

    @Test
    fun `gmail review skips OTP and creates single draft without sending or duplicating`() = runTest {
        val now = System.currentTimeMillis()
        // Seed OAuth access token + scopes + AI model
        vault.putSecret(SecretVault.SLOT_GOOGLE_ACCESS_TOKEN, "ya29.test_token")
        vault.putSecret(SecretVault.SLOT_GOOGLE_TOKEN_EXPIRY, (now + 3_600_000L).toString())
        vault.putSecret(
            SecretVault.SLOT_GOOGLE_SCOPES,
            "${GmailConnector.SCOPE_READ} ${GmailConnector.SCOPE_COMPOSE}"
        )
        vault.putSecret(SecretVault.SLOT_GROQ_KEY, "gsk_test_key_1234567890")
        prefsRepo.setDefaultModel(ProviderId.GROQ.name, "llama-3.3-70b")

        val oauthManager = GoogleOAuthManager(context, vault, db.connectorStateDao(), httpClient)
        val gmailConnector = GmailConnector(
            oauthManager = oauthManager,
            httpClient = httpClient,
            baseUrl = server.url("/gmail/v1").toString()
        )
        val gateway = ProviderGateway(
            secretVault = vault,
            modelDao = db.providerModelDao(),
            statusDao = db.providerStatusDao(),
            connectivityChecker = FakeConnectivity(true),
            adapters = mapOf(
                ProviderId.GROQ to OpenAiCompatibleAdapter(
                    providerId = ProviderId.GROQ,
                    baseUrl = server.url("/openai/v1").toString(),
                    client = httpClient
                )
            )
        )
        val runner = GmailReviewRunner(
            taskDao = db.scheduledTaskDao(),
            activityLogDao = db.activityLogDao(),
            connectivityChecker = FakeConnectivity(true),
            gmailConnector = gmailConnector,
            providerGateway = gateway,
            preferencesRepository = prefsRepo
        )

        val task = ScheduledTaskEntity(
            id = "gmail-daily",
            title = "Daily Gmail Review",
            description = "Draft replies",
            connectorId = "gmail",
            authorizedActionsJson = """["gmail_read_recent","gmail_create_draft"]""",
            scheduleHour = 8,
            scheduleMinute = 30,
            timezoneId = "UTC",
            maxItemsPerRun = 5,
            autoDraftApproved = true,
            status = ScheduledTaskStatus.UPCOMING.name,
            nextRunAt = now + 60_000L,
            createdAt = now,
            updatedAt = now
        )
        db.scheduledTaskDao().upsert(task)

        // 1. List messages -> 2 messages (msg-otp, msg-client)
        server.enqueue(MockResponse().setBody("""{"messages":[{"id":"msg-otp"},{"id":"msg-client"}]}"""))
        // 2. Read msg-otp
        val otpBodyB64 = Base64.encodeToString("Your verification code is 991204".toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP)
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "id":"msg-otp",
                  "threadId":"th-otp",
                  "snippet":"Your verification code is 991204",
                  "payload":{
                    "mimeType":"text/plain",
                    "headers":[
                      {"name":"From","value":"security@bank.example"},
                      {"name":"Subject","value":"Your login verification code"}
                    ],
                    "body":{"data":"$otpBodyB64"}
                  }
                }
                """.trimIndent()
            )
        )
        // 3. Read msg-client
        val clientBodyB64 = Base64.encodeToString("Hi, can we confirm tomorrow's delivery?".toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP)
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "id":"msg-client",
                  "threadId":"th-client",
                  "snippet":"Can we confirm tomorrow's delivery?",
                  "payload":{
                    "mimeType":"text/plain",
                    "headers":[
                      {"name":"From","value":"Alice Client <alice@client.example>"},
                      {"name":"Subject","value":"Delivery schedule"},
                      {"name":"Message-ID","value":"<msg123@client.example>"}
                    ],
                    "body":{"data":"$clientBodyB64"}
                  }
                }
                """.trimIndent()
            )
        )
        // 4. List existing drafts -> empty
        server.enqueue(MockResponse().setBody("""{"drafts":[]}"""))
        // 5. AI classification response for msg-client (non-SSE JSON fallback)
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "choices":[
                        {
                          "message":{"content":"{\"category\":\"CLIENT_REPLY\",\"draft_reply\":\"Hi Alice, yes tomorrow's delivery is on track.\"}"},
                          "finish_reason":"stop"
                        }
                      ],
                      "usage":{"prompt_tokens":30,"completion_tokens":15}
                    }
                    """.trimIndent()
                )
        )
        // 6. Create draft response
        server.enqueue(
            MockResponse().setBody(
                """{"id":"draft-abc","message":{"id":"m-draft","threadId":"th-client"}}"""
            )
        )

        val run1 = runner.execute(task, now)
        assertEquals(TaskRunOutcome.SUCCESS.name, run1.outcome)
        assertEquals(2, run1.inspectedCount)
        assertEquals(1, run1.draftedCount)
        assertEquals(1, run1.skippedCount)

        // Verify exact requests sent: must hit /drafts and NEVER /messages/send
        val recordedRequests = buildList {
            repeat(6) { add(server.takeRequest()) }
        }
        assertFalse(recordedRequests.any { it.path?.contains("/send") == true })
        val createDraftReq = recordedRequests.last()
        assertTrue(createDraftReq.path?.endsWith("/users/me/drafts") == true)
        assertTrue(createDraftReq.body.readUtf8().contains("th-client"))

        // Re-run with same inbox: should skip msg-client without creating duplicate draft
        server.enqueue(MockResponse().setBody("""{"messages":[{"id":"msg-otp"},{"id":"msg-client"}]}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"id":"msg-otp","threadId":"th-otp","snippet":"Your verification code is 991204","payload":{"headers":[{"name":"From","value":"security@bank.example"},{"name":"Subject","value":"Your login verification code"}],"body":{"data":"$otpBodyB64"}}}"""
            )
        )
        server.enqueue(
            MockResponse().setBody(
                """{"id":"msg-client","threadId":"th-client","snippet":"Can we confirm?","payload":{"headers":[{"name":"From","value":"alice@client.example"},{"name":"Subject","value":"Delivery schedule"}],"body":{"data":"$clientBodyB64"}}}"""
            )
        )
        server.enqueue(MockResponse().setBody("""{"drafts":[{"id":"draft-abc","message":{"id":"m-draft","threadId":"th-client"}}]}"""))

        val run2 = runner.execute(task, now + 60_000L)
        assertEquals(0, run2.draftedCount)
        assertEquals(2, run2.skippedCount)
    }

    @Test
    fun `gmail review records offline and missing permission cleanly`() = runTest {
        val now = System.currentTimeMillis()
        val oauthManager = GoogleOAuthManager(context, vault, db.connectorStateDao(), httpClient)
        val gmail = GmailConnector(oauthManager, httpClient, baseUrl = server.url("/gmail/v1").toString())
        val gateway = ProviderGateway(vault, db.providerModelDao(), db.providerStatusDao(), FakeConnectivity(false), emptyMap())

        val task = ScheduledTaskEntity(
            id = "t-err",
            title = "Gmail",
            description = "Test",
            connectorId = "gmail",
            authorizedActionsJson = "[]",
            scheduleHour = 8,
            scheduleMinute = 0,
            timezoneId = "UTC",
            status = ScheduledTaskStatus.UPCOMING.name,
            nextRunAt = now,
            createdAt = now,
            updatedAt = now
        )
        db.scheduledTaskDao().upsert(task)

        val offlineRunner = GmailReviewRunner(
            db.scheduledTaskDao(), db.activityLogDao(), FakeConnectivity(false), gmail, gateway, prefsRepo
        )
        val offlineRun = offlineRunner.execute(task, now)
        assertEquals(TaskRunOutcome.BLOCKED_OFFLINE.name, offlineRun.outcome)
        assertEquals(AppErrorCode.NET_OFFLINE.name, offlineRun.errorCode)

        val unauthRunner = GmailReviewRunner(
            db.scheduledTaskDao(), db.activityLogDao(), FakeConnectivity(true), gmail, gateway, prefsRepo
        )
        val unauthRun = unauthRunner.execute(task, now)
        assertEquals(TaskRunOutcome.BLOCKED_PERMISSION.name, unauthRun.outcome)
        assertEquals(AppErrorCode.CONNECTOR_NOT_CONNECTED.name, unauthRun.errorCode)
    }

    @Test
    fun `task scheduler reconciliation honors ASK and SKIP missed run policies`() = runTest {
        val scheduler = TaskScheduler(context, db.scheduledTaskDao())
        val twoHoursAgo = System.currentTimeMillis() - 2 * 60 * 60 * 1000L

        db.scheduledTaskDao().upsert(
            ScheduledTaskEntity(
                id = "ask-task",
                title = "Ask Task",
                description = "Test",
                connectorId = "gmail",
                authorizedActionsJson = "[]",
                scheduleHour = 9,
                scheduleMinute = 0,
                timezoneId = "UTC",
                recurrence = TaskRecurrence.DAILY.name,
                missedRunPolicy = MissedRunPolicy.ASK.name,
                status = ScheduledTaskStatus.UPCOMING.name,
                nextRunAt = twoHoursAgo,
                createdAt = twoHoursAgo,
                updatedAt = twoHoursAgo
            )
        )
        db.scheduledTaskDao().upsert(
            ScheduledTaskEntity(
                id = "skip-task",
                title = "Skip Task",
                description = "Test",
                connectorId = "gmail",
                authorizedActionsJson = "[]",
                scheduleHour = 9,
                scheduleMinute = 0,
                timezoneId = "UTC",
                recurrence = TaskRecurrence.DAILY.name,
                missedRunPolicy = MissedRunPolicy.SKIP.name,
                status = ScheduledTaskStatus.UPCOMING.name,
                nextRunAt = twoHoursAgo,
                createdAt = twoHoursAgo,
                updatedAt = twoHoursAgo
            )
        )

        scheduler.reconcileOnStartupOrBoot()

        val askAfter = db.scheduledTaskDao().getTask("ask-task")!!
        assertEquals(ScheduledTaskStatus.MISSED.name, askAfter.status)
        assertEquals(AppErrorCode.TASK_MISSED.name, askAfter.lastErrorCode)

        val skipAfter = db.scheduledTaskDao().getTask("skip-task")!!
        assertEquals(ScheduledTaskStatus.UPCOMING.name, skipAfter.status)
        assertTrue((skipAfter.nextRunAt ?: 0L) > System.currentTimeMillis())
    }
}
