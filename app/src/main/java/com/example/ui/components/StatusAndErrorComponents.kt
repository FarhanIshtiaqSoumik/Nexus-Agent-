package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.util.DiffLine
import com.example.core.util.DiffLineType
import com.example.data.remote.providers.SourceCitation
import com.example.data.remote.providers.ToolExecutionRecord
import com.example.domain.agent.ApprovalOutcome
import com.example.domain.agent.PendingApproval
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalCairnSemantics
import java.text.DateFormat
import java.util.Date

enum class SemanticTone { SUCCESS, CAUTION, ERROR, NEUTRAL }

@Composable
fun SemanticBadge(
    label: String,
    tone: SemanticTone,
    modifier: Modifier = Modifier,
) {
    val semantics = LocalCairnSemantics.current
    val (color, icon) = when (tone) {
        SemanticTone.SUCCESS -> semantics.success to Icons.Outlined.CheckCircle
        SemanticTone.CAUTION -> semantics.caution to Icons.Outlined.WarningAmber
        SemanticTone.ERROR -> semantics.error to Icons.Outlined.ErrorOutline
        SemanticTone.NEUTRAL -> semantics.neutral to Icons.Outlined.Info
    }
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ActionableErrorCard(
    errorCode: String?,
    message: String,
    recoveryHint: String?,
    sanitizedDetails: String?,
    primaryActionLabel: String? = null,
    onPrimaryAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val semantics = LocalCairnSemantics.current

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, semantics.error.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = "Error", tint = semantics.error)
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (!recoveryHint.isNullOrBlank()) {
                Text(
                    text = recoveryHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (primaryActionLabel != null && onPrimaryAction != null) {
                    OutlinedButton(onClick = onPrimaryAction) {
                        Text(primaryActionLabel)
                    }
                }
                if (!errorCode.isNullOrBlank() || !sanitizedDetails.isNullOrBlank()) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "Hide details" else "Technical details")
                        Icon(
                            if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (!errorCode.isNullOrBlank()) {
                        Text(
                            text = "Code: $errorCode",
                            style = MaterialTheme.typography.labelSmall,
                            color = semantics.error
                        )
                    }
                    if (!sanitizedDetails.isNullOrBlank()) {
                        Text(
                            text = sanitizedDetails,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ApprovalProposalCard(
    approval: PendingApproval,
    onDecision: (ApprovalOutcome) -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantics = LocalCairnSemantics.current
    var isEditing by remember(approval.id) { mutableStateOf(false) }
    var editedPrimary by remember(approval.id) { mutableStateOf(approval.primaryPreviewValue) }
    var editedSecondary by remember(approval.id) { mutableStateOf(approval.secondaryPreviewValue.orEmpty()) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
            .testTag("approval_proposal_card")
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.Security, contentDescription = "Approval required", tint = MaterialTheme.colorScheme.primary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(approval.actionTitle, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = buildString {
                            append(approval.connectorLabel)
                            if (!approval.accountIdentity.isNullOrBlank()) append(" • ${approval.accountIdentity}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SemanticBadge("Approval required", SemanticTone.CAUTION)
            }

            Text(
                text = "Destination: ${approval.destination}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (approval.secondaryPreviewLabel != null && approval.secondaryPreviewValue != null) {
                if (isEditing && approval.editablePrimary) {
                    OutlinedTextField(
                        value = editedSecondary,
                        onValueChange = { editedSecondary = it },
                        label = { Text(approval.secondaryPreviewLabel) },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(
                        text = "${approval.secondaryPreviewLabel}: ${approval.secondaryPreviewValue}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (isEditing && approval.editablePrimary) {
                OutlinedTextField(
                    value = editedPrimary,
                    onValueChange = { editedPrimary = it },
                    label = { Text(approval.primaryPreviewLabel) },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (approval.diffLines.isNotEmpty()) {
                DiffPreviewBox(lines = approval.diffLines)
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(12.dp)
                ) {
                    Text(
                        text = approval.primaryPreviewLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = approval.primaryPreviewValue,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            if (!approval.warningNote.isNullOrBlank()) {
                Text(
                    text = approval.warningNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = semantics.caution
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onDecision(ApprovalOutcome.Rejected) },
                    modifier = Modifier.testTag("approval_reject_button")
                ) {
                    Text("Cancel")
                }
                if (approval.editablePrimary) {
                    OutlinedButton(onClick = { isEditing = !isEditing }) {
                        Text(if (isEditing) "Done" else "Edit")
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = {
                        onDecision(
                            ApprovalOutcome.Approved(
                                editedPrimaryField = if (approval.editablePrimary) editedPrimary else null,
                                editedSecondaryField = if (approval.editablePrimary && approval.secondaryPreviewLabel != null) editedSecondary else null
                            )
                        )
                    },
                    modifier = Modifier.testTag("approval_approve_button")
                ) {
                    Text("Approve")
                }
            }
        }
    }
}

@Composable
fun DiffPreviewBox(lines: List<DiffLine>, modifier: Modifier = Modifier) {
    val semantics = LocalCairnSemantics.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        lines.take(40).forEach { line ->
            val bg = when (line.type) {
                DiffLineType.ADDED -> semantics.success.copy(alpha = 0.14f)
                DiffLineType.REMOVED -> semantics.error.copy(alpha = 0.14f)
                DiffLineType.CONTEXT -> Color.Transparent
            }
            val prefix = when (line.type) {
                DiffLineType.ADDED -> "+"
                DiffLineType.REMOVED -> "-"
                DiffLineType.CONTEXT -> " "
            }
            val textColor = when (line.type) {
                DiffLineType.ADDED -> semantics.success
                DiffLineType.REMOVED -> semantics.error
                DiffLineType.CONTEXT -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(
                text = "$prefix ${line.text}",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                color = textColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bg)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
        if (lines.size > 40) {
            Text(
                text = "... ${lines.size - 40} more diff lines",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun CompactToolActivityCard(
    records: List<ToolExecutionRecord>,
    modifier: Modifier = Modifier,
) {
    if (records.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val semantics = LocalCairnSemantics.current
    val allOk = records.all { it.success }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (allOk) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = if (allOk) semantics.success else semantics.caution,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "${records.size} tool action${if (records.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "Collapse tool activity" else "Expand tool activity",
                    modifier = Modifier.size(18.dp)
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    records.forEach { rec ->
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (rec.success) "OK" else "ERR",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (rec.success) semantics.success else semantics.error
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${rec.toolName} • ${rec.targetSummary}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = rec.resultSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SourceCitationChips(
    citations: List<SourceCitation>,
    modifier: Modifier = Modifier,
) {
    if (citations.isEmpty()) return
    val context = LocalContext.current
    val formatter = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "Sources",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            citations.forEach { c ->
                AssistChip(
                    onClick = { openSafeExternalUrl(context, c.url) },
                    leadingIcon = {
                        Icon(
                            Icons.Outlined.Language,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    trailingIcon = {
                        Icon(
                            Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = "Open source",
                            modifier = Modifier.size(14.dp)
                        )
                    },
                    label = {
                        val suffix = if (c.fetchSucceeded) {
                            " (${formatter.format(Date(c.accessedAtEpochMs))})"
                        } else {
                            " (unreadable)"
                        }
                        Text(
                            text = "${c.title.take(26)}$suffix",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
    }
}
