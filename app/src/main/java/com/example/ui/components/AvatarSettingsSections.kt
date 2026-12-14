package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aistudio.mamacompanion.kxtrmv.R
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
import com.example.avatar.AvatarStylePreset
import com.example.avatar.AvatarStylePresets
import com.example.ui.theme.EmeraldOk
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AvatarBodyStyleSection(
    draftState: AvatarState,
    accentColor: Color,
    onSelectPreset: (AvatarStylePreset) -> Unit,
    onSelectForm: (AvatarForm) -> Unit,
    onSelectHair: (AvatarHairStyle) -> Unit,
    onSelectHairColor: (AvatarHairColor) -> Unit,
    onSelectEyeColor: (AvatarEyeColor) -> Unit,
    onSelectAttire: (AvatarAttire) -> Unit,
) {
    val sageForms = remember { AvatarForm.entries.filter { it.isSage } }
    val humanForms = remember { AvatarForm.entries.filter { it.isHuman } }
    val abstractForms = remember { AvatarForm.entries.filter { !it.isHuman && !it.isSage } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Quick curated looks
        Text(
            text = stringResource(R.string.avatar_sheet_presets_label),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 4.dp),
        ) {
            items(AvatarStylePresets.ALL, key = { it.id }) { preset ->
                val isMatch = draftState.form == preset.form &&
                    draftState.palette == preset.palette &&
                    draftState.mood == preset.mood
                Surface(
                    onClick = { onSelectPreset(preset) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (isMatch) {
                        Color(preset.palette.primaryHex).copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    },
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isMatch) {
                            Color(preset.palette.primaryHex).copy(alpha = 0.75f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                    ),
                    modifier = Modifier.testTag("avatar_preset_${preset.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CompanionAvatar(
                            animated = false,
                            state = preset.applyTo(draftState),
                            size = 38.dp,
                        )
                        Column {
                            Text(
                                text = preset.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = preset.tagline,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // MAMA Sage Portrait Headpieces (from mama-ui-avatar)
        Text(
            text = "MAMA SAGE PORTRAIT",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = 3,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            sageForms.forEach { form ->
                val selected = draftState.form == form
                val shortName = form.label.substringAfter("•").trim()
                Surface(
                    onClick = { onSelectForm(form) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) {
                        accentColor.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.50f)
                    },
                    border = BorderStroke(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) accentColor else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("avatar_form_${form.wireName}"),
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CompanionAvatar(
                            animated = false,
                            state = draftState.copy(form = form),
                            size = 46.dp,
                        )
                        Text(
                            text = shortName,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // 2x2 Visual Human Body Styles Grid
        Text(
            text = stringResource(R.string.avatar_sheet_human_styles_label),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        humanForms.chunked(2).forEach { rowForms ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowForms.forEach { form ->
                    val selected = draftState.form == form
                    val shortName = form.label.substringAfter("•").trim()
                    Surface(
                        onClick = { onSelectForm(form) },
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) {
                            accentColor.copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.50f)
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) accentColor else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("avatar_form_${form.wireName}"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CompanionAvatar(
                                animated = false,
                                state = draftState.copy(form = form),
                                size = 48.dp,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = shortName,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "Human",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = accentColor,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Hair & Attire selectors when human body form is active
        if (draftState.form.isHuman) {
            Text(
                text = stringResource(R.string.avatar_sheet_hair_label),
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
                        onClick = { onSelectHair(hair) },
                        label = { Text(hair.label) },
                        modifier = Modifier.testTag("avatar_hair_${hair.wireName}"),
                    )
                }
            }

            PortraitColorSwatches(
                title = stringResource(R.string.avatar_sheet_hair_color_label),
                options = AvatarHairColor.entries.map { swatchOf(it.wireName, it.label, Color(it.midHex)) },
                selectedWire = draftState.hairColor.wireName,
                tagPrefix = "avatar_hair_color",
                onSelect = { wire -> AvatarHairColor.fromWireOrNull(wire)?.let(onSelectHairColor) },
            )
            PortraitColorSwatches(
                title = stringResource(R.string.avatar_sheet_eye_color_label),
                options = AvatarEyeColor.entries.map { swatchOf(it.wireName, it.label, Color(it.irisHex)) },
                selectedWire = draftState.eyeColor.wireName,
                tagPrefix = "avatar_eye_color",
                onSelect = { wire -> AvatarEyeColor.fromWireOrNull(wire)?.let(onSelectEyeColor) },
            )

            Text(
                text = stringResource(R.string.avatar_sheet_attire_label),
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
                        onClick = { onSelectAttire(attire) },
                        label = { Text(attire.label) },
                        modifier = Modifier.testTag("avatar_attire_${attire.wireName}"),
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Abstract / Geometric alternative forms
        Text(
            text = stringResource(R.string.avatar_sheet_geometric_label),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            abstractForms.forEach { form ->
                FilterChip(
                    selected = draftState.form == form,
                    onClick = { onSelectForm(form) },
                    label = { Text(form.label) },
                    modifier = Modifier.testTag("avatar_form_${form.wireName}"),
                )
            }
        }
    }
}

private data class PortraitSwatch(
    val wireName: String,
    val label: String,
    val color: Color,
)

private fun swatchOf(wireName: String, label: String, color: Color): PortraitSwatch =
    PortraitSwatch(wireName, label, color)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PortraitColorSwatches(
    title: String,
    options: List<PortraitSwatch>,
    selectedWire: String,
    tagPrefix: String,
    onSelect: (String) -> Unit,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.secondary,
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { swatch ->
            val selected = swatch.wireName == selectedWire
            val luminance = swatch.color.red * 0.299f + swatch.color.green * 0.587f + swatch.color.blue * 0.114f
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .width(52.dp)
                    .testTag("${tagPrefix}_${swatch.wireName}"),
            ) {
                Surface(
                    onClick = { onSelect(swatch.wireName) },
                    shape = CircleShape,
                    color = swatch.color,
                    border = BorderStroke(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline
                        },
                    ),
                    modifier = Modifier.size(32.dp),
                ) {
                    if (selected) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = if (luminance > 0.62f) Color(0xFF1A140F) else Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                Text(
                    text = swatch.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AvatarColorsAuraSection(
    draftState: AvatarState,
    accentColor: Color,
    onSelectHairColor: (AvatarHairColor) -> Unit,
    onSelectEyeColor: (AvatarEyeColor) -> Unit,
    onSelectPalette: (AvatarPalette) -> Unit,
    onSelectAura: (AvatarAura) -> Unit,
    onChangeEnergy: (Float) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.avatar_sheet_portrait_colors_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PortraitColorSwatches(
            title = stringResource(R.string.avatar_sheet_hair_color_label),
            options = AvatarHairColor.entries.map { swatchOf(it.wireName, it.label, Color(it.midHex)) },
            selectedWire = draftState.hairColor.wireName,
            tagPrefix = "avatar_hair_color",
            onSelect = { wire -> AvatarHairColor.fromWireOrNull(wire)?.let(onSelectHairColor) },
        )
        PortraitColorSwatches(
            title = stringResource(R.string.avatar_sheet_eye_color_label),
            options = AvatarEyeColor.entries.map { swatchOf(it.wireName, it.label, Color(it.irisHex)) },
            selectedWire = draftState.eyeColor.wireName,
            tagPrefix = "avatar_eye_color",
            onSelect = { wire -> AvatarEyeColor.fromWireOrNull(wire)?.let(onSelectEyeColor) },
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Text(
            text = stringResource(R.string.avatar_sheet_palettes_label),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )

        AvatarPalette.entries.chunked(3).forEach { rowPalettes ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowPalettes.forEach { pal ->
                    val selected = draftState.palette == pal
                    val primarySwatch = Color(pal.primaryHex)
                    val secondarySwatch = Color(pal.secondaryHex)
                    Surface(
                        onClick = { onSelectPalette(pal) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) {
                            primarySwatch.copy(alpha = 0.18f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.50f)
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) primarySwatch else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("avatar_palette_${pal.wireName}"),
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(primarySwatch, secondarySwatch)
                                        )
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            Text(
                                text = pal.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Text(
            text = stringResource(R.string.avatar_sheet_aura_label),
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
                    onClick = { onSelectAura(aura) },
                    label = { Text(aura.label) },
                    modifier = Modifier.testTag("avatar_aura_${aura.wireName}"),
                )
            }
        }

        // Motion energy slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "ANIMATION ENERGY",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "${(draftState.energy * 100f).roundToInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = accentColor,
            )
        }
        Slider(
            value = draftState.energy,
            onValueChange = onChangeEnergy,
            valueRange = AvatarState.MIN_ENERGY..AvatarState.MAX_ENERGY,
            modifier = Modifier.testTag("avatar_energy_slider"),
        )
    }
}

@Composable
internal fun AvatarMoodAndAiSection(
    draftState: AvatarState,
    accentColor: Color,
    isLlmReady: Boolean,
    onSelectMood: (AvatarMood) -> Unit,
    onToggleAiControl: (Boolean) -> Unit,
    onApplyDirectiveResult: (AvatarState) -> Unit,
    onAskAiToCustomize: (() -> Unit)?,
) {
    var directiveInput by rememberSaveable { mutableStateOf("") }
    var directiveStatus by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.avatar_sheet_moods_label),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )

        // 2x3 Visual Mood Expression Cards
        AvatarMood.entries.chunked(3).forEach { rowMoods ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowMoods.forEach { mood ->
                    val selected = draftState.mood == mood
                    Surface(
                        onClick = { onSelectMood(mood) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) {
                            accentColor.copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.50f)
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) accentColor else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("avatar_mood_${mood.wireName}"),
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CompanionAvatar(
                                animated = false,
                                state = draftState.copy(mood = mood),
                                size = 44.dp,
                            )
                            Text(
                                text = mood.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                repeat(3 - rowMoods.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // AI Control & Live Directive Panel
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = stringResource(R.string.avatar_ai_control_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.avatar_ai_control_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = draftState.aiControlEnabled,
                        onCheckedChange = onToggleAiControl,
                        modifier = Modifier.testTag("avatar_ai_control_switch"),
                    )
                }

                var advanced by rememberSaveable { mutableStateOf(false) }
                FilterChip(selected = advanced, onClick = { advanced = !advanced }, label = { Text("Advanced directives") })
                if (advanced) {
                    Text(
                        text = stringResource(R.string.avatar_sheet_ai_directive_title),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = AvatarDirectiveParser.formatDirective(draftState),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = accentColor,
                            modifier = Modifier
                                .padding(10.dp)
                                .testTag("avatar_live_directive_preview"),
                        )
                    }

                    // Interactive directive input to test or apply AI-formatted avatar overrides
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = directiveInput,
                            onValueChange = {
                                directiveInput = it
                                directiveStatus = null
                            },
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.avatar_sheet_ai_directive_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("avatar_directive_input"),
                        )
                        Button(
                            onClick = {
                                val parsed = AvatarDirectiveParser.applyInteractiveDirective(
                                    rawDirective = directiveInput,
                                    current = draftState,
                                )
                                if (parsed.avatarChanged) {
                                    onApplyDirectiveResult(parsed.updatedAvatar)
                                    directiveStatus = "Directive applied to preview."
                                    directiveInput = ""
                                } else {
                                    directiveStatus = "No recognized changes found (try form=human_cyber, palette=violet, mood=focused)."
                                }
                            },
                            enabled = directiveInput.isNotBlank(),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("avatar_directive_apply_button"),
                        ) {
                            Text(stringResource(R.string.avatar_sheet_apply_directive))
                        }
                    }

                    directiveStatus?.let { statusMsg ->
                        Text(
                            text = statusMsg,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (statusMsg.startsWith("Directive")) EmeraldOk else MaterialTheme.colorScheme.tertiary,
                        )
                    }

                }
                if (isLlmReady && onAskAiToCustomize != null) {
                    FilledTonalButton(
                        onClick = onAskAiToCustomize,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("avatar_ask_ai_restyle_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.avatar_sheet_ask_ai_button))
                    }
                }
            }
        }
    }
}
