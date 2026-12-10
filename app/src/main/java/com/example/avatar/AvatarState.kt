package com.example.avatar

enum class AvatarForm(
    val wireName: String,
    val label: String,
    val isHuman: Boolean,
) {
    HUMAN_FEMME("human_femme", "Human • Flowing", isHuman = true),
    HUMAN_MASC("human_masc", "Human • Structured", isHuman = true),
    HUMAN_ANDRO("human_andro", "Human • Ethereal", isHuman = true),
    HUMAN_CYBER("human_cyber", "Human • Cyber", isHuman = true),
    CRYSTAL("crystal", "Crystal", isHuman = false),
    ORB("orb", "Orb", isHuman = false),
    STAR("star", "Star", isHuman = false),
    HEX("hex", "Hex Core", isHuman = false),
    PULSE_RING("pulse_ring", "Pulse Ring", isHuman = false);

    companion object {
        fun fromWireOrNull(raw: String): AvatarForm? {
            val normalized = raw.trim().lowercase()
            if (normalized == "human") return HUMAN_ANDRO
            return entries.firstOrNull { it.wireName.equals(normalized, ignoreCase = true) }
        }
    }
}

enum class AvatarHairStyle(val wireName: String, val label: String) {
    FLOWING("flowing", "Flowing"),
    BOB("bob", "Sleek Bob"),
    SPIKED("spiked", "Layered"),
    BUN("bun", "Updo"),
    SHORT("short", "Cropped");

    companion object {
        fun fromWireOrNull(raw: String): AvatarHairStyle? =
            entries.firstOrNull { it.wireName.equals(raw.trim(), ignoreCase = true) }
    }
}

enum class AvatarAttire(val wireName: String, val label: String) {
    CLOAK("cloak", "Tech Cloak"),
    JACKET("jacket", "Cyber Jacket"),
    TUNIC("tunic", "Minimal Tunic"),
    ARMOR("armor", "Holo Mantle");

    companion object {
        fun fromWireOrNull(raw: String): AvatarAttire? =
            entries.firstOrNull { it.wireName.equals(raw.trim(), ignoreCase = true) }
    }
}

enum class AvatarMood(val wireName: String, val label: String) {
    CALM("calm", "Calm"),
    CURIOUS("curious", "Curious"),
    HAPPY("happy", "Happy"),
    FOCUSED("focused", "Focused"),
    PROTECTIVE("protective", "Protective"),
    THINKING("thinking", "Thinking");

    companion object {
        fun fromWireOrNull(raw: String): AvatarMood? =
            entries.firstOrNull { it.wireName.equals(raw.trim(), ignoreCase = true) }
    }
}

enum class AvatarPalette(
    val wireName: String,
    val label: String,
    val primaryHex: Long,
    val secondaryHex: Long,
) {
    CYAN("cyan", "Cyan", 0xFF38BDF8, 0xFF0284C7),
    INDIGO("indigo", "Indigo", 0xFF818CF8, 0xFF4F46E5),
    AMBER("amber", "Amber", 0xFFF59E0B, 0xFFD97706),
    EMERALD("emerald", "Emerald", 0xFF34D399, 0xFF059669),
    ROSE("rose", "Rose", 0xFFFB7185, 0xFFE11D48),
    VIOLET("violet", "Violet", 0xFFC084FC, 0xFF9333EA);

    companion object {
        fun fromWireOrNull(raw: String): AvatarPalette? =
            entries.firstOrNull { it.wireName.equals(raw.trim(), ignoreCase = true) }
    }
}

enum class AvatarAura(val wireName: String, val label: String) {
    NONE("none", "None"),
    HALO("halo", "Halo"),
    SPARKS("sparks", "Sparks"),
    ORBIT("orbit", "Orbit"),
    GRID("grid", "Radar");

    companion object {
        fun fromWireOrNull(raw: String): AvatarAura? =
            entries.firstOrNull { it.wireName.equals(raw.trim(), ignoreCase = true) }
    }
}

data class AvatarState(
    val form: AvatarForm = AvatarForm.HUMAN_ANDRO,
    val hair: AvatarHairStyle = AvatarHairStyle.FLOWING,
    val attire: AvatarAttire = AvatarAttire.CLOAK,
    val mood: AvatarMood = AvatarMood.CALM,
    val palette: AvatarPalette = AvatarPalette.CYAN,
    val aura: AvatarAura = AvatarAura.HALO,
    val energy: Float = 0.6f,
    val aiControlEnabled: Boolean = true,
) {
    fun clamped(): AvatarState = copy(
        energy = energy.coerceIn(MIN_ENERGY, MAX_ENERGY),
    )

    companion object {
        const val MIN_ENERGY = 0.2f
        const val MAX_ENERGY = 1.0f
    }
}
