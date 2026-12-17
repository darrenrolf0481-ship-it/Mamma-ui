package com.example.data.network

import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

internal const val MAX_API_RESPONSE_BYTES = 2 * 1024 * 1024

/**
 * Reads an HTTP response body as UTF-8 while refusing to allocate more than [maxBytes].
 * Throws [IOException] instead of silently truncating structured JSON payloads or risking OOM.
 */
internal fun ResponseBody.readStringBounded(maxBytes: Int, label: String): String {
    val stream = byteStream()
    val out = ByteArrayOutputStream(minOf(maxBytes, 8192))
    val buffer = ByteArray(8192)
    var total = 0
    stream.use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("$label response exceeds maximum allowed size ($maxBytes bytes).")
            }
            out.write(buffer, 0, read)
        }
    }
    return String(out.toByteArray(), StandardCharsets.UTF_8)
}
