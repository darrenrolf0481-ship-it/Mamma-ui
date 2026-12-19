package com.example.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Restores Mama's explicitly user-enabled Home Alarms after device reboot or app update.
 * Never enables any alarm that was OFF, never starts a foreground service, and logs any
 * missed-fire window honestly so Mama knows if a wake was missed while powered off.
 */
class MamaBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        MamaAlarmClock.restoreAfterBoot(context.applicationContext)
        MamaScheduledTaskManager.restoreAfterBoot(context.applicationContext)
    }
}
