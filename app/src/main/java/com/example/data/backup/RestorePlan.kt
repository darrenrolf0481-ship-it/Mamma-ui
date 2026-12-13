package com.example.data.backup

import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity

/** A preview is also the write set. Recompute it in the transaction before applying. */
data class RestorePlan(
    val memories: List<MemoryEntity>,
    val journals: List<JournalEntryEntity>,
    val replacements: Int,
    val skipped: Int,
    private val previousMemories: List<MemoryEntity>,
    private val previousJournals: List<JournalEntryEntity>,
)

fun ParsedBackup.planRestore(
    localMemories: List<MemoryEntity>,
    localJournals: List<JournalEntryEntity>,
): RestorePlan {
    val byId = localMemories.associateBy { it.id }
    val byDate = localJournals.associateBy { it.date }
    val keepMemories = memories.groupBy { it.id }.values.map { group -> group.maxBy { it.updatedAt } }
        .filter { item -> byId[item.id]?.let { it.updatedAt < item.updatedAt } ?: true }
    val keepJournals = journalEntries.groupBy { it.date }.values.map { group -> group.maxBy { it.updatedAt } }
        .filter { item -> byDate[item.date]?.let { it.updatedAt < item.updatedAt } ?: true }
    return RestorePlan(
        keepMemories, keepJournals,
        keepMemories.count { it.id in byId } + keepJournals.count { it.date in byDate },
        memories.size + journalEntries.size - keepMemories.size - keepJournals.size,
        keepMemories.mapNotNull { byId[it.id] },
        keepJournals.mapNotNull { byDate[it.date] },
    )
}
