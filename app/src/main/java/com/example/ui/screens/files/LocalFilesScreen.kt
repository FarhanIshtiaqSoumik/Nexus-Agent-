package com.example.ui.screens.files

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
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
import androidx.compose.runtime.LaunchedEffect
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
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import com.example.core.util.DiffEngine
import com.example.data.remote.connectors.LoadedLocalFile
import com.example.ui.components.ActionableErrorCard
import com.example.ui.components.DiffPreviewBox
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LocalFilesScreen(
    container: AppContainer,
    initialUriString: String?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recentFiles by container.database.authorizedFileDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList())

    var loadedFile by remember { mutableStateOf<LoadedLocalFile?>(null) }
    var editedText by remember { mutableStateOf("") }
    var findQuery by remember { mutableStateOf("") }
    var showDiffPreview by remember { mutableStateOf(false) }
    var fileError by remember { mutableStateOf<AppError?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var showConflictDialog by remember { mutableStateOf(false) }

    fun openFileUri(uri: Uri) {
        scope.launch {
            fileError = null
            statusBanner = null
            container.localFileManager.tryTakePersistablePermission(uri)
            when (val res = container.localFileManager.readFile(uri)) {
                is AppResult.Success -> {
                    loadedFile = res.value
                    editedText = res.value.content
                    showDiffPreview = false
                }
                is AppResult.Failure -> fileError = res.error
            }
        }
    }

    LaunchedEffect(initialUriString) {
        if (!initialUriString.isNullOrBlank()) {
            openFileUri(Uri.parse(initialUriString))
        }
    }

    val openDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openFileUri(uri)
    }

    val saveCopyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { targetUri ->
        val file = loadedFile ?: return@rememberLauncherForActivityResult
        if (targetUri != null) {
            scope.launch {
                when (val res = container.localFileManager.saveCopyToUri(targetUri, editedText, file.lineEnding, file.charsetName)) {
                    is AppResult.Success -> {
                        loadedFile = res.value
                        editedText = res.value.content
                        statusBanner = "Saved copy as ${res.value.displayName}."
                        fileError = null
                    }
                    is AppResult.Failure -> fileError = res.error
                }
            }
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
                title = { Text("Local Files") },
                actions = {
                    TextButton(
                        onClick = { openDocLauncher.launch(arrayOf("text/*", "application/json", "*/*")) },
                        modifier = Modifier.testTag("files_pick_button")
                    ) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null)
                        Text(" Pick file")
                    }
                }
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
                modifier = Modifier.widthIn(max = 820.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                fileError?.let { err ->
                    ActionableErrorCard(
                        errorCode = err.code.name,
                        message = err.message,
                        recoveryHint = err.recoveryHint,
                        sanitizedDetails = err.sanitizedDetails,
                        primaryActionLabel = if (err.code == AppErrorCode.FILE_PERMISSION_EXPIRED) "Pick Again" else null,
                        onPrimaryAction = { openDocLauncher.launch(arrayOf("text/*", "*/*")) }
                    )
                }

                statusBanner?.let { SemanticBadge(it, SemanticTone.SUCCESS) }

                val current = loadedFile
                if (current == null) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Select a Plain-Text or Markdown File", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Supports .txt, .md, .csv, .json, and .log with encoding & line-ending preservation, before/after diff preview, and concurrent-edit conflict checks.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(onClick = { openDocLauncher.launch(arrayOf("text/*", "*/*")) }) {
                                Text("Open Android File Picker")
                            }
                        }
                    }

                    if (recentFiles.isNotEmpty()) {
                        Text("Recent Authorized Files", style = MaterialTheme.typography.titleMedium)
                        recentFiles.forEach { rf ->
                            Card(
                                onClick = { openFileUri(Uri.parse(rf.uriString)) },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rf.displayName, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            "${rf.sizeBytes} bytes • ${if (rf.isPersistableWrite) "Persisted access" else "Session access"}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(onClick = {
                                        runCatching {
                                            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(Uri.parse(rf.uriString), rf.mimeType)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(viewIntent)
                                        }
                                    }) { Text("Open in Files") }
                                }
                            }
                        }
                    }
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SemanticBadge(current.displayName, SemanticTone.NEUTRAL)
                        SemanticBadge(current.charsetName, SemanticTone.NEUTRAL)
                        SemanticBadge(current.lineEnding.label, SemanticTone.NEUTRAL)
                        SemanticBadge(
                            if (current.isPersistable) "Persisted permission" else "Temporary permission",
                            if (current.isPersistable) SemanticTone.SUCCESS else SemanticTone.CAUTION
                        )
                        if (!current.isWritable) {
                            SemanticBadge("Read-only", SemanticTone.CAUTION)
                        }
                    }

                    OutlinedTextField(
                        value = findQuery,
                        onValueChange = { findQuery = it },
                        label = { Text("Find text in file") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (findQuery.isNotBlank()) {
                        val matchLines = remember(editedText, findQuery) {
                            editedText.lines().mapIndexedNotNull { i, l ->
                                if (l.contains(findQuery, ignoreCase = true)) "L${i + 1}: $l" else null
                            }.take(10)
                        }
                        Text(
                            text = if (matchLines.isEmpty()) "No matches." else matchLines.joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    val hasChanges = editedText != current.content
                    val diffLines = remember(current.content, editedText, showDiffPreview) {
                        if (showDiffPreview) DiffEngine.computeLineDiff(current.content, editedText) else emptyList()
                    }

                    if (showDiffPreview) {
                        Text("Before / After Diff Preview", style = MaterialTheme.typography.titleSmall)
                        if (diffLines.isEmpty()) {
                            Text("No changes to save.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            DiffPreviewBox(lines = diffLines)
                        }
                    } else {
                        OutlinedTextField(
                            value = editedText,
                            onValueChange = { editedText = it; statusBanner = null },
                            label = { Text("File contents") },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                            minLines = 10,
                            maxLines = 22,
                            modifier = Modifier.fillMaxWidth().testTag("files_editor_input")
                        )
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { showDiffPreview = !showDiffPreview }) {
                            Text(if (showDiffPreview) "Edit Text" else "Preview Diff")
                        }
                        Button(
                            enabled = hasChanges && current.isWritable,
                            onClick = {
                                scope.launch {
                                    fileError = null
                                    when (val res = container.localFileManager.saveFileWithConflictCheck(current, editedText)) {
                                        is AppResult.Success -> {
                                            loadedFile = res.value
                                            editedText = res.value.content
                                            showDiffPreview = false
                                            statusBanner = "Saved & verified (${res.value.sizeBytes} bytes)."
                                        }
                                        is AppResult.Failure -> {
                                            if (res.error.code == AppErrorCode.FILE_CONFLICT) {
                                                showConflictDialog = true
                                            } else {
                                                fileError = res.error
                                            }
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.testTag("files_save_button")
                        ) {
                            Icon(Icons.Outlined.Save, contentDescription = null)
                            Text(" Approve & Save")
                        }
                        OutlinedButton(onClick = { saveCopyLauncher.launch("copy_${current.displayName}") }) {
                            Text("Save a Copy")
                        }
                        if (hasChanges) {
                            TextButton(onClick = { editedText = current.content; showDiffPreview = false }) {
                                Text("Cancel Edits")
                            }
                        }
                        TextButton(onClick = { loadedFile = null }) { Text("Close File") }
                    }
                }
            }
        }
    }

    if (showConflictDialog && loadedFile != null) {
        val current = loadedFile!!
        AlertDialog(
            onDismissRequest = { showConflictDialog = false },
            title = { Text("File Changed Outside Agenty") },
            text = {
                Text("\"${current.displayName}\" was modified by another app since you opened it. Choose how to proceed safely without losing data.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showConflictDialog = false
                    openFileUri(current.uri)
                }) { Text("Reload Disk Version") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showConflictDialog = false
                        saveCopyLauncher.launch("conflict_copy_${current.displayName}")
                    }) { Text("Save a Copy") }
                    TextButton(onClick = {
                        showConflictDialog = false
                        scope.launch {
                            when (val res = container.localFileManager.saveFileWithConflictCheck(current, editedText, forceOverwrite = true)) {
                                is AppResult.Success -> {
                                    loadedFile = res.value
                                    editedText = res.value.content
                                    statusBanner = "Overwritten and verified."
                                }
                                is AppResult.Failure -> fileError = res.error
                            }
                        }
                    }) { Text("Overwrite", color = MaterialTheme.colorScheme.error) }
                }
            }
        )
    }
}
