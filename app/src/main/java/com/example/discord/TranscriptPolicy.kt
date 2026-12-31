package com.example.discord

/** Only trusted gateway fields may select a memory audience. Never inspect the prompt for IDs. */
object TranscriptPolicy {
    fun id(s: String) = s.matches(Regex("[1-9][0-9]{15,19}"))

    fun scope(
        channel: String, speaker: String, owner: Boolean, peer: Boolean,
        dm: Boolean, webhook: Boolean, thread: Boolean, privateChannel: Boolean,
        core: String, partner: String, guests: String
    ): String? {
        if (dm || webhook || thread || privateChannel || !id(channel) || !id(speaker)) return null
        if (channel == core) {
            if (!id(partner) || !(owner || (peer && speaker == partner))) return null
            return "core-$channel"
        }
        if (!owner && !peer && guests.lines().any { it.trim() == "$channel:$speaker" })
            return "guest-$channel-$speaker"
        return null
    }
}
