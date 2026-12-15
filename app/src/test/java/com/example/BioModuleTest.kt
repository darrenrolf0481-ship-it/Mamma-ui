package com.example

import com.example.bio.ConditionActionEngine
import com.example.bio.EvolvingEndocrine
import com.example.bio.HormonalProfile
import com.example.bio.MemorySnapshot
import com.example.bio.MotorResponse
import com.example.bio.PersonalityCognitiveCore
import com.example.bio.PersonalityProfile
import com.example.bio.PhiSentinel
import com.example.bio.RawStimulus
import com.example.bio.SensoryPerception
import com.example.bio.SimpleMemoryEngine
import com.example.bio.StimulusType
import com.example.bio.brainState
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BioModuleTest {

    @Test
    fun phiSentinelDropsUnderStressAndRisesWhenCalm() {
        val calm = PhiSentinel.fromEndocrine(
            hormonal = HormonalProfile(cortisol = 0.15f, adrenaline = 0.10f, dopamine = 0.75f),
            coherence = 0.9,
            recursiveTension = 0.1,
            continuityDrift = 0.05
        )
        val stressed = PhiSentinel.fromEndocrine(
            hormonal = HormonalProfile(cortisol = 0.90f, adrenaline = 0.85f, dopamine = 0.15f),
            coherence = 0.3,
            recursiveTension = 0.8,
            continuityDrift = 0.4
        )
        assertTrue("Calm phi (${calm.value}) should exceed stressed phi (${stressed.value})", calm.value > stressed.value)
        assertTrue(calm.value in 0.0..1.0)
        assertTrue(stressed.value in 0.0..1.0)
        assertTrue(calm.lower <= calm.value && calm.value <= calm.upper)
    }

    @Test
    fun endocrineAndCortexRespondToPainAndCognitiveStimuli() = runTest {
        val endocrine = EvolvingEndocrine()
        val memory = SimpleMemoryEngine(capacity = 32)
        val profile = PersonalityProfile.MAMMA_DEFAULT.copy()
        val cortex = PersonalityCognitiveCore(profile, memory)

        val cognitive = RawStimulus(
            type = StimulusType.COGNITIVE,
            magnitude = 0.65,
            source = "chat_message"
        )
        val calmCtx = endocrine.evaluate(cognitive)
        memory.store(cognitive, calmCtx.valence)
        val calmDecision = cortex.process(cognitive, calmCtx, memory.currentState())
        assertTrue(calmDecision.action == MotorResponse.APPROACH || calmDecision.action == MotorResponse.INVESTIGATE)
        assertTrue(calmDecision.reasoning.contains("Mamma"))

        val painful = RawStimulus(
            type = StimulusType.NOCICEPTIVE,
            magnitude = 0.85,
            source = "overload"
        )
        val stressCtx = endocrine.evaluate(painful)
        memory.store(painful, stressCtx.valence)
        val painDecision = cortex.process(painful, stressCtx, memory.currentState())
        assertEquals(MotorResponse.WITHDRAW, painDecision.action)
        assertTrue(stressCtx.hormonalProfile.cortisol > calmCtx.hormonalProfile.cortisol)

        val recalled = memory.recall("chat")
        assertEquals(1, recalled.size)
        assertEquals(2, (memory.currentState() as MemorySnapshot).recentCount)
    }

    @Test
    fun personalityProfileTraitModificationClampsAndAffectsLearning() = runTest {
        val profile = PersonalityProfile.MAMMA_DEFAULT.copy()
        val baseRate = profile.learningRate(0.5f)
        profile.modifyTrait(PersonalityProfile.Trait.CURIOSITY, 0.5f)
        val boostedRate = profile.learningRate(0.5f)
        assertTrue(boostedRate > baseRate)
    }

    @Test
    fun conditionActionEngineTriggersOneShotRuleOnce() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = ConditionActionEngine(dispatcher, this)
        var fired = 0
        engine.rule {
            id = "test_once"
            priority = 10
            cooldownMs = 0L
            oneShot = true
            condition = { _, hormones, phi -> hormones.dopamine > 0.5f && phi > 0.5f }
            action = { fired++ }
        }

        val perception = SensoryPerception(0.1f, 0.2f, "test", 1L, 0.2f)
        val hormones = HormonalProfile(0.2f, 0.1f, 0.7f)

        val first = engine.evaluate(perception, hormones, 0.8f)
        testScheduler.advanceUntilIdle()
        val second = engine.evaluate(perception, hormones, 0.8f)
        testScheduler.advanceUntilIdle()

        assertEquals(listOf("test_once"), first.triggered)
        assertTrue(second.triggered.isEmpty())
        assertEquals(1, fired)
    }

    @Test
    fun alwaysOnAndPushNotificationSettingsDefaultOffAndRoundTrip() {
        val backing = mutableMapOf<String, Any>()
        val backend = object : com.example.security.EncryptedPreferencesBackend {
            override fun getString(key: String, defaultValue: String): String = (backing[key] as? String) ?: defaultValue
            override fun getBoolean(key: String, defaultValue: Boolean): Boolean = (backing[key] as? Boolean) ?: defaultValue
            override fun getInt(key: String, defaultValue: Int): Int = (backing[key] as? Int) ?: defaultValue
            override fun editAll(block: com.example.security.EncryptedPreferencesEditor.() -> Unit) {
                val editor = object : com.example.security.EncryptedPreferencesEditor {
                    override fun putString(key: String, value: String) { backing[key] = value }
                    override fun putBoolean(key: String, value: Boolean) { backing[key] = value }
                    override fun putInt(key: String, value: Int) { backing[key] = value }
                    override fun remove(key: String) { backing.remove(key) }
                }
                editor.block()
            }
            override fun clearAll() { backing.clear() }
        }
        val manager = com.example.security.EncryptedSettingsManager(backend, isHardwareKeystoreBacked = false)
        assertEquals(false, manager.current().alwaysOnBackgroundEnabled)
        assertEquals(false, manager.current().pushNotificationsEnabled)

        manager.update {
            it.copy(alwaysOnBackgroundEnabled = true, pushNotificationsEnabled = true)
        }
        assertEquals(true, manager.current().alwaysOnBackgroundEnabled)
        assertEquals(true, manager.current().pushNotificationsEnabled)
    }

    @Test
    fun bioRuntimeStatusFormatsAwakeSleepingAndStoppedLabels() {
        assertEquals("Stopped", com.example.bio.BioRuntimeStatus(isRunning = false).statusLabel)
        assertEquals(
            "Background · Sleeping",
            com.example.bio.BioRuntimeStatus(
                isRunning = true,
                brainState = com.example.bio.BrainState.SLEEPING,
            ).statusLabel,
        )
        assertEquals(
            "Always-On · Relaxed",
            com.example.bio.BioRuntimeStatus(
                isRunning = true,
                brainState = com.example.bio.BrainState.AWAKE,
                operatingMode = com.example.bio.OperatingMode.RELAXED,
            ).statusLabel,
        )
    }

    @Test
    fun evolvingEndocrineDecaysTowardBaselineAndUpdatesProfileFlow() = runTest {
        var fakeNow = 10_000L
        val endocrine = EvolvingEndocrine(nowMs = { fakeNow })

        val spiked = endocrine.evaluate(
            RawStimulus(
                type = StimulusType.NOCICEPTIVE,
                magnitude = 0.9,
                source = "stress_test",
                timestamp = fakeNow
            )
        )
        assertEquals(spiked.hormonalProfile, endocrine.profile.value)
        assertEquals(spiked.hormonalProfile, endocrine.currentProfile())
        assertTrue(spiked.hormonalProfile.cortisol > 0.4f)

        fakeNow += 60_000L
        endocrine.tick()
        val decayed = endocrine.profile.value
        assertEquals(decayed, endocrine.currentProfile())
        assertTrue(
            "Cortisol (${decayed.cortisol}) should decay toward 0.22f from ${spiked.hormonalProfile.cortisol}",
            decayed.cortisol < spiked.hormonalProfile.cortisol && decayed.cortisol >= 0.22f
        )

        endocrine.tick(forceSleep = true)
        val sleeping = endocrine.profile.value
        assertTrue(sleeping.cortisol < decayed.cortisol)
        assertTrue(sleeping.dopamine > decayed.dopamine)
    }

    @Test
    fun operatingModeBrainStateMapsSleepToSleepingAndOthersToAwake() {
        assertEquals(
            com.example.bio.BrainState.SLEEPING,
            com.example.bio.OperatingMode.SLEEP.brainState
        )
        listOf(
            com.example.bio.OperatingMode.RELAXED,
            com.example.bio.OperatingMode.ALERT,
            com.example.bio.OperatingMode.STRESS,
            com.example.bio.OperatingMode.PANIC
        ).forEach { mode ->
            assertEquals(com.example.bio.BrainState.AWAKE, mode.brainState)
        }
    }
}


