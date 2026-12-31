package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.agent.rememberMamaAgentSession
import com.example.ai.configureAppCheck
import com.example.data.backup.PdfArchiveLayoutEngine
import com.example.data.backup.PdfExportOptions
import com.example.ui.BannerNotice
import com.example.ui.CompanionTab
import com.example.ui.CompanionViewModel
import com.example.ui.components.PdfExportDialog
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.JournalScreen
import com.example.data.local.MemoryAuditState
import com.example.ui.components.MemoryHealthPanel
import com.example.ui.screens.MemoryVaultScreen
import com.example.ui.screens.SettingsStatusScreen
import com.example.security.EncryptedSettingsManager
import com.example.notifications.NotificationDestination
import com.example.notifications.ProactiveNotificationBuilder
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.MamaCompanionTheme
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.WorkspaceVioletGlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class NotificationDeepLink(
    val id: Long,
    val destination: NotificationDestination,
    val promptDraft: String?,
)

class MainActivity : ComponentActivity() {
    private val pendingDeepLink = mutableStateOf<NotificationDeepLink?>(null)
    private var deepLinkSeq = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        captureNotificationIntent(intent)
        setContent {
            MamaCompanionTheme {
                MamaCompanionRoot(
                    deepLink = pendingDeepLink.value,
                    onConsumeDeepLink = { pendingDeepLink.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureNotificationIntent(intent)
    }

    private fun captureNotificationIntent(intent: Intent?) {
        // Security: reject external apps spoofing notification deep-link extras or injecting prompt drafts.
        if (!ProactiveNotificationBuilder.isVerifiedInternalIntent(intent)) return
        val dest = NotificationDestination.fromWireOrNull(
            intent?.getStringExtra(ProactiveNotificationBuilder.EXTRA_TARGET_TAB)
        ) ?: return
        val draft = intent?.getStringExtra(ProactiveNotificationBuilder.EXTRA_PROMPT_DRAFT)
            ?.let {
                com.example.notifications.ProactiveNotificationPolicy.sanitize(
                    it,
                    com.example.notifications.ProactiveNotificationPolicy.MAX_PROMPT_DRAFT_CHARS,
                )
            }
            ?.takeIf { it.isNotBlank() }
        pendingDeepLink.value = NotificationDeepLink(
            id = ++deepLinkSeq,
            destination = dest,
            promptDraft = draft,
        )
    }
}

/**
 * Warms the Keystore-backed [EncryptedSettingsManager] singleton on [Dispatchers.IO] before the
 * first composition, so [CompanionViewModel] construction never pays encrypted-prefs disk I/O
 * on the main thread. The ViewModel's `create()` call then hits the already-open instance.
 */
@Composable
private fun MamaCompanionRoot(
    deepLink: NotificationDeepLink? = null,
    onConsumeDeepLink: () -> Unit = {},
) {
    val context = LocalContext.current
    var settingsReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            EncryptedSettingsManager.create(context.applicationContext)
        }
        settingsReady = true
    }
    if (settingsReady) {
        MamaCompanionApp(
            deepLink = deepLink,
            onConsumeDeepLink = onConsumeDeepLink,
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBg),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = CyanPrimary)
        }
    }
}

