package com.example

import com.example.security.DiagnosticAction
import com.example.sensors.SensorKind
import com.example.sensors.SensorPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSensorsPolicyTest {

    @Test
    fun coordinateRoundingUsesExactlyTwoDecimalPlaces() {
        assertEquals(37.77, SensorPolicy.roundCoordinate2Decimals(37.7749295), 0.0)
        assertEquals(-122.42, SensorPolicy.roundCoordinate2Decimals(-122.4194155), 0.0)
        assertEquals(51.51, SensorPolicy.roundCoordinate2Decimals(51.5074), 0.0)
        assertEquals(0.0, SensorPolicy.roundCoordinate2Decimals(0.004), 0.0)
        assertEquals(0.01, SensorPolicy.roundCoordinate2Decimals(0.005), 0.0)
    }

    @Test
    fun speechTextLengthValidationRejectsZeroAndOver400Chars() {
        assertTrue(SensorPolicy.validateSpeechText("").isFailure)
        assertTrue(SensorPolicy.validateSpeechText("    ").isFailure)

        val oneChar = SensorPolicy.validateSpeechText("A")
        assertTrue(oneChar.isSuccess)
        assertEquals("A", oneChar.getOrThrow())

        val exact400 = "x".repeat(400)
        val valid400 = SensorPolicy.validateSpeechText("  $exact400  ")
        assertTrue(valid400.isSuccess)
        assertEquals(400, valid400.getOrThrow().length)

        val over400 = "x".repeat(401)
        assertTrue(SensorPolicy.validateSpeechText(over400).isFailure)
    }

    @Test
    fun switchedOffSensorIsRejectedForAllFourSensors() {
        SensorKind.entries.forEach { kind ->
            val offResult = SensorPolicy.requireEnabled(enabled = false, kind = kind)
            assertTrue("Expected OFF failure for $kind", offResult.isFailure)

            val onResult = SensorPolicy.requireEnabled(enabled = true, kind = kind)
            assertTrue("Expected ON success for $kind", onResult.isSuccess)
        }
    }

    @Test
    fun cameraDownscaleRespects1024MaxLongSide() {
        assertEquals(1024 to 768, SensorPolicy.computeDownscaledDimensions(4096, 3072))
        assertEquals(512 to 1024, SensorPolicy.computeDownscaledDimensions(1024, 2048))
        assertEquals(800 to 600, SensorPolicy.computeDownscaledDimensions(800, 600))
    }

    @Test
    fun closedDiagnosticSensorActionCodesExist() {
        assertEquals(DiagnosticAction.SENSOR_STATUS, DiagnosticAction.fromCodeOrNull("sensor_status"))
        assertEquals(DiagnosticAction.SENSOR_LOCATION, DiagnosticAction.fromCodeOrNull("sensor_location"))
        assertEquals(DiagnosticAction.SENSOR_SPEAK, DiagnosticAction.fromCodeOrNull("sensor_speak"))
        assertEquals(DiagnosticAction.SENSOR_CAMERA, DiagnosticAction.fromCodeOrNull("sensor_camera"))
    }
}
