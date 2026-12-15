package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.bio.BioRuntimeStatus
import com.example.bio.BrainState
import com.example.security.AppSettings
import com.example.ui.theme.EmeraldOk

private enum class PendingNotificationAction {
    ENABLE_ALWAYS_ON,
    ENABLE_PUSH_ALERTS,
    SEND_TEST_ALERT,
}

/**
 * Settings card controlling Mamma's Always-On Background presence (`BioBackgroundService`
 * hosting `MammaBrain` + `PeripheralNervousSystem`) and local Push Notifications.
 *
 * Requests Android 13+ `POST_NOTIFICATIONS` at runtime only when the user enables a toggle
 * or sends a test alert.
 */
@Composable
fun BackgroundPresenceCard(
    settings: AppSettings,
    runtimeStatus: BioRuntimeStatus,
    onSetAlwaysOnBackground: (Boolean) -> Unit,
    onSetPushNotifications: (Boolean) -> Unit,
    onToggleBioSleep: () -> Unit,
    onTriggerBioPulse: () -> Unit,
    onSendTestNotification: () -> Unit,
    onPermissionDenied: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var pendingAction by remember { mutableStateOf<PendingNotificationAction?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingAction
        pendingAction = null
        if (granted) {
            when (action) {
                PendingNotificationAction.ENABLE_ALWAYS_ON -> onSetAlwaysOnBackground(true)
                PendingNotificationAction.ENABLE_PUSH_ALERTS -> onSetPushNotifications(true)
                PendingNotificationAction.SEND_TEST_ALERT -> onSendTestNotification()
                null -> Unit
            }
        } else {
            onPermissionDenied(
                "Notifications permission is required for Always-On background status and push alerts."
            )
        }
    }

    fun requireNotificationPermissionThen(
        action: PendingNotificationAction,
        onGranted: () -> Unit,
    ) {
        val hasPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) {
            onGranted()
        } else {
            pendingAction = action
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val badgeColor = when {
        runtimeStatus.isRunning && runtimeStatus.brainState == BrainState.AWAKE -> EmeraldOk
        runtimeStatus.isRunning -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("background_presence_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Psychology,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.always_on_section_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = stringResource(R.string.always_on_section_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Live status pill
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = badgeColor.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f)),
            ) {
                Text(
                    text = runtimeStatus.statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .testTag("always_on_status_badge"),
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 1. Always-On Background Service Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.always_on_toggle_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.always_on_toggle_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.alwaysOnBackgroundEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled) {
                            requireNotificationPermissionThen(PendingNotificationAction.ENABLE_ALWAYS_ON) {
                                onSetAlwaysOnBackground(true)
                            }
                        } else {
                            onSetAlwaysOnBackground(false)
                        }
                    },
                    modifier = Modifier.testTag("always_on_background_switch"),
                )
            }

            // Live Bio Telemetry & Controls when running
            if (runtimeStatus.isRunning) {
                val dopaminePct = (runtimeStatus.hormones.dopamine * 100f).toInt()
                val cortisolPct = (runtimeStatus.hormones.cortisol * 100f).toInt()
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Dopamine $dopaminePct% • Cortisol $cortisolPct% • Signals ${runtimeStatus.afferentCount}/${runtimeStatus.efferentCount}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = onTriggerBioPulse,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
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
                                onClick = onToggleBioSleep,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("always_on_sleep_button"),
                            ) {
                                val sleeping = runtimeStatus.brainState == BrainState.SLEEPING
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

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 2. Push Notifications Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.push_alerts_toggle_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.push_alerts_toggle_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.pushNotificationsEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled) {
                            requireNotificationPermissionThen(PendingNotificationAction.ENABLE_PUSH_ALERTS) {
                                onSetPushNotifications(true)
                            }
                        } else {
                            onSetPushNotifications(false)
                        }
                    },
                    modifier = Modifier.testTag("push_notifications_switch"),
                )
            }

            OutlinedButton(
                onClick = {
                    requireNotificationPermissionThen(PendingNotificationAction.SEND_TEST_ALERT) {
                        onSendTestNotification()
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("push_test_notification_button"),
            ) {
                Icon(
                    imageVector = Icons.Filled.NotificationsActive,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.push_test_button))
            }
        }
    }
}
