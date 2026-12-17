package com.example.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CircuitBreakerSnapshot(
    val turnsUsed: Int = 0,
    val maxTurns: Int = 20,
    val burstCount: Int = 0,
    val burstLimit: Int = 5,
    val burstWindowSec: Int = 15,
    val consecutiveFailures: Int = 0,
    val failureLimit: Int = 3,
    val tripped: Boolean = false,
    val tripReason: String = ""
)

class AgentCircuitBreaker(
    val maxTurns: Int = 20,
    val burstLimit: Int = 5,
    val burstWindowSec: Int = 15,
    val failureLimit: Int = 3,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val onTrip: (() -> Unit)? = null
) {
    private val lock = Any()
    private val recentTurnsMs = ArrayDeque<Long>()
    private var turnsUsed = 0
    private var consecutiveFailures = 0
    private var tripped = false
    private var tripReason = ""

    private val _state = MutableStateFlow(snapshotLocked())
    val state: StateFlow<CircuitBreakerSnapshot> = _state.asStateFlow()

    fun acquireTurn() {
        var newlyTripped = false
        var reason = ""
        synchronized(lock) {
            val now = clockMs()
            pruneLocked(now)
            if (tripped) {
                reason = tripReason.ifBlank { "Circuit breaker is tripped." }
            } else if (recentTurnsMs.size >= burstLimit) {
                tripped = true
                tripReason = "Frequency spike tripwire ($burstLimit turns in ${burstWindowSec}s). Possible runaway loop."
                reason = tripReason
                newlyTripped = true
            } else if (turnsUsed >= maxTurns) {
                tripped = true
                tripReason = "Session turn budget exhausted ($turnsUsed/$maxTurns)."
                reason = tripReason
                newlyTripped = true
            } else {
                recentTurnsMs.addLast(now)
                turnsUsed += 1
            }
            _state.value = snapshotLocked()
        }
        if (newlyTripped) onTrip?.invoke()
        if (reason.isNotEmpty()) throw AgentError("circuit_breaker_tripped", reason, 429)
    }

    fun recordOutcome(success: Boolean) {
        var newlyTripped = false
        synchronized(lock) {
            pruneLocked(clockMs())
            if (success) {
                consecutiveFailures = 0
            } else {
                consecutiveFailures += 1
                if (consecutiveFailures >= failureLimit && !tripped) {
                    tripped = true
                    tripReason = "Consecutive failure limit reached ($consecutiveFailures/$failureLimit)."
                    newlyTripped = true
                }
            }
            _state.value = snapshotLocked()
        }
        if (newlyTripped) onTrip?.invoke()
    }

    fun reset() {
        synchronized(lock) {
            tripped = false
            tripReason = ""
            consecutiveFailures = 0
            recentTurnsMs.clear()
            if (turnsUsed >= maxTurns) turnsUsed = 0
            _state.value = snapshotLocked()
        }
    }

    fun snapshot(): CircuitBreakerSnapshot = synchronized(lock) {
        pruneLocked(clockMs())
        snapshotLocked().also { _state.value = it }
    }

    private fun pruneLocked(nowMs: Long) {
        val cutoff = nowMs - burstWindowSec * 1000L
        while (recentTurnsMs.isNotEmpty() && recentTurnsMs.first() < cutoff) {
            recentTurnsMs.removeFirst()
        }
    }

    private fun snapshotLocked(): CircuitBreakerSnapshot = CircuitBreakerSnapshot(
        turnsUsed = turnsUsed,
        maxTurns = maxTurns,
        burstCount = recentTurnsMs.size,
        burstLimit = burstLimit,
        burstWindowSec = burstWindowSec,
        consecutiveFailures = consecutiveFailures,
        failureLimit = failureLimit,
        tripped = tripped,
        tripReason = tripReason
    )
}
