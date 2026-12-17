package com.example.notifications

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.aistudio.mamacompanion.kxtrmv.R
import com.example.MainActivity
import com.example.security.DiagnosticRedactor
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Target screen inside [MainActivity] when a user taps a proactive notification.
 */
enum class NotificationDestination(val wireName: String) {
    CHAT("chat"),
    VAULT("vault"),
    JOURNAL("journal"),
    SETTINGS("settings");

    companion object {
        fun fromWireOrNull(raw: String?): NotificationDestination? {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wireName == normalized }
        }
    }
}

/**
 * Immutable specification for building and dispatching a local proactive assistant notification.
 */
data class ProactiveNotificationSpec(
    val title: String,
    val body: String,
    val category: ProactiveCategory = ProactiveCategory.CHECK_IN,
    val destination: NotificationDestination = NotificationDestination.CHAT,
    val subText: String? = null,
    val promptDraft: String? = null,
    val actionLabel: String? = null,
    val notificationId: Int? = null,
    val tag: String? = null,
    val cooldownMs: Long = 0L,
    val autoCancel: Boolean = true,
    val silent: Boolean = false,
)

/**
 * Structured outcome returned by [ProactiveNotificationDispatcher.dispatch].
 */
sealed class NotificationDispatchResult {
    data class Posted(val notificationId: Int) : NotificationDispatchResult()
    data object SkippedDisabled : NotificationDispatchResult()
    data object SkippedPermissionDenied : NotificationDispatchResult()
    data class SkippedCooldown(val remainingMs: Long) : NotificationDispatchResult()
    data class Failed(val reason: String) : NotificationDispatchResult()
}

/**
 * Pure text sanitizer & cooldown policy helper for proactive notifications.
 *
 * Security invariants:
 * - Strips control characters and collapses whitespace.
 * - Redacts accidental secrets/API keys/bearer tokens via [DiagnosticRedactor] before any
 *   text reaches the Android notification shade or lock screen.
 */
object ProactiveNotificationPolicy {

    const val MAX_TITLE_CHARS = 80
    const val MAX_BODY_CHARS = 360
    const val MAX_SUBTEXT_CHARS = 48
    const val MAX_PROMPT_DRAFT_CHARS = 280

    fun sanitize(raw: String, maxChars: Int): String {
        val redacted = DiagnosticRedactor.redactSecrets(raw)
        val cleaned = redacted
            .replace(Regex("[\\u0000-\\u001F\\u007F]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (cleaned.length <= maxChars) {
            cleaned
        } else {
            cleaned.take((maxChars - 1).coerceAtLeast(1)).trimEnd() + "…"
        }
    }

    fun cooldownRemainingMs(
        lastPostedMs: Long?,
        nowMs: Long,
        cooldownMs: Long,
    ): Long {
        if (cooldownMs <= 0L || lastPostedMs == null) return 0L
        val elapsed = (nowMs - lastPostedMs).coerceAtLeast(0L)
        return (cooldownMs - elapsed).coerceAtLeast(0L)
    }
}

/**
 * Builder utility constructing privacy-aware Android [Notification]s for proactive assistant alerts.
 *
 * Uses [NotificationCompat.VISIBILITY_PRIVATE] with a generic lock-screen public version so
 * sensitive assistant summaries stay hidden until the device is unlocked.
 */
object ProactiveNotificationBuilder {

    const val EXTRA_TARGET_TAB = "com.aistudio.mamacompanion.extra.TARGET_TAB"
    const val EXTRA_PROMPT_DRAFT = "com.aistudio.mamacompanion.extra.PROMPT_DRAFT"
    const val EXTRA_INTERNAL_NONCE = "com.aistudio.mamacompanion.extra.INTERNAL_NONCE"

    /** Per-process cryptographic nonce verifying notification deep-link intents originated inside this app. */
    private val processNonceBytes: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }
    private val processNonceHex: String = processNonceBytes.joinToString("") { "%02x".format(it) }

    fun isVerifiedInternalIntent(intent: Intent?): Boolean {
        val provided = intent?.getStringExtra(EXTRA_INTERNAL_NONCE) ?: return false
        return MessageDigest.isEqual(
            provided.toByteArray(Charsets.UTF_8),
            processNonceHex.toByteArray(Charsets.UTF_8),
        )
    }

