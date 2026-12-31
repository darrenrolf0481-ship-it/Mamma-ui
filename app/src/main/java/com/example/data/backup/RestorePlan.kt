package com.example.data.backup

import com.example.data.local.DocumentEntity
import com.example.data.local.JournalEntryEntity
import com.example.data.local.MemoryEntity

/** A preview is also the write set. Recompute it in the transaction before applying. */
data class RestorePlan(
    val memories: List<MemoryEntity>,
    val journals: List<JournalEntryEntity>,
    val replacements: Int,
    val olderOrDuplicate: Int,
    val documentsWithoutData: Int,
    private val previousMemories: List<MemoryEntity>,
    private val previousJournals: List<JournalEntryEntity>,
    val documents: List<BackupDocumentPayload> = emptyList(),
    private val previousDocuments: List<DocumentEntity> = emptyList(),
) {
    val skipped: Int get() = olderOrDuplicate + documentsWithoutData
}

fun ParsedBackup.planRestore(
    localMemories: List<MemoryEntity>,
    localJournals: List<JournalEntryEntity>,
    localDocuments: List<DocumentEntity> = emptyList(),
): RestorePlan {
    val byId = localMemories.associateBy { it.id }
    val byDate = localJournals.associateBy { it.date }
    val byDocId = localDocuments.associateBy { it.id }
    val keepMemories = memories.groupBy { it.id }.values.map { group -> group.maxBy { it.updatedAt } }
        .filter { item ->
            byId[item.id]?.let { local ->
                local.updatedAt < item.updatedAt && !(local.isQuarantined && !item.isQuarantined)
            } ?: true
        }
    val keepJournals = journalEntries.groupBy { it.date }.values.map { group -> group.maxBy { it.updatedAt } }
        .filter { item ->
            byDate[item.date]?.let { local ->
                local.updatedAt < item.updatedAt && !(local.isQuarantined && !item.isQuarantined)
            } ?: true
        }
    // Defense in depth: a document without payload bytes can never be restored to a usable
    // file, so it must not enter the write set (it still counts as skipped below).
    val eligibleDocuments = documents.filter { it.bytes != null }
    val keepDocuments = eligibleDocuments.groupBy { it.entity.id }.values.map { group -> group.maxBy { it.entity.updatedAt } }
        .filter { item ->
            byDocId[item.entity.id]?.let { local ->
                local.updatedAt < item.entity.updatedAt && !(local.isQuarantined && !item.entity.isQuarantined)
            } ?: true
        }
    return RestorePlan(
        memories = keepMemories,
        journals = keepJournals,
        replacements = keepMemories.count { it.id in byId } +
            keepJournals.count { it.date in byDate } +
            keepDocuments.count { it.entity.id in byDocId },
        olderOrDuplicate = memories.size + journalEntries.size + eligibleDocuments.size -
            keepMemories.size - keepJournals.size - keepDocuments.size,
        documentsWithoutData = documentsSkippedDuringImport + (documents.size - eligibleDocuments.size),
        previousMemories = keepMemories.mapNotNull { byId[it.id] },
        previousJournals = keepJournals.mapNotNull { byDate[it.date] },
        documents = keepDocuments,
        previousDocuments = keepDocuments.mapNotNull { byDocId[it.entity.id] },
    )
}
