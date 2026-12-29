package com.utilitylab.focussense.domain

import com.utilitylab.focussense.data.local.FocusSessionEntity
import com.utilitylab.focussense.data.local.SensorSampleEntity

/**
 * History samples have no per-sample availability flags. A default numeric
 * value alone cannot prove that a sensor was available. Use the persisted
 * nullable aggregate as a conservative channel-level eligibility gate.
 */
internal data class SessionChartSeries(
    val noise: List<Float>?,
    val light: List<Float>?,
    val motion: List<Float>?,
) {
    val hasSeries: Boolean get() = noise != null || light != null || motion != null
    val hasAllSeries: Boolean get() = noise != null && light != null && motion != null
}

internal fun sessionChartSeries(
    session: FocusSessionEntity,
    samples: List<SensorSampleEntity>,
): SessionChartSeries {
    val points = samples.takeLast(180)

    fun eligible(average: Float?, values: List<Float>): Boolean =
        average != null && average.isFinite() &&
            values.size >= 2 && values.all { it.isFinite() }

    val noise = points.map { it.noiseDbfs }
    val light = points.map { it.lightLux }
    val motion = points.map { it.motionIndex }
    return SessionChartSeries(
        noise = noise.takeIf { eligible(session.avgNoiseDbfs, it) }
            ?.map { ((it + 90f) / 90f).coerceIn(0f, 1f) },
        light = light.takeIf { eligible(session.avgLightLux, it) }?.let { values ->
            val maximum = values.maxOrNull()?.coerceAtLeast(1f) ?: 1f
            values.map { (it / maximum).coerceIn(0f, 1f) }
        },
        motion = motion.takeIf { eligible(session.avgMotionIndex, it) }
            ?.map { (it / 100f).coerceIn(0f, 1f) },
    )
}
