package com.example.domain.agent

import android.net.Uri
import com.example.core.error.AppError
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import com.example.core.security.AgentPolicyGuard
import com.example.core.security.SecretRedactor
import com.example.core.security.ToolSafetyPolicy
import com.example.core.util.ConnectivityChecker
import com.example.core.util.DiffEngine
import com.example.core.util.DiffLine
import com.example.core.util.TokenEstimator
import com.example.data.local.db.ActivityLogDao
import com.example.data.local.db.ActivityLogEntity
import com.example.data.local.db.ConversationDao
import com.example.data.local.db.MemoryDao
import com.example.data.local.db.MemoryItemEntity
import com.example.data.local.db.MemoryScope
import com.example.data.local.db.MemoryStatus
import com.example.data.local.db.MessageDao
import com.example.data.local.db.MessageEntity
import com.example.data.local.db.MessageRole
import com.example.data.local.db.MessageStatus
import com.example.data.local.db.ProviderId
import com.example.data.local.db.ProviderModelDao
import com.example.data.local.db.UsageRecordDao
import com.example.data.local.db.UsageRecordEntity
import com.example.data.local.prefs.EffortMode
import com.example.data.local.prefs.SearchProviderType
import com.example.data.local.prefs.UserPreferencesRepository
import com.example.data.remote.connectors.CalendarConnector
import com.example.data.remote.connectors.DocsConnector
import com.example.data.remote.connectors.DriveConnector
import com.example.data.remote.connectors.GmailConnector
import com.example.data.remote.connectors.GoogleOAuthManager
import com.example.data.remote.connectors.LocalFileManager
import com.example.data.remote.connectors.SheetsConnector
import com.example.data.remote.providers.InternalChatMessage
import com.example.data.remote.providers.InternalTurnRole
import com.example.data.remote.providers.ProviderGateway
import com.example.data.remote.providers.ProviderStreamEvent
import com.example.data.remote.providers.SourceCitation
import com.example.data.remote.providers.ToolCallRequest
import com.example.data.remote.providers.ToolExecutionRecord
import com.example.data.remote.research.SearchServiceClient
import com.example.data.remote.research.WebPageReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

sealed interface ApprovalOutcome {
    data class Approved(val editedPrimaryField: String? = null, val editedSecondaryField: String? = null) : ApprovalOutcome
    data object Rejected : ApprovalOutcome
}

