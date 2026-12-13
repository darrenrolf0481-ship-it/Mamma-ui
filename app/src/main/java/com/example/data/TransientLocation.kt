package com.example.data

import com.example.sensors.CoarseLocationSnapshot
import java.util.Locale

/** Lives for one request. Keep exact sensor values out of generated chat and tool writes. */
internal class TransientLocation {
    private val coordinates = mutableSetOf<String>()

    fun attach(fix: CoarseLocationSnapshot): String {
        coordinates += "%.2f".format(Locale.US, fix.latitude)
        coordinates += "%.2f".format(Locale.US, fix.longitude)
        return fix.toDisplaySummary()
    }

    fun redact(text: String): String = coordinates.fold(text) { result, value ->
        result.replace(value, "[location]")
    }
}
