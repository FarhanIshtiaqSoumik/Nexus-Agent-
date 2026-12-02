package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.local.db.CairnDatabase
import com.example.data.local.db.ConversationEntity
import com.example.data.local.db.MessageEntity
import com.example.data.local.db.MessageRole
import com.example.data.local.db.MessageStatus
import com.example.data.local.db.MissedRunPolicy
import com.example.data.local.db.ScheduledTaskEntity
import com.example.data.local.db.ScheduledTaskStatus
import com.example.data.local.db.TaskRecurrence
import com.example.domain.scheduler.TaskScheduler
import com.example.ui.screens.onboarding.OnboardingScreen
import com.example.ui.theme.CairnTheme
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: CairnDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, CairnDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val wmConfig = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.DEBUG)
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, wmConfig)
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun `app name string is Cairn`() {
        assertEquals("Cairn", context.getString(R.string.app_name))
    }

    @Test
    fun `room conversation delete cascades to messages`() = runTest {
        val now = System.currentTimeMillis()
        db.conversationDao().upsert(
            ConversationEntity(
                id = "c1",
                title = "Cascade test",
                createdAt = now,
                updatedAt = now
            )
        )
        db.messageDao().upsert(
            MessageEntity(
                id = "m1",
                conversationId = "c1",
                role = MessageRole.USER.name,
                content = "Hello Cairn",
                status = MessageStatus.COMPLETED.name,
                createdAt = now
            )
        )
        assertEquals(1, db.messageDao().getMessages("c1").size)
        db.conversationDao().deleteById("c1")
        assertEquals(0, db.messageDao().getMessages("c1").size)
    }

    @Test
    fun `task scheduler enqueues unique WorkManager job`() = runTest {
        val scheduler = TaskScheduler(context, db.scheduledTaskDao())
        val now = System.currentTimeMillis()
        val task = ScheduledTaskEntity(
            id = "task-1",
            title = "Daily Gmail Review",
            description = "Bounded inbox draft helper",
            connectorId = "gmail",
            authorizedActionsJson = """["gmail_read_recent","gmail_create_draft"]""",
            scheduleHour = 9,
            scheduleMinute = 0,
            timezoneId = "UTC",
            recurrence = TaskRecurrence.DAILY.name,
            missedRunPolicy = MissedRunPolicy.ASK.name,
            status = ScheduledTaskStatus.UPCOMING.name,
            nextRunAt = now + 60_000L,
            createdAt = now,
            updatedAt = now
        )
        scheduler.scheduleOrUpdate(task)

        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork("cairn_task_unique_task-1")
            .get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos.first().state)
    }

    @Test
    fun `onboarding renders honest disclosures and advances to provider step`() {
        val container = AppContainer(context)
        var finished = false
        composeRule.setContent {
            CairnTheme {
                OnboardingScreen(
                    container = container,
                    onFinish = { finished = true }
                )
            }
        }

        composeRule.onNodeWithText("Welcome to Cairn").assertIsDisplayed()
        composeRule.onNodeWithText("Stored on your phone").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Provider keys ≠ Google account access").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_next_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Connect an AI Provider").assertIsDisplayed()
        assertTrue(!finished)
    }
}
