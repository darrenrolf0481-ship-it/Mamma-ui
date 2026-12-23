package com.example.avatar

enum class AvatarForm(
    val wireName: String,
    val label: String,
    val isHuman: Boolean,
    val isSage: Boolean = false,
) {
    MAMA_PORTRAIT("mama_portrait", "Mama • Portrait", isHuman = true),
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
                "mama", "portrait", "mama_portrait" -> MAMA_PORTRAIT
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

enum class AvatarHairColor(
    val wireName: String,
    val label: String,
    val highlightHex: Long,
    val midHex: Long,
    val rootHex: Long,
) {
    RAVEN("raven", "Raven", 0xFF5C5368, 0xFF2A2430, 0xFF100E14),
    ESPRESSO("espresso", "Espresso", 0xFF7A4A32, 0xFF4A2C1C, 0xFF24140C),
    CHESTNUT("chestnut", "Chestnut", 0xFFC48858, 0xFF7A4A28, 0xFF3E2414),
    AUBURN("auburn", "Auburn", 0xFFD47858, 0xFF8E3B28, 0xFF4A1E14),
    COPPER("copper", "Copper", 0xFFF0A06A, 0xFFC4622D, 0xFF6E3014),
    HONEY("honey", "Honey", 0xFFF0D090, 0xFFC4923E, 0xFF7A5418),
    BLONDE("blonde", "Blonde", 0xFFF8E8B8, 0xFFE2C06A, 0xFFA8843C),
    PLATINUM("platinum", "Platinum", 0xFFFBF7F0, 0xFFE6DCC8, 0xFFB0A48E),
    SILVER("silver", "Silver", 0xFFF4F7FA, 0xFFC5CCD4, 0xFF6E7884),
    INK("ink", "Ink", 0xFF5A7094, 0xFF2C3A52, 0xFF141A24);

    companion object {
        fun fromWireOrNull(raw: String): AvatarHairColor? {
            val normalized = raw.trim().lowercase()
            return when (normalized) {
                "black", "jet" -> RAVEN
                "brown", "brunette" -> CHESTNUT
                "dark_brown", "darkbrown" -> ESPRESSO
                "red", "redhead" -> AUBURN
                "ginger" -> COPPER
                "gold", "golden" -> HONEY
                "white" -> PLATINUM
                "grey", "gray" -> SILVER
                "blue", "blueblack", "blue_black" -> INK
                else -> entries.firstOrNull { it.wireName.equals(normalized, ignoreCase = true) }
            }
        }
    }
}

enum class AvatarEyeColor(
    val wireName: String,
    val label: String,
    val lightHex: Long,
    val irisHex: Long,
    val limbalHex: Long,
    val pupilRatio: Float,
) {
    BROWN("brown", "Brown", 0xFFA56B3C, 0xFF6B3E1E, 0xFF2C160C, 0.46f),
    HAZEL("hazel", "Hazel", 0xFFC6B06A, 0xFF6E8A3C, 0xFF2E3A18, 0.42f),
    AMBER("amber", "Amber", 0xFFFFE09A, 0xFFE09A28, 0xFF8A4E0C, 0.40f),
    GREEN("green", "Green", 0xFFC6E6A0, 0xFF3D8C48, 0xFF16381C, 0.40f),
    BLUE("blue", "Blue", 0xFFD2E8FA, 0xFF3D7EC8, 0xFF16325C, 0.38f),
    GRAY("gray", "Gray", 0xFFE4E8EE, 0xFF8A94A4, 0xFF3A4452, 0.40f),
    VIOLET("violet", "Violet", 0xFFE4D0F6, 0xFF7A48B4, 0xFF321848, 0.40f);

    companion object {
        fun fromWireOrNull(raw: String): AvatarEyeColor? {
            val normalized = raw.trim().lowercase()
            return when (normalized) {
                "grey" -> GRAY
                "gold", "golden" -> AMBER
                "honey" -> HAZEL
                else -> entries.firstOrNull { it.wireName.equals(normalized, ignoreCase = true) }
            }
        }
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
    val form: AvatarForm = AvatarForm.MAMA_PORTRAIT,
    val hair: AvatarHairStyle = AvatarHairStyle.FLOWING,
    val attire: AvatarAttire = AvatarAttire.CLOAK,
    val mood: AvatarMood = AvatarMood.CURIOUS,
    val palette: AvatarPalette = AvatarPalette.AURORA,
    val aura: AvatarAura = AvatarAura.SPARKS,
    val energy: Float = 0.65f,
    val aiControlEnabled: Boolean = true,
    val hairColor: AvatarHairColor = AvatarHairColor.CHESTNUT,
    val eyeColor: AvatarEyeColor = AvatarEyeColor.HAZEL,
) {
    fun clamped(): AvatarState = copy(
        energy = energy.coerceIn(MIN_ENERGY, MAX_ENERGY),
    )

    companion object {
        const val MIN_ENERGY = 0.2f
        const val MAX_ENERGY = 1.0f
    }
}
