package com.example.alarm

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun MamaScheduledTasksCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val state by MamaScheduledTaskManager.state.collectAsStateWithLifecycle()

    var showAddForm by remember { mutableStateOf(false) }
    var draftTitle by remember { mutableStateOf("") }
    var draftPrompt by remember { mutableStateOf("") }
    var draftCadence by remember { mutableStateOf(ScheduledCadence.DAILY) }
    var draftHour by remember { mutableStateOf("9") }
    var draftMinute by remember { mutableStateOf("0") }
    var draftSkills by remember { mutableStateOf("") }
    var draftSilentOvernight by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        MamaScheduledTaskManager.refresh(ctx)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        border = BorderStroke(
            1.dp,
            if (state.anyEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.EventNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "Mama's Picked Tasks (Scheduler)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = when {
                        state.pendingCount > 0 -> "${state.pendingCount} PENDING"
                        state.anyEnabled -> "ACTIVE"
                        else -> "OFF"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state.anyEnabled || state.pendingCount > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            Text(
                text = "Custom picked jobs (draft-only local Journal writes, 60–120s budget, OFF by default). Mama can propose new drafts via tool, but nothing schedules until you toggle it ON.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.tasks.forEach { task ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = buildString {
                                    if (task.pendingApproval) append("[PENDING] ")
                                    append(task.title)
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${task.scheduleLabel()} · budget ${task.maxSeconds}s · last: ${task.lastStatus}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = task.enabled,
                            onCheckedChange = { MamaScheduledTaskManager.setEnabled(ctx, task.jobId, it) },
                        )
                    }

                    Text(
                        text = task.taskPrompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (task.skills.isNotEmpty()) {
                        Text(
                            text = "Skills: ${task.skills.joinToString(", ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (task.lastSummary.isNotBlank()) {
                        Text(
                            text = task.lastSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = task.allowQuietHoursSilent,
                            onClick = {
                                MamaScheduledTaskManager.setAllowQuietHoursSilent(ctx, task.jobId, !task.allowQuietHoursSilent)
                            },
                            label = { Text(if (task.allowQuietHoursSilent) "Silent overnight ON" else "Quiet hours 23–07") },
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                onClick = { MamaScheduledTaskManager.runNow(ctx, task.jobId) },
                                enabled = state.runningJobId == null,
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (state.runningJobId == task.jobId) "Running…" else "Run")
                            }
                            if (!task.builtIn) {
                                IconButton(onClick = { MamaScheduledTaskManager.deleteCustomTask(ctx, task.jobId) }) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "Delete task",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showAddForm) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Add Picked Task (starts OFF)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    OutlinedTextField(
                        value = draftTitle,
                        onValueChange = { draftTitle = it.take(64) },
                        label = { Text("Task title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draftPrompt,
                        onValueChange = { draftPrompt = it.take(800) },
                        label = { Text("What should Mama draft when this wakes?") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            ScheduledCadence.DAILY to "Daily",
                            ScheduledCadence.WEEKLY to "Sunday",
                            ScheduledCadence.INTERVAL_HOURS to "Every 6h",
                        ).forEach { (cad, label) ->
                            FilterChip(
                                selected = draftCadence == cad,
                                onClick = { draftCadence = cad },
                                label = { Text(label) },
                            )
                        }
                    }
                    if (draftCadence != ScheduledCadence.INTERVAL_HOURS) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = draftHour,
                                onValueChange = { draftHour = it.filter(Char::isDigit).take(2) },
                                label = { Text("Hour (0-23)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = draftMinute,
                                onValueChange = { draftMinute = it.filter(Char::isDigit).take(2) },
                                label = { Text("Min (0-59)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = draftSkills,
                        onValueChange = { draftSkills = it },
                        label = { Text("Skills (comma-separated, optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FilterChip(
                        selected = draftSilentOvernight,
                        onClick = { draftSilentOvernight = !draftSilentOvernight },
                        label = { Text("Allow silent overnight run (23:00–07:00)") },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val res = MamaScheduledTaskManager.addFromDarren(
                                    context = ctx,
                                    title = draftTitle,
                                    taskPrompt = draftPrompt,
                                    cadence = draftCadence,
                                    hour = draftHour.toIntOrNull() ?: 9,
                                    minute = draftMinute.toIntOrNull() ?: 0,
                                    weekdayIso = if (draftCadence == ScheduledCadence.WEEKLY) 7 else null,
                                    intervalHours = if (draftCadence == ScheduledCadence.INTERVAL_HOURS) 6 else null,
                                    skills = draftSkills.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                                    allowQuietHoursSilent = draftSilentOvernight,
                                )
                                if (res.isSuccess) {
                                    draftTitle = ""
                                    draftPrompt = ""
                                    draftSkills = ""
                                    draftSilentOvernight = false
                                    showAddForm = false
                                }
                            },
                            enabled = draftTitle.isNotBlank() && draftPrompt.isNotBlank(),
                        ) { Text("Save Task") }
                        OutlinedButton(onClick = { showAddForm = false }) { Text("Cancel") }
                    }
                }
            }

            if (state.lastNotice.isNotBlank()) {
                Text(
                    text = state.lastNotice,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { showAddForm = !showAddForm },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Pick New Task")
                }
                if (state.anyEnabled || state.runningJobId != null) {
                    Button(
                        onClick = { MamaScheduledTaskManager.disableAll(ctx) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Kill All")
                    }
                }
            }
        }
    }
}
