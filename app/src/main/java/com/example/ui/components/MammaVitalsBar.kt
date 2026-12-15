package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.bio.BrainState
import com.example.bio.HormonalProfile
import com.example.bio.OperatingMode
import com.example.bio.brainState
import com.example.ui.theme.AmberTertiary
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.IndigoSecondary

private fun operatingModeAccent(mode: OperatingMode): Color = when (mode) {
    OperatingMode.RELAXED -> EmeraldOk
    OperatingMode.ALERT -> CyanPrimary
    OperatingMode.STRESS -> AmberTertiary
    OperatingMode.PANIC -> CrimsonError
    OperatingMode.SLEEP -> IndigoSecondary
}

/**
 * Compact live bio-vitals strip for the Chat header that displays `MODE · STATE`
 * and live mini hormone bars (Cortisol, Adrenaline, Dopamine), expanding on tap to reveal
 * full labeled animated progress bars and Sleep/Wake + Pulse controls.
 */
@Composable
fun MammaVitalsStrip(
    hormones: HormonalProfile,
    operatingMode: OperatingMode,
    onToggleSleep: () -> Unit,
    onTriggerPulse: () -> Unit,
    collapseExpanded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val state = operatingMode.brainState
    val accent = operatingModeAccent(operatingMode)
    val cortisolPct = (hormones.cortisol * 100f).toInt().coerceIn(0, 100)
    val adrenalinePct = (hormones.adrenaline * 100f).toInt().coerceIn(0, 100)
    val dopaminePct = (hormones.dopamine * 100f).toInt().coerceIn(0, 100)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .testTag("mamma_vitals_strip_toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
            Text(
                text = "${operatingMode.name} · ${state.name}",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("mamma_vitals_mode_state"),
            )

            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MiniHormoneMeter(
                    shortLabel = "C",
                    value = hormones.cortisol,
                    percent = cortisolPct,
                    color = CrimsonError,
                    modifier = Modifier.weight(1f),
                )
                MiniHormoneMeter(
                    shortLabel = "A",
                    value = hormones.adrenaline,
                    percent = adrenalinePct,
                    color = AmberTertiary,
                    modifier = Modifier.weight(1f),
                )
                MiniHormoneMeter(
                    shortLabel = "D",
                    value = hormones.dopamine,
                    percent = dopaminePct,
                    color = CyanPrimary,
                    modifier = Modifier.weight(1f),
                )
            }

            Icon(
                imageVector = if (expanded && !collapseExpanded) {
                    Icons.Filled.ExpandLess
                } else {
                    Icons.Filled.ExpandMore
                },
                contentDescription = stringResource(
                    if (expanded && !collapseExpanded) {
                        R.string.bio_vitals_collapse_cd
                    } else {
                        R.string.bio_vitals_expand_cd
                    }
                ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }

        AnimatedVisibility(
            visible = expanded && !collapseExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            MammaHormoneBarsPanel(
                hormones = hormones,
                operatingMode = operatingMode,
                onToggleSleep = onToggleSleep,
                onTriggerPulse = onTriggerPulse,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            )
        }
    }
}

/**
 * Full live hormone bars panel bound to `MammaBrain.lastHormones`, `operatingMode`,
 * and derived `brainState`. Shared across Chat and Settings.
 */
@Composable
fun MammaHormoneBarsPanel(
    hormones: HormonalProfile,
    operatingMode: OperatingMode,
    onToggleSleep: () -> Unit,
    onTriggerPulse: () -> Unit,
    footerNote: String? = null,
    modifier: Modifier = Modifier,
) {
    val state = operatingMode.brainState
    val sleeping = state == BrainState.SLEEPING
    val accent = operatingModeAccent(operatingMode)
    val cortisolPct = (hormones.cortisol * 100f).toInt().coerceIn(0, 100)
    val adrenalinePct = (hormones.adrenaline * 100f).toInt().coerceIn(0, 100)
    val dopaminePct = (hormones.dopamine * 100f).toInt().coerceIn(0, 100)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("mamma_hormone_bars_panel"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = accent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(accent),
                        )
                        Text(
                            text = "${operatingMode.name} · ${state.name}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = accent,
                            modifier = Modifier.testTag("mamma_vitals_panel_mode"),
                        )
                    }
                }

                if (sleeping) {
                    Text(
                        text = stringResource(R.string.bio_sleep_gate_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = IndigoSecondary,
                    )
                }
            }

            Text(
                text = "Cortisol $cortisolPct% · Adrenaline $adrenalinePct% · Dopamine $dopaminePct%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("mamma_hormones_summary_text"),
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HormoneBarRow(
                    label = stringResource(R.string.bio_hormone_cortisol),
                    fraction = hormones.cortisol,
                    percent = cortisolPct,
                    startColor = CrimsonError.copy(alpha = 0.78f),
                    endColor = CrimsonError,
                    barTag = "hormone_bar_cortisol",
                )
                HormoneBarRow(
                    label = stringResource(R.string.bio_hormone_adrenaline),
                    fraction = hormones.adrenaline,
                    percent = adrenalinePct,
                    startColor = AmberTertiary.copy(alpha = 0.78f),
                    endColor = AmberTertiary,
                    barTag = "hormone_bar_adrenaline",
                )
                HormoneBarRow(
                    label = stringResource(R.string.bio_hormone_dopamine),
                    fraction = hormones.dopamine,
                    percent = dopaminePct,
                    startColor = CyanPrimary,
                    endColor = EmeraldOk,
                    barTag = "hormone_bar_dopamine",
                )
            }

            if (!footerNote.isNullOrBlank()) {
                Text(
                    text = footerNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onTriggerPulse,
                    enabled = !sleeping,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("always_on_pulse_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Bolt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.always_on_pulse_button))
                }
                OutlinedButton(
                    onClick = onToggleSleep,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("always_on_sleep_button"),
                ) {
                    Icon(
                        imageVector = if (sleeping) Icons.Filled.WbSunny else Icons.Filled.Bedtime,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(
                            if (sleeping) R.string.always_on_wake_action else R.string.always_on_sleep_action
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniHormoneMeter(
    shortLabel: String,
    value: Float,
    percent: Int,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    val clamped = value.coerceIn(0f, 1f)
    val animatedFill by animateFloatAsState(
        targetValue = clamped,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "mini_$shortLabel",
    )
    val fill = if (reduceMotion) clamped else animatedFill

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = shortLabel,
                style = MaterialTheme.typography.labelSmall,
                color = color,
            )
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fill.coerceAtLeast(0.03f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(color),
            )
        }
    }
}

@Composable
private fun HormoneBarRow(
    label: String,
    fraction: Float,
    percent: Int,
    startColor: Color,
    endColor: Color,
    barTag: String,
) {
    val reduceMotion = LocalReduceMotion.current
    val clamped = fraction.coerceIn(0f, 1f)
    val animatedFill by animateFloatAsState(
        targetValue = clamped,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = barTag,
    )
    val fill = if (reduceMotion) clamped else animatedFill

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(barTag),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = endColor,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.78f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fill.coerceAtLeast(0.02f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(startColor, endColor),
                        )
                    ),
            )
        }
    }
}
