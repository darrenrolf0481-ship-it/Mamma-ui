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
}
