package com.example.ui.screens.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppContainer
import com.example.core.security.AgentPolicyGuard
import com.example.core.security.SecretRedactor
import com.example.data.local.db.MemoryItemEntity
import com.example.data.local.db.MemoryScope
import com.example.data.local.db.MemoryStatus
import com.example.data.local.prefs.UserPreferences
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val memories by container.database.memoryDao().observeApprovedMemories()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val suggestions by container.database.memoryDao().observePendingSuggestions()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val prefs by container.preferencesRepository.preferences
        .collectAsStateWithLifecycle(initialValue = UserPreferences())

    var search by remember { mutableStateOf("") }
    var editingItem by remember { mutableStateOf<MemoryItemEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val filtered = remember(memories, search) {
        if (search.isBlank()) memories
        else memories.filter {
            it.content.contains(search, ignoreCase = true) ||
                it.category.contains(search, ignoreCase = true)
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
                title = { Text("Memory") },
                actions = {
                    if (memories.isNotEmpty()) {
                        TextButton(onClick = { showDeleteAllDialog = true }) {
                            Text("Clear all", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true; validationError = null },
                modifier = Modifier.testTag("memory_add_fab")
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Add memory")
            }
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
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Approved memories are stored on this device and sent with future prompts (except Temporary chats) to your selected AI provider. Credentials, OTPs, and sensitive email bodies are blocked from automatic storage.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("Use memories in chats", modifier = Modifier.weight(1f))
                            Switch(
                                checked = prefs.memoryRetrievalEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch { container.preferencesRepository.setMemoryRetrievalEnabled(enabled) }
                                }
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("Allow memory suggestions", modifier = Modifier.weight(1f))
                            Switch(
                                checked = prefs.memorySuggestionsEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch { container.preferencesRepository.setMemorySuggestionsEnabled(enabled) }
                                }
                            )
                        }
                        if (!prefs.memoryRetrievalEnabled) {
                            SemanticBadge("Memory retrieval paused", SemanticTone.CAUTION)
                        }
                    }
                }
            }

            if (suggestions.isNotEmpty()) {
                item {
                    Text(
                        "Pending Suggestions (${suggestions.size})",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                    )
                }
                items(suggestions, key = { it.id }) { s ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SemanticBadge("Pending approval • ${s.category}", SemanticTone.CAUTION)
                            Text(s.content, style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { scope.launch { container.database.memoryDao().deleteById(s.id) } }) {
                                    Text("Dismiss")
                                }
                                Button(onClick = {
                                    scope.launch {
                                        container.database.memoryDao().upsert(
                                            s.copy(status = MemoryStatus.APPROVED.name, updatedAt = System.currentTimeMillis())
                                        )
                                    }
                                }) {
                                    Text("Approve")
                                }
                            }
                        }
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search memories...") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                )
            }

            if (filtered.isEmpty()) {
                item {
                    Text(
                        text = if (search.isNotBlank()) "No memories match \"$search\"." else "No saved memories yet. Tap + to add one or approve a suggestion in chat.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            } else {
                items(filtered, key = { it.id }) { item ->
                    val df = DateFormat.getDateInstance(DateFormat.MEDIUM)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SemanticBadge(item.category, SemanticTone.NEUTRAL)
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { editingItem = item; validationError = null }) {
                                    Icon(Icons.Outlined.Edit, contentDescription = "Edit memory")
                                }
                                IconButton(onClick = { scope.launch { container.database.memoryDao().deleteById(item.id) } }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete memory")
                                }
                            }
                            Text(item.content, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "Source: ${item.sourceDescription} • Scope: ${item.scope} • Updated ${df.format(Date(item.updatedAt))}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog || editingItem != null) {
        var contentText by remember(editingItem) { mutableStateOf(editingItem?.content.orEmpty()) }
        var categoryText by remember(editingItem) { mutableStateOf(editingItem?.category ?: "Preference") }

        AlertDialog(
            onDismissRequest = { showAddDialog = false; editingItem = null },
            title = { Text(if (editingItem == null) "Add Memory" else "Edit Memory") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = categoryText,
                        onValueChange = { categoryText = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = contentText,
                        onValueChange = { contentText = it; validationError = null },
                        label = { Text("Memory fact or preference") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    validationError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = contentText.isNotBlank(),
                    onClick = {
                        if (AgentPolicyGuard.isLikelyOtpOrSensitiveAuthContent("memory", contentText)) {
                            validationError = "Credentials, OTPs, and verification codes cannot be saved as memories."
                            return@Button
                        }
                        val now = System.currentTimeMillis()
                        val target = editingItem?.copy(
                            content = SecretRedactor.redact(contentText.trim()),
                            category = categoryText.trim().ifBlank { "General" },
                            updatedAt = now
                        ) ?: MemoryItemEntity(
                            id = UUID.randomUUID().toString(),
                            content = SecretRedactor.redact(contentText.trim()),
                            category = categoryText.trim().ifBlank { "General" },
                            sourceDescription = "Added manually",
                            scope = MemoryScope.GLOBAL.name,
                            status = MemoryStatus.APPROVED.name,
                            createdAt = now,
                            updatedAt = now
                        )
                        scope.launch { container.database.memoryDao().upsert(target) }
                        showAddDialog = false
                        editingItem = null
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false; editingItem = null }) { Text("Cancel") }
            }
        )
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            title = { Text("Delete all memories?") },
            text = { Text("This permanently deletes all stored local memories and pending suggestions.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { container.database.memoryDao().deleteAll() }
                    showDeleteAllDialog = false
                }) {
                    Text("Delete all", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllDialog = false }) { Text("Cancel") }
            }
        )
    }
}
