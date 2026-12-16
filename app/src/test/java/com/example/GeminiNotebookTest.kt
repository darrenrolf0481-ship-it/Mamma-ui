package com.example

import com.example.ai.FirebaseGeminiNotebookGateway
import com.example.ai.NotebookSourceInput
import com.example.ai.NotebookStudioMode
import com.example.security.AppSettings
import com.example.security.DiagnosticAction
import com.example.security.EncryptedPreferencesBackend
import com.example.security.EncryptedPreferencesEditor
import com.example.security.EncryptedSettingsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiNotebookTest {

    @Test
    fun parseStudioJsonFormatsSectionsTakeawaysAndSources() {
        val json = """
            {
              "title": "Sleep & Energy Briefing",
              "overview": "Consistent morning light improves daytime focus.",
              "sections": [
                {
                  "heading": "Core Findings",
                  "points": ["20 minutes of daylight resets circadian rhythm [Source: Sleep Notes]"]
                }
              ],
              "takeawaysOrQuestions": ["Shift bedtime 15 minutes earlier"],
              "citedSources": ["Sleep Notes", "Daily Journal"]
            }
        """.trimIndent()

        val result = FirebaseGeminiNotebookGateway.parseStudioJson(json, NotebookStudioMode.BRIEFING)
        assertEquals("Sleep & Energy Briefing", result.title)
        assertTrue(result.formattedMarkdown.contains("## Core Findings"))
        assertTrue(result.formattedMarkdown.contains("## Open Questions & Key Takeaways"))
        assertTrue(result.formattedMarkdown.contains("Sources: Sleep Notes, Daily Journal"))
    }

    @Test
    fun buildQaPromptIncludesNotebookMetadataAndSources() {
        val prompt = FirebaseGeminiNotebookGateway.buildQaPrompt(
            notebookTitle = "Focus Lab",
            notebookDescription = "ADHD sprint notes",
            sources = listOf(
                NotebookSourceInput(
                    id = "s1",
                    title = "Sprint Checklist.md",
                    sourceType = "DOCUMENT",
                    content = "Break tasks into 10-minute blocks.",
                )
            ),
            question = "What is the block length?",
            existingNotes = listOf("Reminder: hydrate before sprint"),
        )

        assertTrue(prompt.contains("Notebook: Focus Lab"))
        assertTrue(prompt.contains("Purpose: ADHD sprint notes"))
        assertTrue(prompt.contains("--- Source 1: Sprint Checklist.md (DOCUMENT) ---"))
        assertTrue(prompt.contains("Break tasks into 10-minute blocks."))
        assertTrue(prompt.contains("Reminder: hydrate before sprint"))
        assertTrue(prompt.contains("What is the block length?"))
    }

    @Test
    fun buildStudioPromptTailorsModeAndTruncatesOversizedSourceAtBudget() {
        val giant = "A".repeat(190_000)
        val prompt = FirebaseGeminiNotebookGateway.buildStudioPrompt(
            notebookTitle = "Large Corpus",
            notebookDescription = "",
            sources = listOf(
                NotebookSourceInput(
                    id = "big",
                    title = "BigFile.txt",
                    sourceType = "DOCUMENT",
                    content = giant,
                )
            ),
            mode = NotebookStudioMode.STUDY_GUIDE,
        )

        assertTrue(prompt.contains("Study Guide"))
        assertTrue(prompt.contains("source truncated at prompt budget"))
        assertTrue(prompt.length < 185_000)
    }

    @Test
    fun encryptedSettingsPersistsGeminiNotebookToolsFlagDefaultOff() {
        val manager = EncryptedSettingsManager(InMemoryBackend())
        assertFalse(manager.current().geminiNotebookToolsEnabled)
        manager.save(AppSettings(geminiNotebookToolsEnabled = true))
        assertTrue(manager.current().geminiNotebookToolsEnabled)
        assertTrue(DiagnosticAction.GEMINI_NOTEBOOK_AI.code.isNotBlank())
    }

    private class InMemoryBackend : EncryptedPreferencesBackend {
        private val store = mutableMapOf<String, Any>()
        override fun getString(key: String, defaultValue: String): String = store[key] as? String ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = store[key] as? Boolean ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int = store[key] as? Int ?: defaultValue
        override fun editAll(block: EncryptedPreferencesEditor.() -> Unit) {
            val puts = mutableMapOf<String, Any>()
            val removals = mutableSetOf<String>()
            object : EncryptedPreferencesEditor {
                override fun putString(key: String, value: String) { puts[key] = value; removals.remove(key) }
                override fun putBoolean(key: String, value: Boolean) { puts[key] = value; removals.remove(key) }
                override fun putInt(key: String, value: Int) { puts[key] = value; removals.remove(key) }
                override fun remove(key: String) { removals.add(key); puts.remove(key) }
            }.block()
            removals.forEach { store.remove(it) }
            store.putAll(puts)
        }
        override fun clearAll() = store.clear()
    }
}
