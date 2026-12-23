package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.NotebookStudioMode
import com.example.data.local.DocumentEntity
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.NotebookEntity
import com.example.data.local.NotebookNoteEntity
import com.example.data.local.NotebookSourceEntity
import com.example.tools.RemoteNotebookLmItem
import com.example.ui.NotebookSourceMode
import com.example.ui.NotebookStreamUiState
import com.example.ui.NotebookWorkspaceUiState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val NOTEBOOK_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d • HH:mm").withZone(ZoneId.systemDefault())

@Composable
fun GeminiNotebookPane(
    notebooks: List<NotebookEntity>,
    allSources: List<NotebookSourceEntity>,
    allNotes: List<NotebookNoteEntity>,
    documents: List<DocumentEntity>,
    memories: List<MemoryEntity>,
    journalEntries: List<JournalEntryEntity>,
    uiState: NotebookWorkspaceUiState,
    onSelectNotebook: (String?) -> Unit,
    onSaveNotebook: (NotebookEntity?, String, String, Boolean) -> Unit,
    onTogglePin: (NotebookEntity) -> Unit,
    onDeleteNotebook: (String) -> Unit,
    onAddDocumentSource: (String, DocumentEntity) -> Unit,
    onAddMemorySource: (String, MemoryEntity) -> Unit,
    onAddJournalSource: (String, JournalEntryEntity) -> Unit,
    onAddCustomSource: (String, String, String) -> Unit,
    onRemoveSource: (String) -> Unit,
    onAskGemini: (String, String) -> Unit,
    onClearStreamState: () -> Unit,
    onGenerateStudio: (String, NotebookStudioMode) -> Unit,
    onSaveManualNote: (String, String, String) -> Unit,
    onDeleteNote: (String) -> Unit,
    onSaveNoteToMemory: (NotebookNoteEntity) -> Unit,
    onSendToChat: (String) -> Unit,
    onUploadDocument: () -> Unit,
    mcpConfigured: Boolean = false,
    currentMcpUrl: String = "",
    onSetSourceMode: (NotebookSourceMode) -> Unit = {},
    onConnectNotebookLm: (String, String) -> Unit = { _, _ -> },
    onRefreshRemoteNotebooks: () -> Unit = {},
    onSelectRemoteNotebook: (RemoteNotebookLmItem?) -> Unit = {},
    onAskRemoteNotebook: (String, String) -> Unit = { _, _ -> },
    onSaveRemoteAnswerToNote: (String, String, String) -> Unit = { _, _, _ -> },
    onSaveRemoteAnswerToMemory: (String, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showNotebookEditor by rememberSaveable { mutableStateOf(false) }
    var editingNotebook by remember { mutableStateOf<NotebookEntity?>(null) }
    var deletingNotebook by remember { mutableStateOf<NotebookEntity?>(null) }
    var showAddSourceDialog by rememberSaveable { mutableStateOf(false) }
    var showManualNoteDialog by rememberSaveable { mutableStateOf(false) }

    val selectedNotebook = remember(notebooks, uiState.selectedNotebookId) {
        notebooks.firstOrNull { it.id == uiState.selectedNotebookId }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Source switcher: Live NotebookLM (MCP) vs Local On-Device Notebooks
        if (selectedNotebook == null && uiState.selectedRemoteNotebookId == null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val isLive = uiState.sourceMode == NotebookSourceMode.NOTEBOOK_LM
                Button(
                    onClick = { onSetSourceMode(NotebookSourceMode.NOTEBOOK_LM) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).testTag("notebook_mode_live"),
                    colors = if (isLive) {
                        androidx.compose.material3.ButtonDefaults.buttonColors()
                    } else {
                        androidx.compose.material3.ButtonDefaults.outlinedButtonColors()
                    },
                ) {
                    Text("NotebookLM (Live)")
                }
                Button(
                    onClick = { onSetSourceMode(NotebookSourceMode.LOCAL) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).testTag("notebook_mode_local"),
                    colors = if (!isLive) {
                        androidx.compose.material3.ButtonDefaults.buttonColors()
                    } else {
                        androidx.compose.material3.ButtonDefaults.outlinedButtonColors()
                    },
                ) {
                    Text("Local (${notebooks.size})")
                }
            }
        }

        if (uiState.sourceMode == NotebookSourceMode.NOTEBOOK_LM && selectedNotebook == null) {
            LiveNotebookLmPane(
                uiState = uiState,
                mcpConfigured = mcpConfigured,
                currentMcpUrl = currentMcpUrl,
                onConnectNotebookLm = onConnectNotebookLm,
                onRefreshList = onRefreshRemoteNotebooks,
                onSelectRemoteNotebook = onSelectRemoteNotebook,
                onAskRemoteNotebook = onAskRemoteNotebook,
                onSaveAnswerToNotebookLmNote = onSaveRemoteAnswerToNote,
                onSaveAnswerToMemory = onSaveRemoteAnswerToMemory,
                onSendToChat = onSendToChat,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            return@Column
        }

        if (selectedNotebook == null) {
            val filtered = remember(notebooks, searchQuery) {
                val q = searchQuery.trim().lowercase()
                if (q.isEmpty()) notebooks
                else notebooks.filter {
                    it.title.lowercase().contains(q) || it.description.lowercase().contains(q)
                }
            }
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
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
                    placeholder = { Text("Search Gemini notebooks…") },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("notebook_search_input"),
                )
                Button(
                    onClick = {
                        editingNotebook = null
                        showNotebookEditor = true
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("notebook_create_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("New")
                }
            }

            if (filtered.isEmpty()) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (notebooks.isEmpty()) "No Gemini Notebooks yet" else "No matching notebooks",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Group documents, memories, journal days, and notes into focused notebooks powered by Gemini.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (notebooks.isEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    editingNotebook = null
                                    showNotebookEditor = true
                                },
                                modifier = Modifier.testTag("notebook_empty_create_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Create Gemini Notebook")
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(filtered, key = { it.id }) { nb ->
                        val sourceCount = allSources.count { it.notebookId == nb.id }
                        val noteCount = allNotes.count { it.notebookId == nb.id }
                        NotebookListCard(
                            notebook = nb,
                            sourceCount = sourceCount,
                            noteCount = noteCount,
                            onOpen = { onSelectNotebook(nb.id) },
                            onTogglePin = { onTogglePin(nb) },
                            onEdit = {
                                editingNotebook = nb
                                showNotebookEditor = true
                            },
                            onDelete = { deletingNotebook = nb },
                        )
                    }
                }
            }
        }
    } else {
        BackHandler { onSelectNotebook(null) }
        val sources = remember(allSources, selectedNotebook.id) {
            allSources.filter { it.notebookId == selectedNotebook.id }
        }
        val notes = remember(allNotes, selectedNotebook.id) {
            allNotes.filter { it.notebookId == selectedNotebook.id }
        }
        NotebookDetailContent(
            notebook = selectedNotebook,
            sources = sources,
            notes = notes,
            uiState = uiState,
            onBack = { onSelectNotebook(null) },
            onTogglePin = { onTogglePin(selectedNotebook) },
            onEditNotebook = {
                editingNotebook = selectedNotebook
                showNotebookEditor = true
            },
            onOpenAddSource = { showAddSourceDialog = true },
            onOpenManualNote = { showManualNoteDialog = true },
            onRemoveSource = onRemoveSource,
            onAskGemini = { q -> onAskGemini(selectedNotebook.id, q) },
            onClearStreamState = onClearStreamState,
            onGenerateStudio = { mode -> onGenerateStudio(selectedNotebook.id, mode) },
            onDeleteNote = onDeleteNote,
            onSaveNoteToMemory = onSaveNoteToMemory,
            onSendToChat = onSendToChat,
            modifier = modifier,
        )

        if (showAddSourceDialog) {
            AddNotebookSourceDialog(
                existingSources = sources,
                documents = documents,
                memories = memories,
                journalEntries = journalEntries,
                onAddDocument = { doc -> onAddDocumentSource(selectedNotebook.id, doc) },
                onAddMemory = { mem -> onAddMemorySource(selectedNotebook.id, mem) },
                onAddJournal = { entry -> onAddJournalSource(selectedNotebook.id, entry) },
                onAddCustomNote = { title, content -> onAddCustomSource(selectedNotebook.id, title, content) },
                onUploadDocument = onUploadDocument,
                onDismiss = { showAddSourceDialog = false },
            )
        }

        if (showManualNoteDialog) {
            ManualNotebookNoteDialog(
                onDismiss = { showManualNoteDialog = false },
                onSave = { title, body ->
                    onSaveManualNote(selectedNotebook.id, title, body)
                    showManualNoteDialog = false
                },
            )
        }
        }
    }

    if (showNotebookEditor) {
        NotebookEditorDialog(
            initial = editingNotebook,
            onDismiss = { showNotebookEditor = false },
            onSave = { title, description, pinned ->
                onSaveNotebook(editingNotebook, title, description, pinned)
                showNotebookEditor = false
            },
        )
    }

    deletingNotebook?.let { pendingDelete ->
        DeleteNotebookDialog(
            notebook = pendingDelete,
            onDismiss = { deletingNotebook = null },
            onConfirm = {
                onDeleteNotebook(pendingDelete.id)
                deletingNotebook = null
            },
        )
    }
}

