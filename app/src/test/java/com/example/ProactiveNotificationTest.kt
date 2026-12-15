package com.example

import com.example.notifications.NotificationDestination
import com.example.notifications.ProactiveCategory
import com.example.notifications.ProactiveNotificationChannels
import com.example.notifications.ProactiveNotificationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveNotificationTest {

    @Test
    fun allProactiveCategoriesMapToRegisteredChannelIds() {
        val registered = ProactiveNotificationChannels.ALL_CHANNEL_IDS.toSet()
        ProactiveCategory.entries.forEach { category ->
            assertTrue(
                "Channel ${category.channelId} must be in ALL_CHANNEL_IDS",
                category.channelId in registered,
            )
            assertTrue(category.groupKey.isNotBlank())
        }
    }

    @Test
    fun sanitizerRedactsSecretsCollapsesControlCharsAndTruncates() {
        val dirty = "Check-in:\n\tBearer sk-or-v1-1234567890abcdef1234567890abcdef   ready!"
        val clean = ProactiveNotificationPolicy.sanitize(dirty, 80)
        assertFalse("Secret token must be redacted", clean.contains("1234567890abcdef"))
        assertFalse("Newlines/tabs must be collapsed", clean.contains("\n") || clean.contains("\t"))
        assertTrue(clean.endsWith("ready!"))

        val longText = "A".repeat(120)
        val truncated = ProactiveNotificationPolicy.sanitize(longText, 24)
        assertEquals(24, truncated.length)
        assertTrue(truncated.endsWith("…"))
    }

    @Test
    fun cooldownPolicyCalculatesRemainingTimeAccurately() {
        assertEquals(0L, ProactiveNotificationPolicy.cooldownRemainingMs(null, 10_000L, 60_000L))
        assertEquals(0L, ProactiveNotificationPolicy.cooldownRemainingMs(5_000L, 10_000L, 0L))
        assertEquals(45_000L, ProactiveNotificationPolicy.cooldownRemainingMs(10_000L, 25_000L, 60_000L))
        assertEquals(0L, ProactiveNotificationPolicy.cooldownRemainingMs(10_000L, 70_000L, 60_000L))
        assertEquals(0L, ProactiveNotificationPolicy.cooldownRemainingMs(10_000L, 95_000L, 60_000L))
    }

    @Test
    fun notificationDestinationParsesWireNamesSafely() {
        assertEquals(NotificationDestination.CHAT, NotificationDestination.fromWireOrNull("chat"))
        assertEquals(NotificationDestination.VAULT, NotificationDestination.fromWireOrNull(" VAULT "))
        assertEquals(NotificationDestination.JOURNAL, NotificationDestination.fromWireOrNull("Journal"))
        assertEquals(NotificationDestination.SETTINGS, NotificationDestination.fromWireOrNull("settings"))
        assertNull(NotificationDestination.fromWireOrNull("unknown"))
        assertNull(NotificationDestination.fromWireOrNull(null))
    }
}
