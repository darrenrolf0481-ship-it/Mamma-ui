package com.example.alarm

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Simple, always-visible Home Alarm Clock card inside Mama's Settings.
 * All alarms are OFF by default, persisted natively via Android JobScheduler,
 * wake for <=60s without any external app running, write to Mama's Journal, then sleep.
 */
@Composable
fun MamaAlarmClockCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val state by MamaAlarmClock.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        MamaAlarmClock.refresh(ctx)
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        border = BorderStroke(
            1.dp,
            if (state.anyEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.Alarm, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        "Mama's Alarm Clock (Home)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = if (state.anyEnabled) "ACTIVE" else "OFF",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state.anyEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = "Tiny native Android alarms • wakes Mama for ≤60s (survives reboot), writes to her Journal, FREEZES on timeout • Quiet hours 23:00–07:00%s.".format(
                    if (state.quietHoursActiveNow) " (ACTIVE)" else ""
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = "Presence honesty: Mama wakes on chat & enabled alarms (the 45s bio tick only runs while Always-On Presence is manually ON).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (state.isIgnoringBatteryOptimizations) {
                        "Doze / Battery: Unrestricted (8am wake protected)"
                    } else {
                        "Doze / Battery: Optimized (may delay 8am wake)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.isIgnoringBatteryOptimizations) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.weight(1f)
                )
                if (!state.isIgnoringBatteryOptimizations) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                ctx.startActivity(
                                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                    ) {
                        Text("Unrestrict")
                    }
                }
            }

            if (state.missedFireNotices.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Missed-Fire Log (honest gap)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        OutlinedButton(onClick = { MamaAlarmClock.clearMissedNotices(ctx) }) {
                            Text("Clear")
                        }
                    }
                    state.missedFireNotices.forEach { notice ->
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Use AI reflection on wake",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "1 bounded turn via Mama's configured LLM (falls back to local check-in if offline).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.useAiReflection,
                    onCheckedChange = { MamaAlarmClock.setUseAiReflection(ctx, it) },
                    modifier = Modifier.testTag("mama_alarm_use_ai")
                )
            }

            state.items.forEach { item ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                item.alarm.title,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "${item.alarm.scheduleLabel} • ≤60s wake • 1 turn max",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = item.enabled,
                            onCheckedChange = { MamaAlarmClock.setAlarmEnabled(ctx, item.alarm, it) },
                            modifier = Modifier.testTag("mama_alarm_toggle_${item.alarm.id}")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = item.overrideQuietHours,
                            onClick = {
                                MamaAlarmClock.setQuietHoursOverride(ctx, item.alarm, !item.overrideQuietHours)
                            },
                            label = {
                                Text(
                                    if (item.overrideQuietHours) "Quiet Hours Override ON" else "Respects Quiet Hours",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                        OutlinedButton(
                            onClick = { MamaAlarmClock.runNow(ctx, item.alarm) },
                            enabled = state.runningAlarmId == null,
                            modifier = Modifier.testTag("mama_alarm_run_${item.alarm.id}")
                        ) {
                            Text(if (state.runningAlarmId == item.alarm.id) "Waking…" else "Run Now")
                        }
                    }

                    if (item.lastStatus != "never") {
                        Text(
                            text = "Last: ${item.lastStatus} (${item.lastRunUtc})",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (state.anyEnabled || state.runningAlarmId != null) {
                Button(
                    onClick = { MamaAlarmClock.disableAll(ctx) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth().testTag("mama_alarm_disable_all")
                ) {
                    Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Disable All Alarms")
                }
            }

            if (state.lastNotice.isNotBlank()) {
                Text(
                    text = state.lastNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (state.recentReceipts.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Recent Wake Receipts",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    state.recentReceipts.take(3).forEach { r ->
                        Text(
                            text = "[${r.status}] ${r.title} (${r.durationMs}ms) — ${r.summary}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    MamaScheduledTasksCard()
    }
}
