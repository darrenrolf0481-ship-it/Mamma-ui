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
