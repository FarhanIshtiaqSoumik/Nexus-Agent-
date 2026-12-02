package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import com.example.core.security.SecretVault
import com.example.core.util.NetworkMonitor
import com.example.data.local.db.CairnDatabase
import com.example.data.local.db.ProviderId
import com.example.data.local.prefs.UserPreferencesRepository
import com.example.data.remote.connectors.CalendarConnector
import com.example.data.remote.connectors.DocsConnector
import com.example.data.remote.connectors.DriveConnector
import com.example.data.remote.connectors.GmailConnector
import com.example.data.remote.connectors.GoogleOAuthManager
import com.example.data.remote.connectors.LocalFileManager
import com.example.data.remote.connectors.SheetsConnector
import com.example.data.remote.providers.GeminiAdapter
import com.example.data.remote.providers.OpenAiCompatibleAdapter
import com.example.data.remote.providers.ProviderGateway
import com.example.data.remote.research.SearchServiceClient
import com.example.data.remote.research.WebPageReader
import com.example.domain.agent.AgentOrchestrator
import com.example.domain.agent.ContextManager
import com.example.domain.scheduler.GmailReviewRunner
import com.example.domain.scheduler.TaskScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val database: CairnDatabase = CairnDatabase.build(appContext)
    val preferencesRepository = UserPreferencesRepository(appContext)
    val secretVault = SecretVault(appContext)
    val networkMonitor = NetworkMonitor(appContext)

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    val providerGateway = ProviderGateway(
        secretVault = secretVault,
        modelDao = database.providerModelDao(),
        statusDao = database.providerStatusDao(),
        connectivityChecker = networkMonitor,
        adapters = mapOf(
            ProviderId.GROQ to OpenAiCompatibleAdapter(
                providerId = ProviderId.GROQ,
                baseUrl = "https://api.groq.com/openai/v1",
                client = httpClient
            ),
            ProviderId.OPENROUTER to OpenAiCompatibleAdapter(
                providerId = ProviderId.OPENROUTER,
                baseUrl = "https://openrouter.ai/api/v1",
                client = httpClient
            ),
            ProviderId.GEMINI to GeminiAdapter(
                client = httpClient
            )
        )
    )

    val webPageReader = WebPageReader(httpClient)
    val searchServiceClient = SearchServiceClient(httpClient, secretVault, preferencesRepository)
    val localFileManager = LocalFileManager(appContext, database.authorizedFileDao())
    val googleOAuthManager = GoogleOAuthManager(appContext, secretVault, database.connectorStateDao(), httpClient)
    val gmailConnector = GmailConnector(googleOAuthManager, httpClient)
    val driveConnector = DriveConnector(googleOAuthManager, httpClient)
    val docsConnector = DocsConnector(googleOAuthManager, httpClient)
    val sheetsConnector = SheetsConnector(googleOAuthManager, httpClient)
    val calendarConnector = CalendarConnector(googleOAuthManager, httpClient)
    val contextManager = ContextManager()

    val agentOrchestrator = AgentOrchestrator(
        conversationDao = database.conversationDao(),
        messageDao = database.messageDao(),
        modelDao = database.providerModelDao(),
        memoryDao = database.memoryDao(),
        activityLogDao = database.activityLogDao(),
        usageRecordDao = database.usageRecordDao(),
        preferencesRepository = preferencesRepository,
        connectivityChecker = networkMonitor,
        providerGateway = providerGateway,
        contextManager = contextManager,
        webPageReader = webPageReader,
        searchServiceClient = searchServiceClient,
        localFileManager = localFileManager,
        googleOAuthManager = googleOAuthManager,
        gmailConnector = gmailConnector,
        driveConnector = driveConnector,
        docsConnector = docsConnector,
        sheetsConnector = sheetsConnector,
        calendarConnector = calendarConnector,
    )

    val taskScheduler = TaskScheduler(appContext, database.scheduledTaskDao())
    val gmailReviewRunner = GmailReviewRunner(
        taskDao = database.scheduledTaskDao(),
        activityLogDao = database.activityLogDao(),
        connectivityChecker = networkMonitor,
        gmailConnector = gmailConnector,
        providerGateway = providerGateway,
        preferencesRepository = preferencesRepository
    )
}

class CairnApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        createNotificationChannels()
        appScope.launch {
            container.agentOrchestrator.recoverInterruptedTurnsOnStartup()
            container.taskScheduler.reconcileOnStartupOrBoot()
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_TASKS,
                getString(R.string.notification_channel_tasks_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = getString(R.string.notification_channel_tasks_desc)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_TASKS = "cairn_scheduled_tasks"
    }
}
