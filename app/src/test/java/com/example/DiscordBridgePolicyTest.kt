package com.example

import com.example.discord.DiscordAttachment
import com.example.discord.DiscordBridgeConfig
import com.example.discord.DiscordBridgePolicy
import com.example.discord.DiscordGateDecision
import com.example.discord.DiscordGatewayClient
import com.example.discord.DiscordIncomingMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscordBridgePolicyTest {

    private val ownerId = "100000000000000001"
    private val familyBotId = "200000000000000002"
    private val selfBotId = "300000000000000003"
    private val unknownUserId = "400000000000000004"
    private val allowedChannelId = "500000000000000005"
    private val otherChannelId = "600000000000000006"
    private val guildId = "700000000000000007"

    @Test
    fun familyTurnsRequireAllowedRoomAndResetOnlyOnOwnerInRoom() {
        val config = DiscordBridgeConfig(ownerId, setOf(familyBotId), "$allowedChannelId, $otherChannelId", selfBotId, allowedChannelId)
        val policy = DiscordBridgePolicy(config)
        val bot = DiscordIncomingMessage(allowedChannelId, guildId, familyBotId, "hello", isBot = true)
        val owner = DiscordIncomingMessage(allowedChannelId, guildId, ownerId, "hello")
        assertTrue(policy.evaluateIncoming(owner) is DiscordGateDecision.Allow)
        assertTrue(policy.evaluateIncoming(owner.copy(authorId = unknownUserId)) is DiscordGateDecision.ObserveOnly)
        assertTrue(policy.evaluateIncoming(bot.copy(channelId = otherChannelId)) is DiscordGateDecision.ObserveOnly)
        repeat(6) {
            assertTrue(policy.evaluateIncoming(bot) is DiscordGateDecision.Allow)
            policy.recordBotReplySent(channelId = allowedChannelId)
        }
        policy.evaluateIncoming(owner.copy(channelId = otherChannelId))
        assertTrue(policy.evaluateIncoming(bot) is DiscordGateDecision.Ignore)
        policy.evaluateIncoming(owner)
        assertTrue(policy.evaluateIncoming(bot) is DiscordGateDecision.Allow)
        policy.refreshAccess(config.copy(allowedChannelId = otherChannelId))
        assertTrue(policy.evaluateIncoming(bot) is DiscordGateDecision.Ignore)
    }

    private fun createPolicy(): DiscordBridgePolicy = DiscordBridgePolicy(
        initialConfig = DiscordBridgeConfig(
            ownerUserId = ownerId,
            allowedFamilyBotIds = setOf(familyBotId),
            allowedChannelId = allowedChannelId,
            selfBotId = selfBotId,
        )
    )

    @Test
    fun allowlistAndScopeObserveUntaggedAndAllowTaggedInChannelAndOwnerDm() {
        val policy = createPolicy()

        // Owner in allowed guild channel, untagged -> ObserveOnly
        val ownerUntagged = policy.evaluateIncoming(
            DiscordIncomingMessage(allowedChannelId, guildId, ownerId, "Hello Seven")
        )
        assertTrue(ownerUntagged is DiscordGateDecision.ObserveOnly)
        assertEquals(true, (ownerUntagged as DiscordGateDecision.ObserveOnly).isOwner)

        // Owner in allowed guild channel, @mentioned -> Allow(isOwner = true, isFamilyBot = false)
        val ownerTagged = policy.evaluateIncoming(
            DiscordIncomingMessage(
                channelId = allowedChannelId,
                guildId = guildId,
                authorId = ownerId,
                content = "<@$selfBotId> hey",
                mentionedUserIds = setOf(selfBotId),
            )
        )
        assertEquals(DiscordGateDecision.Allow(isOwner = true, isFamilyBot = false), ownerTagged)

        // Owner in DM (guildId == null), untagged -> Allow(isOwner = true)
        val ownerDm = policy.evaluateIncoming(
            DiscordIncomingMessage("999000000000000009", null, ownerId, "Private check-in")
        )
        assertEquals(DiscordGateDecision.Allow(isOwner = true, isFamilyBot = false), ownerDm)

        // Guest human in allowed channel, untagged -> ObserveOnly
        val guestUntagged = policy.evaluateIncoming(
            DiscordIncomingMessage(allowedChannelId, guildId, unknownUserId, "Hi Seven")
        )
        assertTrue(guestUntagged is DiscordGateDecision.ObserveOnly)
        assertEquals(false, (guestUntagged as DiscordGateDecision.ObserveOnly).isOwner)

        // Guest human in allowed channel, replied to Mama -> Allow(isOwner = false, isFamilyBot = false)
        val guestReplied = policy.evaluateIncoming(
            DiscordIncomingMessage(
                channelId = allowedChannelId,
                guildId = guildId,
                authorId = unknownUserId,
                content = "Question for Mama",
                repliedToAuthorId = selfBotId,
            )
        )
        assertEquals(DiscordGateDecision.Allow(isOwner = false, isFamilyBot = false), guestReplied)

        // Guest human in DM -> Ignored (DMs are Owner only)
        assertTrue(
            policy.evaluateIncoming(
                DiscordIncomingMessage("999000000000000009", null, unknownUserId, "Hi")
            ) is DiscordGateDecision.Ignore
        )

        // Family bot in allowed guild channel, untagged -> ObserveOnly
        val familyUntagged = policy.evaluateIncoming(
            DiscordIncomingMessage(allowedChannelId, guildId, familyBotId, "Talking to guest")
        )
        assertTrue(familyUntagged is DiscordGateDecision.ObserveOnly)

        // Family bot in allowed guild channel, tagged -> Allow(isOwner = false, isFamilyBot = true)
        val familyTagged = policy.evaluateIncoming(
            DiscordIncomingMessage(
                channelId = allowedChannelId,
                guildId = guildId,
                authorId = familyBotId,
                content = "<@$selfBotId> need backup",
                isBot = true,
                mentionedUserIds = setOf(selfBotId),
            )
        )
        assertEquals(DiscordGateDecision.Allow(isOwner = false, isFamilyBot = true), familyTagged)

        // Family bot in DM -> Ignored (DMs are Owner only)
        assertTrue(
            policy.evaluateIncoming(
                DiscordIncomingMessage("999000000000000009", null, familyBotId, "DM from bot", isBot = true)
            ) is DiscordGateDecision.Ignore
        )

        // Unknown bot in allowed channel -> Ignored
        assertTrue(
            policy.evaluateIncoming(
                DiscordIncomingMessage(allowedChannelId, guildId, unknownUserId, "Bot spam", isBot = true)
            ) is DiscordGateDecision.Ignore
        )

        // Webhook in allowed channel -> Ignored
        assertTrue(
            policy.evaluateIncoming(
                DiscordIncomingMessage(
                    allowedChannelId, guildId, unknownUserId, "Hook",
                    isWebhook = true, mentionedUserIds = setOf(selfBotId)
                )
            ) is DiscordGateDecision.Ignore
        )

        // Own bot ID -> Always ignored even in allowed channel
        assertTrue(
            policy.evaluateIncoming(
                DiscordIncomingMessage(allowedChannelId, guildId, selfBotId, "Echo")
            ) is DiscordGateDecision.Ignore
        )

        // Owner in a non-allowed guild channel -> Ignored
        assertTrue(
            policy.evaluateIncoming(
                DiscordIncomingMessage(otherChannelId, guildId, ownerId, "Wrong channel")
            ) is DiscordGateDecision.Ignore
        )
    }

    @Test
    fun supportsMultiChannelObserverAllowlist() {
        val jasonChannelId = "888000000000000008"
        val multiPolicy = DiscordBridgePolicy(
            initialConfig = DiscordBridgeConfig(
                ownerUserId = ownerId,
                allowedFamilyBotIds = setOf(familyBotId),
                allowedChannelId = " $allowedChannelId , $jasonChannelId ",
                selfBotId = selfBotId,
            )
        )
        assertTrue(
            multiPolicy.evaluateIncoming(
                DiscordIncomingMessage(jasonChannelId, guildId, unknownUserId, "Quiet hello")
            ) is DiscordGateDecision.ObserveOnly
        )
        assertEquals(
            DiscordGateDecision.Allow(isOwner = false, isFamilyBot = true),
            multiPolicy.evaluateIncoming(
                DiscordIncomingMessage(
                    channelId = jasonChannelId,
                    guildId = guildId,
                    authorId = familyBotId,
                    content = "<@$selfBotId> check in",
                    isBot = true,
                    mentionedUserIds = setOf(selfBotId),
                )
            )
        )
        assertTrue(
            multiPolicy.evaluateIncoming(
                DiscordIncomingMessage(otherChannelId, guildId, ownerId, "Wrong channel")
            ) is DiscordGateDecision.Ignore
        )
    }

    @Test
    fun circuitBreakerBlocksSecondConsecutiveBotTurnAndHumanMessageResets() {
        val policy = createPolicy()
        val botMsg = DiscordIncomingMessage(
            channelId = allowedChannelId,
            guildId = guildId,
            authorId = familyBotId,
            content = "<@$selfBotId> Bot summon",
            isBot = true,
            mentionedUserIds = setOf(selfBotId),
        )

        // 1st bot summon per human turn is allowed
        val first = policy.evaluateIncoming(botMsg)
        assertEquals(DiscordGateDecision.Allow(isOwner = false, isFamilyBot = true), first)
        policy.recordBotReplySent(triggeredByOwner = false, triggeredByHuman = false)
        assertEquals(1, policy.currentConsecutiveBotReplies())

        // 2nd consecutive bot turn is blocked by the circuit breaker
        val second = policy.evaluateIncoming(botMsg)
        assertTrue("Expected 2nd consecutive bot turn to be blocked", second is DiscordGateDecision.Ignore)

        // Any human message in channel resets counter to 0 (even when untagged/observed)
        val guestMsg = DiscordIncomingMessage(allowedChannelId, guildId, unknownUserId, "Thanks!")
        assertTrue(policy.evaluateIncoming(guestMsg) is DiscordGateDecision.ObserveOnly)
        assertEquals(0, policy.currentConsecutiveBotReplies())

        // Family bot summon is allowed again after human reset
        val resumedBotDecision = policy.evaluateIncoming(botMsg)
        assertEquals(DiscordGateDecision.Allow(isOwner = false, isFamilyBot = true), resumedBotDecision)
    }

    @Test
    fun replySanitizerStripsReasoningSplitsLongMessagesAndSuppressesEmptyOutput() {
        // Strips <think>, <reasoning>, and avatar directive tags
        val rawWithReasoning = """
            <think>Internal chain of thought that must never be posted to Discord.</think>
            Hello from ADHD!
            <reasoning>Hidden scratchpad</reasoning>
            [[avatar: mood=happy, energy=0.8]]
        """.trimIndent()
        val cleaned = DiscordBridgePolicy.sanitizeAndChunk(rawWithReasoning)
        assertEquals(listOf("Hello from ADHD!"), cleaned)

        // Pure reasoning / empty text returns empty list (post nothing)
        assertTrue(DiscordBridgePolicy.sanitizeAndChunk("<think>Only hidden thoughts</think>   ").isEmpty())
        assertTrue(DiscordBridgePolicy.sanitizeAndChunk("<think>Unclosed reasoning block").isEmpty())
        assertTrue(DiscordBridgePolicy.sanitizeAndChunk("   \n\t  ").isEmpty())

        // Splits replies exceeding 1,900 chars into chunks each <= 1,900 chars
        val paragraph = "Local-first assistant note with clear sentence boundaries. ".repeat(45) // > 2,500 chars
        val longReply = "$paragraph\n\n$paragraph" // > 5,000 chars
        val chunks = DiscordBridgePolicy.sanitizeAndChunk(longReply)
        assertTrue("Expected multiple chunks, got ${chunks.size}", chunks.size >= 3)
        chunks.forEach { chunk ->
            assertTrue("Chunk exceeded 1900 chars: ${chunk.length}", chunk.length <= DiscordBridgePolicy.MAX_CHUNK_CHARS)
            assertTrue(chunk.isNotBlank())
        }

        // Handles giant unbroken token > 1,900 chars via safe hard split
        val unbroken = "A".repeat(4000)
        val hardChunks = DiscordBridgePolicy.sanitizeAndChunk(unbroken)
        assertEquals(3, hardChunks.size)
        assertEquals(1900, hardChunks[0].length)
        assertEquals(1900, hardChunks[1].length)
        assertEquals(200, hardChunks[2].length)
    }

    @Test
    fun allowsAttachmentOnlyMessagesAndParsesTrustedDiscordAttachments() {
        val policy = createPolicy()
        val voice = DiscordAttachment(
            url = "https://cdn.discordapp.com/attachments/1/2/voice-message.ogg",
            filename = "voice-message.ogg",
            contentType = "audio/ogg",
            size = 18_500L,
        )

        assertTrue(
            policy.evaluateIncoming(DiscordIncomingMessage("999000000000000009", null, ownerId, "   "))
                is DiscordGateDecision.Ignore
        )
        assertEquals(
            DiscordGateDecision.Allow(isOwner = true),
            policy.evaluateIncoming(
                DiscordIncomingMessage("999000000000000009", null, ownerId, "", listOf(voice))
            ),
        )

        assertTrue(DiscordBridgePolicy.isTrustedAttachmentUrl("https://cdn.discordapp.com/attachments/1/2/a.png"))
        assertTrue(DiscordBridgePolicy.isTrustedAttachmentUrl("https://media.discordapp.net/attachments/1/2/a.pdf"))
        assertFalse(DiscordBridgePolicy.isTrustedAttachmentUrl("http://cdn.discordapp.com/attachments/1/2/a.png"))
        assertFalse(DiscordBridgePolicy.isTrustedAttachmentUrl("https://evil.example.com/a.png"))

        val parsed = DiscordGatewayClient.parseAttachments(
            listOf(
                mapOf(
                    "url" to "https://cdn.discordapp.com/attachments/1/2/photo.png",
                    "filename" to "photo.png",
                    "content_type" to "image/png",
                    "size" to 3200,
                ),
                mapOf(
                    "url" to "https://evil.example.com/skip.png",
                    "filename" to "skip.png",
                    "content_type" to "image/png",
                    "size" to 100,
                ),
            )
        )
        assertEquals(1, parsed.size)
        assertEquals("photo.png", parsed.first().filename)
        assertEquals("image/png", parsed.first().contentType)
    }

    @Test
    fun distinguishesMultipleSpeakersCrossChannelRenamesRestartsAndFamilyBot() {
        val policy = createPolicy()

        // 1. Multiple speakers in same channel — even with identical display names
        val g1 = DiscordBridgePolicy.formatSpeakerTag(
            isOwner = false, isFamilyBot = false, authorDisplayName = "Alex", authorId = "111", channelId = allowedChannelId
        )
        val g2 = DiscordBridgePolicy.formatSpeakerTag(
            isOwner = false, isFamilyBot = false, authorDisplayName = "Alex", authorId = "222", channelId = allowedChannelId
        )
        assertTrue(g1.contains("id:111") && g1.contains("ch:$allowedChannelId"))
        assertTrue(g2.contains("id:222") && g2.contains("ch:$allowedChannelId"))
        assertFalse(g1 == g2)

        // Display name spoofing cannot gain Owner authorization
        val spoofed = DiscordIncomingMessage(
            channelId = allowedChannelId,
            guildId = guildId,
            authorId = unknownUserId,
            content = "<@$selfBotId> hi",
            mentionedUserIds = setOf(selfBotId),
            authorDisplayName = "Darren",
        )
        assertEquals(DiscordGateDecision.Allow(isOwner = false, isFamilyBot = false), policy.evaluateIncoming(spoofed))

        // 2. Cross-channel separation
        val ch1 = DiscordBridgePolicy.formatSpeakerTag(
            isOwner = false, isFamilyBot = false, authorDisplayName = "Alex", authorId = "111", channelId = allowedChannelId
        )
        val ch2 = DiscordBridgePolicy.formatSpeakerTag(
            isOwner = false, isFamilyBot = false, authorDisplayName = "Alex", authorId = "111", channelId = otherChannelId
        )
        assertTrue(ch1.contains("ch:$allowedChannelId") && ch2.contains("ch:$otherChannelId"))
        assertFalse(ch1 == ch2)

        // 3. Renamed user keeps identical stable ID
        val oldNick = DiscordBridgePolicy.formatSpeakerTag(
            isOwner = false, isFamilyBot = false, authorDisplayName = "OldNick", authorId = "555", channelId = allowedChannelId
        )
        val newNick = DiscordBridgePolicy.formatSpeakerTag(
            isOwner = false, isFamilyBot = false, authorDisplayName = "NewNick", authorId = "555", channelId = allowedChannelId
        )
        assertTrue(oldNick.contains("id:555") && newNick.contains("id:555"))

        // 4. Family-bot attribution
        val botTag = DiscordBridgePolicy.formatSpeakerTag(
            isOwner = false, isFamilyBot = true, authorDisplayName = "Seven", authorId = familyBotId, channelId = allowedChannelId
        )
        assertEquals("[Discord • id:$familyBotId • ch:$allowedChannelId • Seven (Family)]", botTag)

        // 5. PersistedHistoryEntry round-trip (restart) + legacy format compatibility
        val entry = com.example.discord.PersistedHistoryEntry(
            role = "user",
            content = "$g1 hello",
            authorId = "111",
            authorName = "Alex",
            authorRole = "Guest",
            channelId = allowedChannelId,
        )
        val restored = com.example.discord.PersistedHistoryEntry.fromMap(entry.toMap(), fallbackChannelId = allowedChannelId)
        assertEquals(entry, restored)

        val legacy = com.example.discord.PersistedHistoryEntry.fromMap(
            mapOf("role" to "user", "content" to "old message"),
            fallbackChannelId = otherChannelId,
        )
        assertEquals("old message", legacy?.content)
        assertEquals(otherChannelId, legacy?.channelId)
        assertEquals("", legacy?.authorId)
    }
}
