package com.example

import com.example.avatar.AvatarReactionAnalyzer
import com.example.avatar.AvatarReactionEvent
import com.example.avatar.AvatarReactionType
import com.example.avatar.TaskCompletionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarReactionAnalyzerTest {

    @Test
    fun blankPromptReturnsIdle() {
        assertEquals(AvatarReactionType.IDLE, AvatarReactionAnalyzer.reactToUserPrompt("   "))
    }

    @Test
    fun questionPromptTriggersCuriousLean() {
        assertEquals(
            AvatarReactionType.CURIOUS_LEAN,
            AvatarReactionAnalyzer.reactToUserPrompt("How does the memory vault sync work?"),
        )
        assertEquals(
            AvatarReactionType.CURIOUS_LEAN,
            AvatarReactionAnalyzer.reactToUserPrompt("What is on my schedule today"),
        )
    }

    @Test
    fun excitedOrGratefulPromptTriggersSurprisedDelight() {
        assertEquals(
            AvatarReactionType.SURPRISED_DELIGHT,
            AvatarReactionAnalyzer.reactToUserPrompt("Thanks, that was awesome!"),
        )
        assertEquals(
            AvatarReactionType.SURPRISED_DELIGHT,
            AvatarReactionAnalyzer.reactToUserPrompt("We shipped it!!"),
        )
    }

    @Test
    fun urgentOrErrorPromptTriggersConcernShake() {
        assertEquals(
            AvatarReactionType.CONCERN_SHAKE,
            AvatarReactionAnalyzer.reactToUserPrompt("Help! The build failed with an error"),
        )
        assertEquals(
            AvatarReactionType.CONCERN_SHAKE,
            AvatarReactionAnalyzer.reactToUserPrompt("I'm stuck on a crash bug"),
        )
    }

    @Test
    fun standardCommandPromptTriggersNodAcknowledge() {
        assertEquals(
            AvatarReactionType.NOD_ACKNOWLEDGE,
            AvatarReactionAnalyzer.reactToUserPrompt("Summarize my notes from yesterday."),
        )
    }

    @Test
    fun taskCompletionMapsSuccessToCelebrateAndFailureToConcern() {
        val okEvent = AvatarReactionAnalyzer.reactToTaskCompletion(
            success = true,
            kind = TaskCompletionKind.MEMORY_SAVED,
        )
        assertEquals(AvatarReactionType.CELEBRATE_TASK, okEvent.type)
        assertEquals("Memory Saved", okEvent.badgeText)
        assertTrue(okEvent.isActiveBurst)

        val failEvent = AvatarReactionAnalyzer.reactToTaskCompletion(
            success = false,
            kind = TaskCompletionKind.BACKUP_TRANSFERRED,
        )
        assertEquals(AvatarReactionType.CONCERN_SHAKE, failEvent.type)
        assertEquals("Needs Attention", failEvent.badgeText)
        assertTrue(failEvent.isActiveBurst)
    }

    @Test
    fun idleAndListeningAreNotOneShotBursts() {
        assertFalse(AvatarReactionEvent(type = AvatarReactionType.IDLE).isActiveBurst)
        assertFalse(AvatarReactionEvent(type = AvatarReactionType.LISTENING).isActiveBurst)
    }
}
