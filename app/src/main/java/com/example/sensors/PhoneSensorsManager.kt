package com.example.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.BatteryManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.data.network.PiperTtsClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.roundToInt

data class DeviceStatusSnapshot(
    val batteryPercent: Int?,
    val isCharging: Boolean,
    val ambientLightLux: Float?,
    val orientationSummary: String?,
    val airPressureHpa: Float?,
) {
    fun toDisplaySummary(): String = buildString {
        append("Battery: ")
        append(batteryPercent?.let { "$it%" } ?: "unknown")
        append(if (isCharging) " (charging)" else " (not charging)")
        ambientLightLux?.let { append(" | Light: ${it.roundToInt()} lx") }
        orientationSummary?.let { append(" | Orientation: $it") }
        airPressureHpa?.let { append(" | Pressure: ${"%.1f".format(Locale.US, it)} hPa") }
    }
}

data class CoarseLocationSnapshot(
    val latitude: Double,
    val longitude: Double,
    val provider: String,
) {
    fun toDisplaySummary(): String =
        "Coarse fix (~1 km): ${"%.2f".format(Locale.US, latitude)}, ${"%.2f".format(Locale.US, longitude)} ($provider)"
}

data class CameraSnapshotResult(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val lensLabel: String,
)

/**
 * Direct in-app Phone Sensors controller.
 *
 * Security & privacy invariants:
 * - Every method checks its switch-gate first and fails immediately if OFF.
 * - Never runs in background, on a timer, or at app launch.
 * - Coarse Location uses ACCESS_COARSE_LOCATION only (never FINE), rounds to 2 decimals (~1 km),
 *   and never stores or logs coordinates.
 * - Speech validates 1..400 chars and shuts down TextToSpeech immediately in finally.
 * - Camera Snapshot captures ONE still strictly in memory (downscaled <= 1024 px long side),
 *   never writes to gallery or disk, and unbinds CameraX in finally.
 */
class PhoneSensorsManager(private val context: Context) {

    private val appContext = context.applicationContext

    suspend fun readDeviceStatus(enabled: Boolean): Result<DeviceStatusSnapshot> {
        SensorPolicy.requireEnabled(enabled, SensorKind.STATUS).onFailure { return Result.failure(it) }

        return withContext(Dispatchers.Default) {
            try {
                val batteryIntent = appContext.registerReceiver(
                    null,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                )
                val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                val batteryPct = if (level >= 0 && scale > 0) {
                    ((level * 100f) / scale).roundToInt()
                } else {
                    val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                    val prop = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: Int.MIN_VALUE
                    if (prop in 0..100) prop else null
                }
                val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL

                val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                val light = sensorManager?.let { readSingleSensorFloat(it, Sensor.TYPE_LIGHT) }
                val pressure = sensorManager?.let { readSingleSensorFloat(it, Sensor.TYPE_PRESSURE) }
                val orientation = sensorManager?.let { readSingleOrientation(it) }

                Result.success(
                    DeviceStatusSnapshot(
                        batteryPercent = batteryPct,
                        isCharging = isCharging,
                        ambientLightLux = light,
                        orientationSummary = orientation,
                        airPressureHpa = pressure,
                    )
                )
            } catch (_: Exception) {
                Result.failure(IllegalStateException("Unable to read device status sensors."))
            }
        }
    }

    private suspend fun readSingleSensorFloat(
        sensorManager: SensorManager,
        sensorType: Int,
    ): Float? {
        val sensor = sensorManager.getDefaultSensor(sensorType) ?: return null
        return withTimeoutOrNull(1_500L) {
            suspendCancellableCoroutine { cont ->
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        sensorManager.unregisterListener(this)
                        if (cont.isActive) {
                            cont.resume(event.values.firstOrNull())
                        }
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                val registered = sensorManager.registerListener(
                    listener,
                    sensor,
                    SensorManager.SENSOR_DELAY_NORMAL,
                )
                if (!registered && cont.isActive) {
                    sensorManager.unregisterListener(listener)
                    cont.resume(null)
                }
                cont.invokeOnCancellation {
                    sensorManager.unregisterListener(listener)
                }
            }
        }
    }

