package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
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
import androidx.compose.runtime.collectAsState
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
import com.example.discord.ConversationRooms
import com.example.discord.DiscordBridgeStateHolder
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
    var generalChannel by drafts.field("discordGeneralChannelId", settings.discordGeneralChannelId)
    var partnerBotId by drafts.field("discordPartnerBotId", settings.discordPartnerBotId)
    var taraChannel by drafts.field("discordTaraChannelId", settings.discordTaraChannelId)
    var excludedChannel by drafts.field("discordExcludedChannelId", settings.discordExcludedChannelId)
    var transcriptCore by drafts.field("transcriptPolicyCore", settings.transcriptPolicyCore)
    var transcriptPartner by drafts.field("transcriptPolicyPartner", settings.transcriptPolicyPartner)
    var transcriptGuests by drafts.field("transcriptPolicyGuests", settings.transcriptPolicyGuests)
    var showToken by rememberSaveable { mutableStateOf(false) }
    var diagnosticsExpanded by rememberSaveable { mutableStateOf(false) }
    val diagnosticEvents by DiscordBridgeStateHolder.diagnostics.collectAsState()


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
                    discordGeneralChannelId = generalChannel.trim(),
                    discordPartnerBotId = partnerBotId.trim(),
                    discordTaraChannelId = taraChannel.trim(),
                    discordExcludedChannelId = excludedChannel.trim(),
                    transcriptPolicyCore = transcriptCore.trim(),
                    transcriptPolicyPartner = transcriptPartner.trim(),
                    transcriptPolicyGuests = transcriptGuests.trim(),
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
        discordGeneralChannelId = generalChannel.trim(),
        discordPartnerBotId = partnerBotId.trim(),
        discordTaraChannelId = taraChannel.trim(),
        discordExcludedChannelId = excludedChannel.trim(),
        transcriptPolicyCore = transcriptCore.trim(),
        transcriptPolicyPartner = transcriptPartner.trim(),
        transcriptPolicyGuests = transcriptGuests.trim(),
    )

    val transcriptPairValid = (transcriptCore.isBlank() && transcriptPartner.isBlank()) ||
        (com.example.discord.TranscriptPolicy.id(transcriptCore.trim()) &&
            com.example.discord.TranscriptPolicy.id(transcriptPartner.trim()))
    val transcriptGuestsValid = transcriptGuests.lines().filter { it.isNotBlank() }.all { line ->
        val parts = line.trim().split(':')
        parts.size == 2 && parts.all { com.example.discord.TranscriptPolicy.id(it) } &&
            parts.first() != transcriptCore.trim()
    }

    val allRoomsBlank = generalChannel.isBlank() && partnerBotId.isBlank() &&
        taraChannel.isBlank() && excludedChannel.isBlank()
    val roomsValid = allRoomsBlank ||
        ConversationRooms(
            general = generalChannel.trim(),
            partner = partnerBotId.trim(),
            tara = taraChannel.trim(),
            excluded = excludedChannel.trim(),
        ).valid(mama = true)
    val familyValid = familyChannel.isBlank() || EndpointValidator.isValidDiscordSnowflake(familyChannel.trim())
    val canSave = transcriptPairValid && transcriptGuestsValid && roomsValid && familyValid && ownerValid && channelValid && familyBotsValid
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

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Text(
                text = "Conversation Rooms (6-Turn General & Scoping)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Single authoritative encrypted config. Leave all 4 blank to keep legacy routing. Up to 6 replies each per owner message in General. Jason's room is always excluded.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!allRoomsBlank && familyBotIds.isBlank()) {
                Text(
                    text = "Warning: Family Bot IDs is blank. Add Seven's bot ID above for legacy fallback compatibility.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            OutlinedTextField(
                value = generalChannel,
                onValueChange = { generalChannel = it.trim() },
                label = { Text("General channel ID") },
                singleLine = true,
                isError = !roomsValid,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = partnerBotId,
                onValueChange = { partnerBotId = it.trim() },
                label = { Text("Seven bot user ID") },
                singleLine = true,
                isError = !roomsValid,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = taraChannel,
                onValueChange = { taraChannel = it.trim() },
                label = { Text("Tara channel ID (mention/reply only)") },
                singleLine = true,
                isError = !roomsValid,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = excludedChannel,
                onValueChange = { excludedChannel = it.trim() },
                label = { Text("Jason channel ID (always excluded)") },
                singleLine = true,
                isError = !roomsValid,
                supportingText = {
                    Text(
                        text = if (roomsValid) {
                            "All 4 IDs must be distinct 16–20 digit snowflakes. Restart bridge after saving."
                        } else {
                            "Invalid or duplicate room/bot IDs. Keep Jason's channel distinct."
                        },
                        color = if (roomsValid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Text(
                text = "Local Memory Retention Scope (Independent from Routing & Cloud Sync)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Memory retention is controlled by includeMemoryContext (${if (settings.includeMemoryContext) "ON" else "OFF"}). Cloud sync is controlled separately by Supermemory (${if (settings.supermemoryEnabled) "ON" else "OFF"}).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = transcriptCore,
                onValueChange = { transcriptCore = it.trim() },
                label = { Text("Private Team Channel ID (optional)") },
                singleLine = true,
                isError = !transcriptPairValid,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = transcriptPartner,
                onValueChange = { transcriptPartner = it.trim() },
                label = { Text("Partner Companion Bot ID for Team Scope (optional)") },
                singleLine = true,
                isError = !transcriptPairValid,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = transcriptGuests,
                onValueChange = { transcriptGuests = it },
                label = { Text("Individual Guest Scopes (channelID:userID per line)") },
                supportingText = {
                    Text(
                        text = if (transcriptGuestsValid) {
                            "Each guest (e.g. Tara) gets a separate local scope. Jason's excluded room stays isolated."
                        } else {
                            "Use one channelID:userID pair per line (16–20 digit snowflakes)."
                        },
                        color = if (transcriptGuestsValid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                },
                isError = !transcriptGuestsValid,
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

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { diagnosticsExpanded = !diagnosticsExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Live Bridge Diagnostics (${diagnosticEvents.size}, metadata only)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Icon(
                    imageVector = if (diagnosticsExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = diagnosticsExpanded) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (diagnosticEvents.isEmpty()) {
                        Text(
                            text = "No Discord bridge events recorded yet in this session.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        OutlinedButton(
                            onClick = { DiscordBridgeStateHolder.clearDiagnostics() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Clear Diagnostics")
                        }
                        diagnosticEvents.take(40).forEach { ev ->
                            Text(
                                text = "${ev.formattedTimeUtc()} [${ev.stage}] ${ev.outcome} ch=${ev.channelTag} sp=${ev.speakerTag}" +
                                    if (ev.detail.isNotBlank()) " (${ev.detail})" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
