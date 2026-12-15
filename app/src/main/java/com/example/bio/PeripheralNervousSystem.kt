package com.example.bio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Peripheral Nervous System — sensory afferents and motor efferents.
 *
 * Takes the existing MammaBrain so it shares the same CNS, endocrine, and memory.
 * Adaptation recovers over time. Efferents use tryEmit so a full buffer never blocks the sensory path.
 * Optional: nothing in the UI consumes it until explicitly wired.
 */
class PeripheralNervousSystem(
    private val brain: MammaBrain,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
) {
    data class SensoryAfferent(
        val channel: String,
        val type: StimulusType,
        val magnitude: Double,
        val source: String
    )

    data class MotorEfferent(
        val effector: String,
        val response: MotorResponse,
        val intensity: Float,
        val reasoning: String
    )

    private data class AdaptState(var factor: Float, var lastMs: Long)

    private val adaptation = ConcurrentHashMap<String, AdaptState>()
    private val afferentCount = AtomicInteger(0)
    private val efferentCount = AtomicInteger(0)
    private val droppedEfferents = AtomicInteger(0)

    private val _efferents = MutableSharedFlow<MotorEfferent>(extraBufferCapacity = 16)
    val efferents: SharedFlow<MotorEfferent> = _efferents.asSharedFlow()

    /** Sensory path: adapt, convert, and hand to the brain (respects sleep). */
    suspend fun receive(afferent: SensoryAfferent): CognitiveResponse? {
        afferentCount.incrementAndGet()
        val adapted = adapt(afferent)
        val stimulus = RawStimulus(
            type = adapted.type,
            magnitude = adapted.magnitude,
            source = adapted.source
        )
        val response = brain.perceive(stimulus) ?: return null
        emitEfferent(afferent.channel, response)
        return response
    }

    /** Non-blocking sensory entry. */
    fun tryReceive(afferent: SensoryAfferent): Boolean {
        if (afferent.magnitude <= 0.0) return false
        scope.launch {
            try { receive(afferent) } catch (_: Exception) { /* surface via stats if needed */ }
        }
        return true
    }

    private fun adapt(afferent: SensoryAfferent): SensoryAfferent {
        val key = "${afferent.channel}:${afferent.source}"
        val now = System.currentTimeMillis()
        val state = adaptation.compute(key) { _, prev ->
            val current = prev ?: AdaptState(1.0f, now)
            // Recover toward 1.0 based on elapsed time (≈ +0.15 per second, capped)
            val elapsedSec = ((now - current.lastMs) / 1000f).coerceAtMost(10f)
            val recovered = (current.factor + elapsedSec * 0.15f).coerceAtMost(1.0f)
            // Then apply adaptation for this hit
            val next = (recovered * 0.85f).coerceAtLeast(0.2f)
            AdaptState(next, now)
        }!!
        return afferent.copy(magnitude = afferent.magnitude * state.factor)
    }

    private fun emitEfferent(channel: String, response: CognitiveResponse) {
        efferentCount.incrementAndGet()
        val intensity = when (response.decision) {
            MotorResponse.WITHDRAW -> 1.0f
            MotorResponse.FREEZE -> 0.8f
            MotorResponse.APPROACH -> 0.6f
            MotorResponse.INVESTIGATE -> 0.4f
            MotorResponse.REST -> 0.1f
        }
        val ok = _efferents.tryEmit(
            MotorEfferent(
                effector = channel,
                response = response.decision,
                intensity = intensity,
                reasoning = response.reasoning
            )
        )
        if (!ok) droppedEfferents.incrementAndGet()
    }

    fun stats(): Map<String, Int> = mapOf(
        "afferents" to afferentCount.get(),
        "efferents" to efferentCount.get(),
        "dropped_efferents" to droppedEfferents.get(),
        "adapted_channels" to adaptation.size
    )

    fun resetAdaptation(channel: String? = null) {
        if (channel == null) adaptation.clear()
        else adaptation.keys.removeIf { it.startsWith("$channel:") }
    }

    fun close() {
        scope.cancel()
        adaptation.clear()
    }
}
