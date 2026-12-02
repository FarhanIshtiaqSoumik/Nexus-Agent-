package com.example.ui.screens.tasks

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppContainer
import com.example.core.error.AppErrorCode
import com.example.data.local.db.EmailClassification
import com.example.data.local.db.MissedRunPolicy
import com.example.data.local.db.ScheduledTaskEntity
import com.example.data.local.db.ScheduledTaskStatus
import com.example.data.local.db.TaskRecurrence
import com.example.data.local.db.TaskRunOutcome
import com.example.data.local.prefs.UserPreferences
import com.example.ui.components.ActionableErrorCard
import com.example.ui.components.SemanticBadge
import com.example.ui.components.SemanticTone
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TasksScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenTaskHistory: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tasks by container.database.scheduledTaskDao().observeTasks()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val prefs by container.preferencesRepository.preferences
        .collectAsStateWithLifecycle(initialValue = UserPreferences())

    var showCreateDialog by remember { mutableStateOf(false) }
    var runningTaskId by remember { mutableStateOf<String?>(null) }
    var notificationStatusHint by remember { mutableStateOf<String?>(null) }
    var pendingSaveTask by remember { mutableStateOf<ScheduledTaskEntity?>(null) }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationStatusHint = if (granted) {
            "Task notifications enabled."
        } else {
            "Notification permission denied. Tasks still run and log results in Task History."
        }
        pendingSaveTask?.let { task ->
            pendingSaveTask = null
            scope.launch { container.taskScheduler.scheduleOrUpdate(task) }
        }
    }

    fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Scheduled Tasks") }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreateDialog = true },
                modifier = Modifier.testTag("tasks_add_fab")
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Create scheduled task")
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
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Android Background Reliability Disclosure", style = MaterialTheme.typography.titleSmall)
                        }
                        Text(
                            "Android runs WorkManager tasks best-effort when network is connected. Execution timing can shift due to Doze or battery optimization, and tasks cannot run while the device is powered off or force-stopped.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!hasNotificationPermission() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            OutlinedButton(
                                onClick = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                            ) {
                                Icon(Icons.Outlined.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(" Enable task notifications")
                            }
                        }
                        notificationStatusHint?.let {
                            SemanticBadge(it, SemanticTone.NEUTRAL)
                        }
                    }
                }
            }

            if (tasks.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("No scheduled tasks yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Create a bounded Daily Gmail Review & Drafting workflow. It reads recent inbox messages, skips OTP/promo/automated emails, and only creates drafts — never sending automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(onClick = { showCreateDialog = true }) {
                                Text("Create Daily Gmail Review")
                            }
                        }
                    }
                }
            } else {
                items(tasks, key = { it.id }) { task ->
                    val statusEnum = runCatching { ScheduledTaskStatus.valueOf(task.status) }
                        .getOrDefault(ScheduledTaskStatus.UPCOMING)
                    val tone = when (statusEnum) {
                        ScheduledTaskStatus.UPCOMING, ScheduledTaskStatus.COMPLETED -> SemanticTone.SUCCESS
                        ScheduledTaskStatus.PAUSED -> SemanticTone.NEUTRAL
                        ScheduledTaskStatus.MISSED, ScheduledTaskStatus.UNCERTAIN -> SemanticTone.CAUTION
                        ScheduledTaskStatus.FAILED -> SemanticTone.ERROR
                    }
                    val df = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
                    val timeLabel = "%02d:%02d".format(task.scheduleHour, task.scheduleMinute)
                    val isBusy = runningTaskId == task.id

                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(task.title, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = "${task.recurrence} at $timeLabel (${task.timezoneId}) • Max ${task.maxItemsPerRun} items",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                SemanticBadge(statusEnum.name, tone)
                            }

                            Text(task.description, style = MaterialTheme.typography.bodySmall)

                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                SemanticBadge(
                                    if (task.autoDraftApproved) "Auto-draft approved (never sends)" else "Classify only",
                                    if (task.autoDraftApproved) SemanticTone.SUCCESS else SemanticTone.NEUTRAL
                                )
                                SemanticBadge("Missed policy: ${task.missedRunPolicy}", SemanticTone.NEUTRAL)
                            }

                            task.nextRunAt?.let { nextMs ->
                                Text(
                                    text = "Next scheduled window: ${df.format(Date(nextMs))}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            task.lastResultSummary?.let { summary ->
                                val runTime = task.lastRunAt?.let { " (${df.format(Date(it))})" }.orEmpty()
                                Text(
                                    text = "Last result$runTime: $summary",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (!task.lastErrorCode.isNullOrBlank() && statusEnum == ScheduledTaskStatus.FAILED) {
                                val codeEnum = runCatching { AppErrorCode.valueOf(task.lastErrorCode) }.getOrNull()
                                ActionableErrorCard(
                                    errorCode = task.lastErrorCode,
                                    message = codeEnum?.defaultMessage ?: "Task failed",
                                    recoveryHint = codeEnum?.recoveryHint,
                                    sanitizedDetails = task.lastResultSummary
                                )
                            }

                            if (statusEnum == ScheduledTaskStatus.MISSED) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = !isBusy,
                                        onClick = {
                                            scope.launch {
                                                runningTaskId = task.id
                                                container.gmailReviewRunner.execute(task, System.currentTimeMillis())
                                                val rec = runCatching { TaskRecurrence.valueOf(task.recurrence) }.getOrDefault(TaskRecurrence.DAILY)
                                                val nextAt = if (rec == TaskRecurrence.ONCE) null else {
                                                    container.taskScheduler.computeNextRunEpochMs(task.scheduleHour, task.scheduleMinute, task.timezoneId, rec)
                                                }
                                                val refreshed = container.database.scheduledTaskDao().getTask(task.id)
                                                if (refreshed != null) {
                                                    container.taskScheduler.scheduleOrUpdate(
                                                        refreshed.copy(
                                                            status = if (nextAt == null) ScheduledTaskStatus.COMPLETED.name else ScheduledTaskStatus.UPCOMING.name,
                                                            nextRunAt = nextAt
                                                        )
                                                    )
                                                }
                                                runningTaskId = null
                                            }
                                        }
                                    ) { Text("Run missed window once") }
                                    OutlinedButton(onClick = {
                                        scope.launch {
                                            val rec = runCatching { TaskRecurrence.valueOf(task.recurrence) }.getOrDefault(TaskRecurrence.DAILY)
                                            val nextAt = if (rec == TaskRecurrence.ONCE) null else {
                                                container.taskScheduler.computeNextRunEpochMs(task.scheduleHour, task.scheduleMinute, task.timezoneId, rec)
                                            }
                                            container.taskScheduler.scheduleOrUpdate(
                                                task.copy(
                                                    status = if (nextAt == null) ScheduledTaskStatus.COMPLETED.name else ScheduledTaskStatus.UPCOMING.name,
                                                    nextRunAt = nextAt,
                                                    lastResultSummary = "Missed run skipped by user.",
                                                    lastErrorCode = null
                                                )
                                            )
                                        }
                                    }) { Text("Skip missed run") }
                                }
                            }

                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    enabled = !isBusy,
                                    onClick = {
                                        scope.launch {
                                            runningTaskId = task.id
                                            container.gmailReviewRunner.execute(task, System.currentTimeMillis())
                                            runningTaskId = null
                                        }
                                    },
                                    modifier = Modifier.testTag("task_run_now_${task.id}")
                                ) {
                                    if (isBusy) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text(" Run Now")
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        val isPaused = statusEnum == ScheduledTaskStatus.PAUSED
                                        val rec = runCatching { TaskRecurrence.valueOf(task.recurrence) }.getOrDefault(TaskRecurrence.DAILY)
                                        scope.launch {
                                            val updated = if (isPaused) {
                                                task.copy(
                                                    status = ScheduledTaskStatus.UPCOMING.name,
                                                    nextRunAt = container.taskScheduler.computeNextRunEpochMs(
                                                        task.scheduleHour, task.scheduleMinute, task.timezoneId, rec
                                                    )
                                                )
                                            } else {
                                                task.copy(status = ScheduledTaskStatus.PAUSED.name)
                                            }
                                            container.taskScheduler.scheduleOrUpdate(updated)
                                        }
                                    }
                                ) {
                                    Icon(
                                        if (statusEnum == ScheduledTaskStatus.PAUSED) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(if (statusEnum == ScheduledTaskStatus.PAUSED) " Resume" else " Pause")
                                }
                                OutlinedButton(onClick = { onOpenTaskHistory(task.id) }) {
                                    Icon(Icons.Outlined.History, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" History")
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            container.taskScheduler.cancelWork(task.id)
                                            container.database.scheduledTaskDao().deleteById(task.id)
                                        }
                                    }
                                ) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete task")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var title by remember { mutableStateOf("Daily Gmail Review & Drafts") }
        var hourInput by remember { mutableStateOf("8") }
        var minuteInput by remember { mutableStateOf("30") }
        var maxItemsInput by remember { mutableStateOf("10") }
        var recurrence by remember { mutableStateOf(TaskRecurrence.DAILY) }
        var missedPolicy by remember { mutableStateOf(prefs.defaultMissedRunPolicy) }
        var autoDraftApproved by remember { mutableStateOf(true) }

        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Authorize Scheduled Task") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Bounded workflow: reads up to N recent inbox messages, skips OTP/promo/automated senders, and saves Gmail drafts only. Never sends email.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Task title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = hourInput,
                            onValueChange = { hourInput = it.filter(Char::isDigit).take(2) },
                            label = { Text("Hour (0-23)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = minuteInput,
                            onValueChange = { minuteInput = it.filter(Char::isDigit).take(2) },
                            label = { Text("Min (0-59)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = maxItemsInput,
                            onValueChange = { maxItemsInput = it.filter(Char::isDigit).take(2) },
                            label = { Text("Max N") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text("Recurrence", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TaskRecurrence.entries.forEach { rec ->
                            FilterChip(selected = recurrence == rec, onClick = { recurrence = rec }, label = { Text(rec.name) })
                        }
                    }
                    Text("If scheduled window is missed", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MissedRunPolicy.entries.forEach { p ->
                            FilterChip(selected = missedPolicy == p, onClick = { missedPolicy = p }, label = { Text(p.name) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Create reply drafts automatically", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Switch(checked = autoDraftApproved, onCheckedChange = { autoDraftApproved = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = title.isNotBlank(),
                    onClick = {
                        val h = (hourInput.toIntOrNull() ?: 8).coerceIn(0, 23)
                        val m = (minuteInput.toIntOrNull() ?: 30).coerceIn(0, 59)
                        val maxN = (maxItemsInput.toIntOrNull() ?: 10).coerceIn(1, 20)
                        val tz = TimeZone.getDefault().id
                        val now = System.currentTimeMillis()
                        val nextAt = container.taskScheduler.computeNextRunEpochMs(h, m, tz, recurrence, now)
                        val entity = ScheduledTaskEntity(
                            id = UUID.randomUUID().toString(),
                            title = title.trim(),
                            description = "Bounded Gmail inbox review (up to $maxN items). Creates reply drafts for client emails; never sends automatically.",
                            connectorId = "gmail",
                            accountEmail = container.googleOAuthManager.getConnectedEmail(),
                            authorizedActionsJson = """["gmail_read_recent","gmail_create_draft"]""",
                            scheduleHour = h,
                            scheduleMinute = m,
                            timezoneId = tz,
                            recurrence = recurrence.name,
                            maxItemsPerRun = maxN,
                            autoDraftApproved = autoDraftApproved,
                            missedRunPolicy = missedPolicy.name,
                            status = ScheduledTaskStatus.UPCOMING.name,
                            nextRunAt = nextAt,
                            createdAt = now,
                            updatedAt = now
                        )
                        showCreateDialog = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
                            pendingSaveTask = entity
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            scope.launch { container.taskScheduler.scheduleOrUpdate(entity) }
                        }
                    },
                    modifier = Modifier.testTag("tasks_save_dialog_button")
                ) { Text("Authorize & Schedule") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaskHistoryScreen(
    container: AppContainer,
    taskId: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val runs by container.database.scheduledTaskDao().observeRuns(taskId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val mappings by container.database.scheduledTaskDao().observeEmailMappings(taskId)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val df = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Task Run History") }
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
                Text(
                    "Drafts stay in Gmail until you send them. You can review or override classifications below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                )
            }

            item {
                Text("Runs (${runs.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth())
            }

            if (runs.isEmpty()) {
                item {
                    Text("No runs recorded yet.", style = MaterialTheme.typography.bodySmall)
                }
            } else {
                items(runs, key = { it.id }) { r ->
                    val outcome = runCatching { TaskRunOutcome.valueOf(r.outcome) }.getOrDefault(TaskRunOutcome.FAILED)
                    val tone = when (outcome) {
                        TaskRunOutcome.SUCCESS -> SemanticTone.SUCCESS
                        TaskRunOutcome.SKIPPED, TaskRunOutcome.MISSED, TaskRunOutcome.UNCERTAIN -> SemanticTone.CAUTION
                        TaskRunOutcome.FAILED, TaskRunOutcome.BLOCKED_OFFLINE, TaskRunOutcome.BLOCKED_PERMISSION -> SemanticTone.ERROR
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(df.format(Date(r.startedAt)), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                                SemanticBadge(outcome.name, tone)
                            }
                            Text(r.summary, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Inspected: ${r.inspectedCount} • Drafted: ${r.draftedCount} • Skipped: ${r.skippedCount} • Uncertain: ${r.uncertainCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (mappings.isNotEmpty()) {
                item {
                    Text("Reviewed Emails (${mappings.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth())
                }
                items(mappings, key = { it.id }) { m ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(m.subjectRedacted, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                SemanticBadge(m.classification, SemanticTone.NEUTRAL)
                            }
                            Text("From: ${m.senderLabel}", style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = buildString {
                                    append("Status: ${m.status}")
                                    m.draftId?.let { append(" • Draft ID: $it") }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        container.database.scheduledTaskDao().upsertEmailMapping(
                                            m.copy(
                                                classification = EmailClassification.PROMO_SKIPPED.name,
                                                status = "USER_OVERRIDDEN",
                                                updatedAt = System.currentTimeMillis()
                                            )
                                        )
                                    }
                                }) { Text("Always Skip") }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        container.database.scheduledTaskDao().upsertEmailMapping(
                                            m.copy(
                                                classification = EmailClassification.CLIENT_REPLY.name,
                                                status = "USER_OVERRIDDEN",
                                                updatedAt = System.currentTimeMillis()
                                            )
                                        )
                                    }
                                }) { Text("Mark Client Reply") }
                            }
                        }
                    }
                }
            }
        }
    }
}
