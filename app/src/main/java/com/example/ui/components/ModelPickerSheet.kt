package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.db.ModelVerificationStatus
import com.example.data.local.db.ProviderId
import com.example.data.local.db.ProviderModelEntity
import com.example.data.local.db.ProviderStatusEntity
import com.example.ui.theme.JetBrainsMonoFamily
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ModelPickerSheet(
    models: List<ProviderModelEntity>,
    statuses: List<ProviderStatusEntity>,
    activeProviderId: String?,
    activeModelId: String?,
    toolInProgress: Boolean,
    onSelectModel: (ProviderModelEntity) -> Unit,
    onToggleFavorite: (ProviderModelEntity) -> Unit,
    onTestSingleModel: (ProviderModelEntity) -> Unit,
    onAddManualModel: (ProviderId, String) -> Unit,
    onRefreshCatalog: (ProviderId) -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var favoritesOnly by remember { mutableStateOf(false) }
    var verifiedFreeOnly by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }

    val statusByProvider = remember(statuses) { statuses.associateBy { it.providerId } }
    val filtered = remember(models, search, favoritesOnly, verifiedFreeOnly) {
        models.filter { m ->
            val qOk = search.isBlank() ||
                m.displayName.contains(search, ignoreCase = true) ||
                m.modelId.contains(search, ignoreCase = true)
            val favOk = !favoritesOnly || m.isFavorite
            val freeOk = !verifiedFreeOnly || m.isFree == true
            qOk && favOk && freeOk
        }
    }
    val grouped = remember(filtered) { filtered.groupBy { it.providerId } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Select Model", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { showManualDialog = true }) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Manual ID")
                }
            }

            if (toolInProgress) {
                SemanticBadge(
                    "Tool running — switching applies after it finishes or stops.",
                    SemanticTone.CAUTION
                )
            }

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search models or IDs...") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("model_picker_search")
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = favoritesOnly,
                    onClick = { favoritesOnly = !favoritesOnly },
                    label = { Text("Favorites") }
                )
                FilterChip(
                    selected = verifiedFreeOnly,
                    onClick = { verifiedFreeOnly = !verifiedFreeOnly },
                    label = { Text("Known free tier") }
                )
            }

            if (grouped.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("No models match your filters or no provider catalog is loaded yet.")
                    Text(
                        "Connect a provider in Providers or add a manual unverified model ID.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProviderId.entries.forEach { pid ->
                        val providerModels = grouped[pid.name].orEmpty()
                        if (providerModels.isNotEmpty()) {
                            item(key = "hdr_${pid.name}") {
                                val st = statusByProvider[pid.name]
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column {
                                        Text(
                                            text = pid.displayName,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        if (st?.lastErrorCode != null && st.catalogLastRefreshedAt != null) {
                                            val dt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                                .format(Date(st.catalogLastRefreshedAt))
                                            Text(
                                                text = "Stale cached catalog ($dt)",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                    IconButton(onClick = { onRefreshCatalog(pid) }) {
                                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh ${pid.displayName} catalog")
                                    }
                                }
                                HorizontalDivider()
                            }

                            items(providerModels, key = { it.id }) { model ->
                                val isSelected = model.providerId == activeProviderId && model.modelId == activeModelId
                                ModelRowItem(
                                    model = model,
                                    isSelected = isSelected,
                                    onSelect = { onSelectModel(model) },
                                    onToggleFav = { onToggleFavorite(model) },
                                    onTest = { onTestSingleModel(model) }
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showManualDialog) {
        var chosenProvider by remember { mutableStateOf(ProviderId.GROQ) }
        var manualId by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showManualDialog = false },
            title = { Text("Add Manual Model ID") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Manual models are labeled Unverified until tested.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProviderId.entries.forEach { p ->
                            FilterChip(
                                selected = chosenProvider == p,
                                onClick = { chosenProvider = p },
                                label = { Text(p.displayName) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = manualId,
                        onValueChange = { manualId = it },
                        label = { Text("Exact model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (manualId.isNotBlank()) {
                            onAddManualModel(chosenProvider, manualId)
                            showManualDialog = false
                        }
                    }
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showManualDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelRowItem(
    model: ProviderModelEntity,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onToggleFav: () -> Unit,
    onTest: () -> Unit,
) {
    val status = runCatching { ModelVerificationStatus.valueOf(model.status) }
        .getOrDefault(ModelVerificationStatus.UNKNOWN)
    val (statusLabel, statusTone) = when (status) {
        ModelVerificationStatus.TESTED_OK -> {
            val ts = model.lastVerifiedAt?.let {
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))
            }.orEmpty()
            "Tested OK ($ts)" to SemanticTone.SUCCESS
        }
        ModelVerificationStatus.TEST_FAILED -> "Test failed" to SemanticTone.ERROR
        ModelVerificationStatus.LISTED -> "Listed (untested)" to SemanticTone.NEUTRAL
        ModelVerificationStatus.UNKNOWN -> if (model.isManual) "Manual (unverified)" to SemanticTone.CAUTION else "Unknown" to SemanticTone.NEUTRAL
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect() }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = model.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = model.modelId,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onToggleFav) {
                Icon(
                    imageVector = if (model.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = "Favorite model",
                    tint = if (model.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(onClick = onTest) {
                Text("Test")
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SemanticBadge(statusLabel, statusTone)
            val ctxText = model.contextWindow?.let { "${it / 1000}k ctx" } ?: "Ctx: Unknown"
            SemanticBadge(ctxText, SemanticTone.NEUTRAL)

            if (model.supportsTools == true) {
                SemanticBadge("Tools", SemanticTone.NEUTRAL)
            } else if (model.supportsTools == null) {
                SemanticBadge("Tools: Unknown", SemanticTone.NEUTRAL)
            }
            if (model.supportsVision == true) {
                SemanticBadge("Vision", SemanticTone.NEUTRAL)
            }
            if (model.inputPricePerMillion != null && model.outputPricePerMillion != null) {
                val priceLabel = if (model.isFree == true) {
                    "Free ($0)"
                } else {
                    "$${"%.2f".format(model.inputPricePerMillion)}/$${"%.2f".format(model.outputPricePerMillion)} per 1M"
                }
                SemanticBadge(priceLabel, SemanticTone.NEUTRAL)
            }
        }
        if (!model.testErrorReason.isNullOrBlank()) {
            Text(
                text = model.testErrorReason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}
