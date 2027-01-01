package com.example.discord

import org.junit.Assert.*
import org.junit.Test

class GeneralTurnsTest {
    private val general = "100000000000000001"
    private val tara = "100000000000000002"
    private val jason = "100000000000000003"
    private val mama = "100000000000000004"
    private val seven = "100000000000000005"
    private val owner = "100000000000000006"
    private val guest = "100000000000000007"
    private val m = GeneralTurns(true)
    private val s = GeneralTurns(false)
    private fun send(to: GeneralTurns, author: String, channel: String = general,
                     tag: String = "", reply: String? = null, dm: Boolean = false,
                     id: String = "", text: String = "hi", hook: Boolean = false,
                     thread: Boolean = false): RoutedTurn {
        val rooms = if (to === m) ConversationRooms(general, seven, tara, jason)
                    else ConversationRooms(general, mama)
        return to.route(rooms, if (to === m) mama else seven, owner, channel, author,
            author == mama || author == seven, dm, hook, thread, setOf(tag), reply, id, text, false)
    }

    @Test fun sixEachAndOwnerRestarts() {
        assertEquals(RoomAction.IGNORE, send(m, seven).action)
        assertEquals(RoomAction.OWNER, send(m, owner).action)
        assertEquals(RoomAction.IGNORE, send(s, owner).action)
        repeat(5) {
            assertEquals(RoomAction.PARTNER, send(s, mama).action)
            assertEquals(RoomAction.PARTNER, send(m, seven).action)
        }
        assertEquals(RoomAction.PARTNER, send(s, mama).action)
        assertEquals(RoomAction.DEFAULT, send(m, owner, dm = true).action)
        assertEquals(RoomAction.GUEST, send(m, guest, tara, mama).action)
        assertEquals(RoomAction.IGNORE, send(m, seven).action)
        assertEquals(RoomAction.IGNORE, send(s, mama).action)
        assertEquals(RoomAction.IGNORE, send(m, owner, tag = seven).action)
        assertEquals(RoomAction.OWNER, send(s, owner, tag = seven).action)
        assertEquals(RoomAction.PARTNER, send(m, seven).action)
    }

    @Test fun onlyDirectHumanTagsOrRepliesInTara() {
        assertEquals(RoomAction.IGNORE, send(m, guest, tara).action)
        assertEquals(RoomAction.GUEST, send(m, guest, tara, mama).action)
        assertEquals(RoomAction.GUEST, send(m, guest, tara, reply = mama).action)
        assertEquals(RoomAction.IGNORE, send(m, seven, tara, mama).action)
        assertEquals(RoomAction.IGNORE, send(m, owner, jason, mama).action)
        assertEquals(RoomAction.IGNORE, send(m, guest, jason, mama).action)
        assertEquals(RoomAction.IGNORE, send(m, owner, tag = mama, hook = true).action)
        assertEquals(RoomAction.IGNORE, send(m, owner, tag = mama, thread = true).action)
        assertEquals(RoomAction.DEFAULT, send(s, guest, jason).action)
    }

    @Test fun chunksAndDuplicates() {
        assertEquals(RoomAction.OWNER, send(m, owner, tag = mama, id = "a").action)
        assertEquals(RoomAction.IGNORE, send(m, owner, tag = mama, id = "a").action)
        val parts = GeneralTurns.outgoing(listOf("first", "last"), true)
        assertEquals(RoomAction.IGNORE, send(m, seven, text = parts.first()).action)
        assertEquals("first\nlast", send(m, seven, text = parts.last()).text)
        repeat(4) { assertEquals(RoomAction.PARTNER, send(m, seven).action) }
        assertEquals(RoomAction.IGNORE, send(m, seven).action)
    }

    @Test fun rejectionReasonsAndDiagnosticsAreMetadataOnly() {
        val excluded = send(m, owner, jason, mama)
        assertEquals(RoomAction.IGNORE, excluded.action)
        assertEquals("excluded_jason_channel", excluded.reason)

        val hook = send(m, owner, tag = mama, hook = true)
        assertEquals(RoomAction.IGNORE, hook.action)
        assertEquals("webhook_blocked", hook.reason)

        val thread = send(m, owner, tag = mama, thread = true)
        assertEquals(RoomAction.IGNORE, thread.action)
        assertEquals("thread_blocked", thread.reason)

        DiscordBridgeStateHolder.clearDiagnostics()
        DiscordBridgeStateHolder.record(
            stage = "CHANNEL",
            outcome = "EXCLUDED_JASON",
            channelId = jason,
            speakerId = owner,
            detail = "reason=${excluded.reason}",
        )
        val events = DiscordBridgeStateHolder.diagnostics.value
        assertEquals(1, events.size)
        assertEquals("…0003", events.first().channelTag)
        assertEquals("…0006", events.first().speakerTag)
        assertFalse(events.first().toString().contains(jason))
        assertFalse(events.first().toString().contains(owner))
        DiscordBridgeStateHolder.clearDiagnostics()
    }

