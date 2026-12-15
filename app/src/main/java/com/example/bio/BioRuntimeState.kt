package com.example.bio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BioRuntimeStatus(
    val isRunning: Boolean = false,
    val brainState: BrainState = BrainState.AWAKE,
    val operatingMode: OperatingMode = OperatingMode.RELAXED,
    val hormones: HormonalProfile = HormonalProfile(0.25f, 0.15f, 0.55f),
    val afferentCount: Int = 0,
    val efferentCount: Int = 0,
    val lastDecision: MotorResponse? = null,
    val lastUpdatedMs: Long = 0L,
) {
    val statusLabel: String
        get() = when {
            !isRunning -> "Stopped"
            brainState == BrainState.SLEEPING -> "Background · Sleeping"
            else -> "Always-On · ${operatingMode.name.lowercase().replaceFirstChar { it.uppercase() }}"
        }
}

object BioRuntimeStateHolder {
    private val _status = MutableStateFlow(BioRuntimeStatus())
    val status: StateFlow<BioRuntimeStatus> = _status.asStateFlow()

    fun update(transform: (BioRuntimeStatus) -> BioRuntimeStatus) {
        _status.value = transform(_status.value)
    }

    fun setStopped() {
        _status.value = _status.value.copy(
            isRunning = false,
            lastUpdatedMs = System.currentTimeMillis(),
        )
    }
}
