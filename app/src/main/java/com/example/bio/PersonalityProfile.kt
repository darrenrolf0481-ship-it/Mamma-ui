package com.example.bio

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * PERSONALITY PROFILE — Core of the companion’s character
 * Influences decision-making, learning rates, and emotional bias.
 * Compatible with the Seven local-first Android companion.
 */
data class PersonalityProfile(
    val curiosity: Float = 0.85f,
    val empathy: Float = 0.75f,
    val caution: Float = 0.65f,
    val creativity: Float = 0.80f,
    val persistence: Float = 0.70f,
    val humor: Float = 0.60f,
    val wisdom: Float = 0.90f,
    val name: String = "Seven",
    val version: String = "2025.1"
) {
    private val mutex = Mutex()
    @Volatile private var currentCuriosityMod = 1.0f
    @Volatile private var currentEmpathyMod = 1.0f

    suspend fun modifyTrait(trait: Trait, delta: Float) = mutex.withLock {
        when (trait) {
            Trait.CURIOSITY -> currentCuriosityMod = (currentCuriosityMod + delta).coerceIn(0.3f, 1.8f)
            Trait.EMPATHY -> currentEmpathyMod = (currentEmpathyMod + delta).coerceIn(0.3f, 1.8f)
            else -> {}
        }
    }

    fun refusalThreshold(contextDepth: Int, surprise: Float): Float =
        (caution * 0.7f + (1f - persistence) * 0.3f + contextDepth * 0.02f - surprise * 0.1f)
            .coerceIn(0f, 1f)

    fun learningRate(surprise: Float): Float =
        (curiosity * currentCuriosityMod * 0.15f + creativity * 0.1f) * surprise.coerceIn(0f, 1f)

    fun emotionalBias(valence: Float): Float =
        (empathy * currentEmpathyMod * valence * 0.5f + wisdom * 0.05f).coerceIn(-0.5f, 0.5f)

    fun summary(): String = "$name v$version | Curiosity:$curiosity Empathy:$empathy Caution:$caution"

    enum class Trait { CURIOSITY, EMPATHY, CAUTION, CREATIVITY, PERSISTENCE, HUMOR, WISDOM }

    companion object {
        val MAMMA_DEFAULT = PersonalityProfile(
            curiosity = 0.70f,
            empathy = 0.90f,
            caution = 0.55f,
            creativity = 0.80f,
            persistence = 0.70f,
            humor = 0.55f,
            wisdom = 0.85f,
            name = "Mamma"
        )
    }
}
