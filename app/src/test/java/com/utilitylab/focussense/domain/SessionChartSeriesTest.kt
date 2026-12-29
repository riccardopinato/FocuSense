package com.utilitylab.focussense.domain

import com.utilitylab.focussense.data.local.FocusSessionEntity
import com.utilitylab.focussense.data.local.SensorSampleEntity
import org.junit.Assert.*
import org.junit.Test

class SessionChartSeriesTest {
    private val session = FocusSessionEntity(startedAt = 1L, plannedDurationMinutes = 5)
    private fun sample(noise: Float, light: Float, motion: Float) = SensorSampleEntity(
        sessionId = 1L,
        timestamp = 2L,
        noiseDbfs = noise,
        lightLux = light,
        motionIndex = motion,
        gyroMagnitude = 0f,
        deviceStable = true,
        faceUp = true,
    )

    @Test
    fun unavailableOrRecoveredChannelsDoNotTurnDefaultNumbersIntoMeasurements() {
        val chart = sessionChartSeries(session, listOf(sample(-90f, 0f, 0f), sample(-90f, 0f, 0f)))
        assertFalse(chart.hasSeries)
        assertFalse(chart.hasAllSeries)
        assertNull(chart.noise)
        assertNull(chart.light)
        assertNull(chart.motion)
    }

    @Test
    fun actualZeroValuesRemainVisibleWhenTheAggregateIsPresent() {
        val chart = sessionChartSeries(
            session.copy(avgNoiseDbfs = -90f, avgLightLux = 0f, avgMotionIndex = 0f),
            listOf(sample(-90f, 0f, 0f), sample(-90f, 0f, 0f)),
        )
        assertTrue(chart.hasAllSeries)
        assertEquals(listOf(0f, 0f), chart.noise)
        assertEquals(listOf(0f, 0f), chart.light)
        assertEquals(listOf(0f, 0f), chart.motion)
    }

    @Test
    fun unavailableAndNonFiniteChannelsAreExcludedIndependently() {
        val chart = sessionChartSeries(
            session.copy(avgLightLux = 100f, avgMotionIndex = 50f),
            listOf(sample(-90f, 50f, Float.NaN), sample(-90f, 100f, 50f)),
        )
        assertTrue(chart.hasSeries)
        assertFalse(chart.hasAllSeries)
        assertNull(chart.noise)
        assertEquals(listOf(.5f, 1f), chart.light)
        assertNull(chart.motion)
    }

    @Test
    fun insufficientSamplesAndNonFiniteAggregatesAreNotDrawn() {
        val recorded = session.copy(avgNoiseDbfs = -30f, avgLightLux = Float.NaN)
        assertFalse(sessionChartSeries(recorded, listOf(sample(-30f, 25f, 0f))).hasSeries)
        val chart = sessionChartSeries(
            recorded,
            listOf(sample(-30f, 25f, 0f), sample(-30f, 25f, 0f)),
        )
        assertTrue(chart.hasSeries)
        assertNull(chart.light)
    }
}