private data class NavDestination(
    val tab: CompanionTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

private val NAV_DESTINATIONS = listOf(
    NavDestination(
        tab = CompanionTab.CHAT,
        labelRes = R.string.nav_chat,
        selectedIcon = Icons.Filled.Bolt,
        unselectedIcon = Icons.Outlined.Bolt,
        testTag = "nav_tab_chat",
    ),
    NavDestination(
        tab = CompanionTab.VAULT,
        labelRes = R.string.nav_vault,
        selectedIcon = Icons.Filled.Shield,
        unselectedIcon = Icons.Outlined.Shield,
        testTag = "nav_tab_vault",
    ),
    NavDestination(
        tab = CompanionTab.JOURNAL,
        labelRes = R.string.nav_journal,
        selectedIcon = Icons.Filled.Book,
        unselectedIcon = Icons.Outlined.Book,
        testTag = "nav_tab_journal",
    ),
    NavDestination(
        tab = CompanionTab.SETTINGS,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_tab_settings",
    ),
)

@Composable
fun MamaCompanionApp(
    viewModel: CompanionViewModel = viewModel(),
    deepLink: NotificationDeepLink? = null,
    onConsumeDeepLink: () -> Unit = {},
) {
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val chatMessages by viewModel.chatMessages.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val memoryAuditState by viewModel.memoryAuditState.collectAsStateWithLifecycle()
    val memoryReviewHistory by viewModel.memoryReviewHistory.collectAsStateWithLifecycle()
    val reviewStatusMessage by viewModel.reviewStatusMessage.collectAsStateWithLifecycle()
    val journalEntries by viewModel.journalEntries.collectAsStateWithLifecycle()
    val documents by viewModel.documents.collectAsStateWithLifecycle()
    val notebooks by viewModel.notebooks.collectAsStateWithLifecycle()
    val notebookSources by viewModel.notebookSources.collectAsStateWithLifecycle()
    val notebookNotes by viewModel.notebookNotes.collectAsStateWithLifecycle()
    val notebookUiState by viewModel.notebookUiState.collectAsStateWithLifecycle()
    val diagnosticLogs by viewModel.diagnosticLogs.collectAsStateWithLifecycle()
    val auditMeta by viewModel.auditMeta.collectAsStateWithLifecycle()
    val counts by viewModel.vaultCounts.collectAsStateWithLifecycle()
    val isSendingChat by viewModel.isSendingChat.collectAsStateWithLifecycle()
    val isTransferringSaf by viewModel.isTransferringSaf.collectAsStateWithLifecycle()
    val sensorState by viewModel.sensorState.collectAsStateWithLifecycle()
    val piperVoices by viewModel.piperVoices.collectAsStateWithLifecycle()
    val piperStatus by viewModel.piperStatus.collectAsStateWithLifecycle()
    val isTestingPiper by viewModel.isTestingPiper.collectAsStateWithLifecycle()
    val pendingAttachments by viewModel.pendingAttachments.collectAsStateWithLifecycle()
    val discordConnectionState by viewModel.discordConnectionState.collectAsStateWithLifecycle()
    val bioRuntimeStatus by viewModel.bioRuntimeStatus.collectAsStateWithLifecycle()
    val hormones by viewModel.lastHormones.collectAsStateWithLifecycle()
    val operatingMode by viewModel.operatingMode.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val lastSafSummary by viewModel.lastSafSummary.collectAsStateWithLifecycle()
    val avatarReaction by viewModel.avatarReaction.collectAsStateWithLifecycle()
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val preview by viewModel.restorePreview.collectAsStateWithLifecycle()
    val agentSession = rememberMamaAgentSession(viewModel)
    val tabs = rememberSaveableStateHolder()

    LaunchedEffect(deepLink?.id) {
        if (deepLink != null) {
            val targetTab = when (deepLink.destination) {
                NotificationDestination.CHAT -> CompanionTab.CHAT
                NotificationDestination.VAULT -> CompanionTab.VAULT
                NotificationDestination.JOURNAL -> CompanionTab.JOURNAL
                NotificationDestination.SETTINGS -> CompanionTab.SETTINGS
            }
            viewModel.selectTab(targetTab)
            if (targetTab == CompanionTab.CHAT && !deepLink.promptDraft.isNullOrBlank()) {
                viewModel.onChatDraftChanged(deepLink.promptDraft)
            }
            onConsumeDeepLink()
        }
    }

    LaunchedEffect(notice) {
        if (notice?.isError == false) {
            kotlinx.coroutines.delay(4500)
            viewModel.dismissNotice()
        }
    }
    preview?.let { restore ->
        val plan = restore.plan
        AlertDialog(
            onDismissRequest = viewModel::dismissRestore,
            title = { Text("Review backup") },
            text = {
                Text("${restore.fileName}\n\nImport ${plan.memories.size} memories, ${plan.journals.size} journal days, and ${plan.documents.size} documents. " +
                    "${plan.replacements} existing records will be replaced with newer versions. " +
                    "${plan.olderOrDuplicate} older or duplicate records will be skipped." +
                    when (val count = plan.documentsWithoutData) {
                        0 -> ""
                        1 -> "\n\n1 document has no file data and will be skipped."
                        else -> "\n\n$count documents have no file data and will be skipped."
                    })
            },
            confirmButton = {
                TextButton(
                    onClick = viewModel::confirmRestore,
                    enabled = plan.memories.isNotEmpty() || plan.journals.isNotEmpty() || plan.documents.isNotEmpty(),
                ) {
                    Text("Import")
                }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissRestore) { Text("Cancel") } },
        )
    }
    val canLoadEarlier by viewModel.canLoadEarlier.collectAsStateWithLifecycle()

    // SAF folder picker for Export (zero storage permissions required)
    val exportFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.exportBackupToFolder(treeUri)
        }
    }

    // SAF file picker for Import / Restore (zero storage permissions required)
    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { documentUri ->
        if (documentUri != null) {
            viewModel.importBackupFromDocument(documentUri)
        }
    }

    // SAF file picker for persistent Document Uploads (text, PDF, image, audio, video, etc.)
    val uploadDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { documentUri ->
        if (documentUri != null) {
            viewModel.uploadDocument(documentUri)
        }
    }

    // SAF file picker for attaching audio, images, video, PDFs, or documents directly in Chat
    val attachChatMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { mediaUri ->
        if (mediaUri != null) {
            viewModel.attachMediaUriToChat(mediaUri)
        }
    }

    var showPdfExportDialog by rememberSaveable { mutableStateOf(false) }
    var pendingPdfOptions by remember { mutableStateOf<PdfExportOptions?>(null) }
    val exportPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { pdfUri ->
        val options = pendingPdfOptions
        pendingPdfOptions = null
        if (pdfUri != null && options != null) {
            viewModel.exportArchiveToPdf(pdfUri, options)
        }
    }

    if (showPdfExportDialog) {
        PdfExportDialog(
            counts = counts,
            onDismiss = { showPdfExportDialog = false },
            onConfirm = { options ->
                showPdfExportDialog = false
                pendingPdfOptions = options
                exportPdfLauncher.launch(PdfArchiveLayoutEngine.suggestedFileName(options))
            },
        )
    }

    // Secondary tabs return cleanly to Chat on system Back
    BackHandler(enabled = selectedTab != CompanionTab.CHAT) {
        viewModel.selectTab(CompanionTab.CHAT)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .drawBehind {
                // Deep midnight workspace atmosphere from mama-ui-visuals (.workspace)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(CyanPrimary.copy(alpha = 0.08f), Color.Transparent),
                        center = Offset(size.width * 0.10f, size.height * 0.08f),
                        radius = size.maxDimension * 0.52f,
                    ),
                    radius = size.maxDimension * 0.52f,
                    center = Offset(size.width * 0.10f, size.height * 0.08f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(WorkspaceVioletGlow, Color.Transparent),
                        center = Offset(size.width * 0.82f, size.height * 0.98f),
                        radius = size.maxDimension * 0.62f,
                    ),
                    radius = size.maxDimension * 0.62f,
                    center = Offset(size.width * 0.82f, size.height * 0.98f),
                )
            },
    ) {
        val useNavigationRail = maxWidth >= 700.dp

        val activeScreenContent: @Composable (Modifier) -> Unit = { contentMod ->
            Box(
                modifier = contentMod.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                    .widthIn(max = 840.dp)
                    .fillMaxSize(),
                ) {
                notice?.takeIf { it.isError }?.let { currentNotice ->
                        NoticeBanner(
                            notice = currentNotice,
                            onDismiss = { viewModel.dismissNotice() },
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                        )
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        androidx.compose.runtime.CompositionLocalProvider(
                            com.example.ui.components.LocalReduceMotion provides settings.reduceMotion,
                            com.example.ui.components.LocalLooks provides com.example.ui.components.FavoriteLooks(
                                settings.favoriteLooks,
                                { looks -> viewModel.saveSettings(settings.copy(favoriteLooks = looks)) },
                            ),
                        ) {
                            tabs.SaveableStateProvider(selectedTab.name) {
                                when (selectedTab) {
                                    CompanionTab.CHAT -> ChatScreen(
                                        canLoadEarlier = canLoadEarlier,
                                        draft = draft,
                                        onLoadEarlier = viewModel::loadEarlier,
                                        onDiscardLocation = viewModel::discardLocation,
                                        retry = notice?.title == com.example.ui.CHAT_FAILURE,
                                        messages = chatMessages,
                                        settings = settings,
                                        sensorState = sensorState,
                                        pendingAttachments = pendingAttachments,
                                        isSending = isSendingChat,
                                        avatarReaction = avatarReaction,
                                        onPromptDraftChanged = viewModel::onChatDraftChanged,
                                        onAttachMedia = { attachChatMediaLauncher.launch(arrayOf("*/*")) },
                                        onRemovePendingAttachment = viewModel::removePendingAttachment,
                                        onSend = viewModel::sendChatMessage,
                                        onClearChat = viewModel::clearChat,
                                        onOpenSettings = { viewModel.selectTab(CompanionTab.SETTINGS) },
                                        onTriggerStatus = viewModel::attachDeviceStatus,
                                        onTriggerCoarseLocation = { viewModel.triggerCoarseLocation(attach = true) },
                                        onTriggerSpeak = viewModel::triggerSpeak,
                                        onTriggerCamera = viewModel::triggerCameraSnapshot,
                                        onDiscardCameraSnapshot = viewModel::discardCameraSnapshot,
                                        onUpdateAvatar = viewModel::updateAvatar,
                                        onAskAiToCustomizeAvatar = viewModel::askAiToCustomizeAvatar,
                                        hormones = hormones,
                                        operatingMode = operatingMode,
                                        onToggleBioSleep = viewModel::toggleBioSleep,
                                        onTriggerBioPulse = viewModel::triggerBioPulse,
                                    )
                                    CompanionTab.VAULT -> MemoryVaultScreen(
                                        memories = memories,
                                        documents = documents,
                                        counts = counts,
                                        isTransferringSaf = isTransferringSaf,
                                        lastSafSummary = lastSafSummary,
                                        onSaveMemory = viewModel::saveMemory,
                                        onTogglePin = viewModel::togglePin,
                                        onDeleteMemory = viewModel::deleteMemory,
                                        onUploadDocument = { uploadDocumentLauncher.launch(arrayOf("*/*")) },
                                        onUpdateDocumentMetadata = viewModel::updateDocumentMetadata,
                                        onDeleteDocument = viewModel::deleteDocument,
                                        onAttachDocumentToChat = viewModel::attachDocumentToChat,
                                        onRequestExportFolder = { exportFolderLauncher.launch(null) },
                                        onRequestImportFile = {
                                            importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                                        },
                                        onRequestExportPdf = { showPdfExportDialog = true },
                                        notebooks = notebooks,
                                        notebookSources = notebookSources,
                                        notebookNotes = notebookNotes,
                                        journalEntries = journalEntries,
                                        notebookUiState = notebookUiState,
                                        onSelectNotebook = viewModel::selectNotebook,
                                        onSaveNotebook = { existing, title, desc, pinned ->
                                            viewModel.saveNotebook(existing, title, desc, pinned)
                                        },
                                        onToggleNotebookPin = viewModel::toggleNotebookPin,
                                        onDeleteNotebook = viewModel::deleteNotebook,
                                        onAddDocumentSourceToNotebook = viewModel::addDocumentSourceToNotebook,
                                        onAddMemorySourceToNotebook = viewModel::addMemorySourceToNotebook,
                                        onAddJournalSourceToNotebook = viewModel::addJournalSourceToNotebook,
                                        onAddCustomSourceToNotebook = viewModel::addNoteSourceToNotebook,
                                        onRemoveNotebookSource = viewModel::removeNotebookSource,
                                        onAskGeminiNotebook = viewModel::askGeminiNotebook,
                                        onClearNotebookStreamState = viewModel::clearNotebookStreamState,
                                        onGenerateNotebookStudio = viewModel::generateNotebookStudio,
                                        onSaveManualNotebookNote = viewModel::saveManualNotebookNote,
                                        onDeleteNotebookNote = viewModel::deleteNotebookNote,
                                        onSaveNotebookNoteToMemory = viewModel::saveNotebookNoteToMemory,
                                        onSendNotebookTextToChat = viewModel::sendNotebookTextToChat,
                                        mcpConfigured = settings.mcpEnabled && settings.mcpServerUrl.isNotBlank(),
                                        currentMcpUrl = settings.mcpServerUrl,
                                        onSetNotebookSourceMode = viewModel::setNotebookSourceMode,
                                        onConnectNotebookLm = viewModel::connectLocalNotebookLm,
                                        onRefreshRemoteNotebooks = viewModel::refreshRemoteNotebookLmList,
                                        onSelectRemoteNotebook = viewModel::selectRemoteNotebookLm,
                                        onAskRemoteNotebook = viewModel::askRemoteNotebookLm,
                                        onSaveRemoteAnswerToNote = viewModel::saveRemoteNotebookLmNote,
                                        onSaveRemoteAnswerToMemory = viewModel::saveRemoteAnswerToMemory,
                                        memoryAuditState = memoryAuditState,
                                        onRefreshMemoryAudit = viewModel::refreshMemoryAudit,
                                        reviewHistory = memoryReviewHistory,
                                        legacyAllowlist = com.example.data.local.SecurityContextPolicy.parseAllowlistCsv(settings.legacyCoreAllowlistCsv),
                                        reviewStatusMessage = reviewStatusMessage,
                                        onApplySingleReview = viewModel::applySingleMemoryReview,
                                        onApplyBulkReview = viewModel::applyBulkMemoryReview,
                                        onUndoReviewBatch = viewModel::undoReviewBatch,
                                        onUndoReviewEntry = viewModel::undoSingleReviewEntry,
                                        onDismissReviewStatus = viewModel::dismissReviewStatus,
                                    )
                                    CompanionTab.JOURNAL -> JournalScreen(
                                        entries = journalEntries,
                                        onSaveEntry = viewModel::saveJournalEntry,
                                        onDeleteEntry = viewModel::deleteJournalEntry,
                                        onRequestExportPdf = { showPdfExportDialog = true },
                                        isExportingPdf = isTransferringSaf,
                                    )
                                    CompanionTab.SETTINGS -> SettingsStatusScreen(
                                        onOpenVault = { viewModel.selectTab(CompanionTab.VAULT) },
                                        settings = settings,
                                        counts = counts,
                                        logs = diagnosticLogs,
                                        auditMeta = auditMeta,
                                        sensorState = sensorState,
                                        discordConnectionState = discordConnectionState,
                                        onSaveSettings = viewModel::saveSettings,
                                        onUpdateSensorToggle = viewModel::updateSensorToggle,
                                        onClearSecrets = viewModel::clearStoredSecrets,
                                        onStartDiscordBridge = viewModel::startDiscordBridge,
                                        onStopDiscordBridge = viewModel::stopDiscordBridge,
                                        onTriggerStatus = { viewModel.triggerDeviceStatus() },
                                        onTriggerCoarseLocation = { viewModel.triggerCoarseLocation() },
                                        onTriggerSpeak = viewModel::triggerSpeak,
                                        piperVoices = piperVoices,
                                        piperStatus = piperStatus,
                                        isTestingPiper = isTestingPiper,
                                        onTestPiperConnection = viewModel::testPiperConnection,
                                        onTriggerCamera = viewModel::triggerCameraSnapshot,
                                        onDiscardCameraSnapshot = viewModel::discardCameraSnapshot,
                                        onPermissionDenied = { msg ->
                                            viewModel.showNotice("Permission Required", msg, isError = true)
                                        },
                                        bioRuntimeStatus = bioRuntimeStatus,
                                        hormones = hormones,
                                        operatingMode = operatingMode,
                                        onSetAlwaysOnBackground = viewModel::setAlwaysOnBackground,
                                        onSetPushNotifications = viewModel::setPushNotifications,
                                        onToggleBioSleep = viewModel::toggleBioSleep,
                                        onTriggerBioPulse = viewModel::triggerBioPulse,
                                        onSendTestNotification = viewModel::sendTestPushNotification,
                                        avatarReaction = avatarReaction,
                                        onUpdateAvatar = viewModel::updateAvatar,
                                        onAskAiToCustomizeAvatar = viewModel::askAiToCustomizeAvatar,
                                        onEnsureAdhdPromptInVault = viewModel::ensureAdhdPromptPdfInVault,
                                        agentGatewayPanel = { agentSession.Panel() },
                                    )
                                }
                            }
                        }
                    }
                }
                notice?.takeUnless { it.isError }?.let { status ->
                    androidx.compose.material3.Snackbar(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).widthIn(max = 520.dp),
                        action = { TextButton(onClick = viewModel::dismissNotice) { Text("Dismiss", color = CyanPrimary) } },
                        containerColor = ObsidianSurface,
                        contentColor = Color.White,
                    ) { Text("${status.title}  ·  ${status.message}") }
                }
            }
        }

        if (useNavigationRail) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                NavigationRail(
                    containerColor = ObsidianSurface.copy(alpha = 0.95f),
                    modifier = Modifier
                        .fillMaxHeight()
                        .drawBehind {
                            drawLine(
                                color = GlassBorder,
                                start = Offset(size.width, 0f),
                                end = Offset(size.width, size.height),
                                strokeWidth = 1.dp.toPx(),
                            )
                        },
                ) {
                    NAV_DESTINATIONS.forEach { dest ->
                        val selected = selectedTab == dest.tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { viewModel.selectTab(dest.tab) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                    contentDescription = stringResource(dest.labelRes),
                                )
                            },
                            label = { Text(stringResource(dest.labelRes)) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            ),
                            modifier = Modifier.testTag(dest.testTag),
                        )
                    }
                }
                activeScreenContent(Modifier.weight(1f))
            }
        } else {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    NavigationBar(
                        containerColor = ObsidianSurface.copy(alpha = 0.97f),
                        windowInsets = WindowInsets.navigationBars,
                        modifier = Modifier.drawBehind {
                            drawLine(
                                color = GlassBorder,
                                start = Offset(0f, 0f),
                                end = Offset(size.width, 0f),
                                strokeWidth = 1.dp.toPx(),
                            )
                        },
                    ) {
                        NAV_DESTINATIONS.forEach { dest ->
                            val selected = selectedTab == dest.tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(dest.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes),
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                },
            ) { innerPadding ->
            activeScreenContent(Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding())
            }
        }
    }
}

@Composable
private fun NoticeBanner(
    notice: BannerNotice,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (notice.isError) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.9f)
        } else {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f)
        },
        border = BorderStroke(
            1.dp,
            if (notice.isError) {
                MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            },
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = notice.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (notice.isError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                )
                Text(
                    text = notice.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (notice.isError) {
                        MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f)
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f)
                    },
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("notice_dismiss_button"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.action_dismiss),
                    tint = if (notice.isError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                )
            }
        }
    }
}
