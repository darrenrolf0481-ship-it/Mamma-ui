package com.example.bio

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MammaBrain facade — live hormones, derived brainState, phi resonance, full-text message perception.
 * Hosted as a process-wide singleton via [MammaBrainHost] so Chat UI, [BioBackgroundService],
 * and [com.example.discord.DiscordBridgeService] share continuous biological state.
 */
class MammaBrain(
    private val context: Context,
    private val personality: PersonalityProfile = PersonalityProfile.MAMMA_DEFAULT,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
) : DefaultLifecycleObserver {

    private val lifecycleOwner: LifecycleOwner? = context as? LifecycleOwner
    private val scope = lifecycleOwner?.let { owner ->
        owner.lifecycleScope + SupervisorJob(owner.lifecycleScope.coroutineContext[Job])
    } ?: CoroutineScope(defaultDispatcher + SupervisorJob())

    private val isShuttingDown = AtomicBoolean(false)

    private val endocrine = EvolvingEndocrine()
    private val memory = SimpleMemoryEngine(capacity = 1000)
    private val cortex = PersonalityCognitiveCore(personality, memory)

    private val cns: CentralNervousSystem = CentralNervousSystem(
        context = context,
        endocrine = endocrine,
        memory = memory,
        cortex = cortex
    )

    val operatingMode: StateFlow<OperatingMode> get() = cns.operatingMode
    // Derived synchronously — auto-SLEEP closes the gate immediately
    val brainState: BrainState get() = operatingMode.value.brainState

    private val _lastResponse = MutableStateFlow<CognitiveResponse?>(null)
    val lastResponse: StateFlow<CognitiveResponse?> = _lastResponse.asStateFlow()

    // Live endocrine flow — ticks publish here while idle
    val lastHormones: StateFlow<HormonalProfile> = endocrine.profile
    val lastTriggeredRule: StateFlow<String?> = cns.lastTriggeredRule

    private val _lastPhi = MutableStateFlow(0.65)
    val lastPhi: StateFlow<Double> = _lastPhi.asStateFlow()

    init {
        lifecycleOwner?.lifecycle?.addObserver(this)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        if (isShuttingDown.compareAndSet(false, true)) {
            lifecycleOwner?.lifecycle?.removeObserver(this)
            cns.shutdown()
            scope.cancel()
        }
    }

    suspend fun perceive(stimulus: RawStimulus): CognitiveResponse? {
        if (brainState != BrainState.AWAKE) return null
        val response = cns.processAndReturn(stimulus)
        _lastResponse.value = response
        updatePhiSnapshot(response.hormonalState, stimulus.magnitude)
        return response
    }

    fun tryPerceive(stimulus: RawStimulus): Boolean {
        return if (brainState == BrainState.AWAKE) {
            scope.launch { perceive(stimulus) }
            true
        } else false
    }

    suspend fun perceiveChatMessage(
        text: String,
        hasMedia: Boolean,
        source: String = "chat",
    ): CognitiveResponse? {
        if (brainState != BrainState.AWAKE) return null
        return perceive(buildChatStimulus(text, hasMedia, source))
    }

    fun onChatMessage(text: String, hasMedia: Boolean, source: String = "chat") {
        if (brainState != BrainState.AWAKE) return
        scope.launch { perceive(buildChatStimulus(text, hasMedia, source)) }
    }

    fun recordBridgeNoise(source: String = "discord") {
        if (brainState != BrainState.AWAKE) return
        scope.launch {
            perceive(RawStimulus(StimulusType.MECHANORECEPTOR, 0.38, "${source}_noise"))
        }
    }

    fun formatLiveBioContext(): String {
        val mode = operatingMode.value
        val h = endocrine.currentProfile()
        val phi = _lastPhi.value
        val last = _lastResponse.value
        val rule = lastTriggeredRule.value
        return buildString {
            append("[Live Biological & Resonance State] ")
            append("mode=${mode.name.lowercase(Locale.US)}")
            append(", phi=${String.format(Locale.US, "%.2f", phi)}")
            append(", dopamine=${String.format(Locale.US, "%.2f", h.dopamine)}")
            append(", cortisol=${String.format(Locale.US, "%.2f", h.cortisol)}")
            append(", adrenaline=${String.format(Locale.US, "%.2f", h.adrenaline)}")
            if (last != null) {
                append(", motor=${last.decision.name.lowercase(Locale.US)}")
            }
            if (!rule.isNullOrBlank()) {
                append(", rule=$rule")
            }
        }
    }

    fun forceSleep() {
        cns.setOperatingMode(OperatingMode.SLEEP)
        scope.launch { endocrine.tick(forceSleep = true) }
    }
    fun forceWake() {
        cns.setOperatingMode(OperatingMode.RELAXED)
    }

    /** Keep for BioBackgroundService's 45s heartbeat. */
    fun tick() {
        scope.launch {
            endocrine.tick()
            updatePhiSnapshot(endocrine.currentProfile(), 0.25)
        }
    }

    /** Start the 1s idle tick. Launch this in your scope to run it. */
    suspend fun runTicks() {
        while (currentCoroutineContext().isActive) {
            endocrine.tick()
            updatePhiSnapshot(endocrine.currentProfile(), 0.25)
            delay(1_000)
        }
    }

    private fun updatePhiSnapshot(hormones: HormonalProfile, magnitude: Double) {
        val arousal = ((hormones.cortisol * 0.6f) + (hormones.dopamine * 0.4f)).toDouble().coerceIn(0.0, 1.0)
        val phiResult = PhiSentinel.fromEndocrine(
            hormonal = hormones,
            coherence = (1.0 - arousal * 0.35).coerceIn(0.15, 1.0),
            recursiveTension = arousal,
            continuityDrift = (magnitude * 0.15).coerceIn(0.0, 0.4),
        )
        _lastPhi.value = phiResult.value.coerceIn(0.0, 1.0)
    }

    companion object {
        private val WARM_WORDS = listOf(
            "love", "thank", "thanks", "proud", "family", "christmas", "happy",
            "warm", "hug", "good job", "miss you", "appreciate", "home", "squirrel"
        )
        private val STRESS_WORDS = listOf(
            "error", "broken", "failed", "crash", "urgent", "hurt", "panic",
            "scared", "stuck", "help!", "emergency", "timeout", "wrong", "freeze"
        )

        internal fun buildChatStimulus(
            text: String,
            hasMedia: Boolean,
            source: String,
        ): RawStimulus {
            val trimmed = text.trim()
            val lower = trimmed.lowercase(Locale.US)
            val lengthBoost = (trimmed.length.coerceIn(0, 800) / 1600.0)
            val mediaBoost = if (hasMedia) 0.14 else 0.0
            val warmHits = WARM_WORDS.count { lower.contains(it) }
            val stressHits = STRESS_WORDS.count { lower.contains(it) }
            val hasQuestion = trimmed.contains('?')

            val type = when {
                warmHits > stressHits && warmHits > 0 -> StimulusType.CHEMORECEPTOR
                else -> StimulusType.COGNITIVE
            }
            val emotionalDelta = when {
                stressHits > 0 -> (stressHits * 0.08).coerceAtMost(0.22)
                warmHits > 0 -> (warmHits * 0.06).coerceAtMost(0.18)
                hasQuestion -> 0.06
                else -> 0.0
            }
            val magnitude = (0.34 + lengthBoost + mediaBoost + emotionalDelta).coerceIn(0.25, 0.78)
            return RawStimulus(type = type, magnitude = magnitude, source = source)
        }
    }
}

// Keep COMATOSE for source-compat; the derivation never returns it.
enum class BrainState { AWAKE, SLEEPING, COMATOSE }

val OperatingMode.brainState: BrainState
    get() = if (this == OperatingMode.SLEEP) BrainState.SLEEPING else BrainState.AWAKE
