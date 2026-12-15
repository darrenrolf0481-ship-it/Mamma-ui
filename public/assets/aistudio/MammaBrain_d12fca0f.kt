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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MammaBrain facade — now wired to functional endocrine, memory, and cortex.
 * Exposes operating mode, last response, and hormonal state.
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

    private val _brainState = MutableStateFlow(BrainState.AWAKE)
    val brainState: StateFlow<BrainState> = _brainState.asStateFlow().distinctUntilChanged()

    private val _lastResponse = MutableStateFlow<CognitiveResponse?>(null)
    val lastResponse: StateFlow<CognitiveResponse?> = _lastResponse.asStateFlow()

    private val _lastHormones = MutableStateFlow(HormonalProfile(0.25f, 0.15f, 0.55f))
    val lastHormones: StateFlow<HormonalProfile> = _lastHormones.asStateFlow()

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
        if (_brainState.value != BrainState.AWAKE) return null
        val response = cns.processAndReturn(stimulus)
        _lastResponse.value = response
        _lastHormones.value = response.hormonalState
        return response
    }

    fun tryPerceive(stimulus: RawStimulus): Boolean {
        return if (_brainState.value == BrainState.AWAKE) {
            scope.launch { perceive(stimulus) }
            true
        } else false
    }

    fun forceSleep() {
        _brainState.value = BrainState.SLEEPING
        cns.setOperatingMode(OperatingMode.SLEEP)
        scope.launch { endocrine.tick(forceSleep = true) }
    }
    fun forceWake() {
        _brainState.value = BrainState.AWAKE
        cns.setOperatingMode(OperatingMode.RELAXED)
    }

    /** Optional periodic tick so hormones continue to decay with no stimuli. */
    fun tick() {
        scope.launch { endocrine.tick() }
    }
}

enum class BrainState { AWAKE, SLEEPING, COMATOSE }
