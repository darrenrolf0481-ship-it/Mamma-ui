package com.example.bio

import android.content.Context

/**
 * Process-wide host for the single shared [MammaBrain] instance so the foreground UI
 * (1s live `runTicks()` + hormone bars) and [BioBackgroundService] (45s background heartbeat
 * + notification actions) always observe and drive the exact same endocrine & mode state.
 */
object MammaBrainHost {
    @Volatile
    private var instance: MammaBrain? = null

    fun getOrCreate(context: Context): MammaBrain {
        return instance ?: synchronized(this) {
            instance ?: MammaBrain(context = context.applicationContext).also { instance = it }
        }
    }
}
