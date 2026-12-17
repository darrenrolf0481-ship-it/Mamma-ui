package com.example

import com.example.data.AssistantJournalWriteKind
import com.example.data.local.JournalEntryEntity
import com.example.data.mergeAssistantJournalEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class JournalMergeTest {

    @Test
    fun createsNewEntryWhenDayIsEmpty() {
        val result = mergeAssistantJournalEntry(
            existing = null,
            targetDate = "2026-12-16",
            title = "Morning Check-In",
            body = "Slept well and reviewed the plan.",
            nowMillis = 1_000L,
        )
        assertEquals(AssistantJournalWriteKind.CREATED, result.kind)
        assertEquals("2026-12-16", result.entry.date)
        assertEquals("Morning Check-In", result.entry.title)
        assertEquals("Slept well and reviewed the plan.", result.entry.body)
        assertEquals(1_000L, result.entry.updatedAt)
    }

    @Test
    fun appendsNewMarkdownSectionWhenDayAlreadyExists() {
        val existing = JournalEntryEntity(
            date = "2026-12-16",
            title = "Morning Check-In",
            body = "Slept well and reviewed the plan.",
            updatedAt = 1_000L,
        )
        val result = mergeAssistantJournalEntry(
            existing = existing,
            targetDate = "2026-12-16",
            title = "Evening Reflection",
            body = "Finished the MCP bridge fix.",
            nowMillis = 2_000L,
        )
        assertEquals(AssistantJournalWriteKind.APPENDED, result.kind)
        assertEquals("Morning Check-In", result.entry.title)
        assertEquals(
            "Slept well and reviewed the plan.\n\n## Evening Reflection\nFinished the MCP bridge fix.",
            result.entry.body,
        )
        assertEquals(2_000L, result.entry.updatedAt)
    }

    @Test
    fun promotesTitleWhenExistingTitleIsGenericDefault() {
        val existing = JournalEntryEntity(
            date = "2026-12-16",
            title = "Entry 2026-12-16",
            body = "Quick morning note.",
            updatedAt = 1_000L,
        )
        val result = mergeAssistantJournalEntry(
            existing = existing,
            targetDate = "2026-12-16",
            title = "Afternoon Breakthrough",
            body = "Found the root cause.",
            nowMillis = 2_000L,
        )
        assertEquals(AssistantJournalWriteKind.APPENDED, result.kind)
        assertEquals("Afternoon Breakthrough", result.entry.title)
        assertEquals("Quick morning note.\n\nFound the root cause.", result.entry.body)
    }

    @Test
    fun deduplicatesRepeatedAssistantReflection() {
        val existing = JournalEntryEntity(
            date = "2026-12-16",
            title = "Morning Check-In",
            body = "Slept well.\n\n## Evening Reflection\nFinished the MCP bridge fix.",
            updatedAt = 2_000L,
        )
        val result = mergeAssistantJournalEntry(
            existing = existing,
            targetDate = "2026-12-16",
            title = "Evening Reflection",
            body = "  Finished   the MCP bridge fix. ",
            nowMillis = 3_000L,
        )
        assertEquals(AssistantJournalWriteKind.ALREADY_PRESENT, result.kind)
        assertEquals(existing, result.entry)
    }
}
