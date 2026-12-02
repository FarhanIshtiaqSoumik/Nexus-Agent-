package com.example.ui.screens.usage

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
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Refresh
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppContainer
import com.example.core.error.AppError
import com.example.core.error.AppResult
import com.example.data.local.db.ProviderId
import com.example.data.local.prefs.UserPreferences
import com.example.data.remote.providers.ProviderQuotaInfo
import com.example.ui.components.ActionableErrorCard
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import com.example.ui.components.openSafeExternalUrl
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun UsageScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val records by container.database.usageRecordDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val prefs by container.preferencesRepository.preferences
        .collectAsStateWithLifecycle(initialValue = UserPreferences())

    var openRouterQuota by remember { mutableStateOf<ProviderQuotaInfo?>(null) }
    var quotaError by remember { mutableStateOf<AppError?>(null) }
    var loadingQuota by remember { mutableStateOf(false) }

    var dailyUsdInput by remember(prefs.appDailyBudgetUsd) {
        mutableStateOf(prefs.appDailyBudgetUsd?.toString().orEmpty())
    }
    var monthlyTokensInput by remember(prefs.appMonthlyTokenBudget) {
        mutableStateOf(prefs.appMonthlyTokenBudget?.toString().orEmpty())
    }
    var budgetSavedNotice by remember { mutableStateOf(false) }

    val now = System.currentTimeMillis()
    val dayAgo = now - 24 * 60 * 60 * 1000L
    val monthAgo = now - 30L * 24 * 60 * 60 * 1000L

    val todayTokens = remember(records) { records.filter { it.timestamp >= dayAgo }.sumOf { it.inputTokens + it.outputTokens } }
    val monthTokens = remember(records) { records.filter { it.timestamp >= monthAgo }.sumOf { it.inputTokens + it.outputTokens } }
    val todayCost = remember(records) { records.filter { it.timestamp >= dayAgo }.mapNotNull { it.estimatedCostUsd }.sum() }
    val monthCost = remember(records) { records.filter { it.timestamp >= monthAgo }.mapNotNull { it.estimatedCostUsd }.sum() }
    val byProvider = remember(records) { records.groupBy { it.providerId } }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Usage & Limits") }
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
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.Assessment, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("App-Recorded Usage (This Device)", style = MaterialTheme.typography.titleMedium)
                        }
                        Text(
                            "Last 24h: $todayTokens tokens • ~$${"%.5f".format(todayCost)} est. USD",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "Last 30d: $monthTokens tokens • ~$${"%.5f".format(monthCost)} est. USD",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "Counts reflect turns initiated in Agenty only. Estimated costs use cached catalog pricing when providers omit exact per-call cost.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (byProvider.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                byProvider.forEach { (pid, list) ->
                                    val tok = list.sumOf { it.inputTokens + it.outputTokens }
                                    SemanticBadge("$pid: $tok tok (${list.size} turns)", SemanticTone.NEUTRAL)
                                }
                            }
                        }
                    }
                }
            }

            // Provider Balance / Dashboards
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Provider Account Balance & Limits", style = MaterialTheme.typography.titleMedium)

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !loadingQuota && container.providerGateway.hasKey(ProviderId.OPENROUTER),
                                onClick = {
                                    scope.launch {
                                        loadingQuota = true
                                        quotaError = null
                                        when (val res = container.providerGateway.fetchQuota(ProviderId.OPENROUTER)) {
                                            is AppResult.Success -> openRouterQuota = res.value
                                            is AppResult.Failure -> quotaError = res.error
                                        }
                                        loadingQuota = false
                                    }
                                },
                                modifier = Modifier.testTag("usage_check_openrouter_button")
                            ) {
                                if (loadingQuota) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Check OpenRouter Balance")
                                }
                            }
                        }

                        openRouterQuota?.let { q ->
                            val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                SemanticBadge("OpenRouter /auth/key (${df.format(Date(q.reportedAtEpochMs))})", SemanticTone.SUCCESS)
                                Text("Key label: ${q.label ?: "Default"} • Free tier: ${q.isFreeTier ?: "Unknown"}", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "Key usage: $${q.usageUsd ?: "?"} • Limit: ${q.limitUsd?.let { "$$it" } ?: "Unlimited/Unspecified"} • Remaining: ${q.remainingUsd?.let { "$$it" } ?: "Unspecified"}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                q.note?.let { note ->
                                    Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }

                        quotaError?.let { err ->
                            ActionableErrorCard(
                                errorCode = err.code.name,
                                message = err.message,
                                recoveryHint = err.recoveryHint,
                                sanitizedDetails = err.sanitizedDetails
                            )
                        }

                        Text(
                            "Groq and Google Gemini do not publish account-level remaining balance via a simple client key endpoint. Check provider dashboards for exact billing and rate limits:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ProviderId.entries.forEach { p ->
                                OutlinedButton(onClick = { openSafeExternalUrl(context, p.dashboardUrl) }) {
                                    Text(p.displayName)
                                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }

            // Local App Budget Safeguards
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Local App Budget Safeguards", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Blocks new turns inside Agenty once reached. Does not limit other apps sharing your API key.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = dailyUsdInput,
                                onValueChange = { dailyUsdInput = it; budgetSavedNotice = false },
                                label = { Text("Daily USD cap (optional)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = monthlyTokensInput,
                                onValueChange = { monthlyTokensInput = it.filter(Char::isDigit); budgetSavedNotice = false },
                                label = { Text("Monthly tokens cap") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                scope.launch {
                                    container.preferencesRepository.setBudgets(
                                        dailyUsd = dailyUsdInput.toDoubleOrNull(),
                                        monthlyTokens = monthlyTokensInput.toLongOrNull()
                                    )
                                    budgetSavedNotice = true
                                }
                            }) { Text("Save Limits") }
                            TextButton(onClick = {
                                dailyUsdInput = ""
                                monthlyTokensInput = ""
                                scope.launch {
                                    container.preferencesRepository.setBudgets(null, null)
                                    budgetSavedNotice = true
                                }
                            }) { Text("Clear Limits") }
                            if (budgetSavedNotice) SemanticBadge("Saved", SemanticTone.SUCCESS)
                        }
                    }
                }
            }

            item {
                Text("Recent Turns (${records.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth())
            }

            if (records.isEmpty()) {
                item {
                    Text("No usage recorded yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                items(records.take(40), key = { it.id }) { rec ->
                    val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${rec.providerId} • ${rec.modelId}", style = MaterialTheme.typography.titleSmall)
                                Text(df.format(Date(rec.timestamp)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("${rec.inputTokens} in / ${rec.outputTokens} out", style = MaterialTheme.typography.bodySmall)
                                rec.estimatedCostUsd?.let {
                                    Text(
                                        text = "${if (rec.isEstimated) "~" else ""}$${"%.5f".format(it)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
