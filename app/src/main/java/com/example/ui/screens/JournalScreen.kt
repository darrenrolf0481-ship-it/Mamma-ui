package com.example.ui.screens

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.key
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.data.local.JournalEntryEntity
import com.example.ui.components.StabilityAccentBar
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val JOURNAL_PRETTY_DATE: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")

private val JOURNAL_UPDATED_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(ZoneId.systemDefault())

@Composable
fun JournalScreen(
    entries: List<JournalEntryEntity>,
    onSaveEntry: (JournalEntryEntity?, String, String, String, (String?) -> Unit) -> Unit,
    onDeleteEntry: (date: String) -> Unit,
    onRequestExportPdf: () -> Unit = {},
    isExportingPdf: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedDate by rememberSaveable { mutableStateOf<String?>(null) }
    val editor = androidx.lifecycle.viewmodel.compose.viewModel<JournalDraft>()
    var deletingEntry by remember { mutableStateOf<JournalEntryEntity?>(null) }

    val filtered = remember(entries, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) entries else entries.filter { entry ->
            entry.date.lowercase().contains(q) ||
                entry.title.lowercase().contains(q) ||
                entry.body.lowercase().contains(q)
        }
    }

    val selectedIndex = filtered.indexOfFirst { it.date == selectedDate }.coerceAtLeast(0)
    val selectedEntry = filtered.getOrNull(selectedIndex)
    val dateList = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(selectedIndex, selectedEntry?.date) {
        if (selectedEntry != null) dateList.scrollToItem(selectedIndex)
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header styled with Midnight Glass + stability accent bar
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
                                .background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Book,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.journal_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${entries.size} DAYS LOGGED • ${stringResource(R.string.journal_subtitle)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.85f),
                            )
                        }
                    }

                val context = LocalContext.current
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { editor.open(entries, LocalDate.now()) }) { Text("Today") }
                    TextButton(onClick = {
                        showCalendar(context, selectedEntry?.date) { day ->
                            val index = entries.indexOfFirst { it.date == day.toString() }
                            if (index < 0) editor.open(entries, day)
                            else { searchQuery = ""; selectedDate = day.toString() }
                        }
                    }) { Text("Calendar") }
                    if (editor.hasDraft && !editor.visible) {
                        TextButton(onClick = { editor.visible = true }) { Text("Resume") }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = onRequestExportPdf,
                        enabled = !isExportingPdf,
                        modifier = Modifier.testTag("journal_export_pdf_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PictureAsPdf,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.size(4.dp))
                        Text(stringResource(R.string.journal_export_pdf_button))
                    }
                }
                if (selectedEntry != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            IconButton(
                            onClick = { selectedDate = filtered.getOrNull(selectedIndex - 1)?.date },
                                enabled = selectedIndex > 0,
                                modifier = Modifier.testTag("journal_newer_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    contentDescription = stringResource(R.string.journal_next_cd),
                                )
                            }

                            Text(
                                text = formatJournalDate(selectedEntry.date),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )

                            IconButton(
                            onClick = { selectedDate = filtered.getOrNull(selectedIndex + 1)?.date },
                                enabled = selectedIndex < filtered.lastIndex,
                                modifier = Modifier.testTag("journal_older_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = stringResource(R.string.journal_prev_cd),
                                )
                            }
                        }
                    }
                }
            }

            // Search bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it; selectedDate = null },
                singleLine = true,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                placeholder = { Text(stringResource(R.string.journal_search_placeholder)) },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f),
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("journal_search_input"),
            )

            // Date pills
            if (filtered.isNotEmpty()) {
                LazyRow(
                    state = dateList,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                ) {
                    itemsIndexed(filtered, key = { _, item -> item.date }) { idx, item ->
                        FilterChip(
                            selected = idx == selectedIndex,
                            onClick = { selectedDate = item.date },
                            label = {
                                Text(
                                    text = item.date,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            modifier = Modifier.testTag("journal_date_chip_${item.date}"),
                        )
                    }
                }
            }

            // Reader card
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (selectedEntry == null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(28.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = if (entries.isEmpty()) stringResource(R.string.journal_empty_title) else "No matching entries",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (entries.isEmpty()) stringResource(R.string.journal_empty_body) else "Try another date or search term.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(key(selectedEntry.date) { rememberScrollState() })
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = selectedEntry.title,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Updated ${JOURNAL_UPDATED_FMT.format(Instant.ofEpochMilli(selectedEntry.updatedAt))}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    val date = runCatching { LocalDate.parse(selectedEntry.date) }.getOrNull()
                                    if (date != null) editor.open(entries, date)
                                },
                                modifier = Modifier.testTag("journal_edit_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = stringResource(R.string.journal_edit_cd),
                                    tint = MaterialTheme.colorScheme.secondary,
                                )
                            }
                            IconButton(
                                onClick = { deletingEntry = selectedEntry },
                                modifier = Modifier.testTag("journal_delete_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = stringResource(R.string.journal_delete_cd),
                                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                                )
                            }
                        }

                        // Lightweight markdown-flavored prose renderer (headings & bullets)
                        selectedEntry.body.lines().forEach { line ->
                            when {
                                line.startsWith("# ") -> Text(
                                    text = line.removePrefix("# "),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                                line.startsWith("## ") -> Text(
                                    text = line.removePrefix("## "),
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                line.startsWith("- ") || line.startsWith("* ") -> Text(
                                    text = "• ${line.drop(2)}",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                                line.isBlank() -> Spacer(Modifier.height(4.dp))
                                else -> Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                                )
                            }
                        }

                        Spacer(Modifier.height(68.dp))
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                editor.open(entries, LocalDate.now())
            },
            containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.onSecondary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp)
                .testTag("journal_add_fab"),
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = stringResource(R.string.journal_add_cd),
            )
        }
    }

    if (editor.visible) {
        JournalEditor(editor) {
            editor.saving = true
            onSaveEntry(editor.original, editor.date, editor.title, editor.body) { error ->
                editor.saving = false
                editor.error = error
                if (error == null) {
                    selectedDate = editor.date.trim()
                    editor.discard()
                    searchQuery = ""
                }
            }
        }
    }

    val pendingDelete = deletingEntry
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { deletingEntry = null },
            title = { Text(stringResource(R.string.journal_delete_dialog_title)) },
            text = {
                Text("${stringResource(R.string.journal_delete_dialog_body)}\n\n${pendingDelete.date} — ${pendingDelete.title}")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteEntry(pendingDelete.date)
                        deletingEntry = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("journal_delete_confirm_button"),
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingEntry = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

private fun formatJournalDate(rawDate: String): String {
    return try {
        LocalDate.parse(rawDate).format(JOURNAL_PRETTY_DATE)
    } catch (_: Exception) {
        rawDate
    }
}

// Drafts stay in memory across navigation and configuration changes. Never write unfinished text to Room.
class JournalDraft : androidx.lifecycle.ViewModel() {
    var original: JournalEntryEntity? = null
    var visible by mutableStateOf(false)
    var hasDraft by mutableStateOf(false)
    var saving by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var date by mutableStateOf("")
    var title by mutableStateOf("")
    var body by mutableStateOf("")

    fun open(entries: List<JournalEntryEntity>, day: LocalDate) {
        if (!hasDraft) {
            date = day.toString()
            original = entries.find { it.date == date }
            title = original?.title.orEmpty()
            body = original?.body.orEmpty()
            hasDraft = true
        } else if (date != day.toString()) {
            error = "Resumed your draft. Save or discard it before opening another day."
        }
        visible = true
    }

    fun discard() {
        visible = false
        hasDraft = false
        original = null
        error = null
        title = ""
        body = ""
    }
}

private fun showCalendar(context: android.content.Context, date: String?, select: (LocalDate) -> Unit) {
    val initial = runCatching { LocalDate.parse(date.orEmpty()) }.getOrDefault(LocalDate.now())
    android.app.DatePickerDialog(context, { _, year, month, day ->
        select(LocalDate.of(year, month + 1, day))
    }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
}

@Composable
private fun JournalEditor(draft: JournalDraft, save: () -> Unit) {
    val context = LocalContext.current
    val valid = runCatching { LocalDate.parse(draft.date.trim()) }.isSuccess
    val words = remember(draft.body) { Regex("\\S+").findAll(draft.body).count() }
    Dialog(
        onDismissRequest = { if (!draft.saving) draft.visible = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { draft.visible = false }, enabled = !draft.saving) { Text("Keep draft") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = draft::discard, enabled = !draft.saving) { Text("Discard") }
                    Button(onClick = save, enabled = valid && !draft.saving &&
                        (draft.title.isNotBlank() || draft.body.isNotBlank()),
                        modifier = Modifier.testTag("journal_save_button")) { Text("Save") }
                }
                draft.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = draft.date,
                        onValueChange = { draft.date = it; draft.error = null },
                        label = { Text("Date (YYYY-MM-DD)") }, singleLine = true, isError = !valid,
                        readOnly = draft.saving,
                        trailingIcon = {
                            TextButton(enabled = !draft.saving, onClick = {
                                showCalendar(context, draft.date) { draft.date = it.toString(); draft.error = null }
                            }) { Text("Calendar") }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("journal_date_input"),
                    )
                    OutlinedTextField(
                        value = draft.title, onValueChange = { draft.title = it }, singleLine = true,
                        readOnly = draft.saving, label = { Text("Title") },
                        modifier = Modifier.fillMaxWidth().testTag("journal_title_input"),
                    )
                    OutlinedTextField(
                        value = draft.body, onValueChange = { draft.body = it }, minLines = 12,
                        readOnly = draft.saving, label = { Text("Reflection") },
                        modifier = Modifier.fillMaxWidth().testTag("journal_body_input"),
                    )
                    Text("$words words" + (draft.original?.let {
                        " · Last saved " + JOURNAL_UPDATED_FMT.format(Instant.ofEpochMilli(it.updatedAt))
                    } ?: ""), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