data class PendingApproval(
    val id: String,
    val toolName: String,
    val actionTitle: String,
    val connectorLabel: String,
    val accountIdentity: String?,
    val destination: String,
    val primaryPreviewLabel: String,
    val primaryPreviewValue: String,
    val secondaryPreviewLabel: String? = null,
    val secondaryPreviewValue: String? = null,
    val editablePrimary: Boolean = false,
    val diffLines: List<DiffLine> = emptyList(),
    val warningNote: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

data class LiveTurnStatus(
    val conversationId: String? = null,
    val isRunning: Boolean = false,
    val phaseLabel: String = "",
    val pendingApproval: PendingApproval? = null,
    val streamingText: String = "",
    val activeToolRecords: List<ToolExecutionRecord> = emptyList(),
    val activeCitations: List<SourceCitation> = emptyList(),
)

class AgentOrchestrator(
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val modelDao: ProviderModelDao,
    private val memoryDao: MemoryDao,
    private val activityLogDao: ActivityLogDao,
    private val usageRecordDao: UsageRecordDao,
    private val preferencesRepository: UserPreferencesRepository,
    private val connectivityChecker: ConnectivityChecker,
    private val providerGateway: ProviderGateway,
    private val contextManager: ContextManager,
    private val webPageReader: WebPageReader,
    private val searchServiceClient: SearchServiceClient,
    private val localFileManager: LocalFileManager,
    private val googleOAuthManager: GoogleOAuthManager,
    private val gmailConnector: GmailConnector,
    private val driveConnector: DriveConnector,
    private val docsConnector: DocsConnector,
    private val sheetsConnector: SheetsConnector,
    private val calendarConnector: CalendarConnector,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val _liveTurn = MutableStateFlow(LiveTurnStatus())
    val liveTurn: StateFlow<LiveTurnStatus> = _liveTurn.asStateFlow()

    private var approvalDeferred: CompletableDeferred<ApprovalOutcome>? = null

    fun resolvePendingApproval(outcome: ApprovalOutcome) {
        approvalDeferred?.complete(outcome)
    }

    suspend fun recoverInterruptedTurnsOnStartup() {
        val inFlight = messageDao.getInFlightMessages()
        for (msg in inFlight) {
            messageDao.upsert(
                msg.copy(
                    status = MessageStatus.INTERRUPTED.name,
                    errorCode = AppErrorCode.REQUEST_CANCELLED.name,
                    errorMessage = "Response was interrupted when the app closed. Partial output is preserved."
                )
            )
        }
    }

    suspend fun runTurn(
        conversationId: String,
        userText: String,
        effortMode: EffortMode,
        researchEnabled: Boolean,
        attachedFileUri: Uri?,
    ) {
        val trimmedInput = userText.trim()
        if (trimmedInput.isEmpty()) return

        val conversation = conversationDao.getConversation(conversationId) ?: return
        val providerIdStr = conversation.activeProviderId ?: preferencesRepository.current().defaultProviderId
        val modelId = conversation.activeModelId ?: preferencesRepository.current().defaultModelId

        val providerId = providerIdStr?.let { runCatching { ProviderId.valueOf(it) }.getOrNull() }
        if (providerId == null || modelId.isNullOrBlank()) {
            persistErrorMessage(
                conversationId,
                AppError.from(
                    AppErrorCode.PROVIDER_MODEL_UNAVAILABLE,
                    overrideMessage = "Select a connected AI provider and model before sending a message."
                )
            )
            return
        }

        if (!providerGateway.hasKey(providerId)) {
            persistErrorMessage(conversationId, AppError.from(AppErrorCode.PROVIDER_KEY_INVALID))
            return
        }

        if (!connectivityChecker.isCurrentlyOnline()) {
            persistErrorMessage(conversationId, AppError.from(AppErrorCode.NET_OFFLINE))
            return
        }

        val prefs = preferencesRepository.current()
        // Budget pre-flight check (app-local safeguard)
        val startOfDay = LocalDate.now(ZoneId.systemDefault()).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val todaySpend = usageRecordDao.sumCostSince(startOfDay)
        if (prefs.appDailyBudgetUsd != null && todaySpend >= prefs.appDailyBudgetUsd) {
            persistErrorMessage(
                conversationId,
                AppError.from(
                    AppErrorCode.APP_BUDGET_REACHED,
                    overrideMessage = "Estimated app spend today ($${"%.4f".format(todaySpend)}) reached your configured daily safeguard ($${"%.2f".format(prefs.appDailyBudgetUsd)})."
                )
            )
            return
        }

        val now = System.currentTimeMillis()
        val attachmentLabel = attachedFileUri?.let { "Local file attached: $it" }

        val userMsg = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            role = MessageRole.USER.name,
            content = trimmedInput,
            status = MessageStatus.COMPLETED.name,
            providerId = providerId.name,
            modelId = modelId,
            effortMode = effortMode.name,
            attachmentsJson = attachmentLabel?.let { json.encodeToString(listOf(it)) },
            createdAt = now
        )
        messageDao.upsert(userMsg)

        val updatedTitle = if (conversation.title == "New chat" || conversation.title.isBlank()) {
            trimmedInput.replace("\n", " ").take(42)
        } else conversation.title
        conversationDao.upsert(
            conversation.copy(
                title = updatedTitle,
                draftInputText = "",
                activeProviderId = providerId.name,
                activeModelId = modelId,
                updatedAt = now
            )
        )

        val assistantMsgId = UUID.randomUUID().toString()
        val assistantPlaceholder = MessageEntity(
            id = assistantMsgId,
            conversationId = conversationId,
            role = MessageRole.ASSISTANT.name,
            content = "",
            status = MessageStatus.SENDING.name,
            providerId = providerId.name,
            modelId = modelId,
            effortMode = effortMode.name,
            createdAt = now + 1
        )
        messageDao.upsert(assistantPlaceholder)

        val modelEntity = modelDao.getModel(providerId.name, modelId)
        val memories = if (prefs.memoryRetrievalEnabled && !conversation.isTemporary) {
            memoryDao.getApprovedMemories()
        } else emptyList()

        val attachedSummary = attachedFileUri?.let { uri ->
            when (val f = localFileManager.readFile(uri)) {
                is AppResult.Success -> "Authorized local file \"${f.value.displayName}\" (URI: $uri, ${f.value.sizeBytes} bytes). Use local_file_read or local_file_propose_edit with this URI if needed."
                is AppResult.Failure -> "Attached file URI ($uri) failed to read: ${f.error.message}"
            }
        }

        val systemPrompt = contextManager.buildSystemPrompt(
            userDisplayName = prefs.userDisplayName,
            memories = memories,
            isTemporaryChat = conversation.isTemporary,
            attachedFileSummary = attachedSummary,
            researchEnabled = researchEnabled
        )

        val history = messageDao.getMessages(conversationId).filter { it.id != assistantMsgId }
        val builtContext = contextManager.buildPromptMessages(conversation, history, modelEntity, systemPrompt)

        if (builtContext.exceedsContextLimit) {
            val ctxErr = AppError.from(AppErrorCode.CONTEXT_TOO_LARGE)
            messageDao.upsert(
                assistantPlaceholder.copy(
                    status = MessageStatus.FAILED.name,
                    errorCode = ctxErr.code.name,
                    errorMessage = ctxErr.message,
                    errorRecovery = ctxErr.recoveryHint
                )
            )
            return
        }

        val allowTools = modelEntity?.supportsTools != false
        val tools = if (allowTools) {
            AgentTools.availableToolDefinitions(
                allowSearch = prefs.searchProviderType == SearchProviderType.TAVILY || prefs.searchProviderType == SearchProviderType.BRAVE,
                allowLocalFiles = true,
                allowGmail = googleOAuthManager.hasScope(GmailConnector.SCOPE_READ),
                allowDrive = googleOAuthManager.hasScope(DriveConnector.SCOPE_DRIVE_FILE),
                allowDocs = googleOAuthManager.hasScope(DocsConnector.SCOPE_DOCS),
                allowSheets = googleOAuthManager.hasScope(SheetsConnector.SCOPE_SHEETS),
                allowCalendar = googleOAuthManager.hasScope(CalendarConnector.SCOPE_CALENDAR_READ),
            )
        } else emptyList()

        val enableGeminiGrounding = researchEnabled &&
            providerId == ProviderId.GEMINI &&
            prefs.searchProviderType == SearchProviderType.GEMINI_GROUNDING

        val runningMessages = builtContext.messages.toMutableList()
        val toolRecords = mutableListOf<ToolExecutionRecord>()
        val citations = linkedMapOf<String, SourceCitation>()
        var totalInTokens = 0
        var totalOutTokens = 0
        var anyReportedTokens = false
        var totalCost = 0.0
        var anyCost = false
        var finalAssistantText = ""

        _liveTurn.value = LiveTurnStatus(
            conversationId = conversationId,
            isRunning = true,
            phaseLabel = "Preparing ${providerId.displayName} (${modelId})..."
        )

        try {
            var step = 0
            while (step <= effortMode.maxToolSteps) {
                _liveTurn.value = _liveTurn.value.copy(
                    phaseLabel = if (step == 0) "Streaming response..." else "Continuing after tool step $step..."
                )

                var completedEvent: ProviderStreamEvent.Completed? = null
                var failedEvent: ProviderStreamEvent.Failed? = null
                val streamText = StringBuilder()

                providerGateway.streamChat(
                    providerId = providerId,
                    modelId = modelId,
                    messages = runningMessages,
                    tools = if (step < effortMode.maxToolSteps) tools else emptyList(),
                    effortMode = effortMode,
                    enableGeminiGrounding = enableGeminiGrounding
                ).collect { ev ->
                    when (ev) {
                        is ProviderStreamEvent.TextDelta -> {
                            streamText.append(ev.delta)
                            _liveTurn.value = _liveTurn.value.copy(streamingText = streamText.toString())
                        }
                        is ProviderStreamEvent.Completed -> completedEvent = ev
                        is ProviderStreamEvent.Failed -> failedEvent = ev
                    }
                }

                if (failedEvent != null) {
                    val fail = failedEvent!!
                    val partial = fail.partialText.ifBlank { finalAssistantText }
                    messageDao.upsert(
                        assistantPlaceholder.copy(
                            content = partial,
                            status = MessageStatus.FAILED.name,
                            errorCode = fail.error.code.name,
                            errorMessage = fail.error.message,
                            errorRecovery = fail.error.recoveryHint,
                            errorDetails = fail.error.sanitizedDetails,
                            toolCallsJson = if (toolRecords.isNotEmpty()) json.encodeToString(toolRecords) else null,
                            citationsJson = if (citations.isNotEmpty()) json.encodeToString(citations.values.toList()) else null,
                        )
                    )
                    return
                }

                val comp = completedEvent ?: break
                comp.citations.forEach { citations.putIfAbsent(it.url, it) }
                if (comp.inputTokens != null || comp.outputTokens != null) {
                    anyReportedTokens = true
                    totalInTokens += comp.inputTokens ?: 0
                    totalOutTokens += comp.outputTokens ?: 0
                }
                val stepCost = comp.reportedCostUsd ?: TokenEstimator.estimateCostUsd(
                    comp.inputTokens ?: builtContext.estimatedInputTokens,
                    comp.outputTokens ?: TokenEstimator.estimateTokens(comp.fullText),
                    modelEntity?.inputPricePerMillion,
                    modelEntity?.outputPricePerMillion
                )
                if (stepCost != null) {
                    anyCost = true
                    totalCost += stepCost
                }

                if (comp.toolCalls.isEmpty()) {
                    finalAssistantText = comp.fullText
                    break
                }

                // Assistant asked to invoke tools
                runningMessages += InternalChatMessage(
                    role = InternalTurnRole.ASSISTANT,
                    content = comp.fullText,
                    toolCalls = comp.toolCalls
                )

                for (call in comp.toolCalls) {
                    val toolOutcomeText = executeToolCallWithPolicy(
                        conversationId = conversationId,
                        isTemporary = conversation.isTemporary,
                        call = call,
                        toolRecords = toolRecords,
                        citations = citations
                    )
                    runningMessages += InternalChatMessage(
                        role = InternalTurnRole.TOOL,
                        content = toolOutcomeText,
                        toolCallId = call.id,
                        toolName = call.name
                    )
                }
                step++
            }

            val finalIn = if (anyReportedTokens) totalInTokens else builtContext.estimatedInputTokens
            val finalOut = if (anyReportedTokens) totalOutTokens else TokenEstimator.estimateTokens(finalAssistantText)
            val finalStatus = if (finalAssistantText.isBlank() && toolRecords.isNotEmpty()) {
                MessageStatus.COMPLETED
            } else {
                MessageStatus.COMPLETED
            }

            val fallbackContent = if (toolRecords.isNotEmpty()) {
                "Completed tool actions."
            } else {
                "(The model returned an empty response.)"
            }
            messageDao.upsert(
                assistantPlaceholder.copy(
                    content = finalAssistantText.ifBlank { fallbackContent },
                    status = finalStatus.name,
                    inputTokens = finalIn,
                    outputTokens = finalOut,
                    estimatedCostUsd = if (anyCost) totalCost else null,
                    citationsJson = if (citations.isNotEmpty()) json.encodeToString(citations.values.toList()) else null,
                    toolCallsJson = if (toolRecords.isNotEmpty()) json.encodeToString(toolRecords) else null,
                )
            )

            usageRecordDao.insert(
                UsageRecordEntity(
                    id = UUID.randomUUID().toString(),
                    timestamp = System.currentTimeMillis(),
                    conversationId = conversationId,
                    providerId = providerId.name,
                    modelId = modelId,
                    inputTokens = finalIn,
                    outputTokens = finalOut,
                    estimatedCostUsd = if (anyCost) totalCost else null,
                    pricingTimestamp = modelEntity?.pricingTimestamp,
                    isEstimated = !anyReportedTokens
                )
            )
            conversationDao.upsert(
                conversationDao.getConversation(conversationId)?.copy(updatedAt = System.currentTimeMillis()) ?: return
            )
        } catch (ce: CancellationException) {
            val partial = _liveTurn.value.streamingText
            messageDao.upsert(
                assistantPlaceholder.copy(
                    content = partial,
                    status = MessageStatus.STOPPED.name,
                    errorCode = AppErrorCode.REQUEST_CANCELLED.name,
                    errorMessage = AppErrorCode.REQUEST_CANCELLED.defaultMessage,
                    errorRecovery = AppErrorCode.REQUEST_CANCELLED.recoveryHint,
                    toolCallsJson = if (toolRecords.isNotEmpty()) json.encodeToString(toolRecords) else null,
                    citationsJson = if (citations.isNotEmpty()) json.encodeToString(citations.values.toList()) else null,
                )
            )
            throw ce
        } finally {
            approvalDeferred?.cancel()
            approvalDeferred = null
            _liveTurn.value = LiveTurnStatus()
        }
    }

    private suspend fun executeToolCallWithPolicy(
        conversationId: String,
        isTemporary: Boolean,
        call: ToolCallRequest,
        toolRecords: MutableList<ToolExecutionRecord>,
        citations: MutableMap<String, SourceCitation>,
    ): String {
        val policy = when (val p = AgentPolicyGuard.evaluateToolPolicy(call.name)) {
            is AppResult.Success -> p.value
            is AppResult.Failure -> {
                logActivity(conversationId, "policy", call.name, call.name, "REJECTED", "FAILED", p.error.code.name, p.error.message)
                toolRecords += ToolExecutionRecord(call.id, call.name, call.name, false, p.error.message, p.error.code.name)
                return "TOOL_ERROR [${p.error.code.name}]: ${p.error.message}"
            }
        }

        val args = runCatching { json.parseToJsonElement(call.argumentsJson).jsonObject }.getOrNull()
            ?: return "TOOL_ERROR [PROVIDER_RESPONSE_INVALID]: Invalid JSON arguments."

        _liveTurn.value = _liveTurn.value.copy(phaseLabel = "Running ${call.name}...")

        return when (call.name.lowercase()) {
            "web_read_url" -> handleWebReadUrl(conversationId, call, args, toolRecords, citations)
            "web_search" -> handleWebSearch(conversationId, call, args, toolRecords, citations)
            "local_file_read" -> handleLocalFileRead(conversationId, call, args, toolRecords)
            "local_file_search" -> handleLocalFileSearch(conversationId, call, args, toolRecords)
            "local_file_propose_edit" -> handleLocalFileProposeEdit(conversationId, call, args, toolRecords)
            "gmail_list_messages" -> handleGmailList(conversationId, call, args, toolRecords)
            "gmail_read_message" -> handleGmailRead(conversationId, call, args, toolRecords)
            "gmail_list_drafts" -> handleGmailListDrafts(conversationId, call, toolRecords)
            "gmail_propose_draft" -> handleGmailProposeDraft(conversationId, call, args, toolRecords)
            "gmail_propose_draft_update" -> handleGmailProposeDraftUpdate(conversationId, call, args, toolRecords)
            "drive_list_files" -> handleDriveList(conversationId, call, args, toolRecords)
            "drive_read_file" -> handleDriveRead(conversationId, call, args, toolRecords)
            "docs_read_document" -> handleDocsRead(conversationId, call, args, toolRecords)
            "docs_propose_edit" -> handleDocsProposeEdit(conversationId, call, args, toolRecords)
            "sheets_read_range" -> handleSheetsRead(conversationId, call, args, toolRecords)
            "sheets_propose_edit" -> handleSheetsProposeEdit(conversationId, call, args, toolRecords)
            "calendar_list_calendars" -> handleCalendarListCalendars(conversationId, call, toolRecords)
            "calendar_list_events" -> handleCalendarListEvents(conversationId, call, args, toolRecords)
            "calendar_propose_event" -> handleCalendarProposeEvent(conversationId, call, args, toolRecords)
            "memory_propose_save" -> handleMemoryProposeSave(conversationId, isTemporary, call, args, toolRecords)
            else -> {
                if (policy == ToolSafetyPolicy.FORBIDDEN) "TOOL_ERROR: Forbidden"
                else "TOOL_ERROR: Unsupported tool ${call.name}"
            }
        }
    }

    private suspend fun requestApproval(proposal: PendingApproval): ApprovalOutcome {
        val deferred = CompletableDeferred<ApprovalOutcome>()
        approvalDeferred = deferred
        _liveTurn.value = _liveTurn.value.copy(
            phaseLabel = "Waiting for your approval: ${proposal.actionTitle}",
            pendingApproval = proposal
        )
        return try {
            deferred.await()
        } finally {
            approvalDeferred = null
            _liveTurn.value = _liveTurn.value.copy(pendingApproval = null)
        }
    }

    private suspend fun handleWebReadUrl(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
        citations: MutableMap<String, SourceCitation>,
    ): String {
        val url = when (val r = AgentPolicyGuard.requireStringArg(args, "url", 2048)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        return when (val res = webPageReader.readPublicPage(url)) {
            is AppResult.Success -> {
                val p = res.value
                citations.putIfAbsent(
                    p.finalUrl,
                    SourceCitation(p.title, p.finalUrl, p.accessedAtEpochMs, p.publishedDate, p.extractedText.take(280), true)
                )
                records += ToolExecutionRecord(call.id, call.name, p.finalUrl, true, "Read \"${p.title}\" (${p.extractedText.length} chars)")
                logActivity(conversationId, "web", call.name, p.finalUrl, "AUTO_READ", "SUCCESS", null, "Title: ${p.title}")
                AgentPolicyGuard.fenceUntrustedData("Web Page ${p.finalUrl}", "Title: ${p.title}\nPublished: ${p.publishedDate ?: "Unknown"}\n\n${p.extractedText}")
            }
            is AppResult.Failure -> {
                citations.putIfAbsent(url, SourceCitation(url, url, System.currentTimeMillis(), null, res.error.message, false))
                records += ToolExecutionRecord(call.id, call.name, url, false, res.error.message, res.error.code.name)
                logActivity(conversationId, "web", call.name, url, "AUTO_READ", "FAILED", res.error.code.name, res.error.message)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleWebSearch(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
        citations: MutableMap<String, SourceCitation>,
    ): String {
        val query = when (val r = AgentPolicyGuard.requireStringArg(args, "query", 500)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        return when (val res = searchServiceClient.search(query)) {
            is AppResult.Success -> {
                res.value.results.forEach { citations.putIfAbsent(it.url, it) }
                records += ToolExecutionRecord(call.id, call.name, query, true, "${res.value.results.size} result(s) via ${res.value.providerLabel}")
                logActivity(conversationId, "web", call.name, query, "AUTO_READ", "SUCCESS", null, "${res.value.results.size} results")
                val body = res.value.results.joinToString("\n\n") { c ->
                    "Title: ${c.title}\nURL: ${c.url}\nPublished: ${c.publishedDate ?: "Unknown"}\nSnippet: ${c.snippet.orEmpty()}"
                }
                AgentPolicyGuard.fenceUntrustedData("Web Search (${res.value.providerLabel})", body)
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, query, false, res.error.message, res.error.code.name)
                logActivity(conversationId, "web", call.name, query, "AUTO_READ", "FAILED", res.error.code.name, res.error.message)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleLocalFileRead(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val uriStr = when (val r = AgentPolicyGuard.requireStringArg(args, "uri", 2048)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        return when (val res = localFileManager.readFile(Uri.parse(uriStr))) {
            is AppResult.Success -> {
                val f = res.value
                records += ToolExecutionRecord(call.id, call.name, f.displayName, true, "Read ${f.sizeBytes} bytes")
                logActivity(conversationId, "local_files", call.name, f.displayName, "AUTO_READ", "SUCCESS", null, "${f.sizeBytes} bytes")
                AgentPolicyGuard.fenceUntrustedData("Local File ${f.displayName}", f.content)
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, uriStr, false, res.error.message, res.error.code.name)
                logActivity(conversationId, "local_files", call.name, uriStr, "AUTO_READ", "FAILED", res.error.code.name, res.error.message)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleLocalFileSearch(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val uriStr = when (val r = AgentPolicyGuard.requireStringArg(args, "uri", 2048)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val query = when (val r = AgentPolicyGuard.requireStringArg(args, "query", 256)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        return when (val res = localFileManager.readFile(Uri.parse(uriStr))) {
            is AppResult.Success -> {
                val matches = res.value.content.lines()
                    .mapIndexedNotNull { idx, line ->
                        if (line.contains(query, ignoreCase = true)) "L${idx + 1}: $line" else null
                    }
                    .take(50)
                records += ToolExecutionRecord(call.id, call.name, res.value.displayName, true, "${matches.size} matching line(s)")
                logActivity(conversationId, "local_files", call.name, res.value.displayName, "AUTO_READ", "SUCCESS", null, "${matches.size} matches")
                AgentPolicyGuard.fenceUntrustedData("Search in ${res.value.displayName}", matches.joinToString("\n").ifBlank { "No matches found." })
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, uriStr, false, res.error.message, res.error.code.name)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleLocalFileProposeEdit(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val uriStr = when (val r = AgentPolicyGuard.requireStringArg(args, "uri", 2048)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val newContent = when (val r = AgentPolicyGuard.requireStringArg(args, "new_content", 500_000)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val summary = AgentPolicyGuard.optionalStringArg(args, "summary", 300) ?: "Proposed file edit"

        val loaded = when (val res = localFileManager.readFile(Uri.parse(uriStr))) {
            is AppResult.Success -> res.value
            is AppResult.Failure -> return "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
        }

        val diff = DiffEngine.computeLineDiff(loaded.content, newContent)
        val outcome = requestApproval(
            PendingApproval(
                id = UUID.randomUUID().toString(),
                toolName = call.name,
                actionTitle = "Save edit to ${loaded.displayName}",
                connectorLabel = "Local Files",
                accountIdentity = if (loaded.isPersistable) "Persisted write access" else "Temporary session write access",
                destination = loaded.displayName,
                primaryPreviewLabel = "Summary",
                primaryPreviewValue = summary,
                diffLines = diff,
                warningNote = if (!loaded.isWritable) "This file appears read-only; saving may fail." else null
            )
        )

        return when (outcome) {
            ApprovalOutcome.Rejected -> {
                records += ToolExecutionRecord(call.id, call.name, loaded.displayName, false, "User rejected edit", AppErrorCode.APPROVAL_REJECTED.name)
                logActivity(conversationId, "local_files", call.name, loaded.displayName, "REJECTED", "CANCELLED", AppErrorCode.APPROVAL_REJECTED.name, summary)
                "TOOL_REJECTED: User did not approve saving changes to ${loaded.displayName}."
            }
            is ApprovalOutcome.Approved -> {
                when (val saveRes = localFileManager.saveFileWithConflictCheck(loaded, newContent)) {
                    is AppResult.Success -> {
                        records += ToolExecutionRecord(call.id, call.name, loaded.displayName, true, "Saved & verified (${saveRes.value.sizeBytes} bytes)")
                        logActivity(conversationId, "local_files", call.name, loaded.displayName, "APPROVED", "SUCCESS", null, summary)
                        "Saved edit to ${loaded.displayName} and verified persisted bytes (${saveRes.value.sizeBytes} bytes)."
                    }
                    is AppResult.Failure -> {
                        records += ToolExecutionRecord(call.id, call.name, loaded.displayName, false, saveRes.error.message, saveRes.error.code.name)
                        logActivity(conversationId, "local_files", call.name, loaded.displayName, "APPROVED", "FAILED", saveRes.error.code.name, saveRes.error.message)
                        "TOOL_ERROR [${saveRes.error.code.name}]: ${saveRes.error.message}"
                    }
                }
            }
        }
    }

    private suspend fun handleGmailList(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val query = AgentPolicyGuard.optionalStringArg(args, "query", 256).orEmpty()
        val max = args["max_results"]?.jsonPrimitive?.intOrNull ?: 8
        return when (val res = gmailConnector.listMessages(query, max)) {
            is AppResult.Success -> {
                records += ToolExecutionRecord(call.id, call.name, "Gmail (${res.value.size} msg)", true, "Listed ${res.value.size} message(s)")
                logActivity(conversationId, "gmail", call.name, query.ifBlank { "inbox" }, "AUTO_READ", "SUCCESS", null, "${res.value.size} messages")
                val formatted = res.value.joinToString("\n---\n") { m ->
                    val isOtp = AgentPolicyGuard.isLikelyOtpOrSensitiveAuthContent(m.subject, m.snippet)
                    val safeSnippet = if (isOtp) "[OTP/Verification snippet withheld for security]" else SecretRedactor.redact(m.snippet)
                    "ID: ${m.id}\nThreadID: ${m.threadId}\nFrom: ${m.from}\nSubject: ${m.subject}\nDate: ${m.date}\nSnippet: $safeSnippet"
                }
                AgentPolicyGuard.fenceUntrustedData("Gmail Messages", formatted.ifBlank { "No matching messages." })
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, "Gmail", false, res.error.message, res.error.code.name)
                logActivity(conversationId, "gmail", call.name, "Gmail", "AUTO_READ", "FAILED", res.error.code.name, res.error.message)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleGmailRead(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val msgId = when (val r = AgentPolicyGuard.requireStringArg(args, "message_id", 256)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        return when (val res = gmailConnector.readMessage(msgId)) {
            is AppResult.Success -> {
                val m = res.value
                val isOtp = AgentPolicyGuard.isLikelyOtpOrSensitiveAuthContent(m.subject, m.bodyText)
                val body = if (isOtp) "[Message appears to contain an OTP or verification code. Full body withheld.]" else SecretRedactor.redact(m.bodyText)
                records += ToolExecutionRecord(call.id, call.name, m.subject, true, "Read message from ${m.from}")
                logActivity(conversationId, "gmail", call.name, m.id, "AUTO_READ", "SUCCESS", null, "From: ${m.from}")
                AgentPolicyGuard.fenceUntrustedData(
                    "Gmail Message ${m.id}",
                    "ID: ${m.id}\nThreadID: ${m.threadId}\nMessage-ID Header: ${m.messageIdHeader.orEmpty()}\nFrom: ${m.from}\nTo: ${m.to}\nSubject: ${m.subject}\nDate: ${m.date}\n\n$body"
                )
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, msgId, false, res.error.message, res.error.code.name)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleGmailListDrafts(
        conversationId: String,
        call: ToolCallRequest,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        return when (val res = gmailConnector.listDrafts()) {
            is AppResult.Success -> {
                records += ToolExecutionRecord(call.id, call.name, "Gmail drafts", true, "Listed ${res.value.size} draft(s)")
                logActivity(conversationId, "gmail", call.name, "drafts", "AUTO_READ", "SUCCESS", null, "${res.value.size} drafts")
                val text = res.value.joinToString("\n") { "DraftID=${it.draftId}, MessageID=${it.messageId}, ThreadID=${it.threadId}" }
                AgentPolicyGuard.fenceUntrustedData("Gmail Drafts", text.ifBlank { "No drafts found." })
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, "Gmail drafts", false, res.error.message, res.error.code.name)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleGmailProposeDraft(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val to = when (val r = AgentPolicyGuard.requireStringArg(args, "to", 320)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val subject = when (val r = AgentPolicyGuard.requireStringArg(args, "subject", 500)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val body = when (val r = AgentPolicyGuard.requireStringArg(args, "body", 20_000)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val threadId = AgentPolicyGuard.optionalStringArg(args, "thread_id", 256)
        val inReplyTo = AgentPolicyGuard.optionalStringArg(args, "in_reply_to", 512)
        val accountEmail = googleOAuthManager.getConnectedEmail()

        val outcome = requestApproval(
            PendingApproval(
                id = UUID.randomUUID().toString(),
                toolName = call.name,
                actionTitle = "Create Gmail Draft (Never Sends)",
                connectorLabel = "Gmail",
                accountIdentity = accountEmail,
                destination = "To: $to" + if (threadId != null) " (Thread $threadId)" else "",
                primaryPreviewLabel = "Draft Body",
                primaryPreviewValue = body,
                secondaryPreviewLabel = "Subject",
                secondaryPreviewValue = subject,
                editablePrimary = true,
                warningNote = "This saves a draft in Gmail. Agenty will never send it automatically."
            )
        )

        return when (outcome) {
            ApprovalOutcome.Rejected -> {
                records += ToolExecutionRecord(call.id, call.name, to, false, "Draft rejected by user", AppErrorCode.APPROVAL_REJECTED.name)
                logActivity(conversationId, "gmail", call.name, to, "REJECTED", "CANCELLED", AppErrorCode.APPROVAL_REJECTED.name, "Subject: $subject")
                "TOOL_REJECTED: User rejected creating this Gmail draft."
            }
            is ApprovalOutcome.Approved -> {
                val finalBody = outcome.editedPrimaryField ?: body
                val finalSubject = outcome.editedSecondaryField ?: subject
                when (val res = gmailConnector.createDraft(to, finalSubject, finalBody, threadId, inReplyTo, inReplyTo)) {
                    is AppResult.Success -> {
                        records += ToolExecutionRecord(call.id, call.name, to, true, "Created Gmail draft ${res.value.draftId}")
                        logActivity(conversationId, "gmail", call.name, to, "APPROVED", "SUCCESS", null, "DraftID: ${res.value.draftId}")
                        "Gmail draft created successfully (DraftID: ${res.value.draftId}, ThreadID: ${res.value.threadId ?: "new"}). Remind the user to review and send it in Gmail."
                    }
                    is AppResult.Failure -> {
                        records += ToolExecutionRecord(call.id, call.name, to, false, res.error.message, res.error.code.name)
                        logActivity(conversationId, "gmail", call.name, to, "APPROVED", "FAILED", res.error.code.name, res.error.message)
                        "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
                    }
                }
            }
        }
    }

    private suspend fun handleGmailProposeDraftUpdate(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val draftId = when (val r = AgentPolicyGuard.requireStringArg(args, "draft_id", 256)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val to = when (val r = AgentPolicyGuard.requireStringArg(args, "to", 320)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val subject = when (val r = AgentPolicyGuard.requireStringArg(args, "subject", 500)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val body = when (val r = AgentPolicyGuard.requireStringArg(args, "body", 20_000)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val threadId = AgentPolicyGuard.optionalStringArg(args, "thread_id", 256)

        val outcome = requestApproval(
            PendingApproval(
                id = UUID.randomUUID().toString(),
                toolName = call.name,
                actionTitle = "Update Gmail Draft $draftId",
                connectorLabel = "Gmail",
                accountIdentity = googleOAuthManager.getConnectedEmail(),
                destination = "Draft $draftId -> To: $to",
                primaryPreviewLabel = "Updated Draft Body",
                primaryPreviewValue = body,
                secondaryPreviewLabel = "Subject",
                secondaryPreviewValue = subject,
                editablePrimary = true,
                warningNote = "Updates the existing Gmail draft without sending."
            )
        )

        return when (outcome) {
            ApprovalOutcome.Rejected -> {
                records += ToolExecutionRecord(call.id, call.name, draftId, false, "Update rejected", AppErrorCode.APPROVAL_REJECTED.name)
                logActivity(conversationId, "gmail", call.name, draftId, "REJECTED", "CANCELLED", AppErrorCode.APPROVAL_REJECTED.name, null)
                "TOOL_REJECTED: User rejected updating Gmail draft $draftId."
            }
            is ApprovalOutcome.Approved -> {
                val finalBody = outcome.editedPrimaryField ?: body
                val finalSubject = outcome.editedSecondaryField ?: subject
                when (val res = gmailConnector.updateDraft(draftId, to, finalSubject, finalBody, threadId)) {
                    is AppResult.Success -> {
                        records += ToolExecutionRecord(call.id, call.name, draftId, true, "Updated Gmail draft ${res.value.draftId}")
                        logActivity(conversationId, "gmail", call.name, draftId, "APPROVED", "SUCCESS", null, "Updated draft")
                        "Gmail draft ${res.value.draftId} updated (not sent)."
                    }
                    is AppResult.Failure -> {
                        records += ToolExecutionRecord(call.id, call.name, draftId, false, res.error.message, res.error.code.name)
                        "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
                    }
                }
            }
        }
    }

    private suspend fun handleDriveList(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val query = AgentPolicyGuard.optionalStringArg(args, "query", 256).orEmpty()
        return when (val res = driveConnector.listAuthorizedFiles(query)) {
            is AppResult.Success -> {
                records += ToolExecutionRecord(call.id, call.name, "Drive", true, "${res.value.size} authorized file(s)")
                logActivity(conversationId, "drive", call.name, query.ifBlank { "authorized files" }, "AUTO_READ", "SUCCESS", null, "${res.value.size} files")
                val text = res.value.joinToString("\n") { "${it.name} (ID=${it.id}, mime=${it.mimeType}, mod=${it.modifiedTime})" }
                AgentPolicyGuard.fenceUntrustedData("Google Drive (drive.file scope only)", text.ifBlank { "No app-authorized Drive files found." })
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, "Drive", false, res.error.message, res.error.code.name)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleDriveRead(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val fileId = when (val r = AgentPolicyGuard.requireStringArg(args, "file_id", 256)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        return when (val res = driveConnector.readTextFile(fileId)) {
            is AppResult.Success -> {
                records += ToolExecutionRecord(call.id, call.name, fileId, true, "Read ${res.value.length} chars")
                logActivity(conversationId, "drive", call.name, fileId, "AUTO_READ", "SUCCESS", null, "${res.value.length} chars")
                AgentPolicyGuard.fenceUntrustedData("Drive File $fileId", res.value)
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, fileId, false, res.error.message, res.error.code.name)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleDocsRead(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val docId = when (val r = AgentPolicyGuard.requireStringArg(args, "document_id", 256)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        return when (val res = docsConnector.readDocument(docId)) {
            is AppResult.Success -> {
                val d = res.value
                records += ToolExecutionRecord(call.id, call.name, d.title, true, "Read Doc (rev=${d.revisionId ?: "unknown"})")
                logActivity(conversationId, "docs", call.name, d.title, "AUTO_READ", "SUCCESS", null, "Revision ${d.revisionId}")
                AgentPolicyGuard.fenceUntrustedData("Google Doc ${d.title} (revisionId=${d.revisionId})", d.bodyText)
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, docId, false, res.error.message, res.error.code.name)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleDocsProposeEdit(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val docId = when (val r = AgentPolicyGuard.requireStringArg(args, "document_id", 256)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val findText = when (val r = AgentPolicyGuard.requireStringArg(args, "find_text", 4000)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val replaceText = when (val r = AgentPolicyGuard.requireStringArg(args, "replace_text", 4000)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val revId = AgentPolicyGuard.optionalStringArg(args, "required_revision_id", 256)

        val diff = DiffEngine.computeLineDiff(findText, replaceText)
        val outcome = requestApproval(
            PendingApproval(
                id = UUID.randomUUID().toString(),
                toolName = call.name,
                actionTitle = "Edit Google Doc",
                connectorLabel = "Google Docs",
                accountIdentity = googleOAuthManager.getConnectedEmail(),
                destination = "Document ID: $docId",
                primaryPreviewLabel = "Proposed Replacement",
                primaryPreviewValue = replaceText,
                secondaryPreviewLabel = "Matching Text",
                secondaryPreviewValue = findText,
                diffLines = diff,
                warningNote = "Plain text replacement only; complex formatting inside matched spans is not guaranteed."
            )
        )

        return when (outcome) {
            ApprovalOutcome.Rejected -> {
                records += ToolExecutionRecord(call.id, call.name, docId, false, "Doc edit rejected", AppErrorCode.APPROVAL_REJECTED.name)
                logActivity(conversationId, "docs", call.name, docId, "REJECTED", "CANCELLED", AppErrorCode.APPROVAL_REJECTED.name, null)
                "TOOL_REJECTED: User rejected the Google Doc edit."
            }
            is ApprovalOutcome.Approved -> {
                when (val res = docsConnector.replaceAllText(docId, findText, replaceText, revId)) {
                    is AppResult.Success -> {
                        records += ToolExecutionRecord(call.id, call.name, docId, true, res.value)
                        logActivity(conversationId, "docs", call.name, docId, "APPROVED", "SUCCESS", null, res.value)
                        res.value
                    }
                    is AppResult.Failure -> {
                        records += ToolExecutionRecord(call.id, call.name, docId, false, res.error.message, res.error.code.name)
                        "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
                    }
                }
            }
        }
    }

    private suspend fun handleSheetsRead(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val sheetId = when (val r = AgentPolicyGuard.requireStringArg(args, "spreadsheet_id", 256)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val range = AgentPolicyGuard.optionalStringArg(args, "range", 128).orEmpty()
        return when (val res = sheetsConnector.readRange(sheetId, range)) {
            is AppResult.Success -> {
                val s = res.value
                records += ToolExecutionRecord(call.id, call.name, "${s.title} (${s.range})", true, "Read ${s.displayValues.size} row(s)")
                logActivity(conversationId, "sheets", call.name, "${s.title}!${s.range}", "AUTO_READ", "SUCCESS", null, "${s.displayValues.size} rows")
                val rowsStr = s.displayValues.zip(s.formulaValues).mapIndexed { rIdx, (disp, form) ->
                    val cells = disp.mapIndexed { cIdx, v ->
                        val f = form.getOrNull(cIdx)
                        if (f != null && f.startsWith("=")) "$v [formula: $f]" else v
                    }
                    "Row ${rIdx + 1}: ${cells.joinToString(" | ")}"
                }.joinToString("\n")
                AgentPolicyGuard.fenceUntrustedData("Google Sheet ${s.title} (${s.range})", "Sheets: ${s.sheetNames.joinToString(", ")}\n$rowsStr")
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, sheetId, false, res.error.message, res.error.code.name)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleSheetsProposeEdit(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val sheetId = when (val r = AgentPolicyGuard.requireStringArg(args, "spreadsheet_id", 256)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val range = when (val r = AgentPolicyGuard.requireStringArg(args, "range", 128)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val valuesJson = when (val r = AgentPolicyGuard.requireStringArg(args, "values_json", 20_000)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val parsedRows = runCatching {
            json.parseToJsonElement(valuesJson).jsonArray.map { row ->
                row.jsonArray.map { cell -> cell.jsonPrimitive.content }
            }
        }.getOrElse {
            return "TOOL_ERROR [PROVIDER_RESPONSE_INVALID]: values_json must be a 2D JSON string array."
        }

        val current = sheetsConnector.readRange(sheetId, range).getOrNull()
        val beforeStr = current?.formulaValues?.joinToString("\n") { it.joinToString(" | ") } ?: "(Could not fetch prior cells)"
        val afterStr = parsedRows.joinToString("\n") { it.joinToString(" | ") }
        val hasFormulaOverwrite = current?.formulaValues?.flatten()?.any { it.startsWith("=") } == true

        val outcome = requestApproval(
            PendingApproval(
                id = UUID.randomUUID().toString(),
                toolName = call.name,
                actionTitle = "Update Google Sheet Cells",
                connectorLabel = "Google Sheets",
                accountIdentity = googleOAuthManager.getConnectedEmail(),
                destination = "$sheetId -> $range",
                primaryPreviewLabel = "Proposed Values",
                primaryPreviewValue = afterStr,
                secondaryPreviewLabel = "Current Values",
                secondaryPreviewValue = beforeStr,
                diffLines = DiffEngine.computeLineDiff(beforeStr, afterStr),
                warningNote = if (hasFormulaOverwrite) "Target range currently contains formulas (=...). Confirm before overwriting." else null
            )
        )

        return when (outcome) {
            ApprovalOutcome.Rejected -> {
                records += ToolExecutionRecord(call.id, call.name, range, false, "Sheet edit rejected", AppErrorCode.APPROVAL_REJECTED.name)
                logActivity(conversationId, "sheets", call.name, "$sheetId!$range", "REJECTED", "CANCELLED", AppErrorCode.APPROVAL_REJECTED.name, null)
                "TOOL_REJECTED: User rejected updating $range."
            }
            is ApprovalOutcome.Approved -> {
                when (val res = sheetsConnector.updateRange(sheetId, range, parsedRows)) {
                    is AppResult.Success -> {
                        records += ToolExecutionRecord(call.id, call.name, range, true, res.value)
                        logActivity(conversationId, "sheets", call.name, "$sheetId!$range", "APPROVED", "SUCCESS", null, res.value)
                        res.value
                    }
                    is AppResult.Failure -> {
                        records += ToolExecutionRecord(call.id, call.name, range, false, res.error.message, res.error.code.name)
                        "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
                    }
                }
            }
        }
    }

    private suspend fun handleCalendarListCalendars(
        conversationId: String,
        call: ToolCallRequest,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        return when (val res = calendarConnector.listCalendars()) {
            is AppResult.Success -> {
                records += ToolExecutionRecord(call.id, call.name, "Calendars", true, "${res.value.size} calendar(s)")
                logActivity(conversationId, "calendar", call.name, "calendarList", "AUTO_READ", "SUCCESS", null, "${res.value.size} calendars")
                val text = res.value.joinToString("\n") { "${it.summary} (ID=${it.id}, tz=${it.timeZone}, role=${it.accessRole})" }
                AgentPolicyGuard.fenceUntrustedData("Google Calendars", text)
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, "Calendars", false, res.error.message, res.error.code.name)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleCalendarListEvents(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val calId = AgentPolicyGuard.optionalStringArg(args, "calendar_id", 256) ?: "primary"
        val timeMin = AgentPolicyGuard.optionalStringArg(args, "time_min_iso", 64) ?: Instant.now().toString()
        return when (val res = calendarConnector.listUpcomingEvents(calId, timeMin)) {
            is AppResult.Success -> {
                records += ToolExecutionRecord(call.id, call.name, calId, true, "${res.value.size} upcoming event(s)")
                logActivity(conversationId, "calendar", call.name, calId, "AUTO_READ", "SUCCESS", null, "${res.value.size} events")
                val text = res.value.joinToString("\n") {
                    "${it.summary} | ${it.start} -> ${it.end} (tz=${it.timeZone ?: "default"}, attendees=${it.attendees.joinToString(",")})"
                }
                AgentPolicyGuard.fenceUntrustedData("Calendar Events ($calId)", text.ifBlank { "No upcoming events found." })
            }
            is AppResult.Failure -> {
                records += ToolExecutionRecord(call.id, call.name, calId, false, res.error.message, res.error.code.name)
                "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
            }
        }
    }

    private suspend fun handleCalendarProposeEvent(
        conversationId: String,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        val calId = AgentPolicyGuard.optionalStringArg(args, "calendar_id", 256) ?: "primary"
        val summary = when (val r = AgentPolicyGuard.requireStringArg(args, "summary", 300)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val startIso = when (val r = AgentPolicyGuard.requireStringArg(args, "start_iso", 64)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val endIso = when (val r = AgentPolicyGuard.requireStringArg(args, "end_iso", 64)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val tz = when (val r = AgentPolicyGuard.requireStringArg(args, "time_zone", 64)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val desc = AgentPolicyGuard.optionalStringArg(args, "description", 2000)
        val attendees = AgentPolicyGuard.optionalStringArg(args, "attendees_csv", 1000)
            ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

        val details = buildString {
            appendLine("Calendar: $calId")
            appendLine("Start: $startIso ($tz)")
            appendLine("End: $endIso ($tz)")
            if (attendees.isNotEmpty()) appendLine("Attendees: ${attendees.joinToString(", ")}")
            if (!desc.isNullOrBlank()) appendLine("Description: $desc")
        }

        val outcome = requestApproval(
            PendingApproval(
                id = UUID.randomUUID().toString(),
                toolName = call.name,
                actionTitle = "Create Calendar Event",
                connectorLabel = "Google Calendar",
                accountIdentity = googleOAuthManager.getConnectedEmail(),
                destination = "$calId — $summary",
                primaryPreviewLabel = "Event Details",
                primaryPreviewValue = details,
                warningNote = if (attendees.isNotEmpty()) {
                    "Attendees are listed; approving creates the event without sending invite emails unless you edit in Google Calendar."
                } else null
            )
        )

        return when (outcome) {
            ApprovalOutcome.Rejected -> {
                records += ToolExecutionRecord(call.id, call.name, summary, false, "Event rejected", AppErrorCode.APPROVAL_REJECTED.name)
                logActivity(conversationId, "calendar", call.name, summary, "REJECTED", "CANCELLED", AppErrorCode.APPROVAL_REJECTED.name, null)
                "TOOL_REJECTED: User rejected creating the calendar event."
            }
            is ApprovalOutcome.Approved -> {
                when (val res = calendarConnector.createEvent(calId, summary, startIso, endIso, tz, desc, attendees, "none")) {
                    is AppResult.Success -> {
                        records += ToolExecutionRecord(call.id, call.name, summary, true, "Created event ${res.value.id}")
                        logActivity(conversationId, "calendar", call.name, summary, "APPROVED", "SUCCESS", null, "EventID: ${res.value.id}")
                        "Calendar event \"${res.value.summary}\" created (${res.value.start} to ${res.value.end}, $tz)."
                    }
                    is AppResult.Failure -> {
                        records += ToolExecutionRecord(call.id, call.name, summary, false, res.error.message, res.error.code.name)
                        "TOOL_ERROR [${res.error.code.name}]: ${res.error.message}"
                    }
                }
            }
        }
    }

    private suspend fun handleMemoryProposeSave(
        conversationId: String,
        isTemporary: Boolean,
        call: ToolCallRequest,
        args: JsonObject,
        records: MutableList<ToolExecutionRecord>,
    ): String {
        if (isTemporary) {
            records += ToolExecutionRecord(call.id, call.name, "Memory", false, "Temporary chats do not create memories.")
            return "Memory creation is disabled in temporary chats."
        }
        val content = when (val r = AgentPolicyGuard.requireStringArg(args, "content", 500)) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> return "TOOL_ERROR: ${r.error.message}"
        }
        val category = AgentPolicyGuard.optionalStringArg(args, "category", 64) ?: "General"
        if (AgentPolicyGuard.isLikelyOtpOrSensitiveAuthContent("memory", content)) {
            return "TOOL_REJECTED: Cannot store credentials, tokens, or OTPs as memories."
        }

        val outcome = requestApproval(
            PendingApproval(
                id = UUID.randomUUID().toString(),
                toolName = call.name,
                actionTitle = "Save Local Memory",
                connectorLabel = "Local Memory",
                accountIdentity = "On-device Room database",
                destination = "Category: $category",
                primaryPreviewLabel = "Memory Content",
                primaryPreviewValue = content,
                editablePrimary = true,
                warningNote = "Approved memories may be sent to your chosen AI provider as context in future chats."
            )
        )

        return when (outcome) {
            ApprovalOutcome.Rejected -> {
                // Save as pending suggestion if suggestions enabled? No, user explicitly rejected in chat.
                records += ToolExecutionRecord(call.id, call.name, category, false, "Memory save declined", AppErrorCode.APPROVAL_REJECTED.name)
                "User declined saving this memory."
            }
            is ApprovalOutcome.Approved -> {
                val now = System.currentTimeMillis()
                val finalContent = outcome.editedPrimaryField ?: content
                memoryDao.upsert(
                    MemoryItemEntity(
                        id = UUID.randomUUID().toString(),
                        content = SecretRedactor.redact(finalContent),
                        category = category,
                        sourceDescription = "Approved in chat",
                        scope = MemoryScope.GLOBAL.name,
                        conversationId = conversationId,
                        status = MemoryStatus.APPROVED.name,
                        createdAt = now,
                        updatedAt = now
                    )
                )
                records += ToolExecutionRecord(call.id, call.name, category, true, "Memory saved locally")
                logActivity(conversationId, "memory", call.name, category, "APPROVED", "SUCCESS", null, "Saved local memory")
                "Memory saved locally after user approval."
            }
        }
    }

    private suspend fun persistErrorMessage(conversationId: String, error: AppError) {
        messageDao.upsert(
            MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = conversationId,
                role = MessageRole.SYSTEM_NOTICE.name,
                content = error.message,
                status = MessageStatus.FAILED.name,
                errorCode = error.code.name,
                errorMessage = error.message,
                errorRecovery = error.recoveryHint,
                errorDetails = error.sanitizedDetails,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun logActivity(
        conversationId: String?,
        connectorId: String,
        toolName: String,
        targetSummary: String,
        approvalStatus: String,
        outcome: String,
        errorCode: String?,
        safeDetails: String?,
    ) {
        activityLogDao.insert(
            ActivityLogEntity(
                id = UUID.randomUUID().toString(),
                timestamp = System.currentTimeMillis(),
                conversationId = conversationId,
                connectorId = connectorId,
                toolName = toolName,
                targetSummary = SecretRedactor.redact(targetSummary).take(200),
                approvalStatus = approvalStatus,
                outcome = outcome,
                errorCode = errorCode,
                safeDetails = safeDetails?.let { SecretRedactor.redact(it).take(400) }
            )
        )
    }
}
