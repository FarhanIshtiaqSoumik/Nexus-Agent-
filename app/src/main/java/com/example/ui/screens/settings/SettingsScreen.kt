package com.example.ui.screens.settings

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppContainer
import com.example.core.security.SecretRedactor
import com.example.data.local.db.MissedRunPolicy
import com.example.data.local.prefs.AccentFamily
import com.example.data.local.prefs.EffortMode
import com.example.data.local.prefs.ThemeMode
import com.example.data.local.prefs.UserPreferences
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import com.example.ui.navigation.CairnRoute
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private enum class ClearAction {
    CHATS, MEMORY, SECRETS, LOGS, ALL
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onNavigate: (CairnRoute) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by container.preferencesRepository.preferences
        .collectAsStateWithLifecycle(initialValue = UserPreferences())

    var pendingClear by remember { mutableStateOf<ClearAction?>(null) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Settings & Data Controls") }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                feedbackBanner?.let { SemanticBadge(it, SemanticTone.SUCCESS) }

                // Appearance
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Appearance & Accessibility", style = MaterialTheme.typography.titleMedium)

                        Text("Theme", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ThemeMode.entries.forEach { tm ->
                                FilterChip(
                                    selected = prefs.themeMode == tm,
                                    onClick = { scope.launch { container.preferencesRepository.setThemeMode(tm) } },
                                    label = { Text(tm.name) }
                                )
                            }
                        }

                        Text("Accent Palette", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AccentFamily.entries.forEach { ac ->
                                FilterChip(
                                    selected = prefs.accentFamily == ac,
                                    onClick = { scope.launch { container.preferencesRepository.setAccentFamily(ac) } },
                                    label = { Text(ac.name) }
                                )
                            }
                        }

                        Text("Text Scale: ${"%.2f".format(prefs.textScale)}x", style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = prefs.textScale,
                            onValueChange = { s -> scope.launch { container.preferencesRepository.setTextScale(s) } },
                            valueRange = 0.85f..1.35f,
                            steps = 9
                        )

                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("Reduced motion", modifier = Modifier.weight(1f))
                            Switch(
                                checked = prefs.reducedMotion,
                                onCheckedChange = { scope.launch { container.preferencesRepository.setReducedMotion(it) } }
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("Haptic feedback", modifier = Modifier.weight(1f))
                            Switch(
                                checked = prefs.hapticsEnabled,
                                onCheckedChange = { scope.launch { container.preferencesRepository.setHapticsEnabled(it) } }
                            )
                        }
                    }
                }

                // Agent Defaults
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Agent Defaults", style = MaterialTheme.typography.titleMedium)
                        Text("Default Effort Mode", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            EffortMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = prefs.defaultEffort == mode,
                                    onClick = { scope.launch { container.preferencesRepository.setDefaultEffort(mode) } },
                                    label = { Text(mode.label) }
                                )
                            }
                        }

                        Text("Default Missed Task Policy", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MissedRunPolicy.entries.forEach { policy ->
                                FilterChip(
                                    selected = prefs.defaultMissedRunPolicy == policy,
                                    onClick = { scope.launch { container.preferencesRepository.setDefaultMissedRunPolicy(policy) } },
                                    label = { Text(policy.name) }
                                )
                            }
                        }
                    }
                }

                // Privacy & Data Export
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Privacy & Data Controls", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Agenty has no developer backend or telemetry. Your chats, memories, and encrypted API keys/OAuth tokens remain on this phone. External AI providers, search APIs, and Google Workspace services only receive data required for the requests you initiate.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Button(
                            onClick = {
                                scope.launch {
                                    val convos = container.database.conversationDao().getAllConversations()
                                    val df = DateFormat.getDateTimeInstance()
                                    val exportText = buildString {
                                        appendLine("# Agenty Conversations Export (Secrets Redacted)")
                                        appendLine("Exported: ${df.format(Date())}")
                                        appendLine()
                                        for (c in convos) {
                                            appendLine("## ${c.title} (${c.activeProviderId ?: "None"} / ${c.activeModelId ?: "None"})")
                                            val msgs = container.database.messageDao().getMessages(c.id)
                                            for (m in msgs) {
                                                appendLine("### ${m.role}")
                                                appendLine(SecretRedactor.redact(m.content))
                                                appendLine()
                                            }
                                            appendLine("---")
                                        }
                                    }
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "Agenty Export (Redacted)")
                                        putExtra(Intent.EXTRA_TEXT, exportText)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Export all chats"))
                                }
                            },
                            modifier = Modifier.testTag("settings_export_all_button")
                        ) {
                            Text("Export All Chats (No Secrets)")
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { pendingClear = ClearAction.CHATS }) { Text("Clear Chats") }
                            OutlinedButton(onClick = { pendingClear = ClearAction.MEMORY }) { Text("Clear Memory") }
                            OutlinedButton(onClick = { pendingClear = ClearAction.LOGS }) { Text("Clear Logs & Usage") }
                            OutlinedButton(onClick = { pendingClear = ClearAction.SECRETS }) { Text("Delete Keys & Tokens") }
                        }

                        OutlinedButton(
                            onClick = { pendingClear = ClearAction.ALL },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Clear All Local App Data")
                        }
                    }
                }

                // Shortcuts & Legal
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("About & Notices", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onNavigate(CairnRoute.Providers) }) { Text("Providers & Keys") }
                            OutlinedButton(onClick = { onNavigate(CairnRoute.Connectors) }) { Text("Connectors") }
                            OutlinedButton(onClick = { onNavigate(CairnRoute.Notices) }) { Text("Open-Source Notices") }
                        }
                    }
                }
            }
        }
    }

    pendingClear?.let { action ->
        val (title, body) = when (action) {
            ClearAction.CHATS -> "Delete all conversations?" to "Removes all local chats and messages. Memories and API keys are kept."
            ClearAction.MEMORY -> "Delete all memories?" to "Removes all saved memories and pending memory suggestions."
            ClearAction.LOGS -> "Clear activity & usage logs?" to "Deletes local tool audit logs and token usage records."
            ClearAction.SECRETS -> "Delete all keys & OAuth tokens?" to "Removes Groq, OpenRouter, Gemini, Search API keys and Google OAuth tokens from encrypted device storage."
            ClearAction.ALL -> "Reset all local Agenty data?" to "Permanently clears all chats, memories, tasks, logs, preferences, and encrypted keys/tokens on this phone."
        }
        AlertDialog(
            onDismissRequest = { pendingClear = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = {
                    val current = action
                    pendingClear = null
                    scope.launch {
                        when (current) {
                            ClearAction.CHATS -> container.database.conversationDao().deleteAll()
                            ClearAction.MEMORY -> container.database.memoryDao().deleteAll()
                            ClearAction.LOGS -> {
                                container.database.activityLogDao().deleteAll()
                                container.database.usageRecordDao().deleteAll()
                            }
                            ClearAction.SECRETS -> {
                                container.secretVault.clearAll()
                                container.database.providerStatusDao().clearAll()
                                container.database.connectorStateDao().deleteAll()
                            }
                            ClearAction.ALL -> {
                                container.secretVault.clearAll()
                                container.database.conversationDao().deleteAll()
                                container.database.memoryDao().deleteAll()
                                container.database.activityLogDao().deleteAll()
                                container.database.usageRecordDao().deleteAll()
                                container.database.providerStatusDao().clearAll()
                                container.database.connectorStateDao().deleteAll()
                                container.database.authorizedFileDao().deleteAll()
                                container.preferencesRepository.clearAll()
                            }
                        }
                        feedbackBanner = "Cleared ${current.name.lowercase()} locally."
                    }
                }) { Text("Confirm", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingClear = null }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoticesScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Open-Source Notices") }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Agenty uses the following open-source libraries and typefaces:", style = MaterialTheme.typography.titleMedium)
            val items = listOf(
                "AndroidX & Jetpack Compose / Material 3 / Navigation / Room / WorkManager / DataStore / Browser (Apache-2.0)",
                "Kotlin & kotlinx.coroutines / kotlinx.serialization (Apache-2.0)",
                "OkHttp & Retrofit / Moshi (Apache-2.0)",
                "Space Grotesk (SIL Open Font License 1.1)",
                "Inter (SIL Open Font License 1.1)",
                "JetBrains Mono (SIL Open Font License 1.1)"
            )
            items.forEach { notice ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(notice, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                }
            }
        }
    }
}
