package com.example.avatar

data class ParsedAvatarReply(
    val cleanReply: String,
    val updatedAvatar: AvatarState,
    val avatarChanged: Boolean,
)

/**
 * Parses and strips optional AI avatar directives of the form:
 * [[avatar: form=human_femme, hair=flowing, haircolor=chestnut, eyecolor=hazel, attire=cloak, mood=curious, palette=indigo, aura=orbit, energy=0.8]]
 *
 * Invalid or unrecognized attributes are ignored safely so untrusted model text
 * can never break avatar state or UI rendering.
 */
object AvatarDirectiveParser {

    private val directiveRegex = Regex(
        pattern = "\\[\\[\\s*avatar\\s*:\\s*([^\\]]+)\\]\\]",
        option = RegexOption.IGNORE_CASE,
    )

    fun buildSystemPromptInstructions(current: AvatarState): String = buildString {
        appendLine("Live Avatar Control:")
        appendLine(
            "You control your animated chat avatar (current: form=${current.form.wireName}, " +
                "hair=${current.hair.wireName}, haircolor=${current.hairColor.wireName}, " +
                "eyecolor=${current.eyeColor.wireName}, attire=${current.attire.wireName}, " +
                "mood=${current.mood.wireName}, palette=${current.palette.wireName}, " +
                "aura=${current.aura.wireName}, energy=${"%.2f".format(java.util.Locale.US, current.energy)})."
        )
        appendLine(
            "Whenever you want to shift your expression, human body style, or abstract form to match the conversation " +
                "or when the user asks you to change how you look, include ONE tag at the end of your reply:"
        )
        appendLine(
            "[[avatar: form=mama_portrait|sage_halo|sage_lynx|sage_crown|sage_veil|sage_crest|human_femme|human_masc|human_andro|human_cyber|crystal|orb|star|hex|pulse_ring, " +
                "hair=flowing|waves|braid|bob|spiked|bun|short, " +
                "haircolor=raven|espresso|chestnut|auburn|copper|honey|blonde|platinum|silver|ink, " +
                "eyecolor=brown|hazel|amber|green|blue|gray|violet, " +
                "attire=cloak|jacket|tunic|armor|scarf|gown, " +
                "mood=calm|curious|happy|focused|surprised|protective|thinking, " +
                "palette=aurora|orchid|ember|jade|lunar|solar|nova|abyss|pearl|cyan|indigo|amber|emerald|rose|violet, " +
                "aura=none|halo|sparks|orbit|grid|ribbon|constellation, energy=0.2..1.0]]"
        )
        appendLine("Include only the fields you want to change. The app hides this tag from the visible chat message.")
    }.trim()

    fun parseAndStrip(
        rawReply: String,
        current: AvatarState,
    ): ParsedAvatarReply {
        val matches = directiveRegex.findAll(rawReply).toList()
        if (matches.isEmpty()) {
            return ParsedAvatarReply(
                cleanReply = rawReply.trim(),
                updatedAvatar = current,
                avatarChanged = false,
            )
        }

        // Always strip avatar tags from visible chat text even if AI control is paused
        val cleaned = directiveRegex.replace(rawReply, "")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

        if (!current.aiControlEnabled) {
            return ParsedAvatarReply(
                cleanReply = cleaned.ifEmpty { rawReply.trim() },
                updatedAvatar = current,
                avatarChanged = false,
            )
        }

        var next = current
        for (match in matches) {
            val payload = match.groupValues.getOrNull(1).orEmpty()
            val pairs = payload.split(',', ';')
            for (pair in pairs) {
                val eqIdx = pair.indexOf('=')
                if (eqIdx <= 0) continue
                val key = pair.substring(0, eqIdx).trim().lowercase()
                val value = pair.substring(eqIdx + 1).trim()
                if (value.isEmpty()) continue

                next = when (key) {
                    "form", "shape", "body" -> AvatarForm.fromWireOrNull(value)?.let { next.copy(form = it) } ?: next
                    "hair", "hairstyle" -> AvatarHairStyle.fromWireOrNull(value)?.let { next.copy(hair = it) } ?: next
                    "haircolor", "hair_color", "haircolour" ->
                        AvatarHairColor.fromWireOrNull(value)?.let { next.copy(hairColor = it) } ?: next
                    "eyecolor", "eye_color", "eyecolour", "eye", "eyes" ->
                        AvatarEyeColor.fromWireOrNull(value)?.let { next.copy(eyeColor = it) } ?: next
                    "attire", "outfit", "clothes" -> AvatarAttire.fromWireOrNull(value)?.let { next.copy(attire = it) } ?: next
                    "mood", "expression" -> AvatarMood.fromWireOrNull(value)?.let { next.copy(mood = it) } ?: next
                    "palette", "color", "colour" -> AvatarPalette.fromWireOrNull(value)?.let { next.copy(palette = it) } ?: next
                    "aura", "effect" -> AvatarAura.fromWireOrNull(value)?.let { next.copy(aura = it) } ?: next
                    "energy", "intensity" -> value.toFloatOrNull()?.let { parsed ->
                        if (parsed.isFinite()) {
                            next.copy(energy = parsed.coerceIn(AvatarState.MIN_ENERGY, AvatarState.MAX_ENERGY))
                        } else {
                            next
                        }
                    } ?: next
                    else -> next
                }
            }
        }

        val normalizedNext = next.clamped()
        return ParsedAvatarReply(
            cleanReply = cleaned.ifEmpty { "Avatar updated." },
            updatedAvatar = normalizedNext,
            avatarChanged = normalizedNext != current,
        )
    }

    /**
     * Formats an [AvatarState] into the canonical AI directive tag used in chat replies
     * and the interactive Avatar Settings Sheet.
     */
    fun formatDirective(state: AvatarState): String {
        val clamped = state.clamped()
        return "[[avatar: form=${clamped.form.wireName}, hair=${clamped.hair.wireName}, " +
            "haircolor=${clamped.hairColor.wireName}, eyecolor=${clamped.eyeColor.wireName}, " +
            "attire=${clamped.attire.wireName}, palette=${clamped.palette.wireName}, " +
            "mood=${clamped.mood.wireName}, aura=${clamped.aura.wireName}, " +
            "energy=${"%.2f".format(java.util.Locale.US, clamped.energy)}]]"
    }

    /**
     * Applies a user- or AI-authored directive snippet inside the interactive Avatar Settings Sheet.
     * Accepts either a full `[[avatar: ...]]` tag or bare `key=value` pairs (e.g.
     * `form=human_cyber, palette=violet, mood=focused`). Temporarily parses against an enabled
     * copy so users can test directives live while preserving their actual `aiControlEnabled` flag.
     */
    fun applyInteractiveDirective(
        rawDirective: String,
        current: AvatarState,
    ): ParsedAvatarReply {
        val trimmed = rawDirective.trim()
        if (trimmed.isEmpty()) {
            return ParsedAvatarReply(
                cleanReply = "",
                updatedAvatar = current,
                avatarChanged = false,
            )
        }
        val wrapped = if (directiveRegex.containsMatchIn(trimmed)) {
            trimmed
        } else {
            "[[avatar: $trimmed]]"
        }
        val parsed = parseAndStrip(
            rawReply = wrapped,
            current = current.copy(aiControlEnabled = true),
        )
        val restored = parsed.updatedAvatar.copy(aiControlEnabled = current.aiControlEnabled)
        return parsed.copy(
            updatedAvatar = restored,
            avatarChanged = restored != current,
        )
    }
}

