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

    private fun createPolicy(): DiscordBridgePolicy = DiscordBridgePolicy(
        initialConfig = DiscordBridgeConfig(
            ownerUserId = ownerId,
            allowedFamilyBotIds = setOf(familyBotId),
            allowedChannelId = allowedChannelId,
            selfBotId = selfBotId,
        )
    )

    @Test
    fun allowlistAndScopeAcceptOwnerAndFamilyBotAndIgnoreUnknownAndSelf() {
        val policy = createPolicy()

        // Owner in allowed guild channel -> Allow(isOwner = true)
        val ownerChannel = policy.evaluateIncoming(
            DiscordIncomingMessage(allowedChannelId, guildId, ownerId, "Hello ADHD")
        )
        assertEquals(DiscordGateDecision.Allow(isOwner = true), ownerChannel)

        // Owner in DM (guildId == null) -> Allow(isOwner = true)
        val ownerDm = policy.evaluateIncoming(
            DiscordIncomingMessage("999000000000000009", null, ownerId, "Private check-in")
        )
        assertEquals(DiscordGateDecision.Allow(isOwner = true), ownerDm)

        // Family bot in allowed guild channel -> Allow(isOwner = false)
        val familyChannel = policy.evaluateIncoming(
            DiscordIncomingMessage(allowedChannelId, guildId, familyBotId, "Status ping")
        )
        assertEquals(DiscordGateDecision.Allow(isOwner = false), familyChannel)

        // Family bot in DM -> Ignored (DMs are Owner only)
        val familyDm = policy.evaluateIncoming(
            DiscordIncomingMessage("999000000000000009", null, familyBotId, "DM from bot")
        )
        assertTrue(familyDm is DiscordGateDecision.Ignore)

        // Unknown user in allowed channel and DM -> Ignored
        assertTrue(
            policy.evaluateIncoming(
                DiscordIncomingMessage(allowedChannelId, guildId, unknownUserId, "Hi")
            ) is DiscordGateDecision.Ignore
        )
        assertTrue(
            policy.evaluateIncoming(
                DiscordIncomingMessage("999000000000000009", null, unknownUserId, "Hi")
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
    fun circuitBreakerBlocksSeventhConsecutiveBotTurnAndOwnerMessageResets() {
        val policy = createPolicy()
        val botMsg = DiscordIncomingMessage(allowedChannelId, guildId, familyBotId, "Bot turn")

        // First 6 consecutive bot turns are allowed
        for (turn in 1..DiscordBridgePolicy.MAX_CONSECUTIVE_BOT_REPLIES) {
            val decision = policy.evaluateIncoming(botMsg)
            assertEquals("Expected bot turn #$turn to be allowed", DiscordGateDecision.Allow(isOwner = false), decision)
            policy.recordBotReplySent(triggeredByOwner = false)
        }
        assertEquals(6, policy.currentConsecutiveBotReplies())

        // 7th consecutive bot turn is blocked by the circuit breaker
        val seventh = policy.evaluateIncoming(botMsg)
        assertTrue("Expected 7th consecutive bot turn to be blocked", seventh is DiscordGateDecision.Ignore)

        // Owner posts a message -> resets counter to 0
        val ownerMsg = DiscordIncomingMessage(allowedChannelId, guildId, ownerId, "Resume please")
        val ownerDecision = policy.evaluateIncoming(ownerMsg)
        assertEquals(DiscordGateDecision.Allow(isOwner = true), ownerDecision)
        assertEquals(0, policy.currentConsecutiveBotReplies())
        policy.recordBotReplySent(triggeredByOwner = true)
        assertEquals(0, policy.currentConsecutiveBotReplies())

        // Family bot turn is allowed again after owner reset
        val resumedBotDecision = policy.evaluateIncoming(botMsg)
        assertEquals(DiscordGateDecision.Allow(isOwner = false), resumedBotDecision)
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
}
