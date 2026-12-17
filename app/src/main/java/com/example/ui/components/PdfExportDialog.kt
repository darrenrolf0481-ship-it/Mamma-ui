package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.data.backup.PdfExportOptions
import com.example.data.backup.PdfJournalOrder
import com.example.ui.VaultCounts

@Composable
fun PdfExportDialog(
    counts: VaultCounts,
    onDismiss: () -> Unit,
    onConfirm: (PdfExportOptions) -> Unit,
) {
    var includeJournals by rememberSaveable { mutableStateOf(true) }
    var includeMemories by rememberSaveable { mutableStateOf(true) }
    var pinnedOnly by rememberSaveable { mutableStateOf(false) }
    var orderWire by rememberSaveable { mutableStateOf(PdfJournalOrder.NEWEST_FIRST.name) }
    val journalOrder = PdfJournalOrder.entries.firstOrNull { it.name == orderWire }
        ?: PdfJournalOrder.NEWEST_FIRST

    val selectedMemoryCount = if (pinnedOnly) counts.pinnedMemories else counts.totalMemories
    val hasContent = (includeJournals && counts.totalJournals > 0) ||
        (includeMemories && selectedMemoryCount > 0)

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Filled.PictureAsPdf,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = { Text(stringResource(R.string.pdf_export_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.pdf_export_dialog_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Daily Journal", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "${counts.totalJournals} entry day(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = includeJournals,
                        onCheckedChange = { includeJournals = it },
                        modifier = Modifier.testTag("pdf_include_journals_switch"),
                    )
                }

                if (includeJournals) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PdfJournalOrder.entries.forEach { order ->
                            FilterChip(
                                selected = journalOrder == order,
                                onClick = { orderWire = order.name },
                                label = { Text(order.label) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("pdf_order_${order.name.lowercase()}"),
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Memory Vault", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "${counts.totalMemories} saved (${counts.pinnedMemories} pinned)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = includeMemories,
                        onCheckedChange = { includeMemories = it },
                        modifier = Modifier.testTag("pdf_include_memories_switch"),
                    )
                }

                if (includeMemories) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Pinned memories only",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Switch(
                            checked = pinnedOnly,
                            onCheckedChange = { pinnedOnly = it },
                            modifier = Modifier.testTag("pdf_pinned_only_switch"),
                        )
                    }
                }

                if (!hasContent) {
                    Text(
                        text = if (!includeJournals && !includeMemories) {
                            "Turn on Daily Journal or Memory Vault to generate a PDF."
                        } else {
                            "No entries match the current selection yet."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        PdfExportOptions(
                            includeJournals = includeJournals,
                            includeMemories = includeMemories,
                            pinnedMemoriesOnly = pinnedOnly,
                            journalOrder = journalOrder,
                        )
                    )
                },
                enabled = (includeJournals || includeMemories) && hasContent,
                modifier = Modifier.testTag("pdf_export_confirm_button"),
            ) {
                Icon(
                    imageVector = Icons.Filled.PictureAsPdf,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.pdf_export_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
