package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.DocumentStorageManager
import com.example.data.local.DocumentEntity
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.NotebookEntity
import com.example.data.local.NotebookSourceEntity

@Composable
internal fun NotebookEditorDialog(
    initial: NotebookEntity?,
    onDismiss: () -> Unit,
    onSave: (title: String, description: String, pinned: Boolean) -> Unit,
) {
    var title by rememberSaveable(initial?.id) { mutableStateOf(initial?.title ?: "") }
    var description by rememberSaveable(initial?.id) { mutableStateOf(initial?.description ?: "") }
    var pinned by rememberSaveable(initial?.id) { mutableStateOf(initial?.pinned ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Gemini Notebook" else "Edit Notebook") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Notebook title") },
                    placeholder = { Text("e.g., Executive Function Playbook") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("notebook_editor_title_input"),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Focus / Purpose (optional)") },
                    placeholder = { Text("What should Gemini synthesize across your sources?") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("notebook_editor_description_input"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Pin notebook to top",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(
                        checked = pinned,
                        onCheckedChange = { pinned = it },
                        modifier = Modifier.testTag("notebook_editor_pin_switch"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, description, pinned) },
                enabled = title.isNotBlank(),
                modifier = Modifier.testTag("notebook_editor_save_button"),
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
internal fun DeleteNotebookDialog(
    notebook: NotebookEntity,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete notebook?") },
        text = {
            Text(
                "Removes \"${notebook.title}\" and all notes saved inside it. " +
                    "Original Vault documents, memories, and journal entries remain untouched."
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.testTag("notebook_delete_confirm_button"),
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
internal fun ManualNotebookNoteDialog(
    onDismiss: () -> Unit,
    onSave: (title: String, content: String) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var content by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Notebook Note") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Note title") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("notebook_manual_note_title_input"),
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Note content") },
                    minLines = 3,
                    maxLines = 7,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("notebook_manual_note_body_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, content) },
                enabled = title.isNotBlank() || content.isNotBlank(),
                modifier = Modifier.testTag("notebook_manual_note_save_button"),
            ) {
                Text("Save Note")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
internal fun AddNotebookSourceDialog(
    existingSources: List<NotebookSourceEntity>,
    documents: List<DocumentEntity>,
    memories: List<MemoryEntity>,
    journalEntries: List<JournalEntryEntity>,
    onAddDocument: (DocumentEntity) -> Unit,
    onAddMemory: (MemoryEntity) -> Unit,
    onAddJournal: (JournalEntryEntity) -> Unit,
    onAddCustomNote: (title: String, content: String) -> Unit,
    onUploadDocument: () -> Unit,
    onDismiss: () -> Unit,
) {
    var sourceTab by rememberSaveable { mutableStateOf("DOCUMENT") }
    var customTitle by rememberSaveable { mutableStateOf("") }
    var customContent by rememberSaveable { mutableStateOf("") }

    val addedDocIds = remember(existingSources) {
        existingSources.filter { it.sourceType == "DOCUMENT" }.map { it.refId }.toSet()
    }
    val addedMemIds = remember(existingSources) {
        existingSources.filter { it.sourceType == "MEMORY" }.map { it.refId }.toSet()
    }
    val addedJournalDates = remember(existingSources) {
        existingSources.filter { it.sourceType == "JOURNAL" }.map { it.refId }.toSet()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Source to Notebook") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = sourceTab == "DOCUMENT",
                        onClick = { sourceTab = "DOCUMENT" },
                        label = { Text("Docs (${documents.size})") },
                        modifier = Modifier.testTag("source_tab_documents"),
                    )
                    FilterChip(
                        selected = sourceTab == "MEMORY",
                        onClick = { sourceTab = "MEMORY" },
                        label = { Text("Memories (${memories.size})") },
                        modifier = Modifier.testTag("source_tab_memories"),
                    )
                    FilterChip(
                        selected = sourceTab == "JOURNAL",
                        onClick = { sourceTab = "JOURNAL" },
                        label = { Text("Journal (${journalEntries.size})") },
                        modifier = Modifier.testTag("source_tab_journal"),
                    )
                    FilterChip(
                        selected = sourceTab == "NOTE",
                        onClick = { sourceTab = "NOTE" },
                        label = { Text("Custom") },
                        modifier = Modifier.testTag("source_tab_custom"),
                    )
                }

                when (sourceTab) {
                    "DOCUMENT" -> {
                        if (documents.isEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "No Vault documents uploaded yet. Upload text, Markdown, or PDFs so Gemini can synthesize them.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = {
                                        onDismiss()
                                        onUploadDocument()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.AttachFile,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Upload Document")
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 280.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(documents, key = { it.id }) { doc ->
                                    val added = doc.id in addedDocIds
                                    SourcePickerItem(
                                        title = doc.fileName,
                                        subtitle = "${doc.category} • ${DocumentStorageManager.formatByteSize(doc.byteSize)}",
                                        alreadyAdded = added,
                                        onClick = { onAddDocument(doc) },
                                    )
                                }
                            }
                        }
                    }

                    "MEMORY" -> {
                        if (memories.isEmpty()) {
                            Text(
                                text = "No saved memories yet. Save memories in the Vault tab to bind them here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 280.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(memories, key = { it.id }) { mem ->
                                    val added = mem.id in addedMemIds
                                    SourcePickerItem(
                                        title = mem.title,
                                        subtitle = mem.body.take(100),
                                        alreadyAdded = added,
                                        onClick = { onAddMemory(mem) },
                                    )
                                }
                            }
                        }
                    }

                    "JOURNAL" -> {
                        if (journalEntries.isEmpty()) {
                            Text(
                                text = "No journal entries yet. Write reflections in the Journal tab to bind them here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 280.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(journalEntries, key = { it.date }) { entry ->
                                    val added = entry.date in addedJournalDates
                                    SourcePickerItem(
                                        title = "${entry.date} — ${entry.title}",
                                        subtitle = entry.body.take(100),
                                        alreadyAdded = added,
                                        onClick = { onAddJournal(entry) },
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = customTitle,
                                onValueChange = { customTitle = it },
                                label = { Text("Source title") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_source_title_input"),
                            )
                            OutlinedTextField(
                                value = customContent,
                                onValueChange = { customContent = it },
                                label = { Text("Pasted text / source excerpt") },
                                minLines = 3,
                                maxLines = 6,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_source_body_input"),
                            )
                            Button(
                                onClick = {
                                    onAddCustomNote(customTitle, customContent)
                                    customTitle = ""
                                    customContent = ""
                                    onDismiss()
                                },
                                enabled = customTitle.isNotBlank() || customContent.isNotBlank(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_source_add_button"),
                            ) {
                                Text("Add Source")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        },
    )
}

@Composable
private fun SourcePickerItem(
    title: String,
    subtitle: String,
    alreadyAdded: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (alreadyAdded) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (alreadyAdded) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (alreadyAdded) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "Already added",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