    fun createLaunchIntent(
        context: Context,
        destination: NotificationDestination,
        promptDraft: String? = null,
    ): Intent {
        return Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_INTERNAL_NONCE, processNonceHex)
            putExtra(EXTRA_TARGET_TAB, destination.wireName)
            val safeDraft = promptDraft?.let {
                ProactiveNotificationPolicy.sanitize(it, ProactiveNotificationPolicy.MAX_PROMPT_DRAFT_CHARS)
            }?.takeIf { it.isNotEmpty() }
            if (safeDraft != null) {
                putExtra(EXTRA_PROMPT_DRAFT, safeDraft)
            }
        }
    }

    fun build(
        context: Context,
        spec: ProactiveNotificationSpec,
        requestCode: Int,
    ): Notification {
        ProactiveNotificationChannels.ensureAll(context)

        val safeTitle = ProactiveNotificationPolicy.sanitize(
            spec.title,
            ProactiveNotificationPolicy.MAX_TITLE_CHARS,
        ).ifEmpty { context.getString(R.string.app_name) }

        val safeBody = ProactiveNotificationPolicy.sanitize(
            spec.body,
            ProactiveNotificationPolicy.MAX_BODY_CHARS,
        )

        val safeSubText = spec.subText?.let {
            ProactiveNotificationPolicy.sanitize(it, ProactiveNotificationPolicy.MAX_SUBTEXT_CHARS)
        }?.takeIf { it.isNotEmpty() }

        val contentPendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            createLaunchIntent(context, spec.destination, spec.promptDraft),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val lockScreenPublicVersion = NotificationCompat.Builder(context, spec.category.channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.notification_lockscreen_private_body))
            .setAutoCancel(spec.autoCancel)
            .build()

        val builder = NotificationCompat.Builder(context, spec.category.channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(safeTitle)
            .setContentText(safeBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(safeBody))
            .setAutoCancel(spec.autoCancel)
            .setSilent(spec.silent)
            .setCategory(spec.category.notificationCategory)
            .setPriority(spec.category.compatPriority)
            .setGroup(spec.category.groupKey)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(lockScreenPublicVersion)
            .setContentIntent(contentPendingIntent)

        if (safeSubText != null) {
            builder.setSubText(safeSubText)
        }

        val safeActionLabel = spec.actionLabel?.let {
            ProactiveNotificationPolicy.sanitize(it, 28)
        }?.takeIf { it.isNotEmpty() }

        if (safeActionLabel != null) {
            builder.addAction(0, safeActionLabel, contentPendingIntent)
        }

        return builder.build()
    }
}

/**
 * Local dispatcher for proactive assistant notifications with Android 13+ permission checks,
 * per-key cooldown throttling, and clean typed outcomes.
 */
object ProactiveNotificationDispatcher {

    private val nextNotificationId = AtomicInteger(4200)
    private val lastPostedByKey = ConcurrentHashMap<String, Long>()

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun dispatch(
        context: Context,
        spec: ProactiveNotificationSpec,
        notificationsEnabled: Boolean = true,
        nowMs: Long = System.currentTimeMillis(),
    ): NotificationDispatchResult {
        if (!notificationsEnabled) {
            return NotificationDispatchResult.SkippedDisabled
        }
        if (!hasNotificationPermission(context)) {
            return NotificationDispatchResult.SkippedPermissionDenied
        }

        val throttleKey = spec.tag?.takeIf { it.isNotBlank() } ?: spec.category.name
        val remaining = ProactiveNotificationPolicy.cooldownRemainingMs(
            lastPostedMs = lastPostedByKey[throttleKey],
            nowMs = nowMs,
            cooldownMs = spec.cooldownMs,
        )
        if (remaining > 0L) {
            return NotificationDispatchResult.SkippedCooldown(remaining)
        }

        val id = spec.notificationId ?: nextNotificationId.incrementAndGet()
        val notification = ProactiveNotificationBuilder.build(
            context = context,
            spec = spec,
            requestCode = id,
        )

        return try {
            val manager = NotificationManagerCompat.from(context)
            if (spec.tag.isNullOrBlank()) {
                manager.notify(id, notification)
            } else {
                manager.notify(spec.tag, id, notification)
            }
            lastPostedByKey[throttleKey] = nowMs
            NotificationDispatchResult.Posted(id)
        } catch (_: SecurityException) {
            NotificationDispatchResult.SkippedPermissionDenied
        } catch (e: Exception) {
            NotificationDispatchResult.Failed(e.javaClass.simpleName)
        }
    }

    fun dispatchCheckIn(
        context: Context,
        title: String,
        body: String,
        promptDraft: String? = null,
        notificationsEnabled: Boolean = true,
        cooldownMs: Long = 0L,
    ): NotificationDispatchResult = dispatch(
        context = context,
        spec = ProactiveNotificationSpec(
            title = title,
            body = body,
            category = ProactiveCategory.CHECK_IN,
            destination = NotificationDestination.CHAT,
            promptDraft = promptDraft,
            actionLabel = context.getString(R.string.notification_action_reply),
            cooldownMs = cooldownMs,
        ),
        notificationsEnabled = notificationsEnabled,
    )

    fun dispatchReminder(
        context: Context,
        title: String,
        body: String,
        destination: NotificationDestination = NotificationDestination.JOURNAL,
        notificationsEnabled: Boolean = true,
        cooldownMs: Long = 0L,
    ): NotificationDispatchResult = dispatch(
        context = context,
        spec = ProactiveNotificationSpec(
            title = title,
            body = body,
            category = ProactiveCategory.REMINDER,
            destination = destination,
            actionLabel = context.getString(R.string.notification_action_open),
            cooldownMs = cooldownMs,
        ),
        notificationsEnabled = notificationsEnabled,
    )

    fun dispatchAssistantReply(
        context: Context,
        title: String,
        body: String,
        notificationsEnabled: Boolean = true,
    ): NotificationDispatchResult = dispatch(
        context = context,
        spec = ProactiveNotificationSpec(
            title = title,
            body = body,
            category = ProactiveCategory.ASSISTANT_REPLY,
            destination = NotificationDestination.CHAT,
            actionLabel = context.getString(R.string.notification_action_open_chat),
        ),
        notificationsEnabled = notificationsEnabled,
    )

    fun cancel(context: Context, notificationId: Int, tag: String? = null) {
        val manager = NotificationManagerCompat.from(context)
        if (tag.isNullOrBlank()) {
            manager.cancel(notificationId)
        } else {
            manager.cancel(tag, notificationId)
        }
    }

    fun resetCooldowns() {
        lastPostedByKey.clear()
    }
}
