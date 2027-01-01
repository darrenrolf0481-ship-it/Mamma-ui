package com.example.discord

/** Independent of memory sharing. An empty profile keeps existing routing. */
data class ConversationRooms(val general: String, val partner: String, val tara: String = "", val excluded: String = "") {
    fun valid(mama: Boolean): Boolean {
        val ids = if (mama) listOf(general, partner, tara, excluded) else listOf(general, partner)
        return ids.all { it.matches(Regex("[1-9][0-9]{15,19}")) } && ids.distinct().size == ids.size
    }
}

enum class RoomAction { OWNER, PARTNER, GUEST, IGNORE, DEFAULT }

data class RoutedTurn(val action: RoomAction, val text: String)

/** One independent budget per app. Reserve before inference so failures cannot spin. */
class GeneralTurns(private val mama: Boolean) {
    private var profile: ConversationRooms? = null
    private var remaining = 0
    private var opening = ""
    private val seen = linkedSetOf<String>()
    private var parts = StringBuilder()
    private var next = 1
    private var total = 0

    @Synchronized
    fun route(rooms: ConversationRooms?, own: String, owner: String, channel: String,
              author: String, bot: Boolean, dm: Boolean, hook: Boolean, thread: Boolean,
              mentions: Set<String>, replyTo: String?, id: String, text: String,
              attached: Boolean): RoutedTurn {
        fun result(action: RoomAction) = RoutedTurn(action, text)
        val skip = result(RoomAction.IGNORE)
        if (profile != rooms) {
            profile = rooms
            remaining = 0
            opening = ""
            total = 0
            parts.clear()
        }
        if (rooms == null) return result(RoomAction.DEFAULT)
        if (mama && channel == rooms.excluded) return skip
        if (dm) return result(RoomAction.DEFAULT)
        if (!mama && channel != rooms.general) return result(RoomAction.DEFAULT)
        if (!rooms.valid(mama) || own.isBlank() || owner.isBlank() || own == rooms.partner ||
            author.isBlank() || author == own || hook || thread || channel == rooms.excluded ||
            (text.isBlank() && !attached)) return skip
        val mine = own in mentions || replyTo == own
        if (channel != rooms.general && channel != rooms.tara) return skip
        if (id.isNotBlank()) {
            if (!seen.add(id)) return skip
            if (seen.size > 512) seen.remove(seen.first())
        }
        val fromOwner = author == owner && !bot
        if (mama && channel == rooms.tara) {
            if (bot || !mine) return skip
            return result(if (fromOwner) RoomAction.OWNER else RoomAction.GUEST)
        }
        if (fromOwner) {
            total = 0
            parts.clear()
            val theirs = rooms.partner in mentions || replyTo == rooms.partner
            val lead = if (mine == theirs) mama else mine
            remaining = if (lead) 5 else 6
            opening = if (lead) "" else text.take(1600)
            return if (lead) result(RoomAction.OWNER) else skip
        }
        if (!bot) return if (mama && mine) result(RoomAction.GUEST) else skip
        if (author != rooms.partner || remaining <= 0) return skip
        var body = text
        val header = Regex("^\\[turn ([0-9]{1,2})/([0-9]{1,2})] ").find(text)
        if (header != null) {
            val index = header.groupValues[1].toInt()
            val count = header.groupValues[2].toInt()
            if (index == 1) { parts.clear(); next = 1; total = count }
            if (count !in 2..32 || index != next || count != total || index > count) return skip
            parts.append(text.drop(header.value.length)).append('\n')
            next++
            if (index < count) return skip
            body = parts.toString().trimEnd()
        }
        parts.clear()
        total = 0
        remaining--
        val context = if (opening.isBlank()) "" else "[Earlier owner message] $opening\n[Companion reply] "
        opening = ""
        return RoutedTurn(RoomAction.PARTNER, context + body)
    }

    companion object {
        fun outgoing(chunks: List<String>, general: Boolean): List<String> =
            if (!general || chunks.size < 2) chunks else chunks.mapIndexed { index, chunk ->
                "[turn ${index + 1}/${chunks.size}] $chunk"
            }
    }
}