    @Test fun noReplyParsingConcludesWithoutSuppressingExpressiveMessages() {
        // Blank/empty output must NOT be disguised as intentional NO_REPLY.
        assertEquals(DiscordReplyOutcome.Reply(""), DiscordReplyOutcome.parse(""))
        assertEquals(DiscordReplyOutcome.Reply(""), DiscordReplyOutcome.parse("   \n\t  "))
        assertEquals(DiscordReplyOutcome.NoReply, DiscordReplyOutcome.parse("NO_REPLY"))
        assertEquals(DiscordReplyOutcome.NoReply, DiscordReplyOutcome.parse("no_reply"))
        assertEquals(DiscordReplyOutcome.NoReply, DiscordReplyOutcome.parse("[NO_REPLY]"))
        assertEquals(DiscordReplyOutcome.NoReply, DiscordReplyOutcome.parse("[[NO_REPLY]]"))

        assertEquals(DiscordReplyOutcome.Reply("..."), DiscordReplyOutcome.parse("..."))
        assertEquals(DiscordReplyOutcome.Reply("... 🐦✨"), DiscordReplyOutcome.parse("... 🐦✨"))
        assertEquals(DiscordReplyOutcome.Reply("👋"), DiscordReplyOutcome.parse("👋"))
        assertEquals(DiscordReplyOutcome.Reply("*waves quietly*"), DiscordReplyOutcome.parse("*waves quietly*"))
        assertEquals(
            DiscordReplyOutcome.Reply("I can use NO_REPLY when done."),
            DiscordReplyOutcome.parse("I can use NO_REPLY when done."),
        )

        val local = GeneralTurns(true)
        val mamaRooms = ConversationRooms(general, seven, tara, jason)
        fun sendLocal(author: String, tag: String = "", id: String = "") =
            local.route(mamaRooms, mama, owner, general, author, author == mama || author == seven,
                false, false, false, setOf(tag), null, id, "hi", false)
        val firstTurn = sendLocal(owner, id = "owner-1")
        assertEquals(RoomAction.OWNER, firstTurn.action)
        assertEquals(5, local.turnsRemaining())
        assertTrue(local.isExchangeOpen())

        // Partner reply arrives; Mama voluntarily concludes with matching exchange ID.
        val partnerTurn = sendLocal(seven, id = "seven-1")
        assertEquals(RoomAction.PARTNER, partnerTurn.action)
        assertEquals(firstTurn.exchangeId, partnerTurn.exchangeId)
        assertEquals(4, local.turnsRemaining())
        assertTrue(local.concludeExchange(partnerTurn.exchangeId))
        assertEquals(0, local.turnsRemaining())
        assertFalse(local.isExchangeOpen())

        // Delayed partner message or duplicate event cannot reopen the concluded exchange.
        assertEquals(RoomAction.IGNORE, sendLocal(seven, id = "seven-2").action)
        assertEquals(RoomAction.IGNORE, sendLocal(owner, id = "owner-1").action)

        // New authorized owner message cleanly starts a fresh exchange with a new generation ID.
        val secondTurn = sendLocal(owner, id = "owner-2")
        assertEquals(RoomAction.OWNER, secondTurn.action)
        assertTrue(secondTurn.exchangeId > firstTurn.exchangeId)
        assertEquals(5, local.turnsRemaining())
        assertTrue(local.isExchangeOpen())

        // Stale NO_REPLY from the older exchange must NOT conclude the newer owner exchange.
        assertFalse(local.concludeExchange(partnerTurn.exchangeId))
        assertEquals(5, local.turnsRemaining())
        assertTrue(local.isExchangeOpen())
    }

    @Test fun reasoningStrippedBeforeNoReplyAndEmptyPostDoesNotResetBudget() {
        val stripped = DiscordBridgePolicy.sanitizeAndChunk("<think>nothing more to add</think>[[NO_REPLY]]")
        assertEquals(DiscordReplyOutcome.NoReply, DiscordReplyOutcome.parse(stripped.joinToString("\n")))

        // Pure reasoning with no NO_REPLY token stays empty so callers report EMPTY_REPLY truthfully.
        val strippedEmpty = DiscordBridgePolicy.sanitizeAndChunk("<think>leaving it quiet</think>")
        assertTrue(strippedEmpty.isEmpty())

        val local = GeneralTurns(true)
        val mamaRooms = ConversationRooms(general, seven, tara, jason)
        fun sendLocal(author: String, id: String = "") =
            local.route(mamaRooms, mama, owner, general, author, author == mama || author == seven,
                false, false, false, emptySet(), null, id, "hi", false)
        assertEquals(RoomAction.OWNER, sendLocal(owner, id = "o-1").action)
        assertEquals(5, local.turnsRemaining())
        assertEquals(RoomAction.PARTNER, sendLocal(seven, id = "s-1").action)
        assertEquals(4, local.turnsRemaining())
        // Simulating a failed delivery or duplicate chunk never refunds remaining turns.
        assertEquals(RoomAction.IGNORE, sendLocal(seven, id = "s-1").action)
        assertEquals(4, local.turnsRemaining())
    }
}