    private suspend fun readSingleOrientation(sensorManager: SensorManager): String? {
        val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return null

        return withTimeoutOrNull(1_500L) {
            suspendCancellableCoroutine { cont ->
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        sensorManager.unregisterListener(this)
                        if (!cont.isActive) return
                        val summary = if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR && event.values.size >= 3) {
                            val rotationMatrix = FloatArray(9)
                            val angles = FloatArray(3)
                            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                            SensorManager.getOrientation(rotationMatrix, angles)
                            val az = Math.toDegrees(angles[0].toDouble()).roundToInt()
                            val pitch = Math.toDegrees(angles[1].toDouble()).roundToInt()
                            val roll = Math.toDegrees(angles[2].toDouble()).roundToInt()
                            "az ${az}°, pitch ${pitch}°, roll ${roll}°"
                        } else if (event.values.size >= 3) {
                            val x = event.values[0]
                            val y = event.values[1]
                            val z = event.values[2]
                            when {
                                kotlin.math.abs(z) > 7.5f -> if (z > 0) "flat face-up" else "flat face-down"
                                kotlin.math.abs(y) >= kotlin.math.abs(x) -> "portrait"
                                else -> "landscape"
                            }
                        } else {
                            null
                        }
                        cont.resume(summary)
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                val registered = sensorManager.registerListener(
                    listener,
                    rotationSensor,
                    SensorManager.SENSOR_DELAY_NORMAL,
                )
                if (!registered && cont.isActive) {
                    sensorManager.unregisterListener(listener)
                    cont.resume(null)
                }
                cont.invokeOnCancellation {
                    sensorManager.unregisterListener(listener)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun readCoarseLocation(enabled: Boolean): Result<CoarseLocationSnapshot> {
        SensorPolicy.requireEnabled(enabled, SensorKind.LOCATION).onFailure { return Result.failure(it) }

        val granted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return Result.failure(SecurityException("ACCESS_COARSE_LOCATION permission not granted."))
        }

        val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return Result.failure(IllegalStateException("Location service unavailable."))

        val provider = selectCoarseProvider(locationManager)
            ?: return Result.failure(IllegalStateException("No coarse/network location provider is enabled on this device."))

        val location = withTimeoutOrNull(SensorPolicy.COARSE_LOCATION_TIMEOUT_MS) {
            requestSingleCoarseFix(locationManager, provider)
        } ?: try {
            locationManager.getLastKnownLocation(provider)
        } catch (_: Exception) {
            null
        }

        if (location == null) {
            return Result.failure(IllegalStateException("Coarse location timed out after 10 seconds."))
        }

        return Result.success(
            CoarseLocationSnapshot(
                latitude = SensorPolicy.roundCoordinate2Decimals(location.latitude),
                longitude = SensorPolicy.roundCoordinate2Decimals(location.longitude),
                provider = provider,
            )
        )
    }

    private fun selectCoarseProvider(locationManager: LocationManager): String? {
        if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            return LocationManager.NETWORK_PROVIDER
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            locationManager.isProviderEnabled(LocationManager.FUSED_PROVIDER)
        ) {
            return LocationManager.FUSED_PROVIDER
        }
        if (locationManager.isProviderEnabled(LocationManager.PASSIVE_PROVIDER)) {
            return LocationManager.PASSIVE_PROVIDER
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestSingleCoarseFix(
        locationManager: LocationManager,
        provider: String,
    ): Location? = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cancellationSignal = CancellationSignal()
            cont.invokeOnCancellation { cancellationSignal.cancel() }
            try {
                locationManager.getCurrentLocation(
                    provider,
                    cancellationSignal,
                    ContextCompat.getMainExecutor(appContext),
                ) { loc ->
                    if (cont.isActive) cont.resume(loc)
                }
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        } else {
            val listener = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    locationManager.removeUpdates(this)
                    if (cont.isActive) cont.resume(loc)
                }

                override fun onProviderDisabled(p: String) {
                    locationManager.removeUpdates(this)
                    if (cont.isActive) cont.resume(null)
                }
            }
            cont.invokeOnCancellation { locationManager.removeUpdates(listener) }
            try {
                @Suppress("DEPRECATION")
                locationManager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    suspend fun speakText(
        enabled: Boolean,
        rawText: String,
        piperEnabled: Boolean = false,
        piperEndpointUrl: String = "",
        piperVoiceKey: String = "",
        piperLengthScale: Float = 1.0f,
        piperFallbackToDevice: Boolean = true,
        piperClient: PiperTtsClient? = null,
    ): Result<Unit> {
        SensorPolicy.requireEnabled(enabled, SensorKind.SPEECH).onFailure { return Result.failure(it) }
        val validatedText = SensorPolicy.validateSpeechText(rawText)
            .getOrElse { return Result.failure(it) }

        if (piperEnabled && piperClient != null) {
            val wavResult = piperClient.synthesizeWav(
                rawBaseUrl = piperEndpointUrl,
                text = validatedText,
                voiceKey = piperVoiceKey.takeIf { it.isNotBlank() },
                lengthScale = piperLengthScale,
            )
            if (wavResult.isSuccess) {
                val played = playWavBytes(wavResult.getOrThrow())
                if (played.isSuccess) return Result.success(Unit)
                if (!piperFallbackToDevice) return played
            } else if (!piperFallbackToDevice) {
                val reason = wavResult.exceptionOrNull()?.message ?: "Piper TTS server unreachable."
                return Result.failure(IllegalStateException("Piper TTS failed: $reason"))
            }
        }

        return speakWithDeviceTts(validatedText)
    }

    private suspend fun playWavBytes(wavBytes: ByteArray): Result<Unit> {
        val tempFile = withContext(Dispatchers.IO) {
            File(appContext.cacheDir, "mama_piper_${UUID.randomUUID()}.wav").apply {
                writeBytes(wavBytes)
            }
        }
        var player: MediaPlayer? = null
        return try {
            val playedOk = withTimeoutOrNull(45_000L) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    val mp = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        setDataSource(tempFile.absolutePath)
                        setOnCompletionListener {
                            if (cont.isActive) cont.resume(true)
                        }
                        setOnErrorListener { _, _, _ ->
                            if (cont.isActive) cont.resume(false)
                            true
                        }
                        prepare()
                        start()
                    }
                    player = mp
                    cont.invokeOnCancellation {
                        runCatching { if (mp.isPlaying) mp.stop() }
                        runCatching { mp.release() }
                    }
                }
            } ?: false

            if (playedOk) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("Piper TTS audio playback failed."))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching {
                player?.let { mp ->
                    if (mp.isPlaying) mp.stop()
                    mp.release()
                }
            }
            runCatching { tempFile.delete() }
        }
    }

    private suspend fun speakWithDeviceTts(validatedText: String): Result<Unit> {
        var tts: TextToSpeech? = null
        return try {
            val spokenOk = withTimeoutOrNull(30_000L) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    val utteranceId = "mama_tts_${UUID.randomUUID()}"
                    tts = TextToSpeech(appContext) { initStatus ->
                        val engine = tts
                        if (initStatus != TextToSpeech.SUCCESS || engine == null) {
                            if (cont.isActive) cont.resume(false)
                            return@TextToSpeech
                        }
                        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(id: String?) = Unit
                            override fun onDone(id: String?) {
                                if (id == utteranceId && cont.isActive) cont.resume(true)
                            }

                            @Deprecated("Deprecated in Android API")
                            override fun onError(id: String?) {
                                if (id == utteranceId && cont.isActive) cont.resume(false)
                            }

                            override fun onError(id: String?, errorCode: Int) {
                                if (id == utteranceId && cont.isActive) cont.resume(false)
                            }
                        })
                        val result = engine.speak(
                            validatedText,
                            TextToSpeech.QUEUE_FLUSH,
                            null,
                            utteranceId,
                        )
                        if (result != TextToSpeech.SUCCESS && cont.isActive) {
                            cont.resume(false)
                        }
                    }
                    cont.invokeOnCancellation {
                        tts.stop()
                    }
                }
            } ?: false

            if (spokenOk) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("Text-to-Speech could not play audio."))
            }
        } finally {
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Exception) {
                // Ensure engine release never crashes
            }
        }
    }

    /**
     * Captures ONE still image via CameraX strictly in memory (zero gallery/disk writes),
     * downscales to max 1024 px on the long side, and immediately unbinds CameraX in finally.
     */
    suspend fun captureInMemorySnapshot(
        enabled: Boolean,
        lifecycleOwner: LifecycleOwner,
        useFrontCamera: Boolean = false,
    ): Result<CameraSnapshotResult> {
        SensorPolicy.requireEnabled(enabled, SensorKind.CAMERA).onFailure { return Result.failure(it) }

        val granted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return Result.failure(SecurityException("CAMERA permission not granted."))
        }

        val cameraProvider = try {
            awaitCameraProvider()
        } catch (_: Exception) {
            return Result.failure(IllegalStateException("CameraX provider unavailable."))
        }

        val selector = if (useFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        val lensLabel = if (useFrontCamera) "Front camera" else "Back camera"

        val imageCapture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()

        val captureExecutor = Executors.newSingleThreadExecutor()
        return try {
            withContext(Dispatchers.Main) {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(lifecycleOwner, selector, imageCapture)
            }

            val captured = withTimeoutOrNull(12_000L) {
                suspendCancellableCoroutine<Result<CameraSnapshotResult>> { cont ->
                    imageCapture.takePicture(
                        captureExecutor,
                        object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val processed = try {
                                    decodeAndDownscaleInMemory(image, lensLabel)
                                } catch (_: Exception) {
                                    Result.failure(IllegalStateException("Failed to decode camera snapshot."))
                                } finally {
                                    image.close()
                                }
                                if (cont.isActive) cont.resume(processed)
                            }

                            override fun onError(exception: ImageCaptureException) {
                                if (cont.isActive) {
                                    cont.resume(
                                        Result.failure(IllegalStateException("Camera capture failed."))
                                    )
                                }
                            }
                        },
                    )
                }
            } ?: Result.failure(IllegalStateException("Camera capture timed out."))

            captured
        } catch (_: Exception) {
            Result.failure(IllegalStateException("Unable to bind camera hardware."))
        } finally {
            withContext(Dispatchers.Main) {
                try {
                    cameraProvider.unbindAll()
                } catch (_: Exception) {
                    // Always unbind cleanly
                }
            }
            captureExecutor.shutdown()
        }
    }

    private suspend fun awaitCameraProvider(): ProcessCameraProvider =
        suspendCancellableCoroutine { cont ->
            val future = ProcessCameraProvider.getInstance(appContext)
            future.addListener(
                {
                    try {
                        if (cont.isActive) cont.resume(future.get())
                    } catch (e: Exception) {
                        if (cont.isActive) cont.cancel(e)
                    }
                },
                ContextCompat.getMainExecutor(appContext),
            )
        }

    private fun decodeAndDownscaleInMemory(
        image: ImageProxy,
        lensLabel: String,
    ): Result<CameraSnapshotResult> {
        val plane = image.planes.firstOrNull()
            ?: return Result.failure(IllegalStateException("Empty camera frame."))
        val buffer = plane.buffer
        val rawBytes = ByteArray(buffer.remaining())
        buffer.get(rawBytes)

        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
            ?: return Result.failure(IllegalStateException("Could not decode JPEG frame."))

        val rotationDegrees = image.imageInfo.rotationDegrees
        var rotated: Bitmap = decoded
        var scaled: Bitmap? = null
        return try {
            if (rotationDegrees != 0) {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (rotated !== decoded) decoded.recycle()
            }

            val (targetW, targetH) = SensorPolicy.computeDownscaledDimensions(
                rotated.width,
                rotated.height,
                SensorPolicy.CAMERA_MAX_LONG_SIDE_PX,
            )
            scaled = if (targetW != rotated.width || targetH != rotated.height) {
                Bitmap.createScaledBitmap(rotated, targetW, targetH, true)
            } else {
                rotated
            }

            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
            val jpegBytes = out.toByteArray()

            Result.success(
                CameraSnapshotResult(
                    jpegBytes = jpegBytes,
                    width = scaled.width,
                    height = scaled.height,
                    lensLabel = lensLabel,
                )
            )
        } finally {
            if (scaled != null && scaled !== rotated) {
                scaled.recycle()
            }
            if (!rotated.isRecycled) {
                rotated.recycle()
            }
        }
    }
}
