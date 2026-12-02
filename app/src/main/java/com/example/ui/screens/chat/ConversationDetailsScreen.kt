package com.example.ui.screens.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppContainer
import com.example.core.util.TokenEstimator
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationDetailsScreen(
    container: AppContainer,
    conversationId: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val convo by container.database.conversationDao().observeConversation(conversationId)
        .collectAsStateWithLifecycle(initialValue = null)
    val messages by container.database.messageDao().observeMessages(conversationId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val models by container.providerGateway.observeAllModels()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val usage by container.database.usageRecordDao().observeForConversation(conversationId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val activities by container.database.activityLogDao().observeForConversation(conversationId)
        .collectAsStateWithLifecycle(initialValue = emptyList())

    val activeModel = models.firstOrNull {
        it.providerId == convo?.activeProviderId && it.modelId == convo?.activeModelId
    }
    val estTokens = messages.sumOf { TokenEstimator.estimateTokens(it.content) + 8 }
    val ctxWindow = activeModel?.contextWindow

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Conversation Details") }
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
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Model & Context (Estimate)", style = MaterialTheme.typography.titleMedium)
                        Text("Provider: ${convo?.activeProviderId ?: "Not selected"}")
                        Text("Model: ${convo?.activeModelId ?: "Not selected"}")
                        Text("Estimated conversation size: ~$estTokens tokens (local estimate)")
                        Text("Known context window: ${ctxWindow?.toString() ?: "Unknown"} tokens")
                        if (ctxWindow != null && ctxWindow > 0) {
                            val progress = (estTokens.toFloat() / ctxWindow.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            if (progress >= 0.75f) {
                                SemanticBadge("Context nearing model window", SemanticTone.CAUTION)
                            }
                        }
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Continuity Summary", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Button(
                                enabled = messages.size >= 4,
                                onClick = {
                                    scope.launch {
                                        val c = convo ?: return@launch
                                        val (sum, upTo) = container.contextManager.generateLocalCompactSummary(messages)
                                        container.database.conversationDao().upsert(
                                            c.copy(summaryText = sum, summaryUpToMessageId = upTo)
                                        )
                                    }
                                }
                            ) {
                                Text("Generate summary")
                            }
                        }
                        Text(
                            text = convo?.summaryText ?: "No compact continuity summary generated yet. Full local message history is always preserved.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Conversation Usage (${usage.size} turn(s))", style = MaterialTheme.typography.titleMedium)
                        val totalIn = usage.sumOf { it.inputTokens }
                        val totalOut = usage.sumOf { it.outputTokens }
                        val totalCost = usage.mapNotNull { it.estimatedCostUsd }.sum()
                        Text("Recorded tokens: $totalIn in / $totalOut out")
                        Text("Estimated cost: $${"%.5f".format(totalCost)} USD (recorded by Agenty only)")
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Action Log (${activities.size})", style = MaterialTheme.typography.titleMedium)
                        if (activities.isEmpty()) {
                            Text("No tool or connector actions in this conversation.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            activities.take(15).forEach { act ->
                                Text(
                                    text = "• [${act.outcome}] ${act.toolName} -> ${act.targetSummary}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
