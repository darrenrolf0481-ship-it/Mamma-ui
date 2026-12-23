package com.example.ui.screens

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.snapshotFlow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.remember
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.avatar.AvatarReactionEvent
import com.example.avatar.AvatarReactionType
import com.example.avatar.AvatarState
import com.example.bio.HormonalProfile
import com.example.bio.OperatingMode
import com.example.data.DocumentStorageManager
import com.example.data.PreparedMediaPayload
import com.example.data.local.ChatMessageEntity
import com.example.security.AppSettings
import com.example.sensors.SensorPolicy
import com.example.ui.SensorRuntimeState
import com.example.ui.components.AcornDivider
import com.example.ui.components.AvatarSettingsSheet
import com.example.ui.components.CompanionAvatar
import com.example.ui.components.GlowingStatusPill
import com.example.ui.components.MammaVitalsStrip
import com.example.ui.components.SignalWaveBackdrop
import com.example.ui.components.SquirrelCanopyBackdrop
import com.example.ui.components.SquirrelCrestEmblem
import com.example.ui.components.StabilityAccentBar
import com.example.ui.theme.AssistantBubbleFill
import com.example.ui.theme.ComposerBorder
import com.example.ui.theme.ComposerFill
import com.example.ui.theme.ComposerFocusBorder
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldOk
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.SystemAvatarBg
import com.example.ui.theme.SystemAvatarTint
import com.example.ui.theme.SystemBubbleInk
import com.example.ui.theme.UserBubbleFill
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val CHAT_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

