package com.example.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.platform.LocalConfiguration
import com.example.avatar.AvatarDirectiveParser
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AssistChip
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.avatar.AvatarAttire
import com.example.avatar.AvatarAura
import com.example.avatar.AvatarEyeColor
import com.example.avatar.AvatarForm
import com.example.avatar.AvatarHairColor
import com.example.avatar.AvatarHairStyle
import com.example.avatar.AvatarMood
import com.example.avatar.AvatarPalette
import com.example.avatar.AvatarReactionEvent
import com.example.avatar.AvatarReactionType
import com.example.avatar.AvatarState
import com.example.ui.theme.EmeraldOk

data class FavoriteLooks(val looks: List<String>, val save: (List<String>) -> Unit)
val LocalLooks = androidx.compose.runtime.compositionLocalOf { FavoriteLooks(emptyList()) {} }

private enum class AvatarSheetTab(
    val labelRes: Int,
    val icon: ImageVector,
    val tag: String,
) {
    BODY(R.string.avatar_sheet_tab_body, Icons.Filled.Person, "avatar_sheet_tab_body"),
    COLORS(R.string.avatar_sheet_tab_colors, Icons.Filled.Palette, "avatar_sheet_tab_colors"),
    MOOD_AI(R.string.avatar_sheet_tab_mood_ai, Icons.Filled.Face, "avatar_sheet_tab_mood_ai"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AvatarSettingsSheet(
    initialState: AvatarState,
    isLlmReady: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (AvatarState) -> Unit,
    onAskAiToCustomize: (() -> Unit)? = null,
) {
    val compact = LocalConfiguration.current.screenHeightDp < 640
    val favorites = LocalLooks.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedTab by rememberSaveable { mutableStateOf(AvatarSheetTab.BODY) }
    var formName by rememberSaveable { mutableStateOf(initialState.form.wireName) }
    var hairName by rememberSaveable { mutableStateOf(initialState.hair.wireName) }
    var hairColorName by rememberSaveable { mutableStateOf(initialState.hairColor.wireName) }
    var eyeColorName by rememberSaveable { mutableStateOf(initialState.eyeColor.wireName) }
    var attireName by rememberSaveable { mutableStateOf(initialState.attire.wireName) }
    var moodName by rememberSaveable { mutableStateOf(initialState.mood.wireName) }
    var paletteName by rememberSaveable { mutableStateOf(initialState.palette.wireName) }
    var auraName by rememberSaveable { mutableStateOf(initialState.aura.wireName) }
    var energy by rememberSaveable { mutableFloatStateOf(initialState.energy) }
    var aiControlEnabled by rememberSaveable { mutableStateOf(initialState.aiControlEnabled) }

    var previewTriggerSeq by remember { mutableLongStateOf(0L) }
    var previewReaction by remember { mutableStateOf(AvatarReactionEvent()) }

    fun triggerPreview(type: AvatarReactionType, label: String = type.label) {
        previewTriggerSeq += 1L
        previewReaction = AvatarReactionEvent(
            type = type,
            triggerId = previewTriggerSeq,
            badgeText = label,
        )
    }

    val defaultAvatar = AvatarState()
    val draftState = AvatarState(
        form = AvatarForm.fromWireOrNull(formName) ?: defaultAvatar.form,
        hair = AvatarHairStyle.fromWireOrNull(hairName) ?: defaultAvatar.hair,
        hairColor = AvatarHairColor.fromWireOrNull(hairColorName) ?: defaultAvatar.hairColor,
        eyeColor = AvatarEyeColor.fromWireOrNull(eyeColorName) ?: defaultAvatar.eyeColor,
        attire = AvatarAttire.fromWireOrNull(attireName) ?: defaultAvatar.attire,
        mood = AvatarMood.fromWireOrNull(moodName) ?: defaultAvatar.mood,
        palette = AvatarPalette.fromWireOrNull(paletteName) ?: defaultAvatar.palette,
        aura = AvatarAura.fromWireOrNull(auraName) ?: defaultAvatar.aura,
        energy = energy,
        aiControlEnabled = aiControlEnabled,
    ).clamped()

    fun applyState(updated: AvatarState) {
        formName = updated.form.wireName
        hairName = updated.hair.wireName
        hairColorName = updated.hairColor.wireName
        eyeColorName = updated.eyeColor.wireName
        attireName = updated.attire.wireName
        moodName = updated.mood.wireName
        paletteName = updated.palette.wireName
        auraName = updated.aura.wireName
        energy = updated.energy
        aiControlEnabled = updated.aiControlEnabled
    }

    val accentColor by animateColorAsState(
        targetValue = Color(draftState.palette.primaryHex),
        animationSpec = tween(durationMillis = 320),
        label = "sheet_accent",
    )

    val previewReactions = remember {
        listOf(
            AvatarReactionType.CELEBRATE_TASK to "Celebrate",
            AvatarReactionType.CURIOUS_LEAN to "Curious",
            AvatarReactionType.NOD_ACKNOWLEDGE to "Nod",
            AvatarReactionType.SURPRISED_DELIGHT to "Spark",
            AvatarReactionType.CONCERN_SHAKE to "Alert",
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                color = MaterialTheme.colorScheme.outline,
            )
        },
        modifier = Modifier.testTag("avatar_settings_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            val scroll = androidx.compose.runtime.key(selectedTab) { rememberScrollState() }
            Column(Modifier.weight(1f, fill = false).then(
                if (compact) Modifier.verticalScroll(scroll) else Modifier
            )) {
                // Sheet Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.avatar_studio_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (aiControlEnabled) {
                                    EmeraldOk.copy(alpha = 0.16f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.AutoAwesome,
                                        contentDescription = null,
                                        tint = if (aiControlEnabled) EmeraldOk else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Text(
                                        text = if (aiControlEnabled) "AI ON" else "MANUAL",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (aiControlEnabled) EmeraldOk else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Text(
                            text = if (draftState != initialState) "Unsaved changes" else "Saved appearance",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("avatar_sheet_close_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.avatar_sheet_close_cd),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Illuminated Live Preview Stage
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.42f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        accentColor.copy(alpha = 0.18f),
                                        Color.Transparent,
                                    )
                                )
                            )
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CompanionAvatar(
                            state = draftState,
                            size = if (compact) 72.dp else if (LocalConfiguration.current.screenWidthDp >= 600) 184.dp else 128.dp,
                            reaction = previewReaction,
                            modifier = Modifier.testTag("avatar_studio_preview"),
                        )
                        Text(
                            text = if (draftState.form.isHuman) {
                                "${draftState.hairColor.label} hair • ${draftState.eyeColor.label} eyes • ${draftState.mood.label}"
                            } else {
                                "${draftState.form.label} • ${draftState.eyeColor.label} eyes • ${draftState.mood.label}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            previewReactions.forEach { (reactionType, chipLabel) ->
                                AssistChip(
                                    onClick = { triggerPreview(reactionType, chipLabel) },
                                    label = {
                                        Text(
                                            text = chipLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    },
                                    modifier = Modifier.testTag("avatar_preview_reaction_${reactionType.name.lowercase()}"),
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // 3-Tab Category Switcher (Body | Colors | Mood & AI)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AvatarSheetTab.entries.forEach { tab ->
                        val selected = selectedTab == tab
                        Surface(
                            onClick = { selectedTab = tab },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) {
                                accentColor.copy(alpha = 0.18f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            },
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (selected) accentColor.copy(alpha = 0.72f) else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag(tab.tag),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 11.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    tint = if (selected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = stringResource(tab.labelRes),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Scrollable Active Section Content
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (compact) Modifier else Modifier.weight(1f, fill = false).verticalScroll(scroll))
                        .padding(horizontal = 20.dp),
                ) {
                    when (selectedTab) {
                        AvatarSheetTab.BODY -> Column {
                            val directive = AvatarDirectiveParser.formatDirective(draftState)
                            val saved = directive in favorites.looks
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AssistChip(
                                    onClick = {
                                        favorites.save(if (saved) favorites.looks - directive else favorites.looks + directive)
                                    },
                                    label = { Text(if (saved) "Remove favorite" else "Save favorite") },
                                )
                                favorites.looks.forEachIndexed { index, look ->
                                    val style = AvatarDirectiveParser.applyInteractiveDirective(look, draftState).updatedAvatar
                                    AssistChip(onClick = { applyState(style) }, label = {
                                        Text("${index + 1} · ${style.form.label} · ${style.palette.label}")
                                    })
                                }
                            }
                            AvatarBodyStyleSection(
                                    draftState = draftState,
                                    accentColor = accentColor,
                                    onSelectPreset = { preset ->
                                        applyState(preset.applyTo(draftState))
                                        triggerPreview(AvatarReactionType.SURPRISED_DELIGHT, preset.name)
                                    },
                                    onSelectForm = { form ->
                                        formName = form.wireName
                                        triggerPreview(AvatarReactionType.NOD_ACKNOWLEDGE, form.label)
                                    },
                                    onSelectHair = { hair -> hairName = hair.wireName },
                                    onSelectHairColor = { color -> hairColorName = color.wireName },
                                    onSelectEyeColor = { color -> eyeColorName = color.wireName },
                                    onSelectAttire = { attire -> attireName = attire.wireName },
                                )
                        }

                        AvatarSheetTab.COLORS -> AvatarColorsAuraSection(
                            draftState = draftState,
                            accentColor = accentColor,
                            onSelectHairColor = { color ->
                                hairColorName = color.wireName
                                triggerPreview(AvatarReactionType.NOD_ACKNOWLEDGE, color.label)
                            },
                            onSelectEyeColor = { color ->
                                eyeColorName = color.wireName
                                triggerPreview(AvatarReactionType.CURIOUS_LEAN, color.label)
                            },
                            onSelectPalette = { palette ->
                                paletteName = palette.wireName
                                triggerPreview(AvatarReactionType.SURPRISED_DELIGHT, palette.label)
                            },
                            onSelectAura = { aura -> auraName = aura.wireName },
                            onChangeEnergy = { energy = it },
                        )

                        AvatarSheetTab.MOOD_AI -> AvatarMoodAndAiSection(
                            draftState = draftState,
                            accentColor = accentColor,
                            isLlmReady = isLlmReady,
                            onSelectMood = { mood ->
                                moodName = mood.wireName
                                val previewType = when (mood) {
                                    AvatarMood.HAPPY -> AvatarReactionType.CELEBRATE_TASK
                                    AvatarMood.CURIOUS -> AvatarReactionType.CURIOUS_LEAN
                                    AvatarMood.SURPRISED -> AvatarReactionType.SURPRISED_DELIGHT
                                    AvatarMood.PROTECTIVE -> AvatarReactionType.CONCERN_SHAKE
                                    else -> AvatarReactionType.NOD_ACKNOWLEDGE
                                }
                                triggerPreview(previewType, mood.label)
                            },
                            onToggleAiControl = { aiControlEnabled = it },
                            onApplyDirectiveResult = { updated ->
                                applyState(updated)
                                triggerPreview(AvatarReactionType.CELEBRATE_TASK, "AI Styled!")
                            },
                            onAskAiToCustomize = onAskAiToCustomize?.let { askAi ->
                                {
                                    onSave(draftState.copy(aiControlEnabled = true))
                                    askAi()
                                }
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Sticky Bottom Action Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(
                    onClick = {
                        applyState(AvatarState())
                        triggerPreview(AvatarReactionType.NOD_ACKNOWLEDGE, "Reset")
                    },
                    modifier = Modifier.testTag("avatar_reset_button"),
                ) {
                    Text("Reset")
                }

                Spacer(Modifier.weight(1f))

                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("avatar_cancel_button"),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }

                Button(
                    onClick = { onSave(draftState) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("avatar_save_button"),
                ) {
                    Text("Save")
                }
            }
        }
    }
}
