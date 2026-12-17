package com.example

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.CompanionRepository
import com.example.data.backup.SafBackupManager
import com.example.data.local.AppDatabase
import com.example.data.network.LlmClient
import com.example.data.network.OpenAiToolCall
import com.example.data.network.OpenAiToolCallFunction
import com.example.security.EncryptedPreferencesBackend
import com.example.security.EncryptedPreferencesEditor
import com.example.security.EncryptedSettingsManager
import com.example.sensors.PhoneSensorsManager
import com.example.tools.ToolCallingOrchestrator
import com.example.ui.screens.JournalScreen
import com.example.ui.theme.MamaCompanionTheme
import java.time.LocalDate
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class JournalWorkflowTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val defaults = object : EncryptedPreferencesBackend {
        override fun getString(key: String, defaultValue: String) = defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean) = defaultValue
        override fun getInt(key: String, defaultValue: Int) = defaultValue
        override fun editAll(block: EncryptedPreferencesEditor.() -> Unit) = error("Read only")
        override fun clearAll() = error("Read only")
    }
    private val repository = CompanionRepository(
        db, EncryptedSettingsManager(defaults),
        SafBackupManager(context), PhoneSensorsManager(context),
    )

    @After fun closeDatabase() = db.close()

    @Test fun bridgeCreatesAndAppendsTodayWithoutDuplicating() = runBlocking {
        val tools = ToolCallingOrchestrator(LlmClient(), repository.createToolExecutionEnvironment())
        suspend fun save(title: String, body: String = "Test reflection") = tools.executeToolCall(
            OpenAiToolCall("memory", function = OpenAiToolCallFunction(
                "memory_save", """{"title":"$title","body":"$body","tags":"daily, journal"}""",
            )), repository.settings.value, emptyMap(),
        )
        val date = LocalDate.now().toString()
        assertTrue("Saved local journal entry for $date." in save("First", "Morning reflection"))
        val first = db.journalDao().getAllOnce().single()
        assertEquals("First", first.title)
        assertEquals("Morning reflection", first.body)
        assertEquals(date, first.date)

        assertTrue("Appended to local journal entry for $date." in save("Second", "Evening reflection"))
        val appended = db.journalDao().getAllOnce().single()
        assertEquals("First", appended.title)
        assertEquals("Morning reflection\n\n## Second\nEvening reflection", appended.body)

        assertTrue("already includes" in save("Second", "Evening reflection"))
        assertEquals(appended.body, db.journalDao().getAllOnce().single().body)
        assertEquals(3, db.memoryDao().getAllOnce().size)
    }

    @Test fun todaySavesAndReopensTheSameReflection() {
        val today = LocalDate.now().toString()
        val title = "An afternoon walk"
        val reflection = "The path was quiet today."
        compose.setContent {
            val scope = rememberCoroutineScope()
            val entries = repository.journalEntries.collectAsState(emptyList())
            MamaCompanionTheme {
                JournalScreen(
                    entries = entries.value,
                    onSaveEntry = { original, date, heading, body, done ->
                        scope.launch {
                            repository.saveJournalEntry(original, date, heading, body)
                            done(null)
                        }
                    },
                    onDeleteEntry = {},
                )
            }
        }
        compose.onNodeWithText("Today").performClick()
        compose.onNodeWithTag("journal_date_input").assertTextContains(today)
        compose.onNodeWithTag("journal_save_button").assertIsNotEnabled()
        compose.onNodeWithTag("journal_title_input").performTextReplacement(title)
        compose.onNodeWithTag("journal_body_input").performTextReplacement(reflection)
        compose.onNodeWithText("5 words").assertExists()
        compose.onNodeWithTag("journal_save_button").assertIsEnabled().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("journal_date_chip_$today"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val saved = runBlocking { db.journalDao().getAllOnce().single() }
        assertEquals(today, saved.date)
        assertEquals(reflection, saved.body)
        compose.onNodeWithText(title).assertExists()
        compose.onNodeWithText("Today").performClick()
        compose.onNodeWithTag("journal_title_input").assertTextContains(title)
        compose.onNodeWithTag("journal_body_input").assertTextContains(reflection)
    }
}