@Composable
private fun NotebookListCard(
    notebook: NotebookEntity,
    sourceCount: Int,
    noteCount: Int,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
        border = BorderStroke(
            width = 1.dp,
            color = if (notebook.pinned) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.52f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .testTag("notebook_card_${notebook.id}"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = notebook.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$sourceCount source(s) • $noteCount note(s) • ${NOTEBOOK_DATE_FORMATTER.format(Instant.ofEpochMilli(notebook.updatedAt))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    )
                }
                IconButton(onClick = onTogglePin) {
                    Icon(
                        imageVector = if (notebook.pinned) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                        contentDescription = "Pin notebook",
                        tint = if (notebook.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = "Edit notebook",
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "Delete notebook",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (notebook.description.isNotBlank()) {
                Text(
                    text = notebook.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotebookDetailContent(
    notebook: NotebookEntity,
    sources: List<NotebookSourceEntity>,
    notes: List<NotebookNoteEntity>,
    uiState: NotebookWorkspaceUiState,
    onBack: () -> Unit,
    onTogglePin: () -> Unit,
    onEditNotebook: () -> Unit,
    onOpenAddSource: () -> Unit,
    onOpenManualNote: () -> Unit,
    onRemoveSource: (String) -> Unit,
    onAskGemini: (String) -> Unit,
    onClearStreamState: () -> Unit,
    onGenerateStudio: (NotebookStudioMode) -> Unit,
    onDeleteNote: (String) -> Unit,
    onSaveNoteToMemory: (NotebookNoteEntity) -> Unit,
    onSendToChat: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var question by rememberSaveable(notebook.id) { mutableStateOf("") }
    val isBusyAsking = uiState.streamState is NotebookStreamUiState.Loading ||
        uiState.streamState is NotebookStreamUiState.Streaming

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("notebook_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to notebooks",
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = notebook.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${sources.size} source(s) • ${notes.size} saved note(s)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        IconButton(onClick = onTogglePin) {
                            Icon(
                                imageVector = if (notebook.pinned) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                contentDescription = "Pin notebook",
                                tint = if (notebook.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = onEditNotebook) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = "Edit notebook",
                                tint = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }

                    if (notebook.description.isNotBlank()) {
                        Text(
                            text = notebook.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onOpenAddSource,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("notebook_add_source_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Add Source")
                        }
                        OutlinedButton(
                            onClick = onOpenManualNote,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("notebook_add_note_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.NoteAdd,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("New Note")
                        }
                    }
                }
            }
        }

        item(key = "ask_gemini") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Ask Gemini (Grounded in Sources)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        OutlinedTextField(
                            value = question,
                            onValueChange = { question = it },
                            label = { Text("Ask a question about these sources…") },
                            minLines = 1,
                            maxLines = 4,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("notebook_question_input"),
                        )
                        Button(
                            onClick = {
                                val prompt = question
                                question = ""
                                onAskGemini(prompt)
                            },
                            enabled = question.isNotBlank() && !isBusyAsking,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("notebook_ask_button"),
                        ) {
                            if (isBusyAsking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Ask Gemini",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    if (sources.isNotEmpty() && question.isBlank() && !isBusyAsking) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                "Summarize key insights",
                                "Find action items",
                                "Spot contradictions or gaps",
                            ).forEach { suggestion ->
                                AssistChip(
                                    onClick = { onAskGemini(suggestion) },
                                    label = { Text(suggestion, maxLines = 1) },
                                )
                            }
                        }
                    }

                    when (val state = uiState.streamState) {
                        NotebookStreamUiState.Idle -> Unit
                        NotebookStreamUiState.Loading -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.testTag("notebook_stream_loading"),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                                Text(
                                    text = "Gemini is synthesizing ${sources.size} source(s)…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        is NotebookStreamUiState.Streaming -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = "Gemini writing…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = state.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                        is NotebookStreamUiState.Completed -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("notebook_stream_completed"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = "Latest Answer (Saved to Notes)",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        IconButton(
                                            onClick = onClearStreamState,
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Dismiss answer",
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        text = state.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                        is NotebookStreamUiState.Error -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("notebook_error_banner"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = state.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = onClearStreamState,
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Dismiss error",
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = "Notebook Studio (One-Tap Guides)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        NotebookStudioMode.entries.forEach { mode ->
                            val isGenerating = uiState.generatingStudioMode == mode
                            OutlinedButton(
                                onClick = { onGenerateStudio(mode) },
                                enabled = sources.isNotEmpty() && uiState.generatingStudioMode == null,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("notebook_studio_${mode.wireName}_button"),
                            ) {
                                if (isGenerating) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(mode.label)
                            }
                        }
                    }
                }
            }
        }

        item(key = "sources_header") {
            Text(
                text = "Sources (${sources.size})",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        if (sources.isEmpty()) {
            item(key = "sources_empty") {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "No sources attached yet. Tap Add Source above to connect Vault documents, memories, journal days, or custom notes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(sources, key = { it.id }) { src ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = src.sourceType,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = src.title,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (src.content.isNotBlank()) {
                                Text(
                                    text = src.content.take(120),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        IconButton(
                            onClick = { onRemoveSource(src.id) },
                            modifier = Modifier.testTag("notebook_remove_source_${src.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Remove source",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

        item(key = "notes_header") {
            Text(
                text = "Saved Notes & Guides (${notes.size})",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        if (notes.isEmpty()) {
            item(key = "notes_empty") {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Ask Gemini a question or run a Studio generator above to save insights here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(notes, key = { it.id }) { note ->
                NotebookNoteCard(
                    note = note,
                    onSendToChat = { onSendToChat("${note.title}\n\n${note.content}") },
                    onSaveToMemory = { onSaveNoteToMemory(note) },
                    onDelete = { onDeleteNote(note.id) },
                )
            }
        }
    }
}

@Composable
private fun NotebookNoteCard(
    note: NotebookNoteEntity,
    onSendToChat: () -> Unit,
    onSaveToMemory: () -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by rememberSaveable(note.id) { mutableStateOf(false) }
    var hasOverflow by remember(note.content) { mutableStateOf(false) }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("notebook_note_card_${note.id}"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = note.kind,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Text(
                    text = note.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "Delete note",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Text(
                text = note.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                maxLines = if (expanded) Int.MAX_VALUE else 6,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) hasOverflow = it.hasVisualOverflow },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasOverflow || expanded) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "Show less" else "Read more")
                    }
                } else {
                    Text(
                        text = NOTEBOOK_DATE_FORMATTER.format(Instant.ofEpochMilli(note.updatedAt)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onSaveToMemory) {
                        Text("Save Memory")
                    }
                    TextButton(onClick = onSendToChat) {
                        Text("To Chat")
                    }
                }
            }
        }
    }
}
