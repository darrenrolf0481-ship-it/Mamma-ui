package com.example.bio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Functional (non-stub) endocrine, memory, and cognitive core.
 * Hormones evolve, memory stores and recalls, cortex uses PersonalityProfile math.
 * Still local and self-contained; does not touch UI.
 */

class EvolvingEndocrine(
    private val nowMs: () -> Long = System::currentTimeMillis
) : EndocrineSystem {
    private val mutex = Mutex()
    private var cortisol = 0.25f
    private var adrenaline = 0.15f
    private var dopamine = 0.55f
    private val _profile = MutableStateFlow(HormonalProfile(cortisol, adrenaline, dopamine))
    val profile = _profile.asStateFlow()
    private var lastTickMs = nowMs()

    override suspend fun evaluate(stimulus: RawStimulus): EmotionalContext = mutex.withLock {
        tickDecay()
        applyStimulus(stimulus)
        buildContext()
    }

    /** Call periodically (or from forceSleep) so hormones decay even with no stimuli. */
    suspend fun tick(forceSleep: Boolean = false) = mutex.withLock {
        if (forceSleep) {
            cortisol = max(0.05f, cortisol * 0.6f)
            adrenaline = max(0.05f, adrenaline * 0.5f)
            dopamine = min(0.8f, dopamine + 0.1f)
            lastTickMs = nowMs()
        } else {
            tickDecay()
        }
        _profile.value = HormonalProfile(cortisol, adrenaline, dopamine)
    }

    private fun tickDecay() {
        val now = nowMs()
        val elapsedSec = ((now - lastTickMs) / 1000f).coerceIn(0f, 120f)
        lastTickMs = now
        // Exponential approach to baseline; never overshoots
        val decay = (1f - exp(-0.02f * elapsedSec)).coerceIn(0f, 1f)
        cortisol = (cortisol + (0.22f - cortisol) * decay).coerceIn(0f, 1f)
        adrenaline = (adrenaline + (0.12f - adrenaline) * decay).coerceIn(0f, 1f)
        dopamine = (dopamine + (0.50f - dopamine) * decay).coerceIn(0f, 1f)
    }

    private fun applyStimulus(stimulus: RawStimulus) {
        when (stimulus.type) {
            StimulusType.NOCICEPTIVE -> {
                cortisol = min(1f, cortisol + stimulus.magnitude.toFloat() * 0.35f)
                adrenaline = min(1f, adrenaline + stimulus.magnitude.toFloat() * 0.40f)
                dopamine = max(0f, dopamine - 0.15f)
            }
            StimulusType.COGNITIVE -> {
                if (stimulus.magnitude > 0.6) dopamine = min(1f, dopamine + 0.12f)
                cortisol = max(0f, cortisol - 0.05f)
            }
            else -> adrenaline = min(1f, adrenaline + stimulus.magnitude.toFloat() * 0.08f)
        }
    }

    private fun buildContext(): EmotionalContext {
        val arousal = ((cortisol * 0.4f) + (adrenaline * 0.45f) + (1f - dopamine) * 0.15f).coerceIn(0f, 1f)
        val valence = (dopamine - cortisol * 0.6f).coerceIn(-1f, 1f)
        val profile = HormonalProfile(cortisol, adrenaline, dopamine)
        _profile.value = profile
        return EmotionalContext(valence, arousal, profile)
    }

    override fun currentProfile(): HormonalProfile = profile.value
}

data class MemorySnapshot(
    val recentCount: Int,
    val lastEmotionalWeight: Float,
    val matchingSourceCount: Int
) : NeuralState

class SimpleMemoryEngine(private val capacity: Int = 256) : MemoryEngine {
    private val store = ConcurrentLinkedDeque<Pair<RawStimulus, Float>>()
    @Volatile private var lastEmotional: Float = 0.5f

    override suspend fun store(stimulus: RawStimulus, emotionalWeight: Float) {
        store.addFirst(stimulus to emotionalWeight)
        lastEmotional = emotionalWeight
        while (store.size > capacity) store.pollLast()
    }

    override suspend fun recall(pattern: String): List<RawStimulus> {
        return store.filter { it.first.source.contains(pattern, ignoreCase = true) }
            .map { it.first }
            .take(8)
    }

    override fun currentState(): NeuralState {
        val sources = store.map { it.first.source }.distinct().size
        return MemorySnapshot(
            recentCount = store.size,
            lastEmotionalWeight = lastEmotional,
            matchingSourceCount = sources
        )
    }

    override fun getEmotionalState(): Any = lastEmotional

    fun recallRecent(limit: Int = 5): List<RawStimulus> =
        store.take(limit).map { it.first }
}

class PersonalityCognitiveCore(
    private val personality: PersonalityProfile,
    private val memoryEngine: SimpleMemoryEngine
) : CognitiveCore {
    override suspend fun process(
        stimulus: RawStimulus,
        context: EmotionalContext,
        memory: NeuralState
    ): CognitiveDecision {
        val surprise = stimulus.magnitude.toFloat().coerceIn(0f, 1f)
        val recent = memoryEngine.recallRecent(4)
        // Exclude the exact stimulus we just stored by unique id (not position or timestamp).
        val prior = recent.filter { it.id != stimulus.id }
        val contextDepth = (memory as? MemorySnapshot)?.recentCount ?: recent.size
        val learning = personality.learningRate(surprise)
        val bias = personality.emotionalBias(context.valence)
        val refusal = personality.refusalThreshold(contextDepth = contextDepth, surprise = surprise)

        val repeatedSource = prior.any { it.source == stimulus.source && it.type == stimulus.type }

        val action = when {
            stimulus.isPainful || context.arousal > 0.85f -> MotorResponse.WITHDRAW
            refusal > 0.75f && surprise > 0.6f -> MotorResponse.FREEZE
            repeatedSource && bias > 0.1f -> MotorResponse.APPROACH
            bias > 0.25f && surprise > 0.4f -> MotorResponse.APPROACH
            learning > 0.12f -> MotorResponse.INVESTIGATE
            else -> MotorResponse.REST
        }

        val reasoning = buildString {
            append(personality.name)
            append(" | mem=").append(contextDepth)
            append(" arousal=").append(String.format(Locale.US, "%.2f", context.arousal))
            append(" learning=").append(String.format(Locale.US, "%.2f", learning))
            append(" bias=").append(String.format(Locale.US, "%.2f", bias))
            append(" refusal=").append(String.format(Locale.US, "%.2f", refusal))
            if (repeatedSource) append(" [repeated]")
        }

        return CognitiveDecision(action = action, priority = (context.arousal * 10).toInt(), reasoning = reasoning)
    }
}
