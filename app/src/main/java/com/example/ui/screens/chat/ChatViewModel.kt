package com.example.ui.screens.chat

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.core.error.AppResult
import com.example.core.security.SecretRedactor
import com.example.data.local.db.ConversationEntity
import com.example.data.local.db.MessageEntity
import com.example.data.local.db.MessageRole
import com.example.data.local.db.ProviderId
import com.example.data.local.db.ProviderModelEntity
import com.example.data.local.db.ProviderStatusEntity
import com.example.data.local.prefs.EffortMode
import com.example.domain.agent.ApprovalOutcome
import com.example.domain.agent.LiveTurnStatus
import com.example.domain.agent.ModelSwitchWarning
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.UUID

class ChatViewModel(
    private val container: AppContainer,
    initialConversationId: String?,
) : ViewModel() {

    private val db = container.database
    private val _activeConversationId = MutableStateFlow<String?>(initialConversationId)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _draftText = MutableStateFlow("")
    val draftText: StateFlow<String> = _draftText.asStateFlow()

    private val _attachedFileUri = MutableStateFlow<Uri?>(null)
    val attachedFileUri: StateFlow<Uri?> = _attachedFileUri.asStateFlow()

    private val _attachedFileName = MutableStateFlow<String?>(null)
    val attachedFileName: StateFlow<String?> = _attachedFileName.asStateFlow()

    private val _researchEnabled = MutableStateFlow(false)
    val researchEnabled: StateFlow<Boolean> = _researchEnabled.asStateFlow()

    private val _effortMode = MutableStateFlow(EffortMode.BALANCED)
    val effortMode: StateFlow<EffortMode> = _effortMode.asStateFlow()

    private val _pendingModelSwitch = MutableStateFlow<Pair<ProviderModelEntity, ModelSwitchWarning>?>(null)
    val pendingModelSwitch: StateFlow<Pair<ProviderModelEntity, ModelSwitchWarning>?> = _pendingModelSwitch.asStateFlow()

    private val _testingModelIds = MutableStateFlow<Set<String>>(emptySet())
    val testingModelIds: StateFlow<Set<String>> = _testingModelIds.asStateFlow()

    private val _modelPickerFeedback = MutableStateFlow<Pair<String, Boolean>?>(null)
    val modelPickerFeedback: StateFlow<Pair<String, Boolean>?> = _modelPickerFeedback.asStateFlow()

    private var activeTurnJob: Job? = null

    val isOnline: StateFlow<Boolean> = container.networkMonitor.isOnline
    val liveTurn: StateFlow<LiveTurnStatus> = container.agentOrchestrator.liveTurn

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val activeConversations: StateFlow<List<ConversationEntity>> = _searchQuery
        .flatMapLatest { q ->
            if (q.isBlank()) db.conversationDao().observeActiveConversations()
            else db.conversationDao().searchConversations(q)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val archivedConversations: StateFlow<List<ConversationEntity>> =
        db.conversationDao().observeArchivedConversations()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val currentConversation: StateFlow<ConversationEntity?> = _activeConversationId
        .flatMapLatest { id -> if (id == null) flowOf(null) else db.conversationDao().observeConversation(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<MessageEntity>> = _activeConversationId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else db.messageDao().observeMessages(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allModels: StateFlow<List<ProviderModelEntity>> = container.providerGateway.observeAllModels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val providerStatuses: StateFlow<List<ProviderStatusEntity>> = container.providerGateway.observeStatuses()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val userPrefs = container.preferencesRepository.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.example.data.local.prefs.UserPreferences())

    init {
        viewModelScope.launch {
            val prefs = container.preferencesRepository.current()
            _effortMode.value = prefs.defaultEffort
            if (_activeConversationId.value == null) {
                val existing = db.conversationDao().getAllConversations().firstOrNull { !it.isArchived }
                if (existing != null) {
                    selectConversation(existing.id)
                } else {
                    createNewConversation(temporary = false)
                }
            } else {
                _activeConversationId.value?.let { loadDraftFor(it) }
            }
        }
    }

    fun selectConversation(id: String) {
        _activeConversationId.value = id
        viewModelScope.launch { loadDraftFor(id) }
    }

    private suspend fun loadDraftFor(id: String) {
        val c = db.conversationDao().getConversation(id)
        _draftText.value = c?.draftInputText.orEmpty()
    }

    fun createNewConversation(temporary: Boolean) {
        viewModelScope.launch {
            val prefs = container.preferencesRepository.current()
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID().toString()
            db.conversationDao().upsert(
                ConversationEntity(
                    id = id,
                    title = if (temporary) "Temporary chat" else "New chat",
                    isTemporary = temporary,
                    activeProviderId = prefs.defaultProviderId,
                    activeModelId = prefs.defaultModelId,
                    createdAt = now,
                    updatedAt = now
                )
            )
            _activeConversationId.value = id
            _draftText.value = ""
            _attachedFileUri.value = null
            _attachedFileName.value = null
        }
    }

    fun updateSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun updateDraft(text: String) {
        _draftText.value = text
        val id = _activeConversationId.value ?: return
        viewModelScope.launch {
            db.conversationDao().updateDraft(id, text, System.currentTimeMillis())
        }
    }

    fun setEffortMode(mode: EffortMode) {
        _effortMode.value = mode
    }

    fun toggleResearch() {
        _researchEnabled.value = !_researchEnabled.value
    }

    fun attachLocalFile(uri: Uri) {
        viewModelScope.launch {
            container.localFileManager.tryTakePersistablePermission(uri)
            val res = container.localFileManager.readFile(uri)
            _attachedFileUri.value = uri
            _attachedFileName.value = res.getOrNull()?.displayName ?: uri.lastPathSegment ?: "Selected file"
        }
    }

    fun clearAttachment() {
        _attachedFileUri.value = null
        _attachedFileName.value = null
    }

    fun sendMessage() {
        val text = _draftText.value.trim()
        val id = _activeConversationId.value ?: return
        if (text.isEmpty() || activeTurnJob?.isActive == true) return
        _draftText.value = ""
        activeTurnJob = viewModelScope.launch {
            container.agentOrchestrator.runTurn(
                conversationId = id,
                userText = text,
                effortMode = _effortMode.value,
                researchEnabled = _researchEnabled.value,
                attachedFileUri = _attachedFileUri.value
            )
        }
    }

    fun retryLastUserTurn() {
        val lastUser = messages.value.lastOrNull { it.role == MessageRole.USER.name } ?: return
        val id = _activeConversationId.value ?: return
        if (activeTurnJob?.isActive == true) return
        activeTurnJob = viewModelScope.launch {
            container.agentOrchestrator.runTurn(
                conversationId = id,
                userText = lastUser.content,
                effortMode = _effortMode.value,
                researchEnabled = _researchEnabled.value,
                attachedFileUri = _attachedFileUri.value
            )
        }
    }

    fun stopTurn() {
        activeTurnJob?.cancel()
    }

    fun resolveApproval(outcome: ApprovalOutcome) {
        container.agentOrchestrator.resolvePendingApproval(outcome)
    }

    fun requestModelSelection(model: ProviderModelEntity) {
        val convo = currentConversation.value ?: return
        val warning = container.contextManager.evaluateModelSwitchWarning(
            currentConversation = convo,
            messages = messages.value,
            targetModel = model,
            requiresTools = _attachedFileUri.value != null || _researchEnabled.value
        )
        if (warning.needsWarning) {
            _pendingModelSwitch.value = model to warning
        } else {
            applyModelSelection(model)
        }
    }

    fun confirmPendingModelSwitch() {
        val pair = _pendingModelSwitch.value ?: return
        _pendingModelSwitch.value = null
        applyModelSelection(pair.first)
    }

    fun dismissPendingModelSwitch() {
        _pendingModelSwitch.value = null
    }

    private fun applyModelSelection(model: ProviderModelEntity) {
        val convo = currentConversation.value ?: return
        viewModelScope.launch {
            db.conversationDao().upsert(
                convo.copy(
                    activeProviderId = model.providerId,
                    activeModelId = model.modelId,
                    updatedAt = System.currentTimeMillis()
                )
            )
            container.preferencesRepository.setDefaultModel(model.providerId, model.modelId)
        }
    }

    fun renameConversation(newTitle: String) {
        val convo = currentConversation.value ?: return
        val clean = newTitle.trim().take(80)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            db.conversationDao().upsert(convo.copy(title = clean, updatedAt = System.currentTimeMillis()))
        }
    }

    fun togglePin() {
        val convo = currentConversation.value ?: return
        viewModelScope.launch {
            db.conversationDao().upsert(convo.copy(isPinned = !convo.isPinned))
        }
    }

    fun toggleArchive() {
        val convo = currentConversation.value ?: return
        viewModelScope.launch {
            db.conversationDao().upsert(convo.copy(isArchived = !convo.isArchived))
        }
    }

    fun deleteCurrentConversation() {
        val convo = currentConversation.value ?: return
        viewModelScope.launch {
            db.conversationDao().deleteById(convo.id)
            val remaining = db.conversationDao().getAllConversations().firstOrNull { !it.isArchived }
            if (remaining != null) {
                selectConversation(remaining.id)
            } else {
                createNewConversation(false)
            }
        }
    }

    fun buildSafeMarkdownExport(): String {
        val convo = currentConversation.value ?: return ""
        val msgs = messages.value
        val df = DateFormat.getDateTimeInstance()
        return buildString {
            appendLine("# ${convo.title}")
            appendLine("Exported: ${df.format(Date())}")
            appendLine("Model: ${convo.activeProviderId ?: "None"} / ${convo.activeModelId ?: "None"}")
            appendLine()
            for (m in msgs) {
                appendLine("## ${m.role} (${df.format(Date(m.createdAt))})")
                appendLine(SecretRedactor.redact(m.content))
                appendLine()
            }
        }
    }

    fun hasProviderKey(providerId: ProviderId): Boolean = container.providerGateway.hasKey(providerId)

    fun dismissModelPickerFeedback() {
        _modelPickerFeedback.value = null
    }

    fun toggleFavoriteModel(model: ProviderModelEntity) {
        viewModelScope.launch { container.providerGateway.toggleFavorite(model) }
    }

    fun testModel(model: ProviderModelEntity) {
        val pid = runCatching { ProviderId.valueOf(model.providerId) }.getOrNull() ?: return
        if (_testingModelIds.value.contains(model.id)) return
        viewModelScope.launch {
            _testingModelIds.value = _testingModelIds.value + model.id
            _modelPickerFeedback.value = null
            try {
                when (val res = container.providerGateway.testSingleModel(pid, model.modelId)) {
                    is AppResult.Success -> {
                        _modelPickerFeedback.value = "${model.modelId} verified: ${res.value.sampleReply}" to false
                    }
                    is AppResult.Failure -> {
                        _modelPickerFeedback.value = "${model.modelId}: ${res.error.message}" to true
                    }
                }
            } finally {
                _testingModelIds.value = _testingModelIds.value - model.id
            }
        }
    }

    fun addManualModel(providerId: ProviderId, modelId: String, testAfterAdd: Boolean = false) {
        val clean = modelId.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val entity = container.providerGateway.addManualModel(providerId, clean) ?: return@launch
            if (testAfterAdd) {
                testModel(entity)
            } else {
                _modelPickerFeedback.value = "Added ${entity.modelId} (${providerId.displayName})." to false
            }
        }
    }

    fun deleteModel(model: ProviderModelEntity) {
        viewModelScope.launch {
            container.providerGateway.deleteModel(model.id)
            val prefs = container.preferencesRepository.current()
            if (prefs.defaultProviderId == model.providerId && prefs.defaultModelId == model.modelId) {
                container.preferencesRepository.setDefaultModel(null, null)
            }
            val convo = currentConversation.value
            if (convo != null && convo.activeProviderId == model.providerId && convo.activeModelId == model.modelId) {
                db.conversationDao().upsert(
                    convo.copy(activeProviderId = null, activeModelId = null, updatedAt = System.currentTimeMillis())
                )
            }
            _modelPickerFeedback.value = "Removed ${model.modelId}." to false
        }
    }

    fun deleteProvider(providerId: ProviderId) {
        viewModelScope.launch {
            container.providerGateway.deleteKey(providerId)
            db.conversationDao().clearActiveProvider(providerId.name)
            val prefs = container.preferencesRepository.current()
            if (prefs.defaultProviderId == providerId.name) {
                container.preferencesRepository.setDefaultModel(null, null)
            }
            _modelPickerFeedback.value = "Deleted ${providerId.displayName} and its models." to false
        }
    }

    fun refreshProviderCatalog(providerId: ProviderId) {
        viewModelScope.launch {
            _modelPickerFeedback.value = null
            when (val res = container.providerGateway.refreshCatalog(providerId)) {
                is AppResult.Success -> {
                    _modelPickerFeedback.value = "Refreshed ${providerId.displayName} (${res.value.size} models)." to false
                }
                is AppResult.Failure -> {
                    _modelPickerFeedback.value = "${providerId.displayName}: ${res.error.message}" to true
                }
            }
        }
    }

    class Factory(
        private val container: AppContainer,
        private val initialConversationId: String?,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ChatViewModel(container, initialConversationId) as T
        }
    }
}
