package com.example.bio

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.notifications.NotificationDestination
import com.example.notifications.NotificationDispatchResult
import com.example.notifications.ProactiveCategory
import com.example.notifications.ProactiveNotificationBuilder
import com.example.notifications.ProactiveNotificationChannels
import com.example.notifications.ProactiveNotificationDispatcher
import com.example.notifications.ProactiveNotificationSpec

/**
 * Local Always-On foreground status notification builder & compatibility facade
 * delegating proactive alerts and channel registration to [ProactiveNotificationChannels]
 * and [ProactiveNotificationDispatcher].
 */
object CompanionNotificationManager {

    const val CHANNEL_STATUS_ID = ProactiveNotificationChannels.CHANNEL_ALWAYS_ON_STATUS
    const val CHANNEL_ALERTS_ID = ProactiveNotificationChannels.CHANNEL_PROACTIVE_REMINDERS
    const val STATUS_NOTIFICATION_ID = 4101

    fun hasNotificationPermission(context: Context): Boolean =
        ProactiveNotificationDispatcher.hasNotificationPermission(context)

    fun ensureChannels(context: Context) {
        ProactiveNotificationChannels.ensureAll(context)
    }

    fun buildAlwaysOnStatusNotification(
        context: Context,
        status: BioRuntimeStatus,
    ): Notification {
        ProactiveNotificationChannels.ensureAll(context)

        val openAppIntent = PendingIntent.getActivity(
            context,
            0,
            ProactiveNotificationBuilder.createLaunchIntent(
                context = context,
                destination = NotificationDestination.SETTINGS,
            ),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val toggleSleepIntent = PendingIntent.getService(
            context,
            1,
            Intent(context, BioBackgroundService::class.java).apply {
                action = BioBackgroundService.ACTION_TOGGLE_SLEEP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = PendingIntent.getService(
            context,
            2,
            Intent(context, BioBackgroundService::class.java).apply {
                action = BioBackgroundService.ACTION_STOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val sleepActionLabel = if (status.brainState == BrainState.SLEEPING) {
            context.getString(R.string.always_on_wake_action)
        } else {
            context.getString(R.string.always_on_sleep_action)
        }

        val contentText = if (status.brainState == BrainState.SLEEPING) {
            context.getString(R.string.always_on_status_sleeping)
        } else {
            val modeLabel = status.operatingMode.name.lowercase().replaceFirstChar { it.uppercase() }
            val dopaminePct = (status.hormones.dopamine * 100f).toInt()
            "Mode: $modeLabel • Coherence energy $dopaminePct% • Active in background"
        }

        return NotificationCompat.Builder(context, CHANNEL_STATUS_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.always_on_notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent)
            .addAction(0, sleepActionLabel, toggleSleepIntent)
            .addAction(android.R.drawable.ic_media_pause, context.getString(R.string.always_on_stop_action), stopIntent)
            .build()
    }

    /**
     * Posts a local proactive alert notification via [ProactiveNotificationDispatcher].
     * Returns true when posted, false when skipped due to missing permission or cooldown.
     */
    fun postAlert(
        context: Context,
        title: String,
        body: String,
        category: ProactiveCategory = ProactiveCategory.REMINDER,
        destination: NotificationDestination = NotificationDestination.CHAT,
    ): Boolean {
        val result = ProactiveNotificationDispatcher.dispatch(
            context = context,
            spec = ProactiveNotificationSpec(
                title = title,
                body = body,
                category = category,
                destination = destination,
            ),
            notificationsEnabled = true,
        )
        return result is NotificationDispatchResult.Posted
    }

    fun sendTestNotification(context: Context): Boolean {
        val result = ProactiveNotificationDispatcher.dispatchCheckIn(
            context = context,
            title = context.getString(R.string.push_test_title),
            body = context.getString(R.string.push_test_body),
            notificationsEnabled = true,
        )
        return result is NotificationDispatchResult.Posted
    }
}

