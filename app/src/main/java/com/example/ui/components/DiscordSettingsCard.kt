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
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.discord.DiscordConnectionState
import com.example.security.AppSettings
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.ui.theme.EmeraldOk

/**
 * Optional, OFF-by-default Discord Bot Bridge configuration and Start/Stop card.
 * Requests `POST_NOTIFICATIONS` at runtime on Android 13+ ONLY when the user toggles the switch ON.
 */
@Composable
fun DiscordSettingsCard(
    settings: AppSettings,
    connectionState: DiscordConnectionState,
    onSaveSettings: (AppSettings) -> Unit,
    onStartBridge: (AppSettings) -> Unit,
    onStopBridge: () -> Unit,
    onPermissionDenied: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    val drafts = androidx.lifecycle.viewmodel.compose.viewModel<com.example.ui.SettingsDrafts>()
    var discordEnabled by drafts.field("discordEnabled", settings.discordEnabled)
    var botToken by drafts.field("discordBotToken", settings.discordBotToken)
    var ownerUserId by drafts.field("discordOwnerUserId", settings.discordOwnerUserId)
    var familyBotIds by drafts.field("discordFamilyBotIds", settings.discordFamilyBotIds)
    var channelId by drafts.field("discordChannelId", settings.discordChannelId)
    var familyChannel by drafts.field("discordFamilyChannelId", settings.discordFamilyChannelId)
    var showToken by rememberSaveable { mutableStateOf(false) }


    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            discordEnabled = true
            onSaveSettings(
                settings.copy(
                    discordEnabled = true,
                    discordBotToken = botToken.trim(),
                    discordOwnerUserId = ownerUserId.trim(),
                    discordFamilyBotIds = familyBotIds.trim(),
                    discordChannelId = channelId.trim(),
                    discordFamilyChannelId = familyChannel.trim(),
                )
            )
        } else {
            discordEnabled = false
            onPermissionDenied("Notifications permission is required for the visible Discord Bridge status notification. Switch remains OFF.")
        }
    }

    val ownerValid = ownerUserId.isBlank() || EndpointValidator.isValidDiscordSnowflake(ownerUserId)
    val channelValid = remember(channelId) {
        if (channelId.isBlank()) {
            true
        } else {
            channelId.split(",")
                .map { it.trim() }
                .all { EndpointValidator.isValidDiscordSnowflake(it) }
        }
    }
    val familyBotsValid = remember(familyBotIds) {
        if (familyBotIds.isBlank()) {
            true
        } else {
            familyBotIds.split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .all { EndpointValidator.isValidDiscordSnowflake(it) }
        }
    }

    val draftSettings = settings.copy(
        discordEnabled = discordEnabled,
        discordBotToken = botToken.trim(),
        discordOwnerUserId = ownerUserId.trim(),
        discordFamilyBotIds = familyBotIds.trim(),
        discordChannelId = channelId.trim(),
        discordFamilyChannelId = familyChannel.trim(),
    )

    val familyValid = familyChannel.isBlank() || EndpointValidator.isValidDiscordSnowflake(familyChannel.trim())
    val canSave = familyValid && ownerValid && channelValid && familyBotsValid
    val canStart = discordEnabled &&
        canSave &&
        botToken.isNotBlank() &&
        ownerUserId.isNotBlank() &&
        settings.isLlmReady

    val badgeColor = when (connectionState) {
        DiscordConnectionState.CONNECTED -> EmeraldOk
        DiscordConnectionState.CONNECTING -> MaterialTheme.colorScheme.tertiary
        DiscordConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
        DiscordConnectionState.STOPPED -> MaterialTheme.colorScheme.error
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth(),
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Forum,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.discord_section_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                        Text(
                            text = stringResource(R.string.discord_section_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.4f)),
                    modifier = Modifier.testTag("discord_status_badge"),
                ) {
                    Text(
                        text = connectionState.label.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.discord_enabled_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.discord_enabled_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = discordEnabled,
                    onCheckedChange = { enable ->
                        if (!enable) {
                            discordEnabled = false
                            if (connectionState.isActive) {
                                onStopBridge()
                            }
                            onSaveSettings(draftSettings.copy(discordEnabled = false))
                        } else {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                val hasNotif = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasNotif) {
                                    discordEnabled = true
                                    onSaveSettings(draftSettings.copy(discordEnabled = true))
                                } else {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            } else {
                                discordEnabled = true
                                onSaveSettings(draftSettings.copy(discordEnabled = true))
                            }
                        }
                    },
                    modifier = Modifier.testTag("discord_enabled_switch"),
                )
            }

            OutlinedTextField(
                value = botToken,
                onValueChange = { botToken = it },
                label = { Text(stringResource(R.string.discord_token_label)) },
                placeholder = { Text("Bot token (Encrypted Keystore)") },
                singleLine = true,
                visualTransformation = if (showToken) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                supportingText = {
                    Text("AES-256-GCM Keystore: ${DiagnosticRedactor.maskSecret(settings.discordBotToken)}")
                },
                trailingIcon = {
                    IconButton(onClick = { showToken = !showToken }) {
                        Icon(
                            imageVector = if (showToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = stringResource(R.string.settings_toggle_secret_cd),
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("discord_token_input"),
            )

            OutlinedTextField(
                value = ownerUserId,
                onValueChange = { ownerUserId = it },
                label = { Text(stringResource(R.string.discord_owner_id_label)) },
                placeholder = { Text("Numeric Discord User ID (required)") },
                singleLine = true,
                isError = !ownerValid,
                supportingText = {
                    Text(
                        text = if (ownerValid) {
                            "Owner messages in the family channel reset its six-reply limit."
                        } else {
                            "Must be a numeric Discord snowflake (15–22 digits)."
                        },
                        color = if (ownerValid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("discord_owner_id_input"),
            )

            OutlinedTextField(
                value = familyBotIds,
                onValueChange = { familyBotIds = it },
                label = { Text(stringResource(R.string.discord_family_bots_label)) },
                placeholder = { Text("Optional comma-separated Bot IDs") },
                singleLine = true,
                isError = !familyBotsValid,
                supportingText = {
                    Text(
                        text = if (familyBotsValid) {
                            "Six bot replies in the family channel, one elsewhere."
                        } else {
                            "Use comma-separated numeric snowflakes (15–22 digits)."
                        },
                        color = if (familyBotsValid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("discord_family_bots_input"),
            )

            OutlinedTextField(
                value = channelId,
                onValueChange = { channelId = it },
                label = { Text("Allowed Channel IDs") },
                placeholder = { Text("Comma-separated channel IDs") },
                singleLine = true,
                isError = !channelValid,
                supportingText = {
                    Text(
                        text = if (channelValid) {
                            "Separate channel IDs with commas. Leave blank for owner DMs only."
                        } else {
                            "Must be a numeric Discord snowflake (15–22 digits)."
                        },
                        color = if (channelValid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("discord_channel_id_input"),
            )

            OutlinedTextField(
                value = familyChannel,
                onValueChange = { familyChannel = it },
                label = { Text("Family Channel ID (optional)") },
                supportingText = { Text("Use one ID from the allowed list for untagged owner and family bot conversations. Removing it from the list disables this mode.") },
                singleLine = true,
                isError = !familyValid,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { onSaveSettings(draftSettings) },
                    enabled = canSave,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("discord_save_button"),
                ) {
                    Text(stringResource(R.string.discord_save_button))
                }

                if (connectionState.isActive) {
                    Button(
                        onClick = onStopBridge,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("discord_stop_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Stop,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.discord_stop_bridge_button))
                    }
                } else {
                    Button(
                        onClick = { onStartBridge(draftSettings) },
                        enabled = canStart,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("discord_start_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.discord_start_bridge_button))
                    }
                }
            }
        }
    }
}
