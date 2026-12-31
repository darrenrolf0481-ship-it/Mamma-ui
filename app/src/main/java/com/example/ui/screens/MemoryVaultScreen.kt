package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.ai.NotebookStudioMode
import com.example.data.DocumentStorageManager
import com.example.data.backup.SafTransferSummary
import com.example.data.local.DocumentEntity
import com.example.data.local.JournalEntryEntity
import com.example.data.local.BulkReviewPreview
import com.example.data.local.MemoryAuditState
import com.example.data.local.MemoryReviewAction
import com.example.data.local.MemoryReviewHistoryEntity
import com.example.data.local.SecurityContextPolicy
import com.example.ui.components.MemoryHealthPanel
import com.example.ui.components.MemoryReviewPanel
import com.example.data.local.MemoryEntity
import com.example.data.local.NotebookEntity
import com.example.data.local.NotebookNoteEntity
import com.example.data.local.NotebookSourceEntity
import com.example.tools.RemoteNotebookLmItem
import com.example.ui.NotebookSourceMode
import com.example.ui.NotebookWorkspaceUiState
import com.example.ui.VaultCounts
import com.example.ui.components.AcornDivider
import com.example.ui.components.GeminiNotebookPane
import com.example.ui.components.SquirrelCanopyBackdrop
import com.example.ui.components.SquirrelCrestEmblem
import com.example.ui.components.MemoryGalaxyView
import com.example.ui.components.StabilityAccentBar
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val VAULT_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy • HH:mm").withZone(ZoneId.systemDefault())

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryVaultScreen(
    memories: List<MemoryEntity>,
    counts: VaultCounts,
    isTransferringSaf: Boolean,
    lastSafSummary: SafTransferSummary?,
    onSaveMemory: (existing: MemoryEntity?, title: String, body: String, tags: String, pinned: Boolean) -> Unit,
    onTogglePin: (MemoryEntity) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onRequestExportFolder: () -> Unit,
    onRequestImportFile: () -> Unit,
    onRequestExportPdf: () -> Unit = {},
    modifier: Modifier = Modifier,
    documents: List<DocumentEntity> = emptyList(),
    onUploadDocument: () -> Unit = {},
    onUpdateDocumentMetadata: (DocumentEntity, String, String) -> Unit = { _, _, _ -> },
    onDeleteDocument: (DocumentEntity) -> Unit = {},
    onAttachDocumentToChat: (DocumentEntity) -> Unit = {},
    notebooks: List<NotebookEntity> = emptyList(),
    notebookSources: List<NotebookSourceEntity> = emptyList(),
    notebookNotes: List<NotebookNoteEntity> = emptyList(),
    journalEntries: List<JournalEntryEntity> = emptyList(),
    notebookUiState: NotebookWorkspaceUiState = NotebookWorkspaceUiState(),
    onSelectNotebook: (String?) -> Unit = {},
    onSaveNotebook: (NotebookEntity?, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    onToggleNotebookPin: (NotebookEntity) -> Unit = {},
    onDeleteNotebook: (String) -> Unit = {},
    onAddDocumentSourceToNotebook: (String, DocumentEntity) -> Unit = { _, _ -> },
    onAddMemorySourceToNotebook: (String, MemoryEntity) -> Unit = { _, _ -> },
    onAddJournalSourceToNotebook: (String, JournalEntryEntity) -> Unit = { _, _ -> },
    onAddCustomSourceToNotebook: (String, String, String) -> Unit = { _, _, _ -> },
    onRemoveNotebookSource: (String) -> Unit = {},
    onAskGeminiNotebook: (String, String) -> Unit = { _, _ -> },
    onClearNotebookStreamState: () -> Unit = {},
    onGenerateNotebookStudio: (String, NotebookStudioMode) -> Unit = { _, _ -> },
    onSaveManualNotebookNote: (String, String, String) -> Unit = { _, _, _ -> },
    onDeleteNotebookNote: (String) -> Unit = {},
    onSaveNotebookNoteToMemory: (NotebookNoteEntity) -> Unit = {},
    onSendNotebookTextToChat: (String) -> Unit = {},
    mcpConfigured: Boolean = false,
    currentMcpUrl: String = "",
    onSetNotebookSourceMode: (NotebookSourceMode) -> Unit = {},
    onConnectNotebookLm: (String, String) -> Unit = { _, _ -> },
    onRefreshRemoteNotebooks: () -> Unit = {},
    onSelectRemoteNotebook: (RemoteNotebookLmItem?) -> Unit = {},
    onAskRemoteNotebook: (String, String) -> Unit = { _, _ -> },
    onSaveRemoteAnswerToNote: (String, String, String) -> Unit = { _, _, _ -> },
    onSaveRemoteAnswerToMemory: (String, String) -> Unit = { _, _ -> },
    memoryAuditState: MemoryAuditState = MemoryAuditState.Idle,
    onRefreshMemoryAudit: () -> Unit = {},
    reviewHistory: List<MemoryReviewHistoryEntity> = emptyList(),
    legacyAllowlist: Set<String> = emptySet(),
    reviewStatusMessage: String? = null,
    onApplySingleReview: (MemoryEntity, MemoryReviewAction) -> Unit = { _, _ -> },
    onApplyBulkReview: (BulkReviewPreview) -> Unit = {},
    onUndoReviewBatch: (String) -> Unit = {},
    onUndoReviewEntry: (MemoryReviewHistoryEntity) -> Unit = {},
    onDismissReviewStatus: () -> Unit = {},
) {
    var vaultMode by rememberSaveable { mutableStateOf("MEMORIES") } // "MEMORIES", "GALAXY", "GALAXY_3D", "DOCUMENTS", or "NOTEBOOKS"
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var pinnedOnly by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editingMemory = memories.firstOrNull { it.id == editingId }
    var sort by rememberSaveable { mutableStateOf("Newest") }
    var tagFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var sortMenu by remember { mutableStateOf(false) }
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var deletingMemory by remember { mutableStateOf<MemoryEntity?>(null) }
    var editingDocument by remember { mutableStateOf<DocumentEntity?>(null) }
    var deletingDocument by remember { mutableStateOf<DocumentEntity?>(null) }

    val filteredDocuments = remember(documents, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            documents
        } else {
            documents.filter { doc ->
                doc.fileName.lowercase().contains(q) ||
                    doc.category.lowercase().contains(q) ||
                    doc.mimeType.lowercase().contains(q) ||
                    doc.notes.lowercase().contains(q) ||
                    doc.tags.lowercase().contains(q) ||
                    doc.extractedText.lowercase().contains(q)
            }
        }
    }

    val filtered = remember(memories, searchQuery, pinnedOnly, sort, tagFilter) {
        val q = searchQuery.trim().lowercase()
        memories.filter { mem ->
            val matchesPin = !pinnedOnly || mem.pinned
            val matchesQuery = q.isEmpty() ||
                mem.title.lowercase().contains(q) ||
                mem.body.lowercase().contains(q) ||
                mem.tags.lowercase().contains(q)
            matchesPin && matchesQuery && (tagFilter == null || tagFilter in mem.tagList())
        }.sortedWith(compareByDescending<MemoryEntity> { it.pinned }.then(
            when (sort) {
                "Oldest" -> compareBy { it.createdAt }
                "Title" -> compareBy { it.title.lowercase() }
                "Updated" -> compareByDescending { it.updatedAt }
                else -> compareByDescending { it.createdAt }
            }
        ))
    }

    Box(modifier = modifier.fillMaxSize()) {
        SquirrelCanopyBackdrop()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header styled with Midnight Glass + stability accent bar (hidden in Galaxy / 3D modes and inside open Notebook detail for viewport space)
            val hideHeader = vaultMode == "GALAXY" ||
                vaultMode == "GALAXY_3D" ||
                (vaultMode == "NOTEBOOKS" && (notebookUiState.selectedNotebookId != null || notebookUiState.selectedRemoteNotebookId != null))
            if (!hideHeader) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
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
                                    .background(MaterialTheme.colorScheme.tertiaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                SquirrelCrestEmblem(size = 32.dp, showHalo = false)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.vault_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "${counts.totalMemories} memories (${counts.pinnedMemories} pinned) • ${counts.totalJournals} journal days • ${counts.totalDocuments} docs • ${counts.totalNotebooks} notebooks",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.85f),
                                )
                            }
                        }

                        // SAF Backup & Restore Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = onRequestExportFolder,
                                enabled = !isTransferringSaf,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("vault_export_button"),
                            ) {
                                if (isTransferringSaf) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Upload,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.vault_export_button))
                            }

                            OutlinedButton(
                                onClick = onRequestImportFile,
                                enabled = !isTransferringSaf,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("vault_import_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Download,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.vault_import_button),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onRequestExportPdf,
                            enabled = !isTransferringSaf && (counts.totalJournals > 0 || counts.totalMemories > 0),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("vault_export_pdf_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PictureAsPdf,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.vault_export_pdf_button),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        if (lastSafSummary != null) {
                            Text(
                                text = "Last SAF sync (${lastSafSummary.fileName}): Memories ${lastSafSummary.memoriesBefore}→${lastSafSummary.memoriesAfter}, Journal ${lastSafSummary.journalsBefore}→${lastSafSummary.journalsAfter}, Docs ${lastSafSummary.documentsBefore}→${lastSafSummary.documentsAfter}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Vault section switcher: Memories, Animated Galaxy, and Persistent Documents
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = vaultMode == "MEMORIES",
                    onClick = { vaultMode = "MEMORIES" },
                    label = { Text("Memories (${counts.totalMemories})") },
                    modifier = Modifier.testTag("vault_mode_memories_chip"),
                )
                FilterChip(
                    selected = vaultMode == "GALAXY",
                    onClick = { vaultMode = "GALAXY" },
                    label = { Text("Galaxy") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.testTag("vault_mode_galaxy_chip"),
                )
                FilterChip(
                    selected = vaultMode == "GALAXY_3D",
                    onClick = { vaultMode = "GALAXY_3D" },
                    label = { Text("3D Galaxy") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.ViewInAr,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.testTag("vault_mode_galaxy_3d_chip"),
                )
                FilterChip(
                    selected = vaultMode == "DOCUMENTS",
                    onClick = { vaultMode = "DOCUMENTS" },
                    label = { Text("Documents (${counts.totalDocuments})") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.AttachFile,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.testTag("vault_mode_documents_chip"),
                )
                FilterChip(
                    selected = vaultMode == "NOTEBOOKS",
                    onClick = { vaultMode = "NOTEBOOKS" },
                    label = { Text("Notebooks (${notebooks.size})") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.testTag("vault_mode_notebooks_chip"),
                )
                FilterChip(
                    selected = vaultMode == "HEALTH",
                    onClick = {
                        vaultMode = "HEALTH"
                        if (memoryAuditState is MemoryAuditState.Idle) {
                            onRefreshMemoryAudit()
                        }
                    },
                    label = { Text("Health") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.testTag("vault_mode_health_chip"),
                )
                FilterChip(
                    selected = vaultMode == "REVIEW",
                    onClick = { vaultMode = "REVIEW" },
                    label = { Text("Review") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.testTag("vault_mode_review_chip"),
                )
            }

            if (vaultMode == "REVIEW") {
                MemoryReviewPanel(
                    memories = memories,
                    history = reviewHistory,
                    legacyAllowlist = legacyAllowlist,
                    statusMessage = reviewStatusMessage,
                    onApplySingle = onApplySingleReview,
                    onApplyBulk = onApplyBulkReview,
                    onUndoBatch = onUndoReviewBatch,
                    onUndoEntry = onUndoReviewEntry,
                    onDismissStatus = onDismissReviewStatus,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else if (vaultMode == "HEALTH") {
                MemoryHealthPanel(
                    state = memoryAuditState,
                    onRefresh = onRefreshMemoryAudit,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else if (vaultMode == "GALAXY" || vaultMode == "GALAXY_3D") {
                MemoryGalaxyView(
                    memories = memories,
                    onTogglePin = onTogglePin,
                    onEditMemory = { memory ->
                        editingId = memory.id
                        showEditor = true
                    },
                    initial3DMode = vaultMode == "GALAXY_3D",
                    on3DModeChange = { enabled ->
                        vaultMode = if (enabled) "GALAXY_3D" else "GALAXY"
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else if (vaultMode == "NOTEBOOKS") {
                GeminiNotebookPane(
                    notebooks = notebooks,
                    allSources = notebookSources,
                    allNotes = notebookNotes,
                    documents = documents,
                    memories = memories,
                    journalEntries = journalEntries,
                    uiState = notebookUiState,
                    onSelectNotebook = onSelectNotebook,
                    onSaveNotebook = onSaveNotebook,
                    onTogglePin = onToggleNotebookPin,
                    onDeleteNotebook = onDeleteNotebook,
                    onAddDocumentSource = onAddDocumentSourceToNotebook,
                    onAddMemorySource = onAddMemorySourceToNotebook,
                    onAddJournalSource = onAddJournalSourceToNotebook,
                    onAddCustomSource = onAddCustomSourceToNotebook,
                    onRemoveSource = onRemoveNotebookSource,
                    onAskGemini = onAskGeminiNotebook,
                    onClearStreamState = onClearNotebookStreamState,
                    onGenerateStudio = onGenerateNotebookStudio,
                    onSaveManualNote = onSaveManualNotebookNote,
                    onDeleteNote = onDeleteNotebookNote,
                    onSaveNoteToMemory = onSaveNotebookNoteToMemory,
                    onSendToChat = onSendNotebookTextToChat,
                    onUploadDocument = onUploadDocument,
                    mcpConfigured = mcpConfigured,
                    currentMcpUrl = currentMcpUrl,
                    onSetSourceMode = onSetNotebookSourceMode,
                    onConnectNotebookLm = onConnectNotebookLm,
                    onRefreshRemoteNotebooks = onRefreshRemoteNotebooks,
                    onSelectRemoteNotebook = onSelectRemoteNotebook,
                    onAskRemoteNotebook = onAskRemoteNotebook,
                    onSaveRemoteAnswerToNote = onSaveRemoteAnswerToNote,
                    onSaveRemoteAnswerToMemory = onSaveRemoteAnswerToMemory,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else {
                // Search + Pinned filter
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.vault_search_placeholder),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f),
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_search_input"),
                    )
                }
                if (vaultMode == "MEMORIES") {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = pinnedOnly,
                        onClick = { pinnedOnly = !pinnedOnly },
                        label = { Text(stringResource(R.string.vault_filter_pinned)) },
                        leadingIcon = {
                            Icon(
                                imageVector = if (pinnedOnly) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        modifier = Modifier.testTag("vault_pinned_filter_chip"),
                    )
                    Box {
                        TextButton(onClick = { sortMenu = true }) { Text(sort) }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            listOf("Newest", "Oldest", "Title", "Updated").forEach { option ->
                                DropdownMenuItem(text = { Text(option) }, onClick = { sort = option; sortMenu = false })
                            }
                        }
                    }
                    tagFilter?.let { tag ->
                        FilterChip(selected = true, onClick = { tagFilter = null }, label = { Text("#$tag ×") })
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = onUploadDocument,
                        enabled = !isTransferringSaf,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_upload_document_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AttachFile,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Upload Document (Text, PDF, Image, Audio…)")
                    }
                    Text(
                        text = "Documents stay locally (up to 100 MB each) and export outside the APK in SAF backups. Camera snapshots remain RAM-only.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // List of memories OR uploaded documents
            if (vaultMode == "DOCUMENTS") {
                if (filteredDocuments.isEmpty()) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(28.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Description,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(34.dp),
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = if (documents.isEmpty()) "No documents uploaded yet" else "No matching documents",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = if (documents.isEmpty()) {
                                    "Upload text, Markdown, PDF, images, audio, or other files. They stay on-device and back up outside the APK via SAF Export."
                                } else {
                                    "Try a different search keyword."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(bottom = 84.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(filteredDocuments, key = { _, doc -> doc.id }) { _, doc ->
                            DocumentCard(
                                document = doc,
                                onAttachToChat = { onAttachDocumentToChat(doc) },
                                onEdit = { editingDocument = doc },
                                onDelete = { deletingDocument = doc },
                            )
                        }
                    }
                }
            } else if (filtered.isEmpty()) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(28.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = if (memories.isEmpty()) {
                                stringResource(R.string.vault_empty_title)
                            } else {
                                stringResource(R.string.vault_empty_search)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (memories.isEmpty()) stringResource(R.string.vault_empty_body) else "Try a different search or filter.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 84.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(filtered, key = { _, memory -> memory.id }) { index, memory ->
                        if (index == 0 || filtered[index - 1].pinned != memory.pinned) {
                            Text(if (memory.pinned) "Pinned" else "Memories", style = MaterialTheme.typography.titleMedium)
                        }
                        MemoryCard(
                            memory = memory,
                            onTag = { tagFilter = it },
                            onTogglePin = { onTogglePin(memory) },
                            onEdit = {
                                editingId = memory.id
                                showEditor = true
                            },
                            onDelete = { deletingMemory = memory },
                        )
                    }
                }
            }
            }
        }

        if (vaultMode != "GALAXY" && vaultMode != "GALAXY_3D" && vaultMode != "NOTEBOOKS") {
            FloatingActionButton(
                onClick = {
                    if (vaultMode == "DOCUMENTS") {
                        onUploadDocument()
                    } else {
                        editingId = null
                        showEditor = true
                    }
                },
                containerColor = MaterialTheme.colorScheme.tertiary,
                contentColor = MaterialTheme.colorScheme.onTertiary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(20.dp)
                    .testTag("vault_add_fab"),
            ) {
                Icon(
                    imageVector = if (vaultMode == "DOCUMENTS") Icons.Filled.AttachFile else Icons.Filled.Add,
                    contentDescription = if (vaultMode == "DOCUMENTS") "Upload document" else stringResource(R.string.vault_add_cd),
                )
            }
        }
    }

    val docToEdit = editingDocument
    if (docToEdit != null) {
        DocumentMetadataDialog(
            document = docToEdit,
            onDismiss = { editingDocument = null },
            onSave = { notes, tags ->
                onUpdateDocumentMetadata(docToEdit, notes, tags)
                editingDocument = null
            },
        )
    }

    val docToDelete = deletingDocument
    if (docToDelete != null) {
        AlertDialog(
            onDismissRequest = { deletingDocument = null },
            title = { Text("Delete document?") },
            text = {
                Text("This permanently removes \"${docToDelete.fileName}\" from local storage. Consider exporting a SAF backup first.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteDocument(docToDelete)
                        deletingDocument = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("vault_doc_delete_confirm_button"),
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingDocument = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showEditor && (editingId == null || editingMemory != null)) {
        MemoryEditorDialog(
            initial = editingMemory,
            onDismiss = { showEditor = false },
            onSave = { title, body, tags, pinned ->
                onSaveMemory(editingMemory, title, body, tags, pinned)
                showEditor = false
            },
        )
    }

    val pendingDelete = deletingMemory
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { deletingMemory = null },
            title = { Text(stringResource(R.string.vault_delete_dialog_title)) },
            text = {
                Text("${stringResource(R.string.vault_delete_dialog_body)}\n\n\"${pendingDelete.title}\"")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteMemory(pendingDelete.id)
                        deletingMemory = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("vault_delete_confirm_button"),
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingMemory = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemoryCard(
    memory: MemoryEntity,
    onTag: (String) -> Unit,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val updatedLabel = VAULT_DATE_FORMATTER.format(Instant.ofEpochMilli(memory.updatedAt))

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
        border = BorderStroke(
            width = 1.dp,
            color = if (memory.pinned) {
                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.48f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("memory_card_${memory.id}"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = memory.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = updatedLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                IconButton(onClick = onTogglePin) {
                    Icon(
                        imageVector = if (memory.pinned) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                        contentDescription = stringResource(R.string.vault_pin_cd),
                        tint = if (memory.pinned) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Memory actions") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
                        DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                    }
                }
            }

            if (memory.body.isNotBlank()) {
                var expanded by rememberSaveable(memory.id) { mutableStateOf(false) }
                var overflow by remember(memory.body) { mutableStateOf(false) }
                Text(
                    maxLines = if (expanded) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow },
                    text = memory.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                )
                if (overflow || expanded) TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Show less" else "Read more")
                }
            }

            val tags = memory.tagList()
            if (tags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    tags.forEach { tag ->
                        Surface(
                            modifier = Modifier.clickable { onTag(tag) },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryEditorDialog(
    initial: MemoryEntity?,
    onDismiss: () -> Unit,
    onSave: (title: String, body: String, tags: String, pinned: Boolean) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf(initial?.title ?: "") }
    var body by rememberSaveable { mutableStateOf(initial?.body ?: "") }
    var tags by rememberSaveable { mutableStateOf(initial?.tags ?: "") }
    var pinned by rememberSaveable { mutableStateOf(initial?.pinned ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initial == null) {
                    stringResource(R.string.vault_editor_new_title)
                } else {
                    stringResource(R.string.vault_editor_edit_title)
                }
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.vault_field_title)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("memory_title_input"),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text(stringResource(R.string.vault_field_body)) },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("memory_body_input"),
                )
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    label = { Text(stringResource(R.string.vault_field_tags)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("memory_tags_input"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.vault_field_pinned),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(
                        checked = pinned,
                        onCheckedChange = { pinned = it },
                        modifier = Modifier.testTag("memory_pin_switch"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, body, tags, pinned) },
                enabled = title.isNotBlank() || body.isNotBlank(),
                modifier = Modifier.testTag("memory_save_button"),
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun DocumentCard(
    document: DocumentEntity,
    onAttachToChat: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            text = document.category,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    Text(
                        text = document.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = DocumentStorageManager.formatByteSize(document.byteSize),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (document.notes.isNotBlank()) {
                Text(
                    text = document.notes,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (document.extractedText.isNotBlank()) {
                Text(
                    text = document.extractedText.take(260),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${document.mimeType} • ${VAULT_DATE_FORMATTER.format(Instant.ofEpochMilli(document.updatedAt))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onAttachToChat) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Attach document to chat",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Edit document notes",
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = "Delete document",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentMetadataDialog(
    document: DocumentEntity,
    onDismiss: () -> Unit,
    onSave: (notes: String, tags: String) -> Unit,
) {
    var notes by rememberSaveable(document.id) { mutableStateOf(document.notes) }
    var tags by rememberSaveable(document.id) { mutableStateOf(document.tags) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Document Notes") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${document.fileName} (${document.category}, ${DocumentStorageManager.formatByteSize(document.byteSize)})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes / Context for Mama") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    label = { Text("Tags (comma separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(notes, tags) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
