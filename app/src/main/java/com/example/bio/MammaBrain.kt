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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MammaBrain facade — live hormones, derived brainState, optional ticks.
 * Existing UI remains untouched; this module is still optional.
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
        return response
    }

    fun tryPerceive(stimulus: RawStimulus): Boolean {
        return if (brainState == BrainState.AWAKE) {
            scope.launch { perceive(stimulus) }
            true
        } else false
    }

    fun forceSleep() {
        cns.setOperatingMode(OperatingMode.SLEEP)
        scope.launch { endocrine.tick(forceSleep = true) }
    }
    fun forceWake() {
        cns.setOperatingMode(OperatingMode.RELAXED)
    }

    /** Keep for BioBackgroundService's 45s heartbeat. */
    fun tick() { scope.launch { endocrine.tick() } }

    /** Start the 1s idle tick. Launch this in your scope to run it. */
    suspend fun runTicks() {
        while (currentCoroutineContext().isActive) {
            endocrine.tick()
            delay(1_000)
        }
    }
}

// Keep COMATOSE for source-compat; the derivation never returns it.
enum class BrainState { AWAKE, SLEEPING, COMATOSE }

val OperatingMode.brainState: BrainState
    get() = if (this == OperatingMode.SLEEP) BrainState.SLEEPING else BrainState.AWAKE
