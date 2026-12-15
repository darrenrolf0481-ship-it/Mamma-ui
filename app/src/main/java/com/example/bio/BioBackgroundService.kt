package com.example.bio

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.notifications.NotificationDestination
import com.example.notifications.ProactiveCategory
import com.example.notifications.ProactiveNotificationDispatcher
import com.example.notifications.ProactiveNotificationSpec
import com.example.security.EncryptedSettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Optional, OFF-by-default Always-On foreground `dataSync` service hosting [MammaBrain]
 * and [PeripheralNervousSystem] so Mamma stays alive in the background with live endocrine
 * evolution, passive thermal/battery awareness, and optional local push alerts.
 *
 * Play Policy & Android 15/16 compliance:
 * - `android:exported="false"`, `android:foregroundServiceType="dataSync"`.
 * - User-initiated only; never auto-starts from BOOT_COMPLETED.
 * - Handles `onTimeout` cleanly per Android 15+ dataSync FGS requirements.
 * - Zero network traffic, zero sensitive permissions beyond user-granted POST_NOTIFICATIONS.
 */
class BioBackgroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var settingsManager: EncryptedSettingsManager
    private lateinit var brain: MammaBrain
    private lateinit var pns: PeripheralNervousSystem

    private var heartbeatJob: Job? = null
    private var efferentJob: Job? = null
    private var lastThermalElevated: Boolean = false
    private var lastPowerSave: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        CompanionNotificationManager.ensureChannels(applicationContext)
        settingsManager = EncryptedSettingsManager.create(applicationContext)
        brain = MammaBrain(context = applicationContext)
        pns = PeripheralNervousSystem(brain = brain)

        // React if user disables Always-On in Settings while the service is running
        serviceScope.launch {
            settingsManager.settings.collect { current ->
                if (!current.alwaysOnBackgroundEnabled && BioRuntimeStateHolder.status.value.isRunning) {
                    stopPresenceAndSelf()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                settingsManager.update { it.copy(alwaysOnBackgroundEnabled = false) }
                stopPresenceAndSelf()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_SLEEP -> {
                if (brain.brainState.value == BrainState.SLEEPING) {
                    brain.forceWake()
                } else {
                    brain.forceSleep()
                }
                publishStatusAndNotification()
                return START_STICKY
            }

            ACTION_PULSE_CHECKIN -> {
                promoteToForeground()
                ensureLoopsStarted()
                serviceScope.launch {
                    val response = pns.receive(
                        PeripheralNervousSystem.SensoryAfferent(
                            channel = "checkin",
                            type = StimulusType.COGNITIVE,
                            magnitude = 0.65,
                            source = "user_pulse",
                        )
                    )
                    publishStatusAndNotification(lastDecision = response?.decision)
                    if (response != null) {
                        ProactiveNotificationDispatcher.dispatchCheckIn(
                            context = applicationContext,
                            title = "Mamma Check-In",
                            body = "State: ${brain.operatingMode.value.name.lowercase().replaceFirstChar { it.uppercase() }} • Response: ${response.decision.name.lowercase()}",
                            notificationsEnabled = settingsManager.current().pushNotificationsEnabled,
                        )
                    }
                }
                return START_STICKY
            }

            ACTION_START, null -> {
                if (!settingsManager.current().alwaysOnBackgroundEnabled) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                promoteToForeground()
                ensureLoopsStarted()
                publishStatusAndNotification()
                return START_STICKY
            }

            else -> return START_NOT_STICKY
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopPresenceAndSelf()
    }

    override fun onDestroy() {
        heartbeatJob?.cancel()
        efferentJob?.cancel()
        pns.close()
        brain.forceSleep()
        serviceScope.cancel()
        BioRuntimeStateHolder.setStopped()
        super.onDestroy()
    }

    private fun promoteToForeground() {
        val currentStatus = buildRuntimeStatus(isRunning = true)
        BioRuntimeStateHolder.update { currentStatus }
        val notification = CompanionNotificationManager.buildAlwaysOnStatusNotification(
            context = applicationContext,
            status = currentStatus,
        )
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            CompanionNotificationManager.STATUS_NOTIFICATION_ID,
            notification,
            fgsType,
        )
    }

    private fun ensureLoopsStarted() {
        if (efferentJob == null || efferentJob?.isActive != true) {
            efferentJob = serviceScope.launch {
                pns.efferents.collect { efferent ->
                    publishStatusAndNotification(lastDecision = efferent.response)
                    maybePostEfferentAlert(efferent)
                }
            }
        }
        if (heartbeatJob == null || heartbeatJob?.isActive != true) {
            heartbeatJob = serviceScope.launch {
                while (isActive) {
                    delay(HEARTBEAT_INTERVAL_MS)
                    brain.tick()
                    pollPassiveDeviceAfferents()
                    publishStatusAndNotification()
                }
            }
        }
    }

    private suspend fun pollPassiveDeviceAfferents() {
        if (brain.brainState.value != BrainState.AWAKE) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return

        val thermalElevated = pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
        if (thermalElevated && !lastThermalElevated) {
            pns.receive(
                PeripheralNervousSystem.SensoryAfferent(
                    channel = "thermal",
                    type = StimulusType.THERMORECEPTOR,
                    magnitude = 0.65,
                    source = "device_thermal",
                )
            )
        }
        lastThermalElevated = thermalElevated

        val powerSave = pm.isPowerSaveMode
        if (powerSave && !lastPowerSave) {
            pns.receive(
                PeripheralNervousSystem.SensoryAfferent(
                    channel = "power",
                    type = StimulusType.MECHANORECEPTOR,
                    magnitude = 0.55,
                    source = "battery_saver",
                )
            )
        }
        lastPowerSave = powerSave
    }

    private fun maybePostEfferentAlert(efferent: PeripheralNervousSystem.MotorEfferent) {
        val isAlertWorthy = efferent.response == MotorResponse.WITHDRAW ||
            efferent.response == MotorResponse.FREEZE ||
            efferent.intensity >= 0.8f
        if (!isAlertWorthy) return

        val title = when (efferent.response) {
            MotorResponse.WITHDRAW -> "Mamma Needs a Breather"
            MotorResponse.FREEZE -> "Mamma Paused for Stability"
            else -> "Mamma Background Update"
        }
        val body = "Channel '${efferent.effector}' shifted mode to ${brain.operatingMode.value.name.lowercase()}."
        ProactiveNotificationDispatcher.dispatch(
            context = applicationContext,
            spec = ProactiveNotificationSpec(
                title = title,
                body = body,
                category = ProactiveCategory.URGENT_ALERT,
                destination = NotificationDestination.CHAT,
                tag = "bio_efferent_${efferent.effector}",
                cooldownMs = ALERT_COOLDOWN_MS,
            ),
            notificationsEnabled = settingsManager.current().pushNotificationsEnabled,
        )
    }

    private fun buildRuntimeStatus(
        isRunning: Boolean,
        lastDecision: MotorResponse? = BioRuntimeStateHolder.status.value.lastDecision,
    ): BioRuntimeStatus {
        val stats = pns.stats()
        return BioRuntimeStatus(
            isRunning = isRunning,
            brainState = brain.brainState.value,
            operatingMode = brain.operatingMode.value,
            hormones = brain.lastHormones.value,
            afferentCount = stats["afferents"] ?: 0,
            efferentCount = stats["efferents"] ?: 0,
            lastDecision = lastDecision,
            lastUpdatedMs = System.currentTimeMillis(),
        )
    }

    private fun publishStatusAndNotification(
        lastDecision: MotorResponse? = BioRuntimeStateHolder.status.value.lastDecision,
    ) {
        val status = buildRuntimeStatus(isRunning = true, lastDecision = lastDecision)
        BioRuntimeStateHolder.update { status }
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(
            CompanionNotificationManager.STATUS_NOTIFICATION_ID,
            CompanionNotificationManager.buildAlwaysOnStatusNotification(applicationContext, status),
        )
    }

    private fun stopPresenceAndSelf() {
        heartbeatJob?.cancel()
        efferentJob?.cancel()
        BioRuntimeStateHolder.setStopped()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        const val ACTION_START = "com.example.bio.ACTION_START"
        const val ACTION_STOP = "com.example.bio.ACTION_STOP"
        const val ACTION_TOGGLE_SLEEP = "com.example.bio.ACTION_TOGGLE_SLEEP"
        const val ACTION_PULSE_CHECKIN = "com.example.bio.ACTION_PULSE_CHECKIN"

        private const val HEARTBEAT_INTERVAL_MS = 45_000L
        private const val ALERT_COOLDOWN_MS = 180_000L

        fun start(context: Context) {
            val intent = Intent(context, BioBackgroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            BioRuntimeStateHolder.setStopped()
            context.stopService(Intent(context, BioBackgroundService::class.java))
        }

        fun toggleSleep(context: Context) {
            val intent = Intent(context, BioBackgroundService::class.java).apply {
                action = ACTION_TOGGLE_SLEEP
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pulseCheckIn(context: Context) {
            val intent = Intent(context, BioBackgroundService::class.java).apply {
                action = ACTION_PULSE_CHECKIN
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
