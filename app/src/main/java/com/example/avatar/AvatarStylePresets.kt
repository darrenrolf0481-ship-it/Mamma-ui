package com.example.avatar

/**
 * Curated one-tap avatar looks highlighting human body styles, color palettes,
 * and default mood expressions. Users and AI can apply or customize any field further.
 */
data class AvatarStylePreset(
    val id: String,
    val name: String,
    val tagline: String,
    val form: AvatarForm,
    val hair: AvatarHairStyle,
    val attire: AvatarAttire,
    val palette: AvatarPalette,
    val mood: AvatarMood,
    val aura: AvatarAura,
    val energy: Float,
) {
    fun applyTo(base: AvatarState): AvatarState = base.copy(
        form = form,
        hair = hair,
        attire = attire,
        palette = palette,
        mood = mood,
        aura = aura,
        energy = energy,
    ).clamped()
}

object AvatarStylePresets {
    val ALL: List<AvatarStylePreset> = listOf(
        AvatarStylePreset(
            id = "ethereal_guide",
            name = "Ethereal Guide",
            tagline = "Calm & balanced",
            form = AvatarForm.HUMAN_ANDRO,
            hair = AvatarHairStyle.FLOWING,
            attire = AvatarAttire.CLOAK,
            palette = AvatarPalette.CYAN,
            mood = AvatarMood.CALM,
            aura = AvatarAura.HALO,
            energy = 0.60f,
        ),
        AvatarStylePreset(
            id = "cyber_tactician",
            name = "Cyber Tactician",
            tagline = "Laser focused",
            form = AvatarForm.HUMAN_CYBER,
            hair = AvatarHairStyle.SPIKED,
            attire = AvatarAttire.JACKET,
            palette = AvatarPalette.INDIGO,
            mood = AvatarMood.FOCUSED,
            aura = AvatarAura.GRID,
            energy = 0.85f,
        ),
        AvatarStylePreset(
            id = "bright_muse",
            name = "Bright Muse",
            tagline = "Warm & upbeat",
            form = AvatarForm.HUMAN_FEMME,
            hair = AvatarHairStyle.BOB,
            attire = AvatarAttire.TUNIC,
            palette = AvatarPalette.ROSE,
            mood = AvatarMood.HAPPY,
            aura = AvatarAura.SPARKS,
            energy = 0.78f,
        ),
        AvatarStylePreset(
            id = "vanguard_shield",
            name = "Vanguard Shield",
            tagline = "Steady protector",
            form = AvatarForm.HUMAN_MASC,
            hair = AvatarHairStyle.SHORT,
            attire = AvatarAttire.ARMOR,
            palette = AvatarPalette.EMERALD,
            mood = AvatarMood.PROTECTIVE,
            aura = AvatarAura.ORBIT,
            energy = 0.72f,
        ),
        AvatarStylePreset(
            id = "solar_explorer",
            name = "Solar Explorer",
            tagline = "Curious spark",
            form = AvatarForm.HUMAN_FEMME,
            hair = AvatarHairStyle.BUN,
            attire = AvatarAttire.CLOAK,
            palette = AvatarPalette.AMBER,
            mood = AvatarMood.CURIOUS,
            aura = AvatarAura.HALO,
            energy = 0.68f,
        ),
    )
}
