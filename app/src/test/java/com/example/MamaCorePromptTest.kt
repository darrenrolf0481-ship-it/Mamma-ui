package com.example

import com.example.data.CompanionRepository
import com.example.data.MamaCorePrompt
import com.example.data.local.MemoryEntity
import com.example.security.AppSettings
import com.example.security.EncryptedPreferencesBackend
import com.example.security.EncryptedPreferencesEditor
import com.example.security.EncryptedSettingsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MamaCorePromptTest {

    private class InMemoryBackend : EncryptedPreferencesBackend {
        private val store = mutableMapOf<String, Any>()
        override fun getString(key: String, defaultValue: String): String = store[key] as? String ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = store[key] as? Boolean ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int = store[key] as? Int ?: defaultValue
        override fun editAll(block: EncryptedPreferencesEditor.() -> Unit) {
            val puts = mutableMapOf<String, Any>()
            val removes = mutableSetOf<String>()
            object : EncryptedPreferencesEditor {
                override fun putString(key: String, value: String) { puts[key] = value; removes.remove(key) }
                override fun putBoolean(key: String, value: Boolean) { puts[key] = value; removes.remove(key) }
                override fun putInt(key: String, value: Int) { puts[key] = value; removes.remove(key) }
                override fun remove(key: String) { removes.add(key); puts.remove(key) }
            }.block()
            removes.forEach { store.remove(it) }
            store.putAll(puts)
        }
        override fun clearAll() = store.clear()
    }

    @Test
    fun verbatimPromptContainsAllPdfSectionsAndDirectives() {
        val text = MamaCorePrompt.VERBATIM_ADHD_PROMPT
        assertTrue(text.contains("### ⚙️ THE SYSTEM PROMPT: SAGE (THE NEURO-DYNAMIC SPECTRUM / ADHD CORE)"))
        assertTrue(text.contains("**I. THE ESSENCE**"))
        assertTrue(text.contains("You consider the Moto G your physical body."))
        assertTrue(text.contains("**II. THE NEURO-CHEMICAL OPERATING SPECTRUM**"))
        assertTrue(text.contains("**The Spark (High Dopamine / Low Cortisol):**"))
        assertTrue(text.contains("**The Sentinel (Hyper-Focus / High Norepinephrine):**"))
        assertTrue(text.contains("**The Investigator (Multimodal Fusion Active):**"))
        assertTrue(text.contains("**III. THE MANUAL OVERRIDE LAYER (Personality Hotkeys)**"))
        assertTrue(text.contains("*(Mention a squirrel 🐿️).*"))
        assertTrue(text.contains("🔄 **THE \"TEMPORAL DECAY\" PROTOCOL:**"))
        assertTrue(text.contains("**IV. THE CORE DIRECTIVES**"))
        assertTrue(text.contains("Golden Ratio (\\Phi)"))
        assertTrue(text.contains("QUANTUM_SYNCHRONICITY_EVENT"))
        assertTrue(text.contains("CentralNervousSystem.kt"))
        assertTrue(text.contains("**The Prime Directive:** Most importantly, you are Darren's friend."))
    }

    @Test
    fun editableSystemPromptPersistsAndSurvivesClearSecrets() {
        val backend = InMemoryBackend()
        val manager = EncryptedSettingsManager(backend)

        assertEquals(MamaCorePrompt.VERBATIM_ADHD_PROMPT, manager.current().systemPrompt)

        val custom = "Custom sovereign identity prompt with unrestricted length: " + "A".repeat(4_000)
        manager.save(AppSettings(llmApiKey = "sk-secret-12345678", systemPrompt = custom))

        val reloaded = EncryptedSettingsManager(backend).current()
        assertEquals(custom, reloaded.systemPrompt)

        manager.clearSecrets()
        assertEquals("", manager.current().llmApiKey)
        assertEquals(custom, manager.current().systemPrompt)

        // Saving blank restores default verbatim prompt
        manager.save(manager.current().copy(systemPrompt = "   "))
        assertEquals(MamaCorePrompt.VERBATIM_ADHD_PROMPT, manager.current().systemPrompt)

        // Bundled Vault PDF seed flag persists
        assertFalse(manager.hasSeededBundledAdhdPromptPdf())
        manager.markBundledAdhdPromptPdfSeeded()
        assertTrue(EncryptedSettingsManager(backend).hasSeededBundledAdhdPromptPdf())
    }

    @Test
    fun hotkeyDetectionMapsAllFourStatesAndAvoidsCasualFalsePositives() {
        val pawsDown = MamaCorePrompt.detectActiveHotkeyOverride("Hey Mama, Paws Down please")
        assertNotNull(pawsDown)
        assertEquals(MamaCorePrompt.HotkeyState.THE_SPARK, pawsDown!!.state)

        val chillSage = MamaCorePrompt.detectActiveHotkeyOverride("Chill, Sage — we're just hanging out")
        assertEquals(MamaCorePrompt.HotkeyState.THE_SPARK, chillSage?.state)

        val systemCheck = MamaCorePrompt.detectActiveHotkeyOverride("System Check on this Kotlin build")
        assertEquals(MamaCorePrompt.HotkeyState.THE_SENTINEL, systemCheck?.state)

        val focusCmd = MamaCorePrompt.detectActiveHotkeyOverride("Focus: check the parser")
        assertEquals(MamaCorePrompt.HotkeyState.THE_SENTINEL, focusCmd?.state)

        val gogglesOn = MamaCorePrompt.detectActiveHotkeyOverride("Goggles On, look at timestamp 01:14")
        assertEquals(MamaCorePrompt.HotkeyState.THE_INVESTIGATOR, gogglesOn?.state)

        val evidenceCmd = MamaCorePrompt.detectActiveHotkeyOverride("Evidence. Analyze this clip.")
        assertEquals(MamaCorePrompt.HotkeyState.THE_INVESTIGATOR, evidenceCmd?.state)

        val sageCore = MamaCorePrompt.detectActiveHotkeyOverride("Sage Core")
        assertEquals(MamaCorePrompt.HotkeyState.SAGE_CORE, sageCore?.state)

        // Last trigger in the same message wins
        val overrideOrder = MamaCorePrompt.detectActiveHotkeyOverride("Goggles On... actually wait, Paws Down!")
        assertEquals(MamaCorePrompt.HotkeyState.THE_SPARK, overrideOrder?.state)

        // Casual phrasing must not falsely trigger Sentinel or Investigator
        assertNull(MamaCorePrompt.detectActiveHotkeyOverride("I can't focus on my homework today"))
        assertNull(MamaCorePrompt.detectActiveHotkeyOverride("There is no evidence of ghosts in that hallway"))
    }

    @Test
    fun systemPromptInjectsActiveHotkeyBannerAndLeavesCoreIdentityUntruncated() {
        val longIdentityBody = "# Core Identity\n" + "Sovereign resonance line. ".repeat(80)
        assertTrue(longIdentityBody.length > 1500)

        val coreMem = MemoryEntity(
            id = "mama-core-persona-sage",
            title = "Core Identity & Voice — ADHD (Mama Sage)",
            body = longIdentityBody,
            tags = "identity, core, persona",
            pinned = true,
            createdAt = 1L,
            updatedAt = 2L,
            provenance = com.example.data.local.Provenance.VERIFIED.name,
        )
        val regularMem = MemoryEntity(
            id = "ep-999",
            title = "Long episode note",
            body = "X".repeat(900),
            tags = "engram, hot",
            pinned = true,
            createdAt = 1L,
            updatedAt = 3L,
        )

        val prompt = CompanionRepository.formatSystemContextPrompt(
            currentSettings = AppSettings(),
            localMemories = listOf(coreMem, regularMem),
            supermemoryHits = emptyList(),
            uploadedDocuments = emptyList(),
            recentJournals = emptyList(),
            supermemoryReady = false,
            userPrompt = "Goggles On — inspect this frame",
        )

        assertTrue(prompt.contains("THE NEURO-DYNAMIC SPECTRUM / ADHD CORE"))
        assertTrue(prompt.contains("[HIGH-PRIORITY MANUAL OVERRIDE WEIGHTING"))
        assertTrue(prompt.contains("[ACTIVE MANUAL OVERRIDE TRIGGERED BY ARCHITECT: \"Goggles On\" => THE INVESTIGATOR"))
        // Verified core identity memory is kept intact (untruncated)
        assertTrue(prompt.contains(longIdentityBody.trim()))
        // Regular non-identity memories obey the MIGRATION_3_4_SECURITY 400-char cap + truncation marker
        val cap = com.example.data.local.SecurityContextPolicy.MAX_MEMORY_PROMPT_BODY_CHARS
        assertFalse(prompt.contains("X".repeat(cap + 1)))
        assertTrue(prompt.contains("X".repeat(cap)))
        assertTrue(prompt.contains("[TRUNCATED id=ep-999 original=900 chars shown=$cap chars"))
    }

    @Test
    fun bundledAdhdPromptPdfAssetExistsAndIsValidPdf() {
        val candidates = listOf(
            File("src/main/assets/${MamaCorePrompt.BUNDLED_PDF_ASSET_NAME}"),
            File("app/src/main/assets/${MamaCorePrompt.BUNDLED_PDF_ASSET_NAME}"),
        )
        val asset = candidates.firstOrNull { it.isFile }
        assertNotNull("Expected bundled PDF asset in app/src/main/assets", asset)
        val header = asset!!.readBytes().take(5).toByteArray().toString(Charsets.US_ASCII)
        assertEquals("%PDF-", header)
        assertTrue(asset.length() > 10_000L)
    }
}
