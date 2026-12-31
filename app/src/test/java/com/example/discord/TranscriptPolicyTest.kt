package com.example.discord

import org.junit.Assert.*
import org.junit.Test

class TranscriptPolicyTest {
    private val channel = "123456789012345678"
    private val partner = "234567890123456789"
    private val guest = "345678901234567890"
    private fun resolve(speaker: String = guest, owner: Boolean = false, peer: Boolean = false,
                        dm: Boolean = false, hook: Boolean = false, thread: Boolean = false,
                        privateChat: Boolean = false, core: String = channel) =
        TranscriptPolicy.scope(channel, speaker, owner, peer, dm, hook, thread, privateChat,
            core, partner, "$channel:$guest")

    @Test fun teamIsExplicit() {
        assertEquals("core-$channel", resolve(owner = true))
        assertEquals("core-$channel", resolve(partner, peer = true))
        assertNull(resolve())
        assertNull(resolve(peer = true))
        assertNull(resolve(partner))
        assertNull(resolve(owner = true, core = ""))
    }

    @Test fun exclusionsWin() {
        assertNull(resolve(owner = true, dm = true))
        assertNull(resolve(owner = true, privateChat = true))
        assertNull(resolve(owner = true, thread = true))
        assertNull(resolve(owner = true, hook = true))
        assertNull(resolve(core = "", privateChat = true))
    }

    @Test fun guestsStaySeparate() {
        assertEquals("guest-$channel-$guest", resolve(core = ""))
        assertNull(resolve(partner, core = ""))
        assertNull(resolve("not-an-id", core = ""))
    }
}
