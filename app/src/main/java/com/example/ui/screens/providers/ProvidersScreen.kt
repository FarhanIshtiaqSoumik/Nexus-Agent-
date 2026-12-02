package com.example.ui.screens.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppContainer
import com.example.core.error.AppError
import com.example.core.error.AppResult
import com.example.data.local.db.ProviderId
import com.example.data.local.db.ProviderStatusEntity
import com.example.ui.components.ActionableErrorCard
import com.example.ui.components.ModelPickerSheet
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import com.example.ui.components.openSafeExternalUrl
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProvidersScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val statuses by container.providerGateway.observeStatuses().collectAsStateWithLifecycle(initialValue = emptyList())
    val models by container.providerGateway.observeAllModels().collectAsStateWithLifecycle(initialValue = emptyList())
    val prefs by container.preferencesRepository.preferences.collectAsStateWithLifecycle(initialValue = com.example.data.local.prefs.UserPreferences())

    val statusByProvider = remember(statuses) { statuses.associateBy { it.providerId } }

    var editingProvider by remember { mutableStateOf<ProviderId?>(null) }
    var keyDraft by remember { mutableStateOf("") }
    var busyProvider by remember { mutableStateOf<ProviderId?>(null) }
    var providerError by remember { mutableStateOf<Pair<ProviderId, AppError>?>(null) }
    var showModelCatalog by remember { mutableStateOf(false) }
    var testingModelIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sheetFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    val runModelTest: (com.example.data.local.db.ProviderModelEntity) -> Unit = { m ->
        val pid = runCatching { ProviderId.valueOf(m.providerId) }.getOrNull()
        if (pid != null && m.id !in testingModelIds) {
            scope.launch {
                testingModelIds = testingModelIds + m.id
                sheetFeedback = null
                try {
                    when (val res = container.providerGateway.testSingleModel(pid, m.modelId)) {
                        is AppResult.Success -> {
                            sheetFeedback = "${m.modelId} verified: ${res.value.sampleReply}" to false
                        }
                        is AppResult.Failure -> {
                            sheetFeedback = "${m.modelId}: ${res.error.message}" to true
                            providerError = pid to res.error
                        }
                    }
                } finally {
                    testingModelIds = testingModelIds - m.id
                }
            }
        }
    }

    val deleteProviderAndCleanup: (ProviderId) -> Unit = { pid ->
        scope.launch {
            container.providerGateway.deleteKey(pid)
            container.database.conversationDao().clearActiveProvider(pid.name)
            if (prefs.defaultProviderId == pid.name) {
                container.preferencesRepository.setDefaultModel(null, null)
            }
            providerError = null
            sheetFeedback = "Deleted ${pid.displayName} and its models." to false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Providers & API Keys") },
                actions = {
                    TextButton(onClick = { showModelCatalog = true }) {
                        Text("Model Catalog")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Text(
                        "Keys are encrypted with Android Keystore on this device and masked after saving. Refreshing discovers listed models; you decide which model to select or test.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            items(ProviderId.entries, key = { it.name }) { pid ->
                val st = statusByProvider[pid.name]
                val hasKey = container.providerGateway.hasKey(pid)
                val masked = container.providerGateway.getMaskedKey(pid)
                val providerModels = models.filter { it.providerId == pid.name }
                val isBusy = busyProvider == pid
                val err = providerError?.takeIf { it.first == pid }?.second

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pid.displayName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = if (hasKey) "Saved key: $masked" else "No key saved",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            when {
                                st?.isConnected == true && st.lastErrorCode == null ->
                                    SemanticBadge("Connected", SemanticTone.SUCCESS)
                                st?.isConnected == true && st.lastErrorCode != null ->
                                    SemanticBadge("Stale / Error", SemanticTone.CAUTION)
                                hasKey -> SemanticBadge("Needs verification", SemanticTone.CAUTION)
                                else -> SemanticBadge("Disconnected", SemanticTone.NEUTRAL)
                            }
                        }

                        if (st?.lastVerifiedAt != null) {
                            val dt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                .format(Date(st.lastVerifiedAt))
                            Text(
                                text = "Last verified: $dt • ${providerModels.size} model(s) cached",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (err != null) {
                            ActionableErrorCard(
                                errorCode = err.code.name,
                                message = err.message,
                                recoveryHint = err.recoveryHint,
                                sanitizedDetails = err.sanitizedDetails
                            )
                        } else if (st?.lastErrorCode != null && !st.lastErrorMessage.isNullOrBlank()) {
                            ActionableErrorCard(
                                errorCode = st.lastErrorCode,
                                message = st.lastErrorMessage,
                                recoveryHint = "Retry verification or inspect your key.",
                                sanitizedDetails = null
                            )
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                enabled = !isBusy,
                                onClick = { editingProvider = pid; keyDraft = "" },
                                modifier = Modifier.testTag("provider_edit_key_${pid.name.lowercase()}")
                            ) {
                                Text(if (hasKey) "Replace Key" else "Add Key")
                            }
                            if (hasKey) {
                                OutlinedButton(
                                    enabled = !isBusy,
                                    onClick = {
                                        scope.launch {
                                            busyProvider = pid
                                            providerError = null
                                            when (val res = container.providerGateway.refreshCatalog(pid)) {
                                                is AppResult.Success -> Unit
                                                is AppResult.Failure -> providerError = pid to res.error
                                            }
                                            busyProvider = null
                                        }
                                    }
                                ) {
                                    if (isBusy) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text(" Verify & Refresh")
                                    }
                                }
                                OutlinedButton(
                                    enabled = !isBusy,
                                    onClick = { deleteProviderAndCleanup(pid) }
                                ) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Delete")
                                }
                            }
                            TextButton(onClick = { openSafeExternalUrl(context, pid.keyConsoleUrl) }) {
                                Text("Get Key")
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    editingProvider?.let { pid ->
        AlertDialog(
            onDismissRequest = { editingProvider = null },
            title = { Text("${pid.displayName} API Key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Saved only after you tap Save & Verify. Keys are stored using Android Keystore AES-256-GCM encryption.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        label = { Text("Paste ${pid.displayName} API key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("provider_dialog_key_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = keyDraft.isNotBlank(),
                    onClick = {
                        val toSave = keyDraft
                        editingProvider = null
                        scope.launch {
                            busyProvider = pid
                            providerError = null
                            when (val res = container.providerGateway.saveAndVerifyKey(pid, toSave)) {
                                is AppResult.Success -> {
                                    if (prefs.defaultModelId == null && res.value.isNotEmpty()) {
                                        val first = res.value.first()
                                        container.preferencesRepository.setDefaultModel(first.providerId, first.modelId)
                                    }
                                }
                                is AppResult.Failure -> providerError = pid to res.error
                            }
                            busyProvider = null
                        }
                    },
                    modifier = Modifier.testTag("provider_dialog_save_button")
                ) {
                    Text("Save & Verify")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingProvider = null }) { Text("Cancel") }
            }
        )
    }

    if (showModelCatalog) {
        val configuredProviders = remember(statuses, models, showModelCatalog) {
            ProviderId.entries.filter { container.providerGateway.hasKey(it) }.toSet()
        }
        ModelPickerSheet(
            models = models,
            statuses = statuses,
            activeProviderId = prefs.defaultProviderId,
            activeModelId = prefs.defaultModelId,
            toolInProgress = false,
            testingModelIds = testingModelIds,
            feedbackMessage = sheetFeedback,
            configuredProviders = configuredProviders,
            onSelectModel = { m ->
                scope.launch { container.preferencesRepository.setDefaultModel(m.providerId, m.modelId) }
                showModelCatalog = false
                sheetFeedback = null
            },
            onToggleFavorite = { m -> scope.launch { container.providerGateway.toggleFavorite(m) } },
            onTestSingleModel = runModelTest,
            onAddManualModel = { p, id, testNow ->
                scope.launch {
                    val entity = container.providerGateway.addManualModel(p, id) ?: return@launch
                    if (testNow) {
                        runModelTest(entity)
                    } else {
                        sheetFeedback = "Added ${entity.modelId} (${p.displayName})." to false
                    }
                }
            },
            onDeleteModel = { m ->
                scope.launch {
                    container.providerGateway.deleteModel(m.id)
                    if (prefs.defaultProviderId == m.providerId && prefs.defaultModelId == m.modelId) {
                        container.preferencesRepository.setDefaultModel(null, null)
                    }
                    sheetFeedback = "Removed ${m.modelId}." to false
                }
            },
            onDeleteProvider = deleteProviderAndCleanup,
            onRefreshCatalog = { p ->
                scope.launch {
                    when (val res = container.providerGateway.refreshCatalog(p)) {
                        is AppResult.Success -> sheetFeedback = "Refreshed ${p.displayName} (${res.value.size} models)." to false
                        is AppResult.Failure -> sheetFeedback = "${p.displayName}: ${res.error.message}" to true
                    }
                }
            },
            onDismiss = {
                showModelCatalog = false
                sheetFeedback = null
            }
        )
    }
}
