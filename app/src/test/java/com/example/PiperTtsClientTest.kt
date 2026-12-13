package com.example

import com.example.data.network.PiperTtsClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class PiperTtsClientTest {

    @Test
    fun normalizesAndValidatesEndpointsStrictly() {
        assertEquals(
            "http://127.0.0.1:5000",
            PiperTtsClient.normalizeBaseUrl("http://127.0.0.1:5000/api/tts/")
        )
        assertTrue(PiperTtsClient.validateAndNormalizeBaseUrl("http://127.0.0.1:5000/api/tts").isSuccess)
        assertTrue(PiperTtsClient.validateAndNormalizeBaseUrl("https://tts.example.com").isSuccess)
        assertTrue(PiperTtsClient.validateAndNormalizeBaseUrl("http://192.168.1.5:5000").isFailure)
        assertTrue(PiperTtsClient.validateAndNormalizeBaseUrl("http://localhost:5000").isFailure)
    }

    @Test
    fun validatesRiffWaveHeader() {
        val valid = ByteArray(44).apply {
            "RIFF".toByteArray().copyInto(this, 0)
            "WAVE".toByteArray().copyInto(this, 8)
        }
        assertTrue(PiperTtsClient.isValidWavHeader(valid))
        assertFalse(PiperTtsClient.isValidWavHeader("not a wav".toByteArray()))
        assertFalse(PiperTtsClient.isValidWavHeader(ByteArray(20)))
    }

    @Test
    fun communicatesWithLoopbackPiperServerContract() = runBlocking {
        val sampleWav = ByteArray(64).apply {
            "RIFF".toByteArray().copyInto(this, 0)
            "WAVE".toByteArray().copyInto(this, 8)
        }
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            repeat(3) {
                server.accept().use { sock ->
                    val input = sock.getInputStream().bufferedReader()
                    val reqLine = input.readLine() ?: return@use
                    var contentLen = 0
                    while (true) {
                        val h = input.readLine() ?: break
                        if (h.isEmpty()) break
                        if (h.lowercase().startsWith("content-length:")) {
                            contentLen = h.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                    }
                    if (contentLen > 0) {
                        val chars = CharArray(contentLen)
                        var read = 0
                        while (read < contentLen) {
                            val n = input.read(chars, read, contentLen - read)
                            if (n == -1) break
                            read += n
                        }
                    }
                    val out = sock.getOutputStream()
                    when {
                        reqLine.startsWith("GET /health") -> {
                            val body = """{"status":"ok","engine":"piper-android","active_voice":"en_US-amy-medium","installed_voices":1}"""
                            val bytes = body.toByteArray()
                            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(bytes)
                        }
                        reqLine.startsWith("GET /api/voices") -> {
                            val body = """[{"voice_key":"en_US-amy-medium","name":"amy","language":"en_US","quality":"medium"}]"""
                            val bytes = body.toByteArray()
                            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(bytes)
                        }
                        reqLine.startsWith("POST /api/tts") -> {
                            val header = ByteArrayOutputStream().apply {
                                write("HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\nContent-Length: ${sampleWav.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            }.toByteArray()
                            out.write(header)
                            out.write(sampleWav)
                        }
                    }
                    out.flush()
                }
            }
        }

        try {
            val client = PiperTtsClient()
            val baseUrl = "http://127.0.0.1:$port"

            val health = client.checkHealth(baseUrl).getOrThrow()
            assertEquals("ok", health.status)
            assertEquals("en_US-amy-medium", health.activeVoice)
            assertEquals(1, health.installedVoices)

            val voices = client.listVoices(baseUrl).getOrThrow()
            assertEquals(1, voices.size)
            assertEquals("en_US-amy-medium", voices.first().voiceKey)

            val wav = client.synthesizeWav(baseUrl, "Hello Mamma", "en_US-amy-medium", 1.0f).getOrThrow()
            assertEquals(sampleWav.size, wav.size)
            assertTrue(PiperTtsClient.isValidWavHeader(wav))
        } finally {
            server.close()
            serverThread.join(2000)
        }
    }
}
