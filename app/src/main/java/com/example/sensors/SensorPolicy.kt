package com.example.sensors

import java.math.BigDecimal
import java.math.RoundingMode

enum class SensorKind(val displayName: String) {
    STATUS("Device Status"),
    LOCATION("Coarse Location"),
    SPEECH("Speech (TTS)"),
    CAMERA("Camera Snapshot"),
}

/**
 * Pure JVM policy & validation helpers for in-app phone sensors.
 */
object SensorPolicy {
    const val MIN_SPEECH_CHARS = 1
    const val MAX_SPEECH_CHARS = 400
    const val COARSE_LOCATION_TIMEOUT_MS = 10_000L
    const val CAMERA_MAX_LONG_SIDE_PX = 1024

    /**
     * Explicit switch-gate guard. Rejects any sensor execution while its switch is OFF.
     */
    fun requireEnabled(enabled: Boolean, kind: SensorKind): Result<Unit> {
        return if (enabled) {
            Result.success(Unit)
        } else {
            Result.failure(
                IllegalStateException("${kind.displayName} is OFF in Settings. Turn its switch ON first.")
            )
        }
    }

    /**
     * Rounds latitude or longitude to exactly 2 decimal places (~1.1 km precision).
     */
    fun roundCoordinate2Decimals(value: Double): Double {
        require(value.isFinite()) { "Coordinate must be a finite number." }
        return BigDecimal.valueOf(value)
            .setScale(2, RoundingMode.HALF_UP)
            .toDouble()
    }

    /**
     * Validates Text-to-Speech input length: strictly 1..400 characters after trimming.
     */
    fun validateSpeechText(rawText: String): Result<String> {
        val trimmed = rawText.trim()
        return when {
            trimmed.length < MIN_SPEECH_CHARS -> Result.failure(
                IllegalArgumentException("Speech text must be between $MIN_SPEECH_CHARS and $MAX_SPEECH_CHARS characters.")
            )
            trimmed.length > MAX_SPEECH_CHARS -> Result.failure(
                IllegalArgumentException("Speech text exceeds $MAX_SPEECH_CHARS characters (${trimmed.length}).")
            )
            else -> Result.success(trimmed)
        }
    }

    /**
     * Computes proportionally downscaled dimensions so the long side is at most [maxLongSide].
     * Never upscales smaller images.
     */
    fun computeDownscaledDimensions(
        width: Int,
        height: Int,
        maxLongSide: Int = CAMERA_MAX_LONG_SIDE_PX,
    ): Pair<Int, Int> {
        require(width > 0 && height > 0) { "Image dimensions must be positive." }
        require(maxLongSide > 0) { "Max long side must be positive." }
        val longSide = maxOf(width, height)
        if (longSide <= maxLongSide) return width to height
        val scale = maxLongSide.toDouble() / longSide.toDouble()
        val scaledW = (width * scale).toInt().coerceAtLeast(1)
        val scaledH = (height * scale).toInt().coerceAtLeast(1)
        return scaledW to scaledH
    }
}
