package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.BulkReviewPreview
import com.example.data.local.EligibilityDecision
import com.example.data.local.MemoryAuditCategory
import com.example.data.local.MemoryAuditRunner
import com.example.data.local.MemoryEntity
import com.example.data.local.MemoryReviewAction
import com.example.data.local.MemoryReviewEngine
import com.example.data.local.MemoryReviewFilter
import com.example.data.local.MemoryReviewHistoryEntity
import com.example.data.local.SecurityContextPolicy

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryReviewPanel(
    memories: List<MemoryEntity>,
    history: List<MemoryReviewHistoryEntity>,
    legacyAllowlist: Set<String>,
    statusMessage: String?,
    onApplySingle: (MemoryEntity, MemoryReviewAction) -> Unit,
    onApplyBulk: (BulkReviewPreview) -> Unit,
    onUndoBatch: (String) -> Unit,
    onUndoEntry: (MemoryReviewHistoryEntity) -> Unit,
    onDismissStatus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Defaults to PINNED_EXCLUDED to prioritize excluded pinned memories first.
    var activeFilter by rememberSaveable { mutableStateOf(MemoryReviewFilter.PINNED_EXCLUDED) }
    var linearQueueMode by rememberSaveable { mutableStateOf(true) }
    var currentQueueId by rememberSaveable { mutableStateOf<String?>(null) }
    var deferredSessionIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingBulkPreview by remember { mutableStateOf<BulkReviewPreview?>(null) }
    var bulkConfirmed by remember { mutableStateOf(false) }
    var pendingQuarantineRelease by remember { mutableStateOf<MemoryEntity?>(null) }
    var historyExpanded by rememberSaveable { mutableStateOf(false) }

    val filtered = remember(memories, activeFilter, legacyAllowlist) {
        MemoryReviewEngine.filterRows(memories, activeFilter, legacyAllowlist)
    }
    val pinnedExcludedCount = remember(memories, legacyAllowlist) {
        memories.count { m ->
            m.pinned && SecurityContextPolicy.evaluateEligibility(
                id = m.id,
                provenanceRaw = m.provenance,
                isQuarantined = m.isQuarantined,
                legacyCoreAllowlist = legacyAllowlist,
            ) is EligibilityDecision.Exclude
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("memory_review_panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Principle banner
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Review Center (Owner-Local Only)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = "Recall permission is separate from factual verification. A memory can be remembered as a past belief, question, or conversation (TRANSCRIPT) or granted a recall exception without certifying its contents as objectively true (VERIFIED).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Priority queue: $pinnedExcludedCount pinned-but-excluded • ${legacyAllowlist.size} allowlist exceptions • No auto-delete, auto-promote, or cloud upload.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        if (!statusMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismissStatus) {
                        Text("OK")
                    }
                }
            }
        }

        // Filter chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MemoryReviewFilter.entries.forEach { filter ->
                val count = remember(memories, filter, legacyAllowlist) {
                    MemoryReviewEngine.filterRows(memories, filter, legacyAllowlist).size
                }
                FilterChip(
                    selected = activeFilter == filter,
                    onClick = { activeFilter = filter },
                    label = { Text("${filter.label} ($count)") },
                    modifier = Modifier.testTag("review_filter_${filter.name.lowercase()}"),
                )
            }
            FilterChip(
                selected = linearQueueMode,
                onClick = { linearQueueMode = !linearQueueMode },
                label = { Text(if (linearQueueMode) "Queue: One-by-One" else "Queue: List All") },
                modifier = Modifier.testTag("review_linear_queue_toggle"),
            )
        }

        // Previewed Bulk Actions row (never includes quarantined or UNKNOWN)
        if (filtered.isNotEmpty() && activeFilter != MemoryReviewFilter.QUARANTINED && activeFilter != MemoryReviewFilter.UNKNOWN) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Preview bulk action on ${activeFilter.label} (${filtered.size} shown; skips quarantined & UNKNOWN)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (activeFilter == MemoryReviewFilter.PINNED_EXCLUDED ||
                            activeFilter == MemoryReviewFilter.LEGACY_UNREVIEWED ||
                            activeFilter == MemoryReviewFilter.PENDING
                        ) {
                            OutlinedButton(
                                onClick = {
                                    bulkConfirmed = false
                                    pendingBulkPreview = MemoryReviewEngine.buildBulkPreview(
                                        visibleRows = filtered,
                                        filterLabel = activeFilter.label,
                                        action = MemoryReviewAction.ALLOW_RECALL_EXCEPTION,
                                        legacyAllowlist = legacyAllowlist,
                                    )
                                },
                            ) {
                                Text("Preview Allow Recall")
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                bulkConfirmed = false
                                pendingBulkPreview = MemoryReviewEngine.buildBulkPreview(
                                    visibleRows = filtered,
                                    filterLabel = activeFilter.label,
                                    action = MemoryReviewAction.MARK_EXPERIENCE_TRANSCRIPT,
                                    legacyAllowlist = legacyAllowlist,
                                )
                            },
                        ) {
                            Text("Preview Experience")
                        }
                        OutlinedButton(
                            onClick = {
                                bulkConfirmed = false
                                pendingBulkPreview = MemoryReviewEngine.buildBulkPreview(
                                    visibleRows = filtered,
                                    filterLabel = activeFilter.label,
                                    action = MemoryReviewAction.VERIFY_FACT,
                                    legacyAllowlist = legacyAllowlist,
                                )
                            },
                        ) {
                            Text("Preview Verify Facts")
                        }
                    }
                }
            }
        }

        // Individual review queue
        if (filtered.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "No memories match ${activeFilter.label}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else if (linearQueueMode) {
            val queueState = remember(filtered, currentQueueId, deferredSessionIds, legacyAllowlist) {
                MemoryReviewEngine.buildLinearQueueState(
                    filteredRows = filtered,
                    currentId = currentQueueId,
                    deferredIds = deferredSessionIds,
                    legacyAllowlist = legacyAllowlist,
                )
            }
            val currentItem = queueState.current
            if (currentItem != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Queue ${queueState.index + 1} of ${queueState.total} • ${queueState.reviewStatusLabel}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            queueState.quarantineReasonDisplay?.let { reason ->
                                Text(
                                    text = "Quarantine reason: $reason",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                enabled = queueState.total > 1,
                                onClick = {
                                    val prevIdx = (queueState.index - 1 + queueState.total) % queueState.total
                                    currentQueueId = queueState.orderedQueue[prevIdx].id
                                },
                            ) { Text("Prev") }
                            TextButton(
                                enabled = queueState.total > 1,
                                onClick = {
                                    val nextIdx = (queueState.index + 1) % queueState.total
                                    currentQueueId = queueState.orderedQueue[nextIdx].id
                                },
                            ) { Text("Next") }
                        }
                    }
                }
                ReviewItemCard(
                    memory = currentItem,
                    isAllowlisted = currentItem.id in legacyAllowlist,
                    onAction = { action ->
                        if (action == MemoryReviewAction.DEFER) {
                            deferredSessionIds = deferredSessionIds + currentItem.id
                        }
                        if (action == MemoryReviewAction.RELEASE_QUARANTINE) {
                            pendingQuarantineRelease = currentItem
                        } else {
                            onApplySingle(currentItem, action)
                        }
                    },
                )
            }
        } else {
            filtered.forEach { memory ->
                ReviewItemCard(
                    memory = memory,
                    isAllowlisted = memory.id in legacyAllowlist,
                    onAction = { action ->
                        if (action == MemoryReviewAction.RELEASE_QUARANTINE) {
                            pendingQuarantineRelease = memory
                        } else {
                            onApplySingle(memory, action)
                        }
                    },
                )
            }
        }

        // Expandable private review history + Undo
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { historyExpanded = !historyExpanded }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("review_history_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.History, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Review History (${history.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Icon(
                        imageVector = if (historyExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                    )
                }
                AnimatedVisibility(visible = historyExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (history.isEmpty()) {
                            Text(
                                text = "No review actions recorded yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val seenUndoBatch = mutableSetOf<String>()
                            history.take(30).forEach { entry ->
                                val canUndoBatch = entry.batchId != null &&
                                    entry.undoneByBatchId == null &&
                                    entry.action != "UNDO_BATCH" &&
                                    seenUndoBatch.add(entry.batchId)
                                val canUndoSingle = entry.batchId == null &&
                                    entry.undoneByBatchId == null &&
                                    entry.action != "DEFER" &&
                                    entry.action != "REJECT" &&
                                    entry.action != "UNDO_BATCH"
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${entry.action}: ${entry.previousProvenance} -> ${entry.newProvenance}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = "${MemoryAuditRunner.formatTimestampUtc(entry.timestampMs)} • ${entry.actor}" +
                                                (if (entry.undoneByBatchId != null) " • undone" else ""),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (canUndoBatch && entry.batchId != null) {
                                        TextButton(onClick = { onUndoBatch(entry.batchId) }) {
                                            Icon(Icons.Filled.Undo, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Undo batch")
                                        }
                                    } else if (canUndoSingle) {
                                        TextButton(onClick = { onUndoEntry(entry) }) {
                                            Icon(Icons.Filled.Undo, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Undo")
                                        }
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    pendingBulkPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = { pendingBulkPreview = null },
            title = { Text("Preview: ${preview.action.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Filter: ${preview.filterLabel}\n" +
                            "Will apply to: ${preview.totalToApply} memories\n" +
                            "Skipped (quarantined): ${preview.skippedQuarantined}\n" +
                            "Skipped (UNKNOWN): ${preview.skippedUnknown}\n" +
                            "Skipped (other label): ${preview.skippedIneligibleType}\n" +
                            "Already matching: ${preview.skippedAlreadyMatching}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (preview.action == MemoryReviewAction.ALLOW_RECALL_EXCEPTION) {
                        Text(
                            text = "Preserves original LEGACY_UNREVIEWED labels. Grants recall exception without declaring contents factually verified.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else if (preview.action == MemoryReviewAction.MARK_EXPERIENCE_TRANSCRIPT) {
                        Text(
                            text = "Marks entries as TRANSCRIPT so beliefs, questions, and conversations can be remembered without certifying them as verified facts.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { bulkConfirmed = !bulkConfirmed },
                    ) {
                        Checkbox(checked = bulkConfirmed, onCheckedChange = { bulkConfirmed = it })
                        Text(
                            text = "I approve applying this reversible batch locally (no deletion or cloud upload).",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onApplyBulk(preview)
                        pendingBulkPreview = null
                    },
                    enabled = bulkConfirmed && preview.totalToApply > 0,
                ) {
                    Text("Approve Batch (${preview.totalToApply})")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBulkPreview = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    pendingQuarantineRelease?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingQuarantineRelease = null },
            title = { Text("Release Quarantine?") },
            text = {
                Text(
                    text = "Quarantine release is separate from verification. Reason: ${target.quarantineReason ?: "unknown"}. Releasing quarantine keeps the stored label (${target.provenance}) unchanged.",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onApplySingle(target, MemoryReviewAction.RELEASE_QUARANTINE)
                        pendingQuarantineRelease = null
                    },
                ) {
                    Text("Release Only")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingQuarantineRelease = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewItemCard(
    memory: MemoryEntity,
    isAllowlisted: Boolean,
    onAction: (MemoryReviewAction) -> Unit,
) {
    val rawCat = MemoryAuditRunner.classifyRaw(memory.provenance)
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BadgeChip(if (rawCat == MemoryAuditCategory.UNKNOWN) "UNKNOWN" else rawCat.label)
                if (memory.pinned) {
                    BadgeChip("PINNED", showPin = true)
                }
                if (isAllowlisted) {
                    BadgeChip("EXCEPTION")
                }
                if (memory.isQuarantined) {
                    BadgeChip("QUARANTINED")
                }
            }
            Text(
                text = memory.title.ifBlank { "(Untitled memory)" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (memory.body.isNotBlank()) {
                Text(
                    text = memory.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (memory.isQuarantined) {
                Text(
                    text = "Quarantine reason: ${memory.quarantineReason ?: "unknown"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                OutlinedButton(onClick = { onAction(MemoryReviewAction.RELEASE_QUARANTINE) }) {
                    Text("Release Quarantine (Separate)")
                }
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (rawCat == MemoryAuditCategory.LEGACY_UNREVIEWED) {
                        if (isAllowlisted) {
                            OutlinedButton(onClick = { onAction(MemoryReviewAction.REMOVE_RECALL_EXCEPTION) }) {
                                Text("Remove Exception")
                            }
                        } else {
                            OutlinedButton(onClick = { onAction(MemoryReviewAction.ALLOW_RECALL_EXCEPTION) }) {
                                Text("Allow Recall")
                            }
                        }
                    }
                    if (rawCat != MemoryAuditCategory.TRANSCRIPT) {
                        OutlinedButton(onClick = { onAction(MemoryReviewAction.MARK_EXPERIENCE_TRANSCRIPT) }) {
                            Text("Experience")
                        }
                    }
                    if (rawCat != MemoryAuditCategory.VERIFIED) {
                        Button(onClick = { onAction(MemoryReviewAction.VERIFY_FACT) }) {
                            Text("Verify Fact")
                        }
                    } else {
                        OutlinedButton(onClick = { onAction(MemoryReviewAction.RECLASSIFY_PRESENTED) }) {
                            Text("Reclassify")
                        }
                    }
                    if (rawCat != MemoryAuditCategory.LORE) {
                        TextButton(onClick = { onAction(MemoryReviewAction.CLASSIFY_LORE) }) {
                            Text("Lore")
                        }
                    }
                    TextButton(onClick = { onAction(MemoryReviewAction.DEFER) }) {
                        Text("Defer")
                    }
                    TextButton(onClick = { onAction(MemoryReviewAction.REJECT) }) {
                        Text("Reject")
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgeChip(text: String, showPin: Boolean = false) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(6.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showPin) {
                Icon(Icons.Filled.Bookmark, contentDescription = null, modifier = Modifier.size(11.dp))
                Spacer(Modifier.width(3.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}
