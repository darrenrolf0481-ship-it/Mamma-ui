package com.example

import com.example.avatar.AvatarAttire
import com.example.avatar.AvatarAura
import com.example.avatar.AvatarDirectiveParser
import com.example.avatar.AvatarEyeColor
import com.example.avatar.AvatarForm
import com.example.avatar.AvatarHairColor
import com.example.avatar.AvatarHairStyle
import com.example.avatar.AvatarMood
import com.example.avatar.AvatarPalette
import com.example.avatar.AvatarState
import com.example.avatar.AvatarStylePresets
import com.example.security.DiagnosticAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarDirectiveParserTest {

    @Test
    fun parsesFullDirectiveAndStripsTagFromReply() {
        val initial = AvatarState()
        val raw = "I'm feeling bright and ready to explore that idea with you!\n" +
            "[[avatar: form=star, mood=curious, palette=violet, aura=sparks, energy=0.85]]"

        val parsed = AvatarDirectiveParser.parseAndStrip(raw, initial)

        assertTrue(parsed.avatarChanged)
        assertEquals("I'm feeling bright and ready to explore that idea with you!", parsed.cleanReply)
        assertEquals(AvatarForm.STAR, parsed.updatedAvatar.form)
        assertEquals(AvatarMood.CURIOUS, parsed.updatedAvatar.mood)
        assertEquals(AvatarPalette.VIOLET, parsed.updatedAvatar.palette)
        assertEquals(AvatarAura.SPARKS, parsed.updatedAvatar.aura)
        assertEquals(0.85f, parsed.updatedAvatar.energy, 0.001f)
    }

    @Test
    fun parsesPartialUpdateClampsEnergyAndIgnoresUnknownFields() {
        val initial = AvatarState(
            form = AvatarForm.HEX,
            mood = AvatarMood.CALM,
            palette = AvatarPalette.EMERALD,
            aura = AvatarAura.GRID,
            energy = 0.5f,
        )
        val raw = "[[AVATAR: mood=protective; energy=9.5; form=invalid_shape; foo=bar]] Got your back."

        val parsed = AvatarDirectiveParser.parseAndStrip(raw, initial)

        assertTrue(parsed.avatarChanged)
        assertEquals("Got your back.", parsed.cleanReply)
        assertEquals(AvatarForm.HEX, parsed.updatedAvatar.form)
        assertEquals(AvatarMood.PROTECTIVE, parsed.updatedAvatar.mood)
        assertEquals(AvatarPalette.EMERALD, parsed.updatedAvatar.palette)
        assertEquals(AvatarAura.GRID, parsed.updatedAvatar.aura)
        assertEquals(AvatarState.MAX_ENERGY, parsed.updatedAvatar.energy, 0.001f)
    }

    @Test
    fun stripsTagWithoutMutatingStateWhenAiControlIsDisabled() {
        val locked = AvatarState(
            form = AvatarForm.ORB,
            mood = AvatarMood.CALM,
            palette = AvatarPalette.AMBER,
            aura = AvatarAura.HALO,
            energy = 0.4f,
            aiControlEnabled = false,
        )
        val raw = "Sure thing! [[avatar: form=star, mood=happy, palette=rose]]"

        val parsed = AvatarDirectiveParser.parseAndStrip(raw, locked)

        assertFalse(parsed.avatarChanged)
        assertEquals("Sure thing!", parsed.cleanReply)
        assertEquals(locked, parsed.updatedAvatar)
    }

    @Test
    fun parsesHumanBodyHairAttireAndAliases() {
        val initial = AvatarState()
        val raw = "Switching into battle-ready mode!\n" +
            "[[avatar: body=human_femme, hair=bun, outfit=armor, mood=protective, palette=rose, aura=orbit, energy=0.9]]"

        val parsed = AvatarDirectiveParser.parseAndStrip(raw, initial)

        assertTrue(parsed.avatarChanged)
        assertEquals("Switching into battle-ready mode!", parsed.cleanReply)
        assertEquals(AvatarForm.HUMAN_FEMME, parsed.updatedAvatar.form)
        assertTrue(parsed.updatedAvatar.form.isHuman)
        assertEquals(AvatarHairStyle.BUN, parsed.updatedAvatar.hair)
        assertEquals(AvatarAttire.ARMOR, parsed.updatedAvatar.attire)
        assertEquals(AvatarMood.PROTECTIVE, parsed.updatedAvatar.mood)
        assertEquals(AvatarPalette.ROSE, parsed.updatedAvatar.palette)
        assertEquals(AvatarAura.ORBIT, parsed.updatedAvatar.aura)
        assertEquals(0.9f, parsed.updatedAvatar.energy, 0.001f)

        val aliasParsed = AvatarDirectiveParser.parseAndStrip(
            "Back to default human. [[avatar: form=human, hairstyle=spiked, clothes=jacket]]",
            parsed.updatedAvatar,
        )
        assertTrue(aliasParsed.avatarChanged)
        assertEquals("Back to default human.", aliasParsed.cleanReply)
        assertEquals(AvatarForm.HUMAN_ANDRO, aliasParsed.updatedAvatar.form)
        assertEquals(AvatarHairStyle.SPIKED, aliasParsed.updatedAvatar.hair)
        assertEquals(AvatarAttire.JACKET, aliasParsed.updatedAvatar.attire)
    }

    @Test
    fun parsesHairAndEyeColorAndIgnoresUnknownColors() {
        val initial = AvatarState(
            form = AvatarForm.HUMAN_FEMME,
            hair = AvatarHairStyle.WAVES,
            hairColor = AvatarHairColor.BLONDE,
            eyeColor = AvatarEyeColor.BLUE,
        )
        val parsed = AvatarDirectiveParser.parseAndStrip(
            "New look. [[avatar: haircolor=auburn, eyecolor=green, hair=braid]]",
            initial,
        )
        assertTrue(parsed.avatarChanged)
        assertEquals("New look.", parsed.cleanReply)
        assertEquals(AvatarHairColor.AUBURN, parsed.updatedAvatar.hairColor)
        assertEquals(AvatarEyeColor.GREEN, parsed.updatedAvatar.eyeColor)
        assertEquals(AvatarHairStyle.BRAID, parsed.updatedAvatar.hair)
        assertEquals(AvatarForm.HUMAN_FEMME, parsed.updatedAvatar.form)

        val aliased = AvatarDirectiveParser.parseAndStrip(
            "[[avatar: hair_color=black, eyes=grey]]",
            parsed.updatedAvatar,
        )
        assertEquals(AvatarHairColor.RAVEN, aliased.updatedAvatar.hairColor)
        assertEquals(AvatarEyeColor.GRAY, aliased.updatedAvatar.eyeColor)

        val ignored = AvatarDirectiveParser.parseAndStrip(
            "[[avatar: haircolor=neon, eyecolor=laser]]",
            aliased.updatedAvatar,
        )
        assertFalse(ignored.avatarChanged)
        assertEquals(AvatarHairColor.RAVEN, ignored.updatedAvatar.hairColor)
        assertEquals(AvatarEyeColor.GRAY, ignored.updatedAvatar.eyeColor)
    }

    @Test
    fun leavesReplyUntouchedWhenNoDirectivePresent() {
        val initial = AvatarState()
        val parsed = AvatarDirectiveParser.parseAndStrip("Hello there.", initial)
        assertFalse(parsed.avatarChanged)
        assertEquals("Hello there.", parsed.cleanReply)
        assertEquals(initial, parsed.updatedAvatar)
        assertEquals(DiagnosticAction.AVATAR_UPDATE, DiagnosticAction.fromCodeOrNull("avatar_update"))
    }

    @Test
    fun formatAndInteractiveDirectiveRoundTripPreservesManualLock() {
        val locked = AvatarState(
            form = AvatarForm.HUMAN_ANDRO,
            hair = AvatarHairStyle.FLOWING,
            attire = AvatarAttire.CLOAK,
            mood = AvatarMood.CALM,
            palette = AvatarPalette.CYAN,
            aura = AvatarAura.HALO,
            energy = 0.6f,
            aiControlEnabled = false,
        )

        val bareApplied = AvatarDirectiveParser.applyInteractiveDirective(
            rawDirective = "form=human_cyber, palette=violet, mood=focused, attire=jacket",
            current = locked,
        )
        assertTrue(bareApplied.avatarChanged)
        assertEquals(AvatarForm.HUMAN_CYBER, bareApplied.updatedAvatar.form)
        assertEquals(AvatarPalette.VIOLET, bareApplied.updatedAvatar.palette)
        assertEquals(AvatarMood.FOCUSED, bareApplied.updatedAvatar.mood)
        assertEquals(AvatarAttire.JACKET, bareApplied.updatedAvatar.attire)
        assertFalse(bareApplied.updatedAvatar.aiControlEnabled)

        val formatted = AvatarDirectiveParser.formatDirective(bareApplied.updatedAvatar)
        assertTrue(formatted.startsWith("[[avatar:"))
        assertTrue(formatted.contains("form=human_cyber"))
        assertTrue(formatted.contains("palette=violet"))
        assertTrue(formatted.contains("mood=focused"))

        val roundTripped = AvatarDirectiveParser.parseAndStrip(formatted, AvatarState())
        assertEquals(bareApplied.updatedAvatar.copy(aiControlEnabled = true), roundTripped.updatedAvatar)
    }

    @Test
    fun stylePresetsApplyAllHumanFormsAndPreserveAiFlag() {
        assertTrue(AvatarStylePresets.ALL.size >= 4)
        assertTrue(AvatarStylePresets.ALL.all { it.form.isHuman })
        val baseLocked = AvatarState(aiControlEnabled = false)
        AvatarStylePresets.ALL.forEach { preset ->
            val applied = preset.applyTo(baseLocked)
            assertEquals(preset.form, applied.form)
            assertEquals(preset.palette, applied.palette)
            assertEquals(preset.mood, applied.mood)
            assertEquals(preset.hairColor, applied.hairColor)
            assertEquals(preset.eyeColor, applied.eyeColor)
            assertFalse(applied.aiControlEnabled)
        }
    }

    @Test
    fun parsesSageVisorFormsPalettesAndSurprisedExpression() {
        val def = AvatarState()
        assertEquals(AvatarForm.MAMA_PORTRAIT, def.form)
        assertEquals(AvatarPalette.AURORA, def.palette)
        assertEquals(0.65f, def.energy, 0.001f)

        val parsed = AvatarDirectiveParser.parseAndStrip(
            "Whoa, I just spotted that! [[avatar: form=lynx, expression=surprised, palette=ember, energy=0.8]]",
            def,
        )
        assertTrue(parsed.avatarChanged)
        assertEquals("Whoa, I just spotted that!", parsed.cleanReply)
        assertEquals(AvatarForm.SAGE_LYNX, parsed.updatedAvatar.form)
        assertTrue(parsed.updatedAvatar.form.isSage)
        assertEquals(AvatarMood.SURPRISED, parsed.updatedAvatar.mood)
        assertEquals(AvatarPalette.EMBER, parsed.updatedAvatar.palette)
        assertEquals(0.8f, parsed.updatedAvatar.energy, 0.001f)

        val crownParsed = AvatarDirectiveParser.parseAndStrip(
            "Feeling royal. [[avatar: form=sage_crown, palette=solar]]",
            parsed.updatedAvatar,
        )
        assertEquals(AvatarForm.SAGE_CROWN, crownParsed.updatedAvatar.form)
        assertEquals(AvatarPalette.SOLAR, crownParsed.updatedAvatar.palette)

        val veilParsed = AvatarDirectiveParser.parseAndStrip(
            "Softer. [[avatar: form=veil, hair=waves, outfit=gown, palette=pearl, aura=ribbon, energy=0.5]]",
            crownParsed.updatedAvatar,
        )
        assertEquals(AvatarForm.SAGE_VEIL, veilParsed.updatedAvatar.form)
        assertEquals(AvatarHairStyle.WAVES, veilParsed.updatedAvatar.hair)
        assertEquals(AvatarAttire.GOWN, veilParsed.updatedAvatar.attire)
        assertEquals(AvatarPalette.PEARL, veilParsed.updatedAvatar.palette)
        assertEquals(AvatarAura.RIBBON, veilParsed.updatedAvatar.aura)

        val crestParsed = AvatarDirectiveParser.parseAndStrip(
            "Night watch. [[avatar: form=sage_crest, palette=abyss, effect=constellation]]",
            veilParsed.updatedAvatar,
        )
        assertEquals(AvatarForm.SAGE_CREST, crestParsed.updatedAvatar.form)
        assertEquals(AvatarPalette.ABYSS, crestParsed.updatedAvatar.palette)
        assertEquals(AvatarAura.CONSTELLATION, crestParsed.updatedAvatar.aura)
    }
}

