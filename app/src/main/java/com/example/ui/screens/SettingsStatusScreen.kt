package com.example.ui.screens

import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.AssistChip
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.alarm.MamaAlarmClockCard
import com.example.avatar.AvatarReactionEvent
import com.example.avatar.AvatarState
import com.example.bio.BioRuntimeStatus
import com.example.bio.HormonalProfile
import com.example.bio.OperatingMode
import com.example.data.local.DiagnosticLogEntity
import com.example.data.network.PiperVoiceOption
import com.example.discord.DiscordConnectionState
import com.example.security.AppSettings
import com.example.security.DiagnosticRedactor
import com.example.security.EndpointValidator
import com.example.security.UrlValidationResult
import com.example.sensors.SensorPolicy
import com.example.ui.SensorRuntimeState
import com.example.ui.VaultCounts
import com.example.ui.components.AvatarSettingsSheet
import com.example.ui.components.BackgroundPresenceCard
import com.example.ui.components.CompanionAvatar
import com.example.ui.components.DiscordSettingsCard
import com.example.ui.components.StabilityAccentBar
import com.example.ui.components.ToolsSettingsCard
import com.example.ui.theme.EmeraldOk
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val LOG_TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

@Composable
private fun SettingsSections(
    modifier: Modifier,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val sections = listOf("Overview", "Storage", "Appearance", "Identity", "Model & privacy", "Tools", "Always-On", "Discord", "Sensors", "Diagnostics")
    val sectionItemIndices = listOf(0, 3, 4, 5, 6, 7, 8, 9, 10, 11)
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sections.size) { index ->
                AssistChip(
                    onClick = { scope.launch { list.scrollToItem(sectionItemIndices[index]) } },
                    label = { Text(sections[index]) },
                )
            }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

