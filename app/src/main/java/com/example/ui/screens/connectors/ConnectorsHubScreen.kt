package com.example.ui.screens.connectors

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
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import com.example.data.local.prefs.UserPreferences
import com.example.data.remote.connectors.GoogleConnectorId
import com.example.data.remote.connectors.GoogleOAuthManager
import com.example.ui.components.ActionableErrorCard
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import com.example.ui.components.openSafeExternalUrl
import com.example.ui.navigation.CairnRoute
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConnectorsHubScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onNavigate: (CairnRoute) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connectorStates by container.database.connectorStateDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val authorizedFiles by container.database.authorizedFileDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val prefs by container.preferencesRepository.preferences
        .collectAsStateWithLifecycle(initialValue = UserPreferences())
    val isOnline by container.networkMonitor.isOnline.collectAsStateWithLifecycle()
    val authProgress by container.googleOAuthManager.authProgress.collectAsStateWithLifecycle()

    val statesById = remember(connectorStates) { connectorStates.associateBy { it.connectorId } }
    var showOAuthConfigDialog by remember { mutableStateOf(false) }
    var clientIdInput by remember { mutableStateOf(container.googleOAuthManager.getConfiguredClientId().orEmpty()) }
    var actionError by remember { mutableStateOf<AppError?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Connectors Hub") },
                actions = {
                    TextButton(onClick = { showOAuthConfigDialog = true }) {
                        Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" OAuth Setup")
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
                Column(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Manage what data Agenty can read or propose edits to. A Google Gemini API key does not grant access to Gmail, Drive, Docs, Sheets, or Calendar.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    authProgress?.let { SemanticBadge(it, SemanticTone.CAUTION) }
                    statusNotice?.let { SemanticBadge(it, SemanticTone.SUCCESS) }
                    actionError?.let { err ->
                        ActionableErrorCard(
                            errorCode = err.code.name,
                            message = err.message,
                            recoveryHint = err.recoveryHint,
                            sanitizedDetails = err.sanitizedDetails,
                            primaryActionLabel = "Configure OAuth",
                            onPrimaryAction = { showOAuthConfigDialog = true }
                        )
                    }
                }
            }

            // Local Files Card
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Local Files", style = MaterialTheme.typography.titleMedium)
                                Text("Plain text & Markdown (.txt, .md) via Android SAF picker", style = MaterialTheme.typography.bodySmall)
                            }
                            SemanticBadge("${authorizedFiles.size} file(s)", SemanticTone.SUCCESS)
                        }
                        Text(
                            "Access covers only files you explicitly pick. No broad storage permissions are requested.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onNavigate(CairnRoute.LocalFiles()) },
                                modifier = Modifier.testTag("connector_open_local_files")
                            ) { Text("Open Local Files") }
                            OutlinedButton(onClick = { onNavigate(CairnRoute.Activity) }) { Text("Activity") }
                        }
                    }
                }
            }

            // Web Research Card
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Outlined.Public, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Web Research", style = MaterialTheme.typography.titleMedium)
                                Text(prefs.searchProviderType.label, style = MaterialTheme.typography.bodySmall)
                            }
                            SemanticBadge(if (isOnline) "Ready" else "Offline", if (isOnline) SemanticTone.SUCCESS else SemanticTone.ERROR)
                        }
                        Text(
                            "Direct public HTTP/HTTPS URL reading is always available (private/local IPs blocked). Configure Gemini Grounding, Tavily, or Brave Search for queries.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onNavigate(CairnRoute.Research) },
                                modifier = Modifier.testTag("connector_open_research")
                            ) { Text("Open Research") }
                            OutlinedButton(onClick = { onNavigate(CairnRoute.Activity) }) { Text("Activity") }
                        }
                    }
                }
            }

            // Google Connectors
            items(GoogleConnectorId.entries, key = { it.id }) { cid ->
                val state = statesById[cid.id]
                val granted = container.googleOAuthManager.getGrantedScopes()
                val missing = cid.requiredScopes.filter { it != "https://www.googleapis.com/auth/userinfo.email" && !granted.contains(it) }
                val connectedEmail = container.googleOAuthManager.getConnectedEmail()
                val hasConfig = !container.googleOAuthManager.getConfiguredClientId().isNullOrBlank()

                val (badgeLabel, badgeTone) = when {
                    !hasConfig -> "Setup required" to SemanticTone.CAUTION
                    missing.isEmpty() && connectedEmail != null -> "Connected" to SemanticTone.SUCCESS
                    state?.status == "PARTIALLY_CONNECTED" -> "Scope review needed" to SemanticTone.CAUTION
                    state?.status == "DISCONNECTED" -> "Disconnected" to SemanticTone.NEUTRAL
                    else -> "Not connected" to SemanticTone.NEUTRAL
                }

                val icon = when (cid) {
                    GoogleConnectorId.GMAIL -> Icons.Outlined.MailOutline
                    GoogleConnectorId.DRIVE -> Icons.Outlined.InsertDriveFile
                    GoogleConnectorId.DOCS -> Icons.Outlined.Description
                    GoogleConnectorId.SHEETS -> Icons.Outlined.TableChart
                    GoogleConnectorId.CALENDAR -> Icons.Outlined.CalendarMonth
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(cid.title, style = MaterialTheme.typography.titleMedium)
                                if (connectedEmail != null && missing.isEmpty()) {
                                    Text(connectedEmail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            SemanticBadge(badgeLabel, badgeTone)
                        }

                        Text(cid.scopeDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = {
                                    actionError = null
                                    when (val res = container.googleOAuthManager.launchAuthorization(context, cid)) {
                                        is AppResult.Success -> Unit
                                        is AppResult.Failure -> actionError = res.error
                                    }
                                },
                                modifier = Modifier.testTag("connector_connect_${cid.id}")
                            ) {
                                Text(if (missing.isEmpty() && connectedEmail != null) "Review Scopes" else "Connect")
                            }
                            if (connectedEmail != null) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            when (val res = container.googleOAuthManager.disconnectAndRevoke()) {
                                                is AppResult.Success -> {
                                                    statusNotice = if (res.value) {
                                                        "Local tokens cleared and Google token revoked."
                                                    } else {
                                                        "Local tokens cleared. You can also revoke access on Google Account."
                                                    }
                                                }
                                                is AppResult.Failure -> actionError = res.error
                                            }
                                        }
                                    }
                                ) { Text("Disconnect") }
                            }
                            TextButton(onClick = { openSafeExternalUrl(context, GoogleOAuthManager.GOOGLE_PERMISSIONS_URL) }) {
                                Text("Google Permissions")
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showOAuthConfigDialog) {
        AlertDialog(
            onDismissRequest = { showOAuthConfigDialog = false },
            title = { Text("Google OAuth Setup (PKCE)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "To connect Gmail, Drive, Docs, Sheets, or Calendar with your Google Cloud project:\n" +
                            "1. Create an Android/Installed OAuth Client ID in Google Cloud Console.\n" +
                            "2. Add redirect URI: ${GoogleOAuthManager.REDIRECT_URI}\n" +
                            "3. Add your Google account as a Test User while OAuth consent is in Testing mode (restricted Gmail/Drive scopes require Google verification for public distribution).",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = clientIdInput,
                        onValueChange = { clientIdInput = it },
                        label = { Text("Google OAuth Client ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    container.googleOAuthManager.saveClientId(clientIdInput)
                    actionError = null
                    showOAuthConfigDialog = false
                    statusNotice = if (clientIdInput.isBlank()) "Cleared OAuth Client ID." else "Saved Google OAuth Client ID."
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showOAuthConfigDialog = false }) { Text("Cancel") }
            }
        )
    }
}