@Composable
fun ChatScreen(
    messages: List<ChatMessageEntity>,
    settings: AppSettings,
    retry: Boolean = false,
    sensorState: SensorRuntimeState,
    pendingAttachments: List<PreparedMediaPayload> = emptyList(),
    isSending: Boolean,
    avatarReaction: AvatarReactionEvent = AvatarReactionEvent(),
    draft: String,
    onPromptDraftChanged: (String) -> Unit,
    onAttachMedia: () -> Unit = {},
    onRemovePendingAttachment: (Int) -> Unit = {},
    onLoadEarlier: () -> Unit,
    canLoadEarlier: Boolean,
    onDiscardLocation: () -> Unit,
    onSend: () -> Unit,
    onClearChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onTriggerStatus: () -> Unit,
    onTriggerCoarseLocation: () -> Unit,
    onTriggerSpeak: (String) -> Unit,
    onTriggerCamera: (LifecycleOwner, Boolean) -> Unit,
    onDiscardCameraSnapshot: () -> Unit,
    onUpdateAvatar: (AvatarState) -> Unit,
    onAskAiToCustomizeAvatar: () -> Unit = {},
    hormones: HormonalProfile = HormonalProfile(0.25f, 0.15f, 0.55f),
    operatingMode: OperatingMode = OperatingMode.RELAXED,
    onToggleBioSleep: () -> Unit = {},
    onTriggerBioPulse: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var menu by remember { mutableStateOf(false) }
    var showSensors by rememberSaveable { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var showAvatarStudio by rememberSaveable { mutableStateOf(false) }
    var showPortraitStage by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val listScope = rememberCoroutineScope()
    val avatarState = settings.avatar
    val anySensorEnabled = settings.sensorStatusEnabled ||
        settings.sensorLocationEnabled ||
        settings.sensorSpeechEnabled ||
        settings.sensorCameraEnabled

    // Reverse layout keeps the latest bubble anchored without moving readers of older messages.
    var followLatest by rememberSaveable { mutableStateOf(true) }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) followLatest = false
            else followLatest = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 24
        }
    }
    LaunchedEffect(messages.lastOrNull()?.id, isSending) {
        if (followLatest && messages.isNotEmpty()) listState.scrollToItem(0)
    }

    Box(modifier = modifier.fillMaxSize()) {
        SquirrelCanopyBackdrop()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        // Header styled from mama-ui-visuals (.sage-header + glowing pill + .stability-meter)
        Surface(
            shape = MaterialTheme.shapes.large,
            color = ObsidianSurface.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val avatarButtonDesc = stringResource(R.string.avatar_customize_cd)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f))
                            .clickable(role = Role.Button) { showAvatarStudio = true }
                            .semantics { contentDescription = avatarButtonDesc }
                            .testTag("chat_avatar_button"),
                        contentAlignment = Alignment.Center,
                    ) {
                        CompanionAvatar(
                            state = avatarState,
                            size = 44.dp,
                            isThinking = isSending,
                            reaction = avatarReaction,
                        )
                    }

                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SquirrelCrestEmblem(size = 20.dp, showHalo = false)
                            Text(
                                text = settings.llmModelId.substringAfterLast('/').substringBefore(':')
                                    .ifBlank { stringResource(R.string.chat_title) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        val isReactionAlert = avatarReaction.type == AvatarReactionType.CONCERN_SHAKE
                        val isReactionLive = avatarReaction.type != AvatarReactionType.IDLE
                        val pillAccent = when {
                            isReactionAlert -> MaterialTheme.colorScheme.error
                            isSending || isReactionLive -> CyanPrimary
                            settings.isLlmReady -> EmeraldOk
                            else -> MaterialTheme.colorScheme.tertiary
                        }
                        GlowingStatusPill(
                            label = when {
                                isSending -> "THINKING"
                                isReactionLive -> (avatarReaction.badgeText ?: avatarReaction.type.label).uppercase()
                                settings.isLlmReady -> "${avatarState.mood.label.uppercase()}${if (avatarState.aiControlEnabled) " • AI" else ""}"
                                else -> "SETUP NEEDED"
                            },
                            accentColor = pillAccent,
                        )
                    }

                    IconButton(
                        onClick = { showPortraitStage = !showPortraitStage },
                        modifier = Modifier.testTag("chat_portrait_toggle"),
                    ) {
                        Icon(
                            imageVector = if (showPortraitStage) {
                                Icons.Filled.ExpandLess
                            } else {
                                Icons.Filled.ExpandMore
                            },
                            contentDescription = if (showPortraitStage) {
                                "Collapse portrait view"
                            } else {
                                "Expand portrait view"
                            },
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, "Chat options")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Model settings\n${settings.llmModelId}") },
                                onClick = { menu = false; onOpenSettings() },
                            )
                            DropdownMenuItem(
                                text = { Text("Full-screen portrait") },
                                onClick = { menu = false; fullscreen = true },
                            )
                            DropdownMenuItem(
                                text = { Text("Clear chat") },
                                enabled = messages.isNotEmpty() && !isSending,
                                modifier = Modifier.testTag("chat_clear_button"),
                                onClick = { menu = false; showClearDialog = true },
                            )
                        }
                    }
                }
                StabilityAccentBar(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                )
                MammaVitalsStrip(
                    hormones = hormones,
                    operatingMode = operatingMode,
                    onToggleSleep = onToggleBioSleep,
                    onTriggerPulse = onTriggerBioPulse,
                    collapseExpanded = keyboardOpen,
                )
            }
        }

        // Collapsible high-detail Live Portrait Stage (collapsed by default)
        AnimatedVisibility(
            visible = showPortraitStage && !keyboardOpen,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            val palettePrimary = Color(avatarState.palette.primaryHex)
            val paletteSecondary = Color(avatarState.palette.secondaryHex)
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
                border = BorderStroke(1.dp, palettePrimary.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chat_portrait_stage"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    palettePrimary.copy(alpha = 0.16f),
                                    paletteSecondary.copy(alpha = 0.06f),
                                    Color.Transparent,
                                )
                            )
                        )
                        .padding(vertical = 14.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompanionAvatar(
                        state = avatarState,
                        size = 148.dp,
                        isThinking = isSending,
                        reaction = avatarReaction,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { showAvatarStudio = true },
                    )
                    Text(
                        text = if (avatarState.form.isHuman) {
                            "${avatarState.hairColor.label} hair • ${avatarState.eyeColor.label} eyes"
                        } else {
                            "${avatarState.form.label} • ${avatarState.eyeColor.label} eyes • ${avatarState.palette.label}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Messages container with luminous Signal Wave + starlight backdrop (.conversation)
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                SignalWaveBackdrop(
                    modifier = Modifier.matchParentSize().alpha(if (messages.isEmpty()) 1f else .36f),
                    animated = messages.isEmpty(),
                )

                if (messages.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CompanionAvatar(
                            state = avatarState,
                            size = 112.dp,
                            isThinking = isSending,
                            reaction = avatarReaction,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { showAvatarStudio = true }
                                .testTag("chat_empty_avatar"),
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = if (!settings.isLlmReady) "Welcome to ADHD" else when (java.time.LocalTime.now().hour) {
                                in 5..11 -> "Good morning"
                                in 12..17 -> "Good afternoon"
                                else -> "Good evening"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.chat_empty_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.widthIn(max = 360.dp),
                        )
                        Spacer(Modifier.height(16.dp))
                        if (settings.isLlmReady) {
                            listOf("Help me plan my day", "Break a task into small steps").forEach { starter ->
                                AssistChip(enabled = draft.isBlank() && !isSending,
                                    onClick = { onPromptDraftChanged(starter) }, label = { Text(starter) })
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            OutlinedButton(
                                onClick = { showAvatarStudio = true },
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)),
                                modifier = Modifier.testTag("chat_customize_avatar_cta"),
                            ) {
                                Text(stringResource(R.string.avatar_customize_button))
                            }
                            if (!settings.isLlmReady) {
                                OutlinedButton(
                                    onClick = onOpenSettings,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                                    modifier = Modifier.testTag("chat_open_settings_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Settings,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.chat_configure_cta))
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        reverseLayout = true,
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
                        modifier = Modifier.fillMaxSize().testTag("chat_history"),
                    ) {
                        if (isSending) {
                            item(key = "sending_indicator") {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(top = 4.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = stringResource(R.string.chat_sending),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                        items(messages.asReversed(), key = { it.id }) { msg ->
                            ChatBubble(message = msg, avatarState = avatarState)
                        }
                        if (canLoadEarlier) {
                            item(key = "history") {
                                TextButton(onClick = onLoadEarlier) { Text("Load earlier messages") }
                            }
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = listState.canScrollBackward,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(12.dp),
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        FilledTonalIconButton(
                            onClick = {
                                if (messages.isNotEmpty()) {
                                    listScope.launch {
                                        listState.animateScrollToItem(0)
                                    }
                                }
                            },
                            modifier = Modifier.testTag("chat_jump_to_bottom"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = "Jump to latest message",
                            )
                        }
                    }
                }
            }
        }

        // Explicit switch-gated sensor tools (only shown when enabled in Settings)
        if (anySensorEnabled && showSensors && !isSending) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (settings.sensorStatusEnabled) {
                    item(key = "chat_sensor_status") {
                        AssistChip(
                            onClick = {
                                onTriggerStatus()
                            },
                            enabled = sensorState.busySensor == null,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Sensors,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text("Status") },
                            modifier = Modifier.testTag("chat_sensor_status_chip"),
                        )
                    }
                }
                if (settings.sensorLocationEnabled) {
                    item(key = "chat_sensor_location") {
                        AssistChip(
                        onClick = onTriggerCoarseLocation,
                            enabled = sensorState.busySensor == null,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.LocationOn,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text("Coarse Loc") },
                            modifier = Modifier.testTag("chat_sensor_location_chip"),
                        )
                    }
                }
                if (settings.sensorSpeechEnabled) {
                    val lastAssistantText = messages.lastOrNull { it.role == "assistant" }?.content
                    item(key = "chat_sensor_speak") {
                        AssistChip(
                            onClick = {
                                val textToSpeak = (lastAssistantText ?: draft).trim()
                                    .take(SensorPolicy.MAX_SPEECH_CHARS)
                                onTriggerSpeak(textToSpeak)
                            },
                            enabled = sensorState.busySensor == null &&
                                (!lastAssistantText.isNullOrBlank() || draft.isNotBlank()),
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text("Speak") },
                            modifier = Modifier.testTag("chat_sensor_speak_chip"),
                        )
                    }
                }
                if (settings.sensorCameraEnabled) {
                    item(key = "chat_sensor_camera") {
                        AssistChip(
                            onClick = {
                                val wantsFront = draft.lowercase().let {
                                    it.contains("front camera") || it.contains("selfie")
                                }
                                onTriggerCamera(lifecycleOwner, wantsFront)
                            },
                            enabled = sensorState.busySensor == null,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.CameraAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text("Snapshot") },
                            modifier = Modifier.testTag("chat_sensor_camera_chip"),
                        )
                    }
                }
            }
        }

        sensorState.pendingLocation?.let { location ->
            AssistChip(
                enabled = !isSending,
                onClick = onDiscardLocation,
                label = { Text(location.toDisplaySummary(), maxLines = 2) },
                trailingIcon = { Icon(Icons.Filled.Close, "Remove location") },
                modifier = Modifier.testTag("chat_discard_location"),
            )
        }
        // Transient in-memory camera snapshot badge
        sensorState.pendingCameraSnapshot?.let { snap ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                Row(modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CameraAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                        text = "${snap.lensLabel} · ${snap.width}×${snap.height} · Attached to next message",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    IconButton(
                    enabled = !isSending,
                        onClick = onDiscardCameraSnapshot,
                        modifier = Modifier.testTag("chat_discard_snapshot_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Discard snapshot",
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
        }

        // Pending audio, visual, and document attachments
        if (pendingAttachments.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                pendingAttachments.forEachIndexed { index, attachment ->
                    val attIcon = when (attachment.category) {
                        DocumentStorageManager.CATEGORY_IMAGE -> Icons.Filled.Image
                        DocumentStorageManager.CATEGORY_AUDIO -> Icons.Filled.AudioFile
                        DocumentStorageManager.CATEGORY_VIDEO -> Icons.Filled.VideoFile
                        else -> Icons.Filled.Description
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = attIcon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Column {
                                    Text(
                                        text = attachment.displayName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = attachment.summaryLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            IconButton(
                                enabled = !isSending,
                                onClick = { onRemovePendingAttachment(index) },
                                modifier = Modifier.testTag("chat_remove_attachment_$index"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Remove attachment",
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Composer row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (anySensorEnabled) {
                IconButton(enabled = !isSending, onClick = { showSensors = !showSensors }) {
                    Icon(if (showSensors) Icons.Filled.Close else Icons.Filled.Add, "Sensor tools")
                }
            }
            IconButton(
                enabled = !isSending,
                onClick = onAttachMedia,
                modifier = Modifier.testTag("chat_attach_media_button"),
            ) {
                Icon(
                    imageVector = Icons.Filled.AttachFile,
                    contentDescription = "Attach audio, image, video, or document",
                    tint = if (pendingAttachments.isNotEmpty()) CyanPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = draft,
                onValueChange = onPromptDraftChanged,
                readOnly = isSending,
                placeholder = {
                    Text(
                        text = stringResource(R.string.chat_input_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                maxLines = 4,
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ComposerFocusBorder,
                    unfocusedBorderColor = ComposerBorder,
                    focusedContainerColor = ComposerFill,
                    unfocusedContainerColor = ComposerFill,
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("chat_message_input"),
            )

            FilledIconButton(
                onClick = if (settings.isLlmReady) onSend else onOpenSettings,
                enabled = (draft.isNotBlank() || sensorState.pendingCameraSnapshot != null ||
                    sensorState.pendingLocation != null || pendingAttachments.isNotEmpty()) &&
                    !isSending && sensorState.busySensor == null,
                shape = RoundedCornerShape(16.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                ),
                modifier = Modifier
                    .size(52.dp)
                    .testTag("chat_send_button"),
            ) {
                Icon(
                    imageVector = when {
                        !settings.isLlmReady -> Icons.Filled.Settings
                        retry -> Icons.Filled.Refresh
                        else -> Icons.AutoMirrored.Filled.Send
                    },
                    contentDescription = when {
                        !settings.isLlmReady -> "Set up chat"
                        retry -> "Retry message"
                        else -> stringResource(R.string.chat_send_cd)
                    },
                )
            }
        }
        }
    }

    if (fullscreen) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { fullscreen = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            androidx.compose.foundation.layout.BoxWithConstraints(
                Modifier.fillMaxSize().background(ObsidianSurface), contentAlignment = Alignment.Center
            ) {
                CompanionAvatar(avatarState, size = minOf(maxWidth, maxHeight) * .88f,
                    isThinking = isSending, reaction = avatarReaction)
                IconButton(onClick = { fullscreen = false }, modifier = Modifier.align(Alignment.TopEnd)) {
                    Icon(Icons.Filled.Close, "Close portrait", tint = CyanPrimary)
                }
            }
        }
    }
    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.chat_clear_dialog_title)) },
            text = { Text(stringResource(R.string.chat_clear_dialog_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearDialog = false
                        onClearChat()
                    },
                    modifier = Modifier.testTag("chat_clear_confirm_button"),
                ) {
                    Text(stringResource(R.string.chat_clear_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
    if (showAvatarStudio) {
        AvatarSettingsSheet(
            initialState = avatarState,
            isLlmReady = settings.isLlmReady,
            onDismiss = { showAvatarStudio = false },
            onSave = { updated ->
                onUpdateAvatar(updated)
                showAvatarStudio = false
            },
            onAskAiToCustomize = {
                showAvatarStudio = false
                onAskAiToCustomizeAvatar()
            },
        )
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessageEntity,
    avatarState: AvatarState,
) {
    val isUser = message.role == "user"
    val isSystem = message.role == "system"
    val timeLabel = CHAT_TIME_FORMATTER.format(Instant.ofEpochMilli(message.createdAt))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (!isUser) {
            if (isSystem) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(SystemAvatarBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = SystemAvatarTint,
                        modifier = Modifier.size(16.dp),
                    )
                }
            } else {
                CompanionAvatar(
                    state = avatarState,
                    size = 34.dp,
                    animated = false,
                )
            }
            Spacer(Modifier.width(8.dp))
        }

        Surface(
            shape = RoundedCornerShape(
                topStart = if (isUser) 18.dp else 4.dp,
                topEnd = if (isUser) 4.dp else 18.dp,
                bottomStart = 18.dp,
                bottomEnd = 18.dp,
            ),
            color = when {
                isUser -> UserBubbleFill
                isSystem -> AssistantBubbleFill
                else -> AssistantBubbleFill
            },
            border = BorderStroke(
                width = 1.dp,
                color = when {
                    isUser -> ComposerFocusBorder.copy(alpha = 0.35f)
                    isSystem -> GlassBorder
                    else -> GlassBorder
                },
            ),
            modifier = Modifier.fillMaxWidth(.84f),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                SelectionContainer {
                    MessageText(
                        message.content,
                        when {
                            isUser -> Color.White
                            isSystem -> SystemBubbleInk
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.weight(1f),
                    )
                    val clipboard = LocalClipboardManager.current
                    IconButton(onClick = { clipboard.setText(AnnotatedString(message.content)) }) {
                        Icon(Icons.Filled.ContentCopy, "Copy message", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        if (isUser) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                    .align(Alignment.Top),
            )
        }
    }
}