@Composable
fun SettingsStatusScreen(
    settings: AppSettings,
    counts: VaultCounts,
    logs: List<DiagnosticLogEntity>,
    sensorState: SensorRuntimeState,
    auditMeta: com.example.data.local.AuditMetaEntity? = null,
    discordConnectionState: DiscordConnectionState,
    onOpenVault: () -> Unit,
    onSaveSettings: (AppSettings) -> Unit,
    onUpdateSensorToggle: ((AppSettings) -> AppSettings) -> Unit,
    onClearSecrets: () -> Unit,
    onStartDiscordBridge: (AppSettings) -> Unit,
    onStopDiscordBridge: () -> Unit,
    onTriggerStatus: () -> Unit,
    onTriggerCoarseLocation: () -> Unit,
    onTriggerSpeak: (String) -> Unit,
    piperVoices: List<PiperVoiceOption> = emptyList(),
    piperStatus: String? = null,
    isTestingPiper: Boolean = false,
    onTestPiperConnection: (String) -> Unit = {},
    onTriggerCamera: (LifecycleOwner, Boolean) -> Unit,
    onDiscardCameraSnapshot: () -> Unit,
    onPermissionDenied: (String) -> Unit,
    bioRuntimeStatus: BioRuntimeStatus = BioRuntimeStatus(),
    hormones: HormonalProfile = bioRuntimeStatus.hormones,
    operatingMode: OperatingMode = bioRuntimeStatus.operatingMode,
    onSetAlwaysOnBackground: (Boolean) -> Unit = {},
    onSetPushNotifications: (Boolean) -> Unit = {},
    onToggleBioSleep: () -> Unit = {},
    onTriggerBioPulse: () -> Unit = {},
    onSendTestNotification: () -> Unit = {},
    avatarReaction: AvatarReactionEvent = AvatarReactionEvent(),
    onUpdateAvatar: (AvatarState) -> Unit = {},
    onAskAiToCustomizeAvatar: () -> Unit = {},
    onEnsureAdhdPromptInVault: () -> Unit = {},
    agentGatewayPanel: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val drafts = androidx.lifecycle.viewmodel.compose.viewModel<com.example.ui.SettingsDrafts>()
    var endpointUrl by drafts.field("llmEndpointUrl", settings.llmEndpointUrl)
    var modelId by drafts.field("llmModelId", settings.llmModelId)
    var fallbackModels by drafts.field("llmFallbackModels", settings.llmFallbackModels)
    var openRouterAudioEndpointUrl by drafts.field("openRouterAudioEndpointUrl", settings.openRouterAudioEndpointUrl)
    var openRouterAudioModelId by drafts.field("openRouterAudioModelId", settings.openRouterAudioModelId)
    var openRouterVideoEndpointUrl by drafts.field("openRouterVideoEndpointUrl", settings.openRouterVideoEndpointUrl)
    var openRouterVideoModelId by drafts.field("openRouterVideoModelId", settings.openRouterVideoModelId)
    var apiKey by drafts.field("llmApiKey", settings.llmApiKey)
    var systemPrompt by drafts.field("systemPrompt", settings.systemPrompt)
    var showApiKey by rememberSaveable { mutableStateOf(false) }
    var includeMemoryContext by drafts.field("includeMemoryContext", settings.includeMemoryContext)
    var includeJournalContext by drafts.field("includeJournalContext", settings.includeJournalContext)
    var showClearSecretsDialog by rememberSaveable { mutableStateOf(false) }
    var showAvatarSheet by rememberSaveable { mutableStateOf(false) }

    var speechDraft by rememberSaveable { mutableStateOf("") }
    var piperEndpointDraft by drafts.field("piperTtsEndpointUrl", settings.piperTtsEndpointUrl)
    var piperVoiceDraft by drafts.field("piperTtsVoice", settings.piperTtsVoice)
    var piperSpeedPctDraft by drafts.field("piperTtsLengthScalePct", settings.piperTtsLengthScalePct)
    var useFrontCamera by rememberSaveable { mutableStateOf(false) }

    // Standard ActivityResultContracts.RequestPermission() — triggered ONLY when switch turns ON
    val coarseLocationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onUpdateSensorToggle { it.copy(sensorLocationEnabled = true) }
        } else {
            onUpdateSensorToggle { it.copy(sensorLocationEnabled = false) }
            onPermissionDenied("Coarse Location permission was denied. Switch remains OFF.")
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onUpdateSensorToggle { it.copy(sensorCameraEnabled = true) }
        } else {
            onUpdateSensorToggle { it.copy(sensorCameraEnabled = false) }
            onPermissionDenied("Camera permission was denied. Switch remains OFF.")
        }
    }


    val endpointValidation = remember(endpointUrl) {
        EndpointValidator.validateLlmEndpoint(endpointUrl)
    }
    val canSave = endpointValidation is UrlValidationResult.Valid

    val previewBitmap = remember(sensorState.pendingCameraSnapshot) {
        sensorState.pendingCameraSnapshot?.jpegBytes?.let { bytes ->
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
    }

    SettingsSections(modifier) {
        // Header
        item(key = "settings_header") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StabilityAccentBar()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.settings_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Local Agent Gateway Card
        item(key = "local_agent_gateway_card") {
            agentGatewayPanel()
        }

        // Mama's Home Alarm Clock Card (OFF by default, native Android JobScheduler)
        item(key = "mama_home_alarm_clock_card") {
            MamaAlarmClockCard()
        }

        // Local Counts Card
        item(key = "vault_counts_card") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_counts_section),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StatusMetricTile(
                            label = "MEMORIES",
                            value = counts.totalMemories.toString(),
                            modifier = Modifier.weight(1f),
                        )
                        StatusMetricTile(
                            label = "PINNED",
                            value = counts.pinnedMemories.toString(),
                            modifier = Modifier.weight(1f),
                        )
                        StatusMetricTile(
                            label = "JOURNAL DAYS",
                            value = counts.totalJournals.toString(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                TextButton(onClick = onOpenVault) { Text("Open vault to back up or restore") }
                }
            }
        }

        // Interactive ADHD Avatar & AI Style Card
        item(key = "avatar_settings_card") {
            val avatar = settings.avatar
            val avatarAccent = Color(avatar.palette.primaryHex)
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, avatarAccent.copy(alpha = 0.42f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(62.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f))
                                .clickable(role = Role.Button) { showAvatarSheet = true }
                                .testTag("settings_avatar_preview_button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            CompanionAvatar(
                                state = avatar,
                                size = 56.dp,
                                reaction = avatarReaction,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = avatarAccent,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.settings_avatar_section),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = avatarAccent,
                                )
                            }
                            Text(
                                text = "${avatar.form.label} • ${avatar.palette.label} • ${avatar.mood.label}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.settings_avatar_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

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
                                text = if (avatar.aiControlEnabled) {
                                    "AI can dynamically shift body style, colors & mood"
                                } else {
                                    "Manual lock — only you can change avatar style"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = avatar.aiControlEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateAvatar(avatar.copy(aiControlEnabled = enabled))
                            },
                            modifier = Modifier.testTag("settings_avatar_ai_control_switch"),
                        )
                    }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Reduce motion", Modifier.weight(1f))
                    Switch(
                        checked = settings.reduceMotion,
                        onCheckedChange = { onSaveSettings(settings.copy(reduceMotion = it)) },
                        modifier = Modifier.testTag("reduce_motion"),
                    )
                }
                    Button(
                        onClick = { showAvatarSheet = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_open_avatar_sheet_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_avatar_open_sheet))
                    }
                }
            }
        }

        // Core Identity & Editable System Prompt Card (unrestricted)
        item(key = "core_identity_prompt_card") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.settings_identity_prompt_section),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    Text(
                        text = stringResource(R.string.settings_identity_prompt_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    OutlinedTextField(
                        value = systemPrompt,
                        onValueChange = { systemPrompt = it },
                        label = { Text(stringResource(R.string.settings_identity_prompt_label)) },
                        placeholder = { Text("Enter Mama's core identity prompt…") },
                        supportingText = {
                            Text("${systemPrompt.length} chars • Unrestricted • Hotkeys active: Paws Down, System Check, Goggles On, Sage Core")
                        },
                        minLines = 6,
                        maxLines = 16,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_system_prompt_input"),
                    )

                    Button(
                        onClick = {
                            val resolved = systemPrompt.trim().ifEmpty { AppSettings.DEFAULT_SYSTEM_PROMPT }
                            systemPrompt = resolved
                            onSaveSettings(settings.copy(systemPrompt = resolved))
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_save_system_prompt_button"),
                    ) {
                        Text(stringResource(R.string.settings_save_identity_prompt_button))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                systemPrompt = AppSettings.DEFAULT_SYSTEM_PROMPT
                                onSaveSettings(settings.copy(systemPrompt = AppSettings.DEFAULT_SYSTEM_PROMPT))
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_restore_adhd_prompt_button"),
                        ) {
                            Text(stringResource(R.string.settings_restore_adhd_prompt_button))
                        }

                        OutlinedButton(
                            onClick = onEnsureAdhdPromptInVault,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_seed_adhd_pdf_vault_button"),
                        ) {
                            Text(stringResource(R.string.settings_seed_adhd_pdf_vault_button))
                        }
                    }
                }
            }
        }

        // LLM Endpoint Card
        item(key = "llm_config_card") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.settings_llm_section),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    OutlinedTextField(
                        value = endpointUrl,
                        onValueChange = { endpointUrl = it },
                        label = { Text(stringResource(R.string.settings_endpoint_label)) },
                        placeholder = { Text(AppSettings.DEFAULT_LLM_ENDPOINT) },
                        singleLine = true,
                        isError = endpointValidation is UrlValidationResult.Invalid,
                        supportingText = {
                            when (endpointValidation) {
                                is UrlValidationResult.Valid -> Text(
                                    text = if (endpointValidation.isLoopback) {
                                        "Valid 127.0.0.1 loopback endpoint"
                                    } else {
                                        "Valid HTTPS endpoint"
                                    },
                                    color = EmeraldOk,
                                )
                                is UrlValidationResult.Invalid -> Text(
                                    text = endpointValidation.reason,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_endpoint_input"),
                    )

                    OutlinedTextField(
                        value = modelId,
                        onValueChange = { modelId = it },
                        label = { Text(stringResource(R.string.settings_model_label)) },
                        placeholder = { Text(AppSettings.DEFAULT_LLM_MODEL) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_model_input"),
                    )

                    OutlinedTextField(
                        value = fallbackModels,
                        onValueChange = { fallbackModels = it },
                        label = { Text("Fallback Models (auto-failover order)") },
                        placeholder = { Text("One model ID per line") },
                        supportingText = {
                            Text("Tried automatically in order on 402/429/5xx/timeout; stops on 401/403.")
                        },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_fallback_models_input"),
                    )

                    TextButton(
                        onClick = {
                            modelId = AppSettings.DEFAULT_LLM_MODEL
                            fallbackModels = AppSettings.DEFAULT_LLM_FALLBACK_MODELS
                        },
                        modifier = Modifier.testTag("settings_reset_lineage_models_button"),
                    ) {
                        Text("Reset to Meta Muse-Ember fallback chain")
                    }

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text(stringResource(R.string.settings_apikey_label)) },
                        placeholder = { Text("Stored encrypted in Android Keystore") },
                        singleLine = true,
                        visualTransformation = if (showApiKey) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        supportingText = {
                            Text("AES-256-GCM Keystore: ${DiagnosticRedactor.maskSecret(settings.llmApiKey)}")
                        },
                        trailingIcon = {
                            IconButton(onClick = { showApiKey = !showApiKey }) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = stringResource(R.string.settings_toggle_secret_cd),
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_apikey_input"),
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_include_memory_context),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Attach relevant pinned & matched memories on Send.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = includeMemoryContext,
                            onCheckedChange = { includeMemoryContext = it },
                            modifier = Modifier.testTag("settings_include_memory_switch"),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_include_journal_context),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Attach recent journal entries and enable assistant journal read/write tools.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = includeJournalContext,
                            onCheckedChange = { includeJournalContext = it },
                            modifier = Modifier.testTag("settings_include_journal_switch"),
                        )
                    }

                    OutlinedTextField(
                        value = openRouterAudioEndpointUrl,
                        onValueChange = { openRouterAudioEndpointUrl = it },
                        label = { Text("OpenRouter Audio Endpoint URL (optional)") },
                        placeholder = { Text("https://openrouter.ai/api/v1/...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("settings_openrouter_audio_endpoint_input"),
                    )
                    OutlinedTextField(
                        value = openRouterAudioModelId,
                        onValueChange = { openRouterAudioModelId = it },
                        label = { Text("OpenRouter Audio Model ID (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("settings_openrouter_audio_model_input"),
                    )
                    OutlinedTextField(
                        value = openRouterVideoEndpointUrl,
                        onValueChange = { openRouterVideoEndpointUrl = it },
                        label = { Text("OpenRouter Video Endpoint URL (optional)") },
                        placeholder = { Text("https://openrouter.ai/api/v1/...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("settings_openrouter_video_endpoint_input"),
                    )
                    OutlinedTextField(
                        value = openRouterVideoModelId,
                        onValueChange = { openRouterVideoModelId = it },
                        label = { Text("OpenRouter Video Model ID (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("settings_openrouter_video_model_input"),
                    )

                    Button(
                        onClick = {
                            onSaveSettings(
                                settings.copy(
                                    llmEndpointUrl = endpointUrl.trim(),
                                    llmModelId = modelId.trim(),
                                    llmFallbackModels = fallbackModels.trim(),
                                    openRouterAudioEndpointUrl = openRouterAudioEndpointUrl.trim(),
                                    openRouterAudioModelId = openRouterAudioModelId.trim(),
                                    openRouterVideoEndpointUrl = openRouterVideoEndpointUrl.trim(),
                                    openRouterVideoModelId = openRouterVideoModelId.trim(),
                                    llmApiKey = apiKey.trim(),
                                    systemPrompt = systemPrompt.trim().ifEmpty { AppSettings.DEFAULT_SYSTEM_PROMPT },
                                    includeMemoryContext = includeMemoryContext,
                                    includeJournalContext = includeJournalContext,
                                )
                            )
                        },
                        enabled = canSave,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_save_button"),
                    ) {
                        Text(stringResource(R.string.settings_save_button))
                    }

                    if (settings.hasAnyStoredSecret) {
                        OutlinedButton(
                            onClick = { showClearSecretsDialog = true },
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_clear_secrets_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_clear_secrets_button),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }

        // External Tools & MCP Card (Perplexity, GitHub Read-Only, Optional HTTP MCP — all OFF by default)
        item(key = "tools_integrations_card") {
            ToolsSettingsCard(
                settings = settings,
                onSaveSettings = onSaveSettings,
            )
        }

        item(key = "memory_diagnostics") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    com.example.discord.MemoryControls()
                }
            }
        }

            // Always-On Background Presence & Local Push Notifications Card (OFF by default)
        item(key = "background_presence_card") {
            BackgroundPresenceCard(
                settings = settings,
                runtimeStatus = bioRuntimeStatus,
                onSetAlwaysOnBackground = onSetAlwaysOnBackground,
                onSetPushNotifications = onSetPushNotifications,
                onToggleBioSleep = onToggleBioSleep,
                onTriggerBioPulse = onTriggerBioPulse,
                onSendTestNotification = onSendTestNotification,
                onPermissionDenied = onPermissionDenied,
                hormones = hormones,
                operatingMode = operatingMode,
            )
        }

        // Optional Discord Bot Bridge Card (v5, OFF by default, foreground dataSync service)
        item(key = "discord_bridge_card") {
            DiscordSettingsCard(
                settings = settings,
                connectionState = discordConnectionState,
                onSaveSettings = onSaveSettings,
                onStartBridge = onStartDiscordBridge,
                onStopBridge = onStopDiscordBridge,
                onPermissionDenied = onPermissionDenied,
            )
        }

        // Phone Sensors Card (4 switches, ALL OFF by default, switch-gated permissions)
        item(key = "phone_sensors_card") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Sensors,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.sensors_section_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Text(
                                text = stringResource(R.string.sensors_section_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // 1. Device Status (no runtime permission)
                    SensorToggleRow(
                        title = stringResource(R.string.sensor_status_title),
                        subtitle = stringResource(R.string.sensor_status_desc),
                        checked = settings.sensorStatusEnabled,
                        switchTag = "sensor_status_switch",
                        onCheckedChange = { enabled ->
                            onUpdateSensorToggle { it.copy(sensorStatusEnabled = enabled) }
                        },
                    )
                    if (settings.sensorStatusEnabled) {
                        OutlinedButton(
                            onClick = onTriggerStatus,
                            enabled = sensorState.busySensor == null,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("sensor_status_run_button"),
                        ) {
                            if (sensorState.busySensor == "status") {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.sensor_status_action))
                        }
                        sensorState.lastStatus?.let { snap ->
                            Text(
                                text = snap.toDisplaySummary(),
                                style = MaterialTheme.typography.labelMedium,
                                color = EmeraldOk,
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // 2. Coarse Location (ACCESS_COARSE_LOCATION requested ONLY when switched ON)
                    SensorToggleRow(
                        title = stringResource(R.string.sensor_location_title),
                        subtitle = stringResource(R.string.sensor_location_desc),
                        checked = settings.sensorLocationEnabled,
                        switchTag = "sensor_location_switch",
                        onCheckedChange = { enabled ->
                            if (!enabled) {
                                onUpdateSensorToggle { it.copy(sensorLocationEnabled = false) }
                            } else {
                                val hasPerm = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasPerm) {
                                    onUpdateSensorToggle { it.copy(sensorLocationEnabled = true) }
                                } else {
                                    coarseLocationPermissionLauncher.launch(
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                }
                            }
                        },
                    )
                    if (settings.sensorLocationEnabled) {
                        OutlinedButton(
                            onClick = onTriggerCoarseLocation,
                            enabled = sensorState.busySensor == null,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("sensor_location_run_button"),
                        ) {
                            if (sensorState.busySensor == "location") {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.LocationOn,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.sensor_location_action))
                        }
                        sensorState.lastCoarseLocation?.let { loc ->
                            Text(
                                text = loc.toDisplaySummary(),
                                style = MaterialTheme.typography.labelMedium,
                                color = EmeraldOk,
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // 3. Speech (Text-to-Speech, 1..400 chars)
                    SensorToggleRow(
                        title = stringResource(R.string.sensor_speech_title),
                        subtitle = stringResource(R.string.sensor_speech_desc),
                        checked = settings.sensorSpeechEnabled,
                        switchTag = "sensor_speech_switch",
                        onCheckedChange = { enabled ->
                            onUpdateSensorToggle { it.copy(sensorSpeechEnabled = enabled) }
                        },
                    )
                    if (settings.sensorSpeechEnabled) {
                        val trimmedLen = speechDraft.trim().length
                        val speechValid = trimmedLen in SensorPolicy.MIN_SPEECH_CHARS..SensorPolicy.MAX_SPEECH_CHARS
                        OutlinedTextField(
                            value = speechDraft,
                            onValueChange = { speechDraft = it },
                            label = { Text(stringResource(R.string.sensor_speech_input_label)) },
                            supportingText = {
                                Text(
                                    text = "$trimmedLen / ${SensorPolicy.MAX_SPEECH_CHARS} chars",
                                    color = if (trimmedLen > SensorPolicy.MAX_SPEECH_CHARS) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            },
                            isError = trimmedLen > SensorPolicy.MAX_SPEECH_CHARS,
                            maxLines = 3,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("sensor_speech_input"),
                        )
                        OutlinedButton(
                            onClick = { onTriggerSpeak(speechDraft) },
                            enabled = speechValid && sensorState.busySensor == null,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("sensor_speech_run_button"),
                        ) {
                            if (sensorState.busySensor == "speech") {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.sensor_speech_action))
                        }

                        // Piper Neural TTS configuration (OFF by default; strictly https:// or 127.0.0.1)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SensorToggleRow(
                                    title = "Use Piper Neural TTS Server",
                                    subtitle = "Routes Mamma's voice to Piper REST API (default http://127.0.0.1:5000). Strictly https:// or 127.0.0.1.",
                                    checked = settings.piperTtsEnabled,
                                    switchTag = "sensor_piper_tts_switch",
                                    onCheckedChange = { enabled ->
                                        onUpdateSensorToggle {
                                            it.copy(
                                                piperTtsEnabled = enabled,
                                                piperTtsEndpointUrl = piperEndpointDraft.trim()
                                                    .ifEmpty { AppSettings.DEFAULT_PIPER_TTS_ENDPOINT },
                                                piperTtsVoice = piperVoiceDraft.trim(),
                                                piperTtsLengthScalePct = piperSpeedPctDraft,
                                            )
                                        }
                                    },
                                )
                                OutlinedTextField(
                                    value = piperEndpointDraft,
                                    onValueChange = { piperEndpointDraft = it },
                                    label = { Text("Piper Server URL (127.0.0.1:5000 or https://)") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("sensor_piper_endpoint_input"),
                                )
                                OutlinedTextField(
                                    value = piperVoiceDraft,
                                    onValueChange = { piperVoiceDraft = it },
                                    label = { Text("Mamma Voice Key (optional, e.g. en_US-amy-medium)") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("sensor_piper_voice_input"),
                                )
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    listOf(
                                        "Fast (0.85)" to 85,
                                        "Normal (1.0)" to 100,
                                        "Calm (1.15)" to 115,
                                    ).forEach { (label, pct) ->
                                        FilterChip(
                                            selected = piperSpeedPctDraft == pct,
                                            onClick = { piperSpeedPctDraft = pct },
                                            label = { Text(label) },
                                        )
                                    }
                                }
                                SensorToggleRow(
                                    title = "Fallback to Device TTS",
                                    subtitle = "Speak via Android TextToSpeech if Piper server is stopped.",
                                    checked = settings.piperTtsFallbackToDevice,
                                    switchTag = "sensor_piper_fallback_switch",
                                    onCheckedChange = { fb ->
                                        onUpdateSensorToggle { it.copy(piperTtsFallbackToDevice = fb) }
                                    },
                                )
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Button(
                                        onClick = {
                                            onUpdateSensorToggle {
                                                it.copy(
                                                    piperTtsEndpointUrl = piperEndpointDraft.trim()
                                                        .ifEmpty { AppSettings.DEFAULT_PIPER_TTS_ENDPOINT },
                                                    piperTtsVoice = piperVoiceDraft.trim(),
                                                    piperTtsLengthScalePct = piperSpeedPctDraft,
                                                )
                                            }
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.testTag("sensor_piper_save_button"),
                                    ) { Text("Save Piper") }
                                    OutlinedButton(
                                        onClick = { onTestPiperConnection(piperEndpointDraft) },
                                        enabled = !isTestingPiper,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.testTag("sensor_piper_test_button"),
                                    ) { Text(if (isTestingPiper) "Checking..." else "Test & Load Voices") }
                                }
                                if (piperVoices.isNotEmpty()) {
                                    Text(
                                        text = "Installed Piper Voices (tap to assign to Mamma):",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    @OptIn(ExperimentalLayoutApi::class)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        FilterChip(
                                            selected = piperVoiceDraft.isBlank(),
                                            onClick = {
                                                piperVoiceDraft = ""
                                                onUpdateSensorToggle { it.copy(piperTtsVoice = "") }
                                            },
                                            label = { Text("Server Default") },
                                        )
                                        piperVoices.forEach { v ->
                                            FilterChip(
                                                selected = piperVoiceDraft == v.voiceKey,
                                                onClick = {
                                                    piperVoiceDraft = v.voiceKey
                                                    onUpdateSensorToggle {
                                                        it.copy(
                                                            piperTtsEnabled = true,
                                                            piperTtsEndpointUrl = piperEndpointDraft.trim()
                                                                .ifEmpty { AppSettings.DEFAULT_PIPER_TTS_ENDPOINT },
                                                            piperTtsVoice = v.voiceKey,
                                                            piperTtsLengthScalePct = piperSpeedPctDraft,
                                                        )
                                                    }
                                                },
                                                label = { Text(v.label) },
                                            )
                                        }
                                    }
                                }
                                piperStatus?.let { msg ->
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = EmeraldOk,
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // 4. Camera Snapshot (CAMERA requested ONLY when switched ON; in-memory only)
                    SensorToggleRow(
                        title = stringResource(R.string.sensor_camera_title),
                        subtitle = stringResource(R.string.sensor_camera_desc),
                        checked = settings.sensorCameraEnabled,
                        switchTag = "sensor_camera_switch",
                        onCheckedChange = { enabled ->
                            if (!enabled) {
                                onUpdateSensorToggle { it.copy(sensorCameraEnabled = false) }
                            } else {
                                val hasPerm = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.CAMERA,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasPerm) {
                                    onUpdateSensorToggle { it.copy(sensorCameraEnabled = true) }
                                } else {
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            }
                        },
                    )
                    if (settings.sensorCameraEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.sensor_camera_front_toggle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Switch(
                                checked = useFrontCamera,
                                onCheckedChange = { useFrontCamera = it },
                                modifier = Modifier.testTag("sensor_camera_front_switch"),
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = { onTriggerCamera(lifecycleOwner, useFrontCamera) },
                                enabled = sensorState.busySensor == null,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("sensor_camera_run_button"),
                            ) {
                                if (sensorState.busySensor == "camera") {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.CameraAlt,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.sensor_camera_action))
                            }

                            if (sensorState.pendingCameraSnapshot != null) {
                                TextButton(
                                    onClick = onDiscardCameraSnapshot,
                                    modifier = Modifier.testTag("sensor_camera_discard_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Discard")
                                }
                            }
                        }

                        if (previewBitmap != null && sensorState.pendingCameraSnapshot != null) {
                            val snap = sensorState.pendingCameraSnapshot
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "${snap.lensLabel} • ${snap.width}x${snap.height} px (RAM only, not saved)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = EmeraldOk,
                                )
                                Image(
                                    bitmap = previewBitmap,
                                    contentDescription = stringResource(R.string.sensor_camera_preview_cd),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(160.dp)
                                        .clip(RoundedCornerShape(14.dp)),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Diagnostic Log Card (Last 100 actions, metadata only)
        item(key = "diagnostic_log_header") {
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_logs_section),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                    Text(
                        text = stringResource(R.string.settings_logs_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (auditMeta != null) {
                        val hasWarning = auditMeta.archiveWarningFlag
                        Text(
                            text = if (hasWarning) {
                                "ARCHIVE WARNING: eviction blocked after failure (failures=${auditMeta.diagnosticLogsArchiveFailures}, archived=${auditMeta.diagnosticLogsArchivedCount}, evicted=${auditMeta.diagnosticLogsEvictedCount})"
                            } else {
                                "Audit archive OK (archived=${auditMeta.diagnosticLogsArchivedCount}, failures=${auditMeta.diagnosticLogsArchiveFailures}, evicted=${auditMeta.diagnosticLogsEvictedCount})"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (logs.isEmpty()) {
            item(key = "diagnostic_log_empty") {
                Surface(
                    shape = RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.settings_logs_empty),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(logs, key = { it.id }) { log ->
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = LOG_TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(log.timestamp)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = log.action.uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (log.ok) {
                                    EmeraldOk.copy(alpha = 0.14f)
                                } else {
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                                },
                            ) {
                                Text(
                                    text = if (log.ok) "OK" else "FAIL",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (log.ok) EmeraldOk else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }

        item(key = "settings_bottom_spacer") {
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showClearSecretsDialog) {
        AlertDialog(
            onDismissRequest = { showClearSecretsDialog = false },
            title = { Text(stringResource(R.string.settings_clear_secrets_dialog_title)) },
            text = { Text(stringResource(R.string.settings_clear_secrets_dialog_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearSecretsDialog = false
                        drafts.clearSecrets()
                        onClearSecrets()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("settings_clear_secrets_confirm_button"),
                ) {
                    Text(stringResource(R.string.settings_clear_secrets_button))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearSecretsDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showAvatarSheet) {
        AvatarSettingsSheet(
            initialState = settings.avatar,
            isLlmReady = settings.isLlmReady,
            onDismiss = { showAvatarSheet = false },
            onSave = { updated ->
                onUpdateAvatar(updated)
                showAvatarSheet = false
            },
            onAskAiToCustomize = {
                showAvatarSheet = false
                onAskAiToCustomizeAvatar()
            },
        )
    }
}

@Composable
private fun SensorToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    switchTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(switchTag),
        )
    }
}

@Composable
private fun StatusMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
