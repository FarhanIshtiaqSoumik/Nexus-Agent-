package com.example.ui.screens.activity

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppContainer
import com.example.core.security.SecretRedactor
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ActivityApprovalsScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logs by container.database.activityLogDao().observeRecent()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val liveTurn by container.agentOrchestrator.liveTurn.collectAsStateWithLifecycle()

    var searchQuery by remember { mutableStateOf("") }
    var selectedConnector by remember { mutableStateOf("ALL") }
    var showClearConfirm by remember { mutableStateOf(false) }
    var copiedNotice by remember { mutableStateOf(false) }

    val connectors = remember(logs) {
        listOf("ALL") + logs.map { it.connectorId }.distinct().sorted()
    }
    val filtered = remember(logs, searchQuery, selectedConnector) {
        logs.filter { log ->
            val matchConn = selectedConnector == "ALL" || log.connectorId == selectedConnector
            val matchQ = searchQuery.isBlank() ||
                log.toolName.contains(searchQuery, ignoreCase = true) ||
                log.targetSummary.contains(searchQuery, ignoreCase = true) ||
                (log.safeDetails?.contains(searchQuery, ignoreCase = true) == true)
            matchConn && matchQ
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
                title = { Text("Activity & Approvals") },
                actions = {
                    IconButton(onClick = {
                        val redactedExport = filtered.take(100).joinToString("\n") { l ->
                            val dt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(l.timestamp))
                            SecretRedactor.redact(
                                "[$dt] [${l.connectorId}] ${l.toolName} | approval=${l.approvalStatus} | outcome=${l.outcome} | target=${l.targetSummary} | err=${l.errorCode ?: "none"}"
                            )
                        }
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Agenty Redacted Activity Log", redactedExport))
                        copiedNotice = true
                    }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy redacted safe log")
                    }
                    if (logs.isNotEmpty()) {
                        IconButton(onClick = { showClearConfirm = true }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Clear activity log")
                        }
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Column(
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (copiedNotice) {
                        SemanticBadge("Copied redacted log to clipboard (secrets stripped).", SemanticTone.SUCCESS)
                    }
                    liveTurn.pendingApproval?.let { pending ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                SemanticBadge("Pending Approval in Active Chat", SemanticTone.CAUTION)
                                Text(pending.actionTitle, style = MaterialTheme.typography.titleSmall)
                                Text("Destination: ${pending.destination}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Filter activity log...") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        connectors.forEach { cid ->
                            FilterChip(
                                selected = selectedConnector == cid,
                                onClick = { selectedConnector = cid },
                                label = { Text(cid.uppercase()) }
                            )
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    Text(
                        text = "No activity records match the current filter.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            } else {
                items(filtered, key = { it.id }) { log ->
                    val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
                    val tone = when (log.outcome.uppercase()) {
                        "SUCCESS" -> SemanticTone.SUCCESS
                        "REJECTED", "BLOCKED" -> SemanticTone.CAUTION
                        "FAILED" -> SemanticTone.ERROR
                        else -> SemanticTone.NEUTRAL
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "${log.connectorId.uppercase()} • ${log.toolName}",
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f)
                                )
                                SemanticBadge(log.outcome, tone)
                            }
                            Text(SecretRedactor.redact(log.targetSummary), style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "${df.format(Date(log.timestamp))} • Approval: ${log.approvalStatus}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!log.safeDetails.isNullOrBlank()) {
                                Text(
                                    text = SecretRedactor.redact(log.safeDetails),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!log.errorCode.isNullOrBlank()) {
                                SemanticBadge("Error: ${log.errorCode}", SemanticTone.ERROR)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear Activity Log?") },
            text = { Text("Removes local tool and approval history entries from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { container.database.activityLogDao().deleteAll() }
                    showClearConfirm = false
                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }
}
