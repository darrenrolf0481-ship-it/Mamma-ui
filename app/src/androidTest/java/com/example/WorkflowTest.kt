package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.example.data.local.MemoryEntity
import com.example.security.AppSettings
import com.example.ui.SensorRuntimeState
import com.example.ui.VaultCounts
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.MemoryVaultScreen
import com.example.ui.theme.MamaCompanionTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorkflowTest {
    @get:Rule val compose = createComposeRule()

    @Test fun restoredMemoryEditSavesToOriginalId() {
        val restore = StateRestorationTester(compose)
        val note = MemoryEntity("existing", "Title", "Body", "", false, 1, 2)
        var savedId: String? = null
        restore.setContent {
            MamaCompanionTheme {
                MemoryVaultScreen(
                    memories = listOf(note), counts = VaultCounts(totalMemories = 1),
                    isTransferringSaf = false, lastSafSummary = null,
                    onSaveMemory = { existing, _, _, _, _ -> savedId = existing?.id },
                    onTogglePin = {}, onDeleteMemory = {}, onRequestExportFolder = {}, onRequestImportFile = {},
                )
            }
        }
        compose.onNodeWithContentDescription("Memory actions").performClick()
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithTag("memory_title_input").performTextReplacement("Updated")
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("memory_title_input").assertTextContains("Updated")
        compose.onNodeWithTag("memory_save_button").performClick()
        compose.runOnIdle { assertEquals(note.id, savedId) }
    }

    @Test fun missingKeyRoutesToSetupAndPreservesPrompt() {
        var setup = false
        compose.setContent {
            var draft by remember { mutableStateOf("Keep this") }
            MamaCompanionTheme {
                ChatScreen(
                    messages = emptyList(), settings = AppSettings(),
                    sensorState = SensorRuntimeState(), isSending = false, draft = draft,
                    onPromptDraftChanged = { draft = it }, onLoadEarlier = {}, canLoadEarlier = false,
                    onDiscardLocation = {}, onSend = { error("Sent without setup") }, onClearChat = {},
                    onOpenSettings = { setup = true }, onTriggerStatus = {}, onTriggerCoarseLocation = {},
                    onTriggerSpeak = {}, onTriggerCamera = { _, _ -> }, onDiscardCameraSnapshot = {},
                    onUpdateAvatar = {},
                )
            }
        }
        compose.onNodeWithTag("chat_send_button").performClick()
        compose.onNodeWithTag("chat_message_input").assertTextContains("Keep this")
        compose.runOnIdle { assertTrue(setup) }
    }
}
