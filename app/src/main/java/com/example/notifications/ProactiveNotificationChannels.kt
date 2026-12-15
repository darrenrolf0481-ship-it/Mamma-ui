package com.example.notifications

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import com.aistudio.mamacompanion.kxtrmv.R

/**
 * Semantic categories for local proactive notifications dispatched by the assistant.
 * Each category maps to a dedicated Android [NotificationChannel], lock-screen priority,
 * and notification grouping key so users can customize alert behavior per category in OS settings.
 */
enum class ProactiveCategory(
    val channelId: String,
    val notificationCategory: String,
    val compatPriority: Int,
    val groupKey: String,
) {
    CHECK_IN(
        channelId = ProactiveNotificationChannels.CHANNEL_PROACTIVE_CHECKINS,
        notificationCategory = NotificationCompat.CATEGORY_SOCIAL,
        compatPriority = NotificationCompat.PRIORITY_DEFAULT,
        groupKey = "com.aistudio.mamacompanion.group.CHECK_INS",
    ),
    REMINDER(
        channelId = ProactiveNotificationChannels.CHANNEL_PROACTIVE_REMINDERS,
        notificationCategory = NotificationCompat.CATEGORY_REMINDER,
        compatPriority = NotificationCompat.PRIORITY_HIGH,
        groupKey = "com.aistudio.mamacompanion.group.REMINDERS",
    ),
    ASSISTANT_REPLY(
        channelId = ProactiveNotificationChannels.CHANNEL_ASSISTANT_REPLIES,
        notificationCategory = NotificationCompat.CATEGORY_MESSAGE,
        compatPriority = NotificationCompat.PRIORITY_HIGH,
        groupKey = "com.aistudio.mamacompanion.group.REPLIES",
    ),
    URGENT_ALERT(
        channelId = ProactiveNotificationChannels.CHANNEL_PROACTIVE_REMINDERS,
        notificationCategory = NotificationCompat.CATEGORY_STATUS,
        compatPriority = NotificationCompat.PRIORITY_HIGH,
        groupKey = "com.aistudio.mamacompanion.group.ALERTS",
    ),
}

/**
 * Registers and manages all local Android [NotificationChannel]s and channel groups
 * used by the assistant and its Always-On background service.
 *
 * Safe to invoke repeatedly; Android preserves user-customized channel settings on subsequent calls.
 */
object ProactiveNotificationChannels {

    const val GROUP_ASSISTANT_ID = "mamma_assistant_group"

    const val CHANNEL_ALWAYS_ON_STATUS = "mamma_always_on_status"
    const val CHANNEL_PROACTIVE_CHECKINS = "mamma_proactive_checkins"
    const val CHANNEL_PROACTIVE_REMINDERS = "mamma_proactive_reminders"
    const val CHANNEL_ASSISTANT_REPLIES = "mamma_assistant_replies"

    val ALL_CHANNEL_IDS: List<String> = listOf(
        CHANNEL_ALWAYS_ON_STATUS,
        CHANNEL_PROACTIVE_CHECKINS,
        CHANNEL_PROACTIVE_REMINDERS,
        CHANNEL_ASSISTANT_REPLIES,
    )

    fun ensureAll(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val group = NotificationChannelGroup(
            GROUP_ASSISTANT_ID,
            context.getString(R.string.notification_group_assistant_name),
        )
        manager.createNotificationChannelGroup(group)

        val statusChannel = NotificationChannel(
            CHANNEL_ALWAYS_ON_STATUS,
            context.getString(R.string.always_on_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            this.group = GROUP_ASSISTANT_ID
            description = context.getString(R.string.always_on_channel_desc)
            setShowBadge(false)
        }

        val checkInsChannel = NotificationChannel(
            CHANNEL_PROACTIVE_CHECKINS,
            context.getString(R.string.channel_proactive_checkins_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            this.group = GROUP_ASSISTANT_ID
            description = context.getString(R.string.channel_proactive_checkins_desc)
            enableVibration(true)
            setShowBadge(true)
        }

        val remindersChannel = NotificationChannel(
            CHANNEL_PROACTIVE_REMINDERS,
            context.getString(R.string.channel_proactive_reminders_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            this.group = GROUP_ASSISTANT_ID
            description = context.getString(R.string.channel_proactive_reminders_desc)
            enableVibration(true)
            setShowBadge(true)
        }

        val repliesChannel = NotificationChannel(
            CHANNEL_ASSISTANT_REPLIES,
            context.getString(R.string.channel_assistant_replies_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            this.group = GROUP_ASSISTANT_ID
            description = context.getString(R.string.channel_assistant_replies_desc)
            enableVibration(true)
            setShowBadge(true)
        }

        manager.createNotificationChannels(
            listOf(statusChannel, checkInsChannel, remindersChannel, repliesChannel)
        )
    }
}
