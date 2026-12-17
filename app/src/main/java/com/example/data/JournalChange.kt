package com.example.data

import com.example.data.local.JournalEntryEntity

internal fun validateJournalChange(
    original: JournalEntryEntity?,
    current: JournalEntryEntity?,
    targetDate: String,
    existingTarget: JournalEntryEntity?,
) {
    check(original == current) { "This entry changed while you were editing. Reopen it before saving." }
    check(targetDate == original?.date || existingTarget == null) {
        "An entry already exists for $targetDate. Choose another date."
    }
}

internal enum class AssistantJournalWriteKind {
    CREATED,
    APPENDED,
    ALREADY_PRESENT,
}

internal data class AssistantJournalMergeResult(
    val entry: JournalEntryEntity,
    val kind: AssistantJournalWriteKind,
)

/**
 * Creates a new journal entry for [targetDate] or cleanly appends a new Markdown section
 * when an entry already exists for that day, avoiding duplicate appends on retries.
 */
internal fun mergeAssistantJournalEntry(
    existing: JournalEntryEntity?,
    targetDate: String,
    title: String,
    body: String,
    nowMillis: Long,
): AssistantJournalMergeResult {
    val cleanTitle = title.trim()
    val cleanBody = body.trim()
    val defaultTitle = "Entry $targetDate"

    if (existing == null) {
        return AssistantJournalMergeResult(
            entry = JournalEntryEntity(
                date = targetDate,
                title = cleanTitle.ifEmpty { defaultTitle },
                body = cleanBody,
                updatedAt = nowMillis,
            ),
            kind = AssistantJournalWriteKind.CREATED,
        )
    }

    val existingTitle = existing.title.trim()
    val existingBody = existing.body.trim()

    val isDuplicate = when {
        cleanBody.isNotEmpty() -> normalizeJournalSnippet(existingBody).contains(normalizeJournalSnippet(cleanBody))
        cleanTitle.isNotEmpty() -> existingTitle.equals(cleanTitle, ignoreCase = true) ||
            existingBody.lines().any { it.trim().removePrefix("## ").equals(cleanTitle, ignoreCase = true) }
        else -> true
    }
    if (isDuplicate) {
        return AssistantJournalMergeResult(
            entry = existing,
            kind = AssistantJournalWriteKind.ALREADY_PRESENT,
        )
    }

    val promotedTitle = if (
        (existingTitle.isEmpty() || existingTitle.equals(defaultTitle, ignoreCase = true)) &&
        cleanTitle.isNotEmpty()
    ) {
        cleanTitle
    } else {
        existingTitle.ifEmpty { defaultTitle }
    }

    val includeHeading = cleanTitle.isNotEmpty() &&
        !cleanTitle.equals(promotedTitle, ignoreCase = true) &&
        !cleanTitle.equals(defaultTitle, ignoreCase = true)

    val section = buildString {
        if (includeHeading) {
            append("## ")
            append(cleanTitle)
            if (cleanBody.isNotEmpty()) {
                append("\n")
                append(cleanBody)
            }
        } else {
            append(cleanBody)
        }
    }.trim()

    val mergedBody = when {
        existingBody.isEmpty() -> section
        section.isEmpty() -> existingBody
        else -> "$existingBody\n\n$section"
    }

    return AssistantJournalMergeResult(
        entry = existing.copy(
            title = promotedTitle,
            body = mergedBody,
            updatedAt = nowMillis,
        ),
        kind = AssistantJournalWriteKind.APPENDED,
    )
}

private fun normalizeJournalSnippet(text: String): String =
    text.trim().replace(Regex("\\s+"), " ").lowercase()
