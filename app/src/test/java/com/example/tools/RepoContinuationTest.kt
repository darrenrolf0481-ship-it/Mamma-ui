package com.example.tools

import org.junit.Assert.*
import org.junit.Test

class RepoContinuationTest {
    private fun ready(request: String = "Review both repositories"): RepoContinuation {
        val state = RepoContinuation(request)
        state.finishRound(state.record("owner/7-ui", "tree"), true)
        return state
    }

    @Test fun routineQuestionsResumeOnlyAfterProgress() {
        val state = ready()
        assertTrue(state.resume("Want me to keep checking?"))
        assertFalse(state.resume("Should I continue?"))
        assertTrue(state.permits("OWNER/7-ui", "read"))
        assertFalse(state.permits("owner/7-ui", "tree"))
        assertFalse(state.permits("owner/Mamma-ui", "read"))
        state.finishRound(state.record("owner/7-ui", "read"), true)
        assertTrue(state.resume("Say ‘continue’ for the next file."))
        state.finishRound(state.record("owner/7-ui", "more"), true)
        assertFalse(state.resume("Should I proceed?"))
    }

    @Test fun stopForDecisionsOrNoProgress() {
        assertFalse(ready("Review one file and wait").canExtend())
        assertFalse(ready().resume("Should I continue and edit the file?"))
        assertFalse(ready().resume("Which branch should I continue with?"))
        assertFalse(ready().resume("Review complete."))
        val state = ready()
        state.finishRound(true, false)
        assertFalse(state.canExtend())
        state.finishRound(state.record("owner/7-ui", "tree"), true)
        assertFalse(state.canExtend())
        assertFalse(RepoContinuation("List Office skills").canExtend())
    }
}
