package com.example.discord

/** Independent of memory sharing. An empty profile keeps existing routing. */
data class ConversationRooms(val general: String, val partner: String, val tara: String = "", val excluded: String = "") {
    fun valid(mama: Boolean): Boolean {
        val ids = if (mama) listOf(general, partner, tara, excluded) else listOf(general, partner)
        return ids.all { it.matches(Regex("[1-9][0-9]{15,19}")) } && ids.distinct().size == ids.size
    }
}

enum class RoomAction { OWNER, PARTNER, GUEST, IGNORE, DEFAULT }

data class RoutedTurn(
    val action: RoomAction,
    val text: String,
    val reason: String = "",
    val exchangeId: Long = 0L,
)

/**
 * Structured internal reply outcome separating explicit voluntary silence from outbound text.
 * Only an exact standalone `NO_REPLY` / `[NO_REPLY]` / `[[NO_REPLY]]` control marker maps to
 * [NoReply]. Empty or blank provider output is NOT treated as intentional [NoReply] so genuine
 * empty responses, truncations, and upstream failures retain truthful error diagnostics.
 * Control markers are never transmitted to Discord.
 */
sealed class DiscordReplyOutcome {
    data class Reply(val text: String) : DiscordReplyOutcome()
    data object NoReply : DiscordReplyOutcome()

    companion object {
        private val CONTROL_MARKER_REGEX = Regex(
            pattern = "^(?:\\[\\[NO_REPLY]]|\\[NO_REPLY]|NO_REPLY)$",
            option = RegexOption.IGNORE_CASE,
        )

        /**
         * Classifies a sanitized reply (after reasoning-tag and avatar-directive stripping).
         * Intentional emoji-only messages, ellipses, stage directions, and normal text containing
         * the phrase inside a sentence remain [Reply].
         */
        fun parse(sanitizedText: String): DiscordReplyOutcome {
            val trimmed = sanitizedText.trim()
            if (CONTROL_MARKER_REGEX.matches(trimmed)) {
                return NoReply
            }
            return Reply(trimmed)
        }
    }
}

/** One independent budget per app. Reserve before inference so failures cannot spin. */
class GeneralTurns(private val mama: Boolean) {
    private var profile: ConversationRooms? = null
    private var remaining = 0
    private var exchangeId = 0L
    private var opening = ""
    private val seen = linkedSetOf<String>()
    private var parts = StringBuilder()
    private var next = 1
    private var total = 0

    @Synchronized
    fun turnsRemaining(): Int = remaining

    @Synchronized
    fun currentExchangeId(): Long = exchangeId

    @Synchronized
    fun isExchangeOpen(): Boolean = remaining > 0

    /**
     * Voluntarily concludes the current General exchange without altering deduplication state (`seen`).
     * When [expectedExchangeId] is provided, a stale NO_REPLY from an older exchange returns `false`
     * and leaves any newer owner-initiated exchange untouched.
     */
    @Synchronized
    fun concludeExchange(expectedExchangeId: Long? = null): Boolean {
        if (expectedExchangeId != null && expectedExchangeId != exchangeId) {
            return false
        }
        remaining = 0
        opening = ""
        total = 0
        parts.clear()
        return true
    }

