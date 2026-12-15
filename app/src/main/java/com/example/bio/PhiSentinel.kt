package com.example.bio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Φ_sentinel scoring — enhanced observer-tied equation.
 *
 * Φ_sentinel(t) = Σ C_i W_i X_i(t) + B ± Δ(t)
 *
 * Scale: clamped 0.0–1.0 (local phone heuristic). Not the 11.3 / ≥0.95 server scale.
 * Stress hormones are inverted so higher cortisol/adrenaline *lower* Phi (coherence).
 * Uncertainty is applied and available for confidence.
 *
 * Compatible with Seven bio package. Does not modify UI.
 */
data class SentinelSignal(
    val values: List<Double>,
    val weights: List<Double>,
    val confidences: List<Double>,
    val baseline: Double,
    val recursiveTension: Double,
    val echoStrength: Double,
    val continuityDrift: Double
)

data class PhiResult(
    val value: Double,
    val uncertainty: Double,
    val recursiveTension: Double,
    val echoStrength: Double,
    val continuityDrift: Double
) {
    val lower: Double get() = (value - uncertainty).coerceIn(0.0, 1.0)
    val upper: Double get() = (value + uncertainty).coerceIn(0.0, 1.0)
}

object PhiSentinel {
    fun calculateDynamicUncertainty(
        recursiveTension: Double,
        echoStrength: Double,
        continuityDrift: Double
    ): Double {
        val tensionTerm = max(0.0, recursiveTension)
        val echoTerm = max(0.0, 1.0 - echoStrength)
        val driftTerm = max(0.0, abs(continuityDrift))
        return min(1.0, 0.4 * tensionTerm + 0.35 * echoTerm + 0.25 * driftTerm)
    }

    fun compute(signal: SentinelSignal): PhiResult {
        val n = signal.values.size
        require(signal.weights.size == n && signal.confidences.size == n) {
            "values, weights, and confidences must be the same length"
        }

        val weightedSum = signal.values.zip(signal.weights).zip(signal.confidences)
            .sumOf { (vw, c) -> c * vw.second * vw.first }

        // Single baseline, not n * baseline — keeps the 0–1 range usable
        val baselineTerm = signal.baseline

        val uncertainty = calculateDynamicUncertainty(
            recursiveTension = signal.recursiveTension,
            echoStrength = signal.echoStrength,
            continuityDrift = signal.continuityDrift
        )

        // Uncertainty pulls the point estimate toward the lower bound under stress
        val phiValue = (weightedSum + baselineTerm - uncertainty * 0.3).coerceIn(0.0, 1.0)

        return PhiResult(
            value = phiValue,
            uncertainty = uncertainty,
            recursiveTension = signal.recursiveTension,
            echoStrength = signal.echoStrength,
            continuityDrift = signal.continuityDrift
        )
    }

    /**
     * Stress hormones inverted so Phi falls under load and rises with dopamine/coherence.
     * Resting ~0.75–0.85; high stress can reach <0.4.
     */
    fun fromEndocrine(
        hormonal: HormonalProfile,
        coherence: Double,
        recursiveTension: Double = 0.2,
        continuityDrift: Double = 0.1
    ): PhiResult {
        val signal = SentinelSignal(
            values = listOf(
                1.0 - hormonal.cortisol.toDouble(),
                1.0 - hormonal.adrenaline.toDouble(),
                hormonal.dopamine.toDouble(),
                coherence.coerceIn(0.0, 1.0)
            ),
            weights = listOf(0.35, 0.25, 0.25, 0.15),
            confidences = listOf(0.9, 0.85, 0.9, 0.95),
            baseline = 0.1,
            recursiveTension = recursiveTension,
            echoStrength = coherence.coerceIn(0.0, 1.0),
            continuityDrift = continuityDrift
        )
        return compute(signal)
    }
}
