package com.example.domain.scheduler

import android.Manifest
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.CairnApp
import com.example.R
import com.example.core.error.AppErrorCode
import com.example.data.local.db.MissedRunPolicy
import com.example.data.local.db.ScheduledTaskDao
import com.example.data.local.db.ScheduledTaskEntity
import com.example.data.local.db.ScheduledTaskStatus
import com.example.data.local.db.TaskRecurrence
import com.example.data.local.db.TaskRunEntity
import com.example.data.local.db.TaskRunOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit

class TaskScheduler(
    private val context: Context,
    private val taskDao: ScheduledTaskDao,
) {
    fun computeNextRunEpochMs(
        hour: Int,
        minute: Int,
        timezoneId: String,
        recurrence: TaskRecurrence,
        fromEpochMs: Long = System.currentTimeMillis(),
    ): Long {
        val zone = runCatching { ZoneId.of(timezoneId) }.getOrDefault(ZoneId.systemDefault())
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(fromEpochMs), zone)
        var candidate = now.withHour(hour.coerceIn(0, 23)).withMinute(minute.coerceIn(0, 59)).withSecond(0).withNano(0)
        if (!candidate.isAfter(now)) {
            candidate = when (recurrence) {
                TaskRecurrence.WEEKLY -> candidate.plusWeeks(1)
                else -> candidate.plusDays(1)
            }
        }
        if (recurrence == TaskRecurrence.WEEKDAYS) {
            while (candidate.dayOfWeek == DayOfWeek.SATURDAY || candidate.dayOfWeek == DayOfWeek.SUNDAY) {
                candidate = candidate.plusDays(1)
            }
        }
        return candidate.toInstant().toEpochMilli()
    }

    suspend fun scheduleOrUpdate(task: ScheduledTaskEntity) {
        if (task.status == ScheduledTaskStatus.PAUSED.name || task.status == ScheduledTaskStatus.COMPLETED.name) {
            cancelWork(task.id)
            taskDao.upsert(task)
            return
        }
        val nextMs = task.nextRunAt ?: computeNextRunEpochMs(
            task.scheduleHour,
            task.scheduleMinute,
            task.timezoneId,
            runCatching { TaskRecurrence.valueOf(task.recurrence) }.getOrDefault(TaskRecurrence.DAILY)
        )
        val updated = task.copy(nextRunAt = nextMs, updatedAt = System.currentTimeMillis())
        taskDao.upsert(updated)
        enqueueNextWork(updated)
    }

    fun enqueueNextWork(task: ScheduledTaskEntity) {
        val nextAt = task.nextRunAt ?: return
        val delayMs = (nextAt - System.currentTimeMillis()).coerceAtLeast(0L)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val req = OneTimeWorkRequestBuilder<ScheduledTaskWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .setInputData(workDataOf(ScheduledTaskWorker.KEY_TASK_ID to task.id))
            .addTag("cairn_task_${task.id}")
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "cairn_task_unique_${task.id}",
            ExistingWorkPolicy.REPLACE,
            req
        )
    }

    fun cancelWork(taskId: String) {
        WorkManager.getInstance(context).cancelUniqueWork("cairn_task_unique_$taskId")
    }

    suspend fun reconcileOnStartupOrBoot() {
        val tasks = taskDao.getAllTasks()
        val now = System.currentTimeMillis()
        for (task in tasks) {
            if (task.status == ScheduledTaskStatus.PAUSED.name || task.status == ScheduledTaskStatus.COMPLETED.name) {
                continue
            }
            val scheduledFor = task.nextRunAt ?: continue
            val missedThresholdMs = 15 * 60 * 1000L
            if (now - scheduledFor > missedThresholdMs) {
                val policy = runCatching { MissedRunPolicy.valueOf(task.missedRunPolicy) }.getOrDefault(MissedRunPolicy.ASK)
                when (policy) {
                    MissedRunPolicy.SKIP -> {
                        val rec = runCatching { TaskRecurrence.valueOf(task.recurrence) }.getOrDefault(TaskRecurrence.DAILY)
                        val next = if (rec == TaskRecurrence.ONCE) null else computeNextRunEpochMs(task.scheduleHour, task.scheduleMinute, task.timezoneId, rec, now)
                        taskDao.insertRun(
                            TaskRunEntity(
                                id = UUID.randomUUID().toString(),
                                taskId = task.id,
                                scheduledFor = scheduledFor,
                                startedAt = now,
                                finishedAt = now,
                                outcome = TaskRunOutcome.SKIPPED.name,
                                summary = "Missed scheduled window while offline/inactive; skipped per policy.",
                                errorCode = AppErrorCode.TASK_MISSED.name
                            )
                        )
                        val updated = task.copy(
                            status = if (next == null) ScheduledTaskStatus.COMPLETED.name else ScheduledTaskStatus.UPCOMING.name,
                            nextRunAt = next,
                            lastResultSummary = "Skipped missed run per policy.",
                            updatedAt = now
                        )
                        taskDao.upsert(updated)
                        if (next != null) enqueueNextWork(updated)
                    }
                    MissedRunPolicy.ASK -> {
                        taskDao.upsert(
                            task.copy(
                                status = ScheduledTaskStatus.MISSED.name,
                                lastErrorCode = AppErrorCode.TASK_MISSED.name,
                                lastResultSummary = "Missed scheduled run; awaiting your choice to run now or skip.",
                                updatedAt = now
                            )
                        )
                    }
                    MissedRunPolicy.RUN_WHEN_AVAILABLE -> {
                        // Enqueue immediately (single run, no backlog duplication)
                        enqueueNextWork(task.copy(nextRunAt = now))
                    }
                }
            } else {
                enqueueNextWork(task)
            }
        }
    }
}

class ScheduledTaskWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()
        val container = (applicationContext as CairnApp).container
        val task = container.database.scheduledTaskDao().getTask(taskId) ?: return Result.success()
        if (task.status == ScheduledTaskStatus.PAUSED.name) return Result.success()

        val scheduledFor = task.nextRunAt ?: System.currentTimeMillis()
        val run = when (task.connectorId) {
            "gmail" -> container.gmailReviewRunner.execute(task, scheduledFor)
            else -> {
                val now = System.currentTimeMillis()
                val r = TaskRunEntity(
                    id = UUID.randomUUID().toString(),
                    taskId = task.id,
                    scheduledFor = scheduledFor,
                    startedAt = now,
                    finishedAt = now,
                    outcome = TaskRunOutcome.FAILED.name,
                    summary = "Unsupported scheduled connector: ${task.connectorId}",
                    errorCode = AppErrorCode.TASK_FAILED.name
                )
                container.database.scheduledTaskDao().insertRun(r)
                r
            }
        }

        // Schedule next occurrence if recurring and not paused/completed
        val rec = runCatching { TaskRecurrence.valueOf(task.recurrence) }.getOrDefault(TaskRecurrence.DAILY)
        val refreshed = container.database.scheduledTaskDao().getTask(task.id)
        if (refreshed != null) {
            if (rec == TaskRecurrence.ONCE) {
                container.database.scheduledTaskDao().upsert(
                    refreshed.copy(status = ScheduledTaskStatus.COMPLETED.name, nextRunAt = null)
                )
            } else {
                val nextAt = container.taskScheduler.computeNextRunEpochMs(
                    refreshed.scheduleHour,
                    refreshed.scheduleMinute,
                    refreshed.timezoneId,
                    rec
                )
                val updated = refreshed.copy(nextRunAt = nextAt)
                container.database.scheduledTaskDao().upsert(updated)
                container.taskScheduler.enqueueNextWork(updated)
            }
        }

        postNotificationIfPermitted(task.title, run.summary)
        return Result.success()
    }

    private fun postNotificationIfPermitted(title: String, summary: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val notif = NotificationCompat.Builder(applicationContext, CairnApp.CHANNEL_TASKS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setAutoCancel(true)
            .build()
        manager.notify(title.hashCode(), notif)
    }

    companion object {
        const val KEY_TASK_ID = "task_id"
    }
}

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val app = context.applicationContext as? CairnApp ?: return@launch
                    app.container.taskScheduler.reconcileOnStartupOrBoot()
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