    @Synchronized
    fun route(rooms: ConversationRooms?, own: String, owner: String, channel: String,
              author: String, bot: Boolean, dm: Boolean, hook: Boolean, thread: Boolean,
              mentions: Set<String>, replyTo: String?, id: String, text: String,
              attached: Boolean): RoutedTurn {
        fun result(action: RoomAction, reason: String = "", exId: Long = exchangeId) =
            RoutedTurn(action, text, reason, exId)
        fun skip(reason: String) = result(RoomAction.IGNORE, reason)
        if (profile != rooms) {
            profile = rooms
            exchangeId++
            remaining = 0
            opening = ""
            total = 0
            parts.clear()
        }
        if (rooms == null) return result(RoomAction.DEFAULT, "no_conversation_rooms")
        if (mama && channel == rooms.excluded) return skip("excluded_jason_channel")
        if (dm) return result(RoomAction.DEFAULT, "dm_default")
        if (!mama && channel != rooms.general) return result(RoomAction.DEFAULT, "non_general_default")
        if (!rooms.valid(mama)) return skip("invalid_room_config")
        if (own.isBlank()) return skip("missing_self_id")
        if (owner.isBlank()) return skip("missing_owner_id")
        if (own == rooms.partner) return skip("self_equals_partner")
        if (author.isBlank()) return skip("missing_author")
        if (author == own) return skip("own_message")
        if (hook) return skip("webhook_blocked")
        if (thread) return skip("thread_blocked")
        if (channel == rooms.excluded) return skip("excluded_jason_channel")
        if (text.isBlank() && !attached) return skip("empty_message")
        val mine = own in mentions || replyTo == own
        if (channel != rooms.general && channel != rooms.tara) return skip("other_channel")
        if (id.isNotBlank()) {
            if (!seen.add(id)) return skip("duplicate_message")
            if (seen.size > 512) seen.remove(seen.first())
        }
        val fromOwner = author == owner && !bot
        if (mama && channel == rooms.tara) {
            if (bot) return skip("bot_in_tara")
            if (!mine) return skip("tara_not_mentioned")
            return if (fromOwner) result(RoomAction.OWNER, "tara_owner_direct")
            else result(RoomAction.GUEST, "tara_guest_direct")
        }
        if (fromOwner) {
            total = 0
            parts.clear()
            exchangeId++
            val theirs = rooms.partner in mentions || replyTo == rooms.partner
            val lead = if (mine == theirs) mama else mine
            remaining = if (lead) 5 else 6
            opening = if (lead) "" else text.take(1600)
            return if (lead) result(RoomAction.OWNER, "general_owner_lead", exchangeId)
            else skip("general_owner_partner_leads")
        }
        if (!bot) return if (mama && mine) result(RoomAction.GUEST, "general_guest_direct") else skip("general_human_not_mentioned")
        if (author != rooms.partner) return skip("unknown_bot")
        if (remaining <= 0) return skip("turn_limit_exhausted")
        var body = text
        val header = Regex("^\\[turn ([0-9]{1,2})/([0-9]{1,2})] ").find(text)
        if (header != null) {
            val index = header.groupValues[1].toInt()
            val count = header.groupValues[2].toInt()
            if (index == 1) { parts.clear(); next = 1; total = count }
            if (count !in 2..32 || index != next || count != total || index > count) return skip("bad_chunk_header")
            parts.append(text.drop(header.value.length)).append('\n')
            next++
            if (index < count) return skip("awaiting_more_chunks")
            body = parts.toString().trimEnd()
        }
        parts.clear()
        total = 0
        remaining--
        val context = if (opening.isBlank()) "" else "[Earlier owner message] $opening\n[Companion reply] "
        opening = ""
        return RoutedTurn(RoomAction.PARTNER, context + body, "general_partner_turn", exchangeId)
    }

    companion object {
        /**
         * Approved Discord-General-only protocol note describing voluntary silence.
         * Wired strictly on General turns after live review with Mama and Seven.
         */
        const val NO_REPLY_MECHANISM_NOTE =
            "Discord General turn protocol: to voluntarily conclude the current exchange and signal silence, return exactly the standalone token `NO_REPLY` (case-insensitive; `[NO_REPLY]` or `[[NO_REPLY]]` also accepted). This token is a system signal and is never transmitted to Discord."

        fun outgoing(chunks: List<String>, general: Boolean): List<String> =
            if (!general || chunks.size < 2) chunks else chunks.mapIndexed { index, chunk ->
                "[turn ${index + 1}/${chunks.size}] $chunk"
            }
    }
}
