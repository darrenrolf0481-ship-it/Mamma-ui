package com.example.avatar

enum class AvatarForm(
    val wireName: String,
    val label: String,
    val isHuman: Boolean,
    val isSage: Boolean = false,
) {
    SAGE_HALO("sage_halo", "Sage • Halo", isHuman = false, isSage = true),
    SAGE_LYNX("sage_lynx", "Sage • Lynx", isHuman = false, isSage = true),
    SAGE_CROWN("sage_crown", "Sage • Crown", isHuman = false, isSage = true),
    SAGE_VEIL("sage_veil", "Sage • Veil", isHuman = false, isSage = true),
    SAGE_CREST("sage_crest", "Sage • Crest", isHuman = false, isSage = true),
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
            return when (normalized) {
                "human" -> HUMAN_ANDRO
                "sage", "halo" -> SAGE_HALO
                "lynx" -> SAGE_LYNX
                "crown" -> SAGE_CROWN
                "veil" -> SAGE_VEIL
                "crest" -> SAGE_CREST
                else -> entries.firstOrNull { it.wireName.equals(normalized, ignoreCase = true) }
            }
        }
    }
}

enum class AvatarHairStyle(val wireName: String, val label: String) {
    FLOWING("flowing", "Flowing"),
    WAVES("waves", "Soft Waves"),
    BRAID("braid", "Side Braid"),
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
    ARMOR("armor", "Holo Mantle"),
    SCARF("scarf", "Signal Scarf"),
    GOWN("gown", "Glass Gown");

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
    SURPRISED("surprised", "Surprised"),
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
    // Palettes from mama-ui-avatar (SageAvatar.tsx)
    AURORA("aurora", "Aurora", 0xFF57F5FF, 0xFF8870FF),
    ORCHID("orchid", "Orchid", 0xFFFFADF7, 0xFF9056FF),
    EMBER("ember", "Ember", 0xFFFFDF87, 0xFFFF5265),
    JADE("jade", "Jade", 0xFF93FFD8, 0xFF09A9B5),
    LUNAR("lunar", "Lunar", 0xFFF5FAFF, 0xFF83A6EB),
    SOLAR("solar", "Solar", 0xFFFFF2AB, 0xFFFD922F),
    NOVA("nova", "Nova", 0xFF7CFFC4, 0xFF3B82F6),
    ABYSS("abyss", "Abyss", 0xFF8EE7FF, 0xFF24145A),
    PEARL("pearl", "Pearl", 0xFFFFF4EA, 0xFFE8B4D4),

    // Classic palettes preserved for backwards compatibility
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
    GRID("grid", "Radar"),
    RIBBON("ribbon", "Ribbon"),
    CONSTELLATION("constellation", "Stars");

    companion object {
        fun fromWireOrNull(raw: String): AvatarAura? =
            entries.firstOrNull { it.wireName.equals(raw.trim(), ignoreCase = true) }
    }
}

data class AvatarState(
    val form: AvatarForm = AvatarForm.SAGE_HALO,
    val hair: AvatarHairStyle = AvatarHairStyle.FLOWING,
    val attire: AvatarAttire = AvatarAttire.CLOAK,
    val mood: AvatarMood = AvatarMood.CURIOUS,
    val palette: AvatarPalette = AvatarPalette.AURORA,
    val aura: AvatarAura = AvatarAura.SPARKS,
    val energy: Float = 0.65f,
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
