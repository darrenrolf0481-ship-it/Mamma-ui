package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.avatar.AvatarAttire
import com.example.avatar.AvatarAura
import com.example.avatar.AvatarForm
import com.example.avatar.AvatarHairStyle
import com.example.avatar.AvatarMood
import com.example.avatar.AvatarPalette
import com.example.avatar.AvatarState
import com.example.ui.theme.EmeraldOk
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AvatarCustomizerDialog(
    initialState: AvatarState,
    onDismiss: () -> Unit,
    onSave: (AvatarState) -> Unit,
) {
    var formName by rememberSaveable { mutableStateOf(initialState.form.wireName) }
    var hairName by rememberSaveable { mutableStateOf(initialState.hair.wireName) }
    var attireName by rememberSaveable { mutableStateOf(initialState.attire.wireName) }
    var moodName by rememberSaveable { mutableStateOf(initialState.mood.wireName) }
    var paletteName by rememberSaveable { mutableStateOf(initialState.palette.wireName) }
    var auraName by rememberSaveable { mutableStateOf(initialState.aura.wireName) }
    var energy by rememberSaveable { mutableFloatStateOf(initialState.energy) }
    var aiControlEnabled by rememberSaveable { mutableStateOf(initialState.aiControlEnabled) }

    val defaultAvatar = AvatarState()
    val draftState = AvatarState(
        form = AvatarForm.fromWireOrNull(formName) ?: defaultAvatar.form,
        hair = AvatarHairStyle.fromWireOrNull(hairName) ?: defaultAvatar.hair,
        hairColor = initialState.hairColor,
        eyeColor = initialState.eyeColor,
        attire = AvatarAttire.fromWireOrNull(attireName) ?: defaultAvatar.attire,
        mood = AvatarMood.fromWireOrNull(moodName) ?: defaultAvatar.mood,
        palette = AvatarPalette.fromWireOrNull(paletteName) ?: defaultAvatar.palette,
        aura = AvatarAura.fromWireOrNull(auraName) ?: defaultAvatar.aura,
        energy = energy,
        aiControlEnabled = aiControlEnabled,
    ).clamped()

    val sageForms = AvatarForm.entries.filter { it.isSage }
    val humanForms = AvatarForm.entries.filter { it.isHuman }
    val abstractForms = AvatarForm.entries.filter { !it.isHuman && !it.isSage }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.avatar_studio_title))
                Text(
                    text = if (aiControlEnabled) {
                        stringResource(R.string.avatar_studio_ai_active)
                    } else {
                        stringResource(R.string.avatar_studio_manual_lock)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (aiControlEnabled) EmeraldOk else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Illuminated Avatar Showcase Stage
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, Color(draftState.palette.primaryHex).copy(alpha = 0.40f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        Color(draftState.palette.primaryHex).copy(alpha = 0.20f),
                                        Color(draftState.palette.secondaryHex).copy(alpha = 0.08f),
                                        Color.Transparent,
                                    )
                                )
                            )
                            .padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CompanionAvatar(
                            state = draftState,
                            size = 156.dp,
                            modifier = Modifier.testTag("avatar_studio_preview"),
                        )
                        Text(
                            text = if (draftState.form.isHuman) {
                                "${draftState.form.label} • ${draftState.hair.label} • ${draftState.attire.label}"
                            } else {
                                "${draftState.form.label} • ${draftState.mood.label} • ${draftState.aura.label}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // AI Control Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = stringResource(R.string.avatar_ai_control_label),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(R.string.avatar_ai_control_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = aiControlEnabled,
                        onCheckedChange = { aiControlEnabled = it },
                        modifier = Modifier.testTag("avatar_ai_control_switch"),
                    )
                }

                // MAMA Sage Portrait Headpieces (from mama-ui-avatar)
                Text(
                    text = "MAMA SAGE PORTRAIT",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    sageForms.forEach { form ->
                        FilterChip(
                            selected = draftState.form == form,
                            onClick = { formName = form.wireName },
                            label = { Text(form.label) },
                            modifier = Modifier.testTag("avatar_form_${form.wireName}"),
                        )
                    }
                }

                // Human Body Design Forms
                Text(
                    text = "HUMAN BODY DESIGN",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    humanForms.forEach { form ->
                        FilterChip(
                            selected = draftState.form == form,
                            onClick = { formName = form.wireName },
                            label = { Text(form.label) },
                            modifier = Modifier.testTag("avatar_form_${form.wireName}"),
                        )
                    }
                }

                // Hair & Attire options when a human body form is selected
                if (draftState.form.isHuman) {
                    Text(
                        text = "HAIR STYLE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AvatarHairStyle.entries.forEach { hair ->
                            FilterChip(
                                selected = draftState.hair == hair,
                                onClick = { hairName = hair.wireName },
                                label = { Text(hair.label) },
                                modifier = Modifier.testTag("avatar_hair_${hair.wireName}"),
                            )
                        }
                    }

                    Text(
                        text = "ATTIRE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AvatarAttire.entries.forEach { attire ->
                            FilterChip(
                                selected = draftState.attire == attire,
                                onClick = { attireName = attire.wireName },
                                label = { Text(attire.label) },
                                modifier = Modifier.testTag("avatar_attire_${attire.wireName}"),
                            )
                        }
                    }
                }

                // Abstract / Geometric Forms
                Text(
                    text = "GEOMETRIC FORMS",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    abstractForms.forEach { form ->
                        FilterChip(
                            selected = draftState.form == form,
                            onClick = { formName = form.wireName },
                            label = { Text(form.label) },
                            modifier = Modifier.testTag("avatar_form_${form.wireName}"),
                        )
                    }
                }

                // Expression / Mood selector
                Text(
                    text = "EXPRESSION",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AvatarMood.entries.forEach { mood ->
                        FilterChip(
                            selected = draftState.mood == mood,
                            onClick = { moodName = mood.wireName },
                            label = { Text(mood.label) },
                            modifier = Modifier.testTag("avatar_mood_${mood.wireName}"),
                        )
                    }
                }

                // Palette swatches (gradient discs supporting all 12 palettes cleanly)
                Text(
                    text = "PALETTE • ${draftState.palette.label.uppercase()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AvatarPalette.entries.forEach { pal ->
                        val selected = draftState.palette == pal
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(Color(pal.primaryHex), Color(pal.secondaryHex))
                                    )
                                )
                                .clickable(role = Role.Button) { paletteName = pal.wireName }
                                .semantics { contentDescription = "${pal.label} palette" }
                                .testTag("avatar_palette_${pal.wireName}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(Color.White),
                                )
                            }
                        }
                    }
                }

                // Aura selector
                Text(
                    text = "AURA",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AvatarAura.entries.forEach { aura ->
                        FilterChip(
                            selected = draftState.aura == aura,
                            onClick = { auraName = aura.wireName },
                            label = { Text(aura.label) },
                            modifier = Modifier.testTag("avatar_aura_${aura.wireName}"),
                        )
                    }
                }

                // Energy slider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "ENERGY",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "${(energy * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Slider(
                    value = energy,
                    onValueChange = { energy = it },
                    valueRange = AvatarState.MIN_ENERGY..AvatarState.MAX_ENERGY,
                    modifier = Modifier.testTag("avatar_energy_slider"),
                )

                Spacer(Modifier.height(2.dp))
                TextButton(
                    onClick = {
                        val def = AvatarState()
                        formName = def.form.wireName
                        hairName = def.hair.wireName
                        attireName = def.attire.wireName
                        moodName = def.mood.wireName
                        paletteName = def.palette.wireName
                        auraName = def.aura.wireName
                        energy = def.energy
                        aiControlEnabled = def.aiControlEnabled
                    },
                    modifier = Modifier.testTag("avatar_reset_button"),
                ) {
                    Text(stringResource(R.string.avatar_reset_default))
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(draftState) },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("avatar_save_button"),
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
