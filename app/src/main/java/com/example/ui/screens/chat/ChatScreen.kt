package com.example.ui.screens.chat

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.db.MessageEntity
import com.example.data.local.db.MessageRole
import com.example.data.local.db.MessageStatus
import com.example.data.local.db.ProviderId
import com.example.data.local.prefs.EffortMode
import com.example.data.remote.providers.SourceCitation
import com.example.data.remote.providers.ToolExecutionRecord
import com.example.ui.components.ActionableErrorCard
import com.example.ui.components.ApprovalProposalCard
import com.example.ui.components.CompactToolActivityCard
import com.example.ui.components.MarkdownText
import com.example.ui.components.ModelPickerSheet
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import com.example.ui.components.SourceCitationChips
import com.example.ui.navigation.CairnRoute
import kotlinx.serialization.json.Json

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    showDrawerIcon: Boolean,
    onOpenDrawer: () -> Unit,
    onNavigate: (CairnRoute) -> Unit,
) {
    val context = LocalContext.current
    val conversation by viewModel.currentConversation.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val draft by viewModel.draftText.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val liveTurn by viewModel.liveTurn.collectAsStateWithLifecycle()
    val allModels by viewModel.allModels.collectAsStateWithLifecycle()
    val providerStatuses by viewModel.providerStatuses.collectAsStateWithLifecycle()
    val attachedName by viewModel.attachedFileName.collectAsStateWithLifecycle()
    val attachedUri by viewModel.attachedFileUri.collectAsStateWithLifecycle()
    val researchEnabled by viewModel.researchEnabled.collectAsStateWithLifecycle()
    val effortMode by viewModel.effortMode.collectAsStateWithLifecycle()
    val pendingSwitch by viewModel.pendingModelSwitch.collectAsStateWithLifecycle()
    val testingModelIds by viewModel.testingModelIds.collectAsStateWithLifecycle()
    val modelPickerFeedback by viewModel.modelPickerFeedback.collectAsStateWithLifecycle()

    var showModelPicker by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.attachLocalFile(uri)
    }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, liveTurn.streamingText.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    val json = remember { Json { ignoreUnknownKeys = true } }
    val hasConnectedProvider = providerStatuses.any { it.isConnected }
    val activeModelLabel = conversation?.activeModelId?.let { mid ->
        val pName = conversation?.activeProviderId ?: ""
        "$pName / $mid"
    } ?: "Select model"

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (showDrawerIcon) {
                        IconButton(onClick = onOpenDrawer, modifier = Modifier.testTag("chat_drawer_button")) {
                            Icon(Icons.Outlined.Menu, contentDescription = "Open navigation drawer")
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = conversation?.title ?: "Agenty",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clickable { showModelPicker = true }
                                .testTag("chat_model_dropdown")
                        ) {
                            Text(
                                text = activeModelLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                Icons.Outlined.KeyboardArrowDown,
                                contentDescription = "Switch model",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                actions = {
                    if (!isOnline) {
                        SemanticBadge("Offline", SemanticTone.ERROR, modifier = Modifier.padding(end = 4.dp))
                    } else if (liveTurn.isRunning) {
                        SemanticBadge("Running", SemanticTone.CAUTION, modifier = Modifier.padding(end = 4.dp))
                    }
                    conversation?.let { c ->
                        IconButton(onClick = { onNavigate(CairnRoute.ConversationDetails(c.id)) }) {
                            Icon(Icons.Outlined.Info, contentDescription = "Conversation details")
                        }
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "Conversation menu")
                        }
                        DropdownMenu(expanded = showOverflowMenu, onDismissRequest = { showOverflowMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                onClick = { showOverflowMenu = false; showRenameDialog = true }
                            )
                            DropdownMenuItem(
                                text = { Text(if (conversation?.isPinned == true) "Unpin" else "Pin") },
                                onClick = { showOverflowMenu = false; viewModel.togglePin() }
                            )
                            DropdownMenuItem(
                                text = { Text(if (conversation?.isArchived == true) "Unarchive" else "Archive") },
                                onClick = { showOverflowMenu = false; viewModel.toggleArchive() }
                            )
                            DropdownMenuItem(
                                text = { Text("Export readable chat (no secrets)") },
                                onClick = {
                                    showOverflowMenu = false
                                    val md = viewModel.buildSafeMarkdownExport()
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, conversation?.title ?: "Agenty chat export")
                                        putExtra(Intent.EXTRA_TEXT, md)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Export conversation"))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete chat") },
                                onClick = { showOverflowMenu = false; showDeleteDialog = true }
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (liveTurn.isRunning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = liveTurn.phaseLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            if (conversation?.isTemporary == true) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Temporary chat: saved memories are excluded and none will be created.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 820.dp)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (messages.isEmpty()) {
                    item {
                        EmptyChatStarter(
                            hasProvider = hasConnectedProvider,
                            hasModel = conversation?.activeModelId != null,
                            onSetupProvider = { onNavigate(CairnRoute.Providers) },
                            onPickModel = { showModelPicker = true },
                            onOpenConnectors = { onNavigate(CairnRoute.Connectors) },
                            onOpenFiles = { onNavigate(CairnRoute.LocalFiles()) }
                        )
                    }
                } else {
                    items(messages, key = { it.id }) { msg ->
                        val isLiveThis = liveTurn.isRunning &&
                            msg.role == MessageRole.ASSISTANT.name &&
                            msg.status == MessageStatus.SENDING.name &&
                            msg.id == messages.lastOrNull()?.id

                        MessageBubbleItem(
                            message = msg,
                            liveStreamingText = if (isLiveThis) liveTurn.streamingText else null,
                            json = json,
                            onRetry = { viewModel.retryLastUserTurn() },
                            onOpenProviders = { onNavigate(CairnRoute.Providers) },
                            onPickModel = { showModelPicker = true }
                        )
                    }
                }

                liveTurn.pendingApproval?.let { approval ->
                    item(key = "approval_${approval.id}") {
                        ApprovalProposalCard(
                            approval = approval,
                            onDecision = { viewModel.resolveApproval(it) }
                        )
                    }
                }
            }

            // Composer
            Surface(
                tonalElevation = 2.dp,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 820.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!hasConnectedProvider || conversation?.activeModelId == null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SemanticBadge(
                                label = if (!hasConnectedProvider) "Add a provider key to send" else "Select a model to send",
                                tone = SemanticTone.CAUTION
                            )
                            TextButton(
                                onClick = {
                                    if (!hasConnectedProvider) onNavigate(CairnRoute.Providers)
                                    else showModelPicker = true
                                }
                            ) {
                                Text(if (!hasConnectedProvider) "Add Key" else "Pick Model")
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        EffortMode.entries.forEach { mode ->
                            FilterChip(
                                selected = effortMode == mode,
                                onClick = { viewModel.setEffortMode(mode) },
                                label = { Text(mode.label) }
                            )
                        }
                        FilterChip(
                            selected = researchEnabled,
                            onClick = { viewModel.toggleResearch() },
                            leadingIcon = {
                                Icon(Icons.Outlined.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Research") }
                        )
                        if (attachedName != null) {
                            AssistChip(
                                onClick = {
                                    attachedUri?.let { onNavigate(CairnRoute.LocalFiles(it.toString())) }
                                },
                                label = { Text(attachedName ?: "File") },
                                trailingIcon = {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = "Remove attachment",
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { viewModel.clearAttachment() }
                                    )
                                }
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(
                            onClick = { filePicker.launch(arrayOf("text/*", "application/json", "*/*")) },
                            modifier = Modifier.testTag("chat_attach_button")
                        ) {
                            Icon(Icons.Outlined.AttachFile, contentDescription = "Attach local text or Markdown file")
                        }
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { viewModel.updateDraft(it) },
                            placeholder = { Text("Ask Agenty anything...") },
                            minLines = 1,
                            maxLines = 5,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_composer_input")
                        )
                        if (liveTurn.isRunning) {
                            IconButton(
                                onClick = { viewModel.stopTurn() },
                                modifier = Modifier.testTag("chat_stop_button")
                            ) {
                                Icon(
                                    Icons.Outlined.StopCircle,
                                    contentDescription = "Stop response",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        } else {
                            IconButton(
                                enabled = draft.isNotBlank() && hasConnectedProvider && conversation?.activeModelId != null,
                                onClick = { viewModel.sendMessage() },
                                modifier = Modifier.testTag("chat_send_button")
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.Send,
                                    contentDescription = "Send message",
                                    tint = if (draft.isNotBlank() && hasConnectedProvider && conversation?.activeModelId != null) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showModelPicker) {
        val configuredProviders = remember(providerStatuses, allModels, showModelPicker) {
            ProviderId.entries.filter { viewModel.hasProviderKey(it) }.toSet()
        }
        ModelPickerSheet(
            models = allModels,
            statuses = providerStatuses,
            activeProviderId = conversation?.activeProviderId,
            activeModelId = conversation?.activeModelId,
            toolInProgress = liveTurn.isRunning,
            testingModelIds = testingModelIds,
            feedbackMessage = modelPickerFeedback,
            configuredProviders = configuredProviders,
            onSelectModel = { m ->
                showModelPicker = false
                viewModel.dismissModelPickerFeedback()
                viewModel.requestModelSelection(m)
            },
            onToggleFavorite = { viewModel.toggleFavoriteModel(it) },
            onTestSingleModel = { viewModel.testModel(it) },
            onAddManualModel = { p, id, testNow -> viewModel.addManualModel(p, id, testNow) },
            onDeleteModel = { viewModel.deleteModel(it) },
            onDeleteProvider = { viewModel.deleteProvider(it) },
            onRefreshCatalog = { p -> viewModel.refreshProviderCatalog(p) },
            onDismiss = {
                showModelPicker = false
                viewModel.dismissModelPickerFeedback()
            }
        )
    }

    pendingSwitch?.let { (_, warning) ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissPendingModelSwitch() },
            title = { Text(warning.title) },
            text = { Text(warning.message) },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmPendingModelSwitch() }) { Text("Switch anyway") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissPendingModelSwitch() }) { Text("Cancel") }
            }
        )
    }

    if (showRenameDialog) {
        var titleInput by remember(conversation?.id) { mutableStateOf(conversation?.title.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename Conversation") },
            text = {
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.renameConversation(titleInput); showRenameDialog = false }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete Conversation?") },
            text = {
                Text("This permanently deletes this conversation and its local messages. Saved memories in Memory are NOT deleted automatically.")
            },
            confirmButton = {
                TextButton(onClick = { showDeleteDialog = false; viewModel.deleteCurrentConversation() }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun EmptyChatStarter(
    hasProvider: Boolean,
    hasModel: Boolean,
    onSetupProvider: () -> Unit,
    onPickModel: () -> Unit,
    onOpenConnectors: () -> Unit,
    onOpenFiles: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Ready when you are", style = MaterialTheme.typography.titleLarge)
            Text(
                "Ask a question, attach a local .txt or .md file, verify claims with web sources, or work with connected Google Workspace tools.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!hasProvider) {
                    OutlinedButton(onClick = onSetupProvider) { Text("Connect Provider") }
                } else if (!hasModel) {
                    OutlinedButton(onClick = onPickModel) { Text("Select Model") }
                }
                OutlinedButton(onClick = onOpenFiles) { Text("Local Files") }
                OutlinedButton(onClick = onOpenConnectors) { Text("Connectors") }
            }
        }
    }
}

@Composable
private fun MessageBubbleItem(
    message: MessageEntity,
    liveStreamingText: String?,
    json: Json,
    onRetry: () -> Unit,
    onOpenProviders: () -> Unit,
    onPickModel: () -> Unit,
) {
    val isUser = message.role == MessageRole.USER.name
    val isErrorNotice = message.role == MessageRole.SYSTEM_NOTICE.name
    val displayText = if (!liveStreamingText.isNullOrEmpty()) liveStreamingText else message.content

    val toolRecords = remember(message.toolCallsJson) {
        message.toolCallsJson?.let {
            runCatching { json.decodeFromString<List<ToolExecutionRecord>>(it) }.getOrNull()
        }.orEmpty()
    }
    val citations = remember(message.citationsJson) {
        message.citationsJson?.let {
            runCatching { json.decodeFromString<List<SourceCitation>>(it) }.getOrNull()
        }.orEmpty()
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (isErrorNotice) {
            ActionableErrorCard(
                errorCode = message.errorCode,
                message = message.errorMessage ?: message.content,
                recoveryHint = message.errorRecovery,
                sanitizedDetails = message.errorDetails,
                primaryActionLabel = when (message.errorCode) {
                    "PROVIDER_KEY_INVALID" -> "Fix Key"
                    "PROVIDER_MODEL_UNAVAILABLE" -> "Pick Model"
                    else -> "Retry"
                },
                onPrimaryAction = when (message.errorCode) {
                    "PROVIDER_KEY_INVALID" -> onOpenProviders
                    "PROVIDER_MODEL_UNAVAILABLE" -> onPickModel
                    else -> onRetry
                }
            )
            return
        }

        if (isUser) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.widthIn(max = 560.dp)
            ) {
                Text(
                    text = displayText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (toolRecords.isNotEmpty()) {
                    CompactToolActivityCard(records = toolRecords)
                }

                if (displayText.isNotBlank()) {
                    MarkdownText(markdown = displayText)
                } else if (message.status == MessageStatus.SENDING.name) {
                    Text(
                        text = "Waiting for model response...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (message.status == MessageStatus.STOPPED.name || message.status == MessageStatus.INTERRUPTED.name) {
                    SemanticBadge(
                        label = if (message.status == MessageStatus.STOPPED.name) "Stopped — partial output" else "Interrupted — partial output",
                        tone = SemanticTone.CAUTION
                    )
                }

                if (citations.isNotEmpty()) {
                    SourceCitationChips(citations = citations)
                }

                if (message.status == MessageStatus.FAILED.name && !message.errorMessage.isNullOrBlank()) {
                    ActionableErrorCard(
                        errorCode = message.errorCode,
                        message = message.errorMessage,
                        recoveryHint = message.errorRecovery,
                        sanitizedDetails = message.errorDetails,
                        primaryActionLabel = "Retry",
                        onPrimaryAction = onRetry
                    )
                }

                if (message.inputTokens != null || message.outputTokens != null) {
                    val costStr = message.estimatedCostUsd?.let { " • ~$${"%.5f".format(it)} est." }.orEmpty()
                    Text(
                        text = "Tokens: ${message.inputTokens ?: "?"} in / ${message.outputTokens ?: "?"} out$costStr",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
